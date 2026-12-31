package app.track.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class HomeSummaryGraphTest {

    @Test
    fun zeroSpendAndInvalidScaleStayAtZero() {
        assertEquals(0f, monthSpendRatio(0L, 100_000L))
        assertEquals(0f, monthSpendRatio(10_000L, 0L))
        assertEquals(0f, monthSpendRatio(-1L, 100_000L))
    }

    @Test
    fun ratioPreservesMonthlyProportions() {
        assertEquals(0.25f, monthSpendRatio(25_000L, 100_000L))
        assertEquals(1f, monthSpendRatio(100_000L, 100_000L))
    }

    @Test
    fun ratioIsBoundedForUnexpectedInputs() {
        assertEquals(1f, monthSpendRatio(200_000L, 100_000L))
        assertEquals(0.5f, monthSpendRatio(Long.MAX_VALUE / 2L, Long.MAX_VALUE))
    }

    @Test
    fun barGeometryUsesExactProportions() {
        val plotHeightPx = 80f
        assertEquals(0f, monthSpendBarHeight(0L, 100_000L, plotHeightPx))
        assertEquals(20f, monthSpendBarHeight(25_000L, 100_000L, plotHeightPx))
        assertEquals(80f, monthSpendBarHeight(100_000L, 100_000L, plotHeightPx))
    }

    @Test
    fun inkLineBreaksAtMonthsWithoutSpending() {
        assertEquals(
            listOf(0..0, 2..3, 6..6),
            monthSpendLineSegments(listOf(12_000L, 0L, 4_000L, 9_000L, 0L, 0L, 1_500L)),
        )
    }

    @Test
    fun inkLineSpansUninterruptedMonths() {
        assertEquals(
            listOf(0..4),
            monthSpendLineSegments(listOf(1L, 2L, 3L, 4L, 5L)),
        )
    }

    @Test
    fun inkLineIsEmptyWhenNothingWasSpent() {
        assertEquals(emptyList<IntRange>(), monthSpendLineSegments(listOf(0L, 0L, -1L)))
        assertEquals(emptyList<IntRange>(), monthSpendLineSegments(emptyList()))
    }

    @Test
    fun inkLineIgnoresLeadingAndTrailingEmptyMonths() {
        assertEquals(
            listOf(1..2),
            monthSpendLineSegments(listOf(0L, 1_000L, 2_000L, 0L)),
        )
    }
}
