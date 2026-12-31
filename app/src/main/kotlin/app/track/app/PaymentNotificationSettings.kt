package app.track.app

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PaymentNotificationPrefs(
    val enabled: Boolean = false,
    val packages: Set<String> = emptySet(),
    val seenSetting: Boolean = false,
)

/** Last-seen times only; notification text is never stored. */
data class PaymentNotificationActivity(
    val lastSeenMs: Long = 0L,
    val lastTransactionMs: Long = 0L,
)

/**
 * Payment-notification opt-in stored in `track_prefs` beside the other app
 * settings, so backup/restore keeps the switch, chosen apps and the seen flag.
 */
class PaymentNotificationSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<PaymentNotificationPrefs> = _state.asStateFlow()
    val current: PaymentNotificationPrefs get() = _state.value
    private val _activity = MutableStateFlow(readActivity())
    val activity: StateFlow<PaymentNotificationActivity> = _activity.asStateFlow()

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _state.value = current.copy(enabled = enabled)
    }

    fun setPackageSelected(packageName: String, selected: Boolean) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val updated = if (selected) current.packages + pkg else current.packages - pkg
        prefs.edit().putStringSet(KEY_PACKAGES, updated).apply()
        _state.value = current.copy(packages = updated)
    }

    fun enableWithPackages(packages: Set<String>) {
        val cleaned = packages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        prefs.edit()
            .putBoolean(KEY_ENABLED, true)
            .putStringSet(KEY_PACKAGES, cleaned)
            .apply()
        _state.value = current.copy(enabled = true, packages = cleaned)
    }

    fun markSettingSeen() {
        if (current.seenSetting) return
        prefs.edit().putBoolean(KEY_SEEN_SETTING, true).apply()
        _state.value = current.copy(seenSetting = true)
    }

    fun markNotificationSeen(nowMs: Long = System.currentTimeMillis()) {
        if (nowMs <= 0L) return
        prefs.edit().putLong(KEY_LAST_SEEN_MS, nowMs).apply()
        _activity.value = _activity.value.copy(lastSeenMs = nowMs)
    }

    fun markTransactionCreated(nowMs: Long = System.currentTimeMillis()) {
        if (nowMs <= 0L) return
        prefs.edit().putLong(KEY_LAST_TRANSACTION_MS, nowMs).apply()
        _activity.value = _activity.value.copy(lastTransactionMs = nowMs)
    }

    private fun read(): PaymentNotificationPrefs = PaymentNotificationPrefs(
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        packages = prefs.getStringSet(KEY_PACKAGES, emptySet()).orEmpty().toSet(),
        seenSetting = prefs.getBoolean(KEY_SEEN_SETTING, false),
    )

    private fun readActivity(): PaymentNotificationActivity = PaymentNotificationActivity(
        lastSeenMs = prefs.getLong(KEY_LAST_SEEN_MS, 0L),
        lastTransactionMs = prefs.getLong(KEY_LAST_TRANSACTION_MS, 0L),
    )

    private companion object {
        const val PREFS_NAME = "track_prefs"
        const val KEY_ENABLED = "payment_notifications_enabled"
        const val KEY_PACKAGES = "payment_notification_packages"
        const val KEY_SEEN_SETTING = "seen_payment_notifications_setting"
        const val KEY_LAST_SEEN_MS = "payment_notification_last_seen_ms"
        const val KEY_LAST_TRANSACTION_MS = "payment_notification_last_transaction_ms"
    }
}

object PaymentNotificationAccess {
    fun isGranted(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
}
