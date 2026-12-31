package app.track.app

import app.track.app.ui.split.planDuplicatePaymentRemoval
import app.track.core.parser.Paise
import app.track.core.split.SplitError
import app.track.core.split.SplitExpense
import app.track.core.split.SplitMember
import app.track.core.split.SplitMethod
import app.track.core.split.SplitPayment
import app.track.core.split.Transfer
import app.track.core.split.netBalances
import app.track.core.split.validateExpense
import app.track.core.split.validatePayment
import app.track.core.split.whoPaysWhom
import java.math.BigInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.util.UUID

sealed interface SplitStoreError {
    data class InvalidExpense(val reason: SplitError) : SplitStoreError
    data class InvalidPayment(val reason: SplitError) : SplitStoreError
    data object GroupNotFound : SplitStoreError
    data object MemberNotFound : SplitStoreError
    data object ExpenseNotFound : SplitStoreError
    data object PaymentNotFound : SplitStoreError
    data class MemberHasBalance(val memberId: String, val netPaise: Paise) : SplitStoreError
    data object GroupNotSettled : SplitStoreError
    data object MeMemberNotRemovable : SplitStoreError
    data object BlankName : SplitStoreError
    data object BlankTitle : SplitStoreError
}

sealed interface SplitResult<out T> {
    data class Ok<T>(val value: T) : SplitResult<T>
    data class Failed(val error: SplitStoreError) : SplitResult<Nothing>
}

/**
 * Like the balance engine, amounts are integer paise. [id] null creates a new expense.
 * [payers] maps member id to what they paid; it must be non-empty and sum to [amountPaise].
 */
data class SplitExpenseDraft(
    val id: String? = null,
    val groupId: String,
    val title: String,
    val amountPaise: Paise,
    val dateMs: Long,
    val payers: Map<String, Paise>,
    val method: SplitMethod,
    val parts: Map<String, Long>,
    val transactionId: Long? = null,
)

data class SplitPaymentDraft(
    val groupId: String,
    val fromId: String,
    val toId: String,
    val amountPaise: Paise,
    val dateMs: Long,
    val transactionId: Long? = null,
)

data class SplitExpenseRecord(
    val expense: SplitExpenseEntity,
    val parts: List<SplitExpensePartEntity>,
    val payers: List<SplitExpensePayerEntity>,
)

data class SplitGroupSnapshot(
    val group: SplitGroupEntity,
    /** Every non-deleted member, including removed ones; removed members stay in the balance engine. */
    val members: List<SplitMemberEntity>,
    val expenses: List<SplitExpenseRecord>,
    val payments: List<SplitPaymentEntity>,
    /** Positive = the group owes this member; every non-deleted member is present, zeros included. */
    val netBalances: Map<String, Paise>,
    val transfers: List<Transfer>,
    /** Latest date among the group's non-deleted expenses and payments, else [SplitGroupEntity.createdAtMs]. */
    val lastActivityMs: Long,
    /** Just you and one other person, no group; stored as a group without a name and shown under their name. */
    val isDirect: Boolean = false,
) {
    val activeMembers: List<SplitMemberEntity> get() = members.filter { !it.removed }
}

internal fun SplitMemberEntity.toSplitMember(): SplitMember = SplitMember(id = id, name = name)

/** Keeps `updatedAtMs` strictly increasing per row even when the phone clock goes backwards. */
internal fun nextSplitUpdatedAt(previousMs: Long, nowMs: Long): Long =
    if (previousMs == Long.MAX_VALUE) Long.MAX_VALUE else maxOf(nowMs, previousMs + 1L)

/** Pure amount scaling does not count as touching who paid; payer set or relative shares do. */
internal fun splitPayersChanged(
    oldPayers: Map<String, Long>,
    oldAmount: Long,
    newPayers: Map<String, Long>,
    newAmount: Long,
): Boolean {
    if (oldPayers.keys != newPayers.keys) return true
    if (oldAmount <= 0L || newAmount <= 0L) return oldPayers != newPayers
    val oldTotal = BigInteger.valueOf(oldAmount)
    val newTotal = BigInteger.valueOf(newAmount)
    for (memberId in oldPayers.keys) {
        val oldPaid = BigInteger.valueOf(oldPayers.getValue(memberId))
        val newPaid = BigInteger.valueOf(newPayers.getValue(memberId))
        if (oldPaid.multiply(newTotal) != newPaid.multiply(oldTotal)) return true
    }
    return false
}

/** Null when the stored method name is unknown; such a row is skipped instead of crashing the engine. */
internal fun SplitExpenseEntity.toSplitExpense(
    parts: List<SplitExpensePartEntity>,
    payers: List<SplitExpensePayerEntity>,
): SplitExpense? {
    val method = SplitMethod.entries.firstOrNull { it.name == this.method } ?: return null
    return SplitExpense(
        id = id,
        title = title,
        amountPaise = amountPaise,
        dateMs = dateMs,
        payers = payers.associate { it.memberId to it.amountPaise },
        method = method,
        parts = parts.associate { it.memberId to it.value },
    )
}

internal fun SplitPaymentEntity.toSplitPayment(): SplitPayment = SplitPayment(
    id = id,
    fromId = fromId,
    toId = toId,
    amountPaise = amountPaise,
    dateMs = dateMs,
)

internal fun splitNetBalances(
    members: List<SplitMemberEntity>,
    expenses: List<SplitExpenseEntity>,
    parts: List<SplitExpensePartEntity>,
    payers: List<SplitExpensePayerEntity>,
    payments: List<SplitPaymentEntity>,
): Map<String, Paise> {
    val partsByExpense = parts.filter { !it.deleted }.groupBy { it.expenseId }
    val payersByExpense = payers.filter { !it.deleted }.groupBy { it.expenseId }
    return netBalances(
        members = members.map { it.toSplitMember() },
        expenses = expenses.mapNotNull {
            it.toSplitExpense(partsByExpense[it.id].orEmpty(), payersByExpense[it.id].orEmpty())
        },
        payments = payments.map { it.toSplitPayment() },
    )
}

internal fun buildSplitSnapshot(
    group: SplitGroupEntity,
    members: List<SplitMemberEntity>,
    expenses: List<SplitExpenseEntity>,
    parts: List<SplitExpensePartEntity>,
    payers: List<SplitExpensePayerEntity>,
    payments: List<SplitPaymentEntity>,
): SplitGroupSnapshot {
    val partsByExpense = parts.filter { !it.deleted }.groupBy { it.expenseId }
    val payersByExpense = payers.filter { !it.deleted }.groupBy { it.expenseId }
    val validExpenses = expenses.mapNotNull { expense ->
        val expenseParts = partsByExpense[expense.id].orEmpty().sortedBy { it.memberId }
        val expensePayers = payersByExpense[expense.id].orEmpty().sortedBy { it.memberId }
        val engineExpense = expense.toSplitExpense(expenseParts, expensePayers) ?: return@mapNotNull null
        SplitExpenseRecord(expense, expenseParts, expensePayers) to engineExpense
    }
    val net = netBalances(
        members = members.map { it.toSplitMember() },
        expenses = validExpenses.map { it.second },
        payments = payments.map { it.toSplitPayment() },
    )
    val activityDates = expenses.map { it.dateMs } + payments.map { it.dateMs }
    val isDirect = group.name.isBlank()
    return SplitGroupSnapshot(
        group = if (isDirect) group.copy(name = members.firstOrNull { !it.isMe }?.name.orEmpty()) else group,
        members = members,
        expenses = validExpenses.map { it.first },
        payments = payments,
        netBalances = net,
        transfers = whoPaysWhom(net),
        lastActivityMs = activityDates.maxOrNull() ?: group.createdAtMs,
        isDirect = isDirect,
    )
}

internal fun buildGroupSnapshots(
    groups: List<SplitGroupEntity>,
    members: List<SplitMemberEntity>,
    expenses: List<SplitExpenseEntity>,
    parts: List<SplitExpensePartEntity>,
    payers: List<SplitExpensePayerEntity>,
    payments: List<SplitPaymentEntity>,
): List<SplitGroupSnapshot> {
    val membersByGroup = members.groupBy { it.groupId }
    val expensesByGroup = expenses.groupBy { it.groupId }
    val paymentsByGroup = payments.groupBy { it.groupId }
    val groupIdByExpense = expenses.associate { it.id to it.groupId }
    val partsByGroup = parts.filter { !it.deleted }.groupBy { groupIdByExpense[it.expenseId] }
    val payersByGroup = payers.filter { !it.deleted }.groupBy { groupIdByExpense[it.expenseId] }
    return groups.map { group ->
        buildSplitSnapshot(
            group = group,
            members = membersByGroup[group.id].orEmpty(),
            expenses = expensesByGroup[group.id].orEmpty(),
            parts = partsByGroup[group.id].orEmpty(),
            payers = payersByGroup[group.id].orEmpty(),
            payments = paymentsByGroup[group.id].orEmpty(),
        )
    }
}

/**
 * Local split-group storage. Every write is validated with the split engine before anything is
 * stored; edits and deletes only bump `updatedAtMs` / set `deleted` so rows stay syncable.
 */
class SplitStore(
    private val dao: SplitDao,
    private val inTransaction: suspend (suspend () -> Unit) -> Unit = { block -> block() },
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val onChanged: (String) -> Unit = {},
) {
    /** Creates a group together with its single `isMe` member. */
    suspend fun createGroup(
        name: String,
        meName: String,
        people: List<String> = emptyList(),
    ): SplitResult<SplitGroupEntity> =
        withContext(Dispatchers.IO) {
            val groupName = name.trim()
            val ownerName = meName.trim()
            if (groupName.isEmpty() || ownerName.isEmpty()) {
                return@withContext SplitResult.Failed(SplitStoreError.BlankName)
            }
            SplitResult.Ok(insertGroup(groupName, ownerName, people))
        }

    /** The place for costs between you and [person] alone: the one you already have, or a new one. */
    suspend fun directGroup(person: String, meName: String): SplitResult<SplitGroupEntity> =
        withContext(Dispatchers.IO) {
            val name = person.trim()
            val ownerName = meName.trim()
            if (name.isEmpty() || ownerName.isEmpty()) {
                return@withContext SplitResult.Failed(SplitStoreError.BlankName)
            }
            val existing = dao.observeGroups().first().firstOrNull { group ->
                group.name.isBlank() &&
                    dao.membersOnce(group.id).any { !it.isMe && it.name.equals(name, ignoreCase = true) }
            }
            SplitResult.Ok(existing ?: insertGroup("", ownerName, listOf(name)))
        }

    private suspend fun insertGroup(name: String, meName: String, people: List<String>): SplitGroupEntity {
        val now = clock()
        val group = SplitGroupEntity(
            id = newId(),
            name = name,
            createdAtMs = now,
            updatedAtMs = now,
            deleted = false,
            pending = true,
        )
        val me = SplitMemberEntity(
            id = newId(),
            groupId = group.id,
            name = meName,
            isMe = true,
            removed = false,
            updatedAtMs = now,
            deleted = false,
            pending = true,
        )
        val others = people.map { it.trim() }.filter { it.isNotEmpty() }.map { person ->
            me.copy(id = newId(), name = person, isMe = false)
        }
        inTransaction {
            dao.upsertGroup(group)
            dao.upsertMember(me)
            others.forEach { dao.upsertMember(it) }
            val events = ArrayList<SplitActivityEntity>(1 + others.size)
            events += localActivity(
                groupId = group.id,
                actorMemberId = me.id,
                atMs = group.updatedAtMs,
                action = SplitActivityActions.ADDED,
                kind = SplitKinds.GROUP,
                recordId = group.id,
                text = group.name,
            )
            others.forEach { member ->
                events += localActivity(
                    groupId = group.id,
                    actorMemberId = me.id,
                    atMs = member.updatedAtMs,
                    action = SplitActivityActions.ADDED,
                    kind = SplitKinds.MEMBER,
                    recordId = member.id,
                    text = member.name,
                )
            }
            dao.insertActivity(events)
        }
        return group
    }

    suspend fun renameGroup(groupId: String, name: String): SplitResult<Unit> =
        withContext(Dispatchers.IO) {
            val trimmed = name.trim()
            if (trimmed.isEmpty()) return@withContext SplitResult.Failed(SplitStoreError.BlankName)
            val group = dao.group(groupId) ?: return@withContext SplitResult.Failed(SplitStoreError.GroupNotFound)
            val now = nextSplitUpdatedAt(group.updatedAtMs, clock())
            val actorId = meMemberId(groupId)
            val changedName = trimmed != group.name
            inTransaction {
                dao.upsertGroup(group.copy(name = trimmed, updatedAtMs = now, pending = true))
                if (changedName) {
                    dao.insertActivity(
                        listOf(
                            localActivity(
                                groupId = groupId,
                                actorMemberId = actorId,
                                atMs = now,
                                action = SplitActivityActions.EDITED,
                                kind = SplitKinds.GROUP,
                                recordId = groupId,
                                text = trimmed,
                                previousText = group.name,
                            ),
                        ),
                    )
                }
            }
            onChanged(groupId)
            SplitResult.Ok(Unit)
        }

    /** Soft-deletes the group only; members, expenses and payments stay as they are. Only when nobody owes anything. */
    suspend fun deleteGroup(groupId: String): SplitResult<Unit> =
        withContext(Dispatchers.IO) {
            val group = dao.group(groupId) ?: return@withContext SplitResult.Failed(SplitStoreError.GroupNotFound)
            if (netBalancesOnce(groupId).values.any { it != 0L }) {
                return@withContext SplitResult.Failed(SplitStoreError.GroupNotSettled)
            }
            val members = dao.membersOnce(groupId)
            val now = nextSplitUpdatedAt(group.updatedAtMs, clock())
            val actorId = members.firstOrNull { it.isMe }?.id
            // Backing out of a brand-new group before saving calls deleteGroup on an untouched local group.
            val untouchedLocal = dao.syncState(groupId) == null &&
                group.updatedAtMs == group.createdAtMs &&
                members.all { it.updatedAtMs == group.createdAtMs } &&
                dao.recordCountForGroup(groupId) == 0
            inTransaction {
                dao.upsertGroup(group.copy(deleted = true, updatedAtMs = now, pending = true))
                if (untouchedLocal) {
                    dao.deleteActivityForGroup(groupId)
                } else {
                    dao.insertActivity(
                        listOf(
                            localActivity(
                                groupId = groupId,
                                actorMemberId = actorId,
                                atMs = now,
                                action = SplitActivityActions.DELETED,
                                kind = SplitKinds.GROUP,
                                recordId = groupId,
                                text = group.name,
                            ),
                        ),
                    )
                }
            }
            onChanged(groupId)
            SplitResult.Ok(Unit)
        }

    /** Adds a member who is not `isMe`; each group gets its `isMe` member in [createGroup]. */
    suspend fun addMember(groupId: String, name: String): SplitResult<SplitMemberEntity> =
        withContext(Dispatchers.IO) {
            val trimmed = name.trim()
            if (trimmed.isEmpty()) return@withContext SplitResult.Failed(SplitStoreError.BlankName)
            dao.group(groupId) ?: return@withContext SplitResult.Failed(SplitStoreError.GroupNotFound)
            val member = SplitMemberEntity(
                id = newId(),
                groupId = groupId,
                name = trimmed,
                isMe = false,
                removed = false,
                updatedAtMs = clock(),
                deleted = false,
                pending = true,
            )
            val actorId = meMemberId(groupId)
            inTransaction {
                dao.upsertMember(member)
                dao.insertActivity(
                    listOf(
                        localActivity(
                            groupId = groupId,
                            actorMemberId = actorId,
                            atMs = member.updatedAtMs,
                            action = SplitActivityActions.ADDED,
                            kind = SplitKinds.MEMBER,
                            recordId = member.id,
                            text = member.name,
                        ),
                    ),
                )
            }
            onChanged(groupId)
            SplitResult.Ok(member)
        }

    suspend fun renameMember(memberId: String, name: String): SplitResult<Unit> =
        withContext(Dispatchers.IO) {
            val trimmed = name.trim()
            if (trimmed.isEmpty()) return@withContext SplitResult.Failed(SplitStoreError.BlankName)
            val member = dao.member(memberId)?.takeIf { !it.removed }
                ?: return@withContext SplitResult.Failed(SplitStoreError.MemberNotFound)
            val now = nextSplitUpdatedAt(member.updatedAtMs, clock())
            val actorId = meMemberId(member.groupId)
            val changedName = trimmed != member.name
            inTransaction {
                dao.upsertMember(member.copy(name = trimmed, updatedAtMs = now, pending = true))
                if (changedName) {
                    dao.insertActivity(
                        listOf(
                            localActivity(
                                groupId = member.groupId,
                                actorMemberId = actorId,
                                atMs = now,
                                action = SplitActivityActions.EDITED,
                                kind = SplitKinds.MEMBER,
                                recordId = member.id,
                                text = trimmed,
                                previousText = member.name,
                            ),
                        ),
                    )
                }
            }
            onChanged(member.groupId)
            SplitResult.Ok(Unit)
        }

    /** Marks a member removed only when their balance is zero; their rows and old expenses stay. */
    suspend fun removeMember(memberId: String): SplitResult<Unit> =
        withContext(Dispatchers.IO) {
            val member = dao.member(memberId) ?: return@withContext SplitResult.Failed(SplitStoreError.MemberNotFound)
            if (member.isMe) return@withContext SplitResult.Failed(SplitStoreError.MeMemberNotRemovable)
            if (member.removed) return@withContext SplitResult.Ok(Unit)
            markRemovedIfSettled(member, SplitActivityActions.REMOVED)
        }

    /** You leave: only with a zero balance. The group then disappears from [observeGroupSnapshots]. */
    suspend fun leaveGroup(groupId: String): SplitResult<Unit> =
        withContext(Dispatchers.IO) {
            dao.group(groupId) ?: return@withContext SplitResult.Failed(SplitStoreError.GroupNotFound)
            val me = dao.membersOnce(groupId).firstOrNull { it.isMe && !it.removed }
                ?: return@withContext SplitResult.Failed(SplitStoreError.MemberNotFound)
            markRemovedIfSettled(me, SplitActivityActions.LEFT)
        }

    private suspend fun netBalancesOnce(groupId: String): Map<String, Paise> = splitNetBalances(
        members = dao.membersOnce(groupId),
        expenses = dao.expensesOnce(groupId),
        parts = dao.partsForGroupOnce(groupId),
        payers = dao.payersForGroupOnce(groupId),
        payments = dao.paymentsOnce(groupId),
    )

    private suspend fun markRemovedIfSettled(member: SplitMemberEntity, action: String): SplitResult<Unit> {
        val balance = netBalancesOnce(member.groupId)[member.id] ?: 0L
        if (balance != 0L) return SplitResult.Failed(SplitStoreError.MemberHasBalance(member.id, balance))
        val now = nextSplitUpdatedAt(member.updatedAtMs, clock())
        val actorId = if (member.isMe) member.id else meMemberId(member.groupId)
        inTransaction {
            dao.upsertMember(member.copy(removed = true, updatedAtMs = now, pending = true))
            dao.insertActivity(
                listOf(
                    localActivity(
                        groupId = member.groupId,
                        actorMemberId = actorId,
                        atMs = now,
                        action = action,
                        kind = SplitKinds.MEMBER,
                        recordId = member.id,
                        text = member.name,
                    ),
                ),
            )
        }
        onChanged(member.groupId)
        return SplitResult.Ok(Unit)
    }

    private suspend fun meMemberId(groupId: String): String? =
        dao.membersOnce(groupId).firstOrNull { it.isMe }?.id

    private fun localActivity(
        groupId: String,
        actorMemberId: String?,
        atMs: Long,
        action: String,
        kind: String,
        recordId: String,
        text: String? = null,
        previousText: String? = null,
        amountPaise: Paise? = null,
        previousAmountPaise: Paise? = null,
        memberIds: Collection<String> = emptyList(),
        fromId: String? = null,
        toId: String? = null,
        changed: List<String> = emptyList(),
    ): SplitActivityEntity = SplitActivityEntity(
        groupId = groupId,
        serverSeq = null,
        atMs = atMs,
        actorMemberId = actorMemberId,
        action = action,
        kind = kind,
        recordId = recordId,
        text = text,
        previousText = previousText,
        amountPaise = amountPaise,
        previousAmountPaise = previousAmountPaise,
        memberIds = memberIds.filter { it.isNotBlank() }.distinct().sorted().joinToString(","),
        fromId = fromId,
        toId = toId,
        changed = changed.joinToString(","),
        kept = false,
    )

    /** Creates an expense when [SplitExpenseDraft.id] is null, otherwise replaces that expense. */
    suspend fun saveExpense(draft: SplitExpenseDraft): SplitResult<SplitExpenseEntity> =
        withContext(Dispatchers.IO) {
            val title = draft.title.trim()
            if (title.isEmpty()) return@withContext SplitResult.Failed(SplitStoreError.BlankTitle)
            dao.group(draft.groupId) ?: return@withContext SplitResult.Failed(SplitStoreError.GroupNotFound)
            val members = dao.membersOnce(draft.groupId)
            val existing = if (draft.id == null) {
                null
            } else {
                dao.expense(draft.id)?.takeIf { it.groupId == draft.groupId }
                    ?: return@withContext SplitResult.Failed(SplitStoreError.ExpenseNotFound)
            }
            val existingParts = if (existing == null) emptyList() else dao.partsOnce(existing.id)
            val existingPayers = if (existing == null) emptyList() else dao.payersOnce(existing.id)
            // New entries may only involve active members; an edit may keep removed members the expense already has.
            val allowed = members.filter { !it.removed }.mapTo(HashSet()) { it.id }
            if (existing != null) {
                existingParts.forEach { allowed += it.memberId }
                existingPayers.forEach { allowed += it.memberId }
            }
            val candidate = SplitExpense(
                id = existing?.id ?: "",
                title = title,
                amountPaise = draft.amountPaise,
                dateMs = draft.dateMs,
                payers = draft.payers,
                method = draft.method,
                parts = draft.parts,
            )
            validateExpense(candidate, allowed)?.let {
                return@withContext SplitResult.Failed(SplitStoreError.InvalidExpense(it))
            }

            val id = existing?.id ?: newId()
            val now = existing?.let { nextSplitUpdatedAt(it.updatedAtMs, clock()) } ?: clock()
            val row = SplitExpenseEntity(
                id = id,
                groupId = draft.groupId,
                title = title,
                amountPaise = draft.amountPaise,
                dateMs = draft.dateMs,
                method = draft.method.name,
                transactionId = draft.transactionId,
                updatedAtMs = now,
                deleted = false,
                pending = true,
            )
            val newParts = draft.parts.map { (memberId, value) ->
                SplitExpensePartEntity(
                    expenseId = id,
                    memberId = memberId,
                    value = value,
                    updatedAtMs = now,
                    deleted = false,
                )
            }
            val newPayers = draft.payers.map { (memberId, amountPaise) ->
                SplitExpensePayerEntity(
                    expenseId = id,
                    memberId = memberId,
                    amountPaise = amountPaise,
                    updatedAtMs = now,
                    deleted = false,
                )
            }
            val droppedPartMemberIds = existingParts.map { it.memberId }.filter { it !in draft.parts }
            val droppedPayerMemberIds = existingPayers.map { it.memberId }.filter { it !in draft.payers }
            val actorId = members.firstOrNull { it.isMe }?.id
            val event = if (existing == null) {
                localActivity(
                    groupId = draft.groupId,
                    actorMemberId = actorId,
                    atMs = now,
                    action = SplitActivityActions.ADDED,
                    kind = SplitKinds.EXPENSE,
                    recordId = id,
                    text = title,
                    amountPaise = draft.amountPaise,
                    memberIds = draft.payers.keys + draft.parts.keys,
                )
            } else {
                val oldParts = existingParts.associate { it.memberId to it.value }
                val oldPayers = existingPayers.associate { it.memberId to it.amountPaise }
                val beforeMembers = existingParts.mapTo(HashSet()) { it.memberId }
                    .apply { existingPayers.forEach { add(it.memberId) } }
                val afterMembers = (draft.payers.keys + draft.parts.keys).toHashSet()
                val titleChanged = existing.title != title
                val amountChanged = existing.amountPaise != draft.amountPaise
                val dateChanged = existing.dateMs != draft.dateMs
                val payersChanged = splitPayersChanged(
                    oldPayers,
                    existing.amountPaise,
                    draft.payers,
                    draft.amountPaise,
                )
                val splitChanged = existing.method != draft.method.name ||
                    if (draft.method == SplitMethod.EQUAL) {
                        oldParts.keys != draft.parts.keys
                    } else {
                        oldParts != draft.parts
                    }
                val peopleChanged = beforeMembers != afterMembers
                if (!titleChanged && !amountChanged && !dateChanged && !payersChanged && !splitChanged && !peopleChanged) {
                    null
                } else {
                    val changed = ArrayList<String>(6)
                    if (titleChanged) changed += "title"
                    if (amountChanged) changed += "amount"
                    if (dateChanged) changed += "date"
                    if (payersChanged) changed += "payers"
                    if (splitChanged) changed += "split"
                    if (peopleChanged) changed += "people"
                    localActivity(
                        groupId = draft.groupId,
                        actorMemberId = actorId,
                        atMs = now,
                        action = SplitActivityActions.EDITED,
                        kind = SplitKinds.EXPENSE,
                        recordId = id,
                        text = title,
                        previousText = if (titleChanged) existing.title else null,
                        amountPaise = draft.amountPaise,
                        previousAmountPaise = if (amountChanged) existing.amountPaise else null,
                        memberIds = beforeMembers + afterMembers,
                        changed = changed,
                    )
                }
            }
            inTransaction {
                dao.upsertExpense(row)
                if (newParts.isNotEmpty()) dao.upsertParts(newParts)
                if (droppedPartMemberIds.isNotEmpty()) dao.markPartsDeleted(id, droppedPartMemberIds, now)
                if (newPayers.isNotEmpty()) dao.upsertPayers(newPayers)
                if (droppedPayerMemberIds.isNotEmpty()) dao.markPayersDeleted(id, droppedPayerMemberIds, now)
                if (event != null) dao.insertActivity(listOf(event))
            }
            onChanged(draft.groupId)
            SplitResult.Ok(row)
        }

    suspend fun deleteExpense(expenseId: String): SplitResult<Unit> =
        withContext(Dispatchers.IO) {
            val expense = dao.expense(expenseId)
                ?: return@withContext SplitResult.Failed(SplitStoreError.ExpenseNotFound)
            val now = nextSplitUpdatedAt(expense.updatedAtMs, clock())
            val memberIds = dao.partsOnce(expense.id).map { it.memberId } + dao.payersOnce(expense.id).map { it.memberId }
            val actorId = meMemberId(expense.groupId)
            inTransaction {
                dao.markExpenseDeleted(expense.id, now)
                dao.markAllPartsDeleted(expense.id, now)
                dao.markAllPayersDeleted(expense.id, now)
                dao.insertActivity(
                    listOf(
                        localActivity(
                            groupId = expense.groupId,
                            actorMemberId = actorId,
                            atMs = now,
                            action = SplitActivityActions.DELETED,
                            kind = SplitKinds.EXPENSE,
                            recordId = expense.id,
                            text = expense.title,
                            amountPaise = expense.amountPaise,
                            memberIds = memberIds,
                        ),
                    ),
                )
            }
            onChanged(expense.groupId)
            SplitResult.Ok(Unit)
        }

    suspend fun recordPayment(draft: SplitPaymentDraft): SplitResult<SplitPaymentEntity> =
        withContext(Dispatchers.IO) {
            dao.group(draft.groupId) ?: return@withContext SplitResult.Failed(SplitStoreError.GroupNotFound)
            val members = dao.membersOnce(draft.groupId)
            val active = members.filter { !it.removed }.mapTo(HashSet()) { it.id }
            val candidate = SplitPayment(
                id = "",
                fromId = draft.fromId,
                toId = draft.toId,
                amountPaise = draft.amountPaise,
                dateMs = draft.dateMs,
            )
            validatePayment(candidate, active)?.let {
                return@withContext SplitResult.Failed(SplitStoreError.InvalidPayment(it))
            }
            val row = SplitPaymentEntity(
                id = newId(),
                groupId = draft.groupId,
                fromId = draft.fromId,
                toId = draft.toId,
                amountPaise = draft.amountPaise,
                dateMs = draft.dateMs,
                transactionId = draft.transactionId,
                updatedAtMs = clock(),
                deleted = false,
                pending = true,
            )
            val actorId = members.firstOrNull { it.isMe }?.id
            inTransaction {
                dao.upsertPayment(row)
                dao.insertActivity(
                    listOf(
                        localActivity(
                            groupId = draft.groupId,
                            actorMemberId = actorId,
                            atMs = row.updatedAtMs,
                            action = SplitActivityActions.ADDED,
                            kind = SplitKinds.PAYMENT,
                            recordId = row.id,
                            amountPaise = row.amountPaise,
                            fromId = row.fromId,
                            toId = row.toId,
                        ),
                    ),
                )
            }
            onChanged(draft.groupId)
            SplitResult.Ok(row)
        }

    suspend fun deletePayment(paymentId: String): SplitResult<Unit> =
        withContext(Dispatchers.IO) {
            val payment = dao.payment(paymentId)
                ?: return@withContext SplitResult.Failed(SplitStoreError.PaymentNotFound)
            val now = nextSplitUpdatedAt(payment.updatedAtMs, clock())
            val actorId = meMemberId(payment.groupId)
            inTransaction {
                if (payment.transactionId != null) {
                    dao.setPaymentTransactionId(payment.id, null)
                }
                dao.markPaymentDeleted(payment.id, now)
                dao.insertActivity(
                    listOf(
                        localActivity(
                            groupId = payment.groupId,
                            actorMemberId = actorId,
                            atMs = now,
                            action = SplitActivityActions.DELETED,
                            kind = SplitKinds.PAYMENT,
                            recordId = payment.id,
                            amountPaise = payment.amountPaise,
                            fromId = payment.fromId,
                            toId = payment.toId,
                        ),
                    ),
                )
            }
            onChanged(payment.groupId)
            SplitResult.Ok(Unit)
        }

    /** Clears a local track link only; the payment stays untouched for sync. */
    suspend fun clearPaymentTransactionId(paymentId: String): SplitResult<Unit> =
        withContext(Dispatchers.IO) {
            val payment = dao.payment(paymentId)
                ?: return@withContext SplitResult.Failed(SplitStoreError.PaymentNotFound)
            if (payment.transactionId != null) {
                dao.setPaymentTransactionId(payment.id, null)
            }
            SplitResult.Ok(Unit)
        }

    /** Sets a local track link on an existing unlinked payment; no sync or activity change. */
    suspend fun linkPaymentTransactionId(paymentId: String, transactionId: Long): SplitResult<Unit> =
        withContext(Dispatchers.IO) {
            val payment = dao.payment(paymentId)
                ?: return@withContext SplitResult.Failed(SplitStoreError.PaymentNotFound)
            if (payment.transactionId == null) {
                dao.setPaymentTransactionId(payment.id, transactionId)
            }
            SplitResult.Ok(Unit)
        }

    /**
     * Deletes the larger id deterministically (so every phone deletes the same record), moving the
     * local track link to the kept payment when the removed one held it.
     */
    suspend fun removeDuplicatePayment(firstId: String, secondId: String): SplitResult<String> =
        withContext(Dispatchers.IO) {
            val first = dao.payment(firstId)
                ?: return@withContext SplitResult.Failed(SplitStoreError.PaymentNotFound)
            val second = dao.payment(secondId)
                ?: return@withContext SplitResult.Failed(SplitStoreError.PaymentNotFound)
            if (first.groupId != second.groupId) {
                return@withContext SplitResult.Failed(SplitStoreError.PaymentNotFound)
            }
            val plan = planDuplicatePaymentRemoval(first, second)
            val removed = if (first.id == plan.deleteId) first else second
            val now = nextSplitUpdatedAt(removed.updatedAtMs, clock())
            val actorId = meMemberId(removed.groupId)
            inTransaction {
                if (plan.linkToMove != null) {
                    dao.setPaymentTransactionId(plan.keepId, plan.linkToMove)
                    dao.setPaymentTransactionId(removed.id, null)
                } else if (removed.transactionId != null) {
                    dao.setPaymentTransactionId(removed.id, null)
                }
                dao.markPaymentDeleted(removed.id, now)
                dao.insertActivity(
                    listOf(
                        localActivity(
                            groupId = removed.groupId,
                            actorMemberId = actorId,
                            atMs = now,
                            action = SplitActivityActions.DELETED,
                            kind = SplitKinds.PAYMENT,
                            recordId = removed.id,
                            amountPaise = removed.amountPaise,
                            fromId = removed.fromId,
                            toId = removed.toId,
                        ),
                    ),
                )
            }
            onChanged(removed.groupId)
            SplitResult.Ok(removed.id)
        }

    fun observeGroups(): Flow<List<SplitGroupEntity>> =
        dao.observeGroups().flowOn(Dispatchers.IO)

    fun observeActivity(): Flow<List<SplitActivityEntity>> =
        dao.observeAllActivity().flowOn(Dispatchers.IO)

    fun observeActivityCount(): Flow<Int> =
        dao.observeActivityCount().flowOn(Dispatchers.IO)

    fun observeAllGroupsIncludingDeleted(): Flow<List<SplitGroupEntity>> =
        dao.observeAllGroupsIncludingDeleted().flowOn(Dispatchers.IO)

    fun observeAllMembersIncludingDeleted(): Flow<List<SplitMemberEntity>> =
        dao.observeAllMembersIncludingDeleted().flowOn(Dispatchers.IO)

    fun observeGroup(groupId: String): Flow<SplitGroupSnapshot?> {
        val groupAndMembers = combine(
            dao.observeGroup(groupId),
            dao.observeMembers(groupId),
        ) { group, members -> group to members }
        return combine(
            groupAndMembers,
            dao.observeExpenses(groupId),
            dao.observePartsForGroup(groupId),
            dao.observePayersForGroup(groupId),
            dao.observePayments(groupId),
        ) { (group, members), expenses, parts, payers, payments ->
            if (group == null) {
                null
            } else {
                buildSplitSnapshot(group, members, expenses, parts, payers, payments)
            }
        }.flowOn(Dispatchers.IO)
    }

    /** All non-deleted groups you haven't left, as snapshots, loaded with a fixed number of queries (six, not one set per group). */
    fun observeGroupSnapshots(): Flow<List<SplitGroupSnapshot>> {
        val groupsAndMembers = combine(
            dao.observeGroups(),
            dao.observeAllMembers(),
        ) { groups, members -> groups to members }
        return combine(
            groupsAndMembers,
            dao.observeAllExpenses(),
            dao.observeAllParts(),
            dao.observeAllPayers(),
            dao.observeAllPayments(),
        ) { (groups, members), expenses, parts, payers, payments ->
            buildGroupSnapshots(groups, members, expenses, parts, payers, payments)
                .filter { snapshot -> snapshot.members.none { it.isMe && it.removed } }
        }.flowOn(Dispatchers.IO)
    }
}
