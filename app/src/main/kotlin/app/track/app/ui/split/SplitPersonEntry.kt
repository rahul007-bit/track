package app.track.app.ui.split

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackIcons
import app.track.app.ui.TrackTextButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Small contacts button; hidden when no app on the phone can open the contact picker. */
@Composable
internal fun ContactsPickerButton(
    onPicked: (name: String?, phoneRaw: String?) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val intent = remember {
        Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
    }
    val canPick = remember(context) {
        runCatching { intent.resolveActivity(context.packageManager) != null }.getOrDefault(false)
    }
    if (!canPick) return
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val uri = result.data?.data
        scope.launch {
            val picked = uri?.let { withContext(Dispatchers.IO) { readContact(context, it) } }
            if (picked != null) {
                onPicked(picked.first, picked.second)
            } else {
                onError(SPLIT_CONTACT_UNREADABLE_MESSAGE)
            }
        }
    }
    Box(
        modifier = modifier.size(48.dp),
        contentAlignment = Alignment.Center,
    ) {
        TrackTextButton(
            onClick = { runCatching { launcher.launch(intent) } },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = "Pick from contacts" },
        ) {
            Icon(
                imageVector = SplitIcons.Contacts,
                contentDescription = null,
                tint = TrackColors.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private fun readContact(context: Context, uri: Uri): Pair<String?, String?>? {
    val projection = arrayOf(
        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
        ContactsContract.CommonDataKinds.Phone.NUMBER,
    )
    val cursor = runCatching {
        context.contentResolver.query(uri, projection, null, null, null)
    }.getOrNull() ?: return null
    return cursor.use {
        if (!it.moveToFirst()) return null
        val nameIndex = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
        val numberIndex = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
        val name = if (nameIndex >= 0) it.getString(nameIndex)?.trim()?.takeIf { s -> s.isNotEmpty() } else null
        val number = if (numberIndex >= 0) it.getString(numberIndex)?.trim()?.takeIf { s -> s.isNotEmpty() } else null
        if (name == null && number == null) null else name to number
    }
}

/** Name line, quieter optional +91 line under it, Add and a contacts button at the end of the name. */
@Composable
internal fun SplitPersonEntry(
    name: String,
    onName: (String) -> Unit,
    phone: String,
    onPhone: (String) -> Unit,
    phoneError: String?,
    onPhoneError: (String?) -> Unit,
    error: String?,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
    nameTextStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    nameLabel: String = "Add a name",
    showPlusIcon: Boolean = true,
    ownPhoneE164: String? = null,
    existingPhones: Collection<String> = emptyList(),
    trailing: (@Composable () -> Unit)? = null,
) {
    val nameFocus = remember { FocusRequester() }
    var returnToName by remember { mutableStateOf(false) }
    LaunchedEffect(returnToName, name, phone) {
        if (!returnToName) return@LaunchedEffect
        returnToName = false
        if (name.isEmpty() && phone.isEmpty()) nameFocus.requestFocus()
    }
    fun add() {
        onAdd()
        returnToName = true
    }
    Column(modifier = modifier.padding(horizontal = SplitPageInset, vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showPlusIcon) {
                Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = TrackIcons.Plus,
                        contentDescription = null,
                        tint = TrackColors.TextSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            LineField(
                value = name,
                onValueChange = onName,
                label = nameLabel,
                textStyle = nameTextStyle,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (name.isNotBlank()) add() },
                ),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(nameFocus),
            )
            trailing?.invoke()
            ContactsPickerButton(
                onError = onPhoneError,
                onPicked = { pickedName, pickedNumber ->
                    if (!pickedName.isNullOrBlank()) onName(pickedName.take(60))
                    if (pickedNumber != null) {
                        val parsed = parseSplitContactPhone(pickedNumber)
                        if (parsed.error != null) {
                            onPhoneError(parsed.error)
                        } else {
                            val national = parsed.national.orEmpty()
                            val error = splitPersonPhoneErrorNational(national, existingPhones, ownPhoneE164)
                            if (error != null) {
                                onPhoneError(error)
                            } else {
                                onPhone(national)
                                onPhoneError(null)
                            }
                        }
                    }
                },
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = if (showPlusIcon) 48.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "+91",
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
            )
            LineField(
                value = phone,
                onValueChange = { raw ->
                    val (updated, errorText) = splitPhoneFieldUpdate(raw)
                    onPhone(updated)
                    onPhoneError(errorText)
                },
                label = "Phone number (optional)",
                spokenLabel = "Phone number (optional), +91",
                textStyle = MaterialTheme.typography.bodyMedium,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Phone,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (name.isNotBlank() || phone.isNotBlank()) add() },
                ),
                modifier = Modifier.weight(1f),
            )
            if (name.isNotBlank() || phone.isNotBlank()) {
                TrackTextButton(onClick = { add() }) {
                    Text("Add", color = TrackColors.Accent)
                }
            }
        }
        phoneError?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.ErrorRed,
                modifier = Modifier
                    .padding(start = if (showPlusIcon) 48.dp else 0.dp, top = 2.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        error?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.ErrorRed,
                modifier = Modifier
                    .padding(
                        start = if (showPlusIcon) 48.dp else 0.dp,
                        top = 2.dp,
                        bottom = 4.dp,
                    )
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

