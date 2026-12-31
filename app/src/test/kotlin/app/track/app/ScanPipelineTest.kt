package app.track.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ScanPipelineTest {

    @Test
    fun `first progress callback publishes immediately`() {
        val ticker = ScanProgressTicker(intervalMs = 250)

        assertTrue(ticker.shouldPublish(processed = 1, total = 100, nowMs = 0))
    }

    @Test
    fun `progress inside the interval is throttled`() {
        val ticker = ScanProgressTicker(intervalMs = 250)
        ticker.shouldPublish(processed = 1, total = 100, nowMs = 1_000)

        assertFalse(ticker.shouldPublish(processed = 10, total = 100, nowMs = 1_100))
        assertFalse(ticker.shouldPublish(processed = 20, total = 100, nowMs = 1_249))
        assertTrue(ticker.shouldPublish(processed = 30, total = 100, nowMs = 1_250))
        assertFalse(ticker.shouldPublish(processed = 40, total = 100, nowMs = 1_300))
    }

    @Test
    fun `final row always publishes`() {
        val ticker = ScanProgressTicker(intervalMs = 250)
        ticker.shouldPublish(processed = 1, total = 100, nowMs = 1_000)

        assertTrue(ticker.shouldPublish(processed = 100, total = 100, nowMs = 1_010))
    }

    @Test
    fun `empty window publishes its completed state`() {
        val ticker = ScanProgressTicker(intervalMs = 250)

        assertTrue(ticker.shouldPublish(processed = 0, total = 0, nowMs = 0))
    }

    @Test
    fun `tally counts only newly inserted rows and bills`() {
        val tally = ScanTally()
            .plus(IngestReport(IngestResult.TRANSACTION_NEW, isBill = true))
            .plus(IngestReport(IngestResult.TRANSACTION_NEW))
            .plus(IngestReport(IngestResult.NEEDS_REVIEW_NEW))
            .plus(IngestReport(IngestResult.TRANSACTION_DUPLICATE))
            .plus(IngestReport(IngestResult.NEEDS_REVIEW_DUPLICATE))
            .plus(IngestReport(IngestResult.IGNORED))

        assertEquals(2, tally.newTransactions)
        assertEquals(1, tally.newNeedsReview)
        assertEquals(1, tally.newBills)
    }

    @Test
    fun `scan slice rethrows CancellationException without calling onFailure`() = runBlocking {
        var failedCalled = false
        assertFailsWith<CancellationException> {
            runScanSliceAttempt(
                silent = false,
                onFailure = { _, _ -> failedCalled = true },
                block = { throw CancellationException("Job was cancelled") },
            )
        }
        assertFalse(failedCalled)
    }

    @Test
    fun `scan slice converts non-cancellation errors to Failed outcome`() = runBlocking {
        var capturedMessage: String? = null
        var capturedSilent: Boolean? = null
        val outcome = runScanSliceAttempt(
            silent = true,
            onFailure = { msg, silent ->
                capturedMessage = msg
                capturedSilent = silent
            },
            block = { error("Cursor read error") },
        )
        val failed = assertIs<ScanSliceOutcome.Failed>(outcome)
        assertEquals("Cursor read error", failed.message)
        assertEquals("Cursor read error", capturedMessage)
        assertEquals(true, capturedSilent)
    }

    @Test
    fun `checkpoint with older rules or ascending order triggers restart`() {
        val fresh = ScanCheckpoint(
            windowKey = ScanCheckpoint.KEY_ALL_TIME,
            bounds = ScanBounds(fromMs = null, toMs = null, label = "All SMS"),
            scanStartedMs = 1_000L,
            rulesRevision = 15,
            descending = true,
        )
        assertFalse(needsRestartForUpgrade(fresh, effectiveRevision = 15))
        assertTrue(needsRestartForUpgrade(fresh.copy(rulesRevision = 14), effectiveRevision = 15))
        assertTrue(needsRestartForUpgrade(fresh.copy(descending = false), effectiveRevision = 15))
    }
}
