package app.track.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Mask055LeakTest {

    private val fakeNames = listOf(
        // Own-name variants from the request.
        "Testa Kumar Demolal",
        "TESTA KUMAR DEMOLAL",
        "testa kumar demolal",
        "Testa D",
        "Testa",
        // Hindu names.
        "Aarav Kapoor",
        "Vivaan Mehta",
        "Ananya Rao",
        "Rohan Iyer",
        "Sneha Patil",
        // Muslim names.
        "Imran Khan",
        "Ayesha Sheikh",
        "Zoya Ahmed",
        "Faizan Qureshi",
        // Christian names.
        "Thomas Fernandes",
        "Maria Dsouza",
        "John Mathew",
        "Grace Pinto",
        // Sikh names.
        "Harpreet Singh",
        "Gurpreet Kaur",
        "Manpreet Sethi",
        // South Indian initials.
        "R. S. Venkatesh",
        "K.P. Nair",
        "S. Lakshmi",
        "V. Ramanathan",
        // Single names.
        "Chandni",
        "Kiran",
        "Ravi",
        "Meera",
        // Devanagari names.
        "टेस्टा कुमार",
        "अमित शर्मा",
        "प्रिया देवी",
        "राहुल वर्मा",
        "सुनीता पाटिल",
        // Relation name.
        "Testa Kumar S/O Demolal",
    )

    private val templates = listOf(
        "Hey {N}, your a/c XX1234 was debited with Rs 499.00 on 12-Dec-26.",
        "Hello {N}, welcome to Sample Bank. Rs 499.00 credited on 12-Dec-26.",
        "Dear Mr. {N}, your payment of Rs 499.00 was successful on 12-Dec-26.",
        "Hi {N}! Your a/c was debited with Rs 499.00 on 12-Dec-26.",
        "Dear {N} your a/c was debited with Rs 499.00 on 12-Dec-26.",
        "Namaste {N} ji, your account was credited with Rs 499.00 on 12-Dec-26.",
        "प्रिय {N}, आपके खाते में Rs 499.00 on 12-Dec-26 जमा हुए।",
        "ICICI Bank Acct XX123 debited for Rs 499.00 on 12-Dec-26; {N} credited. UPI:123456789012.",
        "ICICI Bank Acc XX123 debited from ICICI Bank Acc XX123 on 12-Dec-26 {N}. Bal Rs. 499.00.",
        "Rs. 499.00 sent from a/c xx1234 on 12-Dec-26 to {N} (UPI Ref: 123456789012).",
        "received in slice A/c xx1234 on 12-Dec-26 from {N} via UPI",
        "Refund of Rs. 499.00 from {N} has been successfully processed",
        "IMPS payment of Rs. 499.00 from A/c xx1234 done on 12-Dec-26 to {N} is successful",
        "credited with Rs 499 on 12-Dec-26 by Account {N} to Sample Other number XXXXX1234",
        "Hey {N}, your account XX1234 was credited with Rs 499.00 on 12-Dec-26. {WORDS} and {N} were mentioned.",
        "Dear Customer, Rs 499.00 debited from A/c XX1234 on 12-Dec-26; transfer from {N}",
        "आपका भुगतान रु499 on 12-Dec-26 पूर्ण हुआ। Testa Kumar Demolal",
        "प्रिय Testa Kumar Demolal, आपके खाते में Rs 499.00 on 12-Dec-26 जमा हुए।",
        "Your order has been delivered to {N}, 12 MG Road, Sample Nagar 400001 on 12-Dec-26.",
        "Dear {N}, PAN ABCDE1234F and vehicle MH 12 AB 1234 were verified on 12-Dec-26.",
    )

    private fun nameWords(name: String): List<String> = name
        .split(Regex("[\\s,/]+"))
        .map { it.trim('.', ',', ';', ':', '!', '?') }
        .filter { word -> word.count { it.isLetter() } >= 3 }

    private fun wordAbsent(masked: String, word: String): Boolean {
        val pattern = Regex("""(?i)(?<![\p{L}\p{M}])${Regex.escape(word)}(?![\p{L}\p{M}])""")
        return !pattern.containsMatchIn(masked)
    }

    @Test
    fun `at least 300 generated messages never leak any name word and stay idempotent`() {
        var generated = 0
        val failures = ArrayList<String>()
        for (name in fakeNames) {
            for (template in templates) {
                val words = nameWords(name)
                val body = template
                    .replace("{WORDS}", words.joinToString(" "))
                    .replace("{N}", name)
                generated++
                val masked = SmsMasker.mask("AX-SAMPLE-S", body).maskedBody
                val again = SmsMasker.mask("AX-SAMPLE-S", masked).maskedBody
                if (masked != again) failures += "NOT IDEMPOTENT: $body\n-> $masked\n-> $again"
                for (word in words) {
                    if (!wordAbsent(masked, word)) {
                        failures += "LEAK '$word' in: $body\n-> $masked"
                    }
                }
                if (template.contains("Testa Kumar Demolal")) {
                    for (word in listOf("Testa", "Kumar", "Demolal")) {
                        if (!wordAbsent(masked, word)) failures += "LEAK OWN '$word': $body\n-> $masked"
                    }
                }
                if (masked.any { it in '\uE000'..'\uF8FF' }) failures += "UNRESOLVED SENTINEL: $body\n-> $masked"
                if (body.contains("12-Dec-26") && !masked.contains("00-XXX-00")) {
                    failures += "DATE FORMAT LOST: $body\n-> $masked"
                }
                if (body.contains("Rs 499.00") && !masked.contains("Rs 1234.00")) {
                    failures += "AMOUNT FORMAT LOST: $body\n-> $masked"
                }
                if (body.contains("Rs. 499.00") && !masked.contains("Rs. 1234.00")) {
                    failures += "AMOUNT FORMAT LOST: $body\n-> $masked"
                }
                if (body.contains("रु499") && !masked.contains("रु1234")) {
                    failures += "AMOUNT FORMAT LOST: $body\n-> $masked"
                }
                if (template.contains("ABCDE1234F") && !masked.contains("XXXXX0000X")) {
                    failures += "PAN FORMAT LOST: $body\n-> $masked"
                }
                if (template.contains("MH 12 AB 1234") && !masked.contains("XX 00 XX 0000")) {
                    failures += "VEHICLE FORMAT LOST: $body\n-> $masked"
                }
                if (template.startsWith("Your order has been delivered to") &&
                    !masked.startsWith("Your order has been delivered to ")
                ) {
                    failures += "ADDRESS PREFIX LOST: $body\n-> $masked"
                }
            }
        }
        assertTrue("generated=$generated", generated >= 300)
        assertTrue("generated=$generated failures=${failures.size}\n" + failures.take(30).joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `payee positions with titles and name styles never leak a name word`() {
        val titles = listOf(
            "", "Mr ", "Mr. ", "MR. ", "Mrs ", "Mrs. ", "mrs ", "Ms. ", "MS ", "Miss. ",
            "Dr. ", "Shri ", "Smt. ", "Sri ", "Kumari ", "M/s. ", "M/S ", "Prof.", "Adv. ",
        )
        val names = listOf(
            "Testa Kumar Demolal",
            "testa kumar demolal",
            "Testa D",
            "Testa D Demokar",
            "Testa K",
            "TESTA AHMAD A",
            "R. S. Venkatesh",
            "Imran Khan",
            "Harpreet Singh",
            "Thomas Fernandes",
            "Chandni",
            "टेस्टा कुमार",
            "Testa Desk top Testword",
            "Testa & Co",
        )
        val positions = listOf(
            "ICICI Bank Acct XX123 debited for Rs 1234.00 on 12-Dec-26; {T}{N} credited. UPI:123456789012.",
            "Rs 1234.00 sent from a/c xx1234 on 12-Dec-26 to {T}{N} (UPI Ref: 123456789012).",
            "transaction of Rs. 1234 on {T}{N} is successful",
            "Rs 1234.00 spent on your credit card xx1234 at {T}{N} on 12-Dec-26.",
            "Successfully paid Rs.1234 from slice a/c XX1234 to {T}{N} on 12-Dec-26 via UPI AutoPay",
            "Your payment of Rs. 1234 for {T}{N} has been refunded",
            "Rs 1234 will be debited towards {T}{N} for Autopay on 12-Dec-26.",
            "Rs 1234 debited towards {T}{N} service number 123456 was successful",
            "received in slice A/c xx1234 on 12-Dec-26 from {T}{N} via UPI",
            "Refund of Rs. 1234 from {T}{N} has been successfully processed",
            "IMPS payment of Rs. 1234 from A/c xx1234 done on 12-Dec-26 to {T}{N} is successful",
            "Rs 1234 paid to {T}{N} via UPI on 12-Dec-26",
            "Rs 1234 transferred from {T}{N} on 12-Dec-26",
        )
        var combos = 0
        val failures = ArrayList<String>()
        for (position in positions) {
            for (title in titles) {
                for (name in names) {
                    val words = nameWords(name).filter { word ->
                        word.any { it.isLetter() || Character.getType(it) != Character.OTHER_SYMBOL.toInt() }
                    }
                    val body = position.replace("{T}", title).replace("{N}", name)
                    val masked = SmsMasker.mask("AX-SAMPLE-S", body).maskedBody
                    combos++
                    for (word in words) {
                        if (word.count { it.isLetter() } < 3) continue
                        if (!wordAbsent(masked, word)) {
                            failures += "LEAK '$word' in: $body\n-> $masked"
                        }
                    }
                    val titleWord = title.trim().trimEnd('.')
                    if (titleWord.isNotEmpty() && !wordAbsent(masked, titleWord)) {
                        failures += "TITLE LEAK '$titleWord' in: $body\n-> $masked"
                    }
                    if (masked != SmsMasker.mask("AX-SAMPLE-S", masked).maskedBody) {
                        failures += "NOT IDEMPOTENT: $body\n-> $masked"
                    }
                    if (masked.any { it in '\uE000'..'\uF8FF' }) failures += "UNRESOLVED SENTINEL: $body\n-> $masked"
                }
            }
        }
        assertTrue("combos=$combos", combos >= 1500)
        assertTrue("combos=$combos failures=${failures.size}\n" + failures.take(30).joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `forty ordinary bank and telecom sentences keep all ordinary words`() {
        val cases = listOf(
            "Your recharge of Rs 299 gives Unlimited 5G data for 28 Days with 100GB (2GB/Day 5G data) validity." to
                listOf("Unlimited 5G data", "28 Days", "100GB (2GB/Day 5G data)", "validity"),
            "Rs 349 plan activated: Unlimited 5G data, 100GB data, 28 Days validity." to
                listOf("Unlimited 5G data", "28 Days validity"),
            "Validity: 28 Days. Unlimited 5G data with 100GB (2GB/Day 5G data)." to
                listOf("Validity: 28 Days", "Unlimited 5G data", "100GB (2GB/Day 5G data)"),
            "Airtel recharge successful. Unlimited 5G data for 28 Days. 100GB (2GB/Day 5G data). Validity 28 Days." to
                listOf("Unlimited 5G data", "28 Days", "100GB (2GB/Day 5G data)", "Validity 28 Days"),
            "Jio plan benefits: Unlimited 5G data, 100GB (2GB/Day 5G data), 28 Days validity." to
                listOf("Unlimited 5G data", "100GB (2GB/Day 5G data)", "28 Days validity"),
            "Your plan pack includes Unlimited 5G data and 28 Days validity with 100GB total data." to
                listOf("Unlimited 5G data", "28 Days validity", "total data"),
            "Recharge of INR 239 is successful for your Airtel Mobile on 12-12-2026." to
                listOf("Recharge", "successful", "Airtel Mobile"),
            "Recharge of Rs 199 for Jio plan gives 2GB/Day data and 28 Days validity." to
                listOf("Jio plan", "2GB/Day data", "28 Days validity"),
            "Plan validity is 28 Days with Unlimited calls, 100 SMS/Day and 5G data." to
                listOf("Plan validity", "28 Days", "Unlimited calls", "SMS/Day", "5G data"),
            "Data pack: 100GB (2GB/Day 5G data) for 28 Days, validity 28 Days." to
                listOf("Data pack", "100GB (2GB/Day 5G data)", "28 Days", "validity 28 Days"),
            "Your monthly auto save of Rs. 1,000 for Emergency fund was successful." to
                listOf("monthly auto save", "Emergency fund", "successful"),
            "Your monthly auto save of Rs. 1,000 for Daily saver was successful." to
                listOf("monthly auto save", "Daily saver", "successful"),
            "Rs 500 transferred to savings account from A/c XX1234." to
                listOf("transferred to savings account"),
            "Rs 500 spent using RuPay credit card ending 1234." to listOf("spent using RuPay credit card"),
            "Rs 100 debited from your account XX1234 towards annual maintenance charges for your SBI Debit Card ending with 5678." to
                listOf("annual maintenance charges", "SBI Debit Card ending with"),
            "Rs 100 debited from your account XX1234 for Mobile on 12-12-26." to listOf("for Mobile"),
            "Interest of Rs. 1111 got credited to your UAN 123456789012." to
                listOf("Interest", "got credited to your UAN"),
            "PF interest of 1111 credited to your UAN 100000000001." to
                listOf("PF interest", "credited to your UAN"),
            "Amount of Rs. 1234 credited to your UAN." to listOf("Amount", "credited to your UAN"),
            "Rs 1234 debited by Account linked to mobile number 9876543210." to
                listOf("by Account linked to mobile number"),
            "Charges levied on 29-12-2026 for quarterly account maintenance charges." to
                listOf("Charges levied", "quarterly account maintenance charges"),
            "Rs 50 charged for delayed payment due to insufficient balance." to
                listOf("charged", "delayed payment", "insufficient balance"),
            "GST and penalty charges of Rs 100 are applicable on minimum due amount." to
                listOf("GST and penalty charges", "applicable", "minimum due amount"),
            "Your available balance is Rs 500 and available limit is Rs 10000." to
                listOf("available balance", "available limit"),
            "Statement summary: total due amount, minimum due and due date 05-01-2027." to
                listOf("Statement summary", "total due amount", "minimum due", "due date"),
            "EMI of Rs 1234 is due on 05-01-2027 for your loan account." to
                listOf("EMI", "due", "loan account"),
            "SIP investment of Rs 1234 in mutual fund was processed." to
                listOf("SIP investment", "mutual fund", "processed"),
            "Insurance premium of Rs 1234 for policy number 123456789 was debited." to
                listOf("Insurance premium", "policy number", "debited"),
            "Cheque of Rs 1234 has been cleared on 12-Dec-26." to listOf("Cheque", "has been cleared"),
            "NACH debit mandate of Rs 1234 has been successfully processed." to
                listOf("NACH debit mandate", "successfully processed"),
            "UPI AutoPay mandate executed for Rs 1234 subscription on 12-Dec-26." to
                listOf("UPI AutoPay mandate executed", "subscription"),
            "Your card ending 1234 has available limit INR 9000 and current outstanding Rs 0.00." to
                listOf("available limit", "current outstanding"),
            "Rewards points and cashback of Rs 50 credited to your card account." to
                listOf("Rewards points", "cashback", "credited to your card account"),
            "This is an alert regarding your account statement notification update." to
                listOf("alert regarding", "account statement notification update"),
            "Your transaction at ATM has been declined due to insufficient balance." to
                listOf("transaction at ATM", "declined", "insufficient balance"),
            "Call customer care for dispute or block your card immediately." to
                listOf("customer care", "dispute", "block your card immediately"),
            "Please do not share your OTP or PIN with anyone." to
                listOf("do not share your OTP or PIN with anyone"),
            "Thank you for banking with us. Visit our website for details." to
                listOf("Thank you for banking with us", "Visit our website for details"),
            "To block your card, reply BLOCK or call 18001234." to
                listOf("To block your card", "reply BLOCK or call"),
            "Your login OTP is 482913 for transaction on mobile banking app." to
                listOf("login OTP", "transaction on mobile banking app"),
        )
        assertEquals(40, cases.size)
        val failures = ArrayList<String>()
        for ((body, required) in cases) {
            val masked = SmsMasker.mask("AX-SAMPLE-S", body).maskedBody
            for (part in required) {
                if (!masked.contains(part)) failures += "LOST '$part' in: $body\n-> $masked"
            }
            if (masked.contains("Person ") || masked.contains("Merchant ")) {
                failures += "ALIAS in: $body\n-> $masked"
            }
            if (masked != SmsMasker.mask("AX-SAMPLE-S", masked).maskedBody) {
                failures += "NOT IDEMPOTENT: $body\n-> $masked"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `generic greetings survive the generated corpus unchanged`() {
        val generic = listOf(
            "Dear Customer",
            "Dear User",
            "Dear Sir",
            "Dear Card Member",
            "Dear SBI User",
            "Dear Valued Customer",
            "Dear Policyholder",
            "Dear Madam",
            "प्रिय ग्राहक",
        )
        for (greeting in generic) {
            val body = "$greeting, your a/c XX1234 was debited with Rs 499.00 on 12-Dec-26."
            val masked = SmsMasker.mask("AX-SAMPLE-S", body).maskedBody
            assertEquals(
                "$greeting, your a/c XX0000 was debited with Rs 1234.00 on 00-XXX-00.",
                masked,
            )
        }
    }
}
