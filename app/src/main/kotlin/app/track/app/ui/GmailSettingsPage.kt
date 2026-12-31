package app.track.app.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.track.app.GmailAuth
import app.track.app.GmailAuthOutcome
import app.track.app.GmailFetchException
import app.track.app.GmailNotifications
import app.track.app.GmailScheduler
import app.track.app.Graph
import app.track.app.findActivity
import app.track.core.parser.AddSenderResult
import app.track.core.parser.GmailCopy
import app.track.core.parser.GmailSuggestionState
import app.track.core.parser.MailSenders
import kotlinx.coroutines.launch

private data class GmailAuthTarget(
    val email: String?,
    val reconnect: Boolean,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GmailSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val activity = remember(context) { context.findActivity() }
    val state by Graph.gmailStore.state.collectAsState()
    val checking by Graph.gmail.checking.collectAsState()
    val rulesSenders by Graph.rulesMailSenders.collectAsState()
    val allSenders = remember(rulesSenders, state.userSenders, state.disabledSenderKeys) {
        MailSenders.resolve(rulesSenders, state.userSenders, state.disabledSenderKeys)
    }
    var addInput by rememberSaveable { mutableStateOf("") }
    var sendersExpanded by rememberSaveable { mutableStateOf(false) }
    var addError by remember { mutableStateOf<String?>(null) }
    var confirmAuth by remember { mutableStateOf<GmailAuthTarget?>(null) }
    var disconnectEmail by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val finishConnect: suspend (String) -> Unit = { token ->
        runCatching { Graph.gmail.connectWithToken(token) }.fold(
            onSuccess = { result ->
                GmailNotifications.cancel(context, result.email)
                GmailScheduler.onAccountConnected(context)
                AppMessages.show(
                    if (result.reconnected) "Reconnected ${result.email}" else "Connected ${result.email}",
                    AppMessageDuration.LONG,
                )
            },
            onFailure = { error ->
                AppMessages.show(
                    (error as? GmailFetchException)?.message ?: "Couldn't connect Gmail. Try again.",
                    AppMessageDuration.LONG,
                )
            },
        )
    }

    val authLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        scope.launch {
            if (result.resultCode != Activity.RESULT_OK || result.data == null) {
                AppMessages.show("Google sign-in was cancelled")
                busy = false
                return@launch
            }
            val token = GmailAuth.resultFromIntent(context, result.data)?.accessToken
            if (token.isNullOrBlank()) {
                AppMessages.show("Couldn't connect Gmail. Try again.", AppMessageDuration.LONG)
            } else {
                finishConnect(token)
            }
            busy = false
        }
    }

    val launchAuth: (GmailAuthTarget) -> Unit = { target ->
        val host = activity
        if (host == null) {
            AppMessages.show("Google sign-in isn't available here", AppMessageDuration.LONG)
        } else {
            scope.launch {
                busy = true
                when (val outcome = GmailAuth.authorize(host, target.email)) {
                    is GmailAuthOutcome.Resolution -> {
                        runCatching {
                            authLauncher.launch(
                                androidx.activity.result.IntentSenderRequest.Builder(outcome.intentSender).build(),
                            )
                        }.onFailure {
                            AppMessages.show("Google sign-in didn't open. Try again.", AppMessageDuration.LONG)
                            busy = false
                        }
                    }
                    is GmailAuthOutcome.Token -> {
                        finishConnect(outcome.accessToken)
                        busy = false
                    }
                    is GmailAuthOutcome.Failed -> {
                        AppMessages.show(outcome.message, AppMessageDuration.LONG)
                        busy = false
                    }
                }
            }
        }
    }

    val setSenderEnabled: (String, Boolean) -> Unit = { key, enabled ->
        Graph.gmailStore.update { current ->
            val disabled = if (enabled) current.disabledSenderKeys - key else current.disabledSenderKeys + key
            current.copy(disabledSenderKeys = disabled)
        }
        if (enabled) GmailScheduler.requestBackgroundFetch(context)
    }

    val removeSender: (String) -> Unit = { key ->
        Graph.gmailStore.update { current ->
            current.copy(
                userSenders = current.userSenders.filterNot { it.key == key },
                disabledSenderKeys = current.disabledSenderKeys - key,
            )
        }
        AppMessages.show("Sender removed")
    }

    val addSender: () -> Unit = {
        val existing = MailSenders.resolve(rulesSenders, state.userSenders, state.disabledSenderKeys)
        when (val result = MailSenders.validateUserInput(addInput, existing)) {
            is AddSenderResult.Valid -> {
                Graph.gmailStore.update { current ->
                    current.copy(
                        userSenders = current.userSenders + result.sender,
                        disabledSenderKeys = current.disabledSenderKeys - result.sender.key,
                    )
                }
                addInput = ""
                addError = null
                AppMessages.show("Sender added")
                GmailScheduler.requestBackgroundFetch(context)
            }
            is AddSenderResult.Invalid -> addError = result.message
        }
    }

    val approveSuggestion: (GmailSuggestionState) -> Unit = { suggestion ->
        val existing = MailSenders.resolve(rulesSenders, state.userSenders, state.disabledSenderKeys)
        when (val result = MailSenders.validateUserInput(suggestion.key, existing)) {
            is AddSenderResult.Valid -> {
                Graph.gmailStore.update { current ->
                    current.copy(
                        userSenders = current.userSenders + result.sender,
                        disabledSenderKeys = current.disabledSenderKeys - result.sender.key,
                        suggestions = current.suggestions.filterNot { it.key == suggestion.key },
                    )
                }
                AppMessages.show("Sender added")
                GmailScheduler.requestBackgroundFetch(context)
            }
            is AddSenderResult.Invalid -> {
                Graph.gmailStore.update { current ->
                    current.copy(
                        suggestions = current.suggestions.filterNot { it.key == suggestion.key },
                        dismissedSuggestions = current.dismissedSuggestions + suggestion.key,
                    )
                }
                AppMessages.show(result.message)
            }
        }
    }

    val dismissSuggestion: (GmailSuggestionState) -> Unit = { suggestion ->
        Graph.gmailStore.update { current ->
            current.copy(
                suggestions = current.suggestions.filterNot { it.key == suggestion.key },
                dismissedSuggestions = current.dismissedSuggestions + suggestion.key,
            )
        }
    }

    val disconnect: (String) -> Unit = { email ->
        scope.launch {
            val revoked = runCatching { Graph.gmail.disconnect(email) }.getOrDefault(false)
            GmailNotifications.cancel(context, email)
            GmailScheduler.syncPeriodic(context)
            disconnectEmail = null
            AppMessages.show(
                if (revoked) {
                    "Account removed"
                } else {
                    "Removed from track. Remove access in your Google account if it remains."
                },
                AppMessageDuration.LONG,
            )
        }
    }

    SettingsPage(title = "Gmail", onBack = onBack) {
        item(key = "gmail-intro") {
            SettingsSection {
                Text(
                    text = "Read-only. track reads payment emails from the senders you switch on, on this phone. " +
                        "Nothing is sent to our server, and track can't send, change or delete email.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }

        if (state.accounts.isEmpty()) {
            item(key = "gmail-connect-empty") {
                Column(modifier = Modifier.padding(top = 16.dp)) {
                    SettingsSection {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Connect Gmail",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = TrackColors.TextPrimary,
                                )
                                Text(
                                    text = "Find payments that a bank only emails about.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TrackColors.TextSecondary,
                                )
                            }
                            Button(
                                onClick = { confirmAuth = GmailAuthTarget(email = null, reconnect = false) },
                                enabled = !busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = ControlShape,
                            ) {
                                Text("Connect Gmail", maxLines = 1)
                            }
                        }
                    }
                }
            }
        } else {
            item(key = "gmail-accounts-title") {
                SettingsSectionTitle("Accounts")
            }
            item(key = "gmail-accounts") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    state.accounts.forEachIndexed { index, account ->
                        SettingsGroupedItem(index = index, count = state.accounts.size) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = account.email,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = TrackColors.TextPrimary,
                                )
                                Text(
                                    text = GmailCopy.accountStatus(account, System.currentTimeMillis(), checking),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (account.needsReconnect || (account.lastError != null && !checking)) {
                                        TrackColors.ErrorRed
                                    } else {
                                        TrackColors.TextSecondary
                                    },
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (account.needsReconnect) {
                                        TrackTonalButton(
                                            onClick = {
                                                confirmAuth = GmailAuthTarget(
                                                    email = account.email,
                                                    reconnect = true,
                                                )
                                            },
                                            enabled = !busy,
                                            modifier = Modifier.semantics {
                                                contentDescription = "Reconnect ${account.email}"
                                            },
                                        ) {
                                            Text("Reconnect", maxLines = 1)
                                        }
                                    }
                                    TrackTextButton(
                                        onClick = { disconnectEmail = account.email },
                                        enabled = !busy,
                                        modifier = Modifier.semantics {
                                            contentDescription = "Remove ${account.email}"
                                        },
                                    ) {
                                        Text("Remove account", color = TrackColors.ErrorRed, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item(key = "gmail-actions") {
                FlowRow(
                    modifier = Modifier.padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TrackOutlinedButton(
                        onClick = { confirmAuth = GmailAuthTarget(email = null, reconnect = false) },
                        enabled = !busy,
                    ) {
                        Text("Add another account", maxLines = 1)
                    }
                    TrackOutlinedButton(
                        onClick = { GmailScheduler.checkNow(context) },
                        enabled = !checking && state.accounts.any { !it.needsReconnect },
                    ) {
                        Text(if (checking) "Checking…" else "Check now", maxLines = 1)
                    }
                }
            }
        }

        if (state.accounts.isEmpty()) {
            item(key = "gmail-senders-toggle") {
                Column(modifier = Modifier.padding(top = 16.dp)) {
                    SettingsSection {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) { sendersExpanded = !sendersExpanded }
                                .semantics { stateDescription = if (sendersExpanded) "Expanded" else "Collapsed" }
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "Senders",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = TrackColors.TextPrimary,
                                )
                                Text(
                                    text = "See which banks track reads, or add one",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TrackColors.TextSecondary,
                                )
                            }
                            Icon(
                                imageVector = if (sendersExpanded) TrackIcons.ChevronDown else TrackIcons.ChevronRight,
                                contentDescription = null,
                                tint = TrackColors.TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }

        if (state.accounts.isNotEmpty() || sendersExpanded) {
            item(key = "gmail-senders-title") {
                if (state.accounts.isNotEmpty()) SettingsSectionTitle("Senders")
            }
            item(key = "gmail-senders-hint") {
                Text(
                    text = "Only emails from these senders are read. Switches are on by default.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                    modifier = Modifier.padding(
                        start = 4.dp,
                        end = 4.dp,
                        top = if (state.accounts.isEmpty()) 12.dp else 0.dp,
                        bottom = 8.dp,
                    ),
                )
            }
            item(key = "gmail-senders-list") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    allSenders.forEachIndexed { index, sender ->
                        SettingsGroupedItem(index = index, count = allSenders.size) {
                            Column {
                                SettingsToggleRow(
                                    title = sender.label,
                                    subtitle = GmailCopy.senderSubtitle(sender),
                                    checked = sender.key !in state.disabledSenderKeys,
                                    onCheckedChange = { enabled -> setSenderEnabled(sender.key, enabled) },
                                )
                                if (sender.isUser) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(end = 8.dp, bottom = 4.dp),
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        TrackTextButton(
                                            onClick = { removeSender(sender.key) },
                                            modifier = Modifier.semantics {
                                                contentDescription = "Remove ${sender.label}"
                                            },
                                        ) {
                                            Text("Remove", color = TrackColors.TextSecondary, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item(key = "gmail-add-sender") {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    SettingsSection {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Add a sender",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = TrackColors.TextPrimary,
                            )
                            Text(
                                text = "Enter one email address, or a bank's email domain.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TrackColors.TextSecondary,
                            )
                            TrackTextField(
                                value = addInput,
                                onValueChange = { value ->
                                    addInput = value
                                    addError = null
                                },
                                label = "Email or domain",
                                placeholder = "alerts@examplebank.com or examplebank.com",
                                singleLine = true,
                                showClearButton = true,
                            )
                            addError?.let { message ->
                                Text(
                                    text = message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TrackColors.ErrorRed,
                                )
                            }
                            TrackOutlinedButton(onClick = addSender) {
                                Text("Add sender")
                            }
                        }
                    }
                }
            }
            item(key = "gmail-suggestions") {
                Column(modifier = Modifier.padding(top = 16.dp)) {
                    SettingsSection {
                        SettingsToggleRow(
                            title = "Suggest senders",
                            subtitle = "Looks at the sender and subject of payment-like emails to suggest new senders. " +
                                "Nothing from a suggested sender is read until you add it.",
                            checked = state.suggestionsEnabled,
                            onCheckedChange = { enabled ->
                                Graph.gmailStore.update { current ->
                                    current.copy(
                                        suggestionsEnabled = enabled,
                                        lastSuggestionCheckMs = if (enabled) 0L else current.lastSuggestionCheckMs,
                                        suggestions = if (enabled) current.suggestions else emptyList(),
                                    )
                                }
                                if (enabled) GmailScheduler.requestBackgroundFetch(context)
                            },
                        )
                    }
                }
            }
            if (state.suggestionsEnabled && state.suggestions.isNotEmpty()) {
                item(key = "gmail-suggestions-title") {
                    SettingsSectionTitle("Suggested senders")
                }
                item(key = "gmail-suggestions-list") {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        state.suggestions.forEachIndexed { index, suggestion ->
                            SettingsGroupedItem(index = index, count = state.suggestions.size) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = suggestion.label,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = TrackColors.TextPrimary,
                                    )
                                    val countLabel = GmailCopy.suggestionCount(suggestion.count)
                                    if (countLabel.isNotEmpty()) {
                                        Text(
                                            text = countLabel,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TrackColors.TextSecondary,
                                        )
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        TrackTonalButton(
                                            onClick = { approveSuggestion(suggestion) },
                                            modifier = Modifier.semantics {
                                                contentDescription = "Add ${suggestion.label}"
                                            },
                                        ) {
                                            Text("Add", maxLines = 1)
                                        }
                                        TrackTextButton(
                                            onClick = { dismissSuggestion(suggestion) },
                                            modifier = Modifier.semantics {
                                                contentDescription = "Not now for ${suggestion.label}"
                                            },
                                        ) {
                                            Text("Not now", maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    confirmAuth?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!busy) confirmAuth = null },
            containerColor = TrackColors.Surface,
            title = {
                Text(
                    text = "Google will show a warning",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
            },
            text = {
                Text(
                    text = "Google hasn't reviewed track yet. To continue, tap \"Go to track (unsafe)\" on Google's " +
                        "screen. If you don't see it, tap Advanced first.\n\ntrack can only read your email, and " +
                        "it's read on this phone. You can remove the account at any time.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.TextSecondary,
                )
            },
            confirmButton = {
                TrackTextButton(
                    onClick = {
                        if (!busy) {
                            confirmAuth = null
                            launchAuth(target)
                        }
                    },
                    enabled = !busy,
                ) {
                    Text(if (target.reconnect) "Reconnect" else "Continue")
                }
            },
            dismissButton = {
                TrackTextButton(onClick = { confirmAuth = null }, enabled = !busy) {
                    Text("Cancel")
                }
            },
        )
    }

    disconnectEmail?.let { email ->
        AlertDialog(
            onDismissRequest = { disconnectEmail = null },
            containerColor = TrackColors.Surface,
            title = {
                Text(
                    text = "Remove this account?",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
            },
            text = {
                Text(
                    text = "track will stop reading email from $email and remove its Gmail sign-in on this phone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.TextSecondary,
                )
            },
            confirmButton = {
                TrackTextButton(onClick = { disconnect(email) }) {
                    Text("Remove account", color = TrackColors.ErrorRed)
                }
            },
            dismissButton = {
                TrackTextButton(onClick = { disconnectEmail = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}
