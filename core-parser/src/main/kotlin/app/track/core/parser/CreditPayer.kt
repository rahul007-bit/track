package app.track.core.parser

import java.util.Locale

/**
 * Extracts a stable payer name from credit Info fields such as
 * `INF*INFT*012345678901*ACME T`. The last segment after the rail codes and
 * changing reference is the payer; cash-withdrawal reversals and values
 * without a reference segment are rejected.
 */
object CreditPayer {
    private val infoField = Regex("""(?i)\bInfo\s+([^.\n]+)""")
    private val cashRegex = Regex("""(?i)\b(?:cash\s*wdl|cash\s*withdrawal|wdl|withdrawal|atm)\b""")
    private val digitRun = Regex("""\d+""")
    private val railCodes = setOf(
        "INF", "INFT", "NEFT", "IMPS", "RTGS", "CMS", "UPI", "NFS", "MMFS",
        "MMT", "ATM", "POS", "VISA", "NETB", "TRF", "TFR", "MBK",
    )
    private val whitespace = Regex("""\s+""")

    fun payerFromInfo(info: String?): String? {
        val raw = info?.trim()?.trimEnd('.') ?: return null
        if (raw.isEmpty()) return null
        if (cashRegex.containsMatchIn(raw)) return null
        if ('*' !in raw) return null
        val segments = raw.split('*').map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.size < 2) return null
        val last = segments.last()
        if (last.length < 2 || !last.any(Char::isLetter)) return null
        if (last.uppercase(Locale.ENGLISH) in railCodes) return null
        if (last.all { it.isDigit() || it == '-' || it == '/' }) return null
        val prefix = segments.dropLast(1)
        if (prefix.none { segment -> digitRun.containsMatchIn(segment) && segment.count(Char::isDigit) >= 3 }) {
            return null
        }
        return whitespace.replace(last, " ").trim()
    }

    fun payerFromBody(body: String?): String? {
        val text = body?.let(RulesEngine::normalize) ?: return null
        val match = infoField.find(text) ?: return null
        return payerFromInfo(match.groupValues[1])
    }
}
