package app.track.app.ui

import app.track.app.AccountProfileEntity
import app.track.app.AccountRoles
import app.track.app.TransactionEntity
import app.track.app.TxnScopes
import app.track.core.parser.BusinessAccountCandidate
import app.track.core.parser.BusinessAccountDetector
import app.track.core.parser.BusinessAccountRow
import app.track.core.parser.LinkKinds
import java.time.ZoneId

data class AccountKey(
    val entry: String,
    val pan: String = "",
)

data class BankAccountSetting(
    val entry: String,
    val pan: String?,
    val label: String,
    val isBusiness: Boolean,
)

internal fun businessAccountLabel(entry: String, pan: String?): String =
    if (!pan.isNullOrBlank()) "$entry ••${pan.takeLast(4)}" else "$entry Bank"

private class PanResolver(
    private val panMapByEntry: Map<String, Map<String, String>>,
    private val singlePanByEntry: Map<String, String?>,
) {
    fun resolve(tx: TransactionEntity): String? =
        canonicalPanOf(tx, panMapByEntry) ?: singlePanByEntry[tx.entry]
}

private fun buildPanResolver(transactions: List<TransactionEntity>): PanResolver {
    val panMapByEntry = transactions
        .groupBy { it.entry }
        .mapValues { (_, list) -> buildCanonicalPanMap(list.mapNotNull { it.pan }) }
    val bankTxns = transactions.filter { tx ->
        tx.smsType == "transaction" &&
            tx.linkKind != LinkKinds.DUPLICATE_NOTICE &&
            !isCardTransaction(tx) &&
            tx.transactionType !in setOf("bill_pay", "internal_transfer", "wallet")
    }
    val singlePanByEntry = bankTxns
        .groupBy { it.entry }
        .mapValues { (_, list) ->
            val pans = list.mapNotNull { canonicalPanOf(it, panMapByEntry) }.distinct()
            if (pans.size == 1) pans.first() else null
        }
    return PanResolver(panMapByEntry, singlePanByEntry)
}

internal fun buildAccountKeyMap(transactions: List<TransactionEntity>): Map<Long, AccountKey> {
    val resolver = buildPanResolver(transactions)
    val keys = HashMap<Long, AccountKey>(transactions.size)
    for (tx in transactions) {
        if (isCardTransaction(tx)) continue
        keys[tx.id] = AccountKey(tx.entry, resolver.resolve(tx).orEmpty())
    }
    return keys
}

internal fun detectBusinessAccountCandidates(
    transactions: List<TransactionEntity>,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): List<BusinessAccountCandidate> {
    val resolver = buildPanResolver(transactions)
    val rows = ArrayList<BusinessAccountRow>(transactions.size)
    for (tx in transactions) {
        if (tx.smsType != "transaction" || isCardTransaction(tx)) continue
        val category = tx.transactionCategory
        if (category == "upcoming" || category == "unconfirmed") continue
        val isReceipt = category != null && category.endsWith("_receipt")
        val pan = if (isReceipt) {
            null
        } else {
            resolver.resolve(tx) ?: tx.pan?.filter(Char::isDigit)?.takeIf { it.isNotEmpty() }
        }
        rows += BusinessAccountRow(
            entry = tx.entry,
            pan = pan,
            dateMs = tx.dateMs,
            amountPaise = tx.amountPaise,
            transactionType = tx.transactionType,
            transactionCategory = category,
            pos = tx.pos,
        )
    }
    return BusinessAccountDetector.findCandidates(rows, nowMs = nowMs, zone = zone)
}

internal fun businessAccountKeys(profiles: List<AccountProfileEntity>): Set<AccountKey> =
    profiles.asSequence()
        .filter { it.role == AccountRoles.BUSINESS }
        .mapTo(HashSet()) { AccountKey(it.entry, it.pan) }

internal fun unansweredBusinessCandidate(
    candidates: List<BusinessAccountCandidate>,
    profiles: List<AccountProfileEntity>,
): BusinessAccountCandidate? {
    if (candidates.isEmpty()) return null
    val answered = profiles.mapTo(HashSet()) { AccountKey(it.entry, it.pan) }
    return candidates.firstOrNull { AccountKey(it.entry, it.pan.orEmpty()) !in answered }
}

/**
 * The one business-vs-personal decision used by every total, list and badge:
 * decided only by the account role (business settlement accounts also own
 * their receipts; a settlement follows its parent account), else personal.
 */
internal fun resolveTxnScope(
    tx: TransactionEntity,
    accountKeyByTxnId: Map<Long, AccountKey>,
    businessAccountKeys: Set<AccountKey>,
    settlementAccountsByProvider: Map<String, Set<AccountKey>> = emptyMap(),
): String {
    if (businessAccountKeys.isEmpty()) return TxnScopes.PERSONAL
    if (tx.linkKind == LinkKinds.SETTLEMENT && tx.linkedTxnId != null) {
        val parentKey = accountKeyByTxnId[tx.linkedTxnId]
        return if (parentKey != null && parentKey in businessAccountKeys) {
            TxnScopes.BUSINESS
        } else {
            TxnScopes.PERSONAL
        }
    }
    // Merchant receipts (linked or not) belong to the business whose account takes that
    // provider's settlements; with no business settlement account they stay personal.
    val receiptProvider = walletProviderOf(tx.transactionCategory, "_receipt")
    if (receiptProvider != null) {
        return if (settlementAccountsByProvider[receiptProvider].orEmpty().any { it in businessAccountKeys }) {
            TxnScopes.BUSINESS
        } else {
            TxnScopes.PERSONAL
        }
    }
    val key = accountKeyByTxnId[tx.id]
    return if (key != null && key in businessAccountKeys) TxnScopes.BUSINESS else TxnScopes.PERSONAL
}

internal fun hasBusinessSetup(businessAccountKeys: Set<AccountKey>): Boolean =
    businessAccountKeys.isNotEmpty()

internal fun businessAccountTxnIds(
    transactions: List<TransactionEntity>,
    businessKeys: Set<AccountKey>,
): Set<Long> {
    if (businessKeys.isEmpty()) return emptySet()
    val keysByTxnId = buildAccountKeyMap(transactions)
    val settlementAccounts = settlementAccountsByProvider(transactions, keysByTxnId)
    val ids = HashSet<Long>()
    for (tx in transactions) {
        if (resolveTxnScope(tx, keysByTxnId, businessKeys, settlementAccounts) == TxnScopes.BUSINESS) {
            ids += tx.id
        }
    }
    return ids
}

private fun walletProviderOf(category: String?, suffix: String): String? =
    category?.takeIf { it.endsWith(suffix) }?.removeSuffix(suffix)?.takeIf { it.isNotEmpty() }

/** Provider ("phonepe", "googlepay", "paytm") → accounts that receive its settlements. */
internal fun settlementAccountsByProvider(
    transactions: List<TransactionEntity>,
    accountKeyByTxnId: Map<Long, AccountKey>,
): Map<String, Set<AccountKey>> {
    val result = HashMap<String, MutableSet<AccountKey>>()
    for (tx in transactions) {
        val provider = walletProviderOf(tx.transactionCategory, "_settlement") ?: continue
        val key = accountKeyByTxnId[tx.id] ?: continue
        result.getOrPut(provider) { HashSet() } += key
    }
    return result
}

internal fun isBusinessAccountTxn(
    tx: TransactionEntity,
    accountKeyByTxnId: Map<Long, AccountKey>,
    businessKeys: Set<AccountKey>,
    settlementAccountsByProvider: Map<String, Set<AccountKey>> = emptyMap(),
): Boolean = resolveTxnScope(
    tx = tx,
    accountKeyByTxnId = accountKeyByTxnId,
    businessAccountKeys = businessKeys,
    settlementAccountsByProvider = settlementAccountsByProvider,
) == TxnScopes.BUSINESS

internal fun businessAccountsSummary(settings: List<BankAccountSetting>): String {
    val business = settings.filter { it.isBusiness }
    if (business.isEmpty()) return "None"
    val extra = business.size - 1
    return if (extra > 0) "${business.first().label} + $extra more" else business.first().label
}

internal fun bankAccountSettings(
    transactions: List<TransactionEntity>,
    profiles: List<AccountProfileEntity>,
): List<BankAccountSetting> {
    val roleByKey = profiles.associate { AccountKey(it.entry, it.pan) to it.role }
    return buildAccountFilterOptions(transactions)
        .filterIsInstance<AccountFilterOption.BankAccount>()
        .map { option ->
            BankAccountSetting(
                entry = option.entry,
                pan = option.pan,
                label = option.label(),
                isBusiness = roleByKey[AccountKey(option.entry, option.pan.orEmpty())] == AccountRoles.BUSINESS,
            )
        }
}
