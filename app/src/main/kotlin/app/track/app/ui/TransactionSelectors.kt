package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

enum class TxFilter(val label: String) {
    ALL("All"),
    SPENDS("Spends"),
    CREDITS("Credits"),
    INCOME("Income"),
    TRANSFERS("Transfers"),
    BILLS("Bills"),
}

internal val hiddenBaseLedgerLinkKinds = setOf(
    LinkKinds.UNCONFIRMED_RESOLVED,
    LinkKinds.DUPLICATE_NOTICE,
    LinkKinds.BILL_SETTLED,
    LinkKinds.BILL_CONFIRMATION,
    LinkKinds.WALLET_TOPUP,
    LinkKinds.SETTLEMENT,
)

fun isBaseLedgerTransaction(tx: TransactionEntity): Boolean =
    tx.linkKind !in hiddenBaseLedgerLinkKinds

fun dateAndAccountFilteredTransactions(
    transactions: List<TransactionEntity>,
    activeMonth: YearMonth,
    dateFilter: DateFilter = DateFilter.None,
    showAllMonths: Boolean = false,
    selectedAccounts: Set<AccountFilterOption> = emptySet(),
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
): List<TransactionEntity> {
    val last7DaysStartMs = today.minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
    val last30DaysStartMs = today.minusDays(30).atStartOfDay(zone).toInstant().toEpochMilli()
    return transactions.filter { tx ->
        if (!isBaseLedgerTransaction(tx)) return@filter false
        val dateMatches = when (dateFilter) {
            DateFilter.None -> showAllMonths || yearMonthOf(tx.dateMs, zone) == activeMonth
            DateFilter.Last7Days -> tx.dateMs >= last7DaysStartMs
            DateFilter.Last30Days -> tx.dateMs >= last30DaysStartMs
            is DateFilter.Custom -> tx.dateMs in dateFilter.startMs..dateFilter.endMs
        }
        val accountMatches = selectedAccounts.isEmpty() || selectedAccounts.any { it.matches(tx) }
        dateMatches && accountMatches
    }
}

fun categorySearchAndTypeFilteredTransactions(
    transactions: List<TransactionEntity>,
    selectedTypeFilter: TxFilter = TxFilter.ALL,
    selectedCategory: String? = null,
    query: String = "",
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>> = emptyMap(),
    zone: ZoneId = ZoneId.systemDefault(),
    sort: TransactionSort = TransactionSort.NEWEST_FIRST,
): List<TransactionEntity> {
    val categoryFiltered = if (selectedCategory == null) {
        transactions
    } else {
        transactions.filter { tx ->
            isCountedAsSpend(tx) &&
                (tx.category?.takeIf { it.isNotBlank() } ?: Categories.UNCATEGORIZED) == selectedCategory
        }
    }
    val searched = if (query.isBlank()) {
        categoryFiltered
    } else {
        categoryFiltered.filter { tx ->
            val category = tx.category?.takeIf { it.isNotBlank() }
            tx.pos?.contains(query, ignoreCase = true) == true ||
                tx.note?.contains(query, ignoreCase = true) == true ||
                tx.entry.contains(query, ignoreCase = true) ||
                tx.body.contains(query, ignoreCase = true) ||
                tx.sender.contains(query, ignoreCase = true) ||
                category?.contains(query, ignoreCase = true) == true ||
                (category == null && Categories.UNCATEGORIZED.contains(query, ignoreCase = true)) ||
                linkedChildrenByParentId[tx.id].orEmpty().any { child ->
                    child.pos?.contains(query, ignoreCase = true) == true ||
                        child.entry.contains(query, ignoreCase = true)
                }
        }
    }
    val typeFiltered = when (selectedTypeFilter) {
        TxFilter.ALL -> searched
        TxFilter.SPENDS -> searched.filter { classifyTx(it) == TxKind.SPEND }
        TxFilter.CREDITS -> searched.filter { classifyTx(it) == TxKind.CREDIT }
        TxFilter.INCOME -> searched.filter { classifyTx(it) == TxKind.INCOME }
        TxFilter.TRANSFERS -> searched.filter {
            classifyTx(it) == TxKind.TRANSFER || it.category == Categories.TRANSFERS
        }
        TxFilter.BILLS -> searched.filter { tx ->
            classifyTx(tx) == TxKind.BILL || linkedChildrenByParentId[tx.id].orEmpty().any {
                it.linkKind == LinkKinds.BILL_CONFIRMATION || it.linkKind == LinkKinds.BILL_SETTLED
            }
        }
    }
    return sortTransactions(typeFiltered, sort, zone)
}

fun recentTransactions(
    transactions: List<TransactionEntity>,
    limit: Int = 5,
    zone: ZoneId = ZoneId.systemDefault(),
): List<TransactionEntity> {
    require(limit > 0) { "limit must be greater than zero" }
    val linkedCardRepaymentTargets = transactions
        .asSequence()
        .filter { it.linkKind == LinkKinds.CARD_REPAYMENT }
        .mapNotNull { it.linkedTxnId }
        .toHashSet()
    val filtered = transactions.filter { tx ->
        isBaseLedgerTransaction(tx) &&
            tx.smsType != "statement" &&
            tx.transactionCategory != "upcoming" &&
            !(tx.transactionType == "card_bill_payment" && tx.id in linkedCardRepaymentTargets)
    }
    return sortTransactionsNewestFirst(filtered, zone).take(limit)
}

fun linkedTransactionChildren(
    transactions: List<TransactionEntity>,
): Map<Long, List<TransactionEntity>> =
    transactions.filter { it.linkedTxnId != null }.groupBy { it.linkedTxnId!! }

enum class ProvenanceRelation {
    REFUND,
    SETTLEMENT,
    DUPLICATE,
    TRANSFER,
    PASS_THROUGH,
}

fun provenanceRelationOf(linkKind: String?): ProvenanceRelation = when (linkKind) {
    LinkKinds.REFUND, LinkKinds.PEER_RETURN -> ProvenanceRelation.REFUND
    LinkKinds.BILL_SETTLED, LinkKinds.BILL_CONFIRMATION, LinkKinds.CARD_REPAYMENT, LinkKinds.AUTOPAY_ALERT,
    LinkKinds.SETTLEMENT -> ProvenanceRelation.SETTLEMENT
    LinkKinds.DUPLICATE_NOTICE, LinkKinds.UNCONFIRMED_RESOLVED -> ProvenanceRelation.DUPLICATE
    LinkKinds.PASS_THROUGH -> ProvenanceRelation.PASS_THROUGH
    else -> ProvenanceRelation.TRANSFER
}

fun provenanceChildrenFor(
    tx: TransactionEntity,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
    zone: ZoneId = ZoneId.systemDefault(),
): List<TransactionEntity> {
    val children = linkedChildrenByParentId[tx.id].orEmpty()
    if (children.isEmpty()) return emptyList()
    return sortTransactionsNewestFirst(children, zone)
}

/** Statement, upcoming-reminder and duplicate-notice rows are alerts, not ledger activity. */
internal fun isAlertOnlyTransaction(tx: TransactionEntity): Boolean =
    tx.smsType == "statement" ||
        tx.transactionCategory == "upcoming" ||
        tx.linkKind == LinkKinds.DUPLICATE_NOTICE

fun monthSpendBars(
    transactions: List<TransactionEntity>,
    zone: ZoneId = ZoneId.systemDefault(),
    currentMonth: YearMonth = YearMonth.now(zone),
    excludedTxnIds: Set<Long> = emptySet(),
    selectedAccounts: Set<AccountFilterOption> = emptySet(),
    businessTxnIds: Set<Long> = emptySet(),
    businessAccountKeys: Set<AccountKey> = emptySet(),
): List<MonthSpendBar> {
    val businessIds = if (businessAccountKeys.isEmpty()) {
        businessTxnIds
    } else {
        businessTxnIds + businessAccountTxnIds(transactions, businessAccountKeys)
    }
    val grouped = LinkedHashMap<YearMonth, MutableList<TransactionEntity>>()
    for (tx in transactions) {
        if (!isBaseLedgerTransaction(tx)) continue
        if (isAlertOnlyTransaction(tx)) continue
        if (tx.id in businessIds) continue
        if (selectedAccounts.isNotEmpty() && selectedAccounts.none { it.matches(tx) }) continue
        grouped.getOrPut(yearMonthOf(tx.dateMs, zone)) { ArrayList() }.add(tx)
    }
    if (grouped.isEmpty()) return listOf(MonthSpendBar(currentMonth, 0L))
    val linkedChildrenByParentId = linkedTransactionChildren(transactions)
    val excludedRefundParents = businessIds +
        computeExcludedRefundParentIds(transactions, linkedChildrenByParentId)
    return grouped.entries
        .sortedBy { it.key }
        .map { (month, items) ->
            MonthSpendBar(
                month = month,
                spendsPaise = summarizeTransactionsBreakdown(
                    items = items,
                    linkedChildrenByParentId = linkedChildrenByParentId,
                    excludedTransactionIds = excludedTxnIds,
                    excludedRefundParentIds = excludedRefundParents,
                ).summary.spendsPaise,
            )
        }
}
