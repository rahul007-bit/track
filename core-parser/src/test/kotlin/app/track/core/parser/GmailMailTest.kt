package app.track.core.parser

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GmailMailTest {

    private fun b64url(text: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray(Charsets.UTF_8))

    private fun fullMessage(
        headers: String,
        payloadParts: String,
        mimeType: String = "multipart/alternative",
        topBodyData: String? = null,
    ): String {
        val body = if (topBodyData != null) ""","body":{"data":"$topBodyData"}""" else ""
        return """{"id":"msg-1","internalDate":"1797000000000","sizeEstimate":2048,"payload":{""" +
            """"mimeType":"$mimeType","headers":[$headers]$body,"parts":[$payloadParts]}}"""
    }

    private fun headerJson(name: String, value: String): String =
        """{"name":"$name","value":"${value.replace("\\", "\\\\").replace("\"", "\\\"")}"}"""

    private fun textPart(mime: String, data: String, extra: String = ""): String =
        """{"mimeType":"$mime","headers":[$extra],"body":{"data":"$data"}}"""

    @Test
    fun `plain text is preferred over html and base64url is decoded`() {
        val headers = listOf(
            headerJson("From", "Example Bank <alerts@examplebank.com>"),
            headerJson("Subject", "Your payment"),
            headerJson("Authentication-Results", "mx.google.com; dmarc=pass header.from=examplebank.com"),
        ).joinToString(",")
        val html = textPart("text/html", b64url("<p>HTML copy Rs 999</p>"))
        val plain = textPart("text/plain", b64url("Rs 500 debited from A/c XX1234"))
        val json = fullMessage(headers, "$html,$plain")
        val mail = assertNotNull(GmailJson.parseFull(json))
        assertEquals("Your payment", mail.subject)
        assertEquals("Example Bank <alerts@examplebank.com>", mail.fromHeader)
        assertEquals(listOf("mx.google.com; dmarc=pass header.from=examplebank.com"), mail.authenticationResults)
        assertEquals("Rs 500 debited from A/c XX1234", mail.bodyText)
        assertEquals(1797000000000L, mail.internalDateMs)
    }

    @Test
    fun `html fallback turns tables into one line rows and decodes entities without scripts`() {
        val html = """
            <html><head><style>.x{color:red}</style><title>Ignore</title></head>
            <body>
              <script>alert('no')</script>
              <table>
                <tr><td>Amount</td><td>Rs&nbsp;1,250.00</td></tr>
                <tr><td>Status</td><td><b>Debited</b></td></tr>
              </table>
              <p>Hi there &amp; welcome &#8377;50</p>
              <img src="https://tracker.example/p.gif">
            </body></html>
        """.trimIndent()
        val headers = listOf(headerJson("Subject", "Receipt")).joinToString(",")
        val part = textPart("text/html", b64url(html))
        val mail = assertNotNull(GmailJson.parseFull(fullMessage(headers, part, mimeType = "multipart/mixed")))
        val lines = mail.bodyText.lines()
        assertTrue(lines.contains("Amount: Rs 1,250.00"), mail.bodyText)
        assertTrue(lines.contains("Status: Debited"), mail.bodyText)
        assertTrue(lines.contains("Hi there & welcome ₹50"), mail.bodyText)
        assertFalse(mail.bodyText.contains("alert("))
        assertFalse(mail.bodyText.contains("color:red"))
        assertFalse(mail.bodyText.contains("tracker.example"))
    }

    @Test
    fun `attachments are skipped and charset is respected`() {
        val headers = listOf(headerJson("Subject", "Statement-ish")).joinToString(",")
        val attachment = """{"mimeType":"text/plain","filename":"receipt.txt","headers":[],"body":{"data":"${b64url("ATTACHMENT Rs 99999")}"}}"""
        val plain = textPart("text/plain", b64url("Rs 250 debited from A/c XX1234"), headerJson("Content-Type", "text/plain; charset=utf-8"))
        val latin1 = Base64.getUrlEncoder().withoutPadding().encodeToString("Rs 300 debited at café".toByteArray(Charsets.ISO_8859_1))
        val latinPart = textPart("text/plain", latin1, headerJson("Content-Type", "text/plain; charset=ISO-8859-1"))
        val mail = assertNotNull(GmailJson.parseFull(fullMessage(headers, "$plain,$attachment,$latinPart", mimeType = "multipart/mixed")))
        assertFalse(mail.bodyText.contains("ATTACHMENT"))
        assertTrue(mail.bodyText.contains("Rs 250 debited from A/c XX1234"))
        assertTrue(mail.bodyText.contains("Rs 300 debited at café"))
    }

    @Test
    fun `content transfer encodings are decoded when present and plainly encoded data is left alone`() {
        val headers = listOf(headerJson("Subject", "Encoded")).joinToString(",")
        val rawBase64 = Base64.getEncoder().encodeToString("Rs 700 debited from A/c XX1111".toByteArray(Charsets.UTF_8))
        val base64Part = textPart(
            "text/plain",
            Base64.getUrlEncoder().withoutPadding().encodeToString(rawBase64.toByteArray(Charsets.US_ASCII)),
            headerJson("Content-Transfer-Encoding", "base64"),
        )
        val qp = "Rs 800 debited from A/c XX2222 =E2=82=B9"
        val qpPart = textPart(
            "text/plain",
            Base64.getUrlEncoder().withoutPadding().encodeToString(qp.toByteArray(Charsets.US_ASCII)),
            headerJson("Content-Transfer-Encoding", "quoted-printable"),
        )
        val mail = assertNotNull(GmailJson.parseFull(fullMessage(headers, "$base64Part,$qpPart", mimeType = "multipart/mixed")))
        assertTrue(mail.bodyText.contains("Rs 700 debited from A/c XX1111"), mail.bodyText)
        assertTrue(mail.bodyText.contains("Rs 800 debited from A/c XX2222 ₹"), mail.bodyText)
    }

    @Test
    fun `encoded word headers are decoded and metadata parser reads requested headers`() {
        val meta = """{"id":"m-2","internalDate":"1797000001000","sizeEstimate":500,"payload":{""" +
            """"headers":[{"name":"From","value":"=?UTF-8?Q?Example_Bank?= <alerts@examplebank.com>"},""" +
            """{"name":"Subject","value":"=?UTF-8?B?${Base64.getEncoder().encodeToString("Payment sent".toByteArray())}?="},""" +
            """{"name":"Authentication-Results","value":"mx.google.com; dmarc=pass header.from=examplebank.com"}]}}"""
        val parsed = assertNotNull(GmailJson.parseMetadata(meta))
        assertEquals("Example Bank <alerts@examplebank.com>", parsed.fromHeader)
        assertEquals("Payment sent", parsed.subject)
        assertEquals(listOf("mx.google.com; dmarc=pass header.from=examplebank.com"), parsed.authenticationResults)
        assertEquals(1797000001000L, parsed.internalDateMs)
    }

    @Test
    fun `stored body is capped and contains only subject and plain text`() {
        val long = "Rs 500 debited from A/c XX1234 " + "x".repeat(10_000)
        val composed = GmailJson.composeStoredBody("Payment alert", long, maxChars = 4000)
        assertEquals(4000, composed.length)
        assertTrue(composed.startsWith("Payment alert\nRs 500 debited"))
        assertEquals("Body only", GmailJson.composeStoredBody("", "Body only", maxChars = 4000))
        assertEquals("Payment alert\nBody", GmailJson.composeStoredBody("Payment alert", "Body", maxChars = 4000))
    }

    @Test
    fun `profile list and history json are parsed`() {
        val profile = assertNotNull(GmailJson.parseProfile("""{"emailAddress":"Person@Example.com","historyId":"12345"}"""))
        assertEquals("person@example.com", profile.emailAddress)
        assertEquals(12345L, profile.historyId)
        val list = assertNotNull(GmailJson.parseMessageList("""{"messages":[{"id":"a"},{"id":"b"}],"nextPageToken":"p2"}"""))
        assertEquals(listOf("a", "b"), list.ids)
        assertEquals("p2", list.nextPageToken)
        assertNotNull(GmailJson.parseMessageList("""{}"""))
        val history = assertNotNull(
            GmailJson.parseHistory(
                """{"historyId":"200","history":[{"messages":[{"id":"a"}]},""" +
                    """{"messagesAdded":[{"message":{"id":"b"}}]}],"nextPageToken":"np"}""",
            ),
        )
        assertEquals(200L, history.historyId)
        assertEquals(listOf("a", "b"), history.messageIds)
        assertEquals("np", history.nextPageToken)
        assertNull(GmailJson.parseProfile("""{"historyId":"1"}"""))
        assertNull(GmailJson.parseFull("not json"))
    }

    @Test
    fun `html entities and list rows stay readable`() {
        val text = HtmlText.toPlain("<ul><li>One &lt; two</li><li>Three &gt; two</li></ul><p>End&#33;</p>")
        assertTrue(text.contains("One < two"))
        assertTrue(text.contains("Three > two"))
        assertTrue(text.contains("End!"))
        assertEquals("Amount: Rs 10", HtmlText.toPlain("<table><tr><td>Amount</td><td>Rs 10</td></tr></table>"))
    }
}
