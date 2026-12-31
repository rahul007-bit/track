package app.track.app.ui

import app.track.app.BillAlertPaidEntity
import app.track.app.TransactionEntity
import app.track.core.parser.CardBillingConfig
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * Whole-ledger indexes built once whenever transactions, billing configs or
 * paid-bill markers change. Screens slice [txnsByMonth] and [cardTxns] in
 * memory on UI interactions without re-scanning all rows.
 */
data class LedgerBaseIndex(
    val transactionsById: Map<Long, TransactionEntity> = emptyMap(),
    val linkedChildrenByParentId: Map<Long, List<TransactionEntity>> = emptyMap(),
    val paidTransactionIds: Set<Long> = emptySet(),
    val allBaseTxns: List<TransactionEntity> = emptyList(),
    val txnsByMonth: Map<YearMonth, List<TransactionEntity>> = emptyMap(),
    val statementAndUpcomingTxns: List<TransactionEntity> = emptyList(),
    val accountOptions: List<AccountFilterOption> = emptyList(),
    val bankBalances: List<AccountBalanceSummary> = emptyList(),
    val cardTxns: List<TransactionEntity> = emptyList(),
    val settledCardDueDates: Map<String, Set<LocalDate>> = emptyMap(),
    val upcomingCardBalances: List<AccountBalanceSummary> = emptyList(),
    val accountKeyByTxnId: Map<Long, AccountKey> = emptyMap(),
    val settlementAccountsByProvider: Map<String, Set<AccountKey>> = emptyMap(),
    val refundExcludedParentIds: Set<Long> = emptySet(),
)

internal fun buildLedgerBaseIndex(
    transactions: List<TransactionEntity>,
    cardBillingConfigs: Map<String, CardBillingConfig>,
    markers: List<BillAlertPaidEntity>,
    zone: ZoneId = ZoneId.systemDefault(),
): LedgerBaseIndex {
    val linkedChildrenByParentId = linkedTransactionChildren(transactions)
    val bankTxns = transactions.filter { !isCardTransaction(it) }
    val cardTxns = transactions.filter { isCardTransaction(it) }
    val allBaseTxns = transactions.filter(::isBaseLedgerTransaction)
    val settledCardDueDates = settledCardDueDatesByKey(markers)
    val accountKeyByTxnId = buildAccountKeyMap(transactions)
    return LedgerBaseIndex(
        transactionsById = transactions.associateBy { it.id },
        linkedChildrenByParentId = linkedChildrenByParentId,
        paidTransactionIds = billAlertPaidTransactionIds(markers),
        allBaseTxns = allBaseTxns,
        txnsByMonth = allBaseTxns.groupBy { yearMonthOf(it.dateMs, zone) },
        statementAndUpcomingTxns = transactions.filter(::isHomeBillAlertTransaction),
        accountOptions = buildAccountFilterOptions(transactions, cardBillingConfigs = cardBillingConfigs),
        bankBalances = computeAccountBalances(
            transactions = bankTxns,
            activeMonth = null,
            linkedChildrenByParentId = linkedChildrenByParentId,
            cardBillingConfigs = cardBillingConfigs,
        ),
        cardTxns = cardTxns,
        settledCardDueDates = settledCardDueDates,
        upcomingCardBalances = computeAccountBalances(
            transactions = cardTxns,
            activeMonth = null,
            linkedChildrenByParentId = linkedChildrenByParentId,
            cardBillingConfigs = cardBillingConfigs,
            manuallySettledCardDueDates = settledCardDueDates,
        ),
        accountKeyByTxnId = accountKeyByTxnId,
        settlementAccountsByProvider = settlementAccountsByProvider(transactions, accountKeyByTxnId),
        refundExcludedParentIds = computeExcludedRefundParentIds(transactions, linkedChildrenByParentId),
    )
}

internal fun deriveFromBase(
    base: LedgerBaseIndex,
    activeMonth: YearMonth,
    showAllMonths: Boolean,
    dateFilter: DateFilter,
    selectedAccounts: Set<AccountFilterOption>,
    cardBillingConfigs: Map<String, CardBillingConfig>,
    businessAccountKeys: Set<AccountKey> = emptySet(),
    currentMonth: YearMonth = YearMonth.now(),
    zone: ZoneId = ZoneId.systemDefault(),
    excludedTransactionIds: Set<Long> = emptySet(),
): LedgerDerived {
    val targetMonth = when (dateFilter) {
        is DateFilter.Custom -> yearMonthOf(dateFilter.endMs)
        DateFilter.Last7Days, DateFilter.Last30Days -> null
        DateFilter.None -> if (showAllMonths) null else activeMonth
    }
    val monthCardBalances = computeAccountBalances(
        transactions = base.cardTxns,
        activeMonth = targetMonth,
        linkedChildrenByParentId = base.linkedChildrenByParentId,
        cardBillingConfigs = cardBillingConfigs,
        manuallySettledCardDueDates = base.settledCardDueDates,
    )
    val accountBalances = (base.bankBalances + monthCardBalances)
        .sortedByDescending { it.updatedAtMs }
    val dateFiltered = if (dateFilter == DateFilter.None && !showAllMonths) {
        base.txnsByMonth[activeMonth].orEmpty()
    } else {
        dateAndAccountFilteredTransactions(
            transactions = base.allBaseTxns,
            activeMonth = activeMonth,
            dateFilter = dateFilter,
            showAllMonths = showAllMonths,
            selectedAccounts = emptySet(),
            zone = zone,
        )
    }
    val dateAndAccountFiltered = if (selectedAccounts.isEmpty()) {
        dateFiltered
    } else {
        dateFiltered.filter { tx -> selectedAccounts.any { it.matches(tx) } }
    }
    val businessTxnIds = if (businessAccountKeys.isEmpty()) {
        emptySet()
    } else {
        base.transactionsById.values.asSequence()
            .filter { tx ->
                isBusinessAccountTxn(
                    tx = tx,
                    accountKeyByTxnId = base.accountKeyByTxnId,
                    businessKeys = businessAccountKeys,
                    settlementAccountsByProvider = base.settlementAccountsByProvider,
                )
            }
            .mapTo(HashSet()) { it.id }
    }
    val excludedBusiness = if (businessTxnIds.isEmpty()) {
        emptyList()
    } else {
        dateAndAccountFiltered.filter { it.id in businessTxnIds }
    }
    val personalRows = if (businessTxnIds.isEmpty()) {
        dateAndAccountFiltered
    } else {
        dateAndAccountFiltered.filterNot { it.id in businessTxnIds }
    }
    val refundExcludedParentIds = base.refundExcludedParentIds + businessTxnIds + excludedTransactionIds
    val breakdown = summarizeTransactionsBreakdown(
        items = personalRows,
        linkedChildrenByParentId = base.linkedChildrenByParentId,
        paidTransactionIds = base.paidTransactionIds,
        excludedTransactionIds = excludedTransactionIds,
        excludedRefundParentIds = refundExcludedParentIds,
    )
    return LedgerDerived(
        linkedChildrenByParentId = base.linkedChildrenByParentId,
        transactionsById = base.transactionsById,
        recent = recentTransactions(personalRows, zone = zone),
        accountOptions = base.accountOptions,
        accountBalances = accountBalances,
        cardBalances = monthCardBalances,
        nextCardBill = selectHomeCardBillForMonth(
            balances = base.upcomingCardBalances,
            selectedMonth = activeMonth,
            currentMonth = currentMonth,
            showAllMonths = showAllMonths,
        ),
        homeCardBills = selectHomeCardBillsForMonth(
            balances = if (activeMonth == currentMonth) base.upcomingCardBalances else monthCardBalances,
            selectedMonth = activeMonth,
            currentMonth = currentMonth,
            showAllMonths = showAllMonths,
        ),
        dateAndAccountFiltered = personalRows,
        allDateAndAccountFiltered = dateAndAccountFiltered,
        excludedBusinessTxnIds = excludedBusiness.mapTo(HashSet()) { it.id },
        refundExcludedParentIds = refundExcludedParentIds,
        summary = breakdown.summary,
        summaryBreakdown = breakdown,
        excludedBusinessCount = excludedBusiness.size,
    )
}

/** Expensive ledger derivations shared by Home, Transactions and Insights. */
internal data class LedgerDerived(
    val linkedChildrenByParentId: Map<Long, List<TransactionEntity>> = emptyMap(),
    val transactionsById: Map<Long, TransactionEntity> = emptyMap(),
    val recent: List<TransactionEntity> = emptyList(),
    val accountOptions: List<AccountFilterOption> = emptyList(),
    val accountBalances: List<AccountBalanceSummary> = emptyList(),
    val cardBalances: List<AccountBalanceSummary> = emptyList(),
    val nextCardBill: AccountBalanceSummary? = null,
    val homeCardBills: List<AccountBalanceSummary> = emptyList(),
    val dateAndAccountFiltered: List<TransactionEntity> = emptyList(),
    val allDateAndAccountFiltered: List<TransactionEntity> = emptyList(),
    val excludedBusinessTxnIds: Set<Long> = emptySet(),
    val refundExcludedParentIds: Set<Long> = emptySet(),
    val summary: MonthSummary = MonthSummary(0L, 0L, 0L, 0L, 0L, 0),
    val summaryBreakdown: SummaryBreakdown = SummaryBreakdown(
        summary = summary,
        grossSpendsPaise = 0L,
        linkedRefundOffsetsPaise = 0L,
        unlinkedRefundOffsetsPaise = 0L,
        excludedSpendsPaise = 0L,
        spendItems = emptyList(),
        refundItems = emptyList(),
        creditItems = emptyList(),
        transferItems = emptyList(),
        billItems = emptyList(),
        incomeItems = emptyList(),
        excludedSpendItems = emptyList(),
    ),
    val excludedBusinessCount: Int = 0,
)

internal fun deriveLedger(
    transactions: List<TransactionEntity>,
    activeMonth: YearMonth,
    showAllMonths: Boolean,
    dateFilter: DateFilter,
    selectedAccounts: Set<AccountFilterOption>,
    cardBillingConfigs: Map<String, CardBillingConfig>,
    markers: List<BillAlertPaidEntity>,
    businessAccountKeys: Set<AccountKey> = emptySet(),
    currentMonth: YearMonth = YearMonth.now(),
    excludedTransactionIds: Set<Long> = emptySet(),
): LedgerDerived {
    val linkedChildrenByParentId = linkedTransactionChildren(transactions)
    val paidTransactionIds = billAlertPaidTransactionIds(markers)
    val settledCardDueDates = settledCardDueDatesByKey(markers)
    val targetMonth = when (dateFilter) {
        is DateFilter.Custom -> yearMonthOf(dateFilter.endMs)
        DateFilter.Last7Days, DateFilter.Last30Days -> null
        DateFilter.None -> if (showAllMonths) null else activeMonth
    }
    val accountBalances = computeAccountBalances(
        transactions = transactions,
        activeMonth = targetMonth,
        linkedChildrenByParentId = linkedChildrenByParentId,
        cardBillingConfigs = cardBillingConfigs,
        manuallySettledCardDueDates = settledCardDueDates,
    )
    val upcomingBalances = computeAccountBalances(
        transactions = transactions,
        activeMonth = null,
        linkedChildrenByParentId = linkedChildrenByParentId,
        cardBillingConfigs = cardBillingConfigs,
        manuallySettledCardDueDates = settledCardDueDates,
    )
    val dateAndAccountFiltered = dateAndAccountFilteredTransactions(
        transactions = transactions,
        activeMonth = activeMonth,
        dateFilter = dateFilter,
        showAllMonths = showAllMonths,
        selectedAccounts = selectedAccounts,
    )
    val accountKeyByTxnId = if (businessAccountKeys.isEmpty()) emptyMap() else buildAccountKeyMap(transactions)
    val settlementAccounts = if (businessAccountKeys.isEmpty()) {
        emptyMap()
    } else {
        settlementAccountsByProvider(transactions, accountKeyByTxnId)
    }
    val businessTxnIds = if (businessAccountKeys.isEmpty()) {
        emptySet()
    } else {
        transactions.asSequence()
            .filter { tx ->
                isBusinessAccountTxn(
                    tx = tx,
                    accountKeyByTxnId = accountKeyByTxnId,
                    businessKeys = businessAccountKeys,
                    settlementAccountsByProvider = settlementAccounts,
                )
            }
            .mapTo(HashSet()) { it.id }
    }
    val excludedBusiness = if (businessTxnIds.isEmpty()) {
        emptyList()
    } else {
        dateAndAccountFiltered.filter { it.id in businessTxnIds }
    }
    val personalRows = if (businessTxnIds.isEmpty()) {
        dateAndAccountFiltered
    } else {
        dateAndAccountFiltered.filterNot { it.id in businessTxnIds }
    }
    val refundExcludedParentIds = computeExcludedRefundParentIds(transactions, linkedChildrenByParentId) +
        businessTxnIds +
        excludedTransactionIds
    val breakdown = summarizeTransactionsBreakdown(
        items = personalRows,
        linkedChildrenByParentId = linkedChildrenByParentId,
        paidTransactionIds = paidTransactionIds,
        excludedTransactionIds = excludedTransactionIds,
        excludedRefundParentIds = refundExcludedParentIds,
    )
    return LedgerDerived(
        linkedChildrenByParentId = linkedChildrenByParentId,
        transactionsById = transactions.associateBy { it.id },
        recent = recentTransactions(personalRows),
        accountOptions = buildAccountFilterOptions(transactions, cardBillingConfigs = cardBillingConfigs),
        accountBalances = accountBalances,
        cardBalances = accountBalances.filter { it.isCard },
        nextCardBill = selectHomeCardBillForMonth(
            balances = upcomingBalances,
            selectedMonth = activeMonth,
            currentMonth = currentMonth,
            showAllMonths = showAllMonths,
        ),
        homeCardBills = selectHomeCardBillsForMonth(
            balances = if (activeMonth == currentMonth) upcomingBalances else accountBalances,
            selectedMonth = activeMonth,
            currentMonth = currentMonth,
            showAllMonths = showAllMonths,
        ),
        dateAndAccountFiltered = personalRows,
        allDateAndAccountFiltered = dateAndAccountFiltered,
        excludedBusinessTxnIds = excludedBusiness.mapTo(HashSet()) { it.id },
        refundExcludedParentIds = refundExcludedParentIds,
        summary = breakdown.summary,
        summaryBreakdown = breakdown,
        excludedBusinessCount = excludedBusiness.size,
    )
}
