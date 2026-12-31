package app.track.app.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * In-activity bottom sheet: scrim + bottom panel rendered inside the app window.
 * Deliberately not a Dialog/ModalBottomSheet, because OEMs (ColorOS) re-tint the system
 * status bar for dialog windows and ignore our light-icon requests, so this keeps
 * the activity's edge-to-edge appearance intact while the sheet is open.
 *
 * The scrim covers the whole window including the status bar. The panel surface runs
 * under the navigation bar so that bar matches the sheet, while the sheet content is
 * padded above the navigation bar (or above the keyboard when it is showing).
 *
 * [heightFraction] pins the panel height (0..1 of the screen); null wraps the
 * content up to 90% of the screen. Scrolling starts on the first gesture either way.
 * Drag the grab handle (or a header marked with [sheetDragRegion]) down to dismiss,
 * same as tapping the scrim or back. The scrollable body never turns a scroll into a
 * dismiss: only the handle/header do, so reading a long sheet stays predictable.
 */
@Composable
fun TrackBottomSheet(
    onDismiss: () -> Unit,
    heightFraction: Float? = null,
    dismissEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val visibility = remember { MutableTransitionState(false).apply { targetState = true } }
    val dismissSheet = { visibility.targetState = false }
    val dragOffset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val dismissThresholdPx = with(LocalDensity.current) { 96.dp.toPx() }
    val dragState = rememberDraggableState { delta ->
        if (dismissEnabled) {
            scope.launch {
                dragOffset.snapTo((dragOffset.value + delta).coerceAtLeast(0f))
            }
        }
    }

    val isLightTheme = TrackColors.isLight
    val activity = LocalContext.current.findComponentActivity()
    DisposableEffect(activity, isLightTheme) {
        SheetSystemBarOverride.acquire(activity, isLightTheme)
        onDispose { SheetSystemBarOverride.release(activity, isLightTheme) }
    }

    LaunchedEffect(visibility) {
        snapshotFlow { visibility.isIdle && !visibility.currentState }.collect { finished ->
            if (finished) onDismiss()
        }
    }
    BackHandler {
        if (dismissEnabled) dismissSheet()
    }

    val settleDrag: suspend CoroutineScope.(Float) -> Unit = { velocity ->
        if (dismissEnabled) {
            if (dragOffset.value > dismissThresholdPx || velocity > 1200f) {
                dismissSheet()
            } else {
                dragOffset.animateTo(0f, spring())
            }
        }
    }
    val sheetDragState = remember(dismissEnabled) {
        SheetDragState(
            onDrag = { delta ->
                if (dismissEnabled) {
                    scope.launch {
                        dragOffset.snapTo((dragOffset.value + delta).coerceAtLeast(0f))
                    }
                }
            },
            onSettle = { velocity -> if (dismissEnabled) scope.launch { settleDrag(velocity) } },
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visibleState = visibility,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(220)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .pointerInput(dismissEnabled) {
                        detectTapGestures { if (dismissEnabled) dismissSheet() }
                    },
            )
        }

        val density = LocalDensity.current
        val layoutDirection = LocalLayoutDirection.current
        val navInsets = WindowInsets.navigationBars
        val navBottomPx = navInsets.getBottom(density)
        val imeBottomPx = WindowInsets.ime.getBottom(density)
        val imeLiftDp = with(density) { imeBottomPx.toDp() }
        // The panel runs to the window bottom behind the navigation bar; keep content
        // clear of that bar unless the keyboard has already lifted the panel above it.
        val contentBottomInsetDp = with(density) {
            (navBottomPx - imeBottomPx).coerceAtLeast(0).toDp()
        }
        val contentStartInsetDp = with(density) { navInsets.getLeft(density, layoutDirection).toDp() }
        val contentEndInsetDp = with(density) { navInsets.getRight(density, layoutDirection).toDp() }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            val fullHeight = maxHeight
            val availableAboveIme = (fullHeight - imeLiftDp).coerceAtLeast(200.dp)
            val panelHeight = heightFraction?.let { fraction ->
                Modifier.height((fullHeight * fraction).coerceAtMost(availableAboveIme))
            } ?: Modifier.heightIn(max = availableAboveIme * 0.9f)
            AnimatedVisibility(
                visibleState = visibility,
                enter = slideInVertically(tween(280)) { full -> full },
                exit = slideOutVertically(tween(240)) { full -> full },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = imeLiftDp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(panelHeight)
                        .offset { IntOffset(0, dragOffset.value.roundToInt()) }
                        .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                        .background(TrackColors.Surface)
                        .pointerInput(Unit) { detectTapGestures { } },
                ) {
                    CompositionLocalProvider(LocalSheetDragState provides sheetDragState) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = contentStartInsetDp,
                                    end = contentEndInsetDp,
                                    bottom = contentBottomInsetDp,
                                ),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .draggable(
                                        state = dragState,
                                        enabled = dismissEnabled,
                                        orientation = Orientation.Vertical,
                                        onDragStopped = settleDrag,
                                    )
                                    .padding(top = 12.dp, bottom = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 36.dp, height = 4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(TrackColors.Divider),
                                )
                            }
                            content()
                        }
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findComponentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findComponentActivity()
    else -> null
}

/**
 * While any sheet is open the status bar shows light icons over the dark scrim and the
 * navigation bar matches the sheet surface. The count keeps stacked sheets from
 * restoring the base bar style until the last one closes.
 */
private object SheetSystemBarOverride {
    private var openCount = 0

    fun acquire(activity: ComponentActivity?, isLightTheme: Boolean) {
        openCount++
        activity?.applySystemBarStyles(sheetOpen = true, isLightTheme = isLightTheme)
    }

    fun release(activity: ComponentActivity?, isLightTheme: Boolean) {
        openCount = (openCount - 1).coerceAtLeast(0)
        if (openCount == 0) {
            activity?.applySystemBarStyles(sheetOpen = false, isLightTheme = isLightTheme)
        }
    }
}

internal fun ComponentActivity.applySystemBarStyles(sheetOpen: Boolean, isLightTheme: Boolean) {
    val transparent = android.graphics.Color.TRANSPARENT
    val lightIconsStyle = if (isLightTheme) {
        SystemBarStyle.light(transparent, transparent)
    } else {
        SystemBarStyle.dark(transparent)
    }
    enableEdgeToEdge(
        statusBarStyle = if (sheetOpen) SystemBarStyle.dark(transparent) else lightIconsStyle,
        navigationBarStyle = lightIconsStyle,
    )
}

/**
 * Lets a sheet's content opt into the panel's drag-to-dismiss gesture (e.g. a title
 * block that lives inside the scrollable body but should still swipe the sheet away).
 */
class SheetDragState internal constructor(
    private val onDrag: (Float) -> Unit,
    private val onSettle: (Float) -> Unit,
) {
    fun drag(delta: Float) = onDrag(delta)

    fun settle(velocity: Float = 0f) = onSettle(velocity)
}

val LocalSheetDragState = staticCompositionLocalOf<SheetDragState?> { null }

fun Modifier.sheetDragRegion(state: SheetDragState?): Modifier = if (state == null) {
    this
} else {
    pointerInput(state) {
        detectVerticalDragGestures(
            onVerticalDrag = { change, delta ->
                change.consume()
                state.drag(delta)
            },
            onDragEnd = { state.settle() },
            onDragCancel = { state.settle() },
        )
    }
}
