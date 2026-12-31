package app.track.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

sealed interface BackupWorkState {
    data object Idle : BackupWorkState
    data class Running(
        val isRestore: Boolean,
        val stage: String,
        val progress: Float? = null,
    ) : BackupWorkState
    data class Finished(
        val ok: Boolean,
        val isRestore: Boolean,
        val message: String,
    ) : BackupWorkState
}

/**
 * Whole-app backup: the Room database (every table and column, including account
 * profiles, per-transaction scope overrides, payee scope rules and split groups) plus
 * the small prefs file, zipped through the Storage Access Framework. Restoring replaces
 * both files and restarts the process so Room reopens the restored database (the schema
 * is validated first; older backups are accepted and migrate on open).
 */
object BackupManager {

    private const val DB_NAME = "track.db"
    private const val PREFS_ENTRY = "track_prefs.xml"
    private const val INFO_ENTRY = "backup-info.txt"
    private const val COPY_BUFFER_BYTES = 64 * 1024
    private const val PROGRESS_THROTTLE_MS = 120L

    private val _state = MutableStateFlow<BackupWorkState>(BackupWorkState.Idle)
    val state: StateFlow<BackupWorkState> = _state.asStateFlow()

    data class Outcome(val ok: Boolean, val message: String)

    fun dismissStatus() {
        if (_state.value !is BackupWorkState.Running) {
            _state.value = BackupWorkState.Idle
        }
    }

    fun suggestedFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        return "track-backup-$stamp.zip"
    }

    suspend fun export(context: Context, uri: Uri): Outcome = withContext(Dispatchers.IO) {
        if (_state.value is BackupWorkState.Running) {
            return@withContext Outcome(false, "Backup already in progress.")
        }
        _state.value = BackupWorkState.Running(isRestore = false, stage = "Preparing backup…")
        val result = runCatching {
            val db = Graph.db.openHelper.readableDatabase
            db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
            val dbFile = context.getDatabasePath(DB_NAME)
            check(dbFile.exists()) { "Local database not found" }
            val prefsFile = File(context.filesDir.parentFile, "shared_prefs/$PREFS_ENTRY")
            val totalBytes = dbFile.length() + if (prefsFile.exists()) prefsFile.length() else 0L
            val appVersion = context.packageManager
                .getPackageInfo(context.packageName, 0)
                .versionName

            _state.value = BackupWorkState.Running(
                isRestore = false,
                stage = "Creating backup…",
                progress = 0f,
            )
            var bytesCopied = 0L
            context.contentResolver.openOutputStream(uri)?.use { out ->
                ZipOutputStream(BufferedOutputStream(out)).use { zip ->
                    zip.setLevel(Deflater.BEST_SPEED)
                    zip.putNextEntry(ZipEntry(DB_NAME))
                    dbFile.inputStream().buffered(COPY_BUFFER_BYTES).use { input ->
                        bytesCopied += copyStreamWithProgress(input, zip, bytesCopied, totalBytes) { pct, frac ->
                            _state.value = BackupWorkState.Running(
                                isRestore = false,
                                stage = "Creating backup… $pct%",
                                progress = frac * 0.95f,
                            )
                        }
                    }
                    zip.closeEntry()
                    if (prefsFile.exists()) {
                        zip.putNextEntry(ZipEntry(PREFS_ENTRY))
                        prefsFile.inputStream().buffered(COPY_BUFFER_BYTES).use { input ->
                            bytesCopied += copyStreamWithProgress(input, zip, bytesCopied, totalBytes) { pct, frac ->
                                _state.value = BackupWorkState.Running(
                                    isRestore = false,
                                    stage = "Creating backup… $pct%",
                                    progress = frac * 0.95f,
                                )
                            }
                        }
                        zip.closeEntry()
                    }
                    zip.putNextEntry(ZipEntry(INFO_ENTRY))
                    val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
                    zip.write(
                        "track backup\nversion=$appVersion\nschema=${db.version}\ncreated=$stamp\n"
                            .toByteArray(),
                    )
                    zip.closeEntry()
                    _state.value = BackupWorkState.Running(
                        isRestore = false,
                        stage = "Finalizing backup file…",
                        progress = 0.98f,
                    )
                    zip.flush()
                }
            } ?: error("Could not open the selected file")
            Outcome(true, "Backup saved.")
        }.getOrElse { Outcome(false, it.message ?: "Backup failed") }
        _state.value = BackupWorkState.Finished(
            ok = result.ok,
            isRestore = false,
            message = result.message,
        )
        result
    }

    suspend fun restore(context: Context, uri: Uri): Outcome = withContext(Dispatchers.IO) {
        if (_state.value is BackupWorkState.Running) {
            return@withContext Outcome(false, "Backup or restore already in progress.")
        }
        _state.value = BackupWorkState.Running(isRestore = true, stage = "Reading backup file…")
        val result = runCatching {
            val totalZipBytes = runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            }.getOrDefault(-1L)
            val temp = File(context.cacheDir, "restore").apply {
                deleteRecursively()
                mkdirs()
            }
            var restoredDb: File? = null
            var restoredPrefs: File? = null
            var lastPublishMs = 0L
            context.contentResolver.openInputStream(uri)?.use { rawInput ->
                val counting = CountingInputStream(BufferedInputStream(rawInput, COPY_BUFFER_BYTES))
                ZipInputStream(counting).use { zip ->
                    fun publishReadProgress() {
                        if (totalZipBytes <= 0L) return
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastPublishMs < PROGRESS_THROTTLE_MS) return
                        lastPublishMs = now
                        val frac = (counting.bytesRead.toFloat() / totalZipBytes.toFloat()).coerceIn(0f, 1f)
                        val pct = (frac * 100f).toInt().coerceIn(0, 100)
                        _state.value = BackupWorkState.Running(
                            isRestore = true,
                            stage = "Reading backup… $pct%",
                            progress = frac * 0.7f,
                        )
                    }
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        when (File(entry.name).name) {
                            DB_NAME -> {
                                val target = File(temp, DB_NAME)
                                target.outputStream().buffered(COPY_BUFFER_BYTES).use { out ->
                                    copyStream(zip, out) { publishReadProgress() }
                                }
                                restoredDb = target
                            }
                            PREFS_ENTRY -> {
                                val target = File(temp, PREFS_ENTRY)
                                target.outputStream().buffered(COPY_BUFFER_BYTES).use { out ->
                                    copyStream(zip, out) { publishReadProgress() }
                                }
                                restoredPrefs = target
                            }
                        }
                    }
                }
            } ?: error("Could not read the selected file")

            val dbBackup = restoredDb ?: error("This is not a track backup.")
            _state.value = BackupWorkState.Running(
                isRestore = true,
                stage = "Checking backup compatibility…",
                progress = 0.78f,
            )
            val currentVersion = Graph.db.openHelper.readableDatabase.version
            val backupVersion = SQLiteDatabase
                .openDatabase(dbBackup.path, null, SQLiteDatabase.OPEN_READONLY)
                .use { it.version }
            check(backupVersion <= currentVersion) {
                "This backup is from a newer version of track. Update track first."
            }

            _state.value = BackupWorkState.Running(
                isRestore = true,
                stage = "Restoring backup & settings…",
                progress = 0.9f,
            )
            Graph.db.close()
            val dbFile = context.getDatabasePath(DB_NAME)
            File(dbFile.path + "-wal").delete()
            File(dbFile.path + "-shm").delete()
            dbBackup.copyTo(dbFile, overwrite = true)
            restoredPrefs?.let { prefs ->
                val prefsFile = File(context.filesDir.parentFile, "shared_prefs/$PREFS_ENTRY")
                prefsFile.parentFile?.mkdirs()
                prefs.copyTo(prefsFile, overwrite = true)
            }
            Outcome(true, "Backup restored.")
        }.getOrElse { Outcome(false, it.message ?: "Restore failed") }
        _state.value = BackupWorkState.Finished(
            ok = result.ok,
            isRestore = true,
            message = result.message,
        )
        result
    }

    private fun copyStreamWithProgress(
        input: InputStream,
        output: OutputStream,
        initialBytes: Long,
        totalBytes: Long,
        onProgress: (percent: Int, fraction: Float) -> Unit,
    ): Long {
        var copied = 0L
        var lastPublishMs = 0L
        copyStream(input, output) { chunk ->
            copied += chunk
            if (totalBytes > 0L) {
                val now = SystemClock.elapsedRealtime()
                val totalDone = initialBytes + copied
                if (now - lastPublishMs >= PROGRESS_THROTTLE_MS || totalDone >= totalBytes) {
                    lastPublishMs = now
                    val frac = (totalDone.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    onProgress((frac * 100f).toInt().coerceIn(0, 100), frac)
                }
            }
        }
        return copied
    }

    private inline fun copyStream(
        input: InputStream,
        output: OutputStream,
        onChunk: (Int) -> Unit,
    ) {
        val buf = ByteArray(COPY_BUFFER_BYTES)
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            output.write(buf, 0, read)
            onChunk(read)
        }
    }

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) bytesRead++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) bytesRead += n
            return n
        }
    }

    /** Relaunches the app in a fresh process so Room opens the restored files. */
    fun restart(context: Context) {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        (context as? Activity)?.finishAffinity()
        Process.killProcess(Process.myPid())
    }
}
