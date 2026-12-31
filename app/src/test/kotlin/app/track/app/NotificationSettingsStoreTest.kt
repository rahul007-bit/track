package app.track.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotificationSettingsStoreTest {

    @Test
    fun `statement keys keep the newest 60 in order and still read the legacy set`() {
        val legacy = (1..60).map { "synthetic-key-${it.toString().padStart(2, '0')}" }.toSet()
        val parsed = parseStatementKeys(legacy)
        assertEquals(legacy.sorted(), parsed)

        val updated = appendStatementKey(parsed, "synthetic-new-key")
        assertEquals(60, updated.size)
        assertEquals("synthetic-key-02", updated.first())
        assertEquals("synthetic-new-key", updated.last())
        assertFalse("synthetic-key-01" in updated)

        val encoded = encodeStatementKeys(updated)
        assertEquals(updated, parseStatementKeys(encoded))

        val moved = appendStatementKey(parseStatementKeys(encoded), "synthetic-key-30")
        assertEquals(60, moved.size)
        assertEquals(60, moved.toSet().size)
        assertEquals("synthetic-key-30", moved.last())

        assertTrue(parseStatementKeys(null).isEmpty())
        assertTrue(parseStatementKeys("").isEmpty())
    }

    @Test
    fun `a failed reschedule is flagged pending without throwing and cleared on success`() {
        val failed = reschedulePending { throw IllegalStateException("synthetic scheduling failure") }
        assertTrue(failed)

        val succeeded = reschedulePending { }
        assertFalse(succeeded)
    }
}
