package app.track.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.track.app.ota.OtaNotifications
import app.track.app.ota.OtaScheduler
import app.track.app.ota.hasAppUpdate
import java.time.DayOfWeek
import java.time.Duration
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.TimeUnit

internal fun nextSlotTime(hour: Int, dayOfWeek: Int?, now: ZonedDateTime): ZonedDateTime {
    var candidate = now
        .withHour(hour.coerceIn(0, 23))
        .withMinute(0)
        .withSecond(0)
        .withNano(0)
    if (dayOfWeek != null) {
        val target = runCatching { DayOfWeek.of(dayOfWeek) }.getOrNull()
        if (target != null) candidate = candidate.with(TemporalAdjusters.nextOrSame(target))
    }
    if (!candidate.isAfter(now)) {
        candidate = if (dayOfWeek != null) candidate.plusWeeks(1) else candidate.plusDays(1)
    }
    return candidate
}

/**
 * Milliseconds from [now] to the next occurrence of [hour] on the given weekday (null = any day).
 * The periodic worker only approximates the user's chosen time; these slots pin it down.
 */
internal fun millisUntilNext(hour: Int, dayOfWeek: Int?, now: ZonedDateTime): Long =
    Duration.between(now, nextSlotTime(hour, dayOfWeek, now)).toMillis().coerceAtLeast(0L)

object NotificationScheduler {

    private const val REMINDER_HOUR = 9

    const val INPUT_SLOT_KIND = "track_slot_kind"
    const val INPUT_SLOT_EPOCH_DAY = "track_slot_epoch_day"

    fun schedule(context: Context) {
        val appContext = context.applicationContext
        val workManager = WorkManager.getInstance(appContext)
        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SummaryNotificationWorker>(2, TimeUnit.HOURS).build(),
        )
        val prefs = Graph.notifications.preferences.value
        val now = ZonedDateTime.now()
        scheduleSlot(
            workManager,
            DAILY_SLOT_WORK,
            prefs.dailyEnabled,
            nextSlotTime(prefs.dailyHour, null, now),
            NotificationDispatchKind.DAILY,
            now,
        )
        scheduleSlot(
            workManager,
            WEEKLY_SLOT_WORK,
            prefs.weeklyEnabled,
            nextSlotTime(prefs.weeklyHour, prefs.weeklyDayOfWeek, now),
            NotificationDispatchKind.WEEKLY,
            now,
        )
        scheduleSlot(
            workManager,
            REMINDER_SLOT_WORK,
            prefs.remindersEnabled,
            nextSlotTime(REMINDER_HOUR, null, now),
            NotificationDispatchKind.REMINDER,
            now,
        )
    }

    private fun scheduleSlot(
        workManager: WorkManager,
        name: String,
        enabled: Boolean,
        at: ZonedDateTime,
        kind: NotificationDispatchKind,
        now: ZonedDateTime,
    ) {
        if (!enabled) {
            workManager.cancelUniqueWork(name)
            return
        }
        // Carry the intended local day so a slot deferred past midnight still dispatches it.
        val request = OneTimeWorkRequestBuilder<SummaryNotificationWorker>()
            .setInitialDelay(
                Duration.between(now, at).toMillis().coerceAtLeast(0L),
                TimeUnit.MILLISECONDS,
            )
            .setInputData(
                workDataOf(
                    INPUT_SLOT_KIND to kind.name,
                    INPUT_SLOT_EPOCH_DAY to at.toLocalDate().toEpochDay(),
                ),
            )
            .build()
        workManager.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, request)
    }

    private const val PERIODIC_WORK = "summary-notifications"
    private const val DAILY_SLOT_WORK = "summary-notifications-daily"
    private const val WEEKLY_SLOT_WORK = "summary-notifications-weekly"
    private const val REMINDER_SLOT_WORK = "summary-notifications-reminder"
}

class TrackApplication : Application() {
    private var startedActivities = 0

    private val foregroundWatcher = object : ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            if (startedActivities == 0) Graph.splitSync.onAppForeground()
            startedActivities++
        }

        override fun onActivityStopped(activity: Activity) {
            startedActivities = (startedActivities - 1).coerceAtLeast(0)
            if (startedActivities == 0) Graph.splitSync.onAppBackground()
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    override fun onCreate() {
        super.onCreate()
        Graph.init(this)
        TrackNotifications.ensureChannels(this)
        OtaNotifications.ensureChannel(this)
        GmailNotifications.ensureChannel(this)
        // Android keeps the notification after the update it announces is installed.
        if (Graph.ota.manifest.value?.hasAppUpdate(BuildConfig.VERSION_CODE) != true) OtaNotifications.clear(this)
        SplitNotifications.ensureChannel(this)
        OtaScheduler.schedule(this)
        GmailScheduler.syncPeriodic(this)
        SplitSyncScheduler.schedule(this)
        Graph.splitSync.account.value?.let { account ->
            if (SplitPushFirebase.ensureInitialized(this)) Graph.splitPush.onAppStart(account)
        }
        scheduleReviewMaintenance()
        Graph.notifications.rearmSchedule()
        registerActivityLifecycleCallbacks(foregroundWatcher)
    }

    private fun scheduleReviewMaintenance() {
        val request = PeriodicWorkRequestBuilder<ReviewMaintenanceWorker>(12, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            REVIEW_MAINTENANCE_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    private companion object {
        const val REVIEW_MAINTENANCE_WORK = "review-maintenance"
    }
}
