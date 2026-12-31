package app.track.app.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.track.app.AccountRoles
import app.track.app.BackupWorkState
import app.track.app.BuildConfig
import app.track.app.Graph
import app.track.app.IncomeSourceEntity
import app.track.app.incomeSourcesSummary
import app.track.app.LauncherIcon
import app.track.app.ota.UpdatesSettingsCard
import app.track.app.PaymentNotificationApps
import app.track.app.ScanState
import app.track.app.ScanWindow
import app.track.app.SplitAccount
import app.track.app.ui.split.SplitAccountSettings
import app.track.app.ui.split.SplitIcons
import app.track.core.parser.GmailCopy
import app.track.core.parser.PaymentNotificationApp
import app.track.core.parser.PaymentNotifications
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the Settings list shows; each one opens a page with only its own settings. */
internal enum class SettingsTopic(val title: String) {
    SMS("SMS"),
    NOTIFICATIONS("Notifications"),
    CONNECTIONS("Connections"),
    ACCOUNTS("Accounts"),
    SPLIT_ACCOUNT("Shared groups"),
    APPEARANCE("Appearance"),
    PRIVACY("Privacy & lock"),
    BACKUP("Backup & restore"),
    UPDATES("Updates"),
}

/** A short list of topics; a null [topic] is that list. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsScreen(
    topic: SettingsTopic?,
    onOpenTopic: (SettingsTopic?) -> Unit,
    gmailOpen: Boolean,
    onGmailOpenChange: (Boolean) -> Unit,
    updateVersion: String?,
    hasPermissions: Boolean,
    scanState: ScanState,
    transactionCount: Int,
    needsReviewCount: Int,
    themePalette: AppThemePalette,
    onSelectTheme: (AppThemePalette) -> Unit,
    accent: AppAccent,
    onSelectAccent: (AppAccent) -> Unit,
    launcherIcon: LauncherIcon,
    onSelectLauncherIcon: (LauncherIcon) -> Unit,
    biometricLock: Boolean,
    biometricAvailable: Boolean,
    onSetBiometricLock: (Boolean) -> Unit,
    onExportBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    backupState: BackupWorkState = BackupWorkState.Idle,
    onDismissBackupStatus: () -> Unit = {},
    onBack: () -> Unit,
    onOpenNeedsReview: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onStartScan: (ScanWindow) -> Unit,
    onDismissScanStatus: () -> Unit,
    onOpenReminders: (() -> Unit)? = null,
    bankAccounts: List<BankAccountSetting> = emptyList(),
    showBusinessAccounts: Boolean = false,
    onSetAccountRole: (String, String?, String) -> Unit = { _, _, _ -> },
    splitAccount: SplitAccount? = null,
    onSplitSignedOut: () -> Unit = {},
    paymentNotificationsEnabled: Boolean = false,
    paymentNotificationPackages: Set<String> = emptySet(),
    showPaymentNotificationsDot: Boolean = false,
    hasNotificationListenerAccess: Boolean = false,
    onSetPaymentNotificationsEnabled: (Boolean) -> Unit = {},
    onSetPaymentNotificationPackage: (String, Boolean) -> Unit = { _, _ -> },
    onMarkPaymentNotificationsSettingSeen: () -> Unit = {},
    onOpenNotificationListenerSettings: () -> Unit = {},
    showRegularIncome: Boolean = false,
    incomeSources: List<IncomeSourceEntity> = emptyList(),
    onApplyIncomeSourceLabel: (String, String, String?) -> Unit = { _, _, _ -> },
    onRemoveIncomeSource: (String) -> Unit = {},
) {
    var showScanWindowSheet by remember { mutableStateOf(false) }
    var showIncomeSourcesSheet by remember { mutableStateOf(false) }
    var showPaymentNotificationsSheet by remember { mutableStateOf(false) }
    val gmailState by Graph.gmailStore.state.collectAsState()
    LaunchedEffect(topic) {
        if (topic != SettingsTopic.CONNECTIONS) onGmailOpenChange(false)
    }
    val isScanning = scanState is ScanState.Running
    val scanEnabled = hasPermissions && !isScanning
    val context = LocalContext.current
    val showScanBanner = shouldShowBanner(scanState)
    val installedPaymentApps by produceState(initialValue = emptyList<PaymentNotificationApp>()) {
        value = withContext(Dispatchers.IO) { PaymentNotificationApps.loadInstalled(context) }
    }
    val paymentNotificationLabels = remember(paymentNotificationPackages, installedPaymentApps) {
        PaymentNotifications.selectedLabels(paymentNotificationPackages, installedPaymentApps)
    }
    val paymentNotificationSummary = PaymentNotifications.settingsSummary(
        enabled = paymentNotificationsEnabled,
        selectedLabels = paymentNotificationLabels,
    )

    fun subtitleOf(item: SettingsTopic): String = when (item) {
        SettingsTopic.SMS -> when {
            !hasPermissions -> "Needs SMS access"
            isScanning -> "Scanning…"
            needsReviewCount > 0 -> "$needsReviewCount to review"
            else -> "Scan your inbox"
        }

        SettingsTopic.NOTIFICATIONS -> "Summaries, reminders and payment apps"
        SettingsTopic.CONNECTIONS -> GmailCopy.connectionsSummary(gmailState)
        SettingsTopic.ACCOUNTS -> when {
            !showRegularIncome -> "Business accounts"
            !showBusinessAccounts -> "Regular income"
            else -> "Business accounts and regular income"
        }

        SettingsTopic.SPLIT_ACCOUNT -> splitAccount?.name.orEmpty()
        SettingsTopic.APPEARANCE -> "${themePalette.label} · ${accent.label}"
        SettingsTopic.PRIVACY -> if (biometricLock && biometricAvailable) "App lock is on" else "App lock is off"
        SettingsTopic.BACKUP -> when (backupState) {
            is BackupWorkState.Running -> backupState.stage
            is BackupWorkState.Finished -> backupState.message
            BackupWorkState.Idle -> "Save or restore your data"
        }

        SettingsTopic.UPDATES -> updateVersion?.let { "Version $it is available" } ?: "Version ${BuildConfig.VERSION_NAME}"
    }

    fun LazyListScope.scanBanner() {
        if (showScanBanner) {
            item(key = "settings-scan-status") {
                ScanStatusBanner(state = scanState, onDismiss = onDismissScanStatus)
            }
        }
    }

    fun LazyListScope.topicItems(shown: SettingsTopic?) {
        when (shown) {
            null -> {
                scanBanner()
                val topics = SettingsTopic.entries.filter {
                    when (it) {
                        SettingsTopic.ACCOUNTS -> showBusinessAccounts || showRegularIncome
                        SettingsTopic.SPLIT_ACCOUNT -> splitAccount != null
                        else -> true
                    }
                }
                settingsRowGroup(keyPrefix = "topics", count = topics.size) { index ->
                    val item = topics[index]
                    SettingsRow(
                        title = item.title,
                        subtitle = subtitleOf(item),
                        icon = settingsTopicIcon(item),
                        showDot = when (item) {
                            SettingsTopic.NOTIFICATIONS -> showPaymentNotificationsDot
                            SettingsTopic.UPDATES -> updateVersion != null
                            else -> false
                        },
                        onClick = { onOpenTopic(item) },
                        trailing = {
                            Icon(
                                imageVector = TrackIcons.ChevronRight,
                                contentDescription = null,
                                tint = TrackColors.TextSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                }
            }

            SettingsTopic.SMS -> {
                scanBanner()
                settingsRowGroup(keyPrefix = "sms", count = 2) { index ->
                    when (index) {
                        0 -> SettingsRow(
                            title = "Scan SMS inbox",
                            subtitle = if (hasPermissions) {
                                "Choose a date range"
                            } else {
                                "Needs SMS access"
                            },
                            enabled = scanEnabled,
                            onClick = { if (scanEnabled) showScanWindowSheet = true },
                            trailing = {
                                TrackTonalButton(
                                    onClick = { showScanWindowSheet = true },
                                    enabled = scanEnabled,
                                ) {
                                    Text(if (isScanning) "Scanning…" else "Scan")
                                }
                            },
                        )

                        else -> SettingsRow(
                            title = "Needs review",
                            subtitle = if (needsReviewCount > 0) {
                                "${countWords(needsReviewCount, "message")} waiting to be checked"
                            } else {
                                "Nothing waiting"
                            },
                            onClick = onOpenNeedsReview,
                            trailing = {
                                TrackTonalButton(onClick = onOpenNeedsReview) {
                                    Text(if (needsReviewCount > 0) "Review ($needsReviewCount)" else "Open")
                                }
                            },
                        )
                    }
                }
                item(key = "sms-gap") { Spacer(Modifier.height(14.dp)) }
                settingsRowGroup(keyPrefix = "sms-access", count = 2) { index ->
                    if (index == 0) {
                        SettingsBlock(
                            title = "SMS permissions",
                            subtitle = if (hasPermissions) "Granted" else "Not granted",
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (!hasPermissions) {
                                    Button(shape = ControlShape, onClick = onRequestPermissions) {
                                        Text("Allow SMS access")
                                    }
                                }
                                TrackOutlinedButton(onClick = onOpenAppSettings) {
                                    Text("Open app settings")
                                }
                            }
                        }
                    } else {
                        SettingsBlock(
                            title = "Send a masked SMS example",
                            subtitle = "Email a masked example, or send one from Review",
                        ) {
                            TrackOutlinedButton(
                                onClick = {
                                    val intent = Intent(Intent.ACTION_SENDTO).apply {
                                        data = Uri.parse("mailto:$SUPPORT_EMAIL")
                                        putExtra(Intent.EXTRA_SUBJECT, "track: masked SMS example")
                                    }
                                    runCatching { context.startActivity(intent) }
                                },
                            ) {
                                Text(SUPPORT_EMAIL)
                            }
                        }
                    }
                }
            }

            SettingsTopic.CONNECTIONS -> {
                settingsRowGroup(keyPrefix = "connections", count = 1) {
                    SettingsRow(
                        title = "Gmail",
                        subtitle = GmailCopy.connectionsSummary(gmailState),
                        onClick = { onGmailOpenChange(true) },
                        trailing = {
                            Icon(
                                imageVector = TrackIcons.ChevronRight,
                                contentDescription = null,
                                tint = TrackColors.TextSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                }
            }

            SettingsTopic.NOTIFICATIONS -> {
                val notificationRowCount = if (onOpenReminders != null) 2 else 1
                settingsRowGroup(keyPrefix = "notifications", count = notificationRowCount) { index ->
                    val openReminders = onOpenReminders
                    if (openReminders != null && index == 0) {
                        SettingsRow(
                            title = "Summaries & reminders",
                            onClick = openReminders,
                            trailing = {
                                TrackTonalButton(onClick = openReminders) {
                                    Text("Open")
                                }
                            },
                        )
                    } else {
                        val openPaymentNotifications = {
                            onMarkPaymentNotificationsSettingSeen()
                            showPaymentNotificationsSheet = true
                        }
                        SettingsRow(
                            title = "Payment notifications",
                            subtitle = paymentNotificationSummary,
                            showDot = showPaymentNotificationsDot,
                            onClick = openPaymentNotifications,
                            trailing = {
                                TrackTonalButton(onClick = openPaymentNotifications) {
                                    Text("Manage")
                                }
                            },
                        )
                    }
                }
            }

            SettingsTopic.ACCOUNTS -> {
                if (showBusinessAccounts) {
                    item(key = "section-business") { SettingsSectionTitle("Business accounts", first = true) }
                    item(key = "business-accounts") { BusinessAccountsList(bankAccounts, onSetAccountRole) }
                }
                if (showRegularIncome) {
                    if (showBusinessAccounts) item(key = "accounts-gap") { Spacer(Modifier.height(22.dp)) }
                    settingsRowGroup(keyPrefix = "income", count = 1) {
                        SettingsRow(
                            title = "Regular income",
                            subtitle = incomeSourcesSummary(incomeSources),
                            onClick = { showIncomeSourcesSheet = true },
                            trailing = {
                                TrackTonalButton(onClick = { showIncomeSourcesSheet = true }) {
                                    Text("Manage")
                                }
                            },
                        )
                    }
                }
            }

            SettingsTopic.SPLIT_ACCOUNT -> {
                if (splitAccount != null) {
                    item(key = "split-account-settings") {
                        SplitAccountSettings(
                            account = splitAccount,
                            onSignedOut = onSplitSignedOut,
                        )
                    }
                }
            }

            SettingsTopic.APPEARANCE -> {
                settingsRowGroup(keyPrefix = "appearance", count = 3) { index ->
                    when (index) {
                        0 -> SettingsBlock(title = "Theme") {
                            // Chips keep their 32dp look inside a 48dp touch target, so flush rows
                            // still leave a 16dp visual gap.
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (group in ThemeGroup.entries) {
                                    Text(
                                        text = group.heading,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = TrackColors.TextSecondary,
                                        modifier = Modifier
                                            .padding(top = 4.dp)
                                            .semantics { heading() },
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        for (option in AppThemePalette.entries.filter { it.group == group }) {
                                            ChoiceChip(
                                                label = option.label,
                                                selected = themePalette == option,
                                                onClick = { onSelectTheme(option) },
                                                miniature = option,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                }
                            }
                        }

                        1 -> SettingsBlock(title = "Accent") {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                for (option in AppAccent.entries) {
                                    ChoiceChip(
                                        label = option.label,
                                        selected = accent == option,
                                        onClick = { onSelectAccent(option) },
                                        leading = {
                                            Box(
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .clip(CircleShape)
                                                    .background(accentPreviewColor(themePalette, option)),
                                            )
                                        },
                                    )
                                }
                            }
                        }

                        else -> SettingsBlock(
                            title = "App icon",
                            subtitle = "track closes when you switch. Open it again from the new icon.",
                        ) {
                            LauncherIconPicker(selected = launcherIcon, onSelect = onSelectLauncherIcon)
                        }
                    }
                }
            }

            SettingsTopic.PRIVACY -> {
                settingsRowGroup(keyPrefix = "privacy", count = 2) { index ->
                    if (index == 0) {
                        SettingsToggleRow(
                            title = "Require unlock",
                            subtitle = if (biometricAvailable) {
                                "Fingerprint or PIN on open and after a minute away"
                            } else {
                                "Set a screen lock first"
                            },
                            checked = biometricLock && biometricAvailable,
                            enabled = biometricAvailable,
                            onCheckedChange = onSetBiometricLock,
                        )
                    } else {
                        SettingsBlock(title = "Local data & privacy") {
                            SettingsFactRow("Stored transactions", transactionCount.toString())
                            SettingsFactRow("Needs review", needsReviewCount.toString())
                            Text(
                                text = "Only shared groups go to track's server. " +
                                    "SMS and bank details never leave this phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TrackColors.TextSecondary,
                            )
                        }
                    }
                }
            }

            SettingsTopic.BACKUP -> {
                item(key = "backup-section") {
                    SettingsSection {
                        BackupBlock(
                            backupState = backupState,
                            onExportBackup = onExportBackup,
                            onRestoreBackup = onRestoreBackup,
                            onDismissBackupStatus = onDismissBackupStatus,
                        )
                    }
                }
            }

            SettingsTopic.UPDATES -> {
                item(key = "updates-card") {
                    UpdatesSettingsCard(shape = groupedItemShape(0, 1))
                }
            }
        }
    }

    BackHandler(enabled = topic != null) {
        if (topic == SettingsTopic.CONNECTIONS && gmailOpen) {
            onGmailOpenChange(false)
        } else {
            onOpenTopic(null)
        }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = topic,
            transitionSpec = {
                val direction = if (targetState != null) 1 else -1
                (slideInHorizontally(tween(220)) { direction * it / 5 } + fadeIn(tween(220))).togetherWith(
                    slideOutHorizontally(tween(220)) { -direction * it / 5 },
                ).apply { targetContentZIndex = 1f }
            },
            label = "settings-topic",
        ) { shown ->
            if (shown == SettingsTopic.CONNECTIONS && gmailOpen) {
                GmailSettingsPage(onBack = { onGmailOpenChange(false) })
            } else {
                SettingsPage(
                    title = shown?.title ?: "Settings",
                    onBack = { if (shown != null) onOpenTopic(null) else onBack() },
                ) { topicItems(shown) }
            }
        }

        if (showScanWindowSheet) {
            ScanWindowSheet(
                onDismiss = { showScanWindowSheet = false },
                onStartScan = { window ->
                    showScanWindowSheet = false
                    onStartScan(window)
                },
            )
        }

        if (showIncomeSourcesSheet) {
            IncomeSourcesSheet(
                sources = incomeSources,
                onApplyLabel = { row, label ->
                    onApplyIncomeSourceLabel(row.payerKey, row.displayName, label)
                },
                onRemove = { row -> onRemoveIncomeSource(row.payerKey) },
                onDismiss = { showIncomeSourcesSheet = false },
            )
        }

        if (showPaymentNotificationsSheet) {
            PaymentNotificationsSheet(
                enabled = paymentNotificationsEnabled,
                selectedPackages = paymentNotificationPackages,
                hasListenerAccess = hasNotificationListenerAccess,
                onSetEnabled = onSetPaymentNotificationsEnabled,
                onSetPackageSelected = onSetPaymentNotificationPackage,
                onOpenNotificationAccess = onOpenNotificationListenerSettings,
                onDismiss = { showPaymentNotificationsSheet = false },
            )
        }
    }
}

private fun settingsTopicIcon(topic: SettingsTopic): ImageVector = when (topic) {
    SettingsTopic.SMS -> TrackIcons.Sms
    SettingsTopic.NOTIFICATIONS -> TrackIcons.Bell
    SettingsTopic.CONNECTIONS -> TrackIcons.Link
    SettingsTopic.ACCOUNTS -> TrackIcons.Cards
    SettingsTopic.SPLIT_ACCOUNT -> SplitIcons.Users
    SettingsTopic.APPEARANCE -> TrackIcons.Palette
    SettingsTopic.PRIVACY -> TrackIcons.Lock
    SettingsTopic.BACKUP -> TrackIcons.Archive
    SettingsTopic.UPDATES -> TrackIcons.Download
}

@Composable
private fun BackupBlock(
    backupState: BackupWorkState,
    onExportBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onDismissBackupStatus: () -> Unit,
) {
    val backupRunning = backupState is BackupWorkState.Running
    SettingsBlock(
        title = "Your data",
        subtitle = "Save or restore it as a .zip",
    ) {
        when (backupState) {
            is BackupWorkState.Running -> {
                Text(
                    text = backupState.stage,
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextPrimary,
                )
                val frac = backupState.progress
                if (frac != null) {
                    LinearProgressIndicator(
                        progress = { frac.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = TrackColors.Accent,
                        trackColor = TrackColors.Divider,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = TrackColors.Accent,
                        trackColor = TrackColors.Divider,
                    )
                }
            }

            is BackupWorkState.Finished -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = backupState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (backupState.ok) TrackColors.IncomeGreen else TrackColors.ErrorRed,
                        modifier = Modifier.weight(1f),
                    )
                    TrackTextButton(onClick = onDismissBackupStatus) {
                        Text("Dismiss")
                    }
                }
            }

            BackupWorkState.Idle -> Unit
        }
        val runningBackup = backupState as? BackupWorkState.Running
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TrackOutlinedButton(
                onClick = onExportBackup,
                enabled = runningBackup == null,
            ) {
                Text(if (runningBackup != null && !runningBackup.isRestore) "Exporting…" else "Export backup")
            }
            TrackOutlinedButton(
                onClick = onRestoreBackup,
                enabled = runningBackup == null,
            ) {
                Text(if (runningBackup != null && runningBackup.isRestore) "Restoring…" else "Restore")
            }
        }
    }
}

@Composable
private fun BusinessAccountsList(
    accounts: List<BankAccountSetting>,
    onSetAccountRole: (String, String?, String) -> Unit,
) {
    // Keep the order fixed while the page is open so a toggled row does not jump.
    val initialOrder = remember {
        accounts.sortedByDescending { it.isBusiness }.map { AccountKey(it.entry, it.pan.orEmpty()) }
    }
    val ordered = remember(accounts, initialOrder) {
        val byKey = accounts.associateBy { AccountKey(it.entry, it.pan.orEmpty()) }
        val known = initialOrder.mapNotNull { byKey[it] }
        known + accounts.filter { AccountKey(it.entry, it.pan.orEmpty()) !in initialOrder }
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "Business accounts stay out of your personal totals and show under Business on Home.",
            style = MaterialTheme.typography.bodySmall,
            color = TrackColors.TextSecondary,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        ordered.forEachIndexed { index, account ->
            SettingsGroupedItem(
                index = index,
                count = ordered.size,
            ) {
                SettingsToggleRow(
                    title = account.label,
                    subtitle = if (account.isBusiness) "Business account" else "Personal account",
                    checked = account.isBusiness,
                    onCheckedChange = { business ->
                        onSetAccountRole(
                            account.entry,
                            account.pan,
                            if (business) AccountRoles.BUSINESS else AccountRoles.PERSONAL,
                        )
                    },
                )
            }
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    leading: (@Composable () -> Unit)? = null,
    miniature: AppThemePalette? = null,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            if (miniature != null) {
                Row(
                    modifier = Modifier.layout { measurable, constraints ->
                        // FilterChip adds 8dp label start padding when there is no leading icon; cancel it
                        // so the miniature and the trailing edge sit about 8dp from the chip border.
                        val shift = 8.dp.roundToPx()
                        val placeable = measurable.measure(constraints)
                        layout((placeable.width - shift).coerceAtLeast(0), placeable.height) {
                            placeable.place(-shift, 0)
                        }
                    },
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemeMiniature(theme = miniature)
                    Text(label)
                }
            } else {
                Text(label)
            }
        },
        leadingIcon = leading,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = TrackColors.SurfaceVariant,
            labelColor = TrackColors.TextSecondary,
            selectedContainerColor = TrackColors.AccentSoft,
            selectedLabelColor = TrackColors.TextPrimary,
        ),
        border = BorderStroke(1.dp, if (selected) TrackColors.Accent else TrackColors.Divider),
    )
}

