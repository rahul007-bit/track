package app.track.app.ui.split

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.track.app.SplitJoinCandidate
import app.track.app.ui.LocalSheetDragState
import app.track.app.ui.TrackBottomSheet
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackIcons
import app.track.app.ui.TrackTextButton
import app.track.app.ui.sheetDragRegion

/** Asks which member in the group is the person joining; closing joins nothing. */
@Composable
internal fun SplitChooseMemberSheet(
    candidates: List<SplitJoinCandidate>,
    busy: Boolean,
    error: String?,
    onChooseMember: (SplitJoinCandidate) -> Unit,
    onChooseNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    val copy = splitChooseMemberCopy(candidates)
    TrackBottomSheet(onDismiss = onDismiss, dismissEnabled = !busy) {
        val sheetDrag = LocalSheetDragState.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = copy.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetDragRegion(sheetDrag),
            )
            if (error != null) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.ErrorRed,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            copy.candidateRows.forEachIndexed { index, row ->
                val candidate = candidates.getOrNull(index)
                if (candidate != null) {
                    PersonRow(
                        name = candidate.name,
                        title = row,
                        inset = 0.dp,
                        modifier = Modifier.clickable(enabled = !busy, role = Role.Button) {
                            onChooseMember(candidate)
                        },
                    )
                }
            }
            PersonRow(
                name = copy.newRow,
                icon = TrackIcons.Plus,
                inset = 0.dp,
                modifier = Modifier.clickable(enabled = !busy, role = Role.Button, onClick = onChooseNew),
            )
            TrackTextButton(
                onClick = onDismiss,
                enabled = !busy,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text("Close", color = TrackColors.TextSecondary)
            }
        }
    }
}
