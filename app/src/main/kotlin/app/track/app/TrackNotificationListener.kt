package app.track.app

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.track.core.parser.GmailThrottle
import app.track.core.parser.PaymentNotificationText
import app.track.core.parser.PaymentDuplicate
import app.track.core.parser.PaymentNotifications
import app.track.core.parser.SmsFingerprint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Reads payment notifications only from apps the user picked and only while the
 * feature is on. Extras are assembled here and parsed off the main thread;
 * notification text is never logged.
 */
class TrackNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        _connected.value = true
        catchUpActive()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (instance === this) {
            instance = null
            _connected.value = false
        }
        val context = applicationContext
        if (PaymentNotificationAccess.isGranted(context)) {
            runCatching {
                NotificationListenerService.requestRebind(
                    ComponentName(context, TrackNotificationListener::class.java),
                )
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        handleNotification(sbn)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            _connected.value = false
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun catchUpActive() {
        val context = applicationContext
        if (!PaymentNotificationAccess.isGranted(context)) return
        val active = runCatching { activeNotifications }.getOrNull().orEmpty()
        for (sbn in active) handleNotification(sbn)
    }

    /**
     * A Gmail notification starts a debounced Gmail check even when payment-notification
     * reading is off or Gmail is not one of the chosen apps (notification access is still
     * required). Notification text may be redacted; the email is fetched from Gmail instead.
     */
    private fun scheduleGmailFetch(context: Context) {
        gmailTriggerJob?.cancel()
        gmailTriggerJob = scope.launch {
            delay(GmailThrottle.NOTIFICATION_DEBOUNCE_MS)
            GmailScheduler.onGmailNotification(context)
        }
    }

    /** Shared by live posts and the active-notification catch-up. */
    private fun handleNotification(sbn: StatusBarNotification?) {
        sbn ?: return
        val context = applicationContext
        if (!PaymentNotificationAccess.isGranted(context)) return
        val prefs = Graph.paymentNotifications.current
        val notification = sbn.notification ?: return
        val flags = notification.flags
        val decision = PaymentNotifications.listenerDecision(
            postingPackage = sbn.packageName,
            notificationAccessGranted = true,
            gmailConnected = Graph.gmailStore.hasConnectedAccount(),
            featureEnabled = prefs.enabled,
            chosenPackages = prefs.packages,
            ownPackage = context.packageName,
            isGroupSummary = flags and Notification.FLAG_GROUP_SUMMARY != 0,
            isOngoing = flags and Notification.FLAG_ONGOING_EVENT != 0,
            isForegroundService = flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
        )
        if (decision.triggerGmailCheck) scheduleGmailFetch(context)
        if (!decision.readPaymentNotification) return
        Graph.paymentNotifications.markNotificationSeen()
        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString() }
            .orEmpty()
        val body = PaymentNotificationText.assemble(title, text, bigText, lines)
        // Text without a rupee amount is dropped here, before anything is queued or stored.
        if (body.isBlank() || !PaymentNotifications.mentionsAmount(body)) return

        val sender = PaymentNotifications.senderFor(sbn.packageName)
        val timeMs = PaymentDuplicate.notificationTimeMs(
            postingPackage = sbn.packageName,
            postTimeMs = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis(),
            whenMs = notification.`when`,
        )
        val fingerprint = SmsFingerprint.compute(sender, body, timeMs)
        // Parsed in memory (not WorkManager), so notification text is never persisted as job input.
        scope.launch {
            runCatching {
                val result = Graph.ingestor.ingest(
                    sender = sender,
                    rawBody = body,
                    smsTimeMs = timeMs,
                    precomputedFingerprint = fingerprint,
                    notificationTitle = title,
                )
                if (result.result == IngestResult.TRANSACTION_NEW) {
                    Graph.paymentNotifications.markTransactionCreated()
                    Graph.ingestor.reconcileLinks()
                }
            }
        }
    }

    companion object {
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()

        @Volatile
        private var instance: TrackNotificationListener? = null

        /** Re-binds a dropped listener when access is granted and the feature is on. */
        fun reconnectIfNeeded(context: Context, enabled: Boolean) {
            val appContext = context.applicationContext
            if (!enabled || !PaymentNotificationAccess.isGranted(appContext)) return
            if (_connected.value) return
            runCatching {
                NotificationListenerService.requestRebind(
                    ComponentName(appContext, TrackNotificationListener::class.java),
                )
            }
        }

        /** Called when the feature is switched on: catch up if bound, otherwise re-bind. */
        fun onFeatureEnabled(context: Context) {
            val appContext = context.applicationContext
            if (!PaymentNotificationAccess.isGranted(appContext)) return
            if (_connected.value && instance != null) {
                instance?.catchUpActive()
            } else {
                reconnectIfNeeded(appContext, enabled = true)
            }
        }

        /** Re-reads active notifications after a chosen app is added while bound. */
        fun catchUpIfConnected() {
            val listener = instance ?: return
            if (!_connected.value) return
            listener.catchUpActive()
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    @Volatile
    private var gmailTriggerJob: Job? = null
}
