package app.track.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Quiet tag on rows that count as business; personal is the default and stays untagged. */
@Composable
internal fun BusinessTag(modifier: Modifier = Modifier) {
    Surface(
        color = TrackColors.SurfaceVariant,
        shape = ChipShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = modifier,
    ) {
        Text(
            text = "Business",
            style = MaterialTheme.typography.labelSmall,
            color = TrackColors.TextSecondary,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}
