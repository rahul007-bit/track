package app.track.core.parser

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class Blind3ParserTest {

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
        cardLast4: String? = null,
        isCard: Boolean? = null,
        source: String? = null,
        category: String? = null,
        checkPayee: Boolean = true,
    ): TextTransactionCandidate {
        val c = parseStrict(text)
        assertNotNull(c, text)
        assertEquals(amountPaise, c.amountPaise, "amount: $text")
        assertEquals(direction, c.direction, "direction: $text")
        if (checkPayee) assertEquals(payee, c.payee, "payee: $text")
        if (type != null) assertEquals(type, c.transactionType, "type: $text")
        if (date != null) assertEquals(date, c.date, "date: $text")
        if (last4 != null) assertEquals(last4, c.accountLast4, "last4: $text")
        if (cardLast4 != null) assertEquals(cardLast4, c.cardLast4, "cardLast4: $text")
        if (isCard != null) assertEquals(isCard, c.isCard, "isCard: $text")
        if (source != null) assertEquals(source, c.source, "source: $text")
        if (category != null) assertEquals(category, c.category, "category: $text")
        return c
    }

    private fun assertNoPayment(text: String) {
        assertNull(parseStrict(text), text)
    }

    @Test
    fun `dispute opened mail is not a payment`() {
        assertNoPayment(
            "We have opened a dispute for Rs 4,999.00 charged on your HDFC Bank Debit Card ending 7788 " +
                "on 28-12-2026. A provisional credit, if applicable, will be confirmed separately.",
        )
        assertNoPayment(
            "We have registered a dispute for Rs 1,200.00 on your credit card ending 1234. " +
                "A provisional credit will be confirmed separately.",
        )
    }

    @Test
    fun `purchases and used-with card spends are parsed`() {
        assertPayment(
            "You have made a purchase of ₹4,999.00 on your HDFC Bank Credit Card ending 9012 at AMAZON INDIA on 30-12-2026",
            499_900,
            TextTxDirection.SPEND,
            payee = "AMAZON INDIA",
            type = "credit_card",
            date = LocalDate.of(2026, 12, 30),
            cardLast4 = "9012",
            last4 = "9012",
            isCard = true,
            source = "HDFC Bank",
        )
        assertPayment(
            "Online purchase of Rs 6,499.00 made with your TJSB Debit Card ending 2218 at Flipkart",
            649_900,
            TextTxDirection.SPEND,
            payee = "Flipkart",
            type = "debit_card",
            last4 = "2218",
            isCard = false,
            source = "TJSB",
        )
        assertPayment(
            "Rs 3,200.00 used with your HDFC Bank Debit Card ending 2210 at VIJAY SALES",
            320_000,
            TextTxDirection.SPEND,
            payee = "VIJAY SALES",
            type = "debit_card",
            last4 = "2210",
            isCard = false,
            source = "HDFC Bank",
        )
    }

    @Test
    fun `failed UPI credited back is a refund on the credit date`() {
        assertPayment(
            "Your UPI transaction of Rs 850.00 to Swiggy dated 28-12-2026 has failed and the amount has been " +
                "credited back to your SBI account ending 1482 on 30-12-2026",
            85_000,
            TextTxDirection.INCOME,
            payee = "Swiggy",
            type = "upi_credit",
            date = LocalDate.of(2026, 12, 30),
            last4 = "1482",
            category = Categories.REFUND,
        )
        assertNoPayment(
            "Your UPI transaction of Rs 850.00 to Swiggy has failed and the amount will be credited back " +
                "to your account ending 1482 in 3 days",
        )
    }

    @Test
    fun `payee is ranked from explicit anchors and never a bad phrase`() {
        assertPayment(
            "We are pleased to inform you that Rs 2,500.00 has been credited to your account XX1234 on 29-12-2026. " +
                "This UPI credit is from Aarav Shah",
            250_000,
            TextTxDirection.INCOME,
            payee = "Aarav Shah",
        )
        assertPayment(
            "Cheque of Rs 60,000.00 deposited by Divya Menon has been credited to your account XX1234 on 29-12-2026",
            6_000_000,
            TextTxDirection.INCOME,
            payee = "Divya Menon",
        )
        assertPayment(
            "INR 899.00 spent on Axis Bank Credit Card ending 3345 at NETFLIX.COM on 28-12-2026",
            89_900,
            TextTxDirection.SPEND,
            payee = "Netflix.com",
            type = "credit_card",
            date = LocalDate.of(2026, 12, 28),
            last4 = "3345",
            isCard = true,
        )
        assertPayment(
            "INR 899.00 spent on ICICI Bank Amazon Pay Credit Card ending 3345 at NETFLIX.COM on 28-12-2026",
            89_900,
            TextTxDirection.SPEND,
            payee = "Netflix.com",
            type = "credit_card",
        )
        assertPayment(
            "INR 899.00 spent on Flipkart Axis Bank Credit Card ending 3345 at NETFLIX.COM on 28-12-2026",
            89_900,
            TextTxDirection.SPEND,
            payee = "Netflix.com",
            type = "credit_card",
        )
        assertPayment(
            "INR 899.00 spent on SBI SimplyCLICK Card ending 3345 at NETFLIX.COM on 28-12-2026",
            89_900,
            TextTxDirection.SPEND,
            payee = "Netflix.com",
            type = "credit_card",
        )
        assertPayment(
            "Rs 5,000 debited from your account XX1234 towards SIP investment in ICICI Prudential Flexi Cap Fund on 28-12-2026",
            500_000,
            TextTxDirection.SPEND,
            payee = "ICICI Prudential Flexi Cap Fund",
            date = LocalDate.of(2026, 12, 28),
        )
        assertPayment(
            "Rs 500 charged on your credit card ending 1234 on 28-12-2026 due to delayed payment",
            50_000,
            TextTxDirection.SPEND,
            payee = null,
            date = LocalDate.of(2026, 12, 28),
        )
        assertPayment(
            "Rs 500 charges levied on 29-12-2026 has been reversed and credited to your account XX1234 on 30-12-2026",
            50_000,
            TextTxDirection.INCOME,
            payee = null,
            date = LocalDate.of(2026, 12, 30),
        )
        assertPayment(
            "Rs 500 debited towards charges levied on 29-12-2026",
            50_000,
            TextTxDirection.SPEND,
            payee = null,
        )
        assertPayment(
            "Rs 500 debited towards quarterly account maintenance charges on 29-12-2026",
            50_000,
            TextTxDirection.SPEND,
            payee = null,
        )
        assertPayment(
            "Rs 5,000 withdrawn at ATM on 29-12-2026",
            500_000,
            TextTxDirection.SPEND,
            payee = null,
        )
        assertPayment(
            "Rs 5,000 deposited at HDFC Bank, Andheri Branch on 29-12-2026",
            500_000,
            TextTxDirection.INCOME,
            payee = null,
        )
        assertPayment(
            "Rs 500 debited from your account XX1234 towards your Amazon India order on 29-12-2026",
            50_000,
            TextTxDirection.SPEND,
            payee = "Amazon India",
        )
        assertPayment(
            "Rs 2,500 credited to your account XX1234 from Technova Solutions Pvt Ltd. Welcome to online banking. on 29-12-2026",
            250_000,
            TextTxDirection.INCOME,
            payee = "Technova Solutions Pvt Ltd",
        )
        assertPayment(
            "Rs 2,500 credited to your account XX1234 from Government of Himachal Pradesh on 29-12-2026",
            250_000,
            TextTxDirection.INCOME,
            payee = "Government of Himachal Pradesh",
        )
    }

    @Test
    fun `forty varied payee names parse`() {
        val incomeCases = listOf(
            "R. K. Sharma" to "R K Sharma",
            "Dr. Aarav Shah" to "Aarav Shah",
            "M/s Testa Traders" to "Testa Traders",
            "Testa & Sons" to "Testa & Sons",
            "Government of Himachal Pradesh" to "Government of Himachal Pradesh",
            "Ministry of Finance" to "Ministry of Finance",
            "Netflix.com" to "Netflix.com",
            "Testa 24" to "Testa 24",
            "7 Eleven" to "7 Eleven",
            "Technova Solutions Pvt Ltd" to "Technova Solutions Pvt Ltd",
            "ABC Enterprises Pvt. Ltd." to "ABC Enterprises Pvt Ltd",
            "testa traders" to "testa traders",
            "Testa Mobile" to "Testa Mobile",
            "ICICI Lombard" to "ICICI Lombard",
            "HDFC Life" to "HDFC Life",
            "SBI Life" to "SBI Life",
            "Bank Bazaar" to "Bank Bazaar",
            "Aarav Shah" to "Aarav Shah",
            "Divya Menon" to "Divya Menon",
            "Imran Khan" to "Imran Khan",
            "Harpreet Singh" to "Harpreet Singh",
            "Thomas Fernandes" to "Thomas Fernandes",
            "R. S. Venkatesh" to "R S Venkatesh",
            "K.P. Nair" to "K.P Nair",
            "M. S. Dhoni" to "M S Dhoni",
            "टेस्टा कुमार" to "टेस्टा कुमार",
            "अमित शर्मा" to "अमित शर्मा",
            "Sharma Traders" to "Sharma Traders",
            "Metro Constructions" to "Metro Constructions",
            "Delhi Public School" to "Delhi Public School",
            "Testa Power" to "Testa Power",
            "J and m group" to "J and m group",
            "A & B Traders" to "A & B Traders",
            "Smith & Co" to "Smith & Co",
            "Ram Finance" to "Ram Finance",
            "L&T Finance" to "L&T Finance",
            "Reliance Digital" to "Reliance Digital",
            "Tata Power" to "Tata Power",
            "Vijay Sales" to "Vijay Sales",
            "Amazon India" to "Amazon India",
        )
        assertEquals(40, incomeCases.size)
        val failures = ArrayList<String>()
        for ((name, expected) in incomeCases) {
            val body = "Rs 500 credited to your account XX1234 on 12-Dec-2026 from $name."
            val c = parseStrict(body)
            if (c == null) {
                failures += "NULL: $body"
            } else if (c.payee != expected) {
                failures += "PAYEE expected [$expected] got [${c.payee}]: $body"
            }
        }
        assert(failures.isEmpty()) { failures.joinToString("\n") }
    }

    @Test
    fun `varied anchors parse bank-named merchants and honorifics`() {
        assertPayment(
            "Rs 500 spent at ICICI Lombard on 12-Dec-2026.",
            50_000,
            TextTxDirection.SPEND,
            payee = "ICICI Lombard",
            date = LocalDate.of(2026, 12, 12),
        )
        assertPayment(
            "Rs 500 paid to Bank Bazaar on 12-Dec-2026.",
            50_000,
            TextTxDirection.SPEND,
            payee = "Bank Bazaar",
        )
        assertPayment(
            "Rs 500 spent at HDFC Life on 12-Dec-2026.",
            50_000,
            TextTxDirection.SPEND,
            payee = "HDFC Life",
        )
        assertPayment(
            "Rs 500 spent at SBI Life on 12-Dec-2026.",
            50_000,
            TextTxDirection.SPEND,
            payee = "SBI Life",
        )
        assertPayment(
            "Rs 500 paid to M/s Testa Traders on 12-Dec-2026.",
            50_000,
            TextTxDirection.SPEND,
            payee = "Testa Traders",
        )
        assertPayment(
            "Rs 500 spent at Testa & Co on 12-Dec-2026.",
            50_000,
            TextTxDirection.SPEND,
            payee = "Testa & Co",
        )
    }

    @Test
    fun `semicolon credited name and Info envelope payees parse`() {
        val bases = listOf(
            "ICICI Bank Acct XX123 debited for Rs 1234.00 on 01-Jan-26; TESTA DEMOLA credited. UPI:123456789012.",
            "ICICI Bank Acct XX123 debited for Rs 1234.00 on 01-Jan-26; Mr TESTA DEMOLA credited. UPI:123456789012.",
            "ICICI Bank Acct XX123 debited for Rs 1234.00 on 01-Jan-26; Mrs TESTA DEMOLA credited. UPI:123456789012.",
            "ICICI Bank Acct XX123 debited for Rs 1234.00 on 01-Jan-26; Ms TESTA D DEMOKAR credited. UPI:123456789012.",
            "ICICI Bank Acct XX123 debited for Rs 1234.00 on 01-Jan-26; Mr TESTA K credited. UPI:123456789012.",
        )
        for (body in bases) {
            val c = assertPayment(
                body,
                123_400,
                TextTxDirection.SPEND,
                date = LocalDate.of(2026, 1, 1),
                last4 = "123",
                checkPayee = false,
            )
            assertNotNull(c.payee, body)
            assertEquals(true, c.payee!!.startsWith("TESTA"), body)
        }
        assertPayment(
            "ICICI Bank Account XX123 credited:Rs. 1234.00 on 01-Jan-26. " +
                "Info INF*INFT*123456789012*Testa Corp. Available Balance Rs 5,000.00.",
            123_400,
            TextTxDirection.INCOME,
            payee = "Testa Corp",
            date = LocalDate.of(2026, 1, 1),
        )
    }

    @Test
    fun `J and m group payee and non-payee edge cases`() {
        assertPayment(
            "Rs 499.00 spent on your credit card xx1234 at J and m group on 01-Jan-26",
            49_900,
            TextTxDirection.SPEND,
            payee = "J and m group",
            type = "credit_card",
            date = LocalDate.of(2026, 1, 1),
            last4 = "1234",
            isCard = true,
        )
        assertPayment(
            "Rs 2,500 credited to your RWallet Account on DEC 01 2026 9:00AM",
            250_000,
            TextTxDirection.INCOME,
            payee = null,
            date = LocalDate.of(2026, 12, 1),
        )
        val daily = assertPayment(
            "You transferred Rs. 1234 from Daily saver to slice xx1234 savings successfully",
            123_400,
            TextTxDirection.TRANSFER,
            payee = null,
            type = "internal_transfer",
            last4 = "1234",
        )
        assertTrue(daily.payee == null || daily.payee == "Daily saver", "daily payee=${daily.payee}")
        assertPayment(
            "Rs 2,000 withdrawn via NFS*CASH WDL* on 01-Jan-26",
            200_000,
            TextTxDirection.SPEND,
            payee = null,
            date = LocalDate.of(2026, 1, 1),
        )
    }

    private fun assertTrue(condition: Boolean, message: String) {
        if (!condition) throw AssertionError(message)
    }
}
