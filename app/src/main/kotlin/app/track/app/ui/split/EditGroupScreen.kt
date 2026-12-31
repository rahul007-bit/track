package app.track.app.ui.split

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.SPLIT_INVITED_ROW
import app.track.app.SPLIT_INVITE_SENT_CONFIRMATION
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitInviteNotice
import app.track.app.SplitMemberEntity
import app.track.app.SplitPendingPhoneStore
import app.track.app.SplitResult
import app.track.app.SplitStore
import app.track.app.SplitSync
import app.track.app.SplitSyncError
import app.track.app.SplitSyncResult
import app.track.app.splitPendingInviteSummary
import app.track.app.splitPhoneInviteErrorText
import app.track.app.ui.ControlShape
import app.track.app.ui.LocalSheetDragState
import app.track.app.ui.TrackBottomSheet
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackIcons
import app.track.app.ui.TrackTextButton
import app.track.app.ui.sheetDragRegion
import kotlinx.coroutines.launch

private data class SplitInviteRowResult(val message: String, val isError: Boolean)

private val SplitInviteResultsSaver: Saver<Map<String, SplitInviteRowResult>, ArrayList<String>> = Saver(
    save = { results ->
        ArrayList(results.map { (id, result) ->
            "$id\u0000${if (result.isError) 1 else 0}\u0000${result.message}"
        })
    },
    restore = { values ->
        values.mapNotNull { value ->
            val first = value.indexOf('\u0000')
            val second = if (first >= 0) value.indexOf('\u0000', first + 1) else -1
            if (first <= 0 || second <= first) return@mapNotNull null
            value.substring(0, first) to SplitInviteRowResult(
                message = value.substring(second + 1),
                isError = value.substring(first + 1, second) == "1",
            )
        }.toMap()
    },
)

/**
 * Everything about the group itself on one page: its name, inviting people, who is in it, leaving
 * and deleting it. For just you and one person it is their name and an invite.
 */
@Composable
internal fun EditGroupScreen(
    snapshot: SplitGroupSnapshot,
    onBack: () -> Unit,
    onDeleted: () -> Unit,
    resumeInviteAction: String? = null,
    onResumeInviteActionConsumed: () -> Unit = {},
    onNeedAccount: (String) -> Unit = {},
    store: SplitStore = Graph.splitStore,
    sync: SplitSync = Graph.splitSync,
    pendingPhones: SplitPendingPhoneStore = Graph.splitPendingPhones,
) {
    val group = snapshot.group
    val people = snapshot.activeMembers.filter { !it.isMe }
    val meName = splitMeName(splitMeMember(snapshot)?.name)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val account by sync.account.collectAsState()
    var name by rememberSaveable(group.id) { mutableStateOf(group.name) }
    var person by rememberSaveable { mutableStateOf("") }
    var personPhone by rememberSaveable { mutableStateOf("") }
    var personPhoneError by rememberSaveable { mutableStateOf<String?>(null) }
    var personError by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var removeId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var inviteUrl by rememberSaveable(group.id) { mutableStateOf<String?>(null) }
    var inviteAction by remember { mutableStateOf<String?>(null) }
    var inviteError by rememberSaveable { mutableStateOf<String?>(null) }
    var inviteNotice by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingMap by remember(group.id) { mutableStateOf(pendingPhones.forGroup(group.id)) }
    var sentPhonesByMember by remember(group.id) { mutableStateOf(emptyMap<String, String>()) }
    var lastInviteNotice by rememberSaveable(stateSaver = SplitInviteNoticeSaver) {
        mutableStateOf<SplitInviteNotice?>(null)
    }
    var inviteResults by rememberSaveable(stateSaver = SplitInviteResultsSaver) {
        mutableStateOf(emptyMap<String, SplitInviteRowResult>())
    }
    var sendingMemberId by remember { mutableStateOf<String?>(null) }
    var sheetMemberId by rememberSaveable { mutableStateOf<String?>(null) }
    var sheetPhone by rememberSaveable { mutableStateOf("") }
    var sheetPhoneError by rememberSaveable { mutableStateOf<String?>(null) }
    var sheetMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var sheetIsError by rememberSaveable { mutableStateOf(false) }
    var sheetSending by remember { mutableStateOf(false) }
    var directPhone by rememberSaveable(group.id) {
        val other = snapshot.activeMembers.firstOrNull { !it.isMe }
        mutableStateOf(
            other?.let { member -> pendingPhones.phoneFor(group.id, member.id) }
                ?.let(::nationalFromStored)
                .orEmpty(),
        )
    }
    var directPhoneError by rememberSaveable { mutableStateOf<String?>(null) }
    val inviteBusy = inviteAction != null || sendingMemberId != null || sheetSending
    val nameChanged = name.isNotBlank() && name.trim() != group.name

    fun refreshPending() {
        pendingMap = pendingPhones.forGroup(group.id)
    }

    fun existingPhonesExcluding(memberId: String?): List<String> =
        pendingMap.filterKeys { it != memberId }.values.toList() +
            sentPhonesByMember.filterKeys { it != memberId }.values.toList()

    fun storedNational(memberId: String): String =
        pendingMap[memberId]?.let(::nationalFromStored).orEmpty()

    fun saveName() {
        if (!nameChanged) return
        scope.launch {
            val other = snapshot.members.firstOrNull { !it.isMe }.takeIf { snapshot.isDirect }
            val result = if (other != null) {
                store.renameMember(other.id, name.trim())
            } else {
                store.renameGroup(group.id, name.trim())
            }
            when (result) {
                is SplitResult.Ok -> {
                    error = null
                    focusManager.clearFocus()
                }

                is SplitResult.Failed -> error = "Couldn't save the name. Try again."
            }
        }
    }

    fun sendMemberInvite(memberId: String, e164: String, fromSheet: Boolean) {
        if (sendingMemberId != null) return
        keyboard?.hide()
        focusManager.clearFocus()
        sendingMemberId = memberId
        if (fromSheet) {
            sheetMessage = null
            sheetIsError = false
        }
        inviteResults = inviteResults - memberId
        scope.launch {
            val result = sync.inviteMemberByPhone(group.id, memberId, e164)
            sendingMemberId = null
            refreshPending()
            if (result is SplitSyncResult.Ok) {
                sentPhonesByMember = sentPhonesByMember + (memberId to e164)
                if (fromSheet) {
                    inviteResults = inviteResults + (memberId to SplitInviteRowResult(SPLIT_INVITED_ROW, isError = false))
                }
            }
            if (fromSheet) {
                when (result) {
                    is SplitSyncResult.Ok -> {
                        sheetPhone = ""
                        sheetPhoneError = null
                        sheetMessage = SPLIT_INVITE_SENT_CONFIRMATION
                        sheetIsError = false
                    }

                    is SplitSyncResult.Failed -> {
                        if (result.error == SplitSyncError.NotSignedIn) {
                            sheetMemberId = null
                            onNeedAccount("send_pending")
                        } else {
                            sheetMessage = splitPhoneInviteErrorText(result.error)
                            sheetIsError = true
                        }
                    }
                }
            } else {
                when (result) {
                    is SplitSyncResult.Ok -> {
                        lastInviteNotice = SplitInviteNotice(SPLIT_INVITE_SENT_CONFIRMATION, isError = false)
                        inviteResults = inviteResults + (memberId to SplitInviteRowResult(
                            SPLIT_INVITED_ROW,
                            isError = false,
                        ))
                        if (snapshot.isDirect) {
                            directPhone = ""
                            directPhoneError = null
                        }
                    }

                    is SplitSyncResult.Failed -> {
                        if (result.error == SplitSyncError.NotSignedIn) {
                            onNeedAccount("send_pending")
                        } else {
                            val message = splitPhoneInviteErrorText(result.error)
                            lastInviteNotice = SplitInviteNotice(message, isError = true)
                            inviteResults = inviteResults + (memberId to SplitInviteRowResult(
                                message,
                                isError = true,
                            ))
                        }
                    }
                }
            }
        }
    }

    fun addPerson() {
        personError = splitPersonNameError(people.map { it.name }, person, meName)
        if (personError != null) return
        val rawPhone = personPhone
        if (rawPhone.isNotBlank()) {
            val phoneErrorText = splitPersonPhoneErrorNational(
                rawPhone,
                existingPhonesExcluding(null),
                account?.phone,
            )
            if (phoneErrorText != null) {
                personPhoneError = phoneErrorText
                return
            }
        }
        personPhoneError = null
        val addedName = person.trim()
        val national = if (rawPhone.isBlank()) "" else splitPhoneFieldNational(rawPhone)
        val e164 = splitPhoneE164(national)
        person = ""
        personPhone = ""
        scope.launch {
            when (val result = store.addMember(group.id, addedName)) {
                is SplitResult.Failed -> {
                    person = addedName
                    personPhone = national
                    personError = "Couldn't add $addedName. Try again."
                }

                is SplitResult.Ok -> {
                    val member = result.value
                    if (e164 != null) {
                        pendingPhones.put(group.id, member.id, e164)
                        refreshPending()
                        if (sync.account.value == null) {
                            onNeedAccount("send_pending")
                        } else {
                            sendMemberInvite(member.id, e164, fromSheet = false)
                        }
                    }
                }
            }
        }
    }

    fun sendDirectInvite(memberId: String) {
        val errorText = splitPersonPhoneErrorNational(
            directPhone,
            existingPhonesExcluding(memberId),
            account?.phone,
        )
        if (errorText != null) {
            directPhoneError = errorText
            return
        }
        val e164 = splitPhoneE164(directPhone) ?: return
        pendingPhones.put(group.id, memberId, e164)
        refreshPending()
        if (sync.account.value == null) {
            onNeedAccount("send_pending")
            return
        }
        sendMemberInvite(memberId, e164, fromSheet = false)
    }

    fun openInviteSheet(member: SplitMemberEntity) {
        sheetMemberId = member.id
        sheetPhone = storedNational(member.id)
        sheetPhoneError = null
        sheetMessage = null
        sheetIsError = false
        inviteResults = inviteResults - member.id
    }

    suspend fun sendMemberInviteAwait(memberId: String, e164: String) {
        keyboard?.hide()
        focusManager.clearFocus()
        sendingMemberId = memberId
        sheetMessage = null
        sheetIsError = false
        val result = sync.inviteMemberByPhone(group.id, memberId, e164)
        sendingMemberId = null
        refreshPending()
        when (result) {
            is SplitSyncResult.Ok -> {
                sentPhonesByMember = sentPhonesByMember + (memberId to e164)
                sheetPhone = ""
                sheetPhoneError = null
                sheetMessage = SPLIT_INVITE_SENT_CONFIRMATION
                sheetIsError = false
            }

            is SplitSyncResult.Failed -> {
                if (result.error == SplitSyncError.NotSignedIn) {
                    sheetMemberId = null
                    onNeedAccount("send_pending")
                } else {
                    sheetMessage = splitPhoneInviteErrorText(result.error)
                    sheetIsError = true
                }
            }
        }
    }

    fun sendSheetInvite(memberId: String) {
        if (sheetSending || sendingMemberId != null) return
        val errorText = splitPersonPhoneErrorNational(
            sheetPhone,
            existingPhonesExcluding(memberId),
            account?.phone,
        )
        if (errorText != null) {
            sheetPhoneError = errorText
            return
        }
        val e164 = splitPhoneE164(sheetPhone) ?: return
        pendingPhones.put(group.id, memberId, e164)
        refreshPending()
        if (sync.account.value == null) {
            sheetMemberId = null
            onNeedAccount("send_pending")
            return
        }
        scope.launch {
            sheetSending = true
            sendMemberInviteAwait(memberId, e164)
            sheetSending = false
        }
    }

    fun openShareSheet(url: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, splitInviteShareText(group.name, url))
        }
        runCatching { context.startActivity(Intent.createChooser(send, "Share invite")) }
    }

    fun copyInviteLink(url: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Invite link", url))
        inviteNotice = "Link copied"
    }

    fun startInviteAction(action: String, work: suspend () -> SplitSyncResult<String>) {
        if (inviteBusy) return
        if (account == null) {
            onNeedAccount(action)
            return
        }
        inviteAction = action
        inviteError = null
        inviteNotice = null
        scope.launch {
            when (val result = work()) {
                is SplitSyncResult.Ok -> {
                    inviteUrl = result.value
                    inviteAction = null
                    when (action) {
                        "copy" -> copyInviteLink(result.value)
                        else -> openShareSheet(result.value)
                    }
                }

                is SplitSyncResult.Failed -> {
                    inviteAction = null
                    if (result.error == SplitSyncError.NotSignedIn) {
                        onNeedAccount(action)
                    } else {
                        inviteError = splitAccountErrorText(result.error)
                    }
                }
            }
        }
    }

    fun shareInvite() = startInviteAction("share") { sync.shareGroup(group.id) }

    fun copyInvite() = startInviteAction("copy") { sync.shareGroup(group.id) }

    fun stopInvite() {
        if (inviteBusy) return
        if (account == null) {
            onNeedAccount("stop")
            return
        }
        inviteAction = "stop"
        inviteError = null
        inviteNotice = null
        scope.launch {
            when (val result = sync.revokeInvite(group.id)) {
                is SplitSyncResult.Ok -> {
                    inviteUrl = null
                    inviteAction = null
                    inviteNotice = "Link stopped. It no longer works."
                }

                is SplitSyncResult.Failed -> {
                    inviteAction = null
                    if (result.error == SplitSyncError.NotSignedIn) {
                        onNeedAccount("stop")
                    } else {
                        inviteError = splitAccountErrorText(result.error)
                    }
                }
            }
        }
    }

    LaunchedEffect(resumeInviteAction, account?.userId, group.id) {
        val action = resumeInviteAction ?: return@LaunchedEffect
        if (account == null) return@LaunchedEffect
        onResumeInviteActionConsumed()
        when (action) {
            "copy" -> copyInvite()
            "stop" -> stopInvite()
            // In the outer scope: consuming the action restarts this effect and would cancel the send.
            "send_pending" -> scope.launch {
                val pendingBefore = pendingPhones.forGroup(group.id)
                val outcomes = sync.sendPendingInvites(group.id)
                refreshPending()
                var messages = inviteResults
                for (outcome in outcomes) {
                    if (outcome.error == null) {
                        pendingBefore[outcome.memberId]?.let { e164 ->
                            sentPhonesByMember = sentPhonesByMember + (outcome.memberId to e164)
                        }
                    }
                    messages = messages + (outcome.memberId to if (outcome.error != null) {
                        SplitInviteRowResult(splitPhoneInviteErrorText(outcome.error), isError = true)
                    } else {
                        SplitInviteRowResult(SPLIT_INVITED_ROW, isError = false)
                    })
                }
                inviteResults = messages
                splitPendingInviteSummary(outcomes)?.let { lastInviteNotice = it }
            }
            else -> shareInvite()
        }
    }

    LaunchedEffect(snapshot.activeMembers, pendingMap) {
        var updated = pendingMap
        for (memberId in pendingMap.keys) {
            val member = snapshot.members.firstOrNull { it.id == memberId }
            if (member == null || member.deleted || member.removed || member.userId != null) {
                pendingPhones.remove(group.id, memberId)
                updated = updated - memberId
            }
        }
        if (updated != pendingMap) pendingMap = updated
        val staleSent = sentPhonesByMember.keys.filter { memberId ->
            val member = snapshot.members.firstOrNull { it.id == memberId }
            member == null || member.deleted || member.removed || member.userId != null
        }
        if (staleSent.isNotEmpty()) sentPhonesByMember = sentPhonesByMember - staleSent.toSet()
    }

    val defaultInviteDetail = if (snapshot.isDirect) {
        "You both see the same expenses"
    } else {
        "Anyone with the link can join ${group.name}"
    }
    val inviteDetail = when {
        inviteAction == "share" || inviteAction == "copy" -> "Making a link…"
        inviteAction == "stop" -> "Stopping the link…"
        inviteError != null -> inviteError
        inviteNotice != null -> inviteNotice
        else -> defaultInviteDetail
    }

    val directMember = snapshot.activeMembers.firstOrNull { !it.isMe }

    SplitFormScaffold(
        title = if (snapshot.isDirect) "Edit person" else "Edit group",
        onBack = onBack,
        actions = {
            if (!snapshot.isDirect) {
                TrackTextButton(onClick = { confirmDelete = true }) { Text("Delete") }
            }
        },
        notice = lastInviteNotice?.let { inviteNoticeValue ->
            {
                Text(
                    text = inviteNoticeValue.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (inviteNoticeValue.isError) TrackColors.ErrorRed else TrackColors.TextSecondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = SplitPageInset, vertical = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        },
        bottom = if (snapshot.isDirect && directMember != null && directMember.userId == null && !directMember.removed) {
            {
                SplitPrimaryButton(
                    text = if (sendingMemberId == directMember.id) "Sending…" else "Send invite",
                    enabled = !inviteBusy && directPhone.isNotBlank(),
                    onClick = { sendDirectInvite(directMember.id) },
                )
            }
        } else {
            null
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = SplitPageInset),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SplitBadge(icon = splitGroupIcon(name), modifier = Modifier.size(48.dp))
            LineField(
                value = name,
                onValueChange = { name = it },
                label = if (snapshot.isDirect) "Name" else "Group name",
                textStyle = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Medium),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (nameChanged) saveName() else focusManager.clearFocus() },
                ),
                modifier = Modifier.weight(1f),
            )
            if (nameChanged) AccentTextButton("Save", ::saveName)
        }

        if (snapshot.isDirect && directMember != null) {
            if (directMember.userId == null && !directMember.removed) {
                SplitCard(
                    modifier = Modifier
                        .padding(horizontal = SplitPageInset)
                        .padding(top = 16.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Invite ${directMember.name}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = TrackColors.TextPrimary,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "+91",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TrackColors.TextSecondary,
                            )
                            LineField(
                                value = directPhone,
                                onValueChange = { raw ->
                                    val (updated, errorText) = splitPhoneFieldUpdate(raw)
                                    directPhone = updated
                                    directPhoneError = errorText
                                },
                                label = "Phone number",
                                spokenLabel = "Phone number to invite ${directMember.name}",
                                textStyle = MaterialTheme.typography.titleMedium,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Phone,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(onDone = { sendDirectInvite(directMember.id) }),
                                modifier = Modifier.weight(1f),
                            )
                            ContactsPickerButton(
                                onError = { directPhoneError = it },
                                onPicked = { _, pickedNumber ->
                                    if (pickedNumber != null) {
                                        val parsed = parseSplitContactPhone(pickedNumber)
                                        if (parsed.error != null) {
                                            directPhoneError = parsed.error
                                        } else {
                                            val national = parsed.national.orEmpty()
                                            val phoneErrorText = splitPersonPhoneErrorNational(
                                                national,
                                                existingPhonesExcluding(directMember.id),
                                                account?.phone,
                                            )
                                            if (phoneErrorText != null) {
                                                directPhoneError = phoneErrorText
                                            } else {
                                                directPhone = national
                                                directPhoneError = null
                                            }
                                        }
                                    }
                                },
                            )
                        }
                        directPhoneError?.let { message ->
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TrackColors.ErrorRed,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                }
            }
        }

        InviteTicket(
            title = if (snapshot.isDirect) "Invite ${group.name}" else "Invite friends",
            detail = inviteDetail.orEmpty(),
            detailIsError = inviteAction == null && inviteError != null,
            onShare = { shareInvite() },
            onCopy = { copyInvite() },
            enabled = !inviteBusy,
            onStop = if (inviteUrl != null) ::stopInvite else null,
            modifier = Modifier
                .padding(horizontal = SplitPageInset)
                .padding(top = 20.dp),
        )

        if (!snapshot.isDirect) {
            SplitSectionLabel(
                text = if (people.isEmpty()) "Only you so far" else "${people.size + 1} people",
                modifier = Modifier.padding(top = 24.dp),
            )
            PersonRow(name = SPLIT_DEFAULT_ME_NAME) {
                if (people.isNotEmpty()) {
                    TrackTextButton(onClick = { confirmLeave = true }) { Text("Leave") }
                }
            }
            people.forEach { member ->
                val pendingNational = pendingMap[member.id]?.let(::nationalFromStored)
                Column {
                    PersonRow(
                        name = member.name,
                        detail = if (pendingNational != null) splitPhoneInviteListLine(pendingNational) else null,
                    ) {
                        if (member.userId == null && !member.removed) {
                            TrackTextButton(
                                onClick = { openInviteSheet(member) },
                                enabled = !inviteBusy,
                            ) {
                                Text(
                                    text = "Invite",
                                    color = if (inviteBusy) TrackColors.TextSecondary else TrackColors.TextPrimary,
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { removeId = member.id },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = TrackIcons.Close,
                                contentDescription = "Remove ${member.name}",
                                tint = TrackColors.TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    inviteResults[member.id]?.let { result ->
                        Text(
                            text = result.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (result.isError) TrackColors.ErrorRed else TrackColors.TextSecondary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = SplitPageInset + 56.dp)
                                .padding(bottom = 6.dp),
                        )
                    }
                }
            }
            SplitPersonEntry(
                name = person,
                onName = {
                    person = it
                    personError = null
                },
                phone = personPhone,
                onPhone = {
                    personPhone = it
                    personPhoneError = null
                },
                phoneError = personPhoneError,
                onPhoneError = { personPhoneError = it },
                error = personError,
                onAdd = { addPerson() },
                nameLabel = "Add a name",
                ownPhoneE164 = account?.phone,
                existingPhones = existingPhonesExcluding(null),
            )
            Text(
                text = "Add a number to invite them. You can also do it later.",
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
                modifier = Modifier.padding(horizontal = SplitPageInset + 48.dp, vertical = 2.dp),
            )
        } else {
            error?.let { message -> EditErrorLine(message) }
        }
        error?.let { message ->
            if (!snapshot.isDirect) EditErrorLine(message)
        }
    }

    val sheetMember = sheetMemberId?.let { id -> snapshot.activeMembers.firstOrNull { it.id == id } }
    if (sheetMember != null) {
        val sheetBusy = sheetSending || sendingMemberId != null
        TrackBottomSheet(
            onDismiss = {
                sheetMemberId = null
                sheetPhoneError = null
                sheetMessage = null
            },
            dismissEnabled = !sheetBusy,
        ) {
            val sheetDrag = LocalSheetDragState.current
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Invite ${sheetMember.name}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetDragRegion(sheetDrag),
                )
                if (sheetMessage != null) {
                    Text(
                        text = sheetMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (sheetIsError) TrackColors.ErrorRed else TrackColors.TextSecondary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "+91",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TrackColors.TextSecondary,
                        )
                        LineField(
                            value = sheetPhone,
                            onValueChange = { raw ->
                                val (updated, errorText) = splitPhoneFieldUpdate(raw)
                                sheetPhone = updated
                                sheetPhoneError = errorText
                            },
                            label = "Phone number",
                            spokenLabel = "Phone number to invite ${sheetMember.name}",
                            textStyle = MaterialTheme.typography.titleMedium,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Phone,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { sendSheetInvite(sheetMember.id) }),
                            modifier = Modifier.weight(1f),
                        )
                        ContactsPickerButton(
                            onError = { sheetPhoneError = it },
                            onPicked = { _, pickedNumber ->
                                if (pickedNumber != null) {
                                    val parsed = parseSplitContactPhone(pickedNumber)
                                    if (parsed.error != null) {
                                        sheetPhoneError = parsed.error
                                    } else {
                                        val national = parsed.national.orEmpty()
                                        sheetPhone = national
                                        sheetPhoneError = splitPersonPhoneErrorNational(
                                            national,
                                            existingPhonesExcluding(sheetMember.id),
                                            account?.phone,
                                        )
                                    }
                                }
                            },
                        )
                    }
                    sheetPhoneError?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TrackColors.ErrorRed,
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
                SplitPrimaryButton(
                    text = if (sheetBusy) "Sending…" else "Send invite",
                    enabled = !sheetBusy,
                    onClick = { sendSheetInvite(sheetMember.id) },
                )
            }
        }
    }

    people.firstOrNull { it.id == removeId }?.let { member ->
        val blocked = splitRemoveBlockedReason(member.name, snapshot.netBalances[member.id] ?: 0L)
        SettledOnlyDialog(
            title = "Remove ${member.name}?",
            text = "Their old expenses stay in the group.",
            action = "Remove",
            blockedReason = blocked,
            onConfirm = {
                removeId = null
                scope.launch {
                    if (store.removeMember(member.id) is SplitResult.Failed) {
                        error = "Couldn't remove ${member.name}. Try again."
                    } else {
                        pendingPhones.remove(group.id, member.id)
                        sentPhonesByMember = sentPhonesByMember - member.id
                        refreshPending()
                    }
                }
            },
            onDismiss = { removeId = null },
        )
    }

    if (confirmLeave) {
        SettledOnlyDialog(
            title = "Leave ${group.name}?",
            text = "You won't see this group again.",
            action = "Leave",
            blockedReason = splitLeaveBlockedReason(splitGroupNetForMe(snapshot)),
            onConfirm = {
                confirmLeave = false
                scope.launch {
                    when (store.leaveGroup(group.id)) {
                        is SplitResult.Ok -> {
                            pendingPhones.removeGroup(group.id)
                            onDeleted()
                        }

                        is SplitResult.Failed -> error = "Couldn't leave the group. Try again."
                    }
                }
            },
            onDismiss = { confirmLeave = false },
        )
    }

    if (confirmDelete) {
        SettledOnlyDialog(
            title = "Delete group?",
            text = splitDeleteGroupPrompt(group.name),
            action = "Delete group",
            blockedReason = splitDeleteBlockedReason(snapshot),
            onConfirm = {
                confirmDelete = false
                scope.launch {
                    when (store.deleteGroup(group.id)) {
                        is SplitResult.Ok -> {
                            pendingPhones.removeGroup(group.id)
                            onDeleted()
                        }

                        is SplitResult.Failed -> error = "Couldn't delete the group. Try again."
                    }
                }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun EditErrorLine(message: String) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = TrackColors.ErrorRed,
        modifier = Modifier.padding(horizontal = SplitPageInset, vertical = 8.dp),
    )
}

private fun nationalFromStored(e164: String): String =
    if (e164.startsWith("+91")) e164.drop(3) else e164.filter(Char::isDigit).takeLast(10)

@Composable
private fun AccentTextButton(text: String, onClick: () -> Unit) {
    TrackTextButton(onClick = onClick) { Text(text, color = TrackColors.Accent) }
}

/** Nobody goes with money still open, so with a [blockedReason] the dialog says why instead of offering it. */
@Composable
private fun SettledOnlyDialog(
    title: String,
    text: String,
    action: String,
    blockedReason: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (blockedReason == null) title else "Settle up first") },
        text = { Text(blockedReason ?: text) },
        confirmButton = {
            if (blockedReason == null) {
                TrackTextButton(onClick = onConfirm) { Text(action, color = TrackColors.ErrorRed) }
            } else {
                TrackTextButton(onClick = onDismiss) { Text("OK") }
            }
        },
        dismissButton = if (blockedReason == null) {
            { TrackTextButton(onClick = onDismiss) { Text("Cancel") } }
        } else {
            null
        },
        containerColor = TrackColors.Surface,
    )
}
