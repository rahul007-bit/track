package app.track.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CardPagerIndicatorTest {

    @Test
    fun `dot active fraction is 1 on the page and falls to 0 one page away`() {
        assertEquals(1f, dotActiveFraction(1f, 1))
        assertEquals(0f, dotActiveFraction(1f, 0))
        assertEquals(0.5f, dotActiveFraction(0.5f, 0))
        assertEquals(0.5f, dotActiveFraction(0.5f, 1))
        assertEquals(0f, dotActiveFraction(2.4f, 0))
    }

    @Test
    fun `dot centres follow the pill while the track width stays constant`() {
        assertEquals(listOf(9f, 27f, 39f), dotTrackCenters(0f, 3))
        assertEquals(listOf(6f, 24f, 39f), dotTrackCenters(0.5f, 3))

        fun trackEnd(pagePosition: Float, count: Int): Float {
            val centers = dotTrackCenters(pagePosition, count)
            val lastWidth = CARD_DOT_WIDTH_DP +
                (CARD_DOT_ACTIVE_WIDTH_DP - CARD_DOT_WIDTH_DP) *
                dotActiveFraction(pagePosition, count - 1)
            return centers.last() + lastWidth / 2f
        }
        assertEquals(trackEnd(0f, 4), trackEnd(0.5f, 4))
        assertEquals(trackEnd(0f, 4), trackEnd(2.75f, 4))
        assertTrue(dotTrackCenters(0f, 0).isEmpty())
    }

    @Test
    fun `scrub x maps through the dot centres and clamps at both ends`() {
        val centers = dotTrackCenters(0f, 4)
        assertEquals(0f, pagePositionForDotX(-20f, centers))
        assertEquals(0f, pagePositionForDotX(centers[0], centers))
        assertEquals(1f, pagePositionForDotX(centers[1], centers))
        assertEquals(2f, pagePositionForDotX(centers[2], centers))
        assertEquals(3f, pagePositionForDotX(centers[3], centers))
        assertEquals(3f, pagePositionForDotX(centers[3] + 50f, centers))
        val midpoint = (centers[1] + centers[2]) / 2f
        assertEquals(1.5f, pagePositionForDotX(midpoint, centers))
        assertEquals(0f, pagePositionForDotX(10f, listOf(3f)))
        assertEquals(0f, pagePositionForDotX(10f, emptyList()))
    }

    @Test
    fun `taps resolve to the nearest dot centre`() {
        val centers = dotTrackCenters(0f, 4)
        assertEquals(0, nearestDotIndex(centers[0], centers))
        assertEquals(1, nearestDotIndex(centers[1] + 0.5f, centers))
        assertEquals(2, nearestDotIndex(centers[2] - 1f, centers))
        assertEquals(3, nearestDotIndex(centers[3] + 12f, centers))
        assertEquals(0, nearestDotIndex(5f, emptyList()))
    }
}
