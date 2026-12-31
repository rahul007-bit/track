package app.track.app

import app.track.core.parser.RulesConfig
import app.track.core.parser.RulesEngine
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class SmsIngestorPromoSenderTest {

    private val engine = RulesEngine(RulesConfig("", 0, "0", emptyList()))

    private val dao = Proxy.newProxyInstance(
        TrackDao::class.java.classLoader,
        arrayOf(TrackDao::class.java),
    ) { _, _, _ -> null } as TrackDao

    @Test
    fun dltPromotionalSendersAreIgnoredBeforeReview() = runBlocking {
        val ingestor = SmsIngestor(engine, dao)
        val result = ingestor.ingest(
            sender = "AD-AIRFSC-P",
            rawBody = "Shop your heart out, get up to Rs. 1,234 cashback on your favourite shopping apps.",
            smsTimeMs = 1797741000000L,
        )
        assertEquals(IngestResult.IGNORED, result.result)
    }
}
