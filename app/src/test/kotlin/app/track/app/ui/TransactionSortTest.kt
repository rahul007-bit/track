package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.LinkKinds
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransactionSortTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    private fun ms(
        year: Int,
        month: Int,
        day: Int,
        hour: Int = 12,
        minute: Int = 0,
    ): Long = LocalDateTime.of(year, month, day, hour, minute)
        .atZone(zone)
        .toInstant()
        .toEpochMilli()

    private fun tx(
        id: Long,
        dateMs: Long,
        amountPaise: Long = 10_000L,
        smsTimeMs: Long = 0L,
        transactionType: String? = "upi",
        transactionCategory: String? = null,
        linkKind: String? = null,
        linkedTxnId: Long? = null,
        isIncome: Boolean = false,
        excludeFromExpense: Boolean = false,
        pos: String? = "Synthetic Merchant $id",
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-sort-$id",
        sender = "AD-SYNTHETIC",
        body = "Synthetic sort SMS $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = smsTimeMs,
        pos = pos,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-sort",
        entry = "Synthetic Bank",
        linkKind = linkKind,
        linkedTxnId = linkedTxnId,
        isIncome = isIncome,
        excludeFromExpense = excludeFromExpense,
    )

    private fun childrenOf(items: List<TransactionEntity>): Map<Long, List<TransactionEntity>> =
        items.filter { it.linkedTxnId != null }.groupBy { it.linkedTxnId!! }

    @Test
    fun `newest first orders by day, then effective time, then id descending`() {
        val transactions = listOf(
            tx(1, ms(2026, 12, 12, 10)),
            tx(2, ms(2026, 12, 12, 12)),
            tx(3, ms(2026, 12, 13, 9)),
            tx(4, ms(2026, 12, 13, 9)),
            tx(5, ms(2026, 12, 12, 9), smsTimeMs = ms(2026, 12, 12, 15)),
        )

        assertEquals(
            listOf(4L, 3L, 5L, 2L, 1L),
            sortTransactions(transactions, TransactionSort.NEWEST_FIRST, zone).map { it.id },
        )
    }

    @Test
    fun `oldest first orders by day, then effective time, then id ascending`() {
        val transactions = listOf(
            tx(1, ms(2026, 12, 12, 10)),
            tx(2, ms(2026, 12, 12, 12)),
            tx(3, ms(2026, 12, 13, 9)),
            tx(4, ms(2026, 12, 13, 9)),
            tx(5, ms(2026, 12, 12, 9), smsTimeMs = ms(2026, 12, 12, 15)),
        )

        assertEquals(
            listOf(1L, 2L, 5L, 3L, 4L),
            sortTransactions(transactions, TransactionSort.OLDEST_FIRST, zone).map { it.id },
        )
    }

    @Test
    fun `oldest first keeps day groups ascending with rows ascending inside each day`() {
        val transactions = listOf(
            tx(1, ms(2026, 12, 19, 10)),
            tx(2, ms(2026, 12, 19, 18)),
            tx(3, ms(2026, 12, 20, 9)),
            tx(4, ms(2026, 12, 20, 9)),
            tx(5, ms(2026, 12, 18, 23)),
        )
        val sorted = sortTransactions(transactions, TransactionSort.OLDEST_FIRST, zone)
        val groups = groupTransactionsByDay(
            transactions = sorted,
            zone = zone,
            daysAscending = true,
        )

        assertEquals(
            listOf(LocalDate.of(2026, 12, 18), LocalDate.of(2026, 12, 19), LocalDate.of(2026, 12, 20)),
            groups.map { it.date },
        )
        assertEquals(listOf(5L), groups[0].transactions.map { it.id })
        assertEquals(listOf(1L, 2L), groups[1].transactions.map { it.id })
        assertEquals(listOf(3L, 4L), groups[2].transactions.map { it.id })
    }

    @Test
    fun `newest and oldest keep day groups while spending sorts do not`() {
        assertTrue(TransactionSort.NEWEST_FIRST.groupsByDay)
        assertTrue(TransactionSort.OLDEST_FIRST.groupsByDay)
        assertFalse(TransactionSort.HIGHEST_SPEND.groupsByDay)
        assertFalse(TransactionSort.LOWEST_SPEND.groupsByDay)
        assertFalse(TransactionSort.TOP_SPENDING_WEEKS.groupsByDay)
        assertTrue(TransactionSort.HIGHEST_SPEND.spendsOnly)
        assertTrue(TransactionSort.LOWEST_SPEND.spendsOnly)
        assertTrue(TransactionSort.TOP_SPENDING_WEEKS.spendsOnly)
        assertFalse(TransactionSort.NEWEST_FIRST.spendsOnly)
    }

    @Test
    fun `spending membership keeps only counted spend rows`() {
        val items = listOf(
            tx(1, ms(2026, 12, 15), amountPaise = 10_000L),
            tx(2, ms(2026, 12, 15), amountPaise = 50_000L, transactionType = "upi_credit", isIncome = true),
            tx(3, ms(2026, 12, 15), amountPaise = 20_000L, transactionType = "upi_credit"),
            tx(4, ms(2026, 12, 15), amountPaise = 30_000L, transactionType = "internal_transfer"),
            tx(5, ms(2026, 12, 15), amountPaise = 40_000L, transactionType = "card_bill_payment"),
            tx(6, ms(2026, 12, 15), amountPaise = 25_000L, excludeFromExpense = true),
            tx(7, ms(2026, 12, 15), amountPaise = 15_000L, transactionCategory = "unconfirmed"),
            tx(8, ms(2026, 12, 15), amountPaise = 20_000L),
            tx(9, ms(2026, 12, 15), amountPaise = 20_000L, linkKind = LinkKinds.PASS_THROUGH, linkedTxnId = 8L),
            tx(10, ms(2026, 12, 15), amountPaise = 50_000L, linkKind = LinkKinds.DUPLICATE_NOTICE),
            tx(11, ms(2026, 12, 15), amountPaise = 60_000L),
            tx(
                12,
                ms(2026, 12, 15),
                amountPaise = 20_000L,
                transactionType = "upi_credit",
                transactionCategory = "refund",
                linkKind = LinkKinds.REFUND,
                linkedTxnId = 11L,
            ),
            tx(13, ms(2026, 12, 14), amountPaise = 30_000L),
            tx(14, ms(2026, 12, 15), amountPaise = 5_000L, transactionType = "upi_credit", transactionCategory = "refund"),
        )
        val children = childrenOf(items)

        val highest = rankedSpendingTransactions(items, children, TransactionSort.HIGHEST_SPEND, zone)
        assertEquals(listOf(11L, 13L, 1L), highest.map { it.row.tx.id })
        assertEquals(listOf(40_000L, 30_000L, 10_000L), highest.map { it.row.countedPaise })
        assertEquals(listOf(1, 2, 3), highest.map { it.rank })

        val lowest = rankedSpendingTransactions(items, children, TransactionSort.LOWEST_SPEND, zone)
        assertEquals(listOf(1L, 13L, 11L), lowest.map { it.row.tx.id })
    }

    @Test
    fun `ranking breaks counted amount ties newest first then id`() {
        val transactions = listOf(
            tx(1, ms(2026, 12, 12, 10), amountPaise = 50_000L),
            tx(2, ms(2026, 12, 13, 10), amountPaise = 50_000L),
            tx(3, ms(2026, 12, 13, 10), amountPaise = 50_000L),
            tx(4, ms(2026, 12, 11, 12), amountPaise = 80_000L),
            tx(5, ms(2026, 12, 14, 12), amountPaise = 10_000L),
        )

        val highest = rankedSpendingTransactions(transactions, emptyMap(), TransactionSort.HIGHEST_SPEND, zone)
        assertEquals(listOf(4L, 3L, 2L, 1L, 5L), highest.map { it.row.tx.id })
        assertEquals(listOf(1, 2, 3, 4, 5), highest.map { it.rank })

        val lowest = rankedSpendingTransactions(transactions, emptyMap(), TransactionSort.LOWEST_SPEND, zone)
        assertEquals(listOf(5L, 3L, 2L, 1L, 4L), lowest.map { it.row.tx.id })
        assertEquals(listOf(1, 2, 3, 4, 5), lowest.map { it.rank })
    }

    @Test
    fun `ranking uses net counted amount after linked refunds`() {
        val parent = tx(1, ms(2026, 12, 10, 10), amountPaise = 70_000L)
        val refund = tx(
            2,
            ms(2026, 12, 10, 11),
            amountPaise = 40_000L,
            transactionType = "upi_credit",
            transactionCategory = "refund",
            linkKind = LinkKinds.REFUND,
            linkedTxnId = parent.id,
        )
        val other = tx(3, ms(2026, 12, 10, 10), amountPaise = 50_000L)
        val items = listOf(parent, refund, other)

        val highest = rankedSpendingTransactions(items, childrenOf(items), TransactionSort.HIGHEST_SPEND, zone)
        assertEquals(listOf(3L, 1L), highest.map { it.row.tx.id })
        assertEquals(listOf(50_000L, 30_000L), highest.map { it.row.countedPaise })
    }

    @Test
    fun `week boundaries run Monday to Sunday in the app zone`() {
        val transactions = listOf(
            tx(1, ms(2026, 12, 13, 23, 30), amountPaise = 10_000L),
            tx(2, ms(2026, 12, 14, 0, 30), amountPaise = 20_000L),
            tx(3, ms(2026, 12, 20, 23, 30), amountPaise = 30_000L),
            tx(4, ms(2026, 12, 21, 0, 15), amountPaise = 40_000L),
            tx(5, ms(2026, 12, 6, 23, 0), amountPaise = 5_000L),
        )

        val weeks = spendingWeeks(transactions, zone = zone)

        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 14),
                LocalDate.of(2026, 12, 21),
                LocalDate.of(2026, 12, 7),
                LocalDate.of(2026, 11, 30),
            ),
            weeks.map { it.weekStart },
        )
        assertEquals(listOf(1, 2, 3, 4), weeks.map { it.rank })
        assertEquals(listOf(50_000L, 40_000L, 10_000L, 5_000L), weeks.map { it.totalPaise })
        assertEquals(listOf(3L, 2L), weeks.first().rows.map { it.tx.id })
    }

    @Test
    fun `month and custom period clip week ranges and totals`() {
        val today = LocalDate.of(2026, 12, 20)
        val items = listOf(
            tx(1, ms(2026, 11, 30, 10), amountPaise = 100_000L),
            tx(2, ms(2026, 12, 1, 0, 30), amountPaise = 20_000L),
            tx(3, ms(2026, 12, 6, 23), amountPaise = 30_000L),
            tx(4, ms(2026, 12, 7, 0, 15), amountPaise = 60_000L),
            tx(5, ms(2026, 12, 31, 23), amountPaise = 40_000L),
            tx(6, ms(2027, 1, 1, 0, 15), amountPaise = 50_000L),
            tx(7, ms(2026, 12, 14, 12), amountPaise = 15_000L),
            tx(8, ms(2026, 12, 17, 12), amountPaise = 25_000L),
        )
        val monthBounds = spendingPeriodBounds(
            activeMonth = YearMonth.of(2026, 12),
            showAllMonths = false,
            dateFilter = DateFilter.None,
            today = today,
            zone = zone,
        )
        assertEquals(LocalDate.of(2026, 12, 1), monthBounds.start)
        assertEquals(LocalDate.of(2026, 12, 31), monthBounds.end)

        val monthWeeks = spendingWeeks(items, periodStart = monthBounds.start, periodEnd = monthBounds.end, zone = zone)
        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 7),
                LocalDate.of(2026, 11, 30),
                LocalDate.of(2026, 12, 28),
                LocalDate.of(2026, 12, 14),
            ),
            monthWeeks.map { it.weekStart },
        )
        assertEquals(listOf(1, 2, 3, 4), monthWeeks.map { it.rank })
        assertEquals(listOf(60_000L, 50_000L, 40_000L, 40_000L), monthWeeks.map { it.totalPaise })
        val clippedMonthWeek = monthWeeks.first { it.weekStart == LocalDate.of(2026, 11, 30) }
        assertEquals(LocalDate.of(2026, 12, 1), clippedMonthWeek.rangeStart)
        assertEquals(LocalDate.of(2026, 12, 6), clippedMonthWeek.rangeEnd)
        assertEquals("1 – 6 Dec", formatSpendingWeekRange(clippedMonthWeek.rangeStart, clippedMonthWeek.rangeEnd, 2026))
        assertEquals(listOf(3L, 2L), clippedMonthWeek.rows.map { it.tx.id })
        val clippedLastWeek = monthWeeks.first { it.weekStart == LocalDate.of(2026, 12, 28) }
        assertEquals(LocalDate.of(2026, 12, 31), clippedLastWeek.rangeEnd)
        assertEquals("28 – 31 Dec", formatSpendingWeekRange(clippedLastWeek.rangeStart, clippedLastWeek.rangeEnd, 2026))

        val customStartMs = ms(2026, 12, 3, 0, 0)
        val customEndMs = ms(2026, 12, 16, 23, 59)
        val customBounds = spendingPeriodBounds(
            activeMonth = YearMonth.of(2026, 12),
            showAllMonths = false,
            dateFilter = DateFilter.Custom(customStartMs, customEndMs),
            today = today,
            zone = zone,
        )
        assertEquals(LocalDate.of(2026, 12, 3), customBounds.start)
        assertEquals(LocalDate.of(2026, 12, 16), customBounds.end)

        val customWeeks = spendingWeeks(items, periodStart = customBounds.start, periodEnd = customBounds.end, zone = zone)
        assertEquals(
            listOf(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 14)),
            customWeeks.map { it.weekStart },
        )
        assertEquals(listOf(60_000L, 30_000L, 15_000L), customWeeks.map { it.totalPaise })
        val firstCustom = customWeeks.first { it.weekStart == LocalDate.of(2026, 11, 30) }
        assertEquals(LocalDate.of(2026, 12, 3), firstCustom.rangeStart)
        assertEquals(LocalDate.of(2026, 12, 6), firstCustom.rangeEnd)
        assertEquals("3 – 6 Dec", formatSpendingWeekRange(firstCustom.rangeStart, firstCustom.rangeEnd, 2026))
        assertEquals(listOf(3L), firstCustom.rows.map { it.tx.id })
        val lastCustom = customWeeks.first { it.weekStart == LocalDate.of(2026, 12, 14) }
        assertEquals(LocalDate.of(2026, 12, 16), lastCustom.rangeEnd)

        assertNull(spendingPeriodBounds(
            activeMonth = YearMonth.of(2026, 12),
            showAllMonths = true,
            dateFilter = DateFilter.None,
            today = today,
            zone = zone,
        ).start)
        assertEquals(
            LocalDate.of(2026, 12, 13),
            spendingPeriodBounds(
                activeMonth = YearMonth.of(2026, 12),
                showAllMonths = false,
                dateFilter = DateFilter.Last7Days,
                today = today,
                zone = zone,
            ).start,
        )
        assertEquals(
            LocalDate.of(2026, 11, 20),
            spendingPeriodBounds(
                activeMonth = YearMonth.of(2026, 12),
                showAllMonths = false,
                dateFilter = DateFilter.Last30Days,
                today = today,
                zone = zone,
            ).start,
        )
    }

    @Test
    fun `week date labels include months and years where needed`() {
        val sameMonth = LocalDate.of(2026, 12, 14) to LocalDate.of(2026, 12, 20)
        val acrossMonths = LocalDate.of(2026, 11, 28) to LocalDate.of(2026, 12, 4)
        val acrossYears = LocalDate.of(2025, 12, 29) to LocalDate.of(2026, 1, 4)
        val olderYear = LocalDate.of(2025, 12, 8) to LocalDate.of(2025, 12, 14)

        assertEquals("14 – 20 Dec", formatSpendingWeekRange(sameMonth.first, sameMonth.second, 2026))
        assertEquals("28 Nov – 4 Dec", formatSpendingWeekRange(acrossMonths.first, acrossMonths.second, 2026))
        assertEquals(
            "29 Dec 2025 – 4 Jan 2026",
            formatSpendingWeekRange(acrossYears.first, acrossYears.second, 2026),
        )
        assertEquals("8 – 14 Dec 2025", formatSpendingWeekRange(olderYear.first, olderYear.second, 2026))
        assertEquals("14 Dec", formatSpendingWeekRange(sameMonth.first, sameMonth.first, 2026))

        assertEquals(
            "14 to 20 December",
            formatSpendingWeekAccessibilityRange(sameMonth.first, sameMonth.second, 2026),
        )
        assertEquals(
            "29 December 2025 to 4 January 2026",
            formatSpendingWeekAccessibilityRange(acrossYears.first, acrossYears.second, 2026),
        )
        assertEquals(
            "Number 1, 14 to 20 December, 15,000 rupees",
            spendingWeekContentDescription(
                rank = 1,
                start = sameMonth.first,
                end = sameMonth.second,
                totalPaise = 1_500_000L,
                amountsHidden = false,
                currentYear = 2026,
            ),
        )
        assertEquals(
            "Number 1, 14 to 20 December, amount hidden",
            spendingWeekContentDescription(
                rank = 1,
                start = sameMonth.first,
                end = sameMonth.second,
                totalPaise = 1_500_000L,
                amountsHidden = true,
                currentYear = 2026,
            ),
        )

        val yearWeek = spendingWeeks(
            listOf(
                tx(1, ms(2025, 12, 30), amountPaise = 20_000L),
                tx(2, ms(2026, 1, 2), amountPaise = 30_000L),
            ),
            zone = zone,
        )
        assertEquals(1, yearWeek.size)
        assertEquals(LocalDate.of(2025, 12, 29), yearWeek.single().weekStart)
        assertEquals(LocalDate.of(2025, 12, 29), yearWeek.single().rangeStart)
        assertEquals(LocalDate.of(2026, 1, 4), yearWeek.single().rangeEnd)
        assertEquals(50_000L, yearWeek.single().totalPaise)
        assertEquals(
            "29 Dec 2025 – 4 Jan 2026",
            formatSpendingWeekRange(yearWeek.single().rangeStart, yearWeek.single().rangeEnd, 2026),
        )
    }

    @Test
    fun `week totals add up to page Spends with linked refunds netted`() {
        val items = listOf(
            tx(1, ms(2026, 12, 1), amountPaise = 100_000L),
            tx(2, ms(2026, 12, 2), amountPaise = 60_000L),
            tx(
                3,
                ms(2026, 12, 3),
                amountPaise = 20_000L,
                transactionType = "upi_credit",
                transactionCategory = "refund",
                linkKind = LinkKinds.REFUND,
                linkedTxnId = 2L,
            ),
            tx(4, ms(2026, 12, 4), amountPaise = 80_000L, transactionType = "upi_credit", isIncome = true),
            tx(5, ms(2026, 12, 5), amountPaise = 50_000L, transactionType = "internal_transfer"),
            tx(6, ms(2026, 12, 6), amountPaise = 25_000L, excludeFromExpense = true),
            tx(7, ms(2026, 12, 7), amountPaise = 30_000L),
            tx(8, ms(2026, 12, 7), amountPaise = 30_000L, linkKind = LinkKinds.PASS_THROUGH, linkedTxnId = 7L),
        )
        val children = childrenOf(items)
        val summary = summarizeTransactionsBreakdown(items, children).summary
        val weeks = spendingWeeks(
            items,
            children,
            periodStart = LocalDate.of(2026, 12, 1),
            periodEnd = LocalDate.of(2026, 12, 31),
            zone = zone,
        )

        assertEquals(140_000L, summary.spendsPaise)
        assertEquals(summary.spendsPaise, weeks.sumOf { it.totalPaise })
        val countedRows = weeks.flatMap { it.rows }
        assertEquals(summary.spendsPaise, countedRows.sumOf { it.countedPaise })
        assertEquals(160_000L, countedRows.sumOf { it.tx.amountPaise })
        assertEquals(140_000L, countedRows.sumOf { it.countedPaise })
        assertEquals(listOf(1L, 2L), weeks.single().rows.map { it.tx.id })
        assertEquals(listOf(100_000L, 40_000L), weeks.single().rows.map { it.countedPaise })
    }

    @Test
    fun `unlinked refund credits reduce page Spends but are not spending rows`() {
        val items = listOf(
            tx(1, ms(2026, 12, 1), amountPaise = 100_000L),
            tx(2, ms(2026, 12, 2), amountPaise = 10_000L, transactionType = "upi_credit", transactionCategory = "refund"),
        )
        val children = childrenOf(items)
        val summary = summarizeTransactionsBreakdown(items, children).summary
        val weeks = spendingWeeks(
            items,
            children,
            periodStart = LocalDate.of(2026, 12, 1),
            periodEnd = LocalDate.of(2026, 12, 31),
            zone = zone,
        )

        assertEquals(90_000L, summary.spendsPaise)
        assertEquals(listOf(1L), weeks.single().rows.map { it.tx.id })
        assertEquals(100_000L, weeks.sumOf { it.totalPaise })
    }

    @Test
    fun `paging keeps week totals and ranks computed from all rows`() {
        val items = listOf(
            tx(1, ms(2026, 12, 14), amountPaise = 50_000L),
            tx(2, ms(2026, 12, 15), amountPaise = 30_000L),
            tx(3, ms(2026, 12, 16), amountPaise = 10_000L),
            tx(4, ms(2026, 12, 7), amountPaise = 80_000L),
            tx(5, ms(2026, 12, 8), amountPaise = 5_000L),
            tx(6, ms(2026, 12, 1), amountPaise = 20_000L),
        )
        val weeks = spendingWeeks(items, zone = zone)
        assertEquals(listOf(90_000L, 85_000L, 20_000L), weeks.map { it.totalPaise })
        assertEquals(listOf(1, 2, 3), weeks.map { it.rank })

        val firstTwoRows = renderSpendingWeeks(weeks, rowLimit = 2)
        assertEquals(1, firstTwoRows.size)
        assertEquals(1, firstTwoRows.single().week.rank)
        assertEquals(90_000L, firstTwoRows.single().week.totalPaise)
        assertEquals(listOf(1L, 2L), firstTwoRows.single().rows.map { it.tx.id })

        val firstFourRows = renderSpendingWeeks(weeks, rowLimit = 4)
        assertEquals(listOf(1, 2), firstFourRows.map { it.week.rank })
        assertEquals(listOf(90_000L, 85_000L), firstFourRows.map { it.week.totalPaise })
        assertEquals(listOf(1L, 2L, 3L), firstFourRows[0].rows.map { it.tx.id })
        assertEquals(listOf(4L), firstFourRows[1].rows.map { it.tx.id })
        assertTrue(renderSpendingWeeks(weeks, rowLimit = 0).isEmpty())

        val ranked = rankedSpendingTransactions(items, emptyMap(), TransactionSort.HIGHEST_SPEND, zone)
        assertEquals(listOf(1, 2, 3, 4, 5, 6), ranked.map { it.rank })
    }

    @Test
    fun `spending sort tab clash resolves both ways without hiding spends`() {
        assertEquals(TxFilter.ALL, typeFilterAfterSortChoice(TxFilter.CREDITS, TransactionSort.HIGHEST_SPEND))
        assertEquals(TxFilter.ALL, typeFilterAfterSortChoice(TxFilter.INCOME, TransactionSort.TOP_SPENDING_WEEKS))
        assertEquals(TxFilter.ALL, typeFilterAfterSortChoice(TxFilter.TRANSFERS, TransactionSort.LOWEST_SPEND))
        assertEquals(TxFilter.ALL, typeFilterAfterSortChoice(TxFilter.BILLS, TransactionSort.HIGHEST_SPEND))
        assertEquals(TxFilter.SPENDS, typeFilterAfterSortChoice(TxFilter.SPENDS, TransactionSort.HIGHEST_SPEND))
        assertEquals(TxFilter.ALL, typeFilterAfterSortChoice(TxFilter.ALL, TransactionSort.TOP_SPENDING_WEEKS))
        assertEquals(TxFilter.CREDITS, typeFilterAfterSortChoice(TxFilter.CREDITS, TransactionSort.NEWEST_FIRST))
        assertEquals(TxFilter.CREDITS, typeFilterAfterSortChoice(TxFilter.CREDITS, TransactionSort.OLDEST_FIRST))

        assertEquals(TransactionSort.NEWEST_FIRST, sortAfterTypeFilterChoice(TransactionSort.HIGHEST_SPEND, TxFilter.CREDITS))
        assertEquals(TransactionSort.NEWEST_FIRST, sortAfterTypeFilterChoice(TransactionSort.TOP_SPENDING_WEEKS, TxFilter.INCOME))
        assertEquals(TransactionSort.NEWEST_FIRST, sortAfterTypeFilterChoice(TransactionSort.LOWEST_SPEND, TxFilter.BILLS))
        assertEquals(TransactionSort.LOWEST_SPEND, sortAfterTypeFilterChoice(TransactionSort.LOWEST_SPEND, TxFilter.ALL))
        assertEquals(TransactionSort.LOWEST_SPEND, sortAfterTypeFilterChoice(TransactionSort.LOWEST_SPEND, TxFilter.SPENDS))
        assertEquals(TransactionSort.NEWEST_FIRST, sortAfterTypeFilterChoice(TransactionSort.NEWEST_FIRST, TxFilter.CREDITS))

        val items = listOf(
            tx(1, ms(2026, 12, 15), amountPaise = 30_000L),
            tx(2, ms(2026, 12, 15), amountPaise = 10_000L, transactionType = "upi_credit"),
        )
        val effectiveFilter = typeFilterAfterSortChoice(TxFilter.CREDITS, TransactionSort.HIGHEST_SPEND)
        val filtered = categorySearchAndTypeFilteredTransactions(
            transactions = items,
            selectedTypeFilter = effectiveFilter,
            zone = zone,
        )
        val ranked = rankedSpendingTransactions(filtered, emptyMap(), TransactionSort.HIGHEST_SPEND, zone)
        assertEquals(listOf(1L), ranked.map { it.row.tx.id })
    }

    @Test
    fun `old saved sort names restore safely`() {
        assertEquals(TransactionSort.HIGHEST_SPEND, transactionSortFromSavedName("BIGGEST_FIRST"))
        assertEquals(TransactionSort.LOWEST_SPEND, transactionSortFromSavedName("SMALLEST_FIRST"))
        assertEquals(TransactionSort.TOP_SPENDING_WEEKS, transactionSortFromSavedName("TOP_SPENDING_WEEKS"))
        assertEquals(TransactionSort.NEWEST_FIRST, transactionSortFromSavedName("OLD_FUTURE_NAME"))
        assertEquals(TransactionSort.NEWEST_FIRST, transactionSortFromSavedName(null))
    }

    @Test
    fun `spending sort applies on top of date and category filters`() {
        val today = LocalDate.of(2026, 12, 20)
        val items = listOf(
            tx(1, ms(2026, 12, 19, 10), amountPaise = 40_000L, pos = "Synthetic Cafe"),
            tx(2, ms(2026, 12, 15, 10), amountPaise = 90_000L, pos = "Synthetic Cafe"),
            tx(3, ms(2026, 12, 12, 10), amountPaise = 500_000L, pos = "Synthetic Cafe"),
            tx(4, ms(2026, 12, 10, 10), amountPaise = 700_000L, pos = "Synthetic Cafe"),
            tx(5, ms(2026, 12, 16, 10), amountPaise = 800_000L, transactionType = "upi_credit"),
        )
        val dateFiltered = dateAndAccountFilteredTransactions(
            transactions = items,
            activeMonth = YearMonth.of(2026, 12),
            dateFilter = DateFilter.Last7Days,
            showAllMonths = false,
            zone = zone,
            today = today,
        )
        val filtered = categorySearchAndTypeFilteredTransactions(
            transactions = dateFiltered,
            selectedCategory = "Uncategorized",
            zone = zone,
        )
        val ranked = rankedSpendingTransactions(filtered, emptyMap(), TransactionSort.HIGHEST_SPEND, zone)
        assertEquals(listOf(2L, 1L), ranked.map { it.row.tx.id })
        assertEquals(listOf(1, 2), ranked.map { it.rank })
    }
}
