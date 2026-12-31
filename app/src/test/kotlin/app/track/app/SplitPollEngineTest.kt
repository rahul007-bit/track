package app.track.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplitPollEngineTest {

    private class VirtualTime {
        var nowMs: Long = 0L
        fun advance(ms: Long) {
            nowMs += ms
        }
    }

    private fun activeEngine(time: VirtualTime): SplitPollEngine {
        val engine = SplitPollEngine()
        engine.setSignedIn(true, time.nowMs)
        engine.onForeground(time.nowMs)
        return engine
    }

    private fun runCheck(engine: SplitPollEngine, time: VirtualTime, outcome: SplitPollOutcome): Boolean {
        val delay = engine.nextDelayMs(time.nowMs) ?: return false
        time.advance(delay)
        if (!engine.beginCheck(time.nowMs)) return false
        engine.finishCheck(outcome, time.nowMs)
        return true
    }

    @Test
    fun `checks immediately on foreground then every 30 seconds outside Split`() {
        val time = VirtualTime()
        val engine = SplitPollEngine()
        engine.setSignedIn(true, time.nowMs)
        assertNull(engine.nextDelayMs(time.nowMs))

        engine.onForeground(time.nowMs)
        assertEquals(0L, engine.nextDelayMs(time.nowMs))
        assertTrue(runCheck(engine, time, SplitPollOutcome.Ok))
        assertEquals(0L, time.nowMs)

        val checkTimes = ArrayList<Long>()
        repeat(3) {
            val delay = engine.nextDelayMs(time.nowMs)!!
            assertEquals(30_000L, delay)
            time.advance(delay)
            assertTrue(engine.beginCheck(time.nowMs))
            checkTimes += time.nowMs
            engine.finishCheck(SplitPollOutcome.Ok, time.nowMs)
        }
        assertEquals(listOf(30_000L, 60_000L, 90_000L), checkTimes)
    }

    @Test
    fun `checks every 5 seconds while a Split page is visible and immediately when one opens`() {
        val time = VirtualTime()
        val engine = activeEngine(time)
        assertTrue(runCheck(engine, time, SplitPollOutcome.Ok))
        engine.setSplitVisible(true, time.nowMs)
        assertEquals(0L, engine.nextDelayMs(time.nowMs))
        // Opening a Split page forces a check now.
        assertTrue(runCheck(engine, time, SplitPollOutcome.Ok))
        val checkTimes = ArrayList<Long>()
        repeat(3) {
            val delay = engine.nextDelayMs(time.nowMs)!!
            assertEquals(5_000L, delay)
            time.advance(delay)
            assertTrue(engine.beginCheck(time.nowMs))
            checkTimes += time.nowMs
            engine.finishCheck(SplitPollOutcome.Ok, time.nowMs)
        }
        assertEquals(listOf(5_000L, 10_000L, 15_000L), checkTimes)

        // Leaving the Split pages returns to the 30 second interval.
        engine.setSplitVisible(false, time.nowMs)
        assertEquals(30_000L, engine.nextDelayMs(time.nowMs))
    }

    @Test
    fun `requestImmediate checks now without waiting`() {
        val time = VirtualTime()
        val engine = activeEngine(time)
        assertTrue(runCheck(engine, time, SplitPollOutcome.Ok))
        assertEquals(30_000L, engine.nextDelayMs(time.nowMs))
        time.advance(4_000)
        engine.requestImmediate(time.nowMs)
        assertEquals(0L, engine.nextDelayMs(time.nowMs))
    }

    @Test
    fun `stops in the background and checks immediately on return`() {
        val time = VirtualTime()
        val engine = activeEngine(time)
        assertTrue(runCheck(engine, time, SplitPollOutcome.Ok))
        engine.setSplitVisible(true, time.nowMs)
        assertTrue(runCheck(engine, time, SplitPollOutcome.Ok))

        engine.onBackground()
        assertNull(engine.nextDelayMs(time.nowMs))
        assertFalse(engine.beginCheck(time.nowMs + 10_000L))
        time.advance(120_000L)
        assertNull(engine.nextDelayMs(time.nowMs))

        engine.onForeground(time.nowMs)
        assertEquals(0L, engine.nextDelayMs(time.nowMs))
    }

    @Test
    fun `failures double up to 60 seconds and success resets`() {
        val time = VirtualTime()
        val engine = activeEngine(time)
        engine.setSplitVisible(true, time.nowMs)
        assertTrue(runCheck(engine, time, SplitPollOutcome.Failed()))
        val delays = ArrayList<Long>()
        repeat(6) {
            val delay = engine.nextDelayMs(time.nowMs)!!
            delays += delay
            time.advance(delay)
            assertTrue(engine.beginCheck(time.nowMs))
            engine.finishCheck(SplitPollOutcome.Failed(), time.nowMs)
        }
        assertEquals(listOf(10_000L, 20_000L, 40_000L, 60_000L, 60_000L, 60_000L), delays)

        time.advance(engine.nextDelayMs(time.nowMs)!!)
        assertTrue(engine.beginCheck(time.nowMs))
        engine.finishCheck(SplitPollOutcome.Ok, time.nowMs)
        assertEquals(5_000L, engine.nextDelayMs(time.nowMs))
    }

    @Test
    fun `outside Split the first failure backs off to 60 seconds`() {
        val time = VirtualTime()
        val engine = activeEngine(time)
        assertTrue(runCheck(engine, time, SplitPollOutcome.Ok))
        time.advance(engine.nextDelayMs(time.nowMs)!!)
        assertTrue(engine.beginCheck(time.nowMs))
        engine.finishCheck(SplitPollOutcome.Failed(), time.nowMs)
        assertEquals(60_000L, engine.nextDelayMs(time.nowMs))
    }

    @Test
    fun `retry after is honoured even above 60 seconds`() {
        val time = VirtualTime()
        val engine = activeEngine(time)
        assertTrue(runCheck(engine, time, SplitPollOutcome.Failed(retryAfterMs = 120_000L)))
        assertEquals(120_000L, engine.nextDelayMs(time.nowMs))
        time.advance(120_000L)
        assertTrue(engine.beginCheck(time.nowMs))
        engine.finishCheck(SplitPollOutcome.Failed(retryAfterMs = 5_000L), time.nowMs)
        assertEquals(60_000L, engine.nextDelayMs(time.nowMs))
    }

    @Test
    fun `checks never overlap`() {
        val time = VirtualTime()
        val engine = activeEngine(time)
        assertTrue(engine.beginCheck(time.nowMs))
        assertNull(engine.nextDelayMs(time.nowMs))
        assertFalse(engine.beginCheck(time.nowMs + 1_000L))
        engine.finishCheck(SplitPollOutcome.Ok, time.nowMs + 1_000L)
        assertTrue(engine.beginCheck(time.nowMs + 1_000L + 30_000L))
    }

    @Test
    fun `a 404 disables polling for the session and 401 stops until signed in again`() {
        val time = VirtualTime()
        val engine = activeEngine(time)
        assertTrue(engine.beginCheck(time.nowMs))
        engine.finishCheck(SplitPollOutcome.Unsupported, time.nowMs)
        assertTrue(engine.disabled)
        assertNull(engine.nextDelayMs(time.nowMs))
        engine.requestImmediate(time.nowMs + 1_000L)
        assertNull(engine.nextDelayMs(time.nowMs + 1_000L))
        engine.onBackground()
        engine.onForeground(time.nowMs + 5_000L)
        assertNull(engine.nextDelayMs(time.nowMs + 5_000L))

        val other = activeEngine(time)
        assertTrue(other.beginCheck(time.nowMs))
        other.finishCheck(SplitPollOutcome.Unauthorized, time.nowMs)
        assertNull(other.nextDelayMs(time.nowMs))
        assertFalse(other.beginCheck(time.nowMs + 1_000L))
        other.setSignedIn(true, time.nowMs + 2_000L)
        assertEquals(0L, other.nextDelayMs(time.nowMs + 2_000L))
    }

    @Test
    fun `signed-out engine never asks for a check`() {
        val time = VirtualTime()
        val engine = SplitPollEngine()
        engine.onForeground(time.nowMs)
        assertNull(engine.nextDelayMs(time.nowMs))
        assertFalse(engine.beginCheck(time.nowMs))
        engine.requestImmediate(time.nowMs + 5_000L)
        engine.setSplitVisible(true, time.nowMs + 5_000L)
        assertNull(engine.nextDelayMs(time.nowMs + 5_000L))
    }
}
