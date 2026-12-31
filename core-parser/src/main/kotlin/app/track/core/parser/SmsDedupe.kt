package app.track.core.parser

import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class DuplicateCriterion {
    SAME_REF,
    PHONE_PE_TXN_ID,
    CROSS_SENDER_SHORT,
    CROSS_SENDER_DAY_TOKEN,
    SAME_SENDER_SHORT_TOKEN,
}

/** One SMS record as seen by dedupe; deliberately independent of Room/Android. */
data class SmsIdentity(
    val sender: String,
    val body: String,
    val smsTimeMs: Long,
)

/**
 * Content-level dedupe for SMS delivered more than once across DLT routes or
 * scans. Identical bodies can also be genuinely separate events (two equal
 * DDS credits or UPI receipts), so identical text alone is never enough:
 * - the same concrete transaction/order reference within 24h means one event;
 * - PhonePe receipts sharing a txn id are one event even if wording differs;
 * - a different sender ID within 10 minutes is a route redelivery;
 * - identical bodies with a balance/clock-time token are one event on the same
 *   day across sender IDs, or within 10 minutes for the same sender;
 * - same-sender token-less repeats (or repeats hours apart) stay separate
 *   unless they share a reference.
 */
object SmsDedupe {
    const val SHORT_WINDOW_MS = 10 * 60_000L
    const val SAME_REF_WINDOW_MS = 24 * 60 * 60_000L

    private val whitespaceRegex = Regex("\\s+")

    fun normalizedBody(body: String): String =
        whitespaceRegex.replace(
            RulesEngine.normalize(body).lowercase(),
            " ",
        ).trim()

    fun bodyHash(body: String): String {
        val phonePeIds = phonePeTxnIds(body)
        // PhonePe receipts share one event key across their old/new template wording.
        if (phonePeIds.isNotEmpty()) return "phonepe:" + phonePeIds.sorted().joinToString(",")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(normalizedBody(body).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private val refPatterns = listOf(
        Regex("""\bT\d{10,}\b"""),
        Regex("""\bUPI\s*Ref(?:erence)?(?:\.?\s*No\.?)?\s*[:\-]?\s*([A-Za-z0-9]*\d[A-Za-z0-9]{5,})""", RegexOption.IGNORE_CASE),
        Regex("""\bIMPS\s*Ref(?:\.?\s*No\.?)?\s*[:\-]?\s*([A-Za-z0-9]*\d[A-Za-z0-9]{5,})""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:txn|transaction|trxn)\s*(?:id|no\.?|#)?\s*[:\-]?\s*((?=[A-Za-z0-9]*\d)[A-Za-z0-9]{6,})""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:UTR|RRN|UMRN|ARN)\s*(?:no\.?|#|:)?\s*([A-Za-z0-9]*\d[A-Za-z0-9]{4,})""", RegexOption.IGNORE_CASE),
        Regex("""\bRef\.?\s*(?:No\.?|#|:|-)?\s*([A-Za-z0-9][A-Za-z0-9/_\-]{4,})""", RegexOption.IGNORE_CASE),
        Regex("""\b(IFT/PB\d+)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bAWB\s*(?:no\.?|#|:)?\s*(\d{6,})""", RegexOption.IGNORE_CASE),
        Regex("""\border\s*(?:id|no\.?|#)\s*[:#\-]?\s*((?=[A-Za-z0-9\-]*\d)[A-Za-z0-9\-]{5,})""", RegexOption.IGNORE_CASE),
        Regex("""\b((?:NEFT|IMPS|RTGS|EDC|UPI)/[A-Za-z0-9][A-Za-z0-9/\-]{4,})""", RegexOption.IGNORE_CASE),
    )

    private val balanceRegex = Regex(
        """\b(?:avl|avbl|available|current|closing|combined|updated|total|account|a/c|acc)\.?\s*bal(?:ance)?\b[^.]{0,35}?(?:rs\.?|inr|₹)?\s*[\d,]+(?:\.\d{1,2})?""" +
            """|\bbal(?:ance)?\s*(?:is|:|-)?\s*(?:rs\.?|inr|₹)\s*[\d,]+(?:\.\d{1,2})?""" +
            """|\b(?:rs\.?|inr|₹)\s*[\d,]+(?:\.\d{1,2})?\s*(?:cr|dr)?\s*(?:is\s+the\s+)?(?:avl|available|current|closing|combined)?\s*bal(?:ance)?\b""",
        RegexOption.IGNORE_CASE,
    )

    private val clockTimeRegex = Regex(
        """(?<!\d)\d{1,2}:\d{2}(?::\d{2})?(?!\d)\s*(?:am|pm|ist|hrs?)?\b""",
        RegexOption.IGNORE_CASE,
    )

    private val phonePeTxnRegex = Regex("""\bT\d{10,}\b""", RegexOption.IGNORE_CASE)
    private val phonePeWordRegex = Regex("""\bphonepe\b""", RegexOption.IGNORE_CASE)

    /** PhonePe transaction ids only for messages that actually mention PhonePe. */
    fun phonePeTxnIds(body: String): Set<String> {
        if (!phonePeWordRegex.containsMatchIn(body)) return emptySet()
        return phonePeTxnRegex.findAll(body).mapTo(HashSet()) { it.value.uppercase() }
    }

    fun refsOf(body: String): Set<String> {
        val refs = HashSet<String>()
        for (pattern in refPatterns) {
            for (match in pattern.findAll(body)) {
                val raw = match.groupValues.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: match.value
                val cleaned = raw.replace(whitespaceRegex, "").uppercase().trimEnd('.', ',', ';', '/')
                if (cleaned.length >= 5 && cleaned.any { it.isDigit() }) {
                    refs += cleaned
                }
            }
        }
        return refs
    }

    fun hasDistinguishingToken(body: String): Boolean =
        refsOf(body).isNotEmpty() || balanceRegex.containsMatchIn(body) || clockTimeRegex.containsMatchIn(body)

    private fun localDay(smsTimeMs: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(smsTimeMs).atZone(zone).toLocalDate()

    fun duplicateCriterion(
        first: SmsIdentity,
        second: SmsIdentity,
        zone: ZoneId = ZoneId.systemDefault(),
    ): DuplicateCriterion? {
        if (normalizedBody(first.body) != normalizedBody(second.body)) {
            val firstPe = phonePeTxnIds(first.body)
            val secondPe = phonePeTxnIds(second.body)
            return if (firstPe.isNotEmpty() && firstPe.any { it in secondPe }) {
                DuplicateCriterion.PHONE_PE_TXN_ID
            } else {
                null
            }
        }
        val deltaMs = kotlin.math.abs(first.smsTimeMs - second.smsTimeMs)
        val firstRefs = refsOf(first.body)
        val secondRefs = refsOf(second.body)
        if (firstRefs.isNotEmpty() && firstRefs.any { it in secondRefs } && deltaMs <= SAME_REF_WINDOW_MS) {
            return DuplicateCriterion.SAME_REF
        }
        val sameSender = first.sender.trim().equals(second.sender.trim(), ignoreCase = true)
        val token = hasDistinguishingToken(first.body)
        if (!sameSender) {
            if (deltaMs <= SHORT_WINDOW_MS) return DuplicateCriterion.CROSS_SENDER_SHORT
            if (token && localDay(first.smsTimeMs, zone) == localDay(second.smsTimeMs, zone)) {
                return DuplicateCriterion.CROSS_SENDER_DAY_TOKEN
            }
            return null
        }
        return if (token && deltaMs <= SHORT_WINDOW_MS) DuplicateCriterion.SAME_SENDER_SHORT_TOKEN else null
    }

    fun isDuplicate(
        first: SmsIdentity,
        second: SmsIdentity,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean = duplicateCriterion(first, second, zone) != null
}
