package app.track.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.track.app.IncomeSourceEntity
import app.track.app.IncomeSourceLabels
import app.track.app.incomeSourceDetailLine
import app.track.app.maskAccountNumbersInName
import app.track.core.parser.RegularIncomeCandidate
import app.track.core.parser.RegularIncomeCadence
import java.time.ZoneId

internal fun regularIncomeDisplayName(candidate: RegularIncomeCandidate): String =
    regularIncomeDisplayName(candidate.displayName)

internal fun regularIncomeDisplayName(displayName: String): String {
    val formatted = formatDisplayMerchantPos(displayName) ?: displayName.trim()
    return maskAccountNumbersInName(formatted)
}

internal fun regularIncomeCardLine(
    candidate: RegularIncomeCandidate,
    amountsHidden: Boolean,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val amount = if (amountsHidden) "••••" else formatInrPaise(candidate.typicalPaise)
    val cadence = when (candidate.cadence) {
        RegularIncomeCadence.MONTHLY -> "every month"
        RegularIncomeCadence.WEEKLY -> "every week"
    }
    val since = formatMonthLabel(yearMonthOf(candidate.firstSeenMs, zone))
    return "About $amount $cadence · received ${countWords(candidate.hitCount, "time")} since $since"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IncomeSourceAnswerChips(
    selected: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    mutedBackground: Boolean = false,
) {
    val container = if (mutedBackground) TrackColors.Surface else TrackColors.SurfaceVariant
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (label in IncomeSourceLabels.answerable) {
            val isSelected = selected == label
            FilterChip(
                selected = isSelected,
                onClick = { onSelect(label) },
                label = {
                    Text(
                        text = IncomeSourceLabels.display(label),
                        style = MaterialTheme.typography.labelMedium,
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = container,
                    labelColor = TrackColors.TextSecondary,
                    selectedContainerColor = TrackColors.AccentSoft,
                    selectedLabelColor = TrackColors.TextPrimary,
                ),
                border = BorderStroke(1.dp, if (isSelected) TrackColors.Accent else TrackColors.Divider),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RegularIncomeQuestionCard(
    candidate: RegularIncomeCandidate,
    amountsHidden: Boolean,
    onAnswer: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val name = regularIncomeDisplayName(candidate)
    Surface(
        color = TrackColors.Surface,
        shape = CardShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Regular income from $name",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            AnimatedAmountText(
                text = regularIncomeCardLine(candidate, amountsHidden),
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
            )
            Text(
                text = "What is it?",
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
                modifier = Modifier.padding(top = 8.dp),
            )
            IncomeSourceAnswerChips(
                selected = null,
                onSelect = { label -> onAnswer(label) },
                modifier = Modifier.padding(top = 4.dp),
            )
            Box(
                modifier = Modifier
                    .padding(top = 4.dp)
                    .heightIn(min = 40.dp)
                    .clip(ControlShape)
                    .clickable(role = Role.Button) { onAnswer(null) }
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = "Ask later",
                    style = MaterialTheme.typography.labelLarge,
                    color = TrackColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
internal fun RegularIncomeDetailLine(
    label: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var changing by remember(label) { mutableStateOf(false) }
    Surface(
        color = TrackColors.SurfaceVariant,
        shape = ControlShape,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = incomeSourceDetailLine(label),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (changing) "Close" else "Change",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .clip(ControlShape)
                        .clickable(role = Role.Button) { changing = !changing }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                )
            }
            if (changing) {
                IncomeSourceAnswerChips(
                    selected = label,
                    onSelect = { next ->
                        changing = false
                        onSelect(next)
                    },
                    mutedBackground = true,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
        }
    }
}

@Composable
internal fun IncomeSourcesSheet(
    sources: List<IncomeSourceEntity>,
    onApplyLabel: (IncomeSourceEntity, String) -> Unit,
    onRemove: (IncomeSourceEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialOrder = remember {
        sources.filter { it.label != null }
            .sortedWith(
                compareBy<IncomeSourceEntity> { it.displayName.lowercase() }
                    .thenBy { it.payerKey },
            )
            .map { it.payerKey }
    }
    val answered = remember(sources, initialOrder) {
        val byKey = sources.associateBy { it.payerKey }
        initialOrder.mapNotNull { byKey[it] }.filter { it.label != null } +
            sources.filter { it.label != null && it.payerKey !in initialOrder }
    }
    var editingKey by remember { mutableStateOf<String?>(null) }
    TrackBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetDragRegion(LocalSheetDragState.current),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Regular income",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                Text(
                    text = "Names you have labelled. Tap one to change it or remove it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
            }
            if (answered.isEmpty()) {
                Text(
                    text = "None yet",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.TextSecondary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    answered.forEachIndexed { index, row ->
                        val label = row.label ?: return@forEachIndexed
                        val expanded = editingKey == row.payerKey
                        SettingsGroupedItem(
                            index = index,
                            count = answered.size,
                            containerColor = TrackColors.SurfaceVariant,
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            editingKey = if (expanded) null else row.payerKey
                                        }
                                        .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = regularIncomeDisplayName(row.displayName),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = TrackColors.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = IncomeSourceLabels.display(label),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TrackColors.TextSecondary,
                                        )
                                    }
                                    TrackTextButton(onClick = { onRemove(row) }) {
                                        Text(
                                            text = "Remove",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = TrackColors.TextSecondary,
                                        )
                                    }
                                }
                                if (expanded) {
                                    IncomeSourceAnswerChips(
                                        selected = label,
                                        onSelect = { next ->
                                            editingKey = null
                                            onApplyLabel(row, next)
                                        },
                                        mutedBackground = true,
                                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
