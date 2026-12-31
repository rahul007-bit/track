package app.track.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class Mask055FinalTest {

    private val today = LocalDate.of(2026, 12, 30)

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
    fun `rail envelope free text is masked across codes and separators`() {
        val cases = listOf(
            "ICICI Bank Account XX123 credited:Rs. 1234.00 on 01-Jan-26. " +
                "Info INF*INFT*123456789012*TESTACORP S. Available Balance is Rs 5,000.00." to "TESTACORP",
            "ICICI Bank Account XX123 credited:Rs. 1234.00 on 01-Jan-26. " +
                "Info INF/INFT/123456789012/TESTACORP S. Available Balance is Rs 5,000.00." to "TESTACORP",
            "Info NEFT*123456789012*Testa Corp. Available Balance is Rs 5,000.00." to "Testa",
            "Info IMPS*123456789*Testa Corp. Available Balance is Rs 5,000.00." to "Testa",
            "Info ACH*123456789012*Testa Corp. Available Balance is Rs 5,000.00." to "Testa",
            "Info NACH*123456789012*Testa Corp. Available Balance is Rs 5,000.00." to "Testa",
            "Info ACH-123456789012-Testa Corp. Available Balance is Rs 5,000.00." to "Testa",
            "Info NACH/123456789012/Testa Corp. Available Balance is Rs 5,000.00." to "Testa",
            "Info UPI-123456789012-Testa Corp. Available Balance is Rs 5,000.00." to "Testa",
            "Info NEFT-123456789012-Testa Corp. Available Balance is Rs 5,000.00." to "Testa",
            "Info UPI/123456789012/Testa Corp. Available Balance is Rs 5,000.00." to "Testa",
            "Info INF*INFT*123456789012*TESTACORP" to "TESTACORP",
            "Info ACH*123456789012*Testa Corp Available Balance is Rs 5,000.00." to "Testa",
        )
        for ((body, leak) in cases) {
            val masked = maskIdempotent(body)
            for (word in leak.split(Regex("\\s+"))) {
                assertTrue("leak $word: $body -> $masked", wordAbsent(masked, word))
            }
            assertTrue("no alias: $body -> $masked", masked.contains("Person ") || masked.contains("Merchant "))
            assertFalse("ref leaked: $body -> $masked", masked.contains("123456789012") || masked.contains("123456789"))
            if (body.contains("Available Balance")) {
                assertTrue("balance lost: $body -> $masked", masked.contains("Available Balance is Rs 1234"))
            }
        }
        val short = maskIdempotent("Info NEFT*123456789012*E. Available Balance is Rs 5,000.00.")
        assertTrue("alias missing: $short", short.contains("Person "))
        assertFalse("single letter leaked: $short", Regex("""\bE\b""").containsMatchIn(short))
        assertTrue("balance lost: $short", short.contains("Available Balance"))
        maskIdempotent("Rs 500 paid to Testa Shah on 01-Jan-26. Info NEFT*123456789012*Testa Corp. Available Balance is Rs 500.")
    }

    @Test
    fun `for queries and help phrases are not masked`() {
        val prefixes = listOf(
            "For queries",
            "For help",
            "For details",
            "For support",
            "For any query",
            "For more info",
        )
        for (prefix in prefixes) {
            val body = "$prefix, call 080-1234-5678 - slice"
            val masked = maskIdempotent(body)
            assertEquals("$prefix, call 000-0000-0000 - slice", masked)
        }
    }

    @Test
    fun `anchored names credited subjects and brand names are masked`() {
        val bodies = listOf(
            "Rs 1234 received from Testa Word via UPI on 01-Jan-26" to listOf("Testa", "Word"),
            "Rs 1234 paid to Testa Word UTS (UPI Ref: 123456789012) on 01-Jan-26" to listOf("Testa", "Word", "UTS"),
            "ICICI Bank Acct XX123 debited for Rs 1234.00 on 01-Jan-26; Testa Railways credited. " +
                "UPI:123456789012." to listOf("Testa", "Railways"),
            "Rs 1234 spent at Testa Railways on 01-Jan-26" to listOf("Testa", "Railways"),
        )
        for ((body, leaks) in bodies) {
            val masked = maskIdempotent(body)
            for (word in leaks) {
                assertTrue("leak $word: $body -> $masked", wordAbsent(masked, word))
            }
            assertTrue("no alias: $body -> $masked", masked.contains("Person ") || masked.contains("Merchant "))
        }
    }

    @Test
    fun `SBI credited alert payee is the name after transfer from not the amount`() {
        val body = "Dear SBI User, your A/c X1234-credited by Rs.50 on 01Jan26 transfer from TESTA DEMO " +
            "Ref No 123456789012 -SBI"
        val c = TextTransactionParser.parse(body, today, strict = true) ?: error("null: $body")
        assertEquals(5_000L, c.amountPaise)
        assertEquals(TextTxDirection.INCOME, c.direction)
        assertEquals(LocalDate.of(2026, 1, 1), c.date)
        assertEquals("TESTA DEMO", c.payee)
        assertEquals("1234", c.accountLast4)
        assertEquals("123456789012", c.reference)
        assertEquals("SBI", c.source)
        val mixed = TextTransactionParser.parse(
            "Dear SBI User, your A/c X1234-credited by Rs.50 on 01Jan26 transfer from Testa Demo " +
                "Ref No 123456789012 -SBI",
            today,
            strict = true,
        )
        assertEquals("Testa Demo", mixed?.payee)
    }

    @Test
    fun `Info envelope payee survives single letter suffix and truncation`() {
        val bodies = listOf(
            "ICICI Bank Account XX123 credited:Rs. 1234.00 on 01-Jan-26. " +
                "Info INF*INFT*123456789012*TESTACORP. Available Balance is Rs 5,000.00.",
            "ICICI Bank Account XX123 credited:Rs. 1234.00 on 01-Jan-26. " +
                "Info INF*INFT*123456789012*TESTACORP S. Available Balance is Rs 5,000.00.",
            "ICICI Bank Account XX123 credited:Rs. 1234.00 on 01-Jan-26. " +
                "Info INF*INFT*123456789012*TESTACORP",
            "ICICI Bank Account XX123 credited:Rs. 1234.00 on 01-Jan-26. " +
                "Info INF*INFT*123456789012*TESTACORP S",
            "ICICI Bank Account XX123 credited:Rs. 1234.00 on 01-Jan-26. " +
                "Info INF*INFT*123456789012*TESTACORP Available Balance is Rs 5,000.00.",
        )
        for (body in bodies) {
            val c = TextTransactionParser.parse(body, today, strict = true) ?: error("null: $body")
            assertEquals(body, 123_400L, c.amountPaise)
            assertEquals(body, TextTxDirection.INCOME, c.direction)
            assertEquals(body, "TESTACORP", c.payee)
            assertEquals(body, LocalDate.of(2026, 1, 1), c.date)
        }
    }
}
