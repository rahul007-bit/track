package app.track.app.ui.split

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.SplitSync
import app.track.app.SplitSyncError
import app.track.app.SplitSyncResult
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackTextButton
import kotlinx.coroutines.launch

private enum class SplitAccountMode { CREATE, LOGIN }

/**
 * One account for shared split groups, asked for only when sharing or joining needs it.
 * [onDone] continues whatever opened this page.
 */
@Composable
internal fun SplitAccountScreen(
    onBack: () -> Unit,
    onDone: () -> Unit,
    startInLogin: Boolean = false,
    sync: SplitSync = Graph.splitSync,
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var mode by rememberSaveable {
        mutableStateOf(if (startInLogin) SplitAccountMode.LOGIN else SplitAccountMode.CREATE)
    }
    var name by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var pin by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var offerSignIn by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val creating = mode == SplitAccountMode.CREATE
    val canSubmit = phone.length == 10 && pin.length == 6 && (!creating || name.isNotBlank())

    fun switchMode(next: SplitAccountMode) {
        mode = next
        error = null
        offerSignIn = false
    }

    fun submit() {
        if (busy || !canSubmit) return
        val e164 = normalizeSplitPhone(phone)
        if (e164 == null) {
            error = "Enter a 10-digit phone number."
            return
        }
        focusManager.clearFocus()
        busy = true
        error = null
        offerSignIn = false
        scope.launch {
            val result = if (creating) {
                sync.createAccount(e164, pin, name.trim())
            } else {
                sync.login(e164, pin)
            }
            busy = false
            when (result) {
                is SplitSyncResult.Ok -> onDone()
                is SplitSyncResult.Failed -> {
                    error = splitAccountErrorText(result.error)
                    offerSignIn = creating && result.error == SplitSyncError.PhoneTaken
                }
            }
        }
    }

    SplitFormScaffold(
        title = if (creating) "Share your groups" else "Sign in",
        onBack = onBack,
        bottom = {
            if (error != null || offerSignIn) {
                Column(modifier = Modifier.padding(bottom = 8.dp)) {
                    error?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TrackColors.ErrorRed,
                        )
                    }
                    if (offerSignIn) {
                        TrackTextButton(
                            onClick = { switchMode(SplitAccountMode.LOGIN) },
                            contentPadding = PaddingValues(start = 0.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                        ) {
                            Text("Sign in instead", color = TrackColors.Accent)
                        }
                    }
                }
            }
            SplitPrimaryButton(
                text = when {
                    busy && creating -> "Creating…"
                    busy -> "Signing in…"
                    creating -> "Create account"
                    else -> "Sign in"
                },
                enabled = !busy && canSubmit,
                onClick = { submit() },
            )
        },
    ) {
        Column(
            modifier = Modifier.padding(horizontal = SplitPageInset),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(
                text = if (creating) {
                    "People you invite see the same expenses and balances."
                } else {
                    "Use the phone number and PIN you signed up with."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextSecondary,
            )
            if (creating) {
                LineField(
                    value = name,
                    onValueChange = {
                        name = it.take(60)
                        error = null
                        offerSignIn = false
                    },
                    label = "Name",
                    spokenLabel = "Name",
                    textStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                    ),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "+91",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Normal,
                    color = TrackColors.TextSecondary,
                )
                LineField(
                    value = phone,
                    onValueChange = {
                        phone = splitPhoneInput(it)
                        error = null
                        offerSignIn = false
                    },
                    label = "Phone number",
                    spokenLabel = "Phone number",
                    textStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Phone,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.weight(1f),
                )
            }
            LineField(
                value = pin,
                onValueChange = {
                    pin = splitPinDigits(it)
                    error = null
                    offerSignIn = false
                },
                label = "PIN (6 digits)",
                spokenLabel = "PIN (6 digits)",
                textStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (canSubmit && !busy) submit() else focusManager.clearFocus() },
                ),
            )
            Text(
                text = "Only shared groups go to track's server. " +
                    "SMS and bank details never leave this phone.",
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
            )
            TrackTextButton(
                onClick = { switchMode(if (creating) SplitAccountMode.LOGIN else SplitAccountMode.CREATE) },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text(
                    text = if (creating) "Signed up before? Sign in" else "New here? Create account",
                    color = TrackColors.Accent,
                )
            }
        }
    }
}
