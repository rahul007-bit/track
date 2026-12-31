package app.track.app.ui.split

import app.track.app.FakeSplitDao
import app.track.app.MemorySplitPendingPhoneStore
import app.track.app.SplitInviteNotice
import app.track.app.SplitJoinCandidate
import app.track.app.SplitStore
import app.track.app.decodeSplitPendingPhones
import app.track.app.encodeSplitPendingPhones
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplitPeoplePhoneTest {

    @Test
    fun `contact numbers accept indian formats and refuse foreign numbers plainly`() {
        for (raw in listOf(
            "98000 00002",
            "9800000002",
            "098000 00002",
            "+91 98000 00002",
            "+919800000002",
            "91 98000 00002",
            "0091 98000 00002",
        )) {
            val parsed = parseSplitContactPhone(raw)
            assertEquals("9800000002", parsed.national, raw)
            assertNull(parsed.error, raw)
        }
        assertEquals(SPLIT_FOREIGN_PHONE_MESSAGE, parseSplitContactPhone("+1 415 555 0100").error)
        assertEquals(SPLIT_FOREIGN_PHONE_MESSAGE, parseSplitContactPhone("001 415 555 0100").error)
        assertEquals(SPLIT_BAD_PHONE_MESSAGE, parseSplitContactPhone("98000").error)
        assertEquals(SPLIT_BAD_PHONE_MESSAGE, parseSplitContactPhone("+91 98000").error)
        assertEquals(SPLIT_BAD_PHONE_MESSAGE, parseSplitContactPhone("+").error)
        assertEquals(SPLIT_BAD_PHONE_MESSAGE, parseSplitContactPhone("").error)
        assertEquals("Only +91 numbers can be invited.", SPLIT_FOREIGN_PHONE_MESSAGE)

        assertEquals("9800000002" to null, splitPhoneFieldUpdate("+91 98000 00002"))
        assertEquals("" to SPLIT_FOREIGN_PHONE_MESSAGE, splitPhoneFieldUpdate("+44 98000 00002"))
        assertEquals("+91 9800" to null, splitPhoneFieldUpdate("+91 9800"))
        assertEquals("98000" to null, splitPhoneFieldUpdate("98000"))
    }

    @Test
    fun `phone rules report own number duplicates and invalid fields at the field`() {
        assertNull(splitPersonPhoneErrorNational("9800000002", emptyList(), "+919800000001"))
        assertEquals(
            SPLIT_OWN_PHONE_MESSAGE,
            splitPersonPhoneErrorNational("9800000002", emptyList(), "+919800000002"),
        )
        assertEquals(
            SPLIT_DUPLICATE_PHONE_MESSAGE,
            splitPersonPhoneErrorNational("9800000002", listOf("+919800000002"), "+919800000001"),
        )
        assertEquals(
            SPLIT_BAD_PHONE_MESSAGE,
            splitPersonPhoneErrorNational("98000", listOf("+919800000002"), "+919800000001"),
        )
        assertEquals("That's your own number.", SPLIT_OWN_PHONE_MESSAGE)
        assertEquals("Already added.", SPLIT_DUPLICATE_PHONE_MESSAGE)
        assertNull(splitPersonPhoneErrorNational("", emptyList(), "+919800000001"))
    }

    @Test
    fun `waiting invite line shows the pretty number and invite will be sent`() {
        assertEquals("98000 00002", splitPhonePretty("9800000002"))
        assertEquals("98000 00002 · Invite will be sent", splitPhoneInviteListLine("9800000002"))
        assertEquals("+919800000002", splitPhoneE164("9800000002"))
        assertNull(splitPhoneE164("98000"))
        assertEquals("9800000002", splitPhoneFieldNational("+91 98000 00002"))
        assertEquals("9800000002", splitPhoneFieldNational("098000 00002"))
    }

    @Test
    fun `choose member copy covers one several blank and no candidates`() {
        val one = splitChooseMemberCopy(listOf(SplitJoinCandidate("m1", "Rahul")))
        assertEquals("Are you Rahul?", one.title)
        assertEquals(listOf("Yes, that's me"), one.candidateRows)
        assertEquals("I'm someone new", one.newRow)

        val several = splitChooseMemberCopy(
            listOf(SplitJoinCandidate("m1", "Rahul"), SplitJoinCandidate("m2", "Asha")),
        )
        assertEquals("Which one is you?", several.title)
        assertEquals(listOf("Rahul", "Asha"), several.candidateRows)
        assertEquals("I'm someone new", several.newRow)

        val blank = splitChooseMemberCopy(listOf(SplitJoinCandidate("m1", "  ")))
        assertEquals("Are you Someone?", blank.title)

        val none = splitChooseMemberCopy(emptyList())
        assertEquals("Which one is you?", none.title)
        assertTrue(none.candidateRows.isEmpty())
        assertEquals("I'm someone new", none.newRow)
    }

    @Test
    fun `savers keep choices notices and people with phones`() {
        val chosen = encodeSplitJoinCandidates(listOf(SplitJoinCandidate("m1", "Rahul")))
        assertEquals(
            listOf(SplitJoinCandidate("m1", "Rahul")),
            decodeSplitJoinCandidates(chosen),
        )
        assertTrue(decodeSplitJoinCandidates(encodeSplitJoinCandidates(emptyList()))!!.isEmpty())
        assertNull(decodeSplitJoinCandidates(encodeSplitJoinCandidates(null)))
        assertNull(decodeSplitJoinCandidates(listOf("1", "2", "m1")))

        val notice = SplitInviteNotice("Invite sent. They'll see it if they use track with this number.", false)
        assertEquals(notice, decodeSplitInviteNotice(encodeSplitInviteNotice(notice)!!))
        val error = SplitInviteNotice("No internet. Check your connection and try again.", true)
        assertEquals(error, decodeSplitInviteNotice(encodeSplitInviteNotice(error)!!))
        assertNull(encodeSplitInviteNotice(null))

        val people = listOf(
            SplitPersonWithPhone("Bhavna", "9800000002"),
            SplitPersonWithPhone("Chetan"),
        )
        assertEquals(people, decodeSplitPersonList(encodeSplitPersonList(people)))
    }

    @Test
    fun `create with phones stores only numbered people against their members`() = runBlocking {
        val dao = FakeSplitDao()
        val store = SplitStore(dao = dao, inTransaction = { block -> block() }, clock = { 1_000L })
        val pending = MemorySplitPendingPhoneStore()
        val group = (store.createGroup("Goa trip", "Aarav", listOf("Bhavna", "Chetan", "Divya")) as
            app.track.app.SplitResult.Ok).value
        val members = dao.membersOnce(group.id).filter { !it.isMe }
        val bhavna = members.first { it.name == "Bhavna" }
        val divya = members.first { it.name == "Divya" }

        val stored = storePendingPhonesForGroup(
            store,
            pending,
            group.id,
            listOf(
                SplitPersonWithPhone("Bhavna", "9800000002"),
                SplitPersonWithPhone("Chetan"),
                SplitPersonWithPhone("Divya", "9800000004"),
            ),
        )
        assertEquals(2, stored)
        assertEquals(
            mapOf(bhavna.id to "+919800000002", divya.id to "+919800000004"),
            pending.forGroup(group.id),
        )
        assertNull(pending.forGroup(group.id)[members.first { it.name == "Chetan" }.id])
        assertTrue(dao.membersOnce(group.id).none { "9800000002" in it.toString() || "9800000004" in it.toString() })

        val groupNoNumbers = (store.createGroup("Office", "Aarav", listOf("Esha")) as
            app.track.app.SplitResult.Ok).value
        assertEquals(
            0,
            storePendingPhonesForGroup(
                store,
                pending,
                groupNoNumbers.id,
                listOf(SplitPersonWithPhone("Esha")),
            ),
        )
        assertTrue(pending.forGroup(groupNoNumbers.id).isEmpty())
    }

    @Test
    fun `pending store encodes survives restart and clears`() {
        val entries = mapOf(
            "g1:m1" to "+919800000002",
            "g2:m2" to "+919800000004",
        )
        assertEquals(entries, decodeSplitPendingPhones(encodeSplitPendingPhones(entries)))

        val pending = MemorySplitPendingPhoneStore()
        pending.put("g1", "m1", "+919800000002")
        pending.put("g1", "m2", "+919800000004")
        pending.put("g2", "m3", "+919800000006")
        assertEquals(mapOf("m1" to "+919800000002", "m2" to "+919800000004"), pending.forGroup("g1"))
        assertEquals("+919800000006", pending.phoneFor("g2", "m3"))
        assertNotNull(pending.all()["g1:m1"])

        val restarted = MemorySplitPendingPhoneStore()
        for (entry in encodeSplitPendingPhones(pending.all())) restarted.putFromEncoded(entry)
        assertEquals(pending.all(), restarted.all())

        pending.remove("g1", "m1")
        assertNull(pending.phoneFor("g1", "m1"))
        pending.removeGroup("g1")
        assertTrue(pending.forGroup("g1").isEmpty())
        pending.clear()
        assertTrue(pending.all().isEmpty())
    }

    private fun MemorySplitPendingPhoneStore.putFromEncoded(entry: String) {
        val first = entry.indexOf('|')
        val second = entry.indexOf('|', first + 1)
        put(entry.substring(0, first), entry.substring(first + 1, second), entry.substring(second + 1))
    }
}
