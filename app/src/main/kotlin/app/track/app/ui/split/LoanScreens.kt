package app.track.app.ui.split

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.track.app.SplitInviteNotice
import app.track.app.SplitMemberEntity
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackIcons
import app.track.app.ui.TrackTextButton

@Composable
internal fun AddKindPage(
    onBack: () -> Unit,
    onShared: () -> Unit,
    onLent: () -> Unit,
    onBorrowed: () -> Unit,
) {
    SplitFormScaffold(title = "Add", onBack = onBack) {
        KindRow(
            title = "Shared expense",
            subtitle = "Split a bill with people",
            icon = SplitIcons.Users,
            onClick = onShared,
        )
        KindRow(
            title = SplitLoanKind.LENT.label,
            subtitle = "They'll pay you back later",
            icon = TrackIcons.ArrowOut,
            onClick = onLent,
        )
        KindRow(
            title = SplitLoanKind.BORROWED.label,
            subtitle = "You'll pay them back later",
            icon = TrackIcons.ArrowIn,
            onClick = onBorrowed,
        )
    }
}

@Composable
private fun KindRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 68.dp)
            .padding(horizontal = SplitPageInset, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SplitBadge(icon = icon, modifier = Modifier.size(40.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = TrackColors.TextPrimary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextSecondary,
            )
        }
    }
}

@Composable
internal fun GroupPersonPage(
    people: List<SplitMemberEntity>,
    selectedId: String?,
    onBack: () -> Unit,
    onPick: (String) -> Unit,
    title: String = "Who is this with?",
) {
    SplitFormScaffold(title = title, onBack = onBack) {
        if (people.isEmpty()) {
            Text(
                text = "Add people to this group first.",
                style = MaterialTheme.typography.bodyLarge,
                color = TrackColors.TextSecondary,
                modifier = Modifier.padding(horizontal = SplitPageInset, vertical = 16.dp),
            )
        }
        people.forEach { member ->
            PersonRow(
                name = addExpensePersonName(member),
                modifier = Modifier.selectable(
                    selected = member.id == selectedId,
                    role = Role.RadioButton,
                    onClick = { onPick(member.id) },
                ),
            ) {
                if (member.id == selectedId) SelectedTick()
            }
        }
    }
}

@Composable
internal fun LoanPage(
    draft: LoanDraft,
    groupName: String,
    members: List<SplitMemberEntity>,
    saving: Boolean,
    saveMessage: String?,
    notice: SplitInviteNotice?,
    onBack: () -> Unit,
    onDraft: (LoanDraft) -> Unit,
    onPickPerson: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    val amountFocus = remember { FocusRequester() }
    val noteFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val personMember = members.firstOrNull { it.id == draft.personId }
    val personName = personMember?.let(::addExpensePersonName) ?: "Pick a person"
    val preview = draft.previewSentence(members)
    val fixedSentence = draft.fixedPairSentence(members)

    LaunchedEffect(Unit) {
        if (draft.amountText.isBlank()) amountFocus.requestFocus()
    }

    SplitFormScaffold(
        title = if (draft.expenseId == null) draft.kind.label else "Edit loan",
        onBack = onBack,
        actions = {
            if (draft.expenseId != null) {
                TrackTextButton(onClick = { confirmDelete = true }, enabled = !saving) {
                    Text("Delete")
                }
            }
        },
        notice = notice?.let { value ->
            {
                Text(
                    text = value.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (value.isError) TrackColors.ErrorRed else TrackColors.TextSecondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = SplitPageInset, vertical = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        },
        bottom = {
            saveMessage?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.ErrorRed,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            SplitPrimaryButton(
                text = "Save",
                enabled = !saving && draft.canSave(members),
                onClick = onSave,
            )
        },
    ) {
        Column(modifier = Modifier.padding(horizontal = SplitPageInset)) {
            SplitSentenceDateRow(
                phrase = {
                    if (draft.hasFixedPair && fixedSentence != null) {
                        Text(
                            text = fixedSentence,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Normal,
                            color = TrackColors.TextPrimary,
                        )
                    } else {
                        SentenceText(if (draft.kind == SplitLoanKind.LENT) "Lent to" else "Borrowed from")
                        Box(modifier = Modifier.padding(horizontal = 8.dp)) {
                            SentenceWord(
                                text = personName,
                                onClick = onPickPerson,
                                actionLabel = "Change person",
                            )
                        }
                    }
                },
                date = {
                    DateButton(
                        label = addExpenseDateLabel(draft.dateMs),
                        onClick = {
                            focusManager.clearFocus()
                            showDatePicker = true
                        },
                    )
                },
            )

            Spacer(Modifier.height(16.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "₹",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TrackColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(36.dp),
                )
                LineField(
                    value = draft.amountText,
                    onValueChange = { onDraft(draft.copy(amountText = cleanRupeeInput(it))) },
                    label = "0",
                    spokenLabel = "Amount in rupees",
                    textStyle = splitAmountFieldStyle(draft.amountText),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(onNext = { noteFocus.requestFocus() }),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(amountFocus),
                )
            }

            Spacer(Modifier.height(16.dp))
            LineField(
                value = draft.note,
                onValueChange = { onDraft(draft.copy(note = it.take(120))) },
                label = "Note (optional)",
                spokenLabel = "Note (optional)",
                textStyle = MaterialTheme.typography.bodyLarge,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(noteFocus),
            )

            if (preview != null) {
                Text(
                    text = preview,
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Normal,
                    color = TrackColors.TextSecondary,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
            Text(
                text = "This won't count in your spending or income totals.",
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextSecondary,
                modifier = Modifier.padding(top = if (preview != null) 8.dp else 16.dp),
            )
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this loan?") },
            text = { Text("This changes everyone's balance in $groupName.") },
            confirmButton = {
                TrackTextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) {
                    Text("Delete", color = TrackColors.ErrorRed)
                }
            },
            dismissButton = {
                TrackTextButton(onClick = { confirmDelete = false }) {
                    Text("Keep")
                }
            },
            containerColor = TrackColors.Surface,
        )
    }

    if (showDatePicker) {
        ExpenseDatePicker(
            dateMs = draft.dateMs,
            onDismiss = { showDatePicker = false },
            onPick = {
                showDatePicker = false
                onDraft(draft.copy(dateMs = it))
            },
        )
    }
}
