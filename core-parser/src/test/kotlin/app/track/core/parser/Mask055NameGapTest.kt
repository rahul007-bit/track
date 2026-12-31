package app.track.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Mask055NameGapTest {

    private fun wordAbsent(masked: String, word: String): Boolean {
        val pattern = Regex("""(?i)(?<![\p{L}\p{M}])${Regex.escape(word)}(?![\p{L}\p{M}])""")
        return !pattern.containsMatchIn(masked)
    }

    private fun maskIdempotent(body: String): String {
        val masked = SmsMasker.mask("AX-SAMPLE-S", body).maskedBody
        assertEquals(masked, SmsMasker.mask("AX-SAMPLE-S", masked).maskedBody)
        return masked
    }

    @Test
    fun `own name in greetings is masked and generic greetings stay`() {
        val greetings = listOf(
            "Hey Testa Kumar Demolal, your account was credited with Rs 499.00 on 12-Dec-26.",
            "Hello TESTA KUMAR DEMOLAL, welcome to Sample Bank. Rs 499.00 debited on 12-Dec-26.",
            "Dear Mr. Testa D, your account was debited with Rs 499.00 on 12-Dec-26.",
            "Hi Testa! Your account was credited with Rs 499.00 on 12-Dec-26.",
            "Dear TESTA your a/c XX1234 was debited with Rs 499.00 on 12-Dec-26.",
            "Namaste Testa ji, your account was credited with Rs 499.00 on 12-Dec-26.",
            "प्रिय टेस्टा कुमार, आपके खाते में Rs 499.00 on 12-Dec-26 जमा हुए।",
            "आपका भुगतान सफल रहा। Testa Kumar Demolal",
        )
        val forbidden = listOf("Testa", "Kumar", "Demolal", "TESTA", "KUMAR", "DEMOLAL", "टेस्टा", "कुमार", "D")
        for (body in greetings) {
            val masked = maskIdempotent(body)
            for (word in forbidden) {
                if (word == "D" && !body.contains("Testa D")) continue
                if (word == "D") {
                    assertFalse("body: $body\nmasked: $masked leaked D", Regex("""\bD\b""").containsMatchIn(masked))
                } else {
                    assertTrue("body: $body\nmasked: $masked leaked $word", wordAbsent(masked, word))
                }
            }
            if (body.contains("499.00")) {
                assertTrue("body: $body\nmasked: $masked", masked.contains("1234.00"))
                assertTrue("body: $body\nmasked: $masked", masked.contains("12-Dec-26") || masked.contains("00-XXX-00"))
            }
        }
        val generic = listOf(
            "Dear Customer, your a/c was debited with Rs 499.00.",
            "Dear User, your a/c was debited with Rs 499.00.",
            "Dear Sir, your a/c was debited with Rs 499.00.",
            "Dear Madam, your a/c was debited with Rs 499.00.",
            "Dear Card Member, your a/c was debited with Rs 499.00.",
            "Dear SBI User, your a/c was debited with Rs 499.00.",
            "Dear Valued Customer, your a/c was debited with Rs 499.00.",
            "Dear Policyholder, your a/c was debited with Rs 499.00.",
            "प्रिय ग्राहक, आपके खाते में रु499 जमा हुए।",
        )
        for (body in generic) {
            val masked = maskIdempotent(body)
            assertFalse("generic greeting changed: $body -> $masked", masked.contains("Person "))
            assertFalse("generic greeting changed: $body -> $masked", masked.contains("Merchant "))
            val greeting = body.substringBefore(",")
            assertTrue("generic greeting lost: $greeting -> $masked", masked.contains(greeting))
        }
    }

    @Test
    fun `greeting name words are masked everywhere later in the message`() {
        val body = "Hey Testa Kumar Demolal, your account XX1234 was credited with Rs 500.00. " +
            "Testa spoke to Kumar about Demolal and testa.kumar@example.com yesterday."
        val masked = maskIdempotent(body)
        for (word in listOf("Testa", "Kumar", "Demolal")) {
            assertTrue("body: $body\nmasked: $masked leaked $word", wordAbsent(masked, word))
        }
        assertTrue(masked.contains("testa.kumar@example.com") == false)
        assertTrue(masked.contains("email@masked"))
    }

    @Test
    fun `truncated credited names and transfer endings are masked whole`() {
        val cases = listOf(
            "ICICI Bank Acct XX123 debited for Rs 1234.00 on 12-Dec-26; TESTA AHMAD A credited. UPI:123456789012.",
            "ICICI Bank Acct XX123 debited for Rs 1234.00 on 12-Dec-26; TESTA KUMAR SO credited. UPI:123456789012.",
            "ICICI Bank Acct XX123 debited for Rs 1234.00 on 12-Dec-26; TESTA LIMITED credited. UPI:123456789012.",
            "ICICI Bank Acct XX123 debited for Rs 1234.00 on 12-Dec-26; C1234 credited. UPI:123456789012.",
            "ICICI Bank Acct XX123 debited for Rs 1234.00 on 12-Dec-26 TESTA LIMITED credited.",
            "Rs 500.00 transfer from TESTA K",
            "Rs 500.00 transfer from TESTA K.",
        )
        for (body in cases) {
            val masked = maskIdempotent(body)
            for (word in listOf("TESTA", "AHMAD", "KUMAR", "LIMITED", "C1234")) {
                assertTrue("body: $body\nmasked: $masked leaked $word", wordAbsent(masked, word))
            }
            if (body.contains("SO credited")) {
                assertFalse("body: $body\nmasked: $masked leaked SO", Regex("""\bSO\b""").containsMatchIn(masked))
            }
            assertTrue("body: $body\nmasked: $masked", masked.contains("Person ") || masked.contains("Merchant "))
        }
    }

    @Test
    fun `verbs after To are not masked as names`() {
        val verbs = listOf(
            "unblock", "dispute", "block", "know", "pay", "view", "avail", "stop", "report", "activate",
            "deactivate", "unlock", "call", "click", "visit", "reply",
        )
        for (verb in verbs) {
            val body = "To $verb call 18001234"
            val masked = maskIdempotent(body)
            assertTrue("verb masked: $body -> $masked", masked.contains(verb))
            assertFalse("verb masked: $body -> $masked", masked.contains("Person "))
            assertFalse("number leaked: $body -> $masked", masked.contains("18001234"))
        }
    }

    @Test
    fun `vehicle PAN Aadhaar ids email address and OTP values are masked`() {
        val sensitive = listOf(
            Triple("Vehicle No MH 12 AB 1234 parked.", "MH 12 AB 1234", "XX 00 XX 0000"),
            Triple("Vehicle KA-01-AB-1234 parked.", "KA-01-AB-1234", "XX-00-XX-0000"),
            Triple("Vehicle DL3CAB1234 parked.", "DL3CAB1234", "XX0XXX0000"),
            Triple("PAN ABCDE1234F verified.", "ABCDE1234F", "XXXXX0000X"),
            Triple("Aadhaar 1234 5678 9012 verified.", "1234 5678 9012", null),
            Triple("Policy No. 123456789 issued.", "123456789", null),
            Triple("Policy Number: ABCD123456 issued.", "ABCD123456", null),
            Triple("UAN 100000000001 updated.", "100000000001", null),
            Triple("Customer ID 12345678 updated.", "12345678", null),
            Triple("Consumer No 123456789 updated.", "123456789", null),
            Triple("Booking ID: BK123456 updated.", "BK123456", null),
            Triple("Trip ID 123456789012 updated.", "123456789012", null),
            Triple("Order ID: 123456 updated.", "123456", null),
            Triple("Write to Testa.Kumar@example.com", "Testa.Kumar", "email@masked"),
            Triple("Your order has been delivered to Testa Kumar, 12 MG Road, Sample Nagar, Mumbai 400001.", "Testa", null),
            Triple("482913 is your OTP for login.", "482913", null),
            Triple("OTP: 123456 for payment.", "123456", null),
        )
        for ((body, leak, expected) in sensitive) {
            val masked = maskIdempotent(body)
            assertFalse("body: $body\nmasked: $masked leaked $leak", masked.contains(leak, ignoreCase = true))
            if (expected != null) {
                assertTrue("body: $body\nmasked: $masked expected $expected", masked.contains(expected, ignoreCase = true))
            }
        }
        val address = maskIdempotent(
            "Your order has been delivered to Testa Kumar, 12 MG Road, Sample Nagar, Mumbai 400001.",
        )
        for (word in listOf("Testa", "Kumar", "Road", "Nagar", "Mumbai", "400001")) {
            assertTrue("address leaked $word: $address", wordAbsent(address, word))
        }
        assertTrue(address.startsWith("Your order has been delivered to "))
        assertTrue(address.endsWith("."))
    }
}
