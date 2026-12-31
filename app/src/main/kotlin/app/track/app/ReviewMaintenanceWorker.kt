package app.track.app

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * Background upkeep when the phone is idle: re-triage pending review rows with
 * the latest heuristics, ingest rows that now parse, refresh categories,
 * canonical account names and links. Never touches the UI.
 */
class ReviewMaintenanceWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = runCatching {
        Graph.ingestor.dismissNonTransactions()
        Graph.ingestor.backfillCategories()
        Graph.ingestor.canonicalizeManualEntries()
        Graph.ingestor.reconcileLinks()
        Result.success()
    }.getOrElse { Result.retry() }
}
