package app.track.app.ota

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.track.app.BuildConfig
import app.track.app.Graph
import app.track.app.ui.AppMessageDuration
import app.track.app.ui.AppMessages
import app.track.app.ui.ControlShape
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackOutlinedButton
import app.track.app.ui.TrackTonalButton
import app.track.app.ui.formatDisplayTimestamp
import kotlinx.coroutines.launch
import java.io.File

/**
 * The single Settings entry for OTA updates: current version, last check, release notes and
 * a download/install action. Rules updates apply silently on the next check.
 */
@Composable
fun UpdatesSettingsCard(shape: Shape) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manifest by Graph.ota.manifest.collectAsState()
    val lastCheckedMs by Graph.ota.lastCheckedMs.collectAsState()
    val lastError by Graph.ota.lastError.collectAsState()
    val checking by Graph.ota.checking.collectAsState()
    val installState by Graph.ota.installState.collectAsState()
    var progress by remember { mutableStateOf<Float?>(null) }
    var downloadError by remember { mutableStateOf<String?>(null) }
    var checkedUpToDate by remember { mutableStateOf(false) }

    val installedVersionCode = BuildConfig.VERSION_CODE
    val installedVersionName = BuildConfig.VERSION_NAME
    val update = manifest?.takeIf { it.hasAppUpdate(installedVersionCode) }
    val downloaded = (installState as? OtaInstallState.Downloaded)
        ?.takeIf { it.versionName == update?.versionName }

    LaunchedEffect(update?.versionCode) {
        if (update != null) {
            Graph.ota.markNotified(update.versionCode)
            OtaNotifications.clear(context)
        }
    }

    val status = when {
        checking -> "Checking for updates…"
        lastCheckedMs == 0L -> "Not checked yet"
        else -> "Checked ${
            formatDisplayTimestamp(lastCheckedMs, 0L).replaceFirstChar { it.lowercaseChar() }
        }"
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
        shape = shape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Version $installedVersionName",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                    )
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                TrackOutlinedButton(
                    onClick = {
                        if (checking) return@TrackOutlinedButton
                        checkedUpToDate = false
                        scope.launch {
                            val checked = OtaWorker.performUpdateCheck(context, notify = false)
                            checkedUpToDate = checked != null && !checked.hasAppUpdate(installedVersionCode)
                        }
                    },
                    enabled = !checking,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(if (checking) "Checking…" else "Check now")
                }
            }

            if (update != null) {
                Text(
                    text = "Version ${update.versionName} is available",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                if (update.releaseNotes.isNotBlank()) {
                    Text(
                        text = update.releaseNotes,
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                    )
                }
                when {
                    update.requiresManualInstall(installedVersionCode) -> Text(
                        text = "Install this update by hand: this version is too old for an automatic update.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.WarningAmber,
                    )

                    downloaded != null -> {
                        Text(
                            text = "Downloaded",
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.TextSecondary,
                        )
                        Button(shape = ControlShape, onClick = {
                            when (OtaInstall.install(context, File(downloaded.apkPath))) {
                                // The app is leaving for system settings here, so the message
                                // must stay visible on top of that screen as a system Toast.
                                OtaInstall.Launch.NEEDS_PERMISSION -> Toast.makeText(
                                    context,
                                    "Allow installs from track, then tap Install again.",
                                    Toast.LENGTH_LONG,
                                ).show()

                                OtaInstall.Launch.FAILED -> AppMessages.show(
                                    "Could not open the installer.",
                                    AppMessageDuration.LONG,
                                )

                                OtaInstall.Launch.STARTED -> Unit
                            }
                        }) {
                            Text("Install ${update.versionName}")
                        }
                    }

                    progress != null -> {
                        LinearProgressIndicator(
                            progress = { progress ?: 0f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = "Downloading update…",
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.TextSecondary,
                        )
                    }

                    else -> TrackTonalButton(onClick = {
                        if (progress != null) return@TrackTonalButton
                        downloadError = null
                        progress = 0f
                        scope.launch {
                            val result = OtaInstall.download(context, update) { read, total ->
                                progress = if (total > 0L) {
                                    (read.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                            }
                            progress = null
                            result
                                .onSuccess { file ->
                                    Graph.ota.setInstallState(
                                        OtaInstallState.Downloaded(file.absolutePath, update.versionName),
                                    )
                                }
                                .onFailure {
                                    downloadError = it.message?.takeIf { msg -> msg.startsWith("Couldn't") }
                                        ?: "Couldn't download the update. Try again."
                                }
                        }
                    }) {
                        Text("Download update")
                    }
                }
                downloadError?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.ErrorRed,
                    )
                }
            }

            if (!checking && checkedUpToDate && update == null && lastError == null) {
                Text(
                    text = "You're on the latest version.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.IncomeGreen,
                )
            }

            if (!checking) {
                lastError?.let { message ->
                    // A missing key or placeholder host means updates are not configured yet for
                    // this build, not that a check failed: keep that line quiet.
                    val unconfigured = message == "This build has no update signing key" ||
                        message == "Update server is not set up yet"
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (unconfigured) TrackColors.TextSecondary else TrackColors.WarningAmber,
                    )
                }
            }

            Text(
                text = "Gets new versions of track and new bank message formats. Nothing is sent.",
                style = MaterialTheme.typography.labelSmall,
                color = TrackColors.TextSecondary,
            )
        }
    }
}
