package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.app.notificationSummaryTxns
import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds
import app.track.core.parser.NotificationSummaries
import app.track.core.parser.SummaryTxn
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TotalsAuditTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val november = YearMonth.of(2026, 11)
    private val december = YearMonth.of(2026, 12)

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        dateMs: Long,
        amountPaise: Long,
        entry: String = "Synthetic Bank",
        pan: String? = "1111",
        transactionType: String? = "upi",
        transactionCategory: String? = null,
        category: String? = Categories.FOOD,
        linkKind: String? = null,
        linkedTxnId: Long? = null,
        isIncome: Boolean = false,
        excludeFromExpense: Boolean = false,
        linkLockedByUser: Boolean = false,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-totals-audit-$id",
        sender = "AD-SYNTHETIC",
        body = "Synthetic totals audit SMS $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = dateMs,
        smsType = "transaction",
        pos = "Synthetic Merchant $id",
        pan = pan,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-totals-audit",
        entry = entry,
        category = category,
        linkKind = linkKind,
        linkedTxnId = linkedTxnId,
        isIncome = isIncome,
        excludeFromExpense = excludeFromExpense,
        linkLockedByUser = linkLockedByUser,
    )

    @Test
    fun `month bars exclude hidden wallet top-up and settlement rows`() {
        val spend = tx(1, ms(2026, 12, 5), 10_000)
        val walletTopUp = tx(
            id = 2,
            dateMs = ms(2026, 12, 6),
            amountPaise = 50_000,
            linkKind = LinkKinds.WALLET_TOPUP,
            transactionType = "upi",
        )
        val settlementReceipt = tx(
            id = 3,
            dateMs = ms(2026, 12, 7),
            amountPaise = 70_000,
            linkKind = LinkKinds.SETTLEMENT,
            linkedTxnId = 99,
            transactionType = "internal_transfer",
            category = Categories.TRANSFERS,
        )

        val bars = monthSpendBars(
            transactions = listOf(spend, walletTopUp, settlementReceipt),
            zone = zone,
            currentMonth = december,
        )

        assertEquals(listOf(MonthSpendBar(december, 10_000L)), bars)
    }

    @Test
    fun `month bars do not subtract a refund linked to a split-excluded spend from other spends`() {
        val excludedSpend = tx(1, ms(2026, 12, 5), 100_000)
        val refund = tx(
            id = 2,
            dateMs = ms(2026, 12, 6),
            amountPaise = 40_000,
            transactionType = "upi_credit",
            transactionCategory = "refund",
            category = Categories.REFUND,
            linkKind = LinkKinds.REFUND,
            linkedTxnId = excludedSpend.id,
        )
        val otherSpend = tx(3, ms(2026, 12, 7), 30_000)

        val bars = monthSpendBars(
            transactions = listOf(excludedSpend, refund, otherSpend),
            zone = zone,
            currentMonth = december,
            excludedTxnIds = setOf(excludedSpend.id),
        )

        assertEquals(listOf(MonthSpendBar(december, 30_000L)), bars)
    }

    @Test
    fun `refund linked across months is deducted once in the purchase month and range`() {
        val purchase = tx(1, ms(2026, 11, 20), 50_000)
        val refund = tx(
            id = 2,
            dateMs = ms(2026, 12, 3),
            amountPaise = 12_000,
            transactionType = "upi_credit",
            transactionCategory = "refund",
            category = Categories.REFUND,
            linkKind = LinkKinds.REFUND,
            linkedTxnId = purchase.id,
        )
        val decemberSpend = tx(3, ms(2026, 12, 10), 20_000)
        val all = listOf(purchase, refund, decemberSpend)

        fun monthSummary(month: YearMonth, showAll: Boolean = false) = deriveLedger(
            transactions = all,
            activeMonth = month,
            showAllMonths = showAll,
            dateFilter = DateFilter.None,
            selectedAccounts = emptySet(),
            cardBillingConfigs = emptyMap(),
            markers = emptyList(),
            currentMonth = december,
        ).summary.spendsPaise

        assertEquals(50_000L, monthSummary(november))
        assertEquals(8_000L, monthSummary(december))
        assertEquals(58_000L, monthSummary(december, showAll = true))
        assertEquals(
            listOf(
                MonthSpendBar(november, 50_000L),
                MonthSpendBar(december, 8_000L),
            ),
            monthSpendBars(all, zone = zone, currentMonth = december),
        )
    }

    @Test
    fun `notification summaries exclude hidden rows and deduct a cross-day refund in the refund day`() {
        val dayOne = LocalDate.of(2026, 12, 7)
        val dayTwo = LocalDate.of(2026, 12, 8)
        val purchase = SummaryTxn(
            id = 1,
            amountPaise = 50_000,
            dateMs = ms(2026, 12, 7, 10),
            pos = "Synthetic Store",
            transactionType = "upi",
        )
        val walletTopUp = SummaryTxn(
            id = 2,
            amountPaise = 90_000,
            dateMs = ms(2026, 12, 7, 11),
            pos = "Synthetic Wallet",
            transactionType = "upi",
            linkKind = LinkKinds.WALLET_TOPUP,
        )
        val refund = SummaryTxn(
            id = 3,
            amountPaise = 12_000,
            dateMs = ms(2026, 12, 8, 9),
            pos = "Synthetic Store",
            transactionType = "credit",
            transactionCategory = "refund",
            linkKind = LinkKinds.REFUND,
            linkedTxnId = purchase.id,
        )
        val dayTwoSpend = SummaryTxn(
            id = 4,
            amountPaise = 20_000,
            dateMs = ms(2026, 12, 8, 12),
            pos = "Synthetic Cafe",
            transactionType = "upi",
        )
        val txns = listOf(purchase, walletTopUp, refund, dayTwoSpend)

        assertEquals(50_000L, NotificationSummaries.dailySummary(txns, dayOne, zone).spentPaise)
        assertEquals(8_000L, NotificationSummaries.dailySummary(txns, dayTwo, zone).spentPaise)
        assertEquals(
            58_000L,
            NotificationSummaries.weekComparison(txns, dayTwo, zone).thisWeekSpentPaise,
        )
    }

    @Test
    fun `day groups total month spend when a linked refund falls on another day`() {
        val dayOneMs = ms(2026, 12, 5, 10)
        val dayTwoMs = ms(2026, 12, 8, 10)
        val purchase = tx(1, dayOneMs, 50_000)
        val refund = tx(
            id = 2,
            dateMs = dayTwoMs,
            amountPaise = 12_000,
            transactionType = "upi_credit",
            transactionCategory = "refund",
            category = Categories.REFUND,
            linkKind = LinkKinds.REFUND,
            linkedTxnId = purchase.id,
        )
        val other = tx(3, dayTwoMs, 20_000)
        val items = listOf(purchase, refund, other)
        val children = linkedTransactionChildren(items)

        val monthTotal = summarizeTransactions(items, children).spendsPaise
        val dayGroups = groupTransactionsByDay(items, children, zone = zone)

        assertEquals(58_000L, monthTotal)
        assertEquals(monthTotal, dayGroups.sumOf { it.spendsPaise })
    }

    @Test
    fun `personal totals skip business rows while transactions keeps them and day totals follow`() {
        val personalSpend = tx(1, ms(2026, 12, 5), 30_000, entry = "Synthetic Personal", pan = "1111")
        val businessSpend = tx(2, ms(2026, 12, 6), 80_000, entry = "Synthetic Biz", pan = "3333")
        val businessRefund = tx(
            id = 3,
            dateMs = ms(2026, 12, 7),
            amountPaise = 10_000,
            entry = "Synthetic Biz",
            pan = "3333",
            transactionType = "credit",
            transactionCategory = "refund",
            category = Categories.REFUND,
            linkKind = LinkKinds.REFUND,
            linkedTxnId = businessSpend.id,
        )
        val all = listOf(personalSpend, businessSpend, businessRefund)
        val businessKeys = setOf(AccountKey("Synthetic Biz", "3333"))
        val base = buildLedgerBaseIndex(all, emptyMap(), emptyList(), zone)
        val derived = deriveFromBase(
            base = base,
            activeMonth = december,
            showAllMonths = false,
            dateFilter = DateFilter.None,
            selectedAccounts = emptySet(),
            cardBillingConfigs = emptyMap(),
            businessAccountKeys = businessKeys,
            currentMonth = december,
            zone = zone,
        )

        assertEquals(30_000L, derived.summary.spendsPaise)
        assertEquals(listOf(1L), derived.dateAndAccountFiltered.map { it.id })
        assertEquals(setOf(1L, 2L, 3L), derived.allDateAndAccountFiltered.map { it.id }.toSet())
        assertEquals(setOf(2L, 3L), derived.excludedBusinessTxnIds)
        assertEquals(2, derived.excludedBusinessCount)

        val dayGroups = groupTransactionsByDay(
            transactions = derived.allDateAndAccountFiltered,
            linkedChildrenByParentId = derived.linkedChildrenByParentId,
            zone = zone,
            businessTransactionIds = derived.excludedBusinessTxnIds,
        )
        assertEquals(30_000L, dayGroups.sumOf { it.spendsPaise })
        assertEquals(setOf(1L, 2L, 3L), dayGroups.flatMap { it.transactions }.map { it.id }.toSet())

        val businessFilter = setOf(AccountFilterOption.BankAccount("Synthetic Biz", "3333", singleBankForEntry = true))
        val filteredLedger = deriveFromBase(
            base = base,
            activeMonth = december,
            showAllMonths = false,
            dateFilter = DateFilter.None,
            selectedAccounts = businessFilter,
            cardBillingConfigs = emptyMap(),
            businessAccountKeys = businessKeys,
            currentMonth = december,
            zone = zone,
        )
        val homeWithSameFilter = deriveLedger(
            transactions = all,
            activeMonth = december,
            showAllMonths = false,
            dateFilter = DateFilter.None,
            selectedAccounts = businessFilter,
            cardBillingConfigs = emptyMap(),
            markers = emptyList(),
            businessAccountKeys = businessKeys,
            currentMonth = december,
        )
        assertEquals(homeWithSameFilter.summary.spendsPaise, filteredLedger.summary.spendsPaise)
        assertEquals(0L, filteredLedger.summary.spendsPaise)
        assertTrue(filteredLedger.allDateAndAccountFiltered.map { it.id }.containsAll(listOf(2L, 3L)))
    }

    @Test
    fun `month bars respect the same account filter as home summary`() {
        val aDec = tx(1, ms(2026, 12, 5), 10_000, entry = "Synthetic A", pan = "1111")
        val bDec = tx(2, ms(2026, 12, 6), 20_000, entry = "Synthetic B", pan = "2222")
        val aJan = tx(3, ms(2027, 1, 4), 15_000, entry = "Synthetic A", pan = "1111")
        val all = listOf(aDec, bDec, aJan)
        val selected = setOf(AccountFilterOption.BankAccount("Synthetic A", "1111", singleBankForEntry = true))
        val base = buildLedgerBaseIndex(all, emptyMap(), emptyList(), zone)

        val january = YearMonth.of(2027, 1)
        val bars = monthSpendBars(
            transactions = all,
            zone = zone,
            currentMonth = december,
            selectedAccounts = selected,
        )

        assertEquals(
            listOf(MonthSpendBar(december, 10_000L), MonthSpendBar(january, 15_000L)),
            bars,
        )
        for (bar in bars) {
            val home = deriveFromBase(
                base = base,
                activeMonth = bar.month,
                showAllMonths = false,
                dateFilter = DateFilter.None,
                selectedAccounts = selected,
                cardBillingConfigs = emptyMap(),
                currentMonth = december,
                zone = zone,
            ).summary.spendsPaise
            assertEquals(home, bar.spendsPaise, "bar ${bar.month}")
        }
    }

    @Test
    fun `notifications exclude business rows and follow the same split-excluded refund rule as home`() {
        val day = LocalDate.of(2026, 12, 8)
        val businessSpend = tx(1, ms(2026, 12, 8, 9), 80_000, entry = "Synthetic Biz", pan = "3333")
        val personalSpend = tx(2, ms(2026, 12, 8, 10), 30_000)
        val excludedSpend = tx(3, ms(2026, 12, 8, 11), 50_000)
        val refund = tx(
            id = 4,
            dateMs = ms(2026, 12, 8, 12),
            amountPaise = 20_000,
            transactionType = "credit",
            transactionCategory = "refund",
            category = Categories.REFUND,
            linkKind = LinkKinds.REFUND,
            linkedTxnId = excludedSpend.id,
        )
        val all = listOf(businessSpend, personalSpend, excludedSpend, refund)
        val splitExcluded = setOf(excludedSpend.id)
        val businessKeys = setOf(AccountKey("Synthetic Biz", "3333"))
        val businessIds = businessAccountTxnIds(all, businessKeys)

        val home = deriveLedger(
            transactions = all,
            activeMonth = december,
            showAllMonths = false,
            dateFilter = DateFilter.None,
            selectedAccounts = emptySet(),
            cardBillingConfigs = emptyMap(),
            markers = emptyList(),
            businessAccountKeys = businessKeys,
            currentMonth = december,
            excludedTransactionIds = splitExcluded,
        ).summary.spendsPaise
        val notificationTotal = NotificationSummaries.dailySummary(
            notificationSummaryTxns(all, splitExcluded, businessIds),
            day,
            zone,
        ).spentPaise

        assertEquals(30_000L, home)
        assertEquals(home, notificationTotal)
    }
}
