package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BusinessSummaryTest {

    private val zone = ZoneId.systemDefault()
    private val biz = AccountKey("Test Bank", "1234")
    private val secondBiz = AccountKey("Second Bank", "5678")

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        dateMs: Long,
        amountPaise: Long,
        entry: String = "Test Bank",
        pan: String? = "1234",
        transactionType: String? = "upi",
        transactionCategory: String? = null,
        pos: String? = "Synthetic Payee $id",
        category: String? = null,
        linkKind: String? = null,
        linkedTxnId: Long? = null,
    ): TransactionEntity = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-business-summary-$id-$dateMs",
        sender = "AD-SYNTHETIC",
        body = "Synthetic business summary SMS $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = dateMs,
        smsType = "transaction",
        pos = pos,
        pan = pan,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-business-summary",
        entry = entry,
        linkedTxnId = linkedTxnId,
        linkKind = linkKind,
        category = category,
    )

    private fun receipt(
        id: Long,
        dateMs: Long,
        amountPaise: Long,
        provider: String = "phonepe",
        linkedSettlementId: Long? = null,
    ): TransactionEntity = tx(
        id = id,
        dateMs = dateMs,
        amountPaise = amountPaise,
        entry = when (provider) {
            "phonepe" -> "PhonePe"
            "googlepay" -> "Google Pay"
            else -> provider
        },
        pan = null,
        transactionType = "internal_transfer",
        transactionCategory = "${provider}_receipt",
        pos = "Synthetic Payer $id",
        linkKind = linkedSettlementId?.let { LinkKinds.SETTLEMENT },
        linkedTxnId = linkedSettlementId,
    )

    private fun settlement(
        id: Long,
        dateMs: Long,
        amountPaise: Long,
        provider: String = "phonepe",
        entry: String = "Test Bank",
        pan: String = "1234",
    ): TransactionEntity = tx(
        id = id,
        dateMs = dateMs,
        amountPaise = amountPaise,
        entry = entry,
        pan = pan,
        transactionType = "credit",
        transactionCategory = "${provider}_settlement",
        pos = "${settlementProviderLabel(provider)} Settlement",
    )

    private fun derive(
        transactions: List<TransactionEntity>,
        month: YearMonth = YearMonth.of(2026, 12),
        keys: Set<AccountKey> = setOf(biz),
        selectedAccount: AccountKey? = null,
        today: LocalDate = LocalDate.of(2026, 12, 20),
    ): BusinessSummary = deriveBusinessSummary(
        transactions = transactions,
        businessAccountKeys = keys,
        month = month,
        selectedAccount = selectedAccount,
        zone = zone,
        today = today,
    )

    @Test
    fun `takings use settlements and other credits without adding receipts`() {
        val settlementRow = settlement(10, ms(2026, 12, 10, 7), 100_000)
        val all = listOf(
            receipt(1, ms(2026, 12, 9, 9), 60_000, linkedSettlementId = 10),
            receipt(2, ms(2026, 12, 9, 18), 40_000, linkedSettlementId = 10),
            settlementRow,
            tx(3, ms(2026, 12, 12), 25_000, transactionType = "credit", pos = "Synthetic Payer"),
            tx(
                4,
                ms(2026, 12, 13),
                50_000,
                transactionType = "upi_credit",
                pos = "Synthetic Self",
                category = Categories.SELF_TRANSFER,
            ),
            tx(
                5,
                ms(2026, 12, 14),
                5_000,
                transactionType = "credit",
                transactionCategory = "refund",
                pos = "Synthetic Refund",
            ),
            tx(6, ms(2026, 12, 11), 30_000, pos = "Synthetic Trader", category = "Shopping"),
            tx(
                7,
                ms(2026, 12, 11),
                20_000,
                pos = "Synthetic Own",
                category = Categories.SELF_TRANSFER,
            ),
            tx(
                8,
                ms(2026, 12, 11),
                15_000,
                transactionType = "internal_transfer",
                pos = "Synthetic Own",
                category = Categories.TRANSFERS,
            ),
            tx(
                9,
                ms(2026, 12, 15),
                10_000,
                transactionType = "bill_pay",
                pos = "Synthetic Utility",
                category = Categories.UTILITIES,
            ),
        )

        val summary = derive(all)

        assertEquals(125_000L, summary.takingsPaise)
        assertEquals(40_000L, summary.costsPaise)
        assertEquals(85_000L, summary.netPaise)
        assertEquals(listOf(BusinessMonthTakings(YearMonth.of(2026, 12), 125_000L)), summary.months)

        val day = summary.entries.single() as BusinessReceiptDay
        assertEquals(LocalDate.of(2026, 12, 9), day.date)
        assertEquals("phonepe", day.provider)
        assertEquals(100_000L, day.receiptPaise)
        assertEquals(2, day.receiptCount)
        assertEquals(BusinessSettlementStatus.SETTLED, day.status)
        assertEquals(0L, day.gapPaise)
        val ref = day.settlement!!
        assertEquals("phonepe", ref.provider)
        assertEquals(LocalDate.of(2026, 12, 10), ref.date)
        assertEquals(100_000L, ref.amountPaise)
        assertTrue(ref.linked)

        assertEquals(listOf("Synthetic Trader", "Synthetic Utility"), summary.topPayees.map { it.label })
        assertEquals(listOf(30_000L, 10_000L), summary.topPayees.map { it.amountPaise })
        assertEquals(listOf("Shopping", Categories.UTILITIES), summary.topCategories.map { it.label })
    }

    @Test
    fun `unsettled receipts wait until d plus two`() {
        val all = listOf(
            receipt(1, ms(2026, 12, 10, 20), 50_000),
            settlement(99, ms(2026, 11, 1, 7), 5_000),
        )

        val nextDay = derive(all, today = LocalDate.of(2026, 12, 11))
        val nextDayEntry = nextDay.entries.single() as BusinessReceiptDay
        assertEquals(BusinessSettlementStatus.AWAITING, nextDayEntry.status)
        assertNull(nextDayEntry.settlement)
        assertNull(nextDayEntry.gapPaise)

        val dayTwo = derive(all, today = LocalDate.of(2026, 12, 12))
        val dayTwoEntry = dayTwo.entries.single() as BusinessReceiptDay
        assertEquals(BusinessSettlementStatus.NOT_SETTLED, dayTwoEntry.status)
        assertNull(dayTwoEntry.settlement)
        assertEquals(0L, dayTwo.takingsPaise)
    }

    @Test
    fun `linked settlement within auto tolerance shows the gap`() {
        val all = listOf(
            receipt(1, ms(2026, 12, 9, 20), 100_000, linkedSettlementId = 10),
            settlement(10, ms(2026, 12, 10, 7), 99_500),
        )

        val summary = derive(all)

        val day = summary.entries.single() as BusinessReceiptDay
        assertEquals(BusinessSettlementStatus.DIFFERS, day.status)
        assertEquals(500L, day.gapPaise)
        val ref = day.settlement!!
        assertEquals(99_500L, ref.amountPaise)
        assertTrue(ref.linked)
        assertEquals(99_500L, summary.takingsPaise)
        assertTrue(summary.warnings.isEmpty())
    }

    @Test
    fun `unlinked suggest candidate shows the gap`() {
        val all = listOf(
            receipt(1, ms(2026, 12, 9, 20), 100_000),
            settlement(10, ms(2026, 12, 10, 7), 97_000),
        )

        val summary = derive(all)

        val day = summary.entries.single() as BusinessReceiptDay
        assertEquals(BusinessSettlementStatus.DIFFERS, day.status)
        assertEquals(3_000L, day.gapPaise)
        val ref = day.settlement!!
        assertEquals(97_000L, ref.amountPaise)
        assertEquals(LocalDate.of(2026, 12, 10), ref.date)
        assertTrue(!ref.linked)
        assertEquals(97_000L, summary.takingsPaise)
    }

    @Test
    fun `settlement above receipts over five percent warns`() {
        val all = listOf(
            receipt(1, ms(2026, 12, 9, 20), 100_000),
            settlement(10, ms(2026, 12, 10, 7), 120_000),
        )

        val summary = derive(all)

        val day = summary.entries.single() as BusinessReceiptDay
        assertEquals(BusinessSettlementStatus.DIFFERS, day.status)
        assertEquals(-20_000L, day.gapPaise)
        val ref = day.settlement!!
        assertEquals(120_000L, ref.amountPaise)
        assertTrue(!ref.linked)
        assertEquals(120_000L, summary.takingsPaise)

        val warning = summary.warnings.single()
        assertEquals(LocalDate.of(2026, 12, 9), warning.receiptDate)
        assertEquals(LocalDate.of(2026, 12, 10), warning.settlementDate)
        assertEquals("phonepe", warning.provider)
        assertEquals(120_000L, warning.settlementPaise)
        assertEquals(100_000L, warning.receiptsPaise)
        assertEquals(20_000L, warning.excessPaise)
        assertEquals(20, warning.excessPercent)
    }

    @Test
    fun `settlement above receipts up to five percent has no warning`() {
        val all = listOf(
            receipt(1, ms(2026, 12, 9, 20), 100_000),
            settlement(10, ms(2026, 12, 10, 7), 105_000),
        )

        val summary = derive(all)

        val day = summary.entries.single() as BusinessReceiptDay
        assertEquals(BusinessSettlementStatus.DIFFERS, day.status)
        assertEquals(-5_000L, day.gapPaise)
        assertTrue(summary.warnings.isEmpty())
    }

    @Test
    fun `paytm and unreceipted settlements are their own lines`() {
        val all = listOf(
            settlement(10, ms(2026, 12, 10, 7), 250_000, provider = "paytm"),
            settlement(11, ms(2026, 12, 12, 7), 80_000, provider = "phonepe"),
        )

        val summary = derive(all)

        assertEquals(330_000L, summary.takingsPaise)
        assertEquals(0L, summary.costsPaise)
        assertTrue(summary.warnings.isEmpty())
        assertEquals(2, summary.entries.size)

        val first = summary.entries[0] as BusinessSettlementLine
        assertEquals(LocalDate.of(2026, 12, 12), first.date)
        assertEquals("phonepe", first.provider)
        assertEquals(80_000L, first.amountPaise)

        val second = summary.entries[1] as BusinessSettlementLine
        assertEquals(LocalDate.of(2026, 12, 10), second.date)
        assertEquals("paytm", second.provider)
        assertEquals(250_000L, second.amountPaise)
        assertEquals("Paytm", settlementProviderLabel("paytm"))
        assertEquals("PhonePe", settlementProviderLabel("phonepe"))
        assertEquals("Google Pay", settlementProviderLabel("googlepay"))
    }

    @Test
    fun `month boundary keeps receipts on their day while takings use credit date`() {
        val all = listOf(
            receipt(1, ms(2026, 12, 30, 20), 50_000, linkedSettlementId = 20),
            settlement(20, ms(2026, 12, 31, 7), 50_000),
            receipt(2, ms(2026, 12, 31, 20), 60_000, linkedSettlementId = 21),
            settlement(21, ms(2027, 1, 1, 7), 60_000),
        )
        val today = LocalDate.of(2027, 1, 2)

        val december = derive(all, month = YearMonth.of(2026, 12), today = today)
        assertEquals(50_000L, december.takingsPaise)
        assertEquals(0L, december.costsPaise)
        assertEquals(2, december.entries.size)
        val dec31 = december.entries[0] as BusinessReceiptDay
        assertEquals(LocalDate.of(2026, 12, 31), dec31.date)
        assertEquals(60_000L, dec31.receiptPaise)
        val dec31Ref = dec31.settlement!!
        assertEquals(LocalDate.of(2027, 1, 1), dec31Ref.date)
        assertEquals(60_000L, dec31Ref.amountPaise)
        assertEquals(BusinessSettlementStatus.SETTLED, dec31.status)
        val dec30 = december.entries[1] as BusinessReceiptDay
        assertEquals(LocalDate.of(2026, 12, 30), dec30.date)
        assertEquals(LocalDate.of(2026, 12, 31), dec30.settlement!!.date)

        val january = derive(all, month = YearMonth.of(2027, 1), today = today)
        assertEquals(60_000L, january.takingsPaise)
        assertEquals(60_000L, january.netPaise)
        assertTrue(january.entries.isEmpty())
        assertEquals(
            listOf(
                BusinessMonthTakings(YearMonth.of(2026, 12), 50_000L),
                BusinessMonthTakings(YearMonth.of(2027, 1), 60_000L),
            ),
            january.months,
        )
    }

    @Test
    fun `account filter restricts the month summary to one business account`() {
        val keys = setOf(biz, secondBiz)
        val all = listOf(
            settlement(10, ms(2026, 12, 10, 7), 100_000, provider = "phonepe"),
            tx(1, ms(2026, 12, 11), 30_000, pos = "Synthetic Trader A"),
            settlement(
                11,
                ms(2026, 12, 10, 7),
                200_000,
                provider = "paytm",
                entry = "Second Bank",
                pan = "5678",
            ),
            tx(
                2,
                ms(2026, 12, 12),
                40_000,
                entry = "Second Bank",
                pan = "5678",
                pos = "Synthetic Trader B",
            ),
        )

        val allAccounts = derive(all, keys = keys)
        assertEquals(300_000L, allAccounts.takingsPaise)
        assertEquals(70_000L, allAccounts.costsPaise)
        assertEquals(230_000L, allAccounts.netPaise)
        assertEquals(listOf("Second Bank ••5678", "Test Bank ••1234"), allAccounts.accounts.map { it.label })
        assertEquals(2, allAccounts.entries.size)
        assertEquals(2, allAccounts.topPayees.size)

        val secondOnly = derive(all, keys = keys, selectedAccount = secondBiz)
        assertEquals(200_000L, secondOnly.takingsPaise)
        assertEquals(40_000L, secondOnly.costsPaise)
        assertEquals(160_000L, secondOnly.netPaise)
        assertEquals(2, secondOnly.accounts.size)
        val line = secondOnly.entries.single() as BusinessSettlementLine
        assertEquals("paytm", line.provider)
        assertEquals(200_000L, line.amountPaise)
        assertEquals(listOf("Synthetic Trader B"), secondOnly.topPayees.map { it.label })
        assertEquals(listOf(Categories.UNCATEGORIZED), secondOnly.topCategories.map { it.label })
    }

    @Test
    fun `cost buckets are ranked and capped at five`() {
        val all = listOf(
            tx(1, ms(2026, 12, 2), 10_000, pos = "Synthetic Merchant A", category = "Shopping"),
            tx(2, ms(2026, 12, 3), 10_000, pos = "Synthetic Merchant A", category = "Shopping"),
            tx(3, ms(2026, 12, 4), 50_000, pos = "Synthetic Merchant B", category = "Food & Dining"),
            tx(4, ms(2026, 12, 5), 5_000, pos = "Synthetic Merchant C", category = "Shopping"),
            tx(5, ms(2026, 12, 6), 4_000, pos = "Synthetic Merchant D", category = "Shopping"),
            tx(6, ms(2026, 12, 7), 3_000, pos = "Synthetic Merchant E", category = "Shopping"),
            tx(7, ms(2026, 12, 8), 2_000, pos = "Synthetic Merchant F", category = "Shopping"),
        )

        val summary = derive(all)

        assertEquals(84_000L, summary.costsPaise)
        assertEquals(5, summary.topPayees.size)
        assertEquals(
            listOf(
                "Synthetic Merchant B",
                "Synthetic Merchant A",
                "Synthetic Merchant C",
                "Synthetic Merchant D",
                "Synthetic Merchant E",
            ),
            summary.topPayees.map { it.label },
        )
        assertEquals(listOf(50_000L, 20_000L, 5_000L, 4_000L, 3_000L), summary.topPayees.map { it.amountPaise })
        assertEquals(listOf(1, 2, 1, 1, 1), summary.topPayees.map { it.count })
        assertEquals(60, summary.topPayees[0].sharePercent)
        assertEquals(24, summary.topPayees[1].sharePercent)
        assertEquals(listOf("Food & Dining", "Shopping"), summary.topCategories.map { it.label })
        assertEquals(listOf(50_000L, 34_000L), summary.topCategories.map { it.amountPaise })
    }

    @Test
    fun `excluded debit is not a business cost`() {
        val all = listOf(
            tx(1, ms(2026, 12, 11), 30_000, pos = "Synthetic Trader A", category = "Shopping")
                .copy(excludeFromExpense = true),
            tx(2, ms(2026, 12, 12), 10_000, pos = "Synthetic Trader B", category = "Shopping"),
        )

        val summary = derive(all)

        assertEquals(10_000L, summary.costsPaise)
        assertEquals(listOf("Synthetic Trader B"), summary.topPayees.map { it.label })
    }

    @Test
    fun `account key encoding round trips and empty means all`() {
        assertNull(decodeAccountKey(encodeAccountKey(null)))
        assertEquals(biz, decodeAccountKey(encodeAccountKey(biz)))
        assertEquals(secondBiz, decodeAccountKey(encodeAccountKey(secondBiz)))
    }
}
