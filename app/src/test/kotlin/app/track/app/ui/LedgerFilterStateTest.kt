package app.track.app.ui

import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LedgerFilterStateTest {

    private val october = YearMonth.of(2025, 10)
    private val november = YearMonth.of(2025, 11)
    private val december = YearMonth.of(2025, 12)
    private val afterAllBars = YearMonth.of(2026, 1)

    private val accounts = linkedSetOf(
        AccountFilterOption.Source("Synthetic Bank"),
        AccountFilterOption.BankAccount(
            entry = "Synthetic Bank",
            pan = "1234",
            singleBankForEntry = false,
            panAliases = setOf("4321", "8765"),
        ),
        AccountFilterOption.BankAccount(
            entry = "Synthetic Cash",
            pan = null,
            singleBankForEntry = true,
        ),
        AccountFilterOption.CreditCard(entry = "Synthetic Card", pan = "9999"),
        AccountFilterOption.CreditCard(entry = "Synthetic Card", pan = null),
    )

    private fun bar(month: YearMonth, spendsPaise: Long = 0L) = MonthSpendBar(month, spendsPaise)

    private fun roundTrip(state: LedgerFilterState): LedgerFilterSnapshot =
        decodeLedgerFilterSnapshot(encodeLedgerFilterSnapshot(state.snapshot()))!!

    private fun restored(state: LedgerFilterState): LedgerFilterState =
        roundTrip(state).toState(restoredFromSavedState = true)

    @Test
    fun `snapshot round trip preserves every date filter variant`() {
        val dateFilters = listOf(
            DateFilter.None,
            DateFilter.Last7Days,
            DateFilter.Last30Days,
            DateFilter.Custom(startMs = 1_760_000_000_123L, endMs = 1_760_999_999_999L),
        )

        for (dateFilter in dateFilters) {
            val state = LedgerFilterState(
                selectedMonth = october,
                showAllMonths = true,
                dateFilter = dateFilter,
                selectedAccounts = accounts,
            )

            assertEquals(state.snapshot(), roundTrip(state))
        }
    }

    @Test
    fun `restored state exposes the same selections as the original`() {
        val state = LedgerFilterState(
            selectedMonth = october,
            showAllMonths = false,
            dateFilter = DateFilter.Custom(1_760_000_000_123L, 1_760_999_999_999L),
            selectedAccounts = accounts,
        )

        val copy = roundTrip(state).toState()

        assertEquals(state.selectedMonth, copy.selectedMonth)
        assertEquals(state.showAllMonths, copy.showAllMonths)
        assertEquals(state.dateFilter, copy.dateFilter)
        assertEquals(state.selectedAccounts, copy.selectedAccounts)
    }

    @Test
    fun `account selection encoding is deterministic regardless of set insertion order`() {
        val forward = LinkedHashSet<AccountFilterOption>()
        accounts.forEach { forward += it }
        val reversed = LinkedHashSet<AccountFilterOption>()
        accounts.toList().reversed().forEach { reversed += it }

        val first = LedgerFilterState(december, selectedAccounts = forward).snapshot()
        val second = LedgerFilterState(december, selectedAccounts = reversed).snapshot()

        assertEquals(forward, reversed)
        assertEquals(encodeLedgerFilterSnapshot(first), encodeLedgerFilterSnapshot(second))
    }

    @Test
    fun `mutations after recreation are encoded independently`() {
        val original = LedgerFilterState(october, selectedAccounts = setOf(accounts.first()))
        val copy = restored(original)

        copy.selectedMonth = november
        copy.showAllMonths = true
        copy.dateFilter = DateFilter.Last30Days
        copy.selectedAccounts = setOf(AccountFilterOption.Source("Synthetic Other Bank"))

        assertNotEquals(original.snapshot(), copy.snapshot())
        assertEquals(copy.snapshot(), roundTrip(copy))
        assertEquals(october, original.selectedMonth)
        assertEquals(setOf(accounts.first()), original.selectedAccounts)
    }

    @Test
    fun `restored month survives the first data load and resets on later bar changes`() {
        val state = LedgerFilterState(october)
        val copy = restored(state)

        copy.onMonthBarsChanged(
            listOf(bar(october, 10_000L), bar(december, 20_000L)),
            currentMonth = afterAllBars,
        )
        assertEquals(october, copy.selectedMonth)

        copy.onMonthBarsChanged(
            listOf(bar(october, 10_000L), bar(december, 30_000L)),
            currentMonth = afterAllBars,
        )
        assertEquals(december, copy.selectedMonth)
    }

    @Test
    fun `fresh state resets to the newest bar when the bars change`() {
        val state = LedgerFilterState(october)
        state.selectedMonth = november

        state.onMonthBarsChanged(
            listOf(bar(october, 10_000L), bar(december, 20_000L)),
            currentMonth = afterAllBars,
        )

        assertEquals(december, state.selectedMonth)
    }

    @Test
    fun `fresh state prefers the current month over a listed future month`() {
        val currentMonth = YearMonth.of(2026, 12)
        val january = YearMonth.of(2027, 1)
        val state = LedgerFilterState(october)

        state.onMonthBarsChanged(
            listOf(bar(currentMonth, 10_000L), bar(january, 20_000L)),
            currentMonth = currentMonth,
        )

        assertEquals(currentMonth, state.selectedMonth)
    }

    @Test
    fun `fresh state falls back to the latest earlier month when current month has none`() {
        val currentMonth = YearMonth.of(2026, 12)
        val state = LedgerFilterState(october)

        state.onMonthBarsChanged(
            listOf(bar(october, 10_000L), bar(november, 20_000L)),
            currentMonth = currentMonth,
        )

        assertEquals(november, state.selectedMonth)
    }

    @Test
    fun `fresh state keeps the current month when only future months are listed`() {
        val currentMonth = YearMonth.of(2026, 12)
        val january = YearMonth.of(2027, 1)
        val state = LedgerFilterState(october)

        state.onMonthBarsChanged(listOf(bar(january, 20_000L)), currentMonth = currentMonth)

        assertEquals(currentMonth, state.selectedMonth)
    }

    @Test
    fun `unchanged bars keep a manual month selection`() {
        val bars = listOf(
            bar(october, 10_000L),
            bar(november, 20_000L),
            bar(december, 30_000L),
        )
        val state = LedgerFilterState(october)
        state.onMonthBarsChanged(bars, currentMonth = afterAllBars)

        state.selectedMonth = october
        state.onMonthBarsChanged(bars, currentMonth = afterAllBars)

        assertEquals(october, state.selectedMonth)
    }

    @Test
    fun `empty bars are ignored`() {
        val state = LedgerFilterState(october)

        state.onMonthBarsChanged(emptyList())

        assertEquals(october, state.selectedMonth)
    }

    @Test
    fun `malformed snapshots are rejected instead of partially restored`() {
        val valid = encodeLedgerFilterSnapshot(LedgerFilterState(december).snapshot())

        assertNull(decodeLedgerFilterSnapshot(null))
        assertNull(decodeLedgerFilterSnapshot("not a snapshot"))
        assertNull(decodeLedgerFilterSnapshot(emptyList<Any>()))
        assertNull(decodeLedgerFilterSnapshot(valid.subList(0, valid.size - 1)))
        assertNull(decodeLedgerFilterSnapshot(valid.toMutableList().apply { this[0] = 99 }))

        val invalidMonth = valid.toMutableList().apply { this[2] = 13 }
        assertNull(decodeLedgerFilterSnapshot(invalidMonth))
    }

    @Test
    fun `snapshot encoding contains only bundle safe values`() {
        val encoded = encodeLedgerFilterSnapshot(
            LedgerFilterState(
                selectedMonth = october,
                showAllMonths = true,
                dateFilter = DateFilter.Custom(1L, 2L),
                selectedAccounts = accounts,
            ).snapshot(),
        )

        assertTrue(
            encoded.all {
                it is Int || it is Long || it is Boolean || it is String
            },
        )
    }
}
