package app.track.app.ui.split

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.SplitSync
import app.track.app.SplitSyncError
import app.track.app.SplitSyncResult
import app.track.app.ui.TrackColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Stable
internal class SplitRefreshState(
    private val sync: SplitSync,
    private val scope: CoroutineScope,
) {
    var refreshing by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun refresh() {
        if (refreshing) return
        refreshing = true
        error = null
        scope.launch {
            val result = try {
                sync.refreshAll()
            } catch (_: Throwable) {
                SplitSyncResult.Failed(SplitSyncError.Server(0))
            }
            refreshing = false
            error = splitRefreshErrorText(result)
        }
    }
}

@Composable
internal fun rememberSplitRefreshState(sync: SplitSync = Graph.splitSync): SplitRefreshState {
    val scope = rememberCoroutineScope()
    return remember(sync, scope) { SplitRefreshState(sync, scope) }
}

@Composable
internal fun SplitRefreshBox(
    state: SplitRefreshState,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val pullState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = state::refresh,
        modifier = modifier,
        state = pullState,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullState,
                isRefreshing = state.refreshing,
                modifier = Modifier.align(Alignment.TopCenter),
                containerColor = TrackColors.Surface,
                color = TrackColors.Accent,
            )
        },
        content = content,
    )
}

@Composable
internal fun SplitRefreshErrorLine(message: String?, modifier: Modifier = Modifier) {
    if (message == null) return
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = TrackColors.ErrorRed,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = SplitPageInset, vertical = 6.dp),
    )
}
