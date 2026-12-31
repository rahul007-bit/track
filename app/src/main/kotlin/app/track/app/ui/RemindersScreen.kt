package app.track.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.track.app.Graph
import app.track.app.NotificationPreferences
import app.track.app.RecurringReminderEntity
import app.track.app.TrackNotifications
import app.track.app.cadenceLabel
import app.track.core.parser.DetectedRecurringPayment
import app.track.core.parser.Paise
import app.track.core.parser.RecurringCadence
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

@Composable
fun RemindersScreen(
    preferences: NotificationPreferences,
    detectedPayments: List<DetectedRecurringPayment>,
    reminders: List<RecurringReminderEntity>,
    highlightReminderId: Long? = null,
    onBack: () -> Unit,
    onSetDailyEnabled: (Boolean) -> Unit,
    onSetWeeklyEnabled: (Boolean) -> Unit,
    onSetRemindersEnabled: (Boolean) -> Unit,
    onAddDetectedReminder: suspend (DetectedRecurringPayment) -> Unit,
    onDismissDetectedPayment: suspend (DetectedRecurringPayment) -> Unit,
    onAddManualReminder: suspend (RecurringReminderEntity) -> Unit,
    onToggleReminderEnabled: suspend (Long, Boolean) -> Unit,
    onDeleteReminder: suspend (Long) -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val amountsHidden by Graph.scanner.amountsHidden.collectAsState()
    var hasNotifPermission by remember { mutableStateOf(TrackNotifications.hasNotificationPermission(context)) }
    var permissionRefused by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val allowed = granted && TrackNotifications.hasNotificationPermission(context)
        hasNotifPermission = allowed
        val action = pendingAction
        pendingAction = null
        if (allowed) {
            permissionRefused = false
            action?.invoke()
        } else {
            permissionRefused = true
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotifPermission = TrackNotifications.hasNotificationPermission(context)
                if (hasNotifPermission) permissionRefused = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var showAddSheet by remember { mutableStateOf(false) }
    val activeReminders = remember(reminders) { reminders.filter { !it.dismissed } }
    val listState = rememberLazyListState()
    val highlightIndex = remember(
        highlightReminderId,
        activeReminders,
        hasNotifPermission,
        detectedPayments.size,
    ) {
        reminderHighlightIndex(
            reminderIndex = activeReminders.indexOfFirst { it.id == highlightReminderId },
            hasPermissionBanner = !hasNotifPermission,
            detectedPaymentCount = detectedPayments.size,
        )
    }
    LaunchedEffect(highlightIndex) {
        if (highlightIndex >= 0) listState.animateScrollToItem(highlightIndex)
    }
    val zone = ZoneId.systemDefault()
    val promptUnavailable = !TrackNotifications.canRequestNotificationPermission(context)
    val routeToSettings = !hasNotifPermission && (permissionRefused || promptUnavailable)

    fun ensurePermissionAndRun(action: () -> Unit) {
        when {
            hasNotifPermission -> action()
            routeToSettings -> onOpenAppSettings()
            else -> {
                pendingAction = action
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        SettingsPage(
            title = "Notifications & reminders",
            onBack = onBack,
            listState = listState,
            actions = {
                Text(
                    text = "Add",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { showAddSheet = true }
                        .padding(start = 16.dp, top = 14.dp, bottom = 14.dp),
                )
            },
        ) {
            if (!hasNotifPermission) {
                item(key = "notif-permission") {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
                        shape = CardShape,
                        border = BorderStroke(1.dp, TrackColors.Divider),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "Notifications are off",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = TrackColors.TextPrimary,
                                )
                                Text(
                                    text = if (routeToSettings) {
                                        "Turn notifications on in app settings"
                                    } else {
                                        "Allow notifications for summaries and bill reminders"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TrackColors.TextSecondary,
                                )
                            }
                            Button(shape = ControlShape, 
                                onClick = {
                                    if (routeToSettings) onOpenAppSettings() else ensurePermissionAndRun {}
                                },
                            ) {
                                Text(if (routeToSettings) "Open app settings" else "Allow")
                            }
                        }
                    }
                }
            }

            item(key = "section-summaries") {
                SettingsSectionTitle("Summaries", first = hasNotifPermission)
            }

            settingsRowGroup(keyPrefix = "notif-toggles", count = 3) { index ->
                when (index) {
                    0 -> SettingsToggleRow(
                        title = "Daily summary",
                        subtitle = "9 pm spend total",
                        checked = preferences.dailyEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled) ensurePermissionAndRun { onSetDailyEnabled(true) }
                            else onSetDailyEnabled(false)
                        },
                    )

                    1 -> SettingsToggleRow(
                        title = "Weekly summary",
                        subtitle = "On Sundays · vs last week",
                        checked = preferences.weeklyEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled) ensurePermissionAndRun { onSetWeeklyEnabled(true) }
                            else onSetWeeklyEnabled(false)
                        },
                    )

                    else -> SettingsToggleRow(
                        title = "Payment reminders",
                        subtitle = "Bills and recurring dues",
                        checked = preferences.remindersEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled) ensurePermissionAndRun { onSetRemindersEnabled(true) }
                            else onSetRemindersEnabled(false)
                        },
                    )
                }
            }

            if (detectedPayments.isNotEmpty()) {
                item(key = "detected-header") {
                    SettingsSectionTitle("Suggested recurring payments")
                }

                itemsIndexed(detectedPayments, key = { _, item -> item.merchantKey }) { index, item ->
                    val nextDate = Instant.ofEpochMilli(item.nextDueMs).atZone(zone).toLocalDate()
                    val cadenceText = cadenceLabel(item.cadence.name)
                    SettingsGroupedItem(index = index, count = detectedPayments.size) {
                        SettingsRow(
                            title = item.title,
                            subtitle = "$cadenceText · ${amountLabel(item.typicalAmountPaise, amountsHidden)} · Next ${formatShortDayMonth(nextDate)}",
                            trailing = {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TrackTextButton(
                                        onClick = { scope.launch { onDismissDetectedPayment(item) } },
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                    ) {
                                        Text("Ignore", color = TrackColors.TextSecondary)
                                    }
                                    TrackTonalButton(
                                        onClick = {
                                            ensurePermissionAndRun {
                                                scope.launch { onAddDetectedReminder(item) }
                                            }
                                        },
                                    ) {
                                        Text("Add")
                                    }
                                }
                            },
                        )
                    }
                }
            }

            item(key = "saved-header") {
                SettingsSectionTitle("Reminders")
            }

            if (activeReminders.isEmpty()) {
                item(key = "saved-empty") {
                    SettingsGroupedItem(index = 0, count = 1) {
                        SettingsRow(
                            title = "No reminders yet",
                            subtitle = "Tap Add to create one",
                        )
                    }
                }
            } else {
                itemsIndexed(activeReminders, key = { _, row -> row.id }) { index, row ->
                    val dueDate = Instant.ofEpochMilli(row.nextDueMs).atZone(zone).toLocalDate()
                    val cadenceText = cadenceLabel(row.cadence)
                    val highlighted = row.id == highlightReminderId
                    SettingsGroupedItem(
                        index = index,
                        count = activeReminders.size,
                        containerColor = if (highlighted) TrackColors.AccentSoft else TrackColors.Surface,
                        border = if (highlighted) BorderStroke(1.dp, TrackColors.Accent) else BorderStroke(1.dp, TrackColors.Divider),
                    ) {
                        SettingsRow(
                            title = row.title,
                            subtitle = "$cadenceText · ${amountLabel(row.amountPaise, amountsHidden)} · Due ${formatShortDayMonth(dueDate)}",
                            trailing = {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TrackTextButton(
                                        onClick = { scope.launch { onDeleteReminder(row.id) } },
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                    ) {
                                        Text("Remove", color = TrackColors.TextSecondary)
                                    }
                                    TrackSwitch(
                                        checked = row.enabled,
                                        onCheckedChange = { enabled ->
                                            scope.launch { onToggleReminderEnabled(row.id, enabled) }
                                        },
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }

        if (showAddSheet) {
            AddCustomReminderSheet(
                onDismiss = { showAddSheet = false },
                onSave = { entity ->
                    showAddSheet = false
                    scope.launch { onAddManualReminder(entity) }
                },
            )
        }
    }
}

private fun amountLabel(amountPaise: Paise, amountsHidden: Boolean): String =
    if (amountsHidden) "••••" else formatInrPaise(amountPaise)

/** Position of a saved reminder in the LazyColumn, accounting for the items above it. */
internal fun reminderHighlightIndex(
    reminderIndex: Int,
    hasPermissionBanner: Boolean,
    detectedPaymentCount: Int,
): Int {
    if (reminderIndex < 0) return -1
    var index = 0
    if (hasPermissionBanner) index += 1
    index += 4 // summaries title + three toggle rows
    if (detectedPaymentCount > 0) index += 1 + detectedPaymentCount // section title + suggestions
    index += 1 // reminders title
    return index + reminderIndex
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddCustomReminderSheet(
    onDismiss: () -> Unit,
    onSave: (RecurringReminderEntity) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var amountInput by remember { mutableStateOf("") }
    var cadence by remember { mutableStateOf(RecurringCadence.MONTHLY) }
    var dayOfMonth by remember { mutableIntStateOf(LocalDate.now().dayOfMonth.coerceIn(1, 28)) }

    val amountPaise: Paise? = remember(amountInput) {
        runCatching {
            val clean = amountInput.trim().replace(",", "")
            if (clean.isEmpty()) null else BigDecimal(clean).movePointRight(2).toLong().takeIf { it > 0L }
        }.getOrNull()
    }
    val canSave = title.isNotBlank() && amountPaise != null

    TrackBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Add reminder",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
                modifier = Modifier.sheetDragRegion(LocalSheetDragState.current),
            )
            TrackTextField(
                value = title,
                onValueChange = { title = it },
                label = "Payee or bill name",
                placeholder = "e.g. Jio Fiber, House rent",
                singleLine = true,
                showClearButton = true,
                modifier = Modifier.fillMaxWidth(),
            )
            TrackTextField(
                value = amountInput,
                onValueChange = { amountInput = it },
                label = "Expected amount",
                prefix = "₹",
                placeholder = "0",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                textStyle = MaterialTheme.typography.titleMedium.copy(
                    fontFeatureSettings = "tnum",
                ),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = cadence == RecurringCadence.MONTHLY,
                    onClick = { cadence = RecurringCadence.MONTHLY },
                    label = { Text("Monthly") },
                )
                FilterChip(
                    selected = cadence == RecurringCadence.WEEKLY,
                    onClick = { cadence = RecurringCadence.WEEKLY },
                    label = { Text("Weekly") },
                )
            }
            if (cadence == RecurringCadence.MONTHLY) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Due day",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TrackColors.TextPrimary,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TrackOutlinedButton(onClick = { if (dayOfMonth > 1) dayOfMonth-- }) { Text("-") }
                        Text(
                            text = dayOfMonth.toString(),
                            style = MaterialTheme.typography.titleSmall,
                            color = TrackColors.TextPrimary,
                        )
                        TrackOutlinedButton(onClick = { if (dayOfMonth < 28) dayOfMonth++ }) { Text("+") }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TrackTextButton(onClick = onDismiss) { Text("Cancel") }
                Button(shape = ControlShape, 
                    enabled = canSave,
                    onClick = {
                        val zone = ZoneId.systemDefault()
                        val today = LocalDate.now(zone)
                        val dueDate = if (cadence == RecurringCadence.WEEKLY) {
                            today.plusWeeks(1)
                        } else {
                            val ym = YearMonth.from(today)
                            val candidate = ym.atDay(dayOfMonth.coerceAtMost(ym.lengthOfMonth()))
                            if (candidate.isBefore(today)) {
                                val nextYm = ym.plusMonths(1)
                                nextYm.atDay(dayOfMonth.coerceAtMost(nextYm.lengthOfMonth()))
                            } else {
                                candidate
                            }
                        }
                        onSave(
                            RecurringReminderEntity(
                                merchantKey = "manual-${UUID.randomUUID()}",
                                title = title.trim(),
                                amountPaise = amountPaise!!,
                                cadence = cadence.name,
                                nextDueMs = dueDate.atStartOfDay(zone).toInstant().toEpochMilli(),
                                remindDaysBefore = 1,
                                enabled = true,
                                dismissed = false,
                                source = "manual",
                            ),
                        )
                    },
                ) {
                    Text("Save reminder")
                }
            }
        }
    }
}
