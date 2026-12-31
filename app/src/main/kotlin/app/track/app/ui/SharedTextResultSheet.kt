package app.track.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Share outcome for text that triage calls a non-transaction. Nothing is saved and no
 * blank Add form is shown; the user can still add it by hand if the guess was wrong.
 */
@Composable
fun SharedTextResultSheet(
    text: String,
    onAddManually: () -> Unit,
    onClose: () -> Unit,
) {
    TrackBottomSheet(onDismiss = onClose) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetDragRegion(LocalSheetDragState.current),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Shared text",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                Text(
                    text = "This doesn't look like a transaction.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.TextPrimary,
                )
            }

            Surface(
                color = TrackColors.SurfaceVariant,
                shape = ControlShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(12.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TrackOutlinedButton(
                    onClick = onClose,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Close")
                }
                Button(shape = ControlShape, 
                    onClick = onAddManually,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Add manually")
                }
            }
        }
    }
}
