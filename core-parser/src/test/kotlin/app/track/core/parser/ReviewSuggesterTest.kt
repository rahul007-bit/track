package app.track.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReviewSuggesterTest {

    private fun kind(body: String, sender: String? = null) =
        ReviewSuggester.suggest(sender, body).kind

    @Test
    fun suggestsMoneyEventsOnlyWhenAmountPresent() {
        assertEquals(
            ReviewSuggestionKind.SPEND,
            kind("Your A/C 123456 has a debit by transfer of Rs 295.00 on 18/11/26. Avl Bal Rs 2,530.32.-SBI"),
        )
        assertEquals(
            ReviewSuggestionKind.SPEND,
            kind("Rs. 5,900.00 debited from ICICI Bank Acc XX111 on 13-May-26 NFS*CASH WDL*. Bal Rs. 10,590.65."),
        )
        assertEquals(
            ReviewSuggestionKind.INCOME,
            kind("ICICI Bank Account XX111 is credited with Rs 40,000.00 on 29-Aug-26 by Account linked to mobile number XXXXX00."),
        )
        assertEquals(
            ReviewSuggestionKind.BILL,
            kind("Bill for Torrent Power Sr No.00000000000 for Oct 2026 of Rs.2080 is due on 20/11."),
        )
        assertEquals(
            ReviewSuggestionKind.UPCOMING,
            kind("ICICI Bank SAVINGS Account XX111 will be debited for Rs 1510.00 on 07-Jun-26 towards Autopay for Service A."),
        )
    }

    @Test
    fun notificationWithoutAmountIsNotAMoneyEvent() {
        val cases = listOf(
            "Your NSDL CAS for the month of Mar 26 has been sent on your registered email ID.",
            "Dear Guest, enjoying your new purchase from VIJAY SALES? We would love to hear your feedback.",
            "The refund of full amount has been sent to bank for IRCTC txn ID 100000000000001 as ticket booking was not successful.",
            "Dear Customer Online Order ID 00000001 has been received. Outlet will ACCEPT/REJECT the order very soon.",
            "Port request is received for your mobile number 9000000001 from Airtel/Mumbai to Reliance-Jio/Mumbai.",
            "Your Mumbai - Chennai one way Trip is confirmed. Trip ID: 100000000001",
            "Dear Customer, As per regulatory guidelines, policy details: Renewal Due Date 2028-05-14.",
            "Your passbook balance against AAAAA**************0000 is Rs. 12,345/-. Contribution of Rs. 1,234/- has been received.",
        )
        for (body in cases) {
            val suggestion = ReviewSuggester.suggest(body)
            assertTrue(
                suggestion.kind == ReviewSuggestionKind.NOT_TXN ||
                    suggestion.kind == ReviewSuggestionKind.UNCLEAR,
                body,
            )
            assertNull(suggestion.amountPaise, body)
        }
    }

    @Test
    fun triageBeatsAmountCues() {
        assertEquals(
            ReviewSuggestionKind.NOT_TXN,
            kind("Your JioHotstar Mobile subscription is now active for 28 days."),
        )
        assertEquals(
            ReviewSuggestionKind.NOT_TXN,
            kind("Your ICICI Bank AutoPay mandate with Service A is successfully created for Rs 1000.00."),
        )
        assertEquals(
            ReviewSuggestionKind.NOT_TXN,
            kind("Dear Customer, policy details: Renewal Due Date 2028-05-14."),
        )
    }

    @Test
    fun loanAndEmiOffersAreNotActionableBills() {
        val cases = listOf(
            "Congratulations! You are pre-approved for a personal loan of Rs. 5,00,000 with flexible EMIs. Apply now and get funds in 24 hours.",
            "Convert your purchase of Rs 24,999 into easy EMIs of Rs 2,083/month. Reply YES to convert now.",
            "Dear Customer, you are eligible for a top-up loan of Rs 1,50,000. Repay in 24 EMIs. Call or apply online today.",
        )
        for (body in cases) {
            val suggestion = ReviewSuggester.suggest(body)
            assertEquals(ReviewSuggestionKind.NOT_TXN, suggestion.kind, body)
            assertNull(suggestion.amountPaise, body)
        }
    }

    @Test
    fun genuineLoanAndEmiEventsStayActionable() {
        val cases = listOf(
            "ICICI Bank Acct XX789 debited for Rs 4,499.00 on 05-Dec-26 towards EMI for Loan A/C XX123. Bal Rs 21,000.00.",
            "ICICI Bank SAVINGS Account XX111 will be debited for Rs 1,510.00 on 07-Dec-26 towards EMI for Loan A/C XX123.",
            "ICICI Bank Acct XX789 credited with Rs 50,000.00 on 05-Dec-26 as disbursal of personal loan A/C XX123.",
            "Your personal loan of Rs 2,00,000 has been disbursed to Acct XX789. EMI of Rs 4,499 starts 05-Jan-27.",
            "Your credit card statement for A/C XX789 has a total due of Rs 12,499 by 20-Dec-26. Convert it into easy EMIs to save interest.",
        )
        for (body in cases) {
            assertNotEquals(ReviewSuggestionKind.NOT_TXN, ReviewSuggester.suggest(body).kind, body)
        }
    }

    @Test
    fun senderLevelTriageForAdvisorySenders() {
        assertEquals(
            ReviewSuggestionKind.NOT_TXN,
            kind("Hindi advisory text that carries no recognisable amount.", sender = "AD-AIRDOT-S"),
        )
    }

    @Test
    fun promotionalCopyIsNotAnActionableMoneyEvent() {
        val promos = listOf(
            "AD-650025" to "Shop your heart out, get up to Rs. 1,234 cashback on your favourite shopping apps with Airtel Payments Bank https://shop.example/help",
            "VM-197007" to "Holi hai! Spin the wheel & get a chance to win Rs. 1,234 Cashback! Play Now: https://pay.example/help",
            "AM-AIRTEL" to "Upto Rs. 1,234 cashback for you!",
            "AX-ARTLAD" to "Dear Customer, You are pre-qualified for a Sample Bank Credit Card with credit limit up to Rs. 1,234 and annual cashback up to Rs. 1,234. Apply now.",
        )
        for ((sender, body) in promos) {
            val suggestion = ReviewSuggester.suggest(sender, body)
            assertEquals(ReviewSuggestionKind.NOT_TXN, suggestion.kind, body)
            assertNull(suggestion.amountPaise, body)
        }
    }

    @Test
    fun unknownNumericAndAlphanumericSendersKeepTransactionWordingActionable() {
        assertEquals(
            ReviewSuggestionKind.SPEND,
            kind("Rs 500 debited from A/c XX123 on 05-Jan-27. Avl Bal Rs 1,500.00.", sender = "56321"),
        )
        assertEquals(
            ReviewSuggestionKind.SPEND,
            kind("Rs 250 paid to Sample Store from your A/c XX123 on 05-Jan-27.", sender = "XX-ABC123-S"),
        )
    }

    @Test
    fun realCashbackCreditStaysActionable() {
        assertEquals(
            ReviewSuggestionKind.INCOME,
            kind("Rs 50 cashback credited to your A/c XX123 on 05-Jan-27.", sender = "AD-650025"),
        )
    }

    @Test
    fun spendWithConvertToFlexiEmiOfferIsSpendNotBill() {
        assertEquals(
            ReviewSuggestionKind.SPEND,
            kind(
                "Spent INR 3000 using Sample Bank Credit Card no. XX0001 on 14-12-26 at SAMPLE STORE. Avl limit: INR 50000. To convert the transaction to FLEXI EMI, visit https://bank.example/emi",
                sender = "AX-SYNTH-S",
            ),
        )
    }
}
