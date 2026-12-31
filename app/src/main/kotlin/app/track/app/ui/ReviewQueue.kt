package app.track.app.ui

import app.track.app.NeedsReviewEntity
import java.util.concurrent.ConcurrentHashMap

/**
 * Only unresolved rows with a concrete money event may prompt or badge. New
 * senders, unfamiliar formats and amount-bearing non-financial copy stay in
 * Review's Unclear filter for manual inspection but never count as actionable.
 */
fun ReviewGuessKind.isActionableReviewKind(): Boolean = when (this) {
    ReviewGuessKind.TXN_SPEND,
    ReviewGuessKind.TXN_INCOME,
    ReviewGuessKind.BILL,
    ReviewGuessKind.UPCOMING,
    -> true
    ReviewGuessKind.UNCLEAR,
    ReviewGuessKind.NOT_TXN,
    -> false
}

private const val MAX_REVIEW_TRIAGE_CACHE = 100_000

private data class CachedReviewGuess(val senderHash: Int, val bodyHash: Int, val kind: ReviewGuessKind)

private val reviewGuessKindCache = ConcurrentHashMap<String, CachedReviewGuess>()

internal fun clearReviewTriageCache() {
    reviewGuessKindCache.clear()
}

private fun cachedReviewKind(row: NeedsReviewEntity): ReviewGuessKind {
    val senderHash = row.sender.hashCode()
    val bodyHash = row.body.hashCode()
    reviewGuessKindCache[row.smsFingerprint]?.let { entry ->
        if (entry.senderHash == senderHash && entry.bodyHash == bodyHash) return entry.kind
    }
    val kind = inferReviewSuggestion(row.sender, row.body).kind
    if (reviewGuessKindCache.size < MAX_REVIEW_TRIAGE_CACHE) {
        reviewGuessKindCache[row.smsFingerprint] = CachedReviewGuess(senderHash, bodyHash, kind)
    }
    return kind
}

internal fun reviewGuessKind(row: NeedsReviewEntity): ReviewGuessKind = cachedReviewKind(row)

/** Pending actionable review rows in their original order. */
fun actionableReviewItems(rows: List<NeedsReviewEntity>): List<NeedsReviewEntity> = rows.filter {
    !it.dismissed && reviewGuessKind(it).isActionableReviewKind()
}
