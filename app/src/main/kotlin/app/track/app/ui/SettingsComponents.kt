package app.track.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * Settings and Notifications share one layout: page header, quiet section titles,
 * and one flat surface per section with hairline-divided rows (16dp corners).
 */
@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TrackColors.Background)
            .systemBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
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
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            )
            actions()
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            content = content,
        )
    }
}

@Composable
internal fun SettingsSectionTitle(text: String, first: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Medium,
        color = TrackColors.TextSecondary,
        modifier = Modifier.padding(top = if (first) 8.dp else 24.dp, bottom = 8.dp),
    )
}

/** One flat surface for a settings section that is not a list of rows. */
@Composable
internal fun SettingsSection(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        color = TrackColors.Surface,
        shape = CardShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

/** One row of a section: its own surface with the grouped shape for its position. */
@Composable
internal fun SettingsGroupedItem(
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    containerColor: Color = TrackColors.Surface,
    border: BorderStroke? = BorderStroke(1.dp, TrackColors.Divider),
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor),
        shape = groupedItemShape(index, count),
        border = border,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

/** Emits all [count] rows of a section as separate stacked rows, like a day in the transaction list. */
internal fun LazyListScope.settingsRowGroup(
    keyPrefix: String,
    count: Int,
    row: @Composable (index: Int) -> Unit,
) {
    item(key = "$keyPrefix-section") {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (index in 0 until count) {
                SettingsGroupedItem(index = index, count = count) { row(index) }
            }
        }
    }
}

@Composable
internal fun SettingsRow(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showDot: Boolean = false,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val rowModifier = if (onClick != null) {
        modifier
            .fillMaxWidth()
            .heightIn(min = SettingsRowMinHeight)
            .clickable(enabled = enabled, onClick = onClick)
    } else {
        modifier
            .fillMaxWidth()
            .heightIn(min = SettingsRowMinHeight)
    }
    Row(
        modifier = rowModifier.padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = TrackColors.TextSecondary,
                modifier = Modifier
                    .padding(end = 4.dp)
                    .size(22.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (showDot) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(TrackColors.Accent),
                    )
                }
            }
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
            }
        }
        trailing?.invoke()
    }
}

@Composable
internal fun SettingsToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = SettingsRowMinHeight)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
            }
        }
        TrackSwitch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}

@Composable
internal fun TrackSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    enabled: Boolean = true,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = TrackColors.OnAccent,
            checkedTrackColor = TrackColors.Accent,
            checkedBorderColor = TrackColors.Accent,
            uncheckedThumbColor = TrackColors.TextSecondary,
            uncheckedTrackColor = TrackColors.SurfaceVariant,
            uncheckedBorderColor = TrackColors.Divider,
            disabledCheckedThumbColor = TrackColors.Accent,
            disabledCheckedTrackColor = TrackColors.AccentSoft,
            disabledCheckedBorderColor = TrackColors.Accent,
            disabledUncheckedThumbColor = TrackColors.TextSecondary.copy(alpha = 0.5f),
            disabledUncheckedTrackColor = TrackColors.SurfaceVariant,
            disabledUncheckedBorderColor = TrackColors.Divider,
        ),
    )
}

@Composable
internal fun SettingsFactRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = TrackColors.TextSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = TrackColors.TextPrimary,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
internal fun SettingsBlock(
    title: String,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
            }
        }
        content()
    }
}

internal val SettingsRowMinHeight = 56.dp
