package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.app.TxnScopes
import app.track.app.toSettlementCandidate
import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds
import app.track.core.parser.Paise
import app.track.core.parser.SettlementMatcher
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class BusinessSettlementStatus {
    SETTLED,
    DIFFERS,
    NOT_SETTLED,
    AWAITING,
}

/** A settlement credit a receipt day resolves to; [linked] is a persisted [LinkKinds.SETTLEMENT] link. */
data class BusinessSettlementRef(
    val provider: String,
    val date: LocalDate,
    val amountPaise: Paise,
    val linked: Boolean,
)

sealed interface BusinessDailyEntry {
    val date: LocalDate
}

data class BusinessReceiptDay(
    override val date: LocalDate,
    val provider: String,
    val receiptPaise: Paise,
    val receiptCount: Int,
    val settlement: BusinessSettlementRef? = null,
    /** Signed receipts minus settlement: positive means the settlement is lower than the day's receipts. */
    val gapPaise: Paise? = null,
    val status: BusinessSettlementStatus,
    /** Representative receipt row for opening the transaction sheet from this list row. */
    val sampleTxnId: Long? = null,
) : BusinessDailyEntry

data class BusinessSettlementLine(
    override val date: LocalDate,
    val provider: String,
    val amountPaise: Paise,
    val transactionId: Long,
) : BusinessDailyEntry

data class BusinessSettlementWarning(
    val receiptDate: LocalDate,
    val settlementDate: LocalDate,
    val provider: String,
    val settlementPaise: Paise,
    val receiptsPaise: Paise,
    val excessPaise: Paise,
    /** Excess as a percentage of the receipts, rounded up so any value above 5% reads above 5. */
    val excessPercent: Int,
)

data class BusinessCostBucket(
    val label: String,
    val amountPaise: Paise,
    val count: Int,
    val sharePercent: Int,
    /** Representative transaction for opening the scope switch from this list row. */
    val sampleTxnId: Long? = null,
)

data class BusinessAccountOption(
    val key: AccountKey,
    val label: String,
)

data class BusinessMonthTakings(
    val month: YearMonth,
    val takingsPaise: Paise,
)

data class BusinessSummary(
    val month: YearMonth,
    val takingsPaise: Paise = 0L,
    val costsPaise: Paise = 0L,
    val netPaise: Paise = 0L,
    val entries: List<BusinessDailyEntry> = emptyList(),
    val warnings: List<BusinessSettlementWarning> = emptyList(),
    val topPayees: List<BusinessCostBucket> = emptyList(),
    val topCategories: List<BusinessCostBucket> = emptyList(),
    val accounts: List<BusinessAccountOption> = emptyList(),
    val months: List<BusinessMonthTakings> = emptyList(),
)

internal fun settlementProviderLabel(provider: String): String = when (provider.lowercase()) {
    "phonepe" -> "PhonePe"
    "paytm" -> "Paytm"
    "googlepay" -> "Google Pay"
    else -> provider.replaceFirstChar { it.uppercase() }
}

internal fun businessAccountOptions(keys: Set<AccountKey>): List<BusinessAccountOption> =
    keys.sortedWith(compareBy({ it.entry }, { it.pan })).map { key ->
        BusinessAccountOption(
            key = key,
            label = businessAccountLabel(key.entry, key.pan.takeIf { it.isNotBlank() }),
        )
    }

internal fun encodeAccountKey(key: AccountKey?): String =
    key?.let { "${it.entry}\u0000${it.pan}" }.orEmpty()

internal fun decodeAccountKey(encoded: String): AccountKey? {
    if (encoded.isEmpty()) return null
    val parts = encoded.split('\u0000', limit = 2)
    if (parts.size != 2) return null
    return AccountKey(parts[0], parts[1])
}

private const val TOP_BUCKET_LIMIT = 5

private val nonFlowLinkKinds = setOf(
    LinkKinds.DUPLICATE_NOTICE,
    LinkKinds.UNCONFIRMED_RESOLVED,
    LinkKinds.BILL_CONFIRMATION,
    LinkKinds.BILL_SETTLED,
    LinkKinds.PASS_THROUGH,
)

private fun providerOf(category: String?, suffix: String): String? =
    category?.takeIf { it.endsWith(suffix) }?.removeSuffix(suffix)?.takeIf { it.isNotEmpty() }

private fun providerOfReceipt(category: String?): String? = providerOf(category, "_receipt")

private fun providerOfSettlement(category: String?): String? = providerOf(category, "_settlement")

private fun localDateOf(dateMs: Long, zone: ZoneId): LocalDate =
    Instant.ofEpochMilli(dateMs).atZone(zone).toLocalDate()

private fun isOwnAccountTransfer(tx: TransactionEntity): Boolean =
    tx.category == Categories.SELF_TRANSFER ||
        tx.linkKind == LinkKinds.SELF_TRANSFER ||
        tx.linkKind == LinkKinds.CARD_REPAYMENT ||
        tx.linkKind == LinkKinds.WALLET_TOPUP ||
        tx.transactionType == "internal_transfer" ||
        tx.transactionType == "card_bill_payment"

private fun isOtherBusinessCredit(tx: TransactionEntity): Boolean {
    if (tx.transactionType != "credit" && tx.transactionType != "upi_credit") return false
    if (isRefundLikeTransaction(tx)) return false
    if (isOwnAccountTransfer(tx)) return false
    val kind = classifyTx(tx)
    return kind == TxKind.CREDIT || kind == TxKind.INCOME
}

private fun isBusinessDebit(tx: TransactionEntity): Boolean {
    if (tx.amountPaise <= 0L) return false
    if (tx.excludeFromExpense) return false
    if (tx.transactionType == "credit" || tx.transactionType == "upi_credit") return false
    if (isRefundLikeTransaction(tx)) return false
    if (isOwnAccountTransfer(tx)) return false
    return classifyTx(tx) == TxKind.SPEND || classifyTx(tx) == TxKind.BILL
}

private data class ReceiptDayKey(
    val date: LocalDate,
    val provider: String,
)

private data class SettlementAttachment(
    val settlement: TransactionEntity,
    val receipts: List<TransactionEntity>,
    val linked: Boolean,
    val provider: String,
    val gapPaise: Paise,
) {
    val receiptTotalPaise: Paise get() = receipts.sumOf { it.amountPaise }
}

/**
 * Month summary for business accounts (income basis B).
 *
 * Takings are settlement credits (by settlement credit date) plus other business
 * credits (by credit date); receipts are detail only and never added on top.
 * Costs are business-account debits, excluding own-account transfers, card
 * repayments and wallet top-ups. The daily view is keyed by receipt date: a
 * receipt on the 31st settled on the 1st stays on the 31st in the daily list
 * while the takings month follows the settlement credit date, so month totals
 * and daily rows can differ at a month boundary by design.
 *
 * Receipts resolve to a settlement in this order: a persisted settlement link,
 * a [SettlementMatcher] candidate (auto/suggest gap), then a same-provider
 * next-day settlement for reconciliation display (marked unlinked). Receipts
 * with no settlement are only flagged "not settled yet" once today is D+2.
 * Settlements with no receipts (Paytm, or an unmatched settlement) become their
 * own dated lines; a settlement above the receipts it resolves to by more than
 * 5% of the settlement emits a warning. Only the first five payees and
 * categories are returned, ranked by amount.
 *
 * A row is business when [resolveTxnScope] says so, which is decided only by
 * the account role. The account filter narrows to rows on that business
 * account (and its settlement receipts).
 */
internal fun deriveBusinessSummary(
    transactions: List<TransactionEntity>,
    businessAccountKeys: Set<AccountKey>,
    month: YearMonth,
    selectedAccount: AccountKey? = null,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
    excludedTransactionIds: Set<Long> = emptySet(),
): BusinessSummary {
    val accounts = businessAccountOptions(businessAccountKeys)
    if (businessAccountKeys.isEmpty()) return BusinessSummary(month = month, accounts = accounts)
    val effectiveSelected = selectedAccount?.takeIf { it in businessAccountKeys }

    val keyByTxnId = buildAccountKeyMap(transactions)
    val settlementAccounts = settlementAccountsByProvider(transactions, keyByTxnId)
    val passThroughParentIds = transactions.asSequence()
        .filter { it.linkKind == LinkKinds.PASS_THROUGH }
        .mapNotNullTo(HashSet()) { it.linkedTxnId }
    val scoped = transactions.filter { tx ->
        tx.smsType == "transaction" &&
            tx.linkKind !in nonFlowLinkKinds &&
            tx.id !in passThroughParentIds &&
            tx.id !in excludedTransactionIds &&
            tx.transactionCategory != "upcoming" &&
            tx.transactionCategory != "unconfirmed" &&
            resolveTxnScope(tx, keyByTxnId, businessAccountKeys, settlementAccounts) ==
            TxnScopes.BUSINESS &&
            belongsToSelectedBusinessAccount(tx, effectiveSelected, keyByTxnId, settlementAccounts)
    }
    if (scoped.isEmpty()) return BusinessSummary(month = month, accounts = accounts)

    var settlementTakings = 0L
    var otherTakings = 0L
    var costs = 0L
    val monthSet = HashSet<YearMonth>()
    val takingsByMonth = HashMap<YearMonth, Long>()
    val payeeLabels = HashMap<String, String>()
    val payeeAmounts = HashMap<String, Long>()
    val payeeCounts = HashMap<String, Int>()
    val payeeSampleIds = HashMap<String, Long>()
    val categoryAmounts = HashMap<String, Long>()
    val categoryCounts = HashMap<String, Int>()
    val categorySampleIds = HashMap<String, Long>()

    for (tx in scoped) {
        val txMonth = yearMonthOf(tx.dateMs, zone)
        monthSet += txMonth
        when {
            providerOfSettlement(tx.transactionCategory) != null -> {
                takingsByMonth[txMonth] = (takingsByMonth[txMonth] ?: 0L) + tx.amountPaise
                if (txMonth == month) settlementTakings += tx.amountPaise
            }

            providerOfReceipt(tx.transactionCategory) != null -> Unit

            isOtherBusinessCredit(tx) -> {
                takingsByMonth[txMonth] = (takingsByMonth[txMonth] ?: 0L) + tx.amountPaise
                if (txMonth == month) otherTakings += tx.amountPaise
            }

            isBusinessDebit(tx) -> if (txMonth == month) {
                costs += tx.amountPaise
                val displayPos = formatDisplayMerchantPos(tx.pos)
                val payeeKey = Categories.merchantKey(tx.pos) ?: tx.entry.trim().lowercase()
                if (payeeKey !in payeeLabels) payeeLabels[payeeKey] = displayPos ?: tx.entry
                payeeAmounts[payeeKey] = (payeeAmounts[payeeKey] ?: 0L) + tx.amountPaise
                payeeCounts[payeeKey] = (payeeCounts[payeeKey] ?: 0) + 1
                if (tx.id > (payeeSampleIds[payeeKey] ?: Long.MIN_VALUE)) payeeSampleIds[payeeKey] = tx.id
                val category = tx.category?.takeIf { it.isNotBlank() } ?: Categories.UNCATEGORIZED
                categoryAmounts[category] = (categoryAmounts[category] ?: 0L) + tx.amountPaise
                categoryCounts[category] = (categoryCounts[category] ?: 0) + 1
                if (tx.id > (categorySampleIds[category] ?: Long.MIN_VALUE)) {
                    categorySampleIds[category] = tx.id
                }
            }
        }
    }

    val receipts = scoped.filter { providerOfReceipt(it.transactionCategory) != null && it.amountPaise > 0L }
    val settlements = scoped.filter { providerOfSettlement(it.transactionCategory) != null && it.amountPaise > 0L }
    val receiptById = receipts.associateBy { it.id }
    val settlementById = settlements.associateBy { it.id }

    val linkedBySettlementId = HashMap<Long, MutableList<TransactionEntity>>()
    for (receipt in receipts) {
        if (receipt.linkKind != LinkKinds.SETTLEMENT) continue
        val parentId = receipt.linkedTxnId ?: continue
        if (parentId !in settlementById) continue
        linkedBySettlementId.getOrPut(parentId) { ArrayList() } += receipt
    }

    val openReceipts = receipts.filter { it.linkKind == null && it.linkedTxnId == null && !it.linkLockedByUser }
    val openSettlements = settlements.filter {
        it.id !in linkedBySettlementId &&
            it.linkKind == null &&
            it.linkedTxnId == null &&
            !it.linkLockedByUser
    }
    val candidateGroups = SettlementMatcher.findGroups(
        (openReceipts + openSettlements).map { it.toSettlementCandidate() },
        zone,
    )

    val attachments = ArrayList<SettlementAttachment>()
    for ((settlementId, linkedReceipts) in linkedBySettlementId) {
        val settlement = settlementById[settlementId] ?: continue
        val provider = providerOfSettlement(settlement.transactionCategory) ?: continue
        attachments += SettlementAttachment(
            settlement = settlement,
            receipts = linkedReceipts,
            linked = true,
            provider = provider,
            gapPaise = linkedReceipts.sumOf { it.amountPaise } - settlement.amountPaise,
        )
    }
    for (group in candidateGroups) {
        val settlement = settlementById[group.settlementId] ?: continue
        val provider = providerOfSettlement(settlement.transactionCategory) ?: continue
        val groupReceipts = group.receiptIds.mapNotNull(receiptById::get)
        if (groupReceipts.isEmpty()) continue
        attachments += SettlementAttachment(
            settlement = settlement,
            receipts = groupReceipts,
            linked = false,
            provider = provider,
            gapPaise = groupReceipts.sumOf { it.amountPaise } - settlement.amountPaise,
        )
    }

    val receiptBuckets = receipts.groupBy { receipt ->
        ReceiptDayKey(
            date = localDateOf(receipt.dateMs, zone),
            provider = providerOfReceipt(receipt.transactionCategory)!!,
        )
    }
    val attachmentsByDay = HashMap<ReceiptDayKey, MutableList<SettlementAttachment>>()
    val pairedSettlementIds = HashSet<Long>()
    for (attachment in attachments) {
        pairedSettlementIds += attachment.settlement.id
        for (day in attachment.receipts.map { localDateOf(it.dateMs, zone) }.distinct()) {
            val key = ReceiptDayKey(day, attachment.provider)
            if (key in receiptBuckets) {
                attachmentsByDay.getOrPut(key) { ArrayList() } += attachment
            }
        }
    }

    val settlementsByProviderDay = settlements.groupBy {
        ReceiptDayKey(
            date = localDateOf(it.dateMs, zone),
            provider = providerOfSettlement(it.transactionCategory)!!,
        )
    }
    for (key in receiptBuckets.keys) {
        if (attachmentsByDay[key].orEmpty().isNotEmpty()) continue
        val nextDayKey = ReceiptDayKey(key.date.plusDays(1), key.provider)
        val settlement = settlementsByProviderDay[nextDayKey].orEmpty()
            .filter {
                it.id !in pairedSettlementIds &&
                    it.linkKind == null &&
                    it.linkedTxnId == null &&
                    !it.linkLockedByUser
            }
            .minWithOrNull(compareBy({ it.dateMs }, { it.id }))
            ?: continue
        val bucket = receiptBuckets.getValue(key)
        val fallback = SettlementAttachment(
            settlement = settlement,
            receipts = bucket,
            linked = false,
            provider = key.provider,
            gapPaise = bucket.sumOf { it.amountPaise } - settlement.amountPaise,
        )
        attachmentsByDay.getOrPut(key) { ArrayList() } += fallback
        pairedSettlementIds += settlement.id
    }

    val primaryByDay = attachmentsByDay.mapValues { (_, list) ->
        list.sortedWith(
            compareByDescending<SettlementAttachment> { it.receipts.size }
                .thenByDescending { it.linked }
                .thenBy { it.settlement.dateMs }
                .thenBy { it.settlement.id },
        ).first()
    }

    val warningBySettlement = LinkedHashMap<Long, BusinessSettlementWarning>()
    for (attachment in primaryByDay.values) {
        val settlement = attachment.settlement
        val receiptsPaise = attachment.receiptTotalPaise
        if (settlement.amountPaise <= receiptsPaise) continue
        val excessPaise = settlement.amountPaise - receiptsPaise
        if (excessPaise * 20L <= receiptsPaise) continue
        val receiptDates = attachment.receipts.map { localDateOf(it.dateMs, zone) }
        val receiptDate = receiptDates.maxOrNull() ?: continue
        val settlementDate = localDateOf(settlement.dateMs, zone)
        if (YearMonth.from(receiptDate) != month && YearMonth.from(settlementDate) != month) continue
        val excessPercent = ((excessPaise * 100L + receiptsPaise - 1L) / receiptsPaise)
            .toInt()
            .coerceAtLeast(1)
        warningBySettlement[settlement.id] = BusinessSettlementWarning(
            receiptDate = receiptDate,
            settlementDate = settlementDate,
            provider = attachment.provider,
            settlementPaise = settlement.amountPaise,
            receiptsPaise = receiptsPaise,
            excessPaise = excessPaise,
            excessPercent = excessPercent,
        )
    }

    val entries = ArrayList<BusinessDailyEntry>()
    for ((key, bucket) in receiptBuckets) {
        if (YearMonth.from(key.date) != month) continue
        val receiptPaise = bucket.sumOf { it.amountPaise }
        val attachment = primaryByDay[key]
        if (attachment == null) {
            val daysSince = ChronoUnit.DAYS.between(key.date, today)
            entries += BusinessReceiptDay(
                date = key.date,
                provider = key.provider,
                receiptPaise = receiptPaise,
                receiptCount = bucket.size,
                settlement = null,
                gapPaise = null,
                status = if (daysSince >= 2L) {
                    BusinessSettlementStatus.NOT_SETTLED
                } else {
                    BusinessSettlementStatus.AWAITING
                },
                sampleTxnId = bucket.maxOfOrNull { it.id },
            )
        } else {
            val settlement = attachment.settlement
            entries += BusinessReceiptDay(
                date = key.date,
                provider = key.provider,
                receiptPaise = receiptPaise,
                receiptCount = bucket.size,
                settlement = BusinessSettlementRef(
                    provider = attachment.provider,
                    date = localDateOf(settlement.dateMs, zone),
                    amountPaise = settlement.amountPaise,
                    linked = attachment.linked,
                ),
                gapPaise = attachment.gapPaise,
                status = if (attachment.gapPaise == 0L) {
                    BusinessSettlementStatus.SETTLED
                } else {
                    BusinessSettlementStatus.DIFFERS
                },
                sampleTxnId = bucket.maxOfOrNull { it.id },
            )
        }
    }
    for (settlement in settlements) {
        if (settlement.id in pairedSettlementIds) continue
        val settlementDate = localDateOf(settlement.dateMs, zone)
        if (YearMonth.from(settlementDate) != month) continue
        val provider = providerOfSettlement(settlement.transactionCategory) ?: continue
        entries += BusinessSettlementLine(
            date = settlementDate,
            provider = provider,
            amountPaise = settlement.amountPaise,
            transactionId = settlement.id,
        )
    }
    entries.sortWith(
        compareByDescending<BusinessDailyEntry> { it.date }
            .thenBy { if (it is BusinessReceiptDay) 0 else 1 }
            .thenBy {
                when (it) {
                    is BusinessReceiptDay -> it.provider
                    is BusinessSettlementLine -> it.provider
                }
            },
    )

    val warnings = warningBySettlement.values.sortedWith(
        compareBy({ it.settlementDate }, { it.receiptDate }, { it.provider }),
    )
    val takingsPaise = settlementTakings + otherTakings
    return BusinessSummary(
        month = month,
        takingsPaise = takingsPaise,
        costsPaise = costs,
        netPaise = takingsPaise - costs,
        entries = entries,
        warnings = warnings,
        topPayees = costBuckets(payeeLabels, payeeAmounts, payeeCounts, costs, payeeSampleIds),
        topCategories = costBuckets(
            labels = categoryAmounts.keys.associateWith { it },
            amounts = categoryAmounts,
            counts = categoryCounts,
            total = costs,
            sampleIds = categorySampleIds,
        ),
        accounts = accounts,
        months = monthSet.sorted().map { BusinessMonthTakings(it, takingsByMonth[it] ?: 0L) },
    )
}

private fun belongsToSelectedBusinessAccount(
    tx: TransactionEntity,
    selectedAccount: AccountKey?,
    keyByTxnId: Map<Long, AccountKey>,
    settlementAccounts: Map<String, Set<AccountKey>>,
): Boolean {
    if (selectedAccount == null) return true
    if (keyByTxnId[tx.id] == selectedAccount) return true
    if (tx.linkKind == LinkKinds.SETTLEMENT && tx.linkedTxnId != null) {
        return keyByTxnId[tx.linkedTxnId] == selectedAccount
    }
    val receiptProvider = providerOfReceipt(tx.transactionCategory) ?: return false
    return selectedAccount in settlementAccounts[receiptProvider].orEmpty()
}

private fun costBuckets(
    labels: Map<String, String>,
    amounts: Map<String, Long>,
    counts: Map<String, Int>,
    total: Paise,
    sampleIds: Map<String, Long> = emptyMap(),
): List<BusinessCostBucket> {
    if (total <= 0L || amounts.isEmpty()) return emptyList()
    return amounts.map { (key, amount) ->
        BusinessCostBucket(
            label = labels[key] ?: key,
            amountPaise = amount,
            count = counts[key] ?: 0,
            sharePercent = ((amount * 100L + total / 2L) / total).toInt(),
            sampleTxnId = sampleIds[key],
        )
    }
        .sortedWith(
            compareByDescending<BusinessCostBucket> { it.amountPaise }
                .thenByDescending { it.count }
                .thenBy { it.label },
        )
        .take(TOP_BUCKET_LIMIT)
}
