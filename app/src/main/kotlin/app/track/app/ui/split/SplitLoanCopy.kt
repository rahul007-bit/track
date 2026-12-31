package app.track.app.ui.split

import app.track.app.SplitExpenseRecord
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitMemberEntity
import app.track.app.SplitPaymentEntity
import app.track.app.SplitTransactionLinkKind
import app.track.app.SplitTransactionLinks
import app.track.app.toSplitExpense
import app.track.core.split.SplitLoan
import app.track.core.split.loanOf

internal const val SPLIT_LOAN_DEFAULT_TITLE = "Lent money"

internal fun SplitExpenseRecord.loanOrNull(): SplitLoan? =
    expense.toSplitExpense(parts, payers)?.let(::loanOf)

internal fun SplitExpenseRecord.loanNote(): String? =
    expense.title.trim().takeIf { it.isNotEmpty() && it != SPLIT_LOAN_DEFAULT_TITLE }

internal fun splitLoanStoredTitle(note: String?): String =
    note?.trim()?.takeIf { it.isNotEmpty() } ?: SPLIT_LOAN_DEFAULT_TITLE

internal fun splitLoanSentence(
    loan: SplitLoan,
    membersById: Map<String, SplitMemberEntity>,
    meId: String?,
    note: String? = null,
): String {
    fun name(id: String): String = when (id) {
        meId -> "you"
        else -> membersById[id]?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Someone"
    }
    fun nameStart(id: String): String = when (id) {
        meId -> "You"
        else -> membersById[id]?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Someone"
    }
    val amount = splitAmountText(loan.amountPaise)
    val sentence = when {
        loan.isLender(meId.orEmpty()) -> "You lent ${name(loan.borrowerId)} $amount"
        loan.isBorrower(meId.orEmpty()) -> "You borrowed $amount from ${name(loan.lenderId)}"
        else -> "${nameStart(loan.lenderId)} lent ${name(loan.borrowerId)} $amount"
    }
    val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() && it != SPLIT_LOAN_DEFAULT_TITLE }
    return if (cleanNote != null) "$sentence · $cleanNote" else sentence
}

internal fun splitLoanSentence(
    loan: SplitLoan,
    snapshot: SplitGroupSnapshot,
    note: String? = null,
): String = splitLoanSentence(
    loan = loan,
    membersById = snapshot.members.associateBy { it.id },
    meId = splitMeMember(snapshot)?.id,
    note = note,
)

internal fun splitLoanSentenceFromNames(
    loan: SplitLoan,
    memberNames: Map<String, String>,
    meMemberId: String?,
    note: String? = null,
): String {
    val membersById = memberNames.mapValues { (id, name) ->
        SplitMemberEntity(
            id = id,
            groupId = "",
            name = name,
            isMe = id == meMemberId,
            removed = false,
            updatedAtMs = 0L,
            deleted = false,
        )
    }
    return splitLoanSentence(loan, membersById, meMemberId, note)
}

internal fun SplitGroupSnapshot.liveLoansByExpenseId(): Map<String, SplitLoan> =
    expenses.mapNotNull { record -> record.loanOrNull()?.let { record.expense.id to it } }.toMap()

internal const val SPLIT_DETAIL_UNLINKED_VALUE = "With friends"

internal data class SplitTransactionDetailCopy(
    val value: String,
    val excludedNote: String?,
)

internal fun splitTransactionDetailCopies(
    snapshots: List<SplitGroupSnapshot>,
    links: SplitTransactionLinks,
): Map<Long, SplitTransactionDetailCopy> {
    val result = HashMap<Long, SplitTransactionDetailCopy>(links.byTransactionId.size)
    for ((txId, link) in links.byTransactionId) {
        val snapshot = snapshots.firstOrNull { it.group.id == link.groupId } ?: continue
        val members = snapshot.members.associateBy { it.id }
        val meId = splitMeMember(snapshot)?.id
        fun name(id: String): String = when (id) {
            meId -> "you"
            else -> members[id]?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Someone"
        }
        fun nameStart(id: String): String = when (id) {
            meId -> "You"
            else -> members[id]?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Someone"
        }
        val copy = when (link.kind) {
            SplitTransactionLinkKind.SHARED_EXPENSE -> SplitTransactionDetailCopy(
                value = "Edit split",
                excludedNote = null,
            )
            SplitTransactionLinkKind.LOAN -> {
                val loan = link.loan ?: continue
                val value = when {
                    meId != null && loan.isBorrower(meId) -> "Borrowed from ${name(loan.lenderId)}"
                    meId != null && loan.isLender(meId) -> "Lent to ${name(loan.borrowerId)}"
                    else -> "${nameStart(loan.lenderId)} lent ${name(loan.borrowerId)}"
                }
                val note = when {
                    meId != null && loan.isLender(meId) ->
                        "Not counted in totals: you lent ${name(loan.borrowerId)} this money"
                    meId != null && loan.isBorrower(meId) ->
                        "Not counted in totals: you borrowed this from ${name(loan.lenderId)}"
                    else ->
                        "Not counted in totals: ${nameStart(loan.lenderId)} lent ${name(loan.borrowerId)} this money"
                }
                SplitTransactionDetailCopy(value = value, excludedNote = note)
            }
            SplitTransactionLinkKind.PAYMENT -> {
                val payment = link.payment ?: continue
                val value = when {
                    meId != null && payment.toId == meId && payment.fromId != meId ->
                        "${nameStart(payment.fromId)} paid you back"
                    meId != null && payment.fromId == meId && payment.toId != meId ->
                        "You paid ${name(payment.toId)} back"
                    else -> "${nameStart(payment.fromId)} paid ${name(payment.toId)} back"
                }
                val note = when {
                    meId != null && payment.fromId == meId ->
                        "Not counted in totals: repayment to ${name(payment.toId)}"
                    meId != null && payment.toId == meId ->
                        "Not counted in totals: repayment from ${name(payment.fromId)}"
                    else ->
                        "Not counted in totals: repayment between ${name(payment.fromId)} and ${name(payment.toId)}"
                }
                SplitTransactionDetailCopy(value = value, excludedNote = note)
            }
        }
        result[txId] = copy
    }
    return result
}

internal fun splitPaymentDetailSentence(
    payment: SplitPaymentEntity,
    snapshot: SplitGroupSnapshot,
): String {
    val members = snapshot.members.associateBy { it.id }
    val me = splitMeMember(snapshot)?.id
    val from = if (payment.fromId == me) "You" else splitMemberName(members, payment.fromId)
    val to = if (payment.toId == me) "you" else splitMemberName(members, payment.toId)
    return "$from paid $to ${splitAmountText(payment.amountPaise)}"
}
