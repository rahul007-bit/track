package app.track.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SampleRulesTest {

    private val engine = RulesEngine(
        RulesLoader.load(
            javaClass.classLoader.getResourceAsStream("rules/our-rules.json")!!.readBytes().decodeToString(),
        ),
    )

    @Test
    fun `reads a payment from the sample bank`() {
        val parsed = assertIs<Outcome.Parsed>(
            engine.parse("AX-SMPLBK-S", "You paid Rs 1,250.50 to Corner Store from account x1234 on 05-01-2027", 0L),
        )
        assertEquals(125_050L, parsed.amountPaise)
        assertEquals("Corner Store", parsed.pos)
        assertEquals("1234", parsed.pan)
        assertEquals("upi", parsed.transactionType)
    }

    @Test
    fun `reads a credit from the sample bank`() {
        val parsed = assertIs<Outcome.Parsed>(
            engine.parse("AX-SMPLBK-S", "You received Rs 300 from Asha in account x1234 on 05-01-2027", 0L),
        )
        assertEquals(30_000L, parsed.amountPaise)
        assertEquals("upi_credit", parsed.transactionType)
    }
}
