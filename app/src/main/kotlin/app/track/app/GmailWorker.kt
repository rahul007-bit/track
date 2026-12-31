package app.track.app

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.track.app.ui.AppMessageDuration
import app.track.app.ui.AppMessages
import app.track.core.parser.GmailThrottle
import java.util.concurrent.TimeUnit

class GmailFetchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        val report = runCatching { Graph.gmail.runFetch(manual) }.getOrElse {
            if (manual) AppMessages.show("Couldn't check Gmail. Try again", AppMessageDuration.LONG)
            return Result.retry()
        }
        // Also after repeats: an earlier run may have stopped before its rows were matched to SMS.
        if (report.messagesRead > 0) {
            runCatching { Graph.ingestor.reconcileLinks() }
        }
        if (manual) AppMessages.show(report.manualMessage(), AppMessageDuration.LONG)
        return if (report.retryNeeded && !manual) Result.retry() else Result.success()
    }

    companion object {
        const val KEY_MANUAL = "gmail_manual"
    }
}

object GmailScheduler {
    private const val PERIODIC_WORK = "gmail-fetch-periodic"
    private const val NOTIFY_WORK = "gmail-fetch-notify"
    private const val RESUME_WORK = "gmail-fetch-resume"
    private const val CONNECT_WORK = "gmail-fetch-connect"
    private const val MANUAL_WORK = "gmail-fetch-now"
    const val PERIODIC_MINUTES = 15L

    private fun networkConstraints(): Constraints =
        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** The 15-minute worker exists only while at least one account is connected. */
    fun syncPeriodic(context: Context) {
        val appContext = context.applicationContext
        val workManager = WorkManager.getInstance(appContext)
        if (Graph.gmailStore.hasAnyAccount()) {
            val request = PeriodicWorkRequestBuilder<GmailFetchWorker>(
                PERIODIC_MINUTES,
                TimeUnit.MINUTES,
            )
                .setConstraints(networkConstraints())
                .build()
            workManager.enqueueUniquePeriodicWork(
                PERIODIC_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        } else {
            workManager.cancelUniqueWork(PERIODIC_WORK)
        }
    }

    /** Called by the listener's short debounce: one unique expedited fetch, no delay allowed on expedited work. */
    fun onGmailNotification(context: Context) {
        if (!Graph.gmailStore.hasConnectedAccount()) return
        val request = OneTimeWorkRequestBuilder<GmailFetchWorker>()
            .setConstraints(networkConstraints())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            NOTIFY_WORK,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    /** App opened or resumed: one throttled background check. */
    fun requestOnResume(context: Context) {
        val store = Graph.gmailStore
        if (!store.hasConnectedAccount()) return
        val now = System.currentTimeMillis()
        if (!GmailThrottle.shouldRequestOnResume(store.current.lastResumeRequestMs, now)) return
        store.markResumeRequest(now)
        val appContext = context.applicationContext
        val request = OneTimeWorkRequestBuilder<GmailFetchWorker>()
            .setConstraints(networkConstraints())
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            RESUME_WORK,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    fun checkNow(context: Context) {
        if (!Graph.gmailStore.hasAnyAccount()) return
        // No network constraint here: an offline "Check now" must run and show a clear error.
        val request = OneTimeWorkRequestBuilder<GmailFetchWorker>()
            .setInputData(workDataOf(GmailFetchWorker.KEY_MANUAL to true))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            MANUAL_WORK,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    /** New/reconnected account or newly allowed sender: fetch in the background soon. */
    fun requestBackgroundFetch(context: Context) {
        if (!Graph.gmailStore.hasConnectedAccount()) return
        val appContext = context.applicationContext
        val request = OneTimeWorkRequestBuilder<GmailFetchWorker>()
            .setConstraints(networkConstraints())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            CONNECT_WORK,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    /** New/reconnected account: schedule periodic work and fetch the first 30 days now. */
    fun onAccountConnected(context: Context) {
        syncPeriodic(context.applicationContext)
        requestBackgroundFetch(context)
    }
}
