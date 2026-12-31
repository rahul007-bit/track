package app.track.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RulesEngineContentParseTest {

    private val t0 = 1_797_000_000_000L

    private fun hdfcPattern(): RulePattern = RulePattern(
        regex = """Rs\.?\s*([\d,]+(?:\.\d{1,2})?)\s+has been debited from your HDFC Bank Account XX(\d{4})""",
        accountType = "bank",
        patternUid = "990301",
        sortUid = "1",
        smsType = "transaction",
        dataFields = DataFields(
            transactionType = "upi",
            transactionCategory = "debit",
            amount = GroupRef(1),
            pan = PanField(groupId = 2),
            pos = PosField(value = "Sample Merchant"),
        ),
    )

    private fun hdfcEntry(): SenderEntry = SenderEntry(
        fullName = "HDFC Bank",
        name = "HDFC",
        senderUid = "test-hdfc",
        senders = listOf("AD-HDFCBK-S"),
        patterns = listOf(hdfcPattern()),
    )

    private fun engine(
        entries: List<SenderEntry> = listOf(hdfcEntry()),
        blacklistRegex: String = "zzz_never_match",
    ): RulesEngine = RulesEngine(RulesConfig(blacklistRegex, 0, "1", entries))

    @Test
    fun `gmail style hdfc alert parses by content when no sender header matches`() {
        val engine = engine()
        val body = "Rs.1,234.50 has been debited from your HDFC Bank Account XX9999 on 05-Jan-27."
        val bySender = engine.parse("NOTIF-com.google.android.gm", body, t0)
        assertIs<Outcome.NoSenderRule>(bySender)

        val parsed = assertIs<Outcome.Parsed>(engine.parseByContent(body, t0))
        assertEquals("HDFC Bank", parsed.entry)
        assertEquals(123_450L, parsed.amountPaise)
        assertEquals("9999", parsed.pan)
        assertEquals("transaction", parsed.smsType)
        assertEquals("Sample Merchant", parsed.pos)
    }

    @Test
    fun `brand matching uses whole words and ignores generic name words`() {
        val pattern = RulePattern(
            regex = """Rs\.?\s*([\d,]+)\s+debited from IDFC Bank A/c XX\d{4}""",
            accountType = "bank",
            patternUid = "990302",
            sortUid = "1",
            smsType = "transaction",
            dataFields = DataFields(
                transactionType = "upi",
                transactionCategory = "debit",
                amount = GroupRef(1),
            ),
        )
        val idfc = SenderEntry(
            fullName = "IDFC FIRST Bank",
            name = "IDFC",
            senderUid = "test-idfc",
            senders = listOf("AD-IDFCBK-S"),
            patterns = listOf(pattern),
        )
        val engine = engine(listOf(idfc))
        val parsed = assertIs<Outcome.Parsed>(
            engine.parseByContent("Rs 500 debited from IDFC Bank A/c XX1234", t0),
        )
        assertEquals("IDFC FIRST Bank", parsed.entry)
        assertEquals("IDFC FIRST Bank", engine.contentBrandFor("Paid via IDFC Bank today"))

        val noBrand = engine.parseByContent("Rs 500 debited from Sample Bank A/c XX1234", t0)
        assertIs<Outcome.NoSenderRule>(noBrand)
        assertNull(engine.contentBrandFor("Rs 500 debited from Sample Bank A/c XX1234"))
        // "first" alone is generic and must not attribute the IDFC entry.
        assertIs<Outcome.NoSenderRule>(engine.parseByContent("First Rs 500 debited from A/c XX1234", t0))
    }

    @Test
    fun `matched brand without a matching pattern returns no match and blacklist still applies`() {
        val engine = engine()
        val promo = "Get 10% cashback on HDFC cards"
        val noPattern = assertIs<Outcome.SenderNoPatternMatch>(engine.parseByContent(promo, t0))
        assertEquals("HDFC Bank", noPattern.entry)

        val blocked = engine(blacklistRegex = "cashback")
        val body = "Rs. 1,234.50 has been debited from your HDFC Bank Account XX9999. Get cashback."
        assertIs<Outcome.Blacklisted>(blocked.parseByContent(body, t0))
    }

    @Test
    fun `text naming two banks picks the first matching pattern`() {
        val hdfcNoMatch = SenderEntry(
            fullName = "HDFC Bank",
            name = "HDFC",
            senderUid = "test-hdfc",
            senders = listOf("AD-HDFCBK-S"),
            patterns = listOf(
                hdfcPattern().copy(regex = """HDFC never matches Rs\.?\s*([\d,]+)"""),
            ),
        )
        val iciciPattern = RulePattern(
            regex = """Rs\.?\s*([\d,]+)\s+debited from (?:HDFC|ICICI) Bank A/c XX(\d{4})""",
            accountType = "bank",
            patternUid = "990303",
            sortUid = "1",
            smsType = "transaction",
            dataFields = DataFields(
                transactionType = "upi",
                transactionCategory = "debit",
                amount = GroupRef(1),
                pan = PanField(groupId = 2),
            ),
        )
        val icici = SenderEntry(
            fullName = "ICICI Bank",
            name = "ICICI",
            senderUid = "test-icici",
            senders = listOf("AD-ICICIB-S"),
            patterns = listOf(iciciPattern),
        )
        val engine = engine(listOf(hdfcNoMatch, icici))
        val body = "Transfer from HDFC Bank to ICICI Bank: Rs 750 debited from HDFC Bank A/c XX4321"
        assertTrue(engine.contentBrandFor(body) != null)
        val parsed = assertIs<Outcome.Parsed>(engine.parseByContent(body, t0))
        assertEquals("ICICI Bank", parsed.entry)
        assertEquals(75_000L, parsed.amountPaise)
        assertEquals("4321", parsed.pan)
        assertFalse(parsed.entry == hdfcNoMatch.fullName)
    }
}
