package app.track.app.ui.split

import app.track.app.SplitInvitePreview
import app.track.app.SplitSyncError
import app.track.app.SplitSyncResult
import kotlin.math.max

private val SplitPhonePattern = Regex("^\\+[1-9][0-9]{6,14}$")

/** Keeps the +91 field to the 10-digit national part, even when a full number is pasted. */
internal fun splitPhoneInput(raw: String): String {
    val digits = raw.filter(Char::isDigit)
    return when {
        digits.length > 10 && digits.startsWith("91") -> digits.drop(2).take(10)
        digits.length > 10 && digits.startsWith("0") -> digits.drop(1).take(10)
        else -> digits.take(10)
    }
}

/** E.164 for the account API: a 10-digit number gets +91, a full number keeps its country code. */
internal fun normalizeSplitPhone(raw: String): String? {
    val compact = raw.trim().filter { it.isDigit() || it == '+' }
    val e164 = when {
        compact.startsWith("+") -> {
            val digits = compact.drop(1)
            if (digits.isEmpty() || digits.any { !it.isDigit() } || digits.startsWith("0")) return null
            "+$digits"
        }

        else -> {
            val digits = compact.filter(Char::isDigit)
            when {
                digits.length == 10 -> "+91$digits"
                digits.length == 11 && digits.startsWith("0") -> "+91${digits.drop(1)}"
                digits.length == 12 && digits.startsWith("91") -> "+$digits"
                else -> return null
            }
        }
    }
    return e164.takeIf(SplitPhonePattern::matches)
}

internal fun splitPinDigits(raw: String): String = raw.filter(Char::isDigit).take(6)

internal fun splitWaitMinutes(retryAfterSec: Long): Long = max(1L, (retryAfterSec + 59L) / 60L)

private fun splitMinutesText(minutes: Long): String =
    if (minutes == 1L) "1 minute" else "$minutes minutes"

/** Plain words for every failure an account, share or join step can show. */
internal fun splitAccountErrorText(error: SplitSyncError): String = when (error) {
    SplitSyncError.NotSignedIn -> "Sign in again to continue."
    SplitSyncError.WrongLogin -> "Wrong number or PIN. Check and try again."
    is SplitSyncError.Locked -> "Too many tries. Try again in ${splitMinutesText(splitWaitMinutes(error.retryAfterSec))}."
    is SplitSyncError.RateLimited -> error.retryAfterSec?.let {
        "Too many tries. Try again in ${splitMinutesText(splitWaitMinutes(it))}."
    } ?: "Too many tries. Try again in a few minutes."
    SplitSyncError.PhoneTaken -> "This number already has an account. Sign in instead."
    SplitSyncError.BadRequest -> "Check the name, number and PIN."
    SplitSyncError.OwnNumber -> "That's your own number."
    SplitSyncError.BadMember -> "That person is no longer in the group."
    SplitSyncError.BadInvite -> "This invite link no longer works."
    SplitSyncError.BadGroup, SplitSyncError.GroupNotFound, SplitSyncError.NotFound ->
        "This group is no longer available."
    SplitSyncError.GroupFull -> "This group is full."
    SplitSyncError.NotShared -> "This group isn't shared yet."
    is SplitSyncError.ChooseMember -> "Pick which person you are."
    SplitSyncError.BadRecord, is SplitSyncError.Server -> "That didn't work. Try again."
    SplitSyncError.Offline -> "No internet. Check your connection and try again."
}

internal fun splitRefreshErrorText(result: SplitSyncResult<Unit>): String? = when (result) {
    is SplitSyncResult.Ok -> null
    is SplitSyncResult.Failed -> when (result.error) {
        SplitSyncError.Offline -> "No internet. Check your connection and try again."
        SplitSyncError.NotSignedIn -> null
        else -> "Couldn't refresh. Try again."
    }
}

/** Matches the invite web page wording. */
internal fun splitInviteHeading(preview: SplitInvitePreview): String {
    val inviter = preview.invitedBy.trim()
    val group = preview.groupName.trim()
    return when {
        inviter.isNotEmpty() && group.isNotEmpty() -> "$inviter invited you to $group"
        inviter.isNotEmpty() -> "$inviter invited you to split expenses"
        group.isNotEmpty() -> "You're invited to $group"
        else -> "You're invited to split expenses"
    }
}

internal fun splitInvitePeopleLine(people: Int): String? = when {
    people <= 0 -> null
    people == 1 -> "1 person already in"
    else -> "$people people already in"
}

internal fun splitInviteShareText(groupName: String, url: String): String =
    "Join $groupName on track: $url"

/** The Split home setup card shows while signed out until the user picks "This phone only".
 *  Someone who already shared groups gets the sign-in line instead. */
internal fun splitSetupCardVisible(signedIn: Boolean, dismissed: Boolean, hasSharedGroups: Boolean = false): Boolean =
    !signedIn && !dismissed && !hasSharedGroups

/** After the card is dismissed, returning users get a quiet sign-in line on an empty Split home. */
internal fun splitReturningSignInVisible(
    signedIn: Boolean,
    dismissed: Boolean,
    hasGroups: Boolean,
): Boolean = !signedIn && dismissed && !hasGroups
