package app.track.app

import app.track.core.parser.GmailAccountState
import app.track.core.parser.GmailBackoff
import app.track.core.parser.GmailJson
import app.track.core.parser.GmailQuery
import app.track.core.parser.GmailStateCodec
import app.track.core.parser.GmailSuggestionFilter
import app.track.core.parser.GmailSuggestionState
import app.track.core.parser.GmailSync
import app.track.core.parser.GmailSyncMode
import app.track.core.parser.GmailThrottle
import app.track.core.parser.MailAuth
import app.track.core.parser.MailAuthResult
import app.track.core.parser.MailFrom
import app.track.core.parser.MailSender
import app.track.core.parser.MailSenderRule
import app.track.core.parser.MailSenders
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

/**
 * Runs one Gmail fetch pass over connected accounts. Tokens are local values for this
 * pass only; nothing token-related is ever written to [store].
 */
class GmailFetcher(
    private val store: GmailStore,
    private val tokens: GmailTokenSource,
    private val api: GmailApiClient,
    private val rulesSenders: () -> List<MailSenderRule>?,
    private val ingest: suspend (MailSender, MailFrom, String, String, Long, String) -> IngestResult,
    private val onReconnectNeeded: (String) -> Unit = {},
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val zone: ZoneId = ZoneId.systemDefault(),
) {

    private data class AccountFetchResult(
        val newTransactions: Int,
        val messagesRead: Int,
    )

    suspend fun run(manual: Boolean = false): GmailRunReport {
        val now = nowMs()
        val initial = store.current
        val allSenders = MailSenders.resolve(
            rulesSenders(),
            initial.userSenders,
            initial.disabledSenderKeys,
        )
        val active = allSenders.filter { it.key !in initial.disabledSenderKeys }
        val activeSignature = MailSenders.signature(active)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()

        var newTransactions = 0
        var messagesRead = 0
        var accountsChecked = 0
        var retryNeeded = false
        var offline = false
        var reconnectNeeded = false
        val errors = ArrayList<String>()
        var suggestionToken: String? = null
        var suggestionOwner: String? = null

        val markReconnect: (String) -> Unit = { email ->
            val previous = store.current.accounts.firstOrNull { it.email == email }?.reconnectNotified ?: false
            markNeedsReconnect(email)
            if (GmailThrottle.shouldNotifyReconnect(true, previous)) onReconnectNeeded(email)
            errors += "Reconnect $email"
            reconnectNeeded = true
        }
        val recordError: (String, String, Boolean, Boolean) -> Unit = { email, message, isOffline, isRetry ->
            setAccountError(email, message)
            errors += message
            if (isOffline) offline = true
            if (isRetry) retryNeeded = true
        }

        for (snapshot in initial.accounts) {
            val account = store.current.accounts.firstOrNull { it.email == snapshot.email } ?: continue
            if (account.needsReconnect) {
                reconnectNeeded = true
                continue
            }
            when (val tokenResult = tokens.silentToken(account.email)) {
                is GmailTokenResult.ConsentNeeded -> markReconnect(account.email)

                is GmailTokenResult.Failure -> recordError(
                    account.email,
                    tokenResult.message,
                    tokenResult.offline,
                    true,
                )

                is GmailTokenResult.Token -> {
                    if (suggestionToken == null) {
                        suggestionToken = tokenResult.accessToken
                        suggestionOwner = account.email
                    }
                    if (active.isEmpty()) continue
                    var token = tokenResult.accessToken
                    var refreshed = false
                    while (true) {
                        try {
                            val result = fetchAccount(
                                account = account,
                                token = token,
                                active = active,
                                activeSignature = activeSignature,
                                todayEpochDay = today,
                                nowMs = now,
                            )
                            newTransactions += result.newTransactions
                            messagesRead += result.messagesRead
                            accountsChecked++
                            break
                        } catch (e: GmailHttpException) {
                            if (e.isTokenProblem && !refreshed) {
                                refreshed = true
                                runCatching { tokens.clearToken(token) }
                                when (val again = tokens.silentToken(account.email)) {
                                    is GmailTokenResult.Token -> {
                                        token = again.accessToken
                                        continue
                                    }
                                    is GmailTokenResult.ConsentNeeded -> {
                                        markReconnect(account.email)
                                        break
                                    }
                                    is GmailTokenResult.Failure -> {
                                        recordError(account.email, again.message, again.offline, true)
                                        break
                                    }
                                }
                            }
                            if (e.status == 401 || (e.isTokenProblem && account.lastError != null)) {
                                markReconnect(account.email)
                                break
                            }
                            if (e.isTokenProblem) {
                                recordError(account.email, "Google refused for now. Will try again.", false, true)
                                break
                            }
                            val retryable = GmailBackoff.shouldRetryStatus(e.status, e.reason)
                            val message = if (retryable) {
                                "Google is busy. Will try again."
                            } else {
                                "Couldn't check Gmail. Try again."
                            }
                            recordError(account.email, message, false, retryable)
                            break
                        } catch (_: IOException) {
                            recordError(account.email, "Offline. Will try again.", true, true)
                            break
                        } catch (e: GmailFetchException) {
                            recordError(
                                account.email,
                                e.message ?: "Couldn't check Gmail. Try again.",
                                false,
                                e.retryable,
                            )
                            break
                        }
                    }
                }
            }
        }

        val latest = store.current
        val owner = suggestionOwner
        val initialSuggestionToken = suggestionToken
        if (owner != null && initialSuggestionToken != null &&
            GmailThrottle.shouldRunSuggestions(
                enabled = latest.suggestionsEnabled,
                lastCheckMs = latest.lastSuggestionCheckMs,
                nowMs = now,
            )
        ) {
            var currentToken: String = initialSuggestionToken
            var refreshed = false
            while (true) {
                try {
                    runSuggestions(currentToken, allSenders, today, now)
                    break
                } catch (e: GmailHttpException) {
                    if (e.isTokenProblem && !refreshed) {
                        refreshed = true
                        runCatching { tokens.clearToken(currentToken) }
                        when (val again = tokens.silentToken(owner)) {
                            is GmailTokenResult.Token -> {
                                currentToken = again.accessToken
                                continue
                            }
                            is GmailTokenResult.ConsentNeeded -> {
                                markReconnect(owner)
                                break
                            }
                            is GmailTokenResult.Failure -> {
                                recordError(owner, again.message, again.offline, true)
                                break
                            }
                        }
                    }
                    if (e.status == 401) {
                        markReconnect(owner)
                        break
                    }
                    break
                } catch (_: IOException) {
                    break
                } catch (_: GmailFetchException) {
                    break
                }
            }
        }

        if (store.current.accounts.any { it.needsReconnect }) reconnectNeeded = true
        return GmailRunReport(
            accountsChecked = accountsChecked,
            newTransactions = newTransactions,
            messagesRead = messagesRead,
            errors = errors,
            retryNeeded = retryNeeded,
            offline = offline,
            noSenders = active.isEmpty(),
            reconnectNeeded = reconnectNeeded,
        )
    }

    private suspend fun fetchAccount(
        account: GmailAccountState,
        token: String,
        active: List<MailSender>,
        activeSignature: String,
        todayEpochDay: Long,
        nowMs: Long,
    ): AccountFetchResult {
        val stateAtStart = store.current
        val plan = GmailSync.plan(
            historyId = account.historyId,
            activeSenderSignature = activeSignature,
            lastSenderSignature = account.senderSignature,
            lastSearchEpochDay = account.lastSearchEpochDay,
            todayEpochDay = todayEpochDay,
        )
        var latestHistoryId = account.historyId
        val ids = LinkedHashSet<String>()

        when (plan.mode) {
            GmailSyncMode.HISTORY -> {
                var pageToken: String? = null
                var anyAdded = false
                var historyIdFromResponse: String? = null
                var expired = false
                var pages = 0
                try {
                    while (pages++ < MAX_HISTORY_PAGES) {
                        val page = api.history(token, plan.historyId!!, pageToken)
                        if (page.messageIds.isNotEmpty()) anyAdded = true
                        page.historyId?.let { historyIdFromResponse = it.toString() }
                        pageToken = page.nextPageToken ?: break
                    }
                } catch (e: GmailHttpException) {
                    if (e.status == 404) expired = true else throw e
                }
                if (expired) {
                    val profile = api.profile(token)
                    requireSameAccount(profile.emailAddress, account.email)
                    latestHistoryId = profile.historyId?.toString() ?: account.historyId
                    collectSenderSearch(
                        token = token,
                        senders = active,
                        afterEpochDay = GmailSync.afterHistoryExpired(account.lastSearchEpochDay, todayEpochDay),
                        out = ids,
                    )
                } else {
                    latestHistoryId = historyIdFromResponse ?: account.historyId
                    if (anyAdded) {
                        collectSenderSearch(
                            token = token,
                            senders = active,
                            afterEpochDay = GmailSync.afterIncrementalSearch(account.lastSearchEpochDay, todayEpochDay),
                            out = ids,
                        )
                    }
                }
            }

            GmailSyncMode.FULL_30_DAYS -> {
                val profile = api.profile(token)
                requireSameAccount(profile.emailAddress, account.email)
                latestHistoryId = profile.historyId?.toString() ?: account.historyId
                collectSenderSearch(token, active, plan.afterEpochDay, ids)
            }

            GmailSyncMode.DATE_SEARCH -> collectSenderSearch(token, active, plan.afterEpochDay, ids)
        }

        var skippedSender = 0
        var skippedAuth = 0
        var newTransactions = 0
        var messagesRead = 0
        val processed = stateAtStart.processedMessageIds.toHashSet()
        val newlyProcessed = ArrayList<String>()

        for (id in ids) {
            if (store.current.accounts.none { it.email == account.email }) return AccountFetchResult(newTransactions, messagesRead)
            if (!processed.add(id)) continue
            val meta = GmailJson.parseMetadata(
                api.getMetadata(token, id, listOf("From", "Authentication-Results")),
            )
            if (meta == null) {
                newlyProcessed += id
                continue
            }
            val sender = MailSenders.matchingSender(meta.fromHeader, active)
            if (sender == null) {
                // Not remembered, so it is read if its sender is added later.
                skippedSender++
                continue
            }
            if (MailAuth.check(meta.fromHeader, meta.authenticationResults) !is MailAuthResult.Passed) {
                skippedAuth++
                newlyProcessed += id
                continue
            }
            val mail = GmailJson.parseFull(api.getFull(token, id))
            if (mail == null) {
                newlyProcessed += id
                continue
            }
            val from = MailSenders.parseFrom(meta.fromHeader)
            if (from == null) {
                skippedSender++
                newlyProcessed += id
                continue
            }
            val body = GmailJson.composeStoredBody(
                subject = mail.subject,
                bodyText = mail.bodyText,
                maxChars = GmailJson.MAX_STORED_CHARS,
            ).trim()
            if (body.isEmpty()) {
                newlyProcessed += id
                continue
            }
            val timeMs = mail.internalDateMs.takeIf { it > 0L }
                ?: meta.internalDateMs.takeIf { it > 0L }
                ?: nowMs
            val title = from.displayName.ifEmpty { sender.label }
            val result = ingest(sender, from, title, body, timeMs, id)
            newlyProcessed += id
            messagesRead++
            if (result == IngestResult.TRANSACTION_NEW) newTransactions++
        }

        store.update { live ->
            var next = GmailStateCodec.rememberProcessed(live, newlyProcessed)
            next = GmailStateCodec.updateAccount(next, account.email) { current ->
                current.copy(
                    historyId = latestHistoryId,
                    lastCheckMs = nowMs,
                    lastError = null,
                    needsReconnect = false,
                    reconnectNotified = false,
                    skippedSender = current.skippedSender + skippedSender,
                    skippedAuth = current.skippedAuth + skippedAuth,
                    lastSearchEpochDay = todayEpochDay,
                    senderSignature = activeSignature,
                )
            }
            next
        }
        return AccountFetchResult(newTransactions, messagesRead)
    }

    private suspend fun collectSenderSearch(
        token: String,
        senders: List<MailSender>,
        afterEpochDay: Long,
        out: MutableSet<String>,
    ) {
        val queries = GmailQuery.fromSenders(senders, afterEpochDay)
        for (query in queries) {
            var pageToken: String? = null
            var pages = 0
            while (pages++ < MAX_LIST_PAGES) {
                val page = api.listMessages(token, query, pageToken)
                out += page.ids
                pageToken = page.nextPageToken ?: break
            }
        }
    }

    private suspend fun runSuggestions(
        token: String,
        allSenders: List<MailSender>,
        todayEpochDay: Long,
        nowMs: Long,
    ) {
        val state = store.current
        val query = GmailQuery.suggestionQuery(todayEpochDay - GmailThrottle.SUGGESTION_DAYS)
        val ids = LinkedHashSet<String>()
        var pageToken: String? = null
        var pages = 0
        while (pages++ < MAX_SUGGESTION_PAGES && ids.size < MAX_SUGGESTION_MESSAGES) {
            val page = api.listMessages(token, query, pageToken)
            ids += page.ids
            pageToken = page.nextPageToken ?: break
        }
        val incoming = ArrayList<GmailSuggestionState>()
        for (id in ids.take(MAX_SUGGESTION_MESSAGES)) {
            val meta = GmailJson.parseMetadata(api.getMetadata(token, id, listOf("From", "Subject"))) ?: continue
            GmailSuggestionFilter.suggestionFor(
                fromHeader = meta.fromHeader,
                subject = meta.subject,
                existingSenders = allSenders,
                dismissedKeys = state.dismissedSuggestions,
            )?.let { incoming += it }
        }
        store.update { live ->
            if (!live.suggestionsEnabled) return@update live
            live.copy(
                suggestions = GmailSuggestionFilter.merge(live.suggestions, incoming, nowMs),
                lastSuggestionCheckMs = nowMs,
            )
        }
    }

    private fun requireSameAccount(profileEmail: String, expectedEmail: String) {
        if (!profileEmail.equals(expectedEmail, ignoreCase = true)) {
            throw GmailFetchException("Gmail signed in to a different account. Reconnect.")
        }
    }

    private fun markNeedsReconnect(email: String) {
        store.update { state ->
            GmailStateCodec.updateAccount(state, email) { account ->
                account.copy(
                    needsReconnect = true,
                    lastError = "Needs reconnect",
                    reconnectNotified = true,
                )
            }
        }
    }

    private fun setAccountError(email: String, message: String) {
        store.update { state ->
            GmailStateCodec.updateAccount(state, email) { it.copy(lastError = message) }
        }
    }

    private companion object {
        const val MAX_HISTORY_PAGES = 20
        const val MAX_LIST_PAGES = 20
        const val MAX_SUGGESTION_PAGES = 2
        const val MAX_SUGGESTION_MESSAGES = 60
    }
}
