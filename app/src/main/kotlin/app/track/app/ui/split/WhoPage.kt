package app.track.app.ui.split

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.track.app.SplitGroupSnapshot
import app.track.app.ui.TrackColors

/** Tap a group, or tick people: one person needs no group, two or more get one made for them. */
@Composable
internal fun WhoPage(
    snapshots: List<SplitGroupSnapshot>,
    selectedId: String?,
    meName: String,
    busy: Boolean,
    failed: Boolean,
    onBack: () -> Unit,
    onPickGroup: (String) -> Unit,
    onPickPeople: (List<SplitPersonWithPhone>) -> Unit,
    ownPhoneE164: String? = null,
) {
    val groups = remember(snapshots) {
        snapshots.filter { !it.isDirect }.sortedByDescending { it.lastActivityMs }
    }
    val known = remember(snapshots) { splitPeople(snapshots).map { it.name }.distinctBy(::splitPersonKey) }
    var picked by rememberSaveable(stateSaver = SplitStringListSaver) {
        mutableStateOf(listOfNotNull(snapshots.firstOrNull { it.group.id == selectedId && it.isDirect }?.group?.name))
    }
    var added by rememberSaveable(stateSaver = SplitPersonListSaver) {
        mutableStateOf(emptyList<SplitPersonWithPhone>())
    }
    var input by rememberSaveable { mutableStateOf("") }
    var phoneInput by rememberSaveable { mutableStateOf("") }
    var phoneError by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val people = (known + added.map { it.name })
        .distinctBy(::splitPersonKey)
        .map { name ->
            added.firstOrNull { splitPersonKey(it.name) == splitPersonKey(name) }
                ?: SplitPersonWithPhone(name)
        }
    val addedPhones = added.mapNotNull { splitPhoneE164(it.phoneNational) }

    fun toggle(name: String) {
        picked = if (name in picked) picked - name else picked + name
    }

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
        if (match != null) {
            picked = if (match.name !in picked) picked + match.name else picked
            if (match.name !in added.map { it.name } && rawPhone.isNotBlank()) {
                // Keep a number typed for someone already known locally.
                val national = splitPhoneFieldNational(rawPhone).takeIf { it.length == 10 }.orEmpty()
                if (national.isNotEmpty()) {
                    added = added + SplitPersonWithPhone(match.name, national)
                }
            }
        } else {
            val national = if (rawPhone.isBlank()) "" else {
                parseSplitContactPhone(rawPhone).national
                    ?: splitPhoneFieldNational(rawPhone).takeIf { it.length == 10 }
                    ?: ""
            }
            added = added + SplitPersonWithPhone(trimmed, national)
            picked = picked + trimmed
        }
        input = ""
        phoneInput = ""
        phoneError = null
        error = null
    }

    fun pickedPeople(): List<SplitPersonWithPhone> = picked.map { name ->
        added.firstOrNull { splitPersonKey(it.name) == splitPersonKey(name) }
            ?: SplitPersonWithPhone(people.firstOrNull { splitPersonKey(it.name) == splitPersonKey(name) }?.name ?: name)
    }

    SplitFormScaffold(
        title = "Who is this with?",
        onBack = onBack,
        bottom = if (picked.isEmpty()) {
            null
        } else {
            {
                if (failed) {
                    Text(
                        text = "That didn't work. Try again.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TrackColors.ErrorRed,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                SplitPrimaryButton(
                    text = if (picked.size == 1) "Split with ${picked.single()}" else "Make a group of ${picked.size + 1}",
                    enabled = !busy,
                    onClick = { onPickPeople(pickedPeople()) },
                )
            }
        },
    ) {
        if (groups.isNotEmpty()) {
            SplitSectionLabel("Groups")
            groups.forEach { snapshot ->
                val id = snapshot.group.id
                PersonRow(
                    name = snapshot.group.name,
                    detail = splitGroupPeopleLine(snapshot),
                    icon = splitGroupIcon(snapshot.group.name),
                    modifier = Modifier.selectable(
                        selected = id == selectedId,
                        role = Role.RadioButton,
                        onClick = { onPickGroup(id) },
                    ),
                ) {
                    if (id == selectedId) SelectedTick()
                }
            }
        }
        SplitSectionLabel("People", modifier = Modifier.padding(top = if (groups.isEmpty()) 0.dp else 24.dp))
        people.forEach { person ->
            val selected = person.name in picked
            PersonRow(
                name = person.name,
                detail = person.phoneNational.takeIf { it.isNotBlank() }?.let(::splitPhoneInviteListLine),
                modifier = Modifier.toggleable(value = selected, role = Role.Checkbox) { toggle(person.name) },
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

@Composable
internal fun SplitSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = TrackColors.TextSecondary,
        modifier = modifier.padding(horizontal = SplitPageInset, vertical = 4.dp),
    )
}
