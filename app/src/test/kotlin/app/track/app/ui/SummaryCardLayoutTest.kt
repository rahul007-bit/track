package app.track.app.ui

import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SummaryCardLayoutTest {

    @Test
    fun everyThemeStartsWithTheSameTwentySpFigureSize() {
        val plainStart = 24f
        for (art in CardArtStyle.entries) {
            assertEquals(20f, summaryAmountStartSizeSp(art, plainStart))
            assertTrue(SummaryCardAmountStartSp >= SummaryAmountMinSizeSp)
        }
    }

    @Test
    fun shortAmountsStaySideBySideAtStartSize() {
        val widthAtStart = 5.07f * 20f
        val layout = decideSummaryAmountLayout(
            availableWidthDp = summarySharedContentWidthDp(288f),
            spendsWidthAtStartDp = widthAtStart,
            incomeWidthAtStartDp = widthAtStart * 0.1f,
            startFontSizeSp = 20f,
        )
        assertFalse(layout.stacked)
        assertEquals(20f, layout.fontSizeSp)
    }

    @Test
    fun sevenDigitAmountsShrinkALittleAndStaySideBySideAt320dpOnEveryFontScale() {
        val amountWidthAtStart = 130.5f
        for (fs in listOf(1.0f, 1.15f, 1.3f)) {
            val shared = summarySharedContentWidthDp(288f)
            val usable = shared - 1f
            val columnWidth = (usable - SummaryAmountColumnGapDp) / 2f
            val layout = decideSummaryAmountLayout(
                availableWidthDp = shared,
                spendsWidthAtStartDp = amountWidthAtStart * fs,
                incomeWidthAtStartDp = amountWidthAtStart * fs,
                startFontSizeSp = SummaryCardAmountStartSp,
                minFontSizeSp = SummaryAmountMinReadableDp / fs,
            )
            assertFalse(layout.stacked, "7-digit amount should fit side by side at $fs")
            assertTrue(layout.fontSizeSp <= SummaryCardAmountStartSp)
            val physicalSize = layout.fontSizeSp * fs
            assertTrue(physicalSize >= SummaryAmountMinReadableDp - 0.01f, "readable size $physicalSize at $fs")
            val renderedWidth = amountWidthAtStart * fs * (layout.fontSizeSp / SummaryCardAmountStartSp)
            assertTrue(renderedWidth <= columnWidth + 0.01f, "rendered width $renderedWidth > $columnWidth at $fs")
        }
    }

    @Test
    fun trulyHugeAmountsStackAt320dpAndUnstackOnWidePhones() {
        val amountWidthAtStart = 151f
        for (fs in listOf(1.0f, 1.15f, 1.3f)) {
            val narrow = decideSummaryAmountLayout(
                availableWidthDp = summarySharedContentWidthDp(288f),
                spendsWidthAtStartDp = amountWidthAtStart * fs,
                incomeWidthAtStartDp = amountWidthAtStart * fs,
                startFontSizeSp = SummaryCardAmountStartSp,
                minFontSizeSp = SummaryAmountMinReadableDp / fs,
            )
            assertTrue(narrow.stacked, "8-digit amount stacks at 320dp/$fs")
            assertTrue(narrow.fontSizeSp <= SummaryCardAmountStartSp)
            val wide = decideSummaryAmountLayout(
                availableWidthDp = summarySharedContentWidthDp(379f),
                spendsWidthAtStartDp = amountWidthAtStart * fs,
                incomeWidthAtStartDp = amountWidthAtStart * fs,
                startFontSizeSp = SummaryCardAmountStartSp,
                minFontSizeSp = SummaryAmountMinReadableDp / fs,
            )
            assertFalse(wide.stacked, "8-digit amount fits on a 411dp phone at $fs")
            assertTrue(wide.fontSizeSp <= SummaryCardAmountStartSp)
            val usable = summarySharedContentWidthDp(379f) - 1f
            val column = (usable - SummaryAmountColumnGapDp) / 2f
            val renderedWidth = amountWidthAtStart * fs * (wide.fontSizeSp / SummaryCardAmountStartSp)
            assertTrue(renderedWidth <= column + 0.01f, "wide rendered width $renderedWidth > $column")
        }
    }

    @Test
    fun hiddenPlaceholderAlwaysStaysSideBySideAtStartSize() {
        val placeholderWidth = 18f
        for (screenWidth in listOf(320f, 360f, 411f)) {
            for (fs in listOf(1.0f, 1.15f, 1.3f)) {
                val layout = decideSummaryAmountLayout(
                    availableWidthDp = summarySharedContentWidthDp(screenWidth - 32f),
                    spendsWidthAtStartDp = placeholderWidth * fs,
                    incomeWidthAtStartDp = placeholderWidth * fs,
                    startFontSizeSp = SummaryCardAmountStartSp,
                    minFontSizeSp = SummaryAmountMinReadableDp / fs,
                )
                assertFalse(layout.stacked, "hidden at $screenWidth/$fs")
                assertEquals(SummaryCardAmountStartSp, layout.fontSizeSp)
            }
        }
    }

    @Test
    fun largeRequestWithVeryLongAmountsStillFitsStackedWidth() {
        val amountWidthAtStart = 151f
        for (fs in listOf(1.0f, 1.3f, 2.0f)) {
            val shared = summarySharedContentWidthDp(288f)
            val layout = decideSummaryAmountLayout(
                availableWidthDp = shared,
                spendsWidthAtStartDp = amountWidthAtStart * fs,
                incomeWidthAtStartDp = amountWidthAtStart * fs,
                startFontSizeSp = SummaryCardAmountStartSp,
                minFontSizeSp = SummaryAmountMinReadableDp / fs,
            )
            val rendered = amountWidthAtStart * fs * (layout.fontSizeSp / SummaryCardAmountStartSp)
            assertTrue(rendered <= shared - 1f + 0.01f, "rendered $rendered over ${shared - 1f} at $fs")
            assertTrue(layout.fontSizeSp <= SummaryCardAmountStartSp)
        }
    }

    @Test
    fun sideBySideSizeShrinksToFitBothAndUsesWidestFigure() {
        val available = 256f
        val spendsWidth = 7f * 20f
        val incomeWidth = 4f * 20f
        val layout = decideSummaryAmountLayout(
            availableWidthDp = available,
            spendsWidthAtStartDp = spendsWidth,
            incomeWidthAtStartDp = incomeWidth,
            startFontSizeSp = 20f,
            minFontSizeSp = 10f,
        )
        assertFalse(layout.stacked)
        val columnWidth = (available - 1f - SummaryAmountColumnGapDp) / 2f
        val rendered = spendsWidth / 20f * layout.fontSizeSp
        assertTrue(rendered <= columnWidth + 0.001f)
        assertTrue(layout.fontSizeSp < 20f)
    }

    @Test
    fun belowReadableSizeSwitchesToStackedFullWidth() {
        val available = 200f
        val widthAtStart = 12f * 20f
        val layout = decideSummaryAmountLayout(
            availableWidthDp = available,
            spendsWidthAtStartDp = widthAtStart,
            incomeWidthAtStartDp = widthAtStart,
            startFontSizeSp = 20f,
            minFontSizeSp = 16f,
        )
        assertTrue(layout.stacked)
        val rendered = widthAtStart / 20f * layout.fontSizeSp
        assertTrue(rendered <= available - 1f + 0.001f)
    }

    private fun metrics(fontSizeSp: Float, lineHeightSp: Float, fontScale: Float): LedgerTextMetrics {
        val fontDp = fontSizeSp * fontScale
        val lineHeightDp = lineHeightSp * fontScale
        val ascent = 0.9277f * fontDp
        val descent = 0.2441f * fontDp
        val baseline = (lineHeightDp - (ascent + descent)) / 2f + ascent
        return LedgerTextMetrics(heightDp = lineHeightDp, baselineDp = baseline, fontSizeDp = fontDp)
    }

    private fun cardMetrics(fontScale: Float): SummaryCardMetrics {
        fun m(fontSizeSp: Float, lineHeightSp: Float) = metrics(fontSizeSp, lineHeightSp, fontScale)
        return SummaryCardMetrics(
            title = m(16f, 24f),
            insights = m(14f, 20f),
            label = m(12f, 16f),
            amountAtStart = m(20f, 26.6667f),
            chipLabel = m(11f, 16f),
            business = m(12f, 16f),
            heading = m(12f, 16f),
            value = m(11f, 16f),
            month = m(11f, 16f),
            emptyNote = m(12f, 16f),
        )
    }

    @Test
    fun everyThemeComputesTheSameLayoutAndCardHeightForEveryAmountAndWidth() {
        val amounts = linkedMapOf(
            "₹1,234" to 55f,
            "₹12,345.67" to 96f,
            "₹1,23,456.78" to 119f,
            "₹12,34,567.89" to 130.5f,
            "₹1,23,45,678.90" to 151f,
        )
        val hiddenWidth = 18f
        val chipWidthsShown = listOf(105f, 120f, 90f)
        val chipWidthsHidden = listOf(72f, 84f, 68f)
        val screenWidths = listOf(320f, 340f, 360f, 380f, 400f, 411f, 430f)
        val fontScales = listOf(1.0f, 1.15f, 1.3f)
        var checked = 0
        for (screenWidth in screenWidths) {
            val cardWidth = screenWidth - 32f
            val sharedWidth = summarySharedContentWidthDp(cardWidth)
            for (theme in CardArtStyle.entries) {
                val padding = summaryCardContentPadding(theme)
                val inner = cardWidth -
                    padding.calculateLeftPadding(LayoutDirection.Ltr).value -
                    padding.calculateRightPadding(LayoutDirection.Ltr).value
                assertTrue(inner >= sharedWidth - 0.001f, "$theme inner $inner < shared $sharedWidth")
            }
            for (fs in fontScales) {
                for ((amount, widthAtStart) in amounts) {
                    for (hidden in listOf(false, true)) {
                        val effectiveWidth = if (hidden) hiddenWidth else widthAtStart
                        val plansByTheme = CardArtStyle.entries.associateWith { art ->
                            planSummaryCardLayout(
                                SummaryCardPlanInput(
                                    cardWidthDp = cardWidth,
                                    fontScale = fs,
                                    spendsWidthAtStartDp = effectiveWidth * fs,
                                    incomeWidthAtStartDp = effectiveWidth * fs,
                                    metrics = cardMetrics(fs),
                                    hasChart = true,
                                    businessExcluded = false,
                                    chipWidthsDp = if (hidden) chipWidthsHidden else chipWidthsShown,
                                ),
                            )
                        }
                        val reference = plansByTheme.getValue(CardArtStyle.ENGRAVED)
                        if (hidden) {
                            assertFalse(reference.amountLayout.stacked, "hidden must be side by side")
                            assertEquals(SummaryCardAmountStartSp, reference.amountLayout.fontSizeSp)
                        }
                        for ((theme, plan) in plansByTheme) {
                            assertEquals(reference.sharedWidthDp, plan.sharedWidthDp, 0.001f, "$theme width $amount")
                            assertEquals(reference.amountLayout.stacked, plan.amountLayout.stacked, "$theme stacked $amount fs$fs hidden=$hidden")
                            assertEquals(reference.amountLayout.fontSizeSp, plan.amountLayout.fontSizeSp, 0.001f, "$theme font $amount fs$fs")
                            assertEquals(reference.chipRows.size, plan.chipRows.size, "$theme chip rows $amount fs$fs hidden=$hidden")
                            assertEquals(reference.cardHeightDp, plan.cardHeightDp, 0.01f, "$theme height $amount fs$fs hidden=$hidden")
                            assertTrue(
                                kotlin.math.abs(reference.cardHeightDp - plan.cardHeightDp) <= 4f,
                                "$theme height differs more than tolerance",
                            )
                        }
                        checked++
                    }
                }
            }
        }
        assertTrue(checked >= 200, "checked $checked combinations")
    }
}
