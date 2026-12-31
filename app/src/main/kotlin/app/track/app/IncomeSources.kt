package app.track.app

import app.track.core.parser.Categories
import app.track.core.parser.RegularIncomeCandidate
import app.track.core.parser.RegularIncomeDetector
import app.track.core.parser.RegularIncomeRow
import java.time.ZoneId

object IncomeSourceLabels {
    const val SALARY = "salary"
    const val FAMILY = "family"
    const val RENT = "rent"
    const val PAYOUT = "payout"
    const val NOT_INCOME = "not_income"
    const val SNOOZE_MS = 14L * 24L * 60L * 60L * 1000L

    val answerable: List<String> = listOf(SALARY, FAMILY, RENT, PAYOUT, NOT_INCOME)

    fun display(label: String): String = when (label) {
        SALARY -> "Salary"
        FAMILY -> "Family"
        RENT -> "Rent"
        PAYOUT -> "Freelance/payout"
        NOT_INCOME -> "Not income"
        else -> label
    }
}

internal fun TransactionEntity.toRegularIncomeRow(): RegularIncomeRow = RegularIncomeRow(
    id = id,
    amountPaise = amountPaise,
    dateMs = dateMs,
    transactionType = transactionType,
    transactionCategory = transactionCategory,
    category = category,
    pos = pos,
    entry = entry,
    pan = pan,
    linkKind = linkKind,
    linkedTxnId = linkedTxnId,
)

private val longDigitRunRegex = Regex("""\d{9,}""")
private val whitespaceRunRegex = Regex("""\s+""")
private val trailingPunctuationRegex = Regex("""[\s.,;:\-–—]+$""")

/** Masks account-number digit runs in a payer name and trims trailing punctuation. */
internal fun maskAccountNumbersInName(raw: String): String =
    longDigitRunRegex.replace(raw) { match -> "••" + match.value.takeLast(4) }
        .replace(whitespaceRunRegex, " ")
        .replace(trailingPunctuationRegex, "")
        .trim()

private fun regularIncomeScope(
    transactions: List<TransactionEntity>,
    businessTxnIds: Set<Long>,
): List<TransactionEntity> = transactions.filter {
    it.smsType == "transaction" && it.id !in businessTxnIds
}

private fun mirrorIndexFor(scoped: List<TransactionEntity>): RegularIncomeDetector.MirrorIndex =
    RegularIncomeDetector.MirrorIndex(scoped.map { it.toRegularIncomeRow() })

internal fun isRegularIncomeCredit(
    tx: TransactionEntity,
    mirrors: RegularIncomeDetector.MirrorIndex,
): Boolean = RegularIncomeDetector.isEligibleCredit(tx.toRegularIncomeRow(), mirrors)

internal fun detectRegularIncomeCandidates(
    transactions: List<TransactionEntity>,
    businessTxnIds: Set<Long> = emptySet(),
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): List<RegularIncomeCandidate> {
    val rows = regularIncomeScope(transactions, businessTxnIds).map { it.toRegularIncomeRow() }
    return RegularIncomeDetector.detect(rows, nowMs = nowMs, zone = zone)
}

internal fun currentRegularIncomeCandidate(
    candidates: List<RegularIncomeCandidate>,
    sources: List<IncomeSourceEntity>,
    nowMs: Long = System.currentTimeMillis(),
): RegularIncomeCandidate? {
    if (candidates.isEmpty()) return null
    val byKey = sources.associateBy { it.payerKey }
    return candidates.firstOrNull { candidate ->
        val source = byKey[candidate.payerKey]
        when {
            source == null -> true
            source.label != null -> false
            source.snoozedUntilMs == null -> true
            else -> nowMs >= source.snoozedUntilMs
        }
    }
}

internal fun incomeCreditIds(
    transactions: List<TransactionEntity>,
    businessTxnIds: Set<Long>,
    payerKey: String,
): List<Long> {
    val scoped = regularIncomeScope(transactions, businessTxnIds)
    val mirrors = mirrorIndexFor(scoped)
    return scoped.asSequence()
        .filter { Categories.merchantKey(it.pos) == payerKey }
        .filter { isRegularIncomeCredit(it, mirrors) }
        .map { it.id }
        .toList()
}

internal fun regularIncomeCreditIds(
    transactions: List<TransactionEntity>,
    businessTxnIds: Set<Long> = emptySet(),
): Set<Long> {
    val scoped = regularIncomeScope(transactions, businessTxnIds)
    val mirrors = mirrorIndexFor(scoped)
    return scoped.asSequence()
        .filter { isRegularIncomeCredit(it, mirrors) }
        .mapTo(HashSet()) { it.id }
}

internal fun incomeSourcesSummary(sources: List<IncomeSourceEntity>): String {
    val answered = sources.count { it.label != null }
    return when (answered) {
        0 -> "None yet"
        1 -> "1 payer"
        else -> "$answered payers"
    }
}

internal fun incomeSourceDetailLine(label: String): String =
    "Regular income: ${IncomeSourceLabels.display(label)}"
