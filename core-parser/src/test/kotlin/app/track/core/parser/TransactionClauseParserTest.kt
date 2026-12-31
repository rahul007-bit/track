package app.track.core.parser

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TransactionClauseParserTest {

    private val today = LocalDate.of(2026, 12, 30)

    private fun assertTx(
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
        todayDate: LocalDate = today,
    ): TextTransactionCandidate {
        val candidate = TextTransactionParser.parse(text, todayDate)
        assertNotNull(candidate, text)
        assertEquals(amountPaise, candidate.amountPaise, "amount: $text")
        assertEquals(direction, candidate.direction, "direction: $text")
        assertEquals(type, candidate.transactionType, "type: $text")
        assertEquals(payee, candidate.payee, "payee: $text")
        assertEquals(category, candidate.category, "category: $text")
        assertEquals(date, candidate.date, "date: $text")
        assertEquals(isCard, candidate.isCard, "isCard: $text")
        assertEquals(cardLast4, candidate.cardLast4, "cardLast4: $text")
        assertEquals(last4, candidate.accountLast4, "accountLast4: $text")
        assertEquals(source, candidate.source, "source: $text")
        assertEquals(reference, candidate.reference, "reference: $text")
        return candidate
    }

    @Test
    fun `balance before the amount does not replace the debited amount`() {
        assertTx(
            "Avl Bal Rs.9,750.00. Rs.250.00 debited from A/c XX1234 to VPA swiggy123@okhdfcbank on 04-12-26.",
            amountPaise = 25_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Swiggy123",
            category = Categories.FOOD,
            date = LocalDate.of(2026, 12, 4),
            last4 = "1234",
        )
    }

    @Test
    fun `bank received payment from person is income`() {
        assertTx(
            "UPI payment of Rs.1,500 received in your Axis account XX2468 from Mr KARAN SHAH.",
            amountPaise = 150_000,
            direction = TextTxDirection.INCOME,
            type = "upi_credit",
            payee = "KARAN SHAH",
            category = Categories.CREDITS,
            last4 = "2468",
            source = "Axis",
        )
    }

    @Test
    fun `atm withdrawal is debit card spend`() {
        assertTx(
            "Rs 2,000 withdrawn from A/c XX1234 via ATM on 04-12-26.",
            amountPaise = 200_000,
            direction = TextTxDirection.SPEND,
            type = "debit_card",
            payee = null,
            category = Categories.CASH,
            date = LocalDate.of(2026, 12, 4),
            last4 = "1234",
        )
    }

    @Test
    fun `credit to another persons account from own account is a spend`() {
        assertTx(
            "INR 50,000 credited to the account of Mr SURESH PATEL via NEFT from your Kotak account XX9753.",
            amountPaise = 5_000_000,
            direction = TextTxDirection.SPEND,
            type = "imps",
            payee = "SURESH PATEL",
            category = Categories.TRANSFERS,
            last4 = "9753",
            source = "Kotak",
        )
    }

    @Test
    fun `sent to target vpa ignores the source linked vpa`() {
        assertTx(
            "Rs 300 sent from your HDFC account XX1234 linked to VPA own@x to VPA cafe.day@okaxis on 04-12-26.",
            amountPaise = 30_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Cafe day",
            category = Categories.FOOD,
            date = LocalDate.of(2026, 12, 4),
            last4 = "1234",
            source = "HDFC",
        )
    }

    @Test
    fun `salary credit takes the employer after by`() {
        assertTx(
            "Salary of INR 60,000 credited to your account XX1234 by XYZ CONSULTING LLP via NEFT.",
            amountPaise = 6_000_000,
            direction = TextTxDirection.INCOME,
            type = "credit",
            payee = "XYZ CONSULTING LLP",
            category = Categories.SALARY,
            last4 = "1234",
        )
    }

    @Test
    fun `imps transfer to an account of a person uses the source account last4`() {
        assertTx(
            "Rs 2,500 transferred via IMPS to account XX1111 of Mr DEV MENON from your AU account XX2222.",
            amountPaise = 250_000,
            direction = TextTxDirection.SPEND,
            type = "imps",
            payee = "DEV MENON",
            category = Categories.TRANSFERS,
            last4 = "2222",
            source = "AU",
        )
    }

    @Test
    fun `credit card advert after upi spend does not turn it into a card payment`() {
        assertTx(
            "Rs 200 debited from your HDFC account XX1234 via UPI to VPA metro.cafe@okaxis on 04-12-26. Apply now for an RBL Bank credit card.",
            amountPaise = 20_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Metro cafe",
            category = Categories.TRANSPORT,
            date = LocalDate.of(2026, 12, 4),
            last4 = "1234",
            source = "HDFC",
        )
    }

    @Test
    fun `fd booking and rd instalment from own account are internal transfers`() {
        assertTx(
            "Rs 10,000 debited from your HDFC Bank account XX1234 for FD booking on 04-12-26.",
            amountPaise = 1_000_000,
            direction = TextTxDirection.TRANSFER,
            type = "internal_transfer",
            payee = null,
            category = Categories.TRANSFERS,
            date = LocalDate.of(2026, 12, 4),
            last4 = "1234",
            source = "HDFC Bank",
        )
        assertTx(
            "RD instalment of Rs 5,000 debited from A/c XX5678 on 04-12-26.",
            amountPaise = 500_000,
            direction = TextTxDirection.TRANSFER,
            type = "internal_transfer",
            payee = null,
            category = Categories.TRANSFERS,
            date = LocalDate.of(2026, 12, 4),
            last4 = "5678",
        )
    }

    @Test
    fun `loan disbursal is a loan credit to the ending account`() {
        assertTx(
            "Loan amount of Rs.5,00,000 has been disbursed to your SBI account ending 5678. Loan account XX8899.",
            amountPaise = 50_000_000,
            direction = TextTxDirection.INCOME,
            type = "credit",
            payee = null,
            category = Categories.LOAN,
            last4 = "5678",
            source = "SBI",
        )
    }

    @Test
    fun `emi debit keeps the home loan emi payee and not the loan account`() {
        assertTx(
            "Rs 4,499.00 debited from ICICI Bank Acct XX789 on 05-Dec-26 towards Home Loan EMI. Loan account XX1357.",
            amountPaise = 449_900,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Home Loan EMI",
            category = Categories.EMI,
            date = LocalDate.of(2026, 12, 5),
            last4 = "789",
            source = "ICICI Bank",
        )
    }

    @Test
    fun `failed upi payment with conditional refund returns null`() {
        assertNull(
            TextTransactionParser.parse(
                "UPI payment of INR 1,999 to VPA x has failed. If the amount is debited, it will be refunded.",
                today,
            ),
        )
    }

    @Test
    fun `account mask with bullets and suffix currency parse`() {
        assertTx(
            "Rs 500 debited from your HDFC Bank account ••••1234 to VPA sample@upi on 04-12-26.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Sample",
            category = Categories.TRANSFERS,
            date = LocalDate.of(2026, 12, 4),
            last4 = "1234",
            source = "HDFC Bank",
        )
        assertTx(
            "500.00 INR debited from A/c XX1234 to VPA shop@upi on 04-12-26.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Shop",
            category = Categories.SHOPPING,
            date = LocalDate.of(2026, 12, 4),
            last4 = "1234",
        )
    }

    @Test
    fun `neft credit with upi bill footer stays a credit`() {
        assertTx(
            "INR 10,000 credited to your account XX1234 from ACME PAY via NEFT on 04-12-26. Pay any UPI bill.",
            amountPaise = 1_000_000,
            direction = TextTxDirection.INCOME,
            type = "credit",
            payee = "ACME PAY",
            category = Categories.CREDITS,
            date = LocalDate.of(2026, 12, 4),
            last4 = "1234",
        )
    }

    @Test
    fun `bank debit towards credit card payment is a bank spend not card bill payment`() {
        val c = assertTx(
            "Rs 5,000 debited from your ICICI Bank account XX4321 towards your ICICI Bank credit card payment on 04-12-26.",
            amountPaise = 500_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = null,
            category = Categories.UNCATEGORIZED,
            date = LocalDate.of(2026, 12, 4),
            last4 = "4321",
            source = "ICICI Bank",
        )
        val timeMs = 1_790_000_000_000L
        val debit = LinkableTxn(
            id = 1,
            entry = "ICICI Bank",
            sender = "AD-SAMPLEBK-S",
            amountPaise = c.amountPaise,
            dateMs = timeMs,
            smsTimeMs = timeMs,
            smsType = "transaction",
            pos = c.payee,
            pan = c.accountLast4,
            transactionType = c.transactionType,
            transactionCategory = null,
        )
        val card = LinkableTxn(
            id = 2,
            entry = "ICICI Bank",
            sender = "AD-ICICI-S",
            amountPaise = c.amountPaise,
            dateMs = timeMs + 60_000L,
            smsTimeMs = timeMs + 60_000L,
            smsType = "transaction",
            pos = "ICICI Bank Card Bill",
            pan = null,
            transactionType = "card_bill_payment",
            transactionCategory = null,
        )
        assertEquals(
            listOf(LinkProposal(sourceId = 1, targetId = 2, kind = LinkKinds.CARD_REPAYMENT)),
            LinkEngine.findLinks(listOf(debit, card)),
        )
    }

    @Test
    fun `neft transfer to beneficiary stays a spend despite future beneficiary credit`() {
        assertTx(
            "INR 5,000 transferred via NEFT from your account to MR ANIL KUMAR. The beneficiary account will be credited shortly.",
            amountPaise = 500_000,
            direction = TextTxDirection.SPEND,
            type = "imps",
            payee = "ANIL KUMAR",
            category = Categories.TRANSFERS,
        )
    }

    @Test
    fun `reversal to own account is income refund`() {
        assertTx(
            "Amount of Rs 500 debited from A/c XX1234 has been reversed to your account on 04-12-26.",
            amountPaise = 50_000,
            direction = TextTxDirection.INCOME,
            type = "credit",
            payee = null,
            category = Categories.REFUND,
            date = LocalDate.of(2026, 12, 4),
            last4 = "1234",
        )
    }

    @Test
    fun `vpa with colon masks and extracts handle`() {
        assertTx(
            "Rs 100 debited from A/c XX1234 to VPA: cafe.day@okaxis on 04-12-26.",
            amountPaise = 10_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Cafe day",
            category = Categories.FOOD,
            date = LocalDate.of(2026, 12, 4),
            last4 = "1234",
        )
    }

    @Test
    fun `date formats and rules`() {
        assertTx(
            "Rs 100 debited from A/c XX1234 to VPA shop@upi on 2026-12-04.",
            amountPaise = 10_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Shop",
            category = Categories.SHOPPING,
            date = LocalDate.of(2026, 12, 4),
            last4 = "1234",
        )
        assertTx(
            "Rs 100 debited from A/c XX1234 to VPA shop@upi on 31 Dec.",
            amountPaise = 10_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Shop",
            category = Categories.SHOPPING,
            date = LocalDate.of(2026, 12, 31),
            last4 = "1234",
            todayDate = LocalDate.of(2027, 1, 1),
        )
        assertTx(
            "Rs 100 debited from A/c XX1234 to VPA shop@upi on Dec 4, 2026.",
            amountPaise = 10_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Shop",
            category = Categories.SHOPPING,
            date = LocalDate.of(2026, 12, 4),
            last4 = "1234",
        )
        assertTx(
            "Rs 100 debited from A/c XX1234 to VPA shop@upi on December 5, 2026.",
            amountPaise = 10_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Shop",
            category = Categories.SHOPPING,
            date = LocalDate.of(2026, 12, 5),
            last4 = "1234",
        )
        assertTx(
            "Rs 100 debited from A/c XX1234 to VPA shop@upi on 04.12.2026.",
            amountPaise = 10_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Shop",
            category = Categories.SHOPPING,
            date = LocalDate.of(2026, 12, 4),
            last4 = "1234",
        )
    }

    @Test
    fun `due expiry and statement dates never override transaction date`() {
        assertTx(
            "Your card valid till 05/12/27. Rs 100 spent at SampleMart on 04.12.2026 using your credit card ending 1234.",
            amountPaise = 10_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            payee = "SampleMart",
            category = Categories.UNCATEGORIZED,
            date = LocalDate.of(2026, 12, 4),
            isCard = true,
            cardLast4 = "1234",
            last4 = "1234",
            source = null,
        )
        assertNull(
            TextTransactionParser.parse(
                "Your SBI Card statement is ready. Statement period 01-11-2026 to 30-11-2026. You have spent Rs 10,000 this month. Payment due on 05-12-2026.",
                today,
            ),
        )
    }

    @Test
    fun `no date uses message day and payee stops at thank you`() {
        assertTx(
            "Rs 500 spent at SAMPLE STORE. Thank you for shopping.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "SAMPLE STORE",
            category = Categories.UNCATEGORIZED,
            date = today,
        )
        assertTx(
            "Rs 500 spent at SAMPLE STORE Thank you for shopping.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "SAMPLE STORE",
            category = Categories.UNCATEGORIZED,
            date = today,
        )
    }

    @Test
    fun `card limit and outstanding before spend are ignored and sbi card alias is credit card`() {
        assertTx(
            "Available limit: INR 50,000. Outstanding: INR 1,000. Rs 1,200 spent at SampleMart on 04-12-26 on your SBI Card ending 7777.",
            amountPaise = 120_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            payee = "SampleMart",
            category = Categories.UNCATEGORIZED,
            date = LocalDate.of(2026, 12, 4),
            isCard = true,
            cardLast4 = "7777",
            last4 = "7777",
            source = "SBI",
        )
    }

    @Test
    fun `card refund and reversal pick the refund amount and payee`() {
        assertTx(
            "For your purchase of Rs 1,999 at SampleMart, a refund of Rs 499 has been credited to your SBI Card ending 7777.",
            amountPaise = 49_900,
            direction = TextTxDirection.INCOME,
            type = "credit",
            payee = "SampleMart",
            category = Categories.REFUND,
            isCard = true,
            cardLast4 = "7777",
            last4 = "7777",
            source = "SBI",
        )
        assertTx(
            "Your SBI Card ending 7777 purchase of Rs 2,499 at TestStay Hotels has been reversed.",
            amountPaise = 249_900,
            direction = TextTxDirection.INCOME,
            type = "credit",
            payee = "TestStay Hotels",
            category = Categories.REFUND,
            isCard = true,
            cardLast4 = "7777",
            last4 = "7777",
            source = "SBI",
        )
        assertTx(
            "Rs 499 refunded to your SBI Card ending 7777 for your purchase at SampleMart.",
            amountPaise = 49_900,
            direction = TextTxDirection.INCOME,
            type = "credit",
            payee = "SampleMart",
            category = Categories.REFUND,
            isCard = true,
            cardLast4 = "7777",
            last4 = "7777",
            source = "SBI",
        )
    }

    @Test
    fun `amex and onecard aliases are credit cards`() {
        assertTx(
            "Rs 2,000 spent at SampleMart using your American Express Card ending 5678.",
            amountPaise = 200_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            payee = "SampleMart",
            category = Categories.UNCATEGORIZED,
            isCard = true,
            cardLast4 = "5678",
            last4 = "5678",
            source = "American Express",
        )
        assertTx(
            "Rs 1,000 spent at SampleMart using your Amex Card ending 4321.",
            amountPaise = 100_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            payee = "SampleMart",
            category = Categories.UNCATEGORIZED,
            isCard = true,
            cardLast4 = "4321",
            last4 = "4321",
            source = "Amex",
        )
        assertTx(
            "Rs 500 spent at SampleMart using your OneCard ending 9876.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            payee = "SampleMart",
            category = Categories.UNCATEGORIZED,
            isCard = true,
            cardLast4 = "9876",
            last4 = "9876",
            source = null,
        )
    }

    @Test
    fun `declined statement mandate future debit and advice are not payments`() {
        assertNull(TextTransactionParser.parse("Declined: purchase of Rs 500 at SampleMart. No amount has been debited.", today))
        assertNull(TextTransactionParser.parse("Your SBI Card statement is ready. You have spent Rs 12,000 this month.", today))
        assertNull(TextTransactionParser.parse("Convert your purchase of Rs 10,000 at SampleMart into easy EMIs of Rs 1,000. Reply YES.", today))
        assertNull(TextTransactionParser.parse("Standing instruction set up for Rs 5,000 from A/c XX1234.", today))
        assertNull(TextTransactionParser.parse("Your EMI of Rs 1,000 will be debited on 05-01-2027.", today))
        assertNull(TextTransactionParser.parse("Please transact with your debit card safely.", today))
    }

    @Test
    fun `non payment notices are not reviewable mail events`() {
        val mailSender = PaymentNotifications.senderFor(PaymentNotifications.GMAIL_PACKAGE)
        val notices = listOf(
            "UPI payment of INR 1,999 to VPA x has failed. If the amount is debited, it will be refunded.",
            "Your SBI Card statement is ready. You have spent Rs 12,000 this month.",
            "Standing instruction set up for Rs 5,000 from A/c XX1234.",
            "Your EMI of Rs 1,000 will be debited on 05-01-2027.",
            "Convert your purchase of Rs 10,000 at SampleMart into easy EMIs.",
        )
        for (body in notices) {
            assertEquals(false, PaymentNotifications.isReviewableMoneyEvent(mailSender, body), body)
            assertNotNull(SmsTriage.classifyNotification(mailSender, body), body)
        }
    }

    @Test
    fun `due date does not replace transaction date`() {
        assertTx(
            "Payment due on 05-01-2027. Rs 100 spent at SampleMart on 04-12-2026.",
            amountPaise = 10_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "SampleMart",
            category = Categories.TRANSFERS,
            date = LocalDate.of(2026, 12, 4),
        )
    }

    @Test
    fun `advice footer does not hide a real debit`() {
        assertTx(
            "Rs 500 debited from A/c XX1234 to VPA shop@upi on 04-12-26. Please transact with your debit card safely.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "upi",
            payee = "Shop",
            category = Categories.SHOPPING,
            date = LocalDate.of(2026, 12, 4),
            last4 = "1234",
        )
    }

    @Test
    fun `masked card spaces and spender with cashback keeps the spend`() {
        assertTx(
            "Rs 100 spent at SampleMart on your credit card **** **** 7777 on 04-12-26.",
            amountPaise = 10_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            payee = "SampleMart",
            category = Categories.UNCATEGORIZED,
            date = LocalDate.of(2026, 12, 4),
            isCard = true,
            cardLast4 = "7777",
            last4 = "7777",
        )
        assertTx(
            "You spent Rs 5,000 at SampleMart on your credit card ending 1234 and earned cashback of Rs 250. Cashback will be credited soon.",
            amountPaise = 500_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            payee = "SampleMart",
            category = Categories.UNCATEGORIZED,
            isCard = true,
            cardLast4 = "1234",
            last4 = "1234",
            source = null,
        )
    }

    @Test
    fun `cashback earned is the credited amount not the purchase amount`() {
        assertTx(
            "You earned cashback of Rs 250 on your purchase of Rs 5,000. Cashback has been credited to your SBI Card ending 1234.",
            amountPaise = 25_000,
            direction = TextTxDirection.INCOME,
            type = "credit",
            payee = null,
            category = Categories.REWARDS,
            isCard = true,
            cardLast4 = "1234",
            last4 = "1234",
            source = "SBI",
        )
    }

    @Test
    fun `spent on merchant via card and label block with merchant and date`() {
        assertTx(
            "Rs 500 spent on SampleMart via your SBI Card ending 1234.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            payee = "SampleMart",
            category = Categories.UNCATEGORIZED,
            isCard = true,
            cardLast4 = "1234",
            last4 = "1234",
            source = "SBI",
        )
        assertTx(
            "Transaction alert for your SBI Card ending 1234\n" +
                "Transaction Amount: INR 1,234.00\n" +
                "Merchant Name - SampleMart / Date - 05-12-2026",
            amountPaise = 123_400,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            payee = "SampleMart",
            category = Categories.UNCATEGORIZED,
            date = LocalDate.of(2026, 12, 5),
            isCard = true,
            cardLast4 = "1234",
            last4 = "1234",
            source = "SBI",
        )
    }

    @Test
    fun `payee starting with The and credited subject payee`() {
        assertTx(
            "Rs 500 spent at The Grand Hotel on 04-12-26 using your credit card ending 1234.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            payee = "The Grand Hotel",
            category = Categories.TRAVEL,
            date = LocalDate.of(2026, 12, 4),
            isCard = true,
            cardLast4 = "1234",
            last4 = "1234",
        )
        assertTx(
            "SampleMart has been credited with a refund of Rs 500 to your SBI Card ending 1234.",
            amountPaise = 50_000,
            direction = TextTxDirection.INCOME,
            type = "credit",
            payee = "SampleMart",
            category = Categories.REFUND,
            isCard = true,
            cardLast4 = "1234",
            last4 = "1234",
            source = "SBI",
        )
    }

    @Test
    fun `e-statement with recent transaction parses only that transaction`() {
        assertTx(
            "Your SBI Card e-statement (01-11-2026 to 30-11-2026) is available. " +
                "Recent transaction: Rs 340 spent at SampleSnacks on 28-11-2026 on your SBI Card ending 1234.",
            amountPaise = 34_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            payee = "SampleSnacks",
            category = Categories.UNCATEGORIZED,
            date = LocalDate.of(2026, 11, 28),
            isCard = true,
            cardLast4 = "1234",
            last4 = "1234",
            source = "SBI",
        )
    }

    @Test
    fun `two cards in text uses last4 from the transaction clause`() {
        assertTx(
            "Your SBI Card ending 1111 and Amex Card ending 2222. " +
                "Rs 500 spent at SampleMart on 04-12-26 using your SBI Card ending 1111.",
            amountPaise = 50_000,
            direction = TextTxDirection.SPEND,
            type = "credit_card",
            payee = "SampleMart",
            category = Categories.UNCATEGORIZED,
            date = LocalDate.of(2026, 12, 4),
            isCard = true,
            cardLast4 = "1111",
            last4 = "1111",
            source = "SBI",
        )
    }
}
