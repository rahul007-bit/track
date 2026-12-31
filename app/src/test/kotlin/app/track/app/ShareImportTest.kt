package app.track.app

import app.track.core.parser.ReviewSuggestionKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShareImportTest {

    @Test
    fun `plain text is trimmed and kept as the body`() {
        assertEquals(
            "Paid ₹499 to SYNTHETIC CAFE",
            SharedText.compose(
                subject = null,
                body = "  Paid ₹499 to SYNTHETIC CAFE \n",
                html = false,
            ),
        )
    }

    @Test
    fun `email subject is prepended once`() {
        assertEquals(
            "Synthetic Bank alert\n\nRs 499 debited",
            SharedText.compose("Synthetic Bank alert", "Rs 499 debited", html = false),
        )
        assertEquals(
            "Synthetic Bank alert: Rs 499 debited",
            SharedText.compose(
                "Synthetic Bank alert",
                "Synthetic Bank alert: Rs 499 debited",
                html = false,
            ),
        )
    }

    @Test
    fun `html shares are converted and non breaking spaces collapse`() {
        val html = "<div>Payment of&nbsp;₹1,200 to <b>SYNTHETIC MART</b></div>"
        var converted = false
        val text = SharedText.compose(
            subject = null,
            body = html,
            html = true,
            htmlToPlain = { source ->
                converted = true
                source
                    .replace("<div>", "")
                    .replace("</div>", "")
                    .replace("<b>", "")
                    .replace("</b>", "")
                    .replace("&nbsp;", "\u00A0")
            },
        )
        assertTrue(converted)
        assertEquals("Payment of ₹1,200 to SYNTHETIC MART", text)
    }

    @Test
    fun `html conversion is skipped for plain text`() {
        var converted = false
        val text = SharedText.compose(
            subject = null,
            body = "Rs 200 paid at SYNTHETIC STORE",
            html = false,
            htmlToPlain = { converted = true; it },
        )
        assertFalse(converted)
        assertEquals("Rs 200 paid at SYNTHETIC STORE", text)
    }

    @Test
    fun `blank shares are ignored`() {
        assertNull(SharedText.compose(null, null, html = false))
        assertNull(SharedText.compose(null, "   \n\t ", html = false))
        assertNull(SharedText.compose(null, "<div></div>", html = true) { "" })
        assertNull(SharedText.compose("Only a subject", "", html = false))
    }

    @Test
    fun `long shares are capped at the parser limit`() {
        val text = SharedText.compose(
            subject = null,
            body = "x".repeat(SharedText.MAX_LENGTH + 500),
            html = false,
        )
        assertEquals(SharedText.MAX_LENGTH, text?.length)
    }

    @Test
    fun `a pending share is not replaced by a replay`() {
        assertEquals("first", pendingShare("first", "second"))
        assertEquals("second", pendingShare(null, "second"))
        assertNull(pendingShare(null, ""))
        assertNull(pendingShare(null, null))
        assertEquals("later", pendingShare(null, "later"))
    }

    @Test
    fun `transaction-like texts map to the auto-filled sheet`() {
        val debited = analyzeSharedText(
            "Rs.1,249 debited from A/c XX1234 on 12 Dec 26 to SYNTHETIC MART. Avl Bal Rs 4,210.",
        )
        assertEquals(SharedImportOutcome.TRANSACTION, debited.outcome)
        assertEquals(ReviewSuggestionKind.SPEND, debited.suggestion.kind)
        assertEquals(124_900L, debited.candidate?.amountPaise)

        val credited = analyzeSharedText(
            "Rs 500 credited to your account from SYNTHETIC STUDIO on 12-12-2026.",
        )
        assertEquals(SharedImportOutcome.TRANSACTION, credited.outcome)
        assertEquals(ReviewSuggestionKind.INCOME, credited.suggestion.kind)

        val bill = analyzeSharedText("Your electricity bill of Rs 1,200 is due on 20 Dec 2026.")
        assertEquals(SharedImportOutcome.TRANSACTION, bill.outcome)
        assertEquals(ReviewSuggestionKind.BILL, bill.suggestion.kind)

        val upcoming = analyzeSharedText("Rs 999 will be debited from your account on 15 Dec 2026.")
        assertEquals(SharedImportOutcome.TRANSACTION, upcoming.outcome)
        assertEquals(ReviewSuggestionKind.UPCOMING, upcoming.suggestion.kind)
    }

    @Test
    fun `unclear text still opens the sheet with a check note`() {
        val withAmount = analyzeSharedText("Payment reference 4455 for Rs 1,200.")
        assertEquals(SharedImportOutcome.UNCLEAR, withAmount.outcome)
        assertEquals(ReviewSuggestionKind.UNCLEAR, withAmount.suggestion.kind)
        assertEquals(
            "Couldn't tell if money came in or went out. Check the details.",
            sharedImportNote(withAmount.outcome, fillMessage = "Filled ₹1,200"),
        )

        val withoutAmount = analyzeSharedText("Lunch tomorrow at 1 pm?")
        assertEquals(SharedImportOutcome.UNCLEAR, withoutAmount.outcome)
        assertNull(withoutAmount.candidate)
        assertEquals(
            "Couldn't tell if money came in or went out. Check the amount and details.",
            sharedImportNote(withoutAmount.outcome, fillMessage = null),
        )
    }

    @Test
    fun `not-a-transaction text shows the result state`() {
        for (text in listOf(
            "Your OTP for login is 482913. Do not share it with anyone.",
            "Flat 50% off on all plans this week. Unsubscribe anytime.",
            "Your order has been received. We will get in touch soon.",
        )) {
            val analysis = analyzeSharedText(text)
            assertEquals(SharedImportOutcome.NOT_TRANSACTION, analysis.outcome, text)
            assertNull(sharedImportNote(analysis.outcome, fillMessage = null))
        }
    }

    @Test
    fun `multi-part share picks the first usable text and rejects other actions`() {
        assertEquals(
            "Synthetic subject\n\nRs 499 debited",
            sharedShareText(
                action = SHARE_ACTION_SEND,
                htmlType = false,
                subject = "Synthetic subject",
                parts = listOf("Rs 499 debited", "Second part ignored"),
            ),
        )
        assertEquals(
            "Rs 750 paid at SYNTHETIC STORE",
            sharedShareText(
                action = SHARE_ACTION_SEND_MULTIPLE,
                htmlType = false,
                subject = null,
                parts = listOf("   ", null, "Rs 750 paid at SYNTHETIC STORE", "Later part"),
            ),
        )
        assertEquals(
            "Payment of ₹1,200 to SYNTHETIC MART",
            sharedShareText(
                action = SHARE_ACTION_SEND,
                htmlType = true,
                subject = null,
                parts = listOf("<b>Payment of&amp;nbsp;₹1,200 to SYNTHETIC MART</b>"),
                htmlToPlain = { source ->
                    source
                        .replace("<b>", "")
                        .replace("</b>", "")
                        .replace("&amp;nbsp;", "&nbsp;")
                        .replace("&nbsp;", "\u00A0")
                },
            ),
        )
        assertNull(
            sharedShareText(
                action = "android.intent.action.VIEW",
                htmlType = false,
                subject = null,
                parts = listOf("Rs 499 debited"),
            ),
        )
        assertNull(
            sharedShareText(
                action = SHARE_ACTION_SEND,
                htmlType = false,
                subject = "Only a subject",
                parts = listOf(null),
            ),
        )
    }

    @Test
    fun `transaction note keeps the filled line or asks for a check`() {
        assertEquals(
            "Filled ₹1,249 · Groceries",
            sharedImportNote(SharedImportOutcome.TRANSACTION, "Filled ₹1,249 · Groceries"),
        )
        assertEquals(
            "Check the details.",
            sharedImportNote(SharedImportOutcome.TRANSACTION, null),
        )
    }
}
