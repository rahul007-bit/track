package app.track.app

/**
 * Time-based gate for inbox-scan progress. A full-inbox scan can walk
 * thousands of rows; publishing every batch floods the UI with state
 * changes, so progress is emitted at most once per [intervalMs]. The final
 * row is always published so the bar never stalls just short of the end.
 */
class ScanProgressTicker(private val intervalMs: Long = DEFAULT_INTERVAL_MS) {
    private var lastPublishedAtMs: Long? = null

    fun shouldPublish(processed: Int, total: Int, nowMs: Long): Boolean {
        if (processed >= total) return true
        val last = lastPublishedAtMs
        if (last != null && nowMs - last < intervalMs) return false
        lastPublishedAtMs = nowMs
        return true
    }

    companion object {
        const val DEFAULT_INTERVAL_MS = 250L
    }
}

/** Running totals for one scan window; mirrors [IngestReport] results. */
data class ScanTally(
    val newTransactions: Int = 0,
    val newNeedsReview: Int = 0,
    val newBills: Int = 0,
) {
    fun plus(report: IngestReport): ScanTally = when (report.result) {
        IngestResult.TRANSACTION_NEW -> copy(
            newTransactions = newTransactions + 1,
            newBills = newBills + if (report.isBill) 1 else 0,
        )
        IngestResult.NEEDS_REVIEW_NEW -> copy(newNeedsReview = newNeedsReview + 1)
        IngestResult.TRANSACTION_DUPLICATE,
        IngestResult.NEEDS_REVIEW_DUPLICATE,
        IngestResult.IGNORED,
        -> this
    }
}
