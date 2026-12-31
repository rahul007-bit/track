package app.track.app

import app.track.app.ui.split.splitAccountErrorText
import app.track.app.ui.split.splitWaitMinutes

/** Invite copy shared by the Edit group page, the Split home cards and notifications. */
internal const val SPLIT_INVITE_SENT_CONFIRMATION =
    "Invite sent. They'll see it if they use track with this number."

internal const val SPLIT_INVITED_ROW = "Invited"

internal data class SplitInviteNotice(val message: String, val isError: Boolean)

internal fun splitPendingInviteSummary(outcomes: List<SplitSync.SplitPendingInviteOutcome>): SplitInviteNotice? {
    if (outcomes.isEmpty()) return null
    val firstError = outcomes.firstNotNullOfOrNull { it.error }
    return if (firstError == null) {
        SplitInviteNotice(SPLIT_INVITE_SENT_CONFIRMATION, isError = false)
    } else {
        SplitInviteNotice(splitPhoneInviteErrorText(firstError), isError = true)
    }
}

internal fun splitPhoneInviteHeadline(groupName: String, invitedBy: String): String {
    val inviter = invitedBy.trim().ifEmpty { "Someone" }
    val group = groupName.trim()
    return if (group.isEmpty()) {
        "$inviter wants to split costs with you"
    } else {
        "$inviter invited you to $group"
    }
}

internal fun splitPhoneInviteHeadline(invite: SplitPhoneInvite): String =
    splitPhoneInviteHeadline(invite.groupName, invite.invitedBy)

internal fun splitPhoneInvitePeopleLine(people: Int): String = when {
    people <= 0 -> ""
    people == 1 -> "1 person"
    else -> "$people people"
}

internal fun splitDeclineInvitePrompt(invitedBy: String): String {
    val inviter = invitedBy.trim().ifEmpty { "They" }
    return "Decline this invite? $inviter can still send you a link."
}

internal fun splitWaitingInvitesLine(count: Int): String? = when {
    count <= 0 -> null
    count == 1 -> "1 invite waiting"
    else -> "$count invites waiting"
}

internal fun splitPhoneInviteErrorText(error: SplitSyncError): String = when (error) {
    SplitSyncError.OwnNumber -> "That's your own number."
    SplitSyncError.BadRequest -> "Enter a 10-digit phone number."
    SplitSyncError.BadMember -> "That person is no longer in the group."
    is SplitSyncError.RateLimited, is SplitSyncError.Locked -> {
        val seconds = when (error) {
            is SplitSyncError.RateLimited -> error.retryAfterSec
            is SplitSyncError.Locked -> error.retryAfterSec
            else -> null
        }
        seconds?.let {
            val minutes = splitWaitMinutes(it)
            val label = if (minutes == 1L) "1 minute" else "$minutes minutes"
            "You've sent as many invites as you can today. Try again in $label."
        } ?: "You've sent as many invites as you can today. Try again tomorrow."
    }
    SplitSyncError.GroupFull -> "This group is full."
    SplitSyncError.BadInvite -> "This invite is no longer available."
    SplitSyncError.NotSignedIn -> "Sign in again to continue."
    SplitSyncError.Offline -> "No internet. Check your connection and try again."
    SplitSyncError.GroupNotFound, SplitSyncError.NotFound, SplitSyncError.NotShared ->
        "This group is no longer available."
    else -> splitAccountErrorText(error)
}

internal fun splitInviteAcceptErrorText(error: SplitSyncError): String = when (error) {
    SplitSyncError.BadInvite, SplitSyncError.NotFound -> "This invite is no longer available."
    SplitSyncError.GroupFull -> "This group is full."
    SplitSyncError.NotSignedIn -> "Sign in again to continue."
    else -> splitAccountErrorText(error)
}

internal fun splitDeclineErrorText(error: SplitSyncError): String = when (error) {
    SplitSyncError.BadInvite, SplitSyncError.NotFound -> "This invite is no longer available."
    SplitSyncError.NotSignedIn -> "Sign in again to continue."
    else -> splitAccountErrorText(error)
}
