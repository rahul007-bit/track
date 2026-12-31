package app.track.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.track.core.parser.SmsFingerprint

/**
 * Normalize + enqueue only; never parses inline (receiver budget is ~10s).
 * The fingerprint is born here: a re-delivered SMS enqueues an identical dedup key.
 */
class SmsBroadcastReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isEmpty()) return
        val sender = messages.first().originatingAddress ?: return
        val rawBody = messages.joinToString("") { it.displayMessageBody.orEmpty() }
        val body = SmsIngestor.normalizeTransportBody(rawBody)
        val smsTimeMs = messages.maxOf { it.timestampMillis }
        val fingerprint = SmsFingerprint.compute(sender, body, smsTimeMs)

        val request = OneTimeWorkRequestBuilder<SmsParsingWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setInputData(
                workDataOf(
                    SmsParsingWorker.KEY_SENDER to sender,
                    SmsParsingWorker.KEY_BODY to body,
                    SmsParsingWorker.KEY_TIME to smsTimeMs,
                    SmsParsingWorker.KEY_FINGERPRINT to fingerprint,
                ),
            )
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(UNIQUE_NAME_PREFIX + fingerprint, ExistingWorkPolicy.KEEP, request)
    }

    private companion object {
        const val UNIQUE_NAME_PREFIX = "sms-parse-"
    }
}
