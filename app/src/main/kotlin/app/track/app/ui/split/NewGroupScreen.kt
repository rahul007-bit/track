package app.track.app.ui.split

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.SplitPendingPhoneStore
import app.track.app.SplitResult
import app.track.app.SplitStore
import app.track.app.SplitSync
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackIcons
import app.track.app.ui.TrackTextButton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Two short pages: name the group, then add people. People are optional and can be added later. */
@Composable
fun NewGroupScreen(
    onBack: () -> Unit,
    onCreated: (groupId: String, hasPendingInvites: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    meName: String? = null,
    store: SplitStore = Graph.splitStore,
    sync: SplitSync = Graph.splitSync,
    pendingPhones: SplitPendingPhoneStore = Graph.splitPendingPhones,
) {
    val scope = rememberCoroutineScope()
    val account by sync.account.collectAsState()
    var onPeople by rememberSaveable { mutableStateOf(false) }
    var groupName by rememberSaveable { mutableStateOf("") }
    var personInput by rememberSaveable { mutableStateOf("") }
    var phoneInput by rememberSaveable { mutableStateOf("") }
    var phoneError by rememberSaveable { mutableStateOf<String?>(null) }
    var people by rememberSaveable(stateSaver = SplitPersonListSaver) {
        mutableStateOf(emptyList<SplitPersonWithPhone>())
    }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var personError by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    val ownerName = splitMeName(meName)

    fun addPerson(): Boolean {
        personError = splitPersonNameError(people.map { it.name }, personInput, ownerName)
        if (personError != null) return false
        val rawPhone = phoneInput
        val existingPhones = people.mapNotNull { person -> splitPhoneE164(person.phoneNational) }
        phoneError = splitPersonPhoneErrorNational(rawPhone, existingPhones, account?.phone)
        if (phoneError != null) return false
        val national = if (rawPhone.isBlank()) "" else {
            parseSplitContactPhone(rawPhone).national
                ?: splitPhoneFieldNational(rawPhone).takeIf { it.length == 10 }
                ?: ""
        }
        people = people + SplitPersonWithPhone(personInput.trim(), national)
        personInput = ""
        phoneInput = ""
        phoneError = null
        return true
    }

    fun createGroup() {
        if (creating) return
        // A name still in the field was meant to be added.
        if ((personInput.isNotBlank() || phoneInput.isNotBlank()) && !addPerson()) return
        creating = true
        error = null
        scope.launch {
            when (val result = store.createGroup(groupName.trim(), ownerName, people.map { it.name })) {
                is SplitResult.Failed -> {
                    creating = false
                    error = "Couldn't create the group. Try again."
                }

                is SplitResult.Ok -> {
                    val groupId = result.value.id
                    val pendingCount = storePendingPhonesForGroup(store, pendingPhones, groupId, people)
                    creating = false
                    onCreated(groupId, pendingCount > 0)
                }
            }
        }
    }

    BackHandler(enabled = onPeople) { onPeople = false }
    AnimatedContent(
        targetState = onPeople,
        transitionSpec = { splitPageSlide(forward = targetState) },
        label = "new-group-page",
        modifier = modifier,
    ) { peoplePage ->
        if (peoplePage) {
            PeoplePage(
                input = personInput,
                phoneInput = phoneInput,
                phoneError = phoneError,
                error = personError,
                people = people,
                creating = creating,
                createError = error,
                onBack = { onPeople = false },
                onInput = {
                    personInput = it
                    personError = null
                    error = null
                },
                onPhoneInput = {
                    phoneInput = it
                    phoneError = null
                },
                onPhoneError = { phoneError = it },
                onAdd = { addPerson() },
                onRemove = { person -> people = people - person },
                onCreate = { createGroup() },
                ownPhoneE164 = account?.phone,
                existingPhones = people.mapNotNull { splitPhoneE164(it.phoneNational) },
            )
        } else {
            NamePage(
                name = groupName,
                onName = { groupName = it },
                onBack = onBack,
                onNext = { if (groupName.isNotBlank()) onPeople = true },
            )
        }
    }
}

@Composable
private fun NamePage(
    name: String,
    onName: (String) -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    SplitFormScaffold(
        title = "New group",
        onBack = onBack,
        bottom = { SplitPrimaryButton(text = "Next", enabled = name.isNotBlank(), onClick = onNext) },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = SplitPageInset, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SplitBadge(icon = splitGroupIcon(name))
            LineField(
                value = name,
                onValueChange = onName,
                label = "Group name",
                textStyle = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Normal),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Next,
                ),
                keyboardActions = KeyboardActions(onNext = { onNext() }),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focus),
            )
        }
    }
}

@Composable
private fun PeoplePage(
    input: String,
    phoneInput: String,
    phoneError: String?,
    error: String?,
    people: List<SplitPersonWithPhone>,
    creating: Boolean,
    createError: String?,
    onBack: () -> Unit,
    onInput: (String) -> Unit,
    onPhoneInput: (String) -> Unit,
    onPhoneError: (String?) -> Unit,
    onAdd: () -> Unit,
    onRemove: (SplitPersonWithPhone) -> Unit,
    onCreate: () -> Unit,
    ownPhoneE164: String?,
    existingPhones: Collection<String>,
) {
    SplitFormScaffold(
        title = "Who's in it?",
        onBack = onBack,
        bottom = { SplitPrimaryButton(text = "Create group", enabled = !creating, onClick = onCreate) },
    ) {
        SplitPersonEntry(
            name = input,
            onName = onInput,
            phone = phoneInput,
            onPhone = onPhoneInput,
            phoneError = phoneError,
            onPhoneError = onPhoneError,
            error = error,
            onAdd = onAdd,
            nameTextStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal),
            ownPhoneE164 = ownPhoneE164,
            existingPhones = existingPhones,
        )
        Text(
            text = "Add a number to invite them. You can also do it later.",
            style = MaterialTheme.typography.bodySmall,
            color = TrackColors.TextSecondary,
            modifier = Modifier.padding(horizontal = SplitPageInset + 48.dp, vertical = 2.dp),
        )
        if (createError != null) {
            Text(
                text = createError,
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.ErrorRed,
                modifier = Modifier.padding(horizontal = SplitPageInset, vertical = 8.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        people.asReversed().forEach { person ->
            PersonRow(
                name = person.name,
                detail = if (person.phoneNational.isNotBlank()) {
                    splitPhoneInviteListLine(person.phoneNational)
                } else {
                    null
                },
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onRemove(person) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = TrackIcons.Close,
                        contentDescription = "Remove ${person.name}",
                        tint = TrackColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        PersonRow(name = SPLIT_DEFAULT_ME_NAME)
    }
}

internal val SplitStringListSaver: androidx.compose.runtime.saveable.Saver<List<String>, ArrayList<String>> =
    androidx.compose.runtime.saveable.Saver(
        save = { ArrayList(it) },
        restore = { it.toList() },
    )
