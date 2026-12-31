package app.track.core.parser

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Mask055ParserGapTest {

    private val today = LocalDate.of(2026, 12, 30)

    private fun assertTx(
        text: String,
        amountPaise: Long,
        direction: TextTxDirection,
        type: String,
        payee: String? = null,
        category: String? = null,
        date: LocalDate = today,
        isCard: Boolean? = null,
        cardLast4: String? = null,
        last4: String? = null,
        source: String? = null,
        reference: String? = null,
        strict: Boolean = false,
    ): TextTransactionCandidate {
        val c = TextTransactionParser.parse(text, today, strict)
        assertNotNull(c, text)
        assertEquals(amountPaise, c.amountPaise, "amount: $text")
        assertEquals(direction, c.direction, "direction: $text")
        assertEquals(type, c.transactionType, "type: $text")
        if (payee != null) assertEquals(payee, c.payee, "payee: $text")
        if (category != null) assertEquals(category, c.category, "category: $text")
        assertEquals(date, c.date, "date: $text")
        if (isCard != null) assertEquals(isCard, c.isCard, "isCard: $text")
        if (isCard == true || cardLast4 != null) assertEquals(cardLast4, c.cardLast4, "cardLast4: $text")
        assertEquals(last4, c.accountLast4, "last4: $text")
        assertEquals(source, c.source, "source: $text")
        if (reference != null) assertEquals(reference, c.reference, "reference: $text")
        return c
    }

    private fun assertNoTx(text: String, strict: Boolean = true) {
        assertNull(TextTransactionParser.parse(text, today, strict), text)
    }

    @Test
    fun `B slice card transaction successful`() {
        assertTx(
            "Your slice credit card transaction of Rs. 100 on TEST SHOP is successful.",
            amountPaise = 10_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            payee = "TEST SHOP",
            isCard = true,
            source = "Slice",
        ).also { assertEquals(null, it.cardLast4) }
    }

    @Test
    fun `B account debit by transfer with masked long account`() {
        assertTx(
            "Your A/C XXXXX123456 has a debit by transfer of Rs 100.00 on 12/12/26. Avl Bal Rs. 1,000.00.-SBI",
            amountPaise = 10_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            date = LocalDate.of(2026, 12, 12),
            last4 = "3456",
            source = "SBI",
        )
    }

    @Test
    fun `B recharge successful for mobile`() {
        assertTx(
            "Recharge of INR 100.00 is successful for your Airtel Mobile on 12-12-2026 10:00",
            amountPaise = 10_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Airtel Mobile",
            date = LocalDate.of(2026, 12, 12),
        )
    }

    @Test
    fun `B monthly auto save successful is internal transfer`() {
        assertTx(
            "Your monthly auto save of Rs. 1,000 for Emergency fund was successful",
            amountPaise = 100_000,
            direction = TextTxDirection.TRANSFER,
            type = "internal_transfer",
            category = Categories.TRANSFERS,
        )
    }

    @Test
    fun `B confirm receipt is spend by user`() {
        assertTx(
            "We confirm receipt of Rs. 1000.0 towards TEST proposal no. : 1234567890",
            amountPaise = 100_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "TEST",
        )
    }

    @Test
    fun `C debit account ending before debit card ending keeps account last4`() {
        val c = assertTx(
            "Your A/C ending with 1234 has been debited for INR 100.0 on 12-12-26 towards annual maintenance charges for your SBI Debit Card ending with 5678",
            amountPaise = 10_000,
            direction = TextTxDirection.SPEND,
            type = "debit_card",
            date = LocalDate.of(2026, 12, 12),
            last4 = "1234",
            source = "SBI",
        )
        assertEquals("1234", c.accountLast4)
        assertEquals(null, c.cardLast4)
    }

    @Test
    fun `D provident fund passbook contribution is null`() {
        assertNoTx(
            "your passbook balance against ABC**1234 is Rs. 12,000/-. Contribution of Rs. 1,000/- for due month Nov-26 has been received.",
        )
        assertNoTx(
            "Your passbook balance against AAAAA**************0000 is Rs. 12,345/-. Contribution of Rs. 1,234/- has been received.",
        )
    }

    @Test
    fun `specific misses from blind test`() {
        assertTx(
            "credit card XX3011 was used for Rs 4,850.00 at Barbeque Nation",
            amountPaise = 485_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            payee = "Barbeque Nation",
            isCard = true,
            cardLast4 = "3011",
            last4 = "3011",
        )
        assertTx(
            "Payment of Rs 25,000 received towards your SBI Card ending 3011",
            amountPaise = 2_500_000,
            direction = TextTxDirection.TRANSFER,
            type = "card_bill_payment",
            isCard = true,
            cardLast4 = "3011",
            last4 = "3011",
            source = "SBI",
        )
        assertNoTx("You have received a collect request of Rs 1,500 from SAMPLE PERSON")
        assertNoTx("You earned 1,240 reward points on your spend of Rs 8,430")
        assertNoTx("Your order worth Rs 2,499 was delivered")
        assertNoTx("NEFT payment of Rs 1,00,000 to SAMPLE PERSON has been returned due to invalid IFSC")
        assertNoTx("Cheque of Rs 15,000 deposited by SAMPLE PERSON is pending clearance")
    }

    @Test
    fun `original transaction date does not override refund date`() {
        assertTx(
            "Refund of Rs 500 credited to your SBI Card ending 1234 on 28-Dec-26. Original transaction date: 24-Dec-2026.",
            amountPaise = 50_000,
            direction = TextTxDirection.INCOME,
            type = "credit",
            date = LocalDate.of(2026, 12, 28),
            isCard = true,
            cardLast4 = "1234",
            last4 = "1234",
            source = "SBI",
        )
        assertTx(
            "Your refund of Rs 500 for original transaction date 24-Dec-2026 was credited on 28-Dec-26 to your account XX1234.",
            amountPaise = 50_000,
            direction = TextTxDirection.INCOME,
            type = "credit",
            date = LocalDate.of(2026, 12, 28),
            last4 = "1234",
        )
    }

    @Test
    fun `from account line and card ending with bank account use right last4`() {
        assertTx(
            "Rs 500 credited on 12-12-26 from TEST PAYER.\nFrom A/c XX7730",
            amountPaise = 50_000,
            direction = TextTxDirection.INCOME,
            type = "credit",
            date = LocalDate.of(2026, 12, 12),
            last4 = "7730",
        )
        assertTx(
            "Rs 500 spent on your credit card ending 7788 from bank account XX4821 on 12-12-26 at Sample Store.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            date = LocalDate.of(2026, 12, 12),
            isCard = true,
            cardLast4 = "7788",
            last4 = "7788",
        )
        assertTx(
            "Rs 500 spent on card ending 7788 from bank account XX4821 on 12-12-2026 at Sample Store.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            date = LocalDate.of(2026, 12, 12),
            isCard = true,
            cardLast4 = "7788",
            last4 = "7788",
        )
    }

    @Test
    fun `UPI credit with UPI Ref No line is upi_credit`() {
        assertTx(
            "Rs 2,500 credited to your account XX4321 from TEST PAYER on 12-12-26.\nUPI Ref No\t123456789012",
            amountPaise = 250_000,
            direction = TextTxDirection.INCOME,
            type = "upi_credit",
            date = LocalDate.of(2026, 12, 12),
            last4 = "4321",
            reference = "123456789012",
        )
    }

    @Test
    fun `labels never become candidates on their own and due limit max are rejected`() {
        assertNoTx("Total due amount: INR 18,200")
        assertNoTx("Maximum amount: INR 5,000")
        assertNoTx("Maximum cashback: Rs 500")
        assertNoTx("Total due amount: INR 18,200\nStatus: Payment successful")
        assertNoTx("Maximum amount: INR 5,000\nStatus: Payment successful")
        assertNoTx("Transaction Amount: INR 5,000\nStatus: Payment failed")
        assertNoTx("Amount: INR 5,000\nStatus: Pending")
        assertNoTx("Transaction Amount: INR 5,000\nStatus: Pending\nMerchant Name: Sample Shop")
        assertNoTx("Transaction Amount: INR 5,000\nStatus: Processing\nMerchant Name: Sample Shop")
        assertNoTx("Transaction Amount: INR 5,000\nPayment due on 05-01-2027\nMerchant Name: Sample Shop")
        assertNoTx("Refund of Rs 500 is pending. Manage alerts in the app.")
        assertNoTx("Refund of Rs 500 has been initiated. Manage alerts in the app.")
        assertNoTx("Get 10% cashback on your purchase of Rs 5,000. Shop now.")
    }

    @Test
    fun `flattened tables and label blocks with completed payment parse`() {
        assertTx(
            "Transaction Amount\nINR 750.00\nStatus\nPayment successful\nMerchant Name\nSample Shop",
            amountPaise = 75_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Sample Shop",
        )
        assertTx(
            "Transaction Amount: INR 500.00\nStatus: Successful\nMerchant Name: Sample Shop",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Sample Shop",
        )
    }

    @Test
    fun `paid from is source not payee and payee cleanup rules`() {
        val paidFrom = assertTx(
            "Rs 500 paid to Sample Merchant on 12-12-26. Paid from: HDFC Bank XX1234.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Sample Merchant",
            date = LocalDate.of(2026, 12, 12),
            last4 = "1234",
            source = "HDFC Bank",
        )
        assertEquals("Sample Merchant", paidFrom.payee)

        assertTx(
            "Rs 500 transferred to beneficiary SAMPLE PERSON from your account XX1234 on 12-12-26.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "SAMPLE PERSON",
            date = LocalDate.of(2026, 12, 12),
            last4 = "1234",
        )
        assertTx(
            "Rs 500 paid to SAMPLE BILLER bill payment on 12-12-26 from A/c XX1234.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "SAMPLE BILLER",
            date = LocalDate.of(2026, 12, 12),
            last4 = "1234",
        )
        val rsPayee = TextTransactionParser.parse("Rs 500 spent at Rs on 12-12-26.", today)
        assertNotNull(rsPayee)
        assertTrue(rsPayee.payee == null || rsPayee.payee != "Rs")
    }

    @Test
    fun `footers never supply amount payee or last4`() {
        val c = assertTx(
            "Rs 500 debited from A/c XX1234 to Sample Shop on 12-12-26. " +
                "To stop receiving promotional offers, reply STOP. " +
                "Limited period offer: get up to Rs 10,000* off on flights booked this week.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Sample Shop",
            date = LocalDate.of(2026, 12, 12),
            last4 = "1234",
            source = null,
            strict = true,
        )
        assertEquals("Sample Shop", c.payee)
        assertNoTx("Keep shopping to earn more cashback. Get cashback up to Rs 500.")
        assertNoTx("To book a new FD, visit the app. Limited period offer: get up to Rs 10,000 off.")
        assertNoTx("To stop receiving promotional offers, reply STOP. Limited offer Rs 500 cashback.")
        assertNoTx("Your card statement is ready. Get 10,000 bonus points worth Rs 2,500. More details in app.")
    }

    @Test
    fun `evidence rule rejects non-payment notices with amounts`() {
        assertNoTx("You have earned 500 reward points on spend of Rs 5,000. Redeem now.")
        assertNoTx("Your order of Rs 1,299 was delivered today. Rate your experience.")
        assertNoTx("Get up to Rs 5,000 off on your next purchase. Apply now.")
        assertNoTx("Your credit limit is Rs 50,000. Available limit Rs 40,000.")
        assertNoTx("Limited period offer: get up to Rs 10,000* off on flights booked this week.")
        assertNoTx("Your payment of Rs 500 was declined. No amount has been debited.")
        assertNoTx("Payment of Rs 500 is scheduled on 05-01-2027.")
        assertNoTx("Autopay mandate of Rs 5,000 created successfully.")
        assertNoTx("You have received a collect request of Rs 1,500 from SAMPLE PERSON. Pay now.")
        assertNoTx("NEFT payment of Rs 1,00,000 to SAMPLE PERSON has been returned due to invalid IFSC.")
        assertNoTx("Cheque of Rs 15,000 deposited by SAMPLE PERSON is pending clearance.")
        assertNoTx("Your credit card statement is ready. Total amount due: INR 18,200. Minimum due: INR 900.")
        assertNoTx("Your payment of Rs 500 is pending clearance.")
    }

    @Test
    fun `strict and lenient order wording differ only where intended`() {
        val lenient = TextTransactionParser.parse(
            "Your order of ₹1,299.00 at Amazon on 4 Dec 2026 was successful.",
            today,
        )
        assertNotNull(lenient)
        assertEquals(129_900L, lenient.amountPaise)
        assertNoTx("Your order of ₹1,299.00 at Amazon on 4 Dec 2026 was successful.", strict = true)
    }
}
