package app.track.app.ui

import app.track.core.parser.CardCycleSummary
import app.track.core.parser.CardCycleWindow
import app.track.core.parser.Paise
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HomeNextCardBillSelectionTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    @Test
    fun earliestUnpaidPreviousBillWinsOverEarlierUpcomingDueDate() {
        val earlierCycleDue = card(
            entry = "CARD_A",
            previousRemainingPaise = 100_000L,
            previousDueDate = LocalDate.of(2026, 12, 5),
            windowDueDate = LocalDate.of(2026, 12, 20),
        )
        val olderUnpaidBill = card(
            entry = "CARD_B",
            previousRemainingPaise = 250_000L,
            previousDueDate = LocalDate.of(2026, 11, 5),
            windowDueDate = LocalDate.of(2027, 1, 5),
        )

        assertEquals("CARD_B", selectNextCardBill(listOf(earlierCycleDue, olderUnpaidBill))?.entry)
    }

    @Test
    fun settledPreviousBillFallsThroughToEarliestUpcomingDueDate() {
        val laterWindow = card(
            entry = "CARD_A",
            previousRemainingPaise = 0L,
            previousBilledPaise = 300_000L,
            previousPaidPaise = 300_000L,
            previousDueDate = LocalDate.of(2026, 12, 5),
            windowDueDate = LocalDate.of(2027, 1, 5),
        )
        val earlierWindow = card(
            entry = "CARD_B",
            previousRemainingPaise = 0L,
            previousBilledPaise = 300_000L,
            previousPaidPaise = 300_000L,
            previousDueDate = LocalDate.of(2026, 11, 5),
            windowDueDate = LocalDate.of(2026, 12, 20),
        )

        assertEquals("CARD_B", selectNextCardBill(listOf(laterWindow, earlierWindow))?.entry)
    }

    @Test
    fun bankBalancesAndCardsWithoutCyclesAreIgnored() {
        val bank = AccountBalanceSummary(
            entry = "BANK",
            pan = null,
            isCard = false,
            amountPaise = 500_000L,
            subtitle = "Balance",
            updatedAtMs = 1L,
        )
        val cardWithoutCycle = AccountBalanceSummary(
            entry = "CARD_EMPTY",
            pan = null,
            isCard = true,
            amountPaise = 0L,
            subtitle = "Cycle",
            updatedAtMs = 2L,
        )
        val eligible = card(
            entry = "CARD_READY",
            previousRemainingPaise = 0L,
            previousDueDate = LocalDate.of(2026, 12, 5),
            windowDueDate = LocalDate.of(2027, 1, 5),
        )

        assertEquals(
            "CARD_READY",
            selectNextCardBill(listOf(bank, cardWithoutCycle, eligible))?.entry,
        )
        assertNull(selectNextCardBill(listOf(bank, cardWithoutCycle)))
    }

    @Test
    fun equalDueDatesUseEntryThenPanAsStableTieBreakers() {
        val sbi = card(
            entry = "SBI",
            pan = "1111",
            previousRemainingPaise = 0L,
            previousDueDate = LocalDate.of(2026, 12, 5),
            windowDueDate = LocalDate.of(2027, 1, 5),
        )
        val hdfc = card(
            entry = "HDFC",
            pan = "2222",
            previousRemainingPaise = 0L,
            previousDueDate = LocalDate.of(2026, 12, 5),
            windowDueDate = LocalDate.of(2027, 1, 5),
        )

        assertEquals("HDFC", selectNextCardBill(listOf(sbi, hdfc))?.entry)
    }

    @Test
    fun scheduledCardBillAppearsOnlyForTheSingleCurrentMonth() {
        val eligible = card(
            entry = "CARD_CURRENT",
            previousRemainingPaise = 0L,
            previousDueDate = LocalDate.of(2026, 12, 5),
            windowDueDate = LocalDate.of(2027, 1, 5),
        )
        val balances = listOf(eligible)
        val currentMonth = YearMonth.of(2026, 12)

        assertEquals(
            eligible,
            selectHomeCardBillForMonth(balances, currentMonth, currentMonth, showAllMonths = false),
        )
        assertNull(
            selectHomeCardBillForMonth(
                balances,
                YearMonth.of(2026, 11),
                currentMonth,
                showAllMonths = false,
            ),
        )
        assertNull(selectHomeCardBillForMonth(balances, currentMonth, currentMonth, showAllMonths = true))
    }

    @Test
    fun homeCardBillsAppearForSelectedPastMonthToo() {
        val eligible = card(
            entry = "CARD_PAST",
            previousRemainingPaise = 0L,
            previousDueDate = LocalDate.of(2026, 11, 5),
            windowDueDate = LocalDate.of(2026, 12, 5),
        )
        val currentMonth = YearMonth.of(2026, 12)
        val pastMonth = YearMonth.of(2026, 11)

        assertEquals(
            listOf(eligible),
            selectHomeCardBillsForMonth(listOf(eligible), pastMonth, currentMonth, showAllMonths = false),
        )
        assertEquals(
            emptyList(),
            selectHomeCardBillsForMonth(listOf(eligible), pastMonth, currentMonth, showAllMonths = true),
        )
    }

    private fun card(
        entry: String,
        previousRemainingPaise: Paise,
        previousDueDate: LocalDate,
        windowDueDate: LocalDate,
        pan: String? = "9999",
        previousBilledPaise: Paise = previousRemainingPaise,
        previousPaidPaise: Paise = 0L,
    ): AccountBalanceSummary {
        val startDate = windowDueDate.minusMonths(2)
        val closeDate = windowDueDate.minusMonths(1).withDayOfMonth(19)
        val window = CardCycleWindow(
            startDate = startDate,
            closeDate = closeDate,
            dueDate = windowDueDate,
            startMs = startDate.atStartOfDay(zone).toInstant().toEpochMilli(),
            endInclusiveMs = closeDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L,
        )
        return AccountBalanceSummary(
            entry = entry,
            pan = pan,
            isCard = true,
            amountPaise = previousRemainingPaise + 100_000L,
            subtitle = "Cycle",
            updatedAtMs = 1L,
            cycleSummary = CardCycleSummary(
                window = window,
                isCurrentOpenCycle = true,
                currentCycleSpendsPaise = 100_000L,
                previousCycleBilledPaise = previousBilledPaise,
                previousCyclePaidPaise = previousPaidPaise,
                previousBillRemainingPaise = previousRemainingPaise,
                previousDueDate = previousDueDate,
                totalOutstandingPaise = previousRemainingPaise + 100_000L,
            ),
        )
    }
}
