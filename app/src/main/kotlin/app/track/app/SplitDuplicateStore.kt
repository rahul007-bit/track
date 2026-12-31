package app.track.app

import android.content.Context

/** Locally remembers duplicate payment pairs the user chose to keep both of. */
interface SplitDuplicateStore {
    fun keptBothKeys(): Set<String>
    fun keepBoth(key: String)
}

class MemorySplitDuplicateStore : SplitDuplicateStore {
    private val keys = HashSet<String>()

    override fun keptBothKeys(): Set<String> = keys.toSet()

    override fun keepBoth(key: String) {
        keys += key
    }
}

class PrefsSplitDuplicateStore(context: Context) : SplitDuplicateStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(SPLIT_DUPLICATE_PREFS, Context.MODE_PRIVATE)

    override fun keptBothKeys(): Set<String> =
        prefs.getStringSet(KEY_KEPT_BOTH, emptySet()).orEmpty().toSet()

    override fun keepBoth(key: String) {
        val merged = keptBothKeys() + key
        prefs.edit().putStringSet(KEY_KEPT_BOTH, merged).commit()
    }

    private companion object {
        const val KEY_KEPT_BOTH = "kept_both_pairs"
    }
}

internal const val SPLIT_DUPLICATE_PREFS = "split_duplicates"
