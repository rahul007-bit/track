package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.LinkKinds
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TransactionsDayGroupsTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    private fun ms(
        year: Int,
        month: Int,
        day: Int,
        hour: Int = 12,
        minute: Int = 0,
        second: Int = 0,
    ): Long = LocalDateTime.of(year, month, day, hour, minute, second)
        .atZone(zone)
        .toInstant()
        .toEpochMilli()

    private fun tx(
        id: Long,
        dateMs: Long,
        amountPaise: Long = 10_000L,
        transactionType: String? = "upi",
        transactionCategory: String? = null,
        linkKind: String? = null,
        linkedTxnId: Long? = null,
        isIncome: Boolean = false,
        excludeFromExpense: Boolean = false,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-day-group-$id",
        sender = "AD-SYNTHETIC",
        body = "Synthetic day grouping SMS $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        pos = "Synthetic Merchant $id",
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-day-group",
        entry = "Synthetic Bank",
        linkKind = linkKind,
        linkedTxnId = linkedTxnId,
        isIncome = isIncome,
        excludeFromExpense = excludeFromExpense,
    )

    @Test
    fun `groups rows by calendar day in the app zone with newest day first`() {
        val transactions = listOf(
            tx(4, ms(2026, 12, 21, 0, 15)),
            tx(3, ms(2026, 12, 20, 23, 59, 59)),
            tx(2, ms(2026, 12, 20, 0, 0)),
            tx(1, ms(2026, 12, 19, 23, 59, 59)),
        )

        val groups = groupTransactionsByDay(transactions, zone = zone)

        assertEquals(
            listOf(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 19)),
            groups.map { it.date },
        )
        assertEquals(listOf(4L), groups[0].transactions.map { it.id })
        assertEquals(listOf(3L, 2L), groups[1].transactions.map { it.id })
        assertEquals(listOf(1L), groups[2].transactions.map { it.id })
        assertEquals(10_000L, groups[0].spendsPaise)
        assertEquals(20_000L, groups[1].spendsPaise)
        assertEquals(10_000L, groups[2].spendsPaise)
    }

    @Test
    fun `day header labels use today, yesterday, weekday and year rules`() {
        val today = LocalDate.of(2026, 12, 21)

        assertEquals("Today", formatDayHeaderLabel(today, today))
        assertEquals("Yesterday", formatDayHeaderLabel(LocalDate.of(2026, 12, 20), today))
        assertEquals("Mon, 14 Dec", formatDayHeaderLabel(LocalDate.of(2026, 12, 14), today))
        assertEquals("Sun, 14 Dec 2025", formatDayHeaderLabel(LocalDate.of(2025, 12, 14), today))
        assertEquals("Mon, 4 Jan 2027", formatDayHeaderLabel(LocalDate.of(2027, 1, 4), today))
    }

    @Test
    fun `day totals follow month summary rules for refunds, excluded rows and income`() {
        val dayMs = ms(2026, 12, 14)
        val linkedRefund = tx(
            id = 2,
            dateMs = dayMs,
            amountPaise = 12_000L,
            transactionType = "upi_credit",
            transactionCategory = "refund",
            linkKind = LinkKinds.REFUND,
            linkedTxnId = 1L,
        )
        val items = listOf(
            tx(1, dayMs, amountPaise = 50_000L),
            linkedRefund,
            tx(3, dayMs, amountPaise = 20_000L, transactionType = "debit_card"),
            tx(4, dayMs, amountPaise = 5_000L, transactionType = "credit", transactionCategory = "refund"),
            tx(5, dayMs, amountPaise = 9_000L, excludeFromExpense = true),
            tx(6, dayMs, amountPaise = 7_000L, transactionCategory = "unconfirmed"),
            tx(7, dayMs, amountPaise = 100_000L, transactionType = "credit", isIncome = true),
            tx(8, dayMs, amountPaise = 25_000L, transactionType = "upi_credit"),
        )
        val linkedChildren = mapOf(1L to listOf(linkedRefund))

        val groups = groupTransactionsByDay(items, linkedChildrenByParentId = linkedChildren, zone = zone)
        val monthSummary = summarizeTransactions(items, linkedChildrenByParentId = linkedChildren)

        assertEquals(1, groups.size)
        val group = groups.single()
        assertEquals(53_000L, group.spendsPaise)
        assertEquals(53_000L, monthSummary.spendsPaise)
        assertEquals(125_000L, group.inflowPaise)
        assertEquals(monthSummary.incomePaise + monthSummary.creditsPaise, group.inflowPaise)
        assertEquals(items.map { it.id }, group.transactions.map { it.id })
    }

    @Test
    fun `duplicate notices are hidden from groups and totals`() {
        val transactions = listOf(
            tx(1, ms(2026, 12, 15), amountPaise = 15_000L),
            tx(2, ms(2026, 12, 15), amountPaise = 99_000L, linkKind = LinkKinds.DUPLICATE_NOTICE),
            tx(3, ms(2026, 12, 16), amountPaise = 40_000L, linkKind = LinkKinds.DUPLICATE_NOTICE),
        )

        val groups = groupTransactionsByDay(transactions, zone = zone)

        assertEquals(listOf(LocalDate.of(2026, 12, 15)), groups.map { it.date })
        val group = groups.single()
        assertEquals(listOf(1L), group.transactions.map { it.id })
        assertEquals(15_000L, group.spendsPaise)
        assertEquals(0L, group.inflowPaise)
    }

    @Test
    fun `a day with only transfers keeps its rows with zero spends and inflow`() {
        val transactions = listOf(
            tx(1, ms(2026, 12, 17), amountPaise = 30_000L, transactionType = "internal_transfer"),
        )

        val groups = groupTransactionsByDay(transactions, zone = zone)

        assertEquals(1, groups.size)
        assertEquals(listOf(1L), groups.single().transactions.map { it.id })
        assertEquals(0L, groups.single().spendsPaise)
        assertEquals(0L, groups.single().inflowPaise)
        assertTrue(groups.single().transactions.isNotEmpty())
    }
}
