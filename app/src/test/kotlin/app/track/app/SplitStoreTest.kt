package app.track.app

import app.track.core.split.SplitError
import app.track.core.split.SplitMethod
import app.track.core.split.Transfer
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplitStoreTest {

    @Test
    fun createGroupSavesEveryoneTogether() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav", listOf(" Amit ", "", "Priya")).ok()
        val members = f.store.observeGroup(group.id).first()!!.activeMembers
        assertEquals(setOf("Aarav", "Amit", "Priya"), members.map { it.name }.toSet())
        assertEquals(listOf("Aarav"), members.filter { it.isMe }.map { it.name })
        assertEquals(3, members.map { it.id }.toSet().size)
    }

    @Test
    fun `create group makes one me member with random uuids`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("  Goa Trip  ", "  Aarav  ").ok()
        assertEquals("Goa Trip", group.name)
        assertEquals(1_000L, group.createdAtMs)
        assertEquals(1_000L, group.updatedAtMs)
        assertFalse(group.deleted)
        UUID.fromString(group.id)

        val me = f.state.members.values.single()
        assertEquals(group.id, me.groupId)
        assertEquals("Aarav", me.name)
        assertTrue(me.isMe)
        assertFalse(me.removed)
        assertFalse(me.deleted)
        assertEquals(1_000L, me.updatedAtMs)
        UUID.fromString(me.id)
        assertNotEquals(group.id, me.id)

        f.nowMs = 2_000L
        val other = f.store.createGroup("Office Lunch", "Aarav").ok()
        assertNotEquals(group.id, other.id)
        assertEquals(2_000L, other.createdAtMs)
        assertEquals(listOf(other.id, group.id), f.store.observeGroups().first().map { it.id })
    }

    @Test
    fun `blank names are rejected and rename bumps updated time`() = runBlocking {
        val f = Fixture()
        assertEquals(SplitStoreError.BlankName, f.store.createGroup("   ", "Aarav").failure())
        assertEquals(SplitStoreError.BlankName, f.store.createGroup("Goa Trip", " ").failure())
        assertTrue(f.state.groups.isEmpty())
        assertTrue(f.state.members.isEmpty())

        val group = f.store.createGroup("Goa Trip", "Aarav").ok()
        f.nowMs = 5_000L
        assertEquals(SplitStoreError.BlankName, f.store.addMember(group.id, "  ").failure())
        assertEquals(SplitStoreError.GroupNotFound, f.store.addMember("missing", "Bhavna").failure())
        assertEquals(SplitStoreError.GroupNotFound, f.store.renameGroup("missing", "New").failure())
        assertEquals(SplitStoreError.BlankName, f.store.renameGroup(group.id, " ").failure())
        assertEquals(1_000L, f.state.groups.getValue(group.id).updatedAtMs)
        assertEquals(1, f.state.members.size)

        val bhavna = f.store.addMember(group.id, "  Bhavna  ").ok()
        assertEquals("Bhavna", bhavna.name)
        assertFalse(bhavna.isMe)
        assertEquals(5_000L, bhavna.updatedAtMs)
        f.store.renameGroup(group.id, "  Goa  ").ok()
        assertEquals("Goa", f.state.groups.getValue(group.id).name)
        assertEquals(5_000L, f.state.groups.getValue(group.id).updatedAtMs)
        assertEquals(1_000L, f.state.groups.getValue(group.id).createdAtMs)

        val me = f.state.members.values.single { it.isMe }
        assertEquals(SplitStoreError.BlankName, f.store.renameMember(me.id, "").failure())
        assertEquals(SplitStoreError.MemberNotFound, f.store.renameMember("missing", "X").failure())
        f.nowMs = 6_000L
        f.store.renameMember(me.id, "Aarav K").ok()
        val renamed = f.state.members.getValue(me.id)
        assertEquals("Aarav K", renamed.name)
        assertEquals(6_000L, renamed.updatedAtMs)
        assertTrue(renamed.isMe)
    }

    @Test
    fun `save expense stores row parts and payers and snapshot balances come from engine`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav").ok()
        val me = f.state.members.values.single { it.isMe }
        val bhavna = f.store.addMember(group.id, "Bhavna").ok()
        val chetan = f.store.addMember(group.id, "Chetan").ok()
        val saved = f.store.saveExpense(
            SplitExpenseDraft(
                groupId = group.id,
                title = "  Dinner  ",
                amountPaise = 120_000,
                dateMs = 1_766_000_000_000L,
                payers = mapOf(me.id to 120_000L),
                method = SplitMethod.EQUAL,
                parts = linkedMapOf(me.id to 0L, bhavna.id to 0L, chetan.id to 0L),
                transactionId = 42L,
            ),
        ).ok()
        UUID.fromString(saved.id)
        assertEquals("Dinner", saved.title)
        assertEquals("EQUAL", saved.method)
        assertEquals(42L, saved.transactionId)
        assertEquals(120_000L, saved.amountPaise)
        assertEquals(group.id, saved.groupId)
        assertEquals(1_000L, saved.updatedAtMs)
        assertFalse(saved.deleted)
        assertEquals(1, f.state.expenses.size)
        assertEquals(3, f.state.parts.size)
        assertTrue(f.state.parts.values.all { it.expenseId == saved.id && !it.deleted && it.value == 0L })
        assertEquals(1, f.state.payers.size)
        val payer = f.state.payers.values.single()
        assertEquals(saved.id, payer.expenseId)
        assertEquals(me.id, payer.memberId)
        assertEquals(120_000L, payer.amountPaise)
        assertEquals(1_000L, payer.updatedAtMs)
        assertFalse(payer.deleted)

        val snapshot = f.store.observeGroup(group.id).first()!!
        assertEquals(group.id, snapshot.group.id)
        assertEquals(setOf(me.id, bhavna.id, chetan.id), snapshot.members.map { it.id }.toSet())
        assertEquals(3, snapshot.activeMembers.size)
        val record = snapshot.expenses.single()
        assertEquals(saved.id, record.expense.id)
        assertEquals(3, record.parts.size)
        assertEquals(1, record.payers.size)
        assertEquals(me.id, record.payers.single().memberId)
        assertEquals(120_000L, record.payers.single().amountPaise)
        assertFalse(record.payers.single().deleted)
        assertTrue(snapshot.payments.isEmpty())
        assertEquals(80_000L, snapshot.netBalances[me.id])
        assertEquals(-40_000L, snapshot.netBalances[bhavna.id])
        assertEquals(-40_000L, snapshot.netBalances[chetan.id])
        assertEquals(
            setOf(
                Triple(bhavna.id, me.id, 40_000L),
                Triple(chetan.id, me.id, 40_000L),
            ),
            snapshot.transfers.asTriples().toSet(),
        )
        assertEquals(1_766_000_000_000L, snapshot.lastActivityMs)
    }

    @Test
    fun `edit expense keeps the id and soft-deletes dropped parts and payers`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav").ok()
        val me = f.state.members.values.single { it.isMe }
        val bhavna = f.store.addMember(group.id, "Bhavna").ok()
        val chetan = f.store.addMember(group.id, "Chetan").ok()
        val original = f.store.saveExpense(
            SplitExpenseDraft(
                groupId = group.id,
                title = "Dinner",
                amountPaise = 120_000,
                dateMs = 1_000L,
                payers = mapOf(me.id to 120_000L),
                method = SplitMethod.EQUAL,
                parts = mapOf(me.id to 0L, bhavna.id to 0L, chetan.id to 0L),
            ),
        ).ok()

        f.nowMs = 9_000L
        val edited = f.store.saveExpense(
            SplitExpenseDraft(
                id = original.id,
                groupId = group.id,
                title = "Dinner and cab",
                amountPaise = 90_000,
                dateMs = 2_000L,
                payers = mapOf(bhavna.id to 90_000L),
                method = SplitMethod.EXACT,
                parts = mapOf(me.id to 30_000L, bhavna.id to 60_000L),
                transactionId = 7L,
            ),
        ).ok()
        assertEquals(original.id, edited.id)
        assertEquals(9_000L, edited.updatedAtMs)
        assertEquals(1, f.state.expenses.size)
        val stored = f.state.expenses.getValue(original.id)
        assertEquals("Dinner and cab", stored.title)
        assertEquals("EXACT", stored.method)
        assertEquals(90_000L, stored.amountPaise)
        assertEquals(2_000L, stored.dateMs)
        assertEquals(7L, stored.transactionId)
        assertFalse(stored.deleted)

        assertEquals(3, f.state.parts.size)
        val chetanPart = f.state.parts.getValue(original.id to chetan.id)
        assertTrue(chetanPart.deleted)
        assertEquals(9_000L, chetanPart.updatedAtMs)
        val mePart = f.state.parts.getValue(original.id to me.id)
        assertEquals(30_000L, mePart.value)
        assertFalse(mePart.deleted)
        assertEquals(9_000L, mePart.updatedAtMs)
        val bhavnaPart = f.state.parts.getValue(original.id to bhavna.id)
        assertEquals(60_000L, bhavnaPart.value)
        assertFalse(bhavnaPart.deleted)

        assertEquals(2, f.state.payers.size)
        val droppedPayer = f.state.payers.getValue(original.id to me.id)
        assertTrue(droppedPayer.deleted)
        assertEquals(9_000L, droppedPayer.updatedAtMs)
        assertEquals(120_000L, droppedPayer.amountPaise)
        val newPayer = f.state.payers.getValue(original.id to bhavna.id)
        assertFalse(newPayer.deleted)
        assertEquals(90_000L, newPayer.amountPaise)
        assertEquals(9_000L, newPayer.updatedAtMs)

        val snapshot = f.store.observeGroup(group.id).first()!!
        val record = snapshot.expenses.single()
        assertEquals(original.id, record.expense.id)
        assertEquals(setOf(me.id, bhavna.id), record.parts.map { it.memberId }.toSet())
        assertEquals(bhavna.id, record.payers.single().memberId)
        assertEquals(90_000L, record.payers.single().amountPaise)
        assertEquals(-30_000L, snapshot.netBalances[me.id])
        assertEquals(30_000L, snapshot.netBalances[bhavna.id])
        assertEquals(0L, snapshot.netBalances[chetan.id])
        assertEquals(listOf(Triple(me.id, bhavna.id, 30_000L)), snapshot.transfers.asTriples())
        assertEquals(2_000L, snapshot.lastActivityMs)

        // Editing an unknown id or an expense under another group writes nothing.
        assertEquals(SplitStoreError.ExpenseNotFound, f.store.saveExpense(edited.toDraft(id = "missing")).failure())
        val other = f.store.createGroup("Office Lunch", "Aarav").ok()
        assertEquals(
            SplitStoreError.ExpenseNotFound,
            f.store.saveExpense(edited.toDraft(id = original.id).copy(groupId = other.id)).failure(),
        )
        assertEquals(stored, f.state.expenses.getValue(original.id))
    }

    @Test
    fun `deleting expense and payment keeps rows and removes their effect on balances`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav").ok()
        val me = f.state.members.values.single { it.isMe }
        val bhavna = f.store.addMember(group.id, "Bhavna").ok()
        val expense = f.store.saveExpense(
            SplitExpenseDraft(
                groupId = group.id,
                title = "Dinner",
                amountPaise = 100_000,
                dateMs = 1_000L,
                payers = mapOf(me.id to 100_000L),
                method = SplitMethod.EQUAL,
                parts = mapOf(me.id to 0L, bhavna.id to 0L),
            ),
        ).ok()
        val payment = f.store.recordPayment(
            SplitPaymentDraft(
                groupId = group.id,
                fromId = bhavna.id,
                toId = me.id,
                amountPaise = 30_000,
                dateMs = 2_000L,
                transactionId = 9L,
            ),
        ).ok()
        UUID.fromString(payment.id)
        assertEquals(9L, payment.transactionId)
        assertEquals("EQUAL", f.state.expenses.getValue(expense.id).method)
        var snapshot = f.store.observeGroup(group.id).first()!!
        assertEquals(20_000L, snapshot.netBalances[me.id])
        assertEquals(-20_000L, snapshot.netBalances[bhavna.id])
        assertEquals(listOf(Triple(bhavna.id, me.id, 20_000L)), snapshot.transfers.asTriples())
        assertEquals(2_000L, snapshot.lastActivityMs)

        f.nowMs = 8_000L
        f.store.deleteExpense(expense.id).ok()
        assertEquals(1, f.state.expenses.size)
        val deletedExpense = f.state.expenses.getValue(expense.id)
        assertTrue(deletedExpense.deleted)
        assertEquals(8_000L, deletedExpense.updatedAtMs)
        assertEquals(2, f.state.parts.size)
        assertTrue(f.state.parts.values.all { it.deleted && it.updatedAtMs == 8_000L })
        assertEquals(1, f.state.payers.size)
        val deletedPayer = f.state.payers.getValue(expense.id to me.id)
        assertTrue(deletedPayer.deleted)
        assertEquals(8_000L, deletedPayer.updatedAtMs)
        assertEquals(100_000L, deletedPayer.amountPaise)
        snapshot = f.store.observeGroup(group.id).first()!!
        assertTrue(snapshot.expenses.isEmpty())
        assertEquals(listOf(payment.id), snapshot.payments.map { it.id })
        // Only the settle-up payment remains: Bhavna paid me, so the group now owes her.
        assertEquals(-30_000L, snapshot.netBalances[me.id])
        assertEquals(30_000L, snapshot.netBalances[bhavna.id])
        assertEquals(listOf(Triple(me.id, bhavna.id, 30_000L)), snapshot.transfers.asTriples())

        f.nowMs = 9_000L
        f.store.deletePayment(payment.id).ok()
        assertEquals(1, f.state.payments.size)
        val deletedPayment = f.state.payments.getValue(payment.id)
        assertTrue(deletedPayment.deleted)
        assertEquals(9_000L, deletedPayment.updatedAtMs)
        assertEquals(null, deletedPayment.transactionId)
        snapshot = f.store.observeGroup(group.id).first()!!
        assertTrue(snapshot.payments.isEmpty())
        assertTrue(snapshot.expenses.isEmpty())
        assertEquals(0L, snapshot.netBalances[me.id])
        assertEquals(0L, snapshot.netBalances[bhavna.id])
        assertTrue(snapshot.transfers.isEmpty())
        assertEquals(1_000L, snapshot.lastActivityMs)

        assertEquals(SplitStoreError.ExpenseNotFound, f.store.deleteExpense(expense.id).failure())
        assertEquals(SplitStoreError.PaymentNotFound, f.store.deletePayment(payment.id).failure())
        assertEquals(SplitStoreError.ExpenseNotFound, f.store.deleteExpense("missing").failure())
        assertEquals(SplitStoreError.PaymentNotFound, f.store.deletePayment("missing").failure())
    }

    @Test
    fun `two payers with an equal split`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav").ok()
        val me = f.state.members.values.single { it.isMe }
        val bhavna = f.store.addMember(group.id, "Bhavna").ok()
        val chetan = f.store.addMember(group.id, "Chetan").ok()
        val saved = f.store.saveExpense(
            SplitExpenseDraft(
                groupId = group.id,
                title = "Dinner",
                amountPaise = 120_000,
                dateMs = 1_766_000_000_000L,
                payers = linkedMapOf(me.id to 80_000L, bhavna.id to 40_000L),
                method = SplitMethod.EQUAL,
                parts = mapOf(me.id to 0L, bhavna.id to 0L, chetan.id to 0L),
            ),
        ).ok()

        assertEquals(2, f.state.payers.size)
        assertTrue(f.state.payers.values.all { it.expenseId == saved.id && !it.deleted && it.updatedAtMs == 1_000L })
        assertEquals(
            mapOf((saved.id to me.id) to 80_000L, (saved.id to bhavna.id) to 40_000L),
            f.state.payers.mapValues { it.value.amountPaise },
        )

        val snapshot = f.store.observeGroup(group.id).first()!!
        val record = snapshot.expenses.single()
        assertEquals(
            setOf(me.id to 80_000L, bhavna.id to 40_000L),
            record.payers.map { it.memberId to it.amountPaise }.toSet(),
        )
        assertEquals(2, record.payers.size)
        assertEquals(3, record.parts.size)
        assertEquals(40_000L, snapshot.netBalances[me.id])
        assertEquals(0L, snapshot.netBalances[bhavna.id])
        assertEquals(-40_000L, snapshot.netBalances[chetan.id])
        assertEquals(listOf(Triple(chetan.id, me.id, 40_000L)), snapshot.transfers.asTriples())
    }

    @Test
    fun `payer who takes no share gets back everything they paid`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav").ok()
        val me = f.state.members.values.single { it.isMe }
        val bhavna = f.store.addMember(group.id, "Bhavna").ok()
        val chetan = f.store.addMember(group.id, "Chetan").ok()
        val divya = f.store.addMember(group.id, "Divya").ok()
        f.store.saveExpense(
            SplitExpenseDraft(
                groupId = group.id,
                title = "Cab",
                amountPaise = 50_000,
                dateMs = 2_000L,
                payers = mapOf(me.id to 30_000L, divya.id to 20_000L),
                method = SplitMethod.EQUAL,
                parts = mapOf(bhavna.id to 0L, chetan.id to 0L),
            ),
        ).ok()

        val snapshot = f.store.observeGroup(group.id).first()!!
        val record = snapshot.expenses.single()
        assertEquals(
            setOf(me.id to 30_000L, divya.id to 20_000L),
            record.payers.map { it.memberId to it.amountPaise }.toSet(),
        )
        assertEquals(setOf(bhavna.id, chetan.id), record.parts.map { it.memberId }.toSet())
        assertEquals(30_000L, snapshot.netBalances[me.id])
        assertEquals(20_000L, snapshot.netBalances[divya.id])
        assertEquals(-25_000L, snapshot.netBalances[bhavna.id])
        assertEquals(-25_000L, snapshot.netBalances[chetan.id])
        assertTransfersClear(snapshot)
        assertTrue(snapshot.transfers.all { it.toId == me.id || it.toId == divya.id })
        assertTrue(snapshot.transfers.all { it.fromId == bhavna.id || it.fromId == chetan.id })
        assertEquals(2_000L, snapshot.lastActivityMs)
    }

    @Test
    fun `editing from two payers to one soft-deletes the dropped payer`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav").ok()
        val me = f.state.members.values.single { it.isMe }
        val bhavna = f.store.addMember(group.id, "Bhavna").ok()
        val chetan = f.store.addMember(group.id, "Chetan").ok()
        val parts = mapOf(me.id to 0L, bhavna.id to 0L, chetan.id to 0L)
        val original = f.store.saveExpense(
            SplitExpenseDraft(
                groupId = group.id,
                title = "Dinner",
                amountPaise = 120_000,
                dateMs = 1_000L,
                payers = mapOf(me.id to 70_000L, bhavna.id to 50_000L),
                method = SplitMethod.EQUAL,
                parts = parts,
            ),
        ).ok()
        assertEquals(2, f.state.payers.size)

        f.nowMs = 7_000L
        val edited = f.store.saveExpense(
            SplitExpenseDraft(
                id = original.id,
                groupId = group.id,
                title = "Dinner (fixed)",
                amountPaise = 120_000,
                dateMs = 1_500L,
                payers = mapOf(chetan.id to 120_000L),
                method = SplitMethod.EQUAL,
                parts = parts,
            ),
        ).ok()
        assertEquals(original.id, edited.id)
        assertEquals(3, f.state.payers.size)
        val droppedMe = f.state.payers.getValue(original.id to me.id)
        assertTrue(droppedMe.deleted)
        assertEquals(7_000L, droppedMe.updatedAtMs)
        assertEquals(70_000L, droppedMe.amountPaise)
        val droppedBhavna = f.state.payers.getValue(original.id to bhavna.id)
        assertTrue(droppedBhavna.deleted)
        assertEquals(7_000L, droppedBhavna.updatedAtMs)
        assertEquals(50_000L, droppedBhavna.amountPaise)
        val kept = f.state.payers.getValue(original.id to chetan.id)
        assertFalse(kept.deleted)
        assertEquals(120_000L, kept.amountPaise)
        assertEquals(7_000L, kept.updatedAtMs)

        var snapshot = f.store.observeGroup(group.id).first()!!
        var record = snapshot.expenses.single()
        assertEquals(chetan.id, record.payers.single().memberId)
        assertEquals(120_000L, record.payers.single().amountPaise)
        assertEquals(-40_000L, snapshot.netBalances[me.id])
        assertEquals(-40_000L, snapshot.netBalances[bhavna.id])
        assertEquals(80_000L, snapshot.netBalances[chetan.id])
        assertEquals(
            setOf(
                Triple(me.id, chetan.id, 40_000L),
                Triple(bhavna.id, chetan.id, 40_000L),
            ),
            snapshot.transfers.asTriples().toSet(),
        )

        // Re-adding a previously dropped payer revives that row instead of adding a duplicate.
        f.nowMs = 8_000L
        f.store.saveExpense(
            SplitExpenseDraft(
                id = original.id,
                groupId = group.id,
                title = "Dinner (again)",
                amountPaise = 120_000,
                dateMs = 1_500L,
                payers = mapOf(me.id to 120_000L),
                method = SplitMethod.EQUAL,
                parts = parts,
            ),
        ).ok()
        assertEquals(3, f.state.payers.size)
        val revived = f.state.payers.getValue(original.id to me.id)
        assertFalse(revived.deleted)
        assertEquals(120_000L, revived.amountPaise)
        assertEquals(8_000L, revived.updatedAtMs)
        assertTrue(f.state.payers.getValue(original.id to chetan.id).deleted)
        snapshot = f.store.observeGroup(group.id).first()!!
        record = snapshot.expenses.single()
        assertEquals(me.id, record.payers.single().memberId)
        assertEquals(120_000L, record.payers.single().amountPaise)
        assertEquals(80_000L, snapshot.netBalances[me.id])
        assertEquals(-40_000L, snapshot.netBalances[bhavna.id])
        assertEquals(-40_000L, snapshot.netBalances[chetan.id])
    }

    @Test
    fun `you can leave a group only once you are settled up`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav", listOf("Bhavna")).ok()
        val me = f.state.members.values.single { it.isMe }
        val bhavna = f.state.members.values.single { !it.isMe }
        f.store.saveExpense(
            SplitExpenseDraft(
                groupId = group.id,
                title = "Dinner",
                amountPaise = 100_000,
                dateMs = 1_000L,
                payers = mapOf(me.id to 100_000L),
                method = SplitMethod.EQUAL,
                parts = mapOf(me.id to 0L, bhavna.id to 0L),
            ),
        ).ok()
        assertEquals(SplitStoreError.MemberHasBalance(me.id, 50_000L), f.store.leaveGroup(group.id).failure())
        assertEquals(1, f.store.observeGroupSnapshots().first().size)

        f.store.recordPayment(
            SplitPaymentDraft(
                groupId = group.id,
                fromId = bhavna.id,
                toId = me.id,
                amountPaise = 50_000,
                dateMs = 2_000L,
            ),
        ).ok()
        f.store.leaveGroup(group.id).ok()
        assertTrue(f.store.observeGroupSnapshots().first().isEmpty())
        assertFalse(f.state.groups.getValue(group.id).deleted)
    }

    @Test
    fun `one person needs no group and keeps a single place`() = runBlocking {
        val f = Fixture()
        val first = f.store.directGroup("Bhavna", "Aarav").ok()
        assertEquals(first.id, f.store.directGroup(" bhavna ", "Aarav").ok().id)
        val snapshot = f.store.observeGroupSnapshots().first().single()
        assertTrue(snapshot.isDirect)
        assertEquals("Bhavna", snapshot.group.name)
        assertEquals(2, snapshot.activeMembers.size)
    }

    @Test
    fun `removed member rule keeps old expenses in balances`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav").ok()
        val me = f.state.members.values.single { it.isMe }
        val bhavna = f.store.addMember(group.id, "Bhavna").ok()
        val chetan = f.store.addMember(group.id, "Chetan").ok()
        val expense = f.store.saveExpense(
            SplitExpenseDraft(
                groupId = group.id,
                title = "Dinner",
                amountPaise = 120_000,
                dateMs = 1_000L,
                payers = mapOf(me.id to 120_000L),
                method = SplitMethod.EQUAL,
                parts = mapOf(me.id to 0L, bhavna.id to 0L, chetan.id to 0L),
            ),
        ).ok()

        assertEquals(SplitStoreError.MeMemberNotRemovable, f.store.removeMember(me.id).failure())
        assertEquals(SplitStoreError.MemberNotFound, f.store.removeMember("missing").failure())
        assertEquals(
            SplitStoreError.MemberHasBalance(bhavna.id, -40_000L),
            f.store.removeMember(bhavna.id).failure(),
        )
        assertFalse(f.state.members.getValue(bhavna.id).removed)
        assertEquals(1_000L, f.state.members.getValue(bhavna.id).updatedAtMs)
        assertFalse(f.state.members.getValue(me.id).removed)

        val payment = f.store.recordPayment(
            SplitPaymentDraft(
                groupId = group.id,
                fromId = bhavna.id,
                toId = me.id,
                amountPaise = 40_000,
                dateMs = 2_000L,
            ),
        ).ok()
        f.nowMs = 5_000L
        f.store.removeMember(bhavna.id).ok()
        val removed = f.state.members.getValue(bhavna.id)
        assertTrue(removed.removed)
        assertFalse(removed.deleted)
        assertEquals(5_000L, removed.updatedAtMs)
        assertEquals(3, f.state.members.size)

        // Removing again is a no-op and does not rewrite the row.
        f.nowMs = 6_000L
        f.store.removeMember(bhavna.id).ok()
        assertEquals(5_000L, f.state.members.getValue(bhavna.id).updatedAtMs)

        val snapshot = f.store.observeGroup(group.id).first()!!
        assertEquals(3, snapshot.members.size)
        assertEquals(setOf(me.id, chetan.id), snapshot.activeMembers.map { it.id }.toSet())
        // Me is owed 80,000 from the dinner; Bhavna's 40,000 payment reduces that to 40,000.
        assertEquals(40_000L, snapshot.netBalances[me.id])
        assertEquals(0L, snapshot.netBalances[bhavna.id])
        assertEquals(-40_000L, snapshot.netBalances[chetan.id])
        assertEquals(listOf(Triple(chetan.id, me.id, 40_000L)), snapshot.transfers.asTriples())

        // A removed member cannot join new entries or be renamed; old expenses still count and stay editable.
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.UnknownMember(bhavna.id)),
            f.store.saveExpense(
                SplitExpenseDraft(
                    groupId = group.id,
                    title = "Cab",
                    amountPaise = 10_000,
                    dateMs = 3_000L,
                    payers = mapOf(me.id to 10_000L),
                    method = SplitMethod.EQUAL,
                    parts = mapOf(me.id to 0L, bhavna.id to 0L),
                ),
            ).failure(),
        )
        assertEquals(1, f.state.expenses.size)
        assertEquals(
            SplitStoreError.InvalidPayment(SplitError.UnknownMember(bhavna.id)),
            f.store.recordPayment(
                SplitPaymentDraft(group.id, bhavna.id, me.id, 1_000, 3_000L),
            ).failure(),
        )
        assertEquals(1, f.state.payments.size)
        assertEquals(SplitStoreError.MemberNotFound, f.store.renameMember(bhavna.id, "Bhavna R").failure())

        val edited = f.store.saveExpense(
            SplitExpenseDraft(
                id = expense.id,
                groupId = group.id,
                title = "Dinner (edited)",
                amountPaise = 120_000,
                dateMs = 1_000L,
                payers = mapOf(me.id to 120_000L),
                method = SplitMethod.EQUAL,
                parts = mapOf(me.id to 0L, bhavna.id to 0L, chetan.id to 0L),
            ),
        ).ok()
        assertEquals("Dinner (edited)", edited.title)
        val afterEdit = f.store.observeGroup(group.id).first()!!
        assertEquals(-40_000L, afterEdit.netBalances[chetan.id])
        assertEquals(0L, afterEdit.netBalances[bhavna.id])

        // Removing Chetan now fails: the old expense still leaves him owing, even though Bhavna left.
        assertEquals(
            SplitStoreError.MemberHasBalance(chetan.id, -40_000L),
            f.store.removeMember(chetan.id).failure(),
        )
        // Deleting the settle-up payment brings back the old expense's effect on the removed member.
        f.store.deletePayment(payment.id).ok()
        val afterPaymentDelete = f.store.observeGroup(group.id).first()!!
        assertEquals(-40_000L, afterPaymentDelete.netBalances[bhavna.id])
        assertEquals(3, afterPaymentDelete.members.size)
        assertEquals(setOf(me.id, chetan.id), afterPaymentDelete.activeMembers.map { it.id }.toSet())
    }

    @Test
    fun `removed payer stays allowed when editing the old expense`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav").ok()
        val me = f.state.members.values.single { it.isMe }
        val bhavna = f.store.addMember(group.id, "Bhavna").ok()
        val chetan = f.store.addMember(group.id, "Chetan").ok()
        val parts = mapOf(me.id to 0L, bhavna.id to 0L, chetan.id to 0L)
        val original = f.store.saveExpense(
            SplitExpenseDraft(
                groupId = group.id,
                title = "Dinner",
                amountPaise = 30_000,
                dateMs = 1_000L,
                payers = mapOf(bhavna.id to 10_000L, chetan.id to 20_000L),
                method = SplitMethod.EQUAL,
                parts = parts,
            ),
        ).ok()
        var snapshot = f.store.observeGroup(group.id).first()!!
        assertEquals(-10_000L, snapshot.netBalances[me.id])
        assertEquals(0L, snapshot.netBalances[bhavna.id])
        assertEquals(10_000L, snapshot.netBalances[chetan.id])

        f.nowMs = 4_000L
        f.store.removeMember(bhavna.id).ok()
        assertTrue(f.state.members.getValue(bhavna.id).removed)

        // New entries may not use the removed member as a payer or part.
        val before = f.state.snapshot()
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.UnknownMember(bhavna.id)),
            f.store.saveExpense(
                SplitExpenseDraft(
                    groupId = group.id,
                    title = "Cab",
                    amountPaise = 5_000,
                    dateMs = 2_000L,
                    payers = mapOf(me.id to 2_000L, bhavna.id to 3_000L),
                    method = SplitMethod.EQUAL,
                    parts = mapOf(me.id to 0L, chetan.id to 0L),
                ),
            ).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.UnknownMember(bhavna.id)),
            f.store.saveExpense(
                SplitExpenseDraft(
                    groupId = group.id,
                    title = "Cab",
                    amountPaise = 5_000,
                    dateMs = 2_000L,
                    payers = mapOf(me.id to 5_000L),
                    method = SplitMethod.EQUAL,
                    parts = mapOf(me.id to 0L, bhavna.id to 0L),
                ),
            ).failure(),
        )
        assertEquals(before, f.state.snapshot())

        // Editing the old expense keeps the removed payer allowed.
        f.nowMs = 5_000L
        val edited = f.store.saveExpense(
            SplitExpenseDraft(
                id = original.id,
                groupId = group.id,
                title = "Dinner and auto",
                amountPaise = 30_000,
                dateMs = 1_000L,
                payers = mapOf(bhavna.id to 12_000L, chetan.id to 18_000L),
                method = SplitMethod.EQUAL,
                parts = parts,
            ),
        ).ok()
        assertEquals("Dinner and auto", edited.title)
        assertEquals(5_000L, edited.updatedAtMs)
        snapshot = f.store.observeGroup(group.id).first()!!
        val record = snapshot.expenses.single()
        assertEquals(
            setOf(bhavna.id to 12_000L, chetan.id to 18_000L),
            record.payers.map { it.memberId to it.amountPaise }.toSet(),
        )
        assertFalse(f.state.payers.getValue(original.id to bhavna.id).deleted)
        assertEquals(5_000L, f.state.payers.getValue(original.id to bhavna.id).updatedAtMs)
        assertEquals(-10_000L, snapshot.netBalances[me.id])
        assertEquals(2_000L, snapshot.netBalances[bhavna.id])
        assertEquals(8_000L, snapshot.netBalances[chetan.id])
    }

    @Test
    fun `invalid entries are rejected with typed errors and nothing written`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav").ok()
        val me = f.state.members.values.single { it.isMe }
        val bhavna = f.store.addMember(group.id, "Bhavna").ok()
        val before = f.state.snapshot()
        fun draft(
            title: String = "Dinner",
            amount: Long = 10_000,
            payers: Map<String, Long> = mapOf(me.id to amount),
            method: SplitMethod = SplitMethod.EQUAL,
            parts: Map<String, Long> = mapOf(me.id to 0L, bhavna.id to 0L),
            groupId: String = group.id,
        ) = SplitExpenseDraft(
            groupId = groupId,
            title = title,
            amountPaise = amount,
            dateMs = 1_000L,
            payers = payers,
            method = method,
            parts = parts,
        )

        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.AmountNotPositive),
            f.store.saveExpense(draft(amount = 0)).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.AmountNotPositive),
            f.store.saveExpense(draft(amount = -5)).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.NoMembers),
            f.store.saveExpense(draft(parts = emptyMap())).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.NoPayers),
            f.store.saveExpense(draft(payers = emptyMap())).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.UnknownMember("stranger")),
            f.store.saveExpense(draft(payers = mapOf("stranger" to 10_000L))).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.UnknownMember("stranger")),
            f.store.saveExpense(draft(payers = mapOf(me.id to 5_000L, "stranger" to 5_000L))).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.PayerAmountNotPositive(me.id, 0L)),
            f.store.saveExpense(draft(payers = mapOf(me.id to 0L, bhavna.id to 10_000L))).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.PayerAmountNotPositive(bhavna.id, -5L)),
            f.store.saveExpense(draft(payers = mapOf(me.id to 10_005L, bhavna.id to -5L))).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.PayerMismatch(1_000L)),
            f.store.saveExpense(draft(payers = mapOf(me.id to 4_000L, bhavna.id to 5_000L))).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.PayerMismatch(-1_000L)),
            f.store.saveExpense(draft(payers = mapOf(me.id to 6_000L, bhavna.id to 5_000L))).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.UnknownMember("stranger")),
            f.store.saveExpense(draft(parts = mapOf(me.id to 0L, "stranger" to 0L))).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.ExactMismatch(-2_000L)),
            f.store.saveExpense(
                draft(method = SplitMethod.EXACT, parts = mapOf(me.id to 6_000L, bhavna.id to 6_000L)),
            ).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.ExactMismatch(1_000L)),
            f.store.saveExpense(
                draft(method = SplitMethod.EXACT, parts = mapOf(me.id to 4_000L, bhavna.id to 5_000L)),
            ).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.NegativePart(bhavna.id, -1L)),
            f.store.saveExpense(
                draft(method = SplitMethod.EXACT, parts = mapOf(me.id to 10_001L, bhavna.id to -1L)),
            ).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.AllWeightsZero),
            f.store.saveExpense(
                draft(method = SplitMethod.SHARES, parts = mapOf(me.id to 0L, bhavna.id to 0L)),
            ).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidExpense(SplitError.NegativePart(me.id, -2L)),
            f.store.saveExpense(
                draft(method = SplitMethod.SHARES, parts = mapOf(me.id to -2L, bhavna.id to 3L)),
            ).failure(),
        )
        assertEquals(SplitStoreError.BlankTitle, f.store.saveExpense(draft(title = "  ")).failure())
        assertEquals(SplitStoreError.GroupNotFound, f.store.saveExpense(draft(groupId = "missing")).failure())
        assertEquals(
            SplitStoreError.ExpenseNotFound,
            f.store.saveExpense(draft().copy(id = "missing")).failure(),
        )

        assertEquals(
            SplitStoreError.InvalidPayment(SplitError.AmountNotPositive),
            f.store.recordPayment(SplitPaymentDraft(group.id, bhavna.id, me.id, 0, 1_000L)).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidPayment(SplitError.PaymentToSelf),
            f.store.recordPayment(SplitPaymentDraft(group.id, me.id, me.id, 1_000, 1_000L)).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidPayment(SplitError.UnknownMember("stranger")),
            f.store.recordPayment(SplitPaymentDraft(group.id, "stranger", me.id, 1_000, 1_000L)).failure(),
        )
        assertEquals(
            SplitStoreError.InvalidPayment(SplitError.UnknownMember("stranger")),
            f.store.recordPayment(SplitPaymentDraft(group.id, bhavna.id, "stranger", 1_000, 1_000L)).failure(),
        )
        assertEquals(
            SplitStoreError.GroupNotFound,
            f.store.recordPayment(SplitPaymentDraft("missing", bhavna.id, me.id, 1_000, 1_000L)).failure(),
        )

        assertEquals(before, f.state.snapshot())
        assertTrue(f.state.expenses.isEmpty())
        assertTrue(f.state.parts.isEmpty())
        assertTrue(f.state.payers.isEmpty())
        assertTrue(f.state.payments.isEmpty())
    }

    @Test
    fun `expense row parts and payers are written in one transaction`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav").ok()
        val me = f.state.members.values.single { it.isMe }
        val bhavna = f.store.addMember(group.id, "Bhavna").ok()
        val before = f.state.snapshot()
        fun draft() = SplitExpenseDraft(
            groupId = group.id,
            title = "Dinner",
            amountPaise = 10_000,
            dateMs = 1_000L,
            payers = mapOf(me.id to 6_000L, bhavna.id to 4_000L),
            method = SplitMethod.EQUAL,
            parts = mapOf(me.id to 0L, bhavna.id to 0L),
        )

        f.state.failPartsOnce = true
        assertFailsWith<IllegalStateException> { f.store.saveExpense(draft()) }
        assertEquals(before, f.state.snapshot())
        assertTrue(f.state.expenses.isEmpty())
        assertTrue(f.state.parts.isEmpty())
        assertTrue(f.state.payers.isEmpty())

        f.state.failPayersOnce = true
        assertFailsWith<IllegalStateException> { f.store.saveExpense(draft()) }
        assertEquals(before, f.state.snapshot())
        assertTrue(f.state.expenses.isEmpty())
        assertTrue(f.state.parts.isEmpty())
        assertTrue(f.state.payers.isEmpty())
    }

    @Test
    fun `snapshot maps exact and shares expenses to engine balances`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav").ok()
        val me = f.state.members.values.single { it.isMe }
        val bhavna = f.store.addMember(group.id, "Bhavna").ok()
        val chetan = f.store.addMember(group.id, "Chetan").ok()
        f.store.saveExpense(
            SplitExpenseDraft(
                groupId = group.id,
                title = "Auto",
                amountPaise = 10_000,
                dateMs = 1_000L,
                payers = mapOf(bhavna.id to 10_000L),
                method = SplitMethod.EXACT,
                parts = mapOf(me.id to 2_000L, bhavna.id to 3_000L, chetan.id to 5_000L),
            ),
        ).ok()
        f.store.saveExpense(
            SplitExpenseDraft(
                groupId = group.id,
                title = "Cottage",
                amountPaise = 30_000,
                dateMs = 2_000L,
                payers = mapOf(me.id to 10_000L, chetan.id to 20_000L),
                method = SplitMethod.SHARES,
                parts = mapOf(me.id to 1L, bhavna.id to 2L, chetan.id to 0L),
            ),
        ).ok()

        val snapshot = f.store.observeGroup(group.id).first()!!
        assertEquals(listOf("Auto", "Cottage"), snapshot.expenses.map { it.expense.title })
        assertEquals(
            mapOf(me.id to 10_000L, chetan.id to 20_000L),
            snapshot.expenses[1].payers.associate { it.memberId to it.amountPaise },
        )
        // Auto: Bhavna paid 10,000; shares 2,000 / 3,000 / 5,000.
        // Cottage: me paid 10,000 and Chetan 20,000; shares 10,000 / 20,000 / 0.
        assertEquals(-2_000L, snapshot.netBalances[me.id])
        assertEquals(-13_000L, snapshot.netBalances[bhavna.id])
        assertEquals(15_000L, snapshot.netBalances[chetan.id])
        assertEquals(
            setOf(
                Triple(bhavna.id, chetan.id, 13_000L),
                Triple(me.id, chetan.id, 2_000L),
            ),
            snapshot.transfers.asTriples().toSet(),
        )
        assertEquals(2_000L, snapshot.lastActivityMs)
        assertNull(f.store.observeGroup("missing").first())
        assertTrue(f.store.observeGroups().first().any { it.id == group.id })
    }

    @Test
    fun `group deletion marks only the group deleted and hides it everywhere`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav").ok()
        val me = f.state.members.values.single { it.isMe }
        val bhavna = f.store.addMember(group.id, "Bhavna").ok()
        f.store.saveExpense(
            SplitExpenseDraft(
                groupId = group.id,
                title = "Dinner",
                amountPaise = 60_000,
                dateMs = 2_000L,
                payers = mapOf(me.id to 40_000L, bhavna.id to 20_000L),
                method = SplitMethod.EQUAL,
                parts = mapOf(me.id to 0L, bhavna.id to 0L),
                transactionId = 5L,
            ),
        ).ok()
        f.store.recordPayment(SplitPaymentDraft(group.id, bhavna.id, me.id, 5_000, 3_000L)).ok()
        val snapshotBefore = f.store.observeGroup(group.id).first()!!
        assertNotEquals(0L, snapshotBefore.netBalances.getValue(bhavna.id))
        assertEquals(SplitStoreError.GroupNotSettled, f.store.deleteGroup(group.id).failure())
        assertFalse(f.state.groups.getValue(group.id).deleted)
        f.store.recordPayment(SplitPaymentDraft(group.id, bhavna.id, me.id, 5_000, 4_000L)).ok()
        val groupsBefore = f.state.groups.toMap()
        val membersBefore = f.state.members.toMap()
        val expensesBefore = f.state.expenses.toMap()
        val partsBefore = f.state.parts.toMap()
        val payersBefore = f.state.payers.toMap()
        val paymentsBefore = f.state.payments.toMap()

        f.nowMs = 9_000L
        f.store.deleteGroup(group.id).ok()
        val deleted = f.state.groups.getValue(group.id)
        assertTrue(deleted.deleted)
        assertEquals(9_000L, deleted.updatedAtMs)
        assertEquals(1_000L, deleted.createdAtMs)
        assertEquals("Goa Trip", deleted.name)
        assertEquals(groupsBefore.getValue(group.id).copy(deleted = true, updatedAtMs = 9_000L), deleted)
        assertEquals(membersBefore, f.state.members)
        assertEquals(expensesBefore, f.state.expenses)
        assertEquals(partsBefore, f.state.parts)
        assertEquals(payersBefore, f.state.payers)
        assertEquals(paymentsBefore, f.state.payments)

        assertTrue(f.store.observeGroups().first().isEmpty())
        assertNull(f.store.observeGroup(group.id).first())
        assertTrue(f.store.observeGroupSnapshots().first().isEmpty())
        assertEquals(SplitStoreError.GroupNotFound, f.store.deleteGroup(group.id).failure())
        assertEquals(SplitStoreError.GroupNotFound, f.store.deleteGroup("missing").failure())
        assertEquals(SplitStoreError.GroupNotFound, f.store.renameGroup(group.id, "X").failure())
        assertEquals(SplitStoreError.GroupNotFound, f.store.addMember(group.id, "Chetan").failure())
        assertEquals(
            SplitStoreError.GroupNotFound,
            f.store.saveExpense(
                SplitExpenseDraft(
                    groupId = group.id,
                    title = "Cab",
                    amountPaise = 1_000,
                    dateMs = 4_000L,
                    payers = mapOf(me.id to 1_000L),
                    method = SplitMethod.EQUAL,
                    parts = mapOf(me.id to 0L),
                ),
            ).failure(),
        )
        assertEquals(
            SplitStoreError.GroupNotFound,
            f.store.recordPayment(SplitPaymentDraft(group.id, bhavna.id, me.id, 1_000, 4_000L)).failure(),
        )
        assertEquals(membersBefore, f.state.members)
        assertEquals(expensesBefore, f.state.expenses)
        assertEquals(payersBefore, f.state.payers)
        assertEquals(paymentsBefore, f.state.payments)
    }

    @Test
    fun `group list snapshots load fixed queries and match observeGroup for every group`() = runBlocking {
        val f = Fixture()
        // Group A: two payers, then a payment dated after the expense.
        f.nowMs = 1_000L
        val goa = f.store.createGroup("Goa Trip", "Aarav").ok()
        val aarav = f.state.member(goa.id, "Aarav")
        val bhavna = f.store.addMember(goa.id, "Bhavna").ok()
        f.store.saveExpense(
            SplitExpenseDraft(
                groupId = goa.id,
                title = "Dinner",
                amountPaise = 120_000,
                dateMs = 1_700_000_000_000L,
                payers = mapOf(aarav.id to 80_000L, bhavna.id to 40_000L),
                method = SplitMethod.EQUAL,
                parts = mapOf(aarav.id to 0L, bhavna.id to 0L),
            ),
        ).ok()
        f.store.recordPayment(
            SplitPaymentDraft(goa.id, bhavna.id, aarav.id, 5_000, 1_700_000_500_000L),
        ).ok()

        // Group B: fresh group with no entries, so last activity is its creation time.
        f.nowMs = 2_000L
        val office = f.store.createGroup("Office Lunch", "Divya").ok()

        // Group C: a removed member, one old expense, and a deleted newer expense.
        f.nowMs = 3_000L
        val flat = f.store.createGroup("Flatmates", "Esha").ok()
        val esha = f.state.member(flat.id, "Esha")
        val farhan = f.store.addMember(flat.id, "Farhan").ok()
        f.store.saveExpense(
            SplitExpenseDraft(
                groupId = flat.id,
                title = "Groceries",
                amountPaise = 60_000,
                dateMs = 3_000_000_000_000L,
                payers = mapOf(esha.id to 30_000L, farhan.id to 30_000L),
                method = SplitMethod.EQUAL,
                parts = mapOf(esha.id to 0L, farhan.id to 0L),
            ),
        ).ok()
        f.store.removeMember(farhan.id).ok()
        val deletedExpense = f.store.saveExpense(
            SplitExpenseDraft(
                groupId = flat.id,
                title = "Late snack",
                amountPaise = 10_000,
                dateMs = 3_100_000_000_000L,
                payers = mapOf(esha.id to 10_000L),
                method = SplitMethod.EQUAL,
                parts = mapOf(esha.id to 0L),
            ),
        ).ok()
        f.store.deleteExpense(deletedExpense.id).ok()

        f.state.calls.clear()
        val snapshots = f.store.observeGroupSnapshots().first()
        assertEquals(
            listOf("observeGroups", "observeAllMembers", "observeAllExpenses", "observeAllParts", "observeAllPayers", "observeAllPayments"),
            f.state.calls,
        )
        assertEquals(6, f.state.calls.size)
        assertEquals(listOf(flat.id, office.id, goa.id), snapshots.map { it.group.id })

        val byId = snapshots.associateBy { it.group.id }
        val goaSnapshot = byId.getValue(goa.id)
        assertEquals(2, goaSnapshot.members.size)
        assertEquals(1, goaSnapshot.expenses.size)
        assertEquals(2, goaSnapshot.expenses.single().payers.size)
        assertEquals(1, goaSnapshot.payments.size)
        assertEquals(15_000L, goaSnapshot.netBalances[aarav.id])
        assertEquals(-15_000L, goaSnapshot.netBalances[bhavna.id])
        assertEquals(listOf(Triple(bhavna.id, aarav.id, 15_000L)), goaSnapshot.transfers.asTriples())
        assertEquals(1_700_000_500_000L, goaSnapshot.lastActivityMs)

        val officeSnapshot = byId.getValue(office.id)
        assertEquals(1, officeSnapshot.members.size)
        assertTrue(officeSnapshot.members.single().isMe)
        assertTrue(officeSnapshot.expenses.isEmpty())
        assertTrue(officeSnapshot.payments.isEmpty())
        assertEquals(0L, officeSnapshot.netBalances.getValue(officeSnapshot.members.single().id))
        assertTrue(officeSnapshot.transfers.isEmpty())
        assertEquals(2_000L, officeSnapshot.lastActivityMs)

        val flatSnapshot = byId.getValue(flat.id)
        assertEquals(2, flatSnapshot.members.size)
        assertEquals(listOf(esha.id), flatSnapshot.activeMembers.map { it.id })
        assertEquals(1, flatSnapshot.expenses.size)
        assertEquals("Groceries", flatSnapshot.expenses.single().expense.title)
        assertEquals(
            setOf(esha.id to 30_000L, farhan.id to 30_000L),
            flatSnapshot.expenses.single().payers.map { it.memberId to it.amountPaise }.toSet(),
        )
        assertTrue(flatSnapshot.payments.isEmpty())
        assertEquals(0L, flatSnapshot.netBalances[esha.id])
        assertEquals(0L, flatSnapshot.netBalances[farhan.id])
        assertTrue(flatSnapshot.transfers.isEmpty())
        assertEquals(3_000_000_000_000L, flatSnapshot.lastActivityMs)

        for (snapshot in snapshots) {
            assertEquals(f.store.observeGroup(snapshot.group.id).first(), snapshot, snapshot.group.name)
        }

        // Deleting a group drops it from the list while the query count stays fixed.
        f.nowMs = 10_000L
        f.store.observeGroup(office.id).first()!!.transfers.forEach {
            f.store.recordPayment(SplitPaymentDraft(office.id, it.fromId, it.toId, it.amountPaise, 4_000L)).ok()
        }
        f.store.deleteGroup(office.id).ok()
        f.state.calls.clear()
        val afterDelete = f.store.observeGroupSnapshots().first()
        assertEquals(6, f.state.calls.size)
        assertEquals(listOf(flat.id, goa.id), afterDelete.map { it.group.id })
        for (snapshot in afterDelete) {
            assertEquals(f.store.observeGroup(snapshot.group.id).first(), snapshot, snapshot.group.name)
        }
    }

    @Test
    fun `store writes log local activity events for creation and names`() = runBlocking {
        val f = Fixture()
        f.nowMs = 1_000L
        val group = f.store.createGroup("Goa Trip", "Aarav", listOf("Bala", "Amit")).ok()
        val members = f.store.observeGroup(group.id).first()!!.members
        val me = members.single { it.isMe }
        val bala = members.single { it.name == "Bala" }
        val amit = members.single { it.name == "Amit" }
        val created = f.state.activities.toList()
        assertEquals(3, created.size)
        assertEquals(1, created.count { it.kind == SplitKinds.GROUP && it.recordId == group.id && it.text == "Goa Trip" })
        assertEquals(1, created.count { it.kind == SplitKinds.MEMBER && it.recordId == bala.id && it.text == "Bala" })
        assertEquals(1, created.count { it.kind == SplitKinds.MEMBER && it.recordId == amit.id && it.text == "Amit" })
        assertTrue(created.all {
            it.action == SplitActivityActions.ADDED && it.actorMemberId == me.id &&
                it.serverSeq == null && !it.kept && it.atMs == 1_000L && it.changed.isEmpty()
        })

        f.nowMs = 2_000L
        f.store.renameGroup(group.id, "Goa 2026").ok()
        val renamed = f.state.activities.last()
        assertEquals(SplitActivityActions.EDITED, renamed.action)
        assertEquals(SplitKinds.GROUP, renamed.kind)
        assertEquals(group.id, renamed.recordId)
        assertEquals("Goa 2026", renamed.text)
        assertEquals("Goa Trip", renamed.previousText)
        assertEquals(me.id, renamed.actorMemberId)
        assertEquals(2_000L, renamed.atMs)
        assertFalse(renamed.kept)

        val beforeSameName = f.state.activities.size
        f.nowMs = 2_100L
        f.store.renameGroup(group.id, "Goa 2026").ok()
        assertEquals(beforeSameName, f.state.activities.size)

        f.nowMs = 3_000L
        val priya = f.store.addMember(group.id, "Priya").ok()
        val added = f.state.activities.last()
        assertEquals(SplitActivityActions.ADDED, added.action)
        assertEquals(SplitKinds.MEMBER, added.kind)
        assertEquals(priya.id, added.recordId)
        assertEquals("Priya", added.text)
        assertEquals(me.id, added.actorMemberId)
        assertEquals(3_000L, added.atMs)

        f.nowMs = 4_000L
        f.store.renameMember(priya.id, "Priya S").ok()
        val memberRenamed = f.state.activities.last()
        assertEquals(SplitActivityActions.EDITED, memberRenamed.action)
        assertEquals(SplitKinds.MEMBER, memberRenamed.kind)
        assertEquals(priya.id, memberRenamed.recordId)
        assertEquals("Priya S", memberRenamed.text)
        assertEquals("Priya", memberRenamed.previousText)
        assertEquals(me.id, memberRenamed.actorMemberId)

        val beforeSameMemberName = f.state.activities.size
        f.store.renameMember(priya.id, "Priya S").ok()
        assertEquals(beforeSameMemberName, f.state.activities.size)

        f.nowMs = 5_000L
        f.store.removeMember(priya.id).ok()
        val removed = f.state.activities.last()
        assertEquals(SplitActivityActions.REMOVED, removed.action)
        assertEquals(SplitKinds.MEMBER, removed.kind)
        assertEquals(priya.id, removed.recordId)
        assertEquals("Priya S", removed.text)
        assertEquals(me.id, removed.actorMemberId)
        assertEquals(5_000L, removed.atMs)

        // Removing an already removed member writes nothing.
        val beforeRepeat = f.state.activities.size
        f.store.removeMember(priya.id).ok()
        assertEquals(beforeRepeat, f.state.activities.size)

        val leaveGroup = f.store.createGroup("Flat", "Aarav", listOf("Bala")).ok()
        val leaveMe = f.store.observeGroup(leaveGroup.id).first()!!.members.single { it.isMe }
        f.nowMs = 6_000L
        f.store.leaveGroup(leaveGroup.id).ok()
        val left = f.state.activities.last()
        assertEquals(SplitActivityActions.LEFT, left.action)
        assertEquals(SplitKinds.MEMBER, left.kind)
        assertEquals(leaveMe.id, left.recordId)
        assertEquals("Aarav", left.text)
        assertEquals(leaveMe.id, left.actorMemberId)
        assertEquals(6_000L, left.atMs)

        val direct = f.store.directGroup("Bala", "Aarav").ok()
        val directEvents = f.state.activities.filter { it.groupId == direct.id }
        assertEquals(2, directEvents.size)
        assertEquals(1, directEvents.count { it.kind == SplitKinds.GROUP && it.text == "" })
        assertEquals(1, directEvents.count { it.kind == SplitKinds.MEMBER && it.text == "Bala" })
    }

    @Test
    fun `expense and payment writes log activity with contract data and changed tokens`() = runBlocking {
        val f = Fixture()
        val group = f.store.createGroup("Goa Trip", "Aarav").ok()
        val me = f.state.members.values.single { it.isMe }
        val bala = f.store.addMember(group.id, "Bala").ok()
        val amit = f.store.addMember(group.id, "Amit").ok()
        f.nowMs = 5_000L
        val expense = f.store.saveExpense(
            SplitExpenseDraft(
                groupId = group.id,
                title = "Dinner",
                amountPaise = 100_000,
                dateMs = 1_000L,
                payers = mapOf(me.id to 100_000L),
                method = SplitMethod.EQUAL,
                parts = mapOf(me.id to 0L, bala.id to 0L, amit.id to 0L),
            ),
        ).ok()
        val added = f.state.activities.last()
        assertEquals(SplitActivityActions.ADDED, added.action)
        assertEquals(SplitKinds.EXPENSE, added.kind)
        assertEquals(expense.id, added.recordId)
        assertEquals("Dinner", added.text)
        assertEquals(100_000L, added.amountPaise)
        assertEquals(listOf(me.id, bala.id, amit.id).sorted().joinToString(","), added.memberIds)
        assertEquals("", added.changed)
        assertEquals(me.id, added.actorMemberId)
        assertEquals(5_000L, added.atMs)

        f.nowMs = 6_000L
        f.store.saveExpense(
            SplitExpenseDraft(
                id = expense.id,
                groupId = group.id,
                title = "Dinner and cab",
                amountPaise = 90_000,
                dateMs = 2_000L,
                payers = mapOf(bala.id to 90_000L),
                method = SplitMethod.EXACT,
                parts = mapOf(me.id to 30_000L, bala.id to 60_000L),
                transactionId = 7L,
            ),
        ).ok()
        val edited = f.state.activities.last()
        assertEquals(SplitActivityActions.EDITED, edited.action)
        assertEquals(expense.id, edited.recordId)
        assertEquals("Dinner and cab", edited.text)
        assertEquals("Dinner", edited.previousText)
        assertEquals(90_000L, edited.amountPaise)
        assertEquals(100_000L, edited.previousAmountPaise)
        assertEquals(
            listOf(me.id, bala.id, amit.id).sorted().joinToString(","),
            edited.memberIds,
        )
        assertEquals("title,amount,date,payers,split,people", edited.changed)
        assertEquals(6_000L, edited.atMs)
        assertEquals(me.id, edited.actorMemberId)

        // Same visible values (only the local transaction link changed) adds no event.
        val countAfterEdit = f.state.activities.size
        f.nowMs = 7_000L
        f.store.saveExpense(
            SplitExpenseDraft(
                id = expense.id,
                groupId = group.id,
                title = "Dinner and cab",
                amountPaise = 90_000,
                dateMs = 2_000L,
                payers = mapOf(bala.id to 90_000L),
                method = SplitMethod.EXACT,
                parts = mapOf(me.id to 30_000L, bala.id to 60_000L),
                transactionId = 99L,
            ),
        ).ok()
        assertEquals(countAfterEdit, f.state.activities.size)

        // Only the split changed.
        f.nowMs = 8_000L
        f.store.saveExpense(
            SplitExpenseDraft(
                id = expense.id,
                groupId = group.id,
                title = "Dinner and cab",
                amountPaise = 90_000,
                dateMs = 2_000L,
                payers = mapOf(bala.id to 90_000L),
                method = SplitMethod.SHARES,
                parts = mapOf(me.id to 1L, bala.id to 2L),
                transactionId = 99L,
            ),
        ).ok()
        val splitEdit = f.state.activities.last()
        assertEquals("split", splitEdit.changed)
        assertNull(splitEdit.previousText)
        assertNull(splitEdit.previousAmountPaise)

        f.nowMs = 9_000L
        f.store.deleteExpense(expense.id).ok()
        val deleted = f.state.activities.last()
        assertEquals(SplitActivityActions.DELETED, deleted.action)
        assertEquals(SplitKinds.EXPENSE, deleted.kind)
        assertEquals(expense.id, deleted.recordId)
        assertEquals("Dinner and cab", deleted.text)
        assertEquals(90_000L, deleted.amountPaise)
        assertEquals(listOf(me.id, bala.id).sorted().joinToString(","), deleted.memberIds)
        assertEquals(9_000L, deleted.atMs)

        f.nowMs = 10_000L
        val payment = f.store.recordPayment(
            SplitPaymentDraft(group.id, bala.id, me.id, 45_000L, 3_000L, transactionId = 5L),
        ).ok()
        val paymentAdded = f.state.activities.last()
        assertEquals(SplitActivityActions.ADDED, paymentAdded.action)
        assertEquals(SplitKinds.PAYMENT, paymentAdded.kind)
        assertEquals(payment.id, paymentAdded.recordId)
        assertEquals(45_000L, paymentAdded.amountPaise)
        assertEquals(bala.id, paymentAdded.fromId)
        assertEquals(me.id, paymentAdded.toId)
        assertEquals("", paymentAdded.changed)
        assertEquals(10_000L, paymentAdded.atMs)

        f.nowMs = 11_000L
        f.store.deletePayment(payment.id).ok()
        val paymentDeleted = f.state.activities.last()
        assertEquals(SplitActivityActions.DELETED, paymentDeleted.action)
        assertEquals(SplitKinds.PAYMENT, paymentDeleted.kind)
        assertEquals(payment.id, paymentDeleted.recordId)
        assertEquals(45_000L, paymentDeleted.amountPaise)
        assertEquals(bala.id, paymentDeleted.fromId)
        assertEquals(me.id, paymentDeleted.toId)
        assertEquals(11_000L, paymentDeleted.atMs)

        // Rejected writes leave no activity behind.
        val beforeRejected = f.state.activities.size
        assertTrue(
            f.store.saveExpense(
                SplitExpenseDraft(
                    groupId = group.id,
                    title = "Bad",
                    amountPaise = 0L,
                    dateMs = 1_000L,
                    payers = mapOf(me.id to 0L),
                    method = SplitMethod.EQUAL,
                    parts = mapOf(me.id to 0L),
                ),
            ) is SplitResult.Failed,
        )
        assertTrue(
            f.store.recordPayment(SplitPaymentDraft(group.id, me.id, me.id, 1_000L, 1_000L)) is SplitResult.Failed,
        )
        assertEquals(beforeRejected, f.state.activities.size)
    }

    @Test
    fun `backing out of a new group removes all its activity`() = runBlocking {
        val f = Fixture()
        val kept = f.store.createGroup("Keep me", "Aarav", listOf("Bala")).ok()
        val keptCount = f.state.activities.size
        assertEquals(2, keptCount)

        val made = f.store.createGroup("Made", "Aarav", listOf("Bala", "Amit")).ok()
        assertEquals(5, f.state.activities.size)
        // Backing out of a brand-new group before saving is createGroup followed by deleteGroup.
        f.store.deleteGroup(made.id).ok()
        assertEquals(keptCount, f.state.activities.size)
        assertTrue(f.state.activities.all { it.groupId == kept.id })

        // Deleting an older group with real history keeps a deleted event.
        f.nowMs = 2_000L
        val older = f.store.createGroup("Older", "Aarav").ok()
        f.nowMs = 3_000L
        f.store.renameGroup(older.id, "Older 2").ok()
        f.store.deleteGroup(older.id).ok()
        val deletedEvent = f.state.activities.last()
        assertEquals(SplitActivityActions.DELETED, deletedEvent.action)
        assertEquals(SplitKinds.GROUP, deletedEvent.kind)
        assertEquals(older.id, deletedEvent.recordId)
        assertEquals("Older 2", deletedEvent.text)
    }

    private fun FakeState.member(groupId: String, name: String): SplitMemberEntity =
        members.values.single { it.groupId == groupId && it.name == name }

    private fun assertTransfersClear(snapshot: SplitGroupSnapshot) {
        val balances = snapshot.netBalances.toMutableMap()
        for (transfer in snapshot.transfers) {
            assertTrue(transfer.amountPaise > 0L)
            assertTrue(transfer.fromId != transfer.toId)
            balances[transfer.fromId] = balances.getValue(transfer.fromId) + transfer.amountPaise
            balances[transfer.toId] = balances.getValue(transfer.toId) - transfer.amountPaise
        }
        assertTrue(balances.values.all { it == 0L })
    }

    private fun SplitExpenseEntity.toDraft(id: String?) = SplitExpenseDraft(
        id = id,
        groupId = groupId,
        title = title,
        amountPaise = amountPaise,
        dateMs = dateMs,
        payers = emptyMap(),
        method = SplitMethod.valueOf(method),
        parts = emptyMap(),
        transactionId = transactionId,
    )

    private fun List<Transfer>.asTriples(): List<Triple<String, String, Long>> =
        map { Triple(it.fromId, it.toId, it.amountPaise) }

    private fun <T> SplitResult<T>.ok(): T = when (this) {
        is SplitResult.Ok -> value
        is SplitResult.Failed -> error("Expected Ok but was Failed($error)")
    }

    private fun SplitResult<*>.failure(): SplitStoreError = when (this) {
        is SplitResult.Ok -> error("Expected Failed but was Ok($value)")
        is SplitResult.Failed -> error
    }

    private class FakeState {
        var groups: LinkedHashMap<String, SplitGroupEntity> = LinkedHashMap()
        var members: LinkedHashMap<String, SplitMemberEntity> = LinkedHashMap()
        var expenses: LinkedHashMap<String, SplitExpenseEntity> = LinkedHashMap()
        var parts: LinkedHashMap<Pair<String, String>, SplitExpensePartEntity> = LinkedHashMap()
        var payers: LinkedHashMap<Pair<String, String>, SplitExpensePayerEntity> = LinkedHashMap()
        var payments: LinkedHashMap<String, SplitPaymentEntity> = LinkedHashMap()
        var activities: MutableList<SplitActivityEntity> = ArrayList()
        var syncStates: MutableMap<String, SplitSyncStateEntity> = LinkedHashMap()
        var nextActivityId: Long = 1L
        var failPartsOnce: Boolean = false
        var failPayersOnce: Boolean = false
        val calls: MutableList<String> = ArrayList()

        data class Snapshot(
            val groups: Map<String, SplitGroupEntity>,
            val members: Map<String, SplitMemberEntity>,
            val expenses: Map<String, SplitExpenseEntity>,
            val parts: Map<Pair<String, String>, SplitExpensePartEntity>,
            val payers: Map<Pair<String, String>, SplitExpensePayerEntity>,
            val payments: Map<String, SplitPaymentEntity>,
            val activities: List<SplitActivityEntity>,
            val syncStates: Map<String, SplitSyncStateEntity>,
        )

        fun snapshot(): Snapshot = Snapshot(
            groups = groups.toMap(),
            members = members.toMap(),
            expenses = expenses.toMap(),
            parts = parts.toMap(),
            payers = payers.toMap(),
            payments = payments.toMap(),
            activities = activities.toList(),
            syncStates = syncStates.toMap(),
        )

        fun restore(snapshot: Snapshot) {
            groups = LinkedHashMap(snapshot.groups)
            members = LinkedHashMap(snapshot.members)
            expenses = LinkedHashMap(snapshot.expenses)
            parts = LinkedHashMap(snapshot.parts)
            payers = LinkedHashMap(snapshot.payers)
            payments = LinkedHashMap(snapshot.payments)
            activities = ArrayList(snapshot.activities)
            syncStates = LinkedHashMap(snapshot.syncStates)
        }
    }

    private class Fixture {
        val state = FakeState()
        var nowMs: Long = 1_000L
        val store = SplitStore(
            dao = fakeDao(state),
            inTransaction = transactionalRunner(state),
            clock = { nowMs },
        )
    }

    private companion object {
        fun membersOf(state: FakeState, groupId: String): List<SplitMemberEntity> =
            state.members.values
                .filter { it.groupId == groupId && !it.deleted }
                .sortedWith(
                    compareByDescending<SplitMemberEntity> { it.isMe }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                        .thenBy { it.id },
                )

        fun expensesOf(state: FakeState, groupId: String): List<SplitExpenseEntity> =
            state.expenses.values
                .filter { it.groupId == groupId && !it.deleted }
                .sortedWith(compareBy<SplitExpenseEntity> { it.dateMs }.thenBy { it.id })

        fun paymentsOf(state: FakeState, groupId: String): List<SplitPaymentEntity> =
            state.payments.values
                .filter { it.groupId == groupId && !it.deleted }
                .sortedWith(compareBy<SplitPaymentEntity> { it.dateMs }.thenBy { it.id })

        fun partsForGroup(state: FakeState, groupId: String): List<SplitExpensePartEntity> {
            val expenseIds = state.expenses.values
                .filter { it.groupId == groupId && !it.deleted }
                .mapTo(HashSet()) { it.id }
            return state.parts.values.filter { it.expenseId in expenseIds && !it.deleted }
        }

        fun payersForGroup(state: FakeState, groupId: String): List<SplitExpensePayerEntity> {
            val expenseIds = state.expenses.values
                .filter { it.groupId == groupId && !it.deleted }
                .mapTo(HashSet()) { it.id }
            return state.payers.values.filter { it.expenseId in expenseIds && !it.deleted }
        }

        fun liveGroupIds(state: FakeState): Set<String> =
            state.groups.values.filter { !it.deleted }.mapTo(HashSet()) { it.id }

        fun liveExpenseIds(state: FakeState): Set<String> {
            val groupIds = liveGroupIds(state)
            return state.expenses.values
                .filter { !it.deleted && it.groupId in groupIds }
                .mapTo(HashSet()) { it.id }
        }

        fun allMembers(state: FakeState): List<SplitMemberEntity> {
            val groupIds = liveGroupIds(state)
            return state.members.values
                .filter { !it.deleted && it.groupId in groupIds }
                .sortedWith(
                    compareBy<SplitMemberEntity> { it.groupId }
                        .thenByDescending { it.isMe }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                        .thenBy { it.id },
                )
        }

        fun allExpenses(state: FakeState): List<SplitExpenseEntity> {
            val groupIds = liveGroupIds(state)
            return state.expenses.values
                .filter { !it.deleted && it.groupId in groupIds }
                .sortedWith(compareBy<SplitExpenseEntity> { it.groupId }.thenBy { it.dateMs }.thenBy { it.id })
        }

        fun allParts(state: FakeState): List<SplitExpensePartEntity> {
            val expenseIds = liveExpenseIds(state)
            return state.parts.values
                .filter { !it.deleted && it.expenseId in expenseIds }
                .sortedWith(compareBy<SplitExpensePartEntity> { it.expenseId }.thenBy { it.memberId })
        }

        fun allPayers(state: FakeState): List<SplitExpensePayerEntity> {
            val expenseIds = liveExpenseIds(state)
            return state.payers.values
                .filter { !it.deleted && it.expenseId in expenseIds }
                .sortedWith(compareBy<SplitExpensePayerEntity> { it.expenseId }.thenBy { it.memberId })
        }

        fun allPayments(state: FakeState): List<SplitPaymentEntity> {
            val groupIds = liveGroupIds(state)
            return state.payments.values
                .filter { !it.deleted && it.groupId in groupIds }
                .sortedWith(compareBy<SplitPaymentEntity> { it.groupId }.thenBy { it.dateMs }.thenBy { it.id })
        }

        fun transactionalRunner(state: FakeState): suspend (suspend () -> Unit) -> Unit = { block ->
            val before = state.snapshot()
            try {
                block()
            } catch (t: Throwable) {
                state.restore(before)
                throw t
            }
        }

        fun fakeDao(state: FakeState): SplitDao {
            val handler = InvocationHandler { _, method, args ->
                val a = args ?: emptyArray()
                state.calls += method.name
                when (method.name) {
                    "upsertGroup" -> {
                        val row = a[0] as SplitGroupEntity
                        state.groups[row.id] = row
                        Unit
                    }
                    "group" -> state.groups[a[0] as String]?.takeIf { !it.deleted }
                    "observeGroup" -> flowOf(state.groups[a[0] as String]?.takeIf { !it.deleted })
                    "observeGroups" -> flowOf(
                        state.groups.values
                            .filter { !it.deleted }
                            .sortedWith(
                                compareByDescending<SplitGroupEntity> { it.createdAtMs }.thenBy { it.id },
                            ),
                    )
                    "upsertMember" -> {
                        val row = a[0] as SplitMemberEntity
                        state.members[row.id] = row
                        Unit
                    }
                    "member" -> state.members[a[0] as String]?.takeIf { !it.deleted }
                    "membersOnce" -> membersOf(state, a[0] as String)
                    "observeMembers" -> flowOf(membersOf(state, a[0] as String))
                    "upsertExpense" -> {
                        val row = a[0] as SplitExpenseEntity
                        state.expenses[row.id] = row
                        Unit
                    }
                    "expense" -> state.expenses[a[0] as String]?.takeIf { !it.deleted }
                    "expensesOnce" -> expensesOf(state, a[0] as String)
                    "observeExpenses" -> flowOf(expensesOf(state, a[0] as String))
                    "markExpenseDeleted" -> {
                        val id = a[0] as String
                        val now = a[1] as Long
                        state.expenses[id]?.takeIf { !it.deleted }?.let {
                            state.expenses[id] = it.copy(deleted = true, updatedAtMs = now)
                        }
                        Unit
                    }
                    "upsertParts" -> {
                        if (state.failPartsOnce) {
                            state.failPartsOnce = false
                            throw IllegalStateException("Synthetic parts write failure")
                        }
                        for (part in (a[0] as List<*>).filterIsInstance<SplitExpensePartEntity>()) {
                            state.parts[part.expenseId to part.memberId] = part
                        }
                        Unit
                    }
                    "partsOnce" -> state.parts.values
                        .filter { it.expenseId == (a[0] as String) && !it.deleted }
                        .sortedBy { it.memberId }
                    "partsForGroupOnce" -> partsForGroup(state, a[0] as String)
                    "observePartsForGroup" -> flowOf(partsForGroup(state, a[0] as String))
                    "markPartsDeleted" -> {
                        val expenseId = a[0] as String
                        val memberIds = (a[1] as List<*>).filterIsInstance<String>().toSet()
                        val now = a[2] as Long
                        for (part in state.parts.values.toList()) {
                            if (part.expenseId == expenseId && part.memberId in memberIds && !part.deleted) {
                                state.parts[part.expenseId to part.memberId] =
                                    part.copy(deleted = true, updatedAtMs = now)
                            }
                        }
                        Unit
                    }
                    "markAllPartsDeleted" -> {
                        val expenseId = a[0] as String
                        val now = a[1] as Long
                        for (part in state.parts.values.toList()) {
                            if (part.expenseId == expenseId && !part.deleted) {
                                state.parts[part.expenseId to part.memberId] =
                                    part.copy(deleted = true, updatedAtMs = now)
                            }
                        }
                        Unit
                    }
                    "upsertPayers" -> {
                        if (state.failPayersOnce) {
                            state.failPayersOnce = false
                            throw IllegalStateException("Synthetic payers write failure")
                        }
                        for (payer in (a[0] as List<*>).filterIsInstance<SplitExpensePayerEntity>()) {
                            state.payers[payer.expenseId to payer.memberId] = payer
                        }
                        Unit
                    }
                    "payersOnce" -> state.payers.values
                        .filter { it.expenseId == (a[0] as String) && !it.deleted }
                        .sortedBy { it.memberId }
                    "payersForGroupOnce" -> payersForGroup(state, a[0] as String)
                    "observePayersForGroup" -> flowOf(payersForGroup(state, a[0] as String))
                    "markPayersDeleted" -> {
                        val expenseId = a[0] as String
                        val memberIds = (a[1] as List<*>).filterIsInstance<String>().toSet()
                        val now = a[2] as Long
                        for (payer in state.payers.values.toList()) {
                            if (payer.expenseId == expenseId && payer.memberId in memberIds && !payer.deleted) {
                                state.payers[payer.expenseId to payer.memberId] =
                                    payer.copy(deleted = true, updatedAtMs = now)
                            }
                        }
                        Unit
                    }
                    "markAllPayersDeleted" -> {
                        val expenseId = a[0] as String
                        val now = a[1] as Long
                        for (payer in state.payers.values.toList()) {
                            if (payer.expenseId == expenseId && !payer.deleted) {
                                state.payers[payer.expenseId to payer.memberId] =
                                    payer.copy(deleted = true, updatedAtMs = now)
                            }
                        }
                        Unit
                    }
                    "upsertPayment" -> {
                        val row = a[0] as SplitPaymentEntity
                        state.payments[row.id] = row
                        Unit
                    }
                    "payment" -> state.payments[a[0] as String]?.takeIf { !it.deleted }
                    "paymentsOnce" -> paymentsOf(state, a[0] as String)
                    "observePayments" -> flowOf(paymentsOf(state, a[0] as String))
                    "markPaymentDeleted" -> {
                        val id = a[0] as String
                        val now = a[1] as Long
                        state.payments[id]?.takeIf { !it.deleted }?.let {
                            state.payments[id] = it.copy(deleted = true, updatedAtMs = now)
                        }
                        Unit
                    }
                    "setPaymentTransactionId" -> {
                        val id = a[0] as String
                        val transactionId = a[1] as Long?
                        val row = state.payments[id]
                        if (row == null) {
                            0
                        } else {
                            state.payments[id] = row.copy(transactionId = transactionId)
                            1
                        }
                    }
                    "deletedPaymentsWithTransactionId" -> {
                        val groupId = a[0] as String
                        state.payments.values
                            .filter { it.groupId == groupId && it.deleted && it.transactionId != null }
                            .sortedBy { it.id }
                    }
                    "countLiveExpenseLinks" -> {
                        val transactionId = a[0] as Long
                        val groupIds = liveGroupIds(state)
                        state.expenses.values.count {
                            !it.deleted && it.groupId in groupIds && it.transactionId == transactionId
                        }
                    }
                    "countLivePaymentLinks" -> {
                        val transactionId = a[0] as Long
                        val groupIds = liveGroupIds(state)
                        state.payments.values.count {
                            !it.deleted && it.groupId in groupIds && it.transactionId == transactionId
                        }
                    }
                    "observeAllMembers" -> flowOf(allMembers(state))
                    "observeAllExpenses" -> flowOf(allExpenses(state))
                    "observeAllParts" -> flowOf(allParts(state))
                    "observeAllPayers" -> flowOf(allPayers(state))
                    "observeAllPayments" -> flowOf(allPayments(state))
                    "syncState" -> state.syncStates[a[0] as String]
                    "insertActivity" -> {
                        for (event in (a[0] as List<*>).filterIsInstance<SplitActivityEntity>()) {
                            if (event.serverSeq != null && state.activities.any {
                                    it.groupId == event.groupId && it.serverSeq == event.serverSeq
                                }
                            ) {
                                continue
                            }
                            val id = if (event.id != 0L) event.id else state.nextActivityId++
                            if (id >= state.nextActivityId) state.nextActivityId = id + 1
                            state.activities += event.copy(id = id)
                        }
                        Unit
                    }
                    "deleteActivityForGroup" -> {
                        val groupId = a[0] as String
                        state.activities.removeAll { it.groupId == groupId }
                        Unit
                    }
                    "recordCountForGroup" -> {
                        val groupId = a[0] as String
                        state.expenses.values.count { it.groupId == groupId } +
                            state.payments.values.count { it.groupId == groupId }
                    }
                    "observeAllActivity" -> flowOf(state.activities.toList())
                    "observeActivityCount" -> flowOf(state.activities.size)
                    "observeAllGroupsIncludingDeleted" -> flowOf(
                        state.groups.values.sortedWith(
                            compareByDescending<SplitGroupEntity> { it.createdAtMs }.thenBy { it.id },
                        ),
                    )
                    "observeAllMembersIncludingDeleted" -> flowOf(
                        state.members.values.sortedWith(
                            compareBy<SplitMemberEntity> { it.groupId }
                                .thenByDescending { it.isMe }
                                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                                .thenBy { it.id },
                        ),
                    )
                    else -> error("Unexpected SplitDao call: ${method.name}")
                }
            }
            return Proxy.newProxyInstance(
                SplitDao::class.java.classLoader,
                arrayOf(SplitDao::class.java),
                handler,
            ) as SplitDao
        }
    }
}
