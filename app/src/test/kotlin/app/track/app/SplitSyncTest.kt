package app.track.app

import app.track.core.split.SplitMethod
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplitSyncTest {

    private class InMemoryAccountStore : SplitAccountStore {
        var saved: SplitAccount? = null

        override fun load(): SplitAccount? = saved

        override fun save(account: SplitAccount) {
            saved = account
        }

        override fun clear() {
            saved = null
        }
    }

    private class Phone(
        val api: FakeSplitApi,
        wireChanges: Boolean = false,
        changeDelayMs: Long = 60_000L,
        val dao: FakeSplitDao = FakeSplitDao(),
        val accounts: InMemoryAccountStore = InMemoryAccountStore(),
        val notificationStore: SplitNotificationStore = MemorySplitNotificationStore(),
        val pendingPhones: SplitPendingPhoneStore = MemorySplitPendingPhoneStore(),
        pollingEnabled: Boolean = false,
        val pushHooks: SplitPushHooks? = null,
    ) {
        val notices = ArrayList<SplitSyncNotice>()
        var signedOutNotices = 0
        val notifications: List<SplitSyncNotice.GroupActivity>
            get() = notices.filterIsInstance<SplitSyncNotice.GroupActivity>()
        val inviteNotices: List<SplitSyncNotice.Invites>
            get() = notices.filterIsInstance<SplitSyncNotice.Invites>()
        var nowMs: Long = 1_000L
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store: SplitStore
        val sync: SplitSync

        init {
            lateinit var syncRef: SplitSync
            store = SplitStore(
                dao = dao,
                inTransaction = { block -> block() },
                clock = { nowMs },
                onChanged = if (wireChanges) {
                    { groupId -> syncRef.onLocalChange(groupId) }
                } else {
                    { _ -> }
                },
            )
            syncRef = SplitSync(
                dao = dao,
                accounts = accounts,
                api = api,
                inTransaction = { block -> block() },
                clock = { nowMs },
                notifier = object : SplitSyncNotifier {
                    override fun onNotice(notice: SplitSyncNotice) {
                        notices += notice
                    }

                    override fun onSignedOut() {
                        signedOutNotices++
                    }
                },
                notificationStore = notificationStore,
                pendingPhones = pendingPhones,
                scope = scope,
                changeDelayMs = changeDelayMs,
                pollingEnabled = pollingEnabled,
                pushHooks = pushHooks,
            )
            sync = syncRef
        }
    }

    private class Joined(
        val api: FakeSplitApi,
        val a: Phone,
        val b: Phone,
        val groupId: String,
        val aMe: String,
        val bMe: String,
        val inviteCode: String,
    )

    private suspend fun joinedGroup(name: String = "Goa trip"): Joined {
        val api = FakeSplitApi()
        val a = Phone(api)
        val b = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.createGroup(name, "Aarav", listOf("Bhavna")).ok()
        val aMe = a.dao.membersOnce(group.id).first { it.isMe }.id
        val url = a.sync.shareGroup(group.id).ok()
        val code = splitInviteCodeFromUri(url)
        assertNotNull(code)
        b.sync.createAccount(PHONE_B, PIN, "Bhavna").ok()
        assertEquals(group.id, b.sync.joinInvite(code).ok())
        a.sync.syncAll().ok()
        val bMe = b.dao.membersOnce(group.id).first { it.isMe }.id
        assertTrue(a.dao.membersOnce(group.id).any { it.id == bMe && it.userId == b.sync.account.value!!.userId })
        a.notices.clear()
        b.notices.clear()
        return Joined(api, a, b, group.id, aMe, bMe, code)
    }

    private suspend fun Phone.addExpense(
        groupId: String,
        title: String,
        amountPaise: Long,
        payerId: String,
        memberIds: List<String>,
        transactionId: Long? = null,
    ) = store.saveExpense(
        SplitExpenseDraft(
            groupId = groupId,
            title = title,
            amountPaise = amountPaise,
            dateMs = nowMs,
            payers = mapOf(payerId to amountPaise),
            method = SplitMethod.EQUAL,
            parts = memberIds.associateWith { 0L },
            transactionId = transactionId,
        ),
    ).ok()

    @Test
    fun `account create login lockout and logout`() = runBlocking {
        val api = FakeSplitApi()
        val phone = Phone(api)
        assertEquals(SplitSyncState.SignedOut, phone.sync.state.value)
        assertEquals(SplitSyncError.BadRequest, phone.sync.createAccount("12345", PIN, "Aarav").failure())
        phone.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        assertEquals(SplitSyncError.PhoneTaken, phone.sync.createAccount(PHONE_A, PIN, "Other").failure())
        val account = phone.accounts.saved!!
        assertEquals("Aarav", account.name)
        assertEquals(PHONE_A, account.phone)
        assertEquals(SplitSyncState.Idle, phone.sync.state.value)

        phone.sync.logout()
        assertEquals(SplitSyncState.SignedOut, phone.sync.state.value)
        assertNull(phone.sync.account.value)
        assertNull(phone.accounts.saved)

        for (i in 1..4) {
            assertEquals(SplitSyncError.WrongLogin, phone.sync.login(PHONE_A, "000000").failure())
        }
        val locked = phone.sync.login(PHONE_A, "000000").failure()
        assertTrue(locked is SplitSyncError.Locked && locked.retryAfterSec > 0)
        assertTrue(phone.sync.login(PHONE_A, PIN).failure() is SplitSyncError.Locked)

        api.nowMs += 15L * 60L * 1000L
        val again = phone.sync.login(PHONE_A, PIN).ok()
        assertEquals(account.userId, again.userId)
        assertEquals(SplitSyncState.Idle, phone.sync.state.value)
        assertEquals(again.token, phone.accounts.saved!!.token)
    }

    @Test
    fun `share preview join links members and suppresses first sync notifications`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        val b = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.createGroup("Goa trip", "Aarav", listOf("Bhavna")).ok()
        val url = a.sync.shareGroup(group.id).ok()
        assertTrue(url.startsWith("https://$SPLIT_INVITE_HOST/i/"))
        val code = splitInviteCodeFromUri(url)!!
        assertEquals(url, "https://$SPLIT_INVITE_HOST/i/$code")
        assertTrue(a.notifications.isEmpty())

        b.sync.createAccount(PHONE_B, PIN, "Bhavna").ok()
        val preview = b.sync.previewInvite(code).ok()
        assertEquals("Goa trip", preview.groupName)
        assertEquals("Aarav", preview.invitedBy)
        assertEquals(2, preview.people)
        assertEquals(SplitSyncError.BadInvite, b.sync.previewInvite("short").failure())
        assertEquals(SplitSyncError.BadInvite, b.sync.previewInvite("B".repeat(22)).failure())

        val joinedId = b.sync.joinInvite(code).ok()
        assertEquals(group.id, joinedId)
        assertTrue(b.notifications.isEmpty())
        val bAccount = b.sync.account.value!!
        val bSnapshot = b.store.observeGroup(group.id).first()!!
        val bMe = bSnapshot.members.filter { it.isMe }
        assertEquals(1, bMe.size)
        assertEquals(bAccount.userId, bMe.single().userId)
        assertEquals("Bhavna", bMe.single().name)
        val aMemberOnB = bSnapshot.members.single { it.name == "Aarav" }
        assertFalse(aMemberOnB.isMe)
        assertNotNull(aMemberOnB.userId)

        a.sync.syncAll().ok()
        val aSnapshot = a.store.observeGroup(group.id).first()!!
        val aMe = aSnapshot.members.filter { it.isMe }
        assertEquals(1, aMe.size)
        assertEquals(a.sync.account.value!!.userId, aMe.single().userId)
        assertTrue(aSnapshot.members.none { it.isMe && it.userId != a.sync.account.value!!.userId })
        assertEquals(1, a.notifications.size)
        assertEquals(listOf("Bhavna joined Goa trip"), a.notifications.single().lines)
        assertTrue(b.notifications.isEmpty())

        // Re-joining the same group is idempotent.
        val membersBefore = b.dao.membersOnce(group.id).size
        assertEquals(group.id, b.sync.joinInvite(code).ok())
        assertEquals(membersBefore, b.dao.membersOnce(group.id).size)
    }

    @Test
    fun `edits flow both ways and only new entries notify`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        val expense = a.addExpense(f.groupId, "Dinner", 120_000, f.aMe, listOf(f.aMe, f.bMe), transactionId = 42)
        a.nowMs = 2_000
        a.sync.syncGroup(f.groupId).ok()
        assertTrue(a.notifications.isEmpty())
        assertNull(a.dao.pendingGroup(f.groupId))

        b.sync.syncGroup(f.groupId).ok()
        assertEquals(1, b.notifications.size)
        val bNotice = b.notifications.single()
        assertEquals("Goa trip", bNotice.groupName)
        assertEquals(listOf("Aarav added Dinner in Goa trip"), bNotice.lines)
        var snapshotB = b.store.observeGroup(f.groupId).first()!!
        assertEquals(120_000L, snapshotB.expenses.single().expense.amountPaise)
        assertEquals(60_000L, snapshotB.netBalances[f.aMe])
        assertEquals(-60_000L, snapshotB.netBalances[f.bMe])

        b.nowMs = 3_000
        b.store.saveExpense(
            SplitExpenseDraft(
                id = expense.id,
                groupId = f.groupId,
                title = "Dinner and cab",
                amountPaise = 90_000,
                dateMs = 2_500,
                payers = mapOf(f.bMe to 90_000),
                method = SplitMethod.EQUAL,
                parts = mapOf(f.aMe to 0L, f.bMe to 0L),
                transactionId = 7L,
            ),
        ).ok()
        b.sync.syncGroup(f.groupId).ok()
        assertEquals(1, b.notifications.size)
        a.sync.syncGroup(f.groupId).ok()
        assertEquals(1, a.notifications.size)
        assertEquals(listOf("Bhavna changed Dinner and cab in Goa trip"), a.notifications.single().lines)
        val snapshotA = a.store.observeGroup(f.groupId).first()!!
        assertEquals("Dinner and cab", snapshotA.expenses.single().expense.title)
        assertEquals(90_000L, snapshotA.expenses.single().expense.amountPaise)
        assertEquals(-45_000L, snapshotA.netBalances[f.aMe])
        assertEquals(45_000L, snapshotA.netBalances[f.bMe])

        b.nowMs = 4_000
        val payment = b.store.recordPayment(
            SplitPaymentDraft(f.groupId, f.aMe, f.bMe, 45_000, 3_500, transactionId = 9L),
        ).ok()
        b.sync.syncGroup(f.groupId).ok()
        assertEquals(1, b.notifications.size)
        a.sync.syncGroup(f.groupId).ok()
        assertEquals(2, a.notifications.size)
        assertEquals(listOf("Bhavna recorded a payment in Goa trip"), a.notifications.last().lines)
        assertEquals(0L, a.store.observeGroup(f.groupId).first()!!.netBalances.getValue(f.aMe))
        assertEquals(0L, a.store.observeGroup(f.groupId).first()!!.netBalances.getValue(f.bMe))

        b.nowMs = 5_000
        b.store.deletePayment(payment.id).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        assertTrue(a.store.observeGroup(f.groupId).first()!!.payments.isEmpty())
        assertEquals(3, a.notifications.size)
        assertEquals(listOf("Bhavna deleted a payment in Goa trip"), a.notifications.last().lines)
        assertEquals(-45_000L, a.store.observeGroup(f.groupId).first()!!.netBalances[f.aMe])

        b.nowMs = 6_000
        b.store.deleteExpense(expense.id).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        assertTrue(a.store.observeGroup(f.groupId).first()!!.expenses.isEmpty())
        assertEquals(4, a.notifications.size)
        assertEquals(listOf("Bhavna deleted Dinner and cab in Goa trip"), a.notifications.last().lines)
        assertEquals(0L, a.store.observeGroup(f.groupId).first()!!.netBalances[f.aMe])
    }

    @Test
    fun `newest timestamp wins and a tie keeps the stored record`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        a.nowMs = 5_000
        a.store.renameGroup(f.groupId, "Goa A").ok()
        b.nowMs = 6_000
        b.store.renameGroup(f.groupId, "Goa B").ok()
        a.sync.syncGroup(f.groupId).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        assertEquals("Goa B", a.dao.groupIncludingDeleted(f.groupId)!!.name)
        assertEquals("Goa B", b.dao.groupIncludingDeleted(f.groupId)!!.name)

        a.nowMs = 7_000
        b.nowMs = 7_000
        a.store.renameGroup(f.groupId, "Tie A").ok()
        b.store.renameGroup(f.groupId, "Tie B").ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        assertEquals("Tie B", a.dao.groupIncludingDeleted(f.groupId)!!.name)
        assertEquals("Tie B", b.dao.groupIncludingDeleted(f.groupId)!!.name)
        assertFalse(a.dao.groupIncludingDeleted(f.groupId)!!.pending)
        assertEquals("Tie B", a.store.observeGroup(f.groupId).first()!!.group.name)
    }

    @Test
    fun `edit during upload stays pending and a newer server record does not overwrite it`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        a.nowMs = 8_000
        a.store.renameGroup(f.groupId, "Local newer").ok()
        var hookRuns = 1
        f.api.beforeSyncResponse = {
            if (hookRuns == 1) {
                hookRuns = 0
                a.nowMs = 9_000
                a.store.renameGroup(f.groupId, "During upload").ok()
            }
        }
        val callsBefore = f.api.syncCalls
        a.sync.syncGroup(f.groupId).ok()
        assertEquals(2, f.api.syncCalls - callsBefore)
        val local = a.dao.groupIncludingDeleted(f.groupId)!!
        assertEquals("During upload", local.name)
        assertEquals(9_000L, local.updatedAtMs)
        assertFalse(local.pending)
        b.sync.syncAll().ok()
        assertEquals("During upload", b.dao.groupIncludingDeleted(f.groupId)!!.name)
        assertTrue(a.notifications.isEmpty())
        assertTrue(b.notifications.isEmpty())
    }

    @Test
    fun `removal hides the group for the removed phone and keeps its rows`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        a.addExpense(f.groupId, "Dinner", 100_000, f.aMe, listOf(f.aMe, f.bMe))
        a.nowMs = 2_000
        a.sync.syncGroup(f.groupId).ok()
        b.sync.syncGroup(f.groupId).ok()
        b.nowMs = 3_000
        b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 50_000, 2_500)).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        assertTrue(a.store.observeGroup(f.groupId).first()!!.netBalances.values.all { it == 0L })

        a.nowMs = 4_000
        a.store.removeMember(f.bMe).ok()
        a.sync.syncGroup(f.groupId).ok()
        assertTrue(b.dao.sharedGroupIds().isNotEmpty())
        b.notices.clear()

        b.sync.syncAll().ok()
        assertTrue(b.store.observeGroupSnapshots().first().isEmpty())
        val bMe = b.dao.memberIncludingDeleted(f.bMe)!!
        assertTrue(bMe.removed)
        assertFalse(bMe.pending)
        assertNotNull(b.dao.groupIncludingDeleted(f.groupId))
        assertEquals(SplitSyncState.Idle, b.sync.state.value)
        assertEquals(SplitSyncError.NotShared, b.sync.syncGroup(f.groupId).failure())
        assertTrue(b.notifications.isEmpty())

        a.sync.syncGroup(f.groupId).ok()
        val aSnapshot = a.store.observeGroup(f.groupId).first()!!
        assertTrue(aSnapshot.members.single { it.id == f.bMe }.removed)
        assertTrue(aSnapshot.activeMembers.any { it.id == f.aMe })
        assertTrue(aSnapshot.activeMembers.none { it.id == f.bMe })
    }

    @Test
    fun `leaving uploads the member removal and hides the group locally`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        b.store.leaveGroup(f.groupId).ok()
        assertTrue(b.store.observeGroupSnapshots().first().isEmpty())
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        val aSnapshot = a.store.observeGroup(f.groupId).first()!!
        assertTrue(aSnapshot.members.single { it.id == f.bMe }.removed)
        assertTrue(aSnapshot.activeMembers.none { it.id == f.bMe })
    }

    @Test
    fun `group deletion reaches the other phone and stops syncing`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        a.store.deleteGroup(f.groupId).ok()
        assertTrue(a.store.observeGroupSnapshots().first().isEmpty())
        a.sync.syncGroup(f.groupId).ok()
        assertTrue(a.dao.sharedGroupIds().isEmpty())

        b.sync.syncAll().ok()
        assertTrue(b.store.observeGroupSnapshots().first().isEmpty())
        assertTrue(b.dao.groupIncludingDeleted(f.groupId)!!.deleted)
        assertTrue(b.dao.sharedGroupIds().isEmpty())
        assertEquals(SplitSyncError.NotShared, b.sync.syncGroup(f.groupId).failure())
        assertTrue(b.notifications.isEmpty())
    }

    @Test
    fun `upload pages stay at 200 with group and me member first and pulls follow more`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.createGroup("Big trip", "Aarav", listOf("Bhavna")).ok()
        val aMe = a.dao.membersOnce(group.id).first { it.isMe }.id
        repeat(205) { index ->
            a.nowMs = 1_000L + index
            a.store.saveExpense(
                SplitExpenseDraft(
                    groupId = group.id,
                    title = "Item ${index + 1}",
                    amountPaise = 1_000L + index,
                    dateMs = 1_000L + index,
                    payers = mapOf(aMe to 1_000L + index),
                    method = SplitMethod.EQUAL,
                    parts = mapOf(aMe to 0L),
                ),
            ).ok()
        }
        val url = a.sync.shareGroup(group.id).ok()
        assertEquals(200, api.maxChangesInRequest)
        val firstUploaded = api.sentRecords.take(200)
        assertTrue(firstUploaded[0] is SplitServerRecord.Group && firstUploaded[0].id == group.id)
        assertTrue(firstUploaded[1] is SplitServerRecord.Member && firstUploaded[1].id == aMe)
        assertEquals(205, api.sentRecords.count { it is SplitServerRecord.Expense })
        assertNull(a.dao.pendingGroup(group.id))
        assertTrue(a.dao.pendingExpenses(group.id).isEmpty())
        assertEquals(205, a.store.observeGroup(group.id).first()!!.expenses.size)

        val b = Phone(api)
        b.sync.createAccount(PHONE_B, PIN, "Bhavna").ok()
        val code = splitInviteCodeFromUri(url)!!
        api.pageLimit = 3
        val callsBefore = api.syncCalls
        assertEquals(group.id, b.sync.joinInvite(code).ok())
        assertTrue(api.syncCalls - callsBefore >= 70)
        assertTrue(b.notifications.isEmpty())
        assertEquals(205, b.store.observeGroup(group.id).first()!!.expenses.size)
        assertEquals(2, b.dao.membersOnce(group.id).size)
        val claimed = b.dao.membersOnce(group.id).single { it.isMe }
        assertEquals("Bhavna", claimed.name)
        assertTrue(b.dao.membersOnce(group.id).any { it.id == claimed.id && it.userId == b.sync.account.value!!.userId })
        assertTrue(b.dao.pendingExpenses(group.id).isEmpty())
        assertEquals(SplitSyncState.Idle, b.sync.state.value)
    }

    @Test
    fun `paged pull groups notifications and keeps the cursor when a later page goes offline`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        for (i in 1..5) {
            a.nowMs = 2_000L + i
            a.addExpense(f.groupId, "Dinner $i", 10_000L + i, f.aMe, listOf(f.aMe, f.bMe))
        }
        a.sync.syncGroup(f.groupId).ok()

        f.api.pageLimit = 2
        b.sync.syncGroup(f.groupId).ok()
        assertEquals(1, b.notifications.size)
        val grouped = b.notifications.single()
        assertEquals(5, grouped.lines.size)
        val copy = splitGroupNotificationCopy(grouped.groupName, grouped.lines)
        assertEquals("Shared groups", copy.title)
        assertEquals("5 changes in Goa trip", copy.text)
        assertEquals(5, copy.lines.size)
        assertTrue(copy.lines.all { "Aarav added" in it && it.endsWith("in Goa trip") })
        assertEquals(5, b.store.observeGroup(f.groupId).first()!!.expenses.size)

        for (i in 1..3) {
            a.nowMs = 3_000L + i
            a.addExpense(f.groupId, "Cab $i", 20_000L + i, f.aMe, listOf(f.aMe, f.bMe))
        }
        a.sync.syncGroup(f.groupId).ok()
        f.api.pageLimit = 1
        var hookCalls = 0
        f.api.beforeSyncResponse = {
            hookCalls++
            if (hookCalls == 1) f.api.offline = true
        }
        assertEquals(SplitSyncError.Offline, b.sync.syncGroup(f.groupId).failure())
        assertEquals(SplitSyncState.Offline, b.sync.state.value)
        assertEquals(6, b.store.observeGroup(f.groupId).first()!!.expenses.size)
        assertEquals(1, b.notifications.size)
        val cursorAfterFirstPage = b.dao.syncState(f.groupId)!!.cursor
        assertTrue(cursorAfterFirstPage > 0L)

        f.api.beforeSyncResponse = null
        f.api.offline = false
        b.sync.syncGroup(f.groupId).ok()
        assertEquals(SplitSyncState.Idle, b.sync.state.value)
        assertEquals(8, b.store.observeGroup(f.groupId).first()!!.expenses.size)
        assertEquals(2, b.notifications.size)
        assertEquals(
            listOf(
                "Aarav added Cab 1 in Goa trip",
                "Aarav added Cab 2 in Goa trip",
                "Aarav added Cab 3 in Goa trip",
            ),
            b.notifications.last().lines,
        )
        assertTrue(b.dao.syncState(f.groupId)!!.cursor > cursorAfterFirstPage)
    }

    @Test
    fun `restore on a new phone pulls every group without notifications`() = runBlocking {
        val f = joinedGroup()
        f.a.nowMs = 2_000
        f.a.addExpense(f.groupId, "Dinner", 100_000, f.aMe, listOf(f.aMe, f.bMe))
        f.a.sync.syncGroup(f.groupId).ok()
        f.b.sync.syncGroup(f.groupId).ok()
        f.b.notices.clear()

        val c = Phone(f.api)
        val account = c.sync.login(PHONE_A, PIN).ok()
        assertEquals(f.a.sync.account.value!!.userId, account.userId)
        assertTrue(c.notifications.isEmpty())
        val snapshotC = c.store.observeGroup(f.groupId).first()!!
        assertEquals("Goa trip", snapshotC.group.name)
        assertEquals(100_000L, snapshotC.expenses.single().expense.amountPaise)
        val cMe = snapshotC.members.filter { it.isMe }
        assertEquals(1, cMe.size)
        assertEquals(account.userId, cMe.single().userId)
        assertTrue(snapshotC.members.any { it.id == f.bMe && !it.isMe && it.userId != null })

        c.nowMs = 3_000
        c.addExpense(f.groupId, "Cab", 40_000, cMe.single().id, listOf(cMe.single().id, f.bMe))
        c.sync.syncGroup(f.groupId).ok()
        f.b.sync.syncAll().ok()
        assertEquals(1, f.b.notifications.size)
        assertEquals(listOf("Aarav added Cab in Goa trip"), f.b.notifications.last().lines)
    }

    @Test
    fun `restore hides a shared group the server no longer lists`() = runBlocking {
        val api = FakeSplitApi()
        val d = Phone(api)
        val e = Phone(api)
        d.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        e.sync.createAccount(PHONE_B, PIN, "Bhavna").ok()
        val group = d.store.createGroup("Goa trip", "Aarav").ok()
        val url = d.sync.shareGroup(group.id).ok()
        val code = splitInviteCodeFromUri(url)!!
        assertEquals(group.id, e.sync.joinInvite(code).ok())
        d.sync.syncAll().ok()
        e.sync.syncAll().ok()
        val dMeOnE = e.dao.membersOnce(group.id).first { it.userId == d.sync.account.value!!.userId }
        assertFalse(dMeOnE.isMe)
        e.store.removeMember(dMeOnE.id).ok()
        e.nowMs = 2_000
        e.sync.syncGroup(group.id).ok()

        assertEquals(0, d.sync.restoreGroups().ok())
        assertTrue(d.store.observeGroupSnapshots().first().isEmpty())
        val dMe = d.dao.membersOnce(group.id).first { it.isMe }
        assertTrue(dMe.removed)
        assertTrue(d.dao.sharedGroupIds().isEmpty())
    }

    @Test
    fun `401 signs out and keeps local data until login again`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        a.nowMs = 2_000
        a.addExpense(f.groupId, "Dinner", 50_000, f.aMe, listOf(f.aMe, f.bMe))
        a.sync.syncGroup(f.groupId).ok()
        b.sync.syncGroup(f.groupId).ok()

        // Server forgets B's token.
        val token = b.sync.account.value!!.token
        f.api.logout(token).ok()
        b.nowMs = 3_000
        b.store.renameGroup(f.groupId, "Goa B").ok()
        assertEquals(SplitSyncError.NotSignedIn, b.sync.syncGroup(f.groupId).failure())
        assertEquals(SplitSyncState.SignedOut, b.sync.state.value)
        assertNull(b.sync.account.value)
        assertNull(b.accounts.saved)
        assertNotNull(b.dao.groupIncludingDeleted(f.groupId))
        assertEquals("Goa B", b.dao.groupIncludingDeleted(f.groupId)!!.name)

        assertEquals(SplitSyncError.NotSignedIn, b.sync.syncGroup(f.groupId).failure())
        b.sync.login(PHONE_B, PIN).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        assertEquals("Goa B", a.dao.groupIncludingDeleted(f.groupId)!!.name)
    }

    @Test
    fun `transactionId is never uploaded and local links survive server updates`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        val expense = a.addExpense(f.groupId, "Dinner", 100_000, f.aMe, listOf(f.aMe, f.bMe), transactionId = 42)
        a.nowMs = 2_000
        a.sync.syncGroup(f.groupId).ok()
        b.sync.syncGroup(f.groupId).ok()
        assertNull(b.dao.expenseIncludingDeleted(expense.id)!!.transactionId)

        b.nowMs = 3_000
        b.store.saveExpense(
            SplitExpenseDraft(
                id = expense.id,
                groupId = f.groupId,
                title = "Dinner B",
                amountPaise = 100_000,
                dateMs = 1_000,
                payers = mapOf(f.bMe to 100_000),
                method = SplitMethod.EQUAL,
                parts = mapOf(f.aMe to 0L, f.bMe to 0L),
                transactionId = 99L,
            ),
        ).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.nowMs = 4_000
        a.store.saveExpense(
            SplitExpenseDraft(
                id = expense.id,
                groupId = f.groupId,
                title = "Dinner A",
                amountPaise = 100_000,
                dateMs = 1_000,
                payers = mapOf(f.aMe to 100_000),
                method = SplitMethod.EQUAL,
                parts = mapOf(f.aMe to 0L, f.bMe to 0L),
                transactionId = 42L,
            ),
        ).ok()
        a.sync.syncGroup(f.groupId).ok()
        b.sync.syncGroup(f.groupId).ok()
        val updatedOnB = b.dao.expenseIncludingDeleted(expense.id)!!
        assertEquals("Dinner A", updatedOnB.title)
        assertEquals(99L, updatedOnB.transactionId)
        assertEquals(42L, a.dao.expenseIncludingDeleted(expense.id)!!.transactionId)

        b.nowMs = 5_000
        val payment = b.store.recordPayment(
            SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 4_500, transactionId = 55L),
        ).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        a.nowMs = 6_000
        a.store.deletePayment(payment.id).ok()
        a.sync.syncGroup(f.groupId).ok()
        b.sync.syncGroup(f.groupId).ok()
        val deleted = b.dao.paymentIncludingDeleted(payment.id)!!
        assertTrue(deleted.deleted)
        assertEquals(55L, deleted.transactionId)

        val json = SplitRecordCodec.encode(f.api.sentRecords).toString()
        assertFalse("transactionId" in json)
    }

    @Test
    fun `local change triggers a debounced sync only for shared groups`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api, wireChanges = true, changeDelayMs = 10L)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val localOnly = a.store.createGroup("Not shared", "Aarav").ok()
        val localMe = a.dao.membersOnce(localOnly.id).first { it.isMe }.id
        a.nowMs = 2_000
        a.store.addMember(localOnly.id, "Chetan").ok()
        delay(80)
        assertTrue(api.sentRecords.isEmpty())

        val shared = a.store.createGroup("Goa trip", "Aarav").ok()
        a.sync.shareGroup(shared.id).ok()
        val sentBefore = api.sentRecords.size
        a.nowMs = 5_000
        a.store.renameGroup(shared.id, "Renamed trip").ok()
        withTimeout(3_000) {
            while (a.dao.pendingGroup(shared.id) != null) delay(10)
        }
        val uploaded = api.sentRecords.drop(sentBefore).filterIsInstance<SplitServerRecord.Group>().last()
        assertEquals("Renamed trip", uploaded.name)
        assertNotNull(localMe)

        // Foreground sync and the push entry point both run a full sync.
        a.nowMs = 6_000
        a.store.renameGroup(shared.id, "Push trip").ok()
        a.sync.onPushReceived()
        withTimeout(3_000) {
            while (a.dao.pendingGroup(shared.id) != null) delay(10)
        }
        assertTrue(api.sentRecords.filterIsInstance<SplitServerRecord.Group>().any { it.name == "Push trip" })
    }

    @Test
    fun `periodic sync runs only when signed in with a shared group`() = runBlocking {
        val api = FakeSplitApi()
        val phone = Phone(api)
        phone.sync.runPeriodicSync()
        assertEquals(0, api.syncCalls)
        assertEquals(SplitSyncState.SignedOut, phone.sync.state.value)

        phone.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = phone.store.createGroup("Goa trip", "Aarav").ok()
        phone.sync.runPeriodicSync()
        assertEquals(0, api.syncCalls)

        val url = phone.sync.shareGroup(group.id).ok()
        assertNotNull(url)
        val calls = api.syncCalls
        phone.nowMs = 3_000
        phone.store.renameGroup(group.id, "Goa 2").ok()
        phone.sync.runPeriodicSync()
        assertEquals(calls + 1, api.syncCalls)
        assertNull(phone.dao.pendingGroup(group.id))
    }

    @Test
    fun `store writes mark rows pending and timestamps increase when the clock goes back`() = runBlocking {
        val dao = FakeSplitDao()
        var now = 1_000L
        val store = SplitStore(dao = dao, clock = { now })
        val group = store.createGroup("Goa trip", "Aarav", listOf("Bhavna")).ok()
        val me = dao.membersOnce(group.id).first { it.isMe }
        val other = dao.membersOnce(group.id).first { !it.isMe }
        assertTrue(dao.groupIncludingDeleted(group.id)!!.pending)
        assertTrue(dao.membersOnce(group.id).all { it.pending && it.userId == null })

        now = 500
        store.renameGroup(group.id, "Goa").ok()
        val renamed = dao.groupIncludingDeleted(group.id)!!
        assertEquals(1_001L, renamed.updatedAtMs)
        assertTrue(renamed.pending)

        now = 540
        store.renameMember(me.id, "Aarav K").ok()
        assertEquals(1_001L, dao.memberIncludingDeleted(me.id)!!.updatedAtMs)
        assertTrue(dao.memberIncludingDeleted(me.id)!!.pending)

        val added = store.addMember(group.id, "Chetan").ok()
        assertTrue(added.pending)
        now = 550
        store.renameMember(added.id, "Chetan S").ok()
        assertEquals(550L, dao.memberIncludingDeleted(added.id)!!.updatedAtMs)
        assertTrue(dao.memberIncludingDeleted(added.id)!!.pending)

        now = 560
        val expense = store.saveExpense(
            SplitExpenseDraft(
                groupId = group.id,
                title = "Dinner",
                amountPaise = 30_000,
                dateMs = 1_000,
                payers = mapOf(me.id to 30_000),
                method = SplitMethod.EQUAL,
                parts = mapOf(me.id to 0L, other.id to 0L),
            ),
        ).ok()
        assertTrue(expense.pending)
        now = 100
        store.saveExpense(
            SplitExpenseDraft(
                id = expense.id,
                groupId = group.id,
                title = "Dinner 2",
                amountPaise = 30_000,
                dateMs = 1_000,
                payers = mapOf(other.id to 30_000),
                method = SplitMethod.EQUAL,
                parts = mapOf(me.id to 0L, other.id to 0L, added.id to 0L),
            ),
        ).ok()
        val edited = dao.expenseIncludingDeleted(expense.id)!!
        assertEquals(561L, edited.updatedAtMs)
        assertTrue(edited.pending)

        now = 100
        store.deleteExpense(expense.id).ok()
        val deleted = dao.expenseIncludingDeleted(expense.id)!!
        assertEquals(562L, deleted.updatedAtMs)
        assertTrue(deleted.deleted && deleted.pending)

        now = 100
        val payment = store.recordPayment(
            SplitPaymentDraft(group.id, other.id, me.id, 10_000, 2_000),
        ).ok()
        assertTrue(payment.pending)
        dao.upsertPayment(payment.copy(pending = false))
        now = 50
        store.deletePayment(payment.id).ok()
        val deletedPayment = dao.paymentIncludingDeleted(payment.id)!!
        assertEquals(payment.updatedAtMs + 1L, deletedPayment.updatedAtMs)
        assertTrue(deletedPayment.deleted && deletedPayment.pending)

        // A settled member can leave even after the clock moved back; the row stays pending.
        now = 10
        store.leaveGroup(group.id).ok()
        val leftMe = dao.memberIncludingDeleted(me.id)!!
        assertTrue(leftMe.removed && leftMe.pending)
        assertEquals(1_002L, leftMe.updatedAtMs)
    }

    @Test
    fun `share sends the account name so invite pages never say You`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        val b = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Asha").ok()
        val group = a.store.createGroup("Goa trip", "You", listOf("Amit")).ok()
        val url = a.sync.shareGroup(group.id).ok()
        assertEquals("Asha", a.dao.membersOnce(group.id).first { it.isMe }.name)

        val code = splitInviteCodeFromUri(url)!!
        b.sync.createAccount(PHONE_B, PIN, "Bala").ok()
        val preview = b.sync.previewInvite(code).ok()
        assertEquals("Asha", preview.invitedBy)
        assertEquals(2, preview.people)
        b.sync.joinInvite(code).ok()
        val aOnB = b.dao.membersOnce(group.id).single { it.userId == a.sync.account.value!!.userId }
        assertEquals("Asha", aOnB.name)
        assertFalse(aOnB.isMe)
    }

    @Test
    fun `logout keeps shared groups marked so the signed out line shows and login resumes sync`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        assertEquals(1, b.dao.sharedGroupCount())
        val cursorBefore = b.dao.syncState(f.groupId)!!.cursor

        b.sync.logout()
        assertEquals(SplitSyncState.SignedOut, b.sync.state.value)
        assertNull(b.sync.account.value)
        assertEquals(1, b.dao.sharedGroupCount())
        assertEquals(cursorBefore, b.dao.syncState(f.groupId)!!.cursor)
        assertEquals(SplitSyncError.NotSignedIn, b.sync.syncAll().failure())

        a.nowMs = 2_000
        a.addExpense(f.groupId, "Taxi", 48_000, f.aMe, listOf(f.aMe, f.bMe))
        a.sync.syncGroup(f.groupId).ok()

        b.sync.login(PHONE_B, PIN).ok()
        assertEquals(1, b.dao.sharedGroupCount())
        val titles = b.store.observeGroup(f.groupId).first()!!.expenses.map { it.expense.title }
        assertEquals(listOf("Taxi"), titles)
    }

    @Test
    fun `own activity is replaced by the server event without duplicates`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        a.nowMs = 2_000
        val expense = a.addExpense(f.groupId, "Taxi", 30_000, f.aMe, listOf(f.aMe, f.bMe))
        val localAdded = a.dao.activities.single { it.recordId == expense.id }
        assertEquals(SplitActivityActions.ADDED, localAdded.action)
        assertNull(localAdded.serverSeq)
        assertFalse(localAdded.kept)
        assertEquals(f.aMe, localAdded.actorMemberId)

        a.sync.syncGroup(f.groupId).ok()
        val addedEvents = a.dao.activities.filter { it.recordId == expense.id && it.action == SplitActivityActions.ADDED }
        assertEquals(1, addedEvents.size)
        assertNotNull(addedEvents.single().serverSeq)
        assertEquals(f.aMe, addedEvents.single().actorMemberId)
        assertTrue(a.dao.activities.none { it.recordId == expense.id && it.serverSeq == null })

        a.nowMs = 3_000
        a.store.saveExpense(
            SplitExpenseDraft(
                id = expense.id,
                groupId = f.groupId,
                title = "Taxi",
                amountPaise = 35_000,
                dateMs = 2_000,
                payers = mapOf(f.aMe to 35_000),
                method = SplitMethod.EQUAL,
                parts = mapOf(f.aMe to 0L, f.bMe to 0L),
            ),
        ).ok()
        val localEdit = a.dao.activities.single { it.recordId == expense.id && it.serverSeq == null }
        assertEquals(SplitActivityActions.EDITED, localEdit.action)
        assertEquals("amount", localEdit.changed)
        assertEquals(30_000L, localEdit.previousAmountPaise)
        assertEquals(35_000L, localEdit.amountPaise)
        assertFalse(localEdit.kept)

        a.sync.syncGroup(f.groupId).ok()
        val edited = a.dao.activities.filter { it.recordId == expense.id && it.action == SplitActivityActions.EDITED }
        assertEquals(1, edited.size)
        assertNotNull(edited.single().serverSeq)
        assertEquals("amount", edited.single().changed)
        assertEquals(35_000L, edited.single().amountPaise)
        assertEquals(30_000L, edited.single().previousAmountPaise)
        assertTrue(a.dao.activities.none { it.recordId == expense.id && it.serverSeq == null })
        assertEquals(2, a.dao.activities.count { it.recordId == expense.id })

        b.sync.syncGroup(f.groupId).ok()
        val editsOnB = b.dao.activities.filter { it.recordId == expense.id && it.action == SplitActivityActions.EDITED }
        assertEquals(1, editsOnB.size)
        assertTrue(editsOnB.single().serverSeq != null)
    }

    @Test
    fun `first share keeps local history and skips duplicate added events`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.createGroup("Goa trip", "Aarav", listOf("Bhavna")).ok()
        val me = a.dao.membersOnce(group.id).first { it.isMe }.id
        val bhavna = a.dao.membersOnce(group.id).first { !it.isMe }.id
        a.nowMs = 2_000
        val expense = a.addExpense(group.id, "Taxi", 30_000, me, listOf(me, bhavna))
        a.nowMs = 3_000
        a.store.recordPayment(SplitPaymentDraft(group.id, bhavna, me, 10_000, 2_000)).ok()
        val before = a.dao.activities.toList()
        assertEquals(4, before.size)
        assertTrue(before.all { it.serverSeq == null && !it.kept && it.actorMemberId == me })

        a.sync.shareGroup(group.id).ok()
        val afterShare = a.dao.activities.filter { it.groupId == group.id }
        assertEquals(before.size, afterShare.size)
        assertTrue(afterShare.all { it.serverSeq == null && it.kept })
        assertEquals(setOf(SplitActivityActions.ADDED), afterShare.map { it.action }.toSet())
        assertEquals(
            setOf(
                SplitKinds.GROUP to group.id,
                SplitKinds.MEMBER to bhavna,
                SplitKinds.EXPENSE to expense.id,
                SplitKinds.PAYMENT to before.single { it.kind == SplitKinds.PAYMENT }.recordId,
            ),
            afterShare.map { it.kind to it.recordId }.toSet(),
        )
        val state = a.dao.syncState(group.id)!!
        assertTrue(state.cursor > 0L)
        assertTrue(state.activityCursor > 0L)

        // A later edit adds the server event and keeps the older local added event.
        a.nowMs = 4_000
        a.store.saveExpense(
            SplitExpenseDraft(
                id = expense.id,
                groupId = group.id,
                title = "Taxi 2",
                amountPaise = 30_000,
                dateMs = 2_000,
                payers = mapOf(me to 30_000),
                method = SplitMethod.EQUAL,
                parts = mapOf(me to 0L, bhavna to 0L),
            ),
        ).ok()
        a.sync.syncGroup(group.id).ok()
        val expenseEvents = a.dao.activities.filter { it.groupId == group.id && it.recordId == expense.id }
        assertEquals(2, expenseEvents.size)
        assertEquals(1, expenseEvents.count { it.action == SplitActivityActions.ADDED && it.serverSeq == null && it.kept })
        assertEquals(1, expenseEvents.count { it.action == SplitActivityActions.EDITED && it.serverSeq != null })
        assertTrue(expenseEvents.none { it.action == SplitActivityActions.EDITED && it.serverSeq == null })
    }

    @Test
    fun `editing again during record or activity sync leaves no duplicate`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        a.nowMs = 2_000
        val expense = a.addExpense(f.groupId, "Taxi", 30_000, f.aMe, listOf(f.aMe, f.bMe))
        a.sync.syncGroup(f.groupId).ok()

        a.nowMs = 3_000
        a.store.saveExpense(
            SplitExpenseDraft(
                id = expense.id,
                groupId = f.groupId,
                title = "Taxi",
                amountPaise = 35_000,
                dateMs = 2_000,
                payers = mapOf(f.aMe to 35_000),
                method = SplitMethod.EQUAL,
                parts = mapOf(f.aMe to 0L, f.bMe to 0L),
            ),
        ).ok()
        var editDuringRecordSync = true
        f.api.beforeSyncResponse = {
            if (editDuringRecordSync) {
                editDuringRecordSync = false
                a.nowMs = 4_000
                a.store.saveExpense(
                    SplitExpenseDraft(
                        id = expense.id,
                        groupId = f.groupId,
                        title = "Taxi",
                        amountPaise = 40_000,
                        dateMs = 2_000,
                        payers = mapOf(f.aMe to 40_000),
                        method = SplitMethod.EQUAL,
                        parts = mapOf(f.aMe to 0L, f.bMe to 0L),
                    ),
                ).ok()
            }
        }
        a.sync.syncGroup(f.groupId).ok()
        f.api.beforeSyncResponse = null
        val editsAfterRecordSync = a.dao.activities.filter {
            it.recordId == expense.id && it.action == SplitActivityActions.EDITED
        }
        assertEquals(2, editsAfterRecordSync.size)
        assertTrue(editsAfterRecordSync.all { it.serverSeq != null })
        assertEquals(setOf(35_000L, 40_000L), editsAfterRecordSync.map { it.amountPaise }.toSet())
        assertTrue(editsAfterRecordSync.none { it.serverSeq == null })
        assertFalse(a.dao.expenseIncludingDeleted(expense.id)!!.pending)

        a.nowMs = 5_000
        a.store.saveExpense(
            SplitExpenseDraft(
                id = expense.id,
                groupId = f.groupId,
                title = "Taxi",
                amountPaise = 45_000,
                dateMs = 2_000,
                payers = mapOf(f.aMe to 45_000),
                method = SplitMethod.EQUAL,
                parts = mapOf(f.aMe to 0L, f.bMe to 0L),
            ),
        ).ok()
        var editDuringActivitySync = true
        f.api.beforeActivityResponse = {
            if (editDuringActivitySync) {
                editDuringActivitySync = false
                a.nowMs = 6_000
                a.store.saveExpense(
                    SplitExpenseDraft(
                        id = expense.id,
                        groupId = f.groupId,
                        title = "Taxi",
                        amountPaise = 50_000,
                        dateMs = 2_000,
                        payers = mapOf(f.aMe to 50_000),
                        method = SplitMethod.EQUAL,
                        parts = mapOf(f.aMe to 0L, f.bMe to 0L),
                    ),
                ).ok()
            }
        }
        a.sync.syncGroup(f.groupId).ok()
        f.api.beforeActivityResponse = null
        // The 45,000 edit has been answered by the server; the 50,000 edit is still local and pending.
        val editsAfterActivitySync = a.dao.activities.filter {
            it.recordId == expense.id && it.action == SplitActivityActions.EDITED
        }
        assertEquals(4, editsAfterActivitySync.size)
        assertEquals(3, editsAfterActivitySync.count { it.serverSeq != null })
        assertEquals(1, editsAfterActivitySync.count { it.serverSeq == null })
        assertEquals(50_000L, editsAfterActivitySync.single { it.serverSeq == null }.amountPaise)
        assertEquals(1, editsAfterActivitySync.count { it.amountPaise == 45_000L && it.serverSeq != null })
        assertEquals(1, editsAfterActivitySync.count { it.amountPaise == 50_000L && it.serverSeq == null })

        a.sync.syncGroup(f.groupId).ok()
        val editsFinal = a.dao.activities.filter {
            it.recordId == expense.id && it.action == SplitActivityActions.EDITED
        }
        assertEquals(4, editsFinal.size)
        assertTrue(editsFinal.all { it.serverSeq != null })
        assertTrue(a.dao.activities.none { it.recordId == expense.id && it.serverSeq == null })
    }

    @Test
    fun `activity failure including 404 does not fail record sync and retries next time`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        a.nowMs = 2_000
        val expense = a.addExpense(f.groupId, "Taxi", 30_000, f.aMe, listOf(f.aMe, f.bMe))
        val cursorBefore = a.dao.syncState(f.groupId)!!.activityCursor

        f.api.activityError = SplitApiError.Server(500)
        a.sync.syncGroup(f.groupId).ok()
        assertEquals(SplitSyncState.Idle, a.sync.state.value)
        assertNotNull(a.store.observeGroup(f.groupId).first())
        assertFalse(a.dao.expenseIncludingDeleted(expense.id)!!.pending)
        assertEquals(cursorBefore, a.dao.syncState(f.groupId)!!.activityCursor)
        val local = a.dao.activities.single { it.recordId == expense.id && it.serverSeq == null }
        assertFalse(local.kept)

        // An older server answers 404 for activity; the group stays and records still sync.
        f.api.activityError = SplitApiError.NotFound
        a.nowMs = 3_000
        a.store.saveExpense(
            SplitExpenseDraft(
                id = expense.id,
                groupId = f.groupId,
                title = "Taxi 2",
                amountPaise = 30_000,
                dateMs = 2_000,
                payers = mapOf(f.aMe to 30_000),
                method = SplitMethod.EQUAL,
                parts = mapOf(f.aMe to 0L, f.bMe to 0L),
            ),
        ).ok()
        a.sync.syncGroup(f.groupId).ok()
        assertEquals(SplitSyncState.Idle, a.sync.state.value)
        assertNotNull(a.store.observeGroup(f.groupId).first())
        assertEquals(cursorBefore, a.dao.syncState(f.groupId)!!.activityCursor)
        assertFalse(a.dao.expenseIncludingDeleted(expense.id)!!.pending)

        f.api.activityError = null
        val callsBefore = f.api.activityCalls
        a.sync.syncGroup(f.groupId).ok()
        assertTrue(f.api.activityCalls > callsBefore)
        val events = a.dao.activities.filter { it.recordId == expense.id }
        assertEquals(2, events.size)
        assertTrue(events.all { it.serverSeq != null })
        assertEquals(
            setOf(SplitActivityActions.ADDED, SplitActivityActions.EDITED),
            events.map { it.action }.toSet(),
        )
        assertTrue(a.dao.syncState(f.groupId)!!.activityCursor > cursorBefore)
    }

    @Test
    fun `activity 401 signs out like other calls while keeping synced records`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        a.nowMs = 2_000
        val expense = a.addExpense(f.groupId, "Taxi", 30_000, f.aMe, listOf(f.aMe, f.bMe))
        f.api.activityError = SplitApiError.Unauthorized
        assertEquals(SplitSyncError.NotSignedIn, a.sync.syncGroup(f.groupId).failure())
        assertEquals(SplitSyncState.SignedOut, a.sync.state.value)
        assertNull(a.sync.account.value)
        assertNotNull(a.store.observeGroup(f.groupId).first())
        assertFalse(a.dao.expenseIncludingDeleted(expense.id)!!.pending)
    }

    @Test
    fun `activity paging resumes after a failed later page`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        val newExpenseIds = ArrayList<String>()
        for (i in 1..5) {
            a.nowMs = 2_000L + i
            newExpenseIds += a.addExpense(f.groupId, "Item $i", 10_000L + i, f.aMe, listOf(f.aMe, f.bMe)).id
        }
        a.sync.syncGroup(f.groupId).ok()
        val bCountBefore = b.dao.activities.size
        val bCursorBefore = b.dao.syncState(f.groupId)!!.activityCursor

        f.api.activityPageLimit = 2
        var failAfterFirstPage = true
        f.api.beforeActivityResponse = {
            if (failAfterFirstPage) {
                failAfterFirstPage = false
                f.api.activityError = SplitApiError.Server(500)
            }
        }
        val callsBefore = f.api.activityCalls
        b.sync.syncGroup(f.groupId).ok()
        assertEquals(SplitSyncState.Idle, b.sync.state.value)
        val storedAfterPartial = b.dao.activities
            .filter { it.recordId in newExpenseIds && it.serverSeq != null }
            .size
        assertEquals(2, storedAfterPartial)
        val partialCursor = b.dao.syncState(f.groupId)!!.activityCursor
        assertTrue(partialCursor > bCursorBefore)
        assertEquals(2, f.api.activityCalls - callsBefore)

        f.api.activityError = null
        f.api.beforeActivityResponse = null
        b.sync.syncGroup(f.groupId).ok()
        val allNew = b.dao.activities.filter { it.recordId in newExpenseIds && it.serverSeq != null }
        assertEquals(5, allNew.size)
        assertEquals(5, b.dao.activities.filter { it.groupId == f.groupId }.size - bCountBefore)
        assertTrue(b.dao.syncState(f.groupId)!!.activityCursor > partialCursor)
        assertTrue(f.api.activitySinceCalls.contains(partialCursor))
    }

    @Test
    fun `deleted group pulls its deletion activity before removing sync state`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        a.nowMs = 2_000
        a.store.deleteGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        assertTrue(a.dao.sharedGroupIds().isEmpty())
        val deletedOnA = a.dao.activities.filter {
            it.groupId == f.groupId && it.action == SplitActivityActions.DELETED && it.kind == SplitKinds.GROUP
        }
        assertEquals(1, deletedOnA.size)
        assertNotNull(deletedOnA.single().serverSeq)
        assertTrue(a.dao.activities.none {
            it.groupId == f.groupId && it.action == SplitActivityActions.DELETED && it.serverSeq == null
        })

        val beforeB = b.dao.activities.size
        assertTrue(beforeB > 0)
        b.sync.syncAll().ok()
        assertTrue(b.dao.sharedGroupIds().isEmpty())
        assertTrue(b.store.observeGroupSnapshots().first().isEmpty())
        val deletedOnB = b.dao.activities.filter {
            it.groupId == f.groupId && it.action == SplitActivityActions.DELETED && it.kind == SplitKinds.GROUP
        }
        assertEquals(1, deletedOnB.size)
        assertNotNull(deletedOnB.single().serverSeq)
        assertTrue(b.dao.activities.size > beforeB)
    }

    @Test
    fun `joining and restoring on a new phone pull full activity history`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        a.nowMs = 2_000
        val expense = a.addExpense(f.groupId, "Dinner", 100_000, f.aMe, listOf(f.aMe, f.bMe))
        a.sync.syncGroup(f.groupId).ok()
        b.sync.syncGroup(f.groupId).ok()
        assertTrue(b.dao.activities.any {
            it.kind == SplitKinds.MEMBER && it.action == SplitActivityActions.JOINED && it.recordId == f.bMe
        })
        val bEvents = b.dao.activities.filter { it.groupId == f.groupId }.sortedBy { it.serverSeq }

        val c = Phone(f.api)
        c.sync.login(PHONE_A, PIN).ok()
        val cEvents = c.dao.activities.filter { it.groupId == f.groupId }.sortedBy { it.serverSeq }
        assertTrue(cEvents.isNotEmpty())
        assertEquals(
            bEvents.map { it.serverSeq to (it.kind to it.action) },
            cEvents.map { it.serverSeq to (it.kind to it.action) },
        )
        assertTrue(cEvents.any { it.kind == SplitKinds.EXPENSE && it.action == SplitActivityActions.ADDED && it.recordId == expense.id })
        assertTrue(cEvents.any { it.kind == SplitKinds.MEMBER && it.action == SplitActivityActions.JOINED })
        assertTrue(c.dao.syncState(f.groupId)!!.activityCursor > 0L)
        assertTrue(c.dao.activities.none { it.serverSeq == null })
    }

    @Test
    fun `sign out keeps history and record sync and restore preserve the activity cursor`() = runBlocking {
        val f = joinedGroup()
        val b = f.b
        f.a.nowMs = 2_000
        f.a.addExpense(f.groupId, "Dinner", 100_000, f.aMe, listOf(f.aMe, f.bMe))
        f.a.sync.syncGroup(f.groupId).ok()
        b.sync.syncGroup(f.groupId).ok()
        val historyBefore = b.dao.activities.toList()
        val cursorBeforeEdit = b.dao.syncState(f.groupId)!!.activityCursor
        assertTrue(cursorBeforeEdit > 0L)

        val sinceBeforeEdit = f.api.activitySinceCalls.size
        b.nowMs = 3_000
        b.store.renameGroup(f.groupId, "Goa 2026").ok()
        b.sync.syncGroup(f.groupId).ok()
        val sinceEdit = f.api.activitySinceCalls.drop(sinceBeforeEdit)
        assertTrue(sinceEdit.isNotEmpty())
        assertEquals(cursorBeforeEdit, sinceEdit.first())
        val cursorAfterEdit = b.dao.syncState(f.groupId)!!.activityCursor
        assertTrue(cursorAfterEdit > cursorBeforeEdit)

        // Sharing an already shared group preserves both cursors.
        val sinceBeforeShare = f.api.activitySinceCalls.size
        b.sync.shareGroup(f.groupId).ok()
        val sinceShare = f.api.activitySinceCalls.drop(sinceBeforeShare)
        assertTrue(sinceShare.isNotEmpty())
        assertEquals(cursorAfterEdit, sinceShare.first())

        // Joining a group already joined keeps both cursors.
        val sinceBeforeJoin = f.api.activitySinceCalls.size
        b.sync.joinInvite(f.inviteCode).ok()
        val sinceJoin = f.api.activitySinceCalls.drop(sinceBeforeJoin)
        assertTrue(sinceJoin.isNotEmpty())
        assertEquals(cursorAfterEdit, sinceJoin.first())

        // Restoring groups keeps the stored state and pulls from its cursor.
        val cursorBeforeRestore = b.dao.syncState(f.groupId)!!.activityCursor
        val sinceBeforeRestore = f.api.activitySinceCalls.size
        b.sync.restoreGroups().ok()
        val sinceRestore = f.api.activitySinceCalls.drop(sinceBeforeRestore)
        assertTrue(sinceRestore.isNotEmpty())
        assertEquals(cursorBeforeRestore, sinceRestore.first())

        b.sync.logout()
        assertEquals(SplitSyncState.SignedOut, b.sync.state.value)
        assertEquals(historyBefore.size + 1, b.dao.activities.size)
        assertEquals(cursorBeforeRestore, b.dao.syncState(f.groupId)!!.activityCursor)
        assertTrue(b.dao.activities.any { it.action == SplitActivityActions.EDITED && it.text == "Goa 2026" })
    }

    @Test
    fun `quiet changes check syncs only changed groups and skips invite fetch when none wait`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        val b = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        b.sync.createAccount(PHONE_B, PIN, "Bhavna").ok()
        val g1 = a.store.createGroup("Trip one", "Aarav", listOf("Bhavna")).ok()
        val code1 = splitInviteCodeFromUri(a.sync.shareGroup(g1.id).ok())!!
        b.sync.joinInvite(code1).ok()
        val g2 = a.store.createGroup("Trip two", "Aarav", listOf("Bhavna")).ok()
        val code2 = splitInviteCodeFromUri(a.sync.shareGroup(g2.id).ok())!!
        b.sync.joinInvite(code2).ok()
        a.sync.syncAll().ok()
        b.sync.syncAll().ok()
        b.notices.clear()
        val aMe1 = a.dao.membersOnce(g1.id).first { it.isMe }.id
        val bMe1 = b.dao.membersOnce(g1.id).first { it.isMe }.id

        val syncBefore = api.syncCalls
        val changesBefore = api.changesCalls
        val inviteCallsBefore = api.phoneInvitesCalls
        assertEquals(SplitPollOutcome.Ok, b.sync.checkForChanges())
        assertEquals(changesBefore + 1, api.changesCalls)
        assertEquals(syncBefore, api.syncCalls)
        assertEquals(inviteCallsBefore, api.phoneInvitesCalls)
        assertEquals(SplitSyncState.Idle, b.sync.state.value)

        a.nowMs = 2_000
        a.addExpense(g1.id, "Taxi", 30_000, aMe1, listOf(aMe1, bMe1))
        a.sync.syncGroup(g1.id).ok()
        b.nowMs = 2_000
        val syncBeforeChange = api.syncCalls
        assertEquals(SplitPollOutcome.Ok, b.sync.checkForChanges())
        assertEquals(syncBeforeChange + 1, api.syncCalls)
        assertEquals(1, b.notifications.size)
        assertEquals(listOf("Aarav added Taxi in Trip one"), b.notifications.single().lines)
        assertTrue(b.notifications.none { "Trip two" in it.lines.joinToString() })

        val syncAfterChange = api.syncCalls
        assertEquals(SplitPollOutcome.Ok, b.sync.checkForChanges())
        assertEquals(syncAfterChange, api.syncCalls)
        assertEquals(1, b.notifications.size)
    }

    @Test
    fun `a group from before the activity log is caught up once and still notifies later`() = runBlocking {
        val f = joinedGroup()
        f.api.forgetActivity(f.groupId)
        f.b.dao.upsertSyncState(f.b.dao.syncState(f.groupId)!!.copy(activityCursor = 0L))
        f.b.notices.clear()

        val syncBefore = f.api.syncCalls
        assertEquals(SplitPollOutcome.Ok, f.b.sync.checkForChanges())
        assertEquals(syncBefore + 1, f.api.syncCalls)
        assertEquals(SplitPollOutcome.Ok, f.b.sync.checkForChanges())
        assertEquals(syncBefore + 1, f.api.syncCalls)
        assertTrue(f.b.notifications.isEmpty())

        f.a.nowMs = 2_000
        f.b.nowMs = 2_000
        f.a.addExpense(f.groupId, "Taxi", 30_000, f.aMe, listOf(f.aMe, f.bMe))
        f.a.sync.syncGroup(f.groupId).ok()
        assertEquals(SplitPollOutcome.Ok, f.b.sync.checkForChanges())
        assertEquals(1, f.b.notifications.size)
    }

    @Test
    fun `a shared group missing from the changes list is synced once and then hidden`() = runBlocking {
        val f = joinedGroup()
        f.a.store.removeMember(f.bMe).ok()
        f.a.sync.syncGroup(f.groupId).ok()
        f.b.notices.clear()

        val syncBefore = f.api.syncCalls
        assertEquals(SplitPollOutcome.Ok, f.b.sync.checkForChanges())
        assertEquals(syncBefore + 1, f.api.syncCalls)
        assertTrue(f.b.dao.sharedGroupIds().isEmpty())
        assertTrue(f.b.store.observeGroupSnapshots().first().isEmpty())
        assertEquals(SplitSyncState.Idle, f.b.sync.state.value)

        val syncAfter = f.api.syncCalls
        assertEquals(SplitPollOutcome.Ok, f.b.sync.checkForChanges())
        assertEquals(syncAfter, f.api.syncCalls)
        assertTrue(f.b.notifications.isEmpty())
    }

    @Test
    fun `a listed group unknown locally is restored once without notifications`() = runBlocking {
        val f = joinedGroup()
        f.a.nowMs = 2_000
        f.a.addExpense(f.groupId, "Taxi", 30_000, f.aMe, listOf(f.aMe, f.bMe))
        f.a.sync.syncGroup(f.groupId).ok()
        f.b.dao.deleteSyncState(f.groupId)
        f.b.notices.clear()

        val callsBefore = f.api.syncCalls
        assertEquals(SplitPollOutcome.Ok, f.b.sync.checkForChanges())
        assertEquals(callsBefore + 1, f.api.syncCalls)
        val state = f.b.dao.syncState(f.groupId)!!
        assertTrue(state.shared && state.cursor > 0L && state.activityCursor > 0L)
        assertTrue(f.b.notifications.isEmpty())
        assertEquals(1, f.b.store.observeGroup(f.groupId).first()!!.expenses.size)
    }

    @Test
    fun `a 404 changes endpoint stops polling quietly and keeps old behaviour`() = runBlocking {
        val api = FakeSplitApi()
        val phone = Phone(api)
        phone.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        api.changesError = SplitApiError.NotFound
        val callsBefore = api.changesCalls
        assertEquals(SplitPollOutcome.Unsupported, phone.sync.checkForChanges())
        assertEquals(callsBefore + 1, api.changesCalls)
        assertEquals(SplitSyncState.Idle, phone.sync.state.value)
        assertEquals(0, api.syncCalls)
    }

    @Test
    fun `quiet check failures do not change sync state and 401 signs out`() = runBlocking {
        val f = joinedGroup()
        val b = f.b
        f.api.changesError = SplitApiError.Offline
        assertEquals(SplitPollOutcome.Failed(null), b.sync.checkForChanges())
        assertEquals(SplitSyncState.Idle, b.sync.state.value)
        assertEquals(SplitSyncState.Idle, f.b.sync.state.value)

        f.api.changesError = SplitApiError.RateLimited(7)
        assertEquals(SplitPollOutcome.Failed(7_000L), b.sync.checkForChanges())
        assertEquals(SplitSyncState.Idle, b.sync.state.value)

        f.api.changesError = SplitApiError.Unauthorized
        assertEquals(SplitPollOutcome.Unauthorized, b.sync.checkForChanges())
        assertEquals(SplitSyncState.SignedOut, b.sync.state.value)
        assertNull(b.sync.account.value)
        assertEquals(1, b.signedOutNotices)
    }

    @Test
    fun `own events never notify including another phone on the same account`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        a.nowMs = 2_000
        a.addExpense(f.groupId, "Taxi", 30_000, f.aMe, listOf(f.aMe, f.bMe))
        a.sync.syncGroup(f.groupId).ok()
        assertTrue(a.notifications.isEmpty())

        val c = Phone(f.api)
        c.sync.login(PHONE_A, PIN).ok()
        assertTrue(c.notifications.isEmpty())
        val cMe = c.dao.membersOnce(f.groupId).first { it.isMe }.id
        c.nowMs = 3_000
        c.addExpense(f.groupId, "Cab", 40_000, cMe, listOf(cMe, f.bMe))
        c.sync.syncGroup(f.groupId).ok()
        assertTrue(c.notifications.isEmpty())

        b.sync.syncGroup(f.groupId).ok()
        assertEquals(1, b.notifications.size)
        assertEquals(
            listOf("Aarav added Taxi in Goa trip", "Aarav added Cab in Goa trip"),
            b.notifications.single().lines,
        )

        a.sync.syncGroup(f.groupId).ok()
        assertTrue(a.notifications.isEmpty())
    }

    @Test
    fun `events older than a day never notify`() = runBlocking {
        val f = joinedGroup()
        f.a.nowMs = 2_000
        f.a.addExpense(f.groupId, "Taxi", 30_000, f.aMe, listOf(f.aMe, f.bMe))
        f.a.sync.syncGroup(f.groupId).ok()
        f.b.nowMs = 2_000 + SPLIT_NOTICE_MAX_AGE_MS + 1L
        f.b.sync.syncGroup(f.groupId).ok()
        assertTrue(f.b.notifications.isEmpty())
        assertEquals(1, f.b.store.observeGroup(f.groupId).first()!!.expenses.size)
    }

    @Test
    fun `failed activity pull follows with the next successful pull once`() = runBlocking {
        val f = joinedGroup()
        f.a.nowMs = 2_000
        f.a.addExpense(f.groupId, "Taxi", 30_000, f.aMe, listOf(f.aMe, f.bMe))
        f.a.sync.syncGroup(f.groupId).ok()

        f.api.activityError = SplitApiError.Offline
        f.b.sync.syncGroup(f.groupId).ok()
        assertTrue(f.b.notifications.isEmpty())
        val state = f.b.dao.syncState(f.groupId)!!
        assertTrue(state.activityCursor < state.cursor)
        f.api.activityError = null
        val syncBefore = f.api.syncCalls
        assertEquals(SplitPollOutcome.Ok, f.b.sync.checkForChanges())
        assertEquals(syncBefore + 1, f.api.syncCalls)
        assertEquals(1, f.b.notifications.size)
        assertEquals(listOf("Aarav added Taxi in Goa trip"), f.b.notifications.single().lines)

        val syncAfter = f.api.syncCalls
        assertEquals(SplitPollOutcome.Ok, f.b.sync.checkForChanges())
        assertEquals(syncAfter, f.api.syncCalls)
        assertEquals(1, f.b.notifications.size)
    }

    @Test
    fun `notified events stay notified across a process restart`() = runBlocking {
        val f = joinedGroup()
        f.a.nowMs = 2_000
        f.a.addExpense(f.groupId, "Taxi", 30_000, f.aMe, listOf(f.aMe, f.bMe))
        f.a.sync.syncGroup(f.groupId).ok()
        f.b.sync.syncGroup(f.groupId).ok()
        assertEquals(1, f.b.notifications.size)
        val savedCursor = f.b.dao.syncState(f.groupId)!!.activityCursor
        assertTrue(savedCursor > 1L)
        // Replaying the same events on a fresh process must not notify again.
        f.b.dao.upsertSyncState(f.b.dao.syncState(f.groupId)!!.copy(activityCursor = 1L))
        val restarted = Phone(
            api = f.api,
            dao = f.b.dao,
            accounts = f.b.accounts,
            notificationStore = f.b.notificationStore,
        )
        restarted.nowMs = f.b.nowMs
        restarted.sync.syncGroup(f.groupId).ok()
        assertTrue(restarted.notifications.isEmpty())
        assertEquals(1, restarted.notificationStore.notifiedActivityKeys().count { ":" in it })
    }

    @Test
    fun `no notifications while a Split page is visible`() = runBlocking {
        val f = joinedGroup()
        f.b.sync.onAppForeground()
        f.b.sync.setSplitPageVisible(true)
        f.a.nowMs = 2_000
        f.a.addExpense(f.groupId, "Taxi", 30_000, f.aMe, listOf(f.aMe, f.bMe))
        f.a.sync.syncGroup(f.groupId).ok()
        f.b.sync.syncGroup(f.groupId).ok()
        assertTrue(f.b.notifications.isEmpty())

        f.b.sync.setSplitPageVisible(false)
        assertEquals(SplitPollOutcome.Ok, f.b.sync.checkForChanges())
        assertTrue(f.b.notifications.isEmpty())

        f.a.nowMs = 3_000
        f.a.addExpense(f.groupId, "Cab", 40_000, f.aMe, listOf(f.aMe, f.bMe))
        f.a.sync.syncGroup(f.groupId).ok()
        f.b.sync.syncGroup(f.groupId).ok()
        assertEquals(1, f.b.notifications.size)
        assertEquals(listOf("Aarav added Cab in Goa trip"), f.b.notifications.single().lines)
    }

    @Test
    fun `leaving a group notifies the others`() = runBlocking {
        val f = joinedGroup()
        f.b.store.leaveGroup(f.groupId).ok()
        f.b.sync.syncGroup(f.groupId).ok()
        assertTrue(f.b.notifications.isEmpty())
        f.a.sync.syncGroup(f.groupId).ok()
        assertEquals(1, f.a.notifications.size)
        assertEquals(listOf("Bhavna left Goa trip"), f.a.notifications.single().lines)
    }

    @Test
    fun `signed out users make zero requests`() = runBlocking {
        val api = FakeSplitApi()
        val phone = Phone(api)
        phone.sync.onAppForeground()
        phone.sync.setSplitPageVisible(true)
        phone.sync.onSplitPageOpened()
        phone.sync.onAppBackground()
        assertEquals(SplitSyncError.NotSignedIn, phone.sync.syncAll().failure())
        assertEquals(SplitSyncError.NotSignedIn, phone.sync.refreshAll().failure())
        assertEquals(SplitSyncError.NotSignedIn, phone.sync.syncGroup("g1").failure())
        assertEquals(SplitSyncError.NotSignedIn, phone.sync.inviteByPhone("g1", PHONE_B).failure())
        assertEquals(SplitSyncError.NotSignedIn, phone.sync.acceptPhoneInvite("i1").failure())
        assertEquals(SplitSyncError.NotSignedIn, phone.sync.declinePhoneInvite("i1").failure())
        assertEquals(SplitSyncResult.Ok(Unit), phone.sync.runPeriodicSync())
        assertEquals(SplitPollOutcome.Ok, phone.sync.checkForChanges())
        assertEquals(0, api.requestCount)
        assertTrue(phone.sync.phoneInvites.value.isEmpty())
    }

    @Test
    fun `phone invite shares the group without making a link and reports errors`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.createGroup("Goa trip", "Aarav", listOf("Bhavna")).ok()
        a.nowMs = 2_000
        a.addExpense(group.id, "Taxi", 30_000, a.dao.membersOnce(group.id).first { it.isMe }.id, listOf(a.dao.membersOnce(group.id).first { it.isMe }.id, a.dao.membersOnce(group.id).first { !it.isMe }.id))
        a.sync.inviteByPhone(group.id, PHONE_B).ok()
        assertEquals(1, a.dao.sharedGroupCount())
        assertEquals(0, api.inviteCreateCalls)
        assertTrue(api.sentRecords.any { it is SplitServerRecord.Expense && it.title == "Taxi" })
        assertEquals(SplitSyncError.OwnNumber, a.sync.inviteByPhone(group.id, PHONE_A).failure())
        assertEquals(SplitSyncError.BadRequest, a.sync.inviteByPhone(group.id, "123").failure())

        val api2 = FakeSplitApi()
        api2.setPhoneInviteDailyLimit(1)
        val limited = Phone(api2)
        limited.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val g2 = limited.store.createGroup("Goa trip", "Aarav").ok()
        limited.sync.inviteByPhone(g2.id, PHONE_B).ok()
        val rate = limited.sync.inviteByPhone(g2.id, "+15550000003").failure()
        assertTrue(rate is SplitSyncError.RateLimited && rate.retryAfterSec == 3600L)

        api.offline = true
        assertEquals(SplitSyncError.Offline, a.sync.inviteByPhone(group.id, "+15550000004").failure())
    }

    @Test
    fun `waiting phone invites appear once, accept joins silently and decline removes them`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        val b = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.createGroup("Goa trip", "Aarav", listOf("Bhavna")).ok()
        val aMe = a.dao.membersOnce(group.id).first { it.isMe }.id
        val aOther = a.dao.membersOnce(group.id).first { !it.isMe }.id
        a.nowMs = 2_000
        a.addExpense(group.id, "Taxi", 30_000, aMe, listOf(aMe, aOther))
        a.sync.inviteByPhone(group.id, PHONE_B, aOther).ok()
        // The invite waits even before the number has an account.
        b.sync.createAccount(PHONE_B, PIN, "Bhavna").ok()
        assertEquals(SplitPollOutcome.Ok, b.sync.checkForChanges())
        assertEquals(1, b.sync.phoneInvites.value.size)
        val invite = b.sync.phoneInvites.value.single()
        assertEquals("Goa trip", invite.groupName)
        assertEquals("Aarav", invite.invitedBy)
        assertEquals(1, b.inviteNotices.size)
        assertEquals(listOf("Aarav invited you to Goa trip"), b.inviteNotices.single().invites.map(::splitPhoneInviteHeadline))

        assertEquals(SplitPollOutcome.Ok, b.sync.checkForChanges())
        assertEquals(1, b.inviteNotices.size)
        assertEquals(1, b.sync.phoneInvites.value.size)

        val restarted = Phone(
            api = api,
            dao = b.dao,
            accounts = b.accounts,
            notificationStore = b.notificationStore,
        )
        assertEquals(SplitPollOutcome.Ok, restarted.sync.checkForChanges())
        assertTrue(restarted.invitesEmpty())
        assertEquals(1, restarted.sync.phoneInvites.value.size)
        assertTrue(restarted.notices.isEmpty())

        assertEquals(group.id, restarted.sync.acceptPhoneInvite(invite.id).ok())
        assertTrue(restarted.sync.phoneInvites.value.isEmpty())
        assertTrue(restarted.notificationStore.notifiedInviteIds().isEmpty())
        assertTrue(restarted.notifications.isEmpty())
        assertEquals(1, restarted.store.observeGroup(group.id).first()!!.expenses.size)

        // A second invite can be declined and never joins a group.
        val c = Phone(api)
        c.sync.createAccount("+15550000003", PIN, "Chetan").ok()
        a.sync.inviteByPhone(group.id, "+15550000003").ok()
        assertEquals(SplitPollOutcome.Ok, c.sync.checkForChanges())
        val cInvite = c.sync.phoneInvites.value.single()
        c.sync.declinePhoneInvite(cInvite.id).ok()
        assertTrue(c.sync.phoneInvites.value.isEmpty())
        assertTrue(c.store.observeGroupSnapshots().first().isEmpty())
        c.sync.declinePhoneInvite(cInvite.id).ok()
    }

    @Test
    fun `an invite that is gone fails with bad invite and leaves the card list`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        val b = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.createGroup("Goa trip", "Aarav").ok()
        a.sync.inviteByPhone(group.id, PHONE_B).ok()
        b.sync.createAccount(PHONE_B, PIN, "Bhavna").ok()
        assertEquals(SplitPollOutcome.Ok, b.sync.checkForChanges())
        val invite = b.sync.phoneInvites.value.single()
        api.expirePhoneInvite(invite.id)
        assertEquals(SplitSyncError.BadInvite, b.sync.acceptPhoneInvite(invite.id).failure())
        assertTrue(b.sync.phoneInvites.value.isEmpty())
        assertTrue(b.notifications.isEmpty())
    }

    @Test
    fun `an invite that expires before the tap is dropped on the next quiet check`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        val b = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.createGroup("Goa trip", "Aarav").ok()
        a.sync.inviteByPhone(group.id, PHONE_B).ok()
        b.sync.createAccount(PHONE_B, PIN, "Bhavna").ok()
        assertEquals(SplitPollOutcome.Ok, b.sync.checkForChanges())
        val invite = b.sync.phoneInvites.value.single()
        api.expirePhoneInvite(invite.id)
        assertEquals(SplitPollOutcome.Ok, b.sync.checkForChanges())
        assertTrue(b.sync.phoneInvites.value.isEmpty())
        assertTrue(b.notificationStore.notifiedInviteIds().isEmpty())
        assertEquals(1, b.inviteNotices.size)
    }

    @Test
    fun `invite notifications stay quiet while a Split page is visible`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        val b = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.createGroup("Goa trip", "Aarav").ok()
        a.sync.inviteByPhone(group.id, PHONE_B).ok()
        b.sync.createAccount(PHONE_B, PIN, "Bhavna").ok()
        b.sync.onAppForeground()
        b.sync.setSplitPageVisible(true)
        assertEquals(SplitPollOutcome.Ok, b.sync.checkForChanges())
        assertEquals(1, b.sync.phoneInvites.value.size)
        assertTrue(b.inviteNotices.isEmpty())
        b.sync.setSplitPageVisible(false)
        assertEquals(SplitPollOutcome.Ok, b.sync.checkForChanges())
        assertTrue(b.inviteNotices.isEmpty())
    }

    @Test
    fun `signed out polling loop makes no requests`() = runBlocking {
        val api = FakeSplitApi()
        val phone = Phone(api, pollingEnabled = true)
        phone.sync.onAppForeground()
        phone.sync.onSplitPageOpened()
        phone.sync.setSplitPageVisible(true)
        delay(80)
        assertEquals(0, api.requestCount)
        phone.sync.onAppBackground()
    }

    @Test
    fun `sign out clears invites and stored invite ids`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        val b = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.createGroup("Goa trip", "Aarav").ok()
        a.sync.inviteByPhone(group.id, PHONE_B).ok()
        b.sync.createAccount(PHONE_B, PIN, "Bhavna").ok()
        assertEquals(SplitPollOutcome.Ok, b.sync.checkForChanges())
        assertTrue(b.sync.phoneInvites.value.isNotEmpty())
        assertTrue(b.notificationStore.notifiedInviteIds().isNotEmpty())
        b.sync.logout()
        assertTrue(b.sync.phoneInvites.value.isEmpty())
        assertTrue(b.notificationStore.notifiedInviteIds().isEmpty())
        assertEquals(1, b.signedOutNotices)
        val requests = api.requestCount
        b.sync.onAppForeground()
        b.sync.setSplitPageVisible(true)
        assertEquals(SplitPollOutcome.Ok, b.sync.checkForChanges())
        b.sync.syncAll()
        assertTrue(b.sync.phoneInvites.value.isEmpty())
        // logout itself called the server once; no later call is made.
        assertEquals(requests, api.requestCount)
    }

    @Test
    fun `a poll after sign-in can find a waiting invite with no groups`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        val b = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.directGroup("Bhavna", "Aarav").ok()
        a.sync.inviteByPhone(group.id, PHONE_B).ok()
        b.sync.createAccount(PHONE_B, PIN, "Bhavna").ok()
        assertEquals(0, b.dao.sharedGroupCount())
        assertEquals(SplitPollOutcome.Ok, b.sync.checkForChanges())
        assertEquals(1, b.sync.phoneInvites.value.size)
        assertEquals("Aarav wants to split costs with you", splitPhoneInviteHeadline(b.sync.phoneInvites.value.single()))
    }

    @Test
    fun `phone invites go to the member id and never put the number in synced records`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.createGroup("Goa trip", "Aarav", listOf("Bhavna")).ok()
        val bhavna = a.dao.membersOnce(group.id).first { !it.isMe }
        a.pendingPhones.put(group.id, bhavna.id, PHONE_B)
        val outcomes = a.sync.sendPendingInvites(group.id)
        assertEquals(1, outcomes.size)
        assertNull(outcomes.single().error)
        assertEquals(bhavna.id, api.lastPhoneInviteMemberId)
        assertTrue(a.pendingPhones.forGroup(group.id).isEmpty())
        assertEquals(2, a.dao.membersOnce(group.id).size)
        assertTrue(api.sentRecords.none { PHONE_B in it.toString() })
        assertTrue(api.sentRecords.none { record ->
            record is SplitServerRecord.Member && record.id == bhavna.id && record.userId != null
        })
    }

    @Test
    fun `signed out pending invite survives restart and sends after sign in`() = runBlocking {
        val api = FakeSplitApi()
        val pending = MemorySplitPendingPhoneStore()
        val a = Phone(api, pendingPhones = pending)
        val group = a.store.createGroup("Goa trip", "Aarav", listOf("Bhavna")).ok()
        val bhavna = a.dao.membersOnce(group.id).first { !it.isMe }
        assertEquals(
            SplitSyncError.NotSignedIn,
            a.sync.inviteMemberByPhone(group.id, bhavna.id, PHONE_B).failure(),
        )
        assertEquals(PHONE_B, pending.phoneFor(group.id, bhavna.id))

        val restarted = Phone(api, dao = a.dao, accounts = a.accounts, pendingPhones = pending)
        assertEquals(PHONE_B, restarted.pendingPhones.phoneFor(group.id, bhavna.id))
        restarted.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val outcomes = restarted.sync.sendPendingInvites(group.id)
        assertEquals(1, outcomes.size)
        assertNull(outcomes.single().error)
        assertNull(pending.phoneFor(group.id, bhavna.id))
        assertEquals(bhavna.id, api.lastPhoneInviteMemberId)
        assertEquals(listOf("Aarav", "Bhavna"), restarted.dao.membersOnce(group.id).map { it.name }.sorted())
    }

    @Test
    fun `sign out clears any phone numbers waiting for an invite`() = runBlocking {
        val api = FakeSplitApi()
        val pending = MemorySplitPendingPhoneStore()
        val a = Phone(api, pendingPhones = pending)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.createGroup("Goa trip", "Aarav", listOf("Bhavna")).ok()
        val bhavna = a.dao.membersOnce(group.id).first { !it.isMe }
        pending.put(group.id, bhavna.id, PHONE_B)
        a.sync.logout()
        assertTrue(pending.all().isEmpty())

        val b = Phone(api, pendingPhones = pending)
        b.sync.login(PHONE_A, PIN).ok()
        pending.put(group.id, bhavna.id, PHONE_B)
        api.changesError = SplitApiError.Unauthorized
        b.sync.checkForChanges()
        assertTrue(pending.all().isEmpty())
        api.changesError = null
    }

    @Test
    fun `offline invite failure keeps the person and pending number for retry`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.createGroup("Goa trip", "Aarav", listOf("Bhavna")).ok()
        val bhavna = a.dao.membersOnce(group.id).first { !it.isMe }
        a.pendingPhones.put(group.id, bhavna.id, PHONE_B)
        api.offline = true
        val failed = a.sync.sendPendingInvites(group.id)
        assertEquals(SplitSyncError.Offline, failed.single().error)
        assertEquals(PHONE_B, a.pendingPhones.phoneFor(group.id, bhavna.id))
        assertEquals(2, a.dao.membersOnce(group.id).size)

        api.offline = false
        val sent = a.sync.sendPendingInvites(group.id)
        assertNull(sent.single().error)
        assertTrue(a.pendingPhones.forGroup(group.id).isEmpty())
        assertEquals(bhavna.id, api.lastPhoneInviteMemberId)
        assertEquals(2, a.dao.membersOnce(group.id).size)
    }

    @Test
    fun `an invite for a removed member is rejected and drops the stored number`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        val group = a.store.createGroup("Goa trip", "Aarav", listOf("Bhavna")).ok()
        val bhavna = a.dao.membersOnce(group.id).first { !it.isMe }
        a.store.removeMember(bhavna.id).ok()
        a.pendingPhones.put(group.id, bhavna.id, PHONE_B)
        assertEquals(
            SplitSyncError.BadMember,
            a.sync.inviteMemberByPhone(group.id, bhavna.id, PHONE_B).failure(),
        )
        assertTrue(a.pendingPhones.forGroup(group.id).isEmpty())
        assertEquals(2, a.dao.membersOnce(group.id).size)
    }

    @Test
    fun `phone invite claim keeps the member id balances expenses and activity on both phones`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        val b = Phone(api)
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        b.sync.createAccount(PHONE_B, PIN, "Bhavna").ok()
        val group = a.store.createGroup("Goa trip", "Aarav", listOf("Bhavna")).ok()
        val aMe = a.dao.membersOnce(group.id).first { it.isMe }.id
        val bhavna = a.dao.membersOnce(group.id).first { !it.isMe }.id
        a.nowMs = 2_000
        a.addExpense(group.id, "Taxi", 30_000, aMe, listOf(aMe, bhavna))
        a.sync.inviteMemberByPhone(group.id, bhavna, PHONE_B).ok()
        assertEquals(bhavna, api.lastPhoneInviteMemberId)
        a.sync.syncAll().ok()
        // Inviting the same person again updates the waiting invite, not a second one.
        a.sync.inviteMemberByPhone(group.id, bhavna, PHONE_B).ok()
        assertEquals(2, a.dao.membersOnce(group.id).size)

        assertEquals(SplitPollOutcome.Ok, b.sync.checkForChanges())
        val invite = b.sync.phoneInvites.value.single()
        assertEquals(group.id, b.sync.acceptPhoneInvite(invite.id, SplitJoinChoice(canChoose = true)).ok())
        a.sync.syncAll().ok()

        val aSnap = a.store.observeGroup(group.id).first()!!
        val bSnap = b.store.observeGroup(group.id).first()!!
        val bMe = bSnap.members.single { it.isMe }
        assertEquals(bhavna, bMe.id)
        assertEquals(b.sync.account.value!!.userId, bMe.userId)
        assertEquals(1, bSnap.members.count { it.isMe })
        assertEquals(aSnap.members.map { it.id }.toSet(), bSnap.members.map { it.id }.toSet())
        assertEquals(2, aSnap.members.size)
        assertEquals(15_000L, aSnap.netBalances[aMe])
        assertEquals(-15_000L, aSnap.netBalances[bhavna])
        assertEquals(15_000L, bSnap.netBalances[aMe])
        assertEquals(-15_000L, bSnap.netBalances[bhavna])
        assertEquals(1, bSnap.expenses.size)
        assertTrue(b.dao.activities.any { it.kind == SplitKinds.EXPENSE })
        assertTrue(
            b.dao.activities.any {
                it.kind == SplitKinds.MEMBER && it.recordId == bhavna && it.action == SplitActivityActions.JOINED
            },
        )

        assertEquals(group.id, b.sync.acceptPhoneInvite(invite.id, SplitJoinChoice(canChoose = true)).ok())
        assertEquals(2, b.dao.membersOnce(group.id).size)
        assertEquals(1, b.dao.membersOnce(group.id).count { it.isMe })
    }

    @Test
    fun `a group already on the joining phone switches me to the claimed member`() = runBlocking {
        val api = FakeSplitApi()
        val a = Phone(api)
        val shared = Phone(api)
        val phoneC = "+15550000003"
        a.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        shared.sync.createAccount(phoneC, PIN, "Chetan").ok()
        val group = a.store.createGroup("Goa trip", "Aarav", listOf("Bhavna")).ok()
        val aMe = a.dao.membersOnce(group.id).first { it.isMe }.id
        val bhavna = a.dao.membersOnce(group.id).first { !it.isMe }.id
        a.nowMs = 2_000
        a.addExpense(group.id, "Taxi", 30_000, aMe, listOf(aMe, bhavna))
        val code = splitInviteCodeFromUri(a.sync.shareGroup(group.id).ok())!!
        assertEquals(group.id, shared.sync.joinInvite(code, SplitJoinChoice(canChoose = true)).ok())
        a.sync.syncAll().ok()
        val chetan = shared.dao.membersOnce(group.id).first { it.isMe }.id

        shared.sync.logout()
        shared.sync.createAccount(PHONE_B, PIN, "Bhavna").ok()
        a.sync.inviteMemberByPhone(group.id, bhavna, PHONE_B).ok()
        assertEquals(bhavna, api.lastPhoneInviteMemberId)
        assertEquals(SplitPollOutcome.Ok, shared.sync.checkForChanges())
        val invite = shared.sync.phoneInvites.value.single()
        assertEquals(
            group.id,
            shared.sync.acceptPhoneInvite(invite.id, SplitJoinChoice(canChoose = true)).ok(),
        )
        a.sync.syncAll().ok()

        val members = shared.dao.membersOnce(group.id)
        assertEquals(1, members.count { it.isMe })
        val me = members.single { it.isMe }
        assertEquals(bhavna, me.id)
        assertEquals(shared.sync.account.value!!.userId, me.userId)
        assertFalse(members.first { it.id == chetan }.isMe)
        val snap = shared.store.observeGroup(group.id).first()!!
        assertEquals(-15_000L, snap.netBalances[bhavna])
        assertEquals(1, snap.expenses.size)
        assertTrue(shared.dao.activities.any { it.kind == SplitKinds.EXPENSE })
        assertTrue(
            shared.dao.activities.any {
                it.kind == SplitKinds.MEMBER && it.recordId == bhavna && it.action == SplitActivityActions.ADDED
            },
        )
        assertTrue(
            shared.dao.activities.any {
                it.kind == SplitKinds.MEMBER && it.recordId == bhavna && it.action == SplitActivityActions.JOINED
            },
        )
        val linked = a.dao.membersOnce(group.id).single { it.userId == shared.sync.account.value!!.userId }
        assertEquals(bhavna, linked.id)
        assertEquals(3, a.dao.membersOnce(group.id).size)
    }

    @Test
    fun `link join with canChoose asks and claims the chosen member or joins as new`() = runBlocking {
        val api = FakeSplitApi()
        val owner = Phone(api)
        val joining = Phone(api)
        owner.sync.createAccount(PHONE_A, PIN, "Owner").ok()
        joining.sync.createAccount(PHONE_B, PIN, "Rahul").ok()
        val group = owner.store.createGroup("Goa trip", "Owner", listOf("Rahul", "Rahul Kumar")).ok()
        val rahulKumar = owner.dao.membersOnce(group.id).first { it.name == "Rahul Kumar" }
        val code = splitInviteCodeFromUri(owner.sync.shareGroup(group.id).ok())!!
        val choose = joining.sync.joinInvite(code).failure() as SplitSyncError.ChooseMember
        assertEquals(listOf("Rahul", "Rahul Kumar"), choose.candidates.map { it.name })
        assertTrue(joining.dao.sharedGroupIds().isEmpty())
        assertTrue(joining.store.observeGroupSnapshots().first().isEmpty())
        assertEquals(3, owner.dao.membersOnce(group.id).size)
        assertEquals(
            group.id,
            joining.sync.joinInvite(
                code,
                SplitJoinChoice(canChoose = true, memberId = rahulKumar.id),
            ).ok(),
        )
        assertEquals(rahulKumar.id, joining.dao.membersOnce(group.id).single { it.isMe }.id)
        owner.sync.syncAll().ok()
        assertTrue(
            owner.dao.membersOnce(group.id).any {
                it.id == rahulKumar.id && it.userId == joining.sync.account.value!!.userId
            },
        )
        assertEquals(3, owner.dao.membersOnce(group.id).size)

        val group2 = owner.store.createGroup("Trip two", "Owner", listOf("Rahul")).ok()
        val ownerMe = owner.dao.membersOnce(group2.id).first { it.isMe }.id
        val rahul2 = owner.dao.membersOnce(group2.id).first { !it.isMe }.id
        owner.nowMs = 3_000
        owner.addExpense(group2.id, "Cab", 10_000, ownerMe, listOf(ownerMe, rahul2))
        val code2 = splitInviteCodeFromUri(owner.sync.shareGroup(group2.id).ok())!!
        val other = Phone(api)
        other.sync.createAccount("+15550000004", PIN, "Rahul").ok()
        val choose2 = other.sync.joinInvite(code2).failure() as SplitSyncError.ChooseMember
        assertEquals(listOf(rahul2), choose2.candidates.map { it.id })
        assertEquals(
            group2.id,
            other.sync.joinInvite(code2, SplitJoinChoice(canChoose = true, asNew = true)).ok(),
        )
        assertTrue(other.dao.membersOnce(group2.id).single { it.isMe }.id != rahul2)
        assertEquals(-5_000L, owner.store.observeGroup(group2.id).first()!!.netBalances[rahul2])
    }

    @Test
    fun `phone invite accept can choose members and offline keeps the invite`() = runBlocking {
        val api = FakeSplitApi()
        val owner = Phone(api)
        val target = Phone(api)
        owner.sync.createAccount(PHONE_A, PIN, "Owner").ok()
        target.sync.createAccount(PHONE_B, PIN, "Rahul").ok()
        val group = owner.store.createGroup("Goa trip", "Owner", listOf("Rahul", "Rahul Kumar")).ok()
        val rahul = owner.dao.membersOnce(group.id).first { it.name == "Rahul" }
        owner.sync.inviteByPhone(group.id, PHONE_B).ok()
        assertEquals(SplitPollOutcome.Ok, target.sync.checkForChanges())
        val invite = target.sync.phoneInvites.value.single()
        val choose = target.sync.acceptPhoneInvite(invite.id).failure() as SplitSyncError.ChooseMember
        assertEquals(listOf("Rahul", "Rahul Kumar"), choose.candidates.map { it.name })
        assertTrue(target.sync.phoneInvites.value.any { it.id == invite.id })
        assertTrue(target.dao.sharedGroupIds().isEmpty())

        api.offline = true
        assertEquals(
            SplitSyncError.Offline,
            target.sync.acceptPhoneInvite(
                invite.id,
                SplitJoinChoice(canChoose = true, memberId = rahul.id),
            ).failure(),
        )
        api.offline = false
        assertTrue(target.sync.phoneInvites.value.any { it.id == invite.id })
        assertEquals(
            group.id,
            target.sync.acceptPhoneInvite(
                invite.id,
                SplitJoinChoice(canChoose = true, memberId = rahul.id),
            ).ok(),
        )
        assertEquals(rahul.id, target.dao.membersOnce(group.id).single { it.isMe }.id)
        assertTrue(target.sync.phoneInvites.value.none { it.id == invite.id })
        assertEquals(3, target.dao.membersOnce(group.id).size)
    }

    @Test
    fun `local payment link survives a remote edit and ends when the friend deletes it`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        b.nowMs = 2_000
        val payment = b.store.recordPayment(
            SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_000),
        ).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        assertNull(a.dao.paymentIncludingDeleted(payment.id)!!.transactionId)

        a.nowMs = 3_000
        a.store.linkPaymentTransactionId(payment.id, 77L).ok()
        val linked = a.dao.paymentIncludingDeleted(payment.id)!!
        assertEquals(77L, linked.transactionId)
        assertFalse(linked.pending)
        assertEquals(payment.updatedAtMs, linked.updatedAtMs)

        b.nowMs = 5_000
        val bRow = b.dao.paymentIncludingDeleted(payment.id)!!
        b.dao.upsertPayment(bRow.copy(amountPaise = 12_000L, updatedAtMs = 5_000L, pending = true))
        b.sync.syncGroup(f.groupId).ok()
        a.nowMs = 6_000
        a.sync.syncGroup(f.groupId).ok()
        val afterEdit = a.dao.paymentIncludingDeleted(payment.id)!!
        assertEquals(12_000L, afterEdit.amountPaise)
        assertEquals(5_000L, afterEdit.updatedAtMs)
        assertEquals(77L, afterEdit.transactionId)
        assertFalse(afterEdit.pending)

        b.nowMs = 7_000
        b.store.deletePayment(payment.id).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.nowMs = 8_000
        a.sync.syncGroup(f.groupId).ok()
        val snapshots = a.store.observeGroupSnapshots().first()
        assertTrue(snapshots.none { snapshot -> snapshot.payments.any { it.id == payment.id } })
        assertTrue(splitTransactionLinks(snapshots).excludedTransactionIds.isEmpty())
    }

    @Test
    fun `remote delete moves local payment link to an existing twin`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        b.nowMs = 2_000
        val keep = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_000)).ok()
        b.nowMs = 2_500
        val twin = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_500)).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        a.nowMs = 3_000
        a.store.linkPaymentTransactionId(keep.id, 77L).ok()
        val twinBefore = a.dao.paymentIncludingDeleted(twin.id)!!

        b.nowMs = 3_500
        b.store.deletePayment(keep.id).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.nowMs = 4_000
        a.sync.syncGroup(f.groupId).ok()

        val deleted = a.dao.paymentIncludingDeleted(keep.id)!!
        val moved = a.dao.paymentIncludingDeleted(twin.id)!!
        assertTrue(deleted.deleted)
        assertNull(deleted.transactionId)
        assertFalse(moved.deleted)
        assertEquals(77L, moved.transactionId)
        assertEquals(twinBefore.updatedAtMs, moved.updatedAtMs)
        assertFalse(moved.pending)
        val snapshots = a.store.observeGroupSnapshots().first()
        assertEquals(setOf(twin.id), snapshots.single().payments.map { it.id }.toSet())
        assertEquals(setOf(77L), splitTransactionLinks(snapshots).excludedTransactionIds)
    }

    @Test
    fun `remote delete moves link to twin arriving later in the same batch`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        b.nowMs = 2_000
        val keep = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_000)).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        a.nowMs = 3_000
        a.store.linkPaymentTransactionId(keep.id, 77L).ok()

        b.nowMs = 3_500
        b.store.deletePayment(keep.id).ok()
        b.nowMs = 4_000
        val twin = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 4_000)).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.nowMs = 5_000
        a.sync.syncGroup(f.groupId).ok()

        val moved = a.dao.paymentIncludingDeleted(twin.id)!!
        assertEquals(77L, moved.transactionId)
        assertNull(a.dao.paymentIncludingDeleted(keep.id)!!.transactionId)
        assertEquals(
            setOf(77L),
            splitTransactionLinks(a.store.observeGroupSnapshots().first()).excludedTransactionIds,
        )
    }

    @Test
    fun `remote delete moves link to twin arriving on a later page`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        b.nowMs = 2_000
        val keep = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_000)).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        a.nowMs = 3_000
        a.store.linkPaymentTransactionId(keep.id, 77L).ok()

        b.nowMs = 3_500
        b.store.deletePayment(keep.id).ok()
        b.nowMs = 4_000
        val twin = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 4_000)).ok()
        b.sync.syncGroup(f.groupId).ok()
        f.api.pageLimit = 1
        a.nowMs = 5_000
        a.sync.syncGroup(f.groupId).ok()

        val moved = a.dao.paymentIncludingDeleted(twin.id)!!
        assertEquals(77L, moved.transactionId)
        assertNull(a.dao.paymentIncludingDeleted(keep.id)!!.transactionId)
        assertEquals(
            setOf(77L),
            splitTransactionLinks(a.store.observeGroupSnapshots().first()).excludedTransactionIds,
        )
    }

    @Test
    fun `remote delete with no twin ends the link and leaves the deleted row as before`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        b.nowMs = 2_000
        val keep = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_000)).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        a.nowMs = 3_000
        a.store.linkPaymentTransactionId(keep.id, 77L).ok()

        b.nowMs = 3_500
        b.store.deletePayment(keep.id).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.nowMs = 4_000
        a.sync.syncGroup(f.groupId).ok()

        val deleted = a.dao.paymentIncludingDeleted(keep.id)!!
        assertTrue(deleted.deleted)
        assertEquals(77L, deleted.transactionId)
        assertTrue(splitTransactionLinks(a.store.observeGroupSnapshots().first()).excludedTransactionIds.isEmpty())
    }

    @Test
    fun `remote delete does not overwrite a twin that already has its own link`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        b.nowMs = 2_000
        val keep = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_000)).ok()
        b.nowMs = 2_500
        val twin = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_500)).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        a.nowMs = 3_000
        a.store.linkPaymentTransactionId(keep.id, 77L).ok()
        a.store.linkPaymentTransactionId(twin.id, 88L).ok()
        val twinBefore = a.dao.paymentIncludingDeleted(twin.id)!!

        b.nowMs = 3_500
        b.store.deletePayment(keep.id).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.nowMs = 4_000
        a.sync.syncGroup(f.groupId).ok()

        val moved = a.dao.paymentIncludingDeleted(twin.id)!!
        assertFalse(moved.deleted)
        assertEquals(88L, moved.transactionId)
        assertEquals(twinBefore.updatedAtMs, moved.updatedAtMs)
        assertFalse(moved.pending)
        assertEquals(
            setOf(88L),
            splitTransactionLinks(a.store.observeGroupSnapshots().first()).excludedTransactionIds,
        )
    }

    @Test
    fun `interrupted sync rescues payment link when twin arrives in a later run`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        b.nowMs = 2_000
        val keep = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_000)).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        a.nowMs = 3_000
        a.store.linkPaymentTransactionId(keep.id, 77L).ok()

        b.nowMs = 3_500
        b.store.deletePayment(keep.id).ok()
        b.nowMs = 3_600
        b.store.recordPayment(SplitPaymentDraft(f.groupId, f.aMe, f.bMe, 20_000, 3_600)).ok()
        b.sync.syncGroup(f.groupId).ok()

        f.api.pageLimit = 1
        var hookCalls = 0
        f.api.beforeSyncResponse = {
            hookCalls++
            if (hookCalls == 1) f.api.offline = true
        }
        a.nowMs = 4_000
        assertEquals(SplitSyncError.Offline, a.sync.syncGroup(f.groupId).failure())
        val deletedAfterFailure = a.dao.paymentIncludingDeleted(keep.id)!!
        assertTrue(deletedAfterFailure.deleted)
        assertEquals(77L, deletedAfterFailure.transactionId)

        f.api.offline = false
        f.api.beforeSyncResponse = null
        b.nowMs = 5_000
        val twin = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 5_000)).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.nowMs = 6_000
        a.sync.syncGroup(f.groupId).ok()

        val moved = a.dao.paymentIncludingDeleted(twin.id)!!
        assertEquals(77L, moved.transactionId)
        assertNull(a.dao.paymentIncludingDeleted(keep.id)!!.transactionId)
        assertEquals(
            setOf(77L),
            splitTransactionLinks(a.store.observeGroupSnapshots().first()).excludedTransactionIds,
        )
    }

    @Test
    fun `local payment removal clears its link and does not move it to a similar payment`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        b.nowMs = 2_000
        val removed = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_000)).ok()
        b.nowMs = 2_500
        val similar = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_500)).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        a.nowMs = 3_000
        a.store.linkPaymentTransactionId(removed.id, 77L).ok()

        a.store.deletePayment(removed.id).ok()
        assertNull(a.dao.paymentIncludingDeleted(removed.id)!!.transactionId)
        a.sync.syncGroup(f.groupId).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        assertNull(a.dao.paymentIncludingDeleted(removed.id)!!.transactionId)
        assertNull(a.dao.paymentIncludingDeleted(similar.id)!!.transactionId)
        assertTrue(
            splitTransactionLinks(a.store.observeGroupSnapshots().first()).excludedTransactionIds.isEmpty(),
        )
    }

    @Test
    fun `remote delete does not move link already used by another live payment`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        b.nowMs = 2_000
        val keep = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_000)).ok()
        b.nowMs = 2_500
        val twin = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_500)).ok()
        b.nowMs = 2_600
        val other = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.aMe, f.bMe, 20_000, 2_600)).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        a.nowMs = 3_000
        a.store.linkPaymentTransactionId(keep.id, 77L).ok()
        a.store.linkPaymentTransactionId(other.id, 77L).ok()

        b.nowMs = 3_500
        b.store.deletePayment(keep.id).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.nowMs = 4_000
        a.sync.syncGroup(f.groupId).ok()

        assertNull(a.dao.paymentIncludingDeleted(twin.id)!!.transactionId)
        assertEquals(77L, a.dao.paymentIncludingDeleted(other.id)!!.transactionId)
    }

    @Test
    fun `remote delete does not move link already used by a live expense`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        b.nowMs = 2_000
        val keep = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_000)).ok()
        b.nowMs = 2_500
        val twin = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_500)).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        a.nowMs = 3_000
        a.store.linkPaymentTransactionId(keep.id, 77L).ok()
        a.addExpense(f.groupId, "Dinner", 50_000, f.aMe, listOf(f.aMe, f.bMe), transactionId = 77L)

        b.nowMs = 3_500
        b.store.deletePayment(keep.id).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.nowMs = 4_000
        a.sync.syncGroup(f.groupId).ok()

        assertNull(a.dao.paymentIncludingDeleted(twin.id)!!.transactionId)
    }

    @Test
    fun `repeat syncs after link rescue are no-ops`() = runBlocking {
        val f = joinedGroup()
        val a = f.a
        val b = f.b
        b.nowMs = 2_000
        val keep = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_000)).ok()
        b.nowMs = 2_500
        val twin = b.store.recordPayment(SplitPaymentDraft(f.groupId, f.bMe, f.aMe, 10_000, 2_500)).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.sync.syncGroup(f.groupId).ok()
        a.nowMs = 3_000
        a.store.linkPaymentTransactionId(keep.id, 77L).ok()
        b.nowMs = 3_500
        b.store.deletePayment(keep.id).ok()
        b.sync.syncGroup(f.groupId).ok()
        a.nowMs = 4_000
        a.sync.syncGroup(f.groupId).ok()
        val before = a.dao.paymentIncludingDeleted(twin.id)!!
        val activityBefore = a.dao.activities.size
        assertEquals(77L, before.transactionId)
        assertNull(a.dao.paymentIncludingDeleted(keep.id)!!.transactionId)

        a.nowMs = 5_000
        a.sync.syncGroup(f.groupId).ok()
        a.nowMs = 6_000
        a.sync.syncGroup(f.groupId).ok()
        val after = a.dao.paymentIncludingDeleted(twin.id)!!
        assertEquals(77L, after.transactionId)
        assertEquals(before.updatedAtMs, after.updatedAtMs)
        assertFalse(after.pending)
        assertNull(a.dao.paymentIncludingDeleted(keep.id)!!.transactionId)
        assertEquals(activityBefore, a.dao.activities.size)
    }

    private fun Phone.invitesEmpty(): Boolean = notices.filterIsInstance<SplitSyncNotice.Invites>().isEmpty()

    @Test
    fun `push hooks follow sign in and sign out and logout still clears offline`() = runBlocking {
        val api = FakeSplitApi()
        val events = ArrayList<String>()
        val hooks = object : SplitPushHooks {
            override fun onSignedIn(account: SplitAccount) {
                events += "signedIn:${account.token}"
            }

            override suspend fun onSigningOut(account: SplitAccount) {
                events += "signingOut:${account.token}"
                api.deletePushToken(account.token)
                events += "deleted"
            }

            override fun onSessionCleared() {
                events += "cleared"
            }
        }
        val phone = Phone(api, pushHooks = hooks)
        val created = phone.sync.createAccount(PHONE_A, PIN, "Aarav").ok()
        assertEquals(listOf("signedIn:${created.token}"), events)
        api.offline = true
        phone.sync.logout()
        assertEquals(SplitSyncState.SignedOut, phone.sync.state.value)
        assertNull(phone.sync.account.value)
        assertNull(phone.accounts.saved)
        assertEquals(listOf("signedIn:${created.token}", "signingOut:${created.token}", "deleted"), events)
    }

    private fun <T> SplitResult<T>.ok(): T = when (this) {
        is SplitResult.Ok -> value
        is SplitResult.Failed -> error("Expected Ok but was Failed($error)")
    }

    private fun <T> SplitSyncResult<T>.ok(): T = when (this) {
        is SplitSyncResult.Ok -> value
        is SplitSyncResult.Failed -> error("Expected Ok but was Failed($error)")
    }

    private fun SplitSyncResult<*>.failure(): SplitSyncError = when (this) {
        is SplitSyncResult.Ok -> error("Expected Failed but was Ok($value)")
        is SplitSyncResult.Failed -> error
    }

    private fun <T> SplitApiResult<T>.ok(): T = when (this) {
        is SplitApiResult.Ok -> value
        is SplitApiResult.Failure -> error("Expected Ok but was Failure($error)")
    }

    private companion object {
        const val PHONE_A = "+15550000001"
        const val PHONE_B = "+15550000002"
        const val PIN = "123456"
    }
}
