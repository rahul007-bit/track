package app.track.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

internal sealed interface SplitPollOutcome {
    data object Ok : SplitPollOutcome
    data object Unauthorized : SplitPollOutcome

    /** The server has no `/v1/changes` endpoint (404): stop polling for this session. */
    data object Unsupported : SplitPollOutcome
    data class Failed(val retryAfterMs: Long? = null) : SplitPollOutcome
}

internal const val SPLIT_POLL_VISIBLE_MS = 5_000L
internal const val SPLIT_POLL_HIDDEN_MS = 30_000L
internal const val SPLIT_POLL_MAX_BACKOFF_MS = 60_000L

/**
 * Pure polling state: when the next change check is due. Timing decisions take [nowMs] so tests
 * can drive it on a virtual clock; the real loop only sleeps until [nextDelayMs]. Called from the
 * main thread and the polling coroutine, hence the locking.
 */
internal class SplitPollEngine(
    private val visibleIntervalMs: Long = SPLIT_POLL_VISIBLE_MS,
    private val hiddenIntervalMs: Long = SPLIT_POLL_HIDDEN_MS,
    private val maxBackoffMs: Long = SPLIT_POLL_MAX_BACKOFF_MS,
) {
    @Volatile
    var foreground: Boolean = false
        private set
    @Volatile
    var splitVisible: Boolean = false
        private set
    var signedIn: Boolean = false
        private set
    @Volatile
    var disabled: Boolean = false
        private set
    var failures: Int = 0
        private set
    var inFlight: Boolean = false
        private set
    private var retryAfterMs: Long? = null
    private var dueImmediately = false
    private var lastCheckAtMs: Long? = null
    private var nextCheckAtMs: Long? = null

    val active: Boolean get() = foreground && signedIn && !disabled && !inFlight

    @Synchronized
    fun onForeground(nowMs: Long) {
        if (foreground) return
        foreground = true
        failures = 0
        retryAfterMs = null
        scheduleImmediate(nowMs)
    }

    @Synchronized
    fun onBackground() {
        foreground = false
        dueImmediately = false
        failures = 0
        retryAfterMs = null
        lastCheckAtMs = null
        nextCheckAtMs = null
    }

    @Synchronized
    fun setSignedIn(value: Boolean, nowMs: Long) {
        if (signedIn == value) return
        signedIn = value
        if (value) {
            failures = 0
            retryAfterMs = null
            if (foreground && !disabled) scheduleImmediate(nowMs)
        } else {
            dueImmediately = false
            nextCheckAtMs = null
        }
    }

    @Synchronized
    fun setSplitVisible(visible: Boolean, nowMs: Long) {
        if (splitVisible == visible) return
        splitVisible = visible
        if (!foreground || !signedIn || disabled || inFlight) return
        if (visible) {
            scheduleImmediate(nowMs)
        } else if (!dueImmediately && lastCheckAtMs != null) {
            nextCheckAtMs = maxOf(nowMs, lastCheckAtMs!! + currentDelayMs())
        } else if (dueImmediately) {
            nextCheckAtMs = nowMs
        }
    }

    /** A Split page opened: check now without waiting for the interval. */
    @Synchronized
    fun requestImmediate(nowMs: Long) {
        if (!foreground || !signedIn || disabled) return
        scheduleImmediate(nowMs)
    }

    private fun scheduleImmediate(nowMs: Long) {
        dueImmediately = true
        nextCheckAtMs = nowMs
    }

    /** Milliseconds until the next check, 0 when due now, null when polling is stopped or busy. */
    @Synchronized
    fun nextDelayMs(nowMs: Long): Long? {
        if (!foreground || !signedIn || disabled || inFlight) return null
        if (dueImmediately) return 0L
        val next = nextCheckAtMs ?: return 0L
        return (next - nowMs).coerceAtLeast(0L)
    }

    @Synchronized
    fun beginCheck(nowMs: Long): Boolean {
        if (!foreground || !signedIn || disabled || inFlight) return false
        inFlight = true
        dueImmediately = false
        lastCheckAtMs = nowMs
        return true
    }

    @Synchronized
    fun finishCheck(outcome: SplitPollOutcome, nowMs: Long) {
        inFlight = false
        when (outcome) {
            SplitPollOutcome.Ok -> {
                failures = 0
                retryAfterMs = null
                nextCheckAtMs = if (foreground && signedIn && !disabled) nowMs + currentDelayMs() else null
            }

            SplitPollOutcome.Unauthorized -> {
                signedIn = false
                dueImmediately = false
                nextCheckAtMs = null
            }

            SplitPollOutcome.Unsupported -> {
                disabled = true
                dueImmediately = false
                nextCheckAtMs = null
            }

            is SplitPollOutcome.Failed -> {
                failures++
                retryAfterMs = outcome.retryAfterMs?.takeIf { it > 0L }
                nextCheckAtMs = if (foreground && signedIn && !disabled) nowMs + currentDelayMs() else null
            }
        }
    }

    private fun currentDelayMs(): Long {
        val base = if (splitVisible) visibleIntervalMs else hiddenIntervalMs
        var backoff = base
        if (failures > 0) {
            repeat(failures) {
                backoff = if (backoff >= maxBackoffMs) maxBackoffMs else minOf(maxBackoffMs, backoff * 2)
            }
        }
        return maxOf(backoff, retryAfterMs ?: 0L)
    }
}

/**
 * Runs [check] whenever [engine] says a check is due. One coroutine means checks never overlap,
 * and the delay always sits outside the sync mutex held by [check] itself.
 */
internal class SplitPoller(
    private val scope: CoroutineScope,
    private val engine: SplitPollEngine,
    private val nowMs: () -> Long,
    private val check: suspend () -> SplitPollOutcome,
) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch { loop() }
    }

    fun wake() {
        wake.trySend(Unit)
    }

    private suspend fun loop() {
        while (currentCoroutineContext().isActive) {
            val wait = engine.nextDelayMs(nowMs())
            if (wait == null) {
                wake.receive()
                continue
            }
            if (wait > 0L) {
                val woke = withTimeoutOrNull(wait) { wake.receive() }
                if (woke != null) continue
            }
            val startedAt = nowMs()
            if (!engine.beginCheck(startedAt)) continue
            val outcome = try {
                check()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                SplitPollOutcome.Failed()
            }
            engine.finishCheck(outcome, nowMs())
        }
    }
}
