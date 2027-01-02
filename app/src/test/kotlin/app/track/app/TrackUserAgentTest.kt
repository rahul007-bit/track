package app.track.app

import kotlin.test.Test
import kotlin.test.assertEquals

class TrackUserAgentTest {

    @Test
    fun `carries the app version in the format the servers parse`() {
        assertEquals("track/${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}; Android)", trackUserAgent)
        assertEquals(
            true,
            Regex("""^track/\d+\.\d+\.\d+ \(\d+; Android\)$""").matches(trackUserAgent),
        )
    }
}
