package app.track.app

import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds
import app.track.core.parser.PassThroughGroup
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
import kotlin.test.assertTrue

class PassThroughLinkingTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val nowMs = LocalDate.of(2026, 12, 20).atTime(18, 0).atZone(zone).toInstant().toEpochMilli()

    private fun at(hour: Int, minute: Int = 0): Long =
        LocalDate.of(2026, 12, 20).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private class FakeState {
        val transactions = ArrayList<TransactionEntity>()
        val suggestions = LinkedHashMap<String, MatchSuggestionEntity>()
        var nextId = 1L
    }

    private fun seed(
        state: FakeState,
        amountPaise: Long,
        dateMs: Long,
        pos: String,
        transactionType: String,
        category: String?,
        transactionCategory: String? = null,
        entry: String = "Synthetic Bank",
        pan: String? = "XX1234",
        scope: String? = null,
        linkedTxnId: Long? = null,
        linkKind: String? = null,
        linkLockedByUser: Boolean = false,
        smsType: String = "transaction",
    ): TransactionEntity {
        val id = state.nextId++
        val row = TransactionEntity(
            id = id,
            smsFingerprint = "synthetic-fp-$id",
            sender = "AD-SYNTH",
            body = "Synthetic pass-through body $id",
            amountPaise = amountPaise,
            dateMs = dateMs,
            smsTimeMs = dateMs,
            smsType = smsType,
            pos = pos,
            pan = pan,
            transactionType = transactionType,
            transactionCategory = transactionCategory,
            patternUid = "rule-synthetic",
            entry = entry,
            linkedTxnId = linkedTxnId,
            linkKind = linkKind,
            linkLockedByUser = linkLockedByUser,
            category = category,
            scope = scope,
        )
        state.transactions += row
        return row
    }

    private fun fakeDao(state: FakeState): TrackDao {
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            val a = args ?: emptyArray()
            when (method.name) {
                "allTransactionsOnce" -> state.transactions.sortedWith(compareBy({ it.dateMs }, { it.id }))
                "matchSuggestionsOnce" -> state.suggestions.values.toList()
                "upsertMatchSuggestion" -> {
                    val row = a[0] as MatchSuggestionEntity
                    state.suggestions[row.key] = row
                    Unit
                }
                "linkPassThroughChildren" -> {
                    val ids = (a[0] as List<*>).filterIsInstance<Long>().toSet()
                    val parentId = a[1] as Long
                    for (i in state.transactions.indices) {
                        val tx = state.transactions[i]
                        if (tx.id in ids && !tx.linkLockedByUser && tx.linkedTxnId == null && tx.linkKind == null) {
                            state.transactions[i] = tx.copy(
                                linkedTxnId = parentId,
                                linkKind = LinkKinds.PASS_THROUGH,
                                linkLockedByUser = true,
                            )
                        }
                    }
                    Unit
                }
                "unlinkAndLock" -> {
                    val ids = (a[0] as List<*>).filterIsInstance<Long>().toSet()
                    for (i in state.transactions.indices) {
                        val tx = state.transactions[i]
                        if (tx.id in ids) {
                            state.transactions[i] = tx.copy(
                                linkedTxnId = null,
                                linkKind = null,
                                linkLockedByUser = true,
                            )
                        }
                    }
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

    private fun transaction(
        id: Long,
        amountPaise: Long = 5_000_000L,
        dateMs: Long = at(10, 0),
        pos: String = "SAMPLE FRIEND",
        type: String = "upi_credit",
        category: String? = Categories.CREDITS,
        transactionCategory: String? = null,
        entry: String = "Synthetic Bank",
        pan: String? = "XX1234",
        transactionType: String? = type,
        smsType: String = "transaction",
        linkKind: String? = null,
        linkedTxnId: Long? = null,
        linkLockedByUser: Boolean = false,
        scope: String? = null,
        isIncome: Boolean = false,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-fp-$id",
        sender = "AD-SYNTH",
        body = "Synthetic body $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = dateMs,
        smsType = smsType,
        pos = pos,
        pan = pan,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "rule-synthetic",
        entry = entry,
        linkKind = linkKind,
        linkedTxnId = linkedTxnId,
        linkLockedByUser = linkLockedByUser,
        category = category,
        scope = scope,
        isIncome = isIncome,
    )

    @Test
    fun acceptLinksInflowsAsLockedChildrenAndRecordsAccepted() = runBlocking {
        val state = FakeState()
        val inflow1 = seed(state, 4_000_000, at(10, 0), "SAMPLE FRIEND A", "upi_credit", Categories.CREDITS)
        val inflow2 = seed(state, 1_000_000, at(11, 0), "SAMPLE FRIEND B", "upi_credit", Categories.CREDITS)
        val outflow = seed(state, 5_000_000, at(15, 0), "SAMPLE PAYEE", "upi", Categories.TRANSFERS)
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))

        ingestor.acceptPassThrough(outflow.id, listOf(inflow2.id, inflow1.id), nowMs)

        val byId = state.transactions.associateBy { it.id }
        for (id in listOf(inflow1.id, inflow2.id)) {
            val child = byId.getValue(id)
            assertEquals(outflow.id, child.linkedTxnId)
            assertEquals(LinkKinds.PASS_THROUGH, child.linkKind)
            assertTrue(child.linkLockedByUser)
        }
        assertNull(byId.getValue(outflow.id).linkedTxnId)
        assertNull(byId.getValue(outflow.id).linkKind)
        val decision = state.suggestions.values.single()
        assertEquals("pass_through:${outflow.id}:${inflow1.id},${inflow2.id}", decision.key)
        assertEquals(LinkKinds.PASS_THROUGH, decision.kind)
        assertEquals(outflow.id, decision.parentTxnId)
        assertEquals("${inflow1.id},${inflow2.id}", decision.childIdsCsv)
        assertEquals(MatchSuggestionStatus.ACCEPTED, decision.status)
        assertEquals(nowMs, decision.decidedMs)
    }

    @Test
    fun acceptIgnoresStaleGroups() = runBlocking {
        val state = FakeState()
        val inflow = seed(state, 5_000_000, at(10, 0), "SAMPLE FRIEND", "upi_credit", Categories.CREDITS)
        val lockedOutflow = seed(
            state,
            5_000_000,
            at(15, 0),
            "SAMPLE PAYEE",
            "upi",
            Categories.TRANSFERS,
            linkLockedByUser = true,
        )
        val smallOutflow = seed(state, 4_000_000, at(16, 0), "SAMPLE PAYEE TWO", "upi", Categories.TRANSFERS)
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))

        ingestor.acceptPassThrough(lockedOutflow.id, listOf(inflow.id), nowMs)
        ingestor.acceptPassThrough(smallOutflow.id, listOf(inflow.id), nowMs)
        ingestor.acceptPassThrough(999L, listOf(inflow.id), nowMs)

        val child = state.transactions.first { it.id == inflow.id }
        assertNull(child.linkedTxnId)
        assertNull(child.linkKind)
        assertFalse(child.linkLockedByUser)
        assertTrue(state.suggestions.isEmpty())
    }

    @Test
    fun declineIsPersistedAndNeverSuggestedAgain() = runBlocking {
        val state = FakeState()
        val inflow = seed(state, 5_000_000, at(10, 0), "SAMPLE FRIEND", "upi_credit", Categories.CREDITS)
        val outflow = seed(state, 5_000_000, at(15, 0), "SAMPLE PAYEE", "upi", Categories.TRANSFERS)
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        val group = PassThroughGroup(outflowId = outflow.id, inflowIds = listOf(inflow.id))

        ingestor.declinePassThrough(outflow.id, listOf(inflow.id), nowMs)

        val decision = state.suggestions.getValue(group.key)
        assertEquals(MatchSuggestionStatus.DECLINED, decision.status)
        assertEquals(nowMs, decision.decidedMs)
        assertTrue(
            filterPendingPassThroughGroups(
                groups = listOf(group),
                decisions = state.suggestions.values.toList(),
                nowMs = nowMs + 60L * 24 * 60 * 60 * 1000,
            ).isEmpty(),
        )
    }

    @Test
    fun snoozeHidesForFourteenDaysThenReturns() = runBlocking {
        val state = FakeState()
        val inflow = seed(state, 5_000_000, at(10, 0), "SAMPLE FRIEND", "upi_credit", Categories.CREDITS)
        val outflow = seed(state, 5_000_000, at(15, 0), "SAMPLE PAYEE", "upi", Categories.TRANSFERS)
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        val group = PassThroughGroup(outflowId = outflow.id, inflowIds = listOf(inflow.id))

        ingestor.snoozePassThrough(outflow.id, listOf(inflow.id), nowMs)

        val decisions = state.suggestions.values.toList()
        assertEquals(MatchSuggestionStatus.SNOOZED, decisions.single().status)
        assertTrue(
            filterPendingPassThroughGroups(
                listOf(group),
                decisions,
                nowMs = nowMs + 13L * 24 * 60 * 60 * 1000,
            ).isEmpty(),
        )
        assertEquals(
            listOf(group),
            filterPendingPassThroughGroups(
                listOf(group),
                decisions,
                nowMs = nowMs + MATCH_SUGGESTION_SNOOZE_MS,
            ),
        )
    }

    @Test
    fun undoUnlinksAndLocksChildrenAndRecordsDeclined() = runBlocking {
        val state = FakeState()
        val inflow1 = seed(state, 4_000_000, at(10, 0), "SAMPLE FRIEND A", "upi_credit", Categories.CREDITS)
        val inflow2 = seed(state, 1_000_000, at(11, 0), "SAMPLE FRIEND B", "upi_credit", Categories.CREDITS)
        val outflow = seed(state, 5_000_000, at(15, 0), "SAMPLE PAYEE", "upi", Categories.TRANSFERS)
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        ingestor.acceptPassThrough(outflow.id, listOf(inflow1.id, inflow2.id), nowMs)

        ingestor.undoPassThrough(outflow.id, nowMs + 1_000L)

        val byId = state.transactions.associateBy { it.id }
        for (id in listOf(inflow1.id, inflow2.id)) {
            val child = byId.getValue(id)
            assertNull(child.linkedTxnId)
            assertNull(child.linkKind)
            assertTrue(child.linkLockedByUser)
        }
        val decision = state.suggestions.getValue("pass_through:${outflow.id}:${inflow1.id},${inflow2.id}")
        assertEquals(MatchSuggestionStatus.DECLINED, decision.status)
        assertEquals(nowMs + 1_000L, decision.decidedMs)
    }

    @Test
    fun dedupeRemapsStoredPassThroughDecisionsToSurvivorIds() {
        val row = MatchSuggestionEntity(
            key = "pass_through:30:10,20",
            kind = LinkKinds.PASS_THROUGH,
            parentTxnId = 30,
            childIdsCsv = "10,20",
            status = MatchSuggestionStatus.DECLINED,
            decidedMs = 1_000L,
        )
        val remapped = remapPassThroughSuggestion(row, mapOf(30L to 31L, 10L to 12L))
        assertEquals("pass_through:31:12,20", remapped?.key)
        assertEquals(31L, remapped?.parentTxnId)
        assertEquals("12,20", remapped?.childIdsCsv)
        assertEquals(MatchSuggestionStatus.DECLINED, remapped?.status)
        assertEquals(1_000L, remapped?.decidedMs)
        assertEquals(null, remapPassThroughSuggestion(row, mapOf(99L to 100L)))
    }

    @Test
    fun suggestionsRequireEligibleDerivedRows() {
        val inflow = transaction(1, dateMs = at(10, 0))
        val outflow = transaction(
            2,
            dateMs = at(15, 0),
            pos = "SAMPLE PAYEE",
            type = "upi",
            category = Categories.TRANSFERS,
        )

        assertEquals(
            listOf(PassThroughGroup(outflowId = 2, inflowIds = listOf(1))),
            derivePassThroughSuggestions(
                transactions = listOf(inflow, outflow),
                nowMs = nowMs,
            ),
        )
        // Business-scope rows are filtered out before matching.
        assertTrue(
            derivePassThroughSuggestions(
                transactions = listOf(inflow, outflow),
                businessTxnIds = setOf(outflow.id),
                nowMs = nowMs,
            ).isEmpty(),
        )
        assertTrue(
            derivePassThroughSuggestions(
                transactions = listOf(inflow, outflow),
                businessTxnIds = setOf(inflow.id),
                nowMs = nowMs,
            ).isEmpty(),
        )
        // A payer labelled in regular income no longer counts as an inflow.
        assertTrue(
            derivePassThroughSuggestions(
                transactions = listOf(inflow, outflow),
                incomeSources = listOf(
                    IncomeSourceEntity(
                        payerKey = "sample friend",
                        label = IncomeSourceLabels.FAMILY,
                        displayName = "SAMPLE FRIEND",
                        answeredMs = 1L,
                    ),
                ),
                nowMs = nowMs,
            ).isEmpty(),
        )
        // So does a learned own-account transfer payee.
        assertTrue(
            derivePassThroughSuggestions(
                transactions = listOf(inflow, outflow),
                ownTransferKeys = setOf("sample payee"),
                nowMs = nowMs,
            ).isEmpty(),
        )
        // Non-transaction rows (statements/alerts) never take part.
        assertTrue(
            derivePassThroughSuggestions(
                transactions = listOf(inflow.copy(smsType = "statement"), outflow),
                nowMs = nowMs,
            ).isEmpty(),
        )
    }

    @Test
    fun passThroughLinkSqlLocksChildrenAndSurvivesSettlementReset() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { st ->
                st.execute(
                    "CREATE TABLE transactions (" +
                        "id INTEGER PRIMARY KEY, linkedTxnId INTEGER, linkKind TEXT, " +
                        "linkLockedByUser INTEGER NOT NULL DEFAULT 0)",
                )
                st.execute("INSERT INTO transactions VALUES (1, NULL, NULL, 0)")
                st.execute("INSERT INTO transactions VALUES (2, NULL, NULL, 0)")
                st.execute("INSERT INTO transactions VALUES (3, NULL, NULL, 1)")
                st.execute("INSERT INTO transactions VALUES (4, 10, 'settlement', 0)")
                st.execute("INSERT INTO transactions VALUES (5, 10, 'settlement', 1)")
                st.execute("INSERT INTO transactions VALUES (6, 20, 'self_transfer', 0)")
                st.execute("INSERT INTO transactions VALUES (10, NULL, NULL, 0)")

                fun run(sql: String, vararg binds: Pair<Int, Any?>) {
                    val prepared = conn.prepareStatement(sql)
                    for ((index, value) in binds) {
                        when (value) {
                            is Long -> prepared.setLong(index, value)
                            is String -> prepared.setString(index, value)
                            else -> prepared.setObject(index, value)
                        }
                    }
                    prepared.executeUpdate()
                    prepared.close()
                }
                fun rows(): Map<Long, Triple<String?, String?, Long>> {
                    val result = HashMap<Long, Triple<String?, String?, Long>>()
                    st.executeQuery("SELECT id, linkedTxnId, linkKind, linkLockedByUser FROM transactions").use { rs ->
                        while (rs.next()) {
                            result[rs.getLong(1)] = Triple(rs.getString(2), rs.getString(3), rs.getLong(4))
                        }
                    }
                    return result
                }

                fun linkPassThrough(parentId: Long, ids: List<Long>) {
                    val positional = LINK_PASS_THROUGH_CHILDREN_SQL
                        .replace(":parentId", "?")
                        .replace(":ids", ids.joinToString(", ") { "?" })
                    val prepared = conn.prepareStatement(positional)
                    prepared.setLong(1, parentId)
                    ids.forEachIndexed { index, id -> prepared.setLong(index + 2, id) }
                    prepared.executeUpdate()
                    prepared.close()
                }

                linkPassThrough(10L, listOf(1L, 2L))
                // Already locked rows stay untouched even when named in a link.
                linkPassThrough(99L, listOf(3L))
                st.executeUpdate(CLEAR_SETTLEMENT_LINKS_SQL)
                val after = rows()
                assertEquals(Triple("10", "pass_through", 1L), after[1L])
                assertEquals(Triple("10", "pass_through", 1L), after[2L])
                // Already locked rows stay untouched.
                assertEquals(Triple(null, null, 1L), after[3L])
                // Settlement reset still clears only unlocked settlement links.
                assertEquals(Triple(null, null, 0L), after[4L])
                assertEquals(Triple("10", "settlement", 1L), after[5L])
                assertEquals(Triple("20", "self_transfer", 0L), after[6L])

                // Undo: unlink and lock.
                st.executeUpdate(
                    "UPDATE transactions SET linkedTxnId = NULL, linkKind = NULL, linkLockedByUser = 1 WHERE id = 1",
                )
                assertEquals(Triple(null, null, 1L), rows()[1L])
                assertEquals(Triple("10", "pass_through", 1L), rows()[2L])
            }
        }
    }
}
