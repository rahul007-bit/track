package app.track.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PaymentNotificationsTest {

    private val t0 = 1_797_000_000_000L

    @Test
    fun `device app names replace package ids in source labels`() {
        assertEquals("com.example.samplebank", PaymentNotifications.labelForPackage("com.example.samplebank"))
        PaymentNotifications.rememberLabel("com.example.samplebank", " Sample Bank ")
        assertEquals("Sample Bank", PaymentNotifications.sourceLabel("NOTIF-com.example.samplebank"))
        assertEquals("Gmail", PaymentNotifications.labelForPackage("com.google.android.gm"))
    }

    @Test
    fun `only text with a rupee amount passes the first gate`() {
        assertTrue(PaymentNotifications.mentionsAmount("Rs.1,234.50 debited from A/c XX1234"))
        assertTrue(PaymentNotifications.mentionsAmount("INR 500 credited"))
        assertTrue(PaymentNotifications.mentionsAmount("You paid ₹250 to shop"))
        assertFalse(PaymentNotifications.mentionsAmount("Meeting moved to 4 pm, see agenda"))
        assertFalse(PaymentNotifications.mentionsAmount("Your order from Persons store has shipped"))
    }

    @Test
    fun `notification text joins title text big text and lines deduping repeated pieces`() {
        val preview = "Rs. 500 debited from A/c XX1234"
        val full = "$preview Avl Bal Rs. 1,500"
        assertEquals(
            "Kotak Bank $full",
            PaymentNotificationText.assemble(
                title = "Kotak Bank",
                text = preview,
                bigText = full,
                textLines = listOf(preview, "  ", full),
            ),
        )
        assertEquals(
            "Rs. 500 debited to Sample Merchant",
            PaymentNotificationText.assemble(
                title = "  ",
                text = "Rs. 500 debited to Sample Merchant",
                bigText = "Rs. 500 debited to Sample Merchant",
                textLines = listOf(
                    "Rs. 500 debited to Sample Merchant",
                    "Rs. 500 debited   to Sample Merchant",
                ),
            ),
        )
        assertEquals("", PaymentNotificationText.assemble(null, " ", null, emptyList()))
    }

    @Test
    fun `only chosen third-party apps are read while enabled`() {
        val chosen = setOf("com.google.android.gm", "com.phonepe.app")
        assertTrue(
            PaymentNotifications.shouldRead(
                featureEnabled = true,
                chosenPackages = chosen,
                ownPackage = "app.track.app",
                postingPackage = "com.google.android.gm",
                isGroupSummary = false,
                isOngoing = false,
                isForegroundService = false,
            ),
        )
        assertFalse(
            PaymentNotifications.shouldRead(
                featureEnabled = false,
                chosenPackages = chosen,
                ownPackage = "app.track.app",
                postingPackage = "com.google.android.gm",
                isGroupSummary = false,
                isOngoing = false,
                isForegroundService = false,
            ),
        )
        assertFalse(
            PaymentNotifications.shouldRead(
                featureEnabled = true,
                chosenPackages = chosen,
                ownPackage = "app.track.app",
                postingPackage = "com.whatsapp",
                isGroupSummary = false,
                isOngoing = false,
                isForegroundService = false,
            ),
        )
        assertFalse(
            PaymentNotifications.shouldRead(
                featureEnabled = true,
                chosenPackages = chosen,
                ownPackage = "app.track.app",
                postingPackage = "app.track.app",
                isGroupSummary = false,
                isOngoing = false,
                isForegroundService = false,
            ),
        )
        assertFalse(
            PaymentNotifications.shouldRead(
                featureEnabled = true,
                chosenPackages = chosen,
                ownPackage = "app.track.app",
                postingPackage = "com.google.android.gm",
                isGroupSummary = true,
                isOngoing = false,
                isForegroundService = false,
            ),
        )
        assertFalse(
            PaymentNotifications.shouldRead(
                featureEnabled = true,
                chosenPackages = chosen,
                ownPackage = "app.track.app",
                postingPackage = "com.google.android.gm",
                isGroupSummary = false,
                isOngoing = true,
                isForegroundService = false,
            ),
        )
        assertFalse(
            PaymentNotifications.shouldRead(
                featureEnabled = true,
                chosenPackages = chosen,
                ownPackage = "app.track.app",
                postingPackage = "com.google.android.gm",
                isGroupSummary = false,
                isOngoing = false,
                isForegroundService = true,
            ),
        )
        assertFalse(
            PaymentNotifications.shouldRead(
                featureEnabled = true,
                chosenPackages = chosen,
                ownPackage = "app.track.app",
                postingPackage = null,
                isGroupSummary = false,
                isOngoing = false,
                isForegroundService = false,
            ),
        )
    }

    @Test
    fun `unparsed non-money notification text is dropped and money events are kept for review`() {
        val sender = PaymentNotifications.senderFor("com.google.android.gm")
        assertFalse(PaymentNotifications.isReviewableMoneyEvent(sender, "Your order has been delivered"))
        assertFalse(
            PaymentNotifications.isReviewableMoneyEvent(
                sender,
                "123456 is your OTP. Do not share with anyone.",
            ),
        )
        assertFalse(
            PaymentNotifications.isReviewableMoneyEvent(
                sender,
                "Flat 50% off on your next order. Shop now for Rs. 500 cashback.",
            ),
        )
        assertTrue(
            PaymentNotifications.isReviewableMoneyEvent(
                sender,
                "Rs. 500 debited from A/c XX1234 on 05-Jan-27. Avl Bal Rs. 1,500.00",
            ),
        )
        assertTrue(
            PaymentNotifications.isReviewableMoneyEvent(
                sender,
                "Rs. 1,200 credited to your account from Sample Employer",
            ),
        )
    }

    @Test
    fun `mail security warnings are stripped before triage while otp declined failed and promo mail still drops`() {
        val mailSender = PaymentNotifications.senderFor("com.google.android.gm")
        val kept = listOf(
            "Rs. 500 debited from A/c XX1234 on 05-Jan-27. Do not share your OTP/PIN.",
            "Do not share your OTP/PIN. Rs. 500 debited from A/c XX1234 on 05-Jan-27.",
            "Do not share your OTP/PIN Rs. 500 debited from A/c XX1234 on 05-Jan-27.",
            "Do not share your OTP/PIN with anyone Rs. 500 debited from A/c XX1234 on 05-Jan-27.",
            "Rs. 500 debited from A/c XX1234 Do not share your OTP/PIN",
            "INR 1,250.00 credited to card XX5678. Never share your OTP or PIN with anyone.",
            "Rs. 500 debited from A/c XX1234. HDFC Bank never asks for your OTP/PIN.",
            "Please do not share your OTP/PIN with anyone. Rs. 500 spent on card XX1234 at Sample Shop.",
        )
        for (body in kept) {
            assertTrue(PaymentNotifications.isReviewableMoneyEvent(mailSender, body), body)
        }
        val dropped = listOf(
            "123456 is OTP for payment of Rs 500",
            "Use OTP 123456 to pay Rs 500 at SHOP. Do not share it",
            "123456 is your OTP for a payment of Rs 500 never share your OTP",
            "123456 is your OTP for a payment of Rs 500. Never share your OTP.",
            "Your transaction of Rs 500 on card xx1234 was declined due to insufficient limit. " +
                "No amount was debited. Do not share your OTP.",
            "Payment of Rs 500 to Sample Payee has failed. Do not share your OTP/PIN.",
            "Get 10% cashback on HDFC credit cards. Shop now for Rs 500. Do not share your OTP/PIN.",
        )
        for (body in dropped) {
            assertFalse(PaymentNotifications.isReviewableMoneyEvent(mailSender, body), body)
        }
        val smsSender = "AD-SAMPLEBK-S"
        val footer = kept.first()
        assertFalse(PaymentNotifications.isReviewableMoneyEvent(smsSender, footer))
        assertTrue(SmsTriage.isNonTransaction(smsSender, footer))
    }

    @Test
    fun `status line separates last notification and last payment times`() {
        val now = t0
        val hour = 3_600_000L
        val day = 24 * hour
        assertEquals(
            "Not connected. Turn notification access off and on again.",
            PaymentNotifications.statusText(
                connected = false,
                lastSeenMs = now,
                lastTransactionMs = now,
                nowMs = now,
            ),
        )
        assertEquals(
            "Connected. Nothing read yet",
            PaymentNotifications.statusText(
                connected = true,
                lastSeenMs = 0L,
                lastTransactionMs = 0L,
                nowMs = now,
            ),
        )
        assertEquals(
            "Connected. Last notification 2 h ago, no payments added yet",
            PaymentNotifications.statusText(
                connected = true,
                lastSeenMs = now - 2 * hour,
                lastTransactionMs = 0L,
                nowMs = now,
            ),
        )
        assertEquals(
            "Connected. Last notification 2 h ago, last payment 3 d ago",
            PaymentNotifications.statusText(
                connected = true,
                lastSeenMs = now - 2 * hour,
                lastTransactionMs = now - 3 * day,
                nowMs = now,
            ),
        )
        assertEquals(
            "Connected. Last notification 5 min ago, no payments added yet",
            PaymentNotifications.statusText(
                connected = true,
                lastSeenMs = now - 5 * 60_000L,
                lastTransactionMs = 0L,
                nowMs = now,
            ),
        )
        assertEquals(
            "Connected. Last notification just now, no payments added yet",
            PaymentNotifications.statusText(
                connected = true,
                lastSeenMs = now,
                lastTransactionMs = 0L,
                nowMs = now + 10_000L,
            ),
        )
    }

    @Test
    fun `listener decision only triggers gmail when payment notification reading is off`() {
        val gmailOnly = PaymentNotifications.listenerDecision(
            postingPackage = PaymentNotifications.GMAIL_PACKAGE,
            notificationAccessGranted = true,
            gmailConnected = true,
            featureEnabled = false,
            chosenPackages = emptySet(),
            ownPackage = "app.track.app",
            isGroupSummary = false,
            isOngoing = false,
            isForegroundService = false,
        )
        assertTrue(gmailOnly.triggerGmailCheck)
        assertFalse(gmailOnly.readPaymentNotification)

        val otherPackage = PaymentNotifications.listenerDecision(
            postingPackage = "com.whatsapp",
            notificationAccessGranted = true,
            gmailConnected = true,
            featureEnabled = false,
            chosenPackages = emptySet(),
            ownPackage = "app.track.app",
            isGroupSummary = false,
            isOngoing = false,
            isForegroundService = false,
        )
        assertFalse(otherPackage.triggerGmailCheck)
        assertFalse(otherPackage.readPaymentNotification)

        val noAccess = PaymentNotifications.listenerDecision(
            postingPackage = PaymentNotifications.GMAIL_PACKAGE,
            notificationAccessGranted = false,
            gmailConnected = true,
            featureEnabled = true,
            chosenPackages = setOf(PaymentNotifications.GMAIL_PACKAGE),
            ownPackage = "app.track.app",
            isGroupSummary = false,
            isOngoing = false,
            isForegroundService = false,
        )
        assertFalse(noAccess.triggerGmailCheck)
        assertFalse(noAccess.readPaymentNotification)

        val gmailNotChosen = PaymentNotifications.listenerDecision(
            postingPackage = PaymentNotifications.GMAIL_PACKAGE,
            notificationAccessGranted = true,
            gmailConnected = true,
            featureEnabled = true,
            chosenPackages = setOf("com.phonepe.app"),
            ownPackage = "app.track.app",
            isGroupSummary = false,
            isOngoing = false,
            isForegroundService = false,
        )
        assertTrue(gmailNotChosen.triggerGmailCheck)
        assertFalse(gmailNotChosen.readPaymentNotification)

        val both = PaymentNotifications.listenerDecision(
            postingPackage = PaymentNotifications.GMAIL_PACKAGE,
            notificationAccessGranted = true,
            gmailConnected = true,
            featureEnabled = true,
            chosenPackages = setOf(PaymentNotifications.GMAIL_PACKAGE),
            ownPackage = "app.track.app",
            isGroupSummary = false,
            isOngoing = false,
            isForegroundService = false,
        )
        assertTrue(both.triggerGmailCheck)
        assertTrue(both.readPaymentNotification)

        val noGmail = PaymentNotifications.listenerDecision(
            postingPackage = PaymentNotifications.GMAIL_PACKAGE,
            notificationAccessGranted = true,
            gmailConnected = false,
            featureEnabled = true,
            chosenPackages = setOf(PaymentNotifications.GMAIL_PACKAGE),
            ownPackage = "app.track.app",
            isGroupSummary = false,
            isOngoing = false,
            isForegroundService = false,
        )
        assertFalse(noGmail.triggerGmailCheck)
        assertTrue(noGmail.readPaymentNotification)
    }

    @Test
    fun `duplicate payment requires same amount direction known last4 and within thirty minutes`() {
        val base = PaymentDuplicateKey(50_000L, isCredit = false, panLast4 = "1234", timeMs = t0)
        assertTrue(PaymentDuplicate.matches(base, base.copy(timeMs = t0 + 30 * 60_000L)))
        assertTrue(PaymentDuplicate.matches(base, base.copy(timeMs = t0 - 30 * 60_000L)))
        assertFalse(PaymentDuplicate.matches(base, base.copy(timeMs = t0 + 30 * 60_000L + 1)))
        assertFalse(PaymentDuplicate.matches(base, base.copy(amountPaise = 50_001L)))
        assertFalse(PaymentDuplicate.matches(base, base.copy(isCredit = true)))
        assertFalse(PaymentDuplicate.matches(base, base.copy(panLast4 = "5678")))
        assertTrue(PaymentDuplicate.matches(base, base.copy(panLast4 = null)))
        assertTrue(PaymentDuplicate.matches(base.copy(panLast4 = null), base))
    }

    @Test
    fun `link engine hides the notification row in favour of the sms row in either time order`() {
        val notification = notificationRow(id = 1L, timeMs = t0)
        val sms = smsRow(id = 2L, timeMs = t0 + 10 * 60_000L, pan = "XX1234")
        assertEquals(
            listOf(LinkProposal(sourceId = 1L, targetId = 2L, kind = LinkKinds.DUPLICATE_NOTICE)),
            LinkEngine.findLinks(listOf(notification, sms)),
        )
        val smsEarlier = smsRow(id = 2L, timeMs = t0, pan = "XX1234")
        val notificationLater = notificationRow(id = 1L, timeMs = t0 + 10 * 60_000L)
        assertEquals(
            listOf(LinkProposal(sourceId = 1L, targetId = 2L, kind = LinkKinds.DUPLICATE_NOTICE)),
            LinkEngine.findLinks(listOf(smsEarlier, notificationLater)),
        )
    }

    @Test
    fun `link engine keeps different pan amount direction or over thirty minutes separate`() {
        val notification = notificationRow(id = 1L, timeMs = t0)
        assertTrue(
            LinkEngine.findLinks(
                listOf(notification, smsRow(id = 2L, timeMs = t0 + 5 * 60_000L, pan = "5678")),
            ).isEmpty(),
        )
        assertTrue(
            LinkEngine.findLinks(
                listOf(notification, smsRow(id = 2L, timeMs = t0 + 5 * 60_000L, amountPaise = 50_001L)),
            ).isEmpty(),
        )
        assertTrue(
            LinkEngine.findLinks(
                listOf(
                    notification,
                    smsRow(id = 2L, timeMs = t0 + 5 * 60_000L, transactionType = "credit"),
                ),
            ).isEmpty(),
        )
        assertTrue(
            LinkEngine.findLinks(
                listOf(notification, smsRow(id = 2L, timeMs = t0 + 31 * 60_000L)),
            ).isEmpty(),
        )
        assertNotNull(
            LinkEngine.findLinks(listOf(notification, smsRow(id = 2L, timeMs = t0 + 30 * 60_000L))).singleOrNull(),
        )
    }

    @Test
    fun `settings summary shows off or on with first two apps and overflow count`() {
        assertEquals("Off", PaymentNotifications.settingsSummary(false, listOf("Gmail", "Kotak Bank")))
        assertEquals("On, no apps chosen", PaymentNotifications.settingsSummary(true, emptyList()))
        assertEquals("On · Gmail", PaymentNotifications.settingsSummary(true, listOf("Gmail")))
        assertEquals("On · Gmail, Kotak", PaymentNotifications.settingsSummary(true, listOf("Gmail", "Kotak")))
        assertEquals(
            "On · Gmail, Kotak + 1 more",
            PaymentNotifications.settingsSummary(true, listOf("Gmail", "Kotak", "PhonePe")),
        )
    }

    @Test
    fun `new dot shows until the setting has been seen`() {
        assertTrue(PaymentNotifications.shouldShowNewDot(seenSetting = false))
        assertFalse(PaymentNotifications.shouldShowNewDot(seenSetting = true))
    }

    @Test
    fun `installed apps split into suggested and other sorted by label`() {
        val apps = listOf(
            PaymentNotificationApp("com.whatsapp", "WhatsApp"),
            PaymentNotificationApp("com.example.zeta", "Zeta Bank"),
            PaymentNotificationApp("com.phonepe.app", "PhonePe"),
            PaymentNotificationApp("com.google.android.gm", "Gmail"),
            PaymentNotificationApp("app.track.app", "track"),
            PaymentNotificationApp("com.alpha.notes", "Alpha Notes"),
        )
        val split = PaymentNotifications.splitInstalledApps(apps, excludePackage = "app.track.app")
        assertEquals(listOf("Gmail", "PhonePe", "Zeta Bank"), split.suggested.map { it.label })
        assertEquals(listOf("Alpha Notes", "WhatsApp"), split.other.map { it.label })
    }

    @Test
    fun `notification sender carries package and derives a display label`() {
        val sender = PaymentNotifications.senderFor("com.google.android.gm")
        assertEquals("NOTIF-com.google.android.gm", sender)
        assertTrue(PaymentNotifications.isNotificationSender(sender))
        assertEquals("com.google.android.gm", PaymentNotifications.packageFromSender(sender))
        assertEquals("Gmail", PaymentNotifications.sourceLabel(sender))
        assertNull(PaymentNotifications.sourceLabel("AD-SAMPLEBK-S"))
        assertNull(PaymentNotifications.packageFromSender("AD-SAMPLEBK-S"))
    }

    private fun notificationRow(
        id: Long,
        timeMs: Long,
        amountPaise: Long = 50_000L,
        transactionType: String = "upi",
        pan: String? = "1234",
    ): LinkableTxn = LinkableTxn(
        id = id,
        entry = "Sample Bank",
        sender = PaymentNotifications.senderFor("com.google.android.gm"),
        amountPaise = amountPaise,
        dateMs = timeMs,
        smsTimeMs = timeMs,
        smsType = "transaction",
        pos = "Sample Merchant",
        pan = pan,
        transactionType = transactionType,
        transactionCategory = "debit",
        body = "Synthetic notification body $id",
    )

    private fun smsRow(
        id: Long,
        timeMs: Long,
        amountPaise: Long = 50_000L,
        transactionType: String = "upi",
        pan: String? = "XX1234",
    ): LinkableTxn = LinkableTxn(
        id = id,
        entry = "Sample Bank",
        sender = "AD-SAMPLEBK-S",
        amountPaise = amountPaise,
        dateMs = timeMs,
        smsTimeMs = timeMs,
        smsType = "transaction",
        pos = "Sample Merchant",
        pan = pan,
        transactionType = transactionType,
        transactionCategory = "debit",
        body = "Synthetic sms body $id",
    )
}
