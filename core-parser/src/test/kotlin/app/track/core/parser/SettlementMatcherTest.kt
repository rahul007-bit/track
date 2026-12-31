package app.track.core.parser

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettlementMatcherTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        LocalDate.of(year, month, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun receipt(
        id: Long,
        dayMs: Long,
        amountPaise: Long,
        category: String = "phonepe_receipt",
        linkedTxnId: Long? = null,
        linkKind: String? = null,
        locked: Boolean = false,
    ) = SettlementCandidate(
        id = id,
        dateMs = dayMs,
        amountPaise = amountPaise,
        category = category,
        linkedTxnId = linkedTxnId,
        linkLockedByUser = locked,
        linkKind = linkKind,
    )

    private fun settlement(
        id: Long,
        dayMs: Long,
        amountPaise: Long,
        category: String = "phonepe_settlement",
        linkedTxnId: Long? = null,
        linkKind: String? = null,
        locked: Boolean = false,
        receiptCount: Int? = null,
    ) = SettlementCandidate(
        id = id,
        dateMs = dayMs,
        amountPaise = amountPaise,
        category = category,
        linkedTxnId = linkedTxnId,
        linkLockedByUser = locked,
        linkKind = linkKind,
        declaredReceiptCount = receiptCount,
    )

    @Test
    fun exactMatchOnPreviousDayAutoLinks() {
        val day = ms(2026, 12, 5, 7, 0)
        val rows = listOf(
            receipt(1, ms(2026, 12, 4, 10, 0), 60_000),
            receipt(2, ms(2026, 12, 4, 18, 0), 40_000),
            settlement(3, day, 100_000),
        )

        val groups = SettlementMatcher.findGroups(rows, zone)

        assertEquals(
            listOf(SettlementGroup(3, listOf(1, 2), 0L, SettlementConfidence.AUTO)),
            groups,
        )
    }

    @Test
    fun onePercentEdgeIsAutoAndJustAboveIsSuggest() {
        val day = ms(2026, 12, 5, 7, 0)
        val receiptDay = ms(2026, 12, 4, 12, 0)

        val minusOnePercent = SettlementMatcher.findGroups(
            listOf(receipt(1, receiptDay, 99_000), settlement(2, day, 100_000)),
            zone,
        )
        assertEquals(SettlementConfidence.AUTO, minusOnePercent.single().confidence)
        assertEquals(-1_000L, minusOnePercent.single().gapPaise)

        val plusOnePercent = SettlementMatcher.findGroups(
            listOf(receipt(1, receiptDay, 101_000), settlement(2, day, 100_000)),
            zone,
        )
        assertEquals(SettlementConfidence.AUTO, plusOnePercent.single().confidence)
        assertEquals(1_000L, plusOnePercent.single().gapPaise)

        val justAbove = SettlementMatcher.findGroups(
            listOf(receipt(1, receiptDay, 101_001), settlement(2, day, 100_000)),
            zone,
        )
        assertEquals(SettlementConfidence.SUGGEST, justAbove.single().confidence)
        assertEquals(1_001L, justAbove.single().gapPaise)
    }

    @Test
    fun fivePercentEdgeSuggestsAndBeyondIsIgnored() {
        val day = ms(2026, 12, 5, 7, 0)
        val receiptDay = ms(2026, 12, 4, 12, 0)

        val atLimit = SettlementMatcher.findGroups(
            listOf(receipt(1, receiptDay, 105_000), settlement(2, day, 100_000)),
            zone,
        )
        assertEquals(
            listOf(SettlementGroup(2, listOf(1), 5_000L, SettlementConfidence.SUGGEST)),
            atLimit,
        )

        val beyond = SettlementMatcher.findGroups(
            listOf(receipt(1, receiptDay, 105_001), settlement(2, day, 100_000)),
            zone,
        )
        assertTrue(beyond.isEmpty())
    }

    @Test
    fun smallSettlementUsesOneRupeeFloor() {
        val day = ms(2026, 12, 5, 7, 0)
        val receiptDay = ms(2026, 12, 4, 12, 0)

        val atFloor = SettlementMatcher.findGroups(
            listOf(receipt(1, receiptDay, 10_100), settlement(2, day, 10_000)),
            zone,
        )
        assertEquals(SettlementConfidence.AUTO, atFloor.single().confidence)
        assertEquals(100L, atFloor.single().gapPaise)

        val aboveFloor = SettlementMatcher.findGroups(
            listOf(receipt(1, receiptDay, 10_101), settlement(2, day, 10_000)),
            zone,
        )
        assertEquals(SettlementConfidence.SUGGEST, aboveFloor.single().confidence)
        assertEquals(101L, aboveFloor.single().gapPaise)
    }

    @Test
    fun catchUpBatchOnD2AutoLinksWhenPreviousDayHasNoReceipts() {
        val day = ms(2026, 12, 5, 7, 0)
        val rows = listOf(
            receipt(1, ms(2026, 12, 3, 10, 0), 55_000),
            receipt(2, ms(2026, 12, 3, 15, 0), 45_000),
            settlement(3, day, 100_000),
        )

        val groups = SettlementMatcher.findGroups(rows, zone)

        assertEquals(
            listOf(SettlementGroup(3, listOf(1, 2), 0L, SettlementConfidence.AUTO)),
            groups,
        )
    }

    @Test
    fun catchUpBatchOnD3AutoLinksWhenEarlierDaysHaveNoReceipts() {
        val day = ms(2026, 12, 5, 7, 0)
        val rows = listOf(
            receipt(1, ms(2026, 12, 2, 10, 0), 100_000),
            settlement(2, day, 100_000),
        )

        val groups = SettlementMatcher.findGroups(rows, zone)

        assertEquals(
            listOf(SettlementGroup(2, listOf(1), 0L, SettlementConfidence.AUTO)),
            groups,
        )
    }

    @Test
    fun catchUpBatchIncludesWholeDaysUntilSumMatches() {
        val day = ms(2026, 12, 5, 7, 0)
        val rows = listOf(
            receipt(1, ms(2026, 12, 3, 10, 0), 70_000),
            receipt(2, ms(2026, 12, 4, 10, 0), 30_000),
            settlement(3, day, 100_000),
        )

        val groups = SettlementMatcher.findGroups(rows, zone)

        assertEquals(
            listOf(SettlementGroup(3, listOf(1, 2), 0L, SettlementConfidence.AUTO)),
            groups,
        )
    }

    @Test
    fun doesNotTakeSubsetOfADaysReceipts() {
        val day = ms(2026, 12, 5, 7, 0)
        val rows = listOf(
            receipt(1, ms(2026, 12, 3, 10, 0), 60_000),
            receipt(2, ms(2026, 12, 4, 10, 0), 10_000),
            receipt(3, ms(2026, 12, 4, 11, 0), 5_000),
            settlement(4, day, 70_000),
        )

        assertTrue(SettlementMatcher.findGroups(rows, zone).isEmpty())
    }

    @Test
    fun smallerMatchingWindowWinsOverExtendedWindow() {
        val day = ms(2026, 12, 5, 7, 0)
        val rows = listOf(
            receipt(1, ms(2026, 12, 3, 10, 0), 100_000),
            receipt(2, ms(2026, 12, 4, 10, 0), 100_000),
            settlement(3, day, 100_000),
        )

        val groups = SettlementMatcher.findGroups(rows, zone)

        assertEquals(
            listOf(SettlementGroup(3, listOf(2), 0L, SettlementConfidence.AUTO)),
            groups,
        )
    }

    @Test
    fun competingSettlementsProcessInDateOrderAndFirstWins() {
        val day = ms(2026, 12, 5, 7, 0)
        val rows = listOf(
            receipt(1, ms(2026, 12, 4, 10, 0), 100_000),
            settlement(3, day, 100_000),
            settlement(2, day, 100_000),
        )

        val groups = SettlementMatcher.findGroups(rows, zone)

        assertEquals(
            listOf(SettlementGroup(2, listOf(1), 0L, SettlementConfidence.AUTO)),
            groups,
        )
    }

    @Test
    fun unmatchingEarlierSettlementDoesNotConsumeReceipts() {
        val day = ms(2026, 12, 5, 7, 0)
        val rows = listOf(
            receipt(1, ms(2026, 12, 4, 10, 0), 100_000),
            settlement(2, day, 50_000),
            settlement(3, day, 100_000),
        )

        val groups = SettlementMatcher.findGroups(rows, zone)

        assertEquals(
            listOf(SettlementGroup(3, listOf(1), 0L, SettlementConfidence.AUTO)),
            groups,
        )
    }

    @Test
    fun lockedAndAlreadyLinkedRowsAreSkipped() {
        val day = ms(2026, 12, 5, 7, 0)
        val receiptDay = ms(2026, 12, 4, 10, 0)

        val lockedReceiptIgnored = SettlementMatcher.findGroups(
            listOf(
                receipt(1, receiptDay, 40_000, locked = true),
                receipt(2, receiptDay, 100_000),
                settlement(3, day, 100_000),
            ),
            zone,
        )
        assertEquals(listOf(3L to listOf(2L)), lockedReceiptIgnored.map { it.settlementId to it.receiptIds })

        val linkedReceiptIgnored = SettlementMatcher.findGroups(
            listOf(
                receipt(1, receiptDay, 40_000, linkedTxnId = 99, linkKind = LinkKinds.REFUND),
                receipt(2, receiptDay, 100_000),
                settlement(3, day, 100_000),
            ),
            zone,
        )
        assertEquals(listOf(3L to listOf(2L)), linkedReceiptIgnored.map { it.settlementId to it.receiptIds })

        val lockedSettlementSkipped = SettlementMatcher.findGroups(
            listOf(
                receipt(1, receiptDay, 100_000),
                settlement(2, day, 100_000, locked = true),
            ),
            zone,
        )
        assertTrue(lockedSettlementSkipped.isEmpty())

        val linkedSettlementSkipped = SettlementMatcher.findGroups(
            listOf(
                receipt(1, receiptDay, 100_000),
                settlement(2, day, 100_000, linkedTxnId = 99, linkKind = LinkKinds.SELF_TRANSFER),
            ),
            zone,
        )
        assertTrue(linkedSettlementSkipped.isEmpty())
    }

    @Test
    fun paytmSettlementIsIgnoredAndDoesNotConsumeReceipts() {
        val day = ms(2026, 12, 5, 7, 0)
        val rows = listOf(
            receipt(1, ms(2026, 12, 4, 10, 0), 100_000),
            settlement(2, day, 100_000, category = "paytm_settlement"),
        )

        assertTrue(SettlementMatcher.findGroups(rows, zone).isEmpty())

        val withPhonePe = rows + settlement(3, day, 100_000)
        assertEquals(
            listOf(SettlementGroup(3, listOf(1), 0L, SettlementConfidence.AUTO)),
            SettlementMatcher.findGroups(withPhonePe, zone),
        )
    }

    @Test
    fun providersDoNotCrossMatch() {
        val day = ms(2026, 12, 5, 7, 0)
        val rows = listOf(
            receipt(1, ms(2026, 12, 4, 10, 0), 100_000, category = "googlepay_receipt"),
            settlement(2, day, 100_000, category = "phonepe_settlement"),
        )

        assertTrue(SettlementMatcher.findGroups(rows, zone).isEmpty())
    }

    @Test
    fun googlePayNoticeCountMustMatchForAuto() {
        val day = ms(2026, 12, 5, 7, 0)
        val receiptDay = ms(2026, 12, 4, 10, 0)
        val receipts = listOf(
            receipt(1, receiptDay, 50_000, category = "googlepay_receipt"),
            receipt(2, receiptDay, 50_000, category = "googlepay_receipt"),
        )

        val countMatches = SettlementMatcher.findGroups(
            receipts + settlement(
                3,
                day,
                100_000,
                category = "googlepay_settlement",
                receiptCount = 2,
            ),
            zone,
        )
        assertEquals(SettlementConfidence.AUTO, countMatches.single().confidence)

        val countMismatch = SettlementMatcher.findGroups(
            receipts + settlement(
                3,
                day,
                100_000,
                category = "googlepay_settlement",
                receiptCount = 3,
            ),
            zone,
        )
        assertEquals(SettlementConfidence.SUGGEST, countMismatch.single().confidence)

        val noCount = SettlementMatcher.findGroups(
            receipts + settlement(3, day, 100_000, category = "googlepay_settlement"),
            zone,
        )
        assertEquals(SettlementConfidence.AUTO, noCount.single().confidence)
    }

    @Test
    fun googlePayNoticeCountIsParsedFromSyntheticBody() {
        val body = "Rs. 1,234.50 for 4 transactions received on Google Pay on Jan 5, 2021 have been settled to your A/C XX0000"
        assertEquals(4, SettlementMatcher.noticeReceiptCount("googlepay_settlement", body))
        assertNull(SettlementMatcher.noticeReceiptCount("phonepe_settlement", body))
        assertNull(SettlementMatcher.noticeReceiptCount("googlepay_settlement", "Synthetic body without count"))
    }

    @Test
    fun dayBoundaryFollowsProvidedZone() {
        val rows = listOf(
            receipt(1, ms(2026, 12, 5, 0, 30), 50_000),
            settlement(2, ms(2026, 12, 5, 8, 0), 50_000),
        )

        assertTrue(SettlementMatcher.findGroups(rows, zone).isEmpty())

        val matching = listOf(
            receipt(3, ms(2026, 12, 4, 23, 30), 50_000),
            settlement(2, ms(2026, 12, 5, 8, 0), 50_000),
        )
        assertEquals(
            listOf(SettlementGroup(2, listOf(3), 0L, SettlementConfidence.AUTO)),
            SettlementMatcher.findGroups(matching, zone),
        )
    }
}
