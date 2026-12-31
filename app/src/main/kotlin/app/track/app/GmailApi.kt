package app.track.app

import app.track.core.parser.GmailBackoff
import app.track.core.parser.GmailHistory
import app.track.core.parser.GmailJson
import app.track.core.parser.GmailMessageList
import app.track.core.parser.GmailProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class GmailHttpResponse(
    val status: Int,
    val body: String,
    val retryAfterSec: Long? = null,
)

fun interface GmailHttp {
    fun execute(method: String, url: String, headers: Map<String, String>): GmailHttpResponse
}

/** HTTPS-only transport in the OTA/SplitApi style: HttpURLConnection, bounded reads, no logging. */
class UrlConnectionGmailHttp : GmailHttp {
    override fun execute(method: String, url: String, headers: Map<String, String>): GmailHttpResponse {
        if (!url.startsWith("https://")) throw IOException("Gmail URLs must use HTTPS")
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.useCaches = false
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            val status = connection.responseCode
            if (connection.url.protocol != "https") throw IOException("Gmail request left HTTPS")
            val stream: InputStream? = if (status in 200..299) connection.inputStream else connection.errorStream
            val limit = if (status in 200..299) MAX_RESPONSE_BYTES else MAX_ERROR_BYTES
            val text = stream?.use { readLimited(it, limit) } ?: ""
            val retryAfter = connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
            return GmailHttpResponse(status, text, retryAfter)
        } finally {
            connection.disconnect()
        }
    }

    private fun readLimited(input: InputStream, maxBytes: Int): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("Gmail response is too large")
            output.write(buffer, 0, read)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val MAX_RESPONSE_BYTES = 6 * 1024 * 1024
        const val MAX_ERROR_BYTES = 64 * 1024
    }
}

class GmailApi(
    baseUrl: String = "https://gmail.googleapis.com/gmail/v1",
    private val http: GmailHttp = UrlConnectionGmailHttp(),
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
) : GmailApiClient {

    private val baseUrl = baseUrl.trimEnd('/')

    init {
        require(this.baseUrl.startsWith("https://")) { "Gmail API URLs must use HTTPS" }
    }

    override suspend fun profile(token: String): GmailProfile {
        val body = request(token, "GET", "/users/me/profile")
        return GmailJson.parseProfile(body) ?: throw GmailFetchException("Gmail's reply wasn't understood")
    }

    override suspend fun listMessages(token: String, query: String, pageToken: String?): GmailMessageList {
        val queryString = buildString {
            append("maxResults=100")
            append("&q=").append(encode(query))
            if (!pageToken.isNullOrBlank()) append("&pageToken=").append(encode(pageToken))
        }
        val body = request(token, "GET", "/users/me/messages?$queryString")
        return GmailJson.parseMessageList(body) ?: throw GmailFetchException("Gmail's reply wasn't understood")
    }

    override suspend fun history(token: String, startHistoryId: String, pageToken: String?): GmailHistory {
        val queryString = buildString {
            append("startHistoryId=").append(encode(startHistoryId))
            append("&historyTypes=messageAdded")
            append("&maxResults=100")
            if (!pageToken.isNullOrBlank()) append("&pageToken=").append(encode(pageToken))
        }
        val body = request(token, "GET", "/users/me/history?$queryString")
        return GmailJson.parseHistory(body) ?: throw GmailFetchException("Gmail's reply wasn't understood")
    }

    override suspend fun getMetadata(token: String, messageId: String, headers: List<String>): String {
        val queryString = buildString {
            append("format=metadata")
            for (header in headers) append("&metadataHeaders=").append(encode(header))
        }
        return request(token, "GET", "/users/me/messages/${encode(messageId)}?$queryString")
    }

    override suspend fun getFull(token: String, messageId: String): String =
        request(token, "GET", "/users/me/messages/${encode(messageId)}?format=full")

    private suspend fun request(token: String, method: String, path: String): String = withContext(Dispatchers.IO) {
        val url = baseUrl + path
        val headers = mapOf(
            "Authorization" to "Bearer $token",
            "Accept" to "application/json",
        )
        var attempt = 0
        while (true) {
            val response = http.execute(method, url, headers)
            if (response.status in 200..299) return@withContext response.body
            val reason = GmailBackoff.errorReason(response.body)
            if (GmailBackoff.shouldRetryStatus(response.status, reason) && attempt + 1 < GmailBackoff.MAX_ATTEMPTS) {
                sleeper(GmailBackoff.delayMs(attempt, response.retryAfterSec))
                attempt++
                continue
            }
            throw GmailHttpException(response.status, response.retryAfterSec, reason)
        }
        throw IllegalStateException("unreachable")
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
}
