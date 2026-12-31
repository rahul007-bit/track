package app.track.app.ui

import app.track.app.BillAlertPaidEntity
import app.track.app.TransactionEntity
import app.track.core.parser.LinkKinds
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BillAlertPaidTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val nowMs = ms(2026, 12, 8, 9, 0)

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0): Long =
        LocalDate.of(year, month, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        amountPaise: Long = 250_000L,
        dateMs: Long = ms(2026, 12, 5),
        smsTimeMs: Long = dateMs,
        smsType: String = "transaction",
        transactionCategory: String? = null,
        linkKind: String? = null,
        linkedTxnId: Long? = null,
        pos: String = "Synthetic Payee $id",
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-paid-test-$id",
        sender = "AD-SYNTHETIC-$id",
        body = "Fully synthetic paid-marker test body $id.",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = smsTimeMs,
        smsType = smsType,
        pos = pos,
        transactionType = "upi",
        transactionCategory = transactionCategory,
        patternUid = "synthetic-paid-test",
        entry = "Synthetic Bank",
        linkedTxnId = linkedTxnId,
        linkKind = linkKind,
    )

    private fun transactionAlert(
        transaction: TransactionEntity,
        settled: Boolean = false,
    ) = HomeBillAlert(
        id = "transaction:${transaction.smsFingerprint}",
        title = transaction.pos ?: transaction.sender,
        amountPaise = transaction.amountPaise,
        smsTimeMs = transaction.smsTimeMs,
        dateMs = transaction.dateMs,
        kind = ReviewGuessKind.BILL,
        transaction = transaction,
        settled = settled,
    )

    private fun reviewAlert(
        reviewId: Long = 7L,
        amountPaise: Long? = 250_000L,
        settled: Boolean = false,
    ) = HomeBillAlert(
        id = "review:synthetic-review-$reviewId",
        title = "AD-SYNTHETIC-REVIEW",
        amountPaise = amountPaise,
        smsTimeMs = ms(2026, 12, 6),
        kind = ReviewGuessKind.BILL,
        reviewId = reviewId,
        settled = settled,
    )

    private fun marker(
        sourceType: String = "transaction",
        sourceId: Long = 1L,
        paidAtMs: Long = ms(2026, 12, 6),
        linkedTxnId: Long? = null,
        evidenceText: String? = null,
    ) = BillAlertPaidEntity(
        sourceType = sourceType,
        sourceId = sourceId,
        paidAtMs = paidAtMs,
        linkedTxnId = linkedTxnId,
        evidenceText = evidenceText,
    )

    @Test
    fun markerOnlyPaidBillSaysMarkedByYouWithoutAmount() {
        val bill = tx(id = 1L, smsType = "statement", dateMs = ms(2026, 12, 5))
        val alert = transactionAlert(bill, settled = true)
        val manual = marker(sourceType = "transaction", sourceId = 1L)
        val byId = mapOf(bill.id to bill)

        val paidTransaction = billAlertPaidTransaction(alert, byId, manual)

        assertNull(paidTransaction)
        assertEquals("Paid · marked by you", billAlertStatusLine(alert, paidTransaction, zone, nowMs, manual))
        assertNull(billAlertAmountPaise(alert, paidTransaction))
        assertNull(billAlertAmountText(alert, paidTransaction, amountsHidden = false))
    }

    @Test
    fun markerWithResolvedLinkShowsPaymentDateAndAmount() {
        val bill = tx(id = 1L, smsType = "statement", dateMs = ms(2026, 12, 5))
        val payment = tx(id = 2L, amountPaise = 249_500L, dateMs = ms(2026, 12, 7))
        val alert = transactionAlert(bill, settled = true)
        val manual = marker(sourceType = "transaction", sourceId = 1L, linkedTxnId = 2L)
        val byId = mapOf(bill.id to bill, payment.id to payment)

        val paidTransaction = billAlertPaidTransaction(alert, byId, manual)

        assertEquals(payment, paidTransaction)
        assertEquals("Paid Yesterday", billAlertStatusLine(alert, paidTransaction, zone, nowMs, manual))
        assertEquals(249_500L, billAlertAmountPaise(alert, paidTransaction))
        assertEquals("₹2,495", billAlertAmountText(alert, paidTransaction, amountsHidden = false))
    }

    @Test
    fun markerWithMissingLinkStaysHonestAndShowsNoAmount() {
        val bill = tx(id = 1L, smsType = "statement", dateMs = ms(2026, 12, 5))
        val alert = transactionAlert(bill, settled = true)
        val manual = marker(sourceType = "transaction", sourceId = 1L, linkedTxnId = 99L)

        val paidTransaction = billAlertPaidTransaction(alert, mapOf(bill.id to bill), manual)

        assertNull(paidTransaction)
        assertEquals("Paid · marked by you", billAlertStatusLine(alert, paidTransaction, zone, nowMs, manual))
        assertNull(billAlertAmountText(alert, paidTransaction, amountsHidden = false))
    }

    @Test
    fun linkEngineSettlementKeepsItsPaymentEvenWhenAMarkerExists() {
        val bill = tx(
            id = 1L,
            smsType = "statement",
            dateMs = ms(2026, 12, 5),
            linkKind = LinkKinds.BILL_SETTLED,
            linkedTxnId = 2L,
        )
        val payment = tx(id = 2L, amountPaise = 249_500L, dateMs = ms(2026, 12, 7))
        val alert = transactionAlert(bill, settled = true)
        val manual = marker(sourceType = "transaction", sourceId = 1L, linkedTxnId = 3L)
        val byId = mapOf(bill.id to bill, payment.id to payment, 3L to tx(id = 3L))

        val paidTransaction = billAlertPaidTransaction(alert, byId, manual)

        assertEquals(payment, paidTransaction)
        assertEquals("Paid Yesterday", billAlertStatusLine(alert, paidTransaction, zone, nowMs, manual))
        assertEquals(249_500L, billAlertAmountPaise(alert, paidTransaction))
    }

    @Test
    fun linkEngineSettlementWithoutAPaymentRowIgnoresTheMarker() {
        val bill = tx(
            id = 1L,
            smsType = "statement",
            dateMs = ms(2026, 12, 5),
            linkKind = LinkKinds.AUTOPAY_ALERT,
        )
        val alert = transactionAlert(bill, settled = true)
        val manual = marker(sourceType = "transaction", sourceId = 1L, linkedTxnId = 2L)
        val markerPayment = tx(id = 2L, amountPaise = 100_000L, dateMs = ms(2026, 12, 6))

        val paidTransaction = billAlertPaidTransaction(
            alert = alert,
            transactionsById = mapOf(bill.id to bill, markerPayment.id to markerPayment),
            marker = manual,
        )

        assertNull(paidTransaction)
        assertEquals("Paid · bill from 5 Dec", billAlertStatusLine(alert, paidTransaction, zone, nowMs, manual))
        assertNull(billAlertAmountPaise(alert, paidTransaction))
    }

    @Test
    fun markerKeySeparatesTransactionAndReviewSourcesAndLookupMatches() {
        val transactionAlert = transactionAlert(tx(id = 3L, smsType = "statement"))
        val reviewAlert = reviewAlert(reviewId = 4L)
        val transactionMarker = marker(sourceType = "transaction", sourceId = 3L)
        val reviewMarker = marker(sourceType = "review", sourceId = 4L)
        val collidingReviewMarker = marker(sourceType = "review", sourceId = 3L)

        assertEquals("transaction" to 3L, billAlertMarkerKey(transactionAlert))
        assertEquals("review" to 4L, billAlertMarkerKey(reviewAlert))
        assertEquals(
            transactionMarker,
            billAlertMarker(transactionAlert, listOf(collidingReviewMarker, transactionMarker, reviewMarker)),
        )
        assertEquals(reviewMarker, billAlertMarker(reviewAlert, listOf(transactionMarker, reviewMarker)))
        assertNull(billAlertMarker(transactionAlert, listOf(reviewMarker)))
        assertNull(billAlertMarker(reviewAlert, listOf(transactionMarker)))
    }

    @Test
    fun undoClearsTheMarkerAndRestoresReviewRowsOnly() {
        val transactionAlert = transactionAlert(tx(id = 3L, smsType = "statement"))
        val reviewAlert = reviewAlert(reviewId = 4L)
        val transactionMarker = marker(sourceType = "transaction", sourceId = 3L)
        val reviewMarker = marker(sourceType = "review", sourceId = 4L)

        assertEquals(
            BillAlertPaidUndo(sourceType = "transaction", sourceId = 3L, reviewIdToRestore = null),
            billAlertPaidUndo(transactionAlert, transactionMarker),
        )
        assertEquals(
            BillAlertPaidUndo(sourceType = "review", sourceId = 4L, reviewIdToRestore = 4L),
            billAlertPaidUndo(reviewAlert, reviewMarker),
        )
        assertNull(billAlertPaidUndo(transactionAlert, null))
        assertNull(billAlertPaidUndo(reviewAlert, null))
        assertNull(billAlertPaidUndo(transactionAlert, reviewMarker))
        assertNull(billAlertPaidUndo(reviewAlert, transactionMarker))
    }

    @Test
    fun paidMarkerBuilderKeepsOriginalPaidTimeAndMergesEvidence() {
        val alert = reviewAlert(reviewId = 7L)
        val existing = marker(
            sourceType = "review",
            sourceId = 7L,
            paidAtMs = 1_000L,
            linkedTxnId = 2L,
            evidenceText = "old text",
        )

        val updated = assertNotNull(
            billAlertPaidMarker(
                alert = alert,
                existing = existing,
                paidAtMs = 9_999L,
                evidenceText = "  new text  ",
            ),
        )

        assertEquals(1_000L, updated.paidAtMs)
        assertEquals(2L, updated.linkedTxnId)
        assertEquals("new text", updated.evidenceText)
        assertEquals("review", updated.sourceType)
        assertEquals(7L, updated.sourceId)

        val fresh = assertNotNull(
            billAlertPaidMarker(
                alert = transactionAlert(tx(id = 3L, smsType = "statement")),
                existing = null,
                paidAtMs = 5_000L,
                linkedTxnId = 3L,
                evidenceText = "   ",
            ),
        )

        assertEquals(5_000L, fresh.paidAtMs)
        assertEquals(3L, fresh.linkedTxnId)
        assertEquals("transaction", fresh.sourceType)
        assertEquals(3L, fresh.sourceId)
        assertNull(fresh.evidenceText)
    }

    @Test
    fun linkCandidatesAreNewestFirstWithoutBillRowsOrTheAlertItself() {
        val alertTransaction = tx(id = 1L, smsType = "statement", dateMs = ms(2026, 12, 2))
        val oldPayment = tx(id = 2L, dateMs = ms(2026, 12, 1))
        val newPayment = tx(id = 3L, dateMs = ms(2026, 12, 3))
        val otherStatement = tx(id = 4L, smsType = "statement", dateMs = ms(2026, 12, 4))
        val upcoming = tx(id = 5L, transactionCategory = "upcoming", dateMs = ms(2026, 12, 5))
        val items = listOf(oldPayment, otherStatement, newPayment, upcoming, alertTransaction)

        val candidates = billAlertLinkCandidates(
            transactions = items,
            alert = transactionAlert(alertTransaction),
            limit = 10,
        )

        assertEquals(listOf(3L, 2L), candidates.map { it.id })
        assertEquals(listOf(3L), billAlertLinkCandidates(items, transactionAlert(alertTransaction), limit = 1).map { it.id })
        assertTrue(billAlertLinkCandidates(items, transactionAlert(alertTransaction), limit = 0).isEmpty())
    }

    @Test
    fun paidDraftKeepsTheStagedLinkAndTrimsTextForTheExplicitAction() {
        assertEquals(BillAlertPaidDraft(), billAlertPaidDraft(linkedTxnId = null, evidenceText = ""))
        assertEquals(BillAlertPaidDraft(), billAlertPaidDraft(linkedTxnId = null, evidenceText = "   "))
        assertEquals(
            BillAlertPaidDraft(linkedTxnId = 4L, evidenceText = "payment note"),
            billAlertPaidDraft(linkedTxnId = 4L, evidenceText = "  payment note  "),
        )
        assertEquals(
            BillAlertPaidDraft(linkedTxnId = 4L),
            billAlertPaidDraft(linkedTxnId = 4L, evidenceText = "  "),
        )
        assertEquals(500, billAlertPaidDraft(linkedTxnId = null, evidenceText = "x".repeat(600)).evidenceText?.length)
    }

    @Test
    fun amountTextHidesPaidAndUnpaidAmountsButKeepsUnclearWording() {
        val unpaid = transactionAlert(tx(id = 1L, smsType = "statement", amountPaise = 250_000L))
        val unclearReview = reviewAlert(reviewId = 2L, amountPaise = null)
        val markerSettled = transactionAlert(tx(id = 3L, smsType = "statement"), settled = true)

        assertEquals("••••", billAlertAmountText(unpaid, null, amountsHidden = true))
        assertEquals("₹2,500", billAlertAmountText(unpaid, null, amountsHidden = false))
        assertEquals("Amount unclear", billAlertAmountText(unclearReview, null, amountsHidden = false))
        assertEquals("••••", billAlertAmountText(unclearReview, null, amountsHidden = true))
        assertNull(billAlertAmountText(markerSettled, null, amountsHidden = true))
    }
}
