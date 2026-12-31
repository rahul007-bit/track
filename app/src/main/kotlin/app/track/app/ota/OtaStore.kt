package app.track.app.ota

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A verified APK already sitting in cache, ready for the system installer. */
sealed interface OtaInstallState {
    data object Idle : OtaInstallState
    data class Downloaded(val apkPath: String, val versionName: String) : OtaInstallState
}

/**
 * Update state shared by the worker and the Settings card. Preferences survive restarts;
 * the download/install state deliberately does not (the cache may be cleared at any time).
 */
class OtaStore(context: Context, val bundledRulesRevision: Int, initialRulesRevision: Int) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _rulesRevision = MutableStateFlow(initialRulesRevision)
    val rulesRevision: StateFlow<Int> = _rulesRevision.asStateFlow()

    /** What CatchupScanner compares against the last applied revision. */
    val effectiveRulesRevision: Int get() = _rulesRevision.value

    private val _manifest = MutableStateFlow(readManifest())
    val manifest: StateFlow<OtaManifest?> = _manifest.asStateFlow()

    private val _lastCheckedMs = MutableStateFlow(prefs.getLong(KEY_LAST_CHECKED_MS, 0L))
    val lastCheckedMs: StateFlow<Long> = _lastCheckedMs.asStateFlow()

    // Seed from the pre-split last-check time when it ended without an error (i.e. a success),
    // so the first resume check after upgrading is not needlessly eager.
    private val _lastSuccessMs = MutableStateFlow(
        prefs.getLong(
            KEY_LAST_SUCCESS_MS,
            if (prefs.getString(KEY_LAST_ERROR, null) == null) prefs.getLong(KEY_LAST_CHECKED_MS, 0L) else 0L,
        ),
    )
    val lastSuccessMs: StateFlow<Long> = _lastSuccessMs.asStateFlow()

    private val _lastError = MutableStateFlow(prefs.getString(KEY_LAST_ERROR, null))
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private val _installState = MutableStateFlow<OtaInstallState>(OtaInstallState.Idle)
    val installState: StateFlow<OtaInstallState> = _installState.asStateFlow()

    fun markRulesRevision(revision: Int) {
        if (revision > _rulesRevision.value) _rulesRevision.value = revision
    }

    fun beginCheck() {
        _checking.value = true
    }

    fun recordSuccess(manifest: OtaManifest, checkedAtMs: Long) {
        prefs.edit()
            .putString(KEY_MANIFEST_JSON, OtaManifestCodec.encode(manifest))
            .putLong(KEY_LAST_CHECKED_MS, checkedAtMs)
            .putLong(KEY_LAST_SUCCESS_MS, checkedAtMs)
            .remove(KEY_LAST_ERROR)
            .apply()
        _manifest.value = manifest
        _lastCheckedMs.value = checkedAtMs
        _lastSuccessMs.value = checkedAtMs
        _lastError.value = null
        _checking.value = false
    }

    /** [showError] is false for automatic checks: they move the attempt time but stay out of Settings. */
    fun recordFailure(message: String, checkedAtMs: Long, showError: Boolean = true) {
        val edit = prefs.edit().putLong(KEY_LAST_CHECKED_MS, checkedAtMs)
        if (showError) edit.putString(KEY_LAST_ERROR, message)
        edit.apply()
        _lastCheckedMs.value = checkedAtMs
        if (showError) _lastError.value = message
        _checking.value = false
    }

    fun setInstallState(state: OtaInstallState) {
        _installState.value = state
    }

    /** One notification per published version, even across process restarts. */
    fun shouldNotify(versionCode: Int): Boolean =
        prefs.getInt(KEY_NOTIFIED_VERSION, 0) < versionCode

    fun markNotified(versionCode: Int) {
        prefs.edit().putInt(KEY_NOTIFIED_VERSION, versionCode).apply()
    }

    private fun readManifest(): OtaManifest? =
        prefs.getString(KEY_MANIFEST_JSON, null)?.let(OtaManifestCodec::parse)

    private companion object {
        const val PREFS_NAME = "track_ota_prefs"
        const val KEY_MANIFEST_JSON = "latest_manifest_json"
        const val KEY_LAST_CHECKED_MS = "last_checked_ms"
        const val KEY_LAST_SUCCESS_MS = "last_success_ms"
        const val KEY_LAST_ERROR = "last_error"
        const val KEY_NOTIFIED_VERSION = "notified_version_code"
    }
}

internal const val OTA_SUCCESS_FRESH_MS = 6L * 60L * 60_000L
internal const val OTA_ATTEMPT_COOLDOWN_MS = 15L * 60_000L

/**
 * Pure throttle for the foreground (resume) update check: enqueue only when the last
 * successful check is older than [OTA_SUCCESS_FRESH_MS] and the last attempt of any
 * kind is older than [OTA_ATTEMPT_COOLDOWN_MS]. A clock that moved backwards puts a
 * stored time in the future, which reads as fresh and simply waits.
 */
internal fun shouldRequestOtaResumeCheck(lastSuccessMs: Long, lastAttemptMs: Long, nowMs: Long): Boolean {
    val successMs = lastSuccessMs.coerceAtLeast(0L)
    val attemptMs = lastAttemptMs.coerceAtLeast(0L)
    if (successMs > nowMs || attemptMs > nowMs) return false
    val successStale = successMs == 0L || nowMs - successMs >= OTA_SUCCESS_FRESH_MS
    val attemptStale = attemptMs == 0L || nowMs - attemptMs >= OTA_ATTEMPT_COOLDOWN_MS
    return successStale && attemptStale
}
