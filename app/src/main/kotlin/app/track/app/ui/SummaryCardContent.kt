package app.track.app.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.track.core.parser.Paise
import java.time.YearMonth
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal const val SummarySharedContentStartDp = 35f
internal const val SummarySharedContentEndDp = 12f
internal const val SummaryContentTopDp = 12f
internal const val SummaryContentBottomDp = 16f
internal const val SummaryCardAmountStartSp = 20f
internal const val SummaryAmountMinReadableDp = 16f
internal const val SummaryHeaderHeightDp = 48f
internal const val SummaryHeaderMiddleDp = 24f
internal const val SummaryHeaderDoubleGapDp = 2.4f
internal const val SummaryGraphHeightDp = 116f
internal const val SummaryChartBaselineFromBottomDp = 28f
internal const val SummaryChartPlotHeightDp = 78f
internal const val SummaryInkAscentRatio = 0.75f
internal const val SummaryInkDescentRatio = 0.25f
internal const val LedgerMarginOuterDp = 24f
internal const val LedgerMarginInnerDp = 26.6f

internal data class LedgerChartSpec(
    val heightDp: Float,
    val baselineFromBottomDp: Float,
    val plotHeightDp: Float,
)

internal fun summarySharedContentWidthDp(cardWidthDp: Float): Float =
    (cardWidthDp - SummarySharedContentStartDp - SummarySharedContentEndDp).coerceAtLeast(1f)

internal data class LedgerTextMetrics(
    val heightDp: Float,
    val baselineDp: Float,
    val fontSizeDp: Float,
)

internal data class LedgerTextBox(
    val kind: String,
    val leftDp: Float,
    val topDp: Float,
    val rightDp: Float,
    val bottomDp: Float,
    val baselineDp: Float,
    val fontSizeDp: Float,
    val isChipLabel: Boolean = false,
)

internal data class SummaryChipRowPlan(
    val firstChip: Int,
    val chipCount: Int,
    val topDp: Float,
    val labelBaselineDp: Float,
)

internal data class SummaryCardMetrics(
    val title: LedgerTextMetrics,
    val insights: LedgerTextMetrics,
    val label: LedgerTextMetrics,
    val amountAtStart: LedgerTextMetrics,
    val chipLabel: LedgerTextMetrics,
    val business: LedgerTextMetrics,
    val heading: LedgerTextMetrics,
    val value: LedgerTextMetrics,
    val month: LedgerTextMetrics,
    val emptyNote: LedgerTextMetrics,
)

internal data class SummaryCardPlanInput(
    val cardWidthDp: Float,
    val fontScale: Float,
    val spendsWidthAtStartDp: Float,
    val incomeWidthAtStartDp: Float,
    val startAmountSizeSp: Float = SummaryCardAmountStartSp,
    val metrics: SummaryCardMetrics,
    val hasChart: Boolean,
    val businessExcluded: Boolean,
    val chipWidthsDp: List<Float>,
    val amountLayoutOverride: SummaryAmountLayout? = null,
    val amountMetricsOverride: LedgerTextMetrics? = null,
)

internal data class SummaryCardPlan(
    val cardWidthDp: Float,
    val sharedWidthDp: Float,
    val amountLayout: SummaryAmountLayout,
    val amountMetrics: LedgerTextMetrics,
    val cardHeightDp: Float,
    val headerHeightDp: Float,
    val headerTopDp: Float,
    val titleBaselineDp: Float,
    val insightsBaselineDp: Float,
    val doubleHeaderLineYs: List<Float>,
    val spendsLabelBaselineDp: Float,
    val spendsAmountBaselineDp: Float,
    val incomeLabelBaselineDp: Float,
    val incomeAmountBaselineDp: Float,
    val amountBlockBottomDp: Float,
    val chipRows: List<SummaryChipRowPlan>,
    val chipHeightDp: Float,
    val dividerTopDp: Float,
    val businessBaselineDp: Float?,
    val headingTopDp: Float?,
    val headingBaselineDp: Float?,
    val valueBaselineDp: Float?,
    val headingLineY: Float?,
    val graphTopDp: Float?,
    val chartBaselineY: Float?,
    val chartGridlineYs: List<Float>,
    val monthLineY: Float?,
    val monthBaselineDp: Float?,
    val emptyBaselineDp: Float?,
    val emptyLineY: Float?,
    val regularLineYs: List<Float>,
    val textBoxes: List<LedgerTextBox>,
)

internal fun summaryLineGapDp(fontSizeDp: Float, fontScale: Float, header: Boolean = false): Float {
    val base = (if (header) 6f else 5f) * fontScale
    return max(base, fontSizeDp * 0.26f + 0.5f)
}

internal fun scaleMetrics(metrics: LedgerTextMetrics, factor: Float): LedgerTextMetrics =
    LedgerTextMetrics(
        heightDp = metrics.heightDp * factor,
        baselineDp = metrics.baselineDp * factor,
        fontSizeDp = metrics.fontSizeDp * factor,
    )

internal fun wrapSummaryChipRows(chipWidthsDp: List<Float>, availableWidthDp: Float): List<SummaryChipRowPlan> {
    if (chipWidthsDp.isEmpty()) return emptyList()
    val rows = mutableListOf<SummaryChipRowPlan>()
    var first = 0
    var current = 0
    var currentWidth = 0f
    fun closeRow(end: Int) {
        if (end > first) {
            rows += SummaryChipRowPlan(first, end - first, 0f, 0f)
            first = end
        }
    }
    chipWidthsDp.forEachIndexed { index, width ->
        if (current == 0) {
            currentWidth = width
            current = 1
        } else if (currentWidth + 8f + width <= availableWidthDp + 0.01f) {
            currentWidth += 8f + width
            current++
        } else {
            closeRow(index)
            currentWidth = width
            current = 1
        }
    }
    closeRow(chipWidthsDp.size)
    return rows
}

private fun inkBounds(kind: String, left: Float, right: Float, baseline: Float, fontSize: Float, chip: Boolean = false) =
    LedgerTextBox(
        kind = kind,
        leftDp = left,
        topDp = baseline - fontSize * SummaryInkAscentRatio,
        rightDp = right,
        bottomDp = baseline + fontSize * SummaryInkDescentRatio,
        baselineDp = baseline,
        fontSizeDp = fontSize,
        isChipLabel = chip,
    )

internal fun planSummaryCardLayout(input: SummaryCardPlanInput): SummaryCardPlan {
    val fs = input.fontScale.coerceAtLeast(0.1f)
    val sharedWidth = summarySharedContentWidthDp(input.cardWidthDp)
    val amountLayout = input.amountLayoutOverride ?: decideSummaryAmountLayout(
        availableWidthDp = sharedWidth,
        spendsWidthAtStartDp = input.spendsWidthAtStartDp,
        incomeWidthAtStartDp = input.incomeWidthAtStartDp,
        startFontSizeSp = input.startAmountSizeSp,
        minFontSizeSp = SummaryAmountMinReadableDp / fs,
    )
    val amountScale = if (input.startAmountSizeSp > 0f) amountLayout.fontSizeSp / input.startAmountSizeSp else 1f
    val m = input.metrics
    val amount = input.amountMetricsOverride ?: scaleMetrics(m.amountAtStart, amountScale)
    val padStart = SummarySharedContentStartDp
    val padTop = SummaryContentTopDp
    val padBottom = SummaryContentBottomDp

    val titleGap = summaryLineGapDp(m.title.fontSizeDp, fs, header = true)
    val insightGap = summaryLineGapDp(m.insights.fontSizeDp, fs, header = true)
    val labelGap = summaryLineGapDp(m.label.fontSizeDp, fs)
    val amountGap = summaryLineGapDp(amount.fontSizeDp, fs)
    val chipGap = summaryLineGapDp(m.chipLabel.fontSizeDp, fs)
    val businessGap = summaryLineGapDp(m.business.fontSizeDp, fs)
    val headingGap = summaryLineGapDp(m.heading.fontSizeDp, fs)
    val valueGap = summaryLineGapDp(m.value.fontSizeDp, fs)
    val monthGap = summaryLineGapDp(m.month.fontSizeDp, fs)
    val emptyGap = summaryLineGapDp(m.emptyNote.fontSizeDp, fs)

    val boxes = mutableListOf<LedgerTextBox>()
    val headerTop = padTop
    val pillHeight = max(SummaryHeaderHeightDp, m.insights.heightDp)
    val headerHeight = maxOf(SummaryHeaderHeightDp, m.title.heightDp, pillHeight)
    val titleBaseline = headerTop + (headerHeight - m.title.heightDp) / 2f + m.title.baselineDp
    val insightsBaseline = headerTop + (headerHeight - pillHeight) / 2f +
        (pillHeight - m.insights.heightDp) / 2f + m.insights.baselineDp
    val headerLine = max(titleBaseline + titleGap, insightsBaseline + insightGap)
    val doubleHeaderLineYs = listOf(headerLine, headerLine + SummaryHeaderDoubleGapDp)
    boxes += inkBounds("title", padStart, padStart + sharedWidth, titleBaseline, m.title.fontSizeDp)
    boxes += inkBounds("insights", padStart + sharedWidth * 0.5f, padStart + sharedWidth, insightsBaseline, m.insights.fontSizeDp)

    var y = headerTop + headerHeight + 10f
    val spendsLabelBaseline = y + m.label.baselineDp
    val spendsAmountTop = y + m.label.heightDp
    val spendsAmountBaseline = spendsAmountTop + amount.baselineDp
    val label2Top: Float
    val amount2Top: Float
    val incomeLabelBaseline: Float
    val incomeAmountBaseline: Float
    val amountBlockBottom: Float
    if (amountLayout.stacked) {
        label2Top = spendsAmountTop + amount.heightDp + 8f
        amount2Top = label2Top + m.label.heightDp
        incomeLabelBaseline = label2Top + m.label.baselineDp
        incomeAmountBaseline = amount2Top + amount.baselineDp
        amountBlockBottom = amount2Top + amount.heightDp
    } else {
        label2Top = y
        amount2Top = spendsAmountTop
        incomeLabelBaseline = spendsLabelBaseline
        incomeAmountBaseline = spendsAmountBaseline
        amountBlockBottom = spendsAmountTop + amount.heightDp
    }
    val incomeX = if (amountLayout.stacked) padStart else padStart + (sharedWidth - 12f) / 2f + 12f
    boxes += inkBounds("spendsLabel", padStart, padStart + (sharedWidth - 12f) / 2f, spendsLabelBaseline, m.label.fontSizeDp)
    boxes += inkBounds("spendsAmount", padStart, padStart + (sharedWidth - 12f) / 2f, spendsAmountBaseline, amount.fontSizeDp)
    boxes += inkBounds("incomeLabel", incomeX, incomeX + (sharedWidth - 12f) / 2f, incomeLabelBaseline, m.label.fontSizeDp)
    boxes += inkBounds("incomeAmount", incomeX, incomeX + (sharedWidth - 12f) / 2f, incomeAmountBaseline, amount.fontSizeDp)
    y = amountBlockBottom

    val chipHeight = m.chipLabel.heightDp + 10f
    val chipRows = mutableListOf<SummaryChipRowPlan>()
    if (input.chipWidthsDp.isNotEmpty()) {
        y += 12f
        val rawRows = wrapSummaryChipRows(input.chipWidthsDp, sharedWidth)
        var rowTop = y
        var first = 0
        rawRows.forEach { row ->
            val labelBaseline = rowTop + 5f + m.chipLabel.baselineDp
            chipRows += SummaryChipRowPlan(first, row.chipCount, rowTop, labelBaseline)
            var x = padStart
            for (k in 0 until row.chipCount) {
                val width = input.chipWidthsDp[first + k]
                boxes += inkBounds("chipLabel", x, x + width, labelBaseline, m.chipLabel.fontSizeDp, chip = true)
                x += width + 8f
            }
            first += row.chipCount
            rowTop += chipHeight + 8f
        }
        y = chipRows.last().topDp + chipHeight
    }

    var businessBaseline: Float? = null
    if (input.businessExcluded) {
        y += 8f
        businessBaseline = y + m.business.baselineDp
        boxes += inkBounds("business", padStart, padStart + sharedWidth, businessBaseline, m.business.fontSizeDp)
        y += m.business.heightDp
    }

    y += 8f
    val dividerTop = y
    y += 1f
    y += 12f

    var headingTop: Float? = null
    var headingBaseline: Float? = null
    var valueBaseline: Float? = null
    var headingLineY: Float? = null
    var graphTop: Float? = null
    var chartBaselineY: Float? = null
    val chartGridlineYs = mutableListOf<Float>()
    var monthLineY: Float? = null
    var monthBaseline: Float? = null
    var emptyBaseline: Float? = null
    var emptyLineY: Float? = null

    if (input.hasChart) {
        headingTop = y
        val rowHeight = max(m.heading.heightDp, m.value.heightDp)
        headingBaseline = y + (rowHeight - m.heading.heightDp) / 2f + m.heading.baselineDp
        valueBaseline = y + (rowHeight - m.value.heightDp) / 2f + m.value.baselineDp
        headingLineY = max(headingBaseline + headingGap, valueBaseline + valueGap)
        boxes += inkBounds("chartHeading", padStart, padStart + sharedWidth * 0.6f, headingBaseline, m.heading.fontSizeDp)
        boxes += inkBounds("chartValue", padStart + sharedWidth * 0.4f, padStart + sharedWidth, valueBaseline, m.value.fontSizeDp)
        y += rowHeight + 4f
        graphTop = y
        chartBaselineY = y + (SummaryGraphHeightDp - SummaryChartBaselineFromBottomDp)
        val chartBaseline = chartBaselineY
        // Even ruled spacing from the heading's line down to the chart baseline.
        val linePitch = (chartBaseline - headingLineY) / 3f
        chartGridlineYs += headingLineY + linePitch
        chartGridlineYs += headingLineY + linePitch * 2f
        monthBaseline = y + SummaryGraphHeightDp - 4f - (m.month.heightDp - m.month.baselineDp)
        monthLineY = monthBaseline + monthGap
        boxes += inkBounds("month", padStart, padStart + sharedWidth, monthBaseline, m.month.fontSizeDp)
        y += SummaryGraphHeightDp
    } else {
        emptyBaseline = y + m.emptyNote.baselineDp
        emptyLineY = emptyBaseline + emptyGap
        boxes += inkBounds("emptyNote", padStart, padStart + sharedWidth, emptyBaseline, m.emptyNote.fontSizeDp)
        y += m.emptyNote.heightDp
    }
    val cardHeight = y + padBottom

    val lines = mutableListOf<Float>()
    lines += spendsLabelBaseline + labelGap
    lines += spendsAmountBaseline + amountGap
    lines += incomeLabelBaseline + labelGap
    lines += incomeAmountBaseline + amountGap
    chipRows.forEach { lines += it.labelBaselineDp + chipGap }
    businessBaseline?.let { lines += it + businessGap }
    if (input.hasChart) {
        headingLineY?.let { lines += it }
        lines += chartGridlineYs
        chartBaselineY?.let { lines += it }
        monthLineY?.let { lines += it }
    } else {
        emptyLineY?.let { lines += it }
    }
    val regularLines = lines.sorted().fold(mutableListOf<Float>()) { acc, value ->
        if (acc.isEmpty() || value - acc.last() > 0.05f) acc += value
        acc
    }

    return SummaryCardPlan(
        cardWidthDp = input.cardWidthDp,
        sharedWidthDp = sharedWidth,
        amountLayout = amountLayout,
        amountMetrics = amount,
        cardHeightDp = cardHeight,
        headerHeightDp = headerHeight,
        headerTopDp = headerTop,
        titleBaselineDp = titleBaseline,
        insightsBaselineDp = insightsBaseline,
        doubleHeaderLineYs = doubleHeaderLineYs,
        spendsLabelBaselineDp = spendsLabelBaseline,
        spendsAmountBaselineDp = spendsAmountBaseline,
        incomeLabelBaselineDp = incomeLabelBaseline,
        incomeAmountBaselineDp = incomeAmountBaseline,
        amountBlockBottomDp = amountBlockBottom,
        chipRows = chipRows,
        chipHeightDp = chipHeight,
        dividerTopDp = dividerTop,
        businessBaselineDp = businessBaseline,
        headingTopDp = headingTop,
        headingBaselineDp = headingBaseline,
        valueBaselineDp = valueBaseline,
        headingLineY = headingLineY,
        graphTopDp = graphTop,
        chartBaselineY = chartBaselineY,
        chartGridlineYs = chartGridlineYs,
        monthLineY = monthLineY,
        monthBaselineDp = monthBaseline,
        emptyBaselineDp = emptyBaseline,
        emptyLineY = emptyLineY,
        regularLineYs = regularLines,
        textBoxes = boxes,
    )
}

private data class SummaryCardPill(
    val kind: SummarySourceKind,
    val amountPaise: Paise?,
    val label: String,
    val dotColor: Color,
)

private fun summaryCardPills(summary: MonthSummary, palette: TrackPalette): List<SummaryCardPill> = buildList {
    if (summary.creditsPaise > 0L) add(SummaryCardPill(SummarySourceKind.CREDITS, summary.creditsPaise, "credits", palette.CardIncome))
    if (summary.savedByLinksPaise > 0L) add(SummaryCardPill(SummarySourceKind.REFUNDED, summary.savedByLinksPaise, "refunded", palette.CardIncome))
    if (summary.transfersPaise > 0L) add(SummaryCardPill(SummarySourceKind.TRANSFERS, summary.transfersPaise, "transfers", palette.CardTextSecondary))
    if (summary.billCount > 0) {
        val plural = if (summary.billCount == 1) "bill alert" else "bill alerts"
        add(SummaryCardPill(SummarySourceKind.BILLS, null, "${summary.billCount} $plural", palette.CardWarning))
    }
}

private fun TextMeasurer.summaryMetrics(text: String, style: TextStyle, density: Density): LedgerTextMetrics {
    val result = measure(
        text = AnnotatedString(text),
        style = style,
        maxLines = 1,
        softWrap = false,
        density = density,
    )
    val fontSizeDp = if (style.fontSize.isSp) with(density) { style.fontSize.toDp().value } else 0f
    return LedgerTextMetrics(
        heightDp = result.size.height / density.density,
        baselineDp = result.firstBaseline / density.density,
        fontSizeDp = fontSizeDp,
    )
}

private fun TextMeasurer.summaryWidthDp(text: String, style: TextStyle, density: Density): Float {
    val result = measure(
        text = AnnotatedString(text),
        style = style,
        maxLines = 1,
        softWrap = false,
        density = density,
    )
    return ceil(result.size.width.toFloat() * 10f) / (10f * density.density)
}

@Composable
internal fun SummaryCardContent(
    summary: MonthSummary,
    bars: List<MonthSpendBar>,
    selectedMonth: YearMonth,
    periodLabel: String,
    amountsHidden: Boolean,
    onMonthSelected: (YearMonth) -> Unit,
    onOpenInsights: () -> Unit,
    onShowFormulaInfo: () -> Unit,
    onSelectSummarySource: (SummarySourceKind) -> Unit,
    businessExcluded: Boolean,
    art: CardArtStyle,
    modifier: Modifier = Modifier,
) {
    val palette = TrackColors
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val typography = MaterialTheme.typography
    val textMeasurer = rememberTextMeasurer()
    val clothArt = rememberKhataArt(art == CardArtStyle.CLOTH)
    val spendsFull = formatInrPaise(summary.spendsPaise)
    val incomeFull = formatInrPaise(summary.incomePaise)
    val spendsText = if (amountsHidden) "••••" else spendsFull
    val incomeText = if (amountsHidden) "••••" else incomeFull
    val layoutSpendsText = if (amountsHidden) "••••" else spendsFull
    val layoutIncomeText = if (amountsHidden) "••••" else incomeFull
    val baseAmountStyle = typography.headlineSmall.copy(fontFeatureSettings = "tnum")
    val plainStartSizeSp = baseAmountStyle.fontSize.value
    val startAmountSizeSp = summaryAmountStartSizeSp(art, plainStartSizeSp)
    val baseLineHeightSp = if (baseAmountStyle.lineHeight.isSp) {
        baseAmountStyle.lineHeight.value
    } else {
        startAmountSizeSp * 1.33f
    }
    val startLineHeightSp = baseLineHeightSp * (startAmountSizeSp / plainStartSizeSp)
    val measureStyle = baseAmountStyle.copy(
        fontSize = startAmountSizeSp.sp,
        lineHeight = startLineHeightSp.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val spendsWidthAtStartDp = remember(layoutSpendsText, measureStyle, density.fontScale, density.density) {
        textMeasurer.summaryWidthDp(layoutSpendsText, measureStyle, density)
    }
    val incomeWidthAtStartDp = remember(layoutIncomeText, measureStyle, density.fontScale, density.density) {
        textMeasurer.summaryWidthDp(layoutIncomeText, measureStyle, density)
    }
    val titleStyle = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
    val insightsStyle = typography.labelLarge.copy(fontWeight = FontWeight.Medium)
    val labelStyle = typography.bodySmall
    val pillStyle = typography.labelSmall.copy(fontFeatureSettings = "tnum")
    val pillMetricStyle = pillStyle.copy(fontWeight = FontWeight.Medium)
    val businessStyle = typography.bodySmall
    val headingStyle = typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
    val valueStyle = typography.labelSmall.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold)
    val monthStyle = typography.labelSmall
    val emptyStyle = typography.bodySmall

    val pills = summaryCardPills(summary, palette)
    val chipWidths = pills.map { pill ->
        val amountText = pill.amountPaise?.let { if (amountsHidden) "••••" else formatInrPaise(it) }
        val labelWidth = textMeasurer.summaryWidthDp(pill.label, pillMetricStyle, density)
        val amountWidth = amountText?.let { textMeasurer.summaryWidthDp(it, pillMetricStyle, density) } ?: 0f
        val children = if (pill.amountPaise != null) 4 else 3
        16f + 6f + amountWidth + labelWidth + 12f + 5f * (children - 1) + 0.5f
    }
    val visibleBars = bars.takeLast(6)
    val selectedBar = visibleBars.firstOrNull { it.month == selectedMonth }
    val valueLabel = selectedBar?.let {
        val amount = if (amountsHidden) "••••" else formatCompactInrPaise(it.spendsPaise)
        // Large text leaves no room for both; the month is already highlighted under its bar.
        if (fontScale > 1.2f) amount else "${formatShortMonthLabel(it.month)} · $amount"
    } ?: ""
    val hasChart = visibleBars.isNotEmpty()

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cardWidthDp = maxWidth.value
        val metrics = remember(
            cardWidthDp, fontScale, density.density, periodLabel, titleStyle, insightsStyle, labelStyle,
            measureStyle, pillMetricStyle, businessStyle, headingStyle, valueStyle, monthStyle, emptyStyle,
            valueLabel,
        ) {
            SummaryCardMetrics(
                title = textMeasurer.summaryMetrics(periodLabel, titleStyle, density),
                insights = textMeasurer.summaryMetrics("Insights", insightsStyle, density),
                label = textMeasurer.summaryMetrics("Spends", labelStyle, density),
                amountAtStart = textMeasurer.summaryMetrics("₹0", measureStyle, density),
                chipLabel = textMeasurer.summaryMetrics("credits", pillMetricStyle, density),
                business = textMeasurer.summaryMetrics("Business account kept separate", businessStyle, density),
                heading = textMeasurer.summaryMetrics("Monthly spending", headingStyle, density),
                value = textMeasurer.summaryMetrics(valueLabel.ifEmpty { "Dec'26 · ₹0" }, valueStyle, density),
                month = textMeasurer.summaryMetrics("Jul", monthStyle, density),
                emptyNote = textMeasurer.summaryMetrics("No monthly spending to chart yet", emptyStyle, density),
            )
        }
        val sharedWidth = summarySharedContentWidthDp(cardWidthDp)
        val minReadableSp = SummaryAmountMinReadableDp / fontScale
        var finalLayout = decideSummaryAmountLayout(
            availableWidthDp = sharedWidth,
            spendsWidthAtStartDp = spendsWidthAtStartDp,
            incomeWidthAtStartDp = incomeWidthAtStartDp,
            startFontSizeSp = startAmountSizeSp,
            minFontSizeSp = minReadableSp,
        )
        fun amountStyleAt(sizeSp: Float): TextStyle = baseAmountStyle.copy(
            fontSize = sizeSp.sp,
            lineHeight = (baseLineHeightSp * sizeSp / plainStartSizeSp).sp,
            fontWeight = FontWeight.SemiBold,
        )
        fun amountWidthAt(text: String, sizeSp: Float): Float {
            val result = textMeasurer.measure(
                text = AnnotatedString(text),
                style = amountStyleAt(sizeSp),
                maxLines = 1,
                softWrap = false,
                density = density,
            )
            return result.size.width / density.density
        }
        val usableWidth = (sharedWidth - 1f).coerceAtLeast(1f)
        if (!finalLayout.stacked) {
            val columnWidth = ((usableWidth - SummaryAmountColumnGapDp) / 2f).coerceAtLeast(1f)
            val budget = (columnWidth - 1f).coerceAtLeast(1f)
            var size = finalLayout.fontSizeSp
            var fits = false
            for (attempt in 0 until 5) {
                val widestNow = max(amountWidthAt(layoutSpendsText, size), amountWidthAt(layoutIncomeText, size))
                if (widestNow <= budget) {
                    fits = true
                    break
                }
                size *= (budget / widestNow) * 0.995f
            }
            if (fits && size * fontScale >= SummaryAmountMinReadableDp - 0.01f) {
                finalLayout = SummaryAmountLayout(stacked = false, fontSizeSp = size)
            } else {
                val stackedBudget = (usableWidth - 1f).coerceAtLeast(1f)
                val widestStart = max(spendsWidthAtStartDp, incomeWidthAtStartDp).coerceAtLeast(0.01f)
                var stackedSize = min(
                    startAmountSizeSp,
                    startAmountSizeSp * (usableWidth - 2f).coerceAtLeast(1f) / widestStart,
                )
                for (attempt in 0 until 5) {
                    val widestNow = max(amountWidthAt(layoutSpendsText, stackedSize), amountWidthAt(layoutIncomeText, stackedSize))
                    if (widestNow <= stackedBudget) break
                    stackedSize *= (stackedBudget / widestNow) * 0.995f
                }
                finalLayout = SummaryAmountLayout(stacked = true, fontSizeSp = stackedSize.coerceAtLeast(1f))
            }
        }
        val measuredAmount = textMeasurer.summaryMetrics("₹0", amountStyleAt(finalLayout.fontSizeSp), density)
        val planInput = SummaryCardPlanInput(
            cardWidthDp = cardWidthDp,
            fontScale = fontScale,
            spendsWidthAtStartDp = spendsWidthAtStartDp,
            incomeWidthAtStartDp = incomeWidthAtStartDp,
            startAmountSizeSp = startAmountSizeSp,
            metrics = metrics,
            hasChart = hasChart,
            businessExcluded = businessExcluded,
            chipWidthsDp = chipWidths,
            amountLayoutOverride = finalLayout,
            amountMetricsOverride = measuredAmount,
        )
        val plan = remember(planInput) { planSummaryCardLayout(planInput) }
        val amountLayout = finalLayout
        val lineHeightSp = baseLineHeightSp * (amountLayout.fontSizeSp / plainStartSizeSp)
        val amountStyle = baseAmountStyle.copy(
            fontSize = amountLayout.fontSizeSp.sp,
            lineHeight = lineHeightSp.sp,
        )
        val contentPadding = summaryCardContentPadding(art)

        if (art != CardArtStyle.NONE) {
            SummaryCardArtLayer(
                style = art,
                accent = palette.CardAccent,
                ledgerPlan = if (art == CardArtStyle.RULED) plan else null,
                clothArt = clothArt,
                modifier = Modifier.matchParentSize(),
            )
        }

        Column(
            modifier = Modifier
                .padding(contentPadding)
                .animateContentSize(animationSpec = tween(180)),
        ) {
            SummaryCardHeader(
                periodLabel = periodLabel,
                titleStyle = titleStyle,
                onShowFormulaInfo = onShowFormulaInfo,
                onOpenInsights = onOpenInsights,
            )
            Spacer(Modifier.height(10.dp))
            Box(modifier = Modifier.width(plan.sharedWidthDp.dp)) {
                if (amountLayout.stacked) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SummaryAmount(
                            label = "Spends",
                            text = spendsText,
                            style = amountStyle,
                            fontSizeSp = amountLayout.fontSizeSp,
                            labelColor = palette.CardTextSecondary,
                            color = palette.CardTextPrimary,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        SummaryAmount(
                            label = "Income",
                            text = incomeText,
                            style = amountStyle,
                            fontSizeSp = amountLayout.fontSizeSp,
                            labelColor = palette.CardTextSecondary,
                            color = palette.CardIncome,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(SummaryAmountColumnGapDp.dp),
                    ) {
                        SummaryAmount(
                            label = "Spends",
                            text = spendsText,
                            style = amountStyle,
                            fontSizeSp = amountLayout.fontSizeSp,
                            labelColor = palette.CardTextSecondary,
                            color = palette.CardTextPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        SummaryAmount(
                            label = "Income",
                            text = incomeText,
                            style = amountStyle,
                            fontSizeSp = amountLayout.fontSizeSp,
                            labelColor = palette.CardTextSecondary,
                            color = palette.CardIncome,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            if (pills.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Box(modifier = Modifier.width(plan.sharedWidthDp.dp)) {
                    SummaryCardChips(
                        pills = pills,
                        plan = plan,
                        amountsHidden = amountsHidden,
                        pillStyle = pillStyle,
                        onSelectKind = onSelectSummarySource,
                    )
                }
            }
            if (businessExcluded) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Business account kept separate",
                    style = businessStyle,
                    color = palette.CardTextSecondary,
                )
            }
            Spacer(Modifier.height(8.dp))
            if (art != CardArtStyle.RULED) {
                HorizontalDivider(color = palette.CardBorder)
            } else {
                Spacer(Modifier.height(1.dp))
            }
            Spacer(Modifier.height(12.dp))
            if (hasChart) {
                SummaryChartHeading(
                    valueText = valueLabel,
                    headingStyle = headingStyle,
                    valueStyle = valueStyle,
                )
                MonthSpendGraphPlot(
                    bars = bars,
                    selectedMonth = selectedMonth,
                    amountsHidden = amountsHidden,
                    onMonthSelected = onMonthSelected,
                    ledgerChart = if (art == CardArtStyle.RULED) {
                        LedgerChartSpec(
                            heightDp = SummaryGraphHeightDp,
                            baselineFromBottomDp = SummaryChartBaselineFromBottomDp,
                            plotHeightDp = SummaryChartPlotHeightDp,
                        )
                    } else {
                        null
                    },
                )
            } else {
                Text(
                    text = "No monthly spending to chart yet",
                    style = emptyStyle,
                    color = palette.CardTextSecondary,
                )
            }
        }
    }
}

@Composable
private fun SummaryChartHeading(
    valueText: String,
    headingStyle: TextStyle,
    valueStyle: TextStyle,
) {
    val palette = TrackColors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Monthly spending",
            style = headingStyle,
            color = palette.CardTextPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (valueText.isNotEmpty()) {
            AnimatedAmountText(
                text = valueText,
                style = valueStyle,
                color = palette.CardAccent,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                contentAlignment = Alignment.TopEnd,
            )
        }
    }
}

@Composable
private fun SummaryCardChips(
    pills: List<SummaryCardPill>,
    plan: SummaryCardPlan,
    amountsHidden: Boolean,
    pillStyle: TextStyle,
    onSelectKind: (SummarySourceKind) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        plan.chipRows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (index in row.firstChip until row.firstChip + row.chipCount) {
                    val pill = pills[index]
                    SummaryCardChip(
                        pill = pill,
                        amountsHidden = amountsHidden,
                        pillStyle = pillStyle,
                        onClick = { onSelectKind(pill.kind) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryCardChip(
    pill: SummaryCardPill,
    amountsHidden: Boolean,
    pillStyle: TextStyle,
    onClick: () -> Unit,
) {
    val palette = TrackColors
    val shape = ChipShape
    Surface(
        color = palette.CardChipBackground,
        shape = shape,
        border = BorderStroke(1.dp, palette.CardChipBorder),
        modifier = Modifier
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(pill.dotColor),
            )
            if (pill.amountPaise != null) {
                AnimatedAmountText(
                    text = if (amountsHidden) "••••" else formatInrPaise(pill.amountPaise),
                    style = pillStyle,
                    fontWeight = FontWeight.Medium,
                    color = palette.CardTextPrimary,
                    maxLines = 1,
                )
            }
            Text(
                text = pill.label,
                style = pillStyle,
                fontWeight = FontWeight.Medium,
                color = palette.CardTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = TrackIcons.ChevronRight,
                contentDescription = null,
                tint = palette.CardTextSecondary,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}
