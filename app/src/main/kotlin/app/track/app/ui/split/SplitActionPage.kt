package app.track.app.ui.split

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.track.app.SplitGroupSnapshot
import app.track.app.ui.TrackColors
import app.track.app.ui.UnderlineTab
import app.track.app.ui.rememberUnderlineIndicatorState

/**
 * One Split page for a bank payment or Split home: choice tabs, one helper line, then the
 * Who is this with? list. Shared ticks people (or taps a group); single-person choices continue
 * as soon as a person or group is tapped.
 */
@Composable
internal fun SplitActionPage(
    choice: SplitAction,
    choices: List<SplitAction>,
    direction: SplitMoneyDirection,
    topLine: String?,
    snapshots: List<SplitGroupSnapshot>,
    meName: String,
    pickState: SplitPickState,
    onPickStateChange: (SplitPickState) -> Unit,
    busy: Boolean,
    failed: Boolean,
    onBack: () -> Unit,
    onChoice: (SplitAction) -> Unit,
    onPickGroup: (SplitGroupSnapshot) -> Unit,
    onToggleSharedPerson: (String) -> Unit,
    onPickSinglePerson: (SplitPersonWithPhone) -> Unit,
    onContinue: () -> Unit,
    ownPhoneE164: String? = null,
) {
    val single = choice != SplitAction.SHARED
    val friendPaysMe = direction == SplitMoneyDirection.MONEY_IN
    val groups = remember(snapshots, choice, friendPaysMe) {
        if (choice == SplitAction.PAID_BACK) {
            splitPaidBackGroupOrder(snapshots, friendPaysMe)
        } else {
            snapshots.filter { !it.isDirect }.sortedByDescending { it.lastActivityMs }
        }
    }
    val orderedKnownPeople = remember(snapshots, choice, friendPaysMe) {
        val base = splitPeople(snapshots)
        if (choice == SplitAction.PAID_BACK) splitPaidBackPeopleOrder(base, friendPaysMe) else base
    }
    val people = remember(orderedKnownPeople, pickState.added) {
        val names = (orderedKnownPeople.map { it.name } + pickState.added.map { it.name })
            .distinctBy(::splitPersonKey)
        names.map { name ->
            val addedMatch = pickState.added.firstOrNull { splitPersonKey(it.name) == splitPersonKey(name) }
            if (addedMatch != null) {
                SplitPersonWithPhone(name = name, phoneNational = addedMatch.phoneNational)
            } else {
                SplitPersonWithPhone(name = name)
            }
        }
    }
    val netByKey = remember(orderedKnownPeople) {
        orderedKnownPeople.associate { splitPersonKey(it.name) to it.netPaise }
    }
    val pickedKeys = pickState.picked.map(::splitPersonKey).toSet()
    val typedPicked = pickState.typedPickName?.let { splitPersonKey(it) in pickedKeys } == true
    val showContinue = splitShowsContinue(choice, pickedKeys.size, typedPicked)

    var input by rememberSaveable { mutableStateOf("") }
    var phoneInput by rememberSaveable { mutableStateOf("") }
    var phoneError by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val addedPhones = pickState.added.mapNotNull { splitPhoneE164(it.phoneNational) }

    fun addTyped() {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) {
            if (phoneInput.isNotBlank()) error = "Enter a name."
            return
        }
        val key = splitPersonKey(trimmed)
        if (key == splitPersonKey(meName) || key == splitPersonKey(SPLIT_DEFAULT_ME_NAME)) {
            error = "You're already in it"
            return
        }
        val rawPhone = phoneInput
        if (rawPhone.isNotBlank()) {
            val phoneErr = splitPersonPhoneErrorNational(rawPhone, addedPhones, ownPhoneE164)
            if (phoneErr != null) {
                phoneError = phoneErr
                return
            }
        }
        val match = people.firstOrNull { splitPersonKey(it.name) == key }
        var next = pickState
        if (match != null) {
            var added = next.added
            if (added.none { splitPersonKey(it.name) == key } && rawPhone.isNotBlank()) {
                val national = splitPhoneFieldNational(rawPhone).takeIf { it.length == 10 }.orEmpty()
                if (national.isNotEmpty()) {
                    added = added + SplitPersonWithPhone(match.name, national)
                }
            }
            val picked = when {
                single -> listOf(match.name)
                key in pickedKeys -> next.picked
                else -> next.picked + match.name
            }
            next = next.copy(picked = picked, added = added, typedPickName = match.name)
        } else {
            val national = if (rawPhone.isBlank()) {
                ""
            } else {
                parseSplitContactPhone(rawPhone).national
                    ?: splitPhoneFieldNational(rawPhone).takeIf { it.length == 10 }
                    ?: ""
            }
            val added = next.added + SplitPersonWithPhone(trimmed, national)
            val picked = if (single) listOf(trimmed) else next.picked + trimmed
            next = next.copy(picked = picked, added = added, typedPickName = trimmed)
        }
        onPickStateChange(next)
        input = ""
        phoneInput = ""
        phoneError = null
        error = null
    }

    SplitFormScaffold(
        title = "Split",
        onBack = onBack,
        bottom = if (failed || showContinue) {
            {
                if (failed) {
                    Text(
                        text = "That didn't work. Try again.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TrackColors.ErrorRed,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                if (showContinue) {
                    val label = if (choice == SplitAction.SHARED) {
                        val picked = pickState.picked.distinctBy(::splitPersonKey)
                        if (picked.size == 1) "Split with ${picked.single()}" else "Make a group of ${picked.size + 1}"
                    } else {
                        "Continue"
                    }
                    SplitPrimaryButton(
                        text = label,
                        enabled = !busy,
                        onClick = onContinue,
                    )
                }
            }
        } else {
            null
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (topLine != null) {
                Text(
                    text = topLine,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = SplitPageInset, vertical = 2.dp),
                )
            }
            SplitActionTabs(
                choices = choices,
                selected = choice,
                onSelect = { onChoice(it) },
            )
            Text(
                text = splitActionHelper(choice, direction),
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextSecondary,
                modifier = Modifier.padding(horizontal = SplitPageInset, vertical = 4.dp),
            )
            Text(
                text = "Who is this with?",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
                modifier = Modifier.padding(start = SplitPageInset, end = SplitPageInset, top = 16.dp, bottom = 4.dp),
            )
            if (groups.isNotEmpty()) {
                SplitSectionLabel("Groups")
                groups.forEach { snapshot ->
                    val detail = if (choice == SplitAction.PAID_BACK) {
                        splitOwedRowText(splitGroupNetForMe(snapshot))
                    } else {
                        splitGroupPeopleLine(snapshot)
                    }
                    PersonRow(
                        name = snapshot.group.name,
                        detail = detail,
                        icon = splitGroupIcon(snapshot.group.name),
                        modifier = Modifier.clickable(
                            enabled = !busy,
                            role = Role.Button,
                            onClick = { onPickGroup(snapshot) },
                        ),
                    )
                }
            }
            SplitSectionLabel(
                text = "People",
                modifier = Modifier.padding(top = if (groups.isEmpty()) 0.dp else 24.dp),
            )
            people.forEach { person ->
                val key = splitPersonKey(person.name)
                val selected = key in pickedKeys
                val detail = if (choice == SplitAction.PAID_BACK) {
                    splitOwedRowText(netByKey[key] ?: 0L)
                } else {
                    person.phoneNational.takeIf { it.isNotBlank() }?.let(::splitPhoneInviteListLine)
                }
                if (single) {
                    PersonRow(
                        name = person.name,
                        detail = detail,
                        modifier = Modifier.selectable(
                            selected = selected,
                            enabled = !busy,
                            role = Role.RadioButton,
                            onClick = { onPickSinglePerson(person) },
                        ),
                    ) {
                        if (selected) SelectedTick()
                    }
                } else {
                    PersonRow(
                        name = person.name,
                        detail = detail,
                        modifier = Modifier.toggleable(
                            value = selected,
                            enabled = !busy,
                            role = Role.Checkbox,
                            onValueChange = { onToggleSharedPerson(person.name) },
                        ),
                    ) {
                        Checkbox(
                            checked = selected,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(
                                checkedColor = TrackColors.Accent,
                                checkmarkColor = TrackColors.OnAccent,
                                uncheckedColor = TrackColors.TextSecondary,
                            ),
                        )
                    }
                }
            }
            SplitPersonEntry(
                name = input,
                onName = {
                    input = it
                    error = null
                },
                phone = phoneInput,
                onPhone = {
                    phoneInput = it
                    phoneError = null
                },
                phoneError = phoneError,
                onPhoneError = { phoneError = it },
                error = error,
                onAdd = { addTyped() },
                ownPhoneE164 = ownPhoneE164,
                existingPhones = addedPhones,
            )
            Text(
                text = "Add a number to invite them. You can also do it later.",
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
                modifier = Modifier.padding(horizontal = SplitPageInset + 48.dp, vertical = 2.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SplitActionTabs(
    choices: List<SplitAction>,
    selected: SplitAction,
    onSelect: (SplitAction) -> Unit,
) {
    val indicator = rememberUnderlineIndicatorState(selected)
    val accent = TrackColors.Accent
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { indicator.onOverlayPositioned(it) }
            .drawWithContent {
                drawContent()
                indicator.drawInto(this, accent, 2.dp.toPx())
            },
    ) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = SplitPageInset - 6.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            choices.forEach { action ->
                UnderlineTab(
                    label = action.label,
                    selected = action == selected,
                    onClick = { onSelect(action) },
                    indicator = indicator,
                    slotKey = action,
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
}
