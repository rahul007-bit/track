package app.track.core.parser

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CardCycleTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val config = CardBillingConfig(statementDay = 20, dueDay = 5)

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun spend(id: Long, amount: Paise, y: Int, m: Int, d: Int) = CardCycleTxn(
        id = id,
        amountPaise = amount,
        dateMs = ms(y, m, d),
        smsTimeMs = ms(y, m, d),
        smsType = "transaction",
        transactionType = "credit_card",
        transactionCategory = null,
    )

    private fun repayment(id: Long, amount: Paise, y: Int, m: Int, d: Int) = CardCycleTxn(
        id = id,
        amountPaise = amount,
        dateMs = ms(y, m, d),
        smsTimeMs = ms(y, m, d),
        smsType = "transaction",
        transactionType = "card_bill_payment",
        transactionCategory = null,
    )

    private fun statement(id: Long, amount: Paise, smsY: Int, smsM: Int, smsD: Int, dueY: Int, dueM: Int, dueD: Int) =
        CardCycleTxn(
            id = id,
            amountPaise = amount,
            dateMs = ms(dueY, dueM, dueD),
            smsTimeMs = ms(smsY, smsM, smsD),
            smsType = "statement",
            transactionType = null,
            transactionCategory = null,
        )

    @Test
    fun carriesNovAfterCloseSpendsIntoCurrentDecCycle() {
        val txns = listOf(
            spend(1, 200_000, 2026, 11, 18), // prev cycle (Oct 21 - Nov 20)
            spend(2, 500_000, 2026, 11, 22), // current cycle (Nov 21 - Dec 20)
            spend(3, 164_000, 2026, 12, 3),  // current cycle (Nov 21 - Dec 20)
            repayment(4, 200_000, 2026, 11, 30), // same-month settlement of prev cycle
        )

        val summary = CardCycleCalculator.summarize(
            cardTransactions = txns,
            config = config,
            today = LocalDate.of(2026, 12, 4),
            zone = zone,
        )

        assertTrue(summary.isCurrentOpenCycle)
        assertEquals(LocalDate.of(2026, 11, 21), summary.window.startDate)
        assertEquals(LocalDate.of(2026, 12, 20), summary.window.closeDate)
        assertEquals(664_000L, summary.currentCycleSpendsPaise)
        assertEquals(0L, summary.previousBillRemainingPaise)
        assertTrue(summary.previousBillSettled)
        assertEquals(664_000L, summary.totalOutstandingPaise)
    }

    @Test
    fun carriesUnpaidPreviousBillUntilDueDatePayment() {
        val txns = listOf(
            spend(1, 2_733_626, 2026, 11, 10),
            spend(2, 164_000, 2026, 12, 3),
        )

        val beforePayment = CardCycleCalculator.summarize(
            cardTransactions = txns,
            config = config,
            today = LocalDate.of(2026, 12, 4),
            zone = zone,
        )
        assertEquals(2_733_626L, beforePayment.previousBillRemainingPaise)
        assertFalse(beforePayment.previousBillSettled)
        assertEquals(2_897_626L, beforePayment.totalOutstandingPaise)

        val afterNextMonthPayment = CardCycleCalculator.summarize(
            cardTransactions = txns + repayment(3, 2_733_626, 2026, 12, 5),
            config = config,
            today = LocalDate.of(2026, 12, 5),
            zone = zone,
        )
        assertEquals(0L, afterNextMonthPayment.previousBillRemainingPaise)
        assertTrue(afterNextMonthPayment.previousBillSettled)
        assertEquals(164_000L, afterNextMonthPayment.currentCycleSpendsPaise)
        assertEquals(164_000L, afterNextMonthPayment.totalOutstandingPaise)
    }

    @Test
    fun dedupsRepeatedStatementRemindersAndSettlesEvenWithoutFullPrevSpends() {
        val txns = listOf(
            spend(1, 100_000, 2026, 11, 25),
            // Two duplicate statement reminder SMS from Nov 28 & Dec 2 for 2,733,626 paise
            statement(2, 2_733_626, 2026, 11, 28, 2026, 12, 5),
            statement(3, 2_733_626, 2026, 12, 2, 2026, 12, 5),
            repayment(4, 2_733_626, 2026, 11, 30),
        )

        val summary = CardCycleCalculator.summarize(
            cardTransactions = txns,
            config = config,
            today = LocalDate.of(2026, 12, 4),
            zone = zone,
        )

        assertEquals(2_733_626L, summary.previousCycleBilledPaise)
        assertEquals(0L, summary.previousBillRemainingPaise)
        assertEquals(100_000L, summary.currentCycleSpendsPaise)
    }

    @Test
    fun supportsViewingClosedHistoricalCycle() {
        val txns = listOf(
            spend(1, 500_000, 2026, 10, 25),
            repayment(2, 500_000, 2026, 12, 4),
        )

        val novCycle = CardCycleCalculator.summarize(
            cardTransactions = txns,
            config = config,
            today = LocalDate.of(2026, 12, 4),
            selectedMonth = YearMonth.of(2026, 11),
            zone = zone,
        )

        assertFalse(novCycle.isCurrentOpenCycle)
        assertEquals(LocalDate.of(2026, 10, 21), novCycle.window.startDate)
        assertEquals(LocalDate.of(2026, 11, 20), novCycle.window.closeDate)
        assertEquals(500_000L, novCycle.currentCycleSpendsPaise)
        assertEquals(500_000L, novCycle.totalOutstandingPaise)
        assertTrue(novCycle.targetBillSettled)
    }

    @Test
    fun gracePaymentLargerThanTrackedPrevSpendsDoesNotEraseNewCycleSpends() {
        val txns = listOf(
            spend(1, 2_000_000, 2026, 11, 15),
            repayment(2, 2_733_626, 2026, 11, 30), // includes fees/EMIs/older charges not in SMS
            spend(3, 164_000, 2026, 12, 3),
        )

        val summary = CardCycleCalculator.summarize(
            cardTransactions = txns,
            config = config,
            today = LocalDate.of(2026, 12, 4),
            zone = zone,
        )

        assertEquals(0L, summary.previousBillRemainingPaise)
        assertEquals(2_733_626L, summary.previousCyclePaidPaise)
        assertTrue(summary.previousBillSettled)
        assertEquals(164_000L, summary.currentCycleSpendsPaise)
        assertEquals(164_000L, summary.totalOutstandingPaise)
    }

    @Test
    fun priorCycleGracePaymentDoesNotReduceClosedBillTrackedSmsTotal() {
        val cycleConfig = CardBillingConfig(statementDay = 19, dueDay = 5)
        val txns = listOf(
            // Oct 20 - Nov 19 cycle: 25,370.26 net spends (25,605.26 - 235 refund)
            spend(1, 2_560_526, 2026, 10, 25),
            CardCycleTxn(
                id = 2,
                amountPaise = 23_500,
                dateMs = ms(2026, 11, 17),
                smsTimeMs = ms(2026, 11, 17),
                smsType = "transaction",
                transactionType = "credit",
                transactionCategory = "refund",
            ),
            // Oct 31 repayment belongs to Sep 20 - Oct 19 grace window, NOT Oct 20 - Nov 19!
            repayment(3, 787_900, 2026, 10, 31),
            // Nov 30 repayment settles Oct 20 - Nov 19 (including 1,966 missed by SMS)
            repayment(4, 2_733_626, 2026, 11, 30),
            spend(5, 164_000, 2026, 12, 3),
        )

        val summary = CardCycleCalculator.summarize(
            cardTransactions = txns,
            config = cycleConfig,
            today = LocalDate.of(2026, 12, 4),
            zone = zone,
        )

        assertEquals(LocalDate.of(2026, 11, 20), summary.window.startDate)
        assertEquals(LocalDate.of(2026, 12, 19), summary.window.closeDate)
        assertEquals(2_537_026L, summary.previousCycleSmsNetPaise)
        assertEquals(2_733_626L, summary.previousCyclePaidPaise)
        assertEquals(0L, summary.previousBillRemainingPaise)
        assertEquals(164_000L, summary.currentCycleSpendsPaise)
    }

    @Test
    fun manuallySettledDueDateMarksOnlyMatchingPreviousBillPaid() {
        val cycleConfig = CardBillingConfig(statementDay = 19, dueDay = 5)
        val txns = listOf(
            spend(1, 500_000, 2026, 11, 10),
            spend(2, 200_000, 2026, 12, 3),
        )
        val dueDec5 = LocalDate.of(2026, 12, 5)
        val summary = CardCycleCalculator.summarize(
            cardTransactions = txns,
            config = cycleConfig,
            today = LocalDate.of(2026, 12, 10),
            zone = zone,
            manuallySettledDueDates = setOf(dueDec5),
        )

        assertEquals(0L, summary.previousBillRemainingPaise)
        assertEquals(500_000L, summary.previousCyclePaidPaise)
        assertTrue(summary.previousBillSettled)
        assertTrue(summary.previousBillMarkedPaid)
        assertEquals(200_000L, summary.totalOutstandingPaise)

        // Next month's previous bill (due Jan 5) is unaffected by Dec 5 mark.
        val nextMonthSummary = CardCycleCalculator.summarize(
            cardTransactions = txns,
            config = cycleConfig,
            today = LocalDate.of(2026, 12, 25),
            zone = zone,
            manuallySettledDueDates = setOf(dueDec5),
        )
        assertEquals(200_000L, nextMonthSummary.previousBillRemainingPaise)
        assertFalse(nextMonthSummary.previousBillMarkedPaid)
    }

    @Test
    fun noStatementGracePaymentWithinToleranceSettlesPreviousBill() {
        val cycleConfig = CardBillingConfig(statementDay = 19, dueDay = 5)
        val txns = listOf(
            spend(1, 813_400, 2026, 10, 5),      // Sep 20 - Oct 19 cycle
            repayment(2, 787_900, 2026, 10, 31), // grace window of the Sep 20 - Oct 19 bill
        )

        val summary = CardCycleCalculator.summarize(
            cardTransactions = txns,
            config = cycleConfig,
            today = LocalDate.of(2026, 12, 4),
            selectedMonth = YearMonth.of(2026, 11),
            zone = zone,
        )

        assertEquals(813_400L, summary.previousCycleBilledPaise)
        assertEquals(787_900L, summary.previousCyclePaidPaise)
        assertEquals(0L, summary.previousBillRemainingPaise)
        assertTrue(summary.previousBillSettled)
        assertFalse(summary.previousBillMarkedPaid)
        assertEquals(813_400L, summary.previousCycleSmsNetPaise)
    }

    @Test
    fun statementAmountDisablesToleranceForPreviousBill() {
        val cycleConfig = CardBillingConfig(statementDay = 19, dueDay = 5)
        val txns = listOf(
            spend(1, 813_400, 2026, 10, 5),
            statement(2, 813_400, 2026, 11, 1, 2026, 11, 5),
            repayment(3, 787_900, 2026, 10, 31),
        )

        val summary = CardCycleCalculator.summarize(
            cardTransactions = txns,
            config = cycleConfig,
            today = LocalDate.of(2026, 12, 4),
            selectedMonth = YearMonth.of(2026, 11),
            zone = zone,
        )

        assertEquals(813_400L, summary.previousCycleBilledPaise)
        assertEquals(787_900L, summary.previousCyclePaidPaise)
        assertEquals(25_500L, summary.previousBillRemainingPaise)
        assertFalse(summary.previousBillSettled)
    }

    @Test
    fun statementAmountDisablesToleranceForTargetBill() {
        val cycleConfig = CardBillingConfig(statementDay = 19, dueDay = 5)
        val base = listOf(
            spend(1, 813_400, 2026, 10, 25),
            repayment(2, 787_900, 2026, 11, 28),
        )
        val toleranceSummary = CardCycleCalculator.summarize(
            cardTransactions = base,
            config = cycleConfig,
            today = LocalDate.of(2026, 12, 4),
            selectedMonth = YearMonth.of(2026, 11),
            zone = zone,
        )
        assertTrue(toleranceSummary.targetBillSettled)
        assertEquals(787_900L, toleranceSummary.targetCyclePaidPaise)

        val withStatement = CardCycleCalculator.summarize(
            cardTransactions = base + statement(3, 813_400, 2026, 11, 25, 2026, 12, 5),
            config = cycleConfig,
            today = LocalDate.of(2026, 12, 4),
            selectedMonth = YearMonth.of(2026, 11),
            zone = zone,
        )
        assertFalse(withStatement.targetBillSettled)
        assertEquals(787_900L, withStatement.targetCyclePaidPaise)
    }

    @Test
    fun overpaymentClampsPreviousBillRemainingToZero() {
        val cycleConfig = CardBillingConfig(statementDay = 19, dueDay = 5)
        val txns = listOf(
            spend(1, 2_537_026, 2026, 10, 25), // Oct 20 - Nov 19 cycle
            repayment(2, 2_733_626, 2026, 11, 30),
            spend(3, 164_000, 2026, 12, 3),
        )

        val summary = CardCycleCalculator.summarize(
            cardTransactions = txns,
            config = cycleConfig,
            today = LocalDate.of(2026, 12, 4),
            zone = zone,
        )

        assertEquals(2_537_026L, summary.previousCycleBilledPaise)
        assertEquals(2_733_626L, summary.previousCyclePaidPaise)
        assertEquals(0L, summary.previousBillRemainingPaise)
        assertTrue(summary.previousBillSettled)
        assertEquals(164_000L, summary.currentCycleSpendsPaise)
        assertEquals(164_000L, summary.totalOutstandingPaise)
    }

    @Test
    fun priorCyclePurchaseDoesNotAbsorbNextCycleRefund() {
        val cycleConfig = CardBillingConfig(statementDay = 19, dueDay = 5)
        val purchase = spend(1, 100_000, 2026, 11, 25)
        val refund = CardCycleTxn(
            id = 2,
            amountPaise = 20_000,
            dateMs = ms(2026, 12, 22),
            smsTimeMs = ms(2026, 12, 22),
            smsType = "transaction",
            transactionType = "credit",
            transactionCategory = "refund",
            linkKind = LinkKinds.REFUND,
            linkedTxnId = purchase.id,
        )
        val nextCycleSpend = spend(3, 50_000, 2026, 12, 23)
        val txns = listOf(purchase, refund, nextCycleSpend)

        val purchaseCycle = CardCycleCalculator.summarize(
            cardTransactions = txns,
            config = cycleConfig,
            today = LocalDate.of(2026, 12, 25),
            selectedMonth = YearMonth.of(2026, 12),
            zone = zone,
        )
        val refundCycle = CardCycleCalculator.summarize(
            cardTransactions = txns,
            config = cycleConfig,
            today = LocalDate.of(2026, 12, 25),
            selectedMonth = YearMonth.of(2027, 1),
            zone = zone,
        )

        assertEquals(100_000L, purchaseCycle.currentCycleSpendsPaise)
        assertEquals(30_000L, refundCycle.currentCycleSpendsPaise)
    }

    @Test
    fun refundOnlyOpenCycleKeepsCreditInOutstanding() {
        val cycleConfig = CardBillingConfig(statementDay = 19, dueDay = 5)
        val purchase = spend(1, 100_000, 2026, 11, 25)
        val refund = CardCycleTxn(
            id = 2,
            amountPaise = 20_000,
            dateMs = ms(2026, 12, 22),
            smsTimeMs = ms(2026, 12, 22),
            smsType = "transaction",
            transactionType = "credit",
            transactionCategory = "refund",
            linkKind = LinkKinds.REFUND,
            linkedTxnId = purchase.id,
        )

        val summary = CardCycleCalculator.summarize(
            cardTransactions = listOf(purchase, refund),
            config = cycleConfig,
            today = LocalDate.of(2026, 12, 25),
            zone = zone,
        )

        assertEquals(-20_000L, summary.currentCycleSpendsPaise)
        assertEquals(100_000L, summary.previousCycleBilledPaise)
        assertEquals(100_000L, summary.previousBillRemainingPaise)
        assertEquals(80_000L, summary.totalOutstandingPaise)
        assertFalse(summary.targetBillSettled)
        assertFalse(summary.previousBillSettled)
    }

    @Test
    fun refundOnlyClosedCycleIsCreditNotNegativeBillOrSettled() {
        val cycleConfig = CardBillingConfig(statementDay = 19, dueDay = 5)
        val refund = CardCycleTxn(
            id = 1,
            amountPaise = 20_000,
            dateMs = ms(2026, 11, 25),
            smsTimeMs = ms(2026, 11, 25),
            smsType = "transaction",
            transactionType = "credit",
            transactionCategory = "refund",
        )

        val summary = CardCycleCalculator.summarize(
            cardTransactions = listOf(refund),
            config = cycleConfig,
            today = LocalDate.of(2026, 12, 25),
            selectedMonth = YearMonth.of(2026, 12),
            zone = zone,
        )

        assertEquals(-20_000L, summary.currentCycleSpendsPaise)
        assertEquals(0L, summary.previousCycleBilledPaise)
        assertEquals(0L, summary.previousBillRemainingPaise)
        assertEquals(-20_000L, summary.totalOutstandingPaise)
        assertFalse(summary.targetBillSettled)
        assertFalse(summary.previousBillSettled)
    }

    @Test
    fun previousCycleCreditCarriesIntoOpenCycleOutstanding() {
        val cycleConfig = CardBillingConfig(statementDay = 19, dueDay = 5)
        val purchase = spend(1, 100_000, 2026, 10, 25)
        val refund = CardCycleTxn(
            id = 2,
            amountPaise = 20_000,
            dateMs = ms(2026, 11, 25),
            smsTimeMs = ms(2026, 11, 25),
            smsType = "transaction",
            transactionType = "credit",
            transactionCategory = "refund",
            linkKind = LinkKinds.REFUND,
            linkedTxnId = purchase.id,
        )
        val currentSpend = spend(3, 50_000, 2026, 12, 23)

        val summary = CardCycleCalculator.summarize(
            cardTransactions = listOf(purchase, refund, currentSpend),
            config = cycleConfig,
            today = LocalDate.of(2026, 12, 25),
            zone = zone,
        )

        assertEquals(-20_000L, summary.previousCycleSmsNetPaise)
        assertEquals(0L, summary.previousCycleBilledPaise)
        assertEquals(0L, summary.previousBillRemainingPaise)
        assertEquals(50_000L, summary.currentCycleSpendsPaise)
        assertEquals(30_000L, summary.totalOutstandingPaise)
        assertFalse(summary.previousBillSettled)
    }
}
