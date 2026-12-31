package app.track.app.ui.split

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.track.app.ui.CardShape
import app.track.app.ui.ControlShape
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackIconButton
import app.track.app.ui.TrackIcons

/** Screen width in dp at normal text size: shrinks as the user's font grows. */
@Composable
internal fun splitTextWidthDp(): Float =
    LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale

/** Full-page header: 48dp back target, wrapping title, quiet trailing actions (or on their own line below). */
@Composable
internal fun SplitPageHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actionsBelow: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    if (actionsBelow) {
        Column(modifier = modifier) {
            SplitPageHeader(title = title, onBack = onBack)
            Row(
                modifier = Modifier.padding(start = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackIconButton(
            icon = TrackIcons.Back,
            contentDescription = "Back",
            active = false,
            onClick = onBack,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Medium,
            color = TrackColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 8.dp, end = 4.dp),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = actions,
        )
    }
}

/** The one accent-filled primary action, 52dp tall and full width. */
@Composable
internal fun SplitPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = ControlShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = TrackColors.Accent,
            contentColor = TrackColors.OnAccent,
            disabledContainerColor = TrackColors.SurfaceVariant,
            disabledContentColor = TrackColors.TextSecondary,
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

/** 36dp icon tile used in group and entry rows. */
@Composable
internal fun SplitBadge(
    icon: ImageVector,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(ControlShape)
            .background(TrackColors.SurfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = TrackColors.TextPrimary,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Flat 16dp paper card matching the rest of the app. */
@Composable
internal fun SplitCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        color = TrackColors.Surface,
        shape = CardShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = modifier.fillMaxWidth(),
        content = content,
    )
}

/** Plain message for a group, person or page whose group disappeared while it was open. */
@Composable
internal fun SplitMissingPage(
    message: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(TrackColors.Background)
            .systemBarsPadding(),
    ) {
        SplitPageHeader(title = "", onBack = onBack)
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = TrackColors.TextSecondary,
            modifier = Modifier.padding(horizontal = SplitPageInset, vertical = 8.dp),
        )
    }
}
