package app.track.core.split

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LoanTest {

    private fun expense(
        amount: Long = 50_000L,
        payers: Map<String, Long> = mapOf("me" to 50_000L),
        parts: Map<String, Long> = mapOf("bala" to 50_000L),
        method: SplitMethod = SplitMethod.EXACT,
    ) = SplitExpense(
        id = "e1",
        title = "Lent money",
        amountPaise = amount,
        dateMs = 1_000L,
        payers = payers,
        method = method,
        parts = parts,
    )

    @Test
    fun `exact one payer and one positive full part is a loan`() {
        assertEquals(SplitLoan("me", "bala", 50_000L), loanOf(expense()))
        assertEquals(SplitLoan("bala", "me", 50_000L), loanOf(expense(payers = mapOf("bala" to 50_000L), parts = mapOf("me" to 50_000L))))
        assertEquals(SplitLoan("me", "bala", 50_000L), loanOf(expense(parts = mapOf("bala" to 50_000L, "amit" to 0L))))
    }

    @Test
    fun `shared, other methods and malformed shapes are not loans`() {
        assertNull(loanOf(expense(method = SplitMethod.EQUAL, parts = mapOf("bala" to 0L))))
        assertNull(loanOf(expense(method = SplitMethod.SHARES, parts = mapOf("bala" to 1L))))
        assertNull(loanOf(expense(payers = mapOf("me" to 25_000L, "amit" to 25_000L))))
        assertNull(loanOf(expense(parts = mapOf("bala" to 25_000L, "amit" to 25_000L))))
        assertNull(loanOf(expense(parts = mapOf("bala" to 40_000L))))
        assertNull(loanOf(expense(payers = mapOf("me" to 40_000L))))
        assertNull(loanOf(expense(parts = mapOf("me" to 50_000L))))
        assertNull(loanOf(expense(parts = mapOf("bala" to 50_000L, "amit" to -1L))))
        assertNull(loanOf(expense(amount = 0L, payers = emptyMap(), parts = emptyMap())))
    }

    @Test
    fun `loan plus shared expense and part repayment balance each member`() {
        val members = listOf(SplitMember("me", "You"), SplitMember("bala", "Bala"))
        val loan = SplitExpense("e1", "Lent money", 50_000L, 1_000L, mapOf("me" to 50_000L), SplitMethod.EXACT, mapOf("bala" to 50_000L))
        val shared = SplitExpense("e2", "Dinner", 40_000L, 2_000L, mapOf("bala" to 40_000L), SplitMethod.EQUAL, mapOf("me" to 0L, "bala" to 0L))
        val partPayment = SplitPayment("p1", "bala", "me", 10_000L, 3_000L)
        val net = netBalances(members, listOf(loan, shared), listOf(partPayment))
        assertEquals(mapOf("bala" to -20_000L, "me" to 20_000L), net.toSortedMap())
        assertEquals(SplitLoan("me", "bala", 50_000L), loanOf(loan))
        assertNull(loanOf(shared))
    }
}
