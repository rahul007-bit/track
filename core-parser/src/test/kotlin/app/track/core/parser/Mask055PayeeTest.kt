package app.track.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Mask055PayeeTest {

    private fun maskIdempotent(body: String): String {
        val masked = SmsMasker.mask("AX-SAMPLE-S", body).maskedBody
        assertEquals("idempotence for: $body", masked, SmsMasker.mask("AX-SAMPLE-S", masked).maskedBody)
        return masked
    }

    private fun wordAbsent(masked: String, word: String): Boolean {
        val pattern = Regex("""(?i)(?<![\p{L}\p{M}])${Regex.escape(word)}(?![\p{L}\p{M}])""")
        return !pattern.containsMatchIn(masked)
    }

    @Test
    fun `titles before names are masked with the whole name everywhere`() {
        val titles = listOf(
            "Mr", "Mr.", "MR", "MR.", "Mrs", "Mrs.", "MS", "Ms.", "Miss", "Miss.", "Dr", "Dr.",
            "Shri", "Shri.", "Smt.", "Sri", "Kumari", "M/s", "M/s.", "M/S", "Prof.", "Adv.",
            "mr ", "mrs ", "ms ", "dr ", "MISS ", "PROF ", "adv ", "m/s ",
        )
        for (title in titles) {
            val bodies = listOf(
                "ICICI Bank Acct XX123 debited for Rs 1234.00 on 12-Dec-26; $title TESTA DEMOLA credited. UPI:123456789012.",
                "Rs 1234.00 sent from a/c xx1234 on 01-Jan-26 to $title TESTA DEMO (UPI Ref: 123456789012).",
                "transaction of Rs. 1234 on $title TESTA KUMAR DEMO is successful",
            )
            for (body in bodies) {
                val masked = maskIdempotent(body)
                for (leak in listOf("TESTA", "DEMOLA", "DEMO", "KUMAR")) {
                    assertTrue("leak $leak: $body -> $masked", wordAbsent(masked, leak))
                }
                val titleWord = title.trimEnd('.')
                assertTrue("title leak $titleWord: $body -> $masked", wordAbsent(masked, titleWord))
                assertTrue("alias missing: $body -> $masked", masked.contains("Person ") || masked.contains("Merchant "))
            }
        }
    }

    @Test
    fun `whole payee span is masked including lowercase words digits and punctuation`() {
        val cases = listOf(
            "Rs 1234.00 spent on your credit card xx1234 at Testa Desk top Testword on 01-Jan-26." to
                listOf("Testa", "Desk", "Testword", "top"),
            "Rs 1234.00 spent on your credit card xx1234 at j and m group on 01-Jan-26." to
                listOf("j", "and", "m", "group"),
            "Rs 1234.00 spent on your credit card xx1234 at cafe 24/7 testa & co. on 01-Jan-26." to
                listOf("cafe", "24/7", "testa", "co"),
            "Rs 1234.00 spent on your credit card xx1234 at Person A top TESTWORD on 01-Jan-26." to
                listOf("top", "TESTWORD"),
        )
        for ((body, leaks) in cases) {
            val masked = maskIdempotent(body)
            for (leak in leaks) {
                assertTrue("leak $leak: $body -> $masked", wordAbsent(masked, leak))
            }
            assertTrue("alias missing: $body -> $masked", masked.contains("Person ") || masked.contains("Merchant "))
            assertTrue("date lost: $body -> $masked", masked.contains("00-XXX-00"))
        }
    }

    @Test
    fun `merchant and payee spans in payment wording are masked while ordinary words stay`() {
        val paid = maskIdempotent(
            "Successfully paid Rs.1234 from slice a/c XX1234 to Testaflix on 01-Jan-26 via UPI AutoPay",
        )
        assertTrue(paid, wordAbsent(paid, "Testaflix"))
        assertTrue(paid, paid.contains("from slice a/c XX0000"))
        assertTrue(paid, paid.contains("via UPI AutoPay"))
        assertTrue(paid, paid.contains("h00-XXX-00") || paid.contains("00-XXX-00"))

        val autopay = maskIdempotent("Rs. 1234 will be debited towards Testaflix for Autopay on 01-Jan-26.")
        assertTrue(autopay, wordAbsent(autopay, "Testaflix"))
        assertTrue(autopay, autopay.contains("towards Person A for Autopay"))
        assertTrue(autopay, autopay.contains("00-XXX-00"))

        val refund = maskIdempotent("Your payment of Rs. 1234 for Testa Mobile has been refunded")
        assertTrue(refund, wordAbsent(refund, "Testa"))
        assertTrue(refund, refund.contains("has been refunded"))

        val power = maskIdempotent("Rs 1234 debited towards Testa Power service number 123456 was successful")
        assertTrue(power, wordAbsent(power, "Testa"))
        assertTrue(power, wordAbsent(power, "Power"))
        assertTrue(power, power.contains("service number 000000"))
        assertTrue(power, power.contains("was successful"))

        val linked = maskIdempotent("Rs 1234 debited by Account linked to mobile number 9876543210")
        assertTrue(linked, linked.contains("by Account linked to mobile number"))
        assertFalse(linked, linked.contains("Person "))
        assertFalse(linked, linked.contains("Merchant "))
    }

    @Test
    fun `ordinary plan and banking words are not masked as names`() {
        val ordinary = listOf(
            "Interest of Rs. 1111 got credited to your UAN 123456789012",
            "Your recharge gives Unlimited 5G data for 28 Days with 100GB (2GB/Day 5G data) validity",
            "Validity: 28 Days. Unlimited 5G data with 100GB (2GB/Day 5G data).",
        )
        for (body in ordinary) {
            val masked = maskIdempotent(body)
            assertFalse("unexpected alias: $body -> $masked", masked.contains("Person "))
            assertFalse("unexpected alias: $body -> $masked", masked.contains("Merchant "))
            assertTrue("ordinary word lost: $body -> $masked",
                listOf("got credited to your UAN", "Unlimited 5G data", "28 Days", "100GB (2GB/Day 5G data)", "Validity")
                    .any { masked.contains(it) })
        }
    }
}
