package app.track.app

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Parses off the receiver and persists; UNIQUE fingerprint makes inserts idempotent. */
class SmsParsingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sender = inputData.getString(KEY_SENDER) ?: return Result.failure()
        val body = inputData.getString(KEY_BODY) ?: return Result.failure()
        val smsTimeMs = inputData.getLong(KEY_TIME, 0L)
        val fingerprint = inputData.getString(KEY_FINGERPRINT) ?: return Result.failure()

        val result = Graph.ingestor.ingest(
            sender = sender,
            rawBody = body,
            smsTimeMs = smsTimeMs,
            precomputedFingerprint = fingerprint,
        )
        if (result.result == IngestResult.TRANSACTION_NEW) {
            Graph.ingestor.reconcileLinks()
        }
        return Result.success()
    }

    companion object {
        const val KEY_SENDER = "sender"
        const val KEY_BODY = "body"
        const val KEY_TIME = "smsTimeMs"
        const val KEY_FINGERPRINT = "smsFingerprint"
    }
}
