package app.track.core.parser

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class CardRepaymentWordingTest {
    private val today = LocalDate.of(2026, 12, 30)
    private fun type(text: String) = TextTransactionParser.parse(text, today)?.transactionType

    @Test
    fun `ordinary bank credits with a card advert stay credits`() {
        val texts = listOf(
            "Dear Customer, Rs.500.00 is credited to your account ending 1234 by UPI payment from TEST PAYER on 28-12-26. Apply for an Example Bank Credit Card today.",
            "UPI payment of Rs 750.00 received from TEST PAYER in your account XX1234. Get a lifetime free credit card, visit our website.",
            "You have received a payment of Rs.2,000 from TEST SHOP on 28-12-26 in A/c XX1234. Explore our credit cards and loans.",
            "Salary payment of Rs 50,000.00 credited to your account XX1234 on 30-12-26. Upgrade to our premium credit card.",
        )
        val wrong = texts.filter { type(it) !in setOf("credit", "upi_credit") }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `card repayments with usual extra lines stay repayments`() {
        val texts = listOf(
            "Dear Card Member, Thank you. We have received your payment of Rs 4,321.00 towards your Example Bank Credit Card ending 1234 on 28-12-26. Your total outstanding is Rs 0.00.",
            "Payment of INR 4,321.00 has been received towards your Example Credit Card XX1234 on 28-DEC-26. Your available limit is INR 95,000.00. View your statement in the app.",
            "Hi TEST USER, we received your payment of Rs. 4,321 for your credit card ending 1234. If the payment is pending in your bank, please wait 2 days.",
            "Dear Customer, Rs 4,321.00 has been credited to your Example Bank Credit Card ending 1234 as payment received on 28-12-26. Never miss a payment due date, set up autopay.",
            "Your credit card payment of Rs 4,321.00 was successful. Card ending 1234. Thank you for paying on time.",
        )
        val wrong = texts.filter { type(it) != "card_bill_payment" }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `dues and refunds never become repayments`() {
        val texts = listOf(
            "Your Example Bank Credit Card ending 1234 statement is ready. Total amount due Rs 4,321.00, payment due date 05-01-27. Ignore if payment already received.",
            "Refund of Rs 999.00 from TEST SHOP has been credited to your credit card ending 1234.",
            "Your payment of Rs 4,321.00 towards your credit card ending 1234 has failed. Amount will be credited back.",
        )
        val wrong = texts.filter { type(it) == "card_bill_payment" }
        assertEquals(emptyList(), wrong)
    }
}
