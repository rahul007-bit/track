package app.track.core.parser

import java.util.Locale

sealed interface MailAuthResult {
    data class Passed(val method: String) : MailAuthResult
    data class Rejected(val reason: String) : MailAuthResult
}

/**
 * Checks Gmail's own Authentication-Results header against the From domain. Only the
 * topmost Authentication-Results header is trusted: a message may carry forged extra
 * headers further down, and they are ignored.
 */
object MailAuth {
    const val GMAIL_AUTHSERV_ID = "mx.google.com"

    private val whitespace = Regex("\\s+")
    private val commentLoop = Regex("\\([^()]*\\)")

    fun check(fromHeader: String?, authenticationResultsHeaders: List<String>): MailAuthResult {
        val from = MailSenders.parseFrom(fromHeader)
            ?: return MailAuthResult.Rejected("missing_from")
        val topmost = authenticationResultsHeaders.firstOrNull()?.trim().orEmpty()
        if (topmost.isEmpty()) return MailAuthResult.Rejected("missing_auth_results")
        val unfolded = whitespace.replace(topmost.replace("\r", " ").replace("\n", " "), " ").trim()
        val authservId = unfolded.substringBefore(';').trim().lowercase(Locale.ENGLISH)
        if (authservId != GMAIL_AUTHSERV_ID) return MailAuthResult.Rejected("not_gmail")
        val clauses = splitClauses(unfolded.substringAfter(';', ""))
        var sawDkimPass = false
        for (rawClause in clauses) {
            val clause = stripComments(rawClause).trim()
            if (clause.isEmpty()) continue
            val tokens = clause.split(whitespace).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) continue
            val first = tokens.first()
            val eq = first.indexOf('=')
            if (eq <= 0) continue
            val method = first.substring(0, eq).lowercase(Locale.ENGLISH)
            val result = first.substring(eq + 1).lowercase(Locale.ENGLISH)
            val params = parseParams(tokens.drop(1))
            when (method) {
                "dmarc" -> {
                    if (result != "pass") continue
                    val headerFrom = params["header.from"]?.let(::domainOf)
                    if (headerFrom != null && !aligned(headerFrom, from.domain)) continue
                    return MailAuthResult.Passed("dmarc")
                }
                "dkim" -> {
                    if (result != "pass") continue
                    sawDkimPass = true
                    val signingDomain = (params["header.d"] ?: params["header.i"] ?: params["d"] ?: params["i"])
                        ?.let(::domainOf)
                        ?: continue
                    if (aligned(signingDomain, from.domain)) return MailAuthResult.Passed("dkim")
                }
            }
        }
        return MailAuthResult.Rejected(
            when {
                sawDkimPass -> "dkim_unaligned"
                else -> "not_authenticated"
            },
        )
    }

    private fun splitClauses(text: String): List<String> {
        val result = ArrayList<String>()
        val current = StringBuilder()
        var depth = 0
        for (ch in text) {
            when (ch) {
                '(' -> {
                    depth++
                    current.append(ch)
                }
                ')' -> {
                    if (depth > 0) depth--
                    current.append(ch)
                }
                ';' -> if (depth == 0) {
                    result += current.toString()
                    current.setLength(0)
                } else {
                    current.append(ch)
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) result += current.toString()
        return result
    }

    private fun stripComments(raw: String): String {
        var text = raw
        while (true) {
            val next = commentLoop.replace(text, " ")
            if (next == text) return text
            text = next
        }
    }

    private fun parseParams(tokens: List<String>): Map<String, String> {
        val params = HashMap<String, String>()
        for (token in tokens) {
            val eq = token.indexOf('=')
            if (eq <= 0) continue
            val key = token.substring(0, eq).lowercase(Locale.ENGLISH)
            val value = token.substring(eq + 1).trim('"').trim()
            if (key.isNotEmpty() && value.isNotEmpty()) params[key] = value
        }
        return params
    }

    private fun domainOf(raw: String): String? {
        val clean = raw.trim().trim('"').trimStart('@')
        val domain = if ('@' in clean) clean.substringAfterLast('@') else clean
        return MailSenders.normalizeDomain(domain)
    }

    private fun aligned(a: String, b: String): Boolean =
        a == b || a.endsWith(".$b") || b.endsWith(".$a")
}
