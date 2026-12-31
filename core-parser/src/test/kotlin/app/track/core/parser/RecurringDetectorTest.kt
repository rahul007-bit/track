package app.track.core.parser

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecurringDetectorTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    private fun ms(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun detectsMonthlyAutopayAndUtilityRecurringPayments() {
        val today = LocalDate.of(2026, 12, 7)
        val txns = listOf(
            RecurringCandidateTxn(1, "Slice", "Anomaly", 92_900, ms(2026, 9, 8), transactionType = "upi", transactionCategory = "autopay", category = Categories.UTILITIES),
            RecurringCandidateTxn(2, "Slice", "Anomaly", 97_350, ms(2026, 10, 8), transactionType = "upi", transactionCategory = "autopay", category = Categories.UTILITIES),
            RecurringCandidateTxn(3, "Slice", "Anomaly", 94_944, ms(2026, 11, 8), transactionType = "upi", transactionCategory = "autopay", category = Categories.UTILITIES),
            RecurringCandidateTxn(4, "Torrent Power", "Torrent Power", 184_000, ms(2026, 10, 7), transactionType = "bill_pay", category = Categories.UTILITIES),
            RecurringCandidateTxn(5, "Torrent Power", "Torrent Power", 206_000, ms(2026, 11, 6), transactionType = "bill_pay", category = Categories.UTILITIES),
        )

        val detected = RecurringDetector.detect(txns, today = today, zone = zone)

        assertEquals(2, detected.size)
        val anomaly = detected.first { it.merchantKey == "anomaly" }
        assertEquals(RecurringCadence.MONTHLY, anomaly.cadence)
        assertTrue(anomaly.isAutoPay)
        assertEquals(94_944L, anomaly.typicalAmountPaise)
        assertEquals(LocalDate.of(2026, 12, 8), Instant.ofEpochMilli(anomaly.nextDueMs).atZone(zone).toLocalDate())

        val torrent = detected.first { it.merchantKey == "torrent power" }
        assertEquals(RecurringCadence.MONTHLY, torrent.cadence)
        assertEquals(195_000L, torrent.typicalAmountPaise)
        assertEquals(LocalDate.of(2026, 12, 6), Instant.ofEpochMilli(torrent.nextDueMs).atZone(zone).toLocalDate())
    }

    @Test
    fun detectsWeeklyRecurringPaymentsAndRespectsExistingKeys() {
        val today = LocalDate.of(2026, 12, 7)
        val txns = listOf(
            RecurringCandidateTxn(1, "Slice", "Milk Vendor", 35_000, ms(2026, 11, 16), transactionType = "upi"),
            RecurringCandidateTxn(2, "Slice", "Milk Vendor", 35_000, ms(2026, 11, 23), transactionType = "upi"),
            RecurringCandidateTxn(3, "Slice", "Milk Vendor", 35_000, ms(2026, 11, 30), transactionType = "upi"),
            // Random two cafe visits with wildly different amounts should not be flagged
            RecurringCandidateTxn(4, "Slice", "Random Cafe", 12_000, ms(2026, 10, 10), transactionType = "upi", category = Categories.FOOD),
            RecurringCandidateTxn(5, "Slice", "Random Cafe", 85_000, ms(2026, 11, 10), transactionType = "upi", category = Categories.FOOD),
        )

        val detected = RecurringDetector.detect(txns, today = today, zone = zone)
        assertEquals(listOf("milk vendor"), detected.map { it.merchantKey })
        assertEquals(RecurringCadence.WEEKLY, detected.single().cadence)
        assertEquals(LocalDate.of(2026, 12, 7), Instant.ofEpochMilli(detected.single().nextDueMs).atZone(zone).toLocalDate())

        val filtered = RecurringDetector.detect(txns, existingKeys = setOf("milk vendor"), today = today, zone = zone)
        assertTrue(filtered.isEmpty())
    }

    @Test
    fun ignoresSelfTransfersDuplicatesAndClampsMonthEndDates() {
        val today = LocalDate.of(2026, 2, 10)
        val txns = listOf(
            // Month-end bill on 31st should clamp cleanly to 28 Feb in 2026
            RecurringCandidateTxn(1, "Slice", "Cloud Hosting", 150_000, ms(2025, 12, 31), transactionType = "credit_card", category = Categories.UTILITIES),
            RecurringCandidateTxn(2, "Slice", "Cloud Hosting", 150_000, ms(2026, 1, 31), transactionType = "credit_card", category = Categories.UTILITIES),
            // Self transfer and duplicate notice must be ignored
            RecurringCandidateTxn(3, "Slice", "Own Name", 500_000, ms(2025, 12, 5), transactionType = "upi", category = Categories.SELF_TRANSFER, linkKind = LinkKinds.SELF_TRANSFER),
            RecurringCandidateTxn(4, "Slice", "Own Name", 500_000, ms(2026, 1, 5), transactionType = "upi", category = Categories.SELF_TRANSFER, linkKind = LinkKinds.SELF_TRANSFER),
            RecurringCandidateTxn(5, "Slice", "PhonePe", 100_000, ms(2025, 12, 10), transactionType = "upi", linkKind = LinkKinds.DUPLICATE_NOTICE),
            RecurringCandidateTxn(6, "Slice", "PhonePe", 100_000, ms(2026, 1, 10), transactionType = "upi", linkKind = LinkKinds.DUPLICATE_NOTICE),
        )

        val detected = RecurringDetector.detect(txns, today = today, zone = zone)

        assertEquals(listOf("cloud hosting"), detected.map { it.merchantKey })
        assertEquals(LocalDate.of(2026, 2, 28), Instant.ofEpochMilli(detected.single().nextDueMs).atZone(zone).toLocalDate())
    }

    @Test
    fun friendlyCategoryPairWithDifferentAmountsIsNotSuggested() {
        val today = LocalDate.of(2026, 12, 7)
        val txns = listOf(
            RecurringCandidateTxn(1, "Slice", "State Power", 180_000, ms(2026, 10, 9), transactionType = "bill_pay", category = Categories.UTILITIES),
            RecurringCandidateTxn(2, "Slice", "State Power", 260_000, ms(2026, 11, 8), transactionType = "bill_pay", category = Categories.UTILITIES),
        )

        val detected = RecurringDetector.detect(txns, today = today, zone = zone)

        assertTrue(detected.isEmpty())
    }

    @Test
    fun threeOccurrencesInDistinctMonthsAreSuggestedEvenWhenAmountsVary() {
        val today = LocalDate.of(2026, 12, 7)
        val txns = listOf(
            RecurringCandidateTxn(1, "Slice", "City Gas", 45_000, ms(2026, 9, 10), transactionType = "bill_pay", category = Categories.UTILITIES),
            RecurringCandidateTxn(2, "Slice", "City Gas", 72_000, ms(2026, 10, 11), transactionType = "bill_pay", category = Categories.UTILITIES),
            RecurringCandidateTxn(3, "Slice", "City Gas", 51_000, ms(2026, 11, 9), transactionType = "bill_pay", category = Categories.UTILITIES),
        )

        val detected = RecurringDetector.detect(txns, today = today, zone = zone)

        assertEquals(1, detected.size)
        assertEquals(RecurringCadence.MONTHLY, detected.single().cadence)
        assertEquals(3, detected.single().occurrenceCount)
        assertEquals(51_000L, detected.single().typicalAmountPaise)
    }

    @Test
    fun pairWithinQuarterOfAmountsIsStillSuggested() {
        val today = LocalDate.of(2026, 12, 7)
        val txns = listOf(
            RecurringCandidateTxn(1, "Slice", "City Gas", 96_000, ms(2026, 10, 9), transactionType = "bill_pay", category = Categories.UTILITIES),
            RecurringCandidateTxn(2, "Slice", "City Gas", 120_000, ms(2026, 11, 8), transactionType = "bill_pay", category = Categories.UTILITIES),
        )

        val detected = RecurringDetector.detect(txns, today = today, zone = zone)

        assertEquals(1, detected.size)
        assertEquals(RecurringCadence.MONTHLY, detected.single().cadence)
        assertEquals(108_000L, detected.single().typicalAmountPaise)
    }

    @Test
    fun typicalAmountIsMedianForOddOccurrenceCount() {
        val today = LocalDate.of(2026, 12, 7)
        val txns = listOf(
            RecurringCandidateTxn(1, "Slice", "City Gas", 41_000, ms(2026, 9, 10), transactionType = "bill_pay", category = Categories.UTILITIES),
            RecurringCandidateTxn(2, "Slice", "City Gas", 40_500, ms(2026, 10, 10), transactionType = "bill_pay", category = Categories.UTILITIES),
            RecurringCandidateTxn(3, "Slice", "City Gas", 40_000, ms(2026, 11, 10), transactionType = "bill_pay", category = Categories.UTILITIES),
        )

        val detected = RecurringDetector.detect(txns, today = today, zone = zone)

        assertEquals(40_500L, detected.single().typicalAmountPaise)
    }

    @Test
    fun typicalAmountForEvenOccurrenceCountRoundsMeanOfMiddleAmounts() {
        val today = LocalDate.of(2026, 12, 7)
        val txns = listOf(
            RecurringCandidateTxn(1, "Slice", "City Gas", 40_000, ms(2026, 8, 10), transactionType = "bill_pay", category = Categories.UTILITIES),
            RecurringCandidateTxn(2, "Slice", "City Gas", 40_001, ms(2026, 9, 10), transactionType = "bill_pay", category = Categories.UTILITIES),
            RecurringCandidateTxn(3, "Slice", "City Gas", 41_000, ms(2026, 10, 10), transactionType = "bill_pay", category = Categories.UTILITIES),
            RecurringCandidateTxn(4, "Slice", "City Gas", 41_500, ms(2026, 11, 10), transactionType = "bill_pay", category = Categories.UTILITIES),
        )

        val detected = RecurringDetector.detect(txns, today = today, zone = zone)

        assertEquals(40_501L, detected.single().typicalAmountPaise)
    }
}
