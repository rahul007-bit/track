package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PassThroughTotalsTest {

    private val zone = ZoneId.systemDefault()
    private val month = YearMonth.of(2026, 12)

    private fun ms(day: Int, hour: Int, minute: Int = 0): Long =
        LocalDate.of(2026, 12, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        amountPaise: Long,
        dateMs: Long,
        pos: String,
        entry: String = "Synthetic Bank",
        pan: String? = "XX1234",
        transactionType: String? = "upi",
        transactionCategory: String? = null,
        category: String? = Categories.TRANSFERS,
        linkKind: String? = null,
        linkedTxnId: Long? = null,
        linkLockedByUser: Boolean = false,
        isIncome: Boolean = false,
        excludeFromExpense: Boolean = false,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-pass-through-$id",
        sender = "AD-SYNTH",
        body = "Synthetic pass-through SMS $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = dateMs,
        smsType = "transaction",
        pos = pos,
        pan = pan,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-pass-through",
        entry = entry,
        linkedTxnId = linkedTxnId,
        linkKind = linkKind,
        linkLockedByUser = linkLockedByUser,
        category = category,
        isIncome = isIncome,
        excludeFromExpense = excludeFromExpense,
    )

    private fun outflow(id: Long = 10, amountPaise: Long = 5_000_000, dateMs: Long = ms(14, 15)) = tx(
        id = id,
        amountPaise = amountPaise,
        dateMs = dateMs,
        pos = "SAMPLE PAYEE",
    )

    private fun passThroughInflow(
        id: Long,
        amountPaise: Long,
        dateMs: Long,
        pos: String,
        outflowId: Long = 10,
        isIncome: Boolean = false,
    ) = tx(
        id = id,
        amountPaise = amountPaise,
        dateMs = dateMs,
        pos = pos,
        transactionType = "upi_credit",
        category = Categories.CREDITS,
        linkKind = LinkKinds.PASS_THROUGH,
        linkedTxnId = outflowId,
        linkLockedByUser = true,
        isIncome = isIncome,
    )

    private fun passThroughRows(): List<TransactionEntity> = listOf(
        outflow(),
        passThroughInflow(11, 4_000_000, ms(14, 10), "SAMPLE FRIEND A"),
        passThroughInflow(12, 1_000_000, ms(14, 11), "SAMPLE FRIEND B", isIncome = true),
    )

    private fun childrenOf(items: List<TransactionEntity>): Map<Long, List<TransactionEntity>> =
        items.filter { it.linkedTxnId != null }.groupBy { it.linkedTxnId!! }

    @Test
    fun `summary excludes both sides of a pass-through and keeps other rows`() {
        val items = passThroughRows() + listOf(
            tx(
                id = 13,
                amountPaise = 20_000,
                dateMs = ms(14, 16),
                pos = "SYNTHETIC SHOP",
                category = Categories.SHOPPING,
            ),
            tx(
                id = 14,
                amountPaise = 5_000,
                dateMs = ms(14, 12),
                pos = "SYNTHETIC REFUND-FREE CREDIT",
                transactionType = "credit",
                category = Categories.CREDITS,
            ),
        )
        val breakdown = summarizeTransactionsBreakdown(items, childrenOf(items))

        assertEquals(20_000L, breakdown.summary.spendsPaise)
        assertEquals(0L, breakdown.summary.incomePaise)
        assertEquals(5_000L, breakdown.summary.creditsPaise)
        assertEquals(0L, breakdown.summary.transfersPaise)
        assertEquals(20_000L, breakdown.grossSpendsPaise)
        assertEquals(0L, breakdown.excludedSpendsPaise)
        assertEquals(listOf(13L), breakdown.spendItems.map { it.id })
        assertEquals(listOf(14L), breakdown.creditItems.map { it.id })
        assertTrue(breakdown.incomeItems.isEmpty())
        assertTrue(breakdown.transferItems.isEmpty())
        assertEquals(0L, netSpendPaise(items[0], childrenOf(items)))
        assertEquals(0L, netSpendPaise(items[1], childrenOf(items)))
    }

    @Test
    fun `category breakdown excludes pass-through rows`() {
        val items = passThroughRows() + tx(
            id = 13,
            amountPaise = 20_000,
            dateMs = ms(14, 16),
            pos = "SYNTHETIC SHOP",
            category = Categories.SHOPPING,
        )
        val breakdown = computeCategoryBreakdown(items, childrenOf(items))

        assertEquals(
            listOf(CategorySpendSummary(Categories.SHOPPING, 20_000, 1, 100)),
            breakdown,
        )
    }

    @Test
    fun `month bars exclude pass-through outflow and keep other months`() {
        val items = passThroughRows() + listOf(
            tx(
                id = 13,
                amountPaise = 20_000,
                dateMs = ms(14, 16),
                pos = "SYNTHETIC SHOP",
                category = Categories.SHOPPING,
            ),
            tx(
                id = 15,
                amountPaise = 7_000,
                dateMs = ms(20, 10),
                pos = "SYNTHETIC SHOP TWO",
                category = Categories.SHOPPING,
            ),
        )
        val bars = monthSpendBars(items, zone = zone, currentMonth = month)

        assertEquals(
            listOf(MonthSpendBar(month, 27_000L)),
            bars,
        )
    }

    @Test
    fun `day groups keep pass-through rows visible with zero totals`() {
        val items = listOf(
            outflow(10, 5_000_000, ms(14, 15)),
            passThroughInflow(11, 4_000_000, ms(14, 10), "SAMPLE FRIEND A"),
            passThroughInflow(12, 1_000_000, ms(14, 11), "SAMPLE FRIEND B"),
            tx(
                id = 13,
                amountPaise = 20_000,
                dateMs = ms(15, 16),
                pos = "SYNTHETIC SHOP",
                category = Categories.SHOPPING,
            ),
            tx(
                id = 14,
                amountPaise = 5_000,
                dateMs = ms(16, 12),
                pos = "SYNTHETIC CREDIT",
                transactionType = "credit",
                category = Categories.CREDITS,
            ),
        )
        val groups = groupTransactionsByDay(items, childrenOf(items), zone = zone).associateBy { it.date }
        val passThroughDay = groups.getValue(LocalDate.of(2026, 12, 14))

        assertEquals(listOf(10L, 11L, 12L), passThroughDay.transactions.map { it.id })
        assertEquals(0L, passThroughDay.spendsPaise)
        assertEquals(0L, passThroughDay.inflowPaise)
        assertEquals(20_000L, groups.getValue(LocalDate.of(2026, 12, 15)).spendsPaise)
        assertEquals(5_000L, groups.getValue(LocalDate.of(2026, 12, 16)).inflowPaise)
    }

    @Test
    fun `ledger derivation excludes pass-through from summary while rows stay visible`() {
        val items = passThroughRows()
        val derived = deriveLedger(
            transactions = items,
            activeMonth = month,
            showAllMonths = false,
            dateFilter = DateFilter.None,
            selectedAccounts = emptySet(),
            cardBillingConfigs = emptyMap(),
            markers = emptyList(),
        )

        assertEquals(0L, derived.summary.spendsPaise)
        assertEquals(0L, derived.summary.creditsPaise)
        assertEquals(0L, derived.summary.incomePaise)
        assertEquals(0L, derived.summary.transfersPaise)
        assertEquals(setOf(10L, 11L, 12L), derived.dateAndAccountFiltered.map { it.id }.toSet())
        assertEquals(setOf(10L, 11L, 12L), derived.recent.map { it.id }.toSet())
    }

    @Test
    fun `business summary ignores pass-through rows`() {
        val biz = AccountKey("Test Bank", "1234")
        val items = passThroughRows().map { it.copy(entry = "Test Bank", pan = "1234") } + listOf(
            tx(
                id = 20,
                amountPaise = 30_000,
                dateMs = ms(14, 9),
                pos = "SYNTHETIC CLIENT",
                entry = "Test Bank",
                pan = "1234",
                transactionType = "credit",
                category = Categories.CREDITS,
            ),
            tx(
                id = 21,
                amountPaise = 10_000,
                dateMs = ms(14, 17),
                pos = "SYNTHETIC SUPPLIER",
                entry = "Test Bank",
                pan = "1234",
                category = Categories.UNCATEGORIZED,
            ),
        )
        val summary = deriveBusinessSummary(
            transactions = items,
            businessAccountKeys = setOf(biz),
            month = month,
            zone = zone,
            today = LocalDate.of(2026, 12, 20),
        )

        assertEquals(30_000L, summary.takingsPaise)
        assertEquals(10_000L, summary.costsPaise)
        assertEquals(20_000L, summary.netPaise)
    }

    @Test
    fun `rows show the passed on tag and children`() {
        val items = passThroughRows()
        val children = childrenOf(items)
        val outflow = items[0]
        val inflow = items[1]
        val linkedChildren = children.getValue(outflow.id)

        assertEquals("Passed on", friendlyLinkStatus(outflow, linkedChildren))
        assertEquals("Passed on", friendlyLinkStatus(inflow, emptyList()))
        assertTrue(friendlySubtitle(outflow, linkedChildren).contains("Passed on"))
        assertTrue(friendlySubtitle(inflow, emptyList()).contains("Passed on"))
        assertTrue(recentCardMeta(outflow, linkedChildren).contains("Passed on"))
        assertTrue(recentActivityMeta(outflow, linkedChildren).contains("Passed on"))
        assertEquals(ProvenanceRelation.PASS_THROUGH, provenanceRelationOf(LinkKinds.PASS_THROUGH))
        assertEquals(
            listOf(12L, 11L),
            provenanceChildrenFor(outflow, children, zone).map { it.id },
        )
        assertFalse(friendlySubtitle(outflow, linkedChildren).contains("Uncategorized"))
    }

    @Test
    fun `pass-through rows are not alert-only and stay in the base ledger`() {
        for (tx in passThroughRows()) {
            assertFalse(isAlertOnlyTransaction(tx))
            assertTrue(isBaseLedgerTransaction(tx))
        }
    }
}
