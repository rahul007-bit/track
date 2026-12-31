package app.track.app.ui

import app.track.app.ScanState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScanStatusBannerTest {

    @Test
    fun `an automatic catch-up never shows a banner`() {
        assertFalse(
            shouldShowBanner(
                ScanState.Running(
                    label = "Catch-up",
                    processed = 1,
                    total = 2,
                    newTransactions = 0,
                    newNeedsReview = 0,
                    silent = true,
                ),
            ),
        )
        assertFalse(
            shouldShowBanner(
                ScanState.Completed(
                    label = "Catch-up",
                    processed = 2,
                    newTransactions = 3,
                    newNeedsReview = 4,
                    isAutoCatchup = true,
                    silent = true,
                ),
            ),
        )
        assertFalse(shouldShowBanner(ScanState.Failed("boom", silent = true)))
    }

    @Test
    fun `user-initiated scans keep their progress and summary banners`() {
        assertTrue(
            shouldShowBanner(
                ScanState.Running(
                    label = "All SMS",
                    processed = 1,
                    total = 2,
                    newTransactions = 0,
                    newNeedsReview = 0,
                ),
            ),
        )
        assertTrue(
            shouldShowBanner(
                ScanState.Completed(
                    label = "All SMS",
                    processed = 2,
                    newTransactions = 3,
                    newNeedsReview = 4,
                    isAutoCatchup = false,
                ),
            ),
        )
        assertTrue(shouldShowBanner(ScanState.Failed("boom")))
    }

    @Test
    fun `an idle scan shows nothing`() {
        assertFalse(shouldShowBanner(ScanState.Idle))
    }

    @Test
    fun `running title reads as a phrase with formatted counts`() {
        val scan = ScanState.Running(
            label = "Checking your messages again",
            processed = 3,
            total = 10,
            newTransactions = 0,
            newNeedsReview = 0,
        )
        assertEquals("Checking your messages again · 3 / 10", scanRunningTitle(scan))

        val tidying = scan.copy(
            phase = "Tidying review",
            processed = 4_500,
            total = 24_000,
        )
        assertEquals("Tidying review · 4,500 / 24,000", scanRunningTitle(tidying))
    }

    @Test
    fun `completed summary formats counts and reads plainly`() {
        val completed = ScanState.Completed(
            label = "All SMS",
            processed = 87_585,
            newTransactions = 40_329,
            newNeedsReview = 5_188,
            isAutoCatchup = false,
        )
        assertEquals(
            "87,585 SMS checked • 40,329 new • 5,188 to review",
            scanCompletedSummary(completed),
        )
    }
}
