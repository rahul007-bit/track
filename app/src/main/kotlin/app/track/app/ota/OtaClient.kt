package app.track.app.ota

import app.track.app.trackUserAgent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed interface OtaFetchResult {
    data class Success(val manifest: OtaManifest) : OtaFetchResult

    /** [retryable] is true only for network/server failures; signature and manifest-shape failures never retry. */
    data class Failure(val message: String, val retryable: Boolean = false) : OtaFetchResult
}

sealed interface OtaRulesDownload {
    data class Success(val json: String) : OtaRulesDownload
    data class Failure(val message: String) : OtaRulesDownload
}

/** Read-only HTTPS client for the static OTA host. It never sends app or user data. */
class OtaClient(private val baseUrl: String, private val publicKeyBase64: String) {

    suspend fun fetchManifest(): OtaFetchResult = withContext(Dispatchers.IO) {
        runCatching {
            val manifestBytes = getBytes("$baseUrl/manifest.json", MAX_MANIFEST_BYTES)
            val signature = String(
                getBytes("$baseUrl/manifest.sig", MAX_SIGNATURE_BYTES),
                Charsets.UTF_8,
            )
            if (!OtaSignature.verify(publicKeyBase64, manifestBytes, signature)) {
                return@runCatching OtaFetchResult.Failure("Couldn't check for updates. Try again.")
            }
            val manifest = OtaManifestCodec.parse(String(manifestBytes, Charsets.UTF_8))
                ?: return@runCatching OtaFetchResult.Failure("Couldn't check for updates. Try again.")
            if (!manifest.isWellFormed()) {
                return@runCatching OtaFetchResult.Failure("Couldn't check for updates. Try again.")
            }
            OtaFetchResult.Success(manifest)
        }.getOrElse { OtaFetchResult.Failure("Couldn't check for updates. Try again.", retryable = true) }
    }

    suspend fun downloadRules(manifest: OtaManifest): OtaRulesDownload = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = getBytes(manifest.rulesUrl, MAX_RULES_BYTES)
            if (!OtaSignature.matchesSha256(manifest.rulesSha256, bytes)) {
                return@runCatching OtaRulesDownload.Failure("Couldn't finish downloading the update. Try again.")
            }
            OtaRulesDownload.Success(String(bytes, Charsets.UTF_8))
        }.getOrElse { OtaRulesDownload.Failure("Couldn't download the update. Try again.") }
    }

    /** Streams the APK to [target]; throws IOException when size or SHA-256 disagree. */
    suspend fun downloadApk(
        manifest: OtaManifest,
        target: File,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + ".part")
        temp.delete()
        try {
            val connection = open(manifest.apkUrl)
            try {
                connection.inputStream.use { input ->
                    FileOutputStream(temp).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        onProgress(0L, manifest.apkSize)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > manifest.apkSize) {
                                throw IOException("Couldn't finish downloading the update. Try again.")
                            }
                            output.write(buffer, 0, read)
                            onProgress(total, manifest.apkSize)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            if (temp.length() != manifest.apkSize) {
                throw IOException("Couldn't finish downloading the update. Try again.")
            }
            if (!OtaSignature.matchesSha256(manifest.apkSha256, temp)) {
                throw IOException("Couldn't finish downloading the update. Try again.")
            }
            if (target.exists() && !target.delete()) {
                throw IOException("Couldn't finish downloading the update. Try again.")
            }
            if (!temp.renameTo(target)) throw IOException("Couldn't finish downloading the update. Try again.")
            target
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun getBytes(url: String, maxBytes: Int): ByteArray {
        val connection = open(url)
        try {
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) throw IOException("Couldn't download the update. Try again.")
                    output.write(buffer, 0, read)
                }
            }
            return output.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection {
        if (!url.startsWith("https://")) throw IOException("Couldn't download the update. Try again.")
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.instanceFollowRedirects = true
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.useCaches = false
        connection.setRequestProperty("Cache-Control", "no-cache")
        connection.setRequestProperty("User-Agent", trackUserAgent)
        val code = connection.responseCode
        if (code !in 200..299) {
            connection.disconnect()
            throw IOException("Couldn't download the update. Try again.")
        }
        if (connection.url.protocol != "https") {
            connection.disconnect()
            throw IOException("Couldn't download the update. Try again.")
        }
        return connection
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val MAX_MANIFEST_BYTES = 128 * 1024
        const val MAX_SIGNATURE_BYTES = 8 * 1024
        const val MAX_RULES_BYTES = 8 * 1024 * 1024
    }
}

/** JSON shape of manifest.json; only ever parsed after the signature check. */
internal object OtaManifestCodec {

    fun parse(json: String): OtaManifest? = runCatching {
        val obj = JSONObject(json)
        OtaManifest(
            versionCode = obj.getInt("versionCode"),
            versionName = obj.getString("versionName"),
            apkUrl = obj.getString("apkUrl"),
            apkSha256 = obj.getString("apkSha256"),
            apkSize = obj.getLong("apkSize"),
            releaseNotes = obj.optString("releaseNotes", ""),
            rulesRevision = obj.getInt("rulesRevision"),
            rulesUrl = obj.getString("rulesUrl"),
            rulesSha256 = obj.getString("rulesSha256"),
            minVersionCode = obj.optInt("minVersionCode", 0),
        )
    }.getOrNull()

    fun encode(manifest: OtaManifest): String = JSONObject().apply {
        put("versionCode", manifest.versionCode)
        put("versionName", manifest.versionName)
        put("apkUrl", manifest.apkUrl)
        put("apkSha256", manifest.apkSha256)
        put("apkSize", manifest.apkSize)
        put("releaseNotes", manifest.releaseNotes)
        put("rulesRevision", manifest.rulesRevision)
        put("rulesUrl", manifest.rulesUrl)
        put("rulesSha256", manifest.rulesSha256)
        put("minVersionCode", manifest.minVersionCode)
    }.toString()
}
