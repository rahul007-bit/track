package app.track.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

sealed interface ScanSliceOutcome {
    data object Completed : ScanSliceOutcome
    data object ContinueLater : ScanSliceOutcome
    data object Skipped : ScanSliceOutcome
    data class Failed(val message: String) : ScanSliceOutcome
}

/**
 * One bounded inbox-scan slice. User-initiated scans promote to a dataSync
 * foreground worker while the app starts them so ColorOS / Android do not kill
 * a multi-minute scan on backgrounding; persisted checkpoints resume any slice
 * that is still preempted.
 */
class ScanWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val state = Graph.scanner.activeVisibleScanForForeground()
            ?: ScanState.Running(
                label = "SMS inbox",
                processed = 0,
                total = 0,
                newTransactions = 0,
                newNeedsReview = 0,
            )
        return ScanNotifications.foregroundInfo(applicationContext, state)
    }

    override suspend fun doWork(): Result {
        val visibleScan = Graph.scanner.activeVisibleScanForForeground()
        if (visibleScan != null) {
            runCatching { setForeground(ScanNotifications.foregroundInfo(applicationContext, visibleScan)) }
        }
        return when (Graph.scanner.runScanSlice()) {
            ScanSliceOutcome.Completed, ScanSliceOutcome.Skipped -> Result.success()
            ScanSliceOutcome.ContinueLater -> Result.retry()
            is ScanSliceOutcome.Failed -> Result.failure()
        }
    }
}

/** One queued/running scan at a time; a new window cannot race an unfinished one. */
object ScanScheduler {

    const val UNIQUE_WORK_NAME = "inbox-scan"
    private const val BACKOFF_SECONDS = 10L

    fun enqueue(context: Context, replaceExisting: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<ScanWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(BackoffPolicy.LINEAR, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        val policy = if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(UNIQUE_WORK_NAME, policy, request)
    }
}

/**
 * Progress while a long import runs in the background. Short catch-up scans
 * stay quiet unless promoted via WorkManager expedited foreground fallback.
 */
internal object ScanNotifications {

    private const val CHANNEL_ID = "scan_progress"
    internal const val NOTIFICATION_ID = 7411
    private const val MIN_ROWS_FOR_NOTIFICATION = 500
    private const val UPDATE_INTERVAL_MS = 1_500L

    private var lastUpdateMs = 0L

    fun foregroundInfo(context: Context, running: ScanState.Running): ForegroundInfo {
        val notification = buildNotification(context, running)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    fun update(context: Context, running: ScanState.Running) {
        if (running.total < MIN_ROWS_FOR_NOTIFICATION) return
        if (!TrackNotifications.hasNotificationPermission(context)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastUpdateMs < UPDATE_INTERVAL_MS) return
        lastUpdateMs = now

        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, buildNotification(context, running))
    }

    private fun buildNotification(context: Context, running: ScanState.Running): Notification {
        ensureChannel(context)
        val contentText = if (running.total > 0) {
            "${running.displayLabel} • ${running.processed} / ${running.total} checked"
        } else {
            "${running.displayLabel}…"
        }
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(LauncherIcon.notificationSmallIcon(context))
            .setContentTitle("Scanning SMS")
            .setContentText(contentText)
            .setProgress(running.total, running.processed, running.total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openAppIntent(context))
            .build()
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Scanning SMS",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Progress while track reads your SMS inbox in the background."
                setShowBadge(false)
            },
        )
    }

    private fun openAppIntent(context: Context): PendingIntent =
        TrackNotifications.launchPendingIntent(
            context,
            NotificationLaunchTarget.Scan,
            NOTIFICATION_ID,
        )
}
