package app.track.app

import app.track.core.parser.LinkKinds
import app.track.core.parser.LinkProposal
import app.track.core.parser.RulesConfig
import app.track.core.parser.RulesEngine
import java.lang.reflect.Proxy
import java.sql.DriverManager
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SettlementLinkingTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        LocalDate.of(year, month, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private class FakeState {
        val transactions = ArrayList<TransactionEntity>()
        var nextId = 1L
    }

    private fun seed(
        state: FakeState,
        amountPaise: Long,
        dateMs: Long,
        transactionCategory: String,
        transactionType: String,
        linkedTxnId: Long? = null,
        linkKind: String? = null,
        linkLockedByUser: Boolean = false,
        body: String = "Synthetic test SMS",
    ): TransactionEntity {
        val id = state.nextId++
        val row = TransactionEntity(
            id = id,
            smsFingerprint = "synthetic-$id",
            sender = "AD-TEST",
            body = body,
            amountPaise = amountPaise,
            dateMs = dateMs,
            smsTimeMs = dateMs,
            smsType = "transaction",
            pos = "Synthetic Wallet Row $id",
            transactionType = transactionType,
            transactionCategory = transactionCategory,
            patternUid = "synthetic-pattern",
            entry = "Test Bank",
            linkedTxnId = linkedTxnId,
            linkKind = linkKind,
            linkLockedByUser = linkLockedByUser,
        )
        state.transactions += row
        return row
    }

    private fun fakeDao(state: FakeState): TrackDao {
        fun setLink(sourceId: Long, targetId: Long, kind: String) {
            for (i in state.transactions.indices) {
                val tx = state.transactions[i]
                if (tx.id == sourceId && !tx.linkLockedByUser) {
                    state.transactions[i] = tx.copy(linkedTxnId = targetId, linkKind = kind)
                }
            }
        }
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            val a = args ?: emptyArray()
            when (method.name) {
                "repairEmergencyFundLabels" -> Unit
                "allTransactionsOnce" -> state.transactions.sortedWith(
                    compareBy({ it.dateMs }, { it.smsTimeMs }),
                )
                "selfTransferNames" -> emptyList<String>()
                "applyLinks" -> {
                    val proposals = (a[0] as List<*>).map { it as LinkProposal }
                    for (p in proposals) {
                        setLink(p.sourceId, p.targetId, p.kind)
                        if (p.kind == LinkKinds.SELF_TRANSFER) {
                            setLink(p.targetId, p.sourceId, p.kind)
                        }
                    }
                    Unit
                }
                "setLink" -> {
                    setLink(a[0] as Long, a[1] as Long, a[2] as String)
                    Unit
                }
                else -> throw UnsupportedOperationException("Unexpected DAO call: ${method.name}")
            }
        }
        return Proxy.newProxyInstance(
            TrackDao::class.java.classLoader,
            arrayOf(TrackDao::class.java),
            handler,
        ) as TrackDao
    }

    private fun emptyEngine() = RulesEngine(RulesConfig("zzz_never_match", 0, "0", emptyList()))

    @Test
    fun reconcileLinksAppliesAutoSettlementGroupsOnlyAndIsIdempotent() = runBlocking {
        val state = FakeState()
        val autoReceipt1 = seed(state, 60_000, ms(2026, 12, 4, 10, 0), "phonepe_receipt", "internal_transfer")
        val autoReceipt2 = seed(state, 39_000, ms(2026, 12, 4, 18, 0), "phonepe_receipt", "internal_transfer")
        val autoSettlement = seed(state, 100_000, ms(2026, 12, 5, 7, 0), "phonepe_settlement", "credit")
        val suggestReceipt = seed(state, 103_000, ms(2026, 12, 7, 10, 0), "phonepe_receipt", "internal_transfer")
        val suggestSettlement = seed(state, 100_000, ms(2026, 12, 8, 7, 0), "phonepe_settlement", "credit")
        val lockedReceipt = seed(
            state,
            100_000,
            ms(2026, 12, 9, 10, 0),
            "phonepe_receipt",
            "internal_transfer",
            linkLockedByUser = true,
        )
        val lockedSettlement = seed(state, 100_000, ms(2026, 12, 10, 7, 0), "phonepe_settlement", "credit")

        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        ingestor.reconcileLinks()

        val byId = state.transactions.associateBy { it.id }
        assertEquals(autoSettlement.id, byId[autoReceipt1.id]!!.linkedTxnId)
        assertEquals(LinkKinds.SETTLEMENT, byId[autoReceipt1.id]!!.linkKind)
        assertFalse(byId[autoReceipt1.id]!!.linkLockedByUser)
        assertEquals(autoSettlement.id, byId[autoReceipt2.id]!!.linkedTxnId)
        assertEquals(LinkKinds.SETTLEMENT, byId[autoReceipt2.id]!!.linkKind)
        assertNull(byId[autoSettlement.id]!!.linkedTxnId)
        assertNull(byId[autoSettlement.id]!!.linkKind)

        assertNull(byId[suggestReceipt.id]!!.linkedTxnId)
        assertNull(byId[suggestSettlement.id]!!.linkedTxnId)
        assertNull(byId[lockedReceipt.id]!!.linkedTxnId)
        assertNull(byId[lockedSettlement.id]!!.linkedTxnId)

        val afterFirstRun = state.transactions.toList()
        ingestor.reconcileLinks()
        assertEquals(afterFirstRun, state.transactions.toList())
    }

    @Test
    fun reconcileGooglePayNoticeWithMismatchedCountStaysUnlinked() = runBlocking {
        val state = FakeState()
        val receipt1 = seed(state, 50_000, ms(2021, 12, 4, 10, 0), "googlepay_receipt", "internal_transfer")
        val receipt2 = seed(state, 50_000, ms(2021, 12, 4, 18, 0), "googlepay_receipt", "internal_transfer")
        val settlement = seed(
            state,
            100_000,
            ms(2021, 12, 5, 7, 0),
            "googlepay_settlement",
            "credit",
            body = "Synthetic notice: Rs. 1,000 for 3 transactions received on Google Pay on Dec 5, 2021 have been settled to your A/C XX0000",
        )

        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        ingestor.reconcileLinks()

        val byId = state.transactions.associateBy { it.id }
        assertNull(byId[receipt1.id]!!.linkedTxnId)
        assertNull(byId[receipt2.id]!!.linkedTxnId)
        assertEquals("googlepay_settlement", byId[settlement.id]!!.transactionCategory)
    }

    @Test
    fun clearSettlementLinksKeepsUserLockedLinksAndOtherKinds() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { st ->
                st.execute(
                    "CREATE TABLE transactions (" +
                        "id INTEGER PRIMARY KEY, linkedTxnId INTEGER, linkKind TEXT, " +
                        "linkLockedByUser INTEGER NOT NULL DEFAULT 0)",
                )
                st.execute("INSERT INTO transactions VALUES (1, 10, 'settlement', 0)")
                st.execute("INSERT INTO transactions VALUES (2, 10, 'settlement', 1)")
                st.execute("INSERT INTO transactions VALUES (3, 20, 'self_transfer', 0)")
                st.execute("INSERT INTO transactions VALUES (4, NULL, NULL, 0)")
                st.executeUpdate(CLEAR_SETTLEMENT_LINKS_SQL)
                val rows = HashMap<Long, Pair<String?, String?>>()
                st.executeQuery("SELECT id, linkedTxnId, linkKind FROM transactions").use { rs ->
                    while (rs.next()) {
                        rows[rs.getLong(1)] = rs.getString(2) to rs.getString(3)
                    }
                }
                assertEquals(null to null, rows[1L])
                assertEquals("10" to "settlement", rows[2L])
                assertEquals("20" to "self_transfer", rows[3L])
                assertEquals(null to null, rows[4L])
            }
        }
    }
}
