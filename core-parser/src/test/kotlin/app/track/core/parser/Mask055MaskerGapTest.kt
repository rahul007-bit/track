package app.track.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Mask055MaskerGapTest {

    private val names = listOf(
        "TESTPERSON",
        "TEST PERSON FOUR NAME",
        "test person",
        "T P",
        "T.P. Person",
        "TEST PERSO*",
        "John Q. Public",
    )

    private fun assertNoNameLeak(original: String, masked: String, namesUsed: List<String>) {
        for (name in namesUsed) {
            val stem = name.replace("*", "").trim()
            val namePattern = Regex("""(?i)(?<![a-z])${Regex.escape(name)}(?![a-z])""")
            val stemPattern = Regex("""(?i)(?<![a-z])${Regex.escape(stem)}(?![a-z])""")
            assertFalse("body: $original\nmasked: $masked\nleaked name: $name", namePattern.containsMatchIn(masked))
            assertFalse("body: $original\nmasked: $masked\nleaked stem: $stem", stemPattern.containsMatchIn(masked))
            for (word in stem.split(Regex("[\\s.]+")).filter { it.length >= 4 }) {
                val lower = word.lowercase()
                if (lower in setOf("test", "person", "public")) continue
                if ("person".startsWith(lower)) continue
                val wordPattern = Regex("""(?i)(?<![a-z])${Regex.escape(word)}(?![a-z])""")
                assertFalse("body: $original\nmasked: $masked\nleaked word: $word", wordPattern.containsMatchIn(masked))
            }
        }
        assertFalse("body: $original\nmasked: $masked", masked.contains("TEST", ignoreCase = true))
    }

    private fun assertShapeMasked(body: String, namesUsed: List<String>) {
        val masked = SmsMasker.mask("AX-TESTBK-S", body).maskedBody
        assertNoNameLeak(body, masked, namesUsed)
        val again = SmsMasker.mask("AX-TESTBK-S", masked).maskedBody
        assertEquals("idempotence for: $body", masked, again)
        assertTrue("expected alias in: $masked", masked.contains("Person ") || masked.contains("Merchant "))
    }

    @Test
    fun `shape 1 credited subject after semicolon hides every name shape`() {
        for (name in names) {
            val body = "ICICI Bank Acct XX123 debited for Rs 1234.00 on 12-Dec-26; $name credited. " +
                "UPI:123456789012. Call 18001234 for dispute."
            assertShapeMasked(body, listOf(name))
        }
    }

    @Test
    fun `shape 2 name between date and balance hides every name shape`() {
        for (name in names) {
            val body = "ICICI Bank Acc XX123 debited Rs. 123.00 on 12-Dec-26 $name. Avb Bal Rs. 123.00."
            assertShapeMasked(body, listOf(name))
            val fromBody = "ICICI Bank Acc XX123 debited from ICICI Bank Acc XX123 on 12-Dec-26 $name. Bal Rs."
            assertShapeMasked(fromBody, listOf(name))
        }
    }

    @Test
    fun `shape 3 relative names are hidden whole with and without known payee`() {
        val relationNames = listOf(
            "TEST NAME SO OTHER LAL",
            "TEST NAME S/O OTHER LAL",
            "TEST NAME D/O OTHER LAL",
            "TEST NAME W/O OTHER LAL",
            "TEST NAME C/O OTHER LAL",
            "test name so other lal",
            "T P",
            "TEST PERSO*",
            "TEST NAME FOUR WORD LAL",
        )
        for (name in relationNames) {
            val sent = "Rs. 100 sent from a/c xx1234 on 12-Dec-26 to $name (UPI Ref: 123456789012)."
            val sentMasked = SmsMasker.mask("AX-TESTBK-S", sent).maskedBody
            assertNoNameLeak(sent, sentMasked, listOf(name))
            assertEquals(sentMasked, SmsMasker.mask("AX-TESTBK-S", sentMasked).maskedBody)

            val cleanedPayee = name.substringBefore(" SO ").substringBefore(" S/O ")
                .substringBefore(" D/O ").substringBefore(" W/O ").substringBefore(" C/O ").trim()
            val withKnown = SmsMasker.mask("AX-TESTBK-S", sent, knownPayee = cleanedPayee).maskedBody
            assertNoNameLeak(sent, withKnown, listOf(name))
            assertEquals(withKnown, SmsMasker.mask("AX-TESTBK-S", withKnown, knownPayee = cleanedPayee).maskedBody)

            val received = "received in slice A/c xx1234 on 12-Dec-26 from $name via UPI"
            val receivedMasked = SmsMasker.mask("AX-TESTBK-S", received, knownPayee = cleanedPayee).maskedBody
            assertNoNameLeak(received, receivedMasked, listOf(name))
            assertEquals(receivedMasked, SmsMasker.mask("AX-TESTBK-S", receivedMasked, knownPayee = cleanedPayee).maskedBody)
        }
    }

    @Test
    fun `shape 4 counterparty positions hide names in all sentence forms`() {
        val templates = listOf(
            "Refund of Rs. 100 from {NAME} has been successfully processed",
            "credit card transaction of Rs. 100 on {NAME} is successful",
            "IMPS payment of Rs. 100 from A/c xx1234 done on 12-Dec-26 to {NAME} is successful",
            "credited with Rs 100 on 12-Dec-26 by Account {NAME1} to {NAME2} number XXXXX1234",
            "Your payment of Rs. 100 for {NAME} has been refunded",
            "towards {NAME} service number 123456 was successful",
        )
        for (template in templates) {
            for (name in names) {
                val second = names[(names.indexOf(name) + 1) % names.size]
                val body = template.replace("{NAME1}", name).replace("{NAME2}", second).replace("{NAME}", name)
                assertShapeMasked(body, listOf(name, second))
            }
        }
    }

    @Test
    fun `ordinary wording is preserved and not turned into aliases`() {
        val ordinary = listOf(
            "Your monthly auto save of Rs. 1,000 for Emergency fund was successful",
            "Your monthly auto save of Rs. 1,000 for Daily saver was successful",
            "Rs 500 transferred to savings account from A/c XX1234",
            "Rs 500 spent using RuPay credit card ending 1234",
            "Recharge of INR 100.00 is successful for your Airtel Mobile on 12-12-2026",
            "Rs 100 debited from your account XX1234 towards annual maintenance charges for your SBI Debit Card ending with 5678",
            "Rs 100 debited from your account XX1234 for Mobile on 12-12-26",
        )
        for (body in ordinary) {
            val masked = SmsMasker.mask("AX-TESTBK-S", body).maskedBody
            assertFalse("unexpected alias in: $body -> $masked", masked.contains("Person ") || masked.contains("Merchant "))
            assertTrue("changed wording: $body -> $masked", masked.contains("Emergency fund") || masked.contains("Daily saver") ||
                masked.contains("savings") || masked.contains("RuPay credit card") || masked.contains("Mobile") ||
                masked.contains("annual maintenance charges"))
            assertEquals("idempotence for: $body", masked, SmsMasker.mask("AX-TESTBK-S", masked).maskedBody)
        }
    }

    @Test
    fun `TJSB exact template output is unchanged`() {
        val input = "Rs.246.00 DEBITED from 0077 on 30-12-2026 17:53:46.Avl BAL:Rs.3604.07." +
            "INFO:Upi-012345678901-EXAMPLE PAYEEN-UPI.If not you,call 18000000000 TJSB Bank."
        val expected = "Rs.1234.00 DEBITED from 0000 on 00-00-0000 00:00:00.Avl BAL:Rs.1234.00." +
            "INFO:Upi-000000000000-Person A-UPI.If not you,call 0000000000 TJSB Bank."
        assertEquals(expected, SmsMasker.mask("JX-TJUPIS-S", input).maskedBody)
    }
}
