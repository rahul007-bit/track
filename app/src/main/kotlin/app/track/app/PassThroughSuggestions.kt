package app.track.app

import app.track.core.parser.LinkKinds
import app.track.core.parser.PassThroughGroup
import app.track.core.parser.PassThroughMatcher
import app.track.core.parser.PassThroughRow

enum class PassThroughAnswer {
    ACCEPT,
    DECLINE,
    SNOOZE,
}

internal fun TransactionEntity.toPassThroughRow(): PassThroughRow = PassThroughRow(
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
    linkLockedByUser = linkLockedByUser,
    smsTimeMs = smsTimeMs,
)

internal fun passThroughDecisionRow(
    outflowId: Long,
    inflowIds: Collection<Long>,
    status: String,
    nowMs: Long,
): MatchSuggestionEntity {
    val ids = inflowIds.distinct().sorted()
    return MatchSuggestionEntity(
        key = PassThroughMatcher.keyFor(outflowId, ids),
        kind = LinkKinds.PASS_THROUGH,
        parentTxnId = outflowId,
        childIdsCsv = ids.joinToString(","),
        status = status,
        decidedMs = nowMs,
    )
}

internal fun remapPassThroughSuggestion(
    row: MatchSuggestionEntity,
    removedToSurvivor: Map<Long, Long>,
): MatchSuggestionEntity? {
    if (removedToSurvivor.isEmpty()) return null
    val parent = removedToSurvivor[row.parentTxnId] ?: row.parentTxnId
    val childIds = row.childIdsCsv.split(',').mapNotNull { it.trim().toLongOrNull() }
    if (childIds.isEmpty()) return null
    val mapped = childIds.map { removedToSurvivor[it] ?: it }.distinct().sorted()
    if (parent == row.parentTxnId && mapped == childIds.sorted()) return null
    val newKey = if (row.kind == LinkKinds.PASS_THROUGH) {
        PassThroughMatcher.keyFor(parent, mapped)
    } else {
        "${row.kind}:$parent:" + mapped.joinToString(",")
    }
    return row.copy(
        key = newKey,
        parentTxnId = parent,
        childIdsCsv = mapped.joinToString(","),
    )
}

internal fun detectPassThroughGroups(
    transactions: List<TransactionEntity>,
    businessTxnIds: Set<Long> = emptySet(),
    incomeSources: List<IncomeSourceEntity> = emptyList(),
    ownTransferKeys: Set<String> = emptySet(),
    skipKeys: Set<String> = emptySet(),
): List<PassThroughGroup> {
    val rows = transactions.asSequence()
        // Every inflow is at least the minimum, so the outflow is too; this keeps the copy small.
        .filter { it.amountPaise >= PassThroughMatcher.MIN_INFLOW_PAISE }
        .filter { it.smsType == "transaction" && it.id !in businessTxnIds }
        .map { it.toPassThroughRow() }
        .toList()
    val incomePayerKeys = incomeSources.asSequence()
        .filter { it.label != null }
        .mapTo(HashSet()) { it.payerKey }
    return PassThroughMatcher.findGroups(
        rows = rows,
        incomePayerKeys = incomePayerKeys,
        ownTransferKeys = ownTransferKeys,
        skipKeys = skipKeys,
    )
}

internal fun filterPendingPassThroughGroups(
    groups: List<PassThroughGroup>,
    decisions: List<MatchSuggestionEntity>,
    nowMs: Long = System.currentTimeMillis(),
): List<PassThroughGroup> {
    if (decisions.isEmpty()) return groups
    val byKey = decisions.associateBy { it.key }
    return groups.filter { group ->
        val decision = byKey[group.key] ?: return@filter true
        when (decision.status) {
            MatchSuggestionStatus.DECLINED, MatchSuggestionStatus.ACCEPTED -> false
            MatchSuggestionStatus.SNOOZED -> nowMs >= decision.decidedMs + MATCH_SUGGESTION_SNOOZE_MS
            else -> true
        }
    }
}

internal fun derivePassThroughSuggestions(
    transactions: List<TransactionEntity>,
    businessTxnIds: Set<Long> = emptySet(),
    incomeSources: List<IncomeSourceEntity> = emptyList(),
    ownTransferKeys: Set<String> = emptySet(),
    decisions: List<MatchSuggestionEntity> = emptyList(),
    nowMs: Long = System.currentTimeMillis(),
): List<PassThroughGroup> {
    // Declined and accepted combos are skipped inside the matcher so their inflows stay free
    // for other outflows; snoozed ones are matched (keeping their inflows) and hidden below.
    val skipKeys = decisions.asSequence()
        .filter { it.status == MatchSuggestionStatus.DECLINED || it.status == MatchSuggestionStatus.ACCEPTED }
        .mapTo(HashSet()) { it.key }
    val groups = detectPassThroughGroups(
        transactions = transactions,
        businessTxnIds = businessTxnIds,
        incomeSources = incomeSources,
        ownTransferKeys = ownTransferKeys,
        skipKeys = skipKeys,
    )
    return filterPendingPassThroughGroups(groups, decisions, nowMs)
}
