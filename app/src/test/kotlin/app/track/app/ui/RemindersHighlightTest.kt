package app.track.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class RemindersHighlightTest {

    @Test
    fun `highlight index accounts for the items above saved reminders`() {
        assertEquals(5, reminderHighlightIndex(0, hasPermissionBanner = false, detectedPaymentCount = 0))
        assertEquals(6, reminderHighlightIndex(0, hasPermissionBanner = true, detectedPaymentCount = 0))
        assertEquals(8, reminderHighlightIndex(0, hasPermissionBanner = false, detectedPaymentCount = 2))
        assertEquals(9, reminderHighlightIndex(0, hasPermissionBanner = true, detectedPaymentCount = 2))
        assertEquals(11, reminderHighlightIndex(2, hasPermissionBanner = true, detectedPaymentCount = 2))
    }

    @Test
    fun `missing reminder has no scroll position`() {
        assertEquals(-1, reminderHighlightIndex(-1, hasPermissionBanner = false, detectedPaymentCount = 0))
    }
}
