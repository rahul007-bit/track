package app.track.core.split

import app.track.core.parser.Paise
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplitEngineTest {

    private val members = listOf(
        SplitMember("m1", "Aarav"),
        SplitMember("m2", "Bhavna"),
        SplitMember("m3", "Chetan"),
        SplitMember("m4", "Divya"),
        SplitMember("m5", "Esha"),
        SplitMember("m6", "Farhan"),
    )

    private fun expense(
        amount: Long,
        parts: Map<String, Long>,
        payer: String = "m1",
        payers: Map<String, Paise> = mapOf(payer to amount),
        method: SplitMethod = SplitMethod.EQUAL,
        id: String = "e1",
        title: String = "Dinner",
        dateMs: Long = 1_766_000_000_000L,
    ) = SplitExpense(id, title, amount, dateMs, payers, method, parts)

    private fun equalParts(vararg ids: String): Map<String, Long> = ids.associateWith { 0L }

    private fun payment(
        from: String,
        to: String,
        amount: Long,
        id: String = "p1",
    ) = SplitPayment(id, from, to, amount, 1_766_000_100_000L)

    private fun Map<String, Paise>.ordered(): List<Pair<String, Paise>> = entries.map { it.key to it.value }

    private fun applyTransfers(net: Map<String, Paise>, transfers: List<Transfer>): Map<String, Paise> {
        val balances = net.toMutableMap()
        for (transfer in transfers) {
            balances[transfer.fromId] = balances.getValue(transfer.fromId) + transfer.amountPaise
            balances[transfer.toId] = balances.getValue(transfer.toId) - transfer.amountPaise
        }
        return balances
    }

    @Test
    fun equalSplitOf1200Among3() {
        val e = expense(120_000, equalParts("m1", "m2", "m3"))

        assertNull(validateExpense(e, members))
        assertEquals(
            listOf("m1" to 40_000L, "m2" to 40_000L, "m3" to 40_000L),
            sharesOf(e).ordered(),
        )
        val net = netBalances(members.take(3), listOf(e), emptyList())
        assertEquals(
            listOf("m1" to 80_000L, "m2" to -40_000L, "m3" to -40_000L),
            net.ordered(),
        )
    }

    @Test
    fun equalSplitOf100Among3GivesLeftoverPaiseToAscendingIds() {
        val parts = linkedMapOf("m3" to 0L, "m1" to 0L, "m2" to 0L)
        val e = expense(10_000, parts)

        assertEquals(
            listOf("m1" to 3_334L, "m2" to 3_333L, "m3" to 3_333L),
            sharesOf(e).ordered(),
        )
        assertEquals(10_000L, sharesOf(e).values.sum())
    }

    @Test
    fun leftoverPaiseFollowAscendingStringIdOrder() {
        val parts = linkedMapOf("2" to 0L, "10" to 0L, "1" to 0L)
        val e = expense(10_000, parts)

        assertEquals(
            listOf("1" to 3_334L, "10" to 3_333L, "2" to 3_333L),
            sharesOf(e).ordered(),
        )
    }

    @Test
    fun equalSplitLeavesOutMembersAbsentFromParts() {
        val e = expense(90_000, equalParts("m2", "m3"), payer = "m2")

        assertNull(validateExpense(e, members))
        assertEquals(listOf("m2" to 45_000L, "m3" to 45_000L), sharesOf(e).ordered())
        val net = netBalances(members.take(4), listOf(e), emptyList())
        assertEquals(
            listOf("m1" to 0L, "m2" to 45_000L, "m3" to -45_000L, "m4" to 0L),
            net.ordered(),
        )
    }

    @Test
    fun payerNotTakingPartGetsBackWholeAmount() {
        val e = expense(50_000, equalParts("m2", "m3"), payer = "m1")

        assertNull(validateExpense(e, members))
        assertEquals(listOf("m2" to 25_000L, "m3" to 25_000L), sharesOf(e).ordered())
        val net = netBalances(members.take(3), listOf(e), emptyList())
        assertEquals(
            listOf("m1" to 50_000L, "m2" to -25_000L, "m3" to -25_000L),
            net.ordered(),
        )
        assertEquals(ExpenseView.Involved(0L, 50_000L), viewOf(e, "m1"))
    }

    @Test
    fun equalIgnoresPartValues() {
        val parts = linkedMapOf("m1" to -50L, "m2" to 0L, "m3" to 123_456_789L)
        val e = expense(120_000, parts)

        assertNull(validateExpense(e, members))
        assertEquals(
            listOf("m1" to 40_000L, "m2" to 40_000L, "m3" to 40_000L),
            sharesOf(e).ordered(),
        )
        assertEquals(
            netBalances(members.take(3), listOf(expense(120_000, equalParts("m1", "m2", "m3"))), emptyList()),
            netBalances(members.take(3), listOf(e), emptyList()),
        )
    }

    @Test
    fun twoPayersWithEqualSplitCreditEachWhatTheyPaid() {
        val e = expense(
            120_000,
            equalParts("m1", "m2", "m3"),
            payers = linkedMapOf("m2" to 40_000L, "m1" to 80_000L),
        )

        assertNull(validateExpense(e, members))
        assertEquals(
            listOf("m1" to 40_000L, "m2" to 40_000L, "m3" to 40_000L),
            sharesOf(e).ordered(),
        )
        val net = netBalances(members.take(3), listOf(e), emptyList())
        assertEquals(
            listOf("m1" to 40_000L, "m2" to 0L, "m3" to -40_000L),
            net.ordered(),
        )
        assertEquals(listOf(Transfer("m3", "m1", 40_000L)), whoPaysWhom(net))
        assertEquals(ExpenseView.Involved(40_000L, 40_000L), viewOf(e, "m1"))
        assertEquals(ExpenseView.Involved(40_000L, 0L), viewOf(e, "m2"))
        assertEquals(ExpenseView.Involved(40_000L, -40_000L), viewOf(e, "m3"))
        assertEquals(ExpenseView.NotInvolved, viewOf(e, "m4"))

        val threePayers = expense(
            90_000,
            equalParts("m1", "m2", "m3"),
            payers = mapOf("m1" to 20_000L, "m2" to 30_000L, "m3" to 40_000L),
        )
        assertNull(validateExpense(threePayers, members))
        val evenNet = netBalances(members.take(3), listOf(threePayers), emptyList())
        assertEquals(
            listOf("m1" to -10_000L, "m2" to 0L, "m3" to 10_000L),
            evenNet.ordered(),
        )
        assertTrue(whoPaysWhom(evenNet).all { it.amountPaise > 0L })
    }

    @Test
    fun payerWhoTakesNoShareGetsBackEverythingTheyPaid() {
        val e = expense(
            50_000,
            equalParts("m2", "m3"),
            payers = mapOf("m1" to 30_000L, "m4" to 20_000L),
        )

        assertNull(validateExpense(e, members))
        assertEquals(listOf("m2" to 25_000L, "m3" to 25_000L), sharesOf(e).ordered())
        val net = netBalances(members.take(4), listOf(e), emptyList())
        assertEquals(
            listOf("m1" to 30_000L, "m2" to -25_000L, "m3" to -25_000L, "m4" to 20_000L),
            net.ordered(),
        )
        val transfers = whoPaysWhom(net)
        assertEquals(
            listOf(
                Transfer("m2", "m1", 25_000L),
                Transfer("m3", "m4", 20_000L),
                Transfer("m3", "m1", 5_000L),
            ),
            transfers,
        )
        assertTrue(applyTransfers(net, transfers).values.all { it == 0L })
        assertEquals(ExpenseView.Involved(0L, 30_000L), viewOf(e, "m1"))
        assertEquals(ExpenseView.Involved(0L, 20_000L), viewOf(e, "m4"))
        assertEquals(ExpenseView.Involved(25_000L, -25_000L), viewOf(e, "m2"))
        assertEquals(ExpenseView.NotInvolved, viewOf(e, "m5"))
    }

    @Test
    fun payerTotalTooLowOrTooHighCarriesSignedDifference() {
        val low = expense(
            10_000,
            equalParts("m1", "m2"),
            payers = mapOf("m1" to 4_000L, "m2" to 3_000L),
        )
        assertEquals(SplitError.PayerMismatch(3_000L), validateExpense(low, members))

        val high = expense(
            10_000,
            equalParts("m1", "m2"),
            payers = mapOf("m1" to 8_000L, "m2" to 3_000L),
        )
        assertEquals(SplitError.PayerMismatch(-1_000L), validateExpense(high, members))

        // A payer mismatch is a different error from the split's own exact-share mismatch.
        assertEquals(SplitError.PayerMismatch(0L), SplitError.PayerMismatch(0L))
        assertTrue(SplitError.PayerMismatch(0L) != SplitError.ExactMismatch(0L))
        assertIs<SplitError.PayerMismatch>(validateExpense(low, members))
        assertIs<SplitError.ExactMismatch>(
            validateExpense(
                expense(10_000, linkedMapOf("m1" to 4_000L, "m2" to 3_000L), method = SplitMethod.EXACT),
                members,
            ),
        )
    }

    @Test
    fun payerValidationRules() {
        for (method in SplitMethod.entries) {
            val noPayers = expense(10_000, equalParts("m1", "m2"), payers = emptyMap(), method = method)
            assertEquals(SplitError.NoPayers, validateExpense(noPayers, members), "method $method")
        }
        assertEquals(
            SplitError.PayerAmountNotPositive("m1", 0L),
            validateExpense(expense(10_000, equalParts("m1", "m2"), payers = mapOf("m1" to 0L, "m2" to 10_000L)), members),
        )
        assertEquals(
            SplitError.PayerAmountNotPositive("m2", -5L),
            validateExpense(expense(10_000, equalParts("m1", "m2"), payers = mapOf("m1" to 10_005L, "m2" to -5L)), members),
        )
        assertEquals(
            SplitError.UnknownMember("m9"),
            validateExpense(expense(10_000, equalParts("m1", "m2"), payers = mapOf("m1" to 5_000L, "m9" to 5_000L)), members),
        )
        // Validation order is deterministic: sorted payer ids, unknown member before positive-amount check.
        assertEquals(
            SplitError.UnknownMember("m0"),
            validateExpense(expense(10_000, equalParts("m1", "m2"), payers = mapOf("m2" to 0L, "m0" to 10_000L)), members),
        )

        val max = Long.MAX_VALUE
        val overflow = expense(
            10_000,
            equalParts("m1", "m2"),
            payers = mapOf("m1" to max, "m2" to max),
        )
        val overflowError = assertIs<SplitError.PayerMismatch>(validateExpense(overflow, members))
        assertTrue(overflowError.differencePaise < 0L)
    }

    @Test
    fun exactSplitAssignsGivenPaise() {
        val parts = linkedMapOf("m1" to 60_000L, "m2" to 30_000L, "m3" to 30_000L)
        val e = expense(120_000, parts, method = SplitMethod.EXACT)

        assertNull(validateExpense(e, members))
        assertEquals(parts.ordered(), sharesOf(e).ordered())
        val net = netBalances(members.take(3), listOf(e), emptyList())
        assertEquals(
            listOf("m1" to 60_000L, "m2" to -30_000L, "m3" to -30_000L),
            net.ordered(),
        )
        assertEquals(ExpenseView.Involved(60_000L, 60_000L), viewOf(e, "m1"))
        assertEquals(ExpenseView.Involved(30_000L, -30_000L), viewOf(e, "m2"))
    }

    @Test
    fun exactTooLittleCarriesPositiveDifference() {
        val e = expense(10_000, linkedMapOf("m1" to 3_000L, "m2" to 2_000L), method = SplitMethod.EXACT)

        assertEquals(SplitError.ExactMismatch(5_000L), validateExpense(e, members))
    }

    @Test
    fun exactTooMuchCarriesNegativeDifference() {
        val e = expense(10_000, linkedMapOf("m1" to 8_000L, "m2" to 3_000L), method = SplitMethod.EXACT)

        assertEquals(SplitError.ExactMismatch(-1_000L), validateExpense(e, members))
    }

    @Test
    fun exactWithZeroPartIsValidAndInvolved() {
        val e = expense(
            10_000,
            linkedMapOf("m1" to 10_000L, "m2" to 0L),
            method = SplitMethod.EXACT,
        )

        assertNull(validateExpense(e, members))
        assertEquals(listOf("m1" to 10_000L, "m2" to 0L), sharesOf(e).ordered())
        assertEquals(ExpenseView.Involved(10_000L, 0L), viewOf(e, "m1"))
        assertEquals(ExpenseView.Involved(0L, 0L), viewOf(e, "m2"))
    }

    @Test
    fun sharesSplitUsesWeights() {
        val parts = linkedMapOf("m1" to 2L, "m2" to 1L, "m3" to 1L)
        val e = expense(120_000, parts, method = SplitMethod.SHARES)

        assertNull(validateExpense(e, members))
        assertEquals(
            listOf("m1" to 60_000L, "m2" to 30_000L, "m3" to 30_000L),
            sharesOf(e).ordered(),
        )
        val net = netBalances(members.take(3), listOf(e), emptyList())
        assertEquals(
            listOf("m1" to 60_000L, "m2" to -30_000L, "m3" to -30_000L),
            net.ordered(),
        )
    }

    @Test
    fun sharesSplitGivesLeftoverToAscendingIds() {
        val weighted = expense(
            10_001,
            linkedMapOf("m3" to 1L, "m2" to 2L, "m1" to 3L),
            method = SplitMethod.SHARES,
        )
        assertEquals(
            listOf("m1" to 5_001L, "m2" to 3_334L, "m3" to 1_666L),
            sharesOf(weighted).ordered(),
        )
        assertEquals(10_001L, sharesOf(weighted).values.sum())

        val even = expense(
            10_000,
            linkedMapOf("m3" to 1L, "m1" to 1L, "m2" to 1L),
            method = SplitMethod.SHARES,
        )
        assertEquals(
            listOf("m1" to 3_334L, "m2" to 3_333L, "m3" to 3_333L),
            sharesOf(even).ordered(),
        )
    }

    @Test
    fun sharesSplitIgnoresZeroWeights() {
        val parts = linkedMapOf("m1" to 0L, "m2" to 1L, "m3" to 1L, "m4" to 2L)
        val e = expense(80_000, parts, payer = "m4", method = SplitMethod.SHARES)

        assertNull(validateExpense(e, members))
        assertEquals(
            listOf("m2" to 20_000L, "m3" to 20_000L, "m4" to 40_000L),
            sharesOf(e).ordered(),
        )
        assertEquals(ExpenseView.NotInvolved, viewOf(e, "m1"))
        assertEquals(ExpenseView.Involved(40_000L, 40_000L), viewOf(e, "m4"))
        val net = netBalances(members.take(4), listOf(e), emptyList())
        assertEquals(
            listOf("m1" to 0L, "m2" to -20_000L, "m3" to -20_000L, "m4" to 40_000L),
            net.ordered(),
        )
    }

    @Test
    fun sharesSplitAllZeroWeightsIsError() {
        val e = expense(10_000, linkedMapOf("m1" to 0L, "m2" to 0L), method = SplitMethod.SHARES)

        assertEquals(SplitError.AllWeightsZero, validateExpense(e, members))
        assertTrue(sharesOf(e).isEmpty())
    }

    @Test
    fun negativePartIsError() {
        val exact = expense(
            10_000,
            linkedMapOf("m1" to 5_000L, "m2" to -1L, "m3" to 6_000L),
            method = SplitMethod.EXACT,
        )
        assertEquals(SplitError.NegativePart("m2", -1L), validateExpense(exact, members))

        val shares = expense(
            10_000,
            linkedMapOf("m1" to -3L, "m3" to 1L),
            method = SplitMethod.SHARES,
        )
        assertEquals(SplitError.NegativePart("m1", -3L), validateExpense(shares, members))
    }

    @Test
    fun amountMustBeAboveZero() {
        assertEquals(
            SplitError.AmountNotPositive,
            validateExpense(expense(0, equalParts("m1", "m2")), members),
        )
        assertEquals(
            SplitError.AmountNotPositive,
            validateExpense(expense(-100, equalParts("m1", "m2")), members),
        )
        assertEquals(SplitError.AmountNotPositive, validatePayment(payment("m2", "m1", 0L), members))
        assertEquals(SplitError.AmountNotPositive, validatePayment(payment("m2", "m1", -5L), members))
    }

    @Test
    fun nobodyIncludedIsError() {
        for (method in SplitMethod.entries) {
            val e = expense(10_000, emptyMap(), method = method)
            assertEquals(SplitError.NoMembers, validateExpense(e, members), "method $method")
        }
    }

    @Test
    fun unknownPayerOrMemberIsError() {
        assertEquals(
            SplitError.UnknownMember("m9"),
            validateExpense(expense(10_000, equalParts("m1", "m2"), payer = "m9"), members),
        )
        val withGhosts = expense(10_000, linkedMapOf("m2" to 0L, "m9" to 0L, "m0" to 0L))
        assertEquals(SplitError.UnknownMember("m0"), validateExpense(withGhosts, members))
        val exactGhost = expense(10_000, linkedMapOf("m1" to 10_000L, "m7" to 0L), method = SplitMethod.EXACT)
        assertEquals(SplitError.UnknownMember("m7"), validateExpense(exactGhost, members))
        assertEquals(SplitError.UnknownMember("m9"), validatePayment(payment("m9", "m1", 100L), members))
        assertEquals(SplitError.UnknownMember("m9"), validatePayment(payment("m1", "m9", 100L), members))
    }

    @Test
    fun paymentToSelfOrValidPayment() {
        assertEquals(SplitError.PaymentToSelf, validatePayment(payment("m1", "m1", 5_000L), members))
        assertNull(validatePayment(payment("m2", "m1", 5_000L), members))
    }

    @Test
    fun partialSettleUpReducesBalances() {
        val e = expense(120_000, equalParts("m1", "m2", "m3"))
        val net = netBalances(members.take(3), listOf(e), listOf(payment("m2", "m1", 10_000L)))

        assertEquals(
            listOf("m1" to 70_000L, "m2" to -30_000L, "m3" to -40_000L),
            net.ordered(),
        )
        assertEquals(
            listOf(Transfer("m3", "m1", 40_000L), Transfer("m2", "m1", 30_000L)),
            whoPaysWhom(net),
        )
    }

    @Test
    fun overpayingFlipsDirection() {
        val e = expense(120_000, equalParts("m1", "m2", "m3"))
        val overpay = payment("m2", "m1", 90_000L)
        val net = netBalances(members.take(3), listOf(e), listOf(overpay))

        assertEquals(
            listOf("m1" to -10_000L, "m2" to 50_000L, "m3" to -40_000L),
            net.ordered(),
        )
        assertEquals(
            listOf(Transfer("m3", "m2", 40_000L), Transfer("m1", "m2", 10_000L)),
            whoPaysWhom(net),
        )
        assertEquals(
            MemberSummary("m1", -10_000L, listOf(Transfer("m1", "m2", 10_000L))),
            summaryFor("m1", net),
        )
        assertEquals(
            MemberSummary(
                "m2",
                50_000L,
                listOf(Transfer("m3", "m2", 40_000L), Transfer("m1", "m2", 10_000L)),
            ),
            summaryFor("m2", net),
        )
    }

    @Test
    fun veryLargeAmountsStayExact() {
        val max = Long.MAX_VALUE
        val equal = expense(max, equalParts("m1", "m2", "m3"))
        assertNull(validateExpense(equal, members))
        val equalShares = sharesOf(equal)
        assertEquals(
            listOf("m1" to 3_074_457_345_618_258_603L, "m2" to 3_074_457_345_618_258_602L, "m3" to 3_074_457_345_618_258_602L),
            equalShares.ordered(),
        )
        assertEquals(max, equalShares.values.sum())

        val equalNet = netBalances(members.take(3), listOf(equal), emptyList())
        assertEquals(6_148_914_691_236_517_204L, equalNet.getValue("m1"))
        assertEquals(-3_074_457_345_618_258_602L, equalNet.getValue("m2"))
        assertEquals(-3_074_457_345_618_258_602L, equalNet.getValue("m3"))
        assertEquals(0L, equalNet.values.sum())
        assertEquals(
            listOf(
                Transfer("m2", "m1", 3_074_457_345_618_258_602L),
                Transfer("m3", "m1", 3_074_457_345_618_258_602L),
            ),
            whoPaysWhom(equalNet),
        )

        val hugeWeights = expense(
            max,
            linkedMapOf("m1" to max, "m2" to max, "m3" to max),
            method = SplitMethod.SHARES,
        )
        assertNull(validateExpense(hugeWeights, members))
        assertEquals(equalShares.ordered(), sharesOf(hugeWeights).ordered())

        val dominating = expense(
            10_000,
            linkedMapOf("m1" to max, "m2" to 1L, "m3" to 1L),
            method = SplitMethod.SHARES,
        )
        assertNull(validateExpense(dominating, members))
        assertEquals(
            listOf("m1" to 10_000L, "m2" to 0L, "m3" to 0L),
            sharesOf(dominating).ordered(),
        )

        val exactEdge = expense(
            max,
            linkedMapOf("m1" to max - 10L, "m2" to 10L),
            method = SplitMethod.EXACT,
        )
        assertNull(validateExpense(exactEdge, members))
        assertEquals(
            listOf("m1" to 10L, "m2" to -10L),
            netBalances(members.take(2), listOf(exactEdge), emptyList()).ordered(),
        )

        val exactOverflow = expense(
            10_000,
            linkedMapOf("m1" to max, "m2" to max),
            method = SplitMethod.EXACT,
        )
        val overflowError = assertIs<SplitError.ExactMismatch>(validateExpense(exactOverflow, members))
        assertTrue(overflowError.differencePaise < 0L)
    }

    @Test
    fun memberWithNoActivityKeepsZeroBalance() {
        val e = expense(90_000, equalParts("m1", "m2", "m3"))
        val net = netBalances(members.take(4), listOf(e), emptyList())

        assertEquals(
            listOf("m1" to 60_000L, "m2" to -30_000L, "m3" to -30_000L, "m4" to 0L),
            net.ordered(),
        )
        assertEquals(
            listOf(Transfer("m2", "m1", 30_000L), Transfer("m3", "m1", 30_000L)),
            whoPaysWhom(net),
        )
        assertEquals(MemberSummary("m4", 0L, emptyList()), summaryFor("m4", net))
        assertEquals(MemberSummary("m9", 0L, emptyList()), summaryFor("m9", net))
    }

    @Test
    fun whoPaysWhomBreaksTiesByAscendingId() {
        val debtorTie = linkedMapOf("m4" to -500L, "m1" to 1_000L, "m3" to -500L, "m2" to 0L)
        assertEquals(
            listOf(Transfer("m3", "m1", 500L), Transfer("m4", "m1", 500L)),
            whoPaysWhom(debtorTie),
        )

        val creditorTie = linkedMapOf("m2" to 500L, "m1" to 500L, "m3" to -1_000L)
        assertEquals(
            listOf(Transfer("m3", "m1", 500L), Transfer("m3", "m2", 500L)),
            whoPaysWhom(creditorTie),
        )

        assertTrue(whoPaysWhom(emptyMap()).isEmpty())
        assertTrue(whoPaysWhom(mapOf("m1" to 0L, "m2" to 0L)).isEmpty())
    }

    @Test
    fun whoPaysWhomSimplifiesAndClearsAllBalances() {
        val net = linkedMapOf(
            "m4" to -20_000L,
            "m2" to 30_000L,
            "m5" to -20_000L,
            "m1" to 50_000L,
            "m3" to -40_000L,
        )

        val transfers = whoPaysWhom(net)

        assertEquals(
            listOf(
                Transfer("m3", "m1", 40_000L),
                Transfer("m4", "m2", 20_000L),
                Transfer("m5", "m1", 10_000L),
                Transfer("m5", "m2", 10_000L),
            ),
            transfers,
        )
        assertEquals(4, transfers.size)
        assertTrue(applyTransfers(net, transfers).values.all { it == 0L })
    }

    @Test
    fun summaryForShowsOwnTotalAndTouchingTransfers() {
        val net = netBalances(
            members.take(3),
            listOf(expense(120_000, equalParts("m1", "m2", "m3"))),
            emptyList(),
        )

        assertEquals(
            MemberSummary(
                "m1",
                80_000L,
                listOf(Transfer("m2", "m1", 40_000L), Transfer("m3", "m1", 40_000L)),
            ),
            summaryFor("m1", net),
        )
        assertEquals(
            MemberSummary("m2", -40_000L, listOf(Transfer("m2", "m1", 40_000L))),
            summaryFor("m2", net),
        )
        assertEquals(
            MemberSummary("m3", -40_000L, listOf(Transfer("m3", "m1", 40_000L))),
            summaryFor("m3", net),
        )
    }

    @Test
    fun viewOfShowsShareAndGetBackOrOwe() {
        val equal = expense(120_000, equalParts("m1", "m2", "m3"))

        assertEquals(ExpenseView.Involved(40_000L, 80_000L), viewOf(equal, "m1"))
        assertEquals(ExpenseView.Involved(40_000L, -40_000L), viewOf(equal, "m2"))
        assertEquals(ExpenseView.NotInvolved, viewOf(equal, "m4"))

        val payerOutside = expense(50_000, equalParts("m2", "m3"), payer = "m1")
        assertEquals(ExpenseView.Involved(0L, 50_000L), viewOf(payerOutside, "m1"))
        assertEquals(ExpenseView.Involved(25_000L, -25_000L), viewOf(payerOutside, "m2"))
        assertEquals(ExpenseView.NotInvolved, viewOf(payerOutside, "m4"))

        val weighted = expense(
            10_000,
            linkedMapOf("m1" to 0L, "m2" to 1L, "m3" to 1L),
            payer = "m2",
            method = SplitMethod.SHARES,
        )
        assertEquals(ExpenseView.NotInvolved, viewOf(weighted, "m1"))
        assertEquals(ExpenseView.Involved(5_000L, 5_000L), viewOf(weighted, "m2"))
        assertEquals(ExpenseView.Involved(5_000L, -5_000L), viewOf(weighted, "m3"))

        val exactPayerZero = expense(
            10_000,
            linkedMapOf("m1" to 0L, "m2" to 10_000L),
            method = SplitMethod.EXACT,
        )
        assertEquals(ExpenseView.Involved(0L, 10_000L), viewOf(exactPayerZero, "m1"))
        assertEquals(ExpenseView.Involved(10_000L, -10_000L), viewOf(exactPayerZero, "m2"))
    }

    @Test
    fun invalidEntriesAreSkippedInBalances() {
        val valid = expense(120_000, equalParts("m1", "m2", "m3"), id = "e1")
        val badExact = expense(10_000, linkedMapOf("m1" to 3_000L, "m2" to 2_000L), method = SplitMethod.EXACT, id = "e2")
        val zeroAmount = expense(0, equalParts("m1", "m2"), id = "e3")
        val zeroWeights = expense(10_000, linkedMapOf("m1" to 0L), method = SplitMethod.SHARES, id = "e4")
        val ghost = expense(10_000, equalParts("m1", "m9"), id = "e5")
        val payersTooLow = expense(
            10_000,
            equalParts("m1", "m2"),
            payers = mapOf("m1" to 4_000L),
            id = "e6",
        )
        val payersTooHigh = expense(
            10_000,
            equalParts("m1", "m2"),
            payers = mapOf("m1" to 10_000L, "m2" to 1L),
            id = "e7",
        )
        val zeroPayer = expense(
            10_000,
            equalParts("m1", "m2"),
            payers = mapOf("m1" to 10_000L, "m2" to 0L),
            id = "e8",
        )
        val noPayers = expense(10_000, equalParts("m1", "m2"), payers = emptyMap(), id = "e9")
        val ghostPayer = expense(
            10_000,
            equalParts("m1", "m2"),
            payers = mapOf("m1" to 10_000L, "m9" to 1L),
            id = "e10",
        )
        val validPayment = payment("m2", "m1", 10_000L, id = "p4")

        val net = netBalances(
            members.take(3),
            listOf(valid, badExact, zeroAmount, zeroWeights, ghost, payersTooLow, payersTooHigh, zeroPayer, noPayers, ghostPayer),
            listOf(
                payment("m1", "m1", 5_000L, id = "p1"),
                payment("m2", "m1", 0L, id = "p2"),
                payment("m9", "m1", 100L, id = "p3"),
                validPayment,
            ),
        )

        assertEquals(
            listOf("m1" to 70_000L, "m2" to -30_000L, "m3" to -40_000L),
            net.ordered(),
        )
    }

    @Test
    fun shuffledInputsGiveIdenticalResults() {
        val group = members
        val expenses = listOf(
            expense(120_000, equalParts("m1", "m2", "m3"), payers = mapOf("m1" to 70_000L, "m2" to 50_000L), id = "e1"),
            expense(45_000, linkedMapOf("m1" to 15_000L, "m2" to 10_000L, "m3" to 20_000L), payers = mapOf("m2" to 25_000L, "m3" to 20_000L), method = SplitMethod.EXACT, id = "e2"),
            expense(60_001, linkedMapOf("m1" to 2L, "m3" to 1L, "m4" to 1L, "m5" to 3L), payer = "m3", method = SplitMethod.SHARES, id = "e3"),
            expense(90_000, equalParts("m4", "m5", "m6"), payer = "m6", id = "e4"),
            expense(25_000, linkedMapOf("m2" to 0L, "m5" to 1L, "m6" to 1L), payers = mapOf("m5" to 10_000L, "m2" to 15_000L), method = SplitMethod.SHARES, id = "e5"),
        )
        val payments = listOf(
            payment("m2", "m1", 5_000L, id = "p1"),
            payment("m3", "m1", 2_000L, id = "p2"),
            payment("m6", "m5", 10_000L, id = "p3"),
            payment("m4", "m6", 7_000L, id = "p4"),
        )

        val baselineShares = expenses.associate { it.id to sharesOf(it).ordered() }
        val baselineNet = netBalances(group, expenses, payments).ordered()
        val baselineTransfers = whoPaysWhom(netBalances(group, expenses, payments))
        val summaryIds = group.map { it.id } + "m9"
        val baselineSummaries = summaryIds.associateWith { summaryFor(it, netBalances(group, expenses, payments)) }
        val baselineViews = expenses.associate { e ->
            e.id to summaryIds.associateWith { id -> viewOf(e, id) }
        }

        val rnd = Random(7)
        repeat(60) {
            val shuffledGroup = group.shuffled(rnd)
            val shuffledExpenses = expenses.shuffled(rnd).map { e ->
                e.copy(
                    payers = e.payers.entries.shuffled(rnd).associate { it.key to it.value },
                    parts = e.parts.entries.shuffled(rnd).associate { it.key to it.value },
                )
            }
            val shuffledPayments = payments.shuffled(rnd)

            for (e in shuffledExpenses) {
                assertEquals(baselineShares[e.id], sharesOf(e).ordered(), "shares of ${e.id}")
                for ((id, view) in baselineViews.getValue(e.id)) {
                    assertEquals(view, viewOf(e, id), "view of ${e.id} for $id")
                }
            }
            val net = netBalances(shuffledGroup, shuffledExpenses, shuffledPayments)
            assertEquals(baselineNet, net.ordered())
            assertEquals(baselineTransfers, whoPaysWhom(net))
            for (id in summaryIds) {
                assertEquals(baselineSummaries[id], summaryFor(id, net), "summary of $id")
            }
        }
    }

    @Test
    fun seededRandomGroupsHoldInvariants() {
        val rnd = Random(20_261_225)
        repeat(250) { iteration ->
            val size = 1 + rnd.nextInt(7)
            val ids = List(size) { i -> "u${rnd.nextInt(1_000)}x$i" }
            val group = ids.map { SplitMember(it, "Name $it") }
            val memberIds = ids.toSet()

            val expenses = ArrayList<SplitExpense>()
            repeat(rnd.nextInt(8)) { e ->
                val amount = when (rnd.nextInt(10)) {
                    0 -> Long.MAX_VALUE / 100
                    1 -> 1L + rnd.nextInt(100)
                    else -> 1L + rnd.nextInt(10_000_000)
                }
                val maxPayers = minOf(size, 3, amount.coerceAtMost(3L).toInt())
                val payerCount = 1 + rnd.nextInt(maxPayers)
                val payerIds = ids.shuffled(rnd).take(payerCount)
                val payerBase = amount / payerCount
                val payerLeftover = (amount % payerCount).toInt()
                val payers = LinkedHashMap<String, Paise>()
                payerIds.forEachIndexed { index, id ->
                    payers[id] = payerBase + if (index < payerLeftover) 1L else 0L
                }
                val chosen = ids.filter { rnd.nextBoolean() }.ifEmpty { listOf(ids[rnd.nextInt(size)]) }
                val method = SplitMethod.entries[rnd.nextInt(3)]
                val parts: Map<String, Long> = when (method) {
                    SplitMethod.EQUAL -> chosen.associateWith { rnd.nextInt(9).toLong() - 4L }
                    SplitMethod.EXACT -> {
                        val base = amount / chosen.size
                        val leftover = (amount % chosen.size).toInt()
                        chosen.mapIndexed { index, id ->
                            id to base + if (index < leftover) 1L else 0L
                        }.toMap()
                    }
                    SplitMethod.SHARES -> {
                        val weights = chosen.associateWith {
                            if (rnd.nextInt(4) == 0) 0L
                            else (1L + rnd.nextInt(5)) * (if (rnd.nextInt(10) == 0) Long.MAX_VALUE / 5 else 1L)
                        }
                        if (weights.values.all { it == 0L }) weights + (chosen.first() to 1L) else weights
                    }
                }
                val e = SplitExpense("e$iteration-$e", "Title", amount, 1_000L + e, payers, method, parts)
                assertNull(validateExpense(e, group), "expense ${e.id}")
                expenses += e
            }

            val payments = ArrayList<SplitPayment>()
            repeat(rnd.nextInt(6)) { p ->
                val from = ids[rnd.nextInt(size)]
                val to = ids[rnd.nextInt(size)]
                val amount = when {
                    from == to -> 1L + rnd.nextInt(1_000)
                    rnd.nextInt(10) == 0 -> Long.MAX_VALUE / 100
                    else -> 1L + rnd.nextInt(500_000)
                }
                val pay = SplitPayment("p$iteration-$p", from, to, amount, 2_000L + p)
                if (from == to) {
                    assertEquals(SplitError.PaymentToSelf, validatePayment(pay, group))
                } else {
                    assertNull(validatePayment(pay, group))
                }
                payments += pay
            }

            for (e in expenses) {
                val shares = sharesOf(e)
                assertEquals(e.amountPaise, shares.values.sum(), "share sum for ${e.id}")
                assertTrue(shares.values.all { it >= 0L }, "negative share for ${e.id}")
                assertTrue(shares.keys.all { it in memberIds }, "foreign share key for ${e.id}")
                when (e.method) {
                    SplitMethod.EQUAL -> {
                        assertEquals(e.parts.keys, shares.keys)
                        assertEquals(e.parts.size, shares.size)
                        if (shares.isNotEmpty()) {
                            assertTrue(shares.values.max() - shares.values.min() <= 1L, "equal split uneven for ${e.id}")
                        }
                    }
                    SplitMethod.EXACT -> assertEquals(e.parts, shares)
                    SplitMethod.SHARES -> {
                        assertEquals(e.parts.filterValues { it > 0L }.keys, shares.keys)
                    }
                }
                assertTrue(e.payers.isNotEmpty(), "no payers for ${e.id}")
                assertTrue(e.payers.values.all { it > 0L }, "non-positive payer for ${e.id}")
                assertTrue(e.payers.keys.all { it in memberIds }, "foreign payer for ${e.id}")
                assertEquals(e.amountPaise, e.payers.values.sum(), "payer sum for ${e.id}")
                val reordered = e.copy(
                    payers = e.payers.entries.shuffled(rnd).associate { it.key to it.value },
                    parts = e.parts.entries.shuffled(rnd).associate { it.key to it.value },
                )
                assertEquals(shares.ordered(), sharesOf(reordered).ordered(), "share order for ${e.id}")
                assertEquals(
                    netBalances(group, listOf(e), emptyList()).ordered(),
                    netBalances(group, listOf(reordered), emptyList()).ordered(),
                    "payer order net for ${e.id}",
                )
                for (id in ids) {
                    assertEquals(viewOf(e, id), viewOf(reordered, id), "payer order view for ${e.id} $id")
                }
            }

            val net = netBalances(group, expenses, payments)
            assertEquals(ids.sorted(), net.keys.toList(), "net keys for iteration $iteration")
            assertEquals(0L, net.values.fold(0L) { acc, v -> acc + v }, "net sum for iteration $iteration")
            assertTrue(net.values.all { it >= -Long.MAX_VALUE / 2 && it <= Long.MAX_VALUE / 2 })

            // Independent balance check: every payer is credited what they paid, every share is deducted.
            val expected = ids.associateWith { 0L }.toMutableMap()
            for (e in expenses) {
                for ((id, paid) in e.payers) expected[id] = expected.getValue(id) + paid
                for ((id, share) in sharesOf(e)) expected[id] = expected.getValue(id) - share
            }
            for (p in payments) {
                if (validatePayment(p, group) != null) continue
                expected[p.fromId] = expected.getValue(p.fromId) + p.amountPaise
                expected[p.toId] = expected.getValue(p.toId) - p.amountPaise
            }
            assertEquals(expected, net, "payer/share net for iteration $iteration")

            val transfers = whoPaysWhom(net)
            assertTrue(transfers.size <= maxOf(0, size - 1), "too many transfers for iteration $iteration")
            for (t in transfers) {
                assertTrue(t.amountPaise > 0L, "non-positive transfer for iteration $iteration")
                assertTrue(t.fromId != t.toId, "self transfer for iteration $iteration")
                assertTrue(t.fromId in memberIds && t.toId in memberIds, "foreign transfer id for iteration $iteration")
            }
            val cleared = applyTransfers(net, transfers)
            assertTrue(cleared.values.all { it == 0L }, "transfers do not clear balances for iteration $iteration")

            val shuffledNet = LinkedHashMap<String, Paise>()
            net.entries.shuffled(rnd).forEach { shuffledNet[it.key] = it.value }
            assertEquals(transfers, whoPaysWhom(shuffledNet), "transfer order for iteration $iteration")

            for (id in ids) {
                val summary = summaryFor(id, net)
                assertEquals(id, summary.memberId)
                assertEquals(net.getValue(id), summary.netPaise)
                assertEquals(transfers.filter { it.fromId == id || it.toId == id }, summary.transfers)
            }
            val shuffledGroup = group.shuffled(rnd)
            val shuffledExpenses = expenses.shuffled(rnd)
            val shuffledPayments = payments.shuffled(rnd)
            assertEquals(net.ordered(), netBalances(shuffledGroup, shuffledExpenses, shuffledPayments).ordered(), "shuffled net for iteration $iteration")
        }
    }
}
