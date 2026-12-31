package app.track.core.parser

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GmailLogicTest {

    @Test
    fun `first connection searches last 30 days and later uses stored history`() {
        val today = LocalDate.of(2026, 12, 28).toEpochDay()
        val first = GmailSync.plan(
            historyId = null,
            activeSenderSignature = "sig-a",
            lastSenderSignature = null,
            lastSearchEpochDay = null,
            todayEpochDay = today,
        )
        assertEquals(GmailSyncMode.FULL_30_DAYS, first.mode)
        assertEquals(today - 30, first.afterEpochDay)
        assertNull(first.historyId)

        val incremental = GmailSync.plan(
            historyId = "1001",
            activeSenderSignature = "sig-a",
            lastSenderSignature = "sig-a",
            lastSearchEpochDay = today - 2,
            todayEpochDay = today,
        )
        assertEquals(GmailSyncMode.HISTORY, incremental.mode)
        assertEquals("1001", incremental.historyId)

        val senderChanged = GmailSync.plan(
            historyId = "1001",
            activeSenderSignature = "sig-b",
            lastSenderSignature = "sig-a",
            lastSearchEpochDay = today - 2,
            todayEpochDay = today,
        )
        assertEquals(GmailSyncMode.FULL_30_DAYS, senderChanged.mode)
        assertEquals(today - 30, senderChanged.afterEpochDay)
    }

    @Test
    fun `expired history falls back to date search with one day overlap`() {
        val today = LocalDate.of(2026, 12, 28).toEpochDay()
        assertEquals(today - 3, GmailSync.afterHistoryExpired(lastSearchEpochDay = today - 2, todayEpochDay = today))
        assertEquals(today - 31, GmailSync.afterHistoryExpired(lastSearchEpochDay = null, todayEpochDay = today))
        assertEquals(today - 3, GmailSync.afterIncrementalSearch(lastSearchEpochDay = today - 2, todayEpochDay = today))
    }

    @Test
    fun `sender query uses from group and after date and chunks long sender lists`() {
        val date = LocalDate.of(2026, 12, 1).toEpochDay()
        val senders = listOf(
            MailSender("a", "A Bank", domains = listOf("abank.example")),
            MailSender("b", "B Bank", addresses = listOf("alerts@bbank.example")),
        )
        assertEquals(
            listOf("from:(abank.example OR alerts@bbank.example) after:2026/12/01"),
            GmailQuery.fromSenders(senders, date),
        )
        val many = (1..120).map { MailSender("s$it", "S$it", domains = listOf("bank$it.example")) }
        val queries = GmailQuery.fromSenders(many, date)
        assertTrue(queries.size > 1)
        assertTrue(queries.all { it.startsWith("from:(") && it.endsWith(" after:2026/12/01") })
        assertTrue(queries.all { it.length <= GmailQuery.MAX_QUERY_CHARS })
        val terms = queries.flatMap { query ->
            query.substringAfter("from:(").substringBefore(")").split(" OR ")
        }.toSet()
        assertEquals((1..120).map { "bank$it.example" }.toSet(), terms)
        assertTrue(GmailQuery.fromSenders(emptyList(), date).isEmpty())
    }

    @Test
    fun `suggestion query asks for payment-like subjects only`() {
        val query = GmailQuery.suggestionQuery(LocalDate.of(2026, 12, 1).toEpochDay())
        assertTrue(query.startsWith("after:2026/12/01 "))
        assertTrue(query.contains("subject:(debited OR credited"))
        assertFalse(query.contains("from:"))
    }

    @Test
    fun `backoff retries only rate limits and server errors with capped growing delays`() {
        assertTrue(GmailBackoff.shouldRetryStatus(429))
        assertTrue(GmailBackoff.shouldRetryStatus(500))
        assertTrue(GmailBackoff.shouldRetryStatus(503))
        assertFalse(GmailBackoff.shouldRetryStatus(404))
        assertFalse(GmailBackoff.shouldRetryStatus(401))
        assertFalse(GmailBackoff.shouldRetryStatus(200))
        assertEquals(500L, GmailBackoff.delayMs(0))
        assertEquals(1000L, GmailBackoff.delayMs(1))
        assertEquals(2000L, GmailBackoff.delayMs(2))
        assertEquals(6000L, GmailBackoff.delayMs(0, retryAfterSec = 6))
        assertEquals(GmailBackoff.MAX_DELAY_MS, GmailBackoff.delayMs(20, retryAfterSec = 999))
        assertTrue(GmailBackoff.delayMs(3) <= GmailBackoff.MAX_DELAY_MS)
    }

    @Test
    fun `resume requests are throttled and suggestions run on their own interval`() {
        val now = 1_797_000_000_000L
        assertTrue(GmailThrottle.shouldRequestOnResume(0L, now))
        assertTrue(GmailThrottle.shouldRequestOnResume(now - GmailThrottle.RESUME_COOLDOWN_MS, now))
        assertFalse(GmailThrottle.shouldRequestOnResume(now - 60_000L, now))
        assertFalse(GmailThrottle.shouldRunSuggestions(false, 0L, now))
        assertTrue(GmailThrottle.shouldRunSuggestions(true, 0L, now))
        assertFalse(GmailThrottle.shouldRunSuggestions(true, now - 60_000L, now))
        assertTrue(GmailThrottle.shouldRunSuggestions(true, now - GmailThrottle.SUGGESTION_INTERVAL_MS, now))
        assertTrue(GmailThrottle.shouldNotifyReconnect(needsReconnect = true, alreadyNotified = false))
        assertFalse(GmailThrottle.shouldNotifyReconnect(needsReconnect = true, alreadyNotified = true))
        assertFalse(GmailThrottle.shouldNotifyReconnect(needsReconnect = false, alreadyNotified = false))
    }

    @Test
    fun `suggestions skip known senders and dismissed keys and prefer address only for free mail`() {
        val existing = listOf(MailSender("example-bank", "Example Bank", domains = listOf("examplebank.com")))
        assertNull(GmailSuggestionFilter.suggestionFor("Example Bank <alerts@examplebank.com>", "Rs 500 debited", existing, emptySet()))
        val domainSuggestion = assertNotNull(
            GmailSuggestionFilter.suggestionFor("New Bank <alerts@newbank.example>", "Your payment was debited", existing, emptySet()),
        )
        assertEquals("newbank.example", domainSuggestion.key)
        assertTrue(domainSuggestion.label.contains("New Bank"))
        val freeMail = assertNotNull(
            GmailSuggestionFilter.suggestionFor("Someone <person@gmail.com>", "Payment received", existing, emptySet()),
        )
        assertEquals("person@gmail.com", freeMail.key)
        assertNull(GmailSuggestionFilter.suggestionFor("alerts@newbank.example", "Your order shipped", existing, emptySet()))
        assertNull(
            GmailSuggestionFilter.suggestionFor("alerts@newbank.example", "Payment debited", existing, setOf("newbank.example")),
        )
        assertFalse(GmailSuggestionFilter.isPaymentLikeSubject("Meeting moved to 4 pm"))
        assertTrue(GmailSuggestionFilter.isPaymentLikeSubject("Rs 100 debited from your account"))
    }

    @Test
    fun `account status copy shows state and last check time`() {
        val now = 1_797_000_000_000L
        val hour = 3_600_000L
        assertEquals(
            "Connected · Not checked yet",
            GmailCopy.accountStatus(GmailAccountState("person@example.com"), now),
        )
        assertEquals(
            "Connected · Reading the last 30 days of bank emails",
            GmailCopy.accountStatus(GmailAccountState("person@example.com"), now, checking = true),
        )
        assertEquals(
            "Connected · Last checked 2 h ago",
            GmailCopy.accountStatus(
                GmailAccountState("person@example.com", lastCheckMs = now - 2 * hour),
                now,
            ),
        )
        assertEquals(
            "Needs reconnect · Last checked 2 h ago",
            GmailCopy.accountStatus(
                GmailAccountState(
                    "person@example.com",
                    lastCheckMs = now - 2 * hour,
                    needsReconnect = true,
                    skippedSender = 1,
                    skippedAuth = 2,
                ),
                now,
            ),
        )
        assertEquals(
            "Offline. Will try again. · Not checked yet",
            GmailCopy.accountStatus(
                GmailAccountState("person@example.com", lastError = "Offline. Will try again."),
                now,
            ),
        )
        assertEquals("Gmail not connected", GmailCopy.connectionsSummary(GmailPrefsState()))
        assertEquals(
            "Gmail connected",
            GmailCopy.connectionsSummary(
                GmailPrefsState(accounts = listOf(GmailAccountState("person@example.com"))),
            ),
        )
        assertEquals(
            "Gmail needs reconnecting",
            GmailCopy.connectionsSummary(
                GmailPrefsState(
                    accounts = listOf(GmailAccountState("person@example.com", needsReconnect = true)),
                ),
            ),
        )
        assertEquals(
            "Gmail connected · 2 accounts",
            GmailCopy.connectionsSummary(
                GmailPrefsState(
                    accounts = listOf(
                        GmailAccountState("one@example.com"),
                        GmailAccountState("two@example.com"),
                    ),
                ),
            ),
        )
    }

    @Test
    fun `suggestions merge counts and stay bounded`() {
        val now = 1_797_000_000_000L
        val first = listOf(
            GmailSuggestionState("a.example", "A", count = 1),
            GmailSuggestionState("b.example", "B", count = 1),
        )
        val merged = GmailSuggestionFilter.merge(
            first,
            listOf(GmailSuggestionState("a.example", "A", count = 2), GmailSuggestionState("c.example", "C")),
            nowMs = now,
        )
        assertEquals(3, merged.size)
        assertEquals("a.example", merged.first().key)
        assertEquals(3, merged.first().count)
        assertEquals(now, merged.first().lastSeenMs)
        val limited = GmailSuggestionFilter.merge(emptyList(), (1..30).map { GmailSuggestionState("k$it", "K$it") }, now, limit = 5)
        assertEquals(5, limited.size)
    }
}
