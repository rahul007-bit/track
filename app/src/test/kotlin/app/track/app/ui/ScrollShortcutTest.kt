package app.track.app.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScrollShortcutTest {

    @Test
    fun `shortcut stays hidden at the top of the list`() {
        assertFalse(shouldShowScrollShortcut(0))
        assertFalse(shouldShowScrollShortcut(1))
    }

    @Test
    fun `shortcut appears once two rows have scrolled away`() {
        assertTrue(shouldShowScrollShortcut(2))
        assertTrue(shouldShowScrollShortcut(12))
    }
}
