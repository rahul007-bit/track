package app.track.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Re-binds the notification listener after an app update drops the binding. */
class NotificationRebindReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        TrackNotificationListener.reconnectIfNeeded(
            context = context,
            enabled = Graph.paymentNotifications.current.enabled,
        )
    }
}
