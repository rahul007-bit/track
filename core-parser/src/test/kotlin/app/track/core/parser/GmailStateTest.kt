package app.track.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GmailStateTest {

    @Test
    fun `state round trip carries accounts settings senders and processed ids`() {
        val state = GmailPrefsState(
            accounts = listOf(
                GmailAccountState(
                    email = "person@example.com",
                    historyId = "9001",
                    lastCheckMs = 1_797_000_000_000L,
                    lastError = "Offline. Will try again.",
                    needsReconnect = true,
                    reconnectNotified = true,
                    skippedSender = 2,
                    skippedAuth = 3,
                    lastSearchEpochDay = 20_800,
                    senderSignature = "sig",
                ),
            ),
            userSenders = listOf(
                MailSender(
                    key = "user:alerts@newbank.example",
                    label = "alerts@newbank.example",
                    addresses = listOf("alerts@newbank.example"),
                ),
            ),
            disabledSenderKeys = setOf("slice"),
            suggestionsEnabled = true,
            suggestions = listOf(GmailSuggestionState("newbank.example", "New Bank (newbank.example)", 4, 123L)),
            dismissedSuggestions = setOf("spam.example"),
            processedMessageIds = listOf("m1", "m2"),
            lastResumeRequestMs = 500L,
            lastSuggestionCheckMs = 700L,
        )
        val json = GmailStateCodec.encode(state)
        val decoded = GmailStateCodec.decode(json)
        assertEquals(state, decoded)
        assertFalse(json.contains("token", ignoreCase = true))
        assertFalse(json.contains("accessToken", ignoreCase = true))
    }

    @Test
    fun `account state types have no token field`() {
        val fields = GmailAccountState::class.java.declaredFields.map { it.name.lowercase() }
        assertTrue(fields.none { "token" in it || "secret" in it })
        val stateFields = GmailPrefsState::class.java.declaredFields.map { it.name.lowercase() }
        assertTrue(stateFields.none { "token" in it || "secret" in it })
    }

    @Test
    fun `disconnect removes account connection state but keeps processed ids`() {
        val state = GmailPrefsState(
            accounts = listOf(
                GmailAccountState(email = "first@example.com", historyId = "1", lastCheckMs = 10L),
                GmailAccountState(email = "second@example.com", historyId = "2", lastCheckMs = 20L),
            ),
            processedMessageIds = listOf("m1"),
        )
        val after = GmailStateCodec.withoutAccount(state, "FIRST@example.com")
        assertEquals(listOf("second@example.com"), after.accounts.map { it.email })
        assertNull(after.accounts.firstOrNull { it.email == "first@example.com" })
        assertEquals(listOf("m1"), after.processedMessageIds)
        val decoded = GmailStateCodec.decode(GmailStateCodec.encode(after))
        assertEquals(1, decoded.accounts.size)
        assertEquals(listOf("m1"), decoded.processedMessageIds)
    }

    @Test
    fun `processed message ids are deduped and bounded`() {
        var state = GmailPrefsState()
        state = GmailStateCodec.rememberProcessed(state, listOf("a", "b", "c"))
        state = GmailStateCodec.rememberProcessed(state, listOf("b", "d"))
        assertEquals(listOf("a", "b", "c", "d"), state.processedMessageIds)
        val many = (1..(GmailStateCodec.MAX_PROCESSED_IDS + 25)).map { "id-$it" }
        val bounded = GmailStateCodec.rememberProcessed(GmailPrefsState(), many).processedMessageIds
        assertEquals(GmailStateCodec.MAX_PROCESSED_IDS, bounded.size)
        assertEquals("id-26", bounded.first())
        assertEquals("id-${GmailStateCodec.MAX_PROCESSED_IDS + 25}", bounded.last())
    }

    @Test
    fun `adding and updating accounts keeps one row per email and normalizes case`() {
        var state = GmailPrefsState()
        state = GmailStateCodec.withAccount(state, GmailAccountState(email = "Person@Example.com", historyId = "1"))
        state = GmailStateCodec.withAccount(state, GmailAccountState(email = "person@example.com", historyId = "2"))
        assertEquals(1, state.accounts.size)
        assertEquals("person@example.com", state.accounts.single().email)
        assertEquals("2", state.accounts.single().historyId)
        state = GmailStateCodec.updateAccount(state, "person@example.com") {
            it.copy(needsReconnect = true, reconnectNotified = true)
        }
        assertTrue(state.accounts.single().needsReconnect)
        assertTrue(state.accounts.single().reconnectNotified)
    }

    @Test
    fun `old state with a global sender signature decodes without it so accounts redo the 30 day search`() {
        val oldJson = """{"accounts":[{"email":"person@example.com","historyId":"9001","lastCheckMs":123}],""" +
            """"userSenders":[],"disabledSenderKeys":[],"suggestionsEnabled":false,"suggestions":[],""" +
            """"dismissedSuggestions":[],"processedMessageIds":["m1"],"lastSenderSignature":"old-global",""" +
            """"lastResumeRequestMs":0,"lastSuggestionCheckMs":0}"""
        val decoded = GmailStateCodec.decode(oldJson)
        val account = decoded.accounts.single()
        assertEquals("person@example.com", account.email)
        assertEquals("9001", account.historyId)
        assertNull(account.senderSignature)
        assertEquals(listOf("m1"), decoded.processedMessageIds)
        val today = 20_900L
        val plan = GmailSync.plan(
            historyId = account.historyId,
            activeSenderSignature = "new-sig",
            lastSenderSignature = account.senderSignature,
            lastSearchEpochDay = account.lastSearchEpochDay,
            todayEpochDay = today,
        )
        assertEquals(GmailSyncMode.FULL_30_DAYS, plan.mode)
        assertEquals(today - 30, plan.afterEpochDay)
    }

    @Test
    fun `invalid stored json decodes to empty state`() {
        assertEquals(GmailPrefsState(), GmailStateCodec.decode(null))
        assertEquals(GmailPrefsState(), GmailStateCodec.decode("not json"))
        assertEquals(GmailPrefsState(), GmailStateCodec.decode("""{"accounts":[{"email":"bad"}]}"""))
    }
}
