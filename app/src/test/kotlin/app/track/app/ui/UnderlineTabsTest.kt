package app.track.app.ui

import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

class UnderlineTabsTest {

    @Test
    fun `month tabs shorten labels and show the year on january or older years`() {
        val current = YearMonth.of(2026, 12)

        assertEquals("Dec", formatMonthTabLabel(YearMonth.of(2026, 12), current))
        assertEquals("Nov", formatMonthTabLabel(YearMonth.of(2026, 11), current))
        assertEquals("Jan '26", formatMonthTabLabel(YearMonth.of(2026, 1), current))
        assertEquals("Dec '25", formatMonthTabLabel(YearMonth.of(2025, 12), current))
        assertEquals("Jan '27", formatMonthTabLabel(YearMonth.of(2027, 1), current))
        assertEquals("Jan '27", formatMonthTabLabel(YearMonth.of(2027, 1), YearMonth.of(2027, 1)))
    }

    @Test
    fun `month tab selection index accounts for the leading all tab`() {
        val bars = listOf(
            MonthSpendBar(YearMonth.of(2026, 11), 20_000L),
            MonthSpendBar(YearMonth.of(2026, 12), 30_000L),
        )

        assertEquals(0, monthTabSelectedIndex(bars, selectedMonth = null, allSelected = true))
        assertEquals(-1, monthTabSelectedIndex(bars, selectedMonth = null, allSelected = false))
        assertEquals(1, monthTabSelectedIndex(bars, selectedMonth = YearMonth.of(2026, 11), allSelected = false))
        assertEquals(2, monthTabSelectedIndex(bars, selectedMonth = YearMonth.of(2026, 12), allSelected = false))
        assertEquals(-1, monthTabSelectedIndex(bars, selectedMonth = YearMonth.of(2026, 10), allSelected = false))
    }

    @Test
    fun `underline slide decays the offset from the old tab and resizes the width`() {
        assertEquals(-100f, underlineSlideOffset(fromOffset = -100f, fraction = 0f))
        assertEquals(-50f, underlineSlideOffset(fromOffset = -100f, fraction = 0.5f))
        assertEquals(0f, underlineSlideOffset(fromOffset = 100f, fraction = 1f))
        assertEquals(100f, underlineSlideOffset(fromOffset = 100f, fraction = 0f))

        assertEquals(40f, underlineSlideWidth(fromWidth = 40f, toWidth = 80f, fraction = 0f))
        assertEquals(80f, underlineSlideWidth(fromWidth = 40f, toWidth = 80f, fraction = 1f))
        assertEquals(60f, underlineSlideWidth(fromWidth = 40f, toWidth = 80f, fraction = 0.5f))
        assertEquals(60f, underlineSlideWidth(fromWidth = 80f, toWidth = 40f, fraction = 0.5f))
    }

    @Test
    fun `month tab selected key matches the underline slots`() {
        val bars = listOf(
            MonthSpendBar(YearMonth.of(2026, 11), 20_000L),
            MonthSpendBar(YearMonth.of(2026, 12), 30_000L),
        )

        assertEquals("month-tab-2026-12", monthTabKey(YearMonth.of(2026, 12)))
        assertEquals(
            MONTH_TAB_ALL_KEY,
            monthTabSelectedKey(bars, selectedMonth = YearMonth.of(2026, 12), allSelected = true),
        )
        assertEquals(
            monthTabKey(YearMonth.of(2026, 11)),
            monthTabSelectedKey(bars, selectedMonth = YearMonth.of(2026, 11), allSelected = false),
        )
        assertEquals(null, monthTabSelectedKey(bars, selectedMonth = null, allSelected = false))
        assertEquals(
            null,
            monthTabSelectedKey(bars, selectedMonth = YearMonth.of(2026, 10), allSelected = false),
        )
    }
}
