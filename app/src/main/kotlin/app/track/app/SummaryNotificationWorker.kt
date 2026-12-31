package app.track.app

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * Checks daily/weekly spend summaries and due payment reminders without touching the network.
 * Runs on the periodic safety net and on the scheduled time slots; each run re-arms the slots.
 */
class SummaryNotificationWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val data = inputData
        val slot = notificationSlot(
            kind = data.getString(NotificationScheduler.INPUT_SLOT_KIND),
            epochDay = data.getLong(NotificationScheduler.INPUT_SLOT_EPOCH_DAY, Long.MIN_VALUE)
                .takeIf { it != Long.MIN_VALUE },
        )
        try {
            TrackNotifications.evaluateAndDispatch(applicationContext, slot = slot)
        } finally {
            Graph.notifications.rearmSchedule()
        }
        return Result.success()
    }
}
