package app.track.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.track.app.LauncherIcon
import app.track.app.LauncherIconGroup

private const val IconsPerRow = 4

/** Launchers show the middle 72 of an adaptive icon's 108 units. */
private const val AdaptiveIconZoom = 108f / 72f

@Composable
internal fun LauncherIconPicker(selected: LauncherIcon, onSelect: (LauncherIcon) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        for (group in LauncherIconGroup.entries) {
            val options = LauncherIcon.entries.filter { it.group == group }
            if (options.isEmpty()) continue
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = group.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = TrackColors.TextSecondary,
                    modifier = Modifier.semantics { heading() },
                )
                for (row in options.chunked(IconsPerRow)) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        for (option in row) {
                            LauncherIconChoice(
                                option = option,
                                selected = option == selected,
                                onClick = { onSelect(option) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(IconsPerRow - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LauncherIconChoice(
    option: LauncherIcon,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(ControlShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .border(
                    width = if (selected) 2.dp else 0.dp,
                    color = if (selected) TrackColors.Accent else TrackColors.Surface,
                    shape = RoundedCornerShape(18.dp),
                )
                .padding(4.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colorResource(option.backgroundRes)),
        ) {
            Image(
                painter = painterResource(option.foregroundRes),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = AdaptiveIconZoom
                        scaleY = AdaptiveIconZoom
                    },
            )
        }
        Text(
            text = option.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) TrackColors.TextPrimary else TrackColors.TextSecondary,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}
