package app.track.app.ui.split

import app.track.app.SplitActivityActions
import app.track.app.SplitActivityEntity
import app.track.app.SplitExpenseEntity
import app.track.app.SplitExpensePartEntity
import app.track.app.SplitExpensePayerEntity
import app.track.app.SplitExpenseRecord
import app.track.app.SplitGroupEntity
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitKinds
import app.track.app.SplitMemberEntity
import app.track.app.SplitPaymentEntity
import app.track.app.splitTransactionLinks
import app.track.core.split.SplitMethod
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplitLoanCopyTest {

    private val utc = ZoneId.of("UTC")
    private val dateMs = Instant.parse("${java.time.LocalDate.now().year}-12-19T12:00:00Z").toEpochMilli()

    private fun member(id: String, name: String, isMe: Boolean = false) = SplitMemberEntity(
        id = id,
        groupId = "g1",
        name = name,
        isMe = isMe,
        removed = false,
        updatedAtMs = 0L,
        deleted = false,
    )

    private val me = member("me", "Aarav", isMe = true)
    private val bala = member("bala", "Bala")
    private val amit = member("amit", "Amit")

    private fun snapshot(
        members: List<SplitMemberEntity> = listOf(me, bala, amit),
        expenses: List<SplitExpenseRecord> = emptyList(),
        payments: List<SplitPaymentEntity> = emptyList(),
        name: String = "Goa trip",
    ) = SplitGroupSnapshot(
        group = SplitGroupEntity(
            id = "g1",
            name = name,
            createdAtMs = 0L,
            updatedAtMs = 0L,
            deleted = false,
        ),
        members = members,
        expenses = expenses,
        payments = payments,
        netBalances = emptyMap(),
        transfers = emptyList(),
        lastActivityMs = dateMs,
    )

    private fun loanRecord(
        id: String = "e1",
        title: String = SPLIT_LOAN_DEFAULT_TITLE,
        amount: Long = 50_000L,
        lender: String = "me",
        borrower: String = "bala",
        transactionId: Long? = null,
    ) = SplitExpenseRecord(
        expense = SplitExpenseEntity(
            id = id,
            groupId = "g1",
            title = title,
            amountPaise = amount,
            dateMs = dateMs,
            method = SplitMethod.EXACT.name,
            transactionId = transactionId,
            updatedAtMs = 0L,
            deleted = false,
        ),
        parts = listOf(SplitExpensePartEntity(id, borrower, amount, 0L, false)),
        payers = listOf(SplitExpensePayerEntity(id, lender, amount, 0L, false)),
    )

    private fun sharedRecord(
        id: String = "s1",
        transactionId: Long? = null,
    ) = SplitExpenseRecord(
        expense = SplitExpenseEntity(
            id = id,
            groupId = "g1",
            title = "Dinner",
            amountPaise = 120_000L,
            dateMs = dateMs,
            method = SplitMethod.EQUAL.name,
            transactionId = transactionId,
            updatedAtMs = 0L,
            deleted = false,
        ),
        parts = listOf(
            SplitExpensePartEntity(id, "me", 0L, 0L, false),
            SplitExpensePartEntity(id, "bala", 0L, 0L, false),
        ),
        payers = listOf(SplitExpensePayerEntity(id, "me", 120_000L, 0L, false)),
    )

    private fun payment(id: String, from: String, to: String, amount: Long = 20_000L, tx: Long? = null) =
        SplitPaymentEntity(
            id = id,
            groupId = "g1",
            fromId = from,
            toId = to,
            amountPaise = amount,
            dateMs = dateMs,
            transactionId = tx,
            updatedAtMs = 0L,
            deleted = false,
        )

    @Test
    fun `loan rows describe money from each side and include the note`() {
        val group = snapshot()
        val lent = splitExpenseRowCopy(loanRecord(lender = "me", borrower = "bala"), group, utc)
        assertEquals("You lent Bala ₹500", lent.title)
        assertEquals("", lent.paidText)
        assertNull(lent.netText)
        assertTrue(lent.isLoan)
        assertFalse(lent.notInvolved)
        assertEquals("You lent Bala ₹500, 19 Dec", splitExpenseRowDescription(lent))

        val noted = splitExpenseRowCopy(
            loanRecord(title = "Taxi repair", lender = "me", borrower = "bala"),
            group,
            utc,
        )
        assertEquals("You lent Bala ₹500", noted.title)
        assertEquals("Taxi repair", noted.paidText)
        assertEquals("You lent Bala ₹500, 19 Dec · Taxi repair", splitExpenseRowDescription(noted))

        val borrowed = splitExpenseRowCopy(loanRecord(lender = "bala", borrower = "me"), group, utc)
        assertEquals("You borrowed ₹500 from Bala", borrowed.title)

        val betweenOthers = splitExpenseRowCopy(loanRecord(lender = "bala", borrower = "amit"), group, utc)
        assertEquals("Bala lent Amit ₹500", betweenOthers.title)
    }

    @Test
    fun `payments and person page read from the reader side`() {
        val incoming = payment("p1", "bala", "me")
        val outgoing = payment("p2", "me", "bala")
        val loan = loanRecord(lender = "me", borrower = "bala")
        val group = snapshot(expenses = listOf(loan), payments = listOf(incoming, outgoing))
        assertEquals("Bala paid you ₹200", splitPaymentRowCopy(incoming, group, utc).title)
        assertEquals("You paid Bala ₹200", splitPaymentRowCopy(outgoing, group, utc).title)

        val people = splitPeople(listOf(group))
        val balaPerson = people.first { it.name == "Bala" }
        val refs = splitPersonEntryRefs(balaPerson, listOf(group))
        assertEquals(setOf("e1", "p1", "p2"), refs.map { it.entry.id }.toSet())
        val loanRef = refs.first { it.entry.id == "e1" }
        val record = (loanRef.entry as SplitEntry.Expense).record
        assertEquals("You lent Bala ₹500", splitExpenseRowCopy(record, loanRef.snapshot, utc).title)
    }

    @Test
    fun `activity feed says lent or borrowed when the live loan record is known`() {
        val groupEntity = SplitGroupEntity(
            id = "g1",
            name = "Goa trip",
            createdAtMs = 0L,
            updatedAtMs = 0L,
            deleted = false,
        )
        val members = listOf(me, bala, amit)
        val loan = loanRecord(lender = "me", borrower = "bala")
        val live = snapshot(expenses = listOf(loan))
        val event = SplitActivityEntity(
            id = 1,
            groupId = "g1",
            atMs = dateMs,
            actorMemberId = "me",
            action = SplitActivityActions.ADDED,
            kind = SplitKinds.EXPENSE,
            recordId = loan.expense.id,
            text = SPLIT_LOAN_DEFAULT_TITLE,
            amountPaise = 50_000L,
            memberIds = "bala,me",
        )
        val feed = buildSplitActivityFeed(
            activity = listOf(event),
            groups = listOf(groupEntity),
            members = members,
            zone = utc,
            today = LocalDate.of(2026, 12, 20),
            snapshots = listOf(live),
        )
        assertEquals("You lent Bala ₹500", feed.rows.single().sentence)

        val notedEvent = event.copy(id = 2, text = "Taxi repair")
        val notedFeed = buildSplitActivityFeed(
            activity = listOf(notedEvent),
            groups = listOf(groupEntity),
            members = members,
            zone = utc,
            today = LocalDate.of(2026, 12, 20),
            snapshots = listOf(live),
        )
        assertEquals("You lent Bala ₹500 · Taxi repair", notedFeed.rows.single().sentence)

        val withoutLiveRecord = buildSplitActivityFeed(
            activity = listOf(event),
            groups = listOf(groupEntity),
            members = members,
            zone = utc,
            today = LocalDate.of(2026, 12, 20),
            snapshots = emptyList(),
        )
        assertEquals("You added Lent money, ₹500", withoutLiveRecord.rows.single().sentence)
    }

    @Test
    fun `transaction detail copy explains why linked loans and repayments are not counted`() {
        val lent = loanRecord(id = "e1", lender = "me", borrower = "bala", transactionId = 101L)
        val borrowed = loanRecord(id = "e2", lender = "bala", borrower = "me", transactionId = 102L, amount = 70_000L)
        val between = loanRecord(id = "e3", lender = "bala", borrower = "amit", transactionId = 103L)
        val shared = sharedRecord(id = "s1", transactionId = 104L)
        val repayIn = payment("p1", "bala", "me", tx = 105L)
        val repayOut = payment("p2", "me", "bala", tx = 106L)
        val group = snapshot(
            expenses = listOf(lent, borrowed, between, shared),
            payments = listOf(repayIn, repayOut),
        )
        val links = splitTransactionLinks(listOf(group))
        assertEquals(setOf(101L, 102L, 103L, 105L, 106L), links.excludedTransactionIds)
        val copies = splitTransactionDetailCopies(listOf(group), links)

        assertEquals("Lent to Bala", copies.getValue(101L).value)
        assertEquals("Not counted in totals: you lent Bala this money", copies.getValue(101L).excludedNote)

        assertEquals("Borrowed from Bala", copies.getValue(102L).value)
        assertEquals("Not counted in totals: you borrowed this from Bala", copies.getValue(102L).excludedNote)

        assertEquals("Bala lent Amit", copies.getValue(103L).value)
        assertEquals("Not counted in totals: Bala lent Amit this money", copies.getValue(103L).excludedNote)

        assertEquals("Edit split", copies.getValue(104L).value)
        assertNull(copies.getValue(104L).excludedNote)

        assertEquals("Bala paid you back", copies.getValue(105L).value)
        assertEquals("Not counted in totals: repayment from Bala", copies.getValue(105L).excludedNote)
        assertEquals("You paid Bala back", copies.getValue(106L).value)
        assertEquals("Not counted in totals: repayment to Bala", copies.getValue(106L).excludedNote)
    }

    @Test
    fun `loan draft stores the exact one-person shape with a default title and keeps the transaction link`() {
        val group = snapshot()
        val record = loanRecord(title = SPLIT_LOAN_DEFAULT_TITLE, transactionId = 77L)
        val draft = requireNotNull(loanDraftOf(record, group))
        assertEquals(SplitLoanKind.LENT, draft.kind)
        assertEquals("bala", draft.personId)
        assertEquals("", draft.note)
        val stored = requireNotNull(draft.toStoreDraft(group.members))
        assertEquals("Lent money", stored.title)
        assertEquals(SplitMethod.EXACT, stored.method)
        assertEquals(mapOf("me" to 50_000L), stored.payers)
        assertEquals(mapOf("bala" to 50_000L), stored.parts)
        assertEquals(77L, stored.transactionId)
        assertEquals(record.expense.id, stored.id)

        val borrowedFromRecord = requireNotNull(
            loanDraftOf(
                loanRecord(title = "Train ticket", lender = "bala", borrower = "me"),
                group,
            ),
        )
        assertEquals(SplitLoanKind.BORROWED, borrowedFromRecord.kind)
        assertEquals("bala", borrowedFromRecord.personId)
        assertEquals("Train ticket", borrowedFromRecord.note)
        assertEquals("Train ticket", borrowedFromRecord.toStoreDraft(group.members)?.title)

        val fromPayment = LoanDraft(
            dateMs = dateMs,
            groupId = "g1",
            personId = "bala",
            kind = SplitLoanKind.BORROWED,
            amountText = "700",
            transactionId = 88L,
        )
        val fromPaymentStored = requireNotNull(fromPayment.toStoreDraft(group.members))
        assertEquals(mapOf("bala" to 70_000L), fromPaymentStored.payers)
        assertEquals(mapOf("me" to 70_000L), fromPaymentStored.parts)
        assertEquals("Lent money", fromPaymentStored.title)
        assertEquals(88L, fromPaymentStored.transactionId)
        assertTrue(requireNotNull(fromPayment.previewLoan(group.members)).isBorrower("me"))
        assertEquals("You borrowed ₹700 from Bala", fromPayment.previewSentence(group.members))
    }
}
