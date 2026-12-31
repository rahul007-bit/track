package app.track.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SummaryCardArtTest {

    private val sizes = listOf(
        Triple(96f, 60f, 1f),
        Triple(288f, 180f, 2f),
        Triple(768f, 900f, 3f),
        Triple(960f, 3600f, 3f),
        Triple(640f, 6000f, 2f),
    )

    @Test
    fun noneAndClothDrawNoVectorStrokes() {
        assertTrue(buildSummaryCardArt(CardArtStyle.NONE, 768f, 900f, 3f, Color(0xFFFFB636)).strokes.isEmpty())
        assertTrue(buildSummaryCardArt(CardArtStyle.CLOTH, 768f, 900f, 3f, Color(0xFFFFB636)).strokes.isEmpty())
    }

    @Test
    fun banknoteStripHasWholeWavesFourSymmetricSmoothStrandsAndOneTopLine() {
        val widths = listOf(96f to 1f, 288f to 2f, 768f to 3f, 948f to 2.625f, 720f to 2.25f, 1536f to 4f)
        for ((width, density) in widths) {
            val height = 300f * density
            val spec = buildBanknoteStrip(width, height, density)
            val expectedWaves = max(1, round((width / density) / 15f).toInt())
            assertEquals(expectedWaves, spec.waveCount, "waves for ${width / density}dp")
            assertEquals(width / expectedWaves, spec.pitchPx, 0.01f, "pitch")
            assertEquals(4f * density, spec.amplitudePx, 0.01f, "amplitude")
            assertEquals(4, spec.strands.size, "strand count")
            assertEquals(40, BanknoteSamplesPerWave)
            for (strand in spec.strands) {
                assertEquals(expectedWaves * BanknoteSamplesPerWave + 1, strand.points.size)
                val first = strand.points.first()
                val last = strand.points.last()
                assertEquals(0f, first.x, 0.01f)
                assertEquals(width, last.x, 0.01f)
                assertEquals(first.y, last.y, 0.01f, "whole waves close on themselves")
                var maxTurn = 0f
                for (index in 1 until strand.points.size - 1) {
                    val a = strand.points[index - 1]
                    val b = strand.points[index]
                    val c = strand.points[index + 1]
                    val v1x = b.x - a.x
                    val v1y = b.y - a.y
                    val v2x = c.x - b.x
                    val v2y = c.y - b.y
                    val cross = v1x * v2y - v1y * v2x
                    val dot = v1x * v2x + v1y * v2y
                    val turn = abs(atan2(cross.toDouble(), dot.toDouble())).toFloat()
                    maxTurn = max(maxTurn, turn)
                }
                assertTrue(maxTurn < 0.30f, "max turn $maxTurn rad should stay smooth")
            }
            val lastIndex = expectedWaves * BanknoteSamplesPerWave
            for (index in 0..lastIndex) {
                val mirror = lastIndex - index
                val left = spec.strands.map { it.points[index].y }.sorted()
                val right = spec.strands.map { it.points[mirror].y }.sorted()
                for (k in left.indices) {
                    assertEquals(left[k], right[k], 0.01f, "mirror at x=${spec.strands[0].points[index].x}")
                }
            }
            val stripTop = height - BanknoteStripHeightDp * density
            assertEquals(stripTop, spec.topLineY, 0.01f)
            assertEquals(stripTop, spec.topLine.points[0].y, 0.01f)
            assertEquals(stripTop, spec.topLine.points[1].y, 0.01f)
            for (strand in spec.strands) {
                for (point in strand.points) {
                    assertTrue(point.y >= stripTop - 0.01f, "strand above strip: ${point.y} < $stripTop")
                    assertTrue(point.y <= height + 0.01f, "strand below card")
                    assertTrue(point.y.isFinite() && point.x.isFinite())
                }
            }
            assertEquals(listOf(0f, width), spec.topLine.points.map { it.x })
        }
    }

    @Test
    fun banknoteArtUsesAccentThinStrokeAndNoBox() {
        val density = 3f
        val accent = Color(0xFFFFB636)
        val spec = buildSummaryCardArt(CardArtStyle.ENGRAVED, 768f, 900f, density, accent)
        assertEquals(2, spec.strokes.size)
        val top = spec.strokes[0]
        val strands = spec.strokes[1]
        assertEquals(1, top.paths.size)
        assertEquals(2, top.paths[0].points.size)
        assertEquals(4, strands.paths.size)
        assertEquals(accent, top.color)
        assertEquals(accent, strands.color)
        assertEquals(0.5f * density, top.widthPx, 0.001f)
        assertEquals(0.5f * density, strands.widthPx, 0.001f)
        assertEquals(0.5f, top.alpha, 0.01f)
        assertEquals(0.58f, strands.alpha, 0.01f)
        assertEquals(5, spec.strokes.sumOf { it.paths.size })
    }

    @Test
    fun banknoteStripStaysInsideExistingBottomPadding() {
        val bottomPad = summaryCardContentPadding(CardArtStyle.ENGRAVED).calculateBottomPadding().value
        assertEquals(16f, bottomPad)
        for ((width, height, density) in sizes) {
            val strip = buildBanknoteStrip(width, height, density)
            val lowestY = strip.strands.flatMap { strand -> strand.points.map { it.y } }.maxOrNull() ?: 0f
            assertTrue(lowestY <= height, "strip beyond bottom")
            assertTrue(
                strip.topLineY >= height - bottomPad * density - 0.01f,
                "strip taller than bottom padding at ${width}x$height",
            )
            val card = buildSummaryCardArt(CardArtStyle.ENGRAVED, width, height, density, Color(0xFFFFB636))
            assertTrue(card.pointCount < 9000, "banknote points ${card.pointCount} at ${width}x$height")
        }
    }

    @Test
    fun clothStitchesUseWholeEqualGapsAndEqualInsetsForAnyHeight() {
        val heights = listOf(60f, 100f, 180f, 238f, 264f, 320f, 415f, 522f, 620f, 900f)
        for (height in heights) {
            val tops = clothStitchTopPositionsDp(height)
            val pitch = KhataStitchLengthDp + KhataStitchGapDp
            val expectedCount = kotlin.math.floor(
                ((height - 2f * KhataStitchMinInsetDp + KhataStitchGapDp) / pitch).toDouble(),
            ).toInt().coerceAtLeast(0)
            assertEquals(expectedCount, tops.size, "count at $height")
            if (tops.isEmpty()) continue
            val topInset = tops.first()
            val bottomInset = height - (tops.last() + KhataStitchLengthDp)
            assertEquals(topInset, bottomInset, 0.001f, "equal insets at $height")
            assertTrue(topInset >= KhataStitchMinInsetDp - 0.001f, "inset $topInset at $height")
            for (i in 0 until tops.size - 1) {
                assertEquals(KhataStitchGapDp, tops[i + 1] - (tops[i] + KhataStitchLengthDp), 0.001f, "gap at $height")
                assertEquals(pitch, tops[i + 1] - tops[i], 0.001f, "pitch at $height")
            }
            val nextCount = tops.size + 1
            val nextInset = (height - (nextCount * KhataStitchLengthDp + (nextCount - 1) * KhataStitchGapDp)) / 2f
            assertTrue(nextInset < KhataStitchMinInsetDp, "could fit another stitch at $height")
        }
        assertEquals(9, clothStitchTopPositionsDp(238f).size)
        assertEquals(10, clothStitchTopPositionsDp(264f).size)
        assertTrue(clothStitchTopPositionsDp(30f).isEmpty())
    }

    @Test
    fun khataTextureCoversWideAndTallCardsWithoutUpscalingAtThreePointFive() {
        assertTrue(KhataBakeDensity >= 3.5f)
        assertTrue(KhataTextureWidthDp >= 440f, "texture width ${KhataTextureWidthDp}dp")
        assertTrue(KhataTextureHeightDp >= 620f, "texture height ${KhataTextureHeightDp}dp")
        assertEquals(KhataSpriteWidthDp, KhataSpriteHalfWidthDp * 2f, 0.001f)
        assertEquals(KhataSpriteHeightDp, KhataStitchLengthDp + KhataSpritePadDp * 2f, 0.001f)
    }

    @Test
    fun insetsKeepTextClearOfArtAndShareTheSameNarrowestContentWidth() {
        val cloth = summaryCardContentPadding(CardArtStyle.CLOTH)
        assertEquals(Dp(35f), cloth.calculateLeftPadding(LayoutDirection.Ltr))
        assertEquals(Dp(12f), cloth.calculateRightPadding(LayoutDirection.Ltr))
        assertEquals(Dp(12f), cloth.calculateTopPadding())
        assertEquals(Dp(16f), cloth.calculateBottomPadding())
        val ruled = summaryCardContentPadding(CardArtStyle.RULED)
        assertEquals(Dp(35f), ruled.calculateLeftPadding(LayoutDirection.Ltr))
        assertEquals(Dp(12f), ruled.calculateRightPadding(LayoutDirection.Ltr))
        assertEquals(Dp(12f), ruled.calculateTopPadding())
        assertEquals(Dp(16f), ruled.calculateBottomPadding())
        val engraved = summaryCardContentPadding(CardArtStyle.ENGRAVED)
        assertEquals(Dp(16f), engraved.calculateLeftPadding(LayoutDirection.Ltr))
        assertEquals(Dp(16f), engraved.calculateRightPadding(LayoutDirection.Ltr))
        assertEquals(Dp(12f), engraved.calculateTopPadding())
        assertEquals(Dp(16f), engraved.calculateBottomPadding())
        val none = summaryCardContentPadding(CardArtStyle.NONE)
        assertEquals(Dp(16f), none.calculateLeftPadding(LayoutDirection.Ltr))
        assertEquals(Dp(16f), none.calculateRightPadding(LayoutDirection.Ltr))
        assertEquals(Dp(16f), none.calculateTopPadding())
        assertEquals(Dp(16f), none.calculateBottomPadding())
        assertEquals(35f - 26.6f, 8.4f, 0.01f)
        assertTrue(35f - 25.5f >= 8f, "khata text at least 8dp clear of the fold")
        assertTrue(35f - 26.6f >= 8f, "ledger text at least 8dp clear of the inner margin")
        assertEquals(288f - 35f - 12f, summarySharedContentWidthDp(288f), 0.01f)
        assertEquals(379f - 35f - 12f, summarySharedContentWidthDp(379f), 0.01f)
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

    private fun planFor(
        cardWidthDp: Float = 288f,
        fontScale: Float = 1.0f,
        spendsWidthAtStartDp: Float = 130.5f,
        incomeWidthAtStartDp: Float = 130.5f,
        hasChart: Boolean = true,
        businessExcluded: Boolean = false,
        chipWidthsDp: List<Float> = listOf(105f, 120f, 90f),
    ): SummaryCardPlan = planSummaryCardLayout(
        SummaryCardPlanInput(
            cardWidthDp = cardWidthDp,
            fontScale = fontScale,
            spendsWidthAtStartDp = spendsWidthAtStartDp,
            incomeWidthAtStartDp = incomeWidthAtStartDp,
            metrics = cardMetrics(fontScale),
            hasChart = hasChart,
            businessExcluded = businessExcluded,
            chipWidthsDp = chipWidthsDp,
        ),
    )

    private fun assertLineOnGrid(lineYs: List<Float>, y: Float, label: String) {
        assertTrue(
            lineYs.any { abs(it - y) < 0.05f },
            "$label line $y not on grid (nearest ${lineYs.minOfOrNull { abs(it - y) }})",
        )
    }

    private fun assertNoLineCrossesText(plan: SummaryCardPlan) {
        val allLines = plan.doubleHeaderLineYs + plan.regularLineYs
        val halfStroke = 0.45f
        for (box in plan.textBoxes) {
            for (y in allLines) {
                val outside = (y + halfStroke <= box.topDp + 0.001f) || (y - halfStroke >= box.bottomDp - 0.001f)
                assertTrue(
                    outside,
                    "${box.kind} text bounds ${box.topDp}..${box.bottomDp} crossed by line $y",
                )
            }
        }
    }

    @Test
    fun headerIsSingleRowAtFortyEightDpForOneToOnePointThree() {
        for (fs in listOf(1.0f, 1.15f, 1.3f)) {
            val plan = planFor(cardWidthDp = 288f, fontScale = fs)
            assertEquals(SummaryHeaderHeightDp, plan.headerHeightDp, 0.001f, "header height at $fs")
            val titleGap = summaryLineGapDp(plan.textBoxes.first { it.kind == "title" }.fontSizeDp, fs, header = true)
            assertEquals(plan.titleBaselineDp + titleGap, plan.doubleHeaderLineYs[0], 0.05f)
            assertEquals(SummaryHeaderDoubleGapDp, plan.doubleHeaderLineYs[1] - plan.doubleHeaderLineYs[0], 0.001f)
            assertNoLineCrossesText(plan)
        }
    }

    @Test
    fun ledgerPlanPutsEveryTextBaselineOnLinesWithNormalSpacingAndNoTextCrossings() {
        val widths = listOf(288f, 379f, 430f)
        val fontScales = listOf(1.0f, 1.15f, 1.3f)
        val scenarios = listOf(
            Triple(130.5f, 130.5f, emptyList<Float>()),
            Triple(130.5f, 130.5f, listOf(105f, 120f, 90f)),
            Triple(151f, 151f, listOf(140f, 150f, 130f)),
        )
        var checked = 0
        for (cardWidth in widths) {
            for (fs in fontScales) {
                for ((spendsWidth, incomeWidth, chips) in scenarios) {
                    for (hasChart in listOf(true, false)) {
                        for (business in listOf(false, true)) {
                            val plan = planFor(
                                cardWidthDp = cardWidth,
                                fontScale = fs,
                                spendsWidthAtStartDp = spendsWidth,
                                incomeWidthAtStartDp = incomeWidth,
                                hasChart = hasChart,
                                businessExcluded = business,
                                chipWidthsDp = chips,
                            )
                            val lines = plan.regularLineYs
                            assertTrue(lines.isNotEmpty())
                            val labelGap = summaryLineGapDp(metrics(12f, 16f, fs).fontSizeDp, fs)
                            val amountGap = summaryLineGapDp(plan.amountMetrics.fontSizeDp, fs)
                            val chipGap = summaryLineGapDp(metrics(11f, 16f, fs).fontSizeDp, fs)
                            val businessGap = summaryLineGapDp(metrics(12f, 16f, fs).fontSizeDp, fs)
                            val headingGap = summaryLineGapDp(metrics(12f, 16f, fs).fontSizeDp, fs)
                            val monthGap = summaryLineGapDp(metrics(11f, 16f, fs).fontSizeDp, fs)
                            assertLineOnGrid(lines, plan.spendsLabelBaselineDp + labelGap, "spends label")
                            assertLineOnGrid(lines, plan.incomeLabelBaselineDp + labelGap, "income label")
                            assertLineOnGrid(lines, plan.spendsAmountBaselineDp + amountGap, "spends amount")
                            assertLineOnGrid(lines, plan.incomeAmountBaselineDp + amountGap, "income amount")
                            for (row in plan.chipRows) {
                                assertLineOnGrid(lines, row.labelBaselineDp + chipGap, "chip row")
                            }
                            // Chip rows keep the normal 8dp gap; no extra ruled line between rows.
                            for (i in 0 until plan.chipRows.size - 1) {
                                val a = plan.chipRows[i]
                                val b = plan.chipRows[i + 1]
                                assertEquals(plan.chipHeightDp + 8f, b.topDp - a.topDp, 0.01f, "chip row gap")
                                val lineA = a.labelBaselineDp + chipGap
                                val lineB = b.labelBaselineDp + chipGap
                                assertTrue(
                                    lines.none { it > lineA + 0.5f && it < lineB - 0.5f },
                                    "empty line between chip rows: $lineA..$lineB",
                                )
                            }
                            plan.businessBaselineDp?.let {
                                assertLineOnGrid(lines, it + businessGap, "business note")
                            }
                            if (hasChart) {
                                val heading = plan.headingBaselineDp
                                assertNotNull(heading)
                                assertLineOnGrid(lines, heading + headingGap, "chart heading")
                                val baseline = plan.chartBaselineY
                                assertNotNull(baseline)
                                assertLineOnGrid(lines, baseline, "chart baseline")
                                assertEquals(2, plan.chartGridlineYs.size)
                                for (grid in plan.chartGridlineYs) assertLineOnGrid(lines, grid, "chart gridline")
                                val ruled = listOf(plan.headingLineY!!) + plan.chartGridlineYs + baseline
                                val pitches = ruled.zipWithNext { a, b -> b - a }
                                assertEquals(pitches.min(), pitches.max(), 0.05f, "even ruled chart lines")
                                assertEquals(SummaryGraphHeightDp - SummaryChartBaselineFromBottomDp, baseline - plan.graphTopDp!!, 0.01f)
                                val headingTop = plan.headingTopDp!!
                                val rowHeight = max(
                                    metrics(12f, 16f, fs).heightDp,
                                    metrics(11f, 16f, fs).heightDp,
                                )
                                assertEquals(rowHeight + 4f, plan.graphTopDp!! - headingTop, 0.01f, "normal chart spacing")
                                val monthLine = plan.monthLineY
                                assertNotNull(monthLine)
                                assertLineOnGrid(lines, monthLine, "month label line")
                                assertLineOnGrid(
                                    lines,
                                    plan.monthBaselineDp!! + monthGap,
                                    "month baseline",
                                )
                            } else {
                                assertNotNull(plan.emptyLineY)
                                assertLineOnGrid(lines, plan.emptyLineY!!, "empty note line")
                            }
                            assertNoLineCrossesText(plan)
                            checked++
                        }
                    }
                }
            }
        }
        assertTrue(checked > 40, "scenario count $checked")
    }

    @Test
    fun ledgerChipRowsWrapWithoutSnappingAndKeepNormalGap() {
        val plan = planFor(
            cardWidthDp = 288f,
            fontScale = 1.0f,
            spendsWidthAtStartDp = 151f,
            incomeWidthAtStartDp = 151f,
            chipWidthsDp = listOf(130f, 140f, 120f),
        )
        assertEquals(3, plan.chipRows.size)
        assertEquals(plan.chipHeightDp + 8f, plan.chipRows[1].topDp - plan.chipRows[0].topDp, 0.01f)
        val widePlan = planFor(
            cardWidthDp = 379f,
            fontScale = 1.0f,
            spendsWidthAtStartDp = 130.5f,
            incomeWidthAtStartDp = 130.5f,
            chipWidthsDp = listOf(130f, 140f, 120f),
        )
        assertEquals(2, widePlan.chipRows.size)
        assertEquals(plan.chipHeightDp + 8f, widePlan.chipRows[1].topDp - widePlan.chipRows[0].topDp, 0.01f)
        assertNoLineCrossesText(plan)
        assertNoLineCrossesText(widePlan)
    }

    @Test
    fun ledgerArtDrawsFullWidthRulesDoubleHeaderAndDoubleRedMargin() {
        val plan = planFor(cardWidthDp = 288f, fontScale = 1.0f)
        val density = 2.625f
        val width = 288f * density
        val height = plan.cardHeightDp * density
        val art = buildLedgerArt(width, height, density, plan)
        assertTrue(art.strokes.isNotEmpty())
        val margins = art.strokes.last()
        assertEquals(2, margins.paths.size)
        assertEquals(listOf(24f * density, 26.6f * density), margins.paths.map { it.points.first().x })
        for (path in margins.paths) {
            assertEquals(0f, path.points.first().y)
            assertEquals(height, path.points.last().y)
        }
        val regularStroke = art.strokes[0]
        assertEquals(plan.regularLineYs.size, regularStroke.paths.size)
        for (path in regularStroke.paths) {
            assertEquals(0f, path.points.first().x)
            assertEquals(width, path.points.last().x)
        }
        val headerStroke = art.strokes[1]
        assertEquals(2, headerStroke.paths.size)
        assertEquals(
            SummaryHeaderDoubleGapDp * density,
            headerStroke.paths[1].points.first().y - headerStroke.paths[0].points.first().y,
            0.01f,
        )
        assertTrue(art.strokes.all { stroke -> stroke.color != Color.Black })
    }
}
