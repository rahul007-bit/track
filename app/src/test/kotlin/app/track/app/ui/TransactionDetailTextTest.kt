package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.LinkKinds
import app.track.core.parser.PaymentNotifications
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TransactionDetailTextTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    private fun ms(
        year: Int,
        month: Int,
        day: Int,
        hour: Int = 12,
        minute: Int = 0,
    ): Long = LocalDateTime.of(year, month, day, hour, minute)
        .atZone(zone)
        .toInstant()
        .toEpochMilli()

    private fun tx(
        id: Long,
        dateMs: Long,
        amountPaise: Long = 48_000L,
        pos: String? = "Synthetic Mart",
        entry: String = "Synthetic Bank",
        sender: String = "AD-SYNTHETIC",
        body: String = "Synthetic detail SMS $id",
        pan: String? = null,
        accountBalancePaise: Long? = null,
        networkReferenceId: String? = null,
        transactionType: String? = "upi",
        transactionCategory: String? = null,
        patternUid: String = "synthetic-detail",
        linkKind: String? = null,
        linkedTxnId: Long? = null,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-detail-$id",
        sender = sender,
        body = body,
        amountPaise = amountPaise,
        dateMs = dateMs,
        pos = pos,
        pan = pan,
        accountBalancePaise = accountBalancePaise,
        networkReferenceId = networkReferenceId,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = patternUid,
        entry = entry,
        linkedTxnId = linkedTxnId,
        linkKind = linkKind,
    )

    @Test
    fun `summary line joins time with bank and last four digits`() {
        val dateMs = ms(2026, 12, 14, 14, 14)
        val nowMs = ms(2026, 12, 14, 15, 0)
        val withPan = tx(1, dateMs, entry = "Synthetic Bank", pan = "0000000000000000")

        assertEquals(
            "14 Dec 2026, 2:14 pm · Synthetic Bank ••0000",
            transactionDetailSummaryLine(withPan, nowMs = nowMs, zone = zone),
        )
        assertEquals(
            "14 Dec 2026, 2:14 pm · Synthetic Bank",
            transactionDetailSummaryLine(
                tx(2, dateMs, entry = "Synthetic Bank", pan = null),
                nowMs = nowMs,
                zone = zone,
            ),
        )
        assertEquals(
            "14 Dec 2026, 2:14 pm",
            transactionDetailSummaryLine(
                tx(3, dateMs, entry = " ", pan = null),
                nowMs = nowMs,
                zone = zone,
            ),
        )
    }

    @Test
    fun `bank message label uses the shared source label`() {
        assertEquals("SMS", bankMessageLabel(tx(1, ms(2026, 12, 14))))
        assertEquals(
            "Gmail notification",
            bankMessageLabel(tx(2, ms(2026, 12, 14), sender = "NOTIF-${PaymentNotifications.GMAIL_PACKAGE}")),
        )
        assertEquals(
            "Gmail",
            bankMessageLabel(tx(5, ms(2026, 12, 14), sender = PaymentNotifications.GMAIL_EMAIL_SENDER)),
        )
        assertEquals(
            "Shared text",
            bankMessageLabel(tx(3, ms(2026, 12, 14), sender = "Pasted", patternUid = "manual")),
        )
        assertNull(bankMessageLabel(tx(4, ms(2026, 12, 14), sender = "Manual", patternUid = "manual")))
    }

    @Test
    fun `gmail email provenance says Gmail only`() {
        val email = tx(
            5,
            ms(2026, 12, 14),
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            pos = null,
        )
        assertEquals("Gmail", transactionMoreDetails(email, donationEligible = false)?.readFrom)
        val notification = email.copy(sender = "NOTIF-${PaymentNotifications.GMAIL_PACKAGE}")
        assertEquals(
            "Gmail notification",
            transactionMoreDetails(notification, donationEligible = false)?.readFrom,
        )
    }

    @Test
    fun `linked payment sentence names a refund from the parent and the original from a refund`() {
        val today = LocalDate.of(2026, 12, 20)
        val payment = tx(1, ms(2026, 12, 10), amountPaise = 60_000L, pos = "Synthetic Mart")
        val refund = tx(
            2,
            ms(2026, 12, 12),
            amountPaise = 48_000L,
            pos = "Synthetic Mart",
            transactionCategory = "refund",
            linkKind = LinkKinds.REFUND,
            linkedTxnId = payment.id,
        )

        assertEquals(
            "Refund of ₹480 from Synthetic Mart, 12 Dec 2026",
            transactionLinkedPaymentSentence(
                tx = payment,
                linkedParent = null,
                linkedChildren = listOf(refund),
                today = today,
                zone = zone,
            ),
        )
        assertEquals(
            "Original payment of ₹600 from Synthetic Mart, 10 Dec 2026",
            transactionLinkedPaymentSentence(
                tx = refund,
                linkedParent = payment,
                linkedChildren = emptyList(),
                today = today,
                zone = zone,
            ),
        )
        assertEquals(
            "Refund of •••• from Synthetic Mart, 12 Dec 2026",
            transactionLinkedPaymentSentence(
                tx = payment,
                linkedParent = null,
                linkedChildren = listOf(refund),
                amountsHidden = true,
                today = today,
                zone = zone,
            ),
        )
    }

    @Test
    fun `linked payment sentence uses the pass-through helper and its date`() {
        val today = LocalDate.of(2026, 12, 20)
        val outflow = tx(1, ms(2026, 12, 12), amountPaise = 30_000L, pos = "Synthetic Shop")
        val inflow = tx(
            2,
            ms(2026, 12, 11),
            amountPaise = 30_000L,
            pos = "Synthetic Payer",
            linkKind = LinkKinds.PASS_THROUGH,
            linkedTxnId = outflow.id,
        )

        assertEquals(
            "Passed on: ₹300 came in from Synthetic Payer, 11 Dec 2026",
            transactionLinkedPaymentSentence(
                tx = outflow,
                linkedParent = null,
                linkedChildren = listOf(inflow),
                today = today,
                zone = zone,
            ),
        )
        assertEquals(
            "Passed on: •••• came in from Synthetic Payer, 11 Dec 2026",
            transactionLinkedPaymentSentence(
                tx = outflow,
                linkedParent = null,
                linkedChildren = listOf(inflow),
                amountsHidden = true,
                today = today,
                zone = zone,
            ),
        )
        assertEquals(inflow.id, linkedPaymentTarget(linkedParent = null, linkedChildren = listOf(inflow))?.id)
    }

    @Test
    fun `linked payment sentence and target are null without a linked payment`() {
        val payment = tx(1, ms(2026, 12, 10))
        assertNull(
            transactionLinkedPaymentSentence(
                tx = payment,
                linkedParent = null,
                linkedChildren = emptyList(),
                today = LocalDate.of(2026, 12, 20),
                zone = zone,
            ),
        )
        assertNull(linkedPaymentTarget(linkedParent = null, linkedChildren = emptyList()))
    }

    @Test
    fun `more details hide for a plain manual entry and show useful manual and SMS data`() {
        val plainManual = tx(
            1,
            ms(2026, 12, 10),
            sender = "Manual",
            patternUid = "manual",
            pos = "Synthetic Note",
        )
        assertNull(transactionMoreDetails(plainManual, donationEligible = false))

        val manualWithReference = tx(
            2,
            ms(2026, 12, 10),
            sender = "Manual",
            patternUid = "manual",
            networkReferenceId = "SYNTHREF01",
        )
        val manualDetails = transactionMoreDetails(manualWithReference, donationEligible = false)
        assertEquals("UPI", manualDetails?.typeLabel)
        assertEquals("SYNTHREF01", manualDetails?.reference)
        assertNull(manualDetails?.readFrom)
        assertNull(manualDetails?.ruleId)

        val sms = tx(
            3,
            ms(2026, 12, 10),
            sender = "AD-SYNTHETIC",
            patternUid = "synthetic-rule",
            accountBalancePaise = 200_000L,
            networkReferenceId = "SYNTHREF02",
            transactionType = "upi",
        )
        val smsDetails = transactionMoreDetails(sms, donationEligible = true)
        assertEquals("UPI", smsDetails?.typeLabel)
        assertEquals("₹2,000", smsDetails?.balanceAfter)
        assertEquals("SYNTHREF02", smsDetails?.reference)
        assertEquals("SMS · AD-SYNTHETIC", smsDetails?.readFrom)
        assertEquals("synthetic-rule", smsDetails?.ruleId)
        assertEquals(true, smsDetails?.donationEligible)

        val notification = tx(
            4,
            ms(2026, 12, 10),
            sender = "NOTIF-${PaymentNotifications.GMAIL_PACKAGE}",
            patternUid = "synthetic-rule",
        )
        assertEquals("Gmail notification", transactionMoreDetails(notification, donationEligible = false)?.readFrom)
    }
}
