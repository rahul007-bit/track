package app.track.app

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GmailApiTest {

    private class FakeHttp(
        private val responses: MutableList<GmailHttpResponse>,
    ) : GmailHttp {
        val urls = ArrayList<String>()
        val headerMaps = ArrayList<Map<String, String>>()
        override fun execute(method: String, url: String, headers: Map<String, String>): GmailHttpResponse {
            urls += url
            headerMaps += headers
            return responses.removeAt(0)
        }
    }

    @Test
    fun `rate limited responses retry with backoff and token stays in the header only`() = runBlocking {
        val profileJson = """{"emailAddress":"person@example.com","historyId":"77"}"""
        val http = FakeHttp(
            mutableListOf(
                GmailHttpResponse(429, "rate limited", retryAfterSec = 1),
                GmailHttpResponse(503, "busy"),
                GmailHttpResponse(200, profileJson),
            ),
        )
        val sleeps = ArrayList<Long>()
        val api = GmailApi("https://gmail.googleapis.com/gmail/v1", http) { sleeps += it }
        val profile = api.profile("secret-token")
        assertEquals("person@example.com", profile.emailAddress)
        assertEquals(77L, profile.historyId)
        assertEquals(listOf(1000L, 1000L), sleeps)
        assertEquals(3, http.urls.size)
        assertTrue(http.urls.all { it.startsWith("https://gmail.googleapis.com/gmail/v1/") })
        assertTrue(http.urls.none { it.contains("secret-token") })
        assertTrue(http.headerMaps.all { it["Authorization"] == "Bearer secret-token" })
    }

    @Test
    fun `history 404 is not retried and keeps its status`() = runBlocking {
        val http = FakeHttp(mutableListOf(GmailHttpResponse(404, "expired")))
        val sleeps = ArrayList<Long>()
        val api = GmailApi("https://gmail.googleapis.com/gmail/v1", http) { sleeps += it }
        val error = assertFailsWith<GmailHttpException> { api.history("token", "123", null) }
        assertEquals(404, error.status)
        assertTrue(sleeps.isEmpty())
        assertTrue(http.urls.single().contains("startHistoryId=123"))
        assertTrue(http.urls.single().contains("historyTypes=messageAdded"))
    }

    @Test
    fun `request urls request metadata headers and full bodies explicitly`() = runBlocking {
        val http = FakeHttp(
            mutableListOf(
                GmailHttpResponse(200, """{"messages":[{"id":"a"}],"nextPageToken":"next"}"""),
                GmailHttpResponse(200, """{"id":"m1","payload":{"headers":[]}}"""),
                GmailHttpResponse(200, """{"id":"m1","payload":{"headers":[]}}"""),
            ),
        )
        val api = GmailApi("https://gmail.googleapis.com/gmail/v1", http) { }
        val page = api.listMessages("t", "from:(examplebank.com OR other.example) after:2026/12/01", "p2")
        assertEquals(listOf("a"), page.ids)
        assertEquals("next", page.nextPageToken)
        assertTrue(http.urls[0].contains("q=from%3A%28examplebank.com%20OR%20other.example%29%20after%3A2026%2F12%2F01"))
        assertTrue(http.urls[0].contains("pageToken=p2"))
        api.getMetadata("t", "m1", listOf("From", "Authentication-Results"))
        assertTrue(http.urls[1].contains("format=metadata"))
        assertTrue(http.urls[1].contains("metadataHeaders=From"))
        assertTrue(http.urls[1].contains("metadataHeaders=Authentication-Results"))
        api.getFull("t", "m1")
        assertTrue(http.urls[2].contains("format=full"))
        assertFalse(http.urls.any { it.contains("token") || it.contains("secret") })
    }

    @Test
    fun `non https base url is refused`() {
        assertFailsWith<IllegalArgumentException> { GmailApi("http://gmail.googleapis.com/gmail/v1") }
    }
}
