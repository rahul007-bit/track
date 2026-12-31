package app.track.app.ota

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import app.track.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Downloads a verified APK into cache and hands it to the system package installer. */
object OtaInstall {

    private val unsafeNameChars = Regex("[^A-Za-z0-9._-]")

    enum class Launch { STARTED, NEEDS_PERMISSION, FAILED }

    suspend fun download(
        context: Context,
        manifest: OtaManifest,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val target = apkFile(context, manifest)
            File(context.cacheDir, "ota").listFiles()?.forEach { existing ->
                if (existing != target) existing.delete()
            }
            val client = OtaClient(BuildConfig.OTA_BASE_URL, BuildConfig.OTA_PUBLIC_KEY)
            Result.success(client.downloadApk(manifest, target, onProgress))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    fun apkFile(context: Context, manifest: OtaManifest): File =
        File(
            File(context.cacheDir, "ota"),
            "track-${manifest.versionName.replace(unsafeNameChars, "_")}.apk",
        )

    fun install(context: Context, file: File): Launch {
        if (!context.packageManager.canRequestPackageInstalls()) {
            openInstallPermissionSettings(context)
            return Launch.NEEDS_PERMISSION
        }
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrElse { return Launch.FAILED }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            Launch.STARTED
        }.getOrDefault(Launch.FAILED)
    }

    private fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }
}
