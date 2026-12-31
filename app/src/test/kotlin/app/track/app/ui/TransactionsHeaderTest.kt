package app.track.app.ui

import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransactionsHeaderTest {

    @Test
    fun `chip strip is a little wider than the list rows and inside its fade band`() {
        assertTrue(ChipRowInsetDp in 1 until ListRowInsetDp)
        assertEquals(ChipRowInsetDp + ChipEdgeFadeDp, ChipEdgeFadeBandDp)
        assertTrue(ChipEdgeFadeBandDp > ChipRowInsetDp)
    }

    @Test
    fun `top fade covers the clipped card sliver and is not gated on scroll progress`() {
        assertTrue(ListTopFadeDp in 12..24)
        assertTrue(shouldShowTopListFade(canScrollBackward = true))
        assertFalse(shouldShowTopListFade(canScrollBackward = false))
    }

    @Test
    fun `header elevation drops while chips are pinned unless month strip is open`() {
        assertFalse(shouldElevateHeader(canScrollBackward = false, chipsPinned = false, monthStripVisible = false))
        assertTrue(shouldElevateHeader(canScrollBackward = true, chipsPinned = false, monthStripVisible = false))
        assertFalse(shouldElevateHeader(canScrollBackward = true, chipsPinned = true, monthStripVisible = false))
        assertTrue(shouldElevateHeader(canScrollBackward = true, chipsPinned = true, monthStripVisible = true))
    }

    @Test
    fun `scroll edge fades ease instead of popping`() {
        assertTrue(ScrollFadeMillis in 160..200)
    }

    @Test
    fun `search stays hidden while the summary or balance cards are on screen`() {
        assertFalse(
            shouldShowInlineSearch(
                query = "",
                firstVisibleItemIndex = 1,
                summaryOrBalancesVisible = true,
            ),
        )
        assertFalse(
            shouldShowInlineSearch(
                query = "",
                firstVisibleItemIndex = 6,
                summaryOrBalancesVisible = true,
            ),
        )
    }

    @Test
    fun `search appears once the summary and balance cards leave the top`() {
        assertTrue(
            shouldShowInlineSearch(
                query = "",
                firstVisibleItemIndex = 1,
                summaryOrBalancesVisible = false,
            ),
        )
        assertTrue(
            shouldShowInlineSearch(
                query = "",
                firstVisibleItemIndex = 6,
                summaryOrBalancesVisible = false,
            ),
        )
    }

    @Test
    fun `the first list item alone does not swap the header`() {
        assertFalse(
            shouldShowInlineSearch(
                query = "",
                firstVisibleItemIndex = 0,
                summaryOrBalancesVisible = false,
            ),
        )
    }

    @Test
    fun `a typed query keeps the search visible at the top`() {
        assertTrue(
            shouldShowInlineSearch(
                query = "synthetic payee",
                firstVisibleItemIndex = 0,
                summaryOrBalancesVisible = true,
            ),
        )
    }

    @Test
    fun `explicitly opening search shows inline search at the top`() {
        assertTrue(
            shouldShowInlineSearch(
                query = "",
                firstVisibleItemIndex = 0,
                summaryOrBalancesVisible = true,
                searchOpen = true,
            ),
        )
    }

    @Test
    fun `month stepping navigates chronologically and recovers from all months`() {
        val bars = listOf(
            MonthSpendBar(YearMonth.of(2026, 10), 10_000L),
            MonthSpendBar(YearMonth.of(2026, 11), 20_000L),
            MonthSpendBar(YearMonth.of(2026, 12), 30_000L),
        )

        assertEquals(
            YearMonth.of(2026, 11),
            stepMonthBackward(bars, YearMonth.of(2026, 12), isAllOrCustom = false),
        )
        assertNull(stepMonthBackward(bars, YearMonth.of(2026, 10), isAllOrCustom = false))
        assertEquals(
            YearMonth.of(2026, 12),
            stepMonthBackward(bars, YearMonth.of(2026, 10), isAllOrCustom = true),
        )

        assertEquals(
            YearMonth.of(2026, 12),
            stepMonthForward(bars, YearMonth.of(2026, 11), isAllOrCustom = false),
        )
        assertNull(stepMonthForward(bars, YearMonth.of(2026, 12), isAllOrCustom = false))
        assertNull(stepMonthForward(bars, YearMonth.of(2026, 11), isAllOrCustom = true))
    }
}
