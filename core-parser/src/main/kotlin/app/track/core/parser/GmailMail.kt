package app.track.core.parser

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.charset.Charset
import java.util.Base64
import java.util.Locale

data class GmailProfile(val emailAddress: String, val historyId: Long?)

data class GmailMessageList(val ids: List<String>, val nextPageToken: String?)

data class GmailHistory(val historyId: Long?, val messageIds: List<String>, val nextPageToken: String?)

data class GmailMessageMeta(
    val id: String,
    val internalDateMs: Long,
    val sizeEstimate: Long,
    val fromHeader: String?,
    val subject: String,
    val authenticationResults: List<String>,
)

data class GmailMail(
    val id: String,
    val internalDateMs: Long,
    val fromHeader: String?,
    val subject: String,
    val authenticationResults: List<String>,
    val bodyText: String,
)

/** Safe HTML to plain text: no WebView, no network, entities decoded, each table row on one line. */
object HtmlText {
    private val comments = Regex("(?s)<!--.*?-->")
    private val scriptStyleHead = Regex("(?is)<(script|style|head|title|noscript)\\b[^>]*>.*?</\\1\\s*>")
    private val tableRow = Regex("(?is)<tr\\b[^>]*>(.*?)</tr\\s*>")
    private val tableCell = Regex("(?is)<t[dh]\\b[^>]*>(.*?)</t[dh]\\s*>")
    private val brTag = Regex("(?i)<br\\s*/?>")
    private val blockTag = Regex(
        "(?i)</?(?:p|div|li|ul|ol|table|thead|tbody|tfoot|section|article|header|footer|h[1-6]|blockquote|pre|hr|address|figure|figcaption|dl|dt|dd)\\b[^>]*>",
    )
    private val dropElement = Regex(
        "(?is)<(img|link|iframe|object|embed|video|audio|source|svg|canvas|form|input|button|select|textarea)\\b[^>]*>.*?</\\1\\s*>",
    )
    private val dropVoid = Regex("(?i)<(img|link|iframe|object|embed|video|audio|source|svg|canvas|input|meta|base)\\b[^>]*/?>")
    private val anyTag = Regex("(?s)<[^>]*>")
    private val entity = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z][a-zA-Z0-9]+);?")
    private val spaces = Regex("[ \\t\\f\\u000B\\u00A0]+")
    private val newlines = Regex("\\n{3,}")

    private val namedEntities = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
        "nbsp" to " ", "ensp" to " ", "emsp" to " ", "thinsp" to " ",
        "zwnj" to "", "zwj" to "", "lrm" to "", "rlm" to "", "shy" to "",
        "ndash" to "–", "mdash" to "—", "lsquo" to "‘", "rsquo" to "’",
        "ldquo" to "“", "rdquo" to "”", "hellip" to "…", "bull" to "•",
        "middot" to "·", "copy" to "©", "reg" to "®", "trade" to "™",
        "euro" to "€", "pound" to "£", "yen" to "¥", "rupee" to "₹",
        "times" to "×", "divide" to "÷", "plusmn" to "±", "deg" to "°",
        "laquo" to "«", "raquo" to "»", "sect" to "§", "para" to "¶",
    )

    fun decodeEntities(text: String): String = entity.replace(text) { match ->
        val body = match.groupValues[1]
        when {
            body.startsWith("#x", ignoreCase = true) -> {
                val code = body.substring(2).toIntOrNull(16)
                codePoint(code) ?: match.value
            }
            body.startsWith("#") -> {
                val code = body.substring(1).toIntOrNull()
                codePoint(code) ?: match.value
            }
            else -> namedEntities[body.lowercase(Locale.ENGLISH)] ?: match.value
        }
    }

    private fun codePoint(code: Int?): String? {
        if (code == null || code <= 0 || code > 0x10FFFF) return null
        if (code in 0xD800..0xDFFF) return null
        return String(Character.toChars(code))
    }

    fun toPlain(html: String, maxChars: Int = 4000): String {
        if (html.isBlank()) return ""
        var text = html.replace("\r\n", "\n").replace('\r', '\n')
        text = comments.replace(text, "")
        text = scriptStyleHead.replace(text, " ")
        text = dropElement.replace(text, " ")
        text = dropVoid.replace(text, " ")
        text = tableRow.replace(text) { match ->
            val cells = tableCell.findAll(match.groupValues[1]).map { cell ->
                cellPlain(cell.groupValues[1])
            }.filter { it.isNotEmpty() }.toList()
            if (cells.isEmpty()) {
                "\n"
            } else {
                val line = if (cells.size == 2) "${cells[0]}: ${cells[1]}" else cells.joinToString(" | ")
                "\n$line\n"
            }
        }
        text = brTag.replace(text, "\n")
        text = blockTag.replace(text, "\n")
        text = anyTag.replace(text, " ")
        text = decodeEntities(text)
        val cleaned = ArrayList<String>()
        for (rawLine in text.split('\n')) {
            val line = spaces.replace(rawLine, " ").trim()
            if (line.isEmpty()) {
                if (cleaned.isNotEmpty() && cleaned.last().isNotEmpty()) cleaned += ""
            } else {
                cleaned += line
            }
        }
        val joined = newlines.replace(cleaned.joinToString("\n").trim(), "\n\n")
        return truncate(joined, maxChars)
    }

    private fun cellPlain(cellHtml: String): String {
        val withBreaks = brTag.replace(cellHtml, " ")
        val plain = anyTag.replace(withBreaks, " ")
        return spaces.replace(decodeEntities(plain), " ").trim()
    }

    private fun truncate(text: String, maxChars: Int): String {
        if (maxChars <= 0) return ""
        if (text.length <= maxChars) return text
        val cut = text.substring(0, maxChars)
        return if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut.dropLast(1) else cut
    }
}

object MailHeaders {
    private val encodedWord = Regex("""=\?([^?]+)\?([bBqQ])\?([^?]*)\?=""")
    private val folded = Regex("\\r?\\n[\\t ]+")

    fun unfold(value: String): String = folded.replace(value, " ").trim()

    fun decodeEncodedWords(value: String): String {
        if ("=?" !in value) return value
        return encodedWord.replace(value) { match ->
            val charsetName = match.groupValues[1].substringBefore('*')
            val encoding = match.groupValues[2].uppercase(Locale.ENGLISH)
            val payload = match.groupValues[3]
            val charset = runCatching { Charset.forName(charsetName) }.getOrDefault(Charsets.UTF_8)
            val bytes = runCatching {
                if (encoding == "B") {
                    Base64.getDecoder().decode(padBase64(payload))
                } else {
                    decodeQPayload(payload)
                }
            }.getOrNull()
            bytes?.let { String(it, charset) } ?: match.value
        }
    }

    fun decodeHeader(raw: String): String = unfold(decodeEncodedWords(unfold(raw)))

    private fun padBase64(raw: String): String {
        val clean = raw.replace(Regex("\\s+"), "")
        val rem = clean.length % 4
        return if (rem == 0) clean else clean + "=".repeat(4 - rem)
    }

    private fun decodeQPayload(raw: String): ByteArray {
        val out = java.io.ByteArrayOutputStream(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            when {
                ch == '_' -> {
                    out.write(' '.code)
                    i++
                }
                ch == '=' && i + 2 < raw.length -> {
                    val hex = raw.substring(i + 1, i + 3).toIntOrNull(16)
                    if (hex != null) {
                        out.write(hex)
                        i += 3
                    } else {
                        out.write(ch.code)
                        i++
                    }
                }
                else -> {
                    val bytes = ch.toString().toByteArray(Charsets.UTF_8)
                    out.write(bytes, 0, bytes.size)
                    i++
                }
            }
        }
        return out.toByteArray()
    }
}

object GmailJson {
    const val MAX_PART_BYTES = 512 * 1024
    const val MAX_STORED_CHARS = 4000
    const val MAX_HTML_INPUT_CHARS = 128 * 1024

    fun parseProfile(json: String): GmailProfile? = runCatching {
        val obj = JsonParser.parseString(json).asJsonObject
        val email = obj.string("emailAddress")?.trim()?.lowercase(Locale.ENGLISH)
            ?.takeIf { it.contains('@') } ?: return null
        GmailProfile(email, obj.string("historyId")?.toLongOrNull())
    }.getOrNull()

    fun parseMessageList(json: String): GmailMessageList? = runCatching {
        val obj = JsonParser.parseString(json).asJsonObject
        val ids = ArrayList<String>()
        val array = obj.get("messages") as? JsonArray
        array?.forEach { element ->
            val id = (element as? JsonObject)?.string("id")?.takeIf { it.isNotBlank() }
            if (id != null) ids += id
        }
        GmailMessageList(ids, obj.string("nextPageToken")?.takeIf { it.isNotBlank() })
    }.getOrNull()

    fun parseHistory(json: String): GmailHistory? = runCatching {
        val obj = JsonParser.parseString(json).asJsonObject
        val ids = LinkedHashSet<String>()
        val history = obj.get("history") as? JsonArray
        history?.forEach { eventElement ->
            val event = eventElement as? JsonObject ?: return@forEach
            fun addMessages(array: JsonArray?) {
                array?.forEach { item ->
                    val message = (item as? JsonObject)?.get("message") as? JsonObject ?: item as? JsonObject
                    val id = message?.string("id")?.takeIf { it.isNotBlank() }
                    if (id != null) ids += id
                }
            }
            addMessages(event.get("messages") as? JsonArray)
            val added = event.get("messagesAdded") as? JsonArray
            added?.forEach { item ->
                val message = (item as? JsonObject)?.get("message") as? JsonObject
                val id = message?.string("id")?.takeIf { it.isNotBlank() }
                if (id != null) ids += id
            }
        }
        GmailHistory(
            historyId = obj.string("historyId")?.toLongOrNull(),
            messageIds = ids.toList(),
            nextPageToken = obj.string("nextPageToken")?.takeIf { it.isNotBlank() },
        )
    }.getOrNull()

    fun parseMetadata(json: String): GmailMessageMeta? = runCatching {
        val obj = JsonParser.parseString(json).asJsonObject
        val id = obj.string("id")?.takeIf { it.isNotBlank() } ?: return null
        val headers = parseHeaders(obj.get("payload") as? JsonObject)
        GmailMessageMeta(
            id = id,
            internalDateMs = obj.string("internalDate")?.toLongOrNull() ?: 0L,
            sizeEstimate = obj.string("sizeEstimate")?.toLongOrNull()
                ?: obj.get("sizeEstimate")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L,
            fromHeader = headers.firstValue("From"),
            subject = headers.firstValue("Subject").orEmpty(),
            authenticationResults = headers.values("Authentication-Results"),
        )
    }.getOrNull()

    fun parseFull(json: String, maxPartBytes: Int = MAX_PART_BYTES): GmailMail? = runCatching {
        val obj = JsonParser.parseString(json).asJsonObject
        val id = obj.string("id")?.takeIf { it.isNotBlank() } ?: return null
        val payload = obj.get("payload") as? JsonObject ?: return null
        val metaHeaders = parseHeaders(payload)
        val mimed = parsePart(payload)
        val text = extractText(mimed, maxPartBytes)
        GmailMail(
            id = id,
            internalDateMs = obj.string("internalDate")?.toLongOrNull() ?: 0L,
            fromHeader = metaHeaders.firstValue("From") ?: mimed.headers.firstValue("From"),
            subject = (metaHeaders.firstValue("Subject") ?: mimed.headers.firstValue("Subject")).orEmpty(),
            authenticationResults = metaHeaders.values("Authentication-Results")
                .ifEmpty { mimed.headers.values("Authentication-Results") },
            bodyText = text,
        )
    }.getOrNull()

    /** Plain subject + body capped like an SMS body; headers and MIME are never stored. */
    fun composeStoredBody(subject: String, bodyText: String, maxChars: Int = MAX_STORED_CHARS): String {
        val cleanSubject = subject.replace(Regex("\\s+"), " ").trim()
        val cleanBody = bodyText.replace("\r\n", "\n").replace('\r', '\n').trim()
        val combined = when {
            cleanSubject.isEmpty() -> cleanBody
            cleanBody.isEmpty() -> cleanSubject
            cleanBody.startsWith(cleanSubject, ignoreCase = true) -> cleanBody
            else -> "$cleanSubject\n$cleanBody"
        }
        if (combined.length <= maxChars) return combined
        val cut = combined.substring(0, maxChars)
        return if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut.dropLast(1) else cut
    }

    private data class HeaderList(val items: List<Pair<String, String>>) {
        fun values(name: String): List<String> =
            items.filter { it.first.equals(name, ignoreCase = true) }.map { MailHeaders.decodeHeader(it.second) }

        fun firstValue(name: String): String? = values(name).firstOrNull()
    }

    private fun parseHeaders(payload: JsonObject?): HeaderList {
        val array = payload?.get("headers") as? JsonArray ?: return HeaderList(emptyList())
        val items = ArrayList<Pair<String, String>>(array.size())
        for (element in array) {
            val obj = element as? JsonObject ?: continue
            val name = obj.string("name")?.trim().orEmpty()
            val value = obj.string("value") ?: continue
            if (name.isNotEmpty()) items += name to value
        }
        return HeaderList(items)
    }

    private data class MimeNode(
        val mimeType: String,
        val filename: String,
        val headers: HeaderList,
        val bodyData: String?,
        val hasAttachmentId: Boolean,
        val parts: List<MimeNode>,
    )

    private fun parsePart(obj: JsonObject): MimeNode {
        val headers = parseHeaders(obj)
        val contentType = headers.firstValue("Content-Type")
        val mimeType = obj.string("mimeType")?.trim()?.substringBefore(';')
            ?: contentType?.substringBefore(';')?.trim()
            ?: ""
        val filename = obj.string("filename")?.trim().orEmpty()
            .ifEmpty { contentDispositionFilename(headers.firstValue("Content-Disposition")) }
        val body = obj.get("body") as? JsonObject
        val bodyData = body?.string("data")
        val hasAttachmentId = body?.string("attachmentId")?.isNotBlank() == true
        val partsArray = obj.get("parts") as? JsonArray
        val parts = ArrayList<MimeNode>()
        partsArray?.forEach { element ->
            val child = element as? JsonObject ?: return@forEach
            parts += parsePart(child)
        }
        return MimeNode(mimeType.lowercase(Locale.ENGLISH), filename, headers, bodyData, hasAttachmentId, parts)
    }

    private fun contentDispositionFilename(disposition: String?): String {
        if (disposition.isNullOrBlank()) return ""
        val match = Regex("""(?i)filename\*?=(?:"([^"]*)"|([^;\s]+))""").find(disposition) ?: return ""
        return match.groupValues[1].ifEmpty { match.groupValues[2] }.trim()
    }

    private fun extractText(root: MimeNode, maxPartBytes: Int): String {
        val plain = ArrayList<String>()
        val html = ArrayList<String>()
        var visited = 0
        fun visit(node: MimeNode) {
            if (visited++ > 100) return
            val disposition = node.headers.firstValue("Content-Disposition").orEmpty()
            val isAttachment = node.filename.isNotBlank() ||
                disposition.trimStart().startsWith("attachment", ignoreCase = true)
            if (isAttachment) return
            if (node.parts.isNotEmpty() || node.mimeType.startsWith("multipart/")) {
                node.parts.forEach(::visit)
                return
            }
            if (node.hasAttachmentId && node.bodyData.isNullOrBlank()) return
            val type = node.mimeType.ifEmpty { "text/plain" }
            val decoded = decodePartBytes(
                data = node.bodyData,
                contentType = node.headers.firstValue("Content-Type"),
                transferEncoding = node.headers.firstValue("Content-Transfer-Encoding"),
                maxBytes = maxPartBytes,
            ) ?: return
            val text = decodeText(decoded, charsetOf(node.headers.firstValue("Content-Type")))
            when (type) {
                "text/plain" -> if (text.isNotBlank()) plain += text.trim()
                "text/html" -> if (text.isNotBlank()) html += HtmlText.toPlain(text.take(MAX_HTML_INPUT_CHARS))
            }
        }
        visit(root)
        return when {
            plain.isNotEmpty() -> plain.joinToString("\n").trim()
            html.isNotEmpty() -> html.joinToString("\n").trim()
            else -> ""
        }
    }

    private fun charsetOf(contentType: String?): Charset {
        val raw = contentType?.let { Regex("""(?i)charset\s*=\s*"?([^";\s]+)""").find(it)?.groupValues?.get(1) }
        if (raw.isNullOrBlank()) return Charsets.UTF_8
        return runCatching { Charset.forName(raw.trim()) }.getOrDefault(Charsets.UTF_8)
    }

    private fun decodePartBytes(
        data: String?,
        contentType: String?,
        transferEncoding: String?,
        maxBytes: Int,
    ): ByteArray? {
        if (data.isNullOrEmpty()) return null
        val raw = decodeBase64Url(data, maxBytes) ?: return null
        return when (transferEncoding?.trim()?.lowercase(Locale.ENGLISH)) {
            "base64" -> if (looksLikeEncodedBase64(raw)) decodeEncodedBase64(raw) ?: raw else raw
            "quoted-printable" -> if (looksQuotedPrintable(raw)) decodeQuotedPrintable(raw) else raw
            else -> raw
        }
    }

    private fun decodeBase64Url(data: String, maxBytes: Int): ByteArray? {
        val clean = data.filterNot { it.isWhitespace() }
        if (clean.isEmpty()) return null
        val maxChars = ((maxBytes.toLong() * 4L) / 3L + 4L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val clipped = if (clean.length > maxChars) clean.substring(0, maxChars - maxChars % 4) else clean
        val padded = when (clipped.length % 4) {
            0 -> clipped
            else -> clipped + "=".repeat(4 - clipped.length % 4)
        }
        return runCatching { Base64.getUrlDecoder().decode(padded) }.getOrNull()
    }

    private fun looksLikeEncodedBase64(raw: ByteArray): Boolean {
        if (raw.size < 16 || raw.size % 4 != 0) return false
        val text = runCatching { String(raw, Charsets.US_ASCII) }.getOrNull() ?: return false
        if (text.any { it.isWhitespace() }) return false
        if (!text.all { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' || it == '-' || it == '_' }) return false
        val decoded = decodeEncodedBase64(raw) ?: return false
        if (decoded.isEmpty()) return false
        val sample = String(decoded, Charsets.UTF_8)
        val bad = sample.count { it.code < 9 || (it.code in 14..31 && it != '\n' && it != '\r' && it != '\t') }
        return bad * 20 <= sample.length
    }

    private fun decodeEncodedBase64(raw: ByteArray): ByteArray? {
        val text = runCatching { String(raw, Charsets.US_ASCII).trim() }.getOrNull() ?: return null
        val padded = when (text.length % 4) {
            0 -> text
            else -> text + "=".repeat(4 - text.length % 4)
        }
        val standard = runCatching { Base64.getDecoder().decode(padded) }.getOrNull()
        if (standard != null) return standard
        return runCatching { Base64.getUrlDecoder().decode(padded) }.getOrNull()
    }

    private fun looksQuotedPrintable(raw: ByteArray): Boolean {
        val text = runCatching { String(raw, Charsets.ISO_8859_1) }.getOrNull() ?: return false
        return Regex("=[0-9A-Fa-f]{2}|=\\r?\\n").containsMatchIn(text)
    }

    private fun decodeQuotedPrintable(raw: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(raw.size)
        var i = 0
        while (i < raw.size) {
            val b = raw[i].toInt() and 0xFF
            if (b == '='.code && i + 2 < raw.size) {
                val next = raw[i + 1].toInt().toChar()
                if (next == '\r' || next == '\n') {
                    i += if (next == '\r' && i + 2 < raw.size && raw[i + 2].toInt() == '\n'.code) 3 else 2
                    continue
                }
                val hex = raw[i + 1].toInt().toChar().toString() + raw[i + 2].toInt().toChar().toString()
                val value = hex.toIntOrNull(16)
                if (value != null) {
                    out.write(value)
                    i += 3
                    continue
                }
            }
            out.write(b)
            i++
        }
        return out.toByteArray()
    }

    private fun decodeText(bytes: ByteArray, charset: Charset): String {
        val text = String(bytes, charset)
        return text.removePrefix("\uFEFF")
    }

    private fun JsonObject.string(name: String): String? {
        val element: JsonElement = get(name) ?: return null
        if (!element.isJsonPrimitive) return null
        return runCatching { element.asString }.getOrNull()
    }
}
