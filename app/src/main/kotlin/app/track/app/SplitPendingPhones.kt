package app.track.app

import android.content.Context

/** Phone numbers kept on this phone only while a member's invite waits to be sent. */
interface SplitPendingPhoneStore {
    fun all(): Map<String, String>
    fun phoneFor(groupId: String, memberId: String): String?
    fun forGroup(groupId: String): Map<String, String>
    fun put(groupId: String, memberId: String, phoneE164: String)
    fun remove(groupId: String, memberId: String)
    fun removeGroup(groupId: String)
    fun clear()
}

class MemorySplitPendingPhoneStore : SplitPendingPhoneStore {
    private val entries = LinkedHashMap<String, String>()

    override fun all(): Map<String, String> = entries.toMap()

    override fun phoneFor(groupId: String, memberId: String): String? = entries[key(groupId, memberId)]

    override fun forGroup(groupId: String): Map<String, String> {
        val prefix = "$groupId:"
        return entries.filterKeys { it.startsWith(prefix) }
            .mapKeys { (key, _) -> key.removePrefix(prefix) }
    }

    override fun put(groupId: String, memberId: String, phoneE164: String) {
        entries[key(groupId, memberId)] = phoneE164
    }

    override fun remove(groupId: String, memberId: String) {
        entries.remove(key(groupId, memberId))
    }

    override fun removeGroup(groupId: String) {
        val prefix = "$groupId:"
        entries.keys.removeAll { it.startsWith(prefix) }
    }

    override fun clear() {
        entries.clear()
    }

    private fun key(groupId: String, memberId: String): String = "$groupId:$memberId"
}

class PrefsSplitPendingPhoneStore(context: Context) : SplitPendingPhoneStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(SPLIT_PENDING_PHONE_PREFS, Context.MODE_PRIVATE)

    override fun all(): Map<String, String> =
        decodeSplitPendingPhones(prefs.getStringSet(KEY_ENTRIES, emptySet()).orEmpty())

    override fun phoneFor(groupId: String, memberId: String): String? = all()["$groupId:$memberId"]

    override fun forGroup(groupId: String): Map<String, String> = all()
        .filterKeys { it.startsWith("$groupId:") }
        .mapKeys { (key, _) -> key.substring(groupId.length + 1) }

    override fun put(groupId: String, memberId: String, phoneE164: String) {
        val updated = all().toMutableMap()
        updated["$groupId:$memberId"] = phoneE164
        save(updated)
    }

    override fun remove(groupId: String, memberId: String) {
        val updated = all().toMutableMap()
        if (updated.remove("$groupId:$memberId") != null) save(updated)
    }

    override fun removeGroup(groupId: String) {
        val updated = all().filterKeys { !it.startsWith("$groupId:") }
        save(updated)
    }

    override fun clear() {
        prefs.edit().remove(KEY_ENTRIES).commit()
    }

    private fun save(entries: Map<String, String>) {
        prefs.edit().putStringSet(KEY_ENTRIES, encodeSplitPendingPhones(entries)).commit()
    }

    private companion object {
        const val KEY_ENTRIES = "entries"
    }
}

internal const val SPLIT_PENDING_PHONE_PREFS = "split_pending_phones"

internal fun encodeSplitPendingPhones(entries: Map<String, String>): Set<String> =
    entries.mapTo(HashSet()) { (key, phone) ->
        val split = key.indexOf(':')
        val groupId = key.substring(0, split)
        val memberId = key.substring(split + 1)
        "$groupId|$memberId|$phone"
    }

internal fun decodeSplitPendingPhones(entries: Set<String>): Map<String, String> =
    entries.mapNotNull { entry ->
        val first = entry.indexOf('|')
        val second = if (first >= 0) entry.indexOf('|', first + 1) else -1
        if (first <= 0 || second <= first + 1) return@mapNotNull null
        "${entry.substring(0, first)}:${entry.substring(first + 1, second)}" to entry.substring(second + 1)
    }.toMap()

/** Some failures mean no invite is waiting, so the number should not stay stored. */
internal fun splitInviteKeepsStoredPhone(error: SplitSyncError): Boolean = when (error) {
    SplitSyncError.OwnNumber, SplitSyncError.BadRequest, SplitSyncError.BadMember,
    SplitSyncError.BadInvite, SplitSyncError.NotShared, SplitSyncError.GroupNotFound,
    SplitSyncError.NotFound, SplitSyncError.BadGroup -> false
    else -> true
}
