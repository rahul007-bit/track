package app.track.core.parser

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale

data class GmailAccountState(
    val email: String,
    val historyId: String? = null,
    val lastCheckMs: Long = 0L,
    val lastError: String? = null,
    val needsReconnect: Boolean = false,
    val reconnectNotified: Boolean = false,
    val skippedSender: Int = 0,
    val skippedAuth: Int = 0,
    val lastSearchEpochDay: Long? = null,
    /** Sender-set signature this account last completed a fetch for; per account so one account cannot skip another's 30-day search. */
    val senderSignature: String? = null,
)

data class GmailSuggestionState(
    val key: String,
    val label: String,
    val count: Int = 1,
    val lastSeenMs: Long = 0L,
)

/** Everything Gmail reading keeps on the phone. Access tokens are never part of this state. */
data class GmailPrefsState(
    val accounts: List<GmailAccountState> = emptyList(),
    val userSenders: List<MailSender> = emptyList(),
    val disabledSenderKeys: Set<String> = emptySet(),
    val suggestionsEnabled: Boolean = false,
    val suggestions: List<GmailSuggestionState> = emptyList(),
    val dismissedSuggestions: Set<String> = emptySet(),
    val processedMessageIds: List<String> = emptyList(),
    val lastResumeRequestMs: Long = 0L,
    val lastSuggestionCheckMs: Long = 0L,
)

object GmailStateCodec {
    const val MAX_PROCESSED_IDS = 2000

    fun encode(state: GmailPrefsState): String = JsonObject().apply {
        add("accounts", JsonArray().apply {
            state.accounts.forEach { account ->
                add(JsonObject().apply {
                    addProperty("email", account.email)
                    account.historyId?.let { addProperty("historyId", it) }
                    addProperty("lastCheckMs", account.lastCheckMs)
                    account.lastError?.let { addProperty("lastError", it) }
                    addProperty("needsReconnect", account.needsReconnect)
                    addProperty("reconnectNotified", account.reconnectNotified)
                    addProperty("skippedSender", account.skippedSender)
                    addProperty("skippedAuth", account.skippedAuth)
                    account.lastSearchEpochDay?.let { addProperty("lastSearchEpochDay", it) }
                    account.senderSignature?.let { addProperty("senderSignature", it) }
                })
            }
        })
        add("userSenders", JsonArray().apply {
            state.userSenders.forEach { sender ->
                add(JsonObject().apply {
                    addProperty("key", sender.key)
                    addProperty("label", sender.label)
                    sender.entry?.let { addProperty("entry", it) }
                    add("domains", stringArray(sender.domains))
                    add("addresses", stringArray(sender.addresses))
                })
            }
        })
        add("disabledSenderKeys", stringArray(state.disabledSenderKeys.sorted()))
        addProperty("suggestionsEnabled", state.suggestionsEnabled)
        add("suggestions", JsonArray().apply {
            state.suggestions.forEach { suggestion ->
                add(JsonObject().apply {
                    addProperty("key", suggestion.key)
                    addProperty("label", suggestion.label)
                    addProperty("count", suggestion.count)
                    addProperty("lastSeenMs", suggestion.lastSeenMs)
                })
            }
        })
        add("dismissedSuggestions", stringArray(state.dismissedSuggestions.sorted()))
        add("processedMessageIds", stringArray(state.processedMessageIds))
        addProperty("lastResumeRequestMs", state.lastResumeRequestMs)
        addProperty("lastSuggestionCheckMs", state.lastSuggestionCheckMs)
    }.toString()

    fun decode(json: String?): GmailPrefsState {
        if (json.isNullOrBlank()) return GmailPrefsState()
        return runCatching {
            val obj = JsonParser.parseString(json).asJsonObject
            val accounts = obj.getAsJsonArray("accounts")?.mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                val email = item.string("email")?.trim()?.lowercase(Locale.ENGLISH)
                    ?.takeIf { it.contains('@') } ?: return@mapNotNull null
                GmailAccountState(
                    email = email,
                    historyId = item.string("historyId"),
                    lastCheckMs = item.long("lastCheckMs") ?: 0L,
                    lastError = item.string("lastError"),
                    needsReconnect = item.bool("needsReconnect") ?: false,
                    reconnectNotified = item.bool("reconnectNotified") ?: false,
                    skippedSender = item.long("skippedSender")?.toInt() ?: 0,
                    skippedAuth = item.long("skippedAuth")?.toInt() ?: 0,
                    lastSearchEpochDay = item.long("lastSearchEpochDay"),
                    senderSignature = item.string("senderSignature"),
                )
            }.orEmpty()
            val userSenders = obj.getAsJsonArray("userSenders")?.mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                val key = item.string("key")?.trim().orEmpty()
                if (!key.startsWith("user:")) return@mapNotNull null
                MailSender(
                    key = key,
                    label = item.string("label") ?: key.removePrefix("user:"),
                    entry = item.string("entry"),
                    domains = item.stringList("domains"),
                    addresses = item.stringList("addresses"),
                )
            }.orEmpty()
            GmailPrefsState(
                accounts = accounts,
                userSenders = userSenders,
                disabledSenderKeys = obj.stringSet("disabledSenderKeys"),
                suggestionsEnabled = obj.bool("suggestionsEnabled") ?: false,
                suggestions = obj.getAsJsonArray("suggestions")?.mapNotNull { element ->
                    val item = element as? JsonObject ?: return@mapNotNull null
                    val key = item.string("key")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    GmailSuggestionState(
                        key = key,
                        label = item.string("label") ?: key,
                        count = item.long("count")?.toInt() ?: 1,
                        lastSeenMs = item.long("lastSeenMs") ?: 0L,
                    )
                }.orEmpty(),
                dismissedSuggestions = obj.stringSet("dismissedSuggestions"),
                processedMessageIds = obj.stringList("processedMessageIds").takeLast(MAX_PROCESSED_IDS),
                lastResumeRequestMs = obj.long("lastResumeRequestMs") ?: 0L,
                lastSuggestionCheckMs = obj.long("lastSuggestionCheckMs") ?: 0L,
            )
        }.getOrDefault(GmailPrefsState())
    }

    fun withAccount(state: GmailPrefsState, account: GmailAccountState): GmailPrefsState {
        val normalized = account.copy(email = account.email.trim().lowercase(Locale.ENGLISH))
        val existingIndex = state.accounts.indexOfFirst { it.email.equals(normalized.email, ignoreCase = true) }
        val accounts = if (existingIndex >= 0) {
            state.accounts.toMutableList().also { it[existingIndex] = normalized }
        } else {
            state.accounts + normalized
        }
        return state.copy(accounts = accounts)
    }

    fun updateAccount(
        state: GmailPrefsState,
        email: String,
        transform: (GmailAccountState) -> GmailAccountState,
    ): GmailPrefsState {
        val key = email.trim().lowercase(Locale.ENGLISH)
        return state.copy(
            accounts = state.accounts.map { if (it.email == key) transform(it) else it },
        )
    }

    /**
     * Disconnect removes that account's connection state but keeps the bounded processed
     * message-id list so reconnecting does not ingest the same Gmail message twice.
     */
    fun withoutAccount(state: GmailPrefsState, email: String): GmailPrefsState {
        val key = email.trim().lowercase(Locale.ENGLISH)
        val remaining = state.accounts.filterNot { it.email == key }
        return state.copy(
            accounts = remaining,
            processedMessageIds = if (remaining.isEmpty()) emptyList() else state.processedMessageIds,
        )
    }

    fun rememberProcessed(state: GmailPrefsState, newIds: Collection<String>): GmailPrefsState {
        if (newIds.isEmpty()) return state
        val combined = (state.processedMessageIds + newIds).filter { it.isNotBlank() }.distinct()
        val bounded = if (combined.size > MAX_PROCESSED_IDS) {
            combined.takeLast(MAX_PROCESSED_IDS)
        } else {
            combined
        }
        return state.copy(processedMessageIds = bounded)
    }

    private fun stringArray(values: Collection<String>): JsonArray = JsonArray().apply {
        values.forEach { add(it) }
    }

    private fun JsonObject.string(name: String): String? {
        val element = get(name) ?: return null
        if (!element.isJsonPrimitive) return null
        return runCatching { element.asString }.getOrNull()
    }

    private fun JsonObject.long(name: String): Long? {
        val element = get(name) ?: return null
        if (!element.isJsonPrimitive) return null
        return runCatching { element.asString.toLongOrNull() }.getOrNull()
    }

    private fun JsonObject.bool(name: String): Boolean? {
        val element = get(name) ?: return null
        if (!element.isJsonPrimitive) return null
        return runCatching { element.asBoolean }.getOrNull()
    }

    private fun JsonObject.stringList(name: String): List<String> {
        val array = getAsJsonArray(name) ?: return emptyList()
        return array.mapNotNull { element ->
            if (!element.isJsonPrimitive) null else runCatching { element.asString }.getOrNull()
        }
    }

    private fun JsonObject.stringSet(name: String): Set<String> = stringList(name).toSet()

    private fun JsonObject.getAsJsonArray(name: String): JsonArray? = get(name) as? JsonArray
}
