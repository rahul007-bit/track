package app.track.app

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** In-memory SplitDao with the same read/write behaviour as the Room queries, for JVM tests. */
internal class FakeSplitDao : SplitDao {
    val groups = LinkedHashMap<String, SplitGroupEntity>()
    val members = LinkedHashMap<String, SplitMemberEntity>()
    val expenses = LinkedHashMap<String, SplitExpenseEntity>()
    val parts = LinkedHashMap<Pair<String, String>, SplitExpensePartEntity>()
    val payers = LinkedHashMap<Pair<String, String>, SplitExpensePayerEntity>()
    val payments = LinkedHashMap<String, SplitPaymentEntity>()
    val syncStates = LinkedHashMap<String, SplitSyncStateEntity>()
    val activities = ArrayList<SplitActivityEntity>()
    private var nextActivityId = 1L

    private fun liveMembers(groupId: String): List<SplitMemberEntity> = members.values
        .filter { it.groupId == groupId && !it.deleted }
        .sortedWith(
            compareByDescending<SplitMemberEntity> { it.isMe }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                .thenBy { it.id },
        )

    private fun liveExpenses(groupId: String): List<SplitExpenseEntity> = expenses.values
        .filter { it.groupId == groupId && !it.deleted }
        .sortedWith(compareBy<SplitExpenseEntity> { it.dateMs }.thenBy { it.id })

    private fun livePayments(groupId: String): List<SplitPaymentEntity> = payments.values
        .filter { it.groupId == groupId && !it.deleted }
        .sortedWith(compareBy<SplitPaymentEntity> { it.dateMs }.thenBy { it.id })

    private fun liveGroupIds(): Set<String> = groups.values.filter { !it.deleted }.mapTo(HashSet()) { it.id }

    private fun liveExpenseIds(): Set<String> {
        val groupIds = liveGroupIds()
        return expenses.values.filter { !it.deleted && it.groupId in groupIds }.mapTo(HashSet()) { it.id }
    }

    override suspend fun upsertGroup(group: SplitGroupEntity) {
        groups[group.id] = group
    }

    override suspend fun group(id: String): SplitGroupEntity? = groups[id]?.takeIf { !it.deleted }

    override fun observeGroup(id: String): Flow<SplitGroupEntity?> = flowOf(groups[id]?.takeIf { !it.deleted })

    override fun observeGroups(): Flow<List<SplitGroupEntity>> = flowOf(
        groups.values
            .filter { !it.deleted }
            .sortedWith(compareByDescending<SplitGroupEntity> { it.createdAtMs }.thenBy { it.id }),
    )

    override suspend fun upsertMember(member: SplitMemberEntity) {
        members[member.id] = member
    }

    override suspend fun member(id: String): SplitMemberEntity? = members[id]?.takeIf { !it.deleted }

    override suspend fun membersOnce(groupId: String): List<SplitMemberEntity> = liveMembers(groupId)

    override fun observeMembers(groupId: String): Flow<List<SplitMemberEntity>> = flowOf(liveMembers(groupId))

    override suspend fun upsertExpense(expense: SplitExpenseEntity) {
        expenses[expense.id] = expense
    }

    override suspend fun expense(id: String): SplitExpenseEntity? = expenses[id]?.takeIf { !it.deleted }

    override suspend fun expensesOnce(groupId: String): List<SplitExpenseEntity> = liveExpenses(groupId)

    override fun observeExpenses(groupId: String): Flow<List<SplitExpenseEntity>> = flowOf(liveExpenses(groupId))

    override suspend fun markExpenseDeleted(id: String, updatedAtMs: Long) {
        val row = expenses[id]?.takeIf { !it.deleted } ?: return
        expenses[id] = row.copy(deleted = true, updatedAtMs = updatedAtMs, pending = true)
    }

    override suspend fun upsertParts(parts: List<SplitExpensePartEntity>) {
        for (part in parts) this.parts[part.expenseId to part.memberId] = part
    }

    override suspend fun partsOnce(expenseId: String): List<SplitExpensePartEntity> = parts.values
        .filter { it.expenseId == expenseId && !it.deleted }
        .sortedBy { it.memberId }

    override suspend fun partsForGroupOnce(groupId: String): List<SplitExpensePartEntity> = partsForGroup(groupId)

    private fun partsForGroup(groupId: String): List<SplitExpensePartEntity> {
        val expenseIds = expenses.values.filter { it.groupId == groupId && !it.deleted }.mapTo(HashSet()) { it.id }
        return parts.values.filter { it.expenseId in expenseIds && !it.deleted }
    }

    override fun observePartsForGroup(groupId: String): Flow<List<SplitExpensePartEntity>> =
        flowOf(partsForGroup(groupId))

    override suspend fun markPartsDeleted(expenseId: String, memberIds: List<String>, updatedAtMs: Long) {
        if (memberIds.isEmpty()) return
        val wanted = memberIds.toSet()
        for (part in parts.values.toList()) {
            if (part.expenseId == expenseId && part.memberId in wanted && !part.deleted) {
                parts[part.expenseId to part.memberId] = part.copy(deleted = true, updatedAtMs = updatedAtMs)
            }
        }
    }

    override suspend fun markAllPartsDeleted(expenseId: String, updatedAtMs: Long) {
        for (part in parts.values.toList()) {
            if (part.expenseId == expenseId && !part.deleted) {
                parts[part.expenseId to part.memberId] = part.copy(deleted = true, updatedAtMs = updatedAtMs)
            }
        }
    }

    override suspend fun upsertPayers(payers: List<SplitExpensePayerEntity>) {
        for (payer in payers) this.payers[payer.expenseId to payer.memberId] = payer
    }

    override suspend fun payersOnce(expenseId: String): List<SplitExpensePayerEntity> = payers.values
        .filter { it.expenseId == expenseId && !it.deleted }
        .sortedBy { it.memberId }

    override suspend fun payersForGroupOnce(groupId: String): List<SplitExpensePayerEntity> = payersForGroup(groupId)

    private fun payersForGroup(groupId: String): List<SplitExpensePayerEntity> {
        val expenseIds = expenses.values.filter { it.groupId == groupId && !it.deleted }.mapTo(HashSet()) { it.id }
        return payers.values.filter { it.expenseId in expenseIds && !it.deleted }
    }

    override fun observePayersForGroup(groupId: String): Flow<List<SplitExpensePayerEntity>> =
        flowOf(payersForGroup(groupId))

    override suspend fun markPayersDeleted(expenseId: String, memberIds: List<String>, updatedAtMs: Long) {
        if (memberIds.isEmpty()) return
        val wanted = memberIds.toSet()
        for (payer in payers.values.toList()) {
            if (payer.expenseId == expenseId && payer.memberId in wanted && !payer.deleted) {
                payers[payer.expenseId to payer.memberId] = payer.copy(deleted = true, updatedAtMs = updatedAtMs)
            }
        }
    }

    override suspend fun markAllPayersDeleted(expenseId: String, updatedAtMs: Long) {
        for (payer in payers.values.toList()) {
            if (payer.expenseId == expenseId && !payer.deleted) {
                payers[payer.expenseId to payer.memberId] = payer.copy(deleted = true, updatedAtMs = updatedAtMs)
            }
        }
    }

    override suspend fun upsertPayment(payment: SplitPaymentEntity) {
        payments[payment.id] = payment
    }

    override suspend fun payment(id: String): SplitPaymentEntity? = payments[id]?.takeIf { !it.deleted }

    override suspend fun paymentsOnce(groupId: String): List<SplitPaymentEntity> = livePayments(groupId)

    override fun observePayments(groupId: String): Flow<List<SplitPaymentEntity>> = flowOf(livePayments(groupId))

    override suspend fun markPaymentDeleted(id: String, updatedAtMs: Long) {
        val row = payments[id]?.takeIf { !it.deleted } ?: return
        payments[id] = row.copy(deleted = true, updatedAtMs = updatedAtMs, pending = true)
    }

    override suspend fun setPaymentTransactionId(id: String, transactionId: Long?): Int {
        val row = payments[id] ?: return 0
        payments[id] = row.copy(transactionId = transactionId)
        return 1
    }

    override suspend fun deletedPaymentsWithTransactionId(groupId: String): List<SplitPaymentEntity> =
        payments.values
            .filter { it.groupId == groupId && it.deleted && it.transactionId != null }
            .sortedBy { it.id }

    override suspend fun countLiveExpenseLinks(transactionId: Long): Int {
        val groupIds = liveGroupIds()
        return expenses.values.count {
            !it.deleted && it.groupId in groupIds && it.transactionId == transactionId
        }
    }

    override suspend fun countLivePaymentLinks(transactionId: Long): Int {
        val groupIds = liveGroupIds()
        return payments.values.count {
            !it.deleted && it.groupId in groupIds && it.transactionId == transactionId
        }
    }

    override fun observeAllMembers(): Flow<List<SplitMemberEntity>> {
        val groupIds = liveGroupIds()
        return flowOf(
            members.values
                .filter { !it.deleted && it.groupId in groupIds }
                .sortedWith(
                    compareBy<SplitMemberEntity> { it.groupId }
                        .thenByDescending { it.isMe }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                        .thenBy { it.id },
                ),
        )
    }

    override fun observeAllExpenses(): Flow<List<SplitExpenseEntity>> {
        val groupIds = liveGroupIds()
        return flowOf(
            expenses.values
                .filter { !it.deleted && it.groupId in groupIds }
                .sortedWith(compareBy<SplitExpenseEntity> { it.groupId }.thenBy { it.dateMs }.thenBy { it.id }),
        )
    }

    override fun observeAllParts(): Flow<List<SplitExpensePartEntity>> {
        val expenseIds = liveExpenseIds()
        return flowOf(
            parts.values
                .filter { !it.deleted && it.expenseId in expenseIds }
                .sortedWith(compareBy<SplitExpensePartEntity> { it.expenseId }.thenBy { it.memberId }),
        )
    }

    override fun observeAllPayers(): Flow<List<SplitExpensePayerEntity>> {
        val expenseIds = liveExpenseIds()
        return flowOf(
            payers.values
                .filter { !it.deleted && it.expenseId in expenseIds }
                .sortedWith(compareBy<SplitExpensePayerEntity> { it.expenseId }.thenBy { it.memberId }),
        )
    }

    override fun observeAllPayments(): Flow<List<SplitPaymentEntity>> {
        val groupIds = liveGroupIds()
        return flowOf(
            payments.values
                .filter { !it.deleted && it.groupId in groupIds }
                .sortedWith(compareBy<SplitPaymentEntity> { it.groupId }.thenBy { it.dateMs }.thenBy { it.id }),
        )
    }

    override suspend fun groupIncludingDeleted(id: String): SplitGroupEntity? = groups[id]

    override suspend fun memberIncludingDeleted(id: String): SplitMemberEntity? = members[id]

    override suspend fun expenseIncludingDeleted(id: String): SplitExpenseEntity? = expenses[id]

    override suspend fun paymentIncludingDeleted(id: String): SplitPaymentEntity? = payments[id]

    override suspend fun partsForUpload(expenseId: String, updatedAtMs: Long): List<SplitExpensePartEntity> =
        parts.values
            .filter { it.expenseId == expenseId && (!it.deleted || it.updatedAtMs == updatedAtMs) }
            .sortedBy { it.memberId }

    override suspend fun payersForUpload(expenseId: String, updatedAtMs: Long): List<SplitExpensePayerEntity> =
        payers.values
            .filter { it.expenseId == expenseId && (!it.deleted || it.updatedAtMs == updatedAtMs) }
            .sortedBy { it.memberId }

    override suspend fun syncState(groupId: String): SplitSyncStateEntity? = syncStates[groupId]

    override suspend fun upsertSyncState(state: SplitSyncStateEntity) {
        syncStates[state.groupId] = state
    }

    override suspend fun deleteSyncState(groupId: String) {
        syncStates.remove(groupId)
    }

    override suspend fun clearSyncStates() {
        syncStates.clear()
    }

    override suspend fun sharedGroupIds(): List<String> =
        syncStates.values.filter { it.shared }.map { it.groupId }.sorted()

    override suspend fun sharedGroupCount(): Int = syncStates.values.count { it.shared }

    override suspend fun pendingGroup(groupId: String): SplitGroupEntity? =
        groups[groupId]?.takeIf { it.pending }

    override suspend fun pendingMembers(groupId: String): List<SplitMemberEntity> = members.values
        .filter { it.groupId == groupId && it.pending }
        .sortedWith(compareBy<SplitMemberEntity> { it.updatedAtMs }.thenBy { it.id })

    override suspend fun pendingExpenses(groupId: String): List<SplitExpenseEntity> = expenses.values
        .filter { it.groupId == groupId && it.pending }
        .sortedWith(compareBy<SplitExpenseEntity> { it.updatedAtMs }.thenBy { it.id })

    override suspend fun pendingPayments(groupId: String): List<SplitPaymentEntity> = payments.values
        .filter { it.groupId == groupId && it.pending }
        .sortedWith(compareBy<SplitPaymentEntity> { it.updatedAtMs }.thenBy { it.id })

    override suspend fun clearPendingGroup(id: String, updatedAtMs: Long): Int {
        val row = groups[id] ?: return 0
        if (!row.pending || row.updatedAtMs != updatedAtMs) return 0
        groups[id] = row.copy(pending = false)
        return 1
    }

    override suspend fun clearPendingMember(id: String, updatedAtMs: Long): Int {
        val row = members[id] ?: return 0
        if (!row.pending || row.updatedAtMs != updatedAtMs) return 0
        members[id] = row.copy(pending = false)
        return 1
    }

    override suspend fun clearPendingExpense(id: String, updatedAtMs: Long): Int {
        val row = expenses[id] ?: return 0
        if (!row.pending || row.updatedAtMs != updatedAtMs) return 0
        expenses[id] = row.copy(pending = false)
        return 1
    }

    override suspend fun clearPendingPayment(id: String, updatedAtMs: Long): Int {
        val row = payments[id] ?: return 0
        if (!row.pending || row.updatedAtMs != updatedAtMs) return 0
        payments[id] = row.copy(pending = false)
        return 1
    }

    override suspend fun markGroupPending(groupId: String) {
        groups[groupId]?.let { groups[groupId] = it.copy(pending = true) }
    }

    override suspend fun markMembersPending(groupId: String) {
        for (member in members.values.toList()) {
            if (member.groupId == groupId) members[member.id] = member.copy(pending = true)
        }
    }

    override suspend fun markExpensesPending(groupId: String) {
        for (expense in expenses.values.toList()) {
            if (expense.groupId == groupId) expenses[expense.id] = expense.copy(pending = true)
        }
    }

    override suspend fun markPaymentsPending(groupId: String) {
        for (payment in payments.values.toList()) {
            if (payment.groupId == groupId) payments[payment.id] = payment.copy(pending = true)
        }
    }

    override suspend fun linkMeMember(groupId: String, userId: String) {
        for (member in members.values.toList()) {
            if (member.groupId == groupId && member.isMe && !member.deleted) {
                members[member.id] = member.copy(userId = userId, pending = true)
            }
        }
    }

    override suspend fun clearOtherMeMembers(groupId: String, keepId: String) {
        for (member in members.values.toList()) {
            if (member.groupId == groupId && member.id != keepId && member.isMe) {
                members[member.id] = member.copy(isMe = false)
            }
        }
    }

    override suspend fun insertActivity(events: List<SplitActivityEntity>) {
        for (event in events) {
            if (event.serverSeq != null &&
                activities.any { it.groupId == event.groupId && it.serverSeq == event.serverSeq }
            ) {
                continue
            }
            val id = if (event.id != 0L) event.id else nextActivityId++
            if (id >= nextActivityId) nextActivityId = id + 1
            activities += event.copy(id = id)
        }
    }

    override fun observeAllActivity(): Flow<List<SplitActivityEntity>> = flowOf(activities.toList())

    override fun observeActivityCount(): Flow<Int> = flowOf(activities.size)

    override fun observeAllGroupsIncludingDeleted(): Flow<List<SplitGroupEntity>> = flowOf(
        groups.values.sortedWith(compareByDescending<SplitGroupEntity> { it.createdAtMs }.thenBy { it.id }),
    )

    override fun observeAllMembersIncludingDeleted(): Flow<List<SplitMemberEntity>> = flowOf(
        members.values.sortedWith(
            compareBy<SplitMemberEntity> { it.groupId }
                .thenByDescending { it.isMe }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                .thenBy { it.id },
        ),
    )

    override suspend fun deleteActivityForGroup(groupId: String) {
        activities.removeAll { it.groupId == groupId }
    }

    override suspend fun keptAddedKeys(groupId: String): List<String> = activities
        .filter {
            it.groupId == groupId && it.action == SplitActivityActions.ADDED &&
                it.serverSeq == null && it.kept
        }
        .map { "${it.kind}:${it.recordId}" }
        .distinct()

    override suspend fun markActivityKept(groupId: String) {
        for (i in activities.indices) {
            val event = activities[i]
            if (event.groupId == groupId && event.serverSeq == null && !event.kept) {
                activities[i] = event.copy(kept = true)
            }
        }
    }

    override suspend fun deleteSupersededLocalActivity(groupId: String, recordId: String, atMs: Long) {
        activities.removeAll {
            it.groupId == groupId && it.recordId == recordId &&
                it.serverSeq == null && !it.kept && it.atMs <= atMs
        }
    }

    override suspend fun deleteReplacedLocalActivity(groupId: String) {
        activities.removeAll { event ->
            if (event.groupId != groupId || event.serverSeq != null || event.kept) return@removeAll false
            val pending = when (event.kind) {
                SplitKinds.GROUP -> groups[event.recordId]?.pending == true
                SplitKinds.MEMBER -> members[event.recordId]?.pending == true
                SplitKinds.EXPENSE -> expenses[event.recordId]?.pending == true
                SplitKinds.PAYMENT -> payments[event.recordId]?.pending == true
                else -> false
            }
            !pending
        }
    }

    override suspend fun recordCountForGroup(groupId: String): Int =
        expenses.values.count { it.groupId == groupId } + payments.values.count { it.groupId == groupId }
}
