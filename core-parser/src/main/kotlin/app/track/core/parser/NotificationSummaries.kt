package app.track.core.parser

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

data class SummaryTxn(
    val id: Long,
    val amountPaise: Paise,
    val dateMs: Long,
    val smsType: String = "transaction",
    val pos: String? = null,
    val entry: String = "",
    val transactionType: String? = null,
    val transactionCategory: String? = null,
    val category: String? = null,
    val linkKind: String? = null,
    val linkedTxnId: Long? = null,
    val isIncome: Boolean = false,
    val excludeFromExpense: Boolean = false,
    /** Live split loan/repayment links or other ledger exclusions; kept in the period for parent lookups. */
    val excludedFromSummary: Boolean = false,
)

data class DailySpendSummary(
    val day: LocalDate,
    val startMs: Long,
    val endInclusiveMs: Long,
    val spentPaise: Paise,
    val transactionCount: Int,
    val topMerchant: String?,
)

data class WeekComparison(
    val thisWeekStart: LocalDate,
    val thisWeekEnd: LocalDate,
    val thisWeekStartMs: Long,
    val thisWeekEndInclusiveMs: Long,
    val thisWeekSpentPaise: Paise,
    val lastWeekSpentPaise: Paise,
    val deltaPaise: Paise,
    val percentChange: Int?,
    val transactionCount: Int,
)

/**
 * Pure spending summary and week-over-week comparison calculations for local notifications.
 * Mirrors the app ledger's spend-netting semantics (refunds net against spends in the same
 * period; self-transfers, card repayments, statements, upcoming alerts, duplicates, hidden
 * wallet/settlement rows and pass-through rows are excluded).
 */
object NotificationSummaries {

    private val hiddenLinkKinds = setOf(
        LinkKinds.UNCONFIRMED_RESOLVED,
        LinkKinds.DUPLICATE_NOTICE,
        LinkKinds.BILL_SETTLED,
        LinkKinds.BILL_CONFIRMATION,
        LinkKinds.WALLET_TOPUP,
        LinkKinds.SETTLEMENT,
    )

    private enum class Kind {
        SPEND,
        INCOME,
        CREDIT,
        TRANSFER,
        BILL,
    }

    fun dailySummary(
        transactions: List<SummaryTxn>,
        day: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
    ): DailySpendSummary {
        val startMs = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val endInclusiveMs = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
        val windowResult = summarizeWindow(transactions, startMs, endInclusiveMs)
        return DailySpendSummary(
            day = day,
            startMs = startMs,
            endInclusiveMs = endInclusiveMs,
            spentPaise = windowResult.netSpentPaise,
            transactionCount = windowResult.spendCount,
            topMerchant = windowResult.topMerchant,
        )
    }

    fun weekComparison(
        transactions: List<SummaryTxn>,
        weekEndDay: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
    ): WeekComparison {
        val thisWeekStart = weekEndDay.minusDays(6)
        val thisWeekStartMs = thisWeekStart.atStartOfDay(zone).toInstant().toEpochMilli()
        val thisWeekEndMs = weekEndDay.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L

        val lastWeekStart = thisWeekStart.minusDays(7)
        val lastWeekStartMs = lastWeekStart.atStartOfDay(zone).toInstant().toEpochMilli()
        val lastWeekEndMs = thisWeekStartMs - 1L

        val current = summarizeWindow(transactions, thisWeekStartMs, thisWeekEndMs)
        val previous = summarizeWindow(transactions, lastWeekStartMs, lastWeekEndMs)
        val delta = current.netSpentPaise - previous.netSpentPaise
        val pct = if (previous.netSpentPaise > 0L) {
            ((delta * 100L) / previous.netSpentPaise).toInt()
        } else {
            null
        }
        return WeekComparison(
            thisWeekStart = thisWeekStart,
            thisWeekEnd = weekEndDay,
            thisWeekStartMs = thisWeekStartMs,
            thisWeekEndInclusiveMs = thisWeekEndMs,
            thisWeekSpentPaise = current.netSpentPaise,
            lastWeekSpentPaise = previous.netSpentPaise,
            deltaPaise = delta,
            percentChange = pct,
            transactionCount = current.spendCount,
        )
    }

    fun formatComparisonPhrase(
        comparison: WeekComparison,
        formatAmount: (Paise) -> String,
    ): String {
        if (comparison.lastWeekSpentPaise == 0L) {
            return if (comparison.thisWeekSpentPaise == 0L) {
                "No spends this week or last week"
            } else {
                "No spends recorded last week"
            }
        }
        val delta = comparison.deltaPaise
        if (delta == 0L) return "Same as last week (${formatAmount(comparison.lastWeekSpentPaise)})"
        val pct = comparison.percentChange?.let {
            if (it > 0) " (+$it%)" else " ($it%)"
        }.orEmpty()
        return if (delta > 0L) {
            "${formatAmount(delta)} more than last week$pct"
        } else {
            "${formatAmount(abs(delta))} less than last week$pct"
        }
    }

    private data class WindowSummary(
        val netSpentPaise: Paise,
        val spendCount: Int,
        val topMerchant: String?,
    )

    private fun kindOf(tx: SummaryTxn): Kind = when {
        tx.smsType == "statement" ||
            tx.transactionCategory == "upcoming" ||
            tx.transactionType == "bill_pay" -> Kind.BILL

        tx.category == Categories.SELF_TRANSFER ||
            tx.linkKind == LinkKinds.SELF_TRANSFER -> Kind.TRANSFER

        tx.transactionCategory == "refund" ||
            tx.linkKind == LinkKinds.REFUND ||
            tx.linkKind == LinkKinds.PEER_RETURN -> if (tx.isIncome) Kind.INCOME else Kind.CREDIT

        tx.transactionType == "internal_transfer" ||
            tx.transactionType == "card_bill_payment" ||
            tx.linkKind == LinkKinds.CARD_REPAYMENT -> Kind.TRANSFER

        tx.transactionType == "upi_credit" ||
            tx.transactionType == "credit" -> if (tx.isIncome) Kind.INCOME else Kind.CREDIT

        else -> Kind.SPEND
    }

    private fun summarizeWindow(
        transactions: List<SummaryTxn>,
        startMs: Long,
        endInclusiveMs: Long,
    ): WindowSummary {
        val childrenByParent = transactions
            .filter { it.linkedTxnId != null }
            .groupBy { it.linkedTxnId!! }
        val passThroughParentIds = transactions.asSequence()
            .filter { it.linkKind == LinkKinds.PASS_THROUGH }
            .mapNotNullTo(HashSet()) { it.linkedTxnId }
        fun excluded(tx: SummaryTxn): Boolean =
            tx.excludedFromSummary ||
                tx.linkKind == LinkKinds.PASS_THROUGH ||
                tx.id in passThroughParentIds
        val baseRows = transactions.filter { it.linkKind !in hiddenLinkKinds }
        val inWindow = baseRows.filter { it.dateMs in startMs..endInclusiveMs }
        val inWindowIds = inWindow.mapTo(HashSet()) { it.id }
        val excludedIds = transactions.asSequence()
            .filter {
                it.excludedFromSummary ||
                    it.excludeFromExpense ||
                    it.linkKind in hiddenLinkKinds ||
                    it.linkKind == LinkKinds.PASS_THROUGH ||
                    it.id in passThroughParentIds
            }
            .mapTo(HashSet()) { it.id }

        var netSpends = 0L
        var refundOffsets = 0L
        var spendCount = 0
        val merchantTotals = mutableMapOf<String, Paise>()

        for (tx in inWindow) {
            if (excluded(tx)) continue
            when (kindOf(tx)) {
                Kind.SPEND -> if (isCountedSpend(tx)) {
                    val refundChildren = childrenByParent[tx.id].orEmpty().filter { child ->
                        (child.linkKind == LinkKinds.REFUND || child.linkKind == LinkKinds.PEER_RETURN) &&
                            child.id in inWindowIds &&
                            !excluded(child) &&
                            child.linkKind !in hiddenLinkKinds
                    }
                    val refundTotal = refundChildren.sumOf { it.amountPaise }
                    val offset = minOf(refundTotal, tx.amountPaise)
                    val net = tx.amountPaise - offset
                    refundOffsets += refundTotal - offset
                    netSpends += net
                    spendCount++
                    val label = tx.pos?.trim()?.takeIf { it.isNotEmpty() } ?: tx.entry.takeIf { it.isNotBlank() }
                    if (label != null && net > 0L) {
                        merchantTotals[label] = (merchantTotals[label] ?: 0L) + net
                    }
                }

                Kind.CREDIT -> if (
                    (
                        tx.transactionCategory == "refund" ||
                            tx.linkKind == LinkKinds.REFUND ||
                            tx.linkKind == LinkKinds.PEER_RETURN
                        ) &&
                    (
                        tx.linkedTxnId == null ||
                            (tx.linkedTxnId !in inWindowIds && tx.linkedTxnId !in excludedIds)
                        )
                ) {
                    refundOffsets += tx.amountPaise
                }

                else -> Unit
            }
        }

        val topMerchant = merchantTotals.maxByOrNull { it.value }?.key
        return WindowSummary(
            netSpentPaise = netSpends - refundOffsets,
            spendCount = spendCount,
            topMerchant = topMerchant,
        )
    }

    private fun isCountedSpend(tx: SummaryTxn): Boolean =
        kindOf(tx) == Kind.SPEND &&
            tx.transactionCategory != "unconfirmed" &&
            !tx.excludeFromExpense
}
