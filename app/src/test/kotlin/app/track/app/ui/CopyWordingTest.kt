package app.track.app.ui

import app.track.core.parser.PaymentNotifications
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class CopyWordingTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 14, minute: Int = 14): Long =
        LocalDateTime.of(year, month, day, hour, minute)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

    @Test
    fun `sender source label names the real source`() {
        assertEquals("SMS", transactionSourceLabel("AD-SYNTHETIC"))
        assertEquals("Gmail", transactionSourceLabel(PaymentNotifications.GMAIL_EMAIL_SENDER))
        assertEquals(
            "Gmail notification",
            transactionSourceLabel("NOTIF-${PaymentNotifications.GMAIL_PACKAGE}"),
        )
    }

    @Test
    fun `countWords handles singular plural and grouping`() {
        assertEquals("1 transaction", countWords(1, "transaction"))
        assertEquals("2 transactions", countWords(2, "transaction"))
        assertEquals("1,234 transactions", countWords(1234, "transaction"))
        assertEquals("0 messages", countWords(0, "message"))
        assertEquals("1 bill", countWords(1, "bill"))
        assertEquals("3 bills", countWords(3, "bill"))
    }

    @Test
    fun `amounts show decimals only for non-zero paise`() {
        assertEquals("₹500", formatInrPaise(50_000L))
        assertEquals("₹500.50", formatInrPaise(50_050L))
        assertEquals("₹1,234", formatInrPaise(123_400L))
    }

    @Test
    fun `display timestamp uses a four digit year outside the current year`() {
        val nowMs = ms(2026, 12, 14, 15, 0)
        assertEquals(
            "Today, 2:14 pm",
            formatDisplayTimestamp(ms(2026, 12, 14), ms(2026, 12, 14), nowMs, zone),
        )
        assertEquals(
            "10 Dec, 2:14 pm",
            formatDisplayTimestamp(ms(2026, 12, 10), ms(2026, 12, 10), nowMs, zone),
        )
        assertEquals(
            "14 Dec 2025, 2:14 pm",
            formatDisplayTimestamp(ms(2025, 12, 14), ms(2025, 12, 14), nowMs, zone),
        )
        assertEquals(
            "14 Dec 2026, 2:14 pm",
            formatDisplayTimestamp(ms(2026, 12, 14), ms(2026, 12, 14), nowMs, zone, alwaysShowYear = true),
        )
    }

    @Test
    fun `short day month adds the year only outside the current year`() {
        val thisYear = LocalDate.now().year
        assertEquals("5 Jan", formatShortDayMonth(LocalDate.of(thisYear, 1, 5)))
        assertEquals("5 Jan ${thisYear + 1}", formatShortDayMonth(LocalDate.of(thisYear + 1, 1, 5)))
    }
}
