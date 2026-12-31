package app.track.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.track.app.TransactionEntity
import app.track.app.ui.split.SPLIT_DETAIL_UNLINKED_VALUE
import app.track.app.ui.split.SplitTransactionDetailCopy
import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds
import app.track.core.parser.RegularIncomeCandidate
import kotlinx.coroutines.delay

@Composable
internal fun TransactionDetailSheet(
    tx: TransactionEntity,
    linkedParent: TransactionEntity?,
    linkedChildren: List<TransactionEntity>,
    onSetCategory: (String) -> Unit,
    onSaveNote: (String?) -> Unit = {},
    onToggleIncome: (Boolean) -> Unit,
    onToggleExcludeFromExpense: (Boolean) -> Unit,
    onUnlink: (List<Long>) -> Unit,
    onDonate: () -> Unit,
    onEditManual: () -> Unit,
    onDeleteManual: () -> Unit,
    regularIncomeLabel: String? = null,
    regularIncomeCandidate: RegularIncomeCandidate? = null,
    regularIncomeAmountsHidden: Boolean = false,
    onApplyRegularIncomeLabel: ((String?) -> Unit)? = null,
    onUndoPassThrough: (() -> Unit)? = null,
    onSplit: (() -> Unit)? = null,
    onOpenLinked: ((Long) -> Unit)? = null,
    linkedSplitCopy: SplitTransactionDetailCopy? = null,
    onOpenLinkedSplit: (() -> Unit)? = null,
    excludedReason: String? = null,
) {
    key(tx.id) {
        val kind = classifyTx(tx)
        val sheetDrag = LocalSheetDragState.current
        val passThroughChildren = passThroughInflows(linkedChildren)
        val linkedSentence = transactionLinkedPaymentSentence(
            tx = tx,
            linkedParent = linkedParent,
            linkedChildren = linkedChildren,
        )
        val linkedTarget = linkedPaymentTarget(linkedParent, linkedChildren)
        val bankMessage = bankMessageLabel(tx)
        val donationEligible = DonationEligibility.transaction(tx)
        val moreDetails = transactionMoreDetails(tx, donationEligible)
        val selectedCategory = when {
            tx.isIncome && (tx.category.isNullOrBlank() || tx.category == Categories.CREDITS) ->
                Categories.INCOME
            else -> tx.category?.takeIf { it.isNotBlank() } ?: Categories.UNCATEGORIZED
        }
        val categoryOptions = if (kind == TxKind.INCOME || kind == TxKind.CREDIT) {
            Categories.credit()
        } else {
            Categories.spend()
        }
        var moreDetailsOpen by remember { mutableStateOf(false) }
        var categoryExpanded by remember { mutableStateOf(false) }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetDragRegion(sheetDrag),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = friendlyTitle(tx),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                Text(
                    text = (if (kind == TxKind.INCOME || kind == TxKind.CREDIT) "+" else "") +
                        formatInrPaise(tx.amountPaise),
                    style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = if (kind == TxKind.INCOME || kind == TxKind.CREDIT) {
                        TrackColors.IncomeGreen
                    } else {
                        TrackColors.TextPrimary
                    },
                )
                Text(
                    text = transactionDetailSummaryLine(tx),
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
                excludedReason?.let { note ->
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                    )
                }
            }

            if (onApplyRegularIncomeLabel != null) {
                when {
                    regularIncomeCandidate != null -> RegularIncomeQuestionCard(
                        candidate = regularIncomeCandidate,
                        amountsHidden = regularIncomeAmountsHidden,
                        onAnswer = { label -> onApplyRegularIncomeLabel(label) },
                    )
                    regularIncomeLabel != null -> RegularIncomeDetailLine(
                        label = regularIncomeLabel,
                        onSelect = { label -> onApplyRegularIncomeLabel(label) },
                    )
                }
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                val linked = if (linkedSplitCopy != null && onOpenLinkedSplit != null) {
                    linkedSplitCopy to onOpenLinkedSplit
                } else {
                    null
                }
                val splitValue = linked?.first?.value ?: if (onSplit != null) SPLIT_DETAIL_UNLINKED_VALUE else null
                val splitClick = linked?.second ?: onSplit
                if (splitValue != null && splitClick != null) {
                    DetailActionRow(
                        label = "Split",
                        value = splitValue,
                        onClick = splitClick,
                    )
                    HorizontalDivider(color = TrackColors.Divider)
                }
                CategorySection(
                    selected = selectedCategory,
                    categories = categoryOptions,
                    expanded = categoryExpanded,
                    onToggle = { categoryExpanded = !categoryExpanded },
                    onSelect = onSetCategory,
                    onCollapse = { categoryExpanded = false },
                )
                HorizontalDivider(color = TrackColors.Divider)
                NoteSection(
                    txId = tx.id,
                    note = tx.note,
                    onSave = onSaveNote,
                )
                val showToggle = isSpendCandidateForExclude(tx) || isCreditCandidateForIncome(tx)
                if (showToggle) {
                    HorizontalDivider(color = TrackColors.Divider)
                    if (isSpendCandidateForExclude(tx)) {
                        DetailSwitchRow(
                            label = "Count in Spends",
                            checked = !tx.excludeFromExpense,
                            onCheckedChange = { countAsExpense ->
                                onToggleExcludeFromExpense(!countAsExpense)
                            },
                        )
                    } else {
                        DetailSwitchRow(
                            label = "Count as income",
                            checked = tx.isIncome,
                            onCheckedChange = onToggleIncome,
                        )
                    }
                }
            }

            if (linkedSentence != null) {
                val useUndo = if (passThroughChildren.isNotEmpty()) {
                    onUndoPassThrough != null
                } else {
                    tx.linkKind == LinkKinds.PASS_THROUGH && onUndoPassThrough != null
                }
                LinkedPaymentRow(
                    sentence = linkedSentence,
                    actionLabel = when {
                        passThroughChildren.isNotEmpty() -> if (useUndo) "Undo" else null
                        useUndo -> "Undo"
                        else -> "Unlink"
                    },
                    onAction = {
                        when {
                            passThroughChildren.isNotEmpty() || useUndo -> onUndoPassThrough?.invoke()
                            else -> onUnlink(
                                buildList {
                                    add(tx.id)
                                    linkedParent?.let { add(it.id) }
                                    linkedChildren.forEach { add(it.id) }
                                },
                            )
                        }
                    },
                    onOpen = if (onOpenLinked != null && linkedTarget != null) {
                        { onOpenLinked(linkedTarget.id) }
                    } else {
                        null
                    },
                )
            }

            if (bankMessage != null) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = bankMessage,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextSecondary,
                    )
                    SelectionContainer {
                        Text(
                            text = tx.body,
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.TextPrimary,
                        )
                    }
                }
            }

            if (moreDetails != null) {
                HorizontalDivider(color = TrackColors.Divider)
                MoreDetailsSection(
                    details = moreDetails,
                    expanded = moreDetailsOpen,
                    onToggle = { moreDetailsOpen = !moreDetailsOpen },
                    donated = tx.donated,
                    onDonate = onDonate,
                )
            }

            if (tx.patternUid == "manual") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TrackOutlinedButton(
                        onClick = onEditManual,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Edit transaction")
                    }
                    TrackOutlinedButton(
                        onClick = onDeleteManual,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TrackColors.ErrorRed),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Delete")
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailActionRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    chevronRotation: Float = 0f,
    stateDescriptionText: String? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(
                if (stateDescriptionText != null) {
                    Modifier.semantics { stateDescription = stateDescriptionText }
                } else {
                    Modifier
                },
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = TrackColors.TextPrimary,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = TrackColors.TextSecondary,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = TrackIcons.ChevronRight,
            contentDescription = null,
            tint = TrackColors.TextSecondary,
            modifier = Modifier
                .size(18.dp)
                .rotate(chevronRotation),
        )
    }
}

@Composable
private fun DetailSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = TrackColors.TextPrimary,
            modifier = Modifier.weight(1f),
        )
        TrackSwitch(
            checked = checked,
            onCheckedChange = null,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategorySection(
    selected: String,
    categories: List<String>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onSelect: (String) -> Unit,
    onCollapse: () -> Unit,
) {
    val options = remember(categories, selected) {
        if (selected in categories) categories else categories + selected
    }
    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = TrackColors.AccentSoft,
        selectedLabelColor = TrackColors.TextPrimary,
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(180),
        label = "category-chevron",
    )
    Column(modifier = Modifier.fillMaxWidth()) {
        DetailActionRow(
            label = "Category",
            value = if (selected == Categories.UNCATEGORIZED) "Choose category" else selected,
            onClick = onToggle,
            chevronRotation = chevronRotation,
            stateDescriptionText = if (expanded) "Expanded" else "Collapsed",
        )
        if (expanded) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (category in options) {
                    FilterChip(
                        selected = category == selected,
                        onClick = {
                            if (category != selected) onSelect(category)
                            onCollapse()
                        },
                        colors = chipColors,
                        label = { Text(category, style = MaterialTheme.typography.labelMedium) },
                    )
                }
                FilterChip(
                    selected = false,
                    onClick = onCollapse,
                    colors = chipColors,
                    label = { Text("Less", style = MaterialTheme.typography.labelMedium) },
                )
            }
        }
    }
}

@Composable
private fun NoteSection(
    txId: Long,
    note: String?,
    onSave: (String?) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val normalizedSaved = note?.trim().orEmpty()
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(normalizedSaved) }
    var focused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val latestDraft by rememberUpdatedState(draft)
    val latestSaved by rememberUpdatedState(normalizedSaved)
    val latestOnSave by rememberUpdatedState(onSave)

    LaunchedEffect(txId, normalizedSaved) {
        if (!focused) draft = normalizedSaved
    }
    LaunchedEffect(editing) {
        if (editing) {
            runCatching { focusRequester.requestFocus() }
        }
    }
    LaunchedEffect(txId, draft) {
        val pending = draft.trim()
        if (pending == latestSaved) return@LaunchedEffect
        delay(450L)
        if (latestDraft.trim() != latestSaved) {
            latestOnSave(latestDraft.trim().takeIf { it.isNotEmpty() })
        }
    }
    DisposableEffect(txId) {
        onDispose {
            val pending = latestDraft.trim()
            if (pending != latestSaved) {
                latestOnSave(pending.takeIf { it.isNotEmpty() })
            }
        }
    }

    if (!editing) {
        val savedText = normalizedSaved
        if (savedText.isEmpty()) {
            DetailActionRow(
                label = "Note",
                value = "Add a note",
                onClick = { editing = true },
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { editing = true }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Note",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TrackColors.TextPrimary,
                    )
                    Text(
                        text = savedText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TrackColors.TextSecondary,
                    )
                }
                Icon(
                    imageVector = TrackIcons.ChevronRight,
                    contentDescription = null,
                    tint = TrackColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    } else {
        TrackTextField(
            value = draft,
            onValueChange = { next ->
                draft = next.take(280)
                if (next.isEmpty() && !focused && latestSaved.isNotEmpty()) {
                    latestOnSave(null)
                }
            },
            label = "Note",
            placeholder = "Add a note",
            leadingIcon = TrackIcons.Edit,
            singleLine = false,
            maxLines = 4,
            textStyle = MaterialTheme.typography.bodyMedium,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    val trimmed = draft.trim()
                    if (trimmed != latestSaved) {
                        onSave(trimmed.takeIf { it.isNotEmpty() })
                    }
                    focusManager.clearFocus()
                },
            ),
            showClearButton = true,
            onFocusChange = { nowFocused ->
                if (focused && !nowFocused) {
                    val trimmed = draft.trim()
                    if (trimmed != latestSaved) {
                        onSave(trimmed.takeIf { it.isNotEmpty() })
                    }
                    editing = false
                }
                focused = nowFocused
            },
            modifier = Modifier.fillMaxWidth(),
            focusRequester = focusRequester,
        )
    }
}

@Composable
private fun LinkedPaymentRow(
    sentence: String,
    actionLabel: String?,
    onAction: () -> Unit,
    onOpen: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onOpen != null) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = "Open linked payment",
                        onClick = onOpen,
                    )
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = sentence,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = TrackIcons.ChevronRight,
                    contentDescription = null,
                    tint = TrackColors.TextSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        } else {
            Text(
                text = sentence,
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextPrimary,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp),
            )
        }
        if (actionLabel != null) {
            TrackTextButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun MoreDetailsSection(
    details: TransactionMoreDetails,
    expanded: Boolean,
    onToggle: () -> Unit,
    donated: Boolean,
    onDonate: () -> Unit,
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(180),
        label = "more-details-chevron",
    )
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                .clickable(role = Role.Button, onClick = onToggle),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "More details",
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = TrackIcons.ChevronDown,
                contentDescription = null,
                tint = TrackColors.TextSecondary,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(rotation),
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
            ) {
                MoreDetailFactRow(label = "Type", value = details.typeLabel)
                details.balanceAfter?.let { MoreDetailFactRow(label = "Balance after", value = it) }
                details.reference?.let { MoreDetailFactRow(label = "Reference", value = it) }
                details.readFrom?.let { MoreDetailFactRow(label = "Read from", value = it) }
                if (details.donationEligible) {
                    Spacer(modifier = Modifier.height(8.dp))
                    DonationPromptCard(
                        subtitle = if (donated) {
                            "Send the masked copy again"
                        } else {
                            "Share this masked message with personal details removed."
                        },
                        donated = donated,
                        onPreview = onDonate,
                    )
                }
            }
        }
    }
}

@Composable
private fun MoreDetailFactRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = TrackColors.TextSecondary,
            modifier = Modifier
                .weight(1f)
                .alignByBaseline(),
        )
        SelectionContainer(
            modifier = Modifier
                .weight(1.6f)
                .alignByBaseline(),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextPrimary,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
