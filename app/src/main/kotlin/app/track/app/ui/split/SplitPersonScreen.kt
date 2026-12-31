package app.track.app.ui.split

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitSync
import app.track.app.ui.TrackAddFab
import app.track.app.ui.TrackColors
import kotlin.math.abs

/** One person: the total between you, where it comes from, and the entries with them. */
@Composable
internal fun SplitPersonScreen(
    person: SplitPerson,
    onBack: () -> Unit,
    onOpenPlace: (String) -> Unit,
    onAddExpense: () -> Unit,
    snapshots: List<SplitGroupSnapshot> = emptyList(),
    sync: SplitSync = Graph.splitSync,
) {
    val refresh = rememberSplitRefreshState(sync)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TrackColors.Background)
            .systemBarsPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            SplitPageHeader(title = person.name, onBack = onBack)
            SplitRefreshErrorLine(refresh.error)
            SplitRefreshBox(
                state = refresh,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = SplitPageInset, vertical = 12.dp),
                ) {
                    if (person.netPaise == 0L) {
                        Text(
                            text = "Settled up",
                            style = MaterialTheme.typography.headlineSmall,
                            color = TrackColors.TextPrimary,
                        )
                    } else {
                        Text(
                            text = if (person.netPaise > 0L) "${person.name} owes you" else "You owe ${person.name}",
                            style = MaterialTheme.typography.bodyLarge,
                            color = TrackColors.TextSecondary,
                        )
                        Text(
                            text = splitAmountText(abs(person.netPaise)),
                            style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Medium,
                            color = if (person.netPaise > 0L) TrackColors.IncomeGreen else TrackColors.TextPrimary,
                        )
                    }
                    person.places.forEach { place ->
                        PersonRow(
                            name = place.name,
                            title = if (place.isDirect) "Between you two" else place.name,
                            detail = splitPersonText(place.netPaise),
                            icon = if (place.isDirect) SplitIcons.Transfer else splitGroupIcon(place.name),
                            modifier = Modifier.clickable(role = Role.Button) { onOpenPlace(place.groupId) },
                        )
                    }
                    val entryRefs = remember(person, snapshots) { splitPersonEntryRefs(person, snapshots) }
                    if (entryRefs.isNotEmpty()) {
                        Text(
                            text = "Entries",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = TrackColors.TextPrimary,
                            modifier = Modifier.padding(top = 24.dp, bottom = 4.dp),
                        )
                        entryRefs.forEach { ref ->
                            when (val entry = ref.entry) {
                                is SplitEntry.Expense -> {
                                    val copy = remember(entry.record, ref.snapshot) {
                                        splitExpenseRowCopy(entry.record, ref.snapshot)
                                    }
                                    val detail = if (copy.paidText.isBlank()) {
                                        copy.dateText
                                    } else {
                                        "${copy.dateText} · ${copy.paidText}"
                                    }
                                    PersonEntryLine(
                                        icon = if (copy.isLoan) SplitIcons.Transfer else splitIconForCategory(copy.icon),
                                        title = copy.title,
                                        detail = detail,
                                    )
                                }
                                is SplitEntry.Payment -> {
                                    val copy = remember(entry.payment, ref.snapshot) {
                                        splitPaymentRowCopy(entry.payment, ref.snapshot)
                                    }
                                    PersonEntryLine(
                                        icon = SplitIcons.Transfer,
                                        title = copy.title,
                                        detail = copy.metaText,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        TrackAddFab(
            onClick = onAddExpense,
            contentDescription = "Add with ${person.name}",
            containerColor = TrackColors.Accent,
            contentColor = TrackColors.OnAccent,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(16.dp),
        )
    }
}

@Composable
private fun PersonEntryLine(
    icon: ImageVector,
    title: String,
    detail: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SplitBadge(icon = icon, modifier = Modifier.size(36.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = TrackColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = TrackColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
