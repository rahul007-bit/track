package app.track.app.ui.split

import androidx.compose.runtime.saveable.Saver
import app.track.app.SplitExpenseDraft
import app.track.app.SplitExpenseRecord
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitMemberEntity
import app.track.app.ui.formatPaiseForInput
import app.track.core.parser.Paise
import app.track.core.split.SplitLoan
import app.track.core.split.SplitMethod

internal enum class SplitLoanKind(val label: String) {
    LENT("Lent"),
    BORROWED("Borrowed"),
}

internal data class LoanDraft(
    val dateMs: Long,
    val groupId: String? = null,
    val personId: String? = null,
    val kind: SplitLoanKind = SplitLoanKind.LENT,
    val amountText: String = "",
    val note: String = "",
    val transactionId: Long? = null,
    val expenseId: String? = null,
    /** Existing loan between two other members: keep both roles as stored. */
    val fixedLenderId: String? = null,
    val fixedBorrowerId: String? = null,
) {
    val amountPaise: Paise get() = parseRupeeInput(amountText)
    val hasFixedPair: Boolean get() = fixedLenderId != null && fixedBorrowerId != null
}

internal fun loanDraftOf(record: SplitExpenseRecord, snapshot: SplitGroupSnapshot): LoanDraft? {
    val loan = record.loanOrNull() ?: return null
    val meId = splitMeMember(snapshot)?.id
    val expense = record.expense
    val base = LoanDraft(
        dateMs = expense.dateMs,
        groupId = snapshot.group.id,
        amountText = formatPaiseForInput(expense.amountPaise),
        note = record.loanNote().orEmpty(),
        transactionId = expense.transactionId,
        expenseId = expense.id,
    )
    return when {
        meId != null && loan.isLender(meId) && !loan.isBorrower(meId) ->
            base.copy(kind = SplitLoanKind.LENT, personId = loan.borrowerId)
        meId != null && loan.isBorrower(meId) && !loan.isLender(meId) ->
            base.copy(kind = SplitLoanKind.BORROWED, personId = loan.lenderId)
        else -> base.copy(fixedLenderId = loan.lenderId, fixedBorrowerId = loan.borrowerId)
    }
}

internal fun LoanDraft.roles(members: List<SplitMemberEntity>): Pair<String, String>? {
    val fixedLender = fixedLenderId
    val fixedBorrower = fixedBorrowerId
    if (fixedLender != null && fixedBorrower != null) {
        return if (fixedLender == fixedBorrower) null else fixedLender to fixedBorrower
    }
    val meId = members.firstOrNull { it.isMe }?.id ?: return null
    val person = personId ?: return null
    if (person == meId) return null
    return when (kind) {
        SplitLoanKind.LENT -> meId to person
        SplitLoanKind.BORROWED -> person to meId
    }
}

internal fun LoanDraft.toStoreDraft(members: List<SplitMemberEntity>): SplitExpenseDraft? {
    val group = groupId ?: return null
    val amount = amountPaise
    if (amount <= 0L) return null
    val (lender, borrower) = roles(members) ?: return null
    val memberIds = members.mapTo(HashSet()) { it.id }
    if (lender !in memberIds || borrower !in memberIds) return null
    return SplitExpenseDraft(
        id = expenseId,
        groupId = group,
        title = splitLoanStoredTitle(note),
        amountPaise = amount,
        dateMs = dateMs,
        payers = mapOf(lender to amount),
        method = SplitMethod.EXACT,
        parts = mapOf(borrower to amount),
        transactionId = transactionId,
    )
}

internal fun LoanDraft.canSave(members: List<SplitMemberEntity>): Boolean = toStoreDraft(members) != null

internal fun LoanDraft.previewLoan(members: List<SplitMemberEntity>): SplitLoan? {
    val amount = amountPaise
    if (amount <= 0L) return null
    val (lender, borrower) = roles(members) ?: return null
    return SplitLoan(lenderId = lender, borrowerId = borrower, amountPaise = amount)
}

internal fun LoanDraft.previewSentence(members: List<SplitMemberEntity>): String? {
    val loan = previewLoan(members) ?: return null
    return splitLoanSentence(
        loan = loan,
        membersById = members.associateBy { it.id },
        meId = members.firstOrNull { it.isMe }?.id,
        note = null,
    )
}

internal fun LoanDraft.fixedPairSentence(members: List<SplitMemberEntity>): String? {
    val lender = fixedLenderId ?: return null
    val borrower = fixedBorrowerId ?: return null
    if (!hasFixedPair) return null
    val byId = members.associateBy { it.id }
    val meId = members.firstOrNull { it.isMe }?.id
    fun nameStart(id: String): String = when (id) {
        meId -> "You"
        else -> byId[id]?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Someone"
    }
    fun nameMid(id: String): String = when (id) {
        meId -> "you"
        else -> byId[id]?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Someone"
    }
    return "${nameStart(lender)} lent ${nameMid(borrower)}"
}

internal val LoanDraftSaver: Saver<LoanDraft, ArrayList<Any?>> = Saver(
    save = {
        arrayListOf(
            it.dateMs,
            it.groupId,
            it.personId,
            it.kind.name,
            it.amountText,
            it.note,
            it.transactionId,
            it.expenseId,
            it.fixedLenderId,
            it.fixedBorrowerId,
        )
    },
    restore = {
        LoanDraft(
            dateMs = it[0] as Long,
            groupId = it[1] as String?,
            personId = it[2] as String?,
            kind = SplitLoanKind.valueOf(it[3] as String),
            amountText = it[4] as String,
            note = it[5] as String,
            transactionId = it[6] as Long?,
            expenseId = it[7] as String?,
            fixedLenderId = it[8] as String?,
            fixedBorrowerId = it[9] as String?,
        )
    },
)
