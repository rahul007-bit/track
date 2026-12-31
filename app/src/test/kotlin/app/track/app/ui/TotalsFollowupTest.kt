package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.app.notificationSummaryTxns
import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds
import app.track.core.parser.NotificationSummaries
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TotalsFollowupTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val november = YearMonth.of(2026, 11)
    private val december = YearMonth.of(2026, 12)
    private val businessKey = AccountKey("Synthetic Biz", "3333")

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        dateMs: Long,
        amountPaise: Long,
        entry: String = "Synthetic Personal",
        pan: String? = "1111",
        transactionType: String? = "upi",
        transactionCategory: String? = null,
        category: String? = Categories.FOOD,
        linkKind: String? = null,
        linkedTxnId: Long? = null,
        isIncome: Boolean = false,
        excludeFromExpense: Boolean = false,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-followup-$id",
        sender = "AD-SYNTHETIC",
        body = "Synthetic followup SMS $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = dateMs,
        smsType = "transaction",
        pos = "Synthetic Merchant $id",
        pan = pan,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-followup",
        entry = entry,
        category = category,
        linkKind = linkKind,
        linkedTxnId = linkedTxnId,
        isIncome = isIncome,
        excludeFromExpense = excludeFromExpense,
    )

    private fun derive(
        all: List<TransactionEntity>,
        month: YearMonth,
        showAll: Boolean = false,
        businessKeys: Set<AccountKey> = emptySet(),
        splitExcluded: Set<Long> = emptySet(),
    ) = deriveLedger(
        transactions = all,
        activeMonth = month,
        showAllMonths = showAll,
        dateFilter = DateFilter.None,
        selectedAccounts = emptySet(),
        cardBillingConfigs = emptyMap(),
        markers = emptyList(),
        businessAccountKeys = businessKeys,
        currentMonth = december,
        excludedTransactionIds = splitExcluded,
    )

    @Test
    fun `peer return linked across months is deducted once and never counted as a credit`() {
        val purchase = tx(1, ms(2026, 11, 20), 50_000)
        val returned = tx(
            id = 2,
            dateMs = ms(2026, 12, 3),
            amountPaise = 12_000,
            transactionType = "upi_credit",
            category = Categories.CREDITS,
            linkKind = LinkKinds.PEER_RETURN,
            linkedTxnId = purchase.id,
        )
        val decemberSpend = tx(3, ms(2026, 12, 10), 20_000)
        val all = listOf(purchase, returned, decemberSpend)

        val nov = derive(all, november).summary
        val dec = derive(all, december).summary
        val range = derive(all, december, showAll = true).summary

        assertEquals(50_000L, nov.spendsPaise)
        assertEquals(8_000L, dec.spendsPaise)
        assertEquals(0L, dec.creditsPaise)
        assertEquals(58_000L, range.spendsPaise)
        assertEquals(0L, range.creditsPaise)

        assertEquals(
            listOf(
                MonthSpendBar(november, 50_000L),
                MonthSpendBar(december, 8_000L),
            ),
            monthSpendBars(all, zone = zone, currentMonth = december),
        )

        val categoryTotal = computeCategoryBreakdown(
            items = derive(all, december).dateAndAccountFiltered,
            linkedChildrenByParentId = linkedTransactionChildren(all),
        )
        assertEquals(8_000L, categoryTotal.sumOf { it.amountPaise })
        assertEquals(
            CategorySpendSummary(Categories.REFUND, -12_000L, 1, 0),
            categoryTotal.first { it.category == Categories.REFUND },
        )
        assertTrue(categoryTotal.none { it.category == Categories.CREDITS })
    }

    @Test
    fun `peer return on a later day of the same month keeps day and notification sums equal`() {
        val purchase = tx(1, ms(2026, 12, 5, 10), 50_000)
        val returned = tx(
            id = 2,
            dateMs = ms(2026, 12, 8, 9),
            amountPaise = 12_000,
            transactionType = "upi_credit",
            category = Categories.CREDITS,
            linkKind = LinkKinds.PEER_RETURN,
            linkedTxnId = purchase.id,
        )
        val other = tx(3, ms(2026, 12, 8, 12), 20_000)
        val all = listOf(purchase, returned, other)
        val children = linkedTransactionChildren(all)
        val monthTotal = derive(all, december).summary.spendsPaise

        val categories = computeCategoryBreakdown(derive(all, december).dateAndAccountFiltered, children)
        assertEquals(58_000L, monthTotal)
        assertEquals(58_000L, categories.sumOf { it.amountPaise })
        assertEquals(
            Categories.FOOD to 58_000L,
            Categories.FOOD to categories.first { it.category == Categories.FOOD }.amountPaise,
        )

        val dayGroups = groupTransactionsByDay(all, linkedChildrenByParentId = children, zone = zone)
        assertEquals(
            listOf(50_000L, 8_000L),
            dayGroups.sortedBy { it.date }.map { it.spendsPaise },
        )
        assertEquals(monthTotal, dayGroups.sumOf { it.spendsPaise })

        val summaryTxns = notificationSummaryTxns(all, emptySet())
        assertEquals(
            50_000L,
            NotificationSummaries.dailySummary(summaryTxns, LocalDate.of(2026, 12, 5), zone).spentPaise,
        )
        assertEquals(
            8_000L,
            NotificationSummaries.dailySummary(summaryTxns, LocalDate.of(2026, 12, 8), zone).spentPaise,
        )
        assertEquals(
            58_000L,
            NotificationSummaries.weekComparison(summaryTxns, LocalDate.of(2026, 12, 8), zone).thisWeekSpentPaise,
        )
    }

    @Test
    fun `unlinked person-to-person credit stays a credit`() {
        val spend = tx(1, ms(2026, 12, 5), 30_000, category = Categories.FOOD)
        val received = tx(
            id = 2,
            dateMs = ms(2026, 12, 6),
            amountPaise = 15_000,
            transactionType = "upi_credit",
            category = Categories.CREDITS,
        )
        val summary = derive(listOf(spend, received), december).summary

        assertEquals(30_000L, summary.spendsPaise)
        assertEquals(15_000L, summary.creditsPaise)
        assertEquals(
            30_000L,
            NotificationSummaries.dailySummary(notificationSummaryTxns(listOf(spend, received), emptySet()), LocalDate.of(2026, 12, 5), zone).spentPaise,
        )
    }

    @Test
    fun `business purchase refunded to a personal account does not lower personal spends`() {
        val businessPurchase = tx(
            id = 1,
            dateMs = ms(2026, 11, 20),
            amountPaise = 80_000,
            entry = "Synthetic Biz",
            pan = "3333",
        )
        val personalRefund = tx(
            id = 2,
            dateMs = ms(2026, 12, 3),
            amountPaise = 20_000,
            transactionType = "credit",
            transactionCategory = "refund",
            category = Categories.REFUND,
            linkKind = LinkKinds.REFUND,
            linkedTxnId = businessPurchase.id,
        )
        val decemberSpend = tx(3, ms(2026, 12, 10), 30_000)
        val all = listOf(businessPurchase, personalRefund, decemberSpend)
        val businessKeys = setOf(businessKey)
        val splitExcluded = emptySet<Long>()
        val businessIds = businessAccountTxnIds(all, businessKeys)

        val dec = derive(all, december, businessKeys = businessKeys, splitExcluded = splitExcluded)
        assertEquals(30_000L, dec.summary.spendsPaise)
        assertEquals(30_000L, derive(all, december, showAll = true, businessKeys = businessKeys).summary.spendsPaise)

        assertEquals(
            listOf(MonthSpendBar(december, 30_000L)),
            monthSpendBars(
                transactions = all,
                zone = zone,
                currentMonth = december,
                businessTxnIds = businessIds,
            ),
        )
        val notificationDec = NotificationSummaries.dailySummary(
            notificationSummaryTxns(all, splitExcluded, businessIds),
            LocalDate.of(2026, 12, 3),
            zone,
        ).spentPaise
        assertEquals(0L, notificationDec)
        assertEquals(
            30_000L,
            NotificationSummaries.dailySummary(
                notificationSummaryTxns(all, splitExcluded, businessIds),
                LocalDate.of(2026, 12, 10),
                zone,
            ).spentPaise,
        )
        val dayGroups = groupTransactionsByDay(
            transactions = dec.allDateAndAccountFiltered,
            linkedChildrenByParentId = dec.linkedChildrenByParentId,
            zone = zone,
            businessTransactionIds = dec.excludedBusinessTxnIds,
            excludedRefundParentIds = dec.refundExcludedParentIds,
        )
        assertEquals(30_000L, dayGroups.sumOf { it.spendsPaise })
    }

    @Test
    fun `refund linked to pass-through or user-excluded parent follows that exclusion across periods`() {
        val passThroughParent = tx(1, ms(2026, 11, 20), 40_000)
        val passThroughChild = tx(
            id = 2,
            dateMs = ms(2026, 11, 20, 13),
            amountPaise = 40_000,
            transactionType = "upi_credit",
            category = Categories.CREDITS,
            linkKind = LinkKinds.PASS_THROUGH,
            linkedTxnId = passThroughParent.id,
        )
        val refundOfPassThrough = tx(
            id = 3,
            dateMs = ms(2026, 12, 3),
            amountPaise = 10_000,
            transactionType = "credit",
            transactionCategory = "refund",
            category = Categories.REFUND,
            linkKind = LinkKinds.REFUND,
            linkedTxnId = passThroughParent.id,
        )
        val excludedParent = tx(4, ms(2026, 11, 21), 50_000, excludeFromExpense = true)
        val refundOfExcluded = tx(
            id = 5,
            dateMs = ms(2026, 12, 4),
            amountPaise = 12_000,
            transactionType = "credit",
            transactionCategory = "refund",
            category = Categories.REFUND,
            linkKind = LinkKinds.REFUND,
            linkedTxnId = excludedParent.id,
        )
        val decemberSpend = tx(6, ms(2026, 12, 10), 30_000)
        val all = listOf(passThroughParent, passThroughChild, refundOfPassThrough, excludedParent, refundOfExcluded, decemberSpend)

        val dec = derive(all, december)
        assertEquals(30_000L, dec.summary.spendsPaise)
        assertEquals(30_000L, derive(all, december, showAll = true).summary.spendsPaise)
        assertEquals(
            listOf(MonthSpendBar(november, 0L), MonthSpendBar(december, 30_000L)),
            monthSpendBars(all, zone = zone, currentMonth = december),
        )
        val summaryTxns = notificationSummaryTxns(all, emptySet())
        var notifTotal = 0L
        var day = LocalDate.of(2026, 12, 1)
        while (day <= LocalDate.of(2026, 12, 31)) {
            notifTotal += NotificationSummaries.dailySummary(summaryTxns, day, zone).spentPaise
            day = day.plusDays(1)
        }
        assertEquals(30_000L, notifTotal)
        val dayGroups = groupTransactionsByDay(
            transactions = dec.allDateAndAccountFiltered,
            linkedChildrenByParentId = dec.linkedChildrenByParentId,
            zone = zone,
            excludedRefundParentIds = dec.refundExcludedParentIds,
        )
        assertEquals(30_000L, dayGroups.sumOf { it.spendsPaise })
    }

    @Test
    fun `card balance keeps refund-only credit in total outstanding`() {
        val purchase = tx(
            id = 1,
            dateMs = ms(2026, 11, 25),
            amountPaise = 100_000,
            entry = "Synthetic Card",
            pan = "4444",
            transactionType = "credit_card",
        )
        val refund = tx(
            id = 2,
            dateMs = ms(2026, 12, 22),
            amountPaise = 20_000,
            entry = "Synthetic Card",
            pan = "4444",
            transactionType = "credit",
            transactionCategory = "refund",
            category = Categories.REFUND,
            linkKind = LinkKinds.REFUND,
            linkedTxnId = purchase.id,
        )
        val all = listOf(purchase, refund)
        val card = computeAccountBalances(
            transactions = all,
            activeMonth = YearMonth.of(2027, 1),
            linkedChildrenByParentId = linkedTransactionChildren(all),
            today = LocalDate.of(2026, 12, 25),
        ).single { it.isCard }

        assertEquals(-20_000L, card.cycleSummary?.currentCycleSpendsPaise)
        assertEquals(80_000L, card.amountPaise)
        assertEquals(false, card.cycleSummary?.targetBillSettled)
    }

    @Test
    fun `negative amounts use minus before the rupee sign in full and compact formatters`() {
        assertEquals("−₹400", formatInrPaise(-40_000L))
        assertEquals("−₹12.34", formatInrPaise(-1_234L, forceDecimals = true))
        assertEquals("₹400", formatCompactInrPaise(40_000L))
        assertEquals("−₹400", formatCompactInrPaise(-40_000L))
        assertEquals("₹12.2K", formatCompactInrPaise(1_220_000L))
        assertEquals("−₹12.2K", formatCompactInrPaise(-1_220_000L))
        assertEquals("₹1.4L", formatCompactInrPaise(14_000_000L))
        assertEquals("−₹1.4L", formatCompactInrPaise(-14_000_000L))
        assertEquals(
            "Number 1, 14 to 20 December, −400 rupees",
            spendingWeekContentDescription(
                rank = 1,
                start = LocalDate.of(2026, 12, 14),
                end = LocalDate.of(2026, 12, 20),
                totalPaise = -40_000L,
                currentYear = 2026,
            ),
        )
    }

}
