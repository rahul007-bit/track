package app.track.app.ui.split

import app.track.app.FakeSplitDao
import app.track.app.SplitActivityActions
import app.track.app.SplitActivityEntity
import app.track.app.SplitExpenseEntity
import app.track.app.SplitExpensePartEntity
import app.track.app.SplitExpensePayerEntity
import app.track.app.SplitGroupEntity
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitKinds
import app.track.app.SplitMemberEntity
import app.track.app.SplitPaymentDraft
import app.track.app.SplitPaymentEntity
import app.track.app.SplitResult
import app.track.app.SplitStore
import app.track.app.buildSplitSnapshot
import app.track.app.splitTransactionLinks
import app.track.core.split.SplitMethod
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RepaymentMatchTest {

    private val utc = ZoneOffset.UTC
    private val baseMs = Instant.parse("${java.time.LocalDate.now().year}-12-28T12:00:00Z").toEpochMilli()
    private val dayMs = 24L * 60L * 60L * 1000L

    private fun member(id: String, name: String, isMe: Boolean = false, groupId: String = "g1") =
        SplitMemberEntity(
            id = id,
            groupId = groupId,
            name = name,
            isMe = isMe,
            removed = false,
            updatedAtMs = 0L,
            deleted = false,
        )

    private val me = member("me", "You", isMe = true)
    private val bala = member("bala", "Bala")

    private fun payment(
        id: String,
        groupId: String = "g1",
        from: String = "bala",
        to: String = "me",
        amount: Long = 50_000L,
        dateMs: Long = baseMs,
        transactionId: Long? = null,
        deleted: Boolean = false,
    ) = SplitPaymentEntity(
        id = id,
        groupId = groupId,
        fromId = from,
        toId = to,
        amountPaise = amount,
        dateMs = dateMs,
        transactionId = transactionId,
        updatedAtMs = 0L,
        deleted = deleted,
    )

    private fun snapshot(
        id: String = "g1",
        name: String = "Coorg trip",
        members: List<SplitMemberEntity> = listOf(me, bala),
        payments: List<SplitPaymentEntity> = emptyList(),
        loans: List<Triple<String, String, Long>> = emptyList(),
    ): SplitGroupSnapshot {
        val expenses = loans.mapIndexed { index, (lender, borrower, amount) ->
            SplitExpenseEntity(
                id = "e$id$index",
                groupId = id,
                title = "Lent money",
                amountPaise = amount,
                dateMs = baseMs,
                method = SplitMethod.EXACT.name,
                transactionId = null,
                updatedAtMs = 0L,
                deleted = false,
            ) to (lender to borrower)
        }
        val parts = expenses.mapIndexed { index, (expense, ids) ->
            SplitExpensePartEntity(expense.id, ids.second, expense.amountPaise, 0L, false)
        }
        val payers = expenses.mapIndexed { index, (expense, ids) ->
            SplitExpensePayerEntity(expense.id, ids.first, expense.amountPaise, 0L, false)
        }
        return buildSplitSnapshot(
            group = SplitGroupEntity(
                id = id,
                name = name,
                createdAtMs = 0L,
                updatedAtMs = 0L,
                deleted = false,
            ),
            members = members.map { it.copy(groupId = id) },
            expenses = expenses.map { it.first },
            parts = parts,
            payers = payers,
            payments = payments.map { it.copy(groupId = id) },
        )
    }

    private fun paymentEvent(
        id: Long,
        recordId: String,
        actor: String?,
        groupId: String = "g1",
        atMs: Long = baseMs,
    ) = SplitActivityEntity(
        id = id,
        groupId = groupId,
        atMs = atMs,
        actorMemberId = actor,
        action = SplitActivityActions.ADDED,
        kind = SplitKinds.PAYMENT,
        recordId = recordId,
        amountPaise = 50_000L,
    )

    @Test
    fun `target choices follow simplified balances in the payment direction`() {
        val coorg = snapshot(
            id = "coorg",
            name = "Coorg trip",
            loans = listOf(Triple("me", "bala", 50_000L)),
        )
        val direct = snapshot(
            id = "direct",
            name = "",
            loans = listOf(Triple("me", "bala", 20_000L)),
        )
        val opposite = snapshot(
            id = "opp",
            name = "Office",
            loans = listOf(Triple("bala", "me", 30_000L)),
        )
        val zero = snapshot(id = "zero", name = "Zero")
        val all = listOf(coorg, direct, opposite, zero)

        val incoming = splitRepaymentTargetChoices(all, " bala ", friendPaysMe = true)
        assertEquals(listOf("Coorg trip", "Just the two of you"), incoming.map { it.placeLabel })
        assertEquals(listOf("Bala owes you ₹500", "Bala owes you ₹200"), incoming.map { it.owedText })
        assertEquals(listOf(50_000L, 20_000L), incoming.map { it.netPaise })
        assertEquals("coorg", incoming.first().groupId)

        val outgoing = splitRepaymentTargetChoices(all, "BALA", friendPaysMe = false)
        assertEquals(listOf("Office"), outgoing.map { it.placeLabel })
        assertEquals(listOf("You owe Bala ₹300"), outgoing.map { it.owedText })
        assertEquals(listOf(-30_000L), outgoing.map { it.netPaise })

        val one = planRepaymentTarget(listOf(coorg), "Bala", friendPaysMe = true)
        assertTrue(one is RepaymentTargetPlan.Use)
        assertEquals("coorg", (one as RepaymentTargetPlan.Use).target.groupId)

        val several = planRepaymentTarget(listOf(coorg, direct), "Bala", friendPaysMe = true)
        assertTrue(several is RepaymentTargetPlan.Choose)
        assertEquals(2, (several as RepaymentTargetPlan.Choose).choices.size)

        assertEquals(RepaymentTargetPlan.Direct, planRepaymentTarget(listOf(opposite, zero), "Bala", friendPaysMe = true))
        assertEquals(RepaymentTargetPlan.Direct, planRepaymentTarget(emptyList(), "Bala", friendPaysMe = false))
    }

    @Test
    fun `target summary predicts overpayment partial payment and settled from simplified transfers`() {
        val coorg = snapshot(
            id = "coorg",
            name = "Coorg trip",
            loans = listOf(Triple("me", "bala", 50_000L)),
        )
        val memberId = coorg.activeMembers.single { !it.isMe }.id

        val over = splitRepaymentTargetSummary(coorg, memberId, "Bala", friendPaysMe = true, amountPaise = 70_000L)
        assertEquals("Coorg trip", over.placeLabel)
        assertEquals("Bala owes you ₹500", over.currentLine)
        assertEquals(-20_000L, over.afterNetPaise)
        assertEquals("You'll owe Bala ₹200 after this", over.resultLine)
        assertTrue(over.resultOverpaid)

        val exact = splitRepaymentTargetSummary(coorg, memberId, "Bala", friendPaysMe = true, amountPaise = 50_000L)
        assertEquals(0L, exact.afterNetPaise)
        assertEquals("Settled up after this", exact.resultLine)
        assertFalse(exact.resultOverpaid)

        val partial = splitRepaymentTargetSummary(coorg, memberId, "Bala", friendPaysMe = true, amountPaise = 30_000L)
        assertEquals(20_000L, partial.afterNetPaise)
        assertEquals("Bala will still owe you ₹200", partial.resultLine)
        assertFalse(partial.resultOverpaid)

        val borrowed = snapshot(
            id = "borrowed",
            name = "Coorg trip",
            loans = listOf(Triple("bala", "me", 50_000L)),
        )
        val borrowedMember = borrowed.activeMembers.single { !it.isMe }.id
        val outOver = splitRepaymentTargetSummary(
            borrowed,
            borrowedMember,
            "Bala",
            friendPaysMe = false,
            amountPaise = 70_000L,
        )
        assertEquals("You owe Bala ₹500", outOver.currentLine)
        assertEquals(20_000L, outOver.afterNetPaise)
        assertEquals("Bala will owe you ₹200 after this", outOver.resultLine)
        assertTrue(outOver.resultOverpaid)

        val zero = snapshot(id = "zero", name = "Coorg trip")
        val zeroMember = zero.activeMembers.single { !it.isMe }.id
        val zeroOver = splitRepaymentTargetSummary(zero, zeroMember, "Bala", friendPaysMe = true, amountPaise = 50_000L)
        assertNull(zeroOver.currentLine)
        assertEquals(-50_000L, zeroOver.afterNetPaise)
        assertEquals("You'll owe Bala ₹500 after this", zeroOver.resultLine)
        assertTrue(zeroOver.resultOverpaid)
    }

    @Test
    fun `payment matches check direction amount three day edges linked deleted and several groups`() {
        val coorg = snapshot(
            id = "coorg",
            name = "Coorg trip",
            payments = listOf(payment("p-edge-plus", groupId = "coorg", dateMs = baseMs + 3 * dayMs)),
        )
        val goa = snapshot(
            id = "goa",
            name = "Goa trip",
            payments = listOf(payment("p-edge-minus", groupId = "goa", dateMs = baseMs - 3 * dayMs)),
        )
        val out = snapshot(
            id = "out",
            name = "Office",
            payments = listOf(payment("p-out", groupId = "out", dateMs = baseMs - 3 * dayMs - 1L)),
        )
        val reversed = snapshot(
            id = "rev",
            name = "Reversed",
            payments = listOf(payment("p-rev", groupId = "rev", from = "me", to = "bala")),
        )
        val linked = snapshot(
            id = "linked",
            name = "Linked",
            payments = listOf(payment("p-linked", groupId = "linked", transactionId = 9L)),
        )
        val deleted = snapshot(
            id = "deleted",
            name = "Deleted",
            payments = listOf(payment("p-deleted", groupId = "deleted", deleted = true)),
        )
        val wrongAmount = snapshot(
            id = "amount",
            name = "Wrong amount",
            payments = listOf(payment("p-amount", groupId = "amount", amount = 10_000L)),
        )
        val direct = snapshot(
            id = "direct",
            name = "",
            payments = listOf(payment("p-direct", groupId = "direct", dateMs = baseMs + dayMs)),
        )
        val snapshots = listOf(coorg, goa, out, reversed, linked, deleted, wrongAmount, direct)

        val matches = splitPaymentMatchesForPerson(
            snapshots = snapshots,
            personName = "Bala",
            friendPaysMe = true,
            amountPaise = 50_000L,
            bankDateMs = baseMs,
        )
        assertEquals(setOf("p-edge-plus", "p-edge-minus", "p-direct"), matches.map { it.payment.id }.toSet())
        val directMatch = matches.first { it.payment.id == "p-direct" }
        assertEquals("Just the two of you", directMatch.placeLabel)
        assertEquals(
            "There's already a ₹500 payment from Bala on 29 Dec. Is it the same payment?",
            splitPaymentMatchQuestion(directMatch, "Bala", utc),
        )
        val namedMatch = matches.first { it.payment.id == "p-edge-plus" }
        assertEquals(
            "Coorg trip already has a ₹500 payment from Bala on 31 Dec. Is it the same payment?",
            splitPaymentMatchQuestion(namedMatch, "Bala", utc),
        )

        val outgoing = splitPaymentMatchesForPerson(
            snapshots = listOf(reversed, coorg),
            personName = "Bala",
            friendPaysMe = false,
            amountPaise = 50_000L,
            bankDateMs = baseMs,
        )
        assertEquals(listOf("p-rev"), outgoing.map { it.payment.id })
        assertEquals(
            "Reversed already has a ₹500 payment to Bala on 28 Dec. Is it the same payment?",
            splitPaymentMatchQuestion(outgoing.single(), "Bala", utc),
        )
    }

    @Test
    fun `settle up duplicate check matches same direction amount and three day window`() {
        val snap = snapshot(
            id = "g1",
            name = "Coorg trip",
            payments = listOf(
                payment("p1", from = "me", to = "bala", dateMs = baseMs, transactionId = 9L),
                payment("p2", from = "me", to = "bala", dateMs = baseMs - 3 * dayMs),
                payment("p3", from = "me", to = "bala", dateMs = baseMs + 3 * dayMs + 1L),
                payment("p4", from = "bala", to = "me", dateMs = baseMs),
                payment("p5", from = "me", to = "bala", dateMs = baseMs, amount = 10_000L),
                payment("p6", from = "me", to = "bala", dateMs = baseMs, deleted = true),
            ),
        )
        val duplicates = splitSettleUpDuplicatePayments(
            snapshot = snap,
            fromId = "me",
            toId = "bala",
            amountPaise = 50_000L,
            dateMs = baseMs,
        )
        assertEquals(listOf("p2", "p1"), duplicates.map { it.id })
        val question = splitSettleUpDuplicateQuestion(snap, duplicates.last(), utc)
        assertEquals("Coorg trip already has a ₹500 payment to Bala on 28 Dec. Add another?", question)
        val fromBala = splitSettleUpDuplicateQuestion(snap, payment("pb", from = "bala", to = "me"), utc)
        assertEquals("Coorg trip already has a ₹500 payment from Bala on 28 Dec. Add another?", fromBala)

        val direct = snapshot(id = "direct", name = "")
        val directQuestion = splitSettleUpDuplicateQuestion(
            direct,
            payment("pd", groupId = "direct", from = "bala", to = "me", dateMs = baseMs),
            utc,
        )
        assertEquals("There's already a ₹500 payment from Bala on 28 Dec. Add another?", directQuestion)

        val amit = member("amit", "Amit")
        val thirdParty = snapshot(
            id = "third",
            name = "Coorg trip",
            members = listOf(me, bala, amit),
        )
        val thirdQuestion = splitSettleUpDuplicateQuestion(
            thirdParty,
            payment("pt", groupId = "third", from = "bala", to = "amit", dateMs = baseMs),
            utc,
        )
        assertEquals(
            "Coorg trip already has a ₹500 payment from Bala to Amit on 28 Dec. Add another?",
            thirdQuestion,
        )

        val thirdMatch = SplitPaymentMatch(
            payment = payment("pt", from = "bala", to = "amit", dateMs = baseMs),
            groupId = "third",
            memberId = "bala",
            placeLabel = "Coorg trip",
            isDirect = false,
            fromName = "Bala",
            toName = "Amit",
            meId = "me",
        )
        assertEquals(
            "Coorg trip already has a ₹500 payment from Bala to Amit on 28 Dec. Is it the same payment?",
            splitPaymentMatchQuestion(thirdMatch, "Bala", utc),
        )
        val thirdDirect = thirdMatch.copy(placeLabel = "Just the two of you", isDirect = true)
        assertEquals(
            "There's already a ₹500 payment from Bala to Amit on 28 Dec. Is it the same payment?",
            splitPaymentMatchQuestion(thirdDirect, "Bala", utc),
        )
    }

    @Test
    fun `link twin picks nearest date then smallest id and skips linked or deleted twins`() {
        val deleted = payment("deleted", transactionId = 77L)
        val twin = findPaymentLinkTwin(
            deleted = deleted,
            livePayments = listOf(
                payment("a-far", dateMs = baseMs + 3 * dayMs, transactionId = null),
                payment("z-near", dateMs = baseMs + dayMs, transactionId = null),
                payment("b-tie", dateMs = baseMs - dayMs, transactionId = null),
                payment("c-tie", dateMs = baseMs + dayMs, transactionId = null),
                payment("linked", dateMs = baseMs, transactionId = 88L),
                payment("gone", dateMs = baseMs, transactionId = null, deleted = true),
                payment("reverse", from = "me", to = "bala", dateMs = baseMs, transactionId = null),
                payment("wrong-amount", amount = 10_000L, dateMs = baseMs, transactionId = null),
                payment("too-far", dateMs = baseMs + 3 * dayMs + 1L, transactionId = null),
            ),
        )
        assertNotNull(twin)
        assertEquals("b-tie", twin!!.id)
        assertEquals(77L, deleted.transactionId)
    }

    @Test
    fun `duplicate payment pairs need different known actors and read from reader side`() {
        val first = payment("a1", from = "bala", to = "me", dateMs = baseMs)
        val second = payment("a2", from = "bala", to = "me", dateMs = baseMs + 3 * dayMs)
        val snap = snapshot(id = "g1", name = "Coorg trip", payments = listOf(first, second))
        val activity = listOf(
            paymentEvent(1, "a1", actor = "bala"),
            paymentEvent(2, "a2", actor = "me"),
        )
        val pairs = splitDuplicatePaymentPairs(snap, activity)
        assertEquals(1, pairs.size)
        assertEquals("a1:a2", pairs.single().key)
        assertEquals(
            "Two payments of ₹500 from Bala. Same one?",
            splitDuplicatePaymentPairLine(snap, pairs.single()),
        )

        assertTrue(splitDuplicatePaymentPairs(snap, activity.map { it.copy(actorMemberId = "me") }).isEmpty())
        assertTrue(splitDuplicatePaymentPairs(snap, listOf(activity.first())).isEmpty())
        val wrongDirection = snap.copy(payments = listOf(first, second.copy(fromId = "me", toId = "bala")))
        assertTrue(splitDuplicatePaymentPairs(wrongDirection, activity).isEmpty())
        val tooFar = snap.copy(payments = listOf(first, second.copy(dateMs = baseMs + 3 * dayMs + 1L)))
        assertTrue(splitDuplicatePaymentPairs(tooFar, activity).isEmpty())
        val deleted = snap.copy(payments = listOf(first, second.copy(deleted = true)))
        assertTrue(splitDuplicatePaymentPairs(deleted, activity).isEmpty())

        val outSnap = snapshot(
            id = "g2",
            name = "Coorg trip",
            payments = listOf(
                payment("b1", groupId = "g2", from = "me", to = "bala"),
                payment("b2", groupId = "g2", from = "me", to = "bala"),
            ),
        )
        val outPairs = splitDuplicatePaymentPairs(
            outSnap,
            listOf(
                paymentEvent(3, "b1", actor = "me", groupId = "g2"),
                paymentEvent(4, "b2", actor = "bala", groupId = "g2"),
            ),
        )
        assertEquals(
            "Two payments of ₹500 to Bala. Same one?",
            splitDuplicatePaymentPairLine(outSnap, outPairs.single()),
        )

        val amit = member("amit", "Amit")
        val thirdSnap = snapshot(
            id = "g3",
            name = "Coorg trip",
            members = listOf(me, bala, amit),
            payments = listOf(
                payment("c1", groupId = "g3", from = "bala", to = "amit"),
                payment("c2", groupId = "g3", from = "bala", to = "amit"),
            ),
        )
        val thirdPairs = splitDuplicatePaymentPairs(
            thirdSnap,
            listOf(
                paymentEvent(5, "c1", actor = "bala", groupId = "g3"),
                paymentEvent(6, "c2", actor = "amit", groupId = "g3"),
            ),
        )
        assertEquals(
            "Two payments of ₹500 from Bala to Amit. Same one?",
            splitDuplicatePaymentPairLine(thirdSnap, thirdPairs.single()),
        )
    }

    @Test
    fun `duplicate removal plan always deletes the larger id and moves the link if needed`() {
        val small = payment("aaa", transactionId = 11L)
        val large = payment("zzz", transactionId = null)
        val planKeepSmall = planDuplicatePaymentRemoval(small, large)
        assertEquals("aaa", planKeepSmall.keepId)
        assertEquals("zzz", planKeepSmall.deleteId)
        assertNull(planKeepSmall.linkToMove)

        val planMove = planDuplicatePaymentRemoval(
            small.copy(transactionId = null),
            large.copy(transactionId = 22L),
        )
        assertEquals("aaa", planMove.keepId)
        assertEquals("zzz", planMove.deleteId)
        assertEquals(22L, planMove.linkToMove)

        val bothLinked = planDuplicatePaymentRemoval(
            small.copy(transactionId = 11L),
            large.copy(transactionId = 22L),
        )
        assertNull(bothLinked.linkToMove)
    }

    private class StorePhone {
        val dao = FakeSplitDao()
        var changed = 0
        val store = SplitStore(
            dao = dao,
            clock = { 2_000L },
            onChanged = { changed++ },
        )
    }

    @Test
    fun `simultaneous duplicate removal on two phones deletes the same id and moves each local link`() = runBlocking {
        suspend fun setup(linkOn: String): StorePhone {
            val phone = StorePhone()
            val group = SplitGroupEntity("g1", "Coorg trip", 0L, 0L, deleted = false)
            val meRow = member("me", "You", isMe = true).copy(groupId = "g1")
            val balaRow = member("bala", "Bala").copy(groupId = "g1")
            phone.dao.upsertGroup(group)
            phone.dao.upsertMember(meRow)
            phone.dao.upsertMember(balaRow)
            val pSmall = payment("aaa", transactionId = if (linkOn == "aaa") 11L else null).copy(pending = false, updatedAtMs = 1_000L)
            val pLarge = payment("zzz", transactionId = if (linkOn == "zzz") 22L else null).copy(pending = false, updatedAtMs = 1_000L)
            phone.dao.upsertPayment(pSmall)
            phone.dao.upsertPayment(pLarge)
            return phone
        }
        val phoneA = setup("aaa")
        val phoneB = setup("zzz")
        assertTrue(phoneA.store.removeDuplicatePayment("aaa", "zzz") is SplitResult.Ok)
        assertTrue(phoneB.store.removeDuplicatePayment("zzz", "aaa") is SplitResult.Ok)

        for ((phone, expectedLink) in listOf(phoneA to 11L, phoneB to 22L)) {
            val kept = phone.dao.paymentIncludingDeleted("aaa")!!
            val removed = phone.dao.paymentIncludingDeleted("zzz")!!
            assertFalse(kept.deleted)
            assertEquals(expectedLink, kept.transactionId)
            assertEquals(1_000L, kept.updatedAtMs)
            assertFalse(kept.pending)
            assertTrue(removed.deleted)
            assertEquals(2_000L, removed.updatedAtMs)
            assertTrue(removed.pending)
            assertNull(removed.transactionId)
            assertEquals(listOf("zzz"), phone.dao.activities.filter { it.action == SplitActivityActions.DELETED }.map { it.recordId })
            assertEquals(1, phone.changed)
        }
        val linksA = splitTransactionLinks(phoneA.store.observeGroupSnapshots().first())
        assertEquals(setOf(11L), linksA.excludedTransactionIds)
    }

    @Test
    fun `linking and unlinking an existing payment changes only the local link and totals`() = runBlocking {
        val phone = StorePhone()
        val group = SplitGroupEntity("g1", "Coorg trip", 0L, 0L, deleted = false)
        phone.dao.upsertGroup(group)
        phone.dao.upsertMember(member("me", "You", isMe = true).copy(groupId = "g1"))
        val balaRow = member("bala", "Bala").copy(groupId = "g1")
        phone.dao.upsertMember(balaRow)
        val payment = phone.store.recordPayment(
            SplitPaymentDraft("g1", "bala", "me", 50_000L, baseMs),
        ).let { (it as SplitResult.Ok).value }
        phone.dao.upsertPayment(payment.copy(pending = false, updatedAtMs = 1_000L))
        val activityBefore = phone.dao.activities.size
        phone.changed = 0

        assertTrue(phone.store.linkPaymentTransactionId(payment.id, 77L) is SplitResult.Ok)
        val linked = phone.dao.paymentIncludingDeleted(payment.id)!!
        assertEquals(77L, linked.transactionId)
        assertEquals(1_000L, linked.updatedAtMs)
        assertFalse(linked.pending)
        assertEquals(activityBefore, phone.dao.activities.size)
        assertEquals(0, phone.changed)
        assertEquals(setOf(77L), splitTransactionLinks(phone.store.observeGroupSnapshots().first()).excludedTransactionIds)
        // Linking a second time does not overwrite the existing local link.
        phone.store.linkPaymentTransactionId(payment.id, 88L)
        assertEquals(77L, phone.dao.paymentIncludingDeleted(payment.id)!!.transactionId)

        assertTrue(phone.store.clearPaymentTransactionId(payment.id) is SplitResult.Ok)
        val unlinked = phone.dao.paymentIncludingDeleted(payment.id)!!
        assertNull(unlinked.transactionId)
        assertEquals(1_000L, unlinked.updatedAtMs)
        assertFalse(unlinked.pending)
        assertEquals(activityBefore, phone.dao.activities.size)
        assertEquals(0, phone.changed)
        assertTrue(splitTransactionLinks(phone.store.observeGroupSnapshots().first()).excludedTransactionIds.isEmpty())
        assertTrue(phone.dao.payment(payment.id) != null)
    }
}
