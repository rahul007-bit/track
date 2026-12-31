package app.track.app

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import app.track.core.parser.LinkProposal
import app.track.core.parser.LinkKinds
import app.track.core.parser.LinkableTxn
import app.track.core.parser.Paise
import app.track.core.parser.RecurringCandidateTxn
import app.track.core.parser.SettlementCandidate
import app.track.core.parser.SettlementMatcher
import app.track.core.parser.SummaryTxn
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "transactions",
    indices = [
        Index(value = ["smsFingerprint"], unique = true),
        Index(value = ["bodyHash"]),
    ],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val smsFingerprint: String,
    val bodyHash: String? = null,
    val sender: String,
    val body: String,
    val amountPaise: Paise,
    val dateMs: Long,
    val smsTimeMs: Long = 0L,
    val smsType: String = "transaction",
    val pos: String?,
    val pan: String? = null,
    val accountBalancePaise: Paise? = null,
    val networkReferenceId: String? = null,
    val transactionType: String?,
    val transactionCategory: String?,
    val patternUid: String,
    val entry: String,
    val linkedTxnId: Long? = null,
    val linkKind: String? = null,
    val linkLockedByUser: Boolean = false,
    val isIncome: Boolean = false,
    val excludeFromExpense: Boolean = false,
    val category: String? = null,
    val categoryLockedByUser: Boolean = false,
    val donated: Boolean = false,
    val note: String? = null,
    /** True once the user chose or edited the date; rescans must not replace it. */
    val dateLockedByUser: Boolean = false,
    /** No longer read; kept so the database schema stays the same. */
    val scope: String? = null,
)

fun TransactionEntity.toLinkable(): LinkableTxn = LinkableTxn(
    id = id,
    entry = entry,
    sender = sender,
    amountPaise = amountPaise,
    dateMs = dateMs,
    smsTimeMs = smsTimeMs,
    smsType = smsType,
    pos = pos,
    pan = pan,
    transactionType = transactionType,
    transactionCategory = transactionCategory,
    networkReferenceId = networkReferenceId,
    accountBalancePaise = accountBalancePaise,
    linkedTxnId = linkedTxnId,
    linkKind = linkKind,
    linkLockedByUser = linkLockedByUser,
    body = body,
)

fun TransactionEntity.toSummaryTxn(): SummaryTxn = SummaryTxn(
    id = id,
    amountPaise = amountPaise,
    dateMs = dateMs,
    smsType = smsType,
    pos = pos,
    entry = entry,
    transactionType = transactionType,
    transactionCategory = transactionCategory,
    category = category,
    linkKind = linkKind,
    linkedTxnId = linkedTxnId,
    isIncome = isIncome,
    excludeFromExpense = excludeFromExpense,
)

fun TransactionEntity.toSettlementCandidate(): SettlementCandidate = SettlementCandidate(
    id = id,
    dateMs = dateMs,
    amountPaise = amountPaise,
    category = transactionCategory,
    linkedTxnId = linkedTxnId,
    linkLockedByUser = linkLockedByUser,
    linkKind = linkKind,
    declaredReceiptCount = SettlementMatcher.noticeReceiptCount(transactionCategory, body),
)

fun TransactionEntity.toRecurringCandidate(): RecurringCandidateTxn = RecurringCandidateTxn(
    id = id,
    entry = entry,
    pos = pos,
    amountPaise = amountPaise,
    dateMs = dateMs,
    smsType = smsType,
    transactionType = transactionType,
    transactionCategory = transactionCategory,
    category = category,
    linkKind = linkKind,
    excludeFromExpense = excludeFromExpense,
)

@Entity(
    tableName = "needs_review",
    indices = [
        Index(value = ["smsFingerprint"], unique = true),
        Index(value = ["bodyHash"]),
    ],
)
data class NeedsReviewEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val smsFingerprint: String,
    val bodyHash: String? = null,
    val sender: String,
    val body: String,
    val reason: String,
    val smsTimeMs: Long,
    val dismissed: Boolean = false,
    /** auto | user | sender | resolved | parsed | legacy; null while pending. */
    val dismissedReason: String? = null,
    val donated: Boolean = false,
)

/**
 * User-confirmed merchant behaviors learned from corrections:
 * category assignment, income marking, and expense exclusion for future SMS.
 */
@Entity(tableName = "merchant_behaviors")
data class MerchantBehaviorEntity(
    @PrimaryKey val merchantKey: String,
    val category: String? = null,
    val incomeDefault: Boolean? = null,
    val excludeExpenseDefault: Boolean? = null,
)

@Entity(
    tableName = "recurring_reminders",
    indices = [Index(value = ["merchantKey"], unique = true)],
)
data class RecurringReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val merchantKey: String,
    val title: String,
    val amountPaise: Paise,
    val cadence: String,
    val nextDueMs: Long,
    val remindDaysBefore: Int = 1,
    val enabled: Boolean = true,
    val dismissed: Boolean = false,
    val source: String = "detected",
    val category: String? = null,
    val lastNotifiedDueMs: Long = 0L,
)

/**
 * Manual "paid" mark for a Home bill alert, keyed by the alert's source:
 * `transaction` (parsed statement/upcoming row id) or `review` (needs_review row id).
 * `linkedTxnId` and `evidenceText` are optional proof supplied by the user.
 */
@Entity(
    tableName = "bill_alert_paid",
    indices = [Index(value = ["sourceType", "sourceId"], unique = true)],
)
data class BillAlertPaidEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceType: String,
    val sourceId: Long,
    val paidAtMs: Long,
    val linkedTxnId: Long? = null,
    val evidenceText: String? = null,
)

object AccountRoles {
    const val PERSONAL = "personal"
    const val BUSINESS = "business"
}

object TxnScopes {
    const val PERSONAL = AccountRoles.PERSONAL
    const val BUSINESS = AccountRoles.BUSINESS
}

@Entity(tableName = "account_profiles", primaryKeys = ["entry", "pan"])
data class AccountProfileEntity(
    val entry: String,
    val pan: String,
    val role: String,
    val answeredMs: Long,
)

/** No longer read; kept so the database schema stays the same. */
@Entity(tableName = "payee_scope_rules")
data class PayeeScopeRuleEntity(
    @PrimaryKey val payeeKey: String,
    val scope: String,
    val createdMs: Long,
)

/**
 * The user's answer for a payer that sends regular credits. [label] is null
 * while the payer is only snoozed ("Ask later"); [snoozedUntilMs] is set only
 * for that state.
 */
@Entity(tableName = "income_sources")
data class IncomeSourceEntity(
    @PrimaryKey val payerKey: String,
    val label: String? = null,
    val displayName: String,
    val answeredMs: Long,
    val snoozedUntilMs: Long? = null,
)

object MatchSuggestionStatus {
    const val ACCEPTED = "accepted"
    const val DECLINED = "declined"
    const val SNOOZED = "snoozed"
}

const val MATCH_SUGGESTION_SNOOZE_MS = 14L * 24L * 60L * 60L * 1000L

/**
 * The user's answer for a suggested group (e.g. a pass-through): [key] is the
 * kind plus the parent and sorted child transaction ids. Declined groups are
 * never suggested again; snoozed groups stay hidden for 14 days.
 */
@Entity(tableName = "match_suggestions")
data class MatchSuggestionEntity(
    @PrimaryKey val key: String,
    val kind: String,
    val parentTxnId: Long,
    val childIdsCsv: String,
    val status: String,
    val decidedMs: Long,
)

data class KnownAccountPan(
    val entry: String,
    val pan: String?,
)

/** Projection used to backfill [bodyHash] for rows written before Room v15. */
data class BodyHashRow(
    val id: Long,
    val body: String,
)

/**
 * Rescan backfill for an SMS whose fingerprint already exists. The rule's date
 * only fills an unlocked row; a date the user picked or edited survives.
 *
 * Kept as a constant so the migration/backfill test can run this exact statement.
 */
internal const val BACKFILL_V2_METADATA_SQL =
    "UPDATE transactions SET " +
        "smsTimeMs = CASE WHEN smsTimeMs = 0 THEN :smsTimeMs ELSE smsTimeMs END, " +
        "dateMs = CASE WHEN dateLockedByUser = 1 THEN dateMs ELSE COALESCE(:dateMs, dateMs) END, " +
        "smsType = CASE WHEN smsTimeMs = 0 THEN :smsType ELSE smsType END, " +
        "pos = CASE WHEN pos IS NULL OR lower(pos) IN " +
        "('debit card','bank','transfer','upi','spent','payment','card') " +
        "THEN COALESCE(:pos, pos) ELSE pos END, " +
        "transactionType = COALESCE(transactionType, :transactionType), " +
        "transactionCategory = COALESCE(transactionCategory, :transactionCategory), " +
        "category = CASE WHEN categoryLockedByUser = 0 THEN :category ELSE category END, " +
        "pan = COALESCE(pan, :pan), accountBalancePaise = COALESCE(accountBalancePaise, :accountBalancePaise), " +
        "networkReferenceId = COALESCE(networkReferenceId, :networkReferenceId) " +
        "WHERE smsFingerprint = :fingerprint AND patternUid != 'manual'"

/** A user-edited manual entry carries a date the user owns from then on. */
internal const val UPDATE_MANUAL_TRANSACTION_SQL =
    "UPDATE transactions SET amountPaise = :amountPaise, dateMs = :dateMs, pos = :pos, " +
        "entry = :entry, transactionType = :transactionType, isIncome = :isIncome, " +
        "category = :category, categoryLockedByUser = :categoryLockedByUser, pan = :pan, " +
        "dateLockedByUser = 1 " +
        "WHERE id = :id AND patternUid = 'manual'"

internal const val CLEAR_SETTLEMENT_LINKS_SQL =
    "UPDATE transactions SET linkedTxnId = NULL, linkKind = NULL " +
        "WHERE linkKind = 'settlement' AND linkLockedByUser = 0"

internal const val LINK_PASS_THROUGH_CHILDREN_SQL =
    "UPDATE transactions SET linkedTxnId = :parentId, linkKind = 'pass_through', linkLockedByUser = 1 " +
        "WHERE id IN (:ids) AND linkLockedByUser = 0 AND linkedTxnId IS NULL AND linkKind IS NULL"

internal const val SET_SALARY_INCOME_CREDITS_SQL =
    "UPDATE transactions SET isIncome = 1, " +
        "category = CASE WHEN categoryLockedByUser = 0 THEN 'Salary' ELSE category END " +
        "WHERE id IN (:ids)"

internal const val SET_REGULAR_INCOME_CREDITS_SQL =
    "UPDATE transactions SET isIncome = 1, " +
        "category = CASE WHEN categoryLockedByUser = 0 " +
        "AND (category IS NULL OR TRIM(category) = '' OR category IN ('Credits', 'Uncategorized', 'Salary')) " +
        "THEN 'Income' ELSE category END " +
        "WHERE id IN (:ids)"

internal const val CLEAR_REGULAR_INCOME_CREDITS_SQL =
    "UPDATE transactions SET isIncome = 0, " +
        "category = CASE WHEN categoryLockedByUser = 0 " +
        "AND (category IS NULL OR TRIM(category) = '' OR category IN ('Income', 'Salary')) " +
        "THEN 'Credits' ELSE category END " +
        "WHERE id IN (:ids)"

internal const val CLEAR_INCOME_LEARNING_SQL =
    "UPDATE merchant_behaviors SET incomeDefault = NULL, " +
        "category = CASE WHEN category IN ('Income', 'Salary') THEN NULL ELSE category END " +
        "WHERE merchantKey = :merchantKey"

@Dao
interface TrackDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTransaction(tx: TransactionEntity): Long

    @Query(BACKFILL_V2_METADATA_SQL)
    suspend fun backfillV2Metadata(
        fingerprint: String,
        smsTimeMs: Long,
        dateMs: Long?,
        smsType: String,
        pos: String?,
        transactionType: String?,
        transactionCategory: String?,
        category: String?,
        pan: String?,
        accountBalancePaise: Paise?,
        networkReferenceId: String?,
    )

    @Query("SELECT * FROM transactions WHERE smsFingerprint = :fingerprint LIMIT 1")
    suspend fun transactionByFingerprint(fingerprint: String): TransactionEntity?

    /**
     * A rule now understands an SMS that the user had logged manually. Keep the
     * user's amount/date/note and learned flags, but adopt the rule's type,
     * balance, PAN, entry and pattern identity.
     */
    @Query(
        "UPDATE transactions SET transactionType = :transactionType, " +
            "transactionCategory = COALESCE(transactionCategory, :transactionCategory), " +
            "smsType = :smsType, pos = COALESCE(:pos, pos), pan = COALESCE(pan, :pan), " +
            "accountBalancePaise = COALESCE(accountBalancePaise, :accountBalancePaise), " +
            "networkReferenceId = COALESCE(networkReferenceId, :networkReferenceId), " +
            "entry = :entry, patternUid = :patternUid, " +
            "category = CASE WHEN categoryLockedByUser = 0 THEN COALESCE(:category, category) ELSE category END " +
            "WHERE smsFingerprint = :fingerprint AND patternUid = 'manual'",
    )
    suspend fun upgradeManualFromRule(
        fingerprint: String,
        smsType: String,
        transactionType: String?,
        transactionCategory: String?,
        pos: String?,
        pan: String?,
        accountBalancePaise: Paise?,
        networkReferenceId: String?,
        entry: String,
        patternUid: String,
        category: String?,
    )

    @Query("UPDATE transactions SET entry = :entry WHERE id = :id AND patternUid = 'manual'")
    suspend fun updateManualEntry(id: Long, entry: String)

    @Query(UPDATE_MANUAL_TRANSACTION_SQL)
    suspend fun updateManualTransaction(
        id: Long,
        amountPaise: Paise,
        dateMs: Long,
        pos: String?,
        entry: String,
        transactionType: String,
        isIncome: Boolean,
        category: String?,
        categoryLockedByUser: Boolean,
        pan: String?,
    )

    @Query("DELETE FROM transactions WHERE id = :id AND patternUid = 'manual'")
    suspend fun deleteManualTransaction(id: Long)

    @Query("UPDATE transactions SET note = :note WHERE id = :id")
    suspend fun updateTransactionNote(id: Long, note: String?)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNeedsReview(item: NeedsReviewEntity): Long

    @Query("SELECT * FROM transactions ORDER BY dateMs DESC, smsTimeMs DESC")
    fun transactions(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY dateMs ASC, smsTimeMs ASC")
    suspend fun allTransactionsOnce(): List<TransactionEntity>

    @Query("SELECT COUNT(*) FROM transactions WHERE smsTimeMs = 0 AND patternUid != 'manual'")
    suspend fun countLegacyRows(): Int

    @Query("SELECT * FROM needs_review WHERE dismissed = 0 ORDER BY smsTimeMs DESC")
    fun needsReview(): Flow<List<NeedsReviewEntity>>

    @Query("SELECT * FROM needs_review WHERE dismissed = 0 ORDER BY smsTimeMs DESC")
    suspend fun pendingReviewOnce(): List<NeedsReviewEntity>

    @Query("SELECT COALESCE(MAX(id), 0) FROM needs_review")
    suspend fun maxReviewId(): Long

    @Query("SELECT COUNT(*) FROM needs_review WHERE dismissed = 0 AND id > :baselineId")
    suspend fun pendingReviewCountSince(baselineId: Long): Int

    @Query("SELECT * FROM needs_review ORDER BY smsTimeMs DESC")
    fun allReview(): Flow<List<NeedsReviewEntity>>

    @Query("SELECT * FROM needs_review ORDER BY smsTimeMs ASC, id ASC")
    suspend fun allReviewOnce(): List<NeedsReviewEntity>

    @Query("SELECT * FROM needs_review WHERE bodyHash = :bodyHash")
    suspend fun reviewByBodyHash(bodyHash: String): List<NeedsReviewEntity>

    @Query("SELECT * FROM transactions WHERE bodyHash = :bodyHash")
    suspend fun transactionsByBodyHash(bodyHash: String): List<TransactionEntity>

    @Query(
        "SELECT * FROM transactions WHERE amountPaise = :amountPaise " +
            "AND (smsTimeMs BETWEEN :fromMs AND :toMs OR dateMs BETWEEN :fromMs AND :toMs)",
    )
    suspend fun transactionsByAmountAndTime(
        amountPaise: Paise,
        fromMs: Long,
        toMs: Long,
    ): List<TransactionEntity>

    @Query("SELECT id, body FROM needs_review WHERE bodyHash IS NULL")
    suspend fun reviewRowsMissingBodyHash(): List<BodyHashRow>

    @Query("SELECT id, body FROM transactions WHERE bodyHash IS NULL")
    suspend fun transactionRowsMissingBodyHash(): List<BodyHashRow>

    @Query("UPDATE needs_review SET bodyHash = :bodyHash WHERE id = :id AND bodyHash IS NULL")
    suspend fun backfillReviewBodyHash(id: Long, bodyHash: String)

    @Query("UPDATE transactions SET bodyHash = :bodyHash WHERE id = :id AND bodyHash IS NULL")
    suspend fun backfillTransactionBodyHash(id: Long, bodyHash: String)

    @Query(
        "UPDATE transactions SET category = :category, categoryLockedByUser = :categoryLockedByUser, " +
            "note = :note, isIncome = :isIncome, excludeFromExpense = :excludeFromExpense, " +
            "dateMs = :dateMs, dateLockedByUser = :dateLockedByUser, donated = :donated, " +
            "linkedTxnId = :linkedTxnId, linkKind = :linkKind, linkLockedByUser = :linkLockedByUser, " +
            "scope = :scope " +
            "WHERE id = :id AND patternUid != 'manual'",
    )
    suspend fun updateTransactionSurvivor(
        id: Long,
        category: String?,
        categoryLockedByUser: Boolean,
        note: String?,
        isIncome: Boolean,
        excludeFromExpense: Boolean,
        dateMs: Long,
        dateLockedByUser: Boolean,
        donated: Boolean,
        linkedTxnId: Long?,
        linkKind: String?,
        linkLockedByUser: Boolean,
        scope: String?,
    )

    @Query(
        "UPDATE transactions SET " +
            "linkedTxnId = CASE WHEN id = :newId THEN NULL ELSE :newId END, " +
            "linkKind = CASE WHEN id = :newId THEN NULL ELSE linkKind END, " +
            "linkLockedByUser = CASE WHEN id = :newId THEN 0 ELSE linkLockedByUser END " +
            "WHERE linkedTxnId = :oldId",
    )
    suspend fun remapLinksPointingTo(oldId: Long, newId: Long)

    @Query("UPDATE transactions SET linkedTxnId = NULL, linkKind = NULL, linkLockedByUser = 0 WHERE linkedTxnId = id")
    suspend fun clearSelfLinks()

    @Query(
        "UPDATE OR REPLACE bill_alert_paid SET sourceId = :newId " +
            "WHERE sourceType = 'transaction' AND sourceId = :oldId",
    )
    suspend fun remapBillAlertPaid(oldId: Long, newId: Long)

    @Query("DELETE FROM transactions WHERE id = :id AND patternUid != 'manual'")
    suspend fun deleteDuplicateTransaction(id: Long)

    @Query("UPDATE needs_review SET dismissed = 1, dismissedReason = :reason WHERE id = :reviewId")
    suspend fun dismissReview(reviewId: Long, reason: String)

    @Query("UPDATE needs_review SET dismissed = 1, dismissedReason = :reason WHERE id IN (:reviewIds)")
    suspend fun dismissReviewBatch(reviewIds: List<Long>, reason: String)

    @Query("UPDATE needs_review SET dismissed = 1, dismissedReason = :reason WHERE sender = :sender")
    suspend fun dismissReviewBySender(sender: String, reason: String)

    @Query("UPDATE needs_review SET dismissed = 1, dismissedReason = 'parsed' WHERE smsFingerprint = :fingerprint")
    suspend fun markReviewParsed(fingerprint: String)

    @Query("UPDATE needs_review SET dismissed = 1, dismissedReason = 'parsed' WHERE smsFingerprint IN (:fingerprints)")
    suspend fun markReviewParsedBatch(fingerprints: List<String>)

    @Query("UPDATE needs_review SET dismissed = 0, dismissedReason = NULL WHERE id = :reviewId")
    suspend fun restoreReview(reviewId: Long)

    @Query("UPDATE needs_review SET donated = 1 WHERE id = :reviewId")
    suspend fun markReviewDonated(reviewId: Long)

    @Query("UPDATE transactions SET donated = 1 WHERE id = :txId")
    suspend fun markTransactionDonated(txId: Long)

    @Transaction
    suspend fun resolveReviewToTransaction(reviewId: Long, tx: TransactionEntity) {
        insertTransaction(tx.copy(dateLockedByUser = true))
        dismissReview(reviewId, "resolved")
    }

    @Query("UPDATE transactions SET linkedTxnId = :targetId, linkKind = :kind WHERE id = :sourceId AND linkLockedByUser = 0")
    suspend fun setLink(sourceId: Long, targetId: Long, kind: String)

    @Transaction
    suspend fun applyLinks(proposals: List<LinkProposal>) {
        for (p in proposals) {
            setLink(sourceId = p.sourceId, targetId = p.targetId, kind = p.kind)
            if (p.kind == LinkKinds.SELF_TRANSFER) {
                setLink(sourceId = p.targetId, targetId = p.sourceId, kind = p.kind)
            }
        }
    }

    @Query("UPDATE transactions SET linkedTxnId = NULL, linkKind = NULL, linkLockedByUser = 1 WHERE id IN (:ids)")
    suspend fun unlinkAndLock(ids: List<Long>)

    @Query(
        "UPDATE transactions SET isIncome = :isIncome, " +
            "category = CASE " +
            "WHEN :isIncome = 1 AND (category = 'Credits' OR category IS NULL) THEN 'Income' " +
            "WHEN :isIncome = 0 AND category = 'Income' THEN 'Credits' " +
            "ELSE category END, " +
            "categoryLockedByUser = CASE " +
            "WHEN (:isIncome = 1 AND (category = 'Credits' OR category IS NULL)) " +
            "OR (:isIncome = 0 AND category = 'Income') THEN 1 " +
            "ELSE categoryLockedByUser END " +
            "WHERE id IN (:ids)",
    )
    suspend fun setIncomeFlagBatch(ids: List<Long>, isIncome: Boolean)

    @Query("UPDATE transactions SET excludeFromExpense = :excluded WHERE id IN (:ids)")
    suspend fun setExcludeFromExpenseBatch(ids: List<Long>, excluded: Boolean)

    @Query("UPDATE transactions SET category = :category, categoryLockedByUser = 1 WHERE id IN (:ids)")
    suspend fun setCategoryBatch(ids: List<Long>, category: String?)

    @Query("UPDATE transactions SET category = :category WHERE id IN (:ids) AND categoryLockedByUser = 0")
    suspend fun setCategoryAuto(ids: List<Long>, category: String?)

    @Query(
        "UPDATE transactions SET pos = :pos " +
            "WHERE id IN (:ids) AND (pos IS NULL OR TRIM(pos) = '')",
    )
    suspend fun setPosBatch(ids: List<Long>, pos: String)

    @Query(
        "UPDATE transactions SET transactionType = 'card_bill_payment', isIncome = 0, pos = :pos, " +
            "category = CASE WHEN categoryLockedByUser = 0 THEN :category ELSE category END " +
            "WHERE id IN (:ids)",
    )
    suspend fun markNotificationCardRepaymentBatch(ids: List<Long>, pos: String, category: String)

    @Query("DELETE FROM merchant_behaviors WHERE merchantKey = :merchantKey")
    suspend fun deleteMerchantBehavior(merchantKey: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMerchantBehavior(row: MerchantBehaviorEntity)

    @Query("SELECT * FROM merchant_behaviors WHERE merchantKey = :merchantKey")
    suspend fun merchantBehavior(merchantKey: String): MerchantBehaviorEntity?

    @Query("SELECT * FROM merchant_behaviors")
    suspend fun allMerchantBehaviors(): List<MerchantBehaviorEntity>

    @Query("SELECT * FROM merchant_behaviors")
    fun merchantBehaviors(): Flow<List<MerchantBehaviorEntity>>

    @Query("SELECT merchantKey FROM merchant_behaviors WHERE category = 'Self Transfer'")
    suspend fun selfTransferNames(): List<String>

    @Query("UPDATE transactions SET linkedTxnId = NULL, linkKind = NULL WHERE linkKind = 'self_transfer' AND linkLockedByUser = 0")
    suspend fun clearSelfTransferLinks()

    @Query(
        "UPDATE transactions SET linkedTxnId = NULL, linkKind = NULL " +
            "WHERE smsType = 'statement' AND linkLockedByUser = 0 AND linkKind IN ('duplicate_notice', 'bill_settled')",
    )
    suspend fun clearStatementLinks()

    @Query(CLEAR_SETTLEMENT_LINKS_SQL)
    suspend fun clearSettlementLinks()

    @Query(
        "SELECT DISTINCT pos FROM transactions WHERE categoryLockedByUser = 1 " +
            "AND category = 'Self Transfer' AND pos IS NOT NULL",
    )
    suspend fun userLockedSelfTransferPos(): List<String>

    @Query(
        "DELETE FROM merchant_behaviors WHERE category = 'Self Transfer' AND merchantKey IN (:merchantKeys)",
    )
    suspend fun deleteSelfTransferBehaviors(merchantKeys: List<String>)

    @Query(
        "UPDATE transactions SET pos = 'Emergency fund' " +
            "WHERE patternUid = '921012' AND body LIKE '%Emergency fund%' AND pos != 'Emergency fund'",
    )
    suspend fun repairEmergencyFundLabels()

    // Only bank and card rows are the user's own accounts. Biller/operator rows carry a
    // subscriber number in `pan`, and listing them here would make any bank SMS that names
    // the operator look like a transfer to another own account.
    @Query(
        "SELECT DISTINCT entry, pan FROM transactions WHERE pan IS NOT NULL AND pan != '' " +
            "AND smsType = 'transaction' " +
            "AND transactionType IN ('upi', 'imps', 'debit_card', 'credit', 'upi_credit', 'credit_card')",
    )
    suspend fun knownAccountPans(): List<KnownAccountPan>

    @Transaction
    suspend fun learnMerchantBehavior(
        merchantKey: String,
        category: String? = null,
        incomeDefault: Boolean? = null,
        excludeExpenseDefault: Boolean? = null,
        clearCategory: Boolean = false,
    ) {
        val existing = merchantBehavior(merchantKey)
        insertMerchantBehavior(
            MerchantBehaviorEntity(
                merchantKey = merchantKey,
                category = if (clearCategory) null else category ?: existing?.category,
                incomeDefault = incomeDefault ?: existing?.incomeDefault,
                excludeExpenseDefault = excludeExpenseDefault ?: existing?.excludeExpenseDefault,
            ),
        )
    }

    @Query("SELECT * FROM recurring_reminders ORDER BY dismissed ASC, nextDueMs ASC")
    fun recurringReminders(): Flow<List<RecurringReminderEntity>>

    @Query("SELECT * FROM recurring_reminders ORDER BY dismissed ASC, nextDueMs ASC")
    suspend fun recurringRemindersOnce(): List<RecurringReminderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRecurringReminder(item: RecurringReminderEntity): Long

    @Query("UPDATE recurring_reminders SET enabled = :enabled WHERE id = :id")
    suspend fun setRecurringReminderEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE recurring_reminders SET nextDueMs = :nextDueMs, lastNotifiedDueMs = :lastNotifiedDueMs WHERE id = :id")
    suspend fun updateRecurringReminderSchedule(id: Long, nextDueMs: Long, lastNotifiedDueMs: Long)

    @Query("DELETE FROM recurring_reminders WHERE id = :id")
    suspend fun deleteRecurringReminder(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBillAlertPaid(item: BillAlertPaidEntity): Long

    @Query("SELECT * FROM bill_alert_paid")
    fun billAlertPaid(): Flow<List<BillAlertPaidEntity>>

    @Query("SELECT * FROM bill_alert_paid")
    suspend fun billAlertPaidOnce(): List<BillAlertPaidEntity>

    @Query("DELETE FROM bill_alert_paid WHERE sourceType = :sourceType AND sourceId = :sourceId")
    suspend fun clearBillAlertPaid(sourceType: String, sourceId: Long)

    @Query("SELECT * FROM account_profiles")
    fun accountProfiles(): Flow<List<AccountProfileEntity>>

    @Query("SELECT * FROM account_profiles")
    suspend fun accountProfilesOnce(): List<AccountProfileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAccountProfile(profile: AccountProfileEntity)

    @Query("SELECT * FROM income_sources ORDER BY answeredMs DESC, payerKey ASC")
    fun incomeSources(): Flow<List<IncomeSourceEntity>>

    @Query("SELECT * FROM income_sources")
    suspend fun incomeSourcesOnce(): List<IncomeSourceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIncomeSource(row: IncomeSourceEntity)

    @Query("DELETE FROM income_sources WHERE payerKey = :payerKey")
    suspend fun deleteIncomeSource(payerKey: String)

    @Query(CLEAR_INCOME_LEARNING_SQL)
    suspend fun clearIncomeLearning(merchantKey: String)

    @Query(SET_SALARY_INCOME_CREDITS_SQL)
    suspend fun setSalaryIncomeCredits(ids: List<Long>)

    @Query(SET_REGULAR_INCOME_CREDITS_SQL)
    suspend fun setRegularIncomeCredits(ids: List<Long>)

    @Query(CLEAR_REGULAR_INCOME_CREDITS_SQL)
    suspend fun clearRegularIncomeCredits(ids: List<Long>)

    @Query("SELECT * FROM match_suggestions")
    fun matchSuggestions(): Flow<List<MatchSuggestionEntity>>

    @Query("SELECT * FROM match_suggestions")
    suspend fun matchSuggestionsOnce(): List<MatchSuggestionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMatchSuggestion(row: MatchSuggestionEntity)

    @Query("DELETE FROM match_suggestions WHERE `key` = :key")
    suspend fun deleteMatchSuggestion(key: String)

    @Query(LINK_PASS_THROUGH_CHILDREN_SQL)
    suspend fun linkPassThroughChildren(ids: List<Long>, parentId: Long)
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE transactions ADD COLUMN smsTimeMs INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE transactions ADD COLUMN smsType TEXT NOT NULL DEFAULT 'transaction'")
        db.execSQL("ALTER TABLE transactions ADD COLUMN pan TEXT")
        db.execSQL("ALTER TABLE transactions ADD COLUMN accountBalancePaise INTEGER")
        db.execSQL("ALTER TABLE transactions ADD COLUMN networkReferenceId TEXT")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE needs_review ADD COLUMN dismissed INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE transactions ADD COLUMN linkedTxnId INTEGER")
        db.execSQL("ALTER TABLE transactions ADD COLUMN linkKind TEXT")
        db.execSQL("ALTER TABLE transactions ADD COLUMN linkLockedByUser INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE transactions ADD COLUMN isIncome INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE transactions ADD COLUMN excludeFromExpense INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE transactions ADD COLUMN category TEXT")
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS merchant_behaviors (" +
                "merchantKey TEXT NOT NULL PRIMARY KEY, " +
                "category TEXT, " +
                "incomeDefault INTEGER, " +
                "excludeExpenseDefault INTEGER)",
        )
    }
}

val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE needs_review ADD COLUMN dismissedReason TEXT")
        db.execSQL(
            "UPDATE needs_review SET dismissedReason = CASE WHEN dismissed = 1 THEN 'legacy' ELSE NULL END",
        )
    }
}

val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE transactions ADD COLUMN donated INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE needs_review ADD COLUMN donated INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE transactions ADD COLUMN categoryLockedByUser INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE transactions SET category = 'Transport' WHERE category = 'Transport & Fuel'")
        db.execSQL(
            "UPDATE transactions SET category = CASE WHEN isIncome = 1 THEN 'Income' ELSE 'Credits' END " +
                "WHERE category = 'Income'",
        )
        db.execSQL("UPDATE transactions SET category = NULL WHERE category = 'Uncategorized'")
        db.execSQL(
            "UPDATE transactions SET categoryLockedByUser = 1 " +
                "WHERE patternUid = 'manual' AND category IS NOT NULL",
        )
        db.execSQL("UPDATE transactions SET categoryLockedByUser = 1 WHERE isIncome = 1")
    }
}

val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS recurring_reminders (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "merchantKey TEXT NOT NULL, " +
                "title TEXT NOT NULL, " +
                "amountPaise INTEGER NOT NULL, " +
                "cadence TEXT NOT NULL, " +
                "nextDueMs INTEGER NOT NULL, " +
                "remindDaysBefore INTEGER NOT NULL, " +
                "enabled INTEGER NOT NULL, " +
                "dismissed INTEGER NOT NULL, " +
                "source TEXT NOT NULL, " +
                "category TEXT, " +
                "lastNotifiedDueMs INTEGER NOT NULL)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS index_recurring_reminders_merchantKey " +
                "ON recurring_reminders (merchantKey)",
        )
    }
}

val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE transactions ADD COLUMN note TEXT")
    }
}

val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS bill_alert_paid (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "sourceType TEXT NOT NULL, " +
                "sourceId INTEGER NOT NULL, " +
                "paidAtMs INTEGER NOT NULL, " +
                "linkedTxnId INTEGER, " +
                "evidenceText TEXT)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS index_bill_alert_paid_sourceType_sourceId " +
                "ON bill_alert_paid (sourceType, sourceId)",
        )
    }
}

val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE transactions ADD COLUMN dateLockedByUser INTEGER NOT NULL DEFAULT 0")
        // Rows the user logged or resolved already carry a date they chose.
        db.execSQL("UPDATE transactions SET dateLockedByUser = 1 WHERE patternUid = 'manual'")
    }
}

val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE transactions ADD COLUMN bodyHash TEXT")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_bodyHash ON transactions (bodyHash)")
        db.execSQL("ALTER TABLE needs_review ADD COLUMN bodyHash TEXT")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_needs_review_bodyHash ON needs_review (bodyHash)")
    }
}

val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS account_profiles (" +
                "entry TEXT NOT NULL, pan TEXT NOT NULL, role TEXT NOT NULL, answeredMs INTEGER NOT NULL, " +
                "PRIMARY KEY(entry, pan))",
        )
    }
}

val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE transactions ADD COLUMN scope TEXT")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS payee_scope_rules (" +
                "payeeKey TEXT NOT NULL, scope TEXT NOT NULL, createdMs INTEGER NOT NULL, " +
                "PRIMARY KEY(payeeKey))",
        )
    }
}

val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS income_sources (" +
                "payerKey TEXT NOT NULL, label TEXT, displayName TEXT NOT NULL, " +
                "answeredMs INTEGER NOT NULL, snoozedUntilMs INTEGER, " +
                "PRIMARY KEY(payerKey))",
        )
    }
}

val MIGRATION_18_19 = object : Migration(18, 19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS match_suggestions (" +
                "`key` TEXT NOT NULL, kind TEXT NOT NULL, parentTxnId INTEGER NOT NULL, " +
                "childIdsCsv TEXT NOT NULL, status TEXT NOT NULL, decidedMs INTEGER NOT NULL, " +
                "PRIMARY KEY(`key`))",
        )
    }
}

val MIGRATION_19_20 = object : Migration(19, 20) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS split_groups (" +
                "id TEXT NOT NULL, name TEXT NOT NULL, createdAtMs INTEGER NOT NULL, " +
                "updatedAtMs INTEGER NOT NULL, deleted INTEGER NOT NULL, PRIMARY KEY(id))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS split_members (" +
                "id TEXT NOT NULL, groupId TEXT NOT NULL, name TEXT NOT NULL, " +
                "isMe INTEGER NOT NULL, removed INTEGER NOT NULL, " +
                "updatedAtMs INTEGER NOT NULL, deleted INTEGER NOT NULL, PRIMARY KEY(id))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_split_members_groupId ON split_members (groupId)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS split_expenses (" +
                "id TEXT NOT NULL, groupId TEXT NOT NULL, title TEXT NOT NULL, amountPaise INTEGER NOT NULL, " +
                "dateMs INTEGER NOT NULL, method TEXT NOT NULL, transactionId INTEGER, " +
                "updatedAtMs INTEGER NOT NULL, deleted INTEGER NOT NULL, PRIMARY KEY(id))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_split_expenses_groupId ON split_expenses (groupId)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS split_expense_parts (" +
                "expenseId TEXT NOT NULL, memberId TEXT NOT NULL, value INTEGER NOT NULL, " +
                "updatedAtMs INTEGER NOT NULL, deleted INTEGER NOT NULL, PRIMARY KEY(expenseId, memberId))",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_split_expense_parts_expenseId ON split_expense_parts (expenseId)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS split_expense_payers (" +
                "expenseId TEXT NOT NULL, memberId TEXT NOT NULL, amountPaise INTEGER NOT NULL, " +
                "updatedAtMs INTEGER NOT NULL, deleted INTEGER NOT NULL, PRIMARY KEY(expenseId, memberId))",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_split_expense_payers_expenseId ON split_expense_payers (expenseId)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS split_payments (" +
                "id TEXT NOT NULL, groupId TEXT NOT NULL, fromId TEXT NOT NULL, toId TEXT NOT NULL, " +
                "amountPaise INTEGER NOT NULL, dateMs INTEGER NOT NULL, transactionId INTEGER, " +
                "updatedAtMs INTEGER NOT NULL, deleted INTEGER NOT NULL, PRIMARY KEY(id))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_split_payments_groupId ON split_payments (groupId)")
    }
}

val MIGRATION_20_21 = object : Migration(20, 21) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE split_groups ADD COLUMN pending INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE split_members ADD COLUMN userId TEXT")
        db.execSQL("ALTER TABLE split_members ADD COLUMN pending INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE split_expenses ADD COLUMN pending INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE split_payments ADD COLUMN pending INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS split_sync_state (" +
                "groupId TEXT NOT NULL, shared INTEGER NOT NULL, cursor INTEGER NOT NULL, " +
                "PRIMARY KEY(groupId))",
        )
    }
}

val MIGRATION_21_22 = object : Migration(21, 22) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE split_sync_state ADD COLUMN activityCursor INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS split_activity (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, groupId TEXT NOT NULL, serverSeq INTEGER, " +
                "atMs INTEGER NOT NULL, actorMemberId TEXT, action TEXT NOT NULL, kind TEXT NOT NULL, " +
                "recordId TEXT NOT NULL, text TEXT, previousText TEXT, amountPaise INTEGER, " +
                "previousAmountPaise INTEGER, memberIds TEXT NOT NULL, fromId TEXT, toId TEXT, " +
                "changed TEXT NOT NULL, kept INTEGER NOT NULL)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_split_activity_groupId ON split_activity (groupId)")
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS index_split_activity_groupId_serverSeq " +
                "ON split_activity (groupId, serverSeq)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_split_activity_atMs ON split_activity (atMs)")
        db.execSQL(
            "INSERT INTO split_activity (" +
                "groupId, serverSeq, atMs, actorMemberId, action, kind, recordId, text, previousText, " +
                "amountPaise, previousAmountPaise, memberIds, fromId, toId, changed, kept) " +
                "SELECT e.groupId, NULL, e.updatedAtMs, " +
                "CASE WHEN EXISTS (SELECT 1 FROM split_sync_state s WHERE s.groupId = e.groupId AND s.shared = 1) " +
                "THEN NULL ELSE (SELECT m.id FROM split_members m WHERE m.groupId = e.groupId " +
                "AND m.isMe = 1 AND m.deleted = 0 ORDER BY m.removed ASC, m.id ASC LIMIT 1) END, " +
                "'added', 'expense', e.id, e.title, NULL, e.amountPaise, NULL, " +
                "COALESCE((SELECT GROUP_CONCAT(memberId, ',') FROM (" +
                "SELECT memberId FROM split_expense_payers p WHERE p.expenseId = e.id AND p.deleted = 0 " +
                "UNION SELECT memberId FROM split_expense_parts pt WHERE pt.expenseId = e.id AND pt.deleted = 0 " +
                "ORDER BY memberId)), ''), " +
                "NULL, NULL, '', 1 " +
                "FROM split_expenses e WHERE e.deleted = 0",
        )
        db.execSQL(
            "INSERT INTO split_activity (" +
                "groupId, serverSeq, atMs, actorMemberId, action, kind, recordId, text, previousText, " +
                "amountPaise, previousAmountPaise, memberIds, fromId, toId, changed, kept) " +
                "SELECT p.groupId, NULL, p.updatedAtMs, " +
                "CASE WHEN EXISTS (SELECT 1 FROM split_sync_state s WHERE s.groupId = p.groupId AND s.shared = 1) " +
                "THEN NULL ELSE (SELECT m.id FROM split_members m WHERE m.groupId = p.groupId " +
                "AND m.isMe = 1 AND m.deleted = 0 ORDER BY m.removed ASC, m.id ASC LIMIT 1) END, " +
                "'added', 'payment', p.id, NULL, NULL, p.amountPaise, NULL, '', p.fromId, p.toId, '', 1 " +
                "FROM split_payments p WHERE p.deleted = 0",
        )
    }
}

@Database(
    entities = [
        TransactionEntity::class,
        NeedsReviewEntity::class,
        MerchantBehaviorEntity::class,
        RecurringReminderEntity::class,
        BillAlertPaidEntity::class,
        AccountProfileEntity::class,
        PayeeScopeRuleEntity::class,
        IncomeSourceEntity::class,
        MatchSuggestionEntity::class,
        SplitGroupEntity::class,
        SplitMemberEntity::class,
        SplitExpenseEntity::class,
        SplitExpensePartEntity::class,
        SplitExpensePayerEntity::class,
        SplitPaymentEntity::class,
        SplitSyncStateEntity::class,
        SplitActivityEntity::class,
    ],
    version = 22,
    exportSchema = true,
)
abstract class TrackDatabase : RoomDatabase() {
    abstract fun dao(): TrackDao
    abstract fun splitDao(): SplitDao
}
