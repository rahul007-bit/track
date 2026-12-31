package app.track.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MailAuthTest {

    private val from = "Example Bank <alerts@examplebank.com>"

    @Test
    fun `dmarc pass from gmail authserv accepts`() {
        val result = MailAuth.check(
            from,
            listOf("mx.google.com; dmarc=pass (p=REJECT sp=REJECT dis=NONE) header.from=examplebank.com"),
        )
        assertEquals("dmarc", assertIs<MailAuthResult.Passed>(result).method)
    }

    @Test
    fun `dmarc header from must align with the actual from domain`() {
        val result = MailAuth.check(
            from,
            listOf("mx.google.com; dmarc=pass header.from=evil.example"),
        )
        assertIs<MailAuthResult.Rejected>(result)
    }

    @Test
    fun `dkim pass aligned by header d or header i accepts`() {
        assertIs<MailAuthResult.Passed>(
            MailAuth.check(from, listOf("mx.google.com; dkim=pass header.d=examplebank.com header.s=s1")),
        )
        assertIs<MailAuthResult.Passed>(
            MailAuth.check(from, listOf("mx.google.com; dkim=pass header.i=@mail.examplebank.com header.s=s1")),
        )
        val subFrom = "Example Bank <alerts@mail.examplebank.com>"
        assertIs<MailAuthResult.Passed>(
            MailAuth.check(subFrom, listOf("mx.google.com; dkim=pass header.d=examplebank.com")),
        )
    }

    @Test
    fun `dkim pass for an unaligned or lookalike domain rejects`() {
        assertIs<MailAuthResult.Rejected>(
            MailAuth.check(from, listOf("mx.google.com; dkim=pass header.d=evil.com")),
        )
        assertIs<MailAuthResult.Rejected>(
            MailAuth.check(from, listOf("mx.google.com; dkim=pass header.d=examplebank.com.evil.com")),
        )
        assertIs<MailAuthResult.Rejected>(
            MailAuth.check(from, listOf("mx.google.com; dkim=pass header.d=evil-examplebank.com")),
        )
        assertIs<MailAuthResult.Rejected>(
            MailAuth.check(from, listOf("mx.google.com; dkim=fail header.d=examplebank.com")),
        )
    }

    @Test
    fun `forged extra authentication headers are ignored when gmail's topmost says fail`() {
        val headers = listOf(
            "mx.google.com; dkim=fail header.d=examplebank.com; dmarc=fail header.from=examplebank.com",
            "mx.google.com; dmarc=pass (p=NONE) header.from=examplebank.com",
        )
        assertIs<MailAuthResult.Rejected>(MailAuth.check(from, headers))
        val forgedBelow = listOf(
            "mx.google.com; dmarc=pass header.from=examplebank.com",
            "mx.google.com; dmarc=fail header.from=examplebank.com",
        )
        assertIs<MailAuthResult.Passed>(MailAuth.check(from, forgedBelow))
    }

    @Test
    fun `only gmail authserv id is trusted and missing headers reject`() {
        assertIs<MailAuthResult.Rejected>(
            MailAuth.check(from, listOf("evil.example; dmarc=pass header.from=examplebank.com")),
        )
        assertIs<MailAuthResult.Rejected>(
            MailAuth.check(from, listOf("mx.google.com.evil.com; dmarc=pass header.from=examplebank.com")),
        )
        assertIs<MailAuthResult.Rejected>(MailAuth.check(from, emptyList()))
        assertIs<MailAuthResult.Rejected>(
            MailAuth.check(null, listOf("mx.google.com; dmarc=pass header.from=examplebank.com")),
        )
        assertIs<MailAuthResult.Rejected>(MailAuth.check("alerts@examplebank.com", emptyList()))
    }

    @Test
    fun `folded header and mixed case are parsed`() {
        val folded = "mx.google.com;\r\n dmarc=pass (p=NONE)\r\n header.from=ExampleBank.com"
        assertIs<MailAuthResult.Passed>(MailAuth.check(from, listOf(folded)))
    }
}
