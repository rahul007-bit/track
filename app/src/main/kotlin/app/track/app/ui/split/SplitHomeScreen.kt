package app.track.app.ui.split

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitJoinCandidate
import app.track.app.SplitJoinChoice
import app.track.app.SplitPhoneInvite
import app.track.app.SplitSync
import app.track.app.SplitSyncError
import app.track.app.SplitSyncResult
import app.track.app.splitDeclineErrorText
import app.track.app.splitDeclineInvitePrompt
import app.track.app.splitInviteAcceptErrorText
import app.track.app.splitPhoneInviteHeadline
import app.track.app.splitPhoneInvitePeopleLine
import app.track.app.ui.ControlShape
import app.track.app.ui.TrackAddFab
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackIcons
import app.track.app.ui.TrackOutlinedButton
import app.track.app.ui.TrackTextButton
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * Split home: waiting invites, then overall position in one sentence, one card per group with who
 * is in it and where you stand, then everyone you share costs with. Old settled groups tuck behind
 * a toggle.
 */
@Composable
fun SplitHomeScreen(
    snapshots: List<SplitGroupSnapshot>,
    onBack: () -> Unit,
    onOpenGroup: (String) -> Unit,
    onOpenPerson: (String) -> Unit,
    onCreateGroup: () -> Unit,
    onAddExpense: () -> Unit,
    modifier: Modifier = Modifier,
    showOldSettled: Boolean = false,
    onShowOldSettledChange: (Boolean) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    nowMs: Long = System.currentTimeMillis(),
    showSignInAgain: Boolean = false,
    showReturningSignIn: Boolean = false,
    showSetupCard: Boolean = false,
    onSignIn: () -> Unit = {},
    onSignInForInvite: (String) -> Unit = { onSignIn() },
    autoAcceptInviteId: String? = null,
    onAutoAcceptConsumed: () -> Unit = {},
    onSetUp: () -> Unit = {},
    onDismissSetup: () -> Unit = {},
    hasActivity: Boolean = false,
    onOpenActivity: () -> Unit = {},
    invites: List<SplitPhoneInvite> = emptyList(),
    sync: SplitSync = Graph.splitSync,
) {
    val scope = rememberCoroutineScope()
    val refresh = rememberSplitRefreshState(sync)
    val account by sync.account.collectAsState()
    var workingInviteId by remember { mutableStateOf<String?>(null) }
    var inviteMessage by remember { mutableStateOf<String?>(null) }
    var declineInvite by remember { mutableStateOf<SplitPhoneInvite?>(null) }
    var choiceInviteId by rememberSaveable { mutableStateOf<String?>(null) }
    var choiceCandidates by rememberSaveable(stateSaver = SplitJoinCandidatesSaver) {
        mutableStateOf<List<SplitJoinCandidate>?>(null)
    }
    var choiceError by rememberSaveable { mutableStateOf<String?>(null) }

    // The list keeps its first visible item in place, so an invite arriving on top would land off screen.
    // Must run before the next layout pass, which is why this is not a LaunchedEffect.
    val topInviteId = invites.firstOrNull()?.id
    val shownTopInviteId = remember { arrayOf(topInviteId) }
    SideEffect {
        if (shownTopInviteId[0] != topInviteId) {
            shownTopInviteId[0] = topInviteId
            if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) {
                listState.requestScrollToItem(0)
            }
        }
    }

    fun acceptInvite(inviteId: String, choice: SplitJoinChoice, fromSheet: Boolean) {
        if (workingInviteId != null) return
        workingInviteId = inviteId
        if (fromSheet) choiceError = null else inviteMessage = null
        scope.launch {
            when (val result = sync.acceptPhoneInvite(inviteId, choice)) {
                is SplitSyncResult.Ok -> {
                    workingInviteId = null
                    choiceInviteId = null
                    choiceCandidates = null
                    choiceError = null
                    onOpenGroup(result.value)
                }

                is SplitSyncResult.Failed -> {
                    workingInviteId = null
                    when (val error = result.error) {
                        is SplitSyncError.ChooseMember -> {
                            choiceInviteId = inviteId
                            choiceCandidates = error.candidates
                            choiceError = null
                            inviteMessage = null
                        }

                        SplitSyncError.NotSignedIn -> {
                            choiceInviteId = null
                            choiceCandidates = null
                            choiceError = null
                            onSignInForInvite(inviteId)
                        }

                        else -> {
                            val message = splitInviteAcceptErrorText(error)
                            if (fromSheet && choiceCandidates != null) {
                                choiceError = message
                            } else {
                                inviteMessage = message
                            }
                        }
                    }
                }
            }
        }
    }

    fun joinInvite(invite: SplitPhoneInvite) {
        acceptInvite(invite.id, SplitJoinChoice(canChoose = true), fromSheet = false)
    }

    LaunchedEffect(autoAcceptInviteId, invites, account != null) {
        val id = autoAcceptInviteId ?: return@LaunchedEffect
        if (account == null) return@LaunchedEffect
        val invite = invites.firstOrNull { it.id == id } ?: return@LaunchedEffect
        onAutoAcceptConsumed()
        joinInvite(invite)
    }

    fun declineInvite(invite: SplitPhoneInvite) {
        if (workingInviteId != null) return
        workingInviteId = invite.id
        inviteMessage = null
        scope.launch {
            val result = sync.declinePhoneInvite(invite.id)
            workingInviteId = null
            declineInvite = null
            if (result is SplitSyncResult.Failed) {
                if (result.error == SplitSyncError.NotSignedIn) {
                    onSignIn()
                } else {
                    inviteMessage = splitDeclineErrorText(result.error)
                }
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(TrackColors.Background)
                .systemBarsPadding(),
        ) {
            SplitPageHeader(
            title = "Split",
            onBack = onBack,
            actionsBelow = splitTextWidthDp() < 300f,
            actions = {
                if (snapshots.isNotEmpty() || hasActivity) {
                    TrackTextButton(onClick = onOpenActivity) { Text("Activity") }
                }
                if (snapshots.isNotEmpty()) {
                    TrackTextButton(onClick = onCreateGroup) { Text("New group") }
                }
            },
        )
        SplitRefreshErrorLine(refresh.error)
            inviteMessage?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.ErrorRed,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = SplitPageInset, vertical = 6.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }

        Box(modifier = Modifier.fillMaxSize()) {
            SplitRefreshBox(
                state = refresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (showSetupCard) {
                        item(key = "split-setup-card") {
                            SplitSetupCard(onSetUp = onSetUp, onJustPhone = onDismissSetup)
                        }
                    }
                    if (showSignInAgain) {
                        item(key = "split-signed-out") {
                            SplitSignInLine(
                                text = "Signed out. Sign in to sync shared groups.",
                                onSignIn = onSignIn,
                            )
                        }
                    }
                    if (invites.isNotEmpty()) {
                        items(invites, key = { "split-invite-${it.id}" }) { invite ->
                            SplitInviteCard(
                                invite = invite,
                                busy = workingInviteId != null,
                                working = workingInviteId == invite.id,
                                onJoin = { joinInvite(invite) },
                                onDecline = {
                                    if (workingInviteId == null) declineInvite = invite
                                },
                            )
                        }
                    }
                    if (snapshots.isEmpty()) {
                        item(key = "split-empty") {
                            SplitHomeEmptyCard(onCreateGroup, onAddExpense, compact = showSetupCard)
                        }
                        if (showReturningSignIn) {
                            item(key = "split-returning-sign-in") {
                                SplitSignInLine(
                                    text = "Had shared groups before?",
                                    onSignIn = onSignIn,
                                )
                            }
                        }
                    } else {
                        val overallText = splitOverallSentence(snapshots).orEmpty()
                        val groups = splitHomeGroups(snapshots.filter { !it.isDirect }, showOldSettled, nowMs)
                        val people = splitPeople(snapshots)
                        item(key = "split-overall") {
                            Text(
                                text = overallText,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Normal,
                                color = TrackColors.TextPrimary,
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }
                        items(groups.visible, key = { it.group.id }) { snapshot ->
                            SplitGroupCard(
                                snapshot = snapshot,
                                onClick = { onOpenGroup(snapshot.group.id) },
                            )
                        }
                        if (groups.hiddenOld.isNotEmpty()) {
                            item(key = "split-old-settled-toggle") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(ControlShape)
                                        .clickable(role = Role.Button) { onShowOldSettledChange(!showOldSettled) }
                                        .padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = splitOldSettledToggleLabel(groups.hiddenOld.size, showOldSettled),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = TrackColors.TextSecondary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(
                                        imageVector = if (showOldSettled) SplitIcons.ChevronUp else TrackIcons.ChevronDown,
                                        contentDescription = null,
                                        tint = TrackColors.TextSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                        if (people.isNotEmpty()) {
                            item(key = "split-people-heading") {
                                Text(
                                    text = "People",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = TrackColors.TextPrimary,
                                    modifier = Modifier.padding(top = 12.dp),
                                )
                            }
                            item(key = "split-people") {
                                Column {
                                    people.forEach { person ->
                                        PersonRow(
                                            name = person.name,
                                            detail = splitPersonText(person.netPaise),
                                            inset = 4.dp,
                                            modifier = Modifier
                                                .clip(ControlShape)
                                                .clickable(role = Role.Button) { onOpenPerson(person.name) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (snapshots.isNotEmpty()) {
                TrackAddFab(
                    onClick = onAddExpense,
                    contentDescription = "Add expense",
                    containerColor = TrackColors.Accent,
                    contentColor = TrackColors.OnAccent,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp),
                )
            }
        }
        }

        val sheetInviteId = choiceInviteId
        val sheetCandidates = choiceCandidates
        if (sheetInviteId != null && sheetCandidates != null) {
            SplitChooseMemberSheet(
                candidates = sheetCandidates,
                busy = workingInviteId == sheetInviteId,
                error = choiceError,
                onChooseMember = { candidate ->
                    acceptInvite(
                        sheetInviteId,
                        SplitJoinChoice(canChoose = true, memberId = candidate.id),
                        fromSheet = true,
                    )
                },
                onChooseNew = {
                    acceptInvite(
                        sheetInviteId,
                        SplitJoinChoice(canChoose = true, asNew = true),
                        fromSheet = true,
                    )
                },
                onDismiss = {
                    choiceInviteId = null
                    choiceCandidates = null
                    choiceError = null
                },
            )
        }

        declineInvite?.let { invite ->
            AlertDialog(
                onDismissRequest = { if (workingInviteId == null) declineInvite = null },
                containerColor = TrackColors.Surface,
                title = {
                    Text(
                        text = "Decline invite?",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                    )
                },
                text = {
                    Text(
                        text = splitDeclineInvitePrompt(invite.invitedBy),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TrackColors.TextSecondary,
                    )
                },
                confirmButton = {
                    TrackTextButton(
                        onClick = { declineInvite(invite) },
                        enabled = workingInviteId == null,
                    ) {
                        Text(
                            text = if (workingInviteId == invite.id) "Declining…" else "Decline",
                            color = TrackColors.ErrorRed,
                        )
                    }
                },
                dismissButton = {
                    TrackTextButton(
                        onClick = { declineInvite = null },
                        enabled = workingInviteId == null,
                    ) { Text("Cancel") }
                },
            )
        }
    }
}

@Composable
private fun SplitInviteCard(
    invite: SplitPhoneInvite,
    busy: Boolean,
    working: Boolean,
    onJoin: () -> Unit,
    onDecline: () -> Unit,
) {
    val people = splitPhoneInvitePeopleLine(invite.people)
    SplitCard {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SplitBadge(icon = SplitIcons.Users, modifier = Modifier.size(40.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = splitPhoneInviteHeadline(invite),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (people.isNotEmpty()) {
                        Text(
                            text = people,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TrackColors.TextSecondary,
                        )
                    }
                }
            }
            val stacked = splitTextWidthDp() < 220f
            if (stacked) {
                SplitPrimaryButton(
                    text = if (working) "Joining…" else "Join",
                    onClick = onJoin,
                    enabled = !busy,
                )
                TrackOutlinedButton(
                    onClick = onDecline,
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                ) { Text("Decline") }
            } else Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TrackOutlinedButton(
                    onClick = onDecline,
                    enabled = !busy,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp),
                ) { Text("Decline") }
                SplitPrimaryButton(
                    text = if (working) "Joining…" else "Join",
                    onClick = onJoin,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Quiet line with a sign-in action, above the list or below the empty card. */
@Composable
private fun SplitSignInLine(text: String, onSignIn: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = TrackColors.TextSecondary,
            modifier = Modifier.weight(1f),
        )
        TrackTextButton(onClick = onSignIn) {
            Text("Sign in", color = TrackColors.Accent)
        }
    }
}

/** First-run card asking to set up an account for sharing groups; "This phone only" hides it for good. */
@Composable
private fun SplitSetupCard(
    onSetUp: () -> Unit,
    onJustPhone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SplitCard(modifier = modifier) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Share groups with friends",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Text(
                text = "Add your name, phone number and a PIN so everyone in a group " +
                    "sees the same expenses.",
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextSecondary,
            )
            SplitPrimaryButton(
                text = "Set up",
                onClick = onSetUp,
                modifier = Modifier.padding(top = 4.dp),
            )
            TrackTextButton(
                onClick = onJustPhone,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text("This phone only", color = TrackColors.TextSecondary)
            }
        }
    }
}

@Composable
private fun SplitHomeEmptyCard(
    onCreateGroup: () -> Unit,
    onAddExpense: () -> Unit,
    compact: Boolean = false,
) {
    if (compact) {
        SplitCard {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Share costs with a group or one friend.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.TextSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TrackOutlinedButton(
                        onClick = onCreateGroup,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) {
                        Text(
                            text = "Start a group",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                        )
                    }
                    TrackTextButton(
                        onClick = onAddExpense,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) {
                        Text(
                            text = "Add one",
                            style = MaterialTheme.typography.labelLarge,
                            color = TrackColors.TextPrimary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        return
    }
    SplitCard {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(ControlShape)
                    .background(TrackColors.SurfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = SplitIcons.Users,
                    contentDescription = null,
                    tint = TrackColors.TextSecondary,
                    modifier = Modifier.size(22.dp),
                )
            }
            Text(
                text = "Share costs with a group or one friend.",
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextSecondary,
            )
            SplitPrimaryButton(
                text = "Start a group",
                onClick = onCreateGroup,
            )
            TrackOutlinedButton(
                onClick = onAddExpense,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
            ) { Text("Add one") }
        }
    }
}

@Composable
private fun SplitGroupCard(
    snapshot: SplitGroupSnapshot,
    onClick: () -> Unit,
) {
    val net = splitGroupNetForMe(snapshot)
    val direction = splitGroupDirection(net)
    SplitCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SplitBadge(icon = splitGroupIcon(snapshot.group.name), modifier = Modifier.size(48.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = snapshot.group.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = splitGroupPeopleLine(snapshot),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TrackColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (direction == null) {
                Text(
                    text = splitGroupPositionText(net),
                    style = MaterialTheme.typography.bodyLarge,
                    color = TrackColors.TextSecondary,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = direction,
                        style = MaterialTheme.typography.bodyLarge,
                        color = TrackColors.TextSecondary,
                        modifier = Modifier.alignByBaseline(),
                    )
                    Text(
                        text = splitAmountText(abs(net)),
                        style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Medium,
                        color = if (net > 0L) TrackColors.IncomeGreen else TrackColors.TextPrimary,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
            }
        }
    }
}
