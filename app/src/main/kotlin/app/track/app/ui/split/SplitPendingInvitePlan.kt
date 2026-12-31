package app.track.app.ui.split

import app.track.app.SplitPendingPhoneStore
import app.track.app.SplitStore
import kotlinx.coroutines.flow.first

/** Stores waiting phone invites against the new group's member ids, matching people by name. */
internal suspend fun storePendingPhonesForGroup(
    store: SplitStore,
    pendingPhones: SplitPendingPhoneStore,
    groupId: String,
    people: List<SplitPersonWithPhone>,
): Int {
    val withPhones = people.mapNotNull { person ->
        splitPhoneE164(person.phoneNational)?.let { person.name.trim() to it }
    }
    if (withPhones.isEmpty()) return 0
    val snapshot = runCatching { store.observeGroup(groupId).first() }.getOrNull() ?: return 0
    val members = snapshot.members.filter { !it.isMe && !it.deleted && !it.removed }
    val used = HashSet<String>()
    var count = 0
    for ((name, e164) in withPhones) {
        val key = splitPersonKey(name)
        val member = members.firstOrNull { it.id !in used && splitPersonKey(it.name) == key } ?: continue
        used += member.id
        pendingPhones.put(groupId, member.id, e164)
        count++
    }
    return count
}
