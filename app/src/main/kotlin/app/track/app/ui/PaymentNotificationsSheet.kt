package app.track.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.PaymentNotificationApps
import app.track.app.TrackNotificationListener
import app.track.core.parser.PaymentNotificationApp
import app.track.core.parser.PaymentNotifications

/**
 * Picker for the apps track may read payment notifications from. In [confirmMode]
 * (onboarding) suggested installed apps start ticked in a draft and are only
 * saved when the user confirms; in Settings each toggle applies immediately.
 */
@Composable
internal fun PaymentNotificationsSheet(
    enabled: Boolean,
    selectedPackages: Set<String>,
    hasListenerAccess: Boolean,
    confirmMode: Boolean = false,
    onSetEnabled: (Boolean) -> Unit = {},
    onSetPackageSelected: (String, Boolean) -> Unit = { _, _ -> },
    onConfirmSelection: ((Set<String>) -> Unit)? = null,
    onOpenNotificationAccess: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val installed = remember {
        PaymentNotificationApps.loadInstalled(context)
    }
    val groups = remember(installed) {
        PaymentNotifications.splitInstalledApps(installed, excludePackage = context.packageName)
    }
    val suggestedDefaults = remember(groups) {
        groups.suggested.map { it.packageName }.toSet()
    }
    var draft by remember(confirmMode) {
        mutableStateOf(if (confirmMode) suggestedDefaults else selectedPackages)
    }
    val activeSelection = if (confirmMode) draft else selectedPackages
    val listenerConnected by TrackNotificationListener.connected.collectAsState()
    val activity by Graph.paymentNotifications.activity.collectAsState()
    val showStatus = hasListenerAccess && enabled && !confirmMode
    val statusLine = if (showStatus) {
        PaymentNotifications.statusText(
            connected = listenerConnected,
            lastSeenMs = activity.lastSeenMs,
            lastTransactionMs = activity.lastTransactionMs,
            nowMs = System.currentTimeMillis(),
        )
    } else {
        null
    }
    var showOtherApps by remember { mutableStateOf(false) }
    var otherQuery by remember { mutableStateOf("") }
    val filteredOthers = remember(groups.other, otherQuery) {
        val query = otherQuery.trim()
        if (query.isEmpty()) groups.other
        else groups.other.filter {
            it.label.contains(query, ignoreCase = true) ||
                it.packageName.contains(query, ignoreCase = true)
        }
    }
    val onToggle: (String, Boolean) -> Unit = { packageName, checked ->
        if (confirmMode) {
            draft = if (checked) draft + packageName else draft - packageName
        } else {
            onSetPackageSelected(packageName, checked)
        }
    }

    TrackBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetDragRegion(LocalSheetDragState.current),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Payment notifications",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                Text(
                    text = "track reads payment messages from the apps you pick. " +
                        "Everything else is ignored and nothing leaves your phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
            }

            if (statusLine != null) {
                Text(
                    text = statusLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
                if (!listenerConnected) {
                    SettingsGroupedItem(index = 0, count = 1, containerColor = TrackColors.SurfaceVariant) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Button(
                                onClick = onOpenNotificationAccess,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = ControlShape,
                            ) {
                                Text("Open notification access")
                            }
                        }
                    }
                }
            }

            if (!hasListenerAccess) {
                SettingsGroupedItem(index = 0, count = 1, containerColor = TrackColors.SurfaceVariant) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Notification access",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium,
                                color = TrackColors.TextPrimary,
                            )
                            Text(
                                text = "Android needs your permission before track can read notifications.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TrackColors.TextSecondary,
                            )
                        }
                        Button(
                            onClick = onOpenNotificationAccess,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            shape = ControlShape,
                        ) {
                            Text("Allow notification access")
                        }
                    }
                }
            }

            if (!confirmMode) {
                SettingsGroupedItem(index = 0, count = 1, containerColor = TrackColors.SurfaceVariant) {
                    SettingsToggleRow(
                        title = "Read payment notifications",
                        subtitle = if (enabled) "On" else "Off",
                        checked = enabled,
                        onCheckedChange = onSetEnabled,
                    )
                }
            }

            if ((enabled || confirmMode) && activeSelection.isEmpty()) {
                Text(
                    text = "Pick at least one app below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
            }

            if (groups.suggested.isNotEmpty()) {
                Text(
                    text = "Suggested apps",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextSecondary,
                    modifier = Modifier.padding(top = 4.dp),
                )
                PaymentAppRows(
                    apps = groups.suggested,
                    selectedPackages = activeSelection,
                    onToggle = onToggle,
                )
            }

            if (groups.other.isNotEmpty()) {
                SettingsGroupedItem(index = 0, count = 1, containerColor = TrackColors.SurfaceVariant) {
                    SettingsRow(
                        title = "Other apps",
                        subtitle = if (groups.other.size == 1) "1 app" else "${groups.other.size} apps",
                        onClick = { showOtherApps = !showOtherApps },
                        trailing = {
                            Icon(
                                imageVector = if (showOtherApps) TrackIcons.ChevronDown else TrackIcons.ChevronRight,
                                contentDescription = null,
                                tint = TrackColors.TextSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                    )
                }
                if (showOtherApps) {
                    TrackTextField(
                        value = otherQuery,
                        onValueChange = { otherQuery = it },
                        placeholder = "Search apps",
                        leadingIcon = TrackIcons.Search,
                        showClearButton = true,
                    )
                    if (filteredOthers.isEmpty()) {
                        Text(
                            text = "No matching apps",
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.TextSecondary,
                        )
                    } else {
                        PaymentAppRows(
                            apps = filteredOthers,
                            selectedPackages = activeSelection,
                            onToggle = onToggle,
                        )
                    }
                }
            }

            if (confirmMode) {
                Button(
                    onClick = {
                        if (draft.isNotEmpty()) onConfirmSelection?.invoke(draft)
                    },
                    enabled = draft.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = ControlShape,
                ) {
                    Text("Turn on", fontWeight = FontWeight.Medium)
                }
                TrackTextButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Not now", color = TrackColors.TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun PaymentAppRows(
    apps: List<PaymentNotificationApp>,
    selectedPackages: Set<String>,
    onToggle: (String, Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        apps.forEachIndexed { index, app ->
            SettingsGroupedItem(
                index = index,
                count = apps.size,
                containerColor = TrackColors.SurfaceVariant,
            ) {
                SettingsToggleRow(
                    title = app.label,
                    checked = app.packageName in selectedPackages,
                    onCheckedChange = { checked -> onToggle(app.packageName, checked) },
                )
            }
        }
    }
}
