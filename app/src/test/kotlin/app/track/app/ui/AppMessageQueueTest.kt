package app.track.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppMessageQueueTest {
    @Test
    fun newestMessageReplacesThePreviousOne() {
        val queue = AppMessageQueue()
        val first = queue.show("Entry saved", AppMessageDuration.SHORT)
        val second = queue.show("Entry deleted", AppMessageDuration.LONG)

        assertNotEquals(first.id, second.id)
        assertEquals(second, queue.current.value)
    }

    @Test
    fun staleDismissLeavesTheNewerMessageVisible() {
        val queue = AppMessageQueue()
        val first = queue.show("Entry saved", AppMessageDuration.SHORT)
        val second = queue.show("Entry deleted", AppMessageDuration.LONG)

        assertFalse(queue.dismiss(first.id))
        assertEquals(second, queue.current.value)
        assertTrue(queue.dismiss(second.id))
        assertNull(queue.current.value)
        assertFalse(queue.dismiss(second.id))
    }

    @Test
    fun durationsAreOrderedShortBeforeLong() {
        assertTrue(AppMessageDuration.SHORT.millis > 0)
        assertTrue(AppMessageDuration.LONG.millis > AppMessageDuration.SHORT.millis)
    }
}
