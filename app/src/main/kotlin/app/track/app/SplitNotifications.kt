package app.track.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

sealed interface SplitNotificationTarget {
    data class Group(val groupId: String) : SplitNotificationTarget
    data object Home : SplitNotificationTarget
}

internal const val SPLIT_EXTRA_OPEN_GROUP = "track_split_open_group"
internal const val SPLIT_EXTRA_OPEN_HOME = "track_split_open_home"

internal fun splitNotificationTarget(groupId: String?, openHome: Boolean): SplitNotificationTarget? = when {
    !groupId.isNullOrBlank() -> SplitNotificationTarget.Group(groupId)
    openHome -> SplitNotificationTarget.Home
    else -> null
}

/** The one way split notifications open MainActivity; a typed [target] is required to post. */
internal fun splitPendingIntent(
    context: Context,
    target: SplitNotificationTarget,
    requestCode: Int,
): PendingIntent {
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        when (target) {
            is SplitNotificationTarget.Group -> putExtra(SPLIT_EXTRA_OPEN_GROUP, target.groupId)
            SplitNotificationTarget.Home -> putExtra(SPLIT_EXTRA_OPEN_HOME, true)
        }
    }
    return PendingIntent.getActivity(
        context,
        requestCode,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

object SplitNotifications {
    private const val CHANNEL_ID = "split_groups"
    internal const val INVITE_NOTIFICATION_ID = 499_999
    internal const val GROUP_NOTIFICATION_BASE = 500_000
    internal const val GROUP_NOTIFICATION_RANGE = 100_000
    private const val MAX_INBOX_LINES = 5

    internal fun groupNotificationId(groupId: String): Int =
        GROUP_NOTIFICATION_BASE +
            (groupId.hashCode() and Int.MAX_VALUE) % GROUP_NOTIFICATION_RANGE

    internal fun isGroupNotificationId(id: Int): Boolean =
        id >= GROUP_NOTIFICATION_BASE && id < GROUP_NOTIFICATION_BASE + GROUP_NOTIFICATION_RANGE

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Shared groups",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Changes in your shared groups and invites"
            },
        )
    }

    fun notify(context: Context, notice: SplitSyncNotice) {
        when (notice) {
            is SplitSyncNotice.GroupActivity -> notifyGroupActivity(context, notice)
            is SplitSyncNotice.Invites -> notifyInvites(context, notice.invites)
        }
    }

    fun notifyGroupActivity(context: Context, notice: SplitSyncNotice.GroupActivity) {
        if (notice.lines.isEmpty()) return
        if (!TrackNotifications.hasNotificationPermission(context)) return
        ensureChannel(context)
        val lines = synchronized(groupLines) {
            val existing = groupLines.getOrPut(notice.groupId) { ArrayList() }
            existing += notice.lines
            existing.toList()
        }
        val copy = splitGroupNotificationCopy(notice.groupName, lines)
        post(
            context = context,
            notificationId = groupNotificationId(notice.groupId),
            copy = copy,
            target = SplitNotificationTarget.Group(notice.groupId),
        )
    }

    fun notifyInvites(context: Context, invites: List<SplitPhoneInvite>) {
        if (invites.isEmpty()) return
        if (!TrackNotifications.hasNotificationPermission(context)) return
        ensureChannel(context)
        val copy = splitInviteNotificationCopy(invites)
        post(
            context = context,
            notificationId = INVITE_NOTIFICATION_ID,
            copy = copy,
            target = SplitNotificationTarget.Home,
        )
    }

    private fun post(
        context: Context,
        notificationId: Int,
        copy: SplitNotificationCopy,
        target: SplitNotificationTarget,
    ) {
        val pendingIntent = splitPendingIntent(context, target, notificationId)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(LauncherIcon.notificationSmallIcon(context))
            .setContentTitle(copy.title)
            .setContentText(copy.text)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setVisibility(notificationVisibility())
        if (copy.lines.size > 1) {
            val inbox = NotificationCompat.InboxStyle()
            copy.lines.take(MAX_INBOX_LINES).forEach { inbox.addLine(it) }
            if (copy.lines.size > MAX_INBOX_LINES) {
                inbox.setSummaryText("+${copy.lines.size - MAX_INBOX_LINES} more")
            }
            builder.setStyle(inbox)
        } else {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(copy.text))
        }
        try {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        } catch (_: SecurityException) {
            // Permission revoked between the check and the post; skip quietly.
        }
    }

    fun clearGroup(context: Context, groupId: String) {
        synchronized(groupLines) { groupLines.remove(groupId) }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.cancel(groupNotificationId(groupId))
    }

    fun clearGroupNotifications(context: Context) {
        synchronized(groupLines) { groupLines.clear() }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        for (active in manager.activeNotifications) {
            if (isGroupNotificationId(active.id)) manager.cancel(active.id)
        }
    }

    fun clearInvites(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.cancel(INVITE_NOTIFICATION_ID)
    }

    fun clearAll(context: Context) {
        clearGroupNotifications(context)
        clearInvites(context)
        synchronized(groupLines) { groupLines.clear() }
    }

    private val groupLines = HashMap<String, MutableList<String>>()
}
