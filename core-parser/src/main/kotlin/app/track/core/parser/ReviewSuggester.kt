package app.track.core.parser

enum class ReviewSuggestionKind {
    SPEND,
    INCOME,
    BILL,
    UPCOMING,
    UNCLEAR,
    NOT_TXN,
}

data class ReviewSuggestion(
    val kind: ReviewSuggestionKind,
    val amountPaise: Paise?,
)

/**
 * Offline guess for a review-queue SMS. Only suggests a money event when the
 * message carries an explicit amount; without one the row stays [Unclear] so
 * booking confirmations, feedback requests and balance statements are never
 * mistaken for spends or bills. Triage wins over every other cue.
 */
object ReviewSuggester {

    private val amountRegex = Regex(
        """(?:rs\.?|inr|₹)\s*([0-9][0-9,]*(?:\.\d{1,2})?)""",
        RegexOption.IGNORE_CASE,
    )
    private val billCueRegex = Regex(
        """\b(bill|amount\s+due|total\s+due|min(?:imum)?\s+due|due\s+date|statement|invoice|electricity|emi|overdue)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val upcomingCueRegex = Regex(
        """\b(will\s+be\s+(?:debited|deducted)|scheduled\s+(?:for|on)|upcoming\s+(?:debit|payment))\b""",
        RegexOption.IGNORE_CASE,
    )
    private val incomeCueRegex = Regex(
        """\b(credited|received|refund|cashback|reversed|deposited)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val spendCueRegex = Regex(
        """\b(debited|debit|spent|paid|withdrawn|transferred|purchase|deducted|sent)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val convertToEmiOfferRegex = Regex(
        """\bconvert\b[\s\S]{0,60}?\bto\s+(?:flexi\s+)?emis?\b""",
        RegexOption.IGNORE_CASE,
    )
    private val hardBillCueRegex = Regex(
        """\b(bill|amount\s+due|total\s+due|min(?:imum)?\s+due|due\s+date|statement|invoice|electricity|overdue)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val dueWordRegex = Regex("""\b(?:due|overdue)\b""", RegexOption.IGNORE_CASE)

    /**
     * True when [suggest] would return BILL or UPCOMING for an amount-bearing
     * reminder the Home Bills & alerts section consumes from pending review
     * rows. Triage never auto-dismisses these.
     */
    internal fun isProtectedDueReminder(clean: String): Boolean {
        amountRegex.find(clean)?.groupValues?.getOrNull(1)
            ?.let { RulesEngine.parsePaise(it) } ?: return false
        if (upcomingCueRegex.containsMatchIn(clean)) return true
        val isSpendWithEmiOffer = spendCueRegex.containsMatchIn(clean) &&
            convertToEmiOfferRegex.containsMatchIn(clean) &&
            !hardBillCueRegex.containsMatchIn(clean)
        if (isSpendWithEmiOffer) return false
        return billCueRegex.containsMatchIn(clean) && dueWordRegex.containsMatchIn(clean)
    }

    fun suggest(body: String): ReviewSuggestion = suggest(sender = null, body = body)

    fun suggest(sender: String?, body: String): ReviewSuggestion {
        val clean = RulesEngine.normalize(body)
        if (SmsTriage.isNonTransaction(sender, clean)) {
            return ReviewSuggestion(ReviewSuggestionKind.NOT_TXN, null)
        }

        val amountPaise = amountRegex.find(clean)
            ?.groupValues
            ?.getOrNull(1)
            ?.let { RulesEngine.parsePaise(it) }
            ?: return ReviewSuggestion(ReviewSuggestionKind.UNCLEAR, null)

        val isSpendWithEmiOffer = spendCueRegex.containsMatchIn(clean) &&
            convertToEmiOfferRegex.containsMatchIn(clean) &&
            !hardBillCueRegex.containsMatchIn(clean)
        val kind = when {
            upcomingCueRegex.containsMatchIn(clean) -> ReviewSuggestionKind.UPCOMING
            !isSpendWithEmiOffer && billCueRegex.containsMatchIn(clean) -> ReviewSuggestionKind.BILL
            incomeCueRegex.containsMatchIn(clean) && !spendCueRegex.containsMatchIn(clean) ->
                ReviewSuggestionKind.INCOME
            spendCueRegex.containsMatchIn(clean) -> ReviewSuggestionKind.SPEND
            else -> ReviewSuggestionKind.UNCLEAR
        }
        return ReviewSuggestion(kind, amountPaise)
    }
}
