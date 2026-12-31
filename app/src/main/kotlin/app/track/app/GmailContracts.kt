package app.track.app

import app.track.core.parser.GmailBackoff
import app.track.core.parser.GmailHistory
import app.track.core.parser.GmailMessageList
import app.track.core.parser.GmailPrefsState
import app.track.core.parser.GmailProfile
import app.track.core.parser.GmailStateCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

const val GMAIL_SCOPE = "https://www.googleapis.com/auth/gmail.readonly"
const val GMAIL_GOOGLE_ACCOUNT_TYPE = "com.google"

sealed interface GmailTokenResult {
    data class Token(val accessToken: String) : GmailTokenResult
    data object ConsentNeeded : GmailTokenResult
    data class Failure(val message: String, val offline: Boolean = false) : GmailTokenResult
}

interface GmailTokenSource {
    suspend fun silentToken(email: String): GmailTokenResult
    suspend fun revoke(email: String): Boolean
    /** Removes a stale silently cached token from Google Play services before asking again. */
    suspend fun clearToken(token: String)
}

interface GmailApiClient {
    suspend fun profile(token: String): GmailProfile
    suspend fun listMessages(token: String, query: String, pageToken: String?): GmailMessageList
    suspend fun history(token: String, startHistoryId: String, pageToken: String?): GmailHistory
    suspend fun getMetadata(token: String, messageId: String, headers: List<String>): String
    suspend fun getFull(token: String, messageId: String): String
}

interface GmailStateBackend {
    fun load(): String?
    fun save(json: String)
}

class GmailHttpException(val status: Int, val retryAfterSec: Long? = null, val reason: String? = null) :
    Exception("Gmail HTTP $status") {
    /** A cached token can be stale (401) or briefly lack the scope (403) right after another account connects. */
    val isTokenProblem: Boolean get() = status == 401 || (status == 403 && !GmailBackoff.isRateLimit(status, reason))
}

class GmailFetchException(message: String, val retryable: Boolean = false) : Exception(message)

data class GmailRunReport(
    val accountsChecked: Int = 0,
    val newTransactions: Int = 0,
    val messagesRead: Int = 0,
    val errors: List<String> = emptyList(),
    val retryNeeded: Boolean = false,
    val offline: Boolean = false,
    val noSenders: Boolean = false,
    val reconnectNeeded: Boolean = false,
) {
    fun manualMessage(): String = when {
        noSenders -> "Switch on at least one sender first"
        reconnectNeeded && accountsChecked == 0 -> "Reconnect Gmail in Settings"
        offline && accountsChecked == 0 -> "Offline. Check your connection"
        errors.isNotEmpty() && accountsChecked == 0 -> "Couldn't check Gmail. Try again"
        newTransactions == 1 -> "1 new payment from Gmail"
        newTransactions > 1 -> "$newTransactions new payments from Gmail"
        else -> "Gmail checked. Nothing new"
    }
}

class GmailStore(private val backend: GmailStateBackend) {
    private val lock = Any()
    private val _state = MutableStateFlow(GmailStateCodec.decode(backend.load()))
    val state: StateFlow<GmailPrefsState> get() = _state.asStateFlow()

    val current: GmailPrefsState get() = _state.value

    fun update(transform: (GmailPrefsState) -> GmailPrefsState): GmailPrefsState {
        synchronized(lock) {
            val updated = transform(_state.value)
            if (updated != _state.value) {
                _state.value = updated
                backend.save(GmailStateCodec.encode(updated))
            }
            return updated
        }
    }

    fun replace(state: GmailPrefsState) {
        synchronized(lock) {
            if (state != _state.value) {
                _state.value = state
                backend.save(GmailStateCodec.encode(state))
            }
        }
    }

    fun markResumeRequest(nowMs: Long) {
        update { it.copy(lastResumeRequestMs = nowMs) }
    }

    fun hasConnectedAccount(): Boolean = current.accounts.any { !it.needsReconnect }
    fun hasAnyAccount(): Boolean = current.accounts.isNotEmpty()
}
