package app.track.core.parser

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PassThroughMatcherTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val baseMs = LocalDate.of(2026, 12, 20).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

    private fun hoursLater(hours: Double): Long = baseMs + (hours * 3_600_000L).toLong()

    private fun inflow(
        id: Long,
        rupees: Long,
        dateMs: Long = hoursLater(-2.0),
        pos: String? = "SAMPLE FRIEND",
        entry: String = "Synthetic Bank",
        pan: String? = "XX1234",
        transactionType: String? = "upi_credit",
        transactionCategory: String? = null,
        category: String? = Categories.CREDITS,
        linkKind: String? = null,
        linkedTxnId: Long? = null,
        linkLockedByUser: Boolean = false,
    ) = PassThroughRow(
        id = id,
        amountPaise = rupees * 100L,
        dateMs = dateMs,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        category = category,
        pos = pos,
        entry = entry,
        pan = pan,
        linkKind = linkKind,
        linkedTxnId = linkedTxnId,
        linkLockedByUser = linkLockedByUser,
    )

    private fun outflow(
        id: Long,
        rupees: Long,
        dateMs: Long = hoursLater(0.0),
        pos: String? = "SAMPLE PAYEE",
        entry: String = "Synthetic Bank",
        pan: String? = "XX1234",
        transactionType: String? = "upi",
        transactionCategory: String? = null,
        category: String? = Categories.TRANSFERS,
        linkKind: String? = null,
        linkedTxnId: Long? = null,
        linkLockedByUser: Boolean = false,
    ) = PassThroughRow(
        id = id,
        amountPaise = rupees * 100L,
        dateMs = dateMs,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        category = category,
        pos = pos,
        entry = entry,
        pan = pan,
        linkKind = linkKind,
        linkedTxnId = linkedTxnId,
        linkLockedByUser = linkLockedByUser,
    )

    private fun find(
        vararg rows: PassThroughRow,
        incomePayerKeys: Set<String> = emptySet(),
        ownTransferKeys: Set<String> = emptySet(),
    ): List<PassThroughGroup> =
        PassThroughMatcher.findGroups(rows.toList(), incomePayerKeys = incomePayerKeys, ownTransferKeys = ownTransferKeys)

    @Test
    fun `one matching inflow earlier the same day suggests a pass-through`() {
        val groups = find(inflow(1, 5_000, dateMs = hoursLater(-3.0)), outflow(2, 5_000))
        assertEquals(listOf(PassThroughGroup(outflowId = 2, inflowIds = listOf(1))), groups)
        assertEquals("pass_through:2:1", groups.single().key)
    }

    @Test
    fun `two inflows summing exactly to the outflow are grouped together`() {
        val groups = find(
            inflow(1, 40_000, dateMs = hoursLater(-4.0), pos = "SAMPLE FRIEND A"),
            inflow(2, 10_000, dateMs = hoursLater(-1.0), pos = "SAMPLE FRIEND B"),
            outflow(3, 50_000),
        )
        assertEquals(listOf(PassThroughGroup(outflowId = 3, inflowIds = listOf(1, 2))), groups)
    }

    @Test
    fun `three inflows summing exactly to the outflow are grouped together`() {
        val groups = find(
            inflow(1, 20_000, dateMs = hoursLater(-5.0)),
            inflow(2, 15_000, dateMs = hoursLater(-3.0)),
            inflow(3, 15_000, dateMs = hoursLater(-1.0)),
            outflow(4, 50_000),
        )
        assertEquals(listOf(PassThroughGroup(outflowId = 4, inflowIds = listOf(1, 2, 3))), groups)
    }

    @Test
    fun `fewest inflows wins when a single credit matches as well`() {
        val groups = find(
            inflow(1, 25_000, dateMs = hoursLater(-5.0)),
            inflow(2, 25_000, dateMs = hoursLater(-4.0)),
            inflow(3, 50_000, dateMs = hoursLater(-0.5)),
            outflow(4, 50_000),
        )
        assertEquals(listOf(PassThroughGroup(outflowId = 4, inflowIds = listOf(3))), groups)
    }

    @Test
    fun `closest credits win on equal inflow counts`() {
        val groups = find(
            inflow(1, 5_000, dateMs = hoursLater(-10.0), pos = "SAMPLE FRIEND A"),
            inflow(2, 5_000, dateMs = hoursLater(-1.0), pos = "SAMPLE FRIEND B"),
            outflow(3, 5_000),
        )
        assertEquals(listOf(PassThroughGroup(outflowId = 3, inflowIds = listOf(2))), groups)

        val pairs = find(
            inflow(10, 10_000, dateMs = hoursLater(-12.0)),
            inflow(11, 40_000, dateMs = hoursLater(-12.0)),
            inflow(12, 20_000, dateMs = hoursLater(-1.0)),
            inflow(13, 30_000, dateMs = hoursLater(-1.5)),
            outflow(14, 50_000),
        )
        assertEquals(listOf(PassThroughGroup(outflowId = 14, inflowIds = listOf(12, 13))), pairs)
    }

    @Test
    fun `matches are exact to the paise`() {
        val almost = PassThroughRow(
            id = 1,
            amountPaise = 4_999_99L,
            dateMs = hoursLater(-2.0),
            transactionType = "upi_credit",
            category = Categories.CREDITS,
            pos = "SAMPLE FRIEND",
            entry = "Synthetic Bank",
            pan = "XX1234",
        )
        assertTrue(find(almost, outflow(2, 5_000)).isEmpty())

        val exact = almost.copy(id = 3, amountPaise = 4_999_99L + 1L)
        assertEquals(
            listOf(PassThroughGroup(outflowId = 4, inflowIds = listOf(3))),
            find(exact, outflow(4, 5_000)),
        )
    }

    @Test
    fun `inflow older than twenty four hours is ignored`() {
        assertTrue(find(inflow(1, 5_000, dateMs = hoursLater(-24.01)), outflow(2, 5_000)).isEmpty())
        val atBoundary = find(inflow(3, 5_000, dateMs = hoursLater(-24.0)), outflow(4, 5_000))
        assertEquals(listOf(PassThroughGroup(outflowId = 4, inflowIds = listOf(3))), atBoundary)
    }

    @Test
    fun `inflow dated after the outflow is ignored`() {
        assertTrue(find(inflow(1, 5_000, dateMs = hoursLater(1.0)), outflow(2, 5_000)).isEmpty())
    }

    @Test
    fun `inflow under five thousand rupees is ignored`() {
        assertTrue(find(inflow(1, 4_999), outflow(2, 4_999)).isEmpty())
        assertTrue(
            find(
                inflow(3, 4_999),
                inflow(4, 5_000),
                outflow(5, 9_999),
            ).isEmpty(),
        )
    }

    @Test
    fun `credits on a different account are ignored`() {
        assertTrue(find(inflow(1, 5_000, entry = "Other Bank"), outflow(2, 5_000)).isEmpty())
        assertTrue(find(inflow(3, 5_000, pan = "XX9999"), outflow(4, 5_000)).isEmpty())
        assertTrue(find(inflow(5, 5_000, pan = null), outflow(6, 5_000)).isEmpty())
    }

    @Test
    fun `merchant outflows are ignored`() {
        assertTrue(find(inflow(1, 5_000), outflow(2, 5_000, pos = "SWIGGY ORDER", category = Categories.FOOD)).isEmpty())
        assertTrue(find(inflow(3, 5_000), outflow(4, 5_000, pos = "Synthetic Store", category = Categories.SHOPPING)).isEmpty())
        assertTrue(find(inflow(5, 5_000), outflow(6, 5_000, pos = "Synthetic Enterprises", category = Categories.UNCATEGORIZED)).isEmpty())
        assertTrue(find(inflow(7, 5_000), outflow(8, 5_000, pos = "PhonePe", category = Categories.TRANSFERS)).isEmpty())
    }

    @Test
    fun `non p2p outflow types and excluded categories are ignored`() {
        assertTrue(find(inflow(1, 5_000), outflow(2, 5_000, transactionType = "debit_card")).isEmpty())
        assertTrue(find(inflow(3, 5_000), outflow(4, 5_000, transactionType = "bill_pay", category = Categories.UTILITIES)).isEmpty())
        assertTrue(find(inflow(5, 5_000), outflow(6, 5_000, transactionType = "card_bill_payment")).isEmpty())
        assertTrue(find(inflow(7, 5_000), outflow(8, 5_000, category = Categories.SELF_TRANSFER)).isEmpty())
        assertTrue(find(inflow(9, 5_000), outflow(10, 5_000, transactionCategory = "upcoming")).isEmpty())
        assertTrue(find(inflow(11, 5_000), outflow(12, 5_000, pos = null)).isEmpty())
        assertEquals(1, find(inflow(13, 5_000), outflow(14, 5_000)).size)
        assertTrue(
            find(
                inflow(15, 5_000),
                outflow(16, 5_000, pos = "SAMPLE OWN NAME"),
                ownTransferKeys = setOf("sample own name"),
            ).isEmpty(),
        )
    }

    @Test
    fun `vpa payees work on both sides`() {
        val groups = find(
            inflow(1, 5_000, pos = "sample123@okbank"),
            outflow(2, 5_000, pos = "payee456@okbank"),
        )
        assertEquals(listOf(PassThroughGroup(outflowId = 2, inflowIds = listOf(1))), groups)
    }

    @Test
    fun `salary and regular income payers are ignored`() {
        assertTrue(
            find(
                inflow(1, 5_000, pos = "ACME PAYROLL"),
                outflow(2, 5_000),
                incomePayerKeys = setOf("acme payroll"),
            ).isEmpty(),
        )
        // The same rows still match when the payer is not labelled.
        assertEquals(1, find(inflow(3, 5_000, pos = "ACME PAYROLL"), outflow(4, 5_000)).size)
    }

    @Test
    fun `refunds rewards interest settlements receipts and duplicate notices are not inflows`() {
        val rows = listOf(
            inflow(1, 5_000, transactionCategory = "refund"),
            inflow(2, 5_001, category = Categories.REFUND),
            inflow(3, 5_002, category = Categories.REWARDS),
            inflow(4, 5_003, pos = "Synthetic Cashback"),
            inflow(5, 5_004, category = Categories.INTEREST),
            inflow(6, 5_005, pos = "PhonePe Settlement", transactionCategory = "phonepe_settlement"),
            inflow(7, 5_006, transactionCategory = "googlepay_receipt"),
            inflow(8, 5_007, linkKind = LinkKinds.DUPLICATE_NOTICE, linkedTxnId = 100),
            inflow(9, 5_008, transactionCategory = "upcoming"),
            inflow(10, 5_009, transactionType = "credit_card"),
            inflow(11, 5_010, pos = null),
        )
        for (row in rows) {
            assertFalse(PassThroughMatcher.isEligibleInflow(row), "inflow ${row.id} should be excluded")
            assertTrue(find(row, outflow(50 + row.id, row.amountPaise / 100)).isEmpty())
        }
    }

    @Test
    fun `already linked or user locked rows are ignored`() {
        assertTrue(find(inflow(1, 5_000, linkedTxnId = 9, linkKind = LinkKinds.SELF_TRANSFER), outflow(2, 5_000)).isEmpty())
        assertTrue(find(inflow(3, 5_000, linkLockedByUser = true), outflow(4, 5_000)).isEmpty())
        assertTrue(find(inflow(5, 5_000), outflow(6, 5_000, linkedTxnId = 8, linkKind = LinkKinds.REFUND)).isEmpty())
        assertTrue(find(inflow(7, 5_000), outflow(9, 5_000, linkLockedByUser = true)).isEmpty())
        assertTrue(find(inflow(10, 5_000), outflow(11, 5_000, linkKind = LinkKinds.PASS_THROUGH, linkedTxnId = 1)).isEmpty())
    }

    @Test
    fun `an inflow feeds at most one group`() {
        val groups = find(
            inflow(1, 5_000, dateMs = hoursLater(-5.0)),
            outflow(2, 5_000, dateMs = hoursLater(-2.0)),
            outflow(3, 5_000, dateMs = hoursLater(0.0)),
        )
        assertEquals(listOf(PassThroughGroup(outflowId = 2, inflowIds = listOf(1))), groups)
    }

    @Test
    fun `four required inflows do not match`() {
        val groups = find(
            inflow(1, 6_000, dateMs = hoursLater(-5.0)),
            inflow(2, 6_000, dateMs = hoursLater(-4.0)),
            inflow(3, 6_000, dateMs = hoursLater(-3.0)),
            inflow(4, 6_000, dateMs = hoursLater(-2.0)),
            outflow(5, 24_000),
        )
        assertTrue(groups.isEmpty())
    }

    @Test
    fun `output is deterministic regardless of input order`() {
        val rows = listOf(
            outflow(9, 30_000, dateMs = hoursLater(2.0)),
            inflow(3, 20_000, dateMs = hoursLater(1.5)),
            inflow(1, 20_000, dateMs = hoursLater(-3.0)),
            outflow(4, 20_000, dateMs = hoursLater(0.0)),
            inflow(2, 10_000, dateMs = hoursLater(0.0 - 2.0)),
        )
        val forward = PassThroughMatcher.findGroups(rows)
        val backward = PassThroughMatcher.findGroups(rows.reversed())
        assertEquals(forward, backward)
        assertEquals(
            listOf(
                PassThroughGroup(outflowId = 4, inflowIds = listOf(1)),
                PassThroughGroup(outflowId = 9, inflowIds = listOf(2, 3)),
            ),
            forward,
        )
    }

    @Test
    fun `arrival time orders rows that share a day-only body date`() {
        val day = LocalDate.of(2026, 12, 20).atStartOfDay(zone).toInstant().toEpochMilli()
        val morningOut = outflow(2, 50_000, dateMs = day).copy(smsTimeMs = hoursLater(-1.0))
        val eveningIn = inflow(1, 50_000, dateMs = day).copy(smsTimeMs = hoursLater(8.0))
        assertTrue(find(eveningIn, morningOut).isEmpty())

        val earlierIn = inflow(3, 50_000, dateMs = day).copy(smsTimeMs = hoursLater(-3.0))
        assertEquals(listOf(PassThroughGroup(2, listOf(3))), find(earlierIn, morningOut))
    }

    @Test
    fun `a declined combo frees its inflows for the next outflow`() {
        val inflow = inflow(1, 30_000, dateMs = hoursLater(-2.0))
        val first = outflow(2, 30_000, dateMs = hoursLater(-1.0))
        val second = outflow(3, 30_000, dateMs = hoursLater(0.0), pos = "OTHER PAYEE")
        assertEquals(listOf(PassThroughGroup(2, listOf(1))), find(inflow, first, second))

        val declined = setOf(PassThroughMatcher.keyFor(2, listOf(1)))
        assertEquals(
            listOf(PassThroughGroup(3, listOf(1))),
            PassThroughMatcher.findGroups(listOf(inflow, first, second), skipKeys = declined),
        )
    }
}
