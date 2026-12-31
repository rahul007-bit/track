package app.track.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CategoriesTest {

    private fun cat(
        pos: String?,
        type: String? = "upi",
        category: String? = null,
        smsType: String = "transaction",
        learned: String? = null,
        body: String? = null,
    ) = Categories.assign(pos, type, category, smsType, learned, body)

    @Test
    fun cashMarkersWinForDebitCard() {
        assertEquals(Categories.CASH, cat("NFS*CASH WDL", type = "debit_card"))
        assertEquals(Categories.CASH, cat("ATM Cash Withdrawal", type = "debit_card"))
    }

    @Test
    fun missingPosIsNotCash() {
        assertEquals(Categories.UNCATEGORIZED, cat(null, type = "debit_card"))
        assertEquals(Categories.FOOD, cat("Atmosphere Cafe", type = "debit_card"))
        assertEquals(Categories.UNCATEGORIZED, cat("Atmosphere", type = "debit_card"))
        assertEquals(Categories.UNCATEGORIZED, cat("NFS Store", type = "debit_card"))
    }

    @Test
    fun merchantTableMatches() {
        assertEquals(Categories.FOOD, cat("Jubilant foodworks UPIN"))
        assertEquals(Categories.FOOD, cat("Swiggy One Benefit"))
        assertEquals(Categories.TRANSFERS, cat("AMAZON PAY INDIA"))
        assertEquals(Categories.MEDICAL, cat("Apollo Pharmacy"))
        assertEquals(Categories.TRANSPORT, cat("IRCTC RAIL TICKET"))
        assertEquals(Categories.UTILITIES, cat("Torrent Power"))
        assertEquals(Categories.ENTERTAINMENT, cat("Netflix.com"))
        assertEquals(Categories.UTILITIES, cat("AWS India, Amazon Web Services"))
        assertEquals(Categories.GROCERIES, cat("BLINKIT GURGAON"))
        assertEquals(Categories.INSURANCE, cat("ManipalCigna Health Insurance"))
    }

    @Test
    fun typeBasedDefaults() {
        assertEquals(Categories.CREDITS, cat("Person A", type = "upi_credit"))
        assertEquals(Categories.CREDITS, cat("Person A", type = "credit"))
        assertEquals(Categories.REFUND, cat("Merchant X", type = "credit", category = "refund"))
        assertEquals(Categories.TRANSFERS, cat("Daily saver", type = "internal_transfer"))
        assertEquals(Categories.TRANSFERS, cat(null, type = "card_bill_payment"))
        assertEquals(Categories.UTILITIES, cat("Torrent Power", type = "bill_pay"))
        assertEquals(Categories.UTILITIES, cat(null, type = null, category = null, smsType = "statement"))
    }

    @Test
    fun creditSubtypes() {
        assertEquals(Categories.SALARY, cat("ACME Salary", type = "credit"))
        assertEquals(Categories.INTEREST, cat("Interest paid", type = "upi_credit"))
        assertEquals(Categories.REIMBURSEMENT, cat("Expense reimbursement", type = "credit"))
        assertEquals(Categories.REWARDS, cat("Cashback reward", type = "upi_credit"))
        assertEquals(Categories.LOAN, cat("Loan disbursal", type = "credit"))
        assertEquals(Categories.INVESTMENT_RETURNS, cat("Dividend payout", type = "credit"))
        assertEquals(Categories.REFUND, cat("Refund for order", type = "credit"))
    }

    @Test
    fun learnedCategoryOnlyOverridesOrdinarySpends() {
        assertEquals(Categories.INSURANCE, cat("Swiggy", learned = Categories.INSURANCE))
        assertEquals(Categories.REFUND, cat("Swiggy", category = "refund", learned = Categories.INSURANCE))
        assertEquals(Categories.CREDITS, cat("Swiggy", type = "upi_credit", learned = Categories.INSURANCE))
        assertEquals(Categories.TRANSFERS, cat("Swiggy", type = "internal_transfer", learned = Categories.INSURANCE))
        assertEquals(Categories.UTILITIES, cat("Swiggy", type = "bill_pay", learned = Categories.INSURANCE))
        assertEquals(
            Categories.UTILITIES,
            cat(null, type = null, smsType = "statement", learned = Categories.INSURANCE),
        )
        assertEquals(Categories.CASH, cat("ATM", type = "debit_card", learned = Categories.INSURANCE))
        assertEquals(Categories.TRANSFERS, cat("slice small fin", learned = Categories.INSURANCE))
    }

    @Test
    fun learnedCreditCategoryAppliesToFutureCredits() {
        assertEquals(
            Categories.SALARY,
            cat("Synthetic Payer", type = "credit", learned = Categories.SALARY),
        )
        assertEquals(
            Categories.INCOME,
            cat("Synthetic Payer", type = "upi_credit", learned = Categories.INCOME),
        )
        assertEquals(
            Categories.CREDITS,
            cat("Synthetic Payer", type = "credit", learned = Categories.FOOD),
        )
    }

    @Test
    fun learnedUncategorizedFallsBackToKeywords() {
        assertEquals(Categories.FOOD, cat("Swiggy", learned = Categories.UNCATEGORIZED))
    }

    @Test
    fun knownSubstringCollisionsAreGone() {
        assertEquals(Categories.FOOD, cat("LICIOUS"))
        assertEquals(Categories.TRANSFERS, cat("slice"))
        assertEquals(Categories.TRANSFERS, cat("slice small fin"))
        assertEquals(Categories.TRANSFERS, cat("SLICE SMALL FIN"))
        assertEquals(Categories.TRANSFERS, cat("cred"))
        assertEquals(Categories.TRANSFERS, cat("paytm"))
        assertEquals(Categories.TRANSFERS, cat("google pay"))
        assertEquals(Categories.TRANSFERS, cat("amazon pay"))

        assertEquals(Categories.FOOD, cat("Coca Cola"))
        assertEquals(Categories.SHOPPING, cat("Apollo Tyres"))
        assertEquals(Categories.MEDICAL, cat("Apollo Pharmacy"))
        assertEquals(Categories.SHOPPING, cat("Indigo Paints"))
        assertEquals(Categories.TRAVEL, cat("Indigo Airlines"))
        assertEquals(Categories.MEDICAL, cat("Drugstore"))
        assertEquals(Categories.GROCERIES, cat("General Store"))
        assertEquals(Categories.FUEL, cat("Gas Station"))
        assertEquals(Categories.UTILITIES, cat("LPG Gas"))
        assertEquals(Categories.UNCATEGORIZED, cat("Annual Fees"))
        assertEquals(Categories.FOOD, cat("Billys Cafe"))
        assertEquals(Categories.TRAVEL, cat("Grand Hospitality"))
    }

    @Test
    fun missingIndianMerchantsAreCovered() {
        assertEquals(Categories.TRANSPORT, cat("Indian Railways"))
        assertEquals(Categories.GROCERIES, cat("D Mart"))
        assertEquals(Categories.GROCERIES, cat("Reliance Fresh"))
        assertEquals(Categories.GROCERIES, cat("Metro Cash and Carry"))
        assertEquals(Categories.UTILITIES, cat("Tata Power"))
        assertEquals(Categories.UTILITIES, cat("BSNL"))
        assertEquals(Categories.TRAVEL, cat("EasyMyTrip"))
        assertEquals(Categories.TRAVEL, cat("Ixigo"))
        assertEquals(Categories.EDUCATION, cat("Aakash Institute"))
        assertEquals(Categories.EMI, cat("Bajaj Finance EMI"))
        assertEquals(Categories.INVESTMENT, cat("Zerodha"))
        assertEquals(Categories.INVESTMENT, cat("Groww mutual fund"))
    }

    @Test
    fun cloudBillsAreNotEntertainment() {
        assertEquals(Categories.UTILITIES, cat("AWS India"))
        assertEquals(Categories.UTILITIES, cat("Google Workspace"))
        assertEquals(Categories.UTILITIES, cat("Google Cloud"))
        assertEquals(Categories.ENTERTAINMENT, cat("Google Play"))
        assertEquals(Categories.ENTERTAINMENT, cat("YouTube Premium"))
        assertEquals(
            Categories.INVESTMENT,
            Categories.assign("HSBC Midcap Fund - Regular Growth", "bill_pay", "investment", "transaction"),
        )
    }

    @Test
    fun unknownMerchantsStayUncategorized() {
        assertEquals(Categories.UNCATEGORIZED, cat("Person B"))
        assertEquals(Categories.UNCATEGORIZED, cat("Merchant A"))
        assertEquals(Categories.UNCATEGORIZED, cat("Random Unknown Merchant", type = "credit_card"))
    }

    @Test
    fun merchantKeysCanonicalizePaymentNoise() {
        assertEquals("swiggy", Categories.merchantKey("Swiggy"))
        assertEquals("swiggy", Categories.merchantKey("SWIGGY*ORDER"))
        assertEquals("swiggy", Categories.merchantKey("Swiggy Ltd"))
        assertEquals("swiggy", Categories.merchantKey("UPI/SWIGGY"))
        assertTrue(Categories.merchantKeys("SWIGGY*ORDER").contains("swiggy order"))
    }

    @Test
    fun personLikeUpiDebitsFallBackToTransfers() {
        val icici = "ICICI Bank Acct XX111 debited for Rs 500.00; A KUMAR credited. UPI:1."
        val slice = "Rs. 10 sent from a/c xx4417 to TEST PAYEE (UPI Ref: 1)."
        assertEquals(Categories.TRANSFERS, cat("A KUMAR", body = icici))
        assertEquals(Categories.TRANSFERS, cat("B KUMAR", body = icici))
        assertEquals(Categories.TRANSFERS, cat("TEST PAYEE", body = slice))
    }

    @Test
    fun shopsWithPersonNamesAreNotGuessedAsTransfers() {
        val body = "ICICI Bank Acct XX111 debited for Rs 500.00; SAMPLE AGENCY credited. UPI:1."
        assertEquals(Categories.UNCATEGORIZED, cat("SAMPLE AGENCY", body = body))
        assertEquals(Categories.UNCATEGORIZED, cat("SAMPLE TRADERS", body = body))
        assertEquals(Categories.SHOPPING, cat("Happy cycle shop", body = body))
        assertEquals(Categories.SHOPPING, cat("SAMPLE FASHION", body = body))
        assertEquals(Categories.GROCERIES, cat("SAMPLE SPICES", body = body))
        assertEquals(Categories.TRAVEL, cat("SAMPLE TOURS", body = body))
        assertEquals(Categories.SHOPPING, cat("SAMPLE FURNITURE", body = body))
        assertEquals(Categories.SHOPPING, cat("SAMPLE ELECTRIC AND HARDWARE", body = body))
    }

    @Test
    fun autopayMerchantsAreNeverPersonTransfers() {
        val body = "Successfully paid Rs.2 from slice a/c XX4417 to Google on 28-Jun-26 via UPI AutoPay."
        assertEquals(Categories.UNCATEGORIZED, cat("Google", category = "autopay", body = body))
        assertEquals(
            Categories.UNCATEGORIZED,
            cat("Anomaly", category = "autopay", body = body.replace("Google", "Anomaly")),
        )
    }

    @Test
    fun commonShopKeywordsAreCategorized() {
        assertEquals(Categories.SHOPPING, cat("Zudio"))
        assertEquals(Categories.FOOD, cat("Sample Idli"))
        assertEquals(Categories.ENTERTAINMENT, cat("District Movies"))
        assertEquals(Categories.MEDICAL, cat("Wellness Forever MH"))
        assertEquals(Categories.TRANSPORT, cat("Parkplus"))
    }

    @Test
    fun ownTransferNamesMatchTruncatedPayees() {
        val names = setOf("test payee kumar example")
        assertTrue(Categories.isOwnTransferName("Test Payee Kum", names))
        assertTrue(Categories.isOwnTransferName("MR TEST PAYEE KUM", names))
        assertFalse(Categories.isOwnTransferName("Other Person Example", names))
        assertFalse(Categories.isOwnTransferName("Test", names))
    }

    @Test
    fun ownAccountMentionNeedsADifferentAccount() {
        val accounts = listOf(
            "Slice" to "4417",
            "Slice" to "7346",
            "ICICI Bank" to "1111",
            "SBI" to "2222",
        )
        val sliceBody = "Rs. 1,346 sent from a/c xx4417 on 02-Nov-26 to TEST PAYEE - slice"
        assertFalse(Categories.mentionsOtherAccount(sliceBody, "Slice", null, accounts))
        assertFalse(Categories.mentionsOtherAccount(sliceBody, "Slice", "4417", accounts))

        val toIcici = "Rs. 500 sent from a/c xx4417 to ICICI Bank a/c xx1111 - slice"
        assertTrue(Categories.mentionsOtherAccount(toIcici, "Slice", null, accounts))

        val iciciToSlice = "ICICI Bank Acct XX111 debited Rs 500; transferred to xx4417"
        assertTrue(Categories.mentionsOtherAccount(iciciToSlice, "ICICI Bank", "1111", accounts))
        assertFalse(Categories.mentionsOtherAccount(iciciToSlice, "ICICI Bank", null, accounts))
    }

    @Test
    fun maskedPanOnlyMatchesAccountTokensNotAmountsOrRefs() {
        val accounts = listOf(
            "Synthetic Bank" to "0000",
            "Other Bank" to "1234",
            "Third Bank" to "7515",
        )
        val amountOnly = "Rs. 7,515.25 debited from A/c XX0000 on 01-Nov-26 to Sample Payee"
        assertFalse(Categories.mentionsOtherAccount(amountOnly, "Synthetic Bank", "0000", accounts))

        val refOnly = "Rs. 250.00 debited from A/c XX0000 on 01-Nov-26 to Sample Payee (UPI Ref: 991234000000)"
        assertFalse(Categories.mentionsOtherAccount(refOnly, "Synthetic Bank", "0000", accounts))

        val maskedAck = "Rs. 250.00 sent from A/c XX0000 to A/c XX1234 on 01-Nov-26"
        assertTrue(Categories.mentionsOtherAccount(maskedAck, "Synthetic Bank", "0000", accounts))

        val maskedXs = "Rs. 250.00 sent from A/c XX0000 to XXXXXX1234 on 01-Nov-26"
        assertTrue(Categories.mentionsOtherAccount(maskedXs, "Synthetic Bank", "0000", accounts))

        val sameBankOtherPan = accounts + ("Synthetic Bank" to "1234")
        assertTrue(Categories.mentionsOtherAccount(maskedAck, "Synthetic Bank", "0000", sameBankOtherPan))
        val ownOnly = "Rs. 250.00 sent from A/c XX1234 on 01-Nov-26"
        assertFalse(Categories.mentionsOtherAccount(ownOnly, "Synthetic Bank", "1234", sameBankOtherPan))
    }

    @Test
    fun selfFundTransferCueOnCreditWinsOverCredits() {
        assertEquals(Categories.SELF_TRANSFER, cat("MOB/SELFFT/000000000000", type = "credit"))
        assertEquals(
            Categories.SELF_TRANSFER,
            cat(
                null,
                type = "credit",
                body = "INR 500.00 credited to A/c no. XX0000. Info - MOB/SELFFT/000000000000",
            ),
        )
    }

    @Test
    fun personFallbackNeedsTheOriginalSms() {
        assertEquals(Categories.UNCATEGORIZED, cat("Test Payee Kum"))
        assertEquals(Categories.UNCATEGORIZED, cat("Chai"))
    }

    @Test
    fun knownBillersAndCashBeatThePersonFallback() {
        val body = "ICICI Bank Acct XX111 debited for Rs 500.00; Indian Railways credited. UPI:1."
        assertEquals(Categories.TRANSPORT, cat("Indian Railways", body = body))
        assertEquals(Categories.CASH, cat("HDFC ATM", type = "upi", body = body))
        assertEquals(Categories.CASH, cat("BOB ATM Cash Wi", type = "upi", body = body))
        assertEquals(Categories.TRANSPORT, cat("NMMTGhansoli C4285", body = body))
        assertEquals(Categories.TRANSPORT, cat("THANE MUNICIPAL TRANSPORT", body = body))
        assertEquals(Categories.UTILITIES, cat("THANE MUNICIPAL", body = body))
        assertEquals(Categories.UTILITIES, cat("AutoPay Bharat, Autopay", body = body))
        assertEquals(Categories.TRANSPORT, cat("DEPOT MANAGER DEPOT3", body = body))
    }

    @Test
    fun categoryListIsStable() {
        assertEquals(26, Categories.all().size)
        assertEquals(Categories.all().distinct(), Categories.all())
        assertEquals(16, Categories.spend().size)
        assertEquals(10, Categories.credit().size)
        assertTrue(Categories.CREDITS in Categories.credit())
        assertTrue(Categories.EMI in Categories.spend())
        assertTrue(Categories.SELF_TRANSFER in Categories.spend())
        assertTrue(Categories.SELF_TRANSFER in Categories.credit())
    }

    @Test
    fun sameIssuerCardNeverMatchesOwnBankNameInMentionsOtherAccount() {
        val accounts = listOf("SBI" to "2222", "SBI Card" to "4444", "ICICI Bank" to "1111")
        val cardPurchase = "Rs.500.00 spent on your SBI Credit Card ending 4444 at Sample Store on 01-11-26. https://sbicard.com/Dispute"
        assertFalse(Categories.mentionsOtherAccount(cardPurchase, "SBI Card", "4444", accounts))
    }

    @Test
    fun upiEnvelopeAndTruncatedCardBillPayeesAreHandledCleanly() {
        assertEquals("person a", Categories.merchantKey("UPI/P2A/111122223333/Person A"))
        assertEquals(Categories.SELF_TRANSFER, cat("UPI/P2M/111122223333/Sample Bank Credit Car"))
        assertEquals(Categories.SELF_TRANSFER, cat("Sample Bank Credit Ca"))
        assertEquals(Categories.SELF_TRANSFER, cat("FUND SAMPLE FIRST ACCO"))
        assertEquals(Categories.SELF_TRANSFER, cat("Scapia"))
    }

    @Test
    fun genericTransferKeysNeverCollapseDifferentAccounts() {
        val first = Categories.merchantKey("123456789012 Transfer I.")
        val second = Categories.merchantKey("987654321098 Transfer I.")
        assertNotNull(first)
        assertNotNull(second)
        assertNotEquals(first, second)
        assertTrue(first.contains("9012"), first)
        assertTrue(second.contains("1098"), second)
        assertFalse(Categories.merchantKeys("123456789012 Transfer I.").contains("transfer i"))
        assertNull(Categories.merchantKey("Transfer I."))
        assertNull(Categories.merchantKey("UPI Transfer"))
        assertNull(Categories.merchantKey("Payment"))
        assertTrue(Categories.merchantKeys("Transfer I.").isEmpty())
        assertTrue(Categories.merchantKeys("UPI/Transfer").isEmpty())
    }

    @Test
    fun samePayeeAcrossBankEnvelopesSharesNormalisedKey() {
        val vpa = Categories.merchantKey("sample@paytm")
        assertNotNull(vpa)
        assertEquals(vpa, Categories.merchantKey("sample@hdfcbank"))
        assertEquals(Categories.merchantKey("SAMPLE MART"), Categories.merchantKey("PUR/SAMPLE MART/CITY"))
        assertEquals(Categories.merchantKey("Ravi Kumar"), Categories.merchantKey("NEFT-HDFC0000001-Ravi Kumar"))
        assertEquals(Categories.merchantKey("SAMPLE"), Categories.merchantKey("UPI/P2M/123456789012/SAMPLE/HDFC/Paym"))
        assertEquals(Categories.merchantKey("Ravi Kumar"), Categories.merchantKey("Mr Ravi Kumar"))
    }

    @Test
    fun numericVpaMatchesOnlySameNumberAcrossDomains() {
        val paytmHandle = Categories.merchantKeys("8881234567@paytm")
        assertEquals(Categories.merchantKey("8881234567@paytm"), Categories.merchantKey("8881234567@okaxis"))
        assertTrue(paytmHandle.contains("vpa:8881234567@paytm"))
        assertFalse(paytmHandle.contains("paytm"))
        assertTrue(paytmHandle.intersect(Categories.merchantKeys("9997654321@paytm").toSet()).isEmpty())
        assertTrue(paytmHandle.intersect(Categories.merchantKeys("Paytm").toSet()).isEmpty())
    }

    @Test
    fun dotWebSuffixStripsOnlyWhenItCameFromADot() {
        assertEquals("amazon", Categories.merchantKey("AMAZON.IN"))
        assertEquals(Categories.merchantKey("Amazon"), Categories.merchantKey("AMAZON.IN"))
        assertEquals(Categories.merchantKey("Amazon"), Categories.merchantKey("amazon.com"))
        assertEquals(Categories.merchantKey("Shop"), Categories.merchantKey("SHOP.CO.IN"))
        // Rows learned under the previous key still resolve for the same text.
        assertTrue(Categories.merchantKeys("AMAZON.IN").contains("amazon in"))
        // A spaced "in" is part of the phrase, never a web suffix.
        assertEquals("check in", Categories.merchantKey("Check in"))
        assertNull(Categories.merchantKey("Transfer in"))
    }

    @Test
    fun gatewayVpaHandlesStayDistinct() {
        val handles = listOf(
            "paytmqr123456@ptys",
            "paytmqr654321@ptys",
            "bharatpe1234@ybl",
            "bharatpe5678@ybl",
            "q123456@ybl",
            "q654321@ybl",
        )
        val learned = handles.map { Categories.merchantKey(it) }
        assertTrue(learned.all { it != null })
        assertEquals(learned.size, learned.toSet().size)
        assertTrue(Categories.merchantKeys("paytmqr123456@ptys").none { it == "paytm" || it == "ptys" })
    }

    @Test
    fun honorificIsKeptWhenOnlyOneMeaningfulTokenWouldRemain() {
        assertNotEquals(Categories.merchantKey("Mr Sharma"), Categories.merchantKey("Mrs Sharma"))
        assertTrue(Categories.merchantKeys("Mr Sharma").intersect(Categories.merchantKeys("Mrs Sharma").toSet()).isEmpty())
        assertEquals("Ravi Kumar".lowercase(), Categories.merchantKey("Mr Ravi Kumar"))
        assertEquals(Categories.merchantKey("Ravi Kumar"), Categories.merchantKey("Mr Ravi Kumar"))
    }

    @Test
    fun nonLatinPayeeNamesKeepLettersAndCombiningMarks() {
        val hindi = Categories.merchantKeys("राहुल शर्मा")
        assertTrue(hindi.isNotEmpty())
        assertEquals(Categories.merchantKey("राहुल शर्मा"), Categories.merchantKey("राहुल शर्मा"))
        assertTrue(Categories.merchantKeys("प्रिया नायर").isNotEmpty())
        assertTrue(hindi.intersect(Categories.merchantKeys("Rahul Sharma").toSet()).isEmpty())
    }

    @Test
    fun oldStoredMerchantKeysStillResolve() {
        assertTrue(Categories.merchantKeys("sample@paytm").contains("sample paytm"))
        assertTrue(Categories.merchantKeys("PUR/SAMPLE MART/CITY").contains("pur sample mart city"))
        assertTrue(Categories.merchantKeys("Mr Ravi Kumar").contains("mr ravi kumar"))
        assertTrue(Categories.merchantKeys("NEFT-HDFC0000001-Ravi Kumar").contains("hdfc0000001 ravi kumar"))
    }
}
