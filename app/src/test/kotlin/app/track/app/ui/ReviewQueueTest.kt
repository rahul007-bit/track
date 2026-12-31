package app.track.app.ui

import app.track.app.NeedsReviewEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReviewQueueTest {

    private val spendBody = "Rs 450 debited from A/c XX1234 at SYNTHETIC STORE."
    private val incomeBody = "Rs 1200.00 credited to A/c XX1234 as salary for December."
    private val billBody = "Your synthetic card bill of Rs 2,500 is due on 05 Jan."
    private val upcomingBody = "Rs 799 will be debited from A/c XX1234 on 10 Jan for your synthetic plan."
    private val serviceBody = "Your service request has been updated. Reference 8842."
    private val deliveryBody = "Your synthetic parcel of Rs 999 will reach you today between 4 and 6 pm."

    private fun row(
        id: Long,
        body: String,
        sender: String = "AD-SYNTHETIC",
        reason: String = "no_sender_rule",
        smsTimeMs: Long = 1_000L + id,
        dismissed: Boolean = false,
        dismissedReason: String? = null,
    ) = NeedsReviewEntity(
        id = id,
        smsFingerprint = "synthetic-review-$id",
        sender = sender,
        body = body,
        reason = reason,
        smsTimeMs = smsTimeMs,
        dismissed = dismissed,
        dismissedReason = dismissedReason,
    )

    private fun kindOf(row: NeedsReviewEntity): ReviewGuessKind =
        inferReviewSuggestion(row.sender, row.body).kind

    @Test
    fun onlyTheFourFinancialKindsAreActionable() {
        assertTrue(ReviewGuessKind.TXN_SPEND.isActionableReviewKind())
        assertTrue(ReviewGuessKind.TXN_INCOME.isActionableReviewKind())
        assertTrue(ReviewGuessKind.BILL.isActionableReviewKind())
        assertTrue(ReviewGuessKind.UPCOMING.isActionableReviewKind())
        assertFalse(ReviewGuessKind.UNCLEAR.isActionableReviewKind())
        assertFalse(ReviewGuessKind.NOT_TXN.isActionableReviewKind())
    }

    @Test
    fun allFourFinancialKindsStayActionable() {
        val rows = listOf(
            row(1, spendBody),
            row(2, incomeBody),
            row(3, billBody),
            row(4, upcomingBody),
        )

        assertEquals(
            listOf(
                ReviewGuessKind.TXN_SPEND,
                ReviewGuessKind.TXN_INCOME,
                ReviewGuessKind.BILL,
                ReviewGuessKind.UPCOMING,
            ),
            rows.map(::kindOf),
        )
        assertEquals(rows, actionableReviewItems(rows))
    }

    @Test
    fun unclearUnfamiliarSenderWithoutAmountIsNotActionable() {
        val item = row(1, serviceBody, reason = "no_sender_rule")

        assertEquals(ReviewGuessKind.UNCLEAR, kindOf(item))
        assertTrue(actionableReviewItems(listOf(item)).isEmpty())
    }

    @Test
    fun deliveryUpdateCopyIsTriagedNotActionable() {
        val item = row(1, deliveryBody, reason = "sender_no_pattern_match")

        assertEquals(ReviewGuessKind.NOT_TXN, kindOf(item))
        assertTrue(actionableReviewItems(listOf(item)).isEmpty())
    }

    @Test
    fun notTransactionLogCopyIsNeverActionable() {
        val rows = listOf(
            row(1, "123456 is your OTP to log in to Synthetic Bank. Do not share it with anyone."),
            row(2, "Flat 50% off on synthetic accessories. Use promo code SAVE50. Unsubscribe anytime."),
            row(3, "Your booking for the synthetic stay is confirmed. PNR 1234567."),
            row(4, "Your policy documents are ready to view in the synthetic app."),
            row(5, "Rate your stay with Synthetic Hotels. Tell us how we did."),
            row(6, "Power supply will be interrupted in your area tomorrow from 10 am to 2 pm."),
        )

        assertEquals(List(rows.size) { ReviewGuessKind.NOT_TXN }, rows.map(::kindOf))
        assertTrue(actionableReviewItems(rows).isEmpty())
    }

    @Test
    fun dismissedCredibleSpendIsExcludedForEveryDismissReason() {
        val reasons = listOf("auto", "user", "sender", "resolved", "parsed", "legacy")
        val rows = reasons.mapIndexed { index, reason ->
            row(
                id = 10L + index,
                body = spendBody,
                dismissed = true,
                dismissedReason = reason,
            )
        }

        assertEquals(List(rows.size) { ReviewGuessKind.TXN_SPEND }, rows.map(::kindOf))
        assertTrue(actionableReviewItems(rows).isEmpty())

        val pending = row(99, spendBody)
        assertEquals(listOf(pending), actionableReviewItems(rows + pending))
    }

    @Test
    fun actionableItemsKeepInputOrder() {
        val rows = listOf(
            row(1, spendBody),
            row(2, "Flat 50% off on synthetic accessories. Use promo code SAVE50."),
            row(3, incomeBody),
            row(4, serviceBody),
            row(5, billBody, smsTimeMs = 9_000L),
            row(6, upcomingBody, dismissed = true, dismissedReason = "user"),
            row(7, spendBody, smsTimeMs = 500L),
        )

        assertEquals(listOf(1L, 3L, 5L, 7L), actionableReviewItems(rows).map { it.id })
    }

    @Test
    fun emptyInputYieldsEmptyOutput() {
        assertTrue(actionableReviewItems(emptyList()).isEmpty())
    }

    @Test
    fun actionableCacheMatchesDirectClassificationAcrossClear() {
        clearReviewTriageCache()
        val first = row(201, spendBody)
        val second = row(202, "Random non-financial notice without amounts")
        val batch = listOf(first, second)

        assertEquals(listOf(first), actionableReviewItems(batch))
        // Repeated call hits cached classification cleanly; clearing recomputes identical result.
        assertEquals(listOf(first), actionableReviewItems(batch))
        clearReviewTriageCache()
        assertEquals(listOf(first), actionableReviewItems(batch))
    }
}
