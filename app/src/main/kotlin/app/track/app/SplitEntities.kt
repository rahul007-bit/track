package app.track.app

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import app.track.core.parser.Paise
import kotlinx.coroutines.flow.Flow

object SplitActivityActions {
    const val ADDED = "added"
    const val EDITED = "edited"
    const val DELETED = "deleted"
    const val RESTORED = "restored"
    const val JOINED = "joined"
    const val LEFT = "left"
    const val REMOVED = "removed"
}

/**
 * Split-group rows are append-only locally: edits bump `updatedAtMs`, deletes set `deleted = 1`,
 * and no row is ever removed, so entries can sync between phones later. Balances are never stored.
 */
@Entity(tableName = "split_groups")
data class SplitGroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val deleted: Boolean,
    val pending: Boolean = true,
)

@Entity(
    tableName = "split_members",
    indices = [Index(value = ["groupId"])],
)
data class SplitMemberEntity(
    @PrimaryKey val id: String,
    val groupId: String,
    val name: String,
    val isMe: Boolean,
    val removed: Boolean,
    val updatedAtMs: Long,
    val deleted: Boolean,
    /** Server account id once the member is linked to a track user; null for people added by name. */
    val userId: String? = null,
    val pending: Boolean = true,
)

@Entity(
    tableName = "split_expenses",
    indices = [Index(value = ["groupId"])],
)
data class SplitExpenseEntity(
    @PrimaryKey val id: String,
    val groupId: String,
    val title: String,
    val amountPaise: Paise,
    val dateMs: Long,
    /** [app.track.core.split.SplitMethod] name. */
    val method: String,
    /** Local track transaction link; plain column, no foreign key (transactions can be deleted or restored with new ids). */
    val transactionId: Long?,
    val updatedAtMs: Long,
    val deleted: Boolean,
    val pending: Boolean = true,
)

@Entity(
    tableName = "split_expense_parts",
    primaryKeys = ["expenseId", "memberId"],
    indices = [Index(value = ["expenseId"])],
)
data class SplitExpensePartEntity(
    val expenseId: String,
    val memberId: String,
    val value: Long,
    val updatedAtMs: Long,
    val deleted: Boolean,
)

@Entity(
    tableName = "split_expense_payers",
    primaryKeys = ["expenseId", "memberId"],
    indices = [Index(value = ["expenseId"])],
)
data class SplitExpensePayerEntity(
    val expenseId: String,
    val memberId: String,
    val amountPaise: Paise,
    val updatedAtMs: Long,
    val deleted: Boolean,
)

@Entity(
    tableName = "split_payments",
    indices = [Index(value = ["groupId"])],
)
data class SplitPaymentEntity(
    @PrimaryKey val id: String,
    val groupId: String,
    val fromId: String,
    val toId: String,
    val amountPaise: Paise,
    val dateMs: Long,
    /** Local track transaction link; plain column, no foreign key. */
    val transactionId: Long?,
    val updatedAtMs: Long,
    val deleted: Boolean,
    val pending: Boolean = true,
)

/** Per-group sync bookkeeping; an absent row means the group is local-only and not shared. */
@Entity(tableName = "split_sync_state")
data class SplitSyncStateEntity(
    @PrimaryKey val groupId: String,
    val shared: Boolean,
    val cursor: Long,
    @ColumnInfo(defaultValue = "0") val activityCursor: Long = 0,
)

/**
 * One line of split history. Local writes store `serverSeq = null`; once a synced record is
 * replaced by its server event the local row is dropped. `kept` protects local-only history
 * from that replacement (creation history, first share, migration backfill).
 */
@Entity(
    tableName = "split_activity",
    indices = [
        Index(value = ["groupId"]),
        Index(value = ["groupId", "serverSeq"], unique = true),
        Index(value = ["atMs"]),
    ],
)
data class SplitActivityEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val groupId: String,
    val serverSeq: Long? = null,
    val atMs: Long,
    val actorMemberId: String? = null,
    val action: String,
    val kind: String,
    val recordId: String,
    /** Group name, member name or expense title from the event data. */
    val text: String? = null,
    val previousText: String? = null,
    val amountPaise: Paise? = null,
    val previousAmountPaise: Paise? = null,
    /** Comma-separated member ids from the event data (ids are UUIDs, never contain commas). */
    val memberIds: String = "",
    val fromId: String? = null,
    val toId: String? = null,
    /** Comma-separated contract change tokens (`title`, `amount`, `date`, `payers`, `split`, `people`). */
    val changed: String = "",
    val kept: Boolean = false,
)

@Dao
interface SplitDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGroup(group: SplitGroupEntity)

    @Query("SELECT * FROM split_groups WHERE id = :id AND deleted = 0")
    suspend fun group(id: String): SplitGroupEntity?

    @Query("SELECT * FROM split_groups WHERE id = :id AND deleted = 0")
    fun observeGroup(id: String): Flow<SplitGroupEntity?>

    @Query("SELECT * FROM split_groups WHERE deleted = 0 ORDER BY createdAtMs DESC, id ASC")
    fun observeGroups(): Flow<List<SplitGroupEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMember(member: SplitMemberEntity)

    @Query("SELECT * FROM split_members WHERE id = :id AND deleted = 0")
    suspend fun member(id: String): SplitMemberEntity?

    @Query(
        "SELECT * FROM split_members WHERE groupId = :groupId AND deleted = 0 " +
            "ORDER BY isMe DESC, name COLLATE NOCASE ASC, id ASC",
    )
    suspend fun membersOnce(groupId: String): List<SplitMemberEntity>

    @Query(
        "SELECT * FROM split_members WHERE groupId = :groupId AND deleted = 0 " +
            "ORDER BY isMe DESC, name COLLATE NOCASE ASC, id ASC",
    )
    fun observeMembers(groupId: String): Flow<List<SplitMemberEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExpense(expense: SplitExpenseEntity)

    @Query("SELECT * FROM split_expenses WHERE id = :id AND deleted = 0")
    suspend fun expense(id: String): SplitExpenseEntity?

    @Query("SELECT * FROM split_expenses WHERE groupId = :groupId AND deleted = 0 ORDER BY dateMs ASC, id ASC")
    suspend fun expensesOnce(groupId: String): List<SplitExpenseEntity>

    @Query("SELECT * FROM split_expenses WHERE groupId = :groupId AND deleted = 0 ORDER BY dateMs ASC, id ASC")
    fun observeExpenses(groupId: String): Flow<List<SplitExpenseEntity>>

    @Query("UPDATE split_expenses SET deleted = 1, updatedAtMs = :updatedAtMs, pending = 1 WHERE id = :id AND deleted = 0")
    suspend fun markExpenseDeleted(id: String, updatedAtMs: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertParts(parts: List<SplitExpensePartEntity>)

    @Query("SELECT * FROM split_expense_parts WHERE expenseId = :expenseId AND deleted = 0 ORDER BY memberId ASC")
    suspend fun partsOnce(expenseId: String): List<SplitExpensePartEntity>

    @Query(
        "SELECT p.* FROM split_expense_parts AS p INNER JOIN split_expenses AS e ON e.id = p.expenseId " +
            "WHERE e.groupId = :groupId AND e.deleted = 0 AND p.deleted = 0",
    )
    suspend fun partsForGroupOnce(groupId: String): List<SplitExpensePartEntity>

    @Query(
        "SELECT p.* FROM split_expense_parts AS p INNER JOIN split_expenses AS e ON e.id = p.expenseId " +
            "WHERE e.groupId = :groupId AND e.deleted = 0 AND p.deleted = 0",
    )
    fun observePartsForGroup(groupId: String): Flow<List<SplitExpensePartEntity>>

    @Query(
        "UPDATE split_expense_parts SET deleted = 1, updatedAtMs = :updatedAtMs " +
            "WHERE expenseId = :expenseId AND memberId IN (:memberIds) AND deleted = 0",
    )
    suspend fun markPartsDeleted(expenseId: String, memberIds: List<String>, updatedAtMs: Long)

    @Query(
        "UPDATE split_expense_parts SET deleted = 1, updatedAtMs = :updatedAtMs " +
            "WHERE expenseId = :expenseId AND deleted = 0",
    )
    suspend fun markAllPartsDeleted(expenseId: String, updatedAtMs: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPayers(payers: List<SplitExpensePayerEntity>)

    @Query("SELECT * FROM split_expense_payers WHERE expenseId = :expenseId AND deleted = 0 ORDER BY memberId ASC")
    suspend fun payersOnce(expenseId: String): List<SplitExpensePayerEntity>

    @Query(
        "SELECT p.* FROM split_expense_payers AS p INNER JOIN split_expenses AS e ON e.id = p.expenseId " +
            "WHERE e.groupId = :groupId AND e.deleted = 0 AND p.deleted = 0",
    )
    suspend fun payersForGroupOnce(groupId: String): List<SplitExpensePayerEntity>

    @Query(
        "SELECT p.* FROM split_expense_payers AS p INNER JOIN split_expenses AS e ON e.id = p.expenseId " +
            "WHERE e.groupId = :groupId AND e.deleted = 0 AND p.deleted = 0",
    )
    fun observePayersForGroup(groupId: String): Flow<List<SplitExpensePayerEntity>>

    @Query(
        "UPDATE split_expense_payers SET deleted = 1, updatedAtMs = :updatedAtMs " +
            "WHERE expenseId = :expenseId AND memberId IN (:memberIds) AND deleted = 0",
    )
    suspend fun markPayersDeleted(expenseId: String, memberIds: List<String>, updatedAtMs: Long)

    @Query(
        "UPDATE split_expense_payers SET deleted = 1, updatedAtMs = :updatedAtMs " +
            "WHERE expenseId = :expenseId AND deleted = 0",
    )
    suspend fun markAllPayersDeleted(expenseId: String, updatedAtMs: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPayment(payment: SplitPaymentEntity)

    @Query("SELECT * FROM split_payments WHERE id = :id AND deleted = 0")
    suspend fun payment(id: String): SplitPaymentEntity?

    @Query("SELECT * FROM split_payments WHERE groupId = :groupId AND deleted = 0 ORDER BY dateMs ASC, id ASC")
    suspend fun paymentsOnce(groupId: String): List<SplitPaymentEntity>

    @Query("SELECT * FROM split_payments WHERE groupId = :groupId AND deleted = 0 ORDER BY dateMs ASC, id ASC")
    fun observePayments(groupId: String): Flow<List<SplitPaymentEntity>>

    @Query("UPDATE split_payments SET deleted = 1, updatedAtMs = :updatedAtMs, pending = 1 WHERE id = :id AND deleted = 0")
    suspend fun markPaymentDeleted(id: String, updatedAtMs: Long)

    /** Local track link only: no updatedAt, pending or activity change, and it is never uploaded. */
    @Query("UPDATE split_payments SET transactionId = :transactionId WHERE id = :id")
    suspend fun setPaymentTransactionId(id: String, transactionId: Long?): Int

    @Query(
        "SELECT * FROM split_payments WHERE groupId = :groupId AND deleted = 1 " +
            "AND transactionId IS NOT NULL ORDER BY id ASC",
    )
    suspend fun deletedPaymentsWithTransactionId(groupId: String): List<SplitPaymentEntity>

    @Query(
        "SELECT COUNT(*) FROM split_expenses AS e INNER JOIN split_groups AS g ON g.id = e.groupId " +
            "WHERE e.deleted = 0 AND g.deleted = 0 AND e.transactionId = :transactionId",
    )
    suspend fun countLiveExpenseLinks(transactionId: Long): Int

    @Query(
        "SELECT COUNT(*) FROM split_payments AS p INNER JOIN split_groups AS g ON g.id = p.groupId " +
            "WHERE p.deleted = 0 AND g.deleted = 0 AND p.transactionId = :transactionId",
    )
    suspend fun countLivePaymentLinks(transactionId: Long): Int

    @Query(
        "SELECT m.* FROM split_members AS m INNER JOIN split_groups AS g ON g.id = m.groupId " +
            "WHERE m.deleted = 0 AND g.deleted = 0 " +
            "ORDER BY m.groupId ASC, m.isMe DESC, m.name COLLATE NOCASE ASC, m.id ASC",
    )
    fun observeAllMembers(): Flow<List<SplitMemberEntity>>

    @Query(
        "SELECT e.* FROM split_expenses AS e INNER JOIN split_groups AS g ON g.id = e.groupId " +
            "WHERE e.deleted = 0 AND g.deleted = 0 ORDER BY e.groupId ASC, e.dateMs ASC, e.id ASC",
    )
    fun observeAllExpenses(): Flow<List<SplitExpenseEntity>>

    @Query(
        "SELECT p.* FROM split_expense_parts AS p INNER JOIN split_expenses AS e ON e.id = p.expenseId " +
            "INNER JOIN split_groups AS g ON g.id = e.groupId " +
            "WHERE p.deleted = 0 AND e.deleted = 0 AND g.deleted = 0 ORDER BY p.expenseId ASC, p.memberId ASC",
    )
    fun observeAllParts(): Flow<List<SplitExpensePartEntity>>

    @Query(
        "SELECT p.* FROM split_expense_payers AS p INNER JOIN split_expenses AS e ON e.id = p.expenseId " +
            "INNER JOIN split_groups AS g ON g.id = e.groupId " +
            "WHERE p.deleted = 0 AND e.deleted = 0 AND g.deleted = 0 ORDER BY p.expenseId ASC, p.memberId ASC",
    )
    fun observeAllPayers(): Flow<List<SplitExpensePayerEntity>>

    @Query(
        "SELECT p.* FROM split_payments AS p INNER JOIN split_groups AS g ON g.id = p.groupId " +
            "WHERE p.deleted = 0 AND g.deleted = 0 ORDER BY p.groupId ASC, p.dateMs ASC, p.id ASC",
    )
    fun observeAllPayments(): Flow<List<SplitPaymentEntity>>

    @Query("SELECT * FROM split_groups WHERE id = :id")
    suspend fun groupIncludingDeleted(id: String): SplitGroupEntity?

    @Query("SELECT * FROM split_members WHERE id = :id")
    suspend fun memberIncludingDeleted(id: String): SplitMemberEntity?

    @Query("SELECT * FROM split_expenses WHERE id = :id")
    suspend fun expenseIncludingDeleted(id: String): SplitExpenseEntity?

    @Query("SELECT * FROM split_payments WHERE id = :id")
    suspend fun paymentIncludingDeleted(id: String): SplitPaymentEntity?

    /** Parts that were active when the expense was last written; used to build a deleted expense's record. */
    @Query(
        "SELECT * FROM split_expense_parts WHERE expenseId = :expenseId " +
            "AND (deleted = 0 OR updatedAtMs = :updatedAtMs) ORDER BY memberId ASC",
    )
    suspend fun partsForUpload(expenseId: String, updatedAtMs: Long): List<SplitExpensePartEntity>

    @Query(
        "SELECT * FROM split_expense_payers WHERE expenseId = :expenseId " +
            "AND (deleted = 0 OR updatedAtMs = :updatedAtMs) ORDER BY memberId ASC",
    )
    suspend fun payersForUpload(expenseId: String, updatedAtMs: Long): List<SplitExpensePayerEntity>

    @Query("SELECT * FROM split_sync_state WHERE groupId = :groupId")
    suspend fun syncState(groupId: String): SplitSyncStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncState(state: SplitSyncStateEntity)

    @Query("DELETE FROM split_sync_state WHERE groupId = :groupId")
    suspend fun deleteSyncState(groupId: String)

    @Query("DELETE FROM split_sync_state")
    suspend fun clearSyncStates()

    @Query("SELECT groupId FROM split_sync_state WHERE shared = 1 ORDER BY groupId ASC")
    suspend fun sharedGroupIds(): List<String>

    @Query("SELECT COUNT(*) FROM split_sync_state WHERE shared = 1")
    suspend fun sharedGroupCount(): Int

    @Query("SELECT * FROM split_groups WHERE id = :groupId AND pending = 1")
    suspend fun pendingGroup(groupId: String): SplitGroupEntity?

    @Query("SELECT * FROM split_members WHERE groupId = :groupId AND pending = 1 ORDER BY updatedAtMs ASC, id ASC")
    suspend fun pendingMembers(groupId: String): List<SplitMemberEntity>

    @Query("SELECT * FROM split_expenses WHERE groupId = :groupId AND pending = 1 ORDER BY updatedAtMs ASC, id ASC")
    suspend fun pendingExpenses(groupId: String): List<SplitExpenseEntity>

    @Query("SELECT * FROM split_payments WHERE groupId = :groupId AND pending = 1 ORDER BY updatedAtMs ASC, id ASC")
    suspend fun pendingPayments(groupId: String): List<SplitPaymentEntity>

    @Query("UPDATE split_groups SET pending = 0 WHERE id = :id AND updatedAtMs = :updatedAtMs AND pending = 1")
    suspend fun clearPendingGroup(id: String, updatedAtMs: Long): Int

    @Query("UPDATE split_members SET pending = 0 WHERE id = :id AND updatedAtMs = :updatedAtMs AND pending = 1")
    suspend fun clearPendingMember(id: String, updatedAtMs: Long): Int

    @Query("UPDATE split_expenses SET pending = 0 WHERE id = :id AND updatedAtMs = :updatedAtMs AND pending = 1")
    suspend fun clearPendingExpense(id: String, updatedAtMs: Long): Int

    @Query("UPDATE split_payments SET pending = 0 WHERE id = :id AND updatedAtMs = :updatedAtMs AND pending = 1")
    suspend fun clearPendingPayment(id: String, updatedAtMs: Long): Int

    @Query("UPDATE split_groups SET pending = 1 WHERE id = :groupId")
    suspend fun markGroupPending(groupId: String)

    @Query("UPDATE split_members SET pending = 1 WHERE groupId = :groupId")
    suspend fun markMembersPending(groupId: String)

    @Query("UPDATE split_expenses SET pending = 1 WHERE groupId = :groupId")
    suspend fun markExpensesPending(groupId: String)

    @Query("UPDATE split_payments SET pending = 1 WHERE groupId = :groupId")
    suspend fun markPaymentsPending(groupId: String)

    @Query(
        "UPDATE split_members SET userId = :userId, pending = 1 " +
            "WHERE groupId = :groupId AND isMe = 1 AND deleted = 0",
    )
    suspend fun linkMeMember(groupId: String, userId: String)

    @Query("UPDATE split_members SET isMe = 0 WHERE groupId = :groupId AND id != :keepId AND isMe = 1")
    suspend fun clearOtherMeMembers(groupId: String, keepId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertActivity(events: List<SplitActivityEntity>)

    @Query("SELECT * FROM split_activity")
    fun observeAllActivity(): Flow<List<SplitActivityEntity>>

    @Query("SELECT COUNT(*) FROM split_activity")
    fun observeActivityCount(): Flow<Int>

    @Query("SELECT * FROM split_groups ORDER BY createdAtMs DESC, id ASC")
    fun observeAllGroupsIncludingDeleted(): Flow<List<SplitGroupEntity>>

    @Query("SELECT * FROM split_members ORDER BY groupId ASC, isMe DESC, name COLLATE NOCASE ASC, id ASC")
    fun observeAllMembersIncludingDeleted(): Flow<List<SplitMemberEntity>>

    @Query("DELETE FROM split_activity WHERE groupId = :groupId")
    suspend fun deleteActivityForGroup(groupId: String)

    @Query(
        "SELECT kind || ':' || recordId FROM split_activity " +
            "WHERE groupId = :groupId AND action = 'added' AND serverSeq IS NULL AND kept = 1",
    )
    suspend fun keptAddedKeys(groupId: String): List<String>

    @Query(
        "UPDATE split_activity SET kept = 1 WHERE groupId = :groupId AND serverSeq IS NULL",
    )
    suspend fun markActivityKept(groupId: String)

    @Query(
        "DELETE FROM split_activity WHERE groupId = :groupId AND recordId = :recordId " +
            "AND serverSeq IS NULL AND kept = 0 AND atMs <= :atMs",
    )
    suspend fun deleteSupersededLocalActivity(groupId: String, recordId: String, atMs: Long)

    @Query(
        "DELETE FROM split_activity WHERE groupId = :groupId AND serverSeq IS NULL AND kept = 0 AND NOT (" +
            "(kind = 'group' AND EXISTS (" +
            "SELECT 1 FROM split_groups WHERE id = split_activity.recordId AND pending = 1)) OR " +
            "(kind = 'member' AND EXISTS (" +
            "SELECT 1 FROM split_members WHERE id = split_activity.recordId AND pending = 1)) OR " +
            "(kind = 'expense' AND EXISTS (" +
            "SELECT 1 FROM split_expenses WHERE id = split_activity.recordId AND pending = 1)) OR " +
            "(kind = 'payment' AND EXISTS (" +
            "SELECT 1 FROM split_payments WHERE id = split_activity.recordId AND pending = 1)))",
    )
    suspend fun deleteReplacedLocalActivity(groupId: String)

    @Query(
        "SELECT (SELECT COUNT(*) FROM split_expenses WHERE groupId = :groupId) + " +
            "(SELECT COUNT(*) FROM split_payments WHERE groupId = :groupId)",
    )
    suspend fun recordCountForGroup(groupId: String): Int
}
