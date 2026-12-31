package app.track.app

import app.track.core.parser.RulesEngine
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScanSenderFilterTest {

    @Test
    fun `DLT promotional senders are skipped`() {
        for (sender in listOf("AD-AIRFSC-P", "AM-650022-P", "VA-FINVEN-P", "ad-airfsc-p", " AD-AIRFSC-P ")) {
            assertTrue(ScanSenderFilter.isPromotional(sender), sender)
        }
    }

    @Test
    fun `transactional, service, numeric and personal senders are kept`() {
        for (sender in listOf(
            "AD-AIRFSC-S",
            "VA-SLCBNK-S",
            "JD-KOTAKB-S",
            "JM-KOTAKD-S",
            "SLCBNK",
            "AD-650025",
            "VM-197007",
            "56321",
            "121",
            "1901",
            "1900",
            "+919876543210",
        )) {
            assertFalse(ScanSenderFilter.isPromotional(sender), sender)
        }
    }

    @Test
    fun `blank senders are not promotional`() {
        assertFalse(ScanSenderFilter.isPromotional(null))
        assertFalse(ScanSenderFilter.isPromotional("  "))
    }

    @Test
    fun `personal sender rule is the one the parser uses`() {
        assertTrue(RulesEngine.isPersonalSender("+91 98765 43210"))
        assertTrue(RulesEngine.isPersonalSender("9876543210"))
        assertFalse(RulesEngine.isPersonalSender("AD-SLCBNK-S"))
        // Short codes are not personal numbers: they stay reviewable.
        assertFalse(RulesEngine.isPersonalSender("56321"))
        assertFalse(RulesEngine.isPersonalSender("121"))
    }
}
