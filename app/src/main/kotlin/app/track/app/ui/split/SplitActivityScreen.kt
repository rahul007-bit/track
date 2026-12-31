package app.track.app.ui.split

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.SplitStore
import app.track.app.SplitSync
import app.track.app.ui.ControlShape
import app.track.app.ui.TrackBottomSheet
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackIcons
import app.track.app.ui.LocalSheetDragState
import app.track.app.ui.sheetDragRegion
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private data class SplitActivitySnapshotInput(
    val activity: List<app.track.app.SplitActivityEntity>,
    val groups: List<app.track.app.SplitGroupEntity>,
    val members: List<app.track.app.SplitMemberEntity>,
    val snapshots: List<app.track.app.SplitGroupSnapshot>,
)

/** Every change across groups and one-to-one splits, newest first, grouped by day. */
@Composable
internal fun SplitActivityScreen(
    onBack: () -> Unit,
    onOpen: (groupId: String, personName: String?) -> Unit,
    modifier: Modifier = Modifier,
    store: SplitStore = Graph.splitStore,
    sync: SplitSync = Graph.splitSync,
    zone: ZoneId = ZoneId.systemDefault(),
    today: () -> LocalDate = { LocalDate.now(zone) },
) {
    val refresh = rememberSplitRefreshState(sync)
    var filter by rememberSaveable(stateSaver = SplitActivityFilterSaver) {
        mutableStateOf(SplitActivityFilter.Everything)
    }
    var showFilter by rememberSaveable { mutableStateOf(false) }
    val feed by produceState<SplitActivityFeed?>(initialValue = null, store) {
        combine(
            store.observeActivity(),
            store.observeAllGroupsIncludingDeleted(),
            store.observeAllMembersIncludingDeleted(),
            store.observeGroupSnapshots(),
        ) { activity, groups, members, snapshots ->
            SplitActivitySnapshotInput(activity, groups, members, snapshots)
        }
            .map { input ->
                withContext(Dispatchers.Default) {
                    buildSplitActivityFeed(
                        input.activity,
                        input.groups,
                        input.members,
                        zone,
                        today(),
                        input.snapshots,
                    )
                }
            }
            .flowOn(Dispatchers.Default)
            .collect { value = it }
    }
    val sections = remember(feed, filter) {
        feed?.let { splitActivityFilteredSections(it.rows, filter) }.orEmpty()
    }
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(TrackColors.Background)
            .systemBarsPadding(),
    ) {
        SplitPageHeader(title = "Activity", onBack = onBack)
        SplitRefreshErrorLine(refresh.error)
        SplitRefreshBox(
            state = refresh,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            val loaded = feed
            if (loaded != null) {
                Column(modifier = Modifier.fillMaxSize()) {
                    SplitActivityFilterControl(
                        label = filter.label,
                        onClick = { showFilter = true },
                    )
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = 32.dp),
                    ) {
                        when {
                            loaded.rows.isEmpty() -> item(key = "activity-empty") {
                                SplitActivityEmptyText("No activity yet")
                            }
                            sections.isEmpty() -> item(key = "activity-empty-filter") {
                                SplitActivityEmptyText("No activity here")
                            }
                            else -> sections.forEach { section ->
                                item(key = "activity-day-${section.day}") {
                                    Text(
                                        text = section.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = TrackColors.TextSecondary,
                                        modifier = Modifier
                                            .padding(horizontal = SplitPageInset)
                                            .padding(top = 20.dp, bottom = 4.dp),
                                    )
                                }
                                items(section.rows, key = { it.key }) { row ->
                                    SplitActivityRowItem(
                                        row = row,
                                        onClick = { onOpen(row.targetGroupId, row.targetPersonName) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val filterFeed = feed
    if (showFilter && filterFeed != null) {
        SplitActivityFilterSheet(
            selected = filter,
            feed = filterFeed,
            onSelect = {
                filter = it
                showFilter = false
            },
            onDismiss = { showFilter = false },
        )
    }
}

@Composable
private fun SplitActivityFilterControl(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .padding(start = 12.dp, top = 4.dp)
            .heightIn(min = 48.dp)
            .clip(ControlShape)
            .clickable(role = Role.Button, onClickLabel = "Change filter", onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = TrackColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 240.dp),
        )
        Icon(
            imageVector = TrackIcons.ChevronDown,
            contentDescription = null,
            tint = TrackColors.TextSecondary,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun SplitActivityEmptyText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = TrackColors.TextSecondary,
        modifier = Modifier.padding(horizontal = SplitPageInset, vertical = 32.dp),
    )
}

@Composable
private fun SplitActivityRowItem(
    row: SplitActivityRow,
    onClick: () -> Unit,
) {
    val base = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
    val rowModifier = if (row.clickable) {
        val openLabel = row.targetPersonName?.let { "Open $it" } ?: "Open group"
        base.clickable(role = Role.Button, onClickLabel = openLabel, onClick = onClick)
    } else {
        base
    }
    Column(
        modifier = rowModifier
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = SplitPageInset, vertical = 12.dp),
    ) {
        Text(
            text = row.sentence,
            style = MaterialTheme.typography.bodyLarge,
            color = TrackColors.TextPrimary,
        )
        Text(
            text = row.meta,
            style = MaterialTheme.typography.bodyMedium,
            color = TrackColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SplitActivityFilterSheet(
    selected: SplitActivityFilter,
    feed: SplitActivityFeed,
    onSelect: (SplitActivityFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    TrackBottomSheet(onDismiss = onDismiss) {
        val sheetDrag = LocalSheetDragState.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = "Filter",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetDragRegion(sheetDrag)
                    .padding(bottom = 8.dp),
            )
            SplitActivityFilterOption(
                label = SplitActivityFilter.Everything.label,
                selected = selected == SplitActivityFilter.Everything,
                onClick = { onSelect(SplitActivityFilter.Everything) },
            )
            if (feed.groupOptions.isNotEmpty()) {
                Text(
                    text = "Groups",
                    style = MaterialTheme.typography.labelLarge,
                    color = TrackColors.TextSecondary,
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                )
                feed.groupOptions.forEach { option ->
                    SplitActivityFilterOption(
                        label = option.label,
                        selected = selected == option,
                        onClick = { onSelect(option) },
                    )
                }
            }
            if (feed.personOptions.isNotEmpty()) {
                Text(
                    text = "People",
                    style = MaterialTheme.typography.labelLarge,
                    color = TrackColors.TextSecondary,
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                )
                feed.personOptions.forEach { option ->
                    SplitActivityFilterOption(
                        label = option.label,
                        selected = selected == option,
                        onClick = { onSelect(option) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SplitActivityFilterOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(ControlShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = TrackColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = TrackIcons.Check,
                contentDescription = null,
                tint = TrackColors.Accent,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
