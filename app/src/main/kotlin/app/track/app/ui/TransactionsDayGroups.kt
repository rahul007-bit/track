package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.LinkKinds
import app.track.core.parser.Paise
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class TransactionDayGroup(
    val date: LocalDate,
    val spendsPaise: Paise,
    val inflowPaise: Paise,
    val transactions: List<TransactionEntity>,
)

/**
 * Splits the visible ledger rows into calendar days in [zone], newest day first.
 * Each day's totals come from [summarizeTransactionsBreakdown] so refunds, linked
 * offsets and excluded rows match the month summary. Duplicate notices are alerts,
 * not ledger rows, and are left out of both the groups and the totals.
 */
fun groupTransactionsByDay(
    transactions: List<TransactionEntity>,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>> = emptyMap(),
    paidTransactionIds: Set<Long> = emptySet(),
    zone: ZoneId = ZoneId.systemDefault(),
    daysAscending: Boolean = false,
    excludedTransactionIds: Set<Long> = emptySet(),
    businessTransactionIds: Set<Long> = emptySet(),
    excludedRefundParentIds: Set<Long> = emptySet(),
): List<TransactionDayGroup> {
    val byDay = LinkedHashMap<LocalDate, MutableList<TransactionEntity>>()
    for (tx in transactions) {
        if (tx.linkKind == LinkKinds.DUPLICATE_NOTICE) continue
        val day = Instant.ofEpochMilli(tx.dateMs).atZone(zone).toLocalDate()
        byDay.getOrPut(day) { mutableListOf() }.add(tx)
    }
    val orderedDays = if (daysAscending) {
        byDay.entries.sortedBy { it.key }
    } else {
        byDay.entries.sortedByDescending { it.key }
    }
    val excludedParents = excludedRefundParentIds +
        businessTransactionIds +
        computeExcludedRefundParentIds(transactions, linkedChildrenByParentId)
    return orderedDays
        .map { (day, items) ->
            val summary = summarizeTransactionsBreakdown(
                items = items,
                linkedChildrenByParentId = linkedChildrenByParentId,
                paidTransactionIds = paidTransactionIds,
                excludedTransactionIds = excludedTransactionIds + businessTransactionIds,
                excludedRefundParentIds = excludedParents,
            ).summary
            TransactionDayGroup(
                date = day,
                spendsPaise = summary.spendsPaise,
                inflowPaise = summary.incomePaise + summary.creditsPaise,
                transactions = items,
            )
        }
}

private val dayHeaderDateFmt = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
private val dayHeaderDateYearFmt = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH)

fun formatDayHeaderLabel(
    date: LocalDate,
    today: LocalDate = LocalDate.now(),
): String = when (date) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> date.format(if (date.year == today.year) dayHeaderDateFmt else dayHeaderDateYearFmt)
}
