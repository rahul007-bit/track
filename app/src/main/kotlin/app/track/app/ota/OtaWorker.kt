package app.track.app.ota

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.track.app.BuildConfig
import app.track.app.Graph
import app.track.app.ScanWindow
import app.track.app.TrackNotifications
import java.util.concurrent.TimeUnit

internal const val OTA_MAX_CHECK_ATTEMPTS = 4

/** Transient failures retry (bounded); permanent ones (signature, malformed, unconfigured) do not. */
internal fun otaShouldRetry(retryable: Boolean, runAttemptCount: Int): Boolean =
    retryable && runAttemptCount < OTA_MAX_CHECK_ATTEMPTS - 1

internal sealed interface OtaCheckOutcome {
    data class Success(val manifest: OtaManifest) : OtaCheckOutcome
    data class Failure(val message: String, val retryable: Boolean) : OtaCheckOutcome
}

/**
 * Daily and foreground update checks. Downloads only; the APK is fetched later by an explicit user tap.
 * Any signature, checksum, size, URL or manifest-shape mismatch is treated as "no update".
 */
class OtaWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        return when (
            val outcome = performUpdateCheckOutcome(
                applicationContext,
                notify = true,
                silent = !manual,
            )
        ) {
            is OtaCheckOutcome.Success -> Result.success()
            is OtaCheckOutcome.Failure ->
                if (otaShouldRetry(outcome.retryable, runAttemptCount)) Result.retry() else Result.success()
        }
    }

    companion object {
        const val KEY_MANUAL = "ota_manual_check"

        /** Manual checks (the Settings button) keep the visible checking state and error line. */
        internal suspend fun performUpdateCheck(context: Context, notify: Boolean): OtaManifest? =
            (performUpdateCheckOutcome(context, notify, silent = false) as? OtaCheckOutcome.Success)?.manifest

        internal suspend fun performUpdateCheckOutcome(
            context: Context,
            notify: Boolean,
            silent: Boolean,
        ): OtaCheckOutcome {
            val appContext = context.applicationContext
            val store = Graph.ota
            if (!silent) store.beginCheck()
            val checkedAtMs = System.currentTimeMillis()

            configurationProblem()?.let { problem ->
                store.recordFailure(problem, checkedAtMs, showError = !silent)
                return OtaCheckOutcome.Failure(problem, retryable = false)
            }

            val client = OtaClient(BuildConfig.OTA_BASE_URL, BuildConfig.OTA_PUBLIC_KEY)
            return when (val result = client.fetchManifest()) {
                is OtaFetchResult.Failure -> {
                    store.recordFailure(result.message, checkedAtMs, showError = !silent)
                    OtaCheckOutcome.Failure(result.message, result.retryable)
                }

                is OtaFetchResult.Success -> {
                    store.recordSuccess(result.manifest, checkedAtMs)
                    applyRules(appContext, client, result.manifest)
                    if (notify) notifyAboutAppUpdate(appContext, result.manifest)
                    OtaCheckOutcome.Success(result.manifest)
                }
            }
        }

        private suspend fun applyRules(context: Context, client: OtaClient, manifest: OtaManifest) {
            if (manifest.requiresManualInstall(BuildConfig.VERSION_CODE)) return
            if (!manifest.hasRulesUpdate(Graph.ota.effectiveRulesRevision)) return
            val download = client.downloadRules(manifest)
            if (download !is OtaRulesDownload.Success) return
            if (!validatesAsRules(download.json)) return
            val pack = RulesPack(download.json, manifest.rulesRevision)
            runCatching {
                OtaRulesFiles.write(context, pack, manifest.rulesSha256)
                val smsRulesChanged = Graph.adoptRules(pack)
                if (smsRulesChanged) {
                    Graph.scanner.startScan(ScanWindow.RulesUpgrade)
                } else {
                    Graph.scanner.acknowledgeRulesApplied(pack.revision)
                }
            }.onFailure {
                OtaRulesFiles.clear(context)
            }
        }

        private fun notifyAboutAppUpdate(context: Context, manifest: OtaManifest) {
            if (!manifest.hasAppUpdate(BuildConfig.VERSION_CODE)) {
                // Installed version caught up with the announced one; the startup clear in
                // TrackApplication covers process restarts, this covers a check after install.
                OtaNotifications.clear(context)
                return
            }
            // Leave the version unmarked when notifications are off so a later check can still post it.
            if (!TrackNotifications.hasNotificationPermission(context)) return
            if (!Graph.ota.shouldNotify(manifest.versionCode)) return
            Graph.ota.markNotified(manifest.versionCode)
            OtaNotifications.notifyUpdateAvailable(context, manifest)
        }

        private fun configurationProblem(): String? = when {
            BuildConfig.OTA_PUBLIC_KEY.isBlank() -> "This build has no update signing key"
            BuildConfig.OTA_BASE_URL.contains("example.workers.dev") -> "Update server is not set up yet"
            else -> null
        }
    }
}

object OtaScheduler {

    private const val PERIODIC_WORK = "ota-check"
    private const val MANUAL_WORK = "ota-check-now"
    private const val RESUME_WORK = "ota-check-resume"

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<OtaWorker>(1, TimeUnit.DAYS)
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun checkNow(context: Context) {
        Graph.ota.beginCheck()
        val request = OneTimeWorkRequestBuilder<OtaWorker>()
            .setInputData(workDataOf(OtaWorker.KEY_MANUAL to true))
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            MANUAL_WORK,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    /** App foregrounded: one silent background check when the last success has gone stale. */
    fun requestOnResume(context: Context) {
        val store = Graph.ota
        val nowMs = System.currentTimeMillis()
        if (!shouldRequestOtaResumeCheck(store.lastSuccessMs.value, store.lastCheckedMs.value, nowMs)) return
        val request = OneTimeWorkRequestBuilder<OtaWorker>()
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            RESUME_WORK,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    private fun networkConstraints(): Constraints =
        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
}
