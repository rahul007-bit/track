package app.track.app.ui.split

import app.track.app.SplitInvitePreview
import app.track.app.SplitSyncError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplitAccountCopyTest {

    @Test
    fun `phone input keeps ten national digits even when a full number is pasted`() {
        assertEquals("9876543210", splitPhoneInput("9876543210"))
        assertEquals("9876543210", splitPhoneInput("+91 98765 43210"))
        assertEquals("9876543210", splitPhoneInput("09876543210"))
        assertEquals("9876543210", splitPhoneInput("919876543210"))
        assertEquals("98765", splitPhoneInput("98765"))
        assertEquals("", splitPhoneInput("abc"))
        assertEquals("9876543210", splitPhoneInput("98765432109"))
    }

    @Test
    fun `phone normalizes to E 164`() {
        assertEquals("+919876543210", normalizeSplitPhone("9876543210"))
        assertEquals("+919876543210", normalizeSplitPhone("98765 43210"))
        assertEquals("+919876543210", normalizeSplitPhone("09876543210"))
        assertEquals("+919876543210", normalizeSplitPhone("919876543210"))
        assertEquals("+919876543210", normalizeSplitPhone("+91 98765 43210"))
        assertEquals("+447700900123", normalizeSplitPhone("+44 7700 900123"))
        assertNull(normalizeSplitPhone(""))
        assertNull(normalizeSplitPhone("12345"))
        assertNull(normalizeSplitPhone("+0123456789"))
        assertNull(normalizeSplitPhone("+"))
        assertNull(normalizeSplitPhone("987654321098765"))
        assertNull(normalizeSplitPhone("+44abc7700"))
    }

    @Test
    fun `pin input keeps six digits`() {
        assertEquals("123456", splitPinDigits("12a34567"))
        assertEquals("123456", splitPinDigits("123456"))
        assertEquals("", splitPinDigits("pin"))
    }

    @Test
    fun `wait minutes round up with at least one minute`() {
        assertEquals(1L, splitWaitMinutes(0L))
        assertEquals(1L, splitWaitMinutes(1L))
        assertEquals(1L, splitWaitMinutes(60L))
        assertEquals(2L, splitWaitMinutes(61L))
        assertEquals(15L, splitWaitMinutes(15 * 60L))
    }

    @Test
    fun `account errors read in plain words`() {
        assertEquals("Wrong number or PIN. Check and try again.", splitAccountErrorText(SplitSyncError.WrongLogin))
        assertEquals(
            "Too many tries. Try again in 15 minutes.",
            splitAccountErrorText(SplitSyncError.Locked(15 * 60L)),
        )
        assertEquals(
            "Too many tries. Try again in 1 minute.",
            splitAccountErrorText(SplitSyncError.Locked(20L)),
        )
        assertEquals(
            "Too many tries. Try again in 2 minutes.",
            splitAccountErrorText(SplitSyncError.RateLimited(90L)),
        )
        assertEquals(
            "Too many tries. Try again in a few minutes.",
            splitAccountErrorText(SplitSyncError.RateLimited(null)),
        )
        assertEquals("This number already has an account. Sign in instead.", splitAccountErrorText(SplitSyncError.PhoneTaken))
        assertEquals(
            "No internet. Check your connection and try again.",
            splitAccountErrorText(SplitSyncError.Offline),
        )
        assertEquals(
            "This invite link no longer works.",
            splitAccountErrorText(SplitSyncError.BadInvite),
        )
        assertEquals(
            "This group is no longer available.",
            splitAccountErrorText(SplitSyncError.GroupNotFound),
        )
        assertEquals("Sign in again to continue.", splitAccountErrorText(SplitSyncError.NotSignedIn))
        assertEquals("That didn't work. Try again.", splitAccountErrorText(SplitSyncError.Server(500)))
    }

    @Test
    fun `invite heading matches the invite page`() {
        assertEquals(
            "Rahul invited you to Goa trip",
            splitInviteHeading(SplitInvitePreview(groupName = "Goa trip", invitedBy = "Rahul", people = 3)),
        )
        assertEquals(
            "Rahul invited you to split expenses",
            splitInviteHeading(SplitInvitePreview(groupName = "  ", invitedBy = "Rahul", people = 0)),
        )
        assertEquals(
            "You're invited to Goa trip",
            splitInviteHeading(SplitInvitePreview(groupName = "Goa trip", invitedBy = "", people = 0)),
        )
        assertEquals(
            "You're invited to split expenses",
            splitInviteHeading(SplitInvitePreview(groupName = "", invitedBy = " ", people = 0)),
        )
    }

    @Test
    fun `invite people line counts the people already in the group`() {
        assertNull(splitInvitePeopleLine(0))
        assertEquals("1 person already in", splitInvitePeopleLine(1))
        assertEquals("3 people already in", splitInvitePeopleLine(3))
    }

    @Test
    fun `invite share text names the group and link`() {
        assertEquals(
            "Join Goa trip on track: https://track-split.rahulnixonbit.workers.dev/i/abc",
            splitInviteShareText("Goa trip", "https://track-split.rahulnixonbit.workers.dev/i/abc"),
        )
    }

    @Test
    fun `setup card hides once signed in or dismissed and the returning line only follows a dismissal`() {
        assertTrue(splitSetupCardVisible(signedIn = false, dismissed = false))
        assertFalse(splitSetupCardVisible(signedIn = true, dismissed = false))
        assertFalse(splitSetupCardVisible(signedIn = false, dismissed = true))
        assertFalse(splitSetupCardVisible(signedIn = true, dismissed = true))
        assertFalse(splitSetupCardVisible(signedIn = false, dismissed = false, hasSharedGroups = true))

        assertFalse(splitReturningSignInVisible(signedIn = false, dismissed = false, hasGroups = false))
        assertTrue(splitReturningSignInVisible(signedIn = false, dismissed = true, hasGroups = false))
        assertFalse(splitReturningSignInVisible(signedIn = false, dismissed = true, hasGroups = true))
        assertFalse(splitReturningSignInVisible(signedIn = true, dismissed = true, hasGroups = false))
    }
}
