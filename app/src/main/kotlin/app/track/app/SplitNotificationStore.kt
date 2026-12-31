package app.track.app

import android.content.Context

/** Remembers which activity events and invites have already produced a notification. */
interface SplitNotificationStore {
    fun notifiedActivityKeys(): Set<String>
    fun addNotifiedActivityKeys(keys: Collection<String>)
    fun notifiedInviteIds(): Set<String>
    fun setNotifiedInviteIds(ids: Set<String>)
    fun clear()
}

/** In-memory fallback for tests and callers that do not need persistence. */
class MemorySplitNotificationStore : SplitNotificationStore {
    private val activityKeys = HashSet<String>()
    private val inviteIds = HashSet<String>()

    override fun notifiedActivityKeys(): Set<String> = activityKeys.toSet()

    override fun addNotifiedActivityKeys(keys: Collection<String>) {
        activityKeys += keys
    }

    override fun notifiedInviteIds(): Set<String> = inviteIds.toSet()

    override fun setNotifiedInviteIds(ids: Set<String>) {
        inviteIds.clear()
        inviteIds += ids
    }

    override fun clear() {
        activityKeys.clear()
        inviteIds.clear()
    }
}

class PrefsSplitNotificationStore(context: Context) : SplitNotificationStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(SPLIT_NOTIFICATION_PREFS, Context.MODE_PRIVATE)

    override fun notifiedActivityKeys(): Set<String> =
        prefs.getStringSet(KEY_ACTIVITY, emptySet()).orEmpty().toSet()

    override fun addNotifiedActivityKeys(keys: Collection<String>) {
        if (keys.isEmpty()) return
        val merged = notifiedActivityKeys() + keys
        prefs.edit().putStringSet(KEY_ACTIVITY, merged).commit()
    }

    override fun notifiedInviteIds(): Set<String> =
        prefs.getStringSet(KEY_INVITES, emptySet()).orEmpty().toSet()

    override fun setNotifiedInviteIds(ids: Set<String>) {
        prefs.edit().putStringSet(KEY_INVITES, ids.toSet()).commit()
    }

    override fun clear() {
        prefs.edit().clear().commit()
    }

    private companion object {
        const val KEY_ACTIVITY = "notified_activity"
        const val KEY_INVITES = "notified_invites"
    }
}

internal const val SPLIT_NOTIFICATION_PREFS = "split_notifications"
