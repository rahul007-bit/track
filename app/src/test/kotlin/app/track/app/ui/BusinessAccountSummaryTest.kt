package app.track.app.ui

import app.track.app.AccountProfileEntity
import app.track.app.AccountRoles
import app.track.app.TransactionEntity
import app.track.core.parser.BusinessAccountCandidate
import app.track.core.parser.LinkKinds
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BusinessAccountSummaryTest {

    private val zone = ZoneId.systemDefault()

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        dateMs: Long,
        entry: String,
        pan: String?,
        amountPaise: Long,
        transactionType: String?,
        transactionCategory: String? = null,
        pos: String? = "Synthetic Merchant $id",
        category: String? = null,
        linkKind: String? = null,
        linkedTxnId: Long? = null,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-business-$id",
        sender = "AD-SYNTHETIC",
        body = "Synthetic business account test SMS $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = dateMs,
        smsType = "transaction",
        pos = pos,
        pan = pan,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-business",
        entry = entry,
        linkedTxnId = linkedTxnId,
        linkKind = linkKind,
        category = category,
    )

    private fun derive(
        transactions: List<TransactionEntity>,
        businessAccountKeys: Set<AccountKey> = emptySet(),
    ): LedgerDerived = deriveLedger(
        transactions = transactions,
        activeMonth = YearMonth.of(2026, 12),
        showAllMonths = false,
        dateFilter = DateFilter.None,
        selectedAccounts = emptySet(),
        cardBillingConfigs = emptyMap(),
        markers = emptyList(),
        businessAccountKeys = businessAccountKeys,
        currentMonth = YearMonth.of(2026, 12),
    )

    @Test
    fun `business account rows are excluded from personal totals while personal rows stay`() {
        val bizSettlement = tx(
            id = 1,
            dateMs = ms(2026, 12, 10),
            entry = "Axis Bank",
            pan = "1234",
            amountPaise = 500_000L,
            transactionType = "credit",
            transactionCategory = "phonepe_settlement",
            pos = "PhonePe Settlement",
        )
        val bizDebit = tx(
            id = 2,
            dateMs = ms(2026, 12, 11),
            entry = "Axis Bank",
            pan = "1234",
            amountPaise = 120_000L,
            transactionType = "upi",
            pos = "Synthetic Trader",
            category = "Shopping",
        )
        val personalDebit = tx(
            id = 3,
            dateMs = ms(2026, 12, 12),
            entry = "HDFC Bank",
            pan = "5678",
            amountPaise = 60_000L,
            transactionType = "upi",
            pos = "Synthetic Cafe",
            category = "Dining",
        )
        val personalCredit = tx(
            id = 4,
            dateMs = ms(2026, 12, 13),
            entry = "HDFC Bank",
            pan = "5678",
            amountPaise = 30_000L,
            transactionType = "credit",
            pos = "Synthetic Employer",
        )
        val all = listOf(bizSettlement, bizDebit, personalDebit, personalCredit)

        val personalOnly = derive(all, setOf(AccountKey("Axis Bank", "1234")))
        assertEquals(60_000L, personalOnly.summary.spendsPaise)
        assertEquals(30_000L, personalOnly.summary.creditsPaise)
        assertEquals(0L, personalOnly.summary.incomePaise)
        assertEquals(0L, personalOnly.summary.transfersPaise)
        assertEquals(listOf(3L, 4L), personalOnly.dateAndAccountFiltered.map { it.id })
        assertEquals(2, personalOnly.excludedBusinessCount)

        val unanswered = derive(all)
        assertEquals(180_000L, unanswered.summary.spendsPaise)
        assertEquals(530_000L, unanswered.summary.creditsPaise)
        assertEquals(setOf(1L, 2L, 3L, 4L), unanswered.dateAndAccountFiltered.map { it.id }.toSet())
        assertEquals(0, unanswered.excludedBusinessCount)
    }

    @Test
    fun `receipts linked to business settlements are treated as business rows`() {
        val bizSettlement = tx(
            id = 1,
            dateMs = ms(2026, 12, 10, 7),
            entry = "Axis Bank",
            pan = "1234",
            amountPaise = 500_000L,
            transactionType = "credit",
            transactionCategory = "phonepe_settlement",
            pos = "PhonePe Settlement",
        )
        val receipt = tx(
            id = 2,
            dateMs = ms(2026, 12, 9, 20),
            entry = "PhonePe",
            pan = null,
            amountPaise = 500_000L,
            transactionType = "internal_transfer",
            transactionCategory = "phonepe_receipt",
            pos = "Synthetic Payer",
            linkKind = LinkKinds.SETTLEMENT,
            linkedTxnId = bizSettlement.id,
        )
        val personal = tx(
            id = 3,
            dateMs = ms(2026, 12, 11),
            entry = "HDFC Bank",
            pan = "5678",
            amountPaise = 25_000L,
            transactionType = "upi",
        )
        val all = listOf(bizSettlement, receipt, personal)
        val businessKeys = setOf(AccountKey("Axis Bank", "1234"))

        val keyMap = buildAccountKeyMap(all)
        assertTrue(isBusinessAccountTxn(receipt, keyMap, businessKeys))
        assertEquals(setOf(1L, 2L), businessAccountTxnIds(all, businessKeys))
        assertFalse(isBusinessAccountTxn(personal, keyMap, businessKeys))

        val derived = derive(all, businessKeys)
        assertEquals(listOf(3L), derived.dateAndAccountFiltered.map { it.id })
        assertEquals(25_000L, derived.summary.spendsPaise)
        assertEquals(0L, derived.summary.creditsPaise)
        assertEquals(0L, derived.summary.transfersPaise)
    }

    @Test
    fun `unlinked receipts follow the business account that takes their provider's settlements`() {
        val bizSettlement = tx(
            id = 1,
            dateMs = ms(2026, 12, 10, 7),
            entry = "Axis Bank",
            pan = "1234",
            amountPaise = 400_000L,
            transactionType = "credit",
            transactionCategory = "phonepe_settlement",
            pos = "PhonePe Settlement",
        )
        val unlinkedReceipt = tx(
            id = 2,
            dateMs = ms(2026, 12, 12, 20),
            entry = "PhonePe",
            pan = null,
            amountPaise = 9_000L,
            transactionType = "internal_transfer",
            transactionCategory = "phonepe_receipt",
            pos = "Synthetic Payer",
        )
        val gpayReceipt = tx(
            id = 3,
            dateMs = ms(2026, 12, 12, 21),
            entry = "Google Pay",
            pan = null,
            amountPaise = 7_000L,
            transactionType = "internal_transfer",
            transactionCategory = "googlepay_receipt",
            pos = "Synthetic Payer",
        )
        val all = listOf(bizSettlement, unlinkedReceipt, gpayReceipt)
        val businessKeys = setOf(AccountKey("Axis Bank", "1234"))

        assertEquals(setOf(1L, 2L), businessAccountTxnIds(all, businessKeys))
        val derived = derive(all, businessKeys)
        assertEquals(listOf(3L), derived.dateAndAccountFiltered.map { it.id })
        assertEquals(7_000L, derived.summary.transfersPaise)

        val unanswered = derive(all)
        assertEquals(16_000L, unanswered.summary.transfersPaise)
    }

    @Test
    fun `month spend bars exclude business account transactions`() {
        val businessSpend = tx(
            id = 1,
            dateMs = ms(2026, 12, 5),
            entry = "Axis Bank",
            pan = "1234",
            amountPaise = 120_000L,
            transactionType = "upi",
        )
        val personalDecember = tx(
            id = 2,
            dateMs = ms(2026, 12, 8),
            entry = "HDFC Bank",
            pan = "5678",
            amountPaise = 60_000L,
            transactionType = "upi",
        )
        val personalNovember = tx(
            id = 3,
            dateMs = ms(2026, 11, 20),
            entry = "HDFC Bank",
            pan = "5678",
            amountPaise = 40_000L,
            transactionType = "upi",
        )
        val all = listOf(businessSpend, personalDecember, personalNovember)
        val excludedIds = businessAccountTxnIds(all, setOf(AccountKey("Axis Bank", "1234")))

        assertEquals(
            listOf(
                MonthSpendBar(YearMonth.of(2026, 11), 40_000L),
                MonthSpendBar(YearMonth.of(2026, 12), 60_000L),
            ),
            monthSpendBars(
                transactions = all,
                zone = zone,
                currentMonth = YearMonth.of(2026, 12),
                excludedTxnIds = excludedIds,
            ),
        )
    }

    @Test
    fun `only an unanswered candidate asks and only business role excludes`() {
        val candidate = BusinessAccountCandidate(
            entry = "Axis Bank",
            pan = "1234",
            score = 55,
            reasons = listOf("Gets PhonePe settlements most days"),
        )
        val personal = AccountProfileEntity("Axis Bank", "1234", AccountRoles.PERSONAL, 100L)
        val business = AccountProfileEntity("Axis Bank", "1234", AccountRoles.BUSINESS, 200L)

        assertEquals(candidate, unansweredBusinessCandidate(listOf(candidate), emptyList()))
        assertNull(unansweredBusinessCandidate(listOf(candidate), listOf(personal)))
        assertNull(unansweredBusinessCandidate(listOf(candidate), listOf(business)))
        assertTrue(businessAccountKeys(listOf(personal)).isEmpty())
        assertEquals(setOf(AccountKey("Axis Bank", "1234")), businessAccountKeys(listOf(business)))
    }

    @Test
    fun `business accounts summary lists marked accounts or none`() {
        val personal = BankAccountSetting("HDFC Bank", "5678", "HDFC Bank ••5678", isBusiness = false)
        val business = BankAccountSetting("Axis Bank", "8163", "Axis Bank ••8163", isBusiness = true)
        val secondBusiness = BankAccountSetting("ICICI Bank", "4321", "ICICI Bank ••4321", isBusiness = true)

        assertEquals("None", businessAccountsSummary(emptyList()))
        assertEquals("None", businessAccountsSummary(listOf(personal)))
        assertEquals("Axis Bank ••8163", businessAccountsSummary(listOf(personal, business)))
        assertEquals(
            "Axis Bank ••8163 + 1 more",
            businessAccountsSummary(listOf(personal, business, secondBusiness)),
        )
    }
}
