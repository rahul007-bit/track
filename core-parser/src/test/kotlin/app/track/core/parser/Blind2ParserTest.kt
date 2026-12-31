package app.track.core.parser

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class Blind2ParserTest {

    private val today = LocalDate.of(2026, 12, 30)

    private fun parseStrict(text: String): TextTransactionCandidate? =
        TextTransactionParser.parse(text, today, strict = true)

    private fun assertPayment(
        text: String,
        amountPaise: Long,
        direction: TextTxDirection,
        payee: String? = null,
        type: String? = null,
        date: LocalDate? = null,
        last4: String? = null,
        category: String? = null,
    ): TextTransactionCandidate {
        val c = parseStrict(text)
        assertNotNull(c, text)
        assertEquals(amountPaise, c.amountPaise, "amount: $text")
        assertEquals(direction, c.direction, "direction: $text")
        if (payee != null) assertEquals(payee, c.payee, "payee: $text")
        if (type != null) assertEquals(type, c.transactionType, "type: $text")
        if (date != null) assertEquals(date, c.date, "date: $text")
        if (last4 != null) assertEquals(last4, c.accountLast4, "last4: $text")
        if (category != null) assertEquals(category, c.category, "category: $text")
        return c
    }

    private fun assertNoPayment(text: String) {
        assertNull(parseStrict(text), text)
    }

    @Test
    fun `status words explaining a completed payment do not veto it`() {
        assertPayment(
            "A refund of Rs 750.00 has been credited to your account XX1234 for order returned.",
            75_000,
            TextTxDirection.INCOME,
            category = Categories.REFUND,
        )
        assertPayment(
            "Rs 2,000 has been credited to your account XX1234. Reversal of failed transaction dated 28-Dec-2026.",
            200_000,
            TextTxDirection.INCOME,
        )
        assertPayment(
            "Rs 1,999 refunded and credited to your account XX1234 for cancelled booking.",
            199_900,
            TextTxDirection.INCOME,
        )
        assertPayment(
            "You approved a UPI collect request and paid Rs 1,800 to Vikram Rao.",
            180_000,
            TextTxDirection.SPEND,
            payee = "Vikram Rao",
        )
    }

    @Test
    fun `failed payment with future refund is not a refund received`() {
        assertNoPayment("Your payment of Rs 500 failed. A refund of Rs 500 will be credited within 5-7 working days.")
        assertNoPayment("Your payment of Rs 500 failed and the refund of Rs 500 will be credited in 3 days.")
        assertNoPayment("Payment failed for order of Rs 750; refund will be credited later.")
        assertPayment(
            "Refund for failed payment of Rs 450 was credited to your account XX1234.",
            45_000,
            TextTxDirection.INCOME,
            category = Categories.REFUND,
        )
        assertPayment(
            "A refund for a failed payment of Rs 450 has been credited to your card ending 1234.",
            45_000,
            TextTxDirection.INCOME,
            category = Categories.REFUND,
        )
    }

    @Test
    fun `completed transaction done cleared executed and hinglish hindi verbs`() {
        assertPayment(
            "A transaction of INR 2,350.00 has been done on your SBI Debit Card ending 9012.",
            235_000,
            TextTxDirection.SPEND,
            type = "debit_card",
            last4 = "9012",
        )
        assertPayment(
            "Cheque No 000123 for Rs 45,000 has been cleared from your account XX1234. Payable to Metro Constructions.",
            4_500_000,
            TextTxDirection.SPEND,
            payee = "Metro Constructions",
        )
        assertPayment(
            "Your SIP of Rs 10,000 was executed on 12-Dec-2026.",
            1_000_000,
            TextTxDirection.SPEND,
            date = LocalDate.of(2026, 12, 12),
        )
        assertPayment(
            "Aapke khate XX7788 se Rs 3,000 ka payment Sharma Traders ko kiya gaya hai.",
            300_000,
            TextTxDirection.SPEND,
            payee = "Sharma Traders",
            last4 = "7788",
        )
        assertPayment(
            "Aapke khate se Rs 500 debit ho gaya hai.",
            50_000,
            TextTxDirection.SPEND,
        )
        assertPayment(
            "Aapke khate XX1234 me Rs 2,000 credit ho gaya hai.",
            200_000,
            TextTxDirection.INCOME,
        )
        assertPayment(
            "आपके खाते में Rs 500 जमा हुए।",
            50_000,
            TextTxDirection.INCOME,
        )
        assertPayment(
            "आपके खाते में Rs 500 प्राप्त हुए।",
            50_000,
            TextTxDirection.INCOME,
        )
        assertPayment(
            "आपके खाते से Rs 500 डेबिट हुआ।",
            50_000,
            TextTxDirection.SPEND,
        )
        assertPayment(
            "Rs 500 का भुगतान सफल हुआ।",
            50_000,
            TextTxDirection.SPEND,
        )
    }

    @Test
    fun `unknown label at line start does not swallow fields and currency spacings parse`() {
        val table = assertPayment(
            "Transaction: Amount: Rs.500/- | Merchant: Tea Stall | Account: XX9043 | Date: 30-Dec-2026",
            50_000,
            TextTxDirection.SPEND,
            payee = "Tea Stall",
            date = LocalDate.of(2026, 12, 30),
            last4 = "9043",
        )
        assertEquals(50_000L, table.amountPaise)

        assertPayment(
            "Refund credited to card: Rs 1,999 on 12-Dec-2026.",
            199_900,
            TextTxDirection.INCOME,
            category = Categories.REFUND,
        )
        assertNoPayment("Limit enhanced: Your credit limit is now Rs 50,000 on your card ending 1234.")
        assertPayment("INR500 debited from A/c XX1234 at Sample Shop.", 50_000, TextTxDirection.SPEND, payee = "Sample Shop")
        assertPayment("Rs500 spent at Sample Shop.", 50_000, TextTxDirection.SPEND, payee = "Sample Shop")
        assertPayment("Rs 500 only debited from A/c XX1234 at Sample Shop.", 50_000, TextTxDirection.SPEND, payee = "Sample Shop")
    }

    @Test
    fun `payee fields from context sentences and forwarded headers`() {
        assertPayment(
            "Rs 2,000 credited to your account XX1234 on 12-Dec-2026.\nAmount received from Aarav Shah via UPI",
            200_000,
            TextTxDirection.INCOME,
            payee = "Aarav Shah",
        )
        assertPayment(
            "Rs 900 credited to your account XX1234 on 12-Dec-2026.\nCredit from TECHNOVA SOLUTIONS",
            90_000,
            TextTxDirection.INCOME,
            payee = "TECHNOVA SOLUTIONS",
        )
        assertPayment(
            "Rs 500 debited from your account XX1234 on 12-Dec-2026 towards school fee payment to Delhi Public School.",
            50_000,
            TextTxDirection.SPEND,
            payee = "Delhi Public School",
        )
        assertPayment(
            "Rs 649 debited from your account XX1234 on 12-Dec-2026 for Netflix subscription.",
            64_900,
            TextTxDirection.SPEND,
            payee = "Netflix",
        )
        assertPayment(
            "From: Aarav Shah <aarav@example.com>\nSent: 12-Dec-2026\nTo: sample@example.com\n" +
                "Subject: Payment receipt\nRs 500 debited from your account XX1234 on 12-Dec-2026 to Sample Shop.",
            50_000,
            TextTxDirection.SPEND,
            payee = "Sample Shop",
        )
        assertPayment(
            "Rs 1,000 debited from your account XX1234 on 12-Dec-2026 towards wallet top-up of your Paytm Wallet.",
            100_000,
            TextTxDirection.TRANSFER,
            type = "internal_transfer",
            category = Categories.TRANSFERS,
        )
    }

    @Test
    fun `false payment sources are rejected`() {
        assertNoPayment(
            "Your chargeback case has been opened for a transaction of Rs 500. No amount has been credited back yet.",
        )
        assertNoPayment("Tax of Rs 1,100 has been deducted at source on interest income.")
        assertNoPayment("Your card balance is Rs 17,640. Cash withdrawal limit is Rs 50,000.")
        assertNoPayment("Card balance is Rs 17,640 and withdrawal limit is Rs 50,000.")
        assertNoPayment("I paid Rs 500 to Sample Shop yesterday.")
    }

    @Test
    fun `thirty varied status scoping cases both ways`() {
        val completed = listOf(
            Triple("Refund of Rs 750.00 credited to your account for returned order.", 75_000L, TextTxDirection.INCOME),
            Triple("Rs 300 credited to your account XX1234 for a cancelled subscription.", 30_000L, TextTxDirection.INCOME),
            Triple("Rs 450 refunded for failed transaction on your card ending 1234.", 45_000L, TextTxDirection.INCOME),
            Triple("Reversal of failed transaction: Rs 500 credited to your account XX1234.", 50_000L, TextTxDirection.INCOME),
            Triple("Rs 1,200 credited to your account XX1234 for a declined order.", 120_000L, TextTxDirection.INCOME),
            Triple("Refund for cancelled ticket of Rs 600 credited to your card ending 1234.", 60_000L, TextTxDirection.INCOME),
            Triple("You approved a payment request and paid Rs 700 to Sample Shop.", 70_000L, TextTxDirection.SPEND),
            Triple("Rs 500 debited from your account XX1234 for a cancelled booking penalty.", 50_000L, TextTxDirection.SPEND),
            Triple("Rs 800 spent at Sample Cafe for a returned item pickup.", 80_000L, TextTxDirection.SPEND),
            Triple("A refund of Rs 1,100 has been credited for order returned to your account XX1234.", 110_000L, TextTxDirection.INCOME),
            Triple("Rs 250 credited to your wallet as refund for failed payment.", 25_000L, TextTxDirection.INCOME),
            Triple("Your reversal of Rs 950 for a failed transaction is credited to your account XX1234.", 95_000L, TextTxDirection.INCOME),
            Triple("Rs 1,500 refunded to your account XX1234 for a cancelled hotel booking.", 150_000L, TextTxDirection.INCOME),
            Triple("You paid Rs 1,300 to Sample Store after approving a collect request.", 130_000L, TextTxDirection.SPEND),
            Triple("Refund of Rs 640 for failed order credited to your card ending 9876.", 64_000L, TextTxDirection.INCOME),
        )
        for ((text, amount, direction) in completed) {
            val c = parseStrict(text)
            assertNotNull(c, "completed: $text")
            assertEquals(amount, c.amountPaise, "amount: $text")
            assertEquals(direction, c.direction, "direction: $text")
        }
        val rejected = listOf(
            "Your payment of Rs 500 failed. Refund of Rs 500 will be credited in 5 working days.",
            "Payment failed for Rs 1,200; amount will be refunded within 3-5 days.",
            "Transaction of Rs 700 was declined. Refund will be credited shortly.",
            "Cheque of Rs 2,000 is pending clearance.",
            "NEFT payment of Rs 1,000 has been returned due to invalid IFSC.",
            "Your chargeback case has been opened for Rs 2,500; no amount has been credited back yet.",
            "You have received a collect request of Rs 1,500 from Sample Person.",
            "Payment request of Rs 2,000 from Sample Person is pending.",
            "Your card payment of Rs 3,000 is scheduled for 05-01-2027.",
            "Standing instruction of Rs 2,500 created successfully.",
            "Autopay mandate of Rs 1,000 registered for your subscription.",
            "Convert your purchase of Rs 4,000 into easy EMIs of Rs 500.",
            "Limit enhanced: cash withdrawal limit is now Rs 50,000.",
            "Your available balance is Rs 17,640; withdrawal limit is Rs 20,000.",
            "I paid Rs 500 to Sample Shop yesterday.",
        )
        for (text in rejected) assertNoPayment(text)
    }
}
