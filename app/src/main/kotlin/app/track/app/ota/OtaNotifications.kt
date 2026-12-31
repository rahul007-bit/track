package app.track.app.ota

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.track.app.LauncherIcon
import app.track.app.NotificationLaunchTarget
import app.track.app.TrackNotifications

/** Local "new version" notice: the app only downloads an APK after the user taps Install. */
object OtaNotifications {

    private const val CHANNEL_UPDATES = "app_updates"
    internal const val ID_UPDATE = 4201

    /** Legacy extra from builds before the typed Updates target; still honoured for posted notices. */
    const val EXTRA_OPEN_UPDATES = "track_open_updates"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_UPDATES,
                "App updates",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "A new version of track is available"
            },
        )
    }

    fun clear(context: Context) {
        NotificationManagerCompat.from(context).cancel(ID_UPDATE)
    }

    fun notifyUpdateAvailable(context: Context, manifest: OtaManifest) {
        if (!TrackNotifications.hasNotificationPermission(context)) return
        val pendingIntent = TrackNotifications.launchPendingIntent(
            context,
            NotificationLaunchTarget.Updates,
            ID_UPDATE,
        )
        val notes = manifest.releaseNotes.ifBlank { "Tap to update track." }
        val builder = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(LauncherIcon.notificationSmallIcon(context))
            .setContentTitle("track ${manifest.versionName} is available")
            .setContentText(notes.lineSequence().firstOrNull().orEmpty())
            .setStyle(NotificationCompat.BigTextStyle().bigText(notes))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        try {
            NotificationManagerCompat.from(context).notify(ID_UPDATE, builder.build())
        } catch (_: SecurityException) {
            // Permission revoked between the check and the post; skip quietly.
        }
    }
}
