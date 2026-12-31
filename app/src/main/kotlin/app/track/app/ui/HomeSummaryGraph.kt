package app.track.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.track.core.parser.Paise
import java.time.YearMonth
import kotlin.math.max
import kotlin.math.min

/**
 * Standalone Home summary: the selected month's totals plus a compact six-month spend graph.
 *
 * [bars] are expected in ascending month order; only the latest six are drawn, always
 * all at once in equal slots, so no month is ever cut off at an edge. The ink line breaks at
 * months without spending. The component never owns month state - tapping a bar only reports [onMonthSelected].
 */
@Composable
fun HomeSummaryGraph(
    summary: MonthSummary,
    bars: List<MonthSpendBar>,
    selectedMonth: YearMonth,
    periodLabel: String = formatMonthLabel(selectedMonth),
    amountsHidden: Boolean,
    onMonthSelected: (YearMonth) -> Unit,
    onOpenInsights: () -> Unit,
    onShowFormulaInfo: () -> Unit = {},
    onSelectSummarySource: (SummarySourceKind) -> Unit = {},
    businessExcluded: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val palette = TrackColors
    Card(
        colors = CardDefaults.cardColors(containerColor = palette.CardBackground),
        shape = CardShape,
        border = BorderStroke(1.dp, palette.CardBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        SummaryCardContent(
            summary = summary,
            bars = bars,
            selectedMonth = selectedMonth,
            periodLabel = periodLabel,
            amountsHidden = amountsHidden,
            onMonthSelected = onMonthSelected,
            onOpenInsights = onOpenInsights,
            onShowFormulaInfo = onShowFormulaInfo,
            onSelectSummarySource = onSelectSummarySource,
            businessExcluded = businessExcluded,
            art = palette.CardArt,
            modifier = Modifier.clip(CardShape),
        )
    }
}

/** Keeps card text clear of the cloth spine/fold and the ruled margin. */
internal fun summaryCardContentPadding(art: CardArtStyle): PaddingValues = when (art) {
    CardArtStyle.CLOTH -> PaddingValues(start = 35.dp, top = 12.dp, end = 12.dp, bottom = 16.dp)
    CardArtStyle.RULED -> PaddingValues(start = 35.dp, top = 12.dp, end = 12.dp, bottom = 16.dp)
    CardArtStyle.ENGRAVED -> PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 16.dp)
    CardArtStyle.NONE -> PaddingValues(16.dp)
}

@Composable
internal fun SummaryCardHeader(
    periodLabel: String,
    titleStyle: TextStyle,
    onShowFormulaInfo: () -> Unit,
    onOpenInsights: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = TrackColors
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = periodLabel,
            style = titleStyle,
            color = palette.CardTextPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        SummaryInfoButton(
            tint = palette.CardTextSecondary,
            onClick = onShowFormulaInfo,
        )
        HomeActionPill(
            label = "Insights",
            onClick = onOpenInsights,
            contentColor = palette.CardTextSecondary,
            minTouchHeight = 48.dp,
        )
    }
}

@Composable
internal fun SummaryInfoButton(
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(ControlShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = TrackIcons.Info,
            contentDescription = "How totals are calculated",
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
internal fun SummaryAmount(
    label: String,
    text: String,
    style: TextStyle,
    fontSizeSp: Float,
    labelColor: Color,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = labelColor,
        )
        AnimatedAmountText(
            text = text,
            style = style,
            fontWeight = FontWeight.SemiBold,
            fontSize = fontSizeSp.sp,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
        )
    }
}

@Composable
internal fun MonthSpendGraphPlot(
    bars: List<MonthSpendBar>,
    selectedMonth: YearMonth,
    amountsHidden: Boolean,
    onMonthSelected: (YearMonth) -> Unit,
    modifier: Modifier = Modifier,
    ledgerChart: LedgerChartSpec? = null,
) {
    val palette = TrackColors
    val visibleBars = bars.takeLast(6)
    if (visibleBars.isEmpty()) return
    val maxSpend = visibleBars.maxOf { it.spendsPaise }.coerceAtLeast(1L)
    val lineSegments = monthSpendLineSegments(visibleBars.map { it.spendsPaise })
    val graphHeight = if (ledgerChart != null) ledgerChart.heightDp.dp else 116.dp

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(graphHeight),
    ) {
        val accent = palette.CardAccent
        val accentSoft = palette.CardAccentSoft
        val divider = palette.CardBorder
        val surface = palette.CardBackground
        val textSecondary = palette.CardTextSecondary

        Canvas(modifier = Modifier.fillMaxSize()) {
            val slotWidth = size.width / visibleBars.size.toFloat()
            val baseline = if (ledgerChart != null) {
                size.height - ledgerChart.baselineFromBottomDp.dp.toPx()
            } else {
                size.height - 28.dp.toPx()
            }
            val plotHeight = if (ledgerChart != null) {
                ledgerChart.plotHeightDp.dp.toPx().coerceAtLeast(1f)
            } else {
                (baseline - 10.dp.toPx()).coerceAtLeast(1f)
            }
            val points = visibleBars.mapIndexed { index, bar ->
                val barHeight = if (bar.spendsPaise <= 0L) {
                    2.dp.toPx()
                } else {
                    monthSpendBarHeight(bar.spendsPaise, maxSpend, plotHeight)
                }
                Offset(slotWidth * (index + 0.5f), baseline - barHeight)
            }

            if (ledgerChart == null) {
                for (gridFraction in listOf(0.33f, 0.66f)) {
                    val y = baseline - plotHeight * gridFraction
                    drawLine(
                        // Light palettes already use a translucent divider; scale it, don't replace it.
                        color = divider.copy(alpha = divider.alpha * 0.45f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 0.5.dp.toPx(),
                    )
                }
                drawLine(
                    color = divider,
                    start = Offset(0f, baseline),
                    end = Offset(size.width, baseline),
                    strokeWidth = 0.75.dp.toPx(),
                )
            }

            lineSegments.forEach { segment ->
                val flow = Path()
                var previous: Offset? = null
                for (index in segment) {
                    val point = points[index]
                    val start = previous
                    if (start == null) {
                        flow.moveTo(point.x, point.y)
                    } else {
                        val controlX = (start.x + point.x) / 2f
                        flow.cubicTo(
                            controlX, start.y,
                            controlX, point.y,
                            point.x, point.y,
                        )
                    }
                    previous = point
                }
                drawPath(
                    path = flow,
                    color = textSecondary.copy(alpha = 0.75f),
                    style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round),
                )
            }

            points.forEachIndexed { index, point ->
                val selected = visibleBars[index].month == selectedMonth
                val barWidth = if (selected) 6.dp.toPx() else 4.dp.toPx()
                val hasSpend = visibleBars[index].spendsPaise > 0L
                drawRoundRect(
                    color = when {
                        selected -> accent
                        hasSpend -> textSecondary.copy(alpha = 0.75f)
                        else -> divider
                    },
                    topLeft = Offset(point.x - barWidth / 2f, point.y),
                    size = Size(barWidth, baseline - point.y),
                    cornerRadius = CornerRadius(barWidth / 2f),
                )
                if (selected) {
                    drawCircle(color = accentSoft, radius = 8.dp.toPx(), center = point)
                    drawCircle(color = surface, radius = 4.5.dp.toPx(), center = point)
                    drawCircle(
                        color = accent,
                        radius = 4.5.dp.toPx(),
                        center = point,
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                } else if (hasSpend) {
                    drawCircle(color = surface, radius = 2.5.dp.toPx(), center = point)
                    drawCircle(
                        color = textSecondary.copy(alpha = 0.75f),
                        radius = 1.5.dp.toPx(),
                        center = point,
                    )
                }
            }
        }

        Row(modifier = Modifier.fillMaxSize()) {
            visibleBars.forEach { bar ->
                val selected = bar.month == selectedMonth
                val spendDescription = when {
                    amountsHidden -> "spending hidden"
                    bar.spendsPaise == 0L -> "no spending"
                    else -> "${formatInrPaise(bar.spendsPaise)} spent"
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(ControlShape)
                        .selectable(
                            selected = selected,
                            onClick = { onMonthSelected(bar.month) },
                        )
                        .semantics {
                            contentDescription = "${formatMonthLabel(bar.month)}, $spendDescription"
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Text(
                        text = formatShortMonthLabel(bar.month).substringBefore('\''),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) palette.CardTextPrimary else palette.CardTextSecondary,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
            }
        }
    }
}

internal const val SummaryAmountMinSizeSp = 16f
internal const val SummaryAmountColumnGapDp = 12f

internal data class SummaryAmountLayout(
    val stacked: Boolean,
    val fontSizeSp: Float,
)

/** All themes use the same starting figure size so switching themes never changes the layout. */
internal fun summaryAmountStartSizeSp(art: CardArtStyle, plainStartSizeSp: Float): Float = SummaryCardAmountStartSp

/**
 * Decides whether Spends and Income sit side by side at a shared fitted size or stack, with the
 * size chosen from the pre-measured widths at the starting size so both figures always fit on one line.
 */
internal fun decideSummaryAmountLayout(
    availableWidthDp: Float,
    spendsWidthAtStartDp: Float,
    incomeWidthAtStartDp: Float,
    startFontSizeSp: Float,
    minFontSizeSp: Float = SummaryAmountMinSizeSp,
    columnGapDp: Float = SummaryAmountColumnGapDp,
): SummaryAmountLayout {
    val width = availableWidthDp.coerceAtLeast(1f)
    val usable = (width - 1f).coerceAtLeast(1f)
    val widest = max(spendsWidthAtStartDp, incomeWidthAtStartDp).coerceAtLeast(0.01f)
    val threshold = min(minFontSizeSp, startFontSizeSp)
    val fitMargin = 2f
    val columnWidth = (usable - columnGapDp) / 2f
    val fitColumn = (columnWidth - fitMargin).coerceAtLeast(1f)
    val sideSize = if (columnWidth > 0f) startFontSizeSp * fitColumn / widest else 0f
    if (columnWidth > 0f && sideSize >= threshold) {
        return SummaryAmountLayout(stacked = false, fontSizeSp = min(startFontSizeSp, sideSize))
    }
    val stackedWidth = (usable - fitMargin).coerceAtLeast(1f)
    val stackedSize = startFontSizeSp * stackedWidth / widest
    return SummaryAmountLayout(stacked = true, fontSizeSp = min(startFontSizeSp, stackedSize).coerceAtLeast(1f))
}

internal fun monthSpendRatio(spendsPaise: Paise, maxSpendPaise: Paise): Float {
    if (spendsPaise <= 0L || maxSpendPaise <= 0L) return 0f
    return (spendsPaise.toDouble() / maxSpendPaise.toDouble()).toFloat().coerceIn(0f, 1f)
}

internal fun monthSpendBarHeight(
    spendsPaise: Paise,
    maxSpendPaise: Paise,
    plotHeightPx: Float,
): Float = plotHeightPx * monthSpendRatio(spendsPaise, maxSpendPaise)

/**
 * Index ranges of back-to-back months that have spending. The ink line is drawn once per range,
 * so a month with no spending leaves a visible gap instead of implying a smooth drop to zero.
 */
internal fun monthSpendLineSegments(spendsPaise: List<Paise>): List<IntRange> {
    val segments = mutableListOf<IntRange>()
    var start = -1
    spendsPaise.forEachIndexed { index, paise ->
        if (paise > 0L) {
            if (start < 0) start = index
        } else if (start >= 0) {
            segments += start until index
            start = -1
        }
    }
    if (start >= 0) segments += start until spendsPaise.size
    return segments
}
