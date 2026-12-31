package app.track.app

/**
 * Grace window for the app lock: leaving track for up to a minute (share sheet,
 * file picker, permission dialog, app settings) keeps the session unlocked.
 * Time is measured with elapsedRealtime, so time spent in deep sleep counts.
 */
object AppLock {
    const val GRACE_MS: Long = 60_000L

    /**
     * True when the app has been in the background for longer than [graceMs].
     * A missing timestamp means no background trip happened in this process.
     * A negative gap means elapsedRealtime restarted (reboot), so lock again.
     */
    fun shouldRelock(
        backgroundedAtElapsed: Long?,
        nowElapsed: Long,
        graceMs: Long = GRACE_MS,
    ): Boolean {
        if (backgroundedAtElapsed == null) return false
        return nowElapsed - backgroundedAtElapsed !in 0..graceMs
    }
}
