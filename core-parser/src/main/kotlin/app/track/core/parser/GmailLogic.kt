package app.track.core.parser

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object GmailQuery {
    private val dateFormat = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.ENGLISH)
    const val MAX_QUERY_CHARS = 1400

    fun formatDate(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).format(dateFormat)

    fun fromSenders(
        senders: List<MailSender>,
        afterEpochDay: Long,
        maxChars: Int = MAX_QUERY_CHARS,
    ): List<String> {
        val terms = senders.flatMap { it.addresses + it.domains }.distinct()
        if (terms.isEmpty()) return emptyList()
        val suffix = " after:${formatDate(afterEpochDay)}"
        val queries = ArrayList<String>()
        val current = StringBuilder()
        var currentTerms = 0
        for (term in terms) {
            val addition = if (currentTerms == 0) term else " OR $term"
            val candidateLength = "from:()".length + current.length + addition.length + suffix.length
            if (currentTerms > 0 && candidateLength > maxChars) {
                queries += "from:($current)$suffix"
                current.setLength(0)
                currentTerms = 0
            }
            if (currentTerms == 0) current.append(term) else current.append(" OR ").append(term)
            currentTerms++
        }
        if (currentTerms > 0) queries += "from:($current)$suffix"
        return queries
    }

    fun suggestionQuery(afterEpochDay: Long): String =
        "after:${formatDate(afterEpochDay)} " +
            "subject:(debited OR credited OR spent OR paid OR payment OR transaction OR refund OR withdrawn OR purchase OR alert OR receipt)"
}

enum class GmailSyncMode { FULL_30_DAYS, HISTORY, DATE_SEARCH }

data class GmailSyncPlan(
    val mode: GmailSyncMode,
    val historyId: String?,
    val afterEpochDay: Long,
)

object GmailSync {
    const val INITIAL_DAYS = 30L

    fun plan(
        historyId: String?,
        activeSenderSignature: String,
        lastSenderSignature: String?,
        lastSearchEpochDay: Long?,
        todayEpochDay: Long,
    ): GmailSyncPlan {
        val storedHistory = historyId?.trim()?.takeIf { it.isNotEmpty() }
        if (storedHistory == null || lastSenderSignature != activeSenderSignature) {
            return GmailSyncPlan(
                mode = GmailSyncMode.FULL_30_DAYS,
                historyId = null,
                afterEpochDay = todayEpochDay - INITIAL_DAYS,
            )
        }
        return GmailSyncPlan(
            mode = GmailSyncMode.HISTORY,
            historyId = storedHistory,
            afterEpochDay = lastSearchEpochDay ?: (todayEpochDay - INITIAL_DAYS),
        )
    }

    /** users.history expired (404): fall back to a date search with one day of overlap. */
    fun afterHistoryExpired(lastSearchEpochDay: Long?, todayEpochDay: Long): Long =
        (lastSearchEpochDay ?: (todayEpochDay - INITIAL_DAYS)) - 1L

    fun afterIncrementalSearch(lastSearchEpochDay: Long?, todayEpochDay: Long): Long =
        (lastSearchEpochDay ?: (todayEpochDay - INITIAL_DAYS)) - 1L
}

object GmailBackoff {
    const val MAX_ATTEMPTS = 4
    const val MAX_DELAY_MS = 30_000L

    private val reasonField = Regex("\"reason\"\\s*:\\s*\"([A-Za-z_]+)\"")

    fun shouldRetryStatus(status: Int, reason: String? = null): Boolean =
        status == 429 || status in 500..599 || isRateLimit(status, reason)

    /** Gmail reports some rate limits as 403. */
    fun isRateLimit(status: Int, reason: String?): Boolean =
        status == 403 && reason != null && reason.contains("limit", ignoreCase = true)

    fun errorReason(body: String): String? = reasonField.find(body)?.groupValues?.get(1)

    fun delayMs(attempt: Int, retryAfterSec: Long? = null): Long {
        val exponent = attempt.coerceIn(0, 6)
        val exponential = 500L shl exponent
        val retryAfter = retryAfterSec?.let { it.coerceAtLeast(0L) * 1000L } ?: 0L
        return minOf(MAX_DELAY_MS, maxOf(exponential, retryAfter))
    }
}

object GmailThrottle {
    const val RESUME_COOLDOWN_MS = 5L * 60_000L
    const val NOTIFICATION_DEBOUNCE_MS = 2_500L
    const val SUGGESTION_INTERVAL_MS = 12L * 60L * 60_000L
    const val SUGGESTION_DAYS = 30L

    fun shouldRequestOnResume(
        lastRequestMs: Long,
        nowMs: Long,
        cooldownMs: Long = RESUME_COOLDOWN_MS,
    ): Boolean = lastRequestMs <= 0L || nowMs - lastRequestMs >= cooldownMs

    fun shouldRunSuggestions(
        enabled: Boolean,
        lastCheckMs: Long,
        nowMs: Long,
        intervalMs: Long = SUGGESTION_INTERVAL_MS,
    ): Boolean = enabled && (lastCheckMs <= 0L || nowMs - lastCheckMs >= intervalMs)

    fun shouldNotifyReconnect(needsReconnect: Boolean, alreadyNotified: Boolean): Boolean =
        needsReconnect && !alreadyNotified
}

object GmailSuggestionFilter {
    private val paymentSubject = Regex(
        """(?i)\b(?:debited|credited|debit|credit|spent|paid|payment|transaction|txn|refund|withdrawn|withdrawal|purchase|charged|deposit|deposited|alert|receipt)\b""",
    )
    private val whitespace = Regex("\\s+")

    fun isPaymentLikeSubject(subject: String): Boolean = paymentSubject.containsMatchIn(subject)

    fun suggestionFor(
        fromHeader: String?,
        subject: String,
        existingSenders: List<MailSender>,
        dismissedKeys: Set<String>,
    ): GmailSuggestionState? {
        if (!isPaymentLikeSubject(subject)) return null
        val from = MailSenders.parseFrom(fromHeader) ?: return null
        if (MailSenders.matchingSender(from, existingSenders) != null) return null
        val freeMail = MailSenders.isFreeMailDomain(from.domain)
        val key = if (freeMail) from.address else from.domain
        if (key in dismissedKeys) return null
        val display = from.displayName.replace(whitespace, " ").trim()
        val label = if (display.isEmpty() || display.contains('@') || display.length > 60) {
            if (freeMail) from.address else from.domain
        } else {
            "${display.take(40)} (${if (freeMail) from.address else from.domain})"
        }
        return GmailSuggestionState(key = key, label = label, count = 1)
    }

    fun merge(
        existing: List<GmailSuggestionState>,
        incoming: List<GmailSuggestionState>,
        nowMs: Long,
        limit: Int = 20,
    ): List<GmailSuggestionState> {
        val merged = LinkedHashMap<String, GmailSuggestionState>()
        for (item in existing + incoming) {
            val previous = merged[item.key]
            merged[item.key] = if (previous == null) {
                item.copy(lastSeenMs = if (item.lastSeenMs > 0L) item.lastSeenMs else nowMs)
            } else {
                previous.copy(
                    label = previous.label.ifEmpty { item.label },
                    count = previous.count + item.count,
                    lastSeenMs = maxOf(previous.lastSeenMs, nowMs),
                )
            }
        }
        return merged.values.sortedWith(
            compareByDescending<GmailSuggestionState> { it.count }
                .thenByDescending { it.lastSeenMs }
                .thenBy { it.key },
        ).take(limit)
    }
}
