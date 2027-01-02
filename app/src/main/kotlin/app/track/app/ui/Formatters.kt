package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.CardBillingConfig
import app.track.core.parser.CardCycleCalculator
import app.track.core.parser.CardCycleLinkedRefund
import app.track.core.parser.CardCycleSummary
import app.track.core.parser.CardCycleTxn
import app.track.core.parser.CardCycleWindow
import app.track.core.parser.Categories
import app.track.core.parser.LinkEngine
import app.track.core.parser.LinkKinds
import app.track.core.parser.Paise
import app.track.core.parser.PaymentNotifications
import app.track.core.parser.ReviewSuggester
import app.track.core.parser.ReviewSuggestionKind
import app.track.core.parser.RulesEngine
import app.track.core.parser.SmsTriage
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

enum class TxKind {
    SPEND,
    INCOME,
    CREDIT,
    TRANSFER,
    BILL,
}

data class MonthSummary(
    val spendsPaise: Paise,
    val incomePaise: Paise,
    val creditsPaise: Paise,
    val savedByLinksPaise: Paise,
    val transfersPaise: Paise,
    val billCount: Int,
)

data class SummaryBreakdown(
    val summary: MonthSummary,
    val grossSpendsPaise: Paise,
    val linkedRefundOffsetsPaise: Paise,
    val unlinkedRefundOffsetsPaise: Paise,
    val excludedSpendsPaise: Paise,
    val spendItems: List<TransactionEntity>,
    val refundItems: List<TransactionEntity>,
    val creditItems: List<TransactionEntity>,
    val transferItems: List<TransactionEntity>,
    val billItems: List<TransactionEntity>,
    val incomeItems: List<TransactionEntity>,
    val excludedSpendItems: List<TransactionEntity>,
)

data class CategorySpendSummary(
    val category: String,
    val amountPaise: Paise,
    val count: Int,
    val sharePercent: Int,
)

data class AccountBalanceSummary(
    val entry: String,
    val pan: String?,
    val isCard: Boolean,
    val amountPaise: Paise,
    val subtitle: String,
    val updatedAtMs: Long,
    val cycleSummary: CardCycleSummary? = null,
    val cycleConfig: CardBillingConfig? = null,
)

fun cardCycleConfigKey(entry: String, pan: String?): String =
    if (pan.isNullOrBlank()) entry else "$entry|$pan"

internal fun isRefundLikeTransaction(tx: TransactionEntity): Boolean =
    tx.transactionCategory == "refund" ||
        tx.linkKind == LinkKinds.REFUND ||
        tx.linkKind == LinkKinds.PEER_RETURN

fun classifyTx(tx: TransactionEntity): TxKind = when {
    tx.smsType == "statement" ||
        tx.transactionCategory == "upcoming" ||
        tx.transactionType == "bill_pay" -> TxKind.BILL

    tx.category == Categories.SELF_TRANSFER ||
        tx.linkKind == LinkKinds.SELF_TRANSFER -> TxKind.TRANSFER

    isRefundLikeTransaction(tx) -> if (tx.isIncome) TxKind.INCOME else TxKind.CREDIT

    tx.transactionType == "internal_transfer" ||
        tx.transactionType == "card_bill_payment" ||
        tx.linkKind == LinkKinds.CARD_REPAYMENT -> TxKind.TRANSFER

    tx.transactionType == "upi_credit" ||
        tx.transactionType == "credit" -> if (tx.isIncome) TxKind.INCOME else TxKind.CREDIT

    else -> TxKind.SPEND
}

fun isCountedAsSpend(tx: TransactionEntity): Boolean =
    classifyTx(tx) == TxKind.SPEND &&
        tx.transactionCategory != "unconfirmed" &&
        !tx.excludeFromExpense

fun isSpendCandidateForExclude(tx: TransactionEntity): Boolean =
    classifyTx(tx) == TxKind.SPEND && tx.transactionCategory != "unconfirmed"

fun isMoneyOutForSplit(tx: TransactionEntity): Boolean = isSpendCandidateForExclude(tx)

fun isMoneyInForSplit(tx: TransactionEntity): Boolean {
    if (isRefundLikeTransaction(tx)) return false
    if (tx.linkKind == LinkKinds.PASS_THROUGH || tx.linkKind == LinkKinds.DUPLICATE_NOTICE) return false
    val kind = classifyTx(tx)
    if (kind == TxKind.TRANSFER || kind == TxKind.BILL) return false
    return tx.isIncome || kind == TxKind.INCOME || kind == TxKind.CREDIT
}

fun isCreditCandidateForIncome(tx: TransactionEntity): Boolean =
    isRefundLikeTransaction(tx) ||
        tx.transactionType == "upi_credit" ||
        tx.transactionType == "credit"

fun findSimilarTransactions(
    target: TransactionEntity,
    allTransactions: List<TransactionEntity>,
    predicate: (TransactionEntity) -> Boolean,
): List<TransactionEntity> {
    val targetKeys = Categories.merchantKeys(target.pos)
    return allTransactions.filter { other ->
        if (other.id == target.id || !predicate(other)) return@filter false
        if (targetKeys.isNotEmpty()) {
            val targetKeySet = targetKeys.toSet()
            Categories.merchantKeys(other.pos).any { otherKey -> otherKey in targetKeySet }
        } else {
            other.entry == target.entry &&
                (other.patternUid == target.patternUid || other.transactionType == target.transactionType)
        }
    }
}

/** Rows the Spends summary skips before classifying: hidden base rows, pass-through legs, duplicate notices and live split loans/repayments. */
internal fun excludedFromSpendSummary(
    tx: TransactionEntity,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
    excludedTransactionIds: Set<Long> = emptySet(),
): Boolean =
    tx.id in excludedTransactionIds ||
        tx.linkKind in hiddenBaseLedgerLinkKinds ||
        tx.linkKind == LinkKinds.PASS_THROUGH ||
        linkedChildrenByParentId[tx.id].orEmpty().any { it.linkKind == LinkKinds.PASS_THROUGH }

private fun isLinkedRefundChild(tx: TransactionEntity): Boolean =
    tx.linkKind == LinkKinds.REFUND || tx.linkKind == LinkKinds.PEER_RETURN

private fun passThroughExcludedIds(
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
): Set<Long> {
    var result: HashSet<Long>? = null
    for ((parentId, children) in linkedChildrenByParentId) {
        for (child in children) {
            if (child.linkKind == LinkKinds.PASS_THROUGH) {
                val ids = result ?: HashSet<Long>().also { result = it }
                ids += parentId
                ids += child.id
            }
        }
    }
    return result ?: emptySet()
}

/** Parent rows whose linked refund or return must follow their exclusion across periods. */
internal fun computeExcludedRefundParentIds(
    transactions: List<TransactionEntity>,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
): Set<Long> {
    val ids = HashSet<Long>()
    for (tx in transactions) {
        if (
            tx.excludeFromExpense ||
            tx.linkKind in hiddenBaseLedgerLinkKinds ||
            tx.linkKind == LinkKinds.PASS_THROUGH
        ) {
            ids += tx.id
        }
    }
    ids += passThroughExcludedIds(linkedChildrenByParentId)
    return ids
}

/**
 * Linked refunds that belong to the same summarised period. A refund outside
 * [includedTxnIds] is deducted in its own period instead of netting this purchase;
 * a null set keeps the standalone row-level behaviour of using every child.
 */
private fun linkedRefundsInPeriod(
    parentId: Long,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
    includedTxnIds: Set<Long>?,
    excludedTransactionIds: Set<Long>,
): List<TransactionEntity> =
    linkedChildrenByParentId[parentId].orEmpty().filter { child ->
        isLinkedRefundChild(child) &&
            (includedTxnIds == null || child.id in includedTxnIds) &&
            !excludedFromSpendSummary(child, linkedChildrenByParentId, excludedTransactionIds)
    }

/**
 * The single membership rule behind the page's Spends total: a counted spend row
 * (excluding own transfers, card repayments, excluded spends, credits/income and
 * pass-through/duplicate rows) and the amount it adds after linked refunds are netted.
 */
internal fun countedSpendPaiseOrNull(
    tx: TransactionEntity,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
    excludedTransactionIds: Set<Long> = emptySet(),
    includedTxnIds: Set<Long>? = null,
): Paise? {
    if (excludedFromSpendSummary(tx, linkedChildrenByParentId, excludedTransactionIds)) return null
    if (classifyTx(tx) != TxKind.SPEND || !isCountedAsSpend(tx)) return null
    return netSpendPaise(tx, linkedChildrenByParentId, excludedTransactionIds, includedTxnIds)
}

fun netSpendPaise(
    tx: TransactionEntity,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
    excludedTransactionIds: Set<Long> = emptySet(),
    includedTxnIds: Set<Long>? = null,
): Paise {
    if (excludedFromSpendSummary(tx, linkedChildrenByParentId, excludedTransactionIds)) return 0L
    if (!isCountedAsSpend(tx)) return 0L
    val offset = linkedRefundsInPeriod(
        parentId = tx.id,
        linkedChildrenByParentId = linkedChildrenByParentId,
        includedTxnIds = includedTxnIds,
        excludedTransactionIds = excludedTransactionIds,
    )
        .sumOf { it.amountPaise }
        .coerceAtMost(tx.amountPaise)
    return tx.amountPaise - offset
}

fun summarizeTransactions(
    items: List<TransactionEntity>,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
    paidTransactionIds: Set<Long> = emptySet(),
    excludedTransactionIds: Set<Long> = emptySet(),
    excludedRefundParentIds: Set<Long> = emptySet(),
): MonthSummary = summarizeTransactionsBreakdown(
    items = items,
    linkedChildrenByParentId = linkedChildrenByParentId,
    paidTransactionIds = paidTransactionIds,
    excludedTransactionIds = excludedTransactionIds,
    excludedRefundParentIds = excludedRefundParentIds,
).summary

fun summarizeTransactionsBreakdown(
    items: List<TransactionEntity>,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
    paidTransactionIds: Set<Long> = emptySet(),
    excludedTransactionIds: Set<Long> = emptySet(),
    excludedRefundParentIds: Set<Long> = emptySet(),
): SummaryBreakdown {
    val itemIds = items
        .asSequence()
        .filter { it.linkKind !in hiddenBaseLedgerLinkKinds }
        .mapTo(HashSet()) { it.id }
    val excludedParents = excludedTransactionIds +
        excludedRefundParentIds +
        passThroughExcludedIds(linkedChildrenByParentId)
    fun countsAsTransfer(tx: TransactionEntity): Boolean =
        classifyTx(tx) == TxKind.TRANSFER &&
            tx.linkKind != LinkKinds.SETTLEMENT &&
            (
                tx.transactionType != "card_bill_payment" ||
                    linkedChildrenByParentId[tx.id].orEmpty().none { it.linkKind == LinkKinds.CARD_REPAYMENT }
                )
    val countedTransferIds = items.asSequence()
        .filter {
            !excludedFromSpendSummary(it, linkedChildrenByParentId, excludedTransactionIds) &&
                countsAsTransfer(it)
        }
        .mapTo(HashSet()) { it.id }
    // Both sides of a linked self-transfer pair are transfer rows in this view: keep the
    // lower id only, so the transfer items, their count and the total agree.
    val skippedSelfTransferIds = items.asSequence()
        .filter { it.linkKind == LinkKinds.SELF_TRANSFER }
        .mapNotNull { tx ->
            val partnerId = tx.linkedTxnId ?: return@mapNotNull null
            if (tx.id in countedTransferIds && partnerId in countedTransferIds) {
                maxOf(tx.id, partnerId)
            } else {
                null
            }
        }
        .toHashSet()
    var spends = 0L
    var grossSpends = 0L
    var linkedRefundOffsets = 0L
    var income = 0L
    var credits = 0L
    var savedByLinks = 0L
    var refundOffsets = 0L
    var excessRefundOffsets = 0L
    var excludedSpends = 0L
    var transfers = 0L
    var bills = 0
    val spendItems = mutableListOf<TransactionEntity>()
    val refundItems = mutableListOf<TransactionEntity>()
    val creditItems = mutableListOf<TransactionEntity>()
    val transferItems = mutableListOf<TransactionEntity>()
    val billItems = mutableListOf<TransactionEntity>()
    val incomeItems = mutableListOf<TransactionEntity>()
    val excludedSpendItems = mutableListOf<TransactionEntity>()

    for (tx in items) {
        if (excludedFromSpendSummary(tx, linkedChildrenByParentId, excludedTransactionIds)) continue
        when (classifyTx(tx)) {
            TxKind.SPEND -> {
                val net = countedSpendPaiseOrNull(tx, linkedChildrenByParentId, excludedTransactionIds, itemIds)
                if (net != null) {
                    val refundChildren = linkedRefundsInPeriod(
                        parentId = tx.id,
                        linkedChildrenByParentId = linkedChildrenByParentId,
                        includedTxnIds = itemIds,
                        excludedTransactionIds = excludedTransactionIds,
                    )
                    val refundTotal = refundChildren.sumOf { it.amountPaise }
                    val linkedOffset = tx.amountPaise - net
                    val excess = (refundTotal - linkedOffset).coerceAtLeast(0L)
                    grossSpends += tx.amountPaise
                    spends += net
                    savedByLinks += linkedOffset + excess
                    linkedRefundOffsets += linkedOffset + excess
                    excessRefundOffsets += excess
                    spendItems += tx
                    if (refundChildren.isNotEmpty()) refundItems += refundChildren
                } else {
                    excludedSpends += tx.amountPaise
                    excludedSpendItems += tx
                }
            }
            TxKind.INCOME -> {
                income += tx.amountPaise
                incomeItems += tx
            }
            TxKind.CREDIT -> if (isRefundLikeTransaction(tx)) {
                // A refund whose parent is in this view is already netted by netSpendPaise
                // (even if that parent is excluded from the total). A refund linked to an
                // excluded spend follows that exclusion even when the parent is out of view.
                val parentId = tx.linkedTxnId
                if (parentId == null || (parentId !in itemIds && parentId !in excludedParents)) {
                    refundOffsets += tx.amountPaise
                    savedByLinks += tx.amountPaise
                    refundItems += tx
                }
            } else if (tx.linkedTxnId == null) {
                credits += tx.amountPaise
                creditItems += tx
            }
            TxKind.TRANSFER -> if (countsAsTransfer(tx) && tx.id !in skippedSelfTransferIds) {
                transfers += tx.amountPaise
                transferItems += tx
            }
            TxKind.BILL -> if (
                tx.id !in paidTransactionIds &&
                tx.linkKind != LinkKinds.BILL_CONFIRMATION &&
                tx.linkKind != LinkKinds.BILL_SETTLED &&
                tx.linkKind != LinkKinds.AUTOPAY_ALERT &&
                tx.transactionType != "bill_pay"
            ) {
                bills++
                billItems += tx
            }
        }
    }
    val summary = MonthSummary(
        spendsPaise = spends - refundOffsets - excessRefundOffsets,
        incomePaise = income,
        creditsPaise = credits,
        savedByLinksPaise = savedByLinks,
        transfersPaise = transfers,
        billCount = bills,
    )
    return SummaryBreakdown(
        summary = summary,
        grossSpendsPaise = grossSpends,
        linkedRefundOffsetsPaise = linkedRefundOffsets,
        unlinkedRefundOffsetsPaise = refundOffsets,
        excludedSpendsPaise = excludedSpends,
        spendItems = sortTransactionsNewestFirst(spendItems),
        refundItems = sortTransactionsNewestFirst(refundItems.distinctBy { it.id }),
        creditItems = sortTransactionsNewestFirst(creditItems),
        transferItems = sortTransactionsNewestFirst(transferItems),
        billItems = sortTransactionsNewestFirst(billItems),
        incomeItems = sortTransactionsNewestFirst(incomeItems),
        excludedSpendItems = sortTransactionsNewestFirst(excludedSpendItems),
    )
}

fun computeCategoryBreakdown(
    items: List<TransactionEntity>,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
    excludedTransactionIds: Set<Long> = emptySet(),
    excludedRefundParentIds: Set<Long> = emptySet(),
): List<CategorySpendSummary> {
    data class Bucket(var amountPaise: Paise = 0L, var count: Int = 0)
    val buckets = linkedMapOf<String, Bucket>()
    val itemIds = items
        .asSequence()
        .filter { it.linkKind !in hiddenBaseLedgerLinkKinds }
        .mapTo(HashSet()) { it.id }
    val excludedParents = excludedTransactionIds +
        excludedRefundParentIds +
        passThroughExcludedIds(linkedChildrenByParentId)
    var totalSpends = 0L
    var refundOffset = 0L
    var refundCount = 0
    for (tx in items) {
        if (excludedFromSpendSummary(tx, linkedChildrenByParentId, excludedTransactionIds)) continue
        if (classifyTx(tx) == TxKind.SPEND) {
            val net = countedSpendPaiseOrNull(tx, linkedChildrenByParentId, excludedTransactionIds, itemIds)
                ?: continue
            val refundChildren = linkedRefundsInPeriod(
                parentId = tx.id,
                linkedChildrenByParentId = linkedChildrenByParentId,
                includedTxnIds = itemIds,
                excludedTransactionIds = excludedTransactionIds,
            )
            val refundTotal = refundChildren.sumOf { it.amountPaise }
            val excess = (refundTotal - (tx.amountPaise - net)).coerceAtLeast(0L)
            if (net > 0L) {
                val category = tx.category?.takeIf { it.isNotBlank() } ?: Categories.UNCATEGORIZED
                val bucket = buckets.getOrPut(category) { Bucket() }
                bucket.amountPaise += net
                bucket.count += 1
                totalSpends += net
            }
            if (excess > 0L) {
                refundOffset += excess
                refundCount += refundChildren.size
            }
        } else if (classifyTx(tx) == TxKind.CREDIT && isRefundLikeTransaction(tx)) {
            val parentId = tx.linkedTxnId
            if (parentId == null || (parentId !in itemIds && parentId !in excludedParents)) {
                refundOffset += tx.amountPaise
                refundCount++
            }
        }
    }
    if (refundOffset > 0L) {
        val bucket = buckets.getOrPut(Categories.REFUND) { Bucket() }
        bucket.amountPaise -= refundOffset
        bucket.count += refundCount
        totalSpends -= refundOffset
    }
    if (buckets.isEmpty()) return emptyList()
    return buckets.entries
        .map { (category, bucket) ->
            val pct = if (totalSpends > 0L && bucket.amountPaise > 0L) {
                ((bucket.amountPaise * 100L + totalSpends / 2L) / totalSpends).toInt()
            } else {
                0
            }
            CategorySpendSummary(
                category = category,
                amountPaise = bucket.amountPaise,
                count = bucket.count,
                sharePercent = pct,
            )
        }
        .sortedWith(
            compareByDescending<CategorySpendSummary> { it.amountPaise }
                .thenByDescending { it.count }
                .thenBy { it.category },
        )
}

fun isCardStatement(tx: TransactionEntity): Boolean =
    tx.smsType == "statement" &&
        tx.transactionType == null &&
        (tx.pos?.contains("card", ignoreCase = true) == true ||
            tx.body.contains("credit card", ignoreCase = true))

fun isCardIssuerTransaction(tx: TransactionEntity): Boolean =
    tx.transactionType == "credit_card" ||
        tx.transactionType == "card_bill_payment" ||
        isCardStatement(tx)

fun isCardTransaction(tx: TransactionEntity): Boolean =
    isCardIssuerTransaction(tx) ||
        (tx.transactionCategory == "refund" && tx.body.contains("credit card", ignoreCase = true))

fun buildCanonicalPanMap(pans: Collection<String>): Map<String, String> {
    val clean = pans.map { it.filter(Char::isDigit) }.filter { it.isNotEmpty() }.distinct()
    val sortedDesc = clean.sortedByDescending { it.length }
    return clean.associateWith { pan ->
        when {
            pan.length >= 3 -> sortedDesc.firstOrNull { it.length > pan.length && it.endsWith(pan) } ?: pan
            pan.length == 2 -> {
                val matches = sortedDesc.filter { it.length >= 4 && it.endsWith(pan) }
                if (matches.size == 1) matches.first() else pan
            }
            else -> pan
        }
    }
}

fun canonicalPanOf(tx: TransactionEntity, panMapByEntry: Map<String, Map<String, String>>): String? {
    val digits = tx.pan?.filter(Char::isDigit)?.takeIf { it.isNotEmpty() } ?: return null
    return panMapByEntry[tx.entry]?.get(digits) ?: digits
}

/**
 * Computes per-bank-account balances from the newest SMS-reported `accountBalancePaise`
 * (adjusted by newer non-card debits/credits), plus credit-card spend summaries.
 */
fun computeAccountBalances(
    transactions: List<TransactionEntity>,
    activeMonth: YearMonth? = null,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>> = emptyMap(),
    cardBillingConfigs: Map<String, CardBillingConfig> = emptyMap(),
    today: LocalDate = LocalDate.now(),
    manuallySettledCardDueDates: Map<String, Set<LocalDate>> = emptyMap(),
): List<AccountBalanceSummary> {
    val results = mutableListOf<AccountBalanceSummary>()
    val cutoffMs = accountActivityCutoffMs(today)
    val panMapByEntry = transactions
        .groupBy { it.entry }
        .mapValues { (_, list) -> buildCanonicalPanMap(list.mapNotNull { it.pan }) }

    // 1. Bank accounts with SMS balance anchors (exclude credit cards, billers, wallets and Daily Saver pots)
    val bankTxns = transactions.filter {
        it.smsType == "transaction" &&
            it.linkKind != LinkKinds.DUPLICATE_NOTICE &&
            !isCardTransaction(it) &&
            it.transactionType !in setOf("bill_pay", "internal_transfer", "wallet")
    }
    if (bankTxns.isNotEmpty()) {
        val singlePanByEntry = bankTxns
            .groupBy { it.entry }
            .mapValues { (_, list) ->
                val pans = list.mapNotNull { canonicalPanOf(it, panMapByEntry) }.distinct()
                if (pans.size == 1) pans.first() else null
            }

        val grouped = bankTxns.groupBy { tx ->
            val resolvedPan = canonicalPanOf(tx, panMapByEntry) ?: singlePanByEntry[tx.entry]
            tx.entry to resolvedPan
        }

        for ((key, txs) in grouped) {
            val sorted = txs.sortedBy { effectiveTimeMs(it) }
            val anchorIdx = sorted.indexOfLast { it.accountBalancePaise != null }
            if (anchorIdx < 0) continue

            val anchor = sorted[anchorIdx]
            val anchorBalance = anchor.accountBalancePaise ?: continue
            val anchorTime = effectiveTimeMs(anchor)
            var latestTime = anchorTime
            val lastEventTime = effectiveTimeMs(sorted.last())
            val anchorTooStale = (lastEventTime - anchorTime) > MAX_BALANCE_EXTRAPOLATION_MS

            var balance = anchorBalance
            if (!anchorTooStale) {
                for (i in (anchorIdx + 1) until sorted.size) {
                    val next = sorted[i]
                    val t = effectiveTimeMs(next)
                    if (t > latestTime) latestTime = t
                    when (next.transactionType) {
                        "upi_credit", "credit" -> balance += next.amountPaise
                        "upi", "debit_card", "imps" -> if (next.transactionCategory != "upcoming" &&
                            next.transactionCategory != "unconfirmed"
                        ) {
                            balance -= next.amountPaise
                        }
                    }
                }
            }

            if (!isAccountVisible(lastEventTime, balance != 0L, cutoffMs)) continue

            val subtitle = if (anchorTooStale) {
                "Last balance • ${formatDisplayTimestamp(anchorTime, anchorTime)}"
            } else {
                "Balance • ${formatDisplayTimestamp(latestTime, latestTime)}"
            }

            results += AccountBalanceSummary(
                entry = key.first,
                pan = key.second,
                isCard = false,
                amountPaise = balance,
                subtitle = subtitle,
                updatedAtMs = if (anchorTooStale) anchorTime else latestTime,
            )
        }
    }

    // 2. Credit cards (billing-cycle spends + carried unpaid prior bill minus repayments/refunds)
    val eligibleCardTxns = transactions.filter {
        isCardTransaction(it) &&
            isBaseLedgerTransaction(it)
    }
    val cardEntries = eligibleCardTxns
        .filter(::isCardIssuerTransaction)
        .map { it.entry }
        .distinct()
    if (cardEntries.isNotEmpty()) {
        for (entry in cardEntries) {
            val allEntryTxns = eligibleCardTxns.filter { it.entry == entry }
            val cardGroups = groupCardTransactionsByPan(
                entryTxns = allEntryTxns,
                panMapByEntry = panMapByEntry,
                linkedChildrenByParentId = linkedChildrenByParentId,
            )
            for ((pan, cardTxns) in cardGroups) {
                if (cardTxns.isEmpty()) continue
                val config = cardBillingConfigs[cardCycleConfigKey(entry, pan)]
                    ?: cardBillingConfigs[entry]
                    ?: CardBillingConfig()
                val cardTxnIds = cardTxns.mapTo(HashSet()) { it.id }
                val linkedRefundRows = cardTxns.flatMap { tx ->
                    linkedChildrenByParentId[tx.id].orEmpty().filter {
                        (it.linkKind == LinkKinds.REFUND || it.linkKind == LinkKinds.PEER_RETURN) &&
                            it.id !in cardTxnIds
                    }
                }.distinctBy { it.id }
                val cycleTxns = (cardTxns + linkedRefundRows).map { tx ->
                    val linkedRefunds = linkedChildrenByParentId[tx.id]
                        .orEmpty()
                        .filter { it.linkKind == LinkKinds.REFUND || it.linkKind == LinkKinds.PEER_RETURN }
                        .map {
                            CardCycleLinkedRefund(
                                id = it.id,
                                dateMs = effectiveTimeMs(it),
                                amountPaise = it.amountPaise,
                            )
                        }
                    CardCycleTxn(
                        id = tx.id,
                        amountPaise = tx.amountPaise,
                        dateMs = tx.dateMs,
                        smsTimeMs = tx.smsTimeMs,
                        smsType = tx.smsType,
                        transactionType = tx.transactionType,
                        transactionCategory = tx.transactionCategory,
                        excludeFromExpense = tx.excludeFromExpense,
                        linkedTxnId = tx.linkedTxnId,
                        linkedRefunds = linkedRefunds,
                        linkKind = tx.linkKind,
                    )
                }
                val cycleSummary = CardCycleCalculator.summarize(
                    cardTransactions = cycleTxns,
                    config = config,
                    today = today,
                    selectedMonth = activeMonth,
                    manuallySettledDueDates = manuallySettledCardDueDates[cardCycleConfigKey(entry, pan)].orEmpty(),
                )
                val rangeLabel = formatCardCycleRange(cycleSummary.window)
                val subtitle = when {
                    !cycleSummary.isCurrentOpenCycle && cycleSummary.targetBillSettled ->
                        "$rangeLabel • Paid"
                    !cycleSummary.isCurrentOpenCycle && cycleSummary.currentCycleSpendsPaise < 0L ->
                        "$rangeLabel • Credit"
                    !cycleSummary.isCurrentOpenCycle ->
                        "$rangeLabel • Due ${formatShortDayMonth(cycleSummary.window.dueDate)}"
                    cycleSummary.previousBillRemainingPaise > 0L ->
                        "$rangeLabel • Due ${formatShortDayMonth(cycleSummary.previousDueDate)}"
                    cycleSummary.previousBillSettled ->
                        "$rangeLabel • Last bill paid"
                    else ->
                        "Cycle $rangeLabel"
                }
                val latestTime = cardTxns.maxOfOrNull { effectiveTimeMs(it) } ?: 0L
                if (!isAccountVisible(latestTime, cycleSummary.totalOutstandingPaise != 0L, cutoffMs)) continue

                results += AccountBalanceSummary(
                    entry = entry,
                    pan = pan,
                    isCard = true,
                    amountPaise = cycleSummary.totalOutstandingPaise,
                    subtitle = subtitle,
                    updatedAtMs = latestTime,
                    cycleSummary = cycleSummary,
                    cycleConfig = config,
                )
            }
        }
    }

    return results.sortedByDescending { it.updatedAtMs }
}

private const val MAX_BALANCE_EXTRAPOLATION_MS = 45L * 24L * 60L * 60L * 1000L
internal const val ACCOUNT_ACTIVITY_WINDOW_DAYS = 180L
private const val DAY_MS = 24L * 60L * 60L * 1000L

internal fun accountActivityCutoffMs(today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Long =
    today.minusDays(ACCOUNT_ACTIVITY_WINDOW_DAYS).atStartOfDay(zone).toInstant().toEpochMilli()

internal fun isAccountVisible(
    lastActivityMs: Long,
    hasOutstandingOrBalance: Boolean,
    cutoffMs: Long,
): Boolean = lastActivityMs >= cutoffMs || hasOutstandingOrBalance

internal fun effectiveTimeMs(tx: TransactionEntity): Long =
    if (tx.smsTimeMs > 0L) tx.smsTimeMs else tx.dateMs

internal fun groupCardTransactionsByPan(
    entryTxns: List<TransactionEntity>,
    panMapByEntry: Map<String, Map<String, String>>,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
): List<Pair<String?, List<TransactionEntity>>> {
    if (entryTxns.isEmpty()) return emptyList()
    val rawPanById = entryTxns.associate { it.id to canonicalPanOf(it, panMapByEntry) }
    val longKnownPans = entryTxns
        .filter { it.transactionType == "credit_card" || it.smsType == "statement" }
        .mapNotNull { rawPanById[it.id] }
        .filter { it.length >= 3 }
        .distinct()

    fun resolvePan(tx: TransactionEntity): String? {
        val raw = rawPanById[tx.id] ?: return null
        if (raw.length >= 3) return raw
        return longKnownPans.filter { it.endsWith(raw) }.singleOrNull()
    }

    val knownCardPans = entryTxns
        .filter { it.transactionType == "credit_card" || it.smsType == "statement" }
        .mapNotNull(::resolvePan)
        .distinct()
        .sorted()
    if (knownCardPans.isEmpty()) return listOf(null to entryTxns)
    if (knownCardPans.size == 1) return listOf(knownCardPans.single() to entryTxns)

    val byPan = linkedMapOf<String, MutableList<TransactionEntity>>()
    knownCardPans.forEach { byPan[it] = mutableListOf() }
    val unassigned = mutableListOf<TransactionEntity>()
    for (tx in entryTxns) {
        val pan = resolvePan(tx)
        if (pan != null && pan in byPan) byPan.getValue(pan).add(tx) else unassigned.add(tx)
    }

    val panByTxnId = entryTxns.associate { it.id to resolvePan(it) }
    val stillUnassigned = mutableListOf<TransactionEntity>()
    for (tx in unassigned) {
        val linkedPan = when {
            tx.transactionType == "card_bill_payment" ->
                linkedChildrenByParentId[tx.id].orEmpty()
                    .firstNotNullOfOrNull { child -> panByTxnId[child.id] }
            tx.smsType == "statement" ->
                tx.linkedTxnId?.let { panByTxnId[it] }
            else -> null
        }
        if (linkedPan != null && linkedPan in byPan) {
            byPan.getValue(linkedPan).add(tx)
        } else {
            stillUnassigned += tx
        }
    }

    if (stillUnassigned.isNotEmpty()) {
        val newestMs = entryTxns.maxOf { effectiveTimeMs(it) }
        val activeCutoffMs = newestMs - ACCOUNT_ACTIVITY_WINDOW_DAYS * DAY_MS
        val activePans = knownCardPans.filter { pan ->
            byPan.getValue(pan).any { effectiveTimeMs(it) >= activeCutoffMs }
        }
        val singleActivePan = activePans.singleOrNull()
        if (singleActivePan != null) {
            val target = byPan.getValue(singleActivePan)
            for (tx in stillUnassigned) {
                val attachable = tx.smsType == "statement" ||
                    tx.transactionType == "card_bill_payment" ||
                    tx.transactionType == "credit_card"
                if (attachable) target.add(tx)
            }
        }
    }
    return knownCardPans.map { it to byPan.getValue(it) }
}

internal fun transactionSourceLabel(sender: String): String {
    if (PaymentNotifications.isGmailEmailSender(sender)) return "Gmail"
    PaymentNotifications.sourceLabel(sender)?.let { return "$it notification" }
    return "SMS"
}

/** Where a row came from, in plain words: "SMS", "Gmail", "Gmail notification", "Added by hand", "Shared text". */
fun transactionSourceLabel(tx: TransactionEntity): String = when {
    tx.patternUid == "manual" && tx.sender == "Pasted" -> "Shared text"
    tx.patternUid == "manual" -> "Added by hand"
    else -> transactionSourceLabel(tx.sender)
}

fun friendlyLinkStatus(
    tx: TransactionEntity,
    linkedChildren: List<TransactionEntity>,
    showNotificationCopy: Boolean = false,
): String? {
    when (tx.linkKind) {
        LinkKinds.REFUND -> return "Linked refund"
        LinkKinds.PEER_RETURN -> return "Linked return"
        LinkKinds.BILL_CONFIRMATION -> return "Confirmed bill"
        LinkKinds.CARD_REPAYMENT -> return "Card bill payment"
        LinkKinds.AUTOPAY_ALERT -> return "Paid via AutoPay"
        LinkKinds.UNCONFIRMED_RESOLVED -> return "Confirmed debit"
        LinkKinds.DUPLICATE_NOTICE -> return if (PaymentNotifications.isNotificationLikeSender(tx.sender)) {
            "Also came as ${transactionSourceLabel(tx)}"
        } else {
            "Duplicate SMS merged"
        }
        LinkKinds.BILL_SETTLED -> return "Bill paid"
        LinkKinds.SELF_TRANSFER -> return "Self transfer"
        LinkKinds.WALLET_TOPUP -> return "Wallet top-up"
        LinkKinds.SETTLEMENT -> return "Settlement receipt"
        LinkKinds.PASS_THROUGH -> return "Passed on"
    }
    if (linkedChildren.any { it.linkKind == LinkKinds.REFUND }) return "Refunded"
    if (linkedChildren.any { it.linkKind == LinkKinds.PEER_RETURN }) return "Returned"
    if (linkedChildren.any { it.linkKind == LinkKinds.BILL_CONFIRMATION }) return "Bill confirmed"
    if (linkedChildren.any { it.linkKind == LinkKinds.BILL_SETTLED }) return "Bill paid"
    if (linkedChildren.any { it.linkKind == LinkKinds.CARD_REPAYMENT }) return "Card bill payment"
    if (linkedChildren.any { it.linkKind == LinkKinds.PASS_THROUGH }) return "Passed on"
    val notificationCopy = linkedChildren.firstOrNull {
        it.linkKind == LinkKinds.DUPLICATE_NOTICE && PaymentNotifications.isNotificationLikeSender(it.sender)
    }
    // Lists stay quiet about a merged notification/email copy; the details sheet names it.
    if (notificationCopy != null && showNotificationCopy) {
        return "Also came as ${transactionSourceLabel(notificationCopy)}"
    }
    if (linkedChildren.any {
            it.linkKind == LinkKinds.DUPLICATE_NOTICE && !PaymentNotifications.isNotificationLikeSender(it.sender)
        }
    ) {
        return "Duplicate SMS merged"
    }
    if (linkedChildren.any { it.linkKind == LinkKinds.SELF_TRANSFER }) return "Self transfer"
    if (linkedChildren.any { it.linkKind == LinkKinds.WALLET_TOPUP }) return "Wallet top-up"
    if (linkedChildren.any { it.linkKind == LinkKinds.SETTLEMENT }) return "Settlement"
    return null
}

internal fun countWords(count: Int, singular: String, plural: String = singular + "s"): String {
    val number = String.format(Locale.US, "%,d", count)
    return if (count == 1) "1 $singular" else "$number $plural"
}

internal fun settlementReceiptsLabel(linkedChildren: List<TransactionEntity>): String? {
    val receipts = linkedChildren.count { it.linkKind == LinkKinds.SETTLEMENT }
    if (receipts == 0) return null
    return countWords(receipts, "receipt")
}

internal fun settlementSubtitle(
    tx: TransactionEntity,
    linkedChildren: List<TransactionEntity>,
): String? {
    val receipts = settlementReceiptsLabel(linkedChildren) ?: return null
    val entry = tx.entry.trim()
    val account = if (entry.isEmpty()) {
        null
    } else {
        val last4 = tx.pan?.filter(Char::isDigit)?.takeLast(4)
        if (last4.isNullOrBlank()) entry else "$entry ••$last4"
    }
    return if (account == null) receipts else "$receipts • $account"
}

fun friendlyTypeLabel(tx: TransactionEntity): String = when {
    tx.smsType == "statement" -> "Bill due"
    tx.transactionCategory == "upcoming" -> "Upcoming"
    isRefundLikeTransaction(tx) -> "Refund"
    tx.transactionCategory == "autopay" -> "AutoPay"
    tx.transactionCategory == "unconfirmed" -> "Not confirmed"
    tx.transactionType == "card_bill_payment" -> "Card repayment"
    tx.transactionType == "internal_transfer" -> "Internal transfer"
    tx.transactionType == "bill_pay" -> "Bill payment"
    tx.transactionType == "credit_card" -> "Credit card"
    tx.transactionType == "debit_card" -> "Debit card"
    tx.transactionType == "upi_credit" -> if (tx.isIncome) "Income" else "UPI credit"
    tx.transactionType == "upi" -> "UPI"
    tx.transactionType == "wallet" -> "Wallet"
    tx.transactionType == "gift_card" -> "Gift card"
    tx.transactionType == "payment" -> "Payment"
    tx.transactionType == "imps" -> "IMPS"
    tx.transactionType == "credit" -> if (tx.isIncome) "Income" else "Credit"
    else -> "Transaction"
}

fun sortTransactionsNewestFirst(
    items: List<TransactionEntity>,
    zone: ZoneId = ZoneId.systemDefault(),
): List<TransactionEntity> = items.sortedWith(newestFirstTransactionComparator(zone))

fun friendlyTitle(
    tx: TransactionEntity,
    linkedChildren: List<TransactionEntity> = emptyList(),
): String {
    val confirmedBillerPos = linkedChildren
        .firstOrNull { it.linkKind == LinkKinds.BILL_CONFIRMATION }
        ?.pos
        ?.takeIf { it.isNotBlank() }
    if (confirmedBillerPos != null && LinkEngine.isAggregatorPos(tx.pos)) {
        return confirmedBillerPos
    }
    return formatDisplayMerchantPos(tx.pos) ?: "${tx.entry} • ${friendlyTypeLabel(tx)}"
}

private val upiPosEnvelopeRegex = Regex(
    """^(?:UPI|IMPS|NEFT)/P2[AMP]/\d+/(.+)$""",
    RegexOption.IGNORE_CASE,
)

internal fun formatDisplayMerchantPos(pos: String?): String? {
    val trimmed = pos?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val unwrapped = upiPosEnvelopeRegex.matchEntire(trimmed)
        ?.groupValues
        ?.getOrNull(1)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: trimmed
    return unwrapped.replace(Regex("\\s+"), " ")
}

fun friendlySubtitle(
    tx: TransactionEntity,
    linkedChildren: List<TransactionEntity> = emptyList(),
): String {
    settlementSubtitle(tx, linkedChildren)?.let { return it }
    val hasPos = !tx.pos.isNullOrBlank()
    val panPart = tx.pan?.takeIf { it.isNotBlank() }?.let { "••${it.takeLast(4)}" }
    val statusPart = when {
        tx.excludeFromExpense -> "Not counted in Spends"
        tx.category == Categories.SELF_TRANSFER ->
            friendlyLinkStatus(tx, linkedChildren) ?: "Self transfer"
        else -> friendlyLinkStatus(tx, linkedChildren)
    }
    val categoryPart = when {
        tx.category == Categories.SELF_TRANSFER -> null
        tx.isIncome && (tx.category.isNullOrBlank() || tx.category == Categories.CREDITS) ->
            Categories.INCOME
        else -> tx.category?.takeIf { it != Categories.UNCATEGORIZED }
    }
    val base = if (hasPos || tx.patternUid == "manual") {
        listOfNotNull(tx.entry, panPart, categoryPart, statusPart ?: friendlyTypeLabel(tx)).joinToString(" • ")
    } else {
        listOfNotNull(
            panPart,
            categoryPart,
            statusPart ?: PaymentNotifications.sourceLabel(tx.sender) ?: RulesEngine.headerOf(tx.sender),
        ).joinToString(" • ")
    }
    return base
}

fun badgeText(kind: TxKind, tx: TransactionEntity): String = when (kind) {
    TxKind.BILL -> "BL"
    TxKind.TRANSFER -> "⇄"
    TxKind.INCOME, TxKind.CREDIT -> "↙"
    TxKind.SPEND -> when (tx.transactionType) {
        "credit_card", "debit_card" -> "CD"
        "imps" -> "IM"
        else -> "↗"
    }
}

fun amountPrefix(kind: TxKind): String = when (kind) {
    TxKind.INCOME, TxKind.CREDIT -> "+"
    TxKind.SPEND -> "↗ "
    TxKind.TRANSFER -> "⇄ "
    TxKind.BILL -> ""
}

private const val MINUS_SIGN = "\u2212"

/** Integer-only paise display with Indian lakh/crore grouping (e.g. ₹1,24,500, −₹400). */
fun formatInrPaise(amountPaise: Paise, forceDecimals: Boolean = false): String {
    val sign = if (amountPaise < 0) MINUS_SIGN else ""
    val absVal = abs(amountPaise)
    val rupees = absVal / 100
    val paise = absVal % 100
    val grouped = formatIndianInteger(rupees.toString())
    val decimalPart = if (paise > 0L || forceDecimals) {
        ".${paise.toString().padStart(2, '0')}"
    } else {
        ""
    }
    return "$sign₹$grouped$decimalPart"
}

/** Compact integer-only rupee label for month chart bars (e.g. ₹12.2K, ₹1.4L, ₹850, −₹400). */
fun formatCompactInrPaise(amountPaise: Paise): String {
    val sign = if (amountPaise < 0) MINUS_SIGN else ""
    val rupees = abs(amountPaise) / 100
    val body = when {
        rupees >= 100_000L -> {
            val tenths = (rupees + 5_000L) / 10_000L
            val whole = tenths / 10
            val dec = tenths % 10
            if (dec == 0L) "${whole}L" else "$whole.${dec}L"
        }
        rupees >= 1_000L -> {
            val tenths = (rupees + 50L) / 100L
            val whole = tenths / 10
            val dec = tenths % 10
            if (dec == 0L) "${whole}K" else "$whole.${dec}K"
        }
        else -> rupees.toString()
    }
    return "$sign₹$body"
}

internal fun formatInrPaiseSpoken(amountPaise: Paise): String =
    formatInrPaise(amountPaise)
        .removePrefix("₹")
        .replace("${MINUS_SIGN}₹", MINUS_SIGN)

private fun formatIndianInteger(digits: String): String {
    if (digits.length <= 3) return digits
    val lastThree = digits.takeLast(3)
    val prefix = digits.dropLast(3)
    val chunks = mutableListOf<String>()
    var idx = prefix.length
    while (idx > 0) {
        val start = maxOf(0, idx - 2)
        chunks.add(prefix.substring(start, idx))
        idx = start
    }
    chunks.reverse()
    return chunks.joinToString(",") + "," + lastThree
}

private val sameYearDateFmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val otherYearDateFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val timeFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
private val monthYearFmt = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)
private val shortMonthFmt = DateTimeFormatter.ofPattern("MMM''yy", Locale.ENGLISH)

fun yearMonthOf(dateMs: Long, zone: ZoneId = ZoneId.systemDefault()): YearMonth =
    YearMonth.from(Instant.ofEpochMilli(dateMs).atZone(zone).toLocalDate())

fun formatMonthLabel(month: YearMonth): String = month.format(monthYearFmt)

fun formatShortMonthLabel(month: YearMonth): String = month.format(shortMonthFmt)

fun formatCardCycleRange(window: CardCycleWindow): String =
    "${window.startDate.format(sameYearDateFmt)} – ${window.closeDate.format(sameYearDateFmt)}"

fun formatShortDayMonth(date: LocalDate, today: LocalDate = LocalDate.now()): String =
    date.format(if (date.year == today.year) sameYearDateFmt else otherYearDateFmt)

fun formatCycleSmsGapNote(
    paidPaise: Paise,
    smsNetPaise: Paise,
    amountText: (Paise) -> String,
): String? {
    if (smsNetPaise <= 0L || paidPaise <= 0L) return null
    val diff = paidPaise - smsNetPaise
    if (abs(diff) < 100L) return null
    return if (diff > 0L) {
        "From your messages: ${amountText(smsNetPaise)} · ${amountText(diff)} more on the card bill"
    } else {
        "From your messages: ${amountText(smsNetPaise)} · ${amountText(-diff)} was refunded or discounted"
    }
}

fun formatCycleOverpaidNote(
    paidPaise: Paise,
    trackedPaise: Paise,
    amountText: (Paise) -> String,
): String? {
    if (trackedPaise <= 0L || paidPaise <= trackedPaise) return null
    val excess = paidPaise - trackedPaise
    if (excess < 100L) return null
    return "Paid ${amountText(excess)} more than your messages show"
}

fun formatDateRangePill(startMs: Long, endMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val start = formatShortDayMonth(Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate())
    val end = formatShortDayMonth(Instant.ofEpochMilli(endMs).atZone(zone).toLocalDate())
    return "$start – $end"
}

fun formatDisplayTimestamp(
    dateMs: Long,
    smsTimeMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
    alwaysShowYear: Boolean = false,
): String {
    val txDate = Instant.ofEpochMilli(dateMs).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val dayText = when {
        alwaysShowYear -> txDate.format(otherYearDateFmt)
        txDate == today -> "Today"
        txDate == today.minusDays(1) -> "Yesterday"
        else -> txDate.format(if (txDate.year == today.year) sameYearDateFmt else otherYearDateFmt)
    }

    val clockSourceMs = when {
        smsTimeMs > 0L -> smsTimeMs
        Instant.ofEpochMilli(dateMs).atZone(zone).toLocalTime() != LocalTime.MIDNIGHT -> dateMs
        else -> 0L
    }
    if (clockSourceMs <= 0L) return dayText

    val clockText = Instant.ofEpochMilli(clockSourceMs)
        .atZone(zone)
        .toLocalTime()
        .format(timeFmt)
        .lowercase(Locale.ENGLISH)
    return "$dayText, $clockText"
}

fun formatReviewReason(reason: String): String = when (reason) {
    "no_sender_rule" -> "New sender"
    "sender_no_pattern_match" -> "Unrecognized format"
    "matched_no_amount" -> "Missing amount"
    else -> reason
}

enum class ReviewGuessKind {
    TXN_SPEND,
    TXN_INCOME,
    BILL,
    UPCOMING,
    UNCLEAR,
    NOT_TXN,
}

data class ReviewSuggestion(
    val kind: ReviewGuessKind,
    val amountPaise: Paise?,
)

// Core owns the heuristics so ingest triage and this UI guess share one rule set.
fun inferReviewSuggestion(sender: String?, body: String): ReviewSuggestion {
    val core = ReviewSuggester.suggest(sender, body)
    val kind = when (core.kind) {
        ReviewSuggestionKind.SPEND -> ReviewGuessKind.TXN_SPEND
        ReviewSuggestionKind.INCOME -> ReviewGuessKind.TXN_INCOME
        ReviewSuggestionKind.BILL -> ReviewGuessKind.BILL
        ReviewSuggestionKind.UPCOMING -> ReviewGuessKind.UPCOMING
        ReviewSuggestionKind.UNCLEAR -> ReviewGuessKind.UNCLEAR
        ReviewSuggestionKind.NOT_TXN -> ReviewGuessKind.NOT_TXN
    }
    return ReviewSuggestion(kind = kind, amountPaise = core.amountPaise)
}

fun formatPaiseForInput(amountPaise: Paise?): String {
    amountPaise ?: return ""
    val absVal = abs(amountPaise)
    val rupees = absVal / 100
    val paise = absVal % 100
    return if (paise == 0L) rupees.toString() else "$rupees.${paise.toString().padStart(2, '0')}"
}
