package app.track.app.ui.split

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.SplitInvitePreview
import app.track.app.SplitJoinCandidate
import app.track.app.SplitJoinChoice
import app.track.app.SplitSync
import app.track.app.SplitSyncError
import app.track.app.SplitSyncResult
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackOutlinedButton
import kotlinx.coroutines.launch

private sealed interface SplitJoinLoad {
    data object Loading : SplitJoinLoad
    data class Ready(val preview: SplitInvitePreview) : SplitJoinLoad
    data class Failed(val error: SplitSyncError) : SplitJoinLoad
}

/**
 * Where an invite link lands: who invited you and to what, then one Join button.
 * Without an account, [onNeedAccount] opens the account page first and [autoJoin] finishes the join on return.
 */
@Composable
internal fun SplitJoinScreen(
    code: String,
    onBack: () -> Unit,
    onJoined: (String) -> Unit,
    onNeedAccount: () -> Unit,
    autoJoin: Boolean = false,
    onAutoJoinConsumed: () -> Unit = {},
    sync: SplitSync = Graph.splitSync,
) {
    val scope = rememberCoroutineScope()
    val account by sync.account.collectAsState()
    var attempt by rememberSaveable(code) { mutableIntStateOf(0) }
    var joining by remember { mutableStateOf(false) }
    var joinError by rememberSaveable(code) { mutableStateOf<String?>(null) }
    var choiceCandidates by rememberSaveable(code, stateSaver = SplitJoinCandidatesSaver) {
        mutableStateOf<List<SplitJoinCandidate>?>(null)
    }
    var choiceError by rememberSaveable(code) { mutableStateOf<String?>(null) }
    val load by produceState<SplitJoinLoad>(initialValue = SplitJoinLoad.Loading, code, attempt) {
        value = SplitJoinLoad.Loading
        value = when (val result = sync.previewInvite(code)) {
            is SplitSyncResult.Ok -> SplitJoinLoad.Ready(result.value)
            is SplitSyncResult.Failed -> SplitJoinLoad.Failed(result.error)
        }
    }
    val ready = (load as? SplitJoinLoad.Ready)?.preview

    fun startJoin(
        choice: SplitJoinChoice = SplitJoinChoice(canChoose = true),
        fromSheet: Boolean = false,
    ) {
        if (joining) return
        if (account == null) {
            onNeedAccount()
            return
        }
        joining = true
        if (fromSheet) choiceError = null else joinError = null
        scope.launch {
            when (val result = sync.joinInvite(code, choice)) {
                is SplitSyncResult.Ok -> {
                    joining = false
                    choiceCandidates = null
                    choiceError = null
                    onJoined(result.value)
                }

                is SplitSyncResult.Failed -> {
                    joining = false
                    when (val error = result.error) {
                        is SplitSyncError.ChooseMember -> {
                            choiceCandidates = error.candidates
                            choiceError = null
                            joinError = null
                        }

                        SplitSyncError.NotSignedIn -> {
                            choiceCandidates = null
                            choiceError = null
                            onNeedAccount()
                        }

                        else -> {
                            val message = splitAccountErrorText(error)
                            if (fromSheet && choiceCandidates != null) {
                                choiceError = message
                            } else {
                                joinError = message
                            }
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(autoJoin, ready, account != null) {
        if (!autoJoin || ready == null) return@LaunchedEffect
        onAutoJoinConsumed()
        startJoin()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        SplitFormScaffold(
            title = "Join group",
            onBack = onBack,
            bottom = if (ready != null) {
                {
                    joinError?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TrackColors.ErrorRed,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    val groupName = ready.groupName.trim()
                    SplitPrimaryButton(
                        text = when {
                            joining -> "Joining…"
                            groupName.isNotEmpty() -> "Join $groupName"
                            else -> "Join"
                        },
                        enabled = !joining,
                        onClick = { startJoin() },
                    )
                }
            } else {
                null
            },
        ) {
            Column(
                modifier = Modifier.padding(horizontal = SplitPageInset),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (val state = load) {
                    SplitJoinLoad.Loading -> Text(
                        text = "Opening invite…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TrackColors.TextSecondary,
                    )

                    is SplitJoinLoad.Failed -> {
                        Text(
                            text = splitAccountErrorText(state.error),
                            style = MaterialTheme.typography.titleMedium,
                            color = TrackColors.TextPrimary,
                        )
                        if (state.error == SplitSyncError.BadInvite || state.error == SplitSyncError.NotFound) {
                            Text(
                                text = "Ask the person who shared it for a new link.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TrackColors.TextSecondary,
                            )
                        } else {
                            TrackOutlinedButton(onClick = { attempt += 1 }) { Text("Try again") }
                        }
                    }

                    is SplitJoinLoad.Ready -> {
                        Text(
                            text = splitInviteHeading(state.preview),
                            style = MaterialTheme.typography.headlineSmall,
                            color = TrackColors.TextPrimary,
                        )
                        splitInvitePeopleLine(state.preview.people)?.let { people ->
                            Text(
                                text = people,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TrackColors.TextSecondary,
                            )
                        }
                    }
                }
            }
        }
        val candidates = choiceCandidates
        if (candidates != null) {
            SplitChooseMemberSheet(
                candidates = candidates,
                busy = joining,
                error = choiceError,
                onChooseMember = { candidate ->
                    startJoin(
                        SplitJoinChoice(canChoose = true, memberId = candidate.id),
                        fromSheet = true,
                    )
                },
                onChooseNew = {
                    startJoin(SplitJoinChoice(canChoose = true, asNew = true), fromSheet = true)
                },
                onDismiss = {
                    choiceCandidates = null
                    choiceError = null
                },
            )
        }
    }
}
