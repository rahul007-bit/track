package app.track.core.parser

import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SmsDedupeTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val base = 1_797_000_000_000L

    private fun sms(sender: String, body: String, offsetMs: Long = 0) =
        SmsIdentity(sender, body, base + offsetMs)

    @Test
    fun sameBodyAndSameBalanceTokenWithinWindowIsDuplicate() {
        val body = "Your DDS Account No. 000/0000 (BR-0) has been Credited for Rs. 500.00 on 08-04-2026 current balance is Rs. 64000.00 Cr"
        assertTrue(
            SmsDedupe.isDuplicate(
                sms("AD-SAMPLE-S", body),
                sms("AD-SAMPLE-S", body, offsetMs = 2 * 60_000L),
                zone,
            ),
        )
    }

    @Test
    fun sameBodyTokenlessHoursApartSameSenderIsNotDuplicate() {
        val body = "Rs 500 credited to your account from a customer today"
        assertFalse(
            SmsDedupe.isDuplicate(
                sms("AD-SAMPLE-S", body),
                sms("AD-SAMPLE-S", body, offsetMs = 3 * 60 * 60_000L),
                zone,
            ),
        )
    }

    @Test
    fun sameBodyTokenlessDifferentSendersWithinTenMinutesIsRouteDuplicate() {
        val body = "Rs 500 credited to your account from a customer today"
        assertTrue(
            SmsDedupe.isDuplicate(
                sms("AD-SAMPLE-S", body),
                sms("AX-SAMPLE-S", body, offsetMs = 9 * 60_000L),
                zone,
            ),
        )
        assertFalse(
            SmsDedupe.isDuplicate(
                sms("AD-SAMPLE-S", body),
                sms("AX-SAMPLE-S", body, offsetMs = 11 * 60_000L),
                zone,
            ),
        )
    }

    @Test
    fun sameBodyDifferentSendersSameDayWithBalanceTokenIsDuplicate() {
        val body = "Your A/c no XXXXX1234 is credited by Rs. 1,000.00 through CHEQUE DEPOSIT on 01/01/2026. Current BAL Rs. 5000.00 CR"
        assertEquals(
            DuplicateCriterion.CROSS_SENDER_DAY_TOKEN,
            SmsDedupe.duplicateCriterion(
                sms("AD-SAMPLE-S", body),
                sms("AX-SAMPLE-S", body, offsetMs = 3 * 60 * 60_000L),
                zone,
            ),
        )
        // Same sender three hours apart stays separate unless a real ref/txn id is shared.
        assertFalse(
            SmsDedupe.isDuplicate(
                sms("AD-SAMPLE-S", body),
                sms("AD-SAMPLE-S", body, offsetMs = 3 * 60 * 60_000L),
                zone,
            ),
        )
    }

    @Test
    fun sameRefCollapsesEvenSameSenderHoursApartButNotNextDay() {
        val body = "INR 2,141.00 credited to A/c no. XX0000 on 03-11-26 at 03:01:48 IST. Info - IFT/PB0000012345/PHONEPE/F. Chk Bal"
        assertEquals(
            DuplicateCriterion.SAME_REF,
            SmsDedupe.duplicateCriterion(
                sms("AD-AXISBK-S", body),
                sms("AD-AXISBK-S", body, offsetMs = 4 * 60 * 60_000L),
                zone,
            ),
        )
        assertFalse(
            SmsDedupe.isDuplicate(
                sms("AD-AXISBK-S", body),
                sms("AD-AXISBK-S", body, offsetMs = 25 * 60 * 60_000L),
                zone,
            ),
        )
    }

    @Test
    fun phonePeTxnIdDedupeWorksAcrossTemplateWording() {
        val oldWording = "Rs 116 received from Customer A on Nov 27 2025, 11:4 AM for T0000000000000000000001 via PhonePe."
        val newWording = "You've received Rs.116 from Customer A via PhonePe for txn T0000000000000000000001. Download PhonePe Business App: https://phone.pe/PHONEPE/ppb"
        assertEquals(
            DuplicateCriterion.PHONE_PE_TXN_ID,
            SmsDedupe.duplicateCriterion(
                sms("CP-PHONPE-S", oldWording),
                sms("AX-PHONPE-S", newWording, offsetMs = 60_000L),
                zone,
            ),
        )
        // Same wording but a different txn id is a separate receipt.
        assertFalse(
            SmsDedupe.isDuplicate(
                sms("CP-PHONPE-S", oldWording.replace("T0000000000000000000001", "T0000000000000000000002")),
                sms("CP-PHONPE-S", oldWording),
                zone,
            ),
        )
    }

    @Test
    fun separateEqualEventsWithoutTokenStaySeparate() {
        val first = sms("AD-SAMPLE-S", "Rs 500.00 paid to Sample Store by UPI")
        val second = sms("AD-SAMPLE-S", "Rs 500.00 paid to Sample Store by UPI", offsetMs = 45 * 60_000L)
        assertFalse(SmsDedupe.isDuplicate(first, second, zone))
    }

    @Test
    fun normalizedBodyIsCaseWhitespaceAndZeroWidthInsensitive() {
        val a = "Rs 500 debited from A/c XX123 on 05-Jan-27"
        val b = "  rs\u200c 500   DEBITED from a/c xx123 on 05-jan-27 "
        assertEquals(SmsDedupe.normalizedBody(a), SmsDedupe.normalizedBody(b))
        assertEquals(SmsDedupe.bodyHash(a), SmsDedupe.bodyHash(b))
        assertNotEquals(SmsDedupe.bodyHash(a), SmsDedupe.bodyHash(a.replace("500", "501")))
    }

    @Test
    fun phonePeTemplateVariantsShareBodyKey() {
        val oldWording = "Rs 116 received from Customer A on Nov 27 2025, 11:4 AM for T0000000000000000000001 via PhonePe."
        val newWording = "You've received Rs.116 from Customer A via PhonePe for txn T0000000000000000000001. Download PhonePe Business App: https://phone.pe/PHONEPE/ppb"
        assertEquals(SmsDedupe.bodyHash(oldWording), SmsDedupe.bodyHash(newWording))
        assertNotEquals(
            SmsDedupe.bodyHash(oldWording),
            SmsDedupe.bodyHash(oldWording.replace("T0000000000000000000001", "T0000000000000000000002")),
        )
    }
}
