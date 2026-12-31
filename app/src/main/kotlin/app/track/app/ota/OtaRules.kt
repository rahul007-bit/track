package app.track.app.ota

import android.content.Context
import app.track.core.parser.RulesEngine
import app.track.core.parser.RulesLoader
import java.io.File

/** One complete rules file plus the revision number it was published under. */
data class RulesPack(val json: String, val revision: Int)

internal fun validatesAsRules(json: String): Boolean =
    runCatching { RulesEngine(RulesLoader.load(json)) }.isSuccess

/**
 * Downloaded rules replace the bundled asset only when they are newer and still parse.
 * Missing, older or corrupt downloads fall back to the bundled file, so a bad publish can
 * never leave the app without a rules engine. The bundled file wins a tie because an app
 * update can add sections (such as mail_senders) without a new revision.
 */
internal fun selectRules(
    bundled: RulesPack,
    downloaded: RulesPack?,
    validate: (String) -> Boolean = ::validatesAsRules,
): RulesPack = when {
    downloaded == null -> bundled
    downloaded.revision <= bundled.revision -> bundled
    !validate(downloaded.json) -> bundled
    else -> downloaded
}

/** Private on-device copy of the last verified rules download. */
internal object OtaRulesFiles {

    private const val DIR = "ota"
    private const val FILE = "rules.json"
    private const val PREFS = "track_ota_prefs"
    private const val KEY_REVISION = "downloaded_rules_revision"
    private const val KEY_SHA256 = "downloaded_rules_sha256"

    fun read(context: Context): RulesPack? {
        val file = File(File(context.filesDir, DIR), FILE)
        if (!file.exists()) return null
        val revision = prefs(context).getInt(KEY_REVISION, -1)
        if (revision < 0) return null
        return runCatching { RulesPack(file.readText(), revision) }.getOrNull()
    }

    fun write(context: Context, rules: RulesPack, sha256: String) {
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        val target = File(dir, FILE)
        val temp = File(dir, "$FILE.tmp")
        temp.writeText(rules.json)
        if (target.exists() && !target.delete()) error("could not replace the stored rules file")
        if (!temp.renameTo(target)) {
            temp.delete()
            error("could not store the downloaded rules file")
        }
        prefs(context).edit()
            .putInt(KEY_REVISION, rules.revision)
            .putString(KEY_SHA256, sha256)
            .apply()
    }

    fun clear(context: Context) {
        File(File(context.filesDir, DIR), FILE).delete()
        prefs(context).edit().remove(KEY_REVISION).remove(KEY_SHA256).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
