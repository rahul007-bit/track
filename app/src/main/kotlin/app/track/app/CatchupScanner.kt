package app.track.app

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.SystemClock
import android.provider.Telephony
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.track.app.ui.AppAccent
import app.track.app.ui.AppThemePalette
import app.track.app.ui.accentForStored
import app.track.app.ui.paletteForStored
import app.track.core.parser.CardBillingConfig
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val KEY_STARTUP_MAINTENANCE_STAMP = "startup_maintenance_stamp"
private const val STARTUP_MAINTENANCE_STAMP = "18_1"

sealed interface ScanWindow {
    data object AutoCatchup : ScanWindow
    data object AutoLegacyBackfill : ScanWindow
    data object RulesUpgrade : ScanWindow
    data object Last30Days : ScanWindow
    data object Last90Days : ScanWindow
    data object LastYear : ScanWindow
    data object AllTime : ScanWindow
    data class CustomRange(val startMs: Long, val endMs: Long) : ScanWindow
    data class Senders(val senders: Set<String>) : ScanWindow
}

sealed interface ScanState {
    data object Idle : ScanState

    data class Running(
        val label: String,
        val processed: Int,
        val total: Int,
        val newTransactions: Int,
        val newNeedsReview: Int,
        val newBills: Int = 0,
        /** Automatic catch-up: progress exists but screens show no banner. */
        val silent: Boolean = false,
        /** Post-scan step (e.g. "Tidying review") whose own progress replaces the window label. */
        val phase: String? = null,
    ) : ScanState {
        val displayLabel: String get() = phase ?: label
    }

    data class Completed(
        val label: String,
        val processed: Int,
        val newTransactions: Int,
        val newNeedsReview: Int,
        val isAutoCatchup: Boolean,
        val newBills: Int = 0,
        val silent: Boolean = false,
    ) : ScanState

    data class Failed(
        val message: String,
        val silent: Boolean = false,
    ) : ScanState
}

/**
 * A no-op auto catch-up only re-reads SMS already captured, so it cannot change
 * link pairs and skips the full-table reconcile. User-initiated scans and the
 * rules/legacy rescans still reconcile before the scan is reported done.
 */
internal fun shouldReconcileAfterScan(window: ScanWindow, newTransactions: Int): Boolean =
    window !is ScanWindow.AutoCatchup || newTransactions > 0

/**
 * Only a scan covering at least the automatic rescan's range may store the new
 * rules revision; a short manual scan must not cancel that rescan.
 */
internal fun shouldStoreRulesRevision(window: ScanWindow): Boolean =
    window is ScanWindow.RulesUpgrade || window is ScanWindow.AllTime

/** Only user-started scans opt an inbox into automatic rules rescans. */
internal fun isUserInitiatedScan(window: ScanWindow): Boolean = when (window) {
    ScanWindow.AutoCatchup,
    ScanWindow.AutoLegacyBackfill,
    ScanWindow.RulesUpgrade -> false
    ScanWindow.Last30Days,
    ScanWindow.Last90Days,
    ScanWindow.LastYear,
    ScanWindow.AllTime,
    is ScanWindow.CustomRange,
    is ScanWindow.Senders -> true
}

/**
 * Installs that already scanned under older rules keep automatic rules rescans.
 * A fresh install that skips the inbox scan stays opted out until a manual scan.
 */
internal fun defaultInboxImportEnabled(onboardingComplete: Boolean, rulesRevision: Int): Boolean =
    onboardingComplete && rulesRevision > 0

internal fun shouldRunRulesUpgrade(
    storedRulesRevision: Int,
    effectiveRulesRevision: Int,
    inboxImportEnabled: Boolean,
): Boolean = inboxImportEnabled && storedRulesRevision < effectiveRulesRevision

/** Open-ended scans only ever move the watermark forward, even if onboarding advanced it mid-scan. */
internal fun nextOpenEndedWatermark(
    currentWatermarkMs: Long,
    newestSeenMs: Long?,
    scanStartedMs: Long,
): Long = maxOf(currentWatermarkMs, newestSeenMs ?: scanStartedMs)

/** Auto catch-up is throttled so a failing or repeated resume does not retry every open. */
internal const val AUTO_CATCHUP_COOLDOWN_MS = 15L * 60L * 1000L

/**
 * A resume catch-up only runs when the inbox actually has SMS newer than the
 * watermark and neither this session nor the cooldown already made an attempt.
 * [hasNewSms] is checked last so a throttled call skips the inbox query.
 */
internal fun shouldRunAutoCatchup(
    hasNewSms: () -> Boolean,
    attemptedThisSession: Boolean,
    lastAttemptMs: Long,
    nowMs: Long,
    cooldownMs: Long = AUTO_CATCHUP_COOLDOWN_MS,
): Boolean =
    !attemptedThisSession &&
        (lastAttemptMs <= 0L || nowMs - lastAttemptMs >= cooldownMs) &&
        hasNewSms()

/** Same throttle for an interrupted catch-up: failures wait out the cooldown instead of retrying per resume. */
internal fun shouldResumeAutoCatchup(
    attemptedThisSession: Boolean,
    lastAttemptMs: Long,
    nowMs: Long,
    cooldownMs: Long = AUTO_CATCHUP_COOLDOWN_MS,
): Boolean =
    !attemptedThisSession && (lastAttemptMs <= 0L || nowMs - lastAttemptMs >= cooldownMs)

/** Automatic rules rescans never walk a whole large inbox. */
internal const val RULES_RESCAN_ALL_LIMIT = 50_000
private const val RULES_RESCAN_RECENT_DAYS = 365L
internal const val RULES_SCAN_ALL = "all"
internal const val RULES_SCAN_12M = "12m"
internal const val RULES_SCAN_LABEL = "Checking your messages again — last 12 months / 50,000 SMS"

internal data class RulesUpgradePlan(
    val fromMs: Long?,
    val scope: String,
    val label: String,
)

/** Fresh inbox measurement taken right before an automatic rules rescan. */
internal data class InboxCensus(
    val totalRows: Int,
    /** DATE of the oldest row in the newest-50k slice; null when the inbox fits. */
    val newestCutoffMs: Long?,
)

/**
 * Bounds for the automatic rules rescan, decided on a fresh [InboxCensus].
 * [storedInboxCount] is the value an earlier full scan cached; it is deliberately
 * ignored because SMS received since then are invisible to it — trusting a stale
 * 40k cache on an 80k inbox would run an all-time scan. A failed census (null)
 * caps conservatively instead of falling back to the cache.
 */
internal fun rulesUpgradeBounds(
    census: InboxCensus?,
    storedInboxCount: Int,
    zone: ZoneId,
    today: LocalDate = LocalDate.now(zone),
): RulesUpgradePlan = rulesUpgradePlan(
    inboxCount = census?.totalRows ?: -1,
    newestCutoffMs = census?.newestCutoffMs,
    zone = zone,
    today = today,
)

/**
 * The automatic rules-change rescan is capped: at most the newest
 * [RULES_RESCAN_ALL_LIMIT] SMS and never older than [RULES_RESCAN_RECENT_DAYS].
 * An inbox within the limit is rescanned in full. [inboxCount] must be a fresh
 * census count, never a persisted cache. A manual "All SMS" scan never uses this
 * plan.
 */
internal fun rulesUpgradePlan(
    inboxCount: Int,
    newestCutoffMs: Long?,
    zone: ZoneId,
    today: LocalDate = LocalDate.now(zone),
): RulesUpgradePlan {
    if (inboxCount in 0..RULES_RESCAN_ALL_LIMIT) {
        return RulesUpgradePlan(fromMs = null, scope = RULES_SCAN_ALL, label = "Checking your messages again")
    }
    val recentFloorMs = today.minusDays(RULES_RESCAN_RECENT_DAYS)
        .atStartOfDay(zone)
        .toInstant()
        .toEpochMilli()
    return RulesUpgradePlan(
        fromMs = maxOf(recentFloorMs, newestCutoffMs ?: recentFloorMs),
        scope = RULES_SCAN_12M,
        label = RULES_SCAN_LABEL,
    )
}

/** A worker slice yields between chunks so WorkManager never hits its execution limit. */
internal fun shouldYieldSlice(rowsThisSlice: Int, elapsedMs: Long): Boolean =
    rowsThisSlice >= SCAN_SLICE_MAX_ROWS || elapsedMs >= SCAN_SLICE_MAX_MS

private const val SCAN_SLICE_MAX_MS = 4L * 60L * 1000L
private const val SCAN_SLICE_MAX_ROWS = 20_000
private const val CHECKPOINT_EVERY_ROWS = 500

/**
 * Inbox scanner that complements the live broadcast receiver. It owns the
 * watermark and the persisted checkpoint; execution runs in [ScanWorker] so a
 * long import survives the activity being closed.
 */
class CatchupScanner(
    private val context: Context,
    private val ingestor: SmsIngestor,
) {
    private val prefs = context.getSharedPreferences(LauncherIcon.PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prepareMutex = Mutex()
    private val autoTriggerMutex = Mutex()
    @Volatile
    private var autoCatchupAttemptedThisSession = false
    @Volatile
    private var sliceActive = false

    private val _hasWatermark = MutableStateFlow(readWatermark() > 0L)
    val hasWatermark: StateFlow<Boolean> = _hasWatermark.asStateFlow()

    private val _onboardingComplete = MutableStateFlow(prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false))
    val onboardingComplete: StateFlow<Boolean> = _onboardingComplete.asStateFlow()

    private val _themePalette = MutableStateFlow(readThemePalette())
    val themePalette: StateFlow<AppThemePalette> = _themePalette.asStateFlow()

    private val _accent = MutableStateFlow(readAccent())
    val accent: StateFlow<AppAccent> = _accent.asStateFlow()

    private val _amountsHidden = MutableStateFlow(prefs.getBoolean(KEY_AMOUNTS_HIDDEN, true))
    val amountsHidden: StateFlow<Boolean> = _amountsHidden.asStateFlow()

    private val _splitSetupDismissed = MutableStateFlow(prefs.getBoolean(KEY_SPLIT_SETUP_DISMISSED, false))
    val splitSetupDismissed: StateFlow<Boolean> = _splitSetupDismissed.asStateFlow()

    private val _launcherIcon = MutableStateFlow(readLauncherIcon())
    val launcherIcon: StateFlow<LauncherIcon> = _launcherIcon.asStateFlow()

    private val _biometricLock = MutableStateFlow(prefs.getBoolean(KEY_BIOMETRIC_LOCK, false))
    val biometricLock: StateFlow<Boolean> = _biometricLock.asStateFlow()

    private val _reviewSeenAtMs = MutableStateFlow(prefs.getLong(KEY_REVIEW_SEEN_AT_MS, 0L))
    val reviewSeenAtMs: StateFlow<Long> = _reviewSeenAtMs.asStateFlow()

    private val _cardBillingConfigs = MutableStateFlow(readCardBillingConfigs())
    val cardBillingConfigs: StateFlow<Map<String, CardBillingConfig>> = _cardBillingConfigs.asStateFlow()

    private val _state = MutableStateFlow(restoredState())
    val state: StateFlow<ScanState> = _state.asStateFlow()

    init {
        // A progress notification can outlive the process that posted it.
        if (readCheckpoint() == null) ScanNotifications.cancel(context)
    }

    fun setThemePalette(palette: AppThemePalette) {
        prefs.edit().putString(KEY_THEME_PALETTE, palette.name).apply()
        _themePalette.value = palette
    }

    fun setAccent(accent: AppAccent) {
        prefs.edit().putString(KEY_ACCENT, accent.name).apply()
        _accent.value = accent
    }

    fun setAmountsHidden(hidden: Boolean) {
        prefs.edit().putBoolean(KEY_AMOUNTS_HIDDEN, hidden).apply()
        _amountsHidden.value = hidden
    }

    fun dismissSplitSetup() {
        prefs.edit().putBoolean(KEY_SPLIT_SETUP_DISMISSED, true).apply()
        _splitSetupDismissed.value = true
    }

    fun setLauncherIcon(icon: LauncherIcon) {
        applyLauncherIcon(icon)
        prefs.edit().putString(LauncherIcon.KEY_ICON, icon.name).apply()
        _launcherIcon.value = icon
    }

    fun setBiometricLock(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BIOMETRIC_LOCK, enabled).apply()
        _biometricLock.value = enabled
    }

    /** Visiting the review page clears the Home prompt until a newer review SMS arrives. */
    fun markReviewSeen(upToMs: Long) {
        if (upToMs <= _reviewSeenAtMs.value) return
        prefs.edit().putLong(KEY_REVIEW_SEEN_AT_MS, upToMs).apply()
        _reviewSeenAtMs.value = upToMs
    }

    fun setCardBillingConfig(cardKey: String, config: CardBillingConfig) {
        val updated = _cardBillingConfigs.value.toMutableMap().apply {
            this[cardKey] = config
        }
        val json = JSONObject().apply {
            for ((key, cfg) in updated) {
                put(
                    key,
                    JSONObject()
                        .put("statementDay", cfg.statementDay)
                        .put("dueDay", cfg.dueDay),
                )
            }
        }.toString()
        prefs.edit().putString(KEY_CARD_CYCLES_JSON, json).apply()
        _cardBillingConfigs.value = updated
    }

    private fun readCardBillingConfigs(): Map<String, CardBillingConfig> {
        val raw = prefs.getString(KEY_CARD_CYCLES_JSON, null) ?: return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            buildMap {
                for (key in root.keys()) {
                    val obj = root.optJSONObject(key) ?: continue
                    val statementDay = obj.optInt("statementDay", CardBillingConfig.DEFAULT_STATEMENT_DAY)
                    val dueDay = obj.optInt("dueDay", CardBillingConfig.DEFAULT_DUE_DAY)
                    if (statementDay in 1..28 && dueDay in 1..28) {
                        put(key, CardBillingConfig(statementDay = statementDay, dueDay = dueDay))
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun readLauncherIcon(): LauncherIcon {
        return LauncherIcon.fromStored(prefs.getString(LauncherIcon.KEY_ICON, null))
    }

    private fun applyLauncherIcon(icon: LauncherIcon) {
        val pm = context.packageManager
        val aliases = LauncherIcon.entries.map { it.alias } + LauncherIcon.legacyAliases
        for (alias in aliases.sortedByDescending { it == icon.alias }) {
            val state = if (alias == icon.alias) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            runCatching {
                pm.setComponentEnabledSetting(
                    ComponentName(context, alias),
                    state,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
    }

    private fun readThemePalette(): AppThemePalette {
        val nightMode = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return paletteForStored(prefs.getString(KEY_THEME_PALETTE, null), isNightMode = nightMode)
    }

    private fun readAccent(): AppAccent = accentForStored(prefs.getString(KEY_ACCENT, null))

    /** Records a rules revision that did not change SMS rules, so no rescan is due on next launch. */
    fun acknowledgeRulesApplied(revision: Int) {
        if (revision > readRulesRevision()) writeRulesRevision(revision)
    }

    fun markOnboardingComplete() {
        // Every finished onboarding needs a watermark, or the resume catch-up never starts.
        if (readWatermark() <= 0L) writeWatermark(System.currentTimeMillis())
        // Baseline the current rules so finishing without a scan never triggers RulesUpgrade.
        if (readRulesRevision() <= 0) writeRulesRevision(Graph.ota.effectiveRulesRevision)
        val editor = prefs.edit()
        if (!prefs.contains(KEY_INBOX_IMPORT_ENABLED)) {
            editor.putBoolean(KEY_INBOX_IMPORT_ENABLED, false)
        }
        editor.putBoolean(KEY_ONBOARDING_COMPLETE, true).apply()
        _onboardingComplete.value = true
    }

    private fun isInboxImportEnabled(): Boolean = prefs.getBoolean(
        KEY_INBOX_IMPORT_ENABLED,
        defaultInboxImportEnabled(
            onboardingComplete = prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false),
            rulesRevision = readRulesRevision(),
        ),
    )

    suspend fun repairSelfTransferStateIfNeeded() {
        if (prefs.getBoolean(KEY_SELF_TRANSFER_REPAIRED, false)) return
        ingestor.resetSelfTransferState()
        prefs.edit().putBoolean(KEY_SELF_TRANSFER_REPAIRED, true).apply()
    }

    suspend fun repairStatementLinksIfNeeded() {
        if (prefs.getBoolean(KEY_STATEMENT_LINKS_REPAIRED, false)) return
        ingestor.resetStatementLinks()
        prefs.edit().putBoolean(KEY_STATEMENT_LINKS_REPAIRED, true).apply()
    }

    /** Collapse existing cross-bank credit copies (e.g. GPay's SBI alert for a Kotak credit) once after upgrade. */
    suspend fun repairCrossBankCreditDuplicatesIfNeeded() {
        if (prefs.getBoolean(KEY_CROSS_BANK_CREDIT_DUP_REPAIRED, false)) return
        ingestor.reconcileLinks()
        prefs.edit().putBoolean(KEY_CROSS_BANK_CREDIT_DUP_REPAIRED, true).apply()
    }

    /** One-time repair for Info payers, stored card-repayment mail rows and learned income defaults. */
    suspend fun repairLearningAndCardMailIfNeeded() {
        if (prefs.getBoolean(KEY_LEARNING_CARD_MAIL_REPAIRED, false)) return
        ingestor.repairLearningAndCardMail()
        prefs.edit().putBoolean(KEY_LEARNING_CARD_MAIL_REPAIRED, true).apply()
    }

    /**
     * Full-ledger backfill, link reconciliation and review triage are O(N) across
     * tens of thousands of rows; run them once per app/rules stamp instead of on
     * every cold launch.
     */
    suspend fun runStartupMaintenanceIfNeeded(
        stamp: String = STARTUP_MAINTENANCE_STAMP,
        block: suspend () -> Unit,
    ) {
        if (prefs.getString(KEY_STARTUP_MAINTENANCE_STAMP, null) == stamp) return
        block()
        prefs.edit().putString(KEY_STARTUP_MAINTENANCE_STAMP, stamp).apply()
    }

    fun triggerAutoCatchupIfNeeded() {
        if (!hasReadSmsPermission()) return
        scope.launch {
            autoTriggerMutex.withLock {
                val nowMs = System.currentTimeMillis()
                val effectiveRevision = Graph.ota.effectiveRulesRevision
                val pending = readCheckpoint()
                if (pending != null) {
                    val window = pending.toWindow()
                    if (needsRestartForUpgrade(pending, effectiveRevision) &&
                        (window is ScanWindow.AutoCatchup ||
                            window is ScanWindow.RulesUpgrade ||
                            window is ScanWindow.AutoLegacyBackfill)
                    ) {
                        clearCheckpoint()
                    } else {
                        if (window is ScanWindow.AutoCatchup && !autoAttemptAllowed(nowMs)) return@withLock
                        if (window is ScanWindow.AutoCatchup) markAutoAttempt(nowMs)
                        startScan(window)
                        return@withLock
                    }
                }
                if (shouldRunRulesUpgrade(
                        storedRulesRevision = readRulesRevision(),
                        effectiveRulesRevision = effectiveRevision,
                        inboxImportEnabled = isInboxImportEnabled(),
                    )
                ) {
                    startScan(ScanWindow.RulesUpgrade)
                    return@withLock
                }
                if (ingestor.hasLegacyRows()) {
                    startScan(ScanWindow.AutoLegacyBackfill)
                    return@withLock
                }
                val watermarkMs = readWatermark()
                if (watermarkMs <= 0L) return@withLock
                val mayAttempt = shouldRunAutoCatchup(
                    hasNewSms = { hasSmsNewerThan(watermarkMs) },
                    attemptedThisSession = autoCatchupAttemptedThisSession,
                    lastAttemptMs = prefs.getLong(KEY_LAST_AUTO_CATCHUP_MS, 0L),
                    nowMs = nowMs,
                )
                if (!mayAttempt) return@withLock
                markAutoAttempt(nowMs)
                startScan(ScanWindow.AutoCatchup)
            }
        }
    }

    /** Re-enqueues an interrupted scan; used once per process before onboarding state is known. */
    fun resumePendingScanIfAny() {
        if (!hasReadSmsPermission()) return
        val pending = readCheckpoint() ?: return
        val window = pending.toWindow()
        if (needsRestartForUpgrade(pending, Graph.ota.effectiveRulesRevision) &&
            (window is ScanWindow.AutoCatchup ||
                window is ScanWindow.RulesUpgrade ||
                window is ScanWindow.AutoLegacyBackfill)
        ) {
            clearCheckpoint()
            return
        }
        val nowMs = System.currentTimeMillis()
        if (window is ScanWindow.AutoCatchup) {
            if (!autoAttemptAllowed(nowMs)) return
            markAutoAttempt(nowMs)
        }
        startScan(window)
    }

    private fun autoAttemptAllowed(nowMs: Long): Boolean = shouldResumeAutoCatchup(
        attemptedThisSession = autoCatchupAttemptedThisSession,
        lastAttemptMs = prefs.getLong(KEY_LAST_AUTO_CATCHUP_MS, 0L),
        nowMs = nowMs,
    )

    private fun markAutoAttempt(nowMs: Long) {
        autoCatchupAttemptedThisSession = true
        prefs.edit().putLong(KEY_LAST_AUTO_CATCHUP_MS, nowMs).apply()
    }

    /** Cheap gate: do not start a scan just because the app resumed. */
    private fun hasSmsNewerThan(watermarkMs: Long): Boolean {
        val cursor = context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms._ID),
            "${Telephony.Sms.DATE} > ?",
            arrayOf(watermarkMs.toString()),
            null,
        ) ?: return true
        return cursor.use { it.count > 0 }
    }

    /**
     * Pins the scan window in a checkpoint, then hands the work to WorkManager so
     * it keeps going when the activity is gone. A scan already in flight owns the
     * checkpoint; a different explicitly chosen window replaces it.
     */
    fun startScan(window: ScanWindow) {
        // A skipped onboarding never opted into inbox imports, so OTA rule swaps must not scan it either.
        if (window is ScanWindow.RulesUpgrade && !isInboxImportEnabled()) return
        if (!hasReadSmsPermission()) {
            if (window !is ScanWindow.AutoCatchup && window !is ScanWindow.AutoLegacyBackfill) {
                _state.value = ScanState.Failed("SMS permission is needed to scan. Allow it in Settings.")
            }
            return
        }
        if (isUserInitiatedScan(window)) {
            prefs.edit().putBoolean(KEY_INBOX_IMPORT_ENABLED, true).apply()
        }
        if (prepareMutex.isLocked || sliceActive) return

        scope.launch {
            if (!prepareMutex.tryLock()) return@launch
            try {
                val effectiveRevision = Graph.ota.effectiveRulesRevision
                val stored = readCheckpoint()
                val resume = stored?.takeIf {
                    it.belongsTo(window) && !needsRestartForUpgrade(it, effectiveRevision)
                }
                // A scan in flight owns the checkpoint; only the same window may re-enqueue it.
                if (resume == null && (sliceActive || _state.value is ScanState.Running)) return@launch
                val checkpoint = resume ?: buildCheckpoint(window)
                saveCheckpoint(checkpoint)
                publishState(checkpoint.toRunningState())
                ScanScheduler.enqueue(context, replaceExisting = !sliceActive)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                publishState(
                    ScanState.Failed(
                        t.message ?: "Inbox scan failed",
                        silent = window is ScanWindow.AutoCatchup,
                    ),
                )
            } finally {
                prepareMutex.unlock()
            }
        }
    }

    fun dismissStatus() {
        if (_state.value !is ScanState.Running) {
            _state.value = ScanState.Idle
        }
    }

    private fun publishState(next: ScanState) {
        // A silent catch-up surfaces progress but never replaces a summary the user has not dismissed.
        if (next.isSilent() && _state.value.isVisible()) return
        _state.value = next
    }

    private fun ScanState.isVisible(): Boolean = when (this) {
        ScanState.Idle -> false
        is ScanState.Running -> !silent
        is ScanState.Completed -> !silent
        is ScanState.Failed -> !silent
    }

    private fun ScanState.isSilent(): Boolean = when (this) {
        ScanState.Idle -> false
        is ScanState.Running -> silent
        is ScanState.Completed -> silent
        is ScanState.Failed -> silent
    }

    /** Visible in-flight scan for [ScanWorker.getForegroundInfo] / `setForeground`. */
    fun activeVisibleScanForForeground(): ScanState.Running? {
        val checkpoint = readCheckpoint() ?: return null
        if (checkpoint.toWindow() is ScanWindow.AutoCatchup) return null
        return checkpoint.toRunningState()
    }

    /**
     * One bounded worker slice. [ScanWorker] calls this repeatedly until the
     * window is exhausted; every committed chunk updates the persisted
     * checkpoint, so a process kill resumes here instead of restarting.
     *
     * [CancellationException] must propagate so WorkManager treats OS
     * preemption as a retryable interruption instead of a permanent failure.
     */
    suspend fun runScanSlice(): ScanSliceOutcome {
        if (sliceActive) return ScanSliceOutcome.ContinueLater
        if (!hasReadSmsPermission()) return ScanSliceOutcome.Skipped
        val start = readCheckpoint() ?: return ScanSliceOutcome.Skipped
        val silent = start.toWindow() is ScanWindow.AutoCatchup
        sliceActive = true
        return try {
            runScanSliceAttempt(
                silent = silent,
                onFailure = { message, isSilent ->
                    publishState(ScanState.Failed(message, silent = isSilent))
                    ScanNotifications.cancel(context)
                },
                block = { runScanSliceLocked(start, silent) },
            )
        } finally {
            sliceActive = false
        }
    }

    private suspend fun runScanSliceLocked(start: ScanCheckpoint, silent: Boolean): ScanSliceOutcome {
        var checkpoint = start
        if (checkpoint.reviewBaselineId == null) {
            checkpoint = checkpoint.copy(reviewBaselineId = ingestor.maxReviewId())
            saveCheckpoint(checkpoint)
        }
        val window = checkpoint.toWindow()
        val bounds = checkpoint.bounds
        val progressTicker = ScanProgressTicker(SCAN_PROGRESS_INTERVAL_MS)
        val sliceStartedMs = SystemClock.elapsedRealtime()

        var processed = checkpoint.processed
        var total = checkpoint.total
        var tally = ScanTally(
            newTransactions = checkpoint.newTransactions,
            newNeedsReview = checkpoint.newNeedsReview,
            newBills = checkpoint.newBills,
        )
        var maxSeenMs: Long? = checkpoint.maxSeenMs
        var rowsThisSlice = 0
        val pendingIngest = ArrayList<IncomingSms>(INGEST_CHUNK_SIZE)

        fun publishProgress(force: Boolean = false) {
            if (!force && !progressTicker.shouldPublish(processed, total, SystemClock.elapsedRealtime())) {
                return
            }
            val running = ScanState.Running(
                label = bounds.label,
                processed = processed,
                total = total,
                newTransactions = tally.newTransactions,
                newNeedsReview = tally.newNeedsReview,
                newBills = tally.newBills,
                silent = silent,
            )
            publishState(running)
            ScanNotifications.update(context, running)
        }

        // One DB transaction per chunk: Room notifies observers once per commit
        // instead of once per scanned row.
        suspend fun flushIngestChunk() {
            if (pendingIngest.isEmpty()) return
            for (report in ingestor.ingestChunk(pendingIngest)) {
                tally = tally.plus(report)
            }
            pendingIngest.clear()
        }

        fun saveCheckpointAt(dateMs: Long, rowId: Long) {
            checkpoint = checkpoint.copy(
                lastDateMs = dateMs,
                lastRowId = rowId,
                processed = processed,
                total = total,
                newTransactions = tally.newTransactions,
                newNeedsReview = tally.newNeedsReview,
                newBills = tally.newBills,
                maxSeenMs = maxSeenMs,
            )
            saveCheckpoint(checkpoint)
        }

        // Rows already pending before this scan are the only ones a fresh engine can
        // newly parse; re-parsing this scan's own review inserts would prove nothing.
        val reviewBeforeScan = ingestor.pendingReviewSnapshot()

        val (selection, selectionArgs) = scanSelection(
            fromMs = bounds.fromMs,
            toMs = bounds.toMs,
            senders = bounds.senders,
            after = checkpoint.position,
            descending = checkpoint.descending,
        )
        val orderDir = if (checkpoint.descending) "DESC" else "ASC"

        val cursor = context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms._ID),
            selection,
            selectionArgs,
            "${Telephony.Sms.DATE} $orderDir, ${Telephony.Sms._ID} $orderDir",
        ) ?: run {
            val message = "Couldn't open your SMS inbox"
            publishState(ScanState.Failed(message, silent = silent))
            ScanNotifications.cancel(context)
            return ScanSliceOutcome.Failed(message)
        }

        var exhausted = false
        cursor.use { c ->
            total = maxOf(total, processed + c.count)
            rememberInboxCount(bounds, total)
            val addressIdx = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val bodyIdx = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val dateIdx = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
            val rowIdIdx = c.getColumnIndexOrThrow(Telephony.Sms._ID)

            publishProgress(force = true)

            while (c.moveToNext()) {
                val sender = c.getString(addressIdx)
                val body = c.getString(bodyIdx)
                val dateMs = c.getLong(dateIdx)
                val rowId = c.getLong(rowIdIdx)
                maxSeenMs = maxOf(maxSeenMs ?: dateMs, dateMs)

                if (!sender.isNullOrBlank() &&
                    body != null &&
                    !ScanSenderFilter.isPromotional(sender) &&
                    !ingestor.isPersonalSender(sender)
                ) {
                    pendingIngest += IncomingSms(sender = sender, rawBody = body, smsTimeMs = dateMs)
                }

                processed++
                rowsThisSlice++
                if (pendingIngest.size >= INGEST_CHUNK_SIZE) {
                    flushIngestChunk()
                }
                if (rowsThisSlice % CHECKPOINT_EVERY_ROWS == 0) {
                    flushIngestChunk()
                    saveCheckpointAt(dateMs, rowId)
                    publishProgress(force = true)
                    if (shouldYieldSlice(rowsThisSlice, SystemClock.elapsedRealtime() - sliceStartedMs)) {
                        exhausted = true
                        return@use
                    }
                }
            }
        }
        flushIngestChunk()
        if (exhausted) {
            return ScanSliceOutcome.ContinueLater
        }

        val boundsToMs = bounds.toMs
        val isOpenEnded = boundsToMs == null || boundsToMs >= checkpoint.scanStartedMs - OVERLAP_MS
        if (isOpenEnded) {
            writeWatermark(nextOpenEndedWatermark(readWatermark(), maxSeenMs, checkpoint.scanStartedMs))
        } else if (readWatermark() == 0L) {
            // Historical first-run custom scan: start live catch-up from now onward without pulling in unselected history.
            writeWatermark(checkpoint.scanStartedMs)
        }

        publishProgress(force = true)

        if (window is ScanWindow.RulesUpgrade) {
            ingestor.resetStatementLinks()
            ingestor.resetSettlementLinks()
        }
        var maintenanceNewTransactions = 0
        var maintenanceNewBills = 0
        ingestor.dismissNonTransactions(reviewBeforeScan) { progress ->
            maintenanceNewTransactions = progress.newTransactions
            maintenanceNewBills = progress.newBills
            val running = ScanState.Running(
                label = bounds.label,
                processed = progress.processed,
                total = progress.total,
                newTransactions = tally.newTransactions + progress.newTransactions,
                newNeedsReview = tally.newNeedsReview,
                newBills = tally.newBills + progress.newBills,
                silent = silent,
                phase = REVIEW_MAINTENANCE_PHASE,
            )
            publishState(running)
            ScanNotifications.update(context, running)
        }
        // The tidying pass already reconciled when it inserted rows; otherwise
        // reconcile here so scan-inserted rows are linked before reporting done.
        if (maintenanceNewTransactions == 0 &&
            shouldReconcileAfterScan(window, tally.newTransactions)
        ) {
            ingestor.reconcileLinks()
        }
        tally = tally.copy(
            newTransactions = tally.newTransactions + maintenanceNewTransactions,
            newBills = tally.newBills + maintenanceNewBills,
        )
        if (shouldStoreRulesRevision(window)) {
            writeRulesScanScope(if (bounds.fromMs == null) RULES_SCAN_ALL else RULES_SCAN_12M)
            writeRulesRevision(checkpoint.rulesRevision)
        } else if (isUserInitiatedScan(window) && readRulesRevision() <= 0) {
            // First ever scan: the user's shorter range is the baseline, not a missed rescan.
            writeRulesRevision(checkpoint.rulesRevision)
        }

        val pendingReview = ingestor.pendingReviewCountSince(checkpoint.reviewBaselineId ?: 0L)

        clearCheckpoint()
        publishState(
            ScanState.Completed(
                label = bounds.label,
                processed = processed,
                newTransactions = tally.newTransactions,
                newNeedsReview = pendingReview,
                isAutoCatchup = window is ScanWindow.AutoCatchup || window is ScanWindow.AutoLegacyBackfill,
                newBills = tally.newBills,
                silent = silent,
            ),
        )
        ScanNotifications.cancel(context)
        return ScanSliceOutcome.Completed
    }

    /** Resolves and pins the window for a brand-new scan. */
    private fun buildCheckpoint(window: ScanWindow): ScanCheckpoint {
        val scanStartedMs = System.currentTimeMillis()
        return ScanCheckpoint(
            windowKey = windowKeyOf(window),
            bounds = resolveBounds(window),
            scanStartedMs = scanStartedMs,
            rulesRevision = Graph.ota.effectiveRulesRevision,
        )
    }

    private fun ScanCheckpoint.toRunningState(): ScanState.Running = ScanState.Running(
        label = bounds.label,
        processed = processed,
        total = total,
        newTransactions = newTransactions,
        newNeedsReview = newNeedsReview,
        newBills = newBills,
        silent = toWindow() is ScanWindow.AutoCatchup,
    )

    /**
     * The in-app status after a process restart. A pending visible scan shows the
     * same import; a silent catch-up restores as idle so reopening is not a banner.
     */
    private fun restoredState(): ScanState {
        if (!hasReadSmsPermission()) return ScanState.Idle
        val checkpoint = readCheckpoint() ?: return ScanState.Idle
        if (needsRestartForUpgrade(checkpoint, Graph.ota.effectiveRulesRevision)) return ScanState.Idle
        if (checkpoint.toWindow() is ScanWindow.AutoCatchup) return ScanState.Idle
        return checkpoint.toRunningState()
    }

    private fun hasReadSmsPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    private fun readWatermark(): Long = prefs.getLong(KEY_WATERMARK_MS, 0L)

    private fun writeWatermark(watermarkMs: Long) {
        prefs.edit().putLong(KEY_WATERMARK_MS, watermarkMs).apply()
        _hasWatermark.value = watermarkMs > 0L
    }

    private fun readRulesRevision(): Int = prefs.getInt(KEY_RULES_REVISION, 0)

    private fun writeRulesRevision(revision: Int) {
        prefs.edit().putInt(KEY_RULES_REVISION, revision).apply()
    }

    private fun writeRulesScanScope(scope: String) {
        prefs.edit().putString(KEY_RULES_SCAN_SCOPE, scope).apply()
    }

    private fun readCheckpoint(): ScanCheckpoint? =
        ScanCheckpoint.decode(prefs.getString(KEY_SCAN_CHECKPOINT, null))

    private fun saveCheckpoint(checkpoint: ScanCheckpoint) {
        prefs.edit().putString(KEY_SCAN_CHECKPOINT, checkpoint.encode()).apply()
    }

    private fun clearCheckpoint() {
        prefs.edit().remove(KEY_SCAN_CHECKPOINT).apply()
    }

    private fun resolveBounds(window: ScanWindow): ScanBounds {
        val zone = ZoneId.systemDefault()
        return when (window) {
            ScanWindow.AutoCatchup -> ScanBounds(
                fromMs = maxOf(0L, readWatermark() - OVERLAP_MS),
                toMs = null,
                label = "Catch-up",
            )
            ScanWindow.AutoLegacyBackfill -> ScanBounds(
                fromMs = null,
                toMs = null,
                label = "Refreshing accounts",
            )
            ScanWindow.RulesUpgrade -> {
                // A cached count can be stale; the cap is decided on a fresh census only.
                val storedCount = prefs.getInt(KEY_LAST_INBOX_COUNT, -1)
                val census = inboxCensus()
                if (census != null) {
                    prefs.edit().putInt(KEY_LAST_INBOX_COUNT, census.totalRows).apply()
                }
                val plan = rulesUpgradeBounds(
                    census = census,
                    storedInboxCount = storedCount,
                    zone = zone,
                )
                ScanBounds(fromMs = plan.fromMs, toMs = null, label = plan.label)
            }
            ScanWindow.Last30Days -> ScanBounds(
                fromMs = daysAgoStartMs(30, zone),
                toMs = null,
                label = "Last 30 days",
            )
            ScanWindow.Last90Days -> ScanBounds(
                fromMs = daysAgoStartMs(90, zone),
                toMs = null,
                label = "Last 3 months",
            )
            ScanWindow.LastYear -> ScanBounds(
                fromMs = daysAgoStartMs(365, zone),
                toMs = null,
                label = "Last 1 year",
            )
            ScanWindow.AllTime -> ScanBounds(
                fromMs = null,
                toMs = null,
                label = "All SMS",
            )
            is ScanWindow.CustomRange -> ScanBounds(
                fromMs = window.startMs,
                toMs = window.endMs,
                label = formatRangeLabel(window.startMs, window.endMs, zone),
            )
            is ScanWindow.Senders -> ScanBounds(
                fromMs = null,
                toMs = null,
                label = "Selected senders (${window.senders.size})",
                senders = window.senders,
            )
        }
    }

    /** Last known inbox size; a windowed scan's count is not an inbox size, so only full scans store it. */
    private fun rememberInboxCount(bounds: ScanBounds, total: Int) {
        if (total <= 0) return
        if (bounds.fromMs != null || bounds.toMs != null || bounds.senders != null) return
        prefs.edit().putInt(KEY_LAST_INBOX_COUNT, total).apply()
    }

    /**
     * One fresh query for the rules-rescan cap: its cursor count is the current
     * inbox size and, when that exceeds the limit, moving to the limit-th newest
     * row gives the exact DATE cutoff. The persisted count is never trusted here.
     */
    private fun inboxCensus(): InboxCensus? {
        val cursor = context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.DATE),
            null,
            null,
            "${Telephony.Sms.DATE} DESC, ${Telephony.Sms._ID} DESC",
        ) ?: return null
        return cursor.use { c ->
            val total = c.count
            val cutoff = if (total > RULES_RESCAN_ALL_LIMIT && c.moveToPosition(RULES_RESCAN_ALL_LIMIT - 1)) {
                c.getLong(c.getColumnIndexOrThrow(Telephony.Sms.DATE))
            } else {
                null
            }
            InboxCensus(totalRows = total, newestCutoffMs = cutoff)
        }
    }

    private fun daysAgoStartMs(days: Long, zone: ZoneId): Long =
        LocalDate.now(zone).minusDays(days).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun formatRangeLabel(startMs: Long, endMs: Long, zone: ZoneId): String {
        val fmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
        val start = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate().format(fmt)
        val end = Instant.ofEpochMilli(endMs).atZone(zone).toLocalDate().format(fmt)
        return "$start – $end"
    }

    companion object {
        private const val KEY_WATERMARK_MS = "last_scan_watermark_ms"
        private const val KEY_ONBOARDING_COMPLETE = "onboarding_complete"
        private const val KEY_INBOX_IMPORT_ENABLED = "inbox_import_enabled"
        private const val KEY_SCAN_CHECKPOINT = "scan_checkpoint_v1"
        private const val KEY_LAST_INBOX_COUNT = "last_inbox_count"
        private const val KEY_RULES_SCAN_SCOPE = "rules_scan_window"
        private const val KEY_LAST_AUTO_CATCHUP_MS = "last_auto_catchup_ms"
        private const val KEY_THEME_PALETTE = "theme_palette"
        private const val KEY_ACCENT = "accent_choice"
        private const val KEY_AMOUNTS_HIDDEN = "amounts_hidden"
        private const val KEY_SPLIT_SETUP_DISMISSED = "split_setup_dismissed"
        private const val KEY_BIOMETRIC_LOCK = "biometric_lock"
        private const val KEY_REVIEW_SEEN_AT_MS = "review_seen_at_ms"
        private const val KEY_CARD_CYCLES_JSON = "card_billing_configs"
        private const val KEY_RULES_REVISION = "rules_revision"
        private const val KEY_SELF_TRANSFER_REPAIRED = "self_transfer_repaired_v5"
        private const val KEY_STATEMENT_LINKS_REPAIRED = "statement_links_repaired_v1"
        private const val KEY_CROSS_BANK_CREDIT_DUP_REPAIRED = "cross_bank_credit_dup_repaired_v1"
        private const val KEY_LEARNING_CARD_MAIL_REPAIRED = "learning_card_mail_repaired_v1"
        internal const val RULES_REVISION = 25
        internal const val REVIEW_MAINTENANCE_PHASE = "Tidying review"
        private const val OVERLAP_MS = 24L * 60L * 60L * 1000L
        // One commit + one UI invalidation per chunk. With per-chunk caches a row is
        // far cheaper than before, so 100 rows stay well inside one write transaction
        // while a full inbox commits 4x fewer times.
        private const val INGEST_CHUNK_SIZE = 250
        private const val SCAN_PROGRESS_INTERVAL_MS = 400L
    }
}

internal fun needsRestartForUpgrade(pending: ScanCheckpoint, effectiveRevision: Int): Boolean =
    pending.rulesRevision < effectiveRevision || !pending.descending

internal suspend fun runScanSliceAttempt(
    silent: Boolean,
    onFailure: (message: String, silent: Boolean) -> Unit,
    block: suspend () -> ScanSliceOutcome,
): ScanSliceOutcome = try {
    block()
} catch (c: CancellationException) {
    throw c
} catch (t: Throwable) {
    val message = t.message ?: "Inbox scan failed"
    onFailure(message, silent)
    ScanSliceOutcome.Failed(message)
}
