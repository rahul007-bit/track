package app.track.app.ui

import app.track.app.BillAlertPaidEntity
import app.track.app.NeedsReviewEntity
import app.track.app.TransactionEntity
import app.track.core.parser.LinkKinds
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomeBillAlertsTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val december = YearMonth.of(2026, 12)
    private val billBody = "Your synthetic card bill of Rs 2,500 is due on 05 Jan."
    private val upcomingBody = "Rs 799 will be debited from your synthetic account on 10 Jan for a synthetic plan."

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        LocalDate.of(year, month, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        smsTimeMs: Long = ms(2026, 12, 10),
        dateMs: Long = smsTimeMs,
        smsType: String = "transaction",
        transactionCategory: String? = null,
        transactionType: String? = "upi",
        linkKind: String? = null,
        fingerprint: String = "synthetic-alert-$id",
        sender: String = "AD-SYNTHETIC-$id",
        pos: String? = "Synthetic Biller $id",
        amountPaise: Long = 100_000L + id,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = fingerprint,
        sender = sender,
        body = "Fully synthetic home bill alert transaction $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = smsTimeMs,
        smsType = smsType,
        pos = pos,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-home-bill-alert",
        entry = "Synthetic Utility",
        linkKind = linkKind,
    )

    private fun review(
        id: Long,
        body: String = billBody,
        smsTimeMs: Long = ms(2026, 12, 10),
        fingerprint: String = "synthetic-review-$id",
        sender: String = "AD-SYNTHETIC-REVIEW",
        dismissed: Boolean = false,
        dismissedReason: String? = if (dismissed) "user" else null,
    ) = NeedsReviewEntity(
        id = id,
        smsFingerprint = fingerprint,
        sender = sender,
        body = body,
        reason = "sender_no_pattern_match",
        smsTimeMs = smsTimeMs,
        dismissed = dismissed,
        dismissedReason = dismissedReason,
    )

    private fun alerts(
        transactions: List<TransactionEntity> = emptyList(),
        reviews: List<NeedsReviewEntity> = emptyList(),
        markers: List<BillAlertPaidEntity> = emptyList(),
    ): List<HomeBillAlert> = selectHomeBillAlerts(
        transactions = transactions,
        reviewRows = reviews,
        selectedMonth = december,
        zone = zone,
        markers = markers,
    )

    private fun marker(
        sourceType: String,
        sourceId: Long,
        paidAtMs: Long = ms(2026, 12, 20),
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
    fun selectedMonthUsesDueDateWithSmsTimeFallbackAndSuppliedZone() {
        val dueInSelectedMonth = tx(
            id = 1,
            smsType = "statement",
            smsTimeMs = ms(2026, 11, 30, 16, 30),
            dateMs = ms(2026, 12, 1, 0, 0),
        )
        val fallbackUpcoming = tx(
            id = 2,
            transactionCategory = "upcoming",
            smsTimeMs = ms(2026, 12, 2, 0, 15),
            dateMs = 0L,
        )
        val previousMonthByDueDate = tx(
            id = 3,
            smsType = "statement",
            smsTimeMs = ms(2026, 12, 1, 0, 30),
            dateMs = ms(2026, 11, 30, 23, 30),
        )
        val nextMonthByDueDate = tx(
            id = 4,
            transactionCategory = "upcoming",
            smsTimeMs = ms(2026, 12, 28, 10, 0),
            dateMs = ms(2027, 1, 1, 0, 15),
        )
        val includedReview = review(id = 5, smsTimeMs = ms(2026, 12, 1, 0, 45))
        val previousMonthReview = review(
            id = 6,
            body = upcomingBody,
            smsTimeMs = ms(2026, 11, 30, 23, 45),
        )

        val result = alerts(
            transactions = listOf(previousMonthByDueDate, nextMonthByDueDate, dueInSelectedMonth, fallbackUpcoming),
            reviews = listOf(previousMonthReview, includedReview),
        )

        assertEquals(
            listOf(
                "transaction:synthetic-alert-2",
                "review:synthetic-review-5",
                "transaction:synthetic-alert-1",
            ),
            result.map { it.id },
        )
        assertEquals(fallbackUpcoming.smsTimeMs, result.first().dateMs)
        assertEquals(dueInSelectedMonth.dateMs, result.last().dateMs)
    }

    @Test
    fun explicitStatementsAndUpcomingTransactionsExcludePaymentsAndResolutionNotices() {
        val statement = tx(id = 1, smsType = "statement", smsTimeMs = ms(2026, 12, 5))
        val upcoming = tx(id = 2, transactionCategory = "upcoming", smsTimeMs = ms(2026, 12, 6))
        val billPayment = tx(id = 3, transactionType = "bill_pay")
        val resolutions = listOf(
            tx(id = 4, smsType = "statement", linkKind = LinkKinds.BILL_CONFIRMATION),
            tx(id = 5, transactionCategory = "upcoming", linkKind = LinkKinds.BILL_SETTLED),
            tx(id = 6, smsType = "statement", linkKind = LinkKinds.DUPLICATE_NOTICE),
            tx(id = 8, transactionCategory = "upcoming", linkKind = LinkKinds.DUPLICATE_NOTICE),
        )
        val ordinarySpend = tx(id = 7)
        assertEquals(TxKind.BILL, classifyTx(billPayment))

        val result = alerts(listOf(ordinarySpend, billPayment, statement, upcoming) + resolutions)

        assertEquals(listOf(2L, 1L), result.map { it.transaction!!.id })
        assertEquals(listOf(ReviewGuessKind.UPCOMING, ReviewGuessKind.BILL), result.map { it.kind })
        assertTrue(result.all { it.reviewId == null })
    }

    @Test
    fun paidUtilityStatementStaysVisibleAsSettledHistory() {
        val paidStatement = tx(
            id = 1,
            smsType = "statement",
            pos = "Synthetic Electricity Board",
            linkKind = LinkKinds.BILL_SETTLED,
            smsTimeMs = ms(2026, 12, 5),
        )
        val paymentConfirmation = tx(
            id = 2,
            transactionType = "bill_pay",
            smsTimeMs = ms(2026, 12, 6),
        )

        val result = alerts(listOf(paymentConfirmation, paidStatement))

        assertEquals(listOf(1L), result.map { it.transaction!!.id })
        assertEquals(ReviewGuessKind.BILL, result.single().kind)
        assertTrue(result.single().settled)
    }

    @Test
    fun paidAutopayAlertStaysVisibleAsSettledHistory() {
        val paidAutopay = tx(
            id = 1,
            transactionCategory = "upcoming",
            pos = "Synthetic Streaming Subscription",
            linkKind = LinkKinds.AUTOPAY_ALERT,
            smsTimeMs = ms(2026, 12, 4),
            dateMs = ms(2026, 12, 5),
        )
        val debit = tx(
            id = 2,
            transactionType = "upi",
            pos = "Synthetic Streaming Subscription",
            smsTimeMs = ms(2026, 12, 5),
        )

        val result = alerts(listOf(debit, paidAutopay))

        assertEquals(listOf(1L), result.map { it.transaction!!.id })
        assertEquals(ReviewGuessKind.UPCOMING, result.single().kind)
        assertTrue(result.single().settled)
        assertEquals("Synthetic Streaming Subscription", result.single().title)
    }

    @Test
    fun transactionTitleUsesNonblankPosOtherwiseSender() {
        val electricityStatement = tx(
            id = 1,
            smsType = "statement",
            pos = "  Synthetic Electricity Board  ",
            sender = "AD-POWER-SYNTHETIC",
            smsTimeMs = ms(2026, 12, 8),
        )
        val senderFallback = tx(
            id = 2,
            transactionCategory = "upcoming",
            pos = "   ",
            sender = "AD-SYNTHETIC-FALLBACK",
            smsTimeMs = ms(2026, 12, 7),
        )

        val result = alerts(listOf(senderFallback, electricityStatement))

        assertEquals(listOf("Synthetic Electricity Board", "AD-SYNTHETIC-FALLBACK"), result.map { it.title })
    }

    @Test
    fun reviewBillAndUpcomingUseSuggestionsWhileDismissedAndUnclearAreExcluded() {
        val bill = review(id = 1, smsTimeMs = ms(2026, 12, 10))
        val upcoming = review(id = 2, body = upcomingBody, smsTimeMs = ms(2026, 12, 11))
        val dismissed = review(id = 3, smsTimeMs = ms(2026, 12, 12), dismissed = true)
        val unclear = review(
            id = 4,
            body = "Your synthetic account statement is ready to view.",
            smsTimeMs = ms(2026, 12, 13),
        )
        assertEquals(ReviewGuessKind.UNCLEAR, inferReviewSuggestion(unclear.sender, unclear.body).kind)

        val result = alerts(reviews = listOf(unclear, dismissed, bill, upcoming))

        assertEquals(listOf(2L, 1L), result.map { it.reviewId })
        assertEquals(listOf(ReviewGuessKind.UPCOMING, ReviewGuessKind.BILL), result.map { it.kind })
        assertEquals(listOf(79_900L, 250_000L), result.map { it.amountPaise })
        assertEquals(listOf("AD-SYNTHETIC-REVIEW", "AD-SYNTHETIC-REVIEW"), result.map { it.title })
        assertTrue(result.all { it.transaction == null })
    }

    @Test
    fun modelAllowsNullableReviewAmountAndRequiresOneAlertSource() {
        val reviewAlert = HomeBillAlert(
            id = "review:synthetic-no-amount",
            title = "AD-SYNTHETIC-REVIEW",
            amountPaise = null,
            smsTimeMs = ms(2026, 12, 10),
            kind = ReviewGuessKind.BILL,
            reviewId = 9L,
        )
        assertNull(reviewAlert.amountPaise)

        assertFailsWith<IllegalArgumentException> {
            HomeBillAlert(
                id = "invalid:no-source",
                title = "Synthetic",
                amountPaise = null,
                smsTimeMs = 1L,
                kind = ReviewGuessKind.BILL,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            HomeBillAlert(
                id = "invalid:two-sources",
                title = "Synthetic",
                amountPaise = null,
                smsTimeMs = 1L,
                kind = ReviewGuessKind.UPCOMING,
                transaction = tx(id = 10),
                reviewId = 10L,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            HomeBillAlert(
                id = "invalid:wrong-kind",
                title = "Synthetic",
                amountPaise = null,
                smsTimeMs = 1L,
                kind = ReviewGuessKind.TXN_SPEND,
                reviewId = 10L,
            )
        }
    }

    @Test
    fun parsedAlertWinsOverReviewWithTheSameFingerprint() {
        val sharedFingerprint = "synthetic-shared-fingerprint"
        val parsed = tx(
            id = 1,
            smsType = "statement",
            fingerprint = sharedFingerprint,
            smsTimeMs = ms(2026, 12, 14),
        )
        val duplicateReview = review(
            id = 1,
            fingerprint = sharedFingerprint,
            smsTimeMs = ms(2026, 12, 15),
        )
        val uniqueReview = review(id = 2, smsTimeMs = ms(2026, 12, 13))

        val result = alerts(listOf(parsed), listOf(uniqueReview, duplicateReview))

        assertEquals(2, result.size)
        assertEquals("transaction:$sharedFingerprint", result.first().id)
        assertEquals(parsed, result.first().transaction)
        assertEquals(listOf(2L), result.mapNotNull { it.reviewId })
    }

    @Test
    fun duplicateSourceFingerprintsCollapseToTheNewestItem() {
        val oldParsed = tx(
            id = 1,
            smsType = "statement",
            fingerprint = "synthetic-same-transaction",
            smsTimeMs = ms(2026, 12, 1),
        )
        val newParsed = tx(
            id = 2,
            smsType = "statement",
            fingerprint = "synthetic-same-transaction",
            smsTimeMs = ms(2026, 12, 2),
        )
        val oldReview = review(
            id = 1,
            fingerprint = "synthetic-same-review",
            smsTimeMs = ms(2026, 12, 3),
        )
        val newReview = review(
            id = 2,
            fingerprint = "synthetic-same-review",
            smsTimeMs = ms(2026, 12, 4),
        )

        val result = alerts(listOf(oldParsed, newParsed), listOf(oldReview, newReview))

        assertEquals(2, result.size)
        assertEquals(listOf(2L), result.mapNotNull { it.reviewId })
        assertEquals(listOf(2L), result.mapNotNull { it.transaction?.id })
    }

    @Test
    fun orderingUsesNewestTimeThenStableIdRegardlessOfInputOrder() {
        val tiedTime = ms(2026, 12, 20)
        val transactionA = tx(
            id = 1,
            smsType = "statement",
            fingerprint = "synthetic-order-a",
            smsTimeMs = tiedTime,
        )
        val transactionB = tx(
            id = 2,
            transactionCategory = "upcoming",
            fingerprint = "synthetic-order-b",
            smsTimeMs = tiedTime,
        )
        val tiedReview = review(
            id = 3,
            fingerprint = "synthetic-order-review-a",
            smsTimeMs = tiedTime,
        )
        val newestReview = review(
            id = 4,
            fingerprint = "synthetic-order-z",
            smsTimeMs = tiedTime + 60_000L,
        )
        val expectedIds = listOf(
            "review:synthetic-order-z",
            "review:synthetic-order-review-a",
            "transaction:synthetic-order-a",
            "transaction:synthetic-order-b",
        )

        val forward = alerts(
            listOf(transactionB, transactionA),
            listOf(tiedReview, newestReview),
        )
        val reversed = alerts(
            listOf(transactionA, transactionB),
            listOf(newestReview, tiedReview),
        )

        assertEquals(expectedIds, forward.map { it.id })
        assertEquals(forward, reversed)
    }

    @Test
    fun electricityCueCreatesReviewBillWithoutMerchantAllowlist() {
        val electricity = review(
            id = 1,
            sender = "AD-SYNTHETIC-ELECTRICITY",
            body = "Electricity for your synthetic home: Rs 1,234.56, amount due on 12 Dec.",
        )

        val result = alerts(reviews = listOf(electricity))

        assertEquals(1, result.size)
        assertEquals(ReviewGuessKind.BILL, result.single().kind)
        assertEquals(123_456L, result.single().amountPaise)
        assertEquals("AD-SYNTHETIC-ELECTRICITY", result.single().title)
    }

    @Test
    fun transactionMarkerSettlesOnlyItsAlertAndKeepsEverythingElse() {
        val statement = tx(id = 1, smsType = "statement", smsTimeMs = ms(2026, 12, 5))
        val upcoming = tx(id = 2, transactionCategory = "upcoming", smsTimeMs = ms(2026, 12, 6))
        val selected = alerts(listOf(statement, upcoming))

        val result = applyBillAlertPaidMarkers(
            alerts = selected,
            markers = listOf(marker(sourceType = "transaction", sourceId = 1L)),
        )

        val marked = result.single { it.transaction?.id == 1L }
        val untouched = result.single { it.transaction?.id == 2L }
        assertEquals(selected.map { it.id }, result.map { it.id })
        assertTrue(marked.settled)
        assertFalse(untouched.settled)
        assertEquals(selected.single { it.transaction?.id == 1L }.copy(settled = true), marked)
        assertEquals(selected.single { it.transaction?.id == 2L }, untouched)
    }

    @Test
    fun reviewMarkerSettlesOnlyItsReviewAlert() {
        val bill = review(id = 11, smsTimeMs = ms(2026, 12, 10))
        val upcoming = review(id = 12, body = upcomingBody, smsTimeMs = ms(2026, 12, 11))
        val selected = alerts(reviews = listOf(bill, upcoming))

        val result = applyBillAlertPaidMarkers(
            alerts = selected,
            markers = listOf(marker(sourceType = "review", sourceId = 11L)),
        )

        val marked = result.single { it.reviewId == 11L }
        val untouched = result.single { it.reviewId == 12L }
        assertTrue(marked.settled)
        assertFalse(untouched.settled)
        assertEquals(selected.single { it.reviewId == 11L }.copy(settled = true), marked)
        assertEquals(selected.single { it.reviewId == 12L }, untouched)
    }

    @Test
    fun resolvedReviewWithAManualMarkerStaysVisibleAsPaidHistory() {
        val paidByUser = review(
            id = 21,
            smsTimeMs = ms(2026, 12, 9),
            dismissed = true,
            dismissedReason = "resolved",
        )
        val dismissedByUser = review(
            id = 22,
            smsTimeMs = ms(2026, 12, 10),
            dismissed = true,
            dismissedReason = "user",
        )

        val result = alerts(
            reviews = listOf(paidByUser, dismissedByUser),
            markers = listOf(marker(sourceType = "review", sourceId = 21L)),
        )

        assertEquals(listOf(21L), result.mapNotNull { it.reviewId })
        assertTrue(result.single().settled)
    }

    @Test
    fun paidTransactionIdsIgnoreReviewAndUnknownSourceTypes() {
        val ids = billAlertPaidTransactionIds(
            listOf(
                marker(sourceType = "transaction", sourceId = 4L),
                marker(sourceType = "transaction", sourceId = 9L),
                marker(sourceType = "review", sourceId = 4L),
                marker(sourceType = "statement", sourceId = 10L),
            ),
        )

        assertEquals(setOf(4L, 9L), ids)
    }

    @Test
    fun markersForUnknownSourcesChangeNothing() {
        val selected = alerts(
            transactions = listOf(tx(id = 1, smsType = "statement")),
            reviews = listOf(review(id = 2)),
        )

        val result = applyBillAlertPaidMarkers(
            alerts = selected,
            markers = listOf(
                marker(sourceType = "transaction", sourceId = 99L),
                marker(sourceType = "review", sourceId = 98L),
                marker(sourceType = "statement", sourceId = 1L),
            ),
        )

        assertEquals(selected, result)
    }

    @Test
    fun markersDoNotLeakAcrossSourceKindsWithTheSameNumericId() {
        val transactionAlert = tx(id = 5, smsType = "statement", smsTimeMs = ms(2026, 12, 5))
        val reviewAlert = review(id = 5, smsTimeMs = ms(2026, 12, 6))
        val selected = alerts(listOf(transactionAlert), listOf(reviewAlert))

        val result = applyBillAlertPaidMarkers(
            alerts = selected,
            markers = listOf(marker(sourceType = "transaction", sourceId = 5L)),
        )

        assertTrue(result.single { it.transaction != null }.settled)
        assertFalse(result.single { it.reviewId != null }.settled)
    }

    @Test
    fun markerKeySeparatesSourcesAndSourcelessAlertsCannotExist() {
        val transactionAlert = alerts(listOf(tx(id = 3, smsType = "statement"))).single()
        val reviewAlert = alerts(reviews = listOf(review(id = 4))).single()

        assertEquals("transaction" to 3L, billAlertMarkerKey(transactionAlert))
        assertEquals("review" to 4L, billAlertMarkerKey(reviewAlert))
        assertFailsWith<IllegalArgumentException> {
            HomeBillAlert(
                id = "invalid:no-source",
                title = "Synthetic",
                amountPaise = null,
                smsTimeMs = ms(2026, 12, 10),
                kind = ReviewGuessKind.BILL,
            )
        }
    }

    @Test
    fun notificationSnapshotMatchesTheHomeAlertForTheSameRow() {
        val statement = tx(
            id = 7,
            smsType = "statement",
            pos = "Synthetic Electricity Board",
            smsTimeMs = ms(2026, 12, 5),
            dateMs = ms(2026, 12, 20),
            amountPaise = 250_000L,
        )
        val upcoming = tx(
            id = 8,
            transactionCategory = "upcoming",
            smsTimeMs = ms(2026, 12, 6),
            dateMs = ms(2026, 12, 18),
        )

        val snapshot = requireNotNull(homeBillAlertForTransaction(statement))
        val listed = alerts(listOf(statement)).single()

        assertEquals(listed, snapshot)
        assertEquals(ReviewGuessKind.BILL, snapshot.kind)
        assertEquals("Synthetic Electricity Board", snapshot.title)
        assertEquals(250_000L, snapshot.amountPaise)
        assertEquals(ms(2026, 12, 20), snapshot.dateMs)
        assertEquals(ReviewGuessKind.UPCOMING, requireNotNull(homeBillAlertForTransaction(upcoming)).kind)
    }

    @Test
    fun notificationSnapshotStaysSettledForPaidHistoryRowsOnly() {
        val paidStatement = tx(id = 1, smsType = "statement", linkKind = LinkKinds.BILL_SETTLED)
        val settledUpcoming = tx(
            id = 2,
            transactionCategory = "upcoming",
            linkKind = LinkKinds.BILL_SETTLED,
        )
        val ordinarySpend = tx(id = 3)
        val confirmation = tx(id = 4, smsType = "statement", linkKind = LinkKinds.BILL_CONFIRMATION)

        assertTrue(requireNotNull(homeBillAlertForTransaction(paidStatement)).settled)
        assertNull(homeBillAlertForTransaction(settledUpcoming))
        assertNull(homeBillAlertForTransaction(ordinarySpend))
        assertNull(homeBillAlertForTransaction(confirmation))
    }

    @Test
    fun notificationSnapshotNeverCarriesPaidMarkersByItself() {
        val statement = tx(id = 5, smsType = "statement")

        val snapshot = requireNotNull(homeBillAlertForTransaction(statement))

        assertFalse(snapshot.settled)
        assertEquals("transaction" to 5L, billAlertMarkerKey(snapshot))
        assertEquals(statement, snapshot.transaction)
    }
}
