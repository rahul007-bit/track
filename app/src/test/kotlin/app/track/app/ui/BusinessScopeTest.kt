package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.app.TxnScopes
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BusinessScopeTest {

    private val zone = ZoneId.systemDefault()
    private val axisBusiness = AccountKey("Axis Bank", "1234")

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        dateMs: Long,
        amountPaise: Long,
        entry: String = "HDFC Bank",
        pan: String? = "5678",
        transactionType: String? = "upi",
        transactionCategory: String? = null,
        pos: String? = "Synthetic Payee $id",
        category: String? = null,
        scope: String? = null,
    ): TransactionEntity = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-scope-$id",
        sender = "AD-SYNTHETIC",
        body = "Synthetic scope test SMS $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = dateMs,
        smsType = "transaction",
        pos = pos,
        pan = pan,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-scope",
        entry = entry,
        category = category,
        scope = scope,
    )

    private fun personalLedger(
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

    private fun deriveBusiness(
        transactions: List<TransactionEntity>,
        businessAccountKeys: Set<AccountKey> = emptySet(),
        selectedAccount: AccountKey? = null,
    ): BusinessSummary = deriveBusinessSummary(
        transactions = transactions,
        businessAccountKeys = businessAccountKeys,
        month = YearMonth.of(2026, 12),
        selectedAccount = selectedAccount,
        zone = zone,
        today = LocalDate.of(2026, 12, 20),
    )

    @Test
    fun `resolution follows account role`() {
        val businessAccountTx = tx(1, ms(2026, 12, 2), 10_000, entry = "Axis Bank", pan = "1234", pos = "Synthetic Trader")
        val personalAccountTx = tx(2, ms(2026, 12, 2), 10_000, pos = "Synthetic Cafe")
        val all = listOf(businessAccountTx, personalAccountTx)
        val keys = buildAccountKeyMap(all)
        val businessKeys = setOf(axisBusiness)

        assertEquals(TxnScopes.BUSINESS, resolveTxnScope(businessAccountTx, keys, businessKeys))
        assertEquals(TxnScopes.PERSONAL, resolveTxnScope(personalAccountTx, keys, businessKeys))
        assertTrue(isBusinessAccountTxn(businessAccountTx, keys, businessKeys))
        assertFalse(isBusinessAccountTxn(personalAccountTx, keys, businessKeys))
    }

    @Test
    fun `stored scope is ignored and account decides`() {
        val personalAccountBusinessScope = tx(
            id = 1,
            dateMs = ms(2026, 12, 5),
            amountPaise = 40_000,
            entry = "HDFC Bank",
            pan = "5678",
            pos = "Synthetic Shop",
            category = "Shopping",
            scope = TxnScopes.BUSINESS,
        )
        val businessAccountPersonalScope = tx(
            id = 2,
            dateMs = ms(2026, 12, 6),
            amountPaise = 30_000,
            entry = "Axis Bank",
            pan = "1234",
            pos = "Synthetic Supplier",
            category = "Shopping",
            scope = TxnScopes.PERSONAL,
        )
        val all = listOf(personalAccountBusinessScope, businessAccountPersonalScope)
        val businessKeys = setOf(axisBusiness)
        val keys = buildAccountKeyMap(all)

        assertEquals(TxnScopes.PERSONAL, resolveTxnScope(personalAccountBusinessScope, keys, businessKeys))
        assertEquals(TxnScopes.BUSINESS, resolveTxnScope(businessAccountPersonalScope, keys, businessKeys))
        assertTrue(isBusinessAccountTxn(businessAccountPersonalScope, keys, businessKeys))
        assertFalse(isBusinessAccountTxn(personalAccountBusinessScope, keys, businessKeys))
        assertEquals(setOf(2L), businessAccountTxnIds(all, businessKeys))

        val personal = personalLedger(all, businessAccountKeys = businessKeys)
        assertEquals(listOf(1L), personal.dateAndAccountFiltered.map { it.id })
        assertEquals(40_000L, personal.summary.spendsPaise)
        assertEquals(1, personal.excludedBusinessCount)

        val summary = deriveBusiness(all, businessAccountKeys = businessKeys)
        assertEquals(30_000L, summary.costsPaise)
        assertEquals(listOf("Synthetic Supplier"), summary.topPayees.map { it.label })
    }

    @Test
    fun `business setup and account summary labels`() {
        assertFalse(hasBusinessSetup(emptySet()))
        assertTrue(hasBusinessSetup(setOf(axisBusiness)))
        assertEquals("None", businessAccountsSummary(emptyList()))
        val business = BankAccountSetting("Axis Bank", "1234", "Axis Bank ••1234", isBusiness = true)
        assertEquals("Axis Bank ••1234", businessAccountsSummary(listOf(business)))
    }
}
