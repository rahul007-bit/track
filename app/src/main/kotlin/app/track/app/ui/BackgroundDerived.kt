package app.track.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class BackgroundDerivedResult<T>(
    val value: T,
    val isReady: Boolean,
)

private class BackgroundDerivedState<T>(
    initialValue: T,
    initialKeys: List<Any?>,
    initialReady: Boolean = true,
) {
    var value: T by mutableStateOf(initialValue)
    var keys: List<Any?> = initialKeys
    var ready: Boolean by mutableStateOf(initialReady)
}

/**
 * Derives screen data without blocking frames. The first pass runs inline (a
 * plain `remember`), and every later key change recomputes on
 * [Dispatchers.Default] while the previous value stays on screen. Room
 * emissions during an inbox scan therefore never trigger summary, sorting or
 * account-balance maths on the main thread.
 */
@Composable
fun <T> rememberBackgroundDerived(vararg keys: Any?, compute: () -> T): T {
    val currentKeys = keys.toList()
    val derived = remember { BackgroundDerivedState(compute(), currentKeys) }
    if (derived.keys != currentKeys) {
        LaunchedEffect(*keys) {
            derived.value = withContext(Dispatchers.Default) { compute() }
            derived.keys = currentKeys
        }
    }
    return derived.value
}

/**
 * Non-blocking variant for secondary screens that open with tens of thousands
 * of already-loaded rows: renders [initial] immediately on frame 0 and computes
 * the first pass on [Dispatchers.Default] so screen navigation never stalls.
 */
@Composable
fun <T> rememberBackgroundDerived(vararg keys: Any?, initial: T, compute: () -> T): T =
    rememberBackgroundDerivedWithStatus(*keys, initial = initial, compute = compute).value

@Composable
internal fun <T> rememberBackgroundDerivedWithStatus(
    vararg keys: Any?,
    initial: T,
    compute: () -> T,
): BackgroundDerivedResult<T> {
    val currentKeys = keys.toList()
    val derived = remember { BackgroundDerivedState(initial, emptyList(), initialReady = false) }
    if (derived.keys != currentKeys) {
        LaunchedEffect(*keys) {
            derived.value = withContext(Dispatchers.Default) { compute() }
            derived.keys = currentKeys
            derived.ready = true
        }
    }
    return BackgroundDerivedResult(
        value = derived.value,
        isReady = derived.ready && derived.keys == currentKeys,
    )
}
