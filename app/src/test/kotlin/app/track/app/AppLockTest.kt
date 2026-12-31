package app.track.app

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppLockTest {

    @Test
    fun `no recorded background trip keeps the session`() {
        assertFalse(AppLock.shouldRelock(backgroundedAtElapsed = null, nowElapsed = 500_000L))
    }

    @Test
    fun `short trip stays unlocked`() {
        assertFalse(AppLock.shouldRelock(backgroundedAtElapsed = 1_000L, nowElapsed = 2_000L))
    }

    @Test
    fun `exactly the grace period stays unlocked`() {
        assertFalse(
            AppLock.shouldRelock(
                backgroundedAtElapsed = 1_000L,
                nowElapsed = 1_000L + AppLock.GRACE_MS,
            ),
        )
    }

    @Test
    fun `one millisecond past the grace period relocks`() {
        assertTrue(
            AppLock.shouldRelock(
                backgroundedAtElapsed = 1_000L,
                nowElapsed = 1_000L + AppLock.GRACE_MS + 1,
            ),
        )
    }

    @Test
    fun `long background trip relocks`() {
        assertTrue(AppLock.shouldRelock(backgroundedAtElapsed = 1_000L, nowElapsed = 121_000L))
    }

    @Test
    fun `elapsed clock moving backwards relocks`() {
        assertTrue(AppLock.shouldRelock(backgroundedAtElapsed = 50_000L, nowElapsed = 1_000L))
    }

    @Test
    fun `custom grace period is honoured`() {
        assertFalse(
            AppLock.shouldRelock(
                backgroundedAtElapsed = 10_000L,
                nowElapsed = 15_000L,
                graceMs = 10_000L,
            ),
        )
        assertTrue(
            AppLock.shouldRelock(
                backgroundedAtElapsed = 10_000L,
                nowElapsed = 20_001L,
                graceMs = 10_000L,
            ),
        )
    }
}
