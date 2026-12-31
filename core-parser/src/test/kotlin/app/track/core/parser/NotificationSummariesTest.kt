package app.track.core.parser

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotificationSummariesTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        LocalDate.of(year, month, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun dailySummaryNetsRefundsAndExcludesTransfersAndStatements() {
        val day = LocalDate.of(2026, 12, 7)
        val prevDay = LocalDate.of(2026, 12, 6)
        val txns = listOf(
            SummaryTxn(id = 1, amountPaise = 45_000, dateMs = ms(2026, 12, 7, 9, 0), pos = "Merchant A", transactionType = "upi"),
            SummaryTxn(id = 2, amountPaise = 20_000, dateMs = ms(2026, 12, 7, 13, 0), pos = "Merchant B", transactionType = "credit_card"),
            // Linked partial refund reduces Merchant A to 35_000
            SummaryTxn(id = 3, amountPaise = 10_000, dateMs = ms(2026, 12, 7, 15, 0), transactionType = "credit", transactionCategory = "refund", linkedTxnId = 1, linkKind = LinkKinds.REFUND),
            // Self transfer & statement & duplicate excluded
            SummaryTxn(id = 4, amountPaise = 500_000, dateMs = ms(2026, 12, 7, 16, 0), transactionType = "upi", category = Categories.SELF_TRANSFER, linkKind = LinkKinds.SELF_TRANSFER),
            SummaryTxn(id = 5, amountPaise = 100_000, dateMs = ms(2026, 12, 7, 17, 0), smsType = "statement", pos = "Synthetic Utility"),
            SummaryTxn(id = 6, amountPaise = 45_000, dateMs = ms(2026, 12, 7, 18, 0), pos = "Merchant A", transactionType = "upi", linkKind = LinkKinds.DUPLICATE_NOTICE),
            // Prior day ignored
            SummaryTxn(id = 7, amountPaise = 99_900, dateMs = ms(2026, 12, 6, 20, 0), pos = "Prior Merchant", transactionType = "upi"),
        )

        val summary = NotificationSummaries.dailySummary(txns, day, zone)

        assertEquals(day, summary.day)
        assertEquals(55_000L, summary.spentPaise)
        assertEquals(2, summary.transactionCount)
        assertEquals("Merchant A", summary.topMerchant)
        assertTrue(summary.startMs < ms(2026, 12, 7, 9, 0))
        assertTrue(summary.endInclusiveMs > ms(2026, 12, 7, 18, 0))
        assertEquals(99_900L, NotificationSummaries.dailySummary(txns, prevDay, zone).spentPaise)
    }

    @Test
    fun weekComparisonCalculatesDeltaAndPercentAgainstPreviousSevenDays() {
        val weekEnd = LocalDate.of(2026, 12, 7)
        val txns = listOf(
            // This week: 1 Dec .. 7 Dec -> 80_000
            SummaryTxn(id = 1, amountPaise = 50_000, dateMs = ms(2026, 12, 1, 10, 0), pos = "Merchant A", transactionType = "upi"),
            SummaryTxn(id = 2, amountPaise = 30_000, dateMs = ms(2026, 12, 7, 19, 0), pos = "Merchant B", transactionType = "credit_card"),
            // Last week: 24 Nov .. 30 Nov -> 100_000
            SummaryTxn(id = 3, amountPaise = 100_000, dateMs = ms(2026, 11, 24, 12, 0), pos = "Merchant C", transactionType = "upi"),
            // Older: 23 Nov -> excluded
            SummaryTxn(id = 4, amountPaise = 400_000, dateMs = ms(2026, 11, 23, 23, 0), pos = "Merchant D", transactionType = "upi"),
        )

        val comparison = NotificationSummaries.weekComparison(txns, weekEnd, zone)

        assertEquals(LocalDate.of(2026, 12, 1), comparison.thisWeekStart)
        assertEquals(LocalDate.of(2026, 12, 7), comparison.thisWeekEnd)
        assertEquals(80_000L, comparison.thisWeekSpentPaise)
        assertEquals(100_000L, comparison.lastWeekSpentPaise)
        assertEquals(-20_000L, comparison.deltaPaise)
        assertEquals(-20, comparison.percentChange)
        assertEquals(2, comparison.transactionCount)
        assertEquals(
            "Rs.200 less than last week (-20%)",
            NotificationSummaries.formatComparisonPhrase(comparison) { paise -> "Rs.${paise / 100}" },
        )
    }

    @Test
    fun passThroughOutflowAndInflowsAreExcludedFromSpends() {
        val day = LocalDate.of(2026, 12, 7)
        val txns = listOf(
            SummaryTxn(id = 1, amountPaise = 5_000_000, dateMs = ms(2026, 12, 7, 15, 0), pos = "Sample Payee", transactionType = "upi"),
            SummaryTxn(id = 2, amountPaise = 4_000_000, dateMs = ms(2026, 12, 7, 10, 0), pos = "Sample Friend", transactionType = "upi_credit", linkedTxnId = 1, linkKind = LinkKinds.PASS_THROUGH),
            SummaryTxn(id = 3, amountPaise = 1_000_000, dateMs = ms(2026, 12, 7, 11, 0), pos = "Sample Friend Two", transactionType = "upi_credit", linkedTxnId = 1, linkKind = LinkKinds.PASS_THROUGH),
            SummaryTxn(id = 4, amountPaise = 45_000, dateMs = ms(2026, 12, 7, 9, 0), pos = "Merchant A", transactionType = "upi"),
        )

        val summary = NotificationSummaries.dailySummary(txns, day, zone)

        assertEquals(45_000L, summary.spentPaise)
        assertEquals(1, summary.transactionCount)
        assertEquals("Merchant A", summary.topMerchant)
    }

    @Test
    fun weekComparisonHandlesZeroLastWeekCleanly() {
        val weekEnd = LocalDate.of(2026, 12, 7)
        val txns = listOf(
            SummaryTxn(id = 1, amountPaise = 25_000, dateMs = ms(2026, 12, 5), pos = "Merchant A", transactionType = "upi"),
        )

        val comparison = NotificationSummaries.weekComparison(txns, weekEnd, zone)

        assertNull(comparison.percentChange)
        assertEquals(
            "No spends recorded last week",
            NotificationSummaries.formatComparisonPhrase(comparison) { paise -> "Rs.${paise / 100}" },
        )
    }
}
