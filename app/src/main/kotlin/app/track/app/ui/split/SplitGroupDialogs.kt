package app.track.app.ui.split

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.track.app.ui.CardShape
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackTextButton

@Composable
private fun SplitDialogTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp),
        fontWeight = FontWeight.Medium,
        color = TrackColors.TextPrimary,
    )
}

@Composable
private fun SplitDialogBody(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = TrackColors.TextSecondary,
    )
}

@Composable
internal fun SplitRemovePaymentDialog(
    paymentText: String,
    error: String?,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove this payment?") },
        text = { Text(error ?: "$paymentText. Balances go back to before this payment.") },
        confirmButton = {
            TrackTextButton(onClick = onRemove) { Text("Remove", color = TrackColors.ErrorRed) }
        },
        dismissButton = {
            TrackTextButton(onClick = onDismiss) { Text("Keep") }
        },
        containerColor = TrackColors.Surface,
    )
}
