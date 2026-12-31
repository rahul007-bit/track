package app.track.app

import androidx.compose.runtime.mutableStateOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AppScreenNavigatorTest {

    private fun navigator(initial: AppScreen = AppScreen.HOME): AppScreenNavigator {
        val screen = mutableStateOf(initial)
        val history = mutableStateOf(emptyList<AppScreen>())
        return AppScreenNavigator(screen, history)
    }

    @Test
    fun `back on an empty history falls back to home`() {
        val nav = navigator(AppScreen.SETTINGS)

        nav.goBack()

        assertEquals(AppScreen.HOME, nav.screen)
        assertTrue(nav.history.isEmpty())
    }

    @Test
    fun `opening a different screen pushes the current one`() {
        val nav = navigator()

        nav.open(AppScreen.INSIGHTS)

        assertEquals(AppScreen.INSIGHTS, nav.screen)
        assertEquals(listOf(AppScreen.HOME), nav.history)

        nav.goBack()

        assertEquals(AppScreen.HOME, nav.screen)
        assertTrue(nav.history.isEmpty())
    }

    @Test
    fun `opening the current screen does not grow history`() {
        val nav = navigator()

        nav.open(AppScreen.HOME)
        assertEquals(listOf<AppScreen>(), nav.history)

        nav.open(AppScreen.INSIGHTS)
        nav.open(AppScreen.INSIGHTS)
        assertEquals(listOf(AppScreen.HOME), nav.history)
    }

    @Test
    fun `category drill down unwinds through insights to the source`() {
        val nav = navigator()

        nav.open(AppScreen.INSIGHTS)
        nav.open(AppScreen.TRANSACTIONS)
        assertEquals(listOf(AppScreen.HOME, AppScreen.INSIGHTS), nav.history)

        nav.goBack()
        assertEquals(AppScreen.INSIGHTS, nav.screen)

        nav.goBack()
        assertEquals(AppScreen.HOME, nav.screen)
        assertTrue(nav.history.isEmpty())
    }

    @Test
    fun `review opened from settings returns to settings then its source`() {
        val nav = navigator()

        nav.open(AppScreen.SETTINGS)
        nav.open(AppScreen.NEEDS_REVIEW)

        nav.goBack()
        assertEquals(AppScreen.SETTINGS, nav.screen)

        nav.goBack()
        assertEquals(AppScreen.HOME, nav.screen)
    }

    @Test
    fun `transactions opened over home returns home`() {
        val nav = navigator()

        nav.open(AppScreen.TRANSACTIONS)

        nav.goBack()

        assertEquals(AppScreen.HOME, nav.screen)
        assertTrue(nav.history.isEmpty())
    }

    @Test
    fun `business opened from home returns home`() {
        val nav = navigator()

        nav.open(AppScreen.BUSINESS)

        assertEquals(AppScreen.BUSINESS, nav.screen)
        assertEquals(listOf(AppScreen.HOME), nav.history)

        nav.goBack()

        assertEquals(AppScreen.HOME, nav.screen)
        assertTrue(nav.history.isEmpty())
    }

    @Test
    fun `reminders opened from settings or home restores back stack`() {
        val nav = navigator()

        nav.open(AppScreen.SETTINGS)
        nav.open(AppScreen.REMINDERS)

        nav.goBack()
        assertEquals(AppScreen.SETTINGS, nav.screen)

        nav.goBack()
        assertEquals(AppScreen.HOME, nav.screen)
        assertTrue(nav.history.isEmpty())
    }

    @Test
    fun `new split group replaces the form so back returns to split home`() {
        val nav = navigator()

        nav.open(AppScreen.SPLIT)
        nav.open(AppScreen.SPLIT_NEW_GROUP)
        assertEquals(listOf(AppScreen.HOME, AppScreen.SPLIT), nav.history)

        nav.replace(AppScreen.SPLIT_GROUP)
        assertEquals(AppScreen.SPLIT_GROUP, nav.screen)
        assertEquals(listOf(AppScreen.HOME, AppScreen.SPLIT), nav.history)

        nav.goBack()
        assertEquals(AppScreen.SPLIT, nav.screen)

        nav.open(AppScreen.SPLIT_GROUP)
        nav.goBack()
        assertEquals(AppScreen.SPLIT, nav.screen)

        nav.goBack()
        assertEquals(AppScreen.HOME, nav.screen)
        assertTrue(nav.history.isEmpty())
    }
}
