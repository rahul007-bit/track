package app.track.app.ui.split

import app.track.app.SplitGroupEntity
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitMemberEntity
import app.track.core.split.Transfer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplitActionModelTest {

    private val utc = ZoneOffset.UTC
    private val dateMs = Instant.parse("${LocalDate.now().year}-12-19T12:00:00Z").toEpochMilli()

    private fun member(id: String, name: String, isMe: Boolean = false, groupId: String = "g") = SplitMemberEntity(
        id = id,
        groupId = groupId,
        name = name,
        isMe = isMe,
        removed = false,
        updatedAtMs = 0L,
        deleted = false,
    )

    private val me = member("me", "You", isMe = true)

    private fun snapshot(
        id: String = "g",
        name: String = "Goa trip",
        members: List<SplitMemberEntity> = listOf(me, member("bala", "Bala", groupId = id)),
        net: Long = 0L,
        transfers: List<Transfer> = emptyList(),
        lastActivityMs: Long = 0L,
        isDirect: Boolean = false,
    ) = SplitGroupSnapshot(
        group = SplitGroupEntity(
            id = id,
            name = name,
            createdAtMs = 0L,
            updatedAtMs = 0L,
            deleted = false,
        ),
        members = members.map { it.copy(groupId = id) },
        expenses = emptyList(),
        payments = emptyList(),
        netBalances = mapOf("me" to net),
        transfers = transfers,
        lastActivityMs = lastActivityMs,
        isDirect = isDirect,
    )

    @Test
    fun `choices follow direction and home has no paid back`() {
        assertEquals(
            listOf(SplitAction.SHARED, SplitAction.LENT, SplitAction.PAID_BACK),
            splitActionChoices(SplitMoneyDirection.MONEY_OUT),
        )
        assertEquals(
            listOf(SplitAction.BORROWED, SplitAction.PAID_BACK),
            splitActionChoices(SplitMoneyDirection.MONEY_IN),
        )
        assertEquals(
            listOf(SplitAction.SHARED, SplitAction.LENT, SplitAction.BORROWED),
            splitHomeChoices(),
        )
        assertEquals(
            listOf("Shared", "Lent", "Paid back"),
            splitActionChoices(SplitMoneyDirection.MONEY_OUT).map { it.label },
        )
        assertEquals(
            listOf("Borrowed", "Paid back"),
            splitActionChoices(SplitMoneyDirection.MONEY_IN).map { it.label },
        )
    }

    @Test
    fun `default choice follows direction and whether anyone owes me`() {
        assertEquals(SplitAction.SHARED, splitDefaultAction(SplitMoneyDirection.MONEY_OUT, anyoneOwesMe = false))
        assertEquals(SplitAction.SHARED, splitDefaultAction(SplitMoneyDirection.MONEY_OUT, anyoneOwesMe = true))
        assertEquals(SplitAction.PAID_BACK, splitDefaultAction(SplitMoneyDirection.MONEY_IN, anyoneOwesMe = true))
        assertEquals(SplitAction.BORROWED, splitDefaultAction(SplitMoneyDirection.MONEY_IN, anyoneOwesMe = false))
        assertEquals(SplitAction.SHARED, splitHomeDefaultAction())
        val owed = snapshot(
            id = "owed",
            net = 500_00L,
            transfers = listOf(Transfer("bala", "me", 500_00L)),
        )
        val clear = snapshot(id = "clear")
        assertEquals(SplitAction.PAID_BACK, splitDefaultAction(SplitMoneyDirection.MONEY_IN, listOf(clear, owed)))
        assertEquals(SplitAction.BORROWED, splitDefaultAction(SplitMoneyDirection.MONEY_IN, listOf(clear)))
        assertEquals(SplitAction.SHARED, splitDefaultAction(SplitMoneyDirection.MONEY_OUT, listOf(owed)))
    }

    @Test
    fun `unlinked detail row value is With friends`() {
        assertEquals("With friends", SPLIT_DETAIL_UNLINKED_VALUE)
    }

    @Test
    fun `anyone owes me checks money coming my way in any place`() {
        val nothing = snapshot(id = "a")
        val iOwe = snapshot(
            id = "b",
            net = -500_00L,
            transfers = listOf(Transfer("me", "bala", 500_00L)),
        )
        val theyOwe = snapshot(
            id = "c",
            net = 300_00L,
            transfers = listOf(Transfer("bala", "me", 300_00L)),
        )
        assertFalse(splitAnyoneOwesMe(emptyList()))
        assertFalse(splitAnyoneOwesMe(listOf(nothing, iOwe)))
        assertTrue(splitAnyoneOwesMe(listOf(iOwe, theyOwe)))
    }

    @Test
    fun `helper line matches each choice and direction`() {
        assertEquals("Split this cost with people", splitActionHelper(SplitAction.SHARED, SplitMoneyDirection.MONEY_OUT))
        assertEquals("They'll pay you back later", splitActionHelper(SplitAction.LENT, SplitMoneyDirection.MONEY_OUT))
        assertEquals("You'll pay them back later", splitActionHelper(SplitAction.BORROWED, SplitMoneyDirection.MONEY_IN))
        assertEquals(
            "They're returning money they owe you",
            splitActionHelper(SplitAction.PAID_BACK, SplitMoneyDirection.MONEY_IN),
        )
        assertEquals(
            "You're returning money you owe them",
            splitActionHelper(SplitAction.PAID_BACK, SplitMoneyDirection.MONEY_OUT),
        )
    }

    @Test
    fun `top line shows amount payee and date`() {
        assertEquals(
            "₹500 · Swiggy · 19 Dec",
            splitActionTopLine(500_00L, " Swiggy ", dateMs, utc),
        )
        assertEquals(
            "₹1,200.50 · BigBasket · 19 Dec",
            splitActionTopLine(1_200_50L, "BigBasket", dateMs, utc),
        )
    }

    @Test
    fun `paid back rows show owed text in payment direction first`() {
        assertEquals("owes you ₹500", splitOwedRowText(500_00L))
        assertEquals("you owe ₹300", splitOwedRowText(-300_00L))
        assertEquals("Settled up", splitOwedRowText(0L))

        val settled = snapshot(id = "settled", name = "Office", net = 0L, lastActivityMs = 300L)
        val iOwe = snapshot(id = "iOwe", name = "Home", net = -30_000L, lastActivityMs = 200L)
        val theyOwe = snapshot(id = "theyOwe", name = "Trip", net = 50_000L, lastActivityMs = 100L)
        val direct = snapshot(id = "direct", name = "", net = 90_000L, lastActivityMs = 400L, isDirect = true)
        val all = listOf(settled, iOwe, direct, theyOwe)

        assertEquals(
            listOf("Trip", "Office", "Home"),
            splitPaidBackGroupOrder(all, friendPaysMe = true).map { it.group.name },
        )
        assertEquals(
            listOf("Home", "Office", "Trip"),
            splitPaidBackGroupOrder(all, friendPaysMe = false).map { it.group.name },
        )
        assertTrue(splitPaidBackGroupOrder(all, friendPaysMe = true).none { it.isDirect })
    }

    @Test
    fun `paid back people order puts the owing side first and keeps others`() {
        val bala = SplitPerson("Bala", netPaise = 500_00L, places = emptyList())
        val amit = SplitPerson("Amit", netPaise = -200_00L, places = emptyList())
        val karan = SplitPerson("Karan", netPaise = 0L, places = emptyList())
        val people = listOf(amit, karan, bala)
        assertEquals(
            listOf("Bala", "Amit", "Karan"),
            splitPaidBackPeopleOrder(people, friendPaysMe = true).map { it.name },
        )
        assertEquals(
            listOf("Amit", "Karan", "Bala"),
            splitPaidBackPeopleOrder(people, friendPaysMe = false).map { it.name },
        )
    }

    @Test
    fun `group pick resolves one member asks for several and reports none`() {
        val one = snapshot(
            id = "g1",
            members = listOf(member("me", "You", isMe = true), member("bala", "Bala")),
        )
        val single = resolveSplitGroupPick(one)
        assertTrue(single is SplitGroupPickResolution.Member)
        assertEquals("bala", single.member.id)

        val two = snapshot(
            id = "g2",
            name = "Goa trip",
            members = listOf(
                member("me", "You", isMe = true),
                member("bala", "Bala"),
                member("amit", "Amit"),
                member("gone", "Gone").copy(removed = true),
            ),
        )
        val several = resolveSplitGroupPick(two)
        assertTrue(several is SplitGroupPickResolution.Choose)
        assertEquals(listOf("bala", "amit"), several.members.map { it.id })

        val none = snapshot(id = "g3", members = listOf(member("me", "You", isMe = true)))
        assertEquals(SplitGroupPickResolution.None, resolveSplitGroupPick(none))

        assertEquals("Who in Goa trip?", splitGroupMemberPrompt("Goa trip"))
        assertEquals("Who in Goa trip?", splitGroupMemberPrompt("  Goa trip "))
        assertEquals("Who in this group?", splitGroupMemberPrompt("   "))
    }

    @Test
    fun `changing choice keeps only valid picked people and typed continues`() {
        val snapshots = listOf(
            snapshot(
                id = "g",
                members = listOf(member("me", "You", isMe = true), member("bala", "Bala"), member("amit", "Amit")),
            ),
        )
        val added = listOf(SplitPersonWithPhone("Neha", "9876543210"))
        assertEquals(
            listOf("Bala", "Neha"),
            splitValidPicked(listOf(" bala ", "Ghost", "Neha", "bala"), snapshots, added),
        )
        assertEquals(
            listOf(SplitPersonWithPhone("Bala"), SplitPersonWithPhone("Neha", "9876543210")),
            splitPickedPeople(listOf("Bala", "neha"), snapshots, added),
        )
        assertTrue(splitShowsContinue(SplitAction.SHARED, pickedCount = 1, typedPicked = false))
        assertFalse(splitShowsContinue(SplitAction.LENT, pickedCount = 1, typedPicked = false))
        assertTrue(splitShowsContinue(SplitAction.LENT, pickedCount = 1, typedPicked = true))
        assertTrue(splitShowsContinue(SplitAction.LENT, pickedCount = 2, typedPicked = false))
        assertFalse(splitShowsContinue(SplitAction.PAID_BACK, pickedCount = 0, typedPicked = false))
    }

    @Test
    fun `pick state saver round trips picked added and typed name`() {
        val state = SplitPickState(
            picked = listOf("Bala", "Neha"),
            added = listOf(SplitPersonWithPhone("Neha", "9876543210")),
            typedPickName = "Neha",
        )
        val restored = decodeSplitPickState(encodeSplitPickState(state))
        assertEquals(state, restored)
        assertEquals(SplitPickState(), decodeSplitPickState(emptyList()))
        assertNull(decodeSplitPickState(encodeSplitPickState(SplitPickState())).typedPickName)
    }
}
