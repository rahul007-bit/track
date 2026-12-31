package app.track.app.ota

/**
 * Description of the newest release on the OTA host. Parsed only after the detached
 * signature over the raw manifest bytes has been verified against the embedded key.
 */
data class OtaManifest(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val apkSha256: String,
    val apkSize: Long,
    val releaseNotes: String,
    val rulesRevision: Int,
    val rulesUrl: String,
    val rulesSha256: String,
    val minVersionCode: Int,
)

internal fun OtaManifest.isWellFormed(): Boolean =
    versionCode > 0 &&
        versionName.isNotBlank() &&
        apkUrl.startsWith("https://") &&
        rulesUrl.startsWith("https://") &&
        apkSize > 0L &&
        minVersionCode >= 0 &&
        rulesRevision >= 0 &&
        OtaSignature.isSha256Hex(apkSha256) &&
        OtaSignature.isSha256Hex(rulesSha256)

internal fun OtaManifest.hasAppUpdate(installedVersionCode: Int): Boolean =
    versionCode > installedVersionCode

/** Below this floor the APK must be installed by hand (signing-key change, cleanup, etc.). */
internal fun OtaManifest.requiresManualInstall(installedVersionCode: Int): Boolean =
    installedVersionCode < minVersionCode

internal fun OtaManifest.hasRulesUpdate(effectiveRulesRevision: Int): Boolean =
    rulesRevision > effectiveRulesRevision
