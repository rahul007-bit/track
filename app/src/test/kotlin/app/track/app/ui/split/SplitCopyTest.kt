package app.track.app.ui.split

import app.track.app.SplitExpenseEntity
import app.track.app.SplitExpensePartEntity
import app.track.app.SplitExpensePayerEntity
import app.track.app.SplitExpenseRecord
import app.track.app.SplitGroupEntity
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitMemberEntity
import app.track.app.SplitPaymentEntity
import app.track.core.split.SplitMethod
import app.track.core.split.Transfer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplitCopyTest {

    private val utc = ZoneId.of("UTC")
    private val thisYear = LocalDate.now().year

    private fun at(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private fun member(
        id: String,
        name: String,
        isMe: Boolean = false,
        removed: Boolean = false,
    ) = SplitMemberEntity(
        id = id,
        groupId = "g1",
        name = name,
        isMe = isMe,
        removed = removed,
        updatedAtMs = 0L,
        deleted = false,
    )

    private val me = member("me", "You", isMe = true)
    private val amit = member("amit", "Amit")

    private fun snapshot(
        name: String = "Goa trip",
        members: List<SplitMemberEntity> = listOf(me, amit),
        net: Map<String, Long> = emptyMap(),
        transfers: List<Transfer> = emptyList(),
        expenses: List<SplitExpenseRecord> = emptyList(),
        payments: List<SplitPaymentEntity> = emptyList(),
        lastActivityMs: Long = at("2026-12-20T12:00:00Z"),
        createdAtMs: Long = at("2026-12-01T12:00:00Z"),
    ) = SplitGroupSnapshot(
        group = SplitGroupEntity(
            id = "g1",
            name = name,
            createdAtMs = createdAtMs,
            updatedAtMs = createdAtMs,
            deleted = false,
        ),
        members = members,
        expenses = expenses,
        payments = payments,
        netBalances = net,
        transfers = transfers,
        lastActivityMs = lastActivityMs,
    )

    private fun expense(
        id: String,
        title: String,
        amountPaise: Long,
        dateMs: Long,
        payers: Map<String, Long>,
        parts: Map<String, Long>,
        method: SplitMethod = SplitMethod.EQUAL,
    ) = SplitExpenseRecord(
        expense = SplitExpenseEntity(
            id = id,
            groupId = "g1",
            title = title,
            amountPaise = amountPaise,
            dateMs = dateMs,
            method = method.name,
            transactionId = null,
            updatedAtMs = 0L,
            deleted = false,
        ),
        parts = parts.map { (memberId, value) ->
            SplitExpensePartEntity(
                expenseId = id,
                memberId = memberId,
                value = value,
                updatedAtMs = 0L,
                deleted = false,
            )
        },
        payers = payers.map { (memberId, amount) ->
            SplitExpensePayerEntity(
                expenseId = id,
                memberId = memberId,
                amountPaise = amount,
                updatedAtMs = 0L,
                deleted = false,
            )
        },
    )

    private fun payment(
        id: String,
        from: String,
        to: String,
        amountPaise: Long,
        dateMs: Long,
    ) = SplitPaymentEntity(
        id = id,
        groupId = "g1",
        fromId = from,
        toId = to,
        amountPaise = amountPaise,
        dateMs = dateMs,
        transactionId = null,
        updatedAtMs = 0L,
        deleted = false,
    )

    @Test
    fun entrySubtitleCoversNoGroupsOweOwedBothAndSettled() {
        assertEquals("Split costs with friends", splitEntrySubtitle(emptyList()))
        val owe = snapshot(net = mapOf("me" to -120_000L, "amit" to 120_000L))
        val owed = snapshot(net = mapOf("me" to 80_000L, "amit" to -80_000L))
        val settled = snapshot(net = mapOf("me" to 0L, "amit" to 0L))
        assertEquals("You owe ₹1,200", splitEntrySubtitle(listOf(owe)))
        assertEquals("You're owed ₹800", splitEntrySubtitle(listOf(owed)))
        assertEquals(
            "You owe ₹1,200 and you're owed ₹800",
            splitEntrySubtitle(listOf(owe, owed)),
        )
        assertEquals("All settled up", splitEntrySubtitle(listOf(settled)))
    }

    @Test
    fun amountsAlwaysShowRealNumbers() {
        val owe = snapshot(net = mapOf("me" to -120_000L))
        val owed = snapshot(net = mapOf("me" to 80_000L))
        val settled = snapshot(net = mapOf("me" to 0L))
        assertEquals("You owe ₹1,200", splitEntrySubtitle(listOf(owe)))
        assertEquals("You're owed ₹800", splitEntrySubtitle(listOf(owed)))
        assertEquals("You owe ₹1,200 and you're owed ₹800", splitEntrySubtitle(listOf(owe, owed)))
        assertEquals("All settled up", splitEntrySubtitle(listOf(settled)))
        assertEquals("Overall, you owe ₹1,200.", splitOverallSentence(listOf(owe)))
        assertEquals("Overall, you're owed ₹800.", splitOverallSentence(listOf(owed)))
        assertEquals("Overall, you owe ₹1,200 and you're owed ₹800.", splitOverallSentence(listOf(owe, owed)))
        assertEquals("You're all settled up.", splitOverallSentence(listOf(settled)))
        assertEquals("You owe ₹1,200", splitGroupPositionText(-120_000L))
        assertEquals("You're owed ₹800", splitGroupPositionText(80_000L))
        assertEquals("Settled up", splitGroupPositionText(0L))
        assertEquals("₹400", splitAmountText(40_000L))
    }

    @Test
    fun overallSentenceVariantsAndEmptyGroups() {
        assertNull(splitOverallSentence(emptyList()))
        val owe = listOf(snapshot(net = mapOf("me" to -120_000L)))
        val owed = listOf(snapshot(net = mapOf("me" to 80_000L)))
        val settled = listOf(snapshot(net = mapOf("me" to 0L)))
        assertEquals("Overall, you owe ₹1,200.", splitOverallSentence(owe))
        assertEquals("Overall, you're owed ₹800.", splitOverallSentence(owed))
        assertEquals(
            "Overall, you owe ₹1,200 and you're owed ₹800.",
            splitOverallSentence(owe + owed),
        )
        assertEquals("You're all settled up.", splitOverallSentence(settled))
    }

    @Test
    fun amountsUseIndianGroupingAndPaise() {
        val groups = listOf(snapshot(net = mapOf("me" to -1_234_567_890L)))
        assertEquals("You owe ₹1,23,45,678.90", splitEntrySubtitle(groups))
        assertEquals("You're owed ₹12,34,500", splitGroupPositionText(123_450_000L))
    }

    @Test
    fun groupWithoutMeHasNoBalanceForYou() {
        val priya = member("priya", "Priya")
        val noMe = snapshot(members = listOf(amit, priya), net = mapOf("amit" to 40_000L, "priya" to -40_000L))
        assertEquals(0L, splitGroupNetForMe(noMe))
        assertEquals("Settled up", splitGroupPositionText(splitGroupNetForMe(noMe)))
    }

    @Test
    fun oldSettledGroupsHideBehindToggleAndUnsettledComeFirst() {
        val now = at("2026-12-25T12:00:00Z")
        val oldSettled = snapshot(
            name = "Old trip",
            net = mapOf("me" to 0L),
            lastActivityMs = at("2026-11-01T12:00:00Z"),
        )
        val freshSettled = snapshot(
            name = "Fresh flat",
            net = mapOf("me" to 0L),
            lastActivityMs = at("2026-12-15T12:00:00Z"),
        )
        val oldActive = snapshot(
            name = "Old active",
            net = mapOf("me" to 10_000L),
            lastActivityMs = at("2026-11-01T12:00:00Z"),
        )
        val snapshots = listOf(freshSettled, oldSettled, oldActive)
        val collapsed = splitHomeGroups(snapshots, showOldSettled = false, nowMs = now)
        assertEquals(listOf("Old active", "Fresh flat"), collapsed.visible.map { it.group.name })
        assertEquals(listOf("Old trip"), collapsed.hiddenOld.map { it.group.name })
        val expanded = splitHomeGroups(snapshots, showOldSettled = true, nowMs = now)
        assertEquals(listOf("Old active", "Fresh flat", "Old trip"), expanded.visible.map { it.group.name })
        assertEquals(listOf("Old trip"), expanded.hiddenOld.map { it.group.name })

        val exactlyThirtyDays = snapshot(
            name = "Edge",
            net = mapOf("me" to 0L),
            lastActivityMs = now - SPLIT_OLD_SETTLED_DAYS * 24L * 60L * 60L * 1000L,
        )
        assertFalse(isSplitOldSettled(exactlyThirtyDays, now))
        assertTrue(isSplitOldSettled(exactlyThirtyDays.copy(lastActivityMs = exactlyThirtyDays.lastActivityMs - 1L), now))
        assertFalse(isSplitOldSettled(oldActive, now))
    }

    @Test
    fun oldSettledToggleLabels() {
        assertEquals("", splitOldSettledToggleLabel(0, false))
        assertEquals("Show 1 settled group", splitOldSettledToggleLabel(1, false))
        assertEquals("Show 2 settled groups", splitOldSettledToggleLabel(2, false))
        assertEquals("Hide settled groups", splitOldSettledToggleLabel(2, true))
        assertEquals("Hide settled groups", splitOldSettledToggleLabel(1, true))
    }

    @Test
    fun expenseRowShowsPaidSentenceShareAndNet() {
        val priya = member("priya", "Priya")
        val group = snapshot(members = listOf(me, amit, priya))
        val date = at("$thisYear-12-19T12:00:00Z")

        val mine = expense(
            id = "e1",
            title = "Cab to airport",
            amountPaise = 120_000L,
            dateMs = date,
            payers = mapOf("me" to 120_000L),
            parts = mapOf("me" to 0L, "amit" to 0L, "priya" to 0L),
        )
        val mineCopy = splitExpenseRowCopy(mine, group, zone = utc)
        assertEquals("Cab to airport", mineCopy.title)
        assertEquals("19 Dec", mineCopy.dateText)
        assertEquals("You paid ₹1,200", mineCopy.paidText)
        assertEquals("19 Dec · You paid ₹1,200", mineCopy.metaText)
        assertEquals("your share", mineCopy.shareLabel)
        assertEquals("₹400", mineCopy.shareText)
        assertEquals("you get back ₹800", mineCopy.netText)
        assertFalse(mineCopy.notInvolved)
        assertEquals(SplitCategoryIcon.CAB, mineCopy.icon)
        assertEquals(
            "Cab to airport, 19 Dec · You paid ₹1,200, your share ₹400, you get back ₹800",
            splitExpenseRowDescription(mineCopy),
        )

        val theirs = expense(
            id = "e2",
            title = "Dinner",
            amountPaise = 120_000L,
            dateMs = date,
            payers = mapOf("amit" to 120_000L),
            parts = mapOf("me" to 0L, "amit" to 0L, "priya" to 0L),
        )
        val theirsCopy = splitExpenseRowCopy(theirs, group, zone = utc)
        assertEquals("Amit paid ₹1,200", theirsCopy.paidText)
        assertEquals("₹400", theirsCopy.shareText)
        assertEquals("you owe ₹400", theirsCopy.netText)
        assertEquals(SplitCategoryIcon.FOOD, theirsCopy.icon)

        val bothPaid = expense(
            id = "e3",
            title = "Beach house",
            amountPaise = 120_000L,
            dateMs = date,
            payers = mapOf("me" to 60_000L, "amit" to 60_000L),
            parts = mapOf("me" to 0L, "amit" to 0L),
        )
        val bothCopy = splitExpenseRowCopy(bothPaid, group, zone = utc)
        assertEquals("2 people paid ₹1,200", bothCopy.paidText)
        assertEquals("₹600", bothCopy.shareText)
        assertNull(bothCopy.netText)

        val threePaid = expense(
            id = "e4",
            title = "Groceries — BigBasket",
            amountPaise = 300_000L,
            dateMs = date,
            payers = mapOf("me" to 100_000L, "amit" to 100_000L, "priya" to 100_000L),
            parts = mapOf("me" to 0L, "amit" to 0L, "priya" to 0L),
        )
        val threeCopy = splitExpenseRowCopy(threePaid, group, zone = utc)
        assertEquals("3 people paid ₹3,000", threeCopy.paidText)
        assertEquals("₹1,000", threeCopy.shareText)
        assertNull(threeCopy.netText)
        assertEquals(SplitCategoryIcon.GROCERIES, threeCopy.icon)

        val notInvolved = expense(
            id = "e5",
            title = "Ravi's ticket",
            amountPaise = 50_000L,
            dateMs = date,
            payers = mapOf("amit" to 50_000L),
            parts = mapOf("amit" to 0L, "priya" to 0L),
        )
        val outsideCopy = splitExpenseRowCopy(notInvolved, group, zone = utc)
        assertEquals("Amit paid ₹500", outsideCopy.paidText)
        assertTrue(outsideCopy.notInvolved)
        assertNull(outsideCopy.shareLabel)
        assertNull(outsideCopy.shareText)
        assertNull(outsideCopy.netText)
        assertEquals(
            "Ravi's ticket, 19 Dec · Amit paid ₹500, not included",
            splitExpenseRowDescription(outsideCopy),
        )
    }

    @Test
    fun expenseRowAlwaysShowsAmountsInTextAndDescription() {
        val group = snapshot(members = listOf(me, amit))
        val record = expense(
            id = "e1",
            title = "Dinner",
            amountPaise = 120_000L,
            dateMs = at("$thisYear-12-19T12:00:00Z"),
            payers = mapOf("amit" to 120_000L),
            parts = mapOf("me" to 0L, "amit" to 0L),
        )
        val copy = splitExpenseRowCopy(record, group, zone = utc)
        assertEquals("Amit paid ₹1,200", copy.paidText)
        assertEquals("19 Dec · Amit paid ₹1,200", copy.metaText)
        assertEquals("₹600", copy.shareText)
        assertEquals("you owe ₹600", copy.netText)
        val description = splitExpenseRowDescription(copy)
        assertEquals("Dinner, 19 Dec · Amit paid ₹1,200, your share ₹600, you owe ₹600", description)
    }

    @Test
    fun paymentRowNamesWhoPaidWhomAndShowsAmounts() {
        val priya = member("priya", "Priya")
        val group = snapshot(members = listOf(me, amit, priya))
        val date = at("$thisYear-11-15T12:00:00Z")

        val incoming = splitPaymentRowCopy(payment("p1", "amit", "me", 40_000L, date), group, utc)
        assertEquals("Amit paid you ₹400", incoming.title)
        assertEquals("15 Nov", incoming.dateText)
        assertEquals("15 Nov · Payment", incoming.metaText)
        assertEquals("Amit paid you ₹400, 15 Nov · Payment", splitPaymentRowDescription(incoming))

        val outgoing = splitPaymentRowCopy(payment("p2", "me", "amit", 35_000L, date), group, utc)
        assertEquals("You paid Amit ₹350", outgoing.title)

        val betweenOthers = splitPaymentRowCopy(payment("p3", "amit", "priya", 35_000L, date), group, utc)
        assertEquals("Amit paid Priya ₹350", betweenOthers.title)

        val again = splitPaymentRowCopy(payment("p4", "amit", "me", 40_000L, date), group, utc)
        assertEquals("Amit paid you ₹400", again.title)
        assertEquals("Amit paid you ₹400, 15 Nov · Payment", splitPaymentRowDescription(again))
    }

    @Test
    fun monthSectionsAreNewestFirstWithEntriesNewestFirst() {
        val group = snapshot(
            members = listOf(me, amit),
            expenses = listOf(
                expense(
                    id = "dec19",
                    title = "Cab to airport",
                    amountPaise = 120_000L,
                    dateMs = at("2026-12-19T12:00:00Z"),
                    payers = mapOf("me" to 120_000L),
                    parts = mapOf("me" to 0L, "amit" to 0L),
                ),
                expense(
                    id = "nov14",
                    title = "Beach shack lunch",
                    amountPaise = 105_000L,
                    dateMs = at("2026-11-14T12:00:00Z"),
                    payers = mapOf("amit" to 105_000L),
                    parts = mapOf("me" to 0L, "amit" to 0L),
                ),
                expense(
                    id = "nov20",
                    title = "Groceries",
                    amountPaise = 240_000L,
                    dateMs = at("2026-11-20T12:00:00Z"),
                    payers = mapOf("amit" to 240_000L),
                    parts = mapOf("me" to 0L, "amit" to 0L),
                ),
            ),
            payments = listOf(
                payment("paynov15", "amit", "me", 20_000L, at("2026-11-15T12:00:00Z")),
            ),
        )
        val sections = splitDaySections(group, utc, LocalDate.of(2026, 12, 20))
        assertEquals(listOf("Yesterday", "20 Nov", "15 Nov", "14 Nov"), sections.map { it.label })
        assertEquals(listOf("dec19", "nov20", "paynov15", "nov14"), sections.flatMap { it.entries }.map { it.id })
        assertTrue(sections[2].entries.single() is SplitEntry.Payment)
        assertEquals("31 Dec 2025", splitDayLabel(LocalDate.of(2025, 12, 31), LocalDate.of(2026, 1, 2)))
        assertEquals(emptyList(), splitDaySections(snapshot(), utc))
    }

    @Test
    fun categoryIconUsesExistingRulesThenPlainTitleWords() {
        assertEquals(SplitCategoryIcon.FOOD, splitCategoryIconForTitle("Swiggy dinner"))
        assertEquals(SplitCategoryIcon.GROCERIES, splitCategoryIconForTitle("BigBasket groceries"))
        assertEquals(SplitCategoryIcon.CAB, splitCategoryIconForTitle("Uber ride"))
        assertEquals(SplitCategoryIcon.CAB, splitCategoryIconForTitle("Fuel"))
        assertEquals(SplitCategoryIcon.BILLS, splitCategoryIconForTitle("Electricity bill"))
        assertEquals(SplitCategoryIcon.TRAVEL, splitCategoryIconForTitle("Flight tickets"))
        assertEquals(SplitCategoryIcon.CAB, splitCategoryIconForTitle("Cab to airport"))
        assertEquals(SplitCategoryIcon.FOOD, splitCategoryIconForTitle("Beach shack lunch"))
        assertEquals(SplitCategoryIcon.BILLS, splitCategoryIconForTitle("Wifi bill"))
        assertEquals(SplitCategoryIcon.HOME, splitCategoryIconForTitle("Rent"))
        assertEquals(SplitCategoryIcon.STAY, splitCategoryIconForTitle("Lodge stay"))
        assertEquals(SplitCategoryIcon.OTHER, splitCategoryIconForTitle("Mystery box"))
        assertEquals(SplitCategoryIcon.OTHER, splitCategoryIconForTitle(""))
    }

    @Test
    fun removeBlockedReasonExplainsBalanceAndMissingBalanceAllowsRemove() {
        assertNull(splitRemoveBlockedReason("Amit", 0L))
        assertEquals(
            "Amit's balance is ₹400.",
            splitRemoveBlockedReason("Amit", 40_000L),
        )
        assertEquals(
            "Amit's balance is ₹400.",
            splitRemoveBlockedReason("Amit", -40_000L),
        )

        val priya = member("priya", "Priya")
        val removed = member("ravi", "Ravi", removed = true)
        val group = snapshot(
            members = listOf(me, amit, priya, removed),
            net = mapOf("me" to -40_000L, "amit" to 40_000L, "priya" to 0L, "ravi" to 0L),
        )
        val removable = splitRemovableMembers(group)
        assertEquals(listOf("amit", "priya"), removable.map { it.id })
        assertEquals(
            "Amit's balance is ₹400.",
            removable.first { it.id == "amit" }.blockedReason,
        )
        assertNull(removable.first { it.id == "priya" }.blockedReason)
    }

    @Test
    fun personNameValidationAndMeNameDefault() {
        assertTrue(splitCanAddPerson(emptyList(), "  Priya  "))
        assertFalse(splitCanAddPerson(emptyList(), "   "))
        assertEquals("Enter a name.", splitPersonNameError(emptyList(), "   "))
        assertFalse(splitCanAddPerson(listOf("Priya"), "priya"))
        assertEquals(
            "That name is already in the group.",
            splitPersonNameError(listOf("Priya"), "  PRIYA "),
        )
        assertFalse(splitCanAddPerson(emptyList(), "you"))
        assertFalse(splitCanAddPerson(emptyList(), " You "))
        assertTrue(splitCanAddPerson(listOf("Priya"), "You", meName = "Aarav"))
        assertFalse(splitCanAddPerson(listOf("Priya"), "aarav", meName = " Aarav "))

        assertEquals("You", splitMeName(null))
        assertEquals("You", splitMeName("   "))
        assertEquals("Aarav", splitMeName("  Aarav  "))
    }

    @Test
    fun deletePromptNamesTheGroup() {
        assertEquals(
            "Deletes Goa trip and its expenses. It can't be undone.",
            splitDeleteGroupPrompt("Goa trip"),
        )
    }
}
