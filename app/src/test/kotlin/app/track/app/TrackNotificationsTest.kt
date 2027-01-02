package app.track.app

import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds
import app.track.core.parser.RecurringCadence
import app.track.core.parser.WeekComparison
import app.track.app.ui.isHomeBillAlertTransaction
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackNotificationsTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 8)

    private fun dueMs(date: LocalDate): Long = date.atStartOfDay(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        smsType: String = "statement",
        transactionCategory: String? = null,
        pos: String? = "Synthetic Biller",
        amountPaise: Long = 250_000L,
        dateMs: Long = dueMs(today),
        smsTimeMs: Long = dateMs,
        linkKind: String? = null,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-notification-$id",
        sender = "AD-SYNTHETIC-$id",
        body = "Fully synthetic notification fixture $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = smsTimeMs,
        smsType = smsType,
        pos = pos,
        transactionType = if (smsType == "statement") "card_bill" else "upi",
        transactionCategory = transactionCategory,
        patternUid = "synthetic-notification",
        entry = "Synthetic Biller",
        linkKind = linkKind,
    )

    private fun reminder(
        id: Long = 7L,
        merchantKey: String = requireNotNull(Categories.merchantKey("Synthetic Biller")),
        dueDate: LocalDate = today.plusDays(1),
        cadence: String = RecurringCadence.MONTHLY.name,
        remindDaysBefore: Int = 1,
    ) = RecurringReminderEntity(
        id = id,
        merchantKey = merchantKey,
        title = "Synthetic Biller",
        amountPaise = 250_000L,
        cadence = cadence,
        nextDueMs = dueMs(dueDate),
        remindDaysBefore = remindDaysBefore,
    )

    private val weekComparison = WeekComparison(
        thisWeekStart = LocalDate.of(2026, 12, 3),
        thisWeekEnd = LocalDate.of(2026, 12, 9),
        thisWeekStartMs = dueMs(LocalDate.of(2026, 12, 3)),
        thisWeekEndInclusiveMs = dueMs(LocalDate.of(2026, 12, 10)) - 1L,
        thisWeekSpentPaise = 250_000L,
        lastWeekSpentPaise = 200_000L,
        deltaPaise = 50_000L,
        percentChange = 25,
        transactionCount = 4,
    )

    @Test
    fun `reminder ids 256 apart do not share a notification`() {
        val first = TrackNotifications.reminderNotificationId(1L)
        val second = TrackNotifications.reminderNotificationId(257L)
        assertTrue(first != second, "ids 1 and 257 must not map to the same notification id")
    }

    @Test
    fun `reminder and statement id ranges never overlap`() {
        val reminderIds = (0L until 65_536L).map { TrackNotifications.reminderNotificationId(it) }.toSet()
        val statementIds = (0L until 65_536L).map { TrackNotifications.statementNotificationId(it) }.toSet()
        assertTrue(reminderIds.intersect(statementIds).isEmpty())
        assertTrue(TrackNotifications.reminderNotificationId(0L) !in setOf(TrackNotifications.ID_DAILY, TrackNotifications.ID_WEEKLY, TrackNotifications.ID_REMINDER_TEST))
        assertTrue(TrackNotifications.reminderNotificationId(65_536L) !in setOf(TrackNotifications.ID_DAILY, TrackNotifications.ID_WEEKLY, TrackNotifications.ID_REMINDER_TEST))
        assertTrue(TrackNotifications.statementNotificationId(0L) !in setOf(TrackNotifications.ID_DAILY, TrackNotifications.ID_WEEKLY, TrackNotifications.ID_REMINDER_TEST))
    }

    @Test
    fun `launch extras parse day and week ranges`() {
        assertEquals(
            NotificationLaunchTarget.Day(1_000L, 2_000L),
            TrackNotifications.launchTargetFromExtras(
                target = TrackNotifications.TARGET_DAY,
                startMs = 1_000L,
                endMs = 2_000L,
            ),
        )
        assertEquals(
            NotificationLaunchTarget.Week(3_000L, 4_000L),
            TrackNotifications.launchTargetFromExtras(
                target = TrackNotifications.TARGET_WEEK,
                startMs = 3_000L,
                endMs = 4_000L,
            ),
        )
        assertNull(
            TrackNotifications.launchTargetFromExtras(
                target = TrackNotifications.TARGET_DAY,
                startMs = 2_000L,
                endMs = 1_000L,
            ),
        )
    }

    @Test
    fun `launch extras require a positive bill or reminder id`() {
        assertEquals(
            NotificationLaunchTarget.Bill(42L),
            TrackNotifications.launchTargetFromExtras(
                target = TrackNotifications.TARGET_BILL,
                itemId = 42L,
            ),
        )
        assertEquals(
            NotificationLaunchTarget.Reminder(7L),
            TrackNotifications.launchTargetFromExtras(
                target = TrackNotifications.TARGET_REMINDER,
                itemId = 7L,
            ),
        )
        assertNull(
            TrackNotifications.launchTargetFromExtras(target = TrackNotifications.TARGET_BILL),
        )
        assertNull(
            TrackNotifications.launchTargetFromExtras(
                target = TrackNotifications.TARGET_REMINDER,
                itemId = 0L,
            ),
        )
    }

    @Test
    fun `legacy all target opens the reminders overview`() {
        assertEquals(
            NotificationLaunchTarget.Reminders,
            TrackNotifications.launchTargetFromExtras(target = TrackNotifications.TARGET_ALL),
        )
        assertEquals(
            NotificationLaunchTarget.Reminders,
            TrackNotifications.launchTargetFromExtras(target = TrackNotifications.TARGET_REMINDERS),
        )
        assertNull(TrackNotifications.launchTargetFromExtras(target = "synthetic-unknown-target"))
    }

    @Test
    fun `every notification kind carries its own launch target`() {
        val cases = listOf(
            NotificationLaunchTarget.Day(1_000L, 2_000L),
            NotificationLaunchTarget.Week(3_000L, 4_000L),
            NotificationLaunchTarget.Bill(42L),
            NotificationLaunchTarget.Reminder(7L),
            NotificationLaunchTarget.Reminders,
        )
        for (target in cases) {
            val extras = TrackNotifications.launchExtras(target)
            assertEquals(
                target,
                TrackNotifications.launchTargetFromExtras(
                    target = extras.target,
                    startMs = extras.startMs ?: -1L,
                    endMs = extras.endMs ?: -1L,
                    itemId = extras.itemId ?: -1L,
                ),
                "target $target must survive the intent round trip",
            )
        }
        assertEquals(
            NotificationLaunchExtras(TrackNotifications.TARGET_DAY, startMs = 1_000L, endMs = 2_000L),
            TrackNotifications.launchExtras(NotificationLaunchTarget.Day(1_000L, 2_000L)),
        )
        assertEquals(
            NotificationLaunchExtras(TrackNotifications.TARGET_BILL, itemId = 42L),
            TrackNotifications.launchExtras(NotificationLaunchTarget.Bill(42L)),
        )
        assertEquals(
            NotificationLaunchExtras(TrackNotifications.TARGET_REMINDER, itemId = 7L),
            TrackNotifications.launchExtras(NotificationLaunchTarget.Reminder(7L)),
        )
        assertEquals(
            NotificationLaunchExtras(TrackNotifications.TARGET_REMINDERS),
            TrackNotifications.launchExtras(NotificationLaunchTarget.Reminders),
        )
    }

    @Test
    fun `only current home bill rows resolve a bill notification to the bill detail`() {
        val statement = tx(id = 1L, smsType = "statement")
        val paidStatement = tx(id = 2L, smsType = "statement", linkKind = LinkKinds.BILL_SETTLED)
        val upcoming = tx(id = 3L, smsType = "transaction", transactionCategory = "upcoming")
        val settledUpcoming = tx(
            id = 4L,
            smsType = "transaction",
            transactionCategory = "upcoming",
            linkKind = LinkKinds.BILL_SETTLED,
        )
        val confirmation = tx(id = 5L, smsType = "statement", linkKind = LinkKinds.BILL_CONFIRMATION)
        val duplicate = tx(id = 6L, smsType = "statement", linkKind = LinkKinds.DUPLICATE_NOTICE)
        val duplicateUpcoming = tx(
            id = 8L,
            smsType = "transaction",
            transactionCategory = "upcoming",
            linkKind = LinkKinds.DUPLICATE_NOTICE,
        )
        val ordinarySpend = tx(id = 7L, smsType = "transaction")

        val targetIds = listOf(
            statement,
            paidStatement,
            upcoming,
            settledUpcoming,
            confirmation,
            duplicate,
            duplicateUpcoming,
            ordinarySpend,
        )
            .filter(::isHomeBillAlertTransaction)
            .mapTo(HashSet()) { it.id }

        assertEquals(setOf(1L, 2L, 3L), targetIds)
        assertEquals(
            NotificationDestination.BillDetail(1L),
            resolveNotificationTarget(NotificationLaunchTarget.Bill(1L), targetIds, emptySet()),
        )
        for (id in listOf(4L, 5L, 6L, 7L, 8L, 99L)) {
            assertEquals(
                NotificationDestination.RemindersOverview(BILL_UNAVAILABLE_MESSAGE),
                resolveNotificationTarget(NotificationLaunchTarget.Bill(id), targetIds, emptySet()),
                "bill $id must degrade to Reminders, never the ledger",
            )
        }
    }

    @Test
    fun `bill and reminder fallbacks never borrow each other's ids`() {
        assertEquals(
            NotificationDestination.RemindersOverview(BILL_UNAVAILABLE_MESSAGE),
            resolveNotificationTarget(
                NotificationLaunchTarget.Bill(7L),
                transactionIds = emptySet(),
                reminderIds = setOf(7L),
            ),
        )
        assertEquals(
            NotificationDestination.RemindersOverview(REMINDER_UNAVAILABLE_MESSAGE),
            resolveNotificationTarget(
                NotificationLaunchTarget.Reminder(7L),
                transactionIds = setOf(7L),
                reminderIds = emptySet(),
            ),
        )
    }

    @Test
    fun `missing item messages stay plain`() {
        assertEquals("This bill is no longer available", BILL_UNAVAILABLE_MESSAGE)
        assertEquals("This reminder is no longer available", REMINDER_UNAVAILABLE_MESSAGE)
    }

    @Test
    fun `bill notification opens the bill detail while the row exists`() {
        val target = NotificationLaunchTarget.Bill(42L)
        assertEquals(
            NotificationDestination.BillDetail(42L),
            resolveNotificationTarget(target, transactionIds = setOf(42L), reminderIds = emptySet()),
        )
        assertEquals(
            NotificationDestination.RemindersOverview(BILL_UNAVAILABLE_MESSAGE),
            resolveNotificationTarget(target, transactionIds = setOf(7L), reminderIds = emptySet()),
        )
    }

    @Test
    fun `deleted reminder falls back to the reminders overview`() {
        val target = NotificationLaunchTarget.Reminder(7L)
        assertEquals(
            NotificationDestination.ReminderFocus(7L),
            resolveNotificationTarget(target, transactionIds = emptySet(), reminderIds = setOf(7L)),
        )
        assertEquals(
            NotificationDestination.RemindersOverview(REMINDER_UNAVAILABLE_MESSAGE),
            resolveNotificationTarget(target, transactionIds = emptySet(), reminderIds = setOf(9L)),
        )
    }

    @Test
    fun `summary ranges and the overview never fall back to the ledger`() {
        assertEquals(
            NotificationDestination.LedgerRange(1_000L, 2_000L),
            resolveNotificationTarget(
                NotificationLaunchTarget.Day(1_000L, 2_000L),
                transactionIds = emptySet(),
                reminderIds = emptySet(),
            ),
        )
        assertEquals(
            NotificationDestination.LedgerRange(3_000L, 4_000L),
            resolveNotificationTarget(
                NotificationLaunchTarget.Week(3_000L, 4_000L),
                transactionIds = emptySet(),
                reminderIds = emptySet(),
            ),
        )
        assertEquals(
            NotificationDestination.RemindersOverview(),
            resolveNotificationTarget(
                NotificationLaunchTarget.Reminders,
                transactionIds = emptySet(),
                reminderIds = emptySet(),
            ),
        )
    }

    @Test
    fun `daily copy hides amounts and merchant when amounts are hidden`() {
        val copy = dailyCopy(
            transactionCount = 3,
            spentPaise = 125_000L,
            topMerchant = "Synthetic Grocer",
            dateLabel = "8 Dec",
            billAlertsToday = 0,
            amountsHidden = true,
        )
        assertFalse(copy.title.contains("₹"))
        assertFalse(copy.body.contains("₹"))
        assertFalse(copy.title.contains("Synthetic Grocer"))
        assertFalse(copy.body.contains("Synthetic Grocer"))
        assertTrue(copy.body.contains("3 spends"))
    }

    @Test
    fun `daily copy shows amount and merchant when amounts are visible`() {
        val copy = dailyCopy(
            transactionCount = 1,
            spentPaise = 125_000L,
            topMerchant = "Synthetic Grocer",
            dateLabel = "8 Dec",
            billAlertsToday = 0,
            amountsHidden = false,
        )
        assertEquals("Spent ₹1,250 today", copy.title)
        assertTrue(copy.body.contains("Synthetic Grocer"))
        assertTrue(copy.body.contains("1 spend, most spent at Synthetic Grocer"))
    }

    @Test
    fun `daily copy on a bill-only day does not claim nothing arrived`() {
        val none = dailyCopy(0, 0L, null, "8 Dec", billAlertsToday = 0, amountsHidden = false)
        assertEquals("No spends yet today", none.body)

        val one = dailyCopy(0, 0L, null, "8 Dec", billAlertsToday = 1, amountsHidden = false)
        assertEquals("No spends today. A bill alert arrived.", one.body)

        val two = dailyCopy(0, 0L, null, "8 Dec", billAlertsToday = 2, amountsHidden = false)
        assertTrue(two.body.contains("2 bill alerts arrived"))
    }

    @Test
    fun `daily copy counts a review-source bill alert today`() {
        val review = NeedsReviewEntity(
            id = 1L,
            smsFingerprint = "synthetic-review-bill-1",
            sender = "AD-SYNTHETIC-REVIEW",
            body = "Your synthetic electricity bill of Rs 1,200 is due on 20 Dec.",
            reason = "sender_no_pattern_match",
            smsTimeMs = dueMs(today) + 9L * 3_600_000L,
        )
        val yesterdayReview = review.copy(
            id = 2L,
            smsFingerprint = "synthetic-review-bill-2",
            smsTimeMs = dueMs(today.minusDays(1)) + 9L * 3_600_000L,
        )

        val billAlertsToday = countBillAlertsOn(
            transactions = emptyList(),
            reviewRows = listOf(review, yesterdayReview),
            day = today,
            zone = zone,
        )

        assertEquals(1, billAlertsToday)
        val copy = dailyCopy(
            transactionCount = 0,
            spentPaise = 0L,
            topMerchant = null,
            dateLabel = "8 Dec",
            billAlertsToday = billAlertsToday,
            amountsHidden = false,
        )
        assertNotEquals("No spends yet today", copy.body)
        assertEquals("No spends today. A bill alert arrived.", copy.body)
    }

    @Test
    fun `weekly copy hides every amount when amounts are hidden`() {
        val hidden = weeklyCopy(
            thisWeekSpentPaise = 250_000L,
            transactionCount = 4,
            rangeLabel = "3 Dec to 9 Dec",
            comparisonLine = "₹500 more than last week (+25%)",
            amountsHidden = true,
        )
        assertFalse(hidden.title.contains("₹"))
        assertFalse(hidden.body.contains("₹"))
        assertTrue(hidden.body.contains("4 spends"))

        val visible = weeklyCopy(
            thisWeekSpentPaise = 250_000L,
            transactionCount = 4,
            rangeLabel = "3 Dec to 9 Dec",
            comparisonLine = "₹500 more than last week (+25%)",
            amountsHidden = false,
        )
        assertEquals("Spent ₹2,500 this week", visible.title)
        assertTrue(visible.body.contains("₹500 more than last week"))
    }

    @Test
    fun `statement copy follows amounts visibility`() {
        val dueDate = today.plusDays(1)

        val hidden = statementCopy(
            biller = "Synthetic Biller",
            amountPaise = 250_000L,
            dueDate = dueDate,
            daysUntilDue = 1L,
            weekComparison = weekComparison,
            amountsHidden = true,
        )
        assertFalse(hidden.title.contains("Synthetic Biller"))
        assertFalse(hidden.title.contains("₹"))
        assertFalse(hidden.body.contains("Synthetic Biller"))
        assertFalse(hidden.body.contains("₹"))
        assertTrue(hidden.title.contains("due tomorrow"))
        assertTrue(hidden.body.contains("Bill due 9 Dec"))

        val visible = statementCopy(
            biller = "Synthetic Biller",
            amountPaise = 250_000L,
            dueDate = dueDate,
            daysUntilDue = 1L,
            weekComparison = weekComparison,
            amountsHidden = false,
        )
        assertTrue(visible.title.contains("Synthetic Biller"))
        assertTrue(visible.title.contains("₹2,500"))
        assertTrue(visible.body.contains("Bill due 9 Dec"))
    }

    @Test
    fun `statement alerts are planned only when due soon and not already notified`() {
        val dueToday = tx(id = 1L)
        val dueInTwoDays = tx(id = 2L, dateMs = dueMs(today.plusDays(2)))
        val dueInThreeDays = tx(id = 3L, dateMs = dueMs(today.plusDays(3)))
        val alreadyNotified = tx(id = 4L, dateMs = dueMs(today.plusDays(1)))
        val settled = tx(id = 5L, dateMs = dueMs(today.plusDays(1)), linkKind = LinkKinds.BILL_SETTLED)
        val ordinarySpend = tx(id = 6L, smsType = "transaction", dateMs = dueMs(today))

        val selected = selectDueStatementAlerts(
            transactions = listOf(
                dueToday,
                dueInTwoDays,
                dueInThreeDays,
                alreadyNotified,
                settled,
                ordinarySpend,
            ),
            notifiedStatementKeys = setOf("${alreadyNotified.smsFingerprint}@${alreadyNotified.dateMs}"),
            today = today,
            zone = zone,
        )

        assertEquals(listOf(1L, 2L), selected.map { it.id })
    }

    @Test
    fun `reminder copy drops biller and amount when amounts are hidden`() {
        val hidden = reminderCopy(
            biller = "Synthetic Biller",
            whenLabel = "due tomorrow",
            amountPaise = 99_900L,
            dueLine = "Expected ₹999",
            dueLineHidden = "",
            weekComparison = weekComparison,
            amountsHidden = true,
        )
        assertFalse(hidden.title.contains("Synthetic Biller"))
        assertFalse(hidden.title.contains("₹"))
        assertFalse(hidden.body.contains("Synthetic Biller"))
        assertFalse(hidden.body.contains("₹"))
        assertTrue(hidden.title.contains("due tomorrow"))

        val visible = reminderCopy(
            biller = "Synthetic Biller",
            whenLabel = "due tomorrow",
            amountPaise = 99_900L,
            dueLine = "Expected ₹999",
            dueLineHidden = "",
            weekComparison = weekComparison,
            amountsHidden = false,
        )
        assertTrue(visible.title.contains("Synthetic Biller"))
        assertTrue(visible.title.contains("₹999"))
        assertTrue(visible.body.contains("Expected ₹999"))
    }

    @Test
    fun `notifications stay private on the lock screen`() {
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, notificationVisibility())
    }

    @Test
    fun `due word covers overdue days`() {
        val thisYear = LocalDate.now().year
        assertEquals("was due 5 Dec", dueWord(-3L, LocalDate.of(thisYear, 12, 5)))
        assertEquals("due today", dueWord(0L, today))
        assertEquals("due tomorrow", dueWord(1L, today.plusDays(1)))
        assertEquals("due 20 Dec", dueWord(12L, LocalDate.of(thisYear, 12, 20)))
    }

    @Test
    fun `a due reminder is always planned even if the bill was paid`() {
        val plan = requireNotNull(
            planReminder(
                dueDate = today.plusDays(1),
                cadence = RecurringCadence.MONTHLY.name,
                today = today,
                remindDaysBefore = 1,
                lastNotifiedDueMs = 0L,
                zone = zone,
            ),
        )
        assertEquals(ReminderNotice.DUE, plan.notice)
        assertTrue(plan.shouldNotify)
        assertEquals(today.plusDays(1), plan.nextDueDate)
    }

    @Test
    fun `a due reminder is still planned when the bill already has a payment`() {
        val payment = tx(
            id = 11L,
            smsType = "transaction",
            pos = "Synthetic Biller",
            dateMs = dueMs(today.minusDays(1)),
            smsTimeMs = dueMs(today.minusDays(1)),
        )

        val dispatch = planReminderRun(
            reminders = listOf(reminder(dueDate = today.plusDays(1))),
            transactions = listOf(payment),
            notifiedStatementKeys = emptySet(),
            today = today,
            zone = zone,
        ).dueReminders.single()

        assertEquals(ReminderNotice.DUE, dispatch.plan.notice)
        assertTrue(dispatch.plan.shouldNotify)
    }

    @Test
    fun `an already notified reminder is not planned again`() {
        val due = today.plusDays(1)
        assertNull(
            planReminder(
                dueDate = due,
                cadence = RecurringCadence.MONTHLY.name,
                today = today,
                remindDaysBefore = 1,
                lastNotifiedDueMs = dueMs(due),
                zone = zone,
            ),
        )
    }

    @Test
    fun `an overdue reminder gets one notice and then rolls forward`() {
        val overdue = today.minusDays(3)
        val first = requireNotNull(
            planReminder(
                dueDate = overdue,
                cadence = RecurringCadence.MONTHLY.name,
                today = today,
                remindDaysBefore = 1,
                lastNotifiedDueMs = 0L,
                zone = zone,
            ),
        )
        assertEquals(ReminderNotice.OVERDUE, first.notice)
        assertTrue(first.shouldNotify)
        assertEquals(LocalDate.of(2027, 1, 5), first.nextDueDate)

        val repeat = requireNotNull(
            planReminder(
                dueDate = overdue,
                cadence = RecurringCadence.MONTHLY.name,
                today = today,
                remindDaysBefore = 1,
                lastNotifiedDueMs = dueMs(overdue),
                zone = zone,
            ),
        )
        assertEquals(ReminderNotice.OVERDUE, repeat.notice)
        assertFalse(repeat.shouldNotify)
        assertEquals(LocalDate.of(2027, 1, 5), repeat.nextDueDate)
    }

    @Test
    fun `an unknown cadence is notified once and never rolled forward`() {
        val overdue = today.minusDays(3)
        val first = requireNotNull(
            planReminder(
                dueDate = overdue,
                cadence = "fortnightly",
                today = today,
                remindDaysBefore = 1,
                lastNotifiedDueMs = 0L,
                zone = zone,
            ),
        )
        assertEquals(ReminderNotice.OVERDUE, first.notice)
        assertTrue(first.shouldNotify)
        assertEquals(overdue, first.nextDueDate)
        assertEquals(dueMs(overdue), first.notifiedDueMs)

        val repeat = requireNotNull(
            planReminder(
                dueDate = overdue,
                cadence = "fortnightly",
                today = today,
                remindDaysBefore = 1,
                lastNotifiedDueMs = first.notifiedDueMs,
                zone = zone,
            ),
        )
        assertEquals(ReminderNotice.OVERDUE, repeat.notice)
        assertFalse(repeat.shouldNotify)
        assertEquals(overdue, repeat.nextDueDate)
    }

    @Test
    fun `an overdue roll-forward past today does not notify again the same day`() {
        val overdue = today.minusDays(7)
        val first = requireNotNull(
            planReminder(
                dueDate = overdue,
                cadence = RecurringCadence.WEEKLY.name,
                today = today,
                remindDaysBefore = 1,
                lastNotifiedDueMs = 0L,
                zone = zone,
            ),
        )
        assertEquals(ReminderNotice.OVERDUE, first.notice)
        assertTrue(first.shouldNotify)
        assertEquals(today.plusDays(7), first.nextDueDate)
        assertNull(
            planReminder(
                dueDate = first.nextDueDate,
                cadence = RecurringCadence.WEEKLY.name,
                today = today,
                remindDaysBefore = 1,
                lastNotifiedDueMs = first.notifiedDueMs,
                zone = zone,
            ),
        )
    }

    @Test
    fun `a slot deferred past midnight still plans its day and week`() {
        val slotDay = LocalDate.of(2026, 12, 13)
        val afterMidnight = ZonedDateTime.of(2026, 12, 14, 0, 30, 0, 0, zone)
        val dailySlot = NotificationSlot(NotificationDispatchKind.DAILY, slotDay)
        assertTrue(
            dailySummaryDue(
                dailyEnabled = true,
                lastDailyEpochDay = slotDay.minusDays(1).toEpochDay(),
                dailyHour = 21,
                slot = dailySlot,
                now = afterMidnight,
            ),
        )
        assertEquals(slotDay, slotDayFor(NotificationDispatchKind.DAILY, dailySlot, afterMidnight))
        assertFalse(
            dailySummaryDue(
                dailyEnabled = true,
                lastDailyEpochDay = slotDay.toEpochDay(),
                dailyHour = 21,
                slot = dailySlot,
                now = afterMidnight,
            ),
        )
        assertFalse(
            dailySummaryDue(
                dailyEnabled = true,
                lastDailyEpochDay = slotDay.minusDays(1).toEpochDay(),
                dailyHour = 21,
                slot = null,
                now = afterMidnight,
            ),
        )

        val weeklySlot = NotificationSlot(NotificationDispatchKind.WEEKLY, slotDay)
        val sunday = DayOfWeek.SUNDAY.value
        assertTrue(
            weeklySummaryDue(
                weeklyEnabled = true,
                lastWeeklyKey = weekKeyFor(slotDay.minusDays(7)),
                weeklyDayOfWeek = sunday,
                weeklyHour = 20,
                slot = weeklySlot,
                now = afterMidnight,
            ),
        )
        assertEquals(slotDay, slotDayFor(NotificationDispatchKind.WEEKLY, weeklySlot, afterMidnight))
        assertFalse(
            weeklySummaryDue(
                weeklyEnabled = true,
                lastWeeklyKey = weekKeyFor(slotDay.minusDays(7)),
                weeklyDayOfWeek = sunday,
                weeklyHour = 20,
                slot = null,
                now = afterMidnight,
            ),
        )

        val reminderSlot = NotificationSlot(NotificationDispatchKind.REMINDER, slotDay)
        assertTrue(reminderRunDue(true, reminderSlot, afterMidnight))
        assertFalse(reminderRunDue(true, null, afterMidnight))
        assertEquals(slotDay, slotDayFor(NotificationDispatchKind.REMINDER, reminderSlot, afterMidnight))
        assertEquals(reminderSlot, notificationSlot("REMINDER", slotDay.toEpochDay()))
        assertNull(notificationSlot("unknown", slotDay.toEpochDay()))
    }

    @Test
    fun `disabled notification channels are not treated as delivered`() {
        assertFalse(channelAllowsNotifications(null))
        assertFalse(channelAllowsNotifications(NotificationManager.IMPORTANCE_NONE))
        assertTrue(channelAllowsNotifications(NotificationManager.IMPORTANCE_MIN))
        assertTrue(channelAllowsNotifications(NotificationManager.IMPORTANCE_DEFAULT))
        assertTrue(channelAllowsNotifications(NotificationManager.IMPORTANCE_HIGH))
    }

    @Test
    fun `next cycle date follows the cadence`() {
        assertEquals(
            LocalDate.of(2026, 12, 11),
            nextCycleDate(LocalDate.of(2026, 11, 20), RecurringCadence.WEEKLY.name, today),
        )
        assertEquals(
            LocalDate.of(2026, 2, 28),
            nextCycleDate(LocalDate.of(2026, 1, 31), RecurringCadence.MONTHLY.name, LocalDate.of(2026, 2, 27)),
        )
        assertNull(nextCycleDate(LocalDate.of(2026, 11, 20), "fortnightly", today))
    }

    @Test
    fun `cadence labels do not guess for unknown values`() {
        assertEquals(RecurringCadence.WEEKLY, parseRecurringCadence("weekly"))
        assertEquals(RecurringCadence.MONTHLY, parseRecurringCadence("MONTHLY"))
        assertNull(parseRecurringCadence("fortnightly"))
        assertEquals("Weekly", cadenceLabel("WEEKLY"))
        assertEquals("Monthly", cadenceLabel("monthly"))
        assertEquals("fortnightly", cadenceLabel("fortnightly"))
        assertEquals("Custom", cadenceLabel("  "))
    }

    @Test
    fun `next slot time is exact`() {
        val now = ZonedDateTime.of(2026, 12, 8, 10, 0, 0, 0, zone)
        assertEquals(11L * 3_600_000L, millisUntilNext(21, null, now))
        assertEquals(23L * 3_600_000L, millisUntilNext(9, null, now))
        assertEquals(130L * 3_600_000L, millisUntilNext(20, 7, now))
        assertEquals(167L * 3_600_000L, millisUntilNext(9, 2, now))

        val halfPast = ZonedDateTime.of(2026, 12, 8, 10, 30, 0, 0, zone)
        assertEquals(23L * 3_600_000L + 30L * 60_000L, millisUntilNext(10, null, halfPast))
    }
}
