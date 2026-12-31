package app.track.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.DayOfWeek

data class NotificationPreferences(
    val dailyEnabled: Boolean = false,
    val dailyHour: Int = 21,
    val weeklyEnabled: Boolean = false,
    val weeklyDayOfWeek: Int = DayOfWeek.SUNDAY.value,
    val weeklyHour: Int = 20,
    val remindersEnabled: Boolean = false,
)

private const val MAX_NOTIFIED_STATEMENTS = 60

/** Reads both the legacy unordered StringSet and the newer ordered newline list. */
internal fun parseStatementKeys(stored: Any?): List<String> = when (stored) {
    is String -> stored.split('\n').filter { it.isNotEmpty() }
    is Set<*> -> stored.filterIsInstance<String>().sorted()
    else -> emptyList()
}

internal fun appendStatementKey(existing: List<String>, key: String): List<String> =
    (existing.filter { it != key } + key).takeLast(MAX_NOTIFIED_STATEMENTS)

internal fun encodeStatementKeys(keys: List<String>): String = keys.joinToString("\n")

internal fun reschedulePending(attempt: () -> Unit): Boolean =
    runCatching(attempt).isFailure

/**
 * Local notification settings and duplicate-send guards stored in `track_prefs`
 * so backup/restore preserves notification preferences alongside app settings.
 */
class NotificationSettingsStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _preferences = MutableStateFlow(readPreferences())
    val preferences: StateFlow<NotificationPreferences> = _preferences.asStateFlow()

    fun setDailyEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DAILY_ENABLED, enabled).apply()
        _preferences.value = _preferences.value.copy(dailyEnabled = enabled)
        reschedule()
    }

    fun setDailyHour(hour: Int) {
        val clamped = hour.coerceIn(7, 23)
        prefs.edit().putInt(KEY_DAILY_HOUR, clamped).apply()
        _preferences.value = _preferences.value.copy(dailyHour = clamped)
        reschedule()
    }

    fun setWeeklyEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WEEKLY_ENABLED, enabled).apply()
        _preferences.value = _preferences.value.copy(weeklyEnabled = enabled)
        reschedule()
    }

    fun setWeeklyDayOfWeek(dayOfWeek: Int) {
        val clamped = dayOfWeek.coerceIn(1, 7)
        prefs.edit().putInt(KEY_WEEKLY_DAY, clamped).apply()
        _preferences.value = _preferences.value.copy(weeklyDayOfWeek = clamped)
        reschedule()
    }

    fun setRemindersEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REMINDERS_ENABLED, enabled).apply()
        _preferences.value = _preferences.value.copy(remindersEnabled = enabled)
        reschedule()
    }

    fun enableDefaultsIfUnset() {
        if (prefs.contains(KEY_DAILY_ENABLED)) return
        prefs.edit()
            .putBoolean(KEY_DAILY_ENABLED, true)
            .putBoolean(KEY_WEEKLY_ENABLED, true)
            .putBoolean(KEY_REMINDERS_ENABLED, true)
            .apply()
        _preferences.value = readPreferences()
        reschedule()
    }

    /** Re-arm the scheduled slots so a toggle or hour change takes effect without waiting for the worker. */
    private fun reschedule() {
        val pending = reschedulePending { NotificationScheduler.schedule(appContext) }
        prefs.edit().putBoolean(KEY_RESCHEDULE_PENDING, pending).apply()
    }

    private fun retryPendingReschedule(): Boolean {
        if (!prefs.getBoolean(KEY_RESCHEDULE_PENDING, false)) return false
        reschedule()
        return true
    }

    /** Re-arms on app start and retries any failed reschedule from an earlier run; never throws. */
    fun rearmSchedule() {
        if (!retryPendingReschedule()) reschedule()
    }

    fun lastDailyEpochDay(): Long = prefs.getLong(KEY_LAST_DAILY_EPOCH_DAY, -1L)

    fun markDailySent(epochDay: Long) {
        prefs.edit().putLong(KEY_LAST_DAILY_EPOCH_DAY, epochDay).apply()
    }

    fun lastWeeklyKey(): String? = prefs.getString(KEY_LAST_WEEKLY_KEY, null)

    fun markWeeklySent(key: String) {
        prefs.edit().putString(KEY_LAST_WEEKLY_KEY, key).apply()
    }

    fun notifiedStatementKeys(): Set<String> =
        storedStatementKeys().toSet()

    fun markStatementNotified(key: String) {
        val updated = appendStatementKey(storedStatementKeys(), key)
        prefs.edit().putString(KEY_NOTIFIED_STATEMENTS_ORDERED, encodeStatementKeys(updated)).apply()
    }

    /** The old key stays a StringSet: builds before 0.4.4 crash if they find a String there. */
    private fun storedStatementKeys(): List<String> =
        parseStatementKeys(prefs.all[KEY_NOTIFIED_STATEMENTS_ORDERED] ?: prefs.all[KEY_NOTIFIED_STATEMENTS])

    private fun readPreferences(): NotificationPreferences = NotificationPreferences(
        dailyEnabled = prefs.getBoolean(KEY_DAILY_ENABLED, false),
        dailyHour = prefs.getInt(KEY_DAILY_HOUR, 21),
        weeklyEnabled = prefs.getBoolean(KEY_WEEKLY_ENABLED, false),
        weeklyDayOfWeek = prefs.getInt(KEY_WEEKLY_DAY, DayOfWeek.SUNDAY.value),
        weeklyHour = prefs.getInt(KEY_WEEKLY_HOUR, 20),
        remindersEnabled = prefs.getBoolean(KEY_REMINDERS_ENABLED, false),
    )

    private companion object {
        const val PREFS_NAME = "track_prefs"
        const val KEY_DAILY_ENABLED = "notif_daily_enabled"
        const val KEY_DAILY_HOUR = "notif_daily_hour"
        const val KEY_WEEKLY_ENABLED = "notif_weekly_enabled"
        const val KEY_WEEKLY_DAY = "notif_weekly_day"
        const val KEY_WEEKLY_HOUR = "notif_weekly_hour"
        const val KEY_REMINDERS_ENABLED = "notif_reminders_enabled"
        const val KEY_LAST_DAILY_EPOCH_DAY = "notif_last_daily_day"
        const val KEY_LAST_WEEKLY_KEY = "notif_last_weekly_key"
        const val KEY_NOTIFIED_STATEMENTS = "notif_notified_statements"
        const val KEY_NOTIFIED_STATEMENTS_ORDERED = "notif_notified_statements_ordered"
        const val KEY_RESCHEDULE_PENDING = "notif_reschedule_pending"
    }
}
