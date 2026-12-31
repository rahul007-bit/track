package app.track.core.split

import app.track.core.parser.Paise

/** Money one member paid for one other member in full; [lenderId] is the payer and [borrowerId] the only share. */
data class SplitLoan(
    val lenderId: String,
    val borrowerId: String,
    val amountPaise: Paise,
) {
    fun isLender(memberId: String): Boolean = memberId == lenderId
    fun isBorrower(memberId: String): Boolean = memberId == borrowerId
    fun otherId(memberId: String): String? = when (memberId) {
        lenderId -> borrowerId
        borrowerId -> lenderId
        else -> null
    }
}

/**
 * A loan is an ordinary [SplitExpense] with [SplitMethod.EXACT], one payer and one positive part
 * for the full amount. Entries that happen to already have this shape read as loans too.
 */
fun loanOf(expense: SplitExpense): SplitLoan? {
    if (expense.method != SplitMethod.EXACT) return null
    if (expense.amountPaise <= 0L) return null
    val payer = expense.payers.entries.singleOrNull() ?: return null
    if (payer.value != expense.amountPaise) return null
    if (expense.parts.values.any { it < 0L }) return null
    val borrower = expense.parts.entries.singleOrNull { it.value > 0L } ?: return null
    if (borrower.value != expense.amountPaise) return null
    if (borrower.key == payer.key) return null
    return SplitLoan(
        lenderId = payer.key,
        borrowerId = borrower.key,
        amountPaise = expense.amountPaise,
    )
}
