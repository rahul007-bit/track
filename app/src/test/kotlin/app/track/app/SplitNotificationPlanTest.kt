package app.track.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplitNotificationPlanTest {

    private val members = mapOf(
        "m1" to "Bala",
        "m2" to "Amit",
    )

    private fun event(
        seq: Long = 1,
        atMs: Long = 1_000,
        actor: String? = "m1",
        action: String = SplitActivityActions.ADDED,
        kind: String = SplitKinds.EXPENSE,
        recordId: String = "e1",
        name: String? = null,
        title: String? = null,
        amountPaise: Long? = null,
    ) = SplitActivityEvent(
        seq = seq,
        atMs = atMs,
        actorMemberId = actor,
        action = action,
        kind = kind,
        recordId = recordId,
        name = name,
        title = title,
        amountPaise = amountPaise,
    )

    @Test
    fun `activity lines name the actor and item without amounts`() {
        val added = event(title = "Taxi", amountPaise = 48_000)
        assertEquals("Bala added Taxi in Goa trip", splitActivityNotificationLine(added, "Goa trip", members))
        assertEquals("Bala changed Taxi in Goa trip", splitActivityNotificationLine(
            event(action = SplitActivityActions.EDITED, title = "Taxi"),
            "Goa trip",
            members,
        ))
        assertEquals("Bala deleted Taxi in Goa trip", splitActivityNotificationLine(
            event(action = SplitActivityActions.DELETED, title = "Taxi"),
            "Goa trip",
            members,
        ))
        assertEquals("Bala recorded a payment in Goa trip", splitActivityNotificationLine(
            event(kind = SplitKinds.PAYMENT, recordId = "p1", amountPaise = 30_000),
            "Goa trip",
            members,
        ))
        assertEquals("Bala joined Goa trip", splitActivityNotificationLine(
            event(kind = SplitKinds.MEMBER, recordId = "m1", action = SplitActivityActions.JOINED, name = "Bala"),
            "Goa trip",
            members,
        ))
        assertEquals("Amit left Goa trip", splitActivityNotificationLine(
            event(actor = "m2", kind = SplitKinds.MEMBER, recordId = "m2", action = SplitActivityActions.LEFT, name = "Amit"),
            "Goa trip",
            members,
        ))
        for (line in listOf(
            splitActivityNotificationLine(added, "Goa trip", members),
            splitActivityNotificationLine(event(kind = SplitKinds.PAYMENT, recordId = "p1", amountPaise = 30_000), "Goa trip", members),
        )) {
            assertNotNull(line)
            assertFalse("₹" in line || "48000" in line || "30000" in line || "Paise" in line)
        }
    }

    @Test
    fun `one-to-one lines leave out the group name`() {
        assertEquals("Bala added Taxi", splitActivityNotificationLine(event(title = "Taxi"), "", members))
        assertEquals("Bala added Taxi", splitActivityNotificationLine(event(title = "Taxi"), "   ", members))
        assertEquals("Bala added an expense", splitActivityNotificationLine(event(title = " "), "", members))
        assertEquals("Bala recorded a payment", splitActivityNotificationLine(
            event(kind = SplitKinds.PAYMENT, recordId = "p1"),
            "",
            members,
        ))
        assertEquals("Bala joined", splitActivityNotificationLine(
            event(kind = SplitKinds.MEMBER, recordId = "m1", action = SplitActivityActions.JOINED, name = "Bala"),
            "",
            members,
        ))
        assertEquals("Bala left", splitActivityNotificationLine(
            event(kind = SplitKinds.MEMBER, recordId = "m1", action = SplitActivityActions.LEFT, name = "Bala"),
            "",
            members,
        ))
    }

    @Test
    fun `unsupported or anonymous events produce no line`() {
        assertNull(splitActivityNotificationLine(event(actor = null, title = "Taxi"), "Goa trip", members))
        assertNull(splitActivityNotificationLine(event(kind = SplitKinds.GROUP, title = null), "Goa trip", members))
        assertNull(splitActivityNotificationLine(
            event(kind = SplitKinds.MEMBER, recordId = "m2", action = SplitActivityActions.ADDED, name = "Amit"),
            "Goa trip",
            members,
        ))
        assertEquals("Bala removed Amit from Goa trip", splitActivityNotificationLine(
            event(kind = SplitKinds.MEMBER, recordId = "m2", action = SplitActivityActions.REMOVED, name = "Amit"),
            "Goa trip",
            members,
        ))
    }

    @Test
    fun `own old and already notified events are skipped`() {
        val now = 10L * 24L * 60L * 60L * 1000L
        assertFalse(shouldNotifySplitActivityEvent(event(actor = "m1"), meMemberId = "m1", nowMs = now))
        assertTrue(shouldNotifySplitActivityEvent(event(actor = "m1", atMs = now), meMemberId = "m2", nowMs = now))
        assertFalse(shouldNotifySplitActivityEvent(
            event(actor = "m1", atMs = now - SPLIT_NOTICE_MAX_AGE_MS - 1L),
            meMemberId = "m2",
            nowMs = now,
        ))
        assertTrue(shouldNotifySplitActivityEvent(
            event(actor = "m1", atMs = now - SPLIT_NOTICE_MAX_AGE_MS),
            meMemberId = "m2",
            nowMs = now,
        ))
        assertFalse(shouldNotifySplitActivityEvent(event(actor = null), meMemberId = "m2", nowMs = now))

        val plan = planSplitActivityNotifications(
            groupId = "g1",
            groupName = "Goa trip",
            meMemberId = "m2",
            events = listOf(
                event(seq = 1, atMs = now, title = "Taxi", actor = "m1"),
                event(seq = 2, atMs = now, title = "Cab", actor = "m2"),
                event(seq = 3, atMs = now - SPLIT_NOTICE_MAX_AGE_MS - 5L, title = "Metro", actor = "m1"),
                event(seq = 4, atMs = now, title = "Bus", actor = "m1"),
            ),
            memberNames = members,
            nowMs = now,
            alreadyNotified = setOf("g1:4"),
            notify = true,
        )
        assertEquals(listOf("g1:1"), plan.keys)
        assertEquals(listOf("Bala added Taxi in Goa trip"), plan.notice?.lines)
        assertEquals("g1", plan.notice?.groupId)
    }

    @Test
    fun `first pull plans nothing`() {
        val plan = planSplitActivityNotifications(
            groupId = "g1",
            groupName = "Goa trip",
            meMemberId = "m2",
            events = listOf(event(seq = 5, title = "Taxi", actor = "m1")),
            memberNames = members,
            nowMs = 1_000,
            alreadyNotified = emptySet(),
            notify = false,
        )
        assertTrue(plan.keys.isEmpty())
        assertNull(plan.notice)
    }

    @Test
    fun `notification copy stays quiet and groups lines`() {
        val single = splitGroupNotificationCopy("Goa trip", listOf("Bala added Taxi in Goa trip"))
        assertEquals("Shared groups", single.title)
        assertEquals("Bala added Taxi in Goa trip", single.text)

        val several = splitGroupNotificationCopy(
            "Goa trip",
            listOf("Bala added Taxi in Goa trip", "Bala recorded a payment in Goa trip"),
        )
        assertEquals("2 changes in Goa trip", several.text)
        assertEquals(2, several.lines.size)
        assertEquals("2 changes", splitGroupNotificationCopy("", several.lines).text)

        val invite = SplitPhoneInvite("i1", "Goa trip", "Rahul", 3, 1_000)
        val invitesCopy = splitInviteNotificationCopy(listOf(invite))
        assertEquals("Shared groups", invitesCopy.title)
        assertEquals("Rahul invited you to Goa trip", invitesCopy.text)
        assertEquals(
            "2 invites waiting",
            splitInviteNotificationCopy(listOf(invite, invite.copy(id = "i2"))).text,
        )
        assertTrue((several.lines + several.text + several.title + invitesCopy.text)
            .none { "₹" in it || "Paise" in it || "paise" in it })
    }

    @Test
    fun `notification ids and launch targets are stable`() {
        val id = SplitNotifications.groupNotificationId("group-1")
        assertTrue(SplitNotifications.isGroupNotificationId(id))
        assertFalse(SplitNotifications.isGroupNotificationId(SplitNotifications.INVITE_NOTIFICATION_ID))
        assertEquals(id, SplitNotifications.groupNotificationId("group-1"))
        assertEquals(SplitNotificationTarget.Group("g1"), splitNotificationTarget("g1", openHome = false))
        assertEquals(SplitNotificationTarget.Home, splitNotificationTarget(null, openHome = true))
        assertNull(splitNotificationTarget(null, openHome = false))
        assertNull(splitNotificationTarget(" ", openHome = false))
    }
}
