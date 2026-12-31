package app.track.app.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import app.track.app.NeedsReviewEntity
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/**
 * Home scroll state that must survive the screen leaving composition and
 * process recreation. Owned by TrackRoot, above AnimatedContent, because
 * AnimatedContent does not retain removed content's local remembers.
 */
@Stable
class HomeScreenState internal constructor(
    val listState: LazyListState,
    val accountStripScroll: LazyListState,
    val recentScroll: LazyListState,
) {
    private var lastReviewSource: List<NeedsReviewEntity>? = null
    private var cachedReviewByMonth: Map<YearMonth, List<NeedsReviewEntity>> = emptyMap()

    internal fun reviewRowsByMonth(
        reviewRows: List<NeedsReviewEntity>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Map<YearMonth, List<NeedsReviewEntity>> {
        if (reviewRows !== lastReviewSource) {
            cachedReviewByMonth = reviewRows.groupBy { row ->
                YearMonth.from(Instant.ofEpochMilli(row.smsTimeMs).atZone(zone).toLocalDate())
            }
            lastReviewSource = reviewRows
        }
        return cachedReviewByMonth
    }
}

@Composable
fun rememberHomeScreenState(): HomeScreenState {
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val accountStripScroll = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val recentScroll = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }

    return remember(listState, accountStripScroll, recentScroll) {
        HomeScreenState(
            listState = listState,
            accountStripScroll = accountStripScroll,
            recentScroll = recentScroll,
        )
    }
}
