package app.track.core.parser

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TextTransactionParserTest {

    private val today = LocalDate.of(2026, 12, 10)

    @Test
    fun parsesBankDebitAndIgnoresBalance() {
        val candidate = TextTransactionParser.parse(
            "Rs.250.00 debited from A/c XX1234 to VPA swiggy@icici on 04-12-26. Avl Bal Rs.1,234.56.",
            today,
        )

        assertEquals(25_000L, candidate?.amountPaise)
        assertEquals(TextTxDirection.SPEND, candidate?.direction)
        assertEquals(LocalDate.of(2026, 12, 4), candidate?.date)
        assertEquals("Swiggy", candidate?.payee)
        assertEquals(Categories.FOOD, candidate?.category)
    }

    @Test
    fun parsesEmailReceipt() {
        val candidate = TextTransactionParser.parse(
            "Your order of ₹1,299.00 at Amazon on 4 Dec 2026 was successful.",
            today,
        )

        assertEquals(129_900L, candidate?.amountPaise)
        assertEquals(TextTxDirection.SPEND, candidate?.direction)
        assertEquals(LocalDate.of(2026, 12, 4), candidate?.date)
        assertEquals("Amazon", candidate?.payee)
        assertEquals(Categories.SHOPPING, candidate?.category)
    }

    @Test
    fun parsesCreditWithSender() {
        val candidate = TextTransactionParser.parse(
            "Rs 5,000 credited to your account on 02 Dec 2026 from TEST PAYEE.",
            today,
        )

        assertEquals(500_000L, candidate?.amountPaise)
        assertEquals(TextTxDirection.INCOME, candidate?.direction)
        assertEquals(LocalDate.of(2026, 12, 2), candidate?.date)
        assertEquals("TEST PAYEE", candidate?.payee)
        assertEquals(Categories.CREDITS, candidate?.category)
    }

    @Test
    fun refundsAreCategorizedAsRefund() {
        val candidate = TextTransactionParser.parse(
            "Refund of INR 499 processed for your order at Myntra on 01/12/2026.",
            today,
        )

        assertEquals(49_900L, candidate?.amountPaise)
        assertEquals(TextTxDirection.INCOME, candidate?.direction)
        assertEquals(LocalDate.of(2026, 12, 1), candidate?.date)
        assertEquals("Myntra", candidate?.payee)
        assertEquals(Categories.REFUND, candidate?.category)
    }

    @Test
    fun refundedToAccountWordingIsIncomeWithRealReference() {
        val candidate = TextTransactionParser.parse(
            "Dear Customer, ₹20 refunded to A/c XX1234 from Shop Alpha Ref REF111111111",
            today,
        )

        assertEquals(2_000L, candidate?.amountPaise)
        assertEquals(TextTxDirection.INCOME, candidate?.direction)
        assertEquals("credit", candidate?.transactionType)
        assertEquals(Categories.REFUND, candidate?.category)
        assertEquals("Shop Alpha", candidate?.payee)
        assertEquals("REF111111111", candidate?.reference)
    }

    @Test
    fun explicitCategoryWins() {
        val candidate = TextTransactionParser.parse(
            "Paid ₹300 for groceries on 3 Dec. Category: Groceries",
            today,
        )

        assertEquals(30_000L, candidate?.amountPaise)
        assertEquals(LocalDate.of(2026, 12, 3), candidate?.date)
        assertEquals(Categories.GROCERIES, candidate?.category)
    }

    @Test
    fun relativeDateAndPayeeStopWord() {
        val candidate = TextTransactionParser.parse(
            "Paid Rs 100 to Chai Point yesterday.",
            today,
        )

        assertEquals(10_000L, candidate?.amountPaise)
        assertEquals(LocalDate.of(2026, 12, 9), candidate?.date)
        assertEquals("Chai Point", candidate?.payee)
    }

    @Test
    fun parsesCardAlertWithSourceAndLast4() {
        val candidate = TextTransactionParser.parse(
            "Hi TEST USER,\n₹28 spent on your slice credit card xx1234 via UPI.\n" +
                "Transaction date\t01-Dec-26\nTo\tSample Medical\nRRN\t000000000000",
            today,
        )

        assertEquals(2_800L, candidate?.amountPaise)
        assertEquals(TextTxDirection.SPEND, candidate?.direction)
        assertEquals(LocalDate.of(2026, 12, 1), candidate?.date)
        assertEquals("Sample Medical", candidate?.payee)
        assertEquals(Categories.MEDICAL, candidate?.category)
        assertEquals(true, candidate?.isCard)
        assertEquals("1234", candidate?.cardLast4)
        assertEquals("Slice", candidate?.source)
    }

    @Test
    fun parsesBankEmailWithAccountMaskAndReference() {
        val candidate = TextTransactionParser.parse(
            "Hi TEST USER,\n₹340 debited from your slice account xx4321 via UPI.\n" +
                "Transaction date\t16-Dec-26\nTo\tMr SYNTHETIC PAYEE\nRRN\t100000000001",
            today,
        )

        assertEquals(34_000L, candidate?.amountPaise)
        assertEquals(TextTxDirection.SPEND, candidate?.direction)
        assertEquals(LocalDate.of(2026, 12, 16), candidate?.date)
        assertEquals("SYNTHETIC PAYEE", candidate?.payee)
        assertEquals(false, candidate?.isCard)
        assertNull(candidate?.cardLast4)
        assertEquals("4321", candidate?.accountLast4)
        assertEquals("Slice", candidate?.source)
        assertEquals("100000000001", candidate?.reference)
    }

    @Test
    fun extractsAccountMaskVariants() {
        val slashAccount = TextTransactionParser.parse(
            "Rs 250 debited from A/c XX1234 to SYNTHETIC SHOP on 04-12-26.",
            today,
        )
        assertEquals("1234", slashAccount?.accountLast4)
        assertEquals(false, slashAccount?.isCard)
        assertNull(slashAccount?.source)

        val namedAccount = TextTransactionParser.parse(
            "Rs 500 debited from your HDFC Bank account no. XX9999 via UPI on 04-12-26.",
            today,
        )
        assertEquals("9999", namedAccount?.accountLast4)
        assertEquals("HDFC Bank", namedAccount?.source)

        val labelledDigits = TextTransactionParser.parse(
            "Rs 60 debited from A/c 4321 via UPI on 04-12-26.",
            today,
        )
        assertEquals("4321", labelledDigits?.accountLast4)

        val maskedX = TextTransactionParser.parse(
            "Rs 90 debited from slice account XXXX4417 via UPI on 04-12-26.",
            today,
        )
        assertEquals("4417", maskedX?.accountLast4)
        assertEquals("Slice", maskedX?.source)

        val cardEnding = TextTransactionParser.parse(
            "Rs 75 spent on your SYNTHETIC BANK credit card ending 5678 at SYNTHETIC STORE on 04-12-26.",
            today,
        )
        assertEquals(true, cardEnding?.isCard)
        assertEquals("5678", cardEnding?.cardLast4)
        assertEquals("5678", cardEnding?.accountLast4)
        assertEquals("SYNTHETIC BANK", cardEnding?.source)
    }

    @Test
    fun parsesCreditedEmailIntoBankAccount() {
        val candidate = TextTransactionParser.parse(
            "Hi TEST USER,\n₹2,500 credited to your slice account xx4321 via UPI.\n" +
                "Transaction date\t15-Dec-26\nFrom\tMr SYNTHETIC SENDER\nRRN\t100000000002",
            today,
        )

        assertEquals(250_000L, candidate?.amountPaise)
        assertEquals(TextTxDirection.INCOME, candidate?.direction)
        assertEquals(LocalDate.of(2026, 12, 15), candidate?.date)
        assertEquals("SYNTHETIC SENDER", candidate?.payee)
        assertEquals(false, candidate?.isCard)
        assertEquals("4321", candidate?.accountLast4)
        assertEquals("Slice", candidate?.source)
        assertEquals("100000000002", candidate?.reference)

        val received = TextTransactionParser.parse(
            "₹500 received in your slice account xx4321 from Mr SYNTHETIC SENDER.",
            today,
        )
        assertEquals(TextTxDirection.INCOME, received?.direction)
        assertEquals("SYNTHETIC SENDER", received?.payee)
        assertEquals("Slice", received?.source)
        assertEquals("4321", received?.accountLast4)
    }

    @Test
    fun rejectsTextWithoutAmount() {
        assertNull(TextTransactionParser.parse("Your OTP is 123456. Do not share it.", today))
    }

    @Test
    fun rejectsBalanceOnlyText() {
        assertNull(TextTransactionParser.parse("Available balance Rs 10,000. No transaction.", today))
    }

    @Test
    fun parsesSampleUserUpiDebitEmailInAllNotificationShapes() {
        val subject = "Your UPI debit transactions on 05-January-2027"
        val body = "Hi SAMPLE USER,\n" +
            "₹146 debited from your slice account xx1234 via UPI.\n" +
            "Transaction date\t05-Jan-27\n" +
            "To\tSAMPLE PAYEE ONE\n" +
            "RRN\t000000000001"
        val flattened = "Hi SAMPLE USER, ₹146 debited from your slice account xx1234 via UPI. " +
            "Transaction date 05-Jan-27 To SAMPLE PAYEE ONE RRN 000000000001"
        val assembled = PaymentNotificationText.assemble("slice", subject, subject + body)
        for ((label, text) in listOf("tab" to body, "flattened" to flattened, "assembled" to assembled)) {
            val candidate = TextTransactionParser.parse(text, today)
            assertEquals(14_600L, candidate?.amountPaise, label)
            assertEquals(TextTxDirection.SPEND, candidate?.direction, label)
            assertEquals(LocalDate.of(2027, 1, 5), candidate?.date, label)
            assertEquals("SAMPLE PAYEE ONE", candidate?.payee, label)
            assertEquals("1234", candidate?.accountLast4, label)
            assertNull(candidate?.cardLast4, label)
            assertEquals(false, candidate?.isCard, label)
            assertEquals("000000000001", candidate?.reference, label)
            assertEquals("upi", candidate?.transactionType, label)
            assertEquals("Slice", candidate?.source, label)
        }
    }

    @Test
    fun parsesSampleUserCreditCardEmailInAllNotificationShapes() {
        val subject = "₹10 spent on your credit card"
        val body = "Hi SAMPLE USER,\n" +
            "₹10 spent on your slice credit card xx5678 via UPI.\n" +
            "Transaction date\t04-Jan-27\n" +
            "To\tSample Snacks Corner\n" +
            "RRN\t000000000002"
        val flattened = "Hi SAMPLE USER, ₹10 spent on your slice credit card xx5678 via UPI. " +
            "Transaction date 04-Jan-27 To Sample Snacks Corner RRN 000000000002"
        val assembled = PaymentNotificationText.assemble("slice", subject, subject + body)
        for ((label, text) in listOf("tab" to body, "flattened" to flattened, "assembled" to assembled)) {
            val candidate = TextTransactionParser.parse(text, today)
            assertEquals(1_000L, candidate?.amountPaise, label)
            assertEquals(TextTxDirection.SPEND, candidate?.direction, label)
            assertEquals(LocalDate.of(2027, 1, 4), candidate?.date, label)
            assertEquals("Sample Snacks Corner", candidate?.payee, label)
            assertEquals("5678", candidate?.cardLast4, label)
            assertEquals("5678", candidate?.accountLast4, label)
            assertEquals(true, candidate?.isCard, label)
            assertEquals("000000000002", candidate?.reference, label)
            assertEquals("credit_card", candidate?.transactionType, label)
            assertEquals("Slice", candidate?.source, label)
        }
    }

    @Test
    fun subjectDateAndAmountDoNotOverrideBodyValues() {
        val subject = "Transaction of ₹999 on 05-February-2027"
        val body = "Hi SAMPLE USER,\n" +
            "₹146 debited from your slice account xx1234 via UPI.\n" +
            "Transaction date\t05-Jan-27\n" +
            "To\tSAMPLE PAYEE ONE\n" +
            "RRN\t000000000001"
        val assembled = PaymentNotificationText.assemble("slice", subject, subject + body)
        val candidate = TextTransactionParser.parse(assembled, today)
        assertEquals(14_600L, candidate?.amountPaise)
        assertEquals(LocalDate.of(2027, 1, 5), candidate?.date)
        assertEquals("SAMPLE PAYEE ONE", candidate?.payee)
    }

    @Test
    fun parsesEmailAlertShapesWithoutBankSpecificRules() {
        val cases = listOf(
            EmailCase(
                label = "bank account debit with balance",
                text = "Dear Customer,\nINR 1,234.00 has been debited from your HDFC Bank account ending 1234 " +
                    "on 05-01-2027 towards Sample Merchant.\nAvailable Balance: INR 9,000.00",
                amountPaise = 123_400L,
                direction = TextTxDirection.SPEND,
                date = LocalDate.of(2027, 1, 5),
                payee = "Sample Merchant",
                type = "upi",
                isCard = false,
                cardLast4 = null,
                last4 = "1234",
                source = "HDFC Bank",
            ),
            EmailCase(
                label = "credit card labelled fields",
                text = "Transaction alert for your ICICI Bank Credit Card\n" +
                    "Dear Customer,\n" +
                    "Transaction Amount: INR 1,234.00\n" +
                    "Account Number: XXXX1234\n" +
                    "Merchant Name: Sample Merchant\n" +
                    "Date & Time: 05-01-2027 10:15\n" +
                    "Transaction Info: Credit card ending 1234 has been used for a transaction.",
                amountPaise = 123_400L,
                direction = TextTxDirection.SPEND,
                date = LocalDate.of(2027, 1, 5),
                payee = "Sample Merchant",
                type = "credit_card",
                isCard = true,
                cardLast4 = "1234",
                last4 = "1234",
                source = "ICICI Bank",
            ),
            EmailCase(
                label = "debit card spend",
                text = "Axis Bank Alerts Transaction alert for your Axis Bank Debit Card\n" +
                    "Dear Customer, Amount: Rs. 500 spent using your Axis Bank Debit Card XX1234 " +
                    "at Sample Merchant on 05-01-2027.",
                amountPaise = 50_000L,
                direction = TextTxDirection.SPEND,
                date = LocalDate.of(2027, 1, 5),
                payee = "Sample Merchant",
                type = "debit_card",
                isCard = false,
                cardLast4 = null,
                last4 = "1234",
                source = "Axis Bank",
            ),
            EmailCase(
                label = "UPI credit to bank account",
                text = "Kotak Mahindra Bank\nDear Customer,\nINR 2,500.00 has been credited to your account ending 4321 " +
                    "from Sample Employer on 05-01-2027. Transaction Info: UPI txn.",
                amountPaise = 250_000L,
                direction = TextTxDirection.INCOME,
                date = LocalDate.of(2027, 1, 5),
                payee = "Sample Employer",
                type = "upi_credit",
                isCard = false,
                cardLast4 = null,
                last4 = "4321",
                source = null,
            ),
            EmailCase(
                label = "plain bank credit",
                text = "State Bank of India\nDear Customer,\nAmount: Rs. 2,000 credited to your account ending 5678 " +
                    "from Sample Employer on 05-01-2027.",
                amountPaise = 200_000L,
                direction = TextTxDirection.INCOME,
                date = LocalDate.of(2027, 1, 5),
                payee = "Sample Employer",
                type = "credit",
                isCard = false,
                cardLast4 = null,
                last4 = "5678",
                source = null,
            ),
            EmailCase(
                label = "credit card ending used for transaction",
                text = "Kotak Mahindra Bank\nDear Customer,\nCredit card ending 2468 has been used for a transaction of " +
                    "INR 750.00 at Sample Merchant on 05-01-2027.",
                amountPaise = 75_000L,
                direction = TextTxDirection.SPEND,
                date = LocalDate.of(2027, 1, 5),
                payee = "Sample Merchant",
                type = "credit_card",
                isCard = true,
                cardLast4 = "2468",
                last4 = "2468",
                source = null,
            ),
            EmailCase(
                label = "bank UPI debit with towards merchant",
                text = "IDFC FIRST Bank\nDear Customer,\nUPI txn of INR 600.00 debited from your account XX1357 " +
                    "towards Sample Merchant on 05-01-2027.",
                amountPaise = 60_000L,
                direction = TextTxDirection.SPEND,
                date = LocalDate.of(2027, 1, 5),
                payee = "Sample Merchant",
                type = "upi",
                isCard = false,
                cardLast4 = null,
                last4 = "1357",
                source = null,
            ),
            EmailCase(
                label = "IMPS bank debit",
                text = "ICICI Bank\nDear Customer,\nIMPS transfer of INR 800.00 debited from your ICICI Bank account " +
                    "XX8642 on 05-01-2027 towards Sample Merchant.",
                amountPaise = 80_000L,
                direction = TextTxDirection.SPEND,
                date = LocalDate.of(2027, 1, 5),
                payee = "Sample Merchant",
                type = "imps",
                isCard = false,
                cardLast4 = null,
                last4 = "8642",
                source = "ICICI Bank",
            ),
        )
        for (case in cases) {
            val candidate = TextTransactionParser.parse(case.text, today)
            assertEquals(case.amountPaise, candidate?.amountPaise, case.label)
            assertEquals(case.direction, candidate?.direction, case.label)
            assertEquals(case.date, candidate?.date, case.label)
            assertEquals(case.payee, candidate?.payee, case.label)
            assertEquals(case.type, candidate?.transactionType, case.label)
            assertEquals(case.isCard, candidate?.isCard, case.label)
            assertEquals(case.cardLast4, candidate?.cardLast4, case.label)
            assertEquals(case.last4, candidate?.accountLast4, case.label)
            assertEquals(case.source, candidate?.source, case.label)
        }
    }

    @Test
    fun emailBalanceOnlyTextHasNoAmount() {
        assertNull(
            TextTransactionParser.parse(
                "Dear Customer,\nAvailable Balance: INR 10,000.00 as on 05-01-2027.",
                today,
            ),
        )
        assertNull(
            TextTransactionParser.parse(
                "Dear Customer,\nTotal Outstanding: INR 12,345.00. Credit Limit: INR 50,000.00.",
                today,
            ),
        )
    }

    @Test
    fun `real slice card repayment mail is card bill payment not income and masks footer payee`() {
        val body = "Payment received for your slice credit card Hi TEST USER NAME, We\u2019ve received your repayment of " +
            "\u20B94,321.89 for the slice credit card. The amount has been successfully credited to your card account. " +
            "Thank you for staying on top of your payments &#128156; Cheers, Team slice Make now epic! " +
            "To talk to us, drop an email to help@slice.bank.in \u00A9 slice small finance bank. All rights reserved."
        val candidate = TextTransactionParser.parse(body, today)
        assertEquals(432_189L, candidate?.amountPaise)
        assertEquals("card_bill_payment", candidate?.transactionType)
        assertEquals(TextTxDirection.TRANSFER, candidate?.direction)
        assertEquals(Categories.TRANSFERS, candidate?.category)
        assertEquals("Slice Card Bill", candidate?.payee)
        assertEquals("Slice", candidate?.source)
    }

    @Test
    fun `card repayment wording is recognised in both word-count directions`() {
        val tie = TextTransactionParser.parse(
            "Payment of Rs 4,321.00 received towards your Example Bank Credit Card ending 1234",
            today,
        )
        assertEquals("card_bill_payment", tie?.transactionType)
        assertEquals(432_100L, tie?.amountPaise)
        assertEquals(TextTxDirection.TRANSFER, tie?.direction)

        val incomeHeavy = TextTransactionParser.parse(
            "Payment received. We have received your repayment of INR 5,000.00 which has been credited to your Example Bank Credit Card account.",
            today,
        )
        assertEquals("card_bill_payment", incomeHeavy?.transactionType)
        assertEquals(TextTxDirection.TRANSFER, incomeHeavy?.direction)

        val thanks = TextTransactionParser.parse(
            "Thank you for your card payment of Rs 250.00 on your Example Bank Credit Card.",
            today,
        )
        assertEquals("card_bill_payment", thanks?.transactionType)
        assertEquals(25_000L, thanks?.amountPaise)

        val creditedTo = TextTransactionParser.parse(
            "Repayment of Rs 900 received. Amount credited to your credit card account ending 1234.",
            today,
        )
        assertEquals("card_bill_payment", creditedTo?.transactionType)
    }

    @Test
    fun `refunds reversals cashback card spends statements dues and failed payments are not card repayments`() {
        val cases = listOf(
            "Refund of Rs 500 received towards your credit card ending 1234",
            "Reversal of payment of Rs 500 credited to your credit card ending 1234",
            "Cashback of Rs 100 credited to your credit card ending 1234",
            "Payment of Rs 500 at Sample Merchant using your credit card ending 1234",
            "Your credit card statement: payment of Rs 500 received towards your credit card ending 1234",
            "Payment of Rs 500 due on your credit card ending 1234",
            "Payment reminder: Rs 500 due on your credit card ending 1234",
            "Payment of Rs 500 failed for your credit card ending 1234",
            "Payment of Rs 500 was declined on your credit card ending 1234",
        )
        for (text in cases) {
            val candidate = TextTransactionParser.parse(text, today)
            assert(candidate?.transactionType != "card_bill_payment") { text }
        }
        val incomplete = listOf(
            "Your credit card statement: payment of Rs 500 received towards your credit card ending 1234",
            "Payment of Rs 500 due on your credit card ending 1234",
            "Payment reminder: Rs 500 due on your credit card ending 1234",
            "Payment of Rs 500 failed for your credit card ending 1234",
            "Payment of Rs 500 was declined on your credit card ending 1234",
        )
        for (text in incomplete) {
            assertNull(TextTransactionParser.parse(text, today), text)
        }
    }

    @Test
    fun `footer contact phrases are never taken as payee`() {
        val cases = listOf(
            "Rs 250 debited from your account XX1234 at Sample Shop on 04-12-26. To talk to us, call 18000000000.",
            "Rs 500 credited to your account XX1234 from Sample Employer on 04-12-26. To contact us, drop an email to help@example.com.",
            "Rs 99 paid to Sample Cafe on 04-12-26. To unsubscribe, reply STOP.",
            "Rs 700 debited from your account XX1234 at Sample Store on 04-12-26. Drop an email to help@example.com for help.",
        )
        for (text in cases) {
            val candidate = TextTransactionParser.parse(text, today)
            assert(candidate != null) { text }
            val payee = candidate?.payee?.lowercase().orEmpty()
            assert(payee != "talk" && payee != "contact" && payee != "unsubscribe" && payee != "help" && payee != "us") {
                "$text -> ${candidate?.payee}"
            }
        }
        val withFooter = TextTransactionParser.parse(
            "Rs 250 debited from your account XX1234 to Sample Cafe on 04-12-26. To talk to us, call 18000000000.",
            today,
        )
        assertEquals("Sample Cafe", withFooter?.payee)
    }

    private data class EmailCase(
        val label: String,
        val text: String,
        val amountPaise: Long,
        val direction: TextTxDirection,
        val date: LocalDate,
        val payee: String?,
        val type: String,
        val isCard: Boolean,
        val cardLast4: String?,
        val last4: String?,
        val source: String?,
    )
}
