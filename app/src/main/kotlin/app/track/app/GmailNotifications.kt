package app.track.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/** One quiet channel for the at-most-once "Gmail needs reconnecting" notice. */
object GmailNotifications {
    private const val CHANNEL_ID = "gmail_connection"

    // Own range, clear of 4101/4102 (daily/weekly), 4201 (OTA), 7411 (scan),
    // 10000-75535 (reminders), 100000-165535 (statements), 200000 (reminder test)
    // and 499998-600000 (split). The legacy 4200-5199 range is only cancelled now.
    internal const val ID_BASE = 8000
    internal const val ID_LEGACY_BASE = 4200
    internal const val ID_RANGE = 1000

    internal const val TITLE_RECONNECT = "Gmail needs reconnecting"

    internal fun reconnectBody(email: String): String = "Tap to reconnect $email."

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Gmail connection",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Quiet notice if Gmail needs reconnecting"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
    }

    fun notifyReconnect(context: Context, email: String) {
        if (!TrackNotifications.hasNotificationPermission(context)) return
        ensureChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!channelAllowsNotifications(manager.getNotificationChannel(CHANNEL_ID)?.importance)) return
        val body = reconnectBody(email)
        val notificationId = notificationId(email)
        val pending = TrackNotifications.launchPendingIntent(
            context,
            NotificationLaunchTarget.Gmail,
            notificationId,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(LauncherIcon.notificationSmallIcon(context))
            .setContentTitle(TITLE_RECONNECT)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(notificationId, notification) }
    }

    fun cancel(context: Context, email: String) {
        val manager = NotificationManagerCompat.from(context)
        gmailNotificationIds(email).forEach { id -> runCatching { manager.cancel(id) } }
    }

    /** New id plus the pre-rename id, so a notice posted by an older build is still cleared. */
    internal fun gmailNotificationIds(email: String): List<Int> =
        listOf(notificationId(email), legacyNotificationId(email)).distinct()

    internal fun notificationId(email: String): Int =
        ID_BASE + emailSlot(email)

    internal fun legacyNotificationId(email: String): Int =
        ID_LEGACY_BASE + emailSlot(email)

    private fun emailSlot(email: String): Int =
        (email.trim().lowercase().hashCode() and 0x7FFFFFFF) % ID_RANGE
}
