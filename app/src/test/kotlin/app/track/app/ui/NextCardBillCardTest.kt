package app.track.app.ui

import app.track.core.parser.CardCycleSummary
import app.track.core.parser.CardCycleWindow
import app.track.core.parser.Paise
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class NextCardBillCardTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val openPreviousDue = LocalDate.of(2026, 12, 5)
    private val closedPreviousDue = LocalDate.of(2026, 11, 5)

    private val openWindow = window(
        startDate = LocalDate.of(2026, 11, 20),
        closeDate = LocalDate.of(2026, 12, 19),
        dueDate = LocalDate.of(2027, 1, 5),
    )
    private val closedWindow = window(
        startDate = LocalDate.of(2026, 10, 20),
        closeDate = LocalDate.of(2026, 11, 19),
        dueDate = LocalDate.of(2026, 12, 5),
    )

    @Test
    fun openPreviousBillBalanceWinsOverOtherFlags() {
        val openCycleWithOnePaisaRemaining = summary(
            isOpen = true,
            currentSpendPaise = 325_900L,
            previousBilledPaise = 500_000L,
            previousPaidPaise = 499_999L,
            previousRemainingPaise = 1L,
        )
        assertEquals(NextBillState.PREVIOUS_BILL_DUE, nextBillState(openCycleWithOnePaisaRemaining))
    }

    @Test
    fun closedSettledTargetWinsOverPriorCycleRemainder() {
        val closedCycleWithSettledTarget = summary(
            isOpen = false,
            currentSpendPaise = 425_000L,
            previousBilledPaise = 500_000L,
            previousPaidPaise = 200_000L,
            previousRemainingPaise = 300_000L,
            targetPaidPaise = 750_000L,
            targetBillSettled = true,
        )
        assertEquals(NextBillState.CLOSED_BILL_SETTLED, nextBillState(closedCycleWithSettledTarget))

        val closedCycleWithPartPaidTarget = summary(
            isOpen = false,
            currentSpendPaise = 100_000L,
            previousBilledPaise = 200_000L,
            previousPaidPaise = 50_000L,
            previousRemainingPaise = 150_000L,
            targetPaidPaise = 75_000L,
            targetBillSettled = false,
        )
        assertEquals(NextBillState.PREVIOUS_BILL_DUE, nextBillState(closedCycleWithPartPaidTarget))
    }

    @Test
    fun currentOpenCycleWithProvenPreviousSettlementIsPreviousBillSettled() {
        val cycle = summary(
            isOpen = true,
            currentSpendPaise = 325_900L,
            previousBilledPaise = 500_000L,
            previousPaidPaise = 500_000L,
            previousRemainingPaise = 0L,
        )

        assertEquals(NextBillState.PREVIOUS_BILL_SETTLED, nextBillState(cycle))
    }

    @Test
    fun currentOpenCycleWithoutPreviousBillIsCurrentCycle() {
        val cycle = summary(isOpen = true, currentSpendPaise = 0L)

        assertEquals(NextBillState.CURRENT_CYCLE, nextBillState(cycle))
    }

    @Test
    fun closedCycleWithSettledTargetIsClosedBillSettled() {
        val cycle = summary(
            isOpen = false,
            currentSpendPaise = 425_000L,
            targetPaidPaise = 425_000L,
            targetBillSettled = true,
        )

        assertEquals(NextBillState.CLOSED_BILL_SETTLED, nextBillState(cycle))
    }

    @Test
    fun closedCycleWithPaymentButNoSettlementIsPartPaid() {
        val cycle = summary(
            isOpen = false,
            currentSpendPaise = 425_000L,
            targetPaidPaise = 250_000L,
            targetBillSettled = false,
        )

        assertEquals(NextBillState.CLOSED_CYCLE_PART_PAID, nextBillState(cycle))
    }

    @Test
    fun closedCycleWithoutPaymentOrSettlementIsClosedCycle() {
        val noPreviousBill = summary(isOpen = false, currentSpendPaise = 0L)
        assertEquals(NextBillState.CLOSED_CYCLE, nextBillState(noPreviousBill))

        val previousBillSettledButTargetUnpaid = summary(
            isOpen = false,
            currentSpendPaise = 425_000L,
            previousBilledPaise = 500_000L,
            previousPaidPaise = 500_000L,
            previousRemainingPaise = 0L,
            targetPaidPaise = 0L,
            targetBillSettled = false,
        )
        assertEquals(NextBillState.CLOSED_CYCLE, nextBillState(previousBillSettledButTargetUnpaid))
    }

    private fun summary(
        isOpen: Boolean,
        currentSpendPaise: Paise = 0L,
        previousBilledPaise: Paise = 0L,
        previousPaidPaise: Paise = 0L,
        previousRemainingPaise: Paise = 0L,
        targetPaidPaise: Paise = 0L,
        targetBillSettled: Boolean = false,
        window: CardCycleWindow = if (isOpen) openWindow else closedWindow,
        previousDueDate: LocalDate = if (isOpen) openPreviousDue else closedPreviousDue,
    ): CardCycleSummary = CardCycleSummary(
        window = window,
        isCurrentOpenCycle = isOpen,
        currentCycleSpendsPaise = currentSpendPaise,
        previousCycleBilledPaise = previousBilledPaise,
        previousCyclePaidPaise = previousPaidPaise,
        previousBillRemainingPaise = previousRemainingPaise,
        previousDueDate = previousDueDate,
        totalOutstandingPaise = if (isOpen) {
            currentSpendPaise + previousRemainingPaise
        } else {
            currentSpendPaise
        },
        targetBillSettled = targetBillSettled,
        previousCycleSmsNetPaise = previousBilledPaise,
        targetCyclePaidPaise = targetPaidPaise,
    )

    private fun window(
        startDate: LocalDate,
        closeDate: LocalDate,
        dueDate: LocalDate,
    ): CardCycleWindow = CardCycleWindow(
        startDate = startDate,
        closeDate = closeDate,
        dueDate = dueDate,
        startMs = startDate.atStartOfDay(zone).toInstant().toEpochMilli(),
        endInclusiveMs = closeDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L,
    )
}
