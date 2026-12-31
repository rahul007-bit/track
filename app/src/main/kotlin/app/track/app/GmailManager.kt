package app.track.app

import app.track.core.parser.GmailAccountState
import app.track.core.parser.GmailStateCodec
import app.track.core.parser.MailFrom
import app.track.core.parser.MailSender
import app.track.core.parser.MailSenderRule
import app.track.core.parser.MailSenders
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

data class GmailConnectResult(
    val email: String,
    val isNew: Boolean,
    val reconnected: Boolean,
)

class GmailManager(
    val store: GmailStore,
    private val tokens: GmailTokenSource,
    private val api: GmailApiClient,
    private val rulesSenders: () -> List<MailSenderRule>?,
    private val ingest: suspend (MailSender, MailFrom, String, String, Long, String) -> IngestResult,
    private val onReconnectNeeded: (String) -> Unit,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()
    private val fetchMutex = Mutex()

    suspend fun runFetch(manual: Boolean): GmailRunReport = fetchMutex.withLock {
        _checking.value = true
        try {
            GmailFetcher(
                store = store,
                tokens = tokens,
                api = api,
                rulesSenders = rulesSenders,
                ingest = ingest,
                onReconnectNeeded = onReconnectNeeded,
                nowMs = nowMs,
            ).run(manual)
        } finally {
            _checking.value = false
        }
    }

    /**
     * Gets the account address from users/me/profile; the token itself is never stored.
     * Does not wait for a running check, which can take a minute.
     */
    suspend fun connectWithToken(token: String): GmailConnectResult {
        val profile = try {
            api.profile(token)
        } catch (_: IOException) {
            throw GmailFetchException("Offline. Check your connection")
        } catch (_: GmailHttpException) {
            throw GmailFetchException("Couldn't connect Gmail. Try again.")
        } catch (_: GmailFetchException) {
            throw GmailFetchException("Couldn't connect Gmail. Try again.")
        }
        val email = profile.emailAddress.trim().lowercase()
        val existing = store.current.accounts.firstOrNull { it.email == email }
        val wasReconnect = existing?.needsReconnect == true
        val account = GmailAccountState(
            email = email,
            historyId = null,
            lastCheckMs = existing?.lastCheckMs ?: 0L,
            lastError = null,
            needsReconnect = false,
            reconnectNotified = false,
            skippedSender = existing?.skippedSender ?: 0,
            skippedAuth = existing?.skippedAuth ?: 0,
            lastSearchEpochDay = existing?.lastSearchEpochDay,
        )
        store.update { GmailStateCodec.withAccount(it, account) }
        return GmailConnectResult(
            email = email,
            isNew = existing == null,
            reconnected = wasReconnect,
        )
    }

    /** Revokes Google access (best effort) and removes this account's local state. */
    suspend fun disconnect(email: String): Boolean {
        store.update { GmailStateCodec.withoutAccount(it, email) }
        return tokens.revoke(email)
    }

    fun senderDirectory(): List<MailSender> = MailSenders.resolve(
        rulesSenders(),
        store.current.userSenders,
        store.current.disabledSenderKeys,
    )
}
