package app.track.core.parser

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlindSetRegressionTest {

    private val today = LocalDate.of(2026, 12, 30)
    private val gmailSender = PaymentNotifications.senderFor(PaymentNotifications.GMAIL_PACKAGE)

    private val footers = listOf(
        " To stop receiving promotional offers, reply STOP. Limited period offer: get up to Rs 10,000* off on flights booked this week.",
        " Manage alerts in the app. Get cashback up to Rs 500 on your next purchase. Offer valid till 31-12-2026.",
        " Never share your OTP or PIN. Limited period offer: get up to Rs 5,000 off on your next order. Unsubscribe anytime.",
        " Thank you for banking with us. Check out our offers up to Rs 25,000. T&C apply. To unsubscribe, click here.",
    )

    private fun footer(i: Int) = footers[i % footers.size]

    private val nonPaymentMails = listOf(
        "Your OTP for a transaction of INR 1,234.00 on your card ending 1234 is 123456. Do not share it with anyone.",
        "Get 10% cashback on your credit card spends. Shop now for Rs 5,000 and earn rewards.",
        "Your card statement is ready. Total amount due: INR 18,200. Minimum due: INR 900. Payment due date: 05-01-2027.",
        "Your credit card bill is due on 05-01-2027. You have spent Rs 8,000 this month.",
        "Convert your purchase of Rs 10,000 at SampleMart into easy EMIs of Rs 1,000. Reply YES.",
        "Autopay mandate of Rs 5,000 created successfully for your subscription.",
        "Standing instruction set up for Rs 3,000 on your account XX1111.",
        "Rs 6,000 will be debited from your account XX2222 on 01-01-2027 for your SIP.",
        "UPI payment of INR 1,999 to VPA sample@upi has failed. No amount has been debited.",
        "Your card transaction of Rs 2,400 at Sample Shop was declined due to insufficient limit.",
        "You have received a collect request of Rs 1,500 from Sample Person. Pay now.",
        "You earned 1,240 reward points on your spend of Rs 8,430. Redeem before 31-12-2026.",
        "Your order worth Rs 2,499 was delivered today. Rate your experience.",
        "Your order of Rs 1,299 has been shipped and will reach you soon.",
        "Cheque of Rs 15,000 deposited by Sample Person is pending clearance.",
        "NEFT payment of Rs 1,00,000 to Sample Person has been returned due to invalid IFSC.",
        "Congratulations! Your credit limit has been increased to Rs 1,50,000. Get up to Rs 10,000 cashback.",
        "Pre-approved personal loan up to Rs 5,00,000 at low interest. Apply now.",
        "Get a personal loan of Rs 2,00,000 with instant disbursal. Click here.",
        "Available Balance: INR 25,000.00 as on 12-12-2026. Thanks for banking with us.",
        "Mini statement: last credit Rs 1,000. Available balance Rs 9,000.",
        "Your insurance policy renewal premium of Rs 4,500 is due on 31-12-2026. Pay now to avoid lapse.",
        "Your mobile recharge plan of Rs 299 is expiring on 31-12-2026. Recharge now to continue.",
        "Get 2GB/day data for 28 days at Rs 299. Recharge today and win rewards.",
        "Flat 50% off on your next order. Shop for Rs 999 and save big. Limited period offer.",
        "Flight offer: get up to Rs 3,000 off on domestic flights. Book now.",
        "Your total spent this month is Rs 45,000. View your monthly report in the app.",
        "You have spent Rs 45,000 this month across categories. Open app to see insights.",
        "Available limit: INR 80,000. Credit limit: INR 1,00,000. Total outstanding: INR 12,000.",
        "Your outstanding amount is Rs 12,000. Please pay before the due date.",
        "Your electricity bill has been generated. Total Amount Due: Rs 1,250. Payment due date: 20-12-2026.",
        "Payment reminder: your bill of Rs 1,250 is due on 20-12-2026. Pay now.",
        "Your bill of Rs 1,250 for November is due on 20-12-2026. Ignore if paid.",
        "Sample Person has requested money from you on Google Pay: Rs 500. Decline or pay.",
        "Payment request of Rs 750 from Sample Person is waiting for your approval.",
        "Your UPI autopay mandate for Rs 500 is active. It will be debited on 05-01-2027.",
        "E-mandate registered successfully for Rs 2,000 towards Sample Biller.",
        "Payment of Rs 750 is scheduled for 05-01-2027. Ensure sufficient balance.",
        "Your EMI of Rs 4,500 for Sample Loan is due on 05-01-2027. Maintain balance.",
        "Your SIP of Rs 2,000 will be debited on 01-01-2027. Keep your account funded.",
        "Fixed deposit interest rates up to 7.5%. Book a new FD of Rs 10,000 today.",
        "Upgrade your credit card to a premium card with rewards worth Rs 5,000. Apply now.",
        "Fuel surcharge waiver up to Rs 250 on your credit card spends. Know more.",
        "Your 2,000 reward points worth Rs 500 are expiring today. Redeem now.",
        "Complete your KYC to avoid account freeze. Offer: get Rs 100 cashback on completion.",
        "Your account will be debited by Rs 1,000 on 05-01-2027 towards annual charges.",
        "Your card ending 1234 has a transaction limit of Rs 50,000. Update your limit in the app.",
        "You have received a payment request of Rs 2,000 from Sample Shop.",
    )

    private data class CompletedMail(
        val text: String,
        val amountPaise: Long,
        val direction: TextTxDirection,
        val type: String,
    )

    private val completedMails = listOf(
        CompletedMail("Rs 450 debited from your account XX1234 to VPA sample.shop@okaxis on 12-12-2026.", 45_000, TextTxDirection.SPEND, "upi"),
        CompletedMail("INR 2,500 credited to your account XX4321 from Sample Payee on 12-12-2026.", 250_000, TextTxDirection.INCOME, "credit"),
        CompletedMail("Rs 1,299 spent on your credit card ending 5678 at Sample Store on 12-12-2026.", 129_900, TextTxDirection.SPEND, "credit_card"),
        CompletedMail("Rs 899 spent using your debit card XX1234 at Sample Mart on 12-12-2026.", 89_900, TextTxDirection.SPEND, "debit_card"),
        CompletedMail("Rs 2,000 withdrawn from A/c XX1234 via ATM on 12-12-2026. Avl Bal Rs 5,000.", 200_000, TextTxDirection.SPEND, "debit_card"),
        CompletedMail("Rs 5,000 transferred via NEFT from your account XX1234 to account XX9999 of Sample Person on 12-12-2026.", 500_000, TextTxDirection.SPEND, "imps"),
        CompletedMail("IMPS transfer of Rs 1,500 debited from your account XX1234 on 12-12-2026 towards Sample Payee.", 150_000, TextTxDirection.SPEND, "imps"),
        CompletedMail("Salary of Rs 60,000 credited to your account XX1234 by Sample Employer on 12-12-2026.", 6_000_000, TextTxDirection.INCOME, "credit"),
        CompletedMail("Refund of Rs 499 credited to your account XX1234 from Sample Store on 12-12-2026.", 49_900, TextTxDirection.INCOME, "credit"),
        CompletedMail("Your purchase of Rs 1,999 at Sample Store has been reversed. Amount credited to your card ending 1234.", 199_900, TextTxDirection.INCOME, "credit"),
        CompletedMail("Cashback of Rs 75 has been credited to your card ending 1234 on 12-12-2026.", 7_500, TextTxDirection.INCOME, "credit"),
        CompletedMail("Rs 500 added to your wallet on 12-12-2026 via UPI from your account XX1234.", 50_000, TextTxDirection.SPEND, "upi"),
        CompletedMail("Recharge of Rs 299 is successful for your Airtel Mobile on 12-12-2026.", 29_900, TextTxDirection.SPEND, "upi"),
        CompletedMail("Your monthly auto save of Rs 1,000 for Emergency fund was successful on 12-12-2026.", 100_000, TextTxDirection.TRANSFER, "internal_transfer"),
        CompletedMail("Rs 10,000 debited from your account XX1234 for FD booking on 12-12-2026.", 1_000_000, TextTxDirection.TRANSFER, "internal_transfer"),
        CompletedMail("RD instalment of Rs 5,000 debited from A/c XX1234 on 12-12-2026.", 500_000, TextTxDirection.TRANSFER, "internal_transfer"),
        CompletedMail("Loan amount of Rs 2,00,000 has been disbursed to your account XX5678 on 12-12-2026.", 20_000_000, TextTxDirection.INCOME, "credit"),
        CompletedMail("Rs 4,499 debited from your account XX1234 towards Home Loan EMI on 12-12-2026.", 449_900, TextTxDirection.SPEND, "upi"),
        CompletedMail("Rs 5,000 debited from your account XX4321 towards your credit card payment on 12-12-2026.", 500_000, TextTxDirection.SPEND, "upi"),
        CompletedMail("Payment of Rs 25,000 received towards your SBI Card ending 3011 on 12-12-2026.", 2_500_000, TextTxDirection.TRANSFER, "card_bill_payment"),
        CompletedMail("Your e-statement is ready. Recent transaction: Rs 340 spent at Sample Snacks on 28-11-2026 on your credit card ending 1234.", 34_000, TextTxDirection.SPEND, "credit_card"),
        CompletedMail("Transaction alert for your SBI Card ending 1234\nTransaction Amount: INR 1,234.00\nMerchant Name - SampleMart / Date - 05-12-2026", 123_400, TextTxDirection.SPEND, "credit_card"),
        CompletedMail("Transaction Amount\nINR 750.00\nStatus\nPayment successful\nMerchant Name\nSample Shop", 75_000, TextTxDirection.SPEND, "upi"),
        CompletedMail("credit card XX3011 was used for Rs 4,850.00 at Barbeque Nation on 12-12-2026.", 485_000, TextTxDirection.SPEND, "credit_card"),
        CompletedMail("Payment of Rs 25,000 received towards your SBI Card ending 3011.", 2_500_000, TextTxDirection.TRANSFER, "card_bill_payment"),
        CompletedMail("Your slice credit card transaction of Rs. 100 on TEST SHOP is successful.", 10_000, TextTxDirection.SPEND, "credit_card"),
        CompletedMail("Rs 2,500 credited to your account XX4321 from Sample Payee on 12-12-2026.\nUPI Ref No\t123456789012", 250_000, TextTxDirection.INCOME, "upi_credit"),
        CompletedMail("Rs 500 credited on 12-12-2026 from Sample Payer.\nFrom A/c XX7730", 50_000, TextTxDirection.INCOME, "credit"),
        CompletedMail("Rs 500 spent on your credit card ending 7788 from bank account XX4821 on 12-12-2026 at Sample Store.", 50_000, TextTxDirection.SPEND, "credit_card"),
        CompletedMail("We confirm receipt of Rs 1,000.0 towards TEST proposal no. : 1234567890", 100_000, TextTxDirection.SPEND, "upi"),
        CompletedMail("Your A/C XXXXX123456 has a debit by transfer of Rs 100.00 on 12/12/26. Avl Bal Rs 1,000.00.-SBI", 10_000, TextTxDirection.SPEND, "upi"),
        CompletedMail("Your payment of Rs 1,299 at Sample Store on 12-12-2026 was successful. You earned 50 reward points. Get up to Rs 500 cashback next time.", 129_900, TextTxDirection.SPEND, "upi"),
        CompletedMail("Your transaction of Rs 99 on your credit card ending 1234 is successful. Cashback will be credited soon.", 9_900, TextTxDirection.SPEND, "credit_card"),
        CompletedMail("Refund of Rs 499 for your order at Sample Store has been successfully processed to your credit card ending 1234.", 49_900, TextTxDirection.INCOME, "credit"),
        CompletedMail("Reversal of Rs 700 credited to your account XX1234 on 12-12-2026.", 70_000, TextTxDirection.INCOME, "credit"),
        CompletedMail("Rs 1,200 credited to your account XX1234 from Sample Payer on 12-12-2026. Avl Bal Rs 15,000.", 120_000, TextTxDirection.INCOME, "credit"),
        CompletedMail("Avl Bal Rs 9,750. Rs 250 debited from A/c XX1234 to VPA sample@upi on 12-12-2026.", 25_000, TextTxDirection.SPEND, "upi"),
        CompletedMail("Available limit: INR 50,000. Outstanding: INR 1,000. Rs 1,200 spent at SampleMart on 12-12-2026 on your SBI Card ending 7777.", 120_000, TextTxDirection.SPEND, "credit_card"),
        CompletedMail("Rs 5,000 spent at SampleMart on your credit card ending 1234 and earned cashback of Rs 250. Cashback will be credited soon.", 500_000, TextTxDirection.SPEND, "credit_card"),
        CompletedMail("Rs 5,000 transferred via NEFT from your account to SAMPLE PERSON. The beneficiary account will be credited shortly.", 500_000, TextTxDirection.SPEND, "imps"),
        CompletedMail("Rs 100 debited from A/c XX1234 to VPA: sample.cafe@okaxis on 12-12-2026.", 10_000, TextTxDirection.SPEND, "upi"),
        CompletedMail("INR 10,000 credited to your account XX1234 from Sample Employer via NEFT on 12-12-2026. Pay any UPI bill to earn cashback.", 1_000_000, TextTxDirection.INCOME, "credit"),
        CompletedMail("INR 1,234.00 has been debited from your account ending 1234 towards Sample Merchant on 12-12-2026. Available Balance: INR 9,000.00", 123_400, TextTxDirection.SPEND, "upi"),
        CompletedMail("Rs 600 debited from your account XX1234 on 12-12-2026 for a purchase at Sample Shop. Total spent this month: Rs 9,000.", 60_000, TextTxDirection.SPEND, "upi"),
    )

    @Test
    fun `at least forty non-payment mails with footer amounts never become phantom payments`() {
        assertTrue(nonPaymentMails.size >= 40)
        val failures = ArrayList<String>()
        for ((index, body) in nonPaymentMails.withIndex()) {
            val mail = body + footer(index)
            val strict = TextTransactionParser.parse(mail, today, strict = true)
            if (strict != null) failures += "STRICT PHANTOM (${strict.amountPaise} ${strict.direction}): $mail"
            val lenient = TextTransactionParser.parse(mail, today)
            if (lenient != null) failures += "PHANTOM (${lenient.amountPaise} ${lenient.direction}): $mail"
            if (PaymentNotifications.isReviewableMoneyEvent(gmailSender, mail)) {
                failures += "REVIEWABLE NON-PAYMENT: $mail"
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun `at least forty completed payment mails with advert footers parse strictly and pass the gate`() {
        assertTrue(completedMails.size >= 40)
        val failures = ArrayList<String>()
        for ((index, mail) in completedMails.withIndex()) {
            val body = mail.text + footer(index)
            val candidate = TextTransactionParser.parse(body, today, strict = true)
            if (candidate == null) {
                failures += "MISS: ${mail.text}"
                continue
            }
            if (candidate.amountPaise != mail.amountPaise) {
                failures += "AMOUNT expected ${mail.amountPaise} got ${candidate.amountPaise}: ${mail.text}"
            }
            if (candidate.direction != mail.direction) {
                failures += "DIRECTION expected ${mail.direction} got ${candidate.direction}: ${mail.text}"
            }
            if (candidate.transactionType != mail.type) {
                failures += "TYPE expected ${mail.type} got ${candidate.transactionType}: ${mail.text}"
            }
            if (!PaymentNotifications.isReviewableMoneyEvent(gmailSender, body)) {
                failures += "GATE REJECTED PAYMENT: $mail"
            }
            if (SmsTriage.classifyNotification(gmailSender, body) != null) {
                failures += "CLASSIFY REJECTED PAYMENT: $mail"
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun `completed mails without footer still parse and gate accepts`() {
        for (mail in completedMails) {
            assertNotNull(TextTransactionParser.parse(mail.text, today, strict = true), mail.text)
            assertTrue(PaymentNotifications.isReviewableMoneyEvent(gmailSender, mail.text), mail.text)
        }
    }

    @Test
    fun `non-payment notices are dropped by the mail gate specifically`() {
        val mail = "Your payment of Rs 500 was declined. No amount has been debited. " + footers[0]
        assertNull(TextTransactionParser.parse(mail, today, strict = true))
        assertFalse(PaymentNotifications.isReviewableMoneyEvent(gmailSender, mail))
        assertEquals(
            TriageReason.AUTO,
            SmsTriage.classifyNotification(gmailSender, mail),
        )
    }
}
