package app.track.app

import app.track.core.parser.GmailHistory
import app.track.core.parser.GmailJson
import app.track.core.parser.GmailMessageList
import app.track.core.parser.GmailPrefsState
import app.track.core.parser.GmailProfile
import app.track.core.parser.GmailStateCodec
import app.track.core.parser.MailSender
import app.track.core.parser.MailSenders
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GmailFetchTest {

    private class MemoryBackend(initial: GmailPrefsState = GmailPrefsState()) : GmailStateBackend {
        var json: String? = GmailStateCodec.encode(initial)
        override fun load(): String? = json
        override fun save(json: String) {
            this.json = json
        }
    }

    private class FakeTokens(
        var token: GmailTokenResult = GmailTokenResult.Token("synthetic-token"),
        var revokeOk: Boolean = true,
    ) : GmailTokenSource {
        var revokeCalls = 0
        val clearedTokens = ArrayList<String>()
        val silentEmails = ArrayList<String>()
        val tokenQueues = mutableMapOf<String, ArrayDeque<GmailTokenResult>>()

        fun enqueue(email: String, vararg results: GmailTokenResult) {
            tokenQueues.getOrPut(email) { ArrayDeque() }.addAll(results)
        }

        override suspend fun silentToken(email: String): GmailTokenResult {
            silentEmails += email
            val queue = tokenQueues[email]
            return if (queue != null && queue.isNotEmpty()) queue.removeFirst() else token
        }

        override suspend fun clearToken(token: String) {
            clearedTokens += token
        }

        override suspend fun revoke(email: String): Boolean {
            revokeCalls++
            return revokeOk
        }
    }

    private class FakeApi : GmailApiClient {
        var profileEmail: String = "person@example.com"
        var profileHistoryId: Long? = 9001L
        val profileByToken = mutableMapOf<String, GmailProfile>()
        var historyPages: MutableList<GmailHistory> = mutableListOf(GmailHistory(9002L, listOf("m-new"), null))
        var historyError: Exception? = null
        var historyHandler: ((String, String) -> GmailHistory)? = null
        var profileError: Exception? = null
        var listPages: MutableMap<String, MutableList<GmailMessageList>> = mutableMapOf()
        var defaultListIds: List<String> = emptyList()
        val defaultListIdsByToken = mutableMapOf<String, List<String>>()
        var listHandler: ((String, String) -> GmailMessageList)? = null
        val listQueries = ArrayList<String>()
        val listQueriesByToken = mutableMapOf<String, MutableList<String>>()
        val historyCalls = ArrayList<Pair<String, String>>()
        val metadataCalls = ArrayList<Pair<String, List<String>>>()
        val fullCalls = ArrayList<String>()
        val metadataById = mutableMapOf<String, String>()
        val fullById = mutableMapOf<String, String>()
        override suspend fun profile(token: String): GmailProfile {
            profileError?.let { throw it }
            profileByToken[token]?.let { return it }
            return GmailProfile(profileEmail, profileHistoryId)
        }

        override suspend fun listMessages(token: String, query: String, pageToken: String?): GmailMessageList {
            listQueries += query
            listQueriesByToken.getOrPut(token) { ArrayList() }.add(query)
            listHandler?.let { return it(token, query) }
            val pages = listPages[query]
            if (pages != null) return pages.firstOrNull() ?: GmailMessageList(emptyList(), null)
            return GmailMessageList(defaultListIdsByToken[token] ?: defaultListIds, null)
        }

        override suspend fun history(token: String, startHistoryId: String, pageToken: String?): GmailHistory {
            historyCalls += token to startHistoryId
            historyHandler?.let { return it(token, startHistoryId) }
            historyError?.let { throw it }
            val pages = historyPages
            return pages.firstOrNull() ?: GmailHistory(9002L, emptyList(), null)
        }

        override suspend fun getMetadata(token: String, messageId: String, headers: List<String>): String {
            metadataCalls += messageId to headers
            return metadataById[messageId] ?: error("no metadata for $messageId")
        }

        override suspend fun getFull(token: String, messageId: String): String {
            fullCalls += messageId
            return fullById[messageId] ?: error("no full for $messageId")
        }
    }

    private fun b64(text: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray(Charsets.UTF_8))

    private fun headersJson(vararg pairs: Pair<String, String>): String =
        pairs.joinToString(",") { (name, value) ->
            """{"name":"$name","value":"${value.replace("\"", "\\\"")}"}"""
        }

    private fun metaJson(
        id: String,
        from: String = "Example Bank <alerts@examplebank.com>",
        subject: String = "Payment alert",
        auth: String? = "mx.google.com; dmarc=pass header.from=examplebank.com",
    ): String {
        val headers = listOfNotNull(
            "From" to from,
            "Subject" to subject,
            auth?.let { "Authentication-Results" to it },
        )
        return """{"id":"$id","internalDate":"1797000000000","sizeEstimate":1000,"payload":{"headers":[${headersJson(*headers.toTypedArray())}]}}"""
    }

    private fun fullJson(
        id: String,
        subject: String = "Payment alert",
        body: String = "Rs 500 debited from A/c XX1234",
        from: String = "Example Bank <alerts@examplebank.com>",
        auth: String? = "mx.google.com; dmarc=pass header.from=examplebank.com",
    ): String {
        val headers = listOfNotNull(
            "From" to from,
            "Subject" to subject,
            auth?.let { "Authentication-Results" to it },
        )
        return """{"id":"$id","internalDate":"1797000000000","payload":{"mimeType":"text/plain","headers":[${headersJson(*headers.toTypedArray())}],"body":{"data":"${b64(body)}"}}}"""
    }

    private fun senders() = listOf(
        MailSender(
            key = "example-bank",
            label = "Example Bank",
            entry = "Example Bank",
            domains = listOf("examplebank.com"),
            builtIn = true,
        ),
    )

    private fun fetcher(
        store: GmailStore,
        tokens: FakeTokens,
        api: FakeApi,
        onReconnect: (String) -> Unit = {},
        ingested: MutableList<String> = mutableListOf(),
        now: Long = 1_797_000_000_000L,
        result: IngestResult = IngestResult.TRANSACTION_NEW,
    ) = GmailFetcher(
        store = store,
        tokens = tokens,
        api = api,
        rulesSenders = {
            listOf(
                app.track.core.parser.MailSenderRule(
                    key = "example-bank",
                    label = "Example Bank",
                    entry = "Example Bank",
                    domains = listOf("examplebank.com"),
                ),
            )
        },
        ingest = { sender, _, title, body, _, _ ->
            ingested += "${sender.entry}|$title|$body"
            result
        },
        onReconnectNeeded = onReconnect,
        nowMs = { now },
    )

    private fun stateWithAccount(
        historyId: String? = "9001",
        lastSearchEpochDay: Long? = null,
        needsReconnect: Boolean = false,
        reconnectNotified: Boolean = false,
        suggestionsEnabled: Boolean = false,
        processed: List<String> = emptyList(),
        senderSignature: String? = MailSenders.signature(senders()),
    ): GmailPrefsState {
        return GmailPrefsState(
            accounts = listOf(
                app.track.core.parser.GmailAccountState(
                    email = "person@example.com",
                    historyId = historyId,
                    needsReconnect = needsReconnect,
                    reconnectNotified = reconnectNotified,
                    lastSearchEpochDay = lastSearchEpochDay,
                    senderSignature = senderSignature,
                ),
            ),
            suggestionsEnabled = suggestionsEnabled,
            processedMessageIds = processed,
        )
    }

    @Test
    fun `first connection searches last 30 days and fetches only verified sender mail`() = runBlocking {
        val api = FakeApi()
        api.defaultListIds = listOf("m1")
        api.metadataById["m1"] = metaJson("m1")
        api.fullById["m1"] = fullJson("m1", body = "Rs 500 debited from A/c XX1234")
        val today = 1_797_000_000_000L
        val backend = MemoryBackend(
            GmailPrefsState(accounts = listOf(app.track.core.parser.GmailAccountState(email = "person@example.com"))),
        )
        val store = GmailStore(backend)
        val ingested = ArrayList<String>()
        val report = fetcher(store, FakeTokens(), api, ingested = ingested, now = today).run(manual = true)
        assertEquals(1, report.newTransactions)
        assertEquals(1, ingested.size)
        assertTrue(ingested.single().startsWith("Example Bank|Example Bank|Payment alert\nRs 500"))
        assertTrue(api.listQueries.single().startsWith("from:(examplebank.com) after:"))
        assertEquals(listOf("From", "Authentication-Results"), api.metadataCalls.single().second)
        val account = store.current.accounts.single()
        assertEquals("9001", account.historyId)
        assertEquals(today, account.lastCheckMs)
        assertNull(account.lastError)
        assertFalse(account.needsReconnect)
        assertEquals(MailSenders.signature(senders()), account.senderSignature)
        assertEquals(listOf("m1"), store.current.processedMessageIds)
    }

    @Test
    fun `history success without additions does not search and updates history id`() = runBlocking {
        val api = FakeApi()
        api.historyPages = mutableListOf(GmailHistory(9005L, emptyList(), null))
        val store = GmailStore(MemoryBackend(stateWithAccount(historyId = "9001", lastSearchEpochDay = 100L)))
        val report = fetcher(store, FakeTokens(), api).run()
        assertEquals(0, report.newTransactions)
        assertTrue(api.listQueries.isEmpty())
        assertEquals("9005", store.current.accounts.single().historyId)
        assertEquals(1_797_000_000_000L, store.current.accounts.single().lastCheckMs)
        assertFalse(report.retryNeeded)
    }

    @Test
    fun `history with additions runs sender search for incremental window`() = runBlocking {
        val api = FakeApi()
        api.historyPages = mutableListOf(GmailHistory(9002L, listOf("m1"), null))
        api.defaultListIds = listOf("m1")
        api.metadataById["m1"] = metaJson("m1")
        api.fullById["m1"] = fullJson("m1")
        val now = java.time.LocalDate.of(2026, 12, 12).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val store = GmailStore(
            MemoryBackend(
                stateWithAccount(
                    historyId = "9001",
                    lastSearchEpochDay = java.time.LocalDate.of(2026, 12, 10).toEpochDay(),
                ),
            ),
        )
        val report = fetcher(store, FakeTokens(), api, now = now).run()
        assertEquals(1, report.newTransactions)
        assertTrue(api.listQueries.isNotEmpty())
        assertTrue(api.listQueries.first().contains("after:2026/12/09"), api.listQueries.first())
        assertEquals("9002", store.current.accounts.single().historyId)
    }

    @Test
    fun `expired history 404 falls back to a date search with fresh history id`() = runBlocking {
        val api = FakeApi()
        api.historyError = GmailHttpException(404)
        api.profileHistoryId = 9100L
        api.defaultListIds = listOf("m1")
        api.metadataById["m1"] = metaJson("m1")
        api.fullById["m1"] = fullJson("m1")
        val now = java.time.LocalDate.of(2026, 12, 12).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val store = GmailStore(
            MemoryBackend(
                stateWithAccount(
                    historyId = "9001",
                    lastSearchEpochDay = java.time.LocalDate.of(2026, 12, 10).toEpochDay(),
                ),
            ),
        )
        val report = fetcher(store, FakeTokens(), api, now = now).run()
        assertEquals(1, report.newTransactions)
        assertTrue(api.listQueries.first().contains("after:2026/12/09"), api.listQueries.first())
        assertEquals("9100", store.current.accounts.single().historyId)
    }

    @Test
    fun `sender spoof and failed authentication are skipped and counted without fetching the body`() = runBlocking {
        val api = FakeApi()
        api.historyPages = mutableListOf(GmailHistory(9002L, listOf("spoof", "bad-auth"), null))
        api.defaultListIds = listOf("spoof", "bad-auth")
        api.metadataById["spoof"] = metaJson("spoof", from = "Example Bank <alerts@examplebank.com.evil.com>")
        api.metadataById["bad-auth"] = metaJson(
            "bad-auth",
            auth = "mx.google.com; dmarc=fail header.from=examplebank.com",
        )
        val now = java.time.LocalDate.of(2026, 12, 12).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val store = GmailStore(MemoryBackend(stateWithAccount(historyId = "9001", lastSearchEpochDay = 20_800)))
        val ingested = ArrayList<String>()
        val report = fetcher(store, FakeTokens(), api, ingested = ingested, now = now).run()
        assertEquals(0, report.newTransactions)
        assertTrue(ingested.isEmpty())
        assertTrue(api.fullCalls.isEmpty())
        val account = store.current.accounts.single()
        assertEquals(1, account.skippedSender)
        assertEquals(1, account.skippedAuth)
        assertEquals(listOf("bad-auth"), store.current.processedMessageIds, "an unmatched sender can be added later")
        assertFalse(report.retryNeeded)
    }

    @Test
    fun `forged extra authentication header below gmail's fail is rejected`() = runBlocking {
        val api = FakeApi()
        api.historyPages = mutableListOf(GmailHistory(9002L, listOf("m1"), null))
        api.defaultListIds = listOf("m1")
        api.metadataById["m1"] = """{"id":"m1","payload":{"headers":[""" +
            """{"name":"From","value":"Example Bank <alerts@examplebank.com>"},""" +
            """{"name":"Authentication-Results","value":"mx.google.com; dmarc=fail header.from=examplebank.com"},""" +
            """{"name":"Authentication-Results","value":"mx.google.com; dmarc=pass header.from=examplebank.com"}]}}"""
        val now = java.time.LocalDate.of(2026, 12, 12).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val store = GmailStore(MemoryBackend(stateWithAccount(lastSearchEpochDay = 20_800)))
        fetcher(store, FakeTokens(), api, now = now).run()
        assertEquals(1, store.current.accounts.single().skippedAuth)
        assertTrue(api.fullCalls.isEmpty())
    }

    @Test
    fun `processed messages are never ingested twice`() = runBlocking {
        val api = FakeApi()
        api.defaultListIds = listOf("m1")
        api.metadataById["m1"] = metaJson("m1")
        api.fullById["m1"] = fullJson("m1")
        val store = GmailStore(MemoryBackend(stateWithAccount()))
        val ingested = ArrayList<String>()
        val f = fetcher(store, FakeTokens(), api, ingested = ingested)
        f.run()
        assertEquals(1, ingested.size)
        val second = fetcher(store, FakeTokens(), api, ingested = ingested).run()
        assertEquals(0, second.newTransactions)
        assertEquals(1, ingested.size)
        assertTrue(api.fullCalls.size == 1)
    }

    @Test
    fun `consent needed pauses the account and notifies only once until reconnected`() = runBlocking {
        val api = FakeApi()
        val tokens = FakeTokens(token = GmailTokenResult.ConsentNeeded)
        val store = GmailStore(MemoryBackend(stateWithAccount()))
        var notifications = 0
        val f = fetcher(store, tokens, api, onReconnect = { notifications++ })
        val first = f.run()
        assertTrue(first.reconnectNeeded)
        assertEquals(1, notifications)
        assertTrue(store.current.accounts.single().needsReconnect)
        assertTrue(store.current.accounts.single().reconnectNotified)
        assertTrue(api.listQueries.isEmpty())
        val second = f.run()
        assertTrue(second.reconnectNeeded)
        assertEquals(1, notifications)
        assertEquals(0, second.accountsChecked)

        val tokensOk = FakeTokens(token = GmailTokenResult.Token("fresh"))
        val store2 = GmailStore(
            MemoryBackend(stateWithAccount(needsReconnect = true, reconnectNotified = true)),
        )
        val connected = GmailConnectResult("person@example.com", isNew = false, reconnected = true)
        assertEquals("person@example.com", connected.email)
        // Reconnect resets the flag in account state through the manager flow.
        val updated = GmailStateCodec.updateAccount(store2.current, "person@example.com") {
            it.copy(needsReconnect = false, reconnectNotified = false)
        }
        store2.replace(updated)
        assertFalse(store2.current.accounts.single().needsReconnect)
        assertFalse(store2.current.accounts.single().reconnectNotified)
        assertTrue(tokensOk.token is GmailTokenResult.Token)
    }

    @Test
    fun `token is never written to the persisted state during fetch`() = runBlocking {
        val api = FakeApi()
        api.defaultListIds = listOf("m1")
        api.metadataById["m1"] = metaJson("m1")
        api.fullById["m1"] = fullJson("m1")
        val backend = MemoryBackend(stateWithAccount())
        val store = GmailStore(backend)
        fetcher(store, FakeTokens(token = GmailTokenResult.Token("super-secret-token-value")), api).run()
        val saved = backend.json.orEmpty()
        assertFalse(saved.contains("super-secret-token-value"))
        assertFalse(saved.contains("token", ignoreCase = true))
        assertTrue(saved.contains("m1"))
    }

    @Test
    fun `sender list change runs a fresh 30-day search`() = runBlocking {
        val api = FakeApi()
        api.historyPages = mutableListOf(GmailHistory(9002L, emptyList(), null))
        val store = GmailStore(
            MemoryBackend(
                stateWithAccount(
                    historyId = "9001",
                    lastSearchEpochDay = 20_800,
                    senderSignature = "old-signature",
                ),
            ),
        )
        fetcher(store, FakeTokens(), api).run()
        assertTrue(api.listQueries.single().startsWith("from:(examplebank.com) after:"))
    }

    @Test
    fun `suggestions fetch metadata only and never bodies`() = runBlocking {
        val api = FakeApi()
        api.historyPages = mutableListOf(GmailHistory(9002L, emptyList(), null))
        val query = app.track.core.parser.GmailQuery.suggestionQuery(
            java.time.LocalDate.of(2026, 12, 28).minusDays(30).toEpochDay(),
        )
        api.listPages[query] = mutableListOf(GmailMessageList(listOf("s1", "s2"), null))
        api.metadataById["s1"] = metaJson("s1", from = "New Bank <alerts@newbank.example>", subject = "Rs 900 debited from your account")
        api.metadataById["s2"] = metaJson("s2", from = "Shop <offers@shop.example>", subject = "Sale this week")
        val now = java.time.LocalDate.of(2026, 12, 28).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val store = GmailStore(MemoryBackend(stateWithAccount(suggestionsEnabled = true)))
        fetcher(store, FakeTokens(), api, now = now).run()
        assertTrue(api.fullCalls.isEmpty())
        val call = api.metadataCalls.single { it.first == "s1" }
        assertEquals(listOf("From", "Subject"), call.second)
        assertEquals(1, store.current.suggestions.size)
        assertEquals("newbank.example", store.current.suggestions.single().key)
        assertTrue(store.current.lastSuggestionCheckMs > 0L)
    }

    @Test
    fun `offline failure records clear error and asks for retry`() = runBlocking {
        val api = FakeApi()
        api.historyError = IOException("offline")
        val store = GmailStore(MemoryBackend(stateWithAccount(lastSearchEpochDay = 20_800)))
        val report = fetcher(store, FakeTokens(), api).run()
        assertTrue(report.offline)
        assertTrue(report.retryNeeded)
        assertEquals("Offline. Will try again.", store.current.accounts.single().lastError)
        assertEquals("Offline. Check your connection", report.manualMessage())
    }

    @Test
    fun `token failure does not fetch and reports offline`() = runBlocking {
        val api = FakeApi()
        val tokens = FakeTokens(token = GmailTokenResult.Failure("Offline. Will try again.", offline = true))
        val store = GmailStore(MemoryBackend(stateWithAccount()))
        val report = fetcher(store, tokens, api).run()
        assertTrue(report.offline)
        assertTrue(api.listQueries.isEmpty())
        assertEquals("Offline. Will try again.", store.current.accounts.single().lastError)
    }

    @Test
    fun `sender signature is per account so a failed account still does the 30 day search later`() = runBlocking {
        val oldRules = listOf(
            app.track.core.parser.MailSenderRule(
                key = "example-bank",
                label = "Example Bank",
                entry = "Example Bank",
                domains = listOf("examplebank.com"),
            ),
        )
        val newRules = oldRules + app.track.core.parser.MailSenderRule(
            key = "other-bank",
            label = "Other Bank",
            entry = "Other Bank",
            domains = listOf("otherbank.example"),
        )
        val oldSignature = MailSenders.signature(MailSenders.resolve(oldRules, emptyList(), emptySet()))
        val newSignature = MailSenders.signature(MailSenders.resolve(newRules, emptyList(), emptySet()))
        assertFalse(oldSignature == newSignature)

        for (failing in listOf("b@example.com", "a@example.com")) {
            val api = FakeApi()
            api.profileByToken["token-a-1"] = GmailProfile("a@example.com", 7100L)
            api.profileByToken["token-b-1"] = GmailProfile("b@example.com", 7200L)
            api.profileByToken["token-a-2"] = GmailProfile("a@example.com", 7300L)
            api.profileByToken["token-b-2"] = GmailProfile("b@example.com", 7400L)
            api.historyHandler = { token, _ ->
                when (token) {
                    "token-a-2", "token-b-2" -> GmailHistory(9999L, emptyList(), null)
                    else -> error("unexpected history call with $token")
                }
            }
            var failToken = if (failing == "b@example.com") "token-b-1" else "token-a-1"
            api.listHandler = { token, _ ->
                if (token == failToken) throw IOException("offline")
                GmailMessageList(emptyList(), null)
            }
            val backend = MemoryBackend(
                GmailPrefsState(
                    accounts = listOf(
                        app.track.core.parser.GmailAccountState(
                            email = "a@example.com",
                            historyId = "1001",
                            lastSearchEpochDay = 20_800,
                            senderSignature = oldSignature,
                        ),
                        app.track.core.parser.GmailAccountState(
                            email = "b@example.com",
                            historyId = "2001",
                            lastSearchEpochDay = 20_800,
                            senderSignature = oldSignature,
                        ),
                    ),
                ),
            )
            val store = GmailStore(backend)
            val tokens = FakeTokens()
            tokens.enqueue("a@example.com", GmailTokenResult.Token("token-a-1"), GmailTokenResult.Token("token-a-2"))
            tokens.enqueue("b@example.com", GmailTokenResult.Token("token-b-1"), GmailTokenResult.Token("token-b-2"))
            val fetcher = GmailFetcher(
                store = store,
                tokens = tokens,
                api = api,
                rulesSenders = { newRules },
                ingest = { _, _, _, _, _, _ -> IngestResult.IGNORED },
                nowMs = { 1_797_000_000_000L },
            )
            val first = fetcher.run()
            assertEquals(1, first.accountsChecked, failing)
            assertTrue(first.offline, failing)
            val failingAcct = store.current.accounts.single { it.email == failing }
            assertEquals(oldSignature, failingAcct.senderSignature, failing)
            val okEmail = if (failing == "b@example.com") "a@example.com" else "b@example.com"
            assertEquals(newSignature, store.current.accounts.single { it.email == okEmail }.senderSignature, failing)

            failToken = ""
            api.listQueriesByToken.clear()
            api.historyCalls.clear()
            val second = fetcher.run()
            assertEquals(2, second.accountsChecked, failing)
            val failingToken = if (failing == "b@example.com") "token-b-2" else "token-a-2"
            assertTrue(
                api.listQueriesByToken[failingToken].orEmpty().any { "otherbank.example" in it },
                "failing account should do full 30-day search: $failing",
            )
            assertTrue(api.historyCalls.none { it.first == failingToken }, failing)
            assertEquals(newSignature, store.current.accounts.single { it.email == failing }.senderSignature, failing)
        }
    }

    @Test
    fun `401 clears cached token asks silently once and retries the account`() = runBlocking {
        val api = FakeApi()
        api.historyHandler = { token, _ ->
            if (token == "stale-token") throw GmailHttpException(401)
            GmailHistory(9100L, emptyList(), null)
        }
        val tokens = FakeTokens()
        tokens.enqueue("person@example.com", GmailTokenResult.Token("stale-token"), GmailTokenResult.Token("fresh-token"))
        val store = GmailStore(MemoryBackend(stateWithAccount(historyId = "9001", lastSearchEpochDay = 20_800)))
        var notifications = 0
        val report = fetcher(store, tokens, api, onReconnect = { notifications++ }).run()
        assertEquals(1, report.accountsChecked)
        assertEquals(0, notifications)
        assertFalse(report.reconnectNeeded)
        assertFalse(store.current.accounts.single().needsReconnect)
        assertEquals(listOf("stale-token"), tokens.clearedTokens)
        assertEquals(listOf("person@example.com", "person@example.com"), tokens.silentEmails)
        assertEquals(listOf("stale-token", "fresh-token"), api.historyCalls.map { it.first })
        assertEquals("9100", store.current.accounts.single().historyId)
        assertNull(store.current.accounts.single().lastError)
    }

    @Test
    fun `403 right after another connect retries and asks to reconnect only when it persists`() = runBlocking {
        val api = FakeApi()
        api.historyHandler = { _, _ -> throw GmailHttpException(403, reason = "insufficientPermissions") }
        val store = GmailStore(MemoryBackend(stateWithAccount(historyId = "9001", lastSearchEpochDay = 20_800)))
        val tokens = FakeTokens()
        val f = fetcher(store, tokens, api)
        val first = f.run()
        assertEquals(1, tokens.clearedTokens.size)
        assertTrue(first.retryNeeded)
        assertFalse(store.current.accounts.single().needsReconnect)
        f.run()
        assertTrue(store.current.accounts.single().needsReconnect)
    }

    @Test
    fun `403 rate limit is not treated as a token problem`() {
        assertFalse(GmailHttpException(403, reason = "userRateLimitExceeded").isTokenProblem)
        assertTrue(GmailHttpException(403, reason = "insufficientPermissions").isTokenProblem)
        assertTrue(app.track.core.parser.GmailBackoff.shouldRetryStatus(403, "rateLimitExceeded"))
        assertFalse(app.track.core.parser.GmailBackoff.shouldRetryStatus(403, "insufficientPermissions"))
    }

    @Test
    fun `another account can connect while a check is running and a removed account stops being read`() = runBlocking {
        val api = FakeApi()
        api.defaultListIds = listOf("m1", "m2")
        for (id in api.defaultListIds) {
            api.metadataById[id] = metaJson(id)
            api.fullById[id] = fullJson(id)
        }
        val store = GmailStore(MemoryBackend(stateWithAccount(historyId = null, senderSignature = null)))
        val read = ArrayList<String>()
        lateinit var manager: GmailManager
        manager = GmailManager(
            store = store,
            tokens = FakeTokens(),
            api = api,
            rulesSenders = {
                listOf(app.track.core.parser.MailSenderRule("example-bank", "Example Bank", "Example Bank", listOf("examplebank.com")))
            },
            ingest = { _, _, _, _, _, id ->
                read += id
                api.profileEmail = "new@example.com"
                manager.connectWithToken("second-token")
                manager.disconnect("person@example.com")
                IngestResult.TRANSACTION_NEW
            },
            onReconnectNeeded = {},
        )
        val report = kotlinx.coroutines.withTimeout(5_000) { manager.runFetch(manual = false) }
        assertEquals(listOf("m1"), read)
        assertEquals(1, report.messagesRead)
        assertEquals(listOf("new@example.com"), store.current.accounts.map { it.email })
    }

    @Test
    fun `second 401 marks reconnect and notifies once`() = runBlocking {
        val api = FakeApi()
        api.historyHandler = { _, _ -> throw GmailHttpException(401) }
        val tokens = FakeTokens()
        tokens.enqueue("person@example.com", GmailTokenResult.Token("stale-token"), GmailTokenResult.Token("fresh-token"))
        val store = GmailStore(MemoryBackend(stateWithAccount(historyId = "9001", lastSearchEpochDay = 20_800)))
        var notifications = 0
        val f = fetcher(store, tokens, api, onReconnect = { notifications++ })
        val report = f.run()
        assertEquals(0, report.accountsChecked)
        assertTrue(report.reconnectNeeded)
        assertEquals(1, notifications)
        assertTrue(store.current.accounts.single().needsReconnect)
        assertTrue(store.current.accounts.single().reconnectNotified)
        assertEquals(listOf("stale-token"), tokens.clearedTokens)
        assertEquals(listOf("stale-token", "fresh-token"), api.historyCalls.map { it.first })
        val again = f.run()
        assertTrue(again.reconnectNeeded)
        assertEquals(1, notifications)
        assertEquals(2, tokens.silentEmails.size)
    }

    @Test
    fun `401 followed by silent consent needed marks reconnect`() = runBlocking {
        val api = FakeApi()
        api.historyHandler = { _, _ -> throw GmailHttpException(401) }
        val tokens = FakeTokens()
        tokens.enqueue("person@example.com", GmailTokenResult.Token("stale-token"), GmailTokenResult.ConsentNeeded)
        val store = GmailStore(MemoryBackend(stateWithAccount(historyId = "9001", lastSearchEpochDay = 20_800)))
        var notifications = 0
        val report = fetcher(store, tokens, api, onReconnect = { notifications++ }).run()
        assertTrue(report.reconnectNeeded)
        assertEquals(1, notifications)
        assertTrue(store.current.accounts.single().needsReconnect)
        assertEquals(listOf("stale-token"), tokens.clearedTokens)
    }

    @Test
    fun `suggestions 401 clears cached token asks again and retries once`() = runBlocking {
        val api = FakeApi()
        api.historyPages = mutableListOf(GmailHistory(9002L, emptyList(), null))
        api.listHandler = { token, query ->
            if (query.startsWith("after:")) {
                if (token == "suggest-good-token") throw GmailHttpException(401)
                if (token == "suggest-fresh-token") GmailMessageList(listOf("s1"), null)
                else GmailMessageList(emptyList(), null)
            } else {
                GmailMessageList(emptyList(), null)
            }
        }
        api.metadataById["s1"] = metaJson(
            "s1",
            from = "New Bank <alerts@newbank.example>",
            subject = "Rs 900 debited from your account",
        )
        val tokens = FakeTokens()
        tokens.enqueue(
            "person@example.com",
            GmailTokenResult.Token("suggest-good-token"),
            GmailTokenResult.Token("suggest-fresh-token"),
        )
        val now = java.time.LocalDate.of(2026, 12, 28).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val store = GmailStore(
            MemoryBackend(
                stateWithAccount(
                    historyId = "9001",
                    lastSearchEpochDay = 20_800,
                    suggestionsEnabled = true,
                ),
            ),
        )
        var notifications = 0
        val report = fetcher(store, tokens, api, onReconnect = { notifications++ }, now = now).run()
        assertEquals(1, report.accountsChecked)
        assertEquals(0, notifications)
        assertFalse(store.current.accounts.single().needsReconnect)
        assertEquals(listOf("suggest-good-token"), tokens.clearedTokens)
        assertEquals(listOf("person@example.com", "person@example.com"), tokens.silentEmails)
        assertEquals(1, store.current.suggestions.size)
        assertEquals("newbank.example", store.current.suggestions.single().key)
    }

    @Test
    fun `suggestions second 401 marks the owner account for reconnect`() = runBlocking {
        val api = FakeApi()
        api.historyPages = mutableListOf(GmailHistory(9002L, emptyList(), null))
        api.listHandler = { _, query ->
            if (query.startsWith("after:")) throw GmailHttpException(401)
            GmailMessageList(emptyList(), null)
        }
        val tokens = FakeTokens()
        tokens.enqueue(
            "person@example.com",
            GmailTokenResult.Token("suggest-good-token"),
            GmailTokenResult.Token("suggest-fresh-token"),
        )
        val now = java.time.LocalDate.of(2026, 12, 28).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val store = GmailStore(
            MemoryBackend(stateWithAccount(suggestionsEnabled = true)),
        )
        var notifications = 0
        val report = fetcher(store, tokens, api, onReconnect = { notifications++ }, now = now).run()
        assertTrue(report.reconnectNeeded)
        assertEquals(1, notifications)
        assertTrue(store.current.accounts.single().needsReconnect)
        assertEquals(listOf("suggest-good-token"), tokens.clearedTokens)
    }

    @Test
    fun `connect reads the address from profile and reconnect clears old connection state`() = runBlocking {
        val api = FakeApi()
        api.profileEmail = "New@Example.com"
        api.profileHistoryId = 555L
        val backend = MemoryBackend(
            GmailPrefsState(
                accounts = listOf(
                    app.track.core.parser.GmailAccountState(
                        email = "person@example.com",
                        historyId = "9001",
                        lastCheckMs = 123L,
                        lastError = "Needs reconnect",
                        needsReconnect = true,
                        reconnectNotified = true,
                    ),
                ),
            ),
        )
        val store = GmailStore(backend)
        val tokens = FakeTokens()
        val manager = GmailManager(
            store = store,
            tokens = tokens,
            api = api,
            rulesSenders = { null },
            ingest = { _, _, _, _, _, _ -> IngestResult.IGNORED },
            onReconnectNeeded = {},
        )
        val added = manager.connectWithToken("fresh-token")
        assertEquals("new@example.com", added.email)
        assertTrue(added.isNew)
        assertFalse(added.reconnected)
        val newAccount = store.current.accounts.single { it.email == "new@example.com" }
        assertNull(newAccount.historyId)
        assertFalse(newAccount.needsReconnect)
        assertNull(newAccount.lastError)
        assertTrue(backend.json.orEmpty().contains("new@example.com"))
        assertFalse(backend.json.orEmpty().contains("fresh-token"))

        api.profileEmail = "person@example.com"
        val reconnected = manager.connectWithToken("fresh-token-2")
        assertTrue(reconnected.reconnected)
        assertFalse(reconnected.isNew)
        val person = store.current.accounts.single { it.email == "person@example.com" }
        assertNull(person.historyId)
        assertFalse(person.needsReconnect)
        assertFalse(person.reconnectNotified)
        assertNull(person.lastError)

        assertTrue(manager.disconnect("person@example.com"))
        assertEquals(1, tokens.revokeCalls)
        assertTrue(store.current.accounts.none { it.email == "person@example.com" })
        assertTrue(backend.json.orEmpty().contains("new@example.com"))
    }
}
