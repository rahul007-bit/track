package app.track.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.track.app.ui.businessAccountKeys
import app.track.app.ui.businessAccountTxnIds
import app.track.app.ui.formatInrPaise
import app.track.app.ui.formatShortDayMonth
import app.track.app.ui.selectHomeBillAlerts
import app.track.core.parser.LinkKinds
import app.track.core.parser.NotificationSummaries
import app.track.core.parser.Paise
import app.track.core.parser.RecurringCadence
import app.track.core.parser.WeekComparison
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale

enum class NotificationDispatchKind {
    DAILY,
    WEEKLY,
    REMINDER,
}

sealed interface NotificationLaunchTarget {
    data class Day(val startMs: Long, val endInclusiveMs: Long) : NotificationLaunchTarget
    data class Week(val startMs: Long, val endInclusiveMs: Long) : NotificationLaunchTarget
    data class Bill(val transactionId: Long) : NotificationLaunchTarget
    data class Reminder(val reminderId: Long) : NotificationLaunchTarget
    data object Reminders : NotificationLaunchTarget
    data object Gmail : NotificationLaunchTarget
    data object Scan : NotificationLaunchTarget
    data object Updates : NotificationLaunchTarget
}

sealed interface NotificationDestination {
    data class LedgerRange(val startMs: Long, val endInclusiveMs: Long) : NotificationDestination
    data class BillDetail(val transactionId: Long) : NotificationDestination
    data class ReminderFocus(val reminderId: Long) : NotificationDestination
    data class RemindersOverview(val unavailableMessage: String? = null) : NotificationDestination
    data object GmailSettings : NotificationDestination
    data object ScanSettings : NotificationDestination
    data object UpdatesSettings : NotificationDestination
}

/** Intent extras for a launch target; kept separate from Android so the routing stays testable. */
internal data class NotificationLaunchExtras(
    val target: String,
    val startMs: Long? = null,
    val endMs: Long? = null,
    val itemId: Long? = null,
)

internal const val BILL_UNAVAILABLE_MESSAGE = "This bill is no longer available"
internal const val REMINDER_UNAVAILABLE_MESSAGE = "This reminder is no longer available"

/** Resolves only against current rows; a missing target never falls back to the full ledger. */
internal fun resolveNotificationTarget(
    target: NotificationLaunchTarget,
    transactionIds: Set<Long>,
    reminderIds: Set<Long>,
): NotificationDestination = when (target) {
    is NotificationLaunchTarget.Day ->
        NotificationDestination.LedgerRange(target.startMs, target.endInclusiveMs)

    is NotificationLaunchTarget.Week ->
        NotificationDestination.LedgerRange(target.startMs, target.endInclusiveMs)

    is NotificationLaunchTarget.Bill ->
        if (target.transactionId in transactionIds) {
            NotificationDestination.BillDetail(target.transactionId)
        } else {
            NotificationDestination.RemindersOverview(BILL_UNAVAILABLE_MESSAGE)
        }

    is NotificationLaunchTarget.Reminder ->
        if (target.reminderId in reminderIds) {
            NotificationDestination.ReminderFocus(target.reminderId)
        } else {
            NotificationDestination.RemindersOverview(REMINDER_UNAVAILABLE_MESSAGE)
        }

    NotificationLaunchTarget.Reminders -> NotificationDestination.RemindersOverview()

    NotificationLaunchTarget.Gmail -> NotificationDestination.GmailSettings

    NotificationLaunchTarget.Scan -> NotificationDestination.ScanSettings

    NotificationLaunchTarget.Updates -> NotificationDestination.UpdatesSettings
}

/** Saved-instance-state encoding for a pending target, so lock-time recreation cannot lose it. */
internal fun encodeNotificationLaunchTarget(target: NotificationLaunchTarget?): String? = when (target) {
    null -> null
    is NotificationLaunchTarget.Day -> "day:${target.startMs}:${target.endInclusiveMs}"
    is NotificationLaunchTarget.Week -> "week:${target.startMs}:${target.endInclusiveMs}"
    is NotificationLaunchTarget.Bill -> "bill:${target.transactionId}"
    is NotificationLaunchTarget.Reminder -> "reminder:${target.reminderId}"
    NotificationLaunchTarget.Reminders -> "reminders"
    NotificationLaunchTarget.Gmail -> "gmail"
    NotificationLaunchTarget.Scan -> "scan"
    NotificationLaunchTarget.Updates -> "updates"
}

internal fun decodeNotificationLaunchTarget(value: String?): NotificationLaunchTarget? {
    val parts = value?.split(":") ?: return null
    fun range(kind: String): NotificationLaunchTarget? {
        if (parts.size != 3) return null
        val startMs = parts[1].toLongOrNull() ?: return null
        val endMs = parts[2].toLongOrNull() ?: return null
        return TrackNotifications.launchTargetFromExtras(kind, startMs, endMs)
    }
    fun item(make: (Long) -> NotificationLaunchTarget): NotificationLaunchTarget? {
        if (parts.size != 2) return null
        val itemId = parts[1].toLongOrNull() ?: return null
        return if (itemId > 0L) make(itemId) else null
    }
    return when (parts.firstOrNull()) {
        "day" -> range("day")
        "week" -> range("week")
        "bill" -> item(NotificationLaunchTarget::Bill)
        "reminder" -> item(NotificationLaunchTarget::Reminder)
        "reminders" -> if (parts.size == 1) NotificationLaunchTarget.Reminders else null
        "gmail" -> if (parts.size == 1) NotificationLaunchTarget.Gmail else null
        "scan" -> if (parts.size == 1) NotificationLaunchTarget.Scan else null
        "updates" -> if (parts.size == 1) NotificationLaunchTarget.Updates else null
        else -> null
    }
}

data class NotificationCopy(val title: String, val body: String)

/** Null for a stored cadence this build does not understand; never guessed as monthly. */
internal fun parseRecurringCadence(value: String): RecurringCadence? =
    RecurringCadence.entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }

internal fun cadenceLabel(value: String): String = when (parseRecurringCadence(value)) {
    RecurringCadence.WEEKLY -> "Weekly"
    RecurringCadence.MONTHLY -> "Monthly"
    null -> value.trim().ifEmpty { "Custom" }
}

/** Next cycle after [current], strictly after [today] so an overdue roll-forward never lands on today; null when the cadence is unknown. */
internal fun nextCycleDate(current: LocalDate, cadence: String, today: LocalDate): LocalDate? {
    val parsed = parseRecurringCadence(cadence) ?: return null
    var next = current
    while (!next.isAfter(today)) {
        next = when (parsed) {
            RecurringCadence.WEEKLY -> next.plusWeeks(1)
            RecurringCadence.MONTHLY -> {
                val nextMonth = YearMonth.from(next).plusMonths(1)
                nextMonth.atDay(current.dayOfMonth.coerceAtMost(nextMonth.lengthOfMonth()))
            }
        }
    }
    return next
}

/**
 * A one-time summary slot carries the local day it was scheduled for, so a run deferred past
 * midnight still dispatches that day (or that week) instead of skipping it.
 */
data class NotificationSlot(
    val kind: NotificationDispatchKind,
    val day: LocalDate,
)

internal fun notificationSlot(kind: String?, epochDay: Long?): NotificationSlot? {
    val parsedKind = NotificationDispatchKind.entries.firstOrNull { it.name == kind } ?: return null
    val day = epochDay?.let { runCatching { LocalDate.ofEpochDay(it) }.getOrNull() } ?: return null
    return NotificationSlot(parsedKind, day)
}

internal fun slotDayFor(
    kind: NotificationDispatchKind,
    slot: NotificationSlot?,
    now: ZonedDateTime,
): LocalDate = if (slot?.kind == kind) slot.day else now.toLocalDate()

internal fun dailySummaryDue(
    dailyEnabled: Boolean,
    lastDailyEpochDay: Long,
    dailyHour: Int,
    slot: NotificationSlot?,
    now: ZonedDateTime,
): Boolean {
    val day = slotDayFor(NotificationDispatchKind.DAILY, slot, now)
    val onSchedule = slot?.kind == NotificationDispatchKind.DAILY || now.hour >= dailyHour
    return dailyEnabled && onSchedule && lastDailyEpochDay < day.toEpochDay()
}

internal fun weekKeyFor(day: LocalDate): String {
    val weekFields = WeekFields.of(Locale.getDefault())
    return "${day.get(weekFields.weekBasedYear())}-W${day.get(weekFields.weekOfWeekBasedYear())}"
}

internal fun weeklySummaryDue(
    weeklyEnabled: Boolean,
    lastWeeklyKey: String?,
    weeklyDayOfWeek: Int,
    weeklyHour: Int,
    slot: NotificationSlot?,
    now: ZonedDateTime,
): Boolean {
    val day = slotDayFor(NotificationDispatchKind.WEEKLY, slot, now)
    val onSchedule = slot?.kind == NotificationDispatchKind.WEEKLY ||
        (now.dayOfWeek.value == weeklyDayOfWeek && now.hour >= weeklyHour)
    return weeklyEnabled && onSchedule && lastWeeklyKey != weekKeyFor(day)
}

internal fun reminderRunDue(
    remindersEnabled: Boolean,
    slot: NotificationSlot?,
    now: ZonedDateTime,
): Boolean = remindersEnabled &&
    (slot?.kind == NotificationDispatchKind.REMINDER || now.hour >= 9)

/** A missing or disabled channel drops notifications, so it must not count as delivered. */
internal fun channelAllowsNotifications(importance: Int?): Boolean =
    importance != null && importance != NotificationManager.IMPORTANCE_NONE

internal enum class ReminderNotice { DUE, OVERDUE }

internal data class ReminderPlan(
    val notice: ReminderNotice,
    val shouldNotify: Boolean,
    val daysUntilDue: Long,
    val dueDate: LocalDate,
    val nextDueDate: LocalDate,
    val notifiedDueMs: Long,
)

/**
 * What a reminder run should do. A reminder is never treated as paid by loose matching:
 * an overdue cycle gets one overdue notice and then rolls forward.
 */
internal fun planReminder(
    dueDate: LocalDate,
    cadence: String,
    today: LocalDate,
    remindDaysBefore: Int,
    lastNotifiedDueMs: Long,
    zone: ZoneId,
): ReminderPlan? {
    val dueMs = dueDate.atStartOfDay(zone).toInstant().toEpochMilli()
    val alreadyNotified = lastNotifiedDueMs == dueMs
    val daysUntilDue = ChronoUnit.DAYS.between(today, dueDate)
    return when {
        dueDate.isBefore(today.minusDays(1)) -> {
            // An unknown cadence still gets one overdue notice; it just stays on the same due date.
            val next = nextCycleDate(dueDate, cadence, today) ?: dueDate
            ReminderPlan(
                notice = ReminderNotice.OVERDUE,
                shouldNotify = !alreadyNotified,
                daysUntilDue = daysUntilDue,
                dueDate = dueDate,
                nextDueDate = next,
                notifiedDueMs = dueMs,
            )
        }

        daysUntilDue in 0L..remindDaysBefore.toLong() && !alreadyNotified ->
            ReminderPlan(
                notice = ReminderNotice.DUE,
                shouldNotify = true,
                daysUntilDue = daysUntilDue,
                dueDate = dueDate,
                nextDueDate = dueDate,
                notifiedDueMs = dueMs,
            )

        else -> null
    }
}

internal data class ReminderDispatch(
    val reminder: RecurringReminderEntity,
    val plan: ReminderPlan,
)

internal data class ReminderRunPlan(
    val dueReminders: List<ReminderDispatch>,
    val statementAlerts: List<TransactionEntity>,
)

/** Pure dispatch planning; transactions only feed statement alerts and never suppress a due reminder. */
internal fun planReminderRun(
    reminders: List<RecurringReminderEntity>,
    transactions: List<TransactionEntity>,
    notifiedStatementKeys: Set<String>,
    today: LocalDate,
    zone: ZoneId,
): ReminderRunPlan {
    val dueReminders = reminders
        .filter { it.enabled && !it.dismissed }
        .mapNotNull { reminder ->
            val dueDate = Instant.ofEpochMilli(reminder.nextDueMs).atZone(zone).toLocalDate()
            planReminder(
                dueDate = dueDate,
                cadence = reminder.cadence,
                today = today,
                remindDaysBefore = reminder.remindDaysBefore,
                lastNotifiedDueMs = reminder.lastNotifiedDueMs,
                zone = zone,
            )?.let { plan -> ReminderDispatch(reminder, plan) }
        }
    return ReminderRunPlan(
        dueReminders = dueReminders,
        statementAlerts = selectDueStatementAlerts(transactions, notifiedStatementKeys, today, zone),
    )
}

private val excludedStatementLinkKinds = setOf(
    LinkKinds.BILL_SETTLED,
    LinkKinds.DUPLICATE_NOTICE,
    LinkKinds.BILL_CONFIRMATION,
    LinkKinds.AUTOPAY_ALERT,
)

internal fun selectDueStatementAlerts(
    transactions: List<TransactionEntity>,
    notifiedStatementKeys: Set<String>,
    today: LocalDate,
    zone: ZoneId,
): List<TransactionEntity> = transactions.filter { tx ->
    (tx.smsType == "statement" || tx.transactionCategory == "upcoming") &&
        tx.linkKind !in excludedStatementLinkKinds &&
        ChronoUnit.DAYS.between(
            today,
            Instant.ofEpochMilli(tx.dateMs).atZone(zone).toLocalDate(),
        ) in 0L..2L &&
        "${tx.smsFingerprint}@${tx.dateMs}" !in notifiedStatementKeys
}

internal fun dailyCopy(
    transactionCount: Int,
    spentPaise: Paise,
    topMerchant: String?,
    dateLabel: String,
    billAlertsToday: Int,
    amountsHidden: Boolean,
): NotificationCopy {
    if (transactionCount <= 0) {
        val body = when {
            billAlertsToday <= 0 -> "No spends yet today"
            billAlertsToday == 1 -> "No spends today. A bill alert arrived."
            else -> "No spends today. $billAlertsToday bill alerts arrived."
        }
        return NotificationCopy("No spends today ($dateLabel)", body)
    }
    val spendWord = if (transactionCount == 1) "spend" else "spends"
    if (amountsHidden) {
        return NotificationCopy("Spends today ($dateLabel)", "$transactionCount $spendWord")
    }
    val detail = topMerchant?.let { top ->
        "$transactionCount $spendWord, most spent at $top ($dateLabel)"
    } ?: "$transactionCount $spendWord on $dateLabel"
    return NotificationCopy("Spent ${formatInrPaise(spentPaise)} today", detail)
}

/** Delegates to Home's selection so the daily copy never denies an alert Home shows. */
internal fun countBillAlertsOn(
    transactions: List<TransactionEntity>,
    reviewRows: List<NeedsReviewEntity>,
    day: LocalDate,
    zone: ZoneId,
): Int {
    val month = YearMonth.from(day)
    return selectHomeBillAlerts(transactions, reviewRows, month, zone).count { alert ->
        val timeMs = if (alert.dateMs > 0L) alert.dateMs else alert.smsTimeMs
        Instant.ofEpochMilli(timeMs).atZone(zone).toLocalDate() == day
    }
}

internal fun weeklyCopy(
    thisWeekSpentPaise: Paise,
    transactionCount: Int,
    rangeLabel: String,
    comparisonLine: String,
    amountsHidden: Boolean,
): NotificationCopy {
    val spendWord = if (transactionCount == 1) "spend" else "spends"
    if (amountsHidden) {
        val title = if (thisWeekSpentPaise != 0L) "Spends this week" else "No spends this week"
        return NotificationCopy(title, "$transactionCount $spendWord · $rangeLabel")
    }
    val title = if (thisWeekSpentPaise != 0L) {
        "Spent ${formatInrPaise(thisWeekSpentPaise)} this week"
    } else {
        "No spends this week"
    }
    return NotificationCopy(title, "$comparisonLine\n$transactionCount $spendWord · $rangeLabel")
}

/**
 * [biller] and [amountPaise] are dropped entirely when amounts are hidden, so a notification
 * never names a payee or prints a figure the user asked to keep off screen.
 */
internal fun reminderCopy(
    biller: String?,
    whenLabel: String,
    amountPaise: Paise?,
    dueLine: String,
    dueLineHidden: String,
    weekComparison: WeekComparison,
    amountsHidden: Boolean,
): NotificationCopy {
    if (amountsHidden) {
        val title = if (biller == null) "Bill $whenLabel" else "Payment reminder $whenLabel"
        val body = listOf("Amounts are hidden. Tap for details.", dueLineHidden)
            .filter { it.isNotBlank() }
            .joinToString("\n")
        return NotificationCopy(title, body)
    }
    val title = buildString {
        append(biller ?: "Bill")
        append(' ')
        append(whenLabel)
        if (amountPaise != null) append(" (${formatInrPaise(amountPaise)})")
    }
    val comparisonLine = NotificationSummaries.formatComparisonPhrase(weekComparison, ::formatInrPaise)
    val body = "This week ${formatInrPaise(weekComparison.thisWeekSpentPaise)}, $comparisonLine\n$dueLine"
    return NotificationCopy(title, body)
}

internal fun statementCopy(
    biller: String?,
    amountPaise: Paise?,
    dueDate: LocalDate,
    daysUntilDue: Long,
    weekComparison: WeekComparison,
    amountsHidden: Boolean,
): NotificationCopy = reminderCopy(
    biller = biller,
    whenLabel = dueWord(daysUntilDue, dueDate),
    amountPaise = amountPaise,
    dueLine = "Bill due ${formatShortDayMonth(dueDate)}",
    dueLineHidden = "Bill due ${formatShortDayMonth(dueDate)}",
    weekComparison = weekComparison,
    amountsHidden = amountsHidden,
)

internal fun dueWord(daysUntilDue: Long, dueDate: LocalDate): String = when {
    daysUntilDue < 0L -> "was due ${formatShortDayMonth(dueDate)}"
    daysUntilDue == 0L -> "due today"
    daysUntilDue == 1L -> "due tomorrow"
    else -> "due ${formatShortDayMonth(dueDate)}"
}

/**
 * Content stays hidden on a secure lock screen whether or not the app lock is on. Android
 * already defaults to private, and going public would put amounts on the lock screen whenever
 * the user has amounts visible.
 */
internal fun notificationVisibility(): Int = NotificationCompat.VISIBILITY_PRIVATE

object TrackNotifications {

    private const val CHANNEL_DAILY = "daily_summary"
    private const val CHANNEL_WEEKLY = "weekly_summary"
    private const val CHANNEL_REMINDERS = "payment_reminders"

    internal const val ID_DAILY = 4101
    internal const val ID_WEEKLY = 4102

    // Reminders and statement alerts get separate 16-bit id ranges so two rows 256 apart
    // can never replace each other's notification.
    internal const val ID_REMINDER_BASE = 10_000
    internal const val ID_STATEMENT_BASE = 100_000
    internal const val ID_REMINDER_TEST = 200_000
    internal const val ID_RANGE = 65_536L

    const val EXTRA_NOTIF_TARGET = "track_notif_target"
    const val EXTRA_NOTIF_START_MS = "track_notif_start_ms"
    const val EXTRA_NOTIF_END_MS = "track_notif_end_ms"
    const val EXTRA_NOTIF_ID = "track_notif_id"
    const val EXTRA_DISPATCH_SUMMARY = "track_dispatch_summary"

    const val TARGET_DAY = "day"
    const val TARGET_WEEK = "week"
    const val TARGET_BILL = "bill"
    const val TARGET_REMINDER = "reminder"
    const val TARGET_REMINDERS = "reminders"
    const val TARGET_GMAIL = "gmail"
    const val TARGET_SCAN = "scan"
    const val TARGET_UPDATES = "updates"

    /** Legacy target from builds before specific bill/reminder routing. */
    const val TARGET_ALL = "all"

    internal fun reminderNotificationId(reminderId: Long): Int =
        ID_REMINDER_BASE + reminderId.mod(ID_RANGE).toInt()

    internal fun statementNotificationId(transactionId: Long): Int =
        ID_STATEMENT_BASE + transactionId.mod(ID_RANGE).toInt()

    fun hasNotificationPermission(context: Context): Boolean =
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** False once the runtime permission is held or the OS will not show the prompt. */
    fun canRequestNotificationPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(
                    CHANNEL_DAILY,
                    "Daily summary",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "End-of-day summary of today's spends"
                },
                NotificationChannel(
                    CHANNEL_WEEKLY,
                    "Weekly summary",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "Weekly spend summary compared with the prior week"
                },
                NotificationChannel(
                    CHANNEL_REMINDERS,
                    "Bills & recurring reminders",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Upcoming bill and recurring payment alerts"
                },
            ),
        )
    }

    fun parseLaunchTarget(intent: Intent?): NotificationLaunchTarget? {
        intent ?: return null
        return launchTargetFromExtras(
            target = intent.getStringExtra(EXTRA_NOTIF_TARGET),
            startMs = intent.getLongExtra(EXTRA_NOTIF_START_MS, -1L),
            endMs = intent.getLongExtra(EXTRA_NOTIF_END_MS, -1L),
            itemId = intent.getLongExtra(EXTRA_NOTIF_ID, -1L),
        )
    }

    internal fun launchTargetFromExtras(
        target: String?,
        startMs: Long = -1L,
        endMs: Long = -1L,
        itemId: Long = -1L,
    ): NotificationLaunchTarget? = when (target) {
        TARGET_DAY ->
            if (startMs > 0L && endMs >= startMs) NotificationLaunchTarget.Day(startMs, endMs) else null

        TARGET_WEEK ->
            if (startMs > 0L && endMs >= startMs) NotificationLaunchTarget.Week(startMs, endMs) else null

        TARGET_BILL -> itemId.takeIf { it > 0L }?.let(NotificationLaunchTarget::Bill)
        TARGET_REMINDER -> itemId.takeIf { it > 0L }?.let(NotificationLaunchTarget::Reminder)
        TARGET_REMINDERS, TARGET_ALL -> NotificationLaunchTarget.Reminders
        TARGET_GMAIL -> NotificationLaunchTarget.Gmail
        TARGET_SCAN -> NotificationLaunchTarget.Scan
        TARGET_UPDATES -> NotificationLaunchTarget.Updates
        else -> null
    }

    internal fun launchExtras(target: NotificationLaunchTarget): NotificationLaunchExtras =
        when (target) {
            is NotificationLaunchTarget.Day -> NotificationLaunchExtras(
                target = TARGET_DAY,
                startMs = target.startMs,
                endMs = target.endInclusiveMs,
            )

            is NotificationLaunchTarget.Week -> NotificationLaunchExtras(
                target = TARGET_WEEK,
                startMs = target.startMs,
                endMs = target.endInclusiveMs,
            )

            is NotificationLaunchTarget.Bill -> NotificationLaunchExtras(
                target = TARGET_BILL,
                itemId = target.transactionId,
            )

            is NotificationLaunchTarget.Reminder -> NotificationLaunchExtras(
                target = TARGET_REMINDER,
                itemId = target.reminderId,
            )

            NotificationLaunchTarget.Reminders -> NotificationLaunchExtras(target = TARGET_REMINDERS)

            NotificationLaunchTarget.Gmail -> NotificationLaunchExtras(target = TARGET_GMAIL)

            NotificationLaunchTarget.Scan -> NotificationLaunchExtras(target = TARGET_SCAN)

            NotificationLaunchTarget.Updates -> NotificationLaunchExtras(target = TARGET_UPDATES)
        }

    fun parseDispatchKind(intent: Intent?): NotificationDispatchKind? = when (
        intent?.getStringExtra(EXTRA_DISPATCH_SUMMARY)?.lowercase(Locale.ROOT)
    ) {
        "daily" -> NotificationDispatchKind.DAILY
        "weekly" -> NotificationDispatchKind.WEEKLY
        "reminder" -> NotificationDispatchKind.REMINDER
        else -> null
    }

    fun clearLaunchExtras(intent: Intent?) {
        intent ?: return
        intent.removeExtra(EXTRA_NOTIF_TARGET)
        intent.removeExtra(EXTRA_NOTIF_START_MS)
        intent.removeExtra(EXTRA_NOTIF_END_MS)
        intent.removeExtra(EXTRA_NOTIF_ID)
        intent.removeExtra(EXTRA_DISPATCH_SUMMARY)
    }

    suspend fun evaluateAndDispatch(
        context: Context,
        forceKind: NotificationDispatchKind? = null,
        now: ZonedDateTime = ZonedDateTime.now(),
        slot: NotificationSlot? = null,
    ): Int {
        if (!hasNotificationPermission(context)) return 0
        ensureChannels(context)

        val dao = Graph.db.dao()
        val store = Graph.notifications
        val prefs = store.preferences.value
        val amountsHidden = Graph.scanner.amountsHidden.value
        val transactions = dao.allTransactionsOnce()
        val splitLinks = loadSplitTransactionLinks(Graph.db.splitDao())
        val businessKeys = businessAccountKeys(dao.accountProfilesOnce())
        val businessTxnIds = businessAccountTxnIds(transactions, businessKeys)
        val summaryTxns = notificationSummaryTxns(
            transactions = transactions,
            excludedTransactionIds = splitLinks.excludedTransactionIds,
            businessTxnIds = businessTxnIds,
        )
        val zone = now.zone

        var sentCount = 0

        // Daily summary (intentionally omits week-over-week comparison).
        val dailyDay = slotDayFor(NotificationDispatchKind.DAILY, slot, now)
        val dailyDue = dailySummaryDue(
            dailyEnabled = prefs.dailyEnabled,
            lastDailyEpochDay = store.lastDailyEpochDay(),
            dailyHour = prefs.dailyHour,
            slot = slot,
            now = now,
        )
        if (forceKind == NotificationDispatchKind.DAILY || (forceKind == null && dailyDue)) {
            val daily = NotificationSummaries.dailySummary(summaryTxns, dailyDay, zone)
            val dateLabel = formatShortDayMonth(daily.day)
            val copy = dailyCopy(
                transactionCount = daily.transactionCount,
                spentPaise = daily.spentPaise,
                topMerchant = daily.topMerchant,
                dateLabel = dateLabel,
                billAlertsToday = countBillAlertsOn(
                    transactions = transactions,
                    reviewRows = dao.pendingReviewOnce(),
                    day = daily.day,
                    zone = zone,
                ),
                amountsHidden = amountsHidden,
            )
            val posted = postNotification(
                context = context,
                channelId = CHANNEL_DAILY,
                notificationId = ID_DAILY,
                title = copy.title,
                body = copy.body,
                launchIntent = launchPendingIntent(
                    context = context,
                    target = NotificationLaunchTarget.Day(daily.startMs, daily.endInclusiveMs),
                    requestCode = ID_DAILY,
                ),
            )
            if (posted) {
                if (forceKind == null) store.markDailySent(dailyDay.toEpochDay())
                sentCount++
            }
        }

        // Reminder text says "today"/"tomorrow", so a late slot counts from the real day.
        val reminderDay = now.toLocalDate()
        val weekComparison = NotificationSummaries.weekComparison(summaryTxns, reminderDay, zone)

        // Weekly summary (includes comparison vs last week).
        val weeklyDay = slotDayFor(NotificationDispatchKind.WEEKLY, slot, now)
        val weekKey = weekKeyFor(weeklyDay)
        val weeklyDue = weeklySummaryDue(
            weeklyEnabled = prefs.weeklyEnabled,
            lastWeeklyKey = store.lastWeeklyKey(),
            weeklyDayOfWeek = prefs.weeklyDayOfWeek,
            weeklyHour = prefs.weeklyHour,
            slot = slot,
            now = now,
        )
        if (forceKind == NotificationDispatchKind.WEEKLY || (forceKind == null && weeklyDue)) {
            val weeklyComparison = NotificationSummaries.weekComparison(summaryTxns, weeklyDay, zone)
            val rangeLabel = "${formatShortDayMonth(weeklyComparison.thisWeekStart)} to ${formatShortDayMonth(weeklyComparison.thisWeekEnd)}"
            val copy = weeklyCopy(
                thisWeekSpentPaise = weeklyComparison.thisWeekSpentPaise,
                transactionCount = weeklyComparison.transactionCount,
                rangeLabel = rangeLabel,
                comparisonLine = NotificationSummaries.formatComparisonPhrase(weeklyComparison, ::formatInrPaise),
                amountsHidden = amountsHidden,
            )
            val posted = postNotification(
                context = context,
                channelId = CHANNEL_WEEKLY,
                notificationId = ID_WEEKLY,
                title = copy.title,
                body = copy.body,
                launchIntent = launchPendingIntent(
                    context = context,
                    target = NotificationLaunchTarget.Week(
                        weeklyComparison.thisWeekStartMs,
                        weeklyComparison.thisWeekEndInclusiveMs,
                    ),
                    requestCode = ID_WEEKLY,
                ),
            )
            if (posted) {
                if (forceKind == null) store.markWeeklySent(weekKey)
                sentCount++
            }
        }

        // Reminders (active recurring reminders + unpaid upcoming SMS bills, with weekly comparison).
        val reminderRunAllowed = forceKind == NotificationDispatchKind.REMINDER ||
            (forceKind == null && reminderRunDue(prefs.remindersEnabled, slot, now))
        if (reminderRunAllowed) {
            sentCount += dispatchReminders(
                context = context,
                dao = dao,
                store = store,
                transactions = transactions,
                weekComparison = weekComparison,
                today = reminderDay,
                zone = zone,
                amountsHidden = amountsHidden,
                isTest = forceKind == NotificationDispatchKind.REMINDER,
            )
        }

        return sentCount
    }

    private suspend fun dispatchReminders(
        context: Context,
        dao: TrackDao,
        store: NotificationSettingsStore,
        transactions: List<TransactionEntity>,
        weekComparison: WeekComparison,
        today: LocalDate,
        zone: ZoneId,
        amountsHidden: Boolean,
        isTest: Boolean,
    ): Int {
        var sentCount = 0
        val reminders = dao.recurringRemindersOnce().filter { it.enabled && !it.dismissed }
        val runPlan = planReminderRun(
            reminders = reminders,
            transactions = transactions,
            notifiedStatementKeys = store.notifiedStatementKeys(),
            today = today,
            zone = zone,
        )

        for (dispatch in runPlan.dueReminders) {
            val reminder = dispatch.reminder
            val plan = dispatch.plan

            if (!plan.shouldNotify) {
                // Already told the user this cycle is overdue; just roll the schedule forward.
                if (!isTest) {
                    dao.updateRecurringReminderSchedule(
                        id = reminder.id,
                        nextDueMs = plan.nextDueDate.atStartOfDay(zone).toInstant().toEpochMilli(),
                        lastNotifiedDueMs = reminder.lastNotifiedDueMs,
                    )
                }
                continue
            }

            val whenLabel = dueWord(plan.daysUntilDue, plan.dueDate)
            val copy = reminderCopy(
                biller = reminder.title,
                whenLabel = whenLabel,
                amountPaise = reminder.amountPaise,
                dueLine = "Expected ${formatInrPaise(reminder.amountPaise)}",
                dueLineHidden = "",
                weekComparison = weekComparison,
                amountsHidden = amountsHidden,
            )
            val posted = postNotification(
                context = context,
                channelId = CHANNEL_REMINDERS,
                notificationId = reminderNotificationId(reminder.id),
                title = copy.title,
                body = copy.body,
                launchIntent = launchPendingIntent(
                    context = context,
                    target = NotificationLaunchTarget.Reminder(reminder.id),
                    requestCode = reminderNotificationId(reminder.id),
                ),
            )
            if (posted) {
                if (!isTest) {
                    dao.updateRecurringReminderSchedule(
                        id = reminder.id,
                        nextDueMs = plan.nextDueDate.atStartOfDay(zone).toInstant().toEpochMilli(),
                        lastNotifiedDueMs = plan.notifiedDueMs,
                    )
                }
                sentCount++
            }
        }

        // Also check unpaid SMS statement/upcoming alerts due within the next 2 days.
        for (tx in runPlan.statementAlerts) {
            val dueDate = Instant.ofEpochMilli(tx.dateMs).atZone(zone).toLocalDate()
            val daysUntilDue = ChronoUnit.DAYS.between(today, dueDate)
            val label = tx.pos?.trim()?.takeIf { it.isNotEmpty() } ?: tx.entry
            val copy = statementCopy(
                biller = label,
                amountPaise = tx.amountPaise,
                dueDate = dueDate,
                daysUntilDue = daysUntilDue,
                weekComparison = weekComparison,
                amountsHidden = amountsHidden,
            )
            val notificationId = statementNotificationId(tx.id)
            val posted = postNotification(
                context = context,
                channelId = CHANNEL_REMINDERS,
                notificationId = notificationId,
                title = copy.title,
                body = copy.body,
                launchIntent = launchPendingIntent(
                    context = context,
                    target = NotificationLaunchTarget.Bill(tx.id),
                    requestCode = notificationId,
                ),
            )
            if (posted) {
                if (!isTest) store.markStatementNotified("${tx.smsFingerprint}@${tx.dateMs}")
                sentCount++
            }
        }

        if (isTest && sentCount == 0) {
            val sample = reminders.firstOrNull()
            val title = if (sample != null) {
                if (amountsHidden) "Payment reminder" else "${sample.title} (${formatInrPaise(sample.amountPaise)})"
            } else {
                "Bill and payment reminders"
            }
            val dueLine = if (sample != null) {
                "Next due ${formatShortDayMonth(Instant.ofEpochMilli(sample.nextDueMs).atZone(zone).toLocalDate())}"
            } else {
                "No upcoming payments due in the next 48 hours."
            }
            val posted = postNotification(
                context = context,
                channelId = CHANNEL_REMINDERS,
                notificationId = ID_REMINDER_TEST,
                title = title,
                body = dueLine,
                launchIntent = launchPendingIntent(
                    context = context,
                    target = sample?.let { NotificationLaunchTarget.Reminder(it.id) }
                        ?: NotificationLaunchTarget.Reminders,
                    requestCode = ID_REMINDER_TEST,
                ),
            )
            if (posted) sentCount++
        }

        return sentCount
    }

    private fun postNotification(
        context: Context,
        channelId: String,
        notificationId: Int,
        title: String,
        body: String,
        launchIntent: PendingIntent,
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!channelAllowsNotifications(manager.getNotificationChannel(channelId)?.importance)) return false
        val firstLine = body.lineSequence().firstOrNull().orEmpty()
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(LauncherIcon.notificationSmallIcon(context))
            .setContentTitle(title)
            .setContentText(firstLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(launchIntent)
            .setAutoCancel(true)
        builder.setVisibility(notificationVisibility())
        return try {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
            true
        } catch (_: SecurityException) {
            // Permission revoked concurrently; ignore cleanly.
            false
        }
    }

    /**
     * The one way notifications open MainActivity: a typed [target] is required, so a new
     * notification cannot compile without saying where its tap goes. [requestCode] must be
     * unique across callers, because Android ignores extras when comparing PendingIntents.
     */
    internal fun launchPendingIntent(
        context: Context,
        target: NotificationLaunchTarget,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            val extras = launchExtras(target)
            putExtra(EXTRA_NOTIF_TARGET, extras.target)
            extras.startMs?.let { putExtra(EXTRA_NOTIF_START_MS, it) }
            extras.endMs?.let { putExtra(EXTRA_NOTIF_END_MS, it) }
            extras.itemId?.let { putExtra(EXTRA_NOTIF_ID, it) }
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
