package app.track.app.ui

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The stroke under the Home wordmark draws in once per app launch on a cold Home. */
internal const val UnderlineDrawOnMillis = 320
private const val UnderlineDrawOnDelayMillis = 200L

/** The selected-tab indicator slides between tabs on one shared easing curve. */
internal const val UnderlineSlideMillis = 240
private val UnderlineEasing = FastOutSlowInEasing

/**
 * Remaining offset of the indicator from the selected tab's left edge at an eased [fraction]
 * from 0 (start of the slide, at the old tab) to 1 (resting on the new tab). Keeping the offset
 * relative to the target lets the target tab scroll under the indicator without dragging it.
 */
internal fun underlineSlideOffset(fromOffset: Float, fraction: Float): Float =
    fromOffset * (1f - fraction)

/** Indicator width between two tabs at an eased [fraction] from 0 (old tab) to 1 (new tab). */
internal fun underlineSlideWidth(fromWidth: Float, toWidth: Float, fraction: Float): Float =
    fromWidth + (toWidth - fromWidth) * fraction

internal const val MONTH_TAB_ALL_KEY = "month-tab-all"

internal fun monthTabKey(month: YearMonth): String = "month-tab-$month"

/** Key of the selected month tab, or null when no listed tab is selected. */
internal fun monthTabSelectedKey(
    bars: List<MonthSpendBar>,
    selectedMonth: YearMonth?,
    allSelected: Boolean,
): String? = when {
    allSelected -> MONTH_TAB_ALL_KEY
    selectedMonth == null -> null
    bars.any { it.month == selectedMonth } -> monthTabKey(selectedMonth)
    else -> null
}

private var wordmarkUnderlinePlayed = false

/** The hand-drawn stroke under the Home wordmark; draws in left to right once per process. */
@Composable
fun HandDrawnUnderline(
    modifier: Modifier = Modifier,
    color: Color = TrackColors.Accent,
) {
    val playDrawOn = remember {
        val firstHome = !wordmarkUnderlinePlayed
        wordmarkUnderlinePlayed = true
        firstHome
    }
    val progress = remember { Animatable(if (playDrawOn) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (progress.value < 1f) {
            // Let the window's launch fade finish so the stroke is actually seen drawing.
            delay(UnderlineDrawOnDelayMillis)
            progress.animateTo(1f, tween(UnderlineDrawOnMillis, easing = UnderlineEasing))
        }
    }
    Canvas(modifier = modifier) {
        drawHandDrawnUnderline(
            left = 0f,
            top = 0f,
            width = size.width,
            height = size.height,
            color = color,
            strokeWidth = 2.dp.toPx(),
            progress = progress.value,
        )
    }
}

internal fun underlinePath(width: Float, height: Float): Path = Path().apply {
    moveTo(0f, height * 0.65f)
    cubicTo(
        width * 0.25f, 0f,
        width * 0.6f, height,
        width, height * 0.3f,
    )
}

/** Draws the hand-drawn stroke trimmed to [progress] of its length (1 draws the whole stroke). */
internal fun DrawScope.drawHandDrawnUnderline(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    color: Color,
    strokeWidth: Float,
    progress: Float = 1f,
) {
    if (width <= 0f || height <= 0f || progress <= 0f) return
    val path = underlinePath(width, height)
    val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round)
    translate(left = left, top = top) {
        if (progress >= 1f) {
            drawPath(path = path, color = color, style = stroke)
            return@translate
        }
        val measure = PathMeasure().apply { setPath(path, false) }
        val segment = Path()
        if (measure.getSegment(0f, measure.length * progress, segment, true)) {
            drawPath(path = segment, color = color, style = stroke)
        }
    }
}

/**
 * One shared underline for a tab strip. Tabs register the bounds of their underline slot; the
 * indicator is drawn by the strip in overlay coordinates and reads its animated state only in draw.
 */
@Stable
internal class UnderlineIndicatorState {
    private var overlayCoords: LayoutCoordinates? = null
    private val slotCoords = HashMap<Any, LayoutCoordinates>()
    private val rects = mutableStateMapOf<Any, Rect>()
    private var selectedKey by mutableStateOf<Any?>(null)

    /** 0 at the start of a slide, 1 once the indicator rests on the selected tab. */
    private val slideProgress = Animatable(1f)

    /** Start of the slide relative to the target tab: (old tab left - new tab left) in strip space. */
    private var slideFromDx = 0f
    private var slideFromWidth = 0f

    fun onOverlayPositioned(coords: LayoutCoordinates) {
        overlayCoords = coords
        for (key in slotCoords.keys.toList()) updateRect(key)
    }

    fun onSlotPositioned(key: Any, coords: LayoutCoordinates) {
        slotCoords[key] = coords
        updateRect(key)
    }

    fun onSlotDisposed(key: Any) {
        slotCoords.remove(key)
        rects.remove(key)
    }

    private fun updateRect(key: Any) {
        val overlay = overlayCoords ?: return
        val slot = slotCoords[key] ?: return
        if (!overlay.isAttached || !slot.isAttached) {
            rects.remove(key)
            return
        }
        val rect = overlay.localBoundingBoxOf(slot, clipBounds = false)
        if (rects[key] != rect) rects[key] = rect
    }

    private fun liveRect(key: Any): Rect? {
        val rect = rects[key] ?: return null
        val fraction = slideProgress.value
        val left = rect.left + underlineSlideOffset(slideFromDx, fraction)
        val width = underlineSlideWidth(slideFromWidth, rect.width, fraction)
        return Rect(left, rect.top, left + width, rect.bottom)
    }

    /** 1 once the stroke is fully drawn; only the first selection on screen entry draws in. */
    private val drawProgress = Animatable(1f)

    /**
     * First selection draws in when it lands before [drawOnUntilMs] (screen entry), otherwise
     * snaps; later selections slide from wherever the indicator is.
     */
    suspend fun select(key: Any?, drawOnUntilMs: Long = 0L) {
        val previousKey = selectedKey
        if (key == previousKey) return
        if (key == null) {
            selectedKey = null
            return
        }
        val target = snapshotFlow { rects[key] }.filterNotNull().first()
        val previous = previousKey?.let(::liveRect)
        if (previous == null) {
            slideProgress.snapTo(1f)
            val drawOn = previousKey == null && SystemClock.uptimeMillis() < drawOnUntilMs
            drawProgress.snapTo(if (drawOn) 0f else 1f)
            selectedKey = key
            if (drawOn) drawProgress.animateTo(1f, tween(UnderlineDrawOnMillis, easing = UnderlineEasing))
            return
        }
        slideFromDx = previous.left - target.left
        slideFromWidth = previous.width
        slideProgress.snapTo(0f)
        selectedKey = key
        slideProgress.animateTo(1f, tween(UnderlineSlideMillis, easing = UnderlineEasing))
    }

    fun drawInto(scope: DrawScope, color: Color, strokeWidth: Float) {
        val key = selectedKey ?: return
        val rect = rects[key] ?: return
        val fraction = slideProgress.value
        val left = rect.left + underlineSlideOffset(slideFromDx, fraction)
        val width = underlineSlideWidth(slideFromWidth, rect.width, fraction)
        scope.drawHandDrawnUnderline(
            left = left,
            top = rect.top,
            width = width,
            height = rect.height,
            color = color,
            strokeWidth = strokeWidth,
            progress = drawProgress.value,
        )
    }
}

/** Window after a screen opens in which its tab underlines draw in rather than appear. */
internal const val UnderlineDrawOnWindowMillis = 600L

@Composable
internal fun rememberUnderlineIndicatorState(
    selectedKey: Any?,
    drawOnUntilMs: Long = 0L,
): UnderlineIndicatorState {
    val state = remember { UnderlineIndicatorState() }
    LaunchedEffect(state, selectedKey) {
        state.select(selectedKey, drawOnUntilMs)
    }
    return state
}

@Composable
internal fun UnderlineTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    indicator: UnderlineIndicatorState,
    slotKey: Any,
    modifier: Modifier = Modifier,
) {
    DisposableEffect(indicator, slotKey) {
        onDispose { indicator.onSlotDisposed(slotKey) }
    }
    Column(
        modifier = modifier
            .width(IntrinsicSize.Max)
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(8.dp))
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) TrackColors.TextPrimary else TrackColors.TextSecondary,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 1.dp)
                .height(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { indicator.onSlotPositioned(slotKey, it) },
            )
        }
    }
}

private val monthTabFmt = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
private val monthTabYearFmt = DateTimeFormatter.ofPattern("MMM ''yy", Locale.ENGLISH)

internal fun formatMonthTabLabel(
    month: YearMonth,
    currentMonth: YearMonth = YearMonth.now(),
): String = if (month.monthValue == 1 || month.year != currentMonth.year) {
    month.format(monthTabYearFmt)
} else {
    month.format(monthTabFmt)
}

internal fun monthTabSelectedIndex(
    bars: List<MonthSpendBar>,
    selectedMonth: YearMonth?,
    allSelected: Boolean,
): Int = when {
    allSelected -> 0
    selectedMonth == null -> -1
    else -> bars.indexOfFirst { it.month == selectedMonth }
        .takeIf { it >= 0 }
        ?.plus(1)
        ?: -1
}

/**
 * Compact month picker: "All" first, then the listed months oldest to newest so the
 * newest sits at the end. The strip scrolls the selected tab into view when it changes.
 */
@Composable
internal fun MonthTabStrip(
    bars: List<MonthSpendBar>,
    selectedMonth: YearMonth?,
    allSelected: Boolean,
    onSelectMonth: (YearMonth) -> Unit,
    onSelectAll: () -> Unit,
    modifier: Modifier = Modifier,
    currentMonth: YearMonth = YearMonth.now(),
    drawOnUntilMs: Long = 0L,
) {
    val listState = rememberLazyListState()
    val accent = TrackColors.Accent
    val sortedBars = remember(bars) { bars.sortedBy { it.month } }
    val selectedIndex = monthTabSelectedIndex(sortedBars, selectedMonth, allSelected)
    val selectedKey = monthTabSelectedKey(sortedBars, selectedMonth, allSelected)
    val indicator = rememberUnderlineIndicatorState(selectedKey, drawOnUntilMs)
    LaunchedEffect(sortedBars.size, selectedIndex) {
        if (selectedIndex >= 0) {
            listState.animateScrollToItem(maxOf(0, selectedIndex - 1))
        }
    }
    Box(
        modifier = modifier
            .onGloballyPositioned { indicator.onOverlayPositioned(it) }
            .drawWithContent {
                drawContent()
                clipRect {
                    indicator.drawInto(this, accent, 2.dp.toPx())
                }
            },
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = ListRowInsetDp.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item(key = MONTH_TAB_ALL_KEY) {
                UnderlineTab(
                    label = "All",
                    selected = allSelected,
                    onClick = onSelectAll,
                    indicator = indicator,
                    slotKey = MONTH_TAB_ALL_KEY,
                )
            }
            items(sortedBars, key = { monthTabKey(it.month) }) { bar ->
                UnderlineTab(
                    label = formatMonthTabLabel(bar.month, currentMonth),
                    selected = !allSelected && bar.month == selectedMonth,
                    onClick = { onSelectMonth(bar.month) },
                    indicator = indicator,
                    slotKey = monthTabKey(bar.month),
                )
            }
        }
    }
}
