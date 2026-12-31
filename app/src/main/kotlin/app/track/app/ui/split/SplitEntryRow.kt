package app.track.app.ui.split

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.track.app.SplitGroupSnapshot
import app.track.app.splitWaitingInvitesLine
import app.track.app.ui.CardShape
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackIcons

/**
 * Quiet Split entry on track Home: same paper card as Recent activity, one row with the
 * overall position or "Share costs with friends" before the first group exists.
 */
@Composable
fun SplitHomeEntry(
    snapshots: List<SplitGroupSnapshot>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    waitingInvites: Int = 0,
) {
    val subtitle = splitEntrySubtitle(snapshots)
    val inviteLine = splitWaitingInvitesLine(waitingInvites)
    val shape = CardShape
    Surface(
        color = TrackColors.Surface,
        shape = shape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SplitBadge(SplitIcons.Users)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Split",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
                if (inviteLine != null) {
                    Text(
                        text = inviteLine,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                    )
                }
            }
            Icon(
                imageVector = TrackIcons.ChevronRight,
                contentDescription = null,
                tint = TrackColors.TextSecondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
