package app.track.app

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanPolicyTest {

    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 6, 1)
    private val twelveMonthFloor = Instant.parse("2025-06-01T00:00:00Z").toEpochMilli()

    @Test
    fun `an inbox at the cap is rescanned in full`() {
        val plan = rulesUpgradePlan(
            inboxCount = RULES_RESCAN_ALL_LIMIT,
            newestCutoffMs = null,
            zone = zone,
            today = today,
        )

        assertNull(plan.fromMs)
        assertEquals(RULES_SCAN_ALL, plan.scope)
    }

    @Test
    fun `a stale small cached count cannot widen a large rules rescan`() {
        val plan = rulesUpgradeBounds(
            census = InboxCensus(totalRows = 80_000, newestCutoffMs = null),
            storedInboxCount = 40_000,
            zone = zone,
            today = today,
        )

        assertEquals(RULES_SCAN_12M, plan.scope)
        assertEquals(twelveMonthFloor, plan.fromMs)
    }

    @Test
    fun `a stale large cached count cannot force a cap on a small inbox`() {
        val plan = rulesUpgradeBounds(
            census = InboxCensus(totalRows = 40_000, newestCutoffMs = null),
            storedInboxCount = 80_000,
            zone = zone,
            today = today,
        )

        assertNull(plan.fromMs)
        assertEquals(RULES_SCAN_ALL, plan.scope)
    }

    @Test
    fun `a failed census caps instead of trusting a small cached count`() {
        val plan = rulesUpgradeBounds(
            census = null,
            storedInboxCount = 500,
            zone = zone,
            today = today,
        )

        assertEquals(RULES_SCAN_12M, plan.scope)
        assertEquals(twelveMonthFloor, plan.fromMs)
    }

    @Test
    fun `one SMS over the cap is limited to the newest slice`() {
        val newestCutoff = Instant.parse("2026-05-20T00:00:00Z").toEpochMilli()

        val plan = rulesUpgradePlan(
            inboxCount = RULES_RESCAN_ALL_LIMIT + 1,
            newestCutoffMs = newestCutoff,
            zone = zone,
            today = today,
        )

        assertEquals(newestCutoff, plan.fromMs)
        assertEquals(RULES_SCAN_12M, plan.scope)
        assertEquals(RULES_SCAN_LABEL, plan.label)
    }

    @Test
    fun `the twelve month floor wins when the newest slice starts earlier`() {
        val plan = rulesUpgradePlan(
            inboxCount = 80_000,
            newestCutoffMs = Instant.parse("2024-01-01T00:00:00Z").toEpochMilli(),
            zone = zone,
            today = today,
        )

        assertEquals(twelveMonthFloor, plan.fromMs)
        assertEquals(RULES_SCAN_12M, plan.scope)
    }

    @Test
    fun `a large inbox without a cutoff still keeps the twelve month floor`() {
        val plan = rulesUpgradePlan(
            inboxCount = 80_000,
            newestCutoffMs = null,
            zone = zone,
            today = today,
        )

        assertEquals(twelveMonthFloor, plan.fromMs)
    }

    @Test
    fun `an unknown inbox count is treated as large`() {
        val plan = rulesUpgradePlan(
            inboxCount = -1,
            newestCutoffMs = null,
            zone = zone,
            today = today,
        )

        assertEquals(RULES_SCAN_12M, plan.scope)
    }

    @Test
    fun `an empty inbox is rescanned in full`() {
        val plan = rulesUpgradePlan(
            inboxCount = 0,
            newestCutoffMs = null,
            zone = zone,
            today = today,
        )

        assertNull(plan.fromMs)
    }

    @Test
    fun `no new SMS skips the automatic catch-up`() {
        assertFalse(
            shouldRunAutoCatchup(
                hasNewSms = { false },
                attemptedThisSession = false,
                lastAttemptMs = 0L,
                nowMs = 1_000L,
            ),
        )
    }

    @Test
    fun `new SMS on the first attempt runs the catch-up`() {
        assertTrue(
            shouldRunAutoCatchup(
                hasNewSms = { true },
                attemptedThisSession = false,
                lastAttemptMs = 0L,
                nowMs = 1_000L,
            ),
        )
    }

    @Test
    fun `a throttled catch-up never runs the inbox count query`() {
        var checked = false
        val allowed = shouldRunAutoCatchup(
            hasNewSms = { checked = true; true },
            attemptedThisSession = true,
            lastAttemptMs = 0L,
            nowMs = 1_000L,
        )

        assertFalse(allowed)
        assertFalse(checked)
    }

    @Test
    fun `a session only attempts one catch-up`() {
        assertFalse(
            shouldRunAutoCatchup(
                hasNewSms = { true },
                attemptedThisSession = true,
                lastAttemptMs = 0L,
                nowMs = 1_000L,
            ),
        )
    }

    @Test
    fun `an attempt inside the cooldown is skipped`() {
        assertFalse(
            shouldRunAutoCatchup(
                hasNewSms = { true },
                attemptedThisSession = false,
                lastAttemptMs = 1_000L,
                nowMs = 1_000L + 60_000L,
            ),
        )
    }

    @Test
    fun `an attempt after the cooldown runs again`() {
        assertTrue(
            shouldRunAutoCatchup(
                hasNewSms = { true },
                attemptedThisSession = false,
                lastAttemptMs = 1_000L,
                nowMs = 1_000L + AUTO_CATCHUP_COOLDOWN_MS,
            ),
        )
    }

    @Test
    fun `an interrupted catch-up waits out the cooldown before retrying`() {
        assertFalse(shouldResumeAutoCatchup(attemptedThisSession = false, lastAttemptMs = 1_000L, nowMs = 2_000L))
        assertFalse(shouldResumeAutoCatchup(attemptedThisSession = true, lastAttemptMs = 0L, nowMs = 2_000L))
        assertTrue(
            shouldResumeAutoCatchup(
                attemptedThisSession = false,
                lastAttemptMs = 1_000L,
                nowMs = 1_000L + AUTO_CATCHUP_COOLDOWN_MS,
            ),
        )
    }

    @Test
    fun `open ended watermark never moves backwards`() {
        assertEquals(5_000L, nextOpenEndedWatermark(5_000L, newestSeenMs = 1_000L, scanStartedMs = 2_000L))
    }

    @Test
    fun `the newest seen SMS wins when it is ahead`() {
        assertEquals(9_000L, nextOpenEndedWatermark(1_000L, newestSeenMs = 9_000L, scanStartedMs = 2_000L))
    }

    @Test
    fun `an empty window falls back to the scan start`() {
        assertEquals(2_000L, nextOpenEndedWatermark(0L, newestSeenMs = null, scanStartedMs = 2_000L))
    }

    @Test
    fun `a no-op auto catch-up skips the link reconcile`() {
        assertFalse(shouldReconcileAfterScan(ScanWindow.AutoCatchup, newTransactions = 0))
        assertTrue(shouldReconcileAfterScan(ScanWindow.AutoCatchup, newTransactions = 1))
    }

    @Test
    fun `every other window reconciles even without new transactions`() {
        val windows = listOf(
            ScanWindow.AutoLegacyBackfill,
            ScanWindow.RulesUpgrade,
            ScanWindow.Last30Days,
            ScanWindow.Last90Days,
            ScanWindow.LastYear,
            ScanWindow.AllTime,
            ScanWindow.CustomRange(0L, 1L),
            ScanWindow.Senders(setOf("AD-SLCBNK-S")),
        )
        for (window in windows) {
            assertTrue(shouldReconcileAfterScan(window, newTransactions = 0), window.toString())
        }
    }

    @Test
    fun `a worker slice yields on rows or on elapsed time`() {
        assertFalse(shouldYieldSlice(rowsThisSlice = 1_000, elapsedMs = 1_000L))
        assertTrue(shouldYieldSlice(rowsThisSlice = 20_000, elapsedMs = 1_000L))
        assertTrue(shouldYieldSlice(rowsThisSlice = 10, elapsedMs = 4L * 60L * 1000L))
    }

    @Test
    fun `a skipped onboarding scan never triggers an automatic rules rescan`() {
        assertFalse(
            shouldRunRulesUpgrade(
                storedRulesRevision = 0,
                effectiveRulesRevision = CatchupScanner.RULES_REVISION,
                inboxImportEnabled = false,
            ),
        )
        assertFalse(
            shouldRunRulesUpgrade(
                storedRulesRevision = CatchupScanner.RULES_REVISION,
                effectiveRulesRevision = CatchupScanner.RULES_REVISION + 1,
                inboxImportEnabled = false,
            ),
        )
    }

    @Test
    fun `rules rescan runs only when the inbox import is enabled and rules changed`() {
        assertTrue(
            shouldRunRulesUpgrade(
                storedRulesRevision = CatchupScanner.RULES_REVISION,
                effectiveRulesRevision = CatchupScanner.RULES_REVISION + 1,
                inboxImportEnabled = true,
            ),
        )
        assertFalse(
            shouldRunRulesUpgrade(
                storedRulesRevision = CatchupScanner.RULES_REVISION,
                effectiveRulesRevision = CatchupScanner.RULES_REVISION,
                inboxImportEnabled = true,
            ),
        )
        assertFalse(
            shouldRunRulesUpgrade(
                storedRulesRevision = CatchupScanner.RULES_REVISION + 1,
                effectiveRulesRevision = CatchupScanner.RULES_REVISION,
                inboxImportEnabled = true,
            ),
        )
    }

    @Test
    fun `only user started scans opt the inbox into import`() {
        assertTrue(isUserInitiatedScan(ScanWindow.Last30Days))
        assertTrue(isUserInitiatedScan(ScanWindow.Last90Days))
        assertTrue(isUserInitiatedScan(ScanWindow.LastYear))
        assertTrue(isUserInitiatedScan(ScanWindow.AllTime))
        assertTrue(isUserInitiatedScan(ScanWindow.CustomRange(1L, 2L)))
        assertTrue(isUserInitiatedScan(ScanWindow.Senders(setOf("AD-BANK-S"))))

        assertFalse(isUserInitiatedScan(ScanWindow.AutoCatchup))
        assertFalse(isUserInitiatedScan(ScanWindow.AutoLegacyBackfill))
        assertFalse(isUserInitiatedScan(ScanWindow.RulesUpgrade))
    }

    @Test
    fun `only a rules rescan or a full manual scan stores the new rules revision`() {
        assertTrue(shouldStoreRulesRevision(ScanWindow.RulesUpgrade))
        assertTrue(shouldStoreRulesRevision(ScanWindow.AllTime))

        assertFalse(shouldStoreRulesRevision(ScanWindow.Last30Days))
        assertFalse(shouldStoreRulesRevision(ScanWindow.Last90Days))
        assertFalse(shouldStoreRulesRevision(ScanWindow.LastYear))
        assertFalse(shouldStoreRulesRevision(ScanWindow.AutoCatchup))
        assertFalse(shouldStoreRulesRevision(ScanWindow.AutoLegacyBackfill))
        assertFalse(shouldStoreRulesRevision(ScanWindow.CustomRange(0L, 1L)))
        assertFalse(shouldStoreRulesRevision(ScanWindow.Senders(setOf("AD-BANK-S"))))
    }

    @Test
    fun `existing installs default to import enabled while a fresh skip stays disabled`() {
        assertFalse(defaultInboxImportEnabled(onboardingComplete = false, rulesRevision = 0))
        assertFalse(defaultInboxImportEnabled(onboardingComplete = false, rulesRevision = CatchupScanner.RULES_REVISION))
        assertFalse(defaultInboxImportEnabled(onboardingComplete = true, rulesRevision = 0))
        assertTrue(defaultInboxImportEnabled(onboardingComplete = true, rulesRevision = CatchupScanner.RULES_REVISION))
    }
}
