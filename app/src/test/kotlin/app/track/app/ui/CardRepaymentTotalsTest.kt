package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.LinkKinds
import kotlin.test.Test
import kotlin.test.assertEquals

class CardRepaymentTotalsTest {

    private fun entity(
        id: Long,
        entry: String,
        type: String,
        amountPaise: Long,
        linkKind: String? = null,
        linkedTxnId: Long? = null,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "card-total-$id",
        sender = if (id == 2L) "MAIL-gmail" else "AD-SYNTH-S",
        body = "Synthetic card repayment row $id",
        amountPaise = amountPaise,
        dateMs = 1_790_000_000_000L + id,
        smsTimeMs = 1_790_000_000_000L + id,
        smsType = "transaction",
        pos = if (id == 2L) "Slice Card Bill" else "slice small fin",
        pan = null,
        transactionType = type,
        transactionCategory = null,
        patternUid = if (id == 2L) "notification_text" else "synthetic",
        entry = entry,
        linkedTxnId = linkedTxnId,
        linkKind = linkKind,
    )

    @Test
    fun `bank debit linked to email card repayment counts once as transfer not spend or income`() {
        val debit = entity(1, "ICICI Bank", "upi", 432_189L, LinkKinds.CARD_REPAYMENT, 2L)
        val emailCard = entity(2, "Slice", "card_bill_payment", 432_189L)
        val rows = listOf(debit, emailCard)
        assertEquals(TxKind.TRANSFER, classifyTx(debit))
        assertEquals(TxKind.TRANSFER, classifyTx(emailCard))
        val summary = summarizeTransactions(rows, linkedTransactionChildren(rows))
        assertEquals(0L, summary.spendsPaise)
        assertEquals(0L, summary.incomePaise)
        assertEquals(0L, summary.creditsPaise)
        assertEquals(432_189L, summary.transfersPaise)
        assertEquals(1, summarizeTransactionsBreakdown(rows, linkedTransactionChildren(rows)).transferItems.size)
    }
}
