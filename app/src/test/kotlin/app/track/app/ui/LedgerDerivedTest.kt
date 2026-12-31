package app.track.app.ui

import app.track.app.BillAlertPaidEntity
import app.track.app.TransactionEntity
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

class LedgerDerivedTest {

    private fun transaction(
        id: Long,
        smsType: String = "transaction",
        transactionType: String? = "upi",
        transactionCategory: String? = null,
        amountPaise: Long = 25_000L,
        pos: String = "Synthetic Merchant $id",
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-derived-$id",
        sender = "AD-SYNTHETIC",
        body = "Synthetic ledger derivation SMS $id",
        amountPaise = amountPaise,
        dateMs = System.currentTimeMillis(),
        smsTimeMs = System.currentTimeMillis(),
        smsType = smsType,
        pos = pos,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-derived",
        entry = "Synthetic Bank",
    )

    private fun derive(
        transactions: List<TransactionEntity>,
        markers: List<BillAlertPaidEntity> = emptyList(),
    ): LedgerDerived = deriveLedger(
        transactions = transactions,
        activeMonth = YearMonth.now(),
        showAllMonths = false,
        dateFilter = DateFilter.None,
        selectedAccounts = emptySet(),
        cardBillingConfigs = emptyMap(),
        markers = markers,
    )

    @Test
    fun `paid marker removes a bill from the summary but keeps the row`() {
        val bill = transaction(id = 1, smsType = "statement", transactionType = "credit_card")
        val marker = BillAlertPaidEntity(sourceType = "transaction", sourceId = 1, paidAtMs = 0L)

        val unpaid = derive(listOf(bill))
        val paid = derive(listOf(bill), markers = listOf(marker))

        assertEquals(1, unpaid.summary.billCount)
        assertEquals(1, unpaid.dateAndAccountFiltered.size)
        assertEquals(0, paid.summary.billCount)
        assertEquals(1, paid.dateAndAccountFiltered.size)
    }

    @Test
    fun `ledger bundle keeps every row and the spend total`() {
        val spend = transaction(id = 2, amountPaise = 25_000L)
        val bill = transaction(
            id = 3,
            smsType = "statement",
            transactionType = "credit_card",
            amountPaise = 120_000L,
        )

        val derived = derive(listOf(spend, bill))

        assertEquals(setOf(2L, 3L), derived.transactionsById.keys)
        assertEquals(setOf(2L, 3L), derived.dateAndAccountFiltered.map { it.id }.toSet())
        assertEquals(listOf(2L), derived.recent.map { it.id })
        assertEquals(25_000L, derived.summary.spendsPaise)
        assertEquals(1, derived.summary.billCount)
    }
}
