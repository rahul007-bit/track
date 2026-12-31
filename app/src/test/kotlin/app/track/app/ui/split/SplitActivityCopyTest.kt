package app.track.app.ui.split

import app.track.app.SplitActivityActions
import app.track.app.SplitActivityEntity
import app.track.app.SplitGroupEntity
import app.track.app.SplitKinds
import app.track.app.SplitMemberEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SplitActivityCopyTest {
    private val me = "m-me"
    private val bala = "m-bala"
    private val amit = "m-amit"
    private val priya = "m-priya"
    private val names = mapOf(
        me to "Aarav",
        bala to "Bala",
        amit to "Amit",
        priya to "Priya",
    )
    private val dayMs = Instant.parse("2026-12-14T14:14:00Z").toEpochMilli()

    private fun event(
        id: Long = 1,
        groupId: String = "g1",
        atMs: Long = dayMs,
        actor: String? = bala,
        action: String,
        kind: String,
        recordId: String = "r1",
        text: String? = null,
        previousText: String? = null,
        amountPaise: Long? = null,
        previousAmountPaise: Long? = null,
        memberIds: String = "",
        fromId: String? = null,
        toId: String? = null,
        changed: String = "",
        serverSeq: Long? = null,
    ) = SplitActivityEntity(
        id = id,
        groupId = groupId,
        serverSeq = serverSeq,
        atMs = atMs,
        actorMemberId = actor,
        action = action,
        kind = kind,
        recordId = recordId,
        text = text,
        previousText = previousText,
        amountPaise = amountPaise,
        previousAmountPaise = previousAmountPaise,
        memberIds = memberIds,
        fromId = fromId,
        toId = toId,
        changed = changed,
    )

    private fun sentence(event: SplitActivityEntity, meId: String? = me): String =
        splitActivitySentence(event, names, meId)

    @Test
    fun `expense sentences match the plain examples`() {
        assertEquals(
            "Bala added Taxi, ₹300",
            sentence(event(action = SplitActivityActions.ADDED, kind = SplitKinds.EXPENSE, text = "Taxi", amountPaise = 30_000)),
        )
        assertEquals(
            "You added Taxi, ₹300",
            sentence(event(actor = me, action = SplitActivityActions.ADDED, kind = SplitKinds.EXPENSE, text = "Taxi", amountPaise = 30_000)),
        )
        assertEquals(
            "Taxi, ₹300 was added",
            sentence(event(actor = null, action = SplitActivityActions.ADDED, kind = SplitKinds.EXPENSE, text = "Taxi", amountPaise = 30_000)),
        )
        assertEquals(
            "You changed Taxi from ₹300 to ₹350",
            sentence(
                event(
                    actor = me,
                    action = SplitActivityActions.EDITED,
                    kind = SplitKinds.EXPENSE,
                    text = "Taxi",
                    amountPaise = 35_000,
                    previousAmountPaise = 30_000,
                    changed = "amount",
                ),
            ),
        )
        assertEquals(
            "Bala renamed Taxi to Airport taxi",
            sentence(
                event(
                    action = SplitActivityActions.EDITED,
                    kind = SplitKinds.EXPENSE,
                    text = "Airport taxi",
                    previousText = "Taxi",
                    amountPaise = 35_000,
                    changed = "title",
                ),
            ),
        )
        assertEquals(
            "Bala changed how Taxi is split",
            sentence(
                event(
                    action = SplitActivityActions.EDITED,
                    kind = SplitKinds.EXPENSE,
                    text = "Taxi",
                    amountPaise = 30_000,
                    changed = "split",
                ),
            ),
        )
        assertEquals(
            "You deleted Taxi, ₹300",
            sentence(
                event(
                    actor = me,
                    action = SplitActivityActions.DELETED,
                    kind = SplitKinds.EXPENSE,
                    text = "Taxi",
                    amountPaise = 30_000,
                ),
            ),
        )
    }

    @Test
    fun `expense edit variants and multi changes stay short`() {
        assertEquals(
            "You changed who paid for Taxi",
            sentence(event(actor = me, action = SplitActivityActions.EDITED, kind = SplitKinds.EXPENSE, text = "Taxi", amountPaise = 30_000, changed = "payers")),
        )
        assertEquals(
            "Bala changed the date for Taxi",
            sentence(event(action = SplitActivityActions.EDITED, kind = SplitKinds.EXPENSE, text = "Taxi", amountPaise = 30_000, changed = "date")),
        )
        assertEquals(
            "You changed who's in Taxi",
            sentence(event(actor = me, action = SplitActivityActions.EDITED, kind = SplitKinds.EXPENSE, text = "Taxi", amountPaise = 30_000, changed = "people")),
        )
        assertEquals(
            "You changed the name, amount and split of Taxi, now ₹350",
            sentence(
                event(
                    actor = me,
                    action = SplitActivityActions.EDITED,
                    kind = SplitKinds.EXPENSE,
                    text = "Taxi",
                    previousText = "Cab",
                    amountPaise = 35_000,
                    previousAmountPaise = 30_000,
                    changed = "title,amount,split",
                ),
            ),
        )
        assertEquals(
            "Bala changed the name and split of Taxi",
            sentence(
                event(
                    action = SplitActivityActions.EDITED,
                    kind = SplitKinds.EXPENSE,
                    text = "Taxi",
                    amountPaise = 30_000,
                    changed = "title,split",
                ),
            ),
        )
        assertEquals(
            "Taxi changed from ₹300 to ₹350",
            sentence(
                event(
                    actor = null,
                    action = SplitActivityActions.EDITED,
                    kind = SplitKinds.EXPENSE,
                    text = "Taxi",
                    amountPaise = 35_000,
                    previousAmountPaise = 30_000,
                    changed = "amount",
                ),
            ),
        )
        assertEquals(
            "Taxi was deleted",
            sentence(event(actor = null, action = SplitActivityActions.DELETED, kind = SplitKinds.EXPENSE, text = "Taxi")),
        )
    }

    @Test
    fun `payment sentences cover both sides and a third person`() {
        assertEquals(
            "You paid Bala ₹500",
            sentence(
                event(
                    actor = me,
                    action = SplitActivityActions.ADDED,
                    kind = SplitKinds.PAYMENT,
                    fromId = me,
                    toId = bala,
                    amountPaise = 50_000,
                ),
            ),
        )
        assertEquals(
            "Bala paid you ₹500",
            sentence(
                event(
                    actor = bala,
                    action = SplitActivityActions.ADDED,
                    kind = SplitKinds.PAYMENT,
                    fromId = bala,
                    toId = me,
                    amountPaise = 50_000,
                ),
            ),
        )
        assertEquals(
            "Amit recorded that Bala paid you ₹500",
            sentence(
                event(
                    actor = amit,
                    action = SplitActivityActions.ADDED,
                    kind = SplitKinds.PAYMENT,
                    fromId = bala,
                    toId = me,
                    amountPaise = 50_000,
                ),
            ),
        )
        assertEquals(
            "You recorded that Bala paid Priya ₹500",
            sentence(
                event(
                    actor = me,
                    action = SplitActivityActions.ADDED,
                    kind = SplitKinds.PAYMENT,
                    fromId = bala,
                    toId = priya,
                    amountPaise = 50_000,
                ),
            ),
        )
        assertEquals(
            "You removed a ₹500 payment to Bala",
            sentence(
                event(
                    actor = me,
                    action = SplitActivityActions.DELETED,
                    kind = SplitKinds.PAYMENT,
                    fromId = me,
                    toId = bala,
                    amountPaise = 50_000,
                ),
            ),
        )
        assertEquals(
            "Bala removed a ₹500 payment to you",
            sentence(
                event(
                    actor = bala,
                    action = SplitActivityActions.DELETED,
                    kind = SplitKinds.PAYMENT,
                    fromId = bala,
                    toId = me,
                    amountPaise = 50_000,
                ),
            ),
        )
        assertEquals(
            "You removed a ₹500 payment from Bala",
            sentence(
                event(
                    actor = me,
                    action = SplitActivityActions.DELETED,
                    kind = SplitKinds.PAYMENT,
                    fromId = bala,
                    toId = me,
                    amountPaise = 50_000,
                ),
            ),
        )
        assertEquals(
            "You changed a payment to Bala from ₹500 to ₹700",
            sentence(
                event(
                    actor = me,
                    action = SplitActivityActions.EDITED,
                    kind = SplitKinds.PAYMENT,
                    fromId = me,
                    toId = bala,
                    amountPaise = 70_000,
                    previousAmountPaise = 50_000,
                    changed = "amount",
                ),
            ),
        )
    }

    @Test
    fun `member and group sentences match examples`() {
        assertEquals("Bala joined", sentence(event(actor = bala, action = SplitActivityActions.JOINED, kind = SplitKinds.MEMBER, recordId = bala, text = "Bala")))
        assertEquals("Amit left", sentence(event(actor = amit, action = SplitActivityActions.LEFT, kind = SplitKinds.MEMBER, recordId = amit, text = "Amit")))
        assertEquals(
            "You removed Amit",
            sentence(event(actor = me, action = SplitActivityActions.REMOVED, kind = SplitKinds.MEMBER, recordId = amit, text = "Amit")),
        )
        assertEquals(
            "You added Amit",
            sentence(event(actor = me, action = SplitActivityActions.ADDED, kind = SplitKinds.MEMBER, recordId = amit, text = "Amit")),
        )
        assertEquals(
            "Bala renamed the group to Goa 2026",
            sentence(event(action = SplitActivityActions.EDITED, kind = SplitKinds.GROUP, recordId = "g1", text = "Goa 2026", previousText = "Goa")),
        )
        assertEquals(
            "You created the group",
            sentence(event(actor = me, action = SplitActivityActions.ADDED, kind = SplitKinds.GROUP, recordId = "g1", text = "Goa trip")),
        )
        assertEquals(
            "Bala created the group",
            sentence(event(action = SplitActivityActions.ADDED, kind = SplitKinds.GROUP, recordId = "g1", text = "Goa trip")),
        )
        assertEquals(
            "You deleted the group",
            sentence(event(actor = me, action = SplitActivityActions.DELETED, kind = SplitKinds.GROUP, recordId = "g1", text = "Goa trip")),
        )
        assertEquals(
            "You renamed Amit to Amit K",
            sentence(event(actor = me, action = SplitActivityActions.EDITED, kind = SplitKinds.MEMBER, recordId = amit, text = "Amit K", previousText = "Amit")),
        )
        assertEquals(
            "Bala renamed to Bala K",
            sentence(event(actor = bala, action = SplitActivityActions.EDITED, kind = SplitKinds.MEMBER, recordId = bala, text = "Bala K", previousText = "Bala")),
        )
        assertEquals(
            "You left",
            sentence(event(actor = me, action = SplitActivityActions.LEFT, kind = SplitKinds.MEMBER, recordId = me, text = "Aarav")),
        )
        assertEquals(
            "Bala was added",
            sentence(event(actor = null, action = SplitActivityActions.ADDED, kind = SplitKinds.MEMBER, recordId = bala, text = "Bala")),
        )
    }

    @Test
    fun `names resolve from member rows and never show ids or blanks`() {
        assertEquals(
            "Bala added Taxi, ₹300",
            sentence(event(actor = bala, action = SplitActivityActions.ADDED, kind = SplitKinds.EXPENSE, text = "Taxi", amountPaise = 30_000)),
        )
        // Unknown actor falls back to the passive sentence instead of an id.
        val unknownActor = sentence(event(actor = "missing-id", action = SplitActivityActions.ADDED, kind = SplitKinds.EXPENSE, text = "Taxi", amountPaise = 30_000))
        assertEquals("Taxi, ₹300 was added", unknownActor)
        assertFalse("missing-id" in unknownActor)

        val blankNames = names + ("m-blank" to "   ")
        val payment = event(
            actor = me,
            action = SplitActivityActions.ADDED,
            kind = SplitKinds.PAYMENT,
            fromId = "m-blank",
            toId = "m-missing",
            amountPaise = 10_000,
        )
        val paymentSentence = splitActivitySentence(payment, blankNames, me)
        assertTrue("m-blank" !in paymentSentence && "m-missing" !in paymentSentence, paymentSentence)
        assertEquals("You recorded that Someone paid Someone ₹100", paymentSentence)

        val member = event(actor = null, action = SplitActivityActions.JOINED, kind = SplitKinds.MEMBER, recordId = "m-missing", text = " ")
        assertEquals("Someone joined", splitActivitySentence(member, blankNames, me))

        // The me member is always You/you, even when the stored name is the account name.
        val self = event(actor = me, action = SplitActivityActions.ADDED, kind = SplitKinds.EXPENSE, text = "Taxi", amountPaise = 30_000)
        assertEquals("You added Taxi, ₹300", splitActivitySentence(self, mapOf(me to "Aarav"), me))
    }

    private fun group(
        id: String,
        name: String,
        deleted: Boolean = false,
        createdAtMs: Long = 1_000L,
    ) = SplitGroupEntity(id, name, createdAtMs, createdAtMs, deleted)

    private fun member(
        id: String,
        groupId: String,
        name: String,
        isMe: Boolean = false,
        removed: Boolean = false,
    ) = SplitMemberEntity(
        id = id,
        groupId = groupId,
        name = name,
        isMe = isMe,
        removed = removed,
        updatedAtMs = 1_000L,
        deleted = false,
    )

    @Test
    fun `feed groups by day sorts newest first and builds metadata`() {
        val zone = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 12, 28)
        val nowMs = Instant.parse("2026-12-28T09:05:00Z").toEpochMilli()
        val yesterdayMs = Instant.parse("2026-12-27T22:00:00Z").toEpochMilli()
        val oldMs = dayMs
        val groups = listOf(
            group("g1", "Goa trip", createdAtMs = 3_000L),
            group("g2", "", createdAtMs = 2_000L),
            group("g3", "Old trip", deleted = true, createdAtMs = 1_000L),
        )
        val members = listOf(
            member(me, "g1", "Aarav", isMe = true),
            member(bala, "g1", "Bala"),
            member("m-me2", "g2", "Aarav", isMe = true),
            member("m-bala2", "g2", "Bala"),
            member("m-me3", "g3", "Aarav", isMe = true),
        )
        val events = listOf(
            event(id = 1, groupId = "g1", atMs = oldMs, serverSeq = 5, action = SplitActivityActions.ADDED, kind = SplitKinds.EXPENSE, text = "Taxi", amountPaise = 30_000),
            event(id = 2, groupId = "g2", atMs = nowMs, serverSeq = 9, action = SplitActivityActions.ADDED, kind = SplitKinds.EXPENSE, text = "Lunch", amountPaise = 20_000),
            event(id = 3, groupId = "g3", atMs = yesterdayMs, serverSeq = 7, action = SplitActivityActions.ADDED, kind = SplitKinds.EXPENSE, text = "Dinner", amountPaise = 40_000),
            // Same timestamp ties break by serverSeq then id.
            event(id = 4, groupId = "g1", atMs = nowMs, serverSeq = 3, actor = me, action = SplitActivityActions.EDITED, kind = SplitKinds.GROUP, recordId = "g1", text = "Goa 2026"),
            event(id = 5, groupId = "g1", atMs = nowMs, serverSeq = 8, actor = me, action = SplitActivityActions.EDITED, kind = SplitKinds.GROUP, recordId = "g1", text = "Goa 2027"),
        )
        val feed = buildSplitActivityFeed(events, groups, members, zone, today)
        assertEquals(listOf(2L, 5L, 4L, 3L, 1L), feed.rows.map { it.id })
        assertEquals(listOf("Today", "Yesterday", "Mon, 14 Dec"), splitActivityFilteredSections(feed.rows, SplitActivityFilter.Everything).map { it.label })

        val byId = feed.rows.associateBy { it.id }
        assertEquals("Goa trip · 9:05 am", byId.getValue(5).meta)
        assertEquals("Bala · 9:05 am", byId.getValue(2).meta)
        assertEquals("Bala", byId.getValue(2).targetPersonName)
        assertTrue(byId.getValue(5).clickable)
        assertFalse(byId.getValue(3).clickable)
        assertEquals("Old trip · 10:00 pm", byId.getValue(3).meta)
        assertEquals("Mon, 14 Dec", byId.getValue(1).dayLabel)

        // Filter options list live named groups and active people from live groups only.
        assertEquals(listOf("Goa trip"), feed.groupOptions.map { it.label })
        assertEquals(listOf("Bala"), feed.personOptions.map { it.label })
    }

    @Test
    fun `filters match group and person events across groups ignoring name case`() {
        val zone = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 12, 28)
        val nowMs = Instant.parse("2026-12-28T09:05:00Z").toEpochMilli()
        val groups = listOf(
            group("g1", "Goa trip"),
            group("g2", "Office"),
            group("g3", "", createdAtMs = 900L),
            group("g4", "Deleted", deleted = true, createdAtMs = 800L),
        )
        val otherMe = "m-me2"
        val otherBala = "m-bala2"
        val lowerBala = "m-bala3"
        val removedAmit = "m-amit"
        val members = listOf(
            member(me, "g1", "Aarav", isMe = true),
            member(bala, "g1", "Bala"),
            member(removedAmit, "g1", "Amit", removed = true),
            member(otherMe, "g2", "Aarav", isMe = true),
            member(otherBala, "g2", "bala"),
            member("m-me3", "g3", "Aarav", isMe = true),
            member("m-bala4", "g3", "Bala"),
            member("m-me4", "g4", "Aarav", isMe = true),
            member("m-bala5", "g4", "Bala"),
        )
        val events = listOf(
            // Bala added an expense in g1 (actor + memberIds).
            event(id = 1, groupId = "g1", atMs = nowMs, actor = bala, action = SplitActivityActions.ADDED, kind = SplitKinds.EXPENSE, text = "Taxi", amountPaise = 30_000, memberIds = "$bala,$me"),
            // You added an expense with Bala in g1 (memberIds only).
            event(id = 2, groupId = "g1", atMs = nowMs - 1, actor = me, action = SplitActivityActions.ADDED, kind = SplitKinds.EXPENSE, text = "Dinner", amountPaise = 50_000, memberIds = "$me,$bala"),
            // Bala paid you in g1.
            event(id = 3, groupId = "g1", atMs = nowMs - 2, actor = bala, action = SplitActivityActions.ADDED, kind = SplitKinds.PAYMENT, fromId = bala, toId = me, amountPaise = 10_000),
            // You added a payment to "bala" in g2 (lowercase row, matched across groups).
            event(id = 4, groupId = "g2", atMs = nowMs - 3, actor = otherMe, action = SplitActivityActions.ADDED, kind = SplitKinds.PAYMENT, fromId = otherMe, toId = otherBala, amountPaise = 20_000),
            // You renamed the g2 group (no Bala involved).
            event(id = 5, groupId = "g2", atMs = nowMs - 4, actor = otherMe, action = SplitActivityActions.EDITED, kind = SplitKinds.GROUP, recordId = "g2", text = "Work"),
            // Bala joined g1.
            event(id = 6, groupId = "g1", atMs = nowMs - 5, actor = bala, action = SplitActivityActions.JOINED, kind = SplitKinds.MEMBER, recordId = bala, text = "Bala"),
            // You renamed your own account in g1: should not appear under Bala.
            event(id = 7, groupId = "g1", atMs = nowMs - 6, actor = me, action = SplitActivityActions.EDITED, kind = SplitKinds.MEMBER, recordId = me, text = "Aarav K", previousText = "Aarav"),
            // Removed Amit left g1: matches Amit by member record and actor.
            event(id = 8, groupId = "g1", atMs = nowMs - 7, actor = removedAmit, action = SplitActivityActions.LEFT, kind = SplitKinds.MEMBER, recordId = removedAmit, text = "Amit"),
            // Deleted group event stays visible under Everything.
            event(id = 9, groupId = "g4", atMs = nowMs - 8, actor = "m-me4", action = SplitActivityActions.DELETED, kind = SplitKinds.GROUP, recordId = "g4", text = "Deleted"),
            // One-to-one split in g3.
            event(id = 10, groupId = "g3", atMs = nowMs - 9, actor = "m-bala4", action = SplitActivityActions.ADDED, kind = SplitKinds.EXPENSE, text = "Cab", amountPaise = 15_000, memberIds = "m-bala4,m-me3"),
        )
        val feed = buildSplitActivityFeed(events, groups, members, zone, today)
        val everything = splitActivityFilteredSections(feed.rows, SplitActivityFilter.Everything)
        assertEquals(10, everything.sumOf { it.rows.size })
        assertTrue(feed.rows.first { it.id == 9L }.let { !it.clickable && it.meta.startsWith("Deleted ·") })
        assertTrue(feed.rows.first { it.id == 10L }.let { it.clickable && it.meta.startsWith("Bala ·") && it.targetPersonName == "Bala" })

        val groupFilter = feed.groupOptions.first { it.label == "Goa trip" }
        val goaRows = splitActivityFilteredSections(feed.rows, groupFilter).flatMap { it.rows }.map { it.id }
        assertEquals(listOf(1L, 2L, 3L, 6L, 7L, 8L), goaRows)

        val balaFilter = feed.personOptions.first { it.key == "bala" }
        val balaRows = splitActivityFilteredSections(feed.rows, balaFilter).flatMap { it.rows }.map { it.id }
        assertEquals(setOf(1L, 2L, 3L, 4L, 6L, 10L), balaRows.toSet())
        assertFalse(5L in balaRows || 7L in balaRows || 8L in balaRows || 9L in balaRows)

        val amitFilter = SplitActivityFilter.Person("amit", "Amit")
        assertEquals(listOf(8L), splitActivityFilteredSections(feed.rows, amitFilter).flatMap { it.rows }.map { it.id })

        // Removed people and deleted-group names are still resolved in sentences.
        assertEquals("Amit left", feed.rows.first { it.id == 8L }.sentence)
        assertEquals("You deleted the group", feed.rows.first { it.id == 9L }.sentence)
        assertEquals("You created the group", splitActivitySentence(event(actor = me, action = SplitActivityActions.ADDED, kind = SplitKinds.GROUP, recordId = "g1", text = "Goa trip"), mapOf(me to "Aarav"), me))

        // An empty filter shows nothing.
        assertTrue(splitActivityFilteredSections(feed.rows, SplitActivityFilter.Person("nobody", "Nobody")).isEmpty())
    }

    @Test
    fun `unknown actor expense and missing amount fallbacks stay readable`() {
        assertEquals(
            "Taxi was added",
            sentence(event(actor = null, action = SplitActivityActions.ADDED, kind = SplitKinds.EXPENSE, text = "Taxi")),
        )
        assertEquals(
            "an expense, ₹300 was added",
            sentence(event(actor = null, action = SplitActivityActions.ADDED, kind = SplitKinds.EXPENSE, text = "  ", amountPaise = 30_000)),
        )
        assertEquals(
            "A ₹500 payment from Bala to you was added",
            sentence(event(actor = null, action = SplitActivityActions.ADDED, kind = SplitKinds.PAYMENT, fromId = bala, toId = me, amountPaise = 50_000)),
        )
        assertEquals(
            "The group was created",
            sentence(event(actor = null, action = SplitActivityActions.ADDED, kind = SplitKinds.GROUP, recordId = "g1", text = "Goa")),
        )
    }
}
