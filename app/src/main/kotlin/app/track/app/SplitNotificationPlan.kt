package app.track.app

/** Pure decisions and copy for Split notifications; Android posting lives in SplitNotifications. */
sealed interface SplitSyncNotice {
    data class GroupActivity(
        val groupId: String,
        val groupName: String,
        val lines: List<String>,
    ) : SplitSyncNotice

    data class Invites(val invites: List<SplitPhoneInvite>) : SplitSyncNotice
}

interface SplitSyncNotifier {
    fun onNotice(notice: SplitSyncNotice)
    fun onSignedOut()
}

internal data class SplitNotificationCopy(
    val title: String,
    val text: String,
    val lines: List<String>,
)

internal const val SPLIT_NOTICE_MAX_AGE_MS = 24L * 60L * 60L * 1000L

/** One notification line for a pulled activity event; null when the event is not shown. */
internal fun splitActivityNotificationLine(
    event: SplitActivityEvent,
    groupName: String,
    memberNames: Map<String, String>,
): String? {
    val actorId = event.actorMemberId ?: return null
    val actor = memberNames[actorId]?.trim()?.takeIf { it.isNotEmpty() } ?: "Someone"
    val group = groupName.trim()
    val inGroup = if (group.isNotEmpty()) " in $group" else ""
    return when (event.kind) {
        SplitKinds.EXPENSE -> {
            val title = event.title?.trim()?.takeIf { it.isNotEmpty() } ?: "an expense"
            when (event.action) {
                SplitActivityActions.ADDED -> "$actor added $title$inGroup"
                SplitActivityActions.EDITED -> "$actor changed $title$inGroup"
                SplitActivityActions.DELETED -> "$actor deleted $title$inGroup"
                SplitActivityActions.RESTORED -> "$actor restored $title$inGroup"
                else -> null
            }
        }

        SplitKinds.PAYMENT -> when (event.action) {
            SplitActivityActions.ADDED -> "$actor recorded a payment$inGroup"
            SplitActivityActions.EDITED -> "$actor changed a payment$inGroup"
            SplitActivityActions.DELETED -> "$actor deleted a payment$inGroup"
            SplitActivityActions.RESTORED -> "$actor restored a payment$inGroup"
            else -> null
        }

        SplitKinds.MEMBER -> {
            val target = memberNames[event.recordId]?.trim()?.takeIf { it.isNotEmpty() }
                ?: event.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: "Someone"
            when (event.action) {
                SplitActivityActions.JOINED ->
                    if (group.isNotEmpty()) "$actor joined $group" else "$actor joined"
                SplitActivityActions.LEFT ->
                    if (group.isNotEmpty()) "$actor left $group" else "$actor left"
                SplitActivityActions.REMOVED ->
                    if (group.isNotEmpty()) {
                        "$actor removed $target from $group"
                    } else {
                        "$actor removed $target"
                    }
                else -> null
            }
        }

        else -> null
    }
}

internal fun shouldNotifySplitActivityEvent(
    event: SplitActivityEvent,
    meMemberId: String?,
    nowMs: Long,
): Boolean {
    val actorId = event.actorMemberId ?: return false
    if (meMemberId == null || actorId == meMemberId) return false
    if (event.atMs < nowMs - SPLIT_NOTICE_MAX_AGE_MS) return false
    return true
}

internal data class SplitActivityNoticePlan(
    val keys: List<String>,
    val notice: SplitSyncNotice.GroupActivity?,
)

/** Picks notification lines from a freshly pulled activity page; [notify] is false on a group's first pull. */
internal fun planSplitActivityNotifications(
    groupId: String,
    groupName: String,
    meMemberId: String?,
    events: List<SplitActivityEvent>,
    memberNames: Map<String, String>,
    nowMs: Long,
    alreadyNotified: Set<String>,
    notify: Boolean,
): SplitActivityNoticePlan {
    if (!notify) return SplitActivityNoticePlan(emptyList(), null)
    val keys = ArrayList<String>()
    val lines = ArrayList<String>()
    val seen = HashSet<String>()
    for (event in events) {
        if (!shouldNotifySplitActivityEvent(event, meMemberId, nowMs)) continue
        val key = "$groupId:${event.seq}"
        if (key in alreadyNotified || !seen.add(key)) continue
        val line = splitActivityNotificationLine(event, groupName, memberNames) ?: continue
        keys += key
        lines += line
    }
    val notice = if (lines.isEmpty()) {
        null
    } else {
        SplitSyncNotice.GroupActivity(
            groupId = groupId,
            groupName = groupName.trim(),
            lines = lines,
        )
    }
    return SplitActivityNoticePlan(keys = keys, notice = notice)
}

internal fun splitGroupNotificationCopy(groupName: String, lines: List<String>): SplitNotificationCopy {
    val group = groupName.trim()
    return when (lines.size) {
        0 -> SplitNotificationCopy(title = "Shared groups", text = "", lines = emptyList())
        1 -> SplitNotificationCopy(title = "Shared groups", text = lines.single(), lines = lines)
        else -> {
            val text = if (group.isEmpty()) {
                "${lines.size} changes"
            } else {
                "${lines.size} changes in $group"
            }
            SplitNotificationCopy(title = "Shared groups", text = text, lines = lines)
        }
    }
}

internal fun splitInviteNotificationCopy(invites: List<SplitPhoneInvite>): SplitNotificationCopy {
    val lines = invites.map(::splitPhoneInviteHeadline)
    val text = when (lines.size) {
        0 -> ""
        1 -> lines.single()
        else -> "${lines.size} invites waiting"
    }
    return SplitNotificationCopy(title = "Shared groups", text = text, lines = lines)
}
