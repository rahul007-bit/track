package app.track.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmsTriageTest {

    @Test
    fun flagsOtpsAndMarketing() {
        assertTrue(SmsTriage.isNonTransaction("000000 is your OTP to login. Do not share with anyone."))
        assertTrue(SmsTriage.isNonTransaction("Use 111111 to verify your payee addition"))
        assertTrue(SmsTriage.isNonTransaction("Flat 20% off this weekend. Use promo code SAVE20. To unsubscribe reply STOP"))
    }

    @Test
    fun flagsUnsolicitedLoanAndEmiOffers() {
        assertTrue(
            SmsTriage.isNonTransaction(
                "Congratulations! You are pre-approved for a personal loan of Rs. 5,00,000 with flexible EMIs. Apply now and get funds in 24 hours.",
            ),
        )
        assertTrue(
            SmsTriage.isNonTransaction(
                "Convert your purchase of Rs 24,999 into easy EMIs of Rs 2,083/month. Reply YES to convert now.",
            ),
        )
        assertTrue(
            SmsTriage.isNonTransaction(
                "Dear Customer, you are eligible for a top-up loan of Rs 1,50,000. Repay in 24 EMIs. Call or apply online today.",
            ),
        )
    }

    @Test
    fun flagsUtilityServiceNotices() {
        assertTrue(SmsTriage.isNonTransaction("Meter for Svc. 00000000000 read on 2024-01-10.Reading 1000"))
        assertTrue(SmsTriage.isNonTransaction("Dear Customer, power supply of Service No.0000000000 is affected due to technical fault"))
        assertTrue(SmsTriage.isNonTransaction("A Special Customer Service Camp is organised by Torrent Power on Wed"))
        assertTrue(SmsTriage.isNonTransaction("Dear Customer, for your convenience, TPL Customer Care Center will remain open on 22nd Nov"))
        assertTrue(SmsTriage.isNonTransaction("MSEDCL Abhay Yojana 2026 is now live! Get 100% interest waiver on arrears"))
        assertTrue(SmsTriage.isNonTransaction("Dear customer, due to technical fault our helpline is unavailable for next few hours"))
    }

    @Test
    fun flagsCollectRequests() {
        assertTrue(SmsTriage.isNonTransaction("District by Zomato has requested money from you on your slice app."))
    }

    @Test
    fun flagsNewSenderBookingsAndPolicyNotices() {
        assertTrue(SmsTriage.isNonTransaction("Dear Person A, your booking for Dinner on 14 Nov 2024 is confirmed."))
        assertTrue(SmsTriage.isNonTransaction("Good news! Your tickets for Event with booking reference REF123 are confirmed."))
        assertTrue(SmsTriage.isNonTransaction("Congrats! Your Health Insurance policy POLICY1 is active! Please acknowledge the Customer Information Sheet."))
        assertTrue(SmsTriage.isNonTransaction("Enjoy Unlimited local, STD and roaming calls, 100 SMS/Day, 2.5GB/day, Unlimited 5G data."))
        assertTrue(SmsTriage.isNonTransaction("Missing alarm chain pulling is a criminal offense."))
        assertTrue(SmsTriage.isNonTransaction("अब बेफिक्र होकर डाटा का इस्तेमाल करें 1GB डाटा का लोन पाएं *567*3#"))
        assertTrue(SmsTriage.isNonTransaction("Airtel-S", "Enjoy 12GB data valid for 30 days."))
        assertTrue(SmsTriage.isNonTransaction("AX-ICICIT-S", "Calls from Bank starting with 1600 are official and legitimate."))
        assertTrue(SmsTriage.isNonTransaction("AX-ICICIT-S", "You have enabled biometric authentication for UPI payments."))
        assertTrue(SmsTriage.isNonTransaction("AX-CLRTRP-S", "Your refund of Rs.1234.00 for Trip ID 000000 will be credited within 3-5 working days to the original payment source."))
        assertTrue(SmsTriage.isNonTransaction("BT-BITLAA-S", "Management have all rights to un-board drunk passengers."))
        assertTrue(SmsTriage.isNonTransaction("1900", "PORT 0000000000"))
        assertTrue(SmsTriage.isNonTransaction("BP-SAMPLE-S", "Your service auto-verify code is 000000."))
        assertTrue(SmsTriage.isNonTransaction("VA-EPFOHO-G", "PF interest of 1234 for 2025-26 credited to your UAN 000000000000"))
    }

    @Test
    fun flagsTelecomOfferAndExpiryNoiseWithoutHidingBills() {
        assertTrue(SmsTriage.isNonTransaction("JD-JIOINF-S", "Your Jio plan of Rs. 299 is expiring on 18-Dec-26. Visit MyJio to renew."))
        assertTrue(SmsTriage.isNonTransaction("AD-VICARE-S", "Alert! You have exhausted 90% of your daily high-speed data quota. Get 1GB pack at Rs. 19."))
        assertTrue(SmsTriage.isNonTransaction("AM-VICARE-S", "Special recharge offer! Get 2GB/day for 28 days at Rs. 299. Activate Vi Tunes free."))
        assertTrue(SmsTriage.isNonTransaction("JM-JIONET-S", "Get 1GB Emergency Data Loan on your Jio number. Dial *567*1# to claim."))
        assertTrue(SmsTriage.isNonTransaction("AD-VICARE-S", "Outgoing services have been barred on your Vi number 9000000000. Plan valid till 10 Dec 2026."))

        assertFalse(SmsTriage.isNonTransaction("JD-JIOPAY-S", "Bill for Jio number 9000000000 is generated. Total Amount payable: Rs. 599.00. Payment due date: 20-Dec-2026."))
        assertFalse(SmsTriage.isNonTransaction("AD-VICARE-S", "Your Vi postpaid bill of Rs. 499.00 is due on 22-Dec-2026."))
    }

    @Test
    fun keepsTelecomMessagesThatCarryMoneyOrDueCues() {
        assertFalse(
            SmsTriage.isNonTransaction(
                "JD-JIOINF-S",
                "Your Jio plan of Rs. 299 is expiring on 18-Dec-26. Rs. 299 due on 20-Dec-26 for renewal.",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "JM-JIONET-S",
                "Get 1GB Emergency Data Loan on your Jio number. Rs. 50 will be debited. Dial *567*1# to claim.",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "AD-Airtel-S",
                "Enjoy unlimited calls and 1.5GB/day data with your Rs. 299 recharge. Payment received.",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "AD-VICARE-S",
                "Your Vi plan of Rs. 499 has expired. Bill of Rs. 499 is due on 20-Dec-26.",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "JD-JIOPAY-S",
                "Dial *567*1# to pay your Jio bill of Rs. 499 due on 20-Dec-26.",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "AD-Airtel-S",
                "Your recharge of Rs. 199 for Airtel no. 9000000001 is successful. Enjoy unlimited calls.",
            ),
        )
    }

    @Test
    fun flagsTelecomOnboardingAndPenaltyNotices() {
        assertTrue(
            SmsTriage.isNonTransaction(
                "JD-JIOINF-S",
                "We are excited to have you on board, Person A is 9000000010. You can download the Customer acquisition form(CAF) generated from details submitted by you. Note: CAF can be downloaded within 7 days from date of activation. Providing false details carries a fine up to Rs.50 lakh and a punishable offence under the Telecom Act, 2023 with imprisonment up to 3 years.",
            ),
        )
        assertTrue(
            SmsTriage.isNonTransaction(
                "JD-JIOINF-S",
                "A new Jio connection activation request has been generated for mobile number 9000000011 against your Aadhaar XXXXXXXX1234. Visit www.sancharsaathi.gov.in to track it.",
            ),
        )
        assertTrue(
            SmsTriage.isNonTransaction(
                "JD-JIOINF-S",
                "Your request to port 9000000012 to Jio has been approved. Your number will be ported to Jio on 12-Aug-26 09:00 hrs, and Jio services will be activated by 13-Aug-26 06:00 hrs.",
            ),
        )
        assertTrue(
            SmsTriage.isNonTransaction(
                "AD-Airtel-S",
                "JioHotstar 30 days with Airtel is now ACTIVE on 9000000013. Start watching on JioHotstar with your Airtel number.",
            ),
        )
        assertTrue(
            SmsTriage.isNonTransaction(
                "JD-JIOINF-S",
                "वर्तमान रिचार्ज प्लान 19-Dec-26 23:59 Hrs रोजी समाप्त होत आहे! Jio नंबर: 9000000014 प्लान नाव: Rs299_28D_2GB/D_56GB MyJio वापरून रिचार्ज करा.",
            ),
        )
        assertTrue(
            SmsTriage.isNonTransaction(
                "JD-JIOINF-S",
                "आपके Jio नंबर 9000000015 के प्लान की वैधता जल्द ही समाप्त हो जाएगी| सेवाओं के बंद होने से बचें । अभी रिचार्ज करें ।",
            ),
        )
        assertTrue(
            SmsTriage.isNonTransaction(
                "JD-JIOINF-S",
                "Jio plan Expiring on 19-Dec-26 23:59 Hrs ! Jio : Rs299_28D_2GB/D_56GB Jio : 9000000016 Recharge using MyJio and enjoy zero convenience charges.",
            ),
        )
        assertTrue(
            SmsTriage.isNonTransaction(
                "AD-VICARE-S",
                "Pack Valid till 31 Jul 2026. CallCost:Rs1.50 Duration:00:00:00 Bal:Rs10.25.",
            ),
        )
        assertTrue(
            SmsTriage.isNonTransaction(
                "AD-Airtel-S",
                "BEST value offers specially for you! You will miss out on these if you port now. 1. Unlimited 5G on all handsets + JioFi @ Rs.199 for 28 days with free voice benefits. Recharge now on MyJio.",
            ),
        )
    }

    @Test
    fun keepsRechargeConfirmationsThatMentionActivation() {
        assertFalse(
            SmsTriage.isNonTransaction(
                "AD-Airtel-S",
                "Recharge of Rs. 299 is successful for your Airtel Mobile 9000000017. Activation completed. Enjoy unlimited calls.",
            ),
        )
        assertFalse(SmsTriage.isNonTransaction("AD-Airtel-S", "Your recharge of Rs. 199 is successful."))
    }

    @Test
    fun keepsMarathiRechargeSuccessActionable() {
        assertFalse(
            SmsTriage.isNonTransaction(
                "AD-Airtel-S",
                "आपल्या एयरटेल नंबर 9000000017 वर रु 399 चे रिचार्ज यशस्वीरित्या झाले आहे, सोबतच वैधता पण 14-08-2027 पर्यंत वाढवली आहे.",
            ),
        )
    }

    @Test
    fun dismissesPromotionalMarketingEvenWithAmounts() {
        val promos = listOf(
            "AD-650025" to "Shop your heart out, get up to Rs. 1,234 cashback on your favourite shopping apps with Airtel Payments Bank https://shop.example/help",
            "VM-197007" to "Holi hai! Spin the wheel & get a chance to win Rs. 1,234 Cashback! You can also win brand vouchers & more with every spin. Play Now: https://pay.example/help",
            "AM-AIRTEL" to "Upto Rs. 1,234 cashback for you!",
            "AX-ARTLAD" to "Congratulations! You're pre-qualified for a Sample Bank Credit Card. Now enjoy 1. Credit limit - up to Rs. 1,234 2. Annual cashback up to Rs. 1,234. Apply today https://bank.example/help",
            "AD-650025" to "REMINDER: Sample Bank Credit Card with a credit limit up to Rs. 1,234 is waiting for you!",
            "AD-650025" to "Hi Valued Customer, open a bank account today and unlock Rs. 1,234 cashback every month. Limited time!",
        )
        for ((sender, body) in promos) {
            assertTrue(SmsTriage.isNonTransaction(sender, body), body)
        }
    }

    @Test
    fun keepsAmountBearingTransactionsActionableOnNumericSenders() {
        assertFalse(
            SmsTriage.isNonTransaction(
                "56321",
                "Rs 500 debited from A/c XX123 on 05-Jan-27. Avl Bal Rs 1,500.00.",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "VM-197007",
                "Rs 500 debited from A/c XX123 on 05-Jan-27. Avl Bal Rs 1,500.00.",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "XX-ABC123-S",
                "Rs 250 paid to Sample Store from your A/c XX123 on 05-Jan-27.",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "AD-650025",
                "Rs 50 cashback credited to your A/c XX123 on 05-Jan-27.",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "AX-ARTLAD",
                "Your Sample Card bill of Rs 1,234 is due on 05-Jan-27. Apply now to pay and avoid charges.",
            ),
        )
    }

    @Test
    fun flagsDltPromotionalSendersOnly() {
        assertTrue(SmsTriage.isPromotionalSender("AD-AIRFSC-P"))
        assertTrue(SmsTriage.isPromotionalSender("AIRFSC-P"))
        assertTrue(SmsTriage.isPromotionalSender("AM-AIRTEL-P"))
        assertTrue(SmsTriage.isPromotionalSender(" ad-airfsc-p "))
        assertFalse(SmsTriage.isPromotionalSender("AD-SLCBNK-S"))
        assertFalse(SmsTriage.isPromotionalSender("JD-KOTAKB-S"))
        assertFalse(SmsTriage.isPromotionalSender("AX-KOTAKB"))
        assertFalse(SmsTriage.isPromotionalSender("JM-KOTAKD-S"))
        assertFalse(SmsTriage.isPromotionalSender("AD-650025"))
        assertFalse(SmsTriage.isPromotionalSender("56321"))
    }

    @Test
    fun flagsIrctcAndInsuranceServiceNotices() {
        val notices = listOf(
            "VM-IRSMSa-G" to "Dear Passenger, You can check on-board food menu options at: https://rail.example/menu IR-CRIS",
            "VM-IRSMSa-G" to "PNR:0000000001,Trn: 00000 is running late by 00:39 hrs at present.Pl.check exact status at https://rail.example/help or Dial 139.IR-CRIS",
            "VM-IRSMSA-G" to "PLEASE NOTE:Misuse of Alarm Chain Pulling is a criminal offense.Offender may face jail term upto 1 Year .IR.",
            "VM-IRSMSa-G" to "PLEASE NOTE: NON-MONSOON TIMETABLE WILL COME INTO EFFECT FROM 21-OCT-2027. .IR.",
            "VM-IRSMSa-G" to "Unreserved Ticket with Reference ID 0000000000000001 is booked.",
            "AD-IRCTCi-S" to "A request has been received to recover your account registered with IRCTC.",
            "JD-RSHCLR-S" to "DEAR CUSTOMER, PNR 0000000000; PA INSURANCE CERTIFICATE/S MAILED; PREMIUM RS. 0.45.",
            "AX-ICICIT-S" to "From 07-Jan-27, SMS alerts for Electronic Banking transactions of Rs 500 and below will be discontinued.",
            "JM-TJSBPM-S" to "Dear Customer, w.e.f. 00.00.0000, SMS alerts for Merchant A Rs.1234 & below will be discontinued. Email alerts will be sent for all Digital Banking transactions. If your email ID is not registered, visit nearest branch to register/update your email ID. TJSB bank",
            "BG-GOIBIB-S" to "Dear Person A, Thank you for your booking with us. Goibibo M-Ticket Route: Sample to Sample Booking ID: GOB000000000000",
        )
        for ((sender, body) in notices) {
            assertTrue(SmsTriage.isNonTransaction(sender, body), body)
        }
    }

    @Test
    fun flagsRegionalJioExpiryAndOnboardingNoise() {
        val notices = listOf(
            "JX-JIOPAY-S" to "रिचार्ज प्लान 09-Dec-26 08:46 Hrs रोजी समाप्त झाला आहे! Jio नंबर: 9000000019",
            "JX-JIOPAY-S" to "वर्तमान रिचार्ज प्लान 09-Dec-26 08:46 Hrs को समाप्त हो रहा है! Jio नंबर: 9000000019",
            "JX-JIOPAY-S" to "Recharge plan Expired on 09-Dec-26 08:46 Hrs ! Plan Name : Rs899_90D_2GB/D_20GB Jio Number : 9000000019",
            "JX-JIOPAY-S" to "Current Recharge plan Expiring on 09-Dec-26 08:46 Hrs ! Plan Name : Rs899_90D_2GB/D_20GB Jio Number : 9000000019",
            "JM-JIOINF-S" to "Your plan for Jio number 9000000019 is expiring today. Recharge IMMEDIATELY to enjoy continued services.",
            "JG-JIOSVC-S" to "Congratulations! You are now getting a FREE 12-month Canva Pro Lite subscription with your Jio recharge. Create images, videos with AI-powered features.",
            "JX-JIONET-S" to "आपका नंबर 9000000019 लोकल रेफरेन्स के रूप में Person A द्वारा दिया गया है। आपकी सहमति देने के लिए आपका एक बार का पासवर्ड (ओटीपी) 000000 है।",
        )
        for ((sender, body) in notices) {
            assertTrue(SmsTriage.isNonTransaction(sender, body), body)
        }
    }

    @Test
    fun keepsKotakMoneyEventsAndDismissesKotakNoise() {
        assertFalse(
            SmsTriage.isNonTransaction(
                "JD-KOTAKB-S",
                "Sent Rs. 1,234 from Kotak Bank A/c xx0000 to Person A on 05/01/27. UPI Ref: 000000000101. Not done by you? Tap https://bank.example/help",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "VK-KOTAKB-S",
                "Rs. 349 spent on Kotak Bank Debit Card xx0002 at Sample Mart on 07/01/27. Avl Bal Rs. 8,000.00.",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "JK-ICICIT-S",
                "ICICI Bank Credit Card xx0004 Statement is sent to ya*****email@example.com. Total of Rs. 12,345 or minimum of Rs. 1,234 is due by 05-Jan-27.",
            ),
        )
        assertTrue(
            SmsTriage.isNonTransaction(
                "AD-KOTAKB-S",
                "Kotak Bank: Shop on Sample Store with your Kotak Bank Debit Card and get 10% cashback up to Rs. 500. Offer valid till 31/01/27. To unsubscribe SMS STOP to 5676788.",
            ),
        )
    }

    @Test
    fun neverFlagsMoneyEvents() {
        assertFalse(SmsTriage.isNonTransaction("Dear Customer, We confirm receipt of Rs. 1,234.0 towards Insurance proposal no. 0000000001."))
        assertFalse(SmsTriage.isNonTransaction("Rs. 1,000 sent from a/c xx0123 on 10-Jan-24 to Merchant A"))
        assertFalse(SmsTriage.isNonTransaction("ICICI Bank Acct XX789 debited for Rs 500.00 on 18-Jan-24; Person A credited."))
        assertFalse(SmsTriage.isNonTransaction("Rs 949 is due on your slice credit card by 21st Jan 2024"))
        assertFalse(SmsTriage.isNonTransaction("Your payment of Rs 600.00 towards Torrent Power service number 000000000 was successful"))
        assertFalse(SmsTriage.isNonTransaction("Bill for Torrent Power Sr No.00000000000 for Jan 2024 of Rs.650 is due on 20/01"))
        assertFalse(SmsTriage.isNonTransaction("Successfully paid Rs.111.11 from slice a/c XX0123 to Service X via UPI AutoPay"))
        assertFalse(SmsTriage.isNonTransaction("Acct XX789 is credited with Rs 4,000 on 24-Jan-24 from Person B"))
    }

    @Test
    fun neverFlagsRealLoanAndEmiEvents() {
        assertFalse(
            SmsTriage.isNonTransaction(
                "ICICI Bank Acct XX789 debited for Rs 4,499.00 on 05-Dec-26 towards EMI for Loan A/C XX123. Bal Rs 21,000.00.",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "ICICI Bank SAVINGS Account XX111 will be debited for Rs 1,510.00 on 07-Dec-26 towards EMI for Loan A/C XX123.",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "ICICI Bank Acct XX789 credited with Rs 50,000.00 on 05-Dec-26 as disbursal of personal loan A/C XX123.",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "Your personal loan of Rs 2,00,000 has been disbursed to Acct XX789. EMI of Rs 4,499 starts 05-Jan-27.",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "Your credit card statement for A/C XX789 has a total due of Rs 12,499 by 20-Dec-26. Convert it into easy EMIs to save interest.",
            ),
        )
    }

    @Test
    fun flagsBalanceEnquiriesDeclinedTxnsAndCardPromosWithoutHidingRealEvents() {
        val noise = listOf(
            "AX-AXISBK-S" to "Hello! The balance in your Axis Bank a/c no 00000001 as on 01-01-2026 is Rs 9500.00",
            "AD-AXISBK-S" to "Balance in your Axis Bank A/c no. XX0001 as on 01-01-26 is Rs 11700.00.",
            "AD-KOTAKB-S" to "Avl Bal for A/c XXXX0002 as on 01-JAN-2026 06:05:10 is INR 13966.66. Combined Avl Bal is INR 13966.66.",
            "VM-SBICRD-S" to "Dear Credit Cardholder, Trxn. of Rs. 500 has been declined on 01-01-26 due to invalid PIN.",
            "AX-LICCRD-S" to "Transaction of Rs. 500 on LIC Credit Card XX0003 was declined due to invalid PIN.",
            "JM-UNIONB-S" to "Your transaction request to a/c no. XX0004 for amount Rs. 2000.00 has failed due to INCORRECT UPI PIN.",
            "AD-IPAYTM-S" to "Payment of Rs. 170.00 against 000000000000 has failed.",
            "JK-SBIUPI-S" to "Sample Merchant has requested Rs1524.57 frm u on Google Pay app. Once approved, money will be debited frm ur a/c",
            "BX-RBLCRD-S" to "Hi! Give a missed call on 0000000000 to avail Card Upgrade facility to Sample Credit Card on your RBL Bank Credit Card(xx0007).",
            "CP-RBLCRD-S" to "Enjoy the convenience of instant Cash up to Rs. 200000 on your RBL Bank Credit Card ending with xx0007.",
            "AD-RBLCRD-S" to "Convert balance of Rs. 30000 to 12m EMI of Rs. 3000 @ 24.9% on RBL Bank Credit Card xx0007.",
            "AX-SBICRD-S" to "With Flexipay EMI feature, convert single or multiple trxns. worth Rs 2,500 or above to EMIs.",
            "QP-SBICRD-S" to "Dear Cardholder, Your SBI Card ending 0005 is eligible for a Sample Voucher of Rs. 500. Spend Rs. 10000 or more.",
            "TM-KOTAKB-S" to "Attention! Excess balance of INR 10 available on your discontinued Kotak Credit Card xx0006.",
            "VM-MARAJA-S" to "Sample DIV-II Despatch Goods Bill C/100001 DT 01/01/2026 Rs 2100.00",
        )
        for ((sender, body) in noise) {
            assertTrue(SmsTriage.isNonTransaction(sender, body), body)
        }

        // Genuine money events mentioning balance or card must stay actionable.
        assertFalse(
            SmsTriage.isNonTransaction(
                "AX-AXISBK-S",
                "INR 1100.00 credited to A/c no. XX0001 on 01-01-26 at 07:00:00 IST. Info: UPI/P2A/000000000001/Sample. Avl Bal- INR 5000.00",
            ),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "AX-RBLCRD-S",
                "You have spent INR 1700.00 at Sample Store using your RBL Bank Credit Card (xx0007) on 01-01-2026. Your available limit is INR 10000.00",
            ),
        )
        assertTrue(
            SmsTriage.isNonTransaction(
                "AX-SAMPLE-S",
                "Aadhaar face authentication for your onboarding and KYC as a Merchant using Aadhaar number ending 0001 was successful.",
            ),
        )
        assertTrue(
            SmsTriage.isNonTransaction(
                "CP-SAMPLE-S",
                "Alert! Bank App for CRN xxxx0002 is locked for 12 hours due to multiple wrong attempts.",
            ),
        )
    }

    @Test
    fun newBucketsDismissNoiseWithReasons() {
        data class Case(val sender: String, val body: String, val reason: TriageReason)

        val cases = listOf(
            Case(
                "AD-SAMPLE-S",
                "Service Alert: INR 43,000.15 outstanding on your Sample Bank Credit Card can be split into EMIs. Convert now: https://bank.example/emi - Sample Bank",
                TriageReason.PROMO,
            ),
            Case(
                "AD-SAMPLE-S",
                "Personal Loan offer: get a Sample Bank personal loan of Rs. 50,000 disbursed instantly. Avail this loan at https://bank.example/loan. T&C apply.",
                TriageReason.PROMO,
            ),
            Case(
                "JD-SHOPXX-S",
                "Dear Customer, your Sample Store order SYNTH-0001 has been dispatched and will be delivered by Sample Courier. Track your order at https://shop.example/track",
                TriageReason.ORDER,
            ),
            Case(
                "AD-SAMPLE-S",
                "Your attempt to log into Sample Bank Mobile has failed. You have 4 attempts left.",
                TriageReason.SERVICE,
            ),
            Case(
                "AD-SAMPLE-S",
                "Cheque Book for Sample Bank A/c no. XX0000 has been dispatched via Sample Courier.",
                TriageReason.SERVICE,
            ),
            Case(
                "AD-SAMPLE-S",
                "Dear Person A, your CKYC record bearing reference 00000000000000 was fetched by Sample Bank on 01/01/2026.",
                TriageReason.SERVICE,
            ),
            Case(
                "VA-GSTIND-G",
                "Dear Taxpayer, your GSTR3B for tax period 062026 is filed successfully and ARN is AA000000000000. Please use this ARN to track your return. GSTN",
                TriageReason.STATS,
            ),
            Case(
                "BZ-SAMPLE-S",
                "P7 Program: [PS FS] UID: 0000000 Target: 28000.00 Achievement: 37715.49 as on 01-01-2026 From Sample Foods",
                TriageReason.STATS,
            ),
            Case(
                "TX-SAMPLE-S",
                "Hi, an amount of INR 1,234.00 would be pulled from your account today by SamplePay, kindly keep funds in the account to avoid any penal charges.",
                TriageReason.REMINDER,
            ),
            Case(
                "AD-SAMPLE-S",
                "Hi, an amount of INR 2,000.00 would be pulled from your bank account today by SamplePay, kindly keep funds ready.",
                TriageReason.REMINDER,
            ),
        )
        for (case in cases) {
            assertEquals(case.reason, SmsTriage.classify(case.sender, case.body), case.body)
            assertTrue(SmsTriage.isNonTransaction(case.sender, case.body), case.body)
        }
    }

    @Test
    fun newBucketsNeverDismissMoneyEventsOrRealDueReminders() {
        val keep = listOf(
            // Real money movement with amount + account/UPI/ref context.
            "AD-PHONPE-S" to "You've received Rs.30 from Sample Person via PhonePe for txn T0000000000000000000001. Download PhonePe Business App: https://phone.pe/PHONEPE/ppb",
            "AD-SAMPLE-S" to "Rs. 1,500.00 debited from A/c XX1234 on 05-Jan-27 for credit card EMI conversion. Avl Bal Rs. 5,000.00.",
            "AD-SAMPLE-S" to "Your Order No.0001 with Advance Payment of Rs. 1,200.00 Received. Booking had been cleared.",
            "AD-SAMPLE-S" to "Rs. 500 cashback credited to your A/c XX123 on 05-Jan-27.",
            "AD-SAMPLE-S" to "Converted purchase of Rs 10,000 at Sample Store to EMI; Rs 10,000 debited from A/c XX1234 on 05-Jan-27.",
            "AD-SAMPLE-S" to "Your recharge of Rs. 199 for Sample Mobile no. 9000000001 is successful. Enjoy unlimited calls.",
            // Real due/upcoming reminders that Home Bills & alerts consumes from review rows.
            "AD-SAMPLE-S" to "Payment of INR 1,234 for Sample Bank Credit Card no. XX0000 is due on 05-Jan-27 with minimum amount due of INR 100. Ignore if paid.",
            "AD-SAMPLE-S" to "Dear Customer, Gentle Reminder for EMI of Rs. 1,234 will be debited on 15-Dec-26 for your housing loan account No. 0000000000000000.",
            "AD-SAMPLE-S" to "You've received Rs.30 from Sample Person via PhonePe for txn T0000000000000000000001.",
            // Token-less equal-event copy must not be dismissed by triage.
            "AD-SAMPLE-S" to "Rs. 500.00 paid to Sample Store by UPI",
        )
        for ((sender, body) in keep) {
            assertEquals(null, SmsTriage.classify(sender, body), body)
        }
    }

    @Test
    fun dueReminderProtectionMatchesReviewSuggester() {
        assertTrue(
            ReviewSuggester.isProtectedDueReminder(
                "Payment of INR 1,234 for Sample Bank Credit Card no. XX0000 is due on 05-Jan-27 with minimum amount due of INR 100. Ignore if paid.",
            ),
        )
        assertTrue(
            ReviewSuggester.isProtectedDueReminder(
                "Dear Customer, Gentle Reminder for EMI of Rs. 1,234 will be debited on 15-Dec-26 for your housing loan account No. 0000",
            ),
        )
        // An EMI conversion offer that only sounds like a bill cue is not a protected due reminder.
        assertFalse(
            ReviewSuggester.isProtectedDueReminder(
                "Convert INR 12,345 Credit Card outstanding into easy EMIs at https://bank.example/emi",
            ),
        )
    }

    @Test
    fun rulesV10TriageBucketsAndMoneyGuards() {
        data class TCase(val sender: String, val body: String, val reason: TriageReason)

        val cases = listOf(
            TCase(
                "AD-AIRTEL-S",
                "Rs. 500 Welcome Bonus CREDITED! Sign up for Airtel wallet now and enjoy easy, secure payments. Join today https://pay.example",
                TriageReason.PROMO,
            ),
            TCase(
                "AD-ZEPTON-S",
                "Rs. 200 free cash is credited to your Zepto wallet - Use it for extra savings on groceries & more: https://shop.example",
                TriageReason.PROMO,
            ),
            TCase(
                "AD-KOTAKB-S",
                "Dear Customer, shop easily this festive season with Kotak Personal Loans! Get Rs. 100000 disbursed instantly. Get it now! https://bank.example T&C apply",
                TriageReason.PROMO,
            ),
            TCase(
                "AD-INDUSB-S",
                "Tick Tock, Your payment due date is near! Convert your Credit Card bill of Rs. 43,000.15 into easy EMIs NOW. Apply here https://bank.example",
                TriageReason.PROMO,
            ),
            TCase(
                "AD-MONYTP-S",
                "Person A, open a MoneyTap credit line & get up to Rs. 50,000 credit ready at your fingertips. Click: https://loan.example",
                TriageReason.PROMO,
            ),
            TCase(
                "AD-JERUMY-S",
                "Dear Person A, Free Rs. 500 welcome bonus can be credited to your Junglee Rummy account. Download Now & Claim: https://game.example",
                TriageReason.PROMO,
            ),
            TCase(
                "AD-METROW-S",
                "Dear Member,Congratulations! Rs. 500 has been credited to your METRO Wallet,please use the same in your next purchase on METRO App.Amount valid till 30 Sept.T&C",
                TriageReason.PROMO,
            ),
            TCase(
                "AD-RBLCRD-S",
                "Your journey to the 2nd milestone begins! As on 01-Jan-2027 you have spent Rs. 1,000 using your RBL Bank Icon Credit Card. Spend Rs. 2,000 or more till 31-Jan-2027 and earn additional 500 Bonus Reward Points. T&Cs apply.",
                TriageReason.PROMO,
            ),
            TCase(
                "AD-HDFCBK-S",
                "UPDATE : You can convert your HDFC Bank Credit Card 1234 outstanding bill of Rs. 1,000 into SmartEMI of Rs. 100 + GST for 6 months. To use this service SMS \"SMARTEMI YES\" to 000000 from REGISTERED MOBILE NUMBER",
                TriageReason.PROMO,
            ),
            TCase(
                "AD-KOTAKB-S",
                "We wish to inform you that cheque no 000123 for Rs. 1000 deposited in your A/c XXXX1234 has been returned due to FUNDS INSUFFICIENT Kotak Bank",
                TriageReason.SERVICE,
            ),
            TCase(
                "AD-SBICRD-S",
                "Dear SBI Credit Cardholder, your new SBI Card ending 1234 requires a 4 digit PIN during trxns (except online trxn).",
                TriageReason.SERVICE,
            ),
            TCase(
                "AD-TATACC-S",
                "Dear Cardholder, your A/c for credit card ending 31 reflects a credit balance of Rs. 100.00 as on 01-Jan-2027. To initiate Credit Balance Refund, click https://bank.example",
                TriageReason.SERVICE,
            ),
            TCase("AD-MSEDCL-S", "Dear Consumer, Meter Reading of Consumer 000123 is scheduled on 05-01-2027 .MSEDCL", TriageReason.SERVICE),
            TCase("AD-VICARE-S", "Last-Call: 10:00, Charge: Rs. 1.00, Main-Bal: Rs. 50.00, ULPack-Exp: 30-Jan-2027", TriageReason.SERVICE),
            TCase(
                "AD-AXISBK-S",
                "Due to scheduled maintenance, txns. with Axis Bank Credit Card on 05-01-2027, 00:00 AM - 03:00 AM IST will be paused. Inconvenience caused is regretted.",
                TriageReason.SERVICE,
            ),
            TCase("AD-AXISBK-S", "We have observed that there has been no credit in your Axis Bank Loan A/c no. XX1234 in the last 15 days.", TriageReason.SERVICE),
            TCase("AD-HDFCBK-S", "Important! HDFC Bank Merchant Helpdesk number for MUMBAI has changed to 022-60000000 Update it in your contact list", TriageReason.SERVICE),
            TCase("AD-HDFCBK-S", "Statement Generated:\nFor HDFC Bank Credit Card XX1234.\nView: https://bank.example/view", TriageReason.SERVICE),
            TCase("AD-UCOBNK-S", "Dear Customer,UCO UPI PIN is always be used only on the apps UPI PIN Page", TriageReason.SERVICE),
            TCase("AD-GSTIND-G", "Your GSTR3B for 062026 is filed successfully and acknowledged vide ARN is AA000000000000. GSTN", TriageReason.STATS),
            TCase("AD-RCMBUS-S", "Dear AB, you purchased Rs. 100 (Inv 1, 01-Jan-2026) for PV 10. Total PV for Jan: 10. Nutri. purchase is Rs. 100. Team RCM Business", TriageReason.STATS),
            TCase(
                "AD-MTRPTR-S",
                "Hi Sample Store, your order Order ID 00000 worth Rs. 1,234.50 has been dispatched. Track progress on your Metro Wholesale app.",
                TriageReason.ORDER,
            ),
            TCase(
                "AD-SMGRNS-S",
                "Sample Store Ji, your order id 00000 of value Rs. 1,234.50 has been successfully delivered by our Saathi.- SmartGreens",
                TriageReason.ORDER,
            ),
            TCase(
                "AD-NJCART-S",
                "Dear Customer, due to item shortage the new quantity of your edited items are: Tomato - Standard - 1.5 Kg For any queries please contact 00000.",
                TriageReason.AUTO,
            ),
            TCase(
                "AD-LOVLCL-S",
                "Order delivered! Order from Person A for 8 item(s) of value Rs. 365.00, was delivered at 05/01/2027, 10:33:50 AM.",
                TriageReason.ORDER,
            ),
            TCase(
                "AD-PHONPE-S",
                "Payment of Rs. 100.00 for SAMPLE Electricity bill (000123) via PhonePe (Txn Id: T000000001) has failed. If deducted, it will be refunded within 5 - 7 working days.",
                TriageReason.AUTO,
            ),
            TCase(
                "AD-KOTAKB-S",
                "Avl bal in your Kotak A/c XXXX000022 as on 05-JAN-2027 07:06:01 AM is Rs. 9000.55.Comb bal is Rs. 9000.55.Tap https://bank.example/stop to stop alerts",
                TriageReason.AUTO,
            ),
            TCase(
                "AD-JIOMRT-S",
                "Dear JioMart Partner, You are 10% away from getting qualified for Rishta payout. Order before 05-Jan: https://shop.example *T&CA.",
                TriageReason.PROMO,
            ),
            TCase(
                "AD-650025-S",
                "Planning your next trip abroad? Don't miss Airtel's new International Plans which are more affordable than most Local SIMs!",
                TriageReason.AUTO,
            ),
            TCase("AD-CHINGS-S", "Dear Partner, Ching's Secret products are available at a special margin. Order Now https://shop.example", TriageReason.AUTO),
        )
        for (case in cases) {
            assertEquals(case.reason, SmsTriage.classify(case.sender, case.body), case.body)
        }

        val keep = listOf(
            "AD-RBLCRD-S" to "INR 1,234.50 spent at SAMPLE STORE on RBL Bank credit card (0006) on 17-11-2024.AVL limit- INR9,000.00.",
            "AD-KOTAKB-S" to "INR 1,234.50 spent on Kotak Credit Card x0008 on 05-Jan-2025 at SAMPLE MERCHANT. Avl limit INR 9,000.00 Fraud? https://bank.example",
            "AD-AXISBK-S" to "Your NEFT txn with ref. no. AXOMB00000000001 for INR 1,234.50 is credited to beneficiary Sample Agency Ltd on 05-01-25 at 02:06:30 IST - Axis Bank",
            "AD-UNIONB-S" to "Your CD A/c **00001 is Debited for Rs.1234.50 on 05-01-2025 11:12:51 by Mobile Banking Avl Bal Rs:9000.00 -Union Bank of India",
            "AD-UCOBNK-S" to "A/c XX000030 Credited with Rs. 1234.50 on 05-01-2025 by UCO-UPI.Avl Bal Rs.9,000.00. Report Dispute https://bank.example",
            "AD-IDFCFB-S" to "Your A/C XX000026 has been debited by INR 1234.50 towards the repayment of IDFC FIRST Bank Credit Card ending XX0008 on 05/01/26. Your updated account balance is INR 9000.00.",
            "AD-MSEDCL-S" to "Thanks for Online payment of Rs 1234.50 towards MSEDCL Energy Bill For Cons No 000000000001.Pl visit www.mahadiscom.in for details.",
            "AD-JIOMRT-S" to "Refund of Rs. 500 for JioMart shipment 00000 will be credited to in 5 to 7 working days. Track it: https://shop.example",
            "AD-UDNDEL-S" to "udaan delivery completed on 05-01-2027 . - Rs. 100 Paid via CASH - Rs. 200 Paid via UPI For any issues, call 00000 for support.",
            "AD-LOVLCL-S" to "Order delivered! Order from Person A for 8 item(s) of value Rs. 365.00, was delivered at 05/01/2027, 10:33:50 AM. Payment Mode - CASH. Payment Status - PAID.",
            "AD-AXISBK-S" to "Statement for your Axis Bank Credit Card XX0011 of INR 1,234.50 has been generated with due date 05-02-25.",
            "AD-RHFLCO-S" to "Dear Customer, Gentle Remainder for EMI of Rs. 1,234.50 will be debited on 15-01-2026 for your housing loan account No.0000000000001.",
            "AD-PAYLTR-S" to "Rs. 1,234.50 is outstanding on your ePayLater account. Amount will be deducted from bank a/c on 05-Jan-2026, please keep sufficient funds.",
        )
        for ((sender, body) in keep) {
            assertFalse(SmsTriage.isNonTransaction(sender, body), body)
        }
    }

    @Test
    fun `bank alerts with an offer attached and card dues with an emi line stay in review`() {
        val keep = listOf(
            "AD-SAMPLE-S" to "Rs 1,250.00 debited from A/c XX1234 on 10-12-26 to VPA shop@upi. Get a pre-approved personal loan of Rs 2 lakh, apply now https://bank.example",
            "AD-SAMPLE-S" to "INR 4,000.00 credited to your A/c XX5678 on 10-12-26. Personal loans disbursed instantly, apply now https://bank.example",
            "AD-SAMPLE-S" to "Sample Bank Credit Card XX4321 statement: Total amount due Rs 12,345.00, minimum due Rs 620.00, payment due by 05-Jan-27. Convert your bill into easy EMIs, apply here https://bank.example",
        )
        for ((sender, body) in keep) {
            assertFalse(SmsTriage.isNonTransaction(sender, body), body)
        }
    }

    @Test
    fun `card payment success is not dismissed as an order update`() {
        assertEquals(
            TriageReason.ORDER,
            SmsTriage.classify("AD-SAMPLE-S", "Your payment of Rs. 111.11 for order #0001 is successful."),
        )
        assertFalse(
            SmsTriage.isNonTransaction(
                "BT-SLCBNK-S",
                "Your payment of Rs. 111.11 to Person A via slice UPI credit card is successful. - slice",
            ),
        )
    }

    @Test
    fun `cod order confirmations and feedback surveys stay ignored`() {
        assertEquals(
            TriageReason.ORDER,
            SmsTriage.classify(
                "AD-SAMPLE-S",
                "Sample Order ORDER0001 of Rs. 123.00 is confirmed as COD. Any money deducted due to payment failure will be refunded in 7 days.",
            ),
        )
        assertEquals(
            TriageReason.SERVICE,
            SmsTriage.classify(
                "AD-SAMPLE-S",
                "आपकी प्रतिक्रिया हमारे लिए महत्वपूर्ण है। कृपया Sample सेवा अनुभव पर अपनी बहुमूल्य प्रतिक्रिया साझा करने के लिए 30 सेकंड का समय दें। www.example/r/0000",
            ),
        )
        assertFalse(SmsTriage.isNonTransaction("AD-SAMPLE-S", "Payment of Rs. 123.00 for your COD order was successful."))
    }

    @Test
    fun `zepto order notice is dismissed but zepto wallet money wording stays reviewable`() {
        assertEquals(
            TriageReason.ORDER,
            SmsTriage.classify(
                "VM-ZEPTON-S",
                "Zepto Order ORDER0001 of Rs. 123.00 is confirmed as COD. Any money deducted due to payment failure will be refunded in 7 days. Help support@example.com",
            ),
        )
        val keep = listOf(
            "Zepto: Rs. 123.00 debited from your Zepto Cash wallet for order ORDER0002.",
            "Zepto Cash: Rs. 123.00 credited to your wallet as refund for order ORDER0003.",
        )
        for (body in keep) {
            assertFalse(SmsTriage.isNonTransaction("VM-ZEPTON-S", body), body)
        }
    }
}
