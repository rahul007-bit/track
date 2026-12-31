package app.track.app.ui

import app.track.app.FakeSplitDao
import app.track.app.SplitExpenseDraft
import app.track.app.SplitPaymentDraft
import app.track.app.SplitResult
import app.track.app.SplitStore
import app.track.app.TransactionEntity
import app.track.app.notificationSummaryTransactions
import app.track.app.splitTransactionLinks
import app.track.app.toSummaryTxn
import app.track.core.parser.Categories
import app.track.core.parser.NotificationSummaries
import app.track.core.split.SplitMethod
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SplitTotalsTest {

    private val zone = ZoneId.systemDefault()
    private val month = YearMonth.of(2026, 12)
    private val day = LocalDate.of(2026, 12, 14)
    private val dateMs = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        amountPaise: Long,
        pos: String,
        transactionType: String = "upi",
        transactionCategory: String? = null,
        category: String? = Categories.SHOPPING,
        isIncome: Boolean = false,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-split-total-$id",
        sender = "AD-SYNTH",
        body = "Synthetic split total SMS $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = dateMs,
        smsType = "transaction",
        pos = pos,
        pan = "1234",
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-split-total",
        entry = "Test Bank",
        category = category,
        isIncome = isIncome,
    )

    private class Fixture {
        val dao = FakeSplitDao()
        var now = 1_000L
        val store = SplitStore(dao, clock = { now })
        lateinit var groupId: String
        lateinit var meId: String
        lateinit var balaId: String
        lateinit var lent: String
        lateinit var borrowed: String
        lateinit var shared: String
        lateinit var repaidIn: String
        lateinit var repaidOut: String
    }

    private suspend fun fixture(): Fixture {
        val f = Fixture()
        val group = (f.store.directGroup("Bala", "You") as SplitResult.Ok).value
        f.groupId = group.id
        val snapshot = f.store.observeGroupSnapshots().first().single()
        f.meId = snapshot.activeMembers.single { it.isMe }.id
        f.balaId = snapshot.activeMembers.single { !it.isMe }.id
        f.lent = (f.store.saveExpense(
            SplitExpenseDraft(
                groupId = f.groupId,
                title = "Lent money",
                amountPaise = 50_000,
                dateMs = 1_000L,
                payers = mapOf(f.meId to 50_000),
                method = SplitMethod.EXACT,
                parts = mapOf(f.balaId to 50_000),
                transactionId = 101L,
            ),
        ) as SplitResult.Ok).value.id
        f.borrowed = (f.store.saveExpense(
            SplitExpenseDraft(
                groupId = f.groupId,
                title = "Train ticket",
                amountPaise = 70_000,
                dateMs = 2_000L,
                payers = mapOf(f.balaId to 70_000),
                method = SplitMethod.EXACT,
                parts = mapOf(f.meId to 70_000),
                transactionId = 102L,
            ),
        ) as SplitResult.Ok).value.id
        f.shared = (f.store.saveExpense(
            SplitExpenseDraft(
                groupId = f.groupId,
                title = "Dinner",
                amountPaise = 30_000,
                dateMs = 3_000L,
                payers = mapOf(f.meId to 30_000),
                method = SplitMethod.EQUAL,
                parts = mapOf(f.meId to 0L, f.balaId to 0L),
                transactionId = 103L,
            ),
        ) as SplitResult.Ok).value.id
        f.repaidIn = (f.store.recordPayment(
            SplitPaymentDraft(f.groupId, f.balaId, f.meId, 20_000, 4_000L, transactionId = 104L),
        ) as SplitResult.Ok).value.id
        f.repaidOut = (f.store.recordPayment(
            SplitPaymentDraft(f.groupId, f.meId, f.balaId, 10_000, 5_000L, transactionId = 105L),
        ) as SplitResult.Ok).value.id
        return f
    }

    private fun items(): List<TransactionEntity> = listOf(
        tx(101, 50_000, "Bala", category = Categories.SHOPPING),
        tx(102, 70_000, "Bala", transactionType = "credit", category = Categories.CREDITS, isIncome = true),
        tx(103, 30_000, "Synthetic Restaurant", category = Categories.FOOD),
        tx(104, 20_000, "Bala", transactionType = "upi_credit", category = Categories.CREDITS),
        tx(105, 10_000, "Bala", category = Categories.TRANSFERS),
        tx(106, 10_000, "Synthetic Employer", transactionType = "credit", category = Categories.CREDITS, isIncome = true),
        tx(107, 5_000, "Synthetic Shop", category = Categories.SHOPPING),
    )

    @Test
    fun `lent borrowed and repaid links are excluded from every total while shared expenses still count`() = runBlocking {
        val f = fixture()
        val snapshot = f.store.observeGroupSnapshots().first().single()
        assertEquals(-15_000L, snapshot.netBalances[f.meId])
        assertEquals(15_000L, snapshot.netBalances[f.balaId])
        val links = splitTransactionLinks(f.store.observeGroupSnapshots().first())
        assertEquals(setOf(101L, 102L, 104L, 105L), links.excludedTransactionIds)
        assertFalse(103L in links.excludedTransactionIds)

        val rows = items()
        val excluded = links.excludedTransactionIds
        val children = rows.filter { it.linkedTxnId != null }.groupBy { it.linkedTxnId!! }

        val breakdown = summarizeTransactionsBreakdown(rows, children, excludedTransactionIds = excluded)
        assertEquals(35_000L, breakdown.summary.spendsPaise)
        assertEquals(10_000L, breakdown.summary.incomePaise)
        assertEquals(0L, breakdown.summary.creditsPaise)
        assertEquals(0L, breakdown.summary.transfersPaise)
        assertEquals(setOf(103L, 107L), breakdown.spendItems.map { it.id }.toSet())
        assertEquals(0L, netSpendPaise(rows.first(), children, excluded))

        val categories = computeCategoryBreakdown(rows, children, excluded)
        assertEquals(
            listOf(
                CategorySpendSummary(Categories.FOOD, 30_000L, 1, 86),
                CategorySpendSummary(Categories.SHOPPING, 5_000L, 1, 14),
            ),
            categories,
        )

        val bars = monthSpendBars(rows, zone = zone, currentMonth = month, excludedTxnIds = excluded)
        assertEquals(listOf(MonthSpendBar(month, 35_000L)), bars)

        val dayGroups = groupTransactionsByDay(
            transactions = rows,
            linkedChildrenByParentId = children,
            zone = zone,
            excludedTransactionIds = excluded,
        )
        val singleDay = dayGroups.single()
        assertEquals(35_000L, singleDay.spendsPaise)
        assertEquals(10_000L, singleDay.inflowPaise)

        val base = buildLedgerBaseIndex(rows, emptyMap(), emptyList(), zone)
        val home = deriveFromBase(
            base = base,
            activeMonth = month,
            showAllMonths = false,
            dateFilter = DateFilter.None,
            selectedAccounts = emptySet(),
            cardBillingConfigs = emptyMap(),
            zone = zone,
            excludedTransactionIds = excluded,
        )
        assertEquals(35_000L, home.summary.spendsPaise)
        assertEquals(10_000L, home.summary.incomePaise)
        assertEquals(rows.size, home.dateAndAccountFiltered.size)

        val business = deriveBusinessSummary(
            transactions = rows,
            businessAccountKeys = setOf(AccountKey("Test Bank", "1234")),
            month = month,
            zone = zone,
            today = day,
            excludedTransactionIds = excluded,
        )
        assertEquals(10_000L, business.takingsPaise)
        assertEquals(35_000L, business.costsPaise)
        assertEquals(-25_000L, business.netPaise)

        val summaryRows = notificationSummaryTransactions(rows, excluded)
        assertEquals(setOf(103L, 106L, 107L), summaryRows.map { it.id }.toSet())
        val daily = NotificationSummaries.dailySummary(summaryRows.map { it.toSummaryTxn() }, day, zone)
        assertEquals(35_000L, daily.spentPaise)
    }

    @Test
    fun `money out and money in helpers cover spends and credits only`() {
        val spend = tx(1, 10_000, "Synthetic Shop")
        val credit = tx(2, 10_000, "Bala", transactionType = "upi_credit", category = Categories.CREDITS)
        val income = tx(3, 10_000, "Bala", transactionType = "credit", category = Categories.CREDITS, isIncome = true)
        val refund = tx(4, 10_000, "Synthetic Shop", transactionType = "credit", transactionCategory = "refund", category = Categories.REFUND)
        val self = tx(5, 10_000, "Own Account", transactionType = "credit", category = Categories.SELF_TRANSFER, isIncome = true)
        assertTrue(isMoneyOutForSplit(spend))
        assertFalse(isMoneyOutForSplit(credit))
        assertTrue(isMoneyInForSplit(credit))
        assertTrue(isMoneyInForSplit(income))
        assertFalse(isMoneyInForSplit(refund))
        assertFalse(isMoneyInForSplit(self))
        assertFalse(isMoneyInForSplit(spend))
    }

    @Test
    fun `deleting a loan or repayment restores totals from the live split link`() = runBlocking {
        val f = fixture()
        assertTrue(f.store.deleteExpense(f.lent) is SplitResult.Ok)
        assertTrue(f.store.deletePayment(f.repaidIn) is SplitResult.Ok)
        val links = splitTransactionLinks(f.store.observeGroupSnapshots().first())
        assertEquals(setOf(102L, 105L), links.excludedTransactionIds)
        assertFalse(101L in links.excludedTransactionIds)
        assertFalse(104L in links.excludedTransactionIds)

        val rows = items()
        val children = rows.filter { it.linkedTxnId != null }.groupBy { it.linkedTxnId!! }
        val breakdown = summarizeTransactionsBreakdown(
            rows,
            children,
            excludedTransactionIds = links.excludedTransactionIds,
        )
        assertEquals(85_000L, breakdown.summary.spendsPaise)
        assertEquals(10_000L, breakdown.summary.incomePaise)
        assertEquals(20_000L, breakdown.summary.creditsPaise)
        assertEquals(setOf(101L, 103L, 107L), breakdown.spendItems.map { it.id }.toSet())

        val bars = monthSpendBars(rows, zone = zone, currentMonth = month, excludedTxnIds = links.excludedTransactionIds)
        assertEquals(listOf(MonthSpendBar(month, 85_000L)), bars)
    }
}
