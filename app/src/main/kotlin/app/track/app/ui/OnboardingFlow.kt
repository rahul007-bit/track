package app.track.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.track.app.ScanState
import app.track.app.ScanWindow

private enum class OnboardingStep {
    WELCOME,
    SMS_PERMISSION,
    NOTIFICATION_PERMISSION,
    PAYMENT_NOTIFICATIONS,
    SCAN,
    SECURITY,
}

private data class PermissionOverviewItem(
    val title: String,
    val icon: ImageVector,
    val done: Boolean,
)

@Composable
fun OnboardingFlow(
    hasPermissions: Boolean,
    permissionDenied: Boolean,
    hasNotificationPermission: Boolean,
    canRequestNotificationPermission: Boolean,
    notificationAttempted: Boolean,
    hasNotificationListenerAccess: Boolean,
    scanState: ScanState,
    biometricAvailable: Boolean,
    onRequestPermissions: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit,
    onEnablePaymentNotifications: (Set<String>) -> Unit,
    onOpenAppSettings: () -> Unit,
    onStartScan: (ScanWindow) -> Unit,
    onSetBiometricLock: (Boolean) -> Unit,
    onFinish: () -> Unit,
) {
    var step by rememberSaveable { mutableStateOf(OnboardingStep.WELCOME) }
    var showCustomRangePicker by remember { mutableStateOf(false) }
    var showPaymentPicker by remember { mutableStateOf(false) }

    val afterScan: () -> Unit = {
        if (biometricAvailable) {
            step = OnboardingStep.SECURITY
        } else {
            onFinish()
        }
    }
    val afterPaymentNotifications: () -> Unit = {
        if (hasPermissions) {
            step = OnboardingStep.SCAN
        } else {
            afterScan()
        }
    }
    val afterNotification: () -> Unit = {
        step = OnboardingStep.PAYMENT_NOTIFICATIONS
    }
    val afterSms: () -> Unit = {
        if (!hasNotificationPermission && !notificationAttempted) {
            step = OnboardingStep.NOTIFICATION_PERMISSION
        } else {
            afterNotification()
        }
    }

    val scanRunning = scanState is ScanState.Running
    LaunchedEffect(step, hasPermissions, hasNotificationPermission, notificationAttempted, scanRunning) {
        when (step) {
            OnboardingStep.SMS_PERMISSION -> if (hasPermissions) afterSms()
            OnboardingStep.NOTIFICATION_PERMISSION -> if (hasNotificationPermission || notificationAttempted) {
                afterNotification()
            }
            OnboardingStep.SCAN -> if (scanRunning) afterScan()
            else -> Unit
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TrackColors.Background),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 24.dp, vertical = 24.dp),
        ) {
            when (step) {
                OnboardingStep.WELCOME -> WelcomeStep(
                    onGetStarted = {
                        step = when {
                            !hasPermissions -> OnboardingStep.SMS_PERMISSION
                            !hasNotificationPermission && !notificationAttempted ->
                                OnboardingStep.NOTIFICATION_PERMISSION
                            else -> OnboardingStep.PAYMENT_NOTIFICATIONS
                        }
                    },
                )

                OnboardingStep.SMS_PERMISSION -> {
                    val smsDenied = permissionDenied && !hasPermissions
                    PermissionStep(
                        icon = TrackIcons.Sms,
                        title = "SMS access",
                        why = "Reads bank and card SMS to log expenses",
                        primaryLabel = if (smsDenied) "Open app settings" else "Allow SMS access",
                        onPrimary = if (smsDenied) onOpenAppSettings else onRequestPermissions,
                        secondaryLabel = if (smsDenied) "Try again" else null,
                        onSecondary = if (smsDenied) onRequestPermissions else null,
                        onSkip = afterSms,
                        note = if (smsDenied) {
                            "Android can block SMS for apps installed outside the store. " +
                                "Open app settings, allow restricted settings, then turn on SMS."
                        } else {
                            null
                        },
                        remainingPermissions = listOf(
                            PermissionOverviewItem(
                                title = "Notifications",
                                icon = TrackIcons.Bell,
                                done = hasNotificationPermission,
                            ),
                        ),
                    )
                }

                OnboardingStep.NOTIFICATION_PERMISSION -> {
                    val notificationsBlocked = !hasNotificationPermission && !canRequestNotificationPermission
                    PermissionStep(
                        icon = TrackIcons.Bell,
                        title = "Notifications",
                        why = "Sends bill reminders and spending summaries",
                        primaryLabel = if (notificationsBlocked) "Open app settings" else "Allow notifications",
                        onPrimary = if (notificationsBlocked) onOpenAppSettings else onRequestNotificationPermission,
                        onSkip = afterNotification,
                        note = if (notificationsBlocked) {
                            "Notifications are off for track in Android settings"
                        } else {
                            null
                        },
                        remainingPermissions = listOf(
                            PermissionOverviewItem(
                                title = "SMS access",
                                icon = TrackIcons.Sms,
                                done = hasPermissions,
                            ),
                        ),
                    )
                }

                OnboardingStep.PAYMENT_NOTIFICATIONS -> PermissionStep(
                    icon = TrackIcons.Bell,
                    title = "Read payment notifications",
                    why = "track reads payment messages from the apps you pick. " +
                        "Everything else is ignored and nothing leaves your phone.",
                    primaryLabel = if (hasNotificationListenerAccess) "Choose apps" else "Allow notification access",
                    onPrimary = if (hasNotificationListenerAccess) {
                        { showPaymentPicker = true }
                    } else {
                        onOpenNotificationListenerSettings
                    },
                    onSkip = afterPaymentNotifications,
                    remainingPermissions = listOf(
                        PermissionOverviewItem(
                            title = "Notification access",
                            icon = TrackIcons.Bell,
                            done = hasNotificationListenerAccess,
                        ),
                    ),
                )

                OnboardingStep.SCAN -> InitialScanStep(
                    scanState = scanState,
                    onStartScan = { window ->
                        onStartScan(window)
                        afterScan()
                    },
                    onSelectCustomRange = { showCustomRangePicker = true },
                    onContinue = afterScan,
                )

                OnboardingStep.SECURITY -> PermissionStep(
                    icon = TrackIcons.Lock,
                    title = "App lock",
                    why = "Asks for your fingerprint or PIN when track opens",
                    primaryLabel = "Turn on app lock",
                    onPrimary = {
                        onSetBiometricLock(true)
                        onFinish()
                    },
                    onSkip = onFinish,
                    remainingPermissions = emptyList(),
                )
            }
        }

        if (showPaymentPicker) {
            PaymentNotificationsSheet(
                enabled = false,
                selectedPackages = emptySet(),
                hasListenerAccess = hasNotificationListenerAccess,
                confirmMode = true,
                onConfirmSelection = { packages ->
                    onEnablePaymentNotifications(packages)
                    showPaymentPicker = false
                    afterPaymentNotifications()
                },
                onOpenNotificationAccess = onOpenNotificationListenerSettings,
                onDismiss = { showPaymentPicker = false },
            )
        }
    }

    if (showCustomRangePicker) {
        CustomDateRangeDialog(
            onDismiss = { showCustomRangePicker = false },
            onConfirm = { startMs, endMs ->
                showCustomRangePicker = false
                onStartScan(ScanWindow.CustomRange(startMs, endMs))
                afterScan()
            },
        )
    }
}

@Composable
private fun WelcomeStep(onGetStarted: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(top = 16.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CardShape)
                    .background(TrackColors.TextPrimary),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "₹",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.Surface,
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = "track",
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Turns bank SMS, emails and payment notifications into expenses, stored only on this phone",
                style = MaterialTheme.typography.bodyLarge,
                color = TrackColors.TextSecondary,
            )
            Spacer(Modifier.height(32.dp))
            LedgerPreviewCard()
        }
        Button(
            onClick = onGetStarted,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = ControlShape,
        ) {
            Text("Get started", fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun LedgerPreviewCard() {
    Card(
        colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
        shape = CardShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Today",
                    style = MaterialTheme.typography.labelMedium,
                    color = TrackColors.TextSecondary,
                )
                Text(
                    text = "2 transactions",
                    style = MaterialTheme.typography.labelMedium,
                    color = TrackColors.TextSecondary,
                )
            }
            PreviewTransactionRow(
                icon = TrackIcons.Cards,
                title = "Chai Point",
                subtitle = "UPI · HDFC Bank",
                amount = formatInrPaise(24_800L),
                amountColor = TrackColors.TextPrimary,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(TrackColors.Divider),
            )
            PreviewTransactionRow(
                icon = TrackIcons.ArrowUp,
                title = "Salary",
                subtitle = "Credit · ICICI Bank",
                amount = "+${formatInrPaise(4_200_000L)}",
                amountColor = TrackColors.IncomeGreen,
            )
        }
    }
}

@Composable
private fun PreviewTransactionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    amount: String,
    amountColor: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(TrackColors.SurfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = TrackColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
            )
        }
        Text(
            text = amount,
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            color = amountColor,
        )
    }
}

@Composable
private fun PermissionStep(
    icon: ImageVector,
    title: String,
    why: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    onSkip: () -> Unit,
    remainingPermissions: List<PermissionOverviewItem>,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
    note: String? = null,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(top = 24.dp),
        ) {
            StepIconTile(icon)
            Spacer(Modifier.height(24.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = why,
                style = MaterialTheme.typography.bodyLarge,
                color = TrackColors.TextSecondary,
            )
            if (note != null) {
                Spacer(Modifier.height(20.dp))
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = TrackColors.WarningAmber.copy(alpha = 0.12f),
                    ),
                    shape = ControlShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextPrimary,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = onPrimary,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = ControlShape,
            ) {
                Text(primaryLabel, fontWeight = FontWeight.Medium)
            }
            if (secondaryLabel != null && onSecondary != null) {
                TrackTextButton(
                    onClick = onSecondary,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(secondaryLabel, color = TrackColors.TextPrimary)
                }
            }
            TrackTextButton(
                onClick = onSkip,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Not now", color = TrackColors.TextSecondary)
            }
            if (remainingPermissions.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Permissions",
                    style = MaterialTheme.typography.labelMedium,
                    color = TrackColors.TextSecondary,
                )
                Spacer(Modifier.height(8.dp))
                RemainingPermissionsList(remainingPermissions)
            }
        }
    }
}

@Composable
private fun StepIconTile(icon: ImageVector, compact: Boolean = false) {
    Box(
        modifier = Modifier
            .size(if (compact) 48.dp else 72.dp)
            .clip(if (compact) ControlShape else CardShape)
            .background(TrackColors.SurfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = TrackColors.TextSecondary,
            modifier = Modifier.size(if (compact) 24.dp else 32.dp),
        )
    }
}

@Composable
private fun RemainingPermissionsList(items: List<PermissionOverviewItem>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items.forEachIndexed { index, item ->
            Card(
                colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
                shape = groupedItemShape(index, items.size),
                border = BorderStroke(1.dp, TrackColors.Divider),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = TrackColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TrackColors.TextPrimary,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp),
                    )
                    if (item.done) {
                        Icon(
                            imageVector = TrackIcons.Check,
                            contentDescription = null,
                            tint = TrackColors.IncomeGreen,
                            modifier = Modifier.size(16.dp),
                        )
                    } else {
                        Box(
                            modifier = Modifier.size(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(TrackColors.Divider),
                            )
                        }
                    }
                    Text(
                        text = if (item.done) "Done" else "Pending",
                        style = MaterialTheme.typography.labelMedium,
                        color = TrackColors.TextSecondary,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun InitialScanStep(
    scanState: ScanState,
    onStartScan: (ScanWindow) -> Unit,
    onSelectCustomRange: () -> Unit,
    onContinue: () -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val compact = maxWidth < 320.dp || maxHeight < 520.dp
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(top = if (compact) 8.dp else 24.dp)
                    .padding(bottom = if (compact) 8.dp else 0.dp),
            ) {
                StepIconTile(TrackIcons.Scan, compact = compact)
                Spacer(Modifier.height(if (compact) 12.dp else 24.dp))
                Text(
                    text = "Scan past SMS",
                    style = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                Spacer(Modifier.height(if (compact) 4.dp else 8.dp))
                Text(
                    text = "Choose how far back to start",
                    style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                    color = TrackColors.TextSecondary,
                )
                Spacer(Modifier.height(if (compact) 12.dp else 24.dp))

                when (scanState) {
                    is ScanState.Running -> ScanProgressCard(scanState)

                    is ScanState.Completed -> Card(
                        colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
                        shape = CardShape,
                        border = BorderStroke(1.dp, TrackColors.Divider),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Scan complete",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium,
                                color = TrackColors.TextPrimary,
                            )
                            Text(
                                text = "${formatScanCount(scanState.processed)} SMS checked (${scanState.label})",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TrackColors.TextPrimary,
                            )
                            Text(
                                text = "${countWords(scanState.newTransactions, "new transaction")} · " +
                                    "${formatScanCount(scanState.newNeedsReview)} to review",
                                style = MaterialTheme.typography.bodySmall,
                                color = TrackColors.TextSecondary,
                            )
                        }
                    }

                    is ScanState.Failed -> {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
                            shape = CardShape,
                            border = BorderStroke(1.dp, TrackColors.Divider),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = scanState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TrackColors.ErrorRed,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                        Spacer(Modifier.height(if (compact) 12.dp else 16.dp))
                        ScanWindowChoices(onStartScan, onSelectCustomRange, compact)
                    }

                    ScanState.Idle -> ScanWindowChoices(onStartScan, onSelectCustomRange, compact)
                }
            }

            when (scanState) {
                is ScanState.Completed -> Button(
                    onClick = onContinue,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = ControlShape,
                ) {
                    Text("View transactions", fontWeight = FontWeight.Medium)
                }

                is ScanState.Running -> Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Button(
                        onClick = onContinue,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = ControlShape,
                    ) {
                        Text("Continue", fontWeight = FontWeight.Medium)
                    }
                    Text(
                        text = "Scan keeps running in the background",
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                else -> TrackTextButton(
                    onClick = onContinue,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Skip scan", color = TrackColors.TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun ScanWindowChoices(
    onSelectWindow: (ScanWindow) -> Unit,
    onSelectCustomRange: () -> Unit,
    compact: Boolean = false,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        ScanOptionRow(0, 5, "Last 3 months", recommended = true, compact = compact) {
            onSelectWindow(ScanWindow.Last90Days)
        }
        ScanOptionRow(1, 5, "Last 30 days", compact = compact) { onSelectWindow(ScanWindow.Last30Days) }
        ScanOptionRow(2, 5, "Last 1 year", compact = compact) { onSelectWindow(ScanWindow.LastYear) }
        ScanOptionRow(3, 5, "All SMS", compact = compact) { onSelectWindow(ScanWindow.AllTime) }
        ScanOptionRow(4, 5, "Custom range…", compact = compact, onClick = onSelectCustomRange)
    }
}

@Composable
private fun ScanOptionRow(
    index: Int,
    count: Int,
    title: String,
    recommended: Boolean = false,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
        shape = groupedItemShape(index, count),
        border = BorderStroke(1.dp, if (recommended) TrackColors.Accent else TrackColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            if (recommended) {
                Text(
                    text = "Recommended",
                    style = MaterialTheme.typography.labelSmall,
                    color = TrackColors.TextSecondary,
                )
            }
            Icon(
                imageVector = TrackIcons.ChevronRight,
                contentDescription = null,
                tint = TrackColors.TextSecondary,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(18.dp),
            )
        }
    }
}

@Composable
private fun ScanProgressCard(state: ScanState.Running) {
    Card(
        colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
        shape = CardShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = "Reading your inbox",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = state.displayLabel,
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
            )
            Spacer(Modifier.height(16.dp))
            if (state.total > 0) {
                LinearProgressIndicator(
                    progress = { state.processed.toFloat() / state.total.toFloat() },
                    modifier = Modifier.fillMaxWidth(),
                    color = TrackColors.TextPrimary,
                    trackColor = TrackColors.Divider,
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = TrackColors.TextPrimary,
                    trackColor = TrackColors.Divider,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${formatScanCount(state.processed)} / ${formatScanCount(state.total)} " +
                        if (state.phase == null) "SMS" else "checked",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = TrackColors.TextSecondary,
                )
                Text(
                    text = "${countWords(state.newTransactions, "transaction")}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = TrackColors.TextSecondary,
                )
            }
        }
    }
}
