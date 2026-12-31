package app.track.app

import app.track.core.parser.SummaryTxn
import app.track.core.split.SplitLoan
import app.track.core.split.loanOf
import kotlinx.coroutines.flow.first

internal enum class SplitTransactionLinkKind {
    SHARED_EXPENSE,
    LOAN,
    PAYMENT,
}

internal data class SplitTransactionLink(
    val transactionId: Long,
    val groupId: String,
    val recordId: String,
    val kind: SplitTransactionLinkKind,
    val loan: SplitLoan? = null,
    val payment: SplitPaymentEntity? = null,
)

internal data class SplitTransactionLinks(
    val byTransactionId: Map<Long, SplitTransactionLink> = emptyMap(),
    val excludedTransactionIds: Set<Long> = emptySet(),
)

/** Links derived from live split snapshots only, so deleting or unlinking a split entry restores ledger totals. */
internal fun splitTransactionLinks(snapshots: List<SplitGroupSnapshot>): SplitTransactionLinks {
    val links = LinkedHashMap<Long, SplitTransactionLink>()
    val excluded = HashSet<Long>()
    for (snapshot in snapshots) {
        for (record in snapshot.expenses) {
            val txId = record.expense.transactionId ?: continue
            val engineExpense = record.expense.toSplitExpense(record.parts, record.payers) ?: continue
            val loan = loanOf(engineExpense)
            if (loan != null) excluded += txId
            if (txId !in links) {
                links[txId] = SplitTransactionLink(
                    transactionId = txId,
                    groupId = snapshot.group.id,
                    recordId = record.expense.id,
                    kind = if (loan != null) SplitTransactionLinkKind.LOAN else SplitTransactionLinkKind.SHARED_EXPENSE,
                    loan = loan,
                )
            }
        }
        for (payment in snapshot.payments) {
            val txId = payment.transactionId ?: continue
            excluded += txId
            if (txId !in links) {
                links[txId] = SplitTransactionLink(
                    transactionId = txId,
                    groupId = snapshot.group.id,
                    recordId = payment.id,
                    kind = SplitTransactionLinkKind.PAYMENT,
                    payment = payment,
                )
            }
        }
    }
    return SplitTransactionLinks(byTransactionId = links, excludedTransactionIds = excluded)
}

internal suspend fun loadSplitTransactionLinks(dao: SplitDao): SplitTransactionLinks {
    val snapshots = buildGroupSnapshots(
        groups = dao.observeGroups().first(),
        members = dao.observeAllMembers().first(),
        expenses = dao.observeAllExpenses().first(),
        parts = dao.observeAllParts().first(),
        payers = dao.observeAllPayers().first(),
        payments = dao.observeAllPayments().first(),
    ).filter { snapshot -> snapshot.members.none { it.isMe && it.removed } }
    return splitTransactionLinks(snapshots)
}

/** Summary notifications ignore live loan and settle-up payment links without touching the ledger rows. */
internal fun notificationSummaryTransactions(
    transactions: List<TransactionEntity>,
    excludedTransactionIds: Set<Long>,
): List<TransactionEntity> = if (excludedTransactionIds.isEmpty()) {
    transactions
} else {
    transactions.filterNot { it.id in excludedTransactionIds }
}

/**
 * Summary notification rows match Home: business rows are dropped (so their linked rows
 * follow the same account split), while live split exclusions stay in the period marked
 * excluded so a refund linked to an excluded spend is not deducted from unrelated spends.
 */
internal fun notificationSummaryTxns(
    transactions: List<TransactionEntity>,
    excludedTransactionIds: Set<Long>,
    businessTxnIds: Set<Long> = emptySet(),
): List<SummaryTxn> = transactions.map { tx ->
    tx.toSummaryTxn().copy(
        excludedFromSummary = tx.id in excludedTransactionIds || tx.id in businessTxnIds,
    )
}
