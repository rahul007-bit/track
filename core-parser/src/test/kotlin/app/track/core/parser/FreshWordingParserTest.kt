package app.track.core.parser

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FreshWordingParserTest {

    private val today = LocalDate.of(2026, 12, 30)

    private fun check(
        text: String,
        amountPaise: Long,
        direction: TextTxDirection,
        type: String,
        payee: String?,
        category: String,
        date: LocalDate = today,
        isCard: Boolean = false,
        cardLast4: String? = null,
        last4: String? = null,
        source: String? = null,
        reference: String? = null,
    ) {
        val c = TextTransactionParser.parse(text, today)
        assertNotNull(c, text)
        assertEquals(amountPaise, c.amountPaise, "amount: $text")
        assertEquals(direction, c.direction, "direction: $text")
        assertEquals(type, c.transactionType, "type: $text")
        assertEquals(payee, c.payee, "payee: $text")
        assertEquals(category, c.category, "category: $text")
        assertEquals(date, c.date, "date: $text")
        assertEquals(isCard, c.isCard, "isCard: $text")
        assertEquals(cardLast4, c.cardLast4, "cardLast4: $text")
        assertEquals(last4, c.accountLast4, "last4: $text")
        assertEquals(source, c.source, "source: $text")
        assertEquals(reference, c.reference, "reference: $text")
    }

    @Test
    fun `terse upi debit without punctuation`() {
        check(
            "INR 425 debited from A/c XX4321 to VPA chai.corner@okicici on 27-12-26",
            42_500, TextTxDirection.SPEND, "upi", "Chai corner", Categories.UNCATEGORIZED,
            date = LocalDate.of(2026, 12, 27), last4 = "4321",
        )
    }

    @Test
    fun `imps credit from rental income`() {
        check(
            "INR 12,500 credited to your SBI account XX7788 on 26-12-2026 from RENTAL INCOME via IMPS.",
            1_250_000, TextTxDirection.INCOME, "credit", "RENTAL INCOME", Categories.CREDITS,
            date = LocalDate.of(2026, 12, 26), last4 = "7788", source = "SBI",
        )
    }

    @Test
    fun `debit card spend at freshmart`() {
        check(
            "Rs 899.00 spent using your HDFC Bank Debit Card XX4455 at FreshMart on 25-12-2026.",
            89_900, TextTxDirection.SPEND, "debit_card", "FreshMart", Categories.UNCATEGORIZED,
            date = LocalDate.of(2026, 12, 25), last4 = "4455", source = "HDFC Bank",
        )
    }

    @Test
    fun `refund credited from flipkart`() {
        check(
            "Refund of Rs 1,250 credited to your A/c XX9012 from Flipkart on 24-12-26.",
            125_000, TextTxDirection.INCOME, "credit", "Flipkart", Categories.REFUND,
            date = LocalDate.of(2026, 12, 24), last4 = "9012",
        )
    }

    @Test
    fun `sbi card grocery spend`() {
        check(
            "₹1,200 spent on your SBI Card ending 3344 at BigBasket on 23-12-26.",
            120_000, TextTxDirection.SPEND, "credit_card", "BigBasket", Categories.GROCERIES,
            date = LocalDate.of(2026, 12, 23), isCard = true, cardLast4 = "3344", last4 = "3344", source = "SBI",
        )
    }

    @Test
    fun `amex cashback credit`() {
        check(
            "Cashback of Rs 75 has been credited to your Amex Card ending 5566 on 22-12-2026.",
            7_500, TextTxDirection.INCOME, "credit", null, Categories.REWARDS,
            date = LocalDate.of(2026, 12, 22), isCard = true, cardLast4 = "5566", last4 = "5566", source = "Amex",
        )
    }

    @Test
    fun `onecard refund for a purchase`() {
        check(
            "Refund of Rs 350 for your purchase of Rs 2,100 at StyleHub was credited to your OneCard ending 6677 on 21-12-26.",
            35_000, TextTxDirection.INCOME, "credit", "StyleHub", Categories.REFUND,
            date = LocalDate.of(2026, 12, 21), isCard = true, cardLast4 = "6677", last4 = "6677",
        )
    }

    @Test
    fun `card spend after available limit and otp footer`() {
        check(
            "Available Credit Limit: INR 80,000.00. Rs 2,750 spent at GasStation on 20-12-2026 using your credit card ending 8899. Never share your OTP.",
            275_000, TextTxDirection.SPEND, "credit_card", "GasStation", Categories.UNCATEGORIZED,
            date = LocalDate.of(2026, 12, 20), isCard = true, cardLast4 = "8899", last4 = "8899",
        )
    }

    @Test
    fun `salary credited by private limited employer`() {
        check(
            "Salary of INR 75,000 has been credited to your ICICI Bank account XX2468 by GLOBEX SOLUTIONS PRIVATE LIMITED on 19-12-26.",
            7_500_000, TextTxDirection.INCOME, "credit", "GLOBEX SOLUTIONS PRIVATE LIMITED", Categories.SALARY,
            date = LocalDate.of(2026, 12, 19), last4 = "2468", source = "ICICI Bank",
        )
    }

    @Test
    fun `neft debit to prefix-named beneficiary`() {
        check(
            "INR 15,000 transferred via NEFT to account XX1234 of Mrs PRIYA SHARMA from your HDFC Bank account XX5678 on 18-12-26.",
            1_500_000, TextTxDirection.SPEND, "imps", "PRIYA SHARMA", Categories.TRANSFERS,
            date = LocalDate.of(2026, 12, 18), last4 = "5678", source = "HDFC Bank",
        )
    }

    @Test
    fun `failed card payment is null`() {
        assertNull(
            TextTransactionParser.parse(
                "Your payment of Rs 2,000 towards SBI Card ending 1234 has failed. No amount has been debited.",
                today,
            ),
        )
    }

    @Test
    fun `due reminder with spent total is null`() {
        assertNull(
            TextTransactionParser.parse(
                "Your credit card bill is due on 05-01-2027. You have spent Rs 8,000 this month.",
                today,
            ),
        )
    }

    @Test
    fun `standing instruction setup is null`() {
        assertNull(
            TextTransactionParser.parse(
                "We have set up a standing instruction for Rs 3,000 on your account XX1111.",
                today,
            ),
        )
    }

    @Test
    fun `future debit is null`() {
        assertNull(
            TextTransactionParser.parse(
                "Rs 6,000 will be debited from your account XX2222 on 01-01-2027.",
                today,
            ),
        )
    }

    @Test
    fun `upi debit at pizza vpa`() {
        check(
            "Rs 640 debited from your account XX3333 to VPA pizza.hub@okaxis on 17-12-26.",
            64_000, TextTxDirection.SPEND, "upi", "Pizza hub", Categories.FOOD,
            date = LocalDate.of(2026, 12, 17), last4 = "3333",
        )
    }

    @Test
    fun `received upi money from person`() {
        check(
            "Received Rs 2,300 from Mr VIKRAM SINGH to your A/c XX4444 via UPI on 16-12-26.",
            230_000, TextTxDirection.INCOME, "upi_credit", "VIKRAM SINGH", Categories.CREDITS,
            date = LocalDate.of(2026, 12, 16), last4 = "4444",
        )
    }

    @Test
    fun `atm withdrawal via debit card`() {
        check(
            "Rs 3,000 withdrawn from ATM using your HDFC Debit Card XX5555 on 15-12-2026.",
            300_000, TextTxDirection.SPEND, "debit_card", null, Categories.CASH,
            date = LocalDate.of(2026, 12, 15), last4 = "5555", source = "HDFC",
        )
    }

    @Test
    fun `fixed deposit booking from savings`() {
        check(
            "Rs 25,000 debited from your SBI account XX6666 for fixed deposit booking on 14-12-26.",
            2_500_000, TextTxDirection.TRANSFER, "internal_transfer", null, Categories.TRANSFERS,
            date = LocalDate.of(2026, 12, 14), last4 = "6666", source = "SBI",
        )
    }

    @Test
    fun `own account transfer keeps source account last4`() {
        check(
            "Rs 5,000 transferred from your Kotak account XX7777 to your own account XX8888 on 13-12-26.",
            500_000, TextTxDirection.TRANSFER, "internal_transfer", null, Categories.TRANSFERS,
            date = LocalDate.of(2026, 12, 13), last4 = "7777", source = "Kotak",
        )
    }

    @Test
    fun `card spend with loan advert footer`() {
        check(
            "Rs 999 spent at BookNook using your credit card ending 1122 on 12-12-2026. Apply now for a loan.",
            99_900, TextTxDirection.SPEND, "credit_card", "BookNook", Categories.UNCATEGORIZED,
            date = LocalDate.of(2026, 12, 12), isCard = true, cardLast4 = "1122", last4 = "1122",
        )
    }

    @Test
    fun `card repayment with outstanding line`() {
        check(
            "Payment of INR 3,500.00 received towards your ICICI Bank Credit Card ending 2233 on 11-12-26. Total outstanding: INR 0.00.",
            350_000, TextTxDirection.TRANSFER, "card_bill_payment", "ICICI Bank Card Bill", Categories.TRANSFERS,
            date = LocalDate.of(2026, 12, 11), isCard = true, cardLast4 = "2233", last4 = "2233", source = "ICICI Bank",
        )
    }

    @Test
    fun `declined card transaction is null`() {
        assertNull(
            TextTransactionParser.parse(
                "Transaction of Rs 1,500 on your credit card ending 4455 was declined due to insufficient limit.",
                today,
            ),
        )
    }

    @Test
    fun `labelled bank alert block`() {
        check(
            "HDFC Bank Alert\nTransaction Amount: INR 750.00\nAccount Number: XXXX1290\nMerchant Name: Corner Cafe\nDate: 10-12-2026",
            75_000, TextTxDirection.SPEND, "upi", "Corner Cafe", Categories.FOOD,
            date = LocalDate.of(2026, 12, 10), last4 = "1290",
        )
    }

    @Test
    fun `balance after amount does not replace hotel debit`() {
        check(
            "Rs 2,200 debited from A/c XX3456 to VPA hotel.stay@okaxis on 09-12-26. Avl Bal Rs.5,000.00.",
            220_000, TextTxDirection.SPEND, "upi", "Hotel stay", Categories.TRAVEL,
            date = LocalDate.of(2026, 12, 9), last4 = "3456",
        )
    }

    @Test
    fun `unprocessed upi transfer with conditional refund is null`() {
        assertNull(
            TextTransactionParser.parse(
                "Your UPI transfer of Rs 800 to VPA shop@upi could not be processed. If debited, it will be refunded.",
                today,
            ),
        )
    }

    @Test
    fun `amex statement recent transaction`() {
        check(
            "Your Amex Card statement for 01-11-2026 to 30-11-2026 is ready. Recent transaction: Rs 1,450 spent at TechWorld on 29-11-2026 using your Amex Card ending 1324.",
            145_000, TextTxDirection.SPEND, "credit_card", "TechWorld", Categories.UNCATEGORIZED,
            date = LocalDate.of(2026, 11, 29), isCard = true, cardLast4 = "1324", last4 = "1324", source = "Amex",
        )
    }

    @Test
    fun `credited bullet account via upi`() {
        check(
            "Rs 900 credited to your account ••••9999 from TEST CLIENT via UPI on 08-12-26.",
            90_000, TextTxDirection.INCOME, "upi_credit", "TEST CLIENT", Categories.CREDITS,
            date = LocalDate.of(2026, 12, 8), last4 = "9999",
        )
    }

    @Test
    fun `vpa handle starting with the`() {
        check(
            "Rs 1,300 debited from A/c XX2345 to VPA the.brew@okaxis on 07-12-26.",
            130_000, TextTxDirection.SPEND, "upi", "The brew", Categories.TRANSFERS,
            date = LocalDate.of(2026, 12, 7), last4 = "2345",
        )
    }

    @Test
    fun `terse card spend without date uses today`() {
        check(
            "Rs 200 spent on your SBI Card ending 7766 at TeaTime",
            20_000, TextTxDirection.SPEND, "credit_card", "TeaTime", Categories.UNCATEGORIZED,
            date = today, isCard = true, cardLast4 = "7766", last4 = "7766", source = "SBI",
        )
    }

    @Test
    fun `bank debit with Ac abbreviation and gym vpa`() {
        check(
            "INR 2,000 debited from your HDFC Ac XX8899 to VPA gym.fit@okaxis on 06-12-2026.",
            200_000, TextTxDirection.SPEND, "upi", "Gym fit", Categories.MEDICAL,
            date = LocalDate.of(2026, 12, 6), last4 = "8899", source = "HDFC",
        )
    }
}
