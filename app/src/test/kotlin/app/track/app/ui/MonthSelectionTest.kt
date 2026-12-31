package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.LinkKinds
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MonthSelectionTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val november = YearMonth.of(2026, 11)
    private val december = YearMonth.of(2026, 12)
    private val january = YearMonth.of(2027, 1)

    private fun ms(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        dateMs: Long,
        amountPaise: Long = 10_000L,
        smsType: String = "transaction",
        transactionCategory: String? = null,
        transactionType: String? = "upi",
        linkKind: String? = null,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-month-$id",
        sender = "AD-SYNTHETIC",
        body = "Synthetic month selection SMS $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        pos = "Synthetic Merchant $id",
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-month",
        entry = "Synthetic Bank",
        linkKind = linkKind,
        smsType = smsType,
    )

    @Test
    fun `future month with only an upcoming alert is not listed and default stays current month`() {
        val transactions = listOf(
            tx(1, ms(2026, 12, 5), amountPaise = 25_000L),
            tx(2, ms(2027, 1, 10), amountPaise = 90_000L, transactionCategory = "upcoming"),
        )

        val bars = monthSpendBars(transactions, zone = zone, currentMonth = december)

        assertEquals(listOf(MonthSpendBar(december, 25_000L)), bars)
        assertEquals(december, defaultSelectedMonth(bars, december))
        assertEquals(december, resolveActiveMonth(bars, january, december))
    }

    @Test
    fun `future statement alert alone does not create a month and empty ledger keeps current month`() {
        val transactions = listOf(
            tx(1, ms(2027, 1, 2), amountPaise = 90_000L, smsType = "statement", transactionType = "credit_card"),
        )

        val bars = monthSpendBars(transactions, zone = zone, currentMonth = december)

        assertEquals(listOf(MonthSpendBar(december, 0L)), bars)
        assertEquals(december, defaultSelectedMonth(bars, december))
        assertTrue(bars.none { it.month == january })
    }

    @Test
    fun `future month with a real transaction is listed but default stays current month`() {
        val transactions = listOf(
            tx(1, ms(2026, 12, 5), amountPaise = 25_000L),
            tx(2, ms(2027, 1, 10), amountPaise = 40_000L),
        )

        val bars = monthSpendBars(transactions, zone = zone, currentMonth = december)

        assertEquals(
            listOf(
                MonthSpendBar(december, 25_000L),
                MonthSpendBar(january, 40_000L),
            ),
            bars,
        )
        assertEquals(december, defaultSelectedMonth(bars, december))
        assertEquals(december, resolveActiveMonth(bars, december, december))
        assertEquals(january, resolveActiveMonth(bars, january, december))
    }

    @Test
    fun `default picks the latest earlier real month when current month has none`() {
        val transactions = listOf(
            tx(1, ms(2026, 11, 20), amountPaise = 15_000L),
            tx(2, ms(2027, 1, 10), amountPaise = 90_000L, transactionCategory = "upcoming"),
        )

        val bars = monthSpendBars(transactions, zone = zone, currentMonth = december)

        assertEquals(listOf(MonthSpendBar(november, 15_000L)), bars)
        assertEquals(november, defaultSelectedMonth(bars, december))
        assertEquals(november, resolveActiveMonth(bars, december, december))
    }

    @Test
    fun `only future real months listed still default to current month`() {
        val bars = listOf(MonthSpendBar(january, 40_000L))

        assertEquals(december, defaultSelectedMonth(bars, december))
        assertEquals(december, resolveActiveMonth(bars, december, december))
        assertEquals(january, resolveActiveMonth(bars, january, december))
    }

    @Test
    fun `duplicate notice rows are alerts and do not add a month`() {
        val transactions = listOf(
            tx(1, ms(2026, 12, 5), amountPaise = 25_000L),
            tx(2, ms(2027, 1, 10), linkKind = LinkKinds.DUPLICATE_NOTICE),
        )

        val bars = monthSpendBars(transactions, zone = zone, currentMonth = december)

        assertEquals(listOf(MonthSpendBar(december, 25_000L)), bars)
        assertTrue(isAlertOnlyTransaction(transactions[1]))
        assertFalse(isAlertOnlyTransaction(transactions[0]))
    }
}
