package app.track.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

private val IconButtonTouchSize = 48.dp
private val IconButtonVisualSize = 38.dp

@Composable
fun TrackIconButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
    showDot: Boolean = false,
) {
    val shape = ControlShape
    Box(
        modifier = Modifier
            .size(IconButtonTouchSize)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = if (active) TrackColors.AccentSoft else TrackColors.Surface,
            shape = shape,
            border = BorderStroke(1.dp, if (active) TrackColors.Accent else TrackColors.Divider),
            modifier = Modifier.size(IconButtonVisualSize),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = if (active) TrackColors.Accent else TrackColors.TextPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (showDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 5.dp, end = 5.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(TrackColors.Accent),
            )
        }
    }
}

/** Add-transaction FAB: 48dp accent fill with the on-accent plus on every theme. */
@Composable
fun TrackAddFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "Add transaction",
    containerColor: Color = TrackColors.Accent,
    contentColor: Color = TrackColors.OnAccent,
) {
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(ControlShape)
            .background(containerColor)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = TrackIcons.Plus,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size(22.dp),
        )
    }
}
