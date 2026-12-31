package app.track.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Shared button wrappers: 10dp control corners, quiet ink text for text and outlined buttons,
 * and a neutral tonal fill so the accent stays reserved for primary actions and selection.
 */
@Composable
fun TrackTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        contentPadding = contentPadding,
        colors = ButtonDefaults.textButtonColors(
            contentColor = TrackColors.TextPrimary,
            disabledContentColor = TrackColors.TextSecondary.copy(alpha = 0.5f),
        ),
        content = content,
    )
}

@Composable
fun TrackOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(
        contentColor = TrackColors.TextPrimary,
        disabledContentColor = TrackColors.TextSecondary.copy(alpha = 0.5f),
    ),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    border: BorderStroke = BorderStroke(1.dp, TrackColors.Divider),
    content: @Composable RowScope.() -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = ControlShape,
        colors = colors,
        contentPadding = contentPadding,
        border = border,
        content = content,
    )
}

@Composable
fun TrackTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = ControlShape,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = TrackColors.SurfaceVariant,
            contentColor = TrackColors.TextPrimary,
            disabledContainerColor = TrackColors.SurfaceVariant.copy(alpha = 0.6f),
            disabledContentColor = TrackColors.TextSecondary.copy(alpha = 0.6f),
        ),
        content = content,
    )
}
