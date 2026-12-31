package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.LinkKinds
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HomeBillAlertsPaidCardTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0): Long =
        LocalDate.of(year, month, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        amountPaise: Long,
        dateMs: Long,
        smsTimeMs: Long = dateMs,
        linkKind: String? = null,
        linkedTxnId: Long? = null,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-paid-$id",
        sender = "AD-SYNTHETIC-$id",
        body = "Synthetic statement body.",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = smsTimeMs,
        smsType = "statement",
        pos = "Synthetic Biller",
        transactionType = "card_bill",
        transactionCategory = null,
        patternUid = "synthetic",
        entry = "Synthetic Bank",
        linkedTxnId = linkedTxnId,
        linkKind = linkKind,
    )

    private fun alert(transaction: TransactionEntity, settled: Boolean) = HomeBillAlert(
        id = "transaction:${transaction.smsFingerprint}",
        title = "Synthetic Biller",
        amountPaise = transaction.amountPaise,
        smsTimeMs = transaction.smsTimeMs,
        dateMs = transaction.dateMs,
        kind = ReviewGuessKind.BILL,
        transaction = transaction,
        settled = settled,
    )

    private fun byId(vararg transactions: TransactionEntity): Map<Long, TransactionEntity> =
        transactions.associateBy { it.id }

    private val nowMs = ms(2026, 12, 8, 9, 0)

    @Test
    fun `an unpaid bill keeps its due wording and statement amount`() {
        val bill = tx(
            id = 1L,
            amountPaise = 250_000L,
            dateMs = ms(2026, 12, 5),
            smsTimeMs = ms(2026, 12, 4, 10, 0),
        )
        val homeAlert = alert(bill, settled = false)
        assertEquals("Bill due · 5 Dec", billAlertStatusLine(homeAlert, null, zone, nowMs))
        assertEquals(250_000L, billAlertAmountPaise(homeAlert, null))
    }

    @Test
    fun `a settled bill shows the payment date and amount found by its link id`() {
        val bill = tx(
            id = 1L,
            amountPaise = 250_000L,
            dateMs = ms(2026, 12, 5),
            linkKind = LinkKinds.BILL_SETTLED,
            linkedTxnId = 2L,
        )
        val payment = tx(id = 2L, amountPaise = 249_500L, dateMs = ms(2026, 12, 7))
        val unrelated = tx(id = 3L, amountPaise = 100_000L, dateMs = ms(2026, 12, 6))
        val homeAlert = alert(bill, settled = true)

        val paidTransaction = billAlertPaidTransaction(homeAlert, byId(bill, payment, unrelated))

        assertEquals(payment, paidTransaction)
        assertEquals("Paid Yesterday", billAlertStatusLine(homeAlert, paidTransaction, zone, nowMs))
        assertEquals(249_500L, billAlertAmountPaise(homeAlert, paidTransaction))
    }

    @Test
    fun `a settled bill whose payment row is missing shows the bill date and no paid amount`() {
        val bill = tx(
            id = 1L,
            amountPaise = 250_000L,
            dateMs = ms(2026, 12, 5),
            linkKind = LinkKinds.BILL_SETTLED,
            linkedTxnId = 2L,
        )
        val unrelated = tx(id = 3L, amountPaise = 100_000L, dateMs = ms(2026, 12, 6))
        val homeAlert = alert(bill, settled = true)

        val paidTransaction = billAlertPaidTransaction(homeAlert, byId(bill, unrelated))

        assertNull(paidTransaction)
        assertEquals("Paid · bill from 5 Dec", billAlertStatusLine(homeAlert, paidTransaction, zone, nowMs))
        assertNull(billAlertAmountPaise(homeAlert, paidTransaction))
    }

    @Test
    fun `a settled autopay alert without a link has no paid amount`() {
        val bill = tx(
            id = 1L,
            amountPaise = 250_000L,
            dateMs = ms(2026, 12, 5),
            linkKind = LinkKinds.AUTOPAY_ALERT,
        )
        val homeAlert = alert(bill, settled = true)

        val paidTransaction = billAlertPaidTransaction(homeAlert, byId(bill))

        assertNull(paidTransaction)
        assertEquals("Paid · bill from 5 Dec", billAlertStatusLine(homeAlert, paidTransaction, zone, nowMs))
        assertNull(billAlertAmountPaise(homeAlert, paidTransaction))
    }
}
