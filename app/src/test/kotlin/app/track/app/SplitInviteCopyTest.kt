package app.track.app

import app.track.app.ui.split.splitRefreshErrorText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SplitInviteCopyTest {

    @Test
    fun `invite headline uses the group name or a plain one-to-one line`() {
        assertEquals("Rahul invited you to Goa trip", splitPhoneInviteHeadline("Goa trip", "Rahul"))
        assertEquals("Rahul invited you to Goa trip", splitPhoneInviteHeadline(" Goa trip ", " Rahul "))
        assertEquals("Rahul wants to split costs with you", splitPhoneInviteHeadline("", "Rahul"))
        assertEquals("Rahul wants to split costs with you", splitPhoneInviteHeadline("   ", "Rahul"))
        assertEquals("Someone invited you to Goa trip", splitPhoneInviteHeadline("Goa trip", ""))
        assertEquals(
            "Rahul invited you to Goa trip",
            splitPhoneInviteHeadline(SplitPhoneInvite("i1", "Goa trip", "Rahul", 3, 10)),
        )
    }

    @Test
    fun `people line and waiting line stay short`() {
        assertEquals("1 person", splitPhoneInvitePeopleLine(1))
        assertEquals("3 people", splitPhoneInvitePeopleLine(3))
        assertEquals("", splitPhoneInvitePeopleLine(0))
        assertNull(splitWaitingInvitesLine(0))
        assertEquals("1 invite waiting", splitWaitingInvitesLine(1))
        assertEquals("3 invites waiting", splitWaitingInvitesLine(3))
    }

    @Test
    fun `decline prompt and sent confirmation use the approved words`() {
        assertEquals("Decline this invite? Rahul can still send you a link.", splitDeclineInvitePrompt("Rahul"))
        assertEquals("Decline this invite? They can still send you a link.", splitDeclineInvitePrompt(" "))
        assertEquals(
            "Invite sent. They'll see it if they use track with this number.",
            SPLIT_INVITE_SENT_CONFIRMATION,
        )
    }

    @Test
    fun `invite errors are plain and distinct`() {
        assertEquals("That's your own number.", splitPhoneInviteErrorText(SplitSyncError.OwnNumber))
        assertEquals("Enter a 10-digit phone number.", splitPhoneInviteErrorText(SplitSyncError.BadRequest))
        assertEquals(
            "You've sent as many invites as you can today. Try again in 15 minutes.",
            splitPhoneInviteErrorText(SplitSyncError.RateLimited(900)),
        )
        assertEquals(
            "You've sent as many invites as you can today. Try again in 1 minute.",
            splitPhoneInviteErrorText(SplitSyncError.RateLimited(30)),
        )
        assertEquals(
            "You've sent as many invites as you can today. Try again tomorrow.",
            splitPhoneInviteErrorText(SplitSyncError.RateLimited(null)),
        )
        assertEquals(
            "No internet. Check your connection and try again.",
            splitPhoneInviteErrorText(SplitSyncError.Offline),
        )
        assertEquals("Sign in again to continue.", splitPhoneInviteErrorText(SplitSyncError.NotSignedIn))
        assertEquals("This group is full.", splitPhoneInviteErrorText(SplitSyncError.GroupFull))
        assertEquals("This invite is no longer available.", splitInviteAcceptErrorText(SplitSyncError.BadInvite))
        assertEquals("This invite is no longer available.", splitInviteAcceptErrorText(SplitSyncError.NotFound))
        assertEquals("This group is full.", splitInviteAcceptErrorText(SplitSyncError.GroupFull))
        assertEquals("This invite is no longer available.", splitDeclineErrorText(SplitSyncError.NotFound))
        assertEquals(
            "No internet. Check your connection and try again.",
            splitDeclineErrorText(SplitSyncError.Offline),
        )
    }

    @Test
    fun `pending invite outcomes give one plain line`() {
        assertNull(splitPendingInviteSummary(emptyList()))
        assertEquals(
            SplitInviteNotice(SPLIT_INVITE_SENT_CONFIRMATION, isError = false),
            splitPendingInviteSummary(listOf(SplitSync.SplitPendingInviteOutcome("m1", null))),
        )
        assertEquals(
            SplitInviteNotice("That's your own number.", isError = true),
            splitPendingInviteSummary(
                listOf(
                    SplitSync.SplitPendingInviteOutcome("m1", null),
                    SplitSync.SplitPendingInviteOutcome("m2", SplitSyncError.OwnNumber),
                ),
            ),
        )
        assertEquals(
            SplitInviteNotice("No internet. Check your connection and try again.", isError = true),
            splitPendingInviteSummary(
                listOf(SplitSync.SplitPendingInviteOutcome("m1", SplitSyncError.Offline)),
            ),
        )
    }

    @Test
    fun `refresh errors show only a plain offline line`() {
        assertNull(splitRefreshErrorText(SplitSyncResult.Ok(Unit)))
        assertEquals(
            "No internet. Check your connection and try again.",
            splitRefreshErrorText(SplitSyncResult.Failed(SplitSyncError.Offline)),
        )
        assertNull(splitRefreshErrorText(SplitSyncResult.Failed(SplitSyncError.NotSignedIn)))
        assertEquals(
            "Couldn't refresh. Try again.",
            splitRefreshErrorText(SplitSyncResult.Failed(SplitSyncError.Server(500))),
        )
    }
}
