package app.track.app.ui.split

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.SplitAccount
import app.track.app.SplitSync
import app.track.app.SplitSyncError
import app.track.app.SplitSyncResult
import app.track.app.ui.SettingsFactRow
import app.track.app.ui.SettingsGroupedItem
import app.track.app.ui.SettingsRow
import app.track.app.ui.SettingsSection
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackIcons
import app.track.app.ui.TrackTextButton
import kotlinx.coroutines.launch

private enum class SplitAccountDialog { CHANGE_PIN, SIGN_OUT }

/** Settings topic for the signed-in split account: who you are, PIN, and signing out. */
@Composable
internal fun SplitAccountSettings(
    account: SplitAccount,
    onSignedOut: () -> Unit,
    sync: SplitSync = Graph.splitSync,
) {
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<SplitAccountDialog?>(null) }
    var changingPin by remember { mutableStateOf(false) }
    var pinError by remember { mutableStateOf<String?>(null) }
    var signingOut by remember { mutableStateOf(false) }
    var savedMessage by remember { mutableStateOf<String?>(null) }

    Column {
        SettingsSection {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SettingsFactRow("Name", account.name)
                SettingsFactRow("Phone number", account.phone)
            }
        }
        Column(
            modifier = Modifier.padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            SettingsGroupedItem(index = 0, count = 2) {
                SettingsRow(
                    title = "Change PIN",
                    onClick = {
                        savedMessage = null
                        pinError = null
                        dialog = SplitAccountDialog.CHANGE_PIN
                    },
                    trailing = { SettingsChevron() },
                )
            }
            SettingsGroupedItem(index = 1, count = 2) {
                SettingsRow(
                    title = "Sign out",
                    onClick = {
                        savedMessage = null
                        dialog = SplitAccountDialog.SIGN_OUT
                    },
                    trailing = { SettingsChevron() },
                )
            }
        }
        savedMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.IncomeGreen,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }

    when (dialog) {
        SplitAccountDialog.CHANGE_PIN -> ChangePinDialog(
            busy = changingPin,
            serverError = pinError,
            onEdit = { pinError = null },
            onDismiss = {
                if (!changingPin) {
                    dialog = null
                    pinError = null
                }
            },
            onSubmit = { currentPin, newPin ->
                if (!changingPin) {
                    changingPin = true
                    pinError = null
                    scope.launch {
                        when (val result = sync.updateAccount(pin = newPin, currentPin = currentPin)) {
                            is SplitSyncResult.Ok -> {
                                changingPin = false
                                dialog = null
                                savedMessage = "PIN changed"
                            }

                            is SplitSyncResult.Failed -> {
                                changingPin = false
                                pinError = if (result.error == SplitSyncError.WrongLogin) {
                                    "Current PIN is wrong. Try again."
                                } else {
                                    splitAccountErrorText(result.error)
                                }
                            }
                        }
                    }
                }
            },
        )

        SplitAccountDialog.SIGN_OUT -> AlertDialog(
            onDismissRequest = { if (!signingOut) dialog = null },
            containerColor = TrackColors.Surface,
            title = {
                Text(
                    text = "Sign out?",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
            },
            text = {
                Text(
                    text = "Your groups stay on this phone. Shared groups stop syncing until you sign in again.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.TextSecondary,
                )
            },
            confirmButton = {
                TrackTextButton(
                    onClick = {
                        if (!signingOut) {
                            signingOut = true
                            scope.launch {
                                sync.logout()
                                signingOut = false
                                dialog = null
                                onSignedOut()
                            }
                        }
                    },
                    enabled = !signingOut,
                ) {
                    Text(
                        text = if (signingOut) "Signing out…" else "Sign out",
                        color = if (signingOut) TrackColors.TextSecondary else TrackColors.ErrorRed,
                    )
                }
            },
            dismissButton = {
                TrackTextButton(onClick = { dialog = null }, enabled = !signingOut) { Text("Cancel") }
            },
        )

        null -> Unit
    }
}

@Composable
private fun SettingsChevron() {
    Icon(
        imageVector = TrackIcons.ChevronRight,
        contentDescription = null,
        tint = TrackColors.TextSecondary,
        modifier = Modifier.size(16.dp),
    )
}

@Composable
private fun ChangePinDialog(
    busy: Boolean,
    serverError: String?,
    onEdit: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (currentPin: String, newPin: String) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    var currentPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    fun submit() {
        if (busy) return
        localError = when {
            currentPin.length != 6 -> "Enter your current PIN."
            newPin.length != 6 -> "New PIN must be 6 digits."
            newPin == currentPin -> "Pick a different PIN."
            else -> null
        }
        if (localError == null) {
            focusManager.clearFocus()
            onSubmit(currentPin, newPin)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = TrackColors.Surface,
        title = {
            Text(
                text = "Change PIN",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LineField(
                    value = currentPin,
                    onValueChange = {
                        currentPin = splitPinDigits(it)
                        localError = null
                        onEdit()
                    },
                    label = "Current PIN",
                    spokenLabel = "Current 6-digit PIN",
                    textStyle = MaterialTheme.typography.titleMedium,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Next,
                    ),
                )
                LineField(
                    value = newPin,
                    onValueChange = {
                        newPin = splitPinDigits(it)
                        localError = null
                        onEdit()
                    },
                    label = "New PIN",
                    spokenLabel = "New 6-digit PIN",
                    textStyle = MaterialTheme.typography.titleMedium,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                )
                (localError ?: serverError)?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TrackColors.ErrorRed,
                    )
                }
            }
        },
        confirmButton = {
            TrackTextButton(onClick = { submit() }, enabled = !busy) {
                Text(
                    text = if (busy) "Saving…" else "Change PIN",
                    color = if (busy) TrackColors.TextSecondary else TrackColors.Accent,
                )
            }
        },
        dismissButton = {
            TrackTextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") }
        },
    )
}
