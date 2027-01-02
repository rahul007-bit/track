package app.track.app

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object SplitKinds {
    const val GROUP = "group"
    const val MEMBER = "member"
    const val EXPENSE = "expense"
    const val PAYMENT = "payment"
}

sealed interface SplitServerRecord {
    val id: String
    val updatedAtMs: Long
    val deleted: Boolean

    data class Group(
        override val id: String,
        override val updatedAtMs: Long,
        override val deleted: Boolean,
        val name: String,
        val createdAtMs: Long,
    ) : SplitServerRecord

    data class Member(
        override val id: String,
        override val updatedAtMs: Long,
        override val deleted: Boolean,
        val name: String,
        val removed: Boolean,
        val userId: String?,
    ) : SplitServerRecord

    data class Expense(
        override val id: String,
        override val updatedAtMs: Long,
        override val deleted: Boolean,
        val title: String,
        val amountPaise: Long,
        val dateMs: Long,
        val method: String,
        val payers: Map<String, Long>,
        val parts: Map<String, Long>,
    ) : SplitServerRecord

    data class Payment(
        override val id: String,
        override val updatedAtMs: Long,
        override val deleted: Boolean,
        val fromId: String,
        val toId: String,
        val amountPaise: Long,
        val dateMs: Long,
    ) : SplitServerRecord
}

data class SplitAccountAuth(
    val token: String,
    val userId: String,
    val name: String,
)

data class SplitInvite(
    val code: String,
    val url: String,
)

/** [people] is the number of current members; a list of names from the server counts its entries. */
data class SplitInvitePreview(
    val groupName: String,
    val invitedBy: String,
    val people: Int,
)

data class SplitJoinCandidate(
    val id: String,
    val name: String,
)

data class SplitJoinChoice(
    val canChoose: Boolean = false,
    val memberId: String? = null,
    val asNew: Boolean = false,
)

data class SplitSyncResponse(
    val cursor: Long,
    val changes: List<SplitServerRecord>,
    val more: Boolean,
)

data class SplitActivityEvent(
    val seq: Long,
    val atMs: Long,
    val actorMemberId: String?,
    val action: String,
    val kind: String,
    val recordId: String,
    val name: String? = null,
    val previousName: String? = null,
    val title: String? = null,
    val previousTitle: String? = null,
    val amountPaise: Long? = null,
    val previousAmountPaise: Long? = null,
    val memberIds: List<String> = emptyList(),
    val fromId: String? = null,
    val toId: String? = null,
    val changed: List<String> = emptyList(),
)

data class SplitActivityResponse(
    val cursor: Long,
    val events: List<SplitActivityEvent>,
    val more: Boolean,
)

data class SplitChangesGroup(
    val id: String,
    val seq: Long,
)

data class SplitChanges(
    val groups: List<SplitChangesGroup>,
    val phoneInvites: Int,
)

data class SplitPhoneInvite(
    val id: String,
    val groupName: String,
    val invitedBy: String,
    val people: Int,
    val createdAtMs: Long,
)

sealed interface SplitApiError {
    data object Offline : SplitApiError
    data object WrongLogin : SplitApiError
    data object Unauthorized : SplitApiError
    data class Locked(val retryAfterSec: Long?) : SplitApiError
    data object PhoneTaken : SplitApiError
    data object BadRequest : SplitApiError
    data object OwnNumber : SplitApiError
    data object BadMember : SplitApiError
    data object BadInvite : SplitApiError
    data object BadGroup : SplitApiError
    data object BadRecord : SplitApiError
    data object GroupFull : SplitApiError
    data object NotFound : SplitApiError
    data class RateLimited(val retryAfterSec: Long?) : SplitApiError
    data class ChooseMember(val candidates: List<SplitJoinCandidate>) : SplitApiError
    data class Server(val status: Int) : SplitApiError
}

sealed interface SplitApiResult<out T> {
    data class Ok<T>(val value: T) : SplitApiResult<T>
    data class Failure(val error: SplitApiError) : SplitApiResult<Nothing>
}

internal fun splitApiErrorFor(status: Int, code: String?, retryAfterSec: Long?): SplitApiError = when (status) {
    400 -> when (code) {
        "bad_group" -> SplitApiError.BadGroup
        "bad_record" -> SplitApiError.BadRecord
        "own_number" -> SplitApiError.OwnNumber
        "bad_member" -> SplitApiError.BadMember
        else -> SplitApiError.BadRequest
    }
    401 -> if (code == "wrong_login") SplitApiError.WrongLogin else SplitApiError.Unauthorized
    404 -> if (code == "bad_invite") SplitApiError.BadInvite else SplitApiError.NotFound
    409 -> when (code) {
        "phone_taken" -> SplitApiError.PhoneTaken
        "group_full" -> SplitApiError.GroupFull
        else -> SplitApiError.Server(status)
    }
    429 -> if (code == "locked") SplitApiError.Locked(retryAfterSec) else SplitApiError.RateLimited(retryAfterSec)
    else -> SplitApiError.Server(status)
}

internal fun parseSplitJoinCandidates(obj: JsonObject?): List<SplitJoinCandidate> {
    val array = obj?.get("candidates") as? JsonArray ?: return emptyList()
    val candidates = ArrayList<SplitJoinCandidate>(array.size())
    for (element in array) {
        val item = element as? JsonObject ?: continue
        val id = item.string("id")?.takeIf { it.isNotBlank() } ?: continue
        val name = item.string("name") ?: continue
        candidates += SplitJoinCandidate(id, name)
    }
    return candidates
}

internal fun splitJoinChoiceJson(choice: SplitJoinChoice): JsonObject = JsonObject().apply {
    if (choice.canChoose) addProperty("canChoose", true)
    choice.memberId?.let { addProperty("memberId", it) }
    if (choice.asNew) addProperty("asNew", true)
}

/** JSON codec for sync records. Unknown kinds and malformed records parse to null and are skipped. */
object SplitRecordCodec {

    fun encode(records: List<SplitServerRecord>): JsonArray {
        val array = JsonArray()
        records.forEach { array.add(encode(it)) }
        return array
    }

    fun encode(record: SplitServerRecord): JsonObject {
        val data = JsonObject()
        val kind = when (record) {
            is SplitServerRecord.Group -> {
                data.addProperty("name", record.name)
                data.addProperty("createdAtMs", record.createdAtMs)
                SplitKinds.GROUP
            }
            is SplitServerRecord.Member -> {
                data.addProperty("name", record.name)
                data.addProperty("removed", record.removed)
                if (record.userId == null) data.add("userId", JsonNull.INSTANCE) else data.addProperty("userId", record.userId)
                SplitKinds.MEMBER
            }
            is SplitServerRecord.Expense -> {
                data.addProperty("title", record.title)
                data.addProperty("amountPaise", record.amountPaise)
                data.addProperty("dateMs", record.dateMs)
                data.addProperty("method", record.method)
                data.add("payers", longMapToJson(record.payers))
                data.add("parts", longMapToJson(record.parts))
                SplitKinds.EXPENSE
            }
            is SplitServerRecord.Payment -> {
                data.addProperty("fromId", record.fromId)
                data.addProperty("toId", record.toId)
                data.addProperty("amountPaise", record.amountPaise)
                data.addProperty("dateMs", record.dateMs)
                SplitKinds.PAYMENT
            }
        }
        return JsonObject().apply {
            addProperty("kind", kind)
            addProperty("id", record.id)
            addProperty("updatedAtMs", record.updatedAtMs)
            addProperty("deleted", record.deleted)
            add("data", data)
        }
    }

    fun parseChanges(array: JsonArray?): List<SplitServerRecord> {
        if (array == null) return emptyList()
        val records = ArrayList<SplitServerRecord>(array.size())
        for (element in array) {
            parseRecord(element)?.let { records += it }
        }
        return records
    }

    fun parseRecord(element: JsonElement): SplitServerRecord? = runCatching { parseRecordOrThrow(element) }.getOrNull()

    private fun parseRecordOrThrow(element: JsonElement): SplitServerRecord? {
        val obj = element as? JsonObject ?: return null
        val kind = obj.string("kind") ?: return null
        val id = obj.string("id")?.takeIf { it.isNotBlank() } ?: return null
        val updatedAtMs = obj.long("updatedAtMs") ?: return null
        val deleted = obj.bool("deleted") ?: return null
        val dataElement = obj.get("data")
        val data = when {
            dataElement is JsonObject -> dataElement
            deleted && (dataElement == null || dataElement.isJsonNull) -> JsonObject()
            else -> return null
        }
        return when (kind) {
            SplitKinds.GROUP -> {
                val name = data.string("name") ?: if (deleted) "" else return null
                val createdAtMs = data.long("createdAtMs") ?: if (deleted) 0L else return null
                SplitServerRecord.Group(id, updatedAtMs, deleted, name, createdAtMs)
            }
            SplitKinds.MEMBER -> {
                val name = data.string("name") ?: if (deleted) "" else return null
                val removed = data.bool("removed") ?: if (deleted) false else return null
                val userIdElement = data.get("userId")
                val userId = when {
                    userIdElement == null || userIdElement.isJsonNull -> null
                    userIdElement.isJsonPrimitive && userIdElement.asJsonPrimitive.isString -> userIdElement.asString
                    else -> return null
                }
                SplitServerRecord.Member(id, updatedAtMs, deleted, name, removed, userId)
            }
            SplitKinds.EXPENSE -> {
                val title = data.string("title") ?: if (deleted) "" else return null
                val amountPaise = data.long("amountPaise") ?: if (deleted) 0L else return null
                val dateMs = data.long("dateMs") ?: if (deleted) 0L else return null
                val method = data.string("method") ?: if (deleted) "" else return null
                val payers = data.longMap("payers", required = !deleted) ?: return null
                val parts = data.longMap("parts", required = !deleted) ?: return null
                SplitServerRecord.Expense(
                    id = id,
                    updatedAtMs = updatedAtMs,
                    deleted = deleted,
                    title = title,
                    amountPaise = amountPaise,
                    dateMs = dateMs,
                    method = method,
                    payers = payers,
                    parts = parts,
                )
            }
            SplitKinds.PAYMENT -> {
                val fromId = data.string("fromId") ?: if (deleted) "" else return null
                val toId = data.string("toId") ?: if (deleted) "" else return null
                val amountPaise = data.long("amountPaise") ?: if (deleted) 0L else return null
                val dateMs = data.long("dateMs") ?: if (deleted) 0L else return null
                SplitServerRecord.Payment(id, updatedAtMs, deleted, fromId, toId, amountPaise, dateMs)
            }
            else -> null
        }
    }

    private fun longMapToJson(map: Map<String, Long>): JsonObject = JsonObject().apply {
        map.forEach { (key, value) -> addProperty(key, value) }
    }
}

internal fun JsonObject.string(name: String): String? {
    val element = get(name) ?: return null
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) return null
    return element.asString
}

internal fun JsonObject.long(name: String): Long? {
    val element = get(name) ?: return null
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return null
    return element.asString.toLongOrNull()
}

internal fun JsonObject.bool(name: String): Boolean? {
    val element = get(name) ?: return null
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isBoolean) return null
    return element.asBoolean
}

private class BadSplitActivityEvent : Exception()

private fun JsonObject.activityString(name: String): String =
    string(name) ?: throw BadSplitActivityEvent()

private fun JsonObject.activityOptionalString(name: String): String? {
    val element = get(name) ?: return null
    if (element.isJsonNull) return null
    if (element.isJsonPrimitive && element.asJsonPrimitive.isString) return element.asString
    throw BadSplitActivityEvent()
}

private fun JsonObject.activityLong(name: String): Long =
    long(name) ?: throw BadSplitActivityEvent()

private fun JsonObject.activityOptionalLong(name: String): Long? {
    val element = get(name) ?: return null
    if (element.isJsonNull) return null
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) throw BadSplitActivityEvent()
    return element.asString.toLongOrNull() ?: throw BadSplitActivityEvent()
}

private fun JsonObject.activityStringArray(name: String): List<String> {
    val element = get(name) ?: return emptyList()
    if (element.isJsonNull) return emptyList()
    val array = element as? JsonArray ?: throw BadSplitActivityEvent()
    val values = ArrayList<String>(array.size())
    for (item in array) {
        if (!item.isJsonPrimitive || !item.asJsonPrimitive.isString) throw BadSplitActivityEvent()
        values += item.asString
    }
    return values
}

internal fun parseSplitActivityEvent(element: JsonElement): SplitActivityEvent? = runCatching {
    val obj = element as? JsonObject ?: throw BadSplitActivityEvent()
    val seq = obj.activityLong("seq")
    val atMs = obj.activityLong("atMs")
    val action = obj.activityString("action").takeIf { it.isNotBlank() } ?: throw BadSplitActivityEvent()
    val kind = obj.activityString("kind")
    if (kind !in setOf(SplitKinds.GROUP, SplitKinds.MEMBER, SplitKinds.EXPENSE, SplitKinds.PAYMENT)) {
        throw BadSplitActivityEvent()
    }
    val recordId = obj.activityString("recordId").takeIf { it.isNotBlank() } ?: throw BadSplitActivityEvent()
    val actorMemberId = obj.activityOptionalString("actorMemberId")?.takeIf { it.isNotBlank() }
    val data = obj.get("data") as? JsonObject ?: throw BadSplitActivityEvent()
    val base = SplitActivityEvent(
        seq = seq,
        atMs = atMs,
        actorMemberId = actorMemberId,
        action = action,
        kind = kind,
        recordId = recordId,
    )
    when (kind) {
        SplitKinds.GROUP -> base.copy(
            name = data.activityString("name"),
            previousName = data.activityOptionalString("previousName"),
        )
        SplitKinds.MEMBER -> base.copy(
            name = data.activityString("name"),
            previousName = data.activityOptionalString("previousName"),
        )
        SplitKinds.EXPENSE -> base.copy(
            title = data.activityString("title"),
            previousTitle = data.activityOptionalString("previousTitle"),
            amountPaise = data.activityLong("amountPaise"),
            previousAmountPaise = data.activityOptionalLong("previousAmountPaise"),
            memberIds = data.activityStringArray("memberIds"),
            changed = data.activityStringArray("changed"),
        )
        else -> base.copy(
            fromId = data.activityString("fromId"),
            toId = data.activityString("toId"),
            amountPaise = data.activityLong("amountPaise"),
            previousAmountPaise = data.activityOptionalLong("previousAmountPaise"),
            changed = data.activityStringArray("changed"),
        )
    }
}.getOrNull()

private fun JsonObject.longMap(name: String, required: Boolean): Map<String, Long>? {
    val element = get(name) ?: return if (required) null else emptyMap()
    if (element.isJsonNull && !required) return emptyMap()
    val obj = element as? JsonObject ?: return null
    val map = LinkedHashMap<String, Long>(obj.size())
    for ((key, value) in obj.entrySet()) {
        if (!value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) return null
        val number = value.asString.toLongOrNull() ?: return null
        map[key] = number
    }
    return map
}

internal data class SplitHttpResponse(val status: Int, val body: String)

internal fun interface SplitHttp {
    fun execute(method: String, url: String, headers: Map<String, String>, body: String?): SplitHttpResponse
}

internal class UrlConnectionSplitHttp : SplitHttp {
    override fun execute(method: String, url: String, headers: Map<String, String>, body: String?): SplitHttpResponse {
        if (!url.startsWith("https://")) throw IOException("Split API URLs must use HTTPS")
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.instanceFollowRedirects = true
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.useCaches = false
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            if (connection.url.protocol != "https") throw IOException("Split API redirected away from HTTPS")
            val stream: InputStream? = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { readLimited(it) } ?: ""
            return SplitHttpResponse(status, text)
        } finally {
            connection.disconnect()
        }
    }

    private fun readLimited(input: InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_RESPONSE_BYTES) throw IOException("Split API response is too large")
            output.write(buffer, 0, read)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 20_000
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    }
}

interface SplitApiClient {
    suspend fun createAccount(phone: String, pin: String, name: String): SplitApiResult<SplitAccountAuth>
    suspend fun login(phone: String, pin: String): SplitApiResult<SplitAccountAuth>
    suspend fun updateAccount(token: String, name: String?, pin: String?, currentPin: String?): SplitApiResult<Unit>
    suspend fun logout(token: String): SplitApiResult<Unit>
    suspend fun groups(token: String): SplitApiResult<List<String>>
    suspend fun sync(
        token: String,
        groupId: String,
        since: Long,
        changes: List<SplitServerRecord>,
    ): SplitApiResult<SplitSyncResponse>
    suspend fun activity(token: String, groupId: String, since: Long): SplitApiResult<SplitActivityResponse>
    suspend fun createInvite(token: String, groupId: String): SplitApiResult<SplitInvite>
    suspend fun deleteInvite(token: String, groupId: String): SplitApiResult<Unit>
    suspend fun previewInvite(code: String): SplitApiResult<SplitInvitePreview>
    suspend fun joinInvite(
        token: String,
        code: String,
        choice: SplitJoinChoice = SplitJoinChoice(canChoose = true),
    ): SplitApiResult<String>
    suspend fun changes(token: String): SplitApiResult<SplitChanges>
    suspend fun createPhoneInvite(
        token: String,
        groupId: String,
        phone: String,
        memberId: String? = null,
    ): SplitApiResult<Unit>
    suspend fun phoneInvites(token: String): SplitApiResult<List<SplitPhoneInvite>>
    suspend fun acceptPhoneInvite(
        token: String,
        id: String,
        choice: SplitJoinChoice = SplitJoinChoice(canChoose = true),
    ): SplitApiResult<String>
    suspend fun declinePhoneInvite(token: String, id: String): SplitApiResult<Unit>
    suspend fun putPushToken(token: String, fcmToken: String): SplitApiResult<Unit>
    suspend fun deletePushToken(token: String): SplitApiResult<Unit>
}

/** HTTPS client for the split-groups API in `cloudflare/split-api/API.md`; bodies are never logged. */
class SplitApi internal constructor(
    baseUrl: String,
    private val http: SplitHttp,
) : SplitApiClient {
    constructor(baseUrl: String) : this(baseUrl, UrlConnectionSplitHttp())

    private val baseUrl = baseUrl.trimEnd('/')

    init {
        require(this.baseUrl.startsWith("https://")) { "Split API URLs must use HTTPS" }
    }

    override suspend fun createAccount(phone: String, pin: String, name: String): SplitApiResult<SplitAccountAuth> =
        call(
            method = "POST",
            path = "/v1/account",
            body = JsonObject().apply {
                addProperty("phone", phone)
                addProperty("pin", pin)
                addProperty("name", name)
            },
        ) { obj -> parseAuth(obj) }

    override suspend fun login(phone: String, pin: String): SplitApiResult<SplitAccountAuth> =
        call(
            method = "POST",
            path = "/v1/login",
            body = JsonObject().apply {
                addProperty("phone", phone)
                addProperty("pin", pin)
            },
        ) { obj -> parseAuth(obj) }

    override suspend fun updateAccount(
        token: String,
        name: String?,
        pin: String?,
        currentPin: String?,
    ): SplitApiResult<Unit> =
        call(
            method = "PUT",
            path = "/v1/account",
            token = token,
            body = JsonObject().apply {
                if (name != null) addProperty("name", name)
                if (pin != null) addProperty("pin", pin)
                if (currentPin != null) addProperty("currentPin", currentPin)
            },
        ) { Unit }

    override suspend fun logout(token: String): SplitApiResult<Unit> =
        call(method = "POST", path = "/v1/logout", token = token, body = JsonObject()) { Unit }

    override suspend fun groups(token: String): SplitApiResult<List<String>> =
        call(method = "GET", path = "/v1/groups", token = token) { obj ->
            val array = obj.get("groups") as? JsonArray ?: return@call null
            val ids = ArrayList<String>(array.size())
            for (element in array) {
                val id = (element as? JsonObject)?.string("id")?.takeIf { it.isNotBlank() } ?: continue
                ids += id
            }
            ids
        }

    override suspend fun sync(
        token: String,
        groupId: String,
        since: Long,
        changes: List<SplitServerRecord>,
    ): SplitApiResult<SplitSyncResponse> =
        call(
            method = "POST",
            path = "/v1/groups/${pathSegment(groupId)}/sync",
            token = token,
            body = JsonObject().apply {
                addProperty("since", since)
                add("changes", SplitRecordCodec.encode(changes))
            },
        ) { obj ->
            val cursor = obj.long("cursor") ?: return@call null
            val more = obj.bool("more") ?: return@call null
            val array = when (val element = obj.get("changes")) {
                null, is JsonNull -> JsonArray()
                is JsonArray -> element
                else -> return@call null
            }
            SplitSyncResponse(cursor = cursor, changes = SplitRecordCodec.parseChanges(array), more = more)
        }

    override suspend fun activity(
        token: String,
        groupId: String,
        since: Long,
    ): SplitApiResult<SplitActivityResponse> =
        call(
            method = "GET",
            path = "/v1/groups/${pathSegment(groupId)}/activity?since=$since",
            token = token,
        ) { obj ->
            val cursor = obj.long("cursor") ?: return@call null
            val more = obj.bool("more") ?: return@call null
            val array = when (val element = obj.get("events")) {
                null, is JsonNull -> JsonArray()
                is JsonArray -> element
                else -> return@call null
            }
            val events = ArrayList<SplitActivityEvent>(array.size())
            for (element in array) {
                parseSplitActivityEvent(element)?.let { events += it }
            }
            SplitActivityResponse(cursor = cursor, events = events, more = more)
        }

    override suspend fun createInvite(token: String, groupId: String): SplitApiResult<SplitInvite> =
        call(
            method = "POST",
            path = "/v1/groups/${pathSegment(groupId)}/invite",
            token = token,
            body = JsonObject(),
        ) { obj ->
            val code = obj.string("code")?.takeIf { it.isNotBlank() } ?: return@call null
            val url = obj.string("url")?.takeIf { it.isNotBlank() } ?: return@call null
            SplitInvite(code = code, url = url)
        }

    override suspend fun deleteInvite(token: String, groupId: String): SplitApiResult<Unit> =
        call(
            method = "DELETE",
            path = "/v1/groups/${pathSegment(groupId)}/invite",
            token = token,
        ) { Unit }

    override suspend fun previewInvite(code: String): SplitApiResult<SplitInvitePreview> =
        call(method = "GET", path = "/v1/invites/${pathSegment(code)}") { obj ->
            val groupName = obj.string("groupName") ?: return@call null
            val invitedBy = obj.string("invitedBy") ?: return@call null
            val people = when (val element = obj.get("people")) {
                null -> return@call null
                is JsonArray -> element.size()
                else -> if (element.isJsonPrimitive && element.asJsonPrimitive.isNumber) {
                    element.asString.toIntOrNull()
                } else {
                    null
                }
            } ?: return@call null
            SplitInvitePreview(groupName = groupName, invitedBy = invitedBy, people = people)
        }

    override suspend fun joinInvite(
        token: String,
        code: String,
        choice: SplitJoinChoice,
    ): SplitApiResult<String> =
        call(
            method = "POST",
            path = "/v1/invites/${pathSegment(code)}/join",
            token = token,
            body = splitJoinChoiceJson(choice),
        ) { obj ->
            obj.string("groupId")?.takeIf { it.isNotBlank() }
        }

    override suspend fun changes(token: String): SplitApiResult<SplitChanges> =
        call(method = "GET", path = "/v1/changes", token = token) { obj ->
            val array = obj.get("groups") as? JsonArray ?: return@call null
            val groups = ArrayList<SplitChangesGroup>(array.size())
            for (element in array) {
                val group = element as? JsonObject ?: continue
                val id = group.string("id")?.takeIf { it.isNotBlank() } ?: continue
                val seq = group.long("seq") ?: continue
                groups += SplitChangesGroup(id, seq)
            }
            val phoneInvites = obj.long("phoneInvites")?.toInt() ?: 0
            SplitChanges(groups = groups, phoneInvites = phoneInvites)
        }

    override suspend fun createPhoneInvite(
        token: String,
        groupId: String,
        phone: String,
        memberId: String?,
    ): SplitApiResult<Unit> =
        call(
            method = "POST",
            path = "/v1/groups/${pathSegment(groupId)}/phone-invites",
            token = token,
            body = JsonObject().apply {
                addProperty("phone", phone)
                memberId?.let { addProperty("memberId", it) }
            },
        ) { Unit }

    override suspend fun phoneInvites(token: String): SplitApiResult<List<SplitPhoneInvite>> =
        call(method = "GET", path = "/v1/phone-invites", token = token) { obj ->
            val array = obj.get("invites") as? JsonArray ?: return@call null
            val invites = ArrayList<SplitPhoneInvite>(array.size())
            for (element in array) {
                val invite = element as? JsonObject ?: continue
                val id = invite.string("id")?.takeIf { it.isNotBlank() } ?: continue
                val groupName = invite.string("groupName") ?: continue
                val invitedBy = invite.string("invitedBy") ?: continue
                val people = invite.long("people")?.toInt() ?: continue
                val createdAtMs = invite.long("createdAtMs") ?: continue
                invites += SplitPhoneInvite(id, groupName, invitedBy, people, createdAtMs)
            }
            invites
        }

    override suspend fun acceptPhoneInvite(
        token: String,
        id: String,
        choice: SplitJoinChoice,
    ): SplitApiResult<String> =
        call(
            method = "POST",
            path = "/v1/phone-invites/${pathSegment(id)}/accept",
            token = token,
            body = splitJoinChoiceJson(choice),
        ) { obj ->
            obj.string("groupId")?.takeIf { it.isNotBlank() }
        }

    override suspend fun declinePhoneInvite(token: String, id: String): SplitApiResult<Unit> =
        call(
            method = "POST",
            path = "/v1/phone-invites/${pathSegment(id)}/decline",
            token = token,
            body = JsonObject(),
        ) { Unit }

    override suspend fun putPushToken(token: String, fcmToken: String): SplitApiResult<Unit> =
        call(
            method = "PUT",
            path = "/v1/push-token",
            token = token,
            body = JsonObject().apply { addProperty("token", fcmToken) },
        ) { Unit }

    override suspend fun deletePushToken(token: String): SplitApiResult<Unit> =
        call(method = "DELETE", path = "/v1/push-token", token = token) { Unit }

    private suspend fun <T> call(
        method: String,
        path: String,
        token: String? = null,
        body: JsonObject? = null,
        parse: (JsonObject) -> T?,
    ): SplitApiResult<T> = withContext(Dispatchers.IO) {
        val headers = buildMap {
            if (token != null) put("Authorization", "Bearer $token")
            put("Accept", "application/json")
            put("User-Agent", trackUserAgent)
        }
        val response = try {
            http.execute(method, baseUrl + path, headers, body?.toString())
        } catch (_: IOException) {
            return@withContext SplitApiResult.Failure(SplitApiError.Offline)
        } catch (_: IllegalArgumentException) {
            return@withContext SplitApiResult.Failure(SplitApiError.Offline)
        } catch (_: SecurityException) {
            return@withContext SplitApiResult.Failure(SplitApiError.Offline)
        }
        if (response.status in 200..299) {
            val root = if (response.body.isBlank()) {
                JsonObject()
            } else {
                runCatching { JsonParser.parseString(response.body) }
                    .getOrNull()
                    ?.takeIf { it.isJsonObject }
                    ?.asJsonObject
                    ?: JsonObject()
            }
            val value = runCatching { parse(root) }.getOrNull()
            if (value != null) {
                SplitApiResult.Ok(value)
            } else {
                SplitApiResult.Failure(SplitApiError.Server(response.status))
            }
        } else {
            failure(response.status, response.body)
        }
    }

    private fun parseAuth(obj: JsonObject): SplitAccountAuth? {
        val token = obj.string("token")?.takeIf { it.isNotBlank() } ?: return null
        val userId = obj.string("userId")?.takeIf { it.isNotBlank() } ?: return null
        val name = obj.string("name") ?: return null
        return SplitAccountAuth(token = token, userId = userId, name = name)
    }

    private fun failure(status: Int, body: String): SplitApiResult.Failure {
        val obj = runCatching { JsonParser.parseString(body) }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
        val code = obj?.string("error")
        if (status == 409 && code == "choose_member") {
            return SplitApiResult.Failure(SplitApiError.ChooseMember(parseSplitJoinCandidates(obj)))
        }
        val retryAfterSec = obj?.long("retryAfterSec")
        return SplitApiResult.Failure(splitApiErrorFor(status, code, retryAfterSec))
    }

    private fun pathSegment(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
}
