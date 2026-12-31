package app.track.app.ui.split

import app.track.app.SplitGroupEntity
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitMemberEntity
import app.track.core.split.Transfer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettleUpTest {
    private fun member(id: String, name: String, isMe: Boolean = false) = SplitMemberEntity(
        id = id,
        groupId = "g",
        name = name,
        isMe = isMe,
        removed = false,
        updatedAtMs = 0L,
        deleted = false,
    )

    private val snapshot = SplitGroupSnapshot(
        group = SplitGroupEntity(id = "g", name = "Goa trip", createdAtMs = 0L, updatedAtMs = 0L, deleted = false),
        members = listOf(
            member("a", "You", isMe = true),
            member("b", "Amit"),
            member("c", "Priya"),
            member("d", "Karan"),
        ),
        expenses = emptyList(),
        payments = emptyList(),
        netBalances = emptyMap(),
        transfers = listOf(Transfer("b", "c", 200L), Transfer("c", "a", 500L), Transfer("a", "b", 300L)),
        lastActivityMs = 0L,
    )

    @Test
    fun everyoneSeesTheBalancesFromTheirOwnSide() {
        val balances = splitMemberBalances(snapshot)
        assertEquals(listOf("You", "Amit", "Priya", "Karan"), balances.map { it.name })
        assertEquals(
            listOf(
                listOf("Priya owes you", "You owe Amit"),
                listOf("Owes Priya", "Gets back from you"),
                listOf("Gets back from Amit", "Owes you"),
                emptyList(),
            ),
            balances.map { balance -> balance.lines.map { it.text } },
        )
        assertEquals(
            listOf("You're owed ₹2", "Gets back ₹1", "Owes ₹3", "Settled up"),
            balances.map { splitMemberBalanceText(it) },
        )
    }

    @Test
    fun owesLinesKeepOnePersonOnOneLine() {
        assertEquals(
            listOf("Priya owes you ₹5", "You owe Amit ₹3", "Amit owes Priya ₹2"),
            splitOwesLines(snapshot),
        )
        val both = snapshot.copy(transfers = listOf(Transfer("b", "c", 200L), Transfer("b", "a", 500L)))
        assertEquals(listOf("Amit owes you ₹5 and Priya ₹2"), splitOwesLines(both))
    }

    @Test
    fun aPersonAddsUpAcrossGroups() {
        val direct = snapshot.copy(
            group = snapshot.group.copy(id = "d", name = "amit"),
            members = listOf(member("m", "You", isMe = true), member("n", "amit")),
            transfers = listOf(Transfer("n", "m", 1000L)),
            isDirect = true,
        )
        val people = splitPeople(listOf(snapshot, direct))
        assertEquals(listOf("Amit" to 700L, "Priya" to 500L, "Karan" to 0L), people.map { it.name to it.netPaise })
        assertEquals(listOf("d", "g"), people.first().places.map { it.groupId })
        assertEquals("Owes you ₹7", splitPersonText(700L))
    }

    @Test
    fun pickingTheSamePeopleAgainFindsTheirGroup() {
        assertEquals("Amit and Priya", splitAutoGroupName(listOf("Amit", "Priya")))
        assertEquals("Amit, Karan and Priya", splitAutoGroupName(listOf("Amit", "Karan", "Priya")))
        assertEquals("Amit, Karan and 2 others", splitAutoGroupName(listOf("Amit", "Karan", "Neha", "Priya")))
        val made = snapshot.copy(group = snapshot.group.copy(id = "auto", name = "Amit, Karan and Priya"))
        val names = listOf("priya", "Amit", "Karan")
        assertEquals("auto", splitAutoGroupFor(listOf(snapshot, made), names))
        assertNull(splitAutoGroupFor(listOf(snapshot), names))
        assertNull(splitAutoGroupFor(listOf(made), listOf("Amit", "Priya")))
    }

    @Test
    fun leavingIsBlockedWhileMoneyIsOpen() {
        assertNull(splitLeaveBlockedReason(0L))
        assertEquals("You owe ₹5 here.", splitLeaveBlockedReason(-500L))
    }

    @Test
    fun leftTextOnlyShowsWhenThePaymentIsNotExact() {
        assertNull(settleUpLeftText(500_00L, 500_00L))
        assertNull(settleUpLeftText(0L, 500_00L))
        assertEquals("₹200 still left", settleUpLeftText(300_00L, 500_00L))
        assertEquals("₹100 more than owed", settleUpLeftText(600_00L, 500_00L))
    }
}
