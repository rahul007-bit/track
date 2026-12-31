package app.track.app

import app.track.app.ota.OtaNotifications
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Every notification the app can post, and where its tap must land:
 * TrackNotifications (daily, weekly, reminder, statement bill, reminder test fallback),
 * Gmail reconnect, scan progress, OTA update, split group activity, split invites and
 * the split background-sync foreground notice. A new poster must join this table (and
 * use TrackNotifications.launchPendingIntent or splitPendingIntent, which require a target).
 */
class NotificationTargetsTest {

    private data class Case(
        val name: String,
        val target: NotificationLaunchTarget,
        val expected: NotificationDestination,
        val transactionIds: Set<Long> = emptySet(),
        val reminderIds: Set<Long> = emptySet(),
    )

    private val cases = listOf(
        Case("daily summary", NotificationLaunchTarget.Day(1_000L, 2_000L), NotificationDestination.LedgerRange(1_000L, 2_000L)),
        Case("weekly summary", NotificationLaunchTarget.Week(3_000L, 4_000L), NotificationDestination.LedgerRange(3_000L, 4_000L)),
        Case(
            "statement bill",
            NotificationLaunchTarget.Bill(42L),
            NotificationDestination.BillDetail(42L),
            transactionIds = setOf(42L),
        ),
        Case(
            "statement bill gone",
            NotificationLaunchTarget.Bill(42L),
            NotificationDestination.RemindersOverview(BILL_UNAVAILABLE_MESSAGE),
        ),
        Case(
            "recurring reminder",
            NotificationLaunchTarget.Reminder(7L),
            NotificationDestination.ReminderFocus(7L),
            reminderIds = setOf(7L),
        ),
        Case(
            "recurring reminder gone",
            NotificationLaunchTarget.Reminder(7L),
            NotificationDestination.RemindersOverview(REMINDER_UNAVAILABLE_MESSAGE),
        ),
        Case("reminders overview (test fallback)", NotificationLaunchTarget.Reminders, NotificationDestination.RemindersOverview()),
        Case("gmail needs reconnect", NotificationLaunchTarget.Gmail, NotificationDestination.GmailSettings),
        Case("scanning sms", NotificationLaunchTarget.Scan, NotificationDestination.ScanSettings),
        Case("ota update available", NotificationLaunchTarget.Updates, NotificationDestination.UpdatesSettings),
    )

    @Test
    fun `every notification target round-trips through extras to its destination`() {
        for (case in cases) {
            val extras = TrackNotifications.launchExtras(case.target)
            val parsed = TrackNotifications.launchTargetFromExtras(
                target = extras.target,
                startMs = extras.startMs ?: -1L,
                endMs = extras.endMs ?: -1L,
                itemId = extras.itemId ?: -1L,
            )
            assertEquals(case.target, parsed, "${case.name}: extras must parse back to the target")
            assertEquals(
                case.expected,
                resolveNotificationTarget(parsed!!, case.transactionIds, case.reminderIds),
                "${case.name}: tap must resolve to the expected destination",
            )
        }
    }

    @Test
    fun `every notification target survives save and restore`() {
        for (case in cases) {
            assertEquals(
                case.target,
                decodeNotificationLaunchTarget(encodeNotificationLaunchTarget(case.target)),
                "${case.name}: saved target must restore exactly",
            )
        }
        assertNull(encodeNotificationLaunchTarget(null))
        assertNull(decodeNotificationLaunchTarget(null))
        assertNull(decodeNotificationLaunchTarget(encodeNotificationLaunchTarget(null)))
    }

    @Test
    fun `saved target decoding rejects malformed values`() {
        for (value in listOf("", "bogus", "day", "day:1", "day:5:4", "day:0:4", "day:a:b", "bill:0", "bill:-1", "reminder:", "gmail:extra", "scan:1", "updates:x")) {
            assertNull(decodeNotificationLaunchTarget(value), "value '$value' must not decode to a target")
        }
    }

    @Test
    fun `gmail reconnect copy says tap to reconnect`() {
        assertEquals("Gmail needs reconnecting", GmailNotifications.TITLE_RECONNECT)
        assertEquals(
            "Tap to reconnect synthetic@example.com.",
            GmailNotifications.reconnectBody("synthetic@example.com"),
        )
    }

    @Test
    fun `gmail cancel covers the new and legacy ids`() {
        val ids = GmailNotifications.gmailNotificationIds("synthetic@example.com")
        assertEquals(
            listOf(
                GmailNotifications.notificationId("synthetic@example.com"),
                GmailNotifications.legacyNotificationId("synthetic@example.com"),
            ),
            ids,
        )
        assertTrue(ids[0] in GmailNotifications.ID_BASE until GmailNotifications.ID_BASE + GmailNotifications.ID_RANGE)
        assertTrue(ids[1] in GmailNotifications.ID_LEGACY_BASE until GmailNotifications.ID_LEGACY_BASE + GmailNotifications.ID_RANGE)
    }

    @Test
    fun `split notifications carry their own typed targets`() {
        assertEquals(SplitNotificationTarget.Group("g1"), splitNotificationTarget("g1", openHome = false))
        assertEquals(SplitNotificationTarget.Home, splitNotificationTarget(null, openHome = true))
        assertNull(splitNotificationTarget(null, openHome = false))
        assertNull(splitNotificationTarget(" ", openHome = false))
    }

    @Test
    fun `notification id and request-code ranges never overlap`() {
        // Request codes reuse the notification id for every poster, so one disjoint
        // set of ranges proves both ids and request codes are unique across posters.
        val ranges = listOf(
            "daily" to (TrackNotifications.ID_DAILY..TrackNotifications.ID_DAILY),
            "weekly" to (TrackNotifications.ID_WEEKLY..TrackNotifications.ID_WEEKLY),
            "ota update" to (OtaNotifications.ID_UPDATE..OtaNotifications.ID_UPDATE),
            "scan progress" to (ScanNotifications.NOTIFICATION_ID..ScanNotifications.NOTIFICATION_ID),
            "gmail reconnect" to (GmailNotifications.ID_BASE until GmailNotifications.ID_BASE + GmailNotifications.ID_RANGE),
            "reminders" to (TrackNotifications.ID_REMINDER_BASE until TrackNotifications.ID_REMINDER_BASE + TrackNotifications.ID_RANGE.toInt()),
            "statements" to (TrackNotifications.ID_STATEMENT_BASE until TrackNotifications.ID_STATEMENT_BASE + TrackNotifications.ID_RANGE.toInt()),
            "reminder test" to (TrackNotifications.ID_REMINDER_TEST..TrackNotifications.ID_REMINDER_TEST),
            "split push foreground" to (SplitPushNotifications.NOTIFICATION_ID..SplitPushNotifications.NOTIFICATION_ID),
            "split invites" to (SplitNotifications.INVITE_NOTIFICATION_ID..SplitNotifications.INVITE_NOTIFICATION_ID),
            "split groups" to (SplitNotifications.GROUP_NOTIFICATION_BASE until SplitNotifications.GROUP_NOTIFICATION_BASE + SplitNotifications.GROUP_NOTIFICATION_RANGE),
        )
        val seen = HashMap<Int, String>()
        for ((name, range) in ranges) {
            for (id in range) {
                val previous = seen.put(id, name)
                assertTrue(previous == null, "notification id $id is used by both '$previous' and '$name'")
            }
        }
        // The legacy gmail range is cancel-only now; its one overlap with live ranges
        // is the pre-existing clash at the OTA id, which cancelling may clear.
        val legacyRange = GmailNotifications.ID_LEGACY_BASE until GmailNotifications.ID_LEGACY_BASE + GmailNotifications.ID_RANGE
        val legacyOverlaps = ranges.flatMap { (_, range) -> range.filter { it in legacyRange } }
        assertEquals(listOf(OtaNotifications.ID_UPDATE), legacyOverlaps)
        // Sampled posters land inside their own declared range.
        assertTrue(GmailNotifications.notificationId("a@example.com") in ranges[4].second)
        assertTrue(TrackNotifications.reminderNotificationId(1L) in ranges[5].second)
        assertTrue(TrackNotifications.statementNotificationId(1L) in ranges[6].second)
        assertTrue(SplitNotifications.groupNotificationId("g1") in ranges[10].second)
    }
}
