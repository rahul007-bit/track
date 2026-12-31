package app.track.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PaymentChannelDedupeTest {

    private val t0 = 1_797_000_000_000L

    private fun key(
        time: Long = t0,
        refs: Set<String> = emptySet(),
        pan: String? = "1234",
        amount: Long = 50_000L,
        credit: Boolean = false,
        channel: PaymentChannel = PaymentChannel.SMS,
    ) = PaymentDuplicateKey(amount, credit, pan, time, refs, channel)

    @Test
    fun `shared reference matches beyond thirty minutes up to a day`() {
        val first = key(refs = setOf("UPI1234567890"))
        val second = key(time = t0 + 3 * 60 * 60_000L, refs = setOf("UPI1234567890"))
        assertTrue(PaymentDuplicate.matches(first, second))
        assertTrue(PaymentDuplicate.matches(second, first))
        assertFalse(PaymentDuplicate.matches(first, second.copy(timeMs = t0 + 25 * 60 * 60_000L)))
    }

    @Test
    fun `two genuine equal payments with different references stay two`() {
        val first = key(time = t0, refs = setOf("UPI1111111111"))
        val second = key(time = t0 + 5 * 60_000L, refs = setOf("UPI2222222222"))
        assertFalse(PaymentDuplicate.matches(first, second))
        assertFalse(PaymentDuplicate.matches(first, second.copy(timeMs = t0 + 2 * 60 * 60_000L)))
    }

    @Test
    fun `without shared reference only the thirty minute window and account last4 decide`() {
        val noRef = key()
        assertTrue(PaymentDuplicate.matches(noRef, noRef.copy(timeMs = t0 + 30 * 60_000L)))
        assertFalse(PaymentDuplicate.matches(noRef, noRef.copy(timeMs = t0 + 31 * 60_000L)))
        assertFalse(PaymentDuplicate.matches(noRef, noRef.copy(panLast4 = "5678")))
        assertTrue(PaymentDuplicate.matches(noRef, noRef.copy(panLast4 = null)))
        assertFalse(PaymentDuplicate.matches(noRef, noRef.copy(isCredit = true)))
        assertFalse(PaymentDuplicate.matches(noRef, noRef.copy(amountPaise = 50_001L)))
        val oneSidedRef = key(refs = setOf("UPI1111111111"))
        assertTrue(PaymentDuplicate.matches(oneSidedRef, key(time = t0 + 5 * 60_000L)))
        assertFalse(PaymentDuplicate.matches(oneSidedRef, key(time = t0 + 2 * 60 * 60_000L)))
    }

    @Test
    fun `gmail emails never merge without references but merge across channels`() {
        val email = key(channel = PaymentChannel.GMAIL_EMAIL)
        val otherEmail = key(time = t0 + 5 * 60_000L, channel = PaymentChannel.GMAIL_EMAIL)
        assertFalse(PaymentDuplicate.matches(email, otherEmail))
        assertFalse(PaymentDuplicate.matches(email, otherEmail.copy(timeMs = t0)))
        val sharedRefEmail = key(time = t0 + 60 * 60_000L, refs = setOf("UPI1234567890"), channel = PaymentChannel.GMAIL_EMAIL)
        assertTrue(
            PaymentDuplicate.matches(
                key(refs = setOf("UPI1234567890"), channel = PaymentChannel.GMAIL_EMAIL),
                sharedRefEmail,
            ),
        )
        assertTrue(PaymentDuplicate.matches(email, key(time = t0 + 5 * 60_000L, channel = PaymentChannel.SMS)))
        assertTrue(PaymentDuplicate.matches(email, key(time = t0 + 5 * 60_000L, channel = PaymentChannel.NOTIFICATION)))
        assertFalse(PaymentDuplicate.matches(email, key(time = t0 + 31 * 60_000L, channel = PaymentChannel.SMS)))
        assertFalse(
            PaymentDuplicate.matches(
                key(refs = setOf("UPI1111111111"), channel = PaymentChannel.GMAIL_EMAIL),
                key(refs = setOf("UPI2222222222"), channel = PaymentChannel.GMAIL_EMAIL),
            ),
        )
    }

    @Test
    fun `refs are extracted from body labels and explicit network reference`() {
        val refs = PaymentDuplicate.refsOf(
            "Rs 500 debited. UPI Ref No: 123456789012",
            "99887766",
        )
        assertTrue("123456789012" in refs)
        assertTrue("99887766" in refs)
        assertTrue(PaymentDuplicate.refsOf(null, null).isEmpty())
    }

    @Test
    fun `link engine merges same reference across sms and email but keeps distinct references separate`() {
        val email = row(
            id = 1L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0,
            body = "Rs 500 debited. UPI Ref No: 123456789012",
        )
        val smsSame = row(
            id = 2L,
            sender = "AD-SAMPLEBK-S",
            timeMs = t0 + 2 * 60 * 60_000L,
            body = "Rs 500 debited. UPI Ref No: 123456789012",
        )
        assertEquals(
            listOf(LinkProposal(1L, 2L, LinkKinds.DUPLICATE_NOTICE)),
            LinkEngine.findLinks(listOf(email, smsSame)),
        )
        val smsOther = row(
            id = 3L,
            sender = "AD-SAMPLEBK-S",
            timeMs = t0 + 2 * 60 * 60_000L,
            body = "Rs 500 debited. UPI Ref No: 999999999999",
        )
        assertTrue(LinkEngine.findLinks(listOf(email, smsOther)).isEmpty())
    }

    @Test
    fun `two equal payments same day stay two rows in link engine`() {
        val smsOne = row(id = 1L, sender = "AD-SAMPLEBK-S", timeMs = t0, body = "Rs 500 debited. UPI Ref No: 111111111111")
        val smsTwo = row(id = 2L, sender = "AD-SAMPLEBK-S", timeMs = t0 + 10 * 60_000L, body = "Rs 500 debited. UPI Ref No: 222222222222")
        val email = row(
            id = 3L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 5 * 60_000L,
            body = "Rs 500 debited. UPI Ref No: 222222222222",
        )
        assertEquals(
            listOf(LinkProposal(3L, 2L, LinkKinds.DUPLICATE_NOTICE)),
            LinkEngine.findLinks(listOf(smsOne, smsTwo, email)),
        )
    }

    @Test
    fun `link engine pairs email to sms one to one and never links a second email`() {
        val sms = row(id = 1L, sender = "AD-SAMPLEBK-S", timeMs = t0, body = "Rs 20 debited from A/c XX1234", amountPaise = 2000L)
        val emailOne = row(
            id = 2L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 60_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val emailTwo = row(
            id = 3L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 120_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val proposals = LinkEngine.findLinks(listOf(sms, emailOne, emailTwo))
        assertEquals(1, proposals.size)
        assertEquals(LinkKinds.DUPLICATE_NOTICE, proposals.single().kind)
        assertEquals(1L, proposals.single().targetId)
        assertTrue(proposals.single().sourceId in setOf(2L, 3L))

        val alreadyLinked = emailOne.copy(linkedTxnId = 1L, linkKind = LinkKinds.DUPLICATE_NOTICE)
        assertTrue(LinkEngine.findLinks(listOf(sms, alreadyLinked, emailTwo)).isEmpty())
    }

    @Test
    fun `link engine pairs two sms and two emails one to one and keeps distinct references apart`() {
        val smsOne = row(id = 1L, sender = "AD-SAMPLEBK-S", timeMs = t0, body = "Rs 20 debited from A/c XX1234", amountPaise = 2000L)
        val smsTwo = row(id = 2L, sender = "AD-SAMPLEBK-S", timeMs = t0 + 10_000L, body = "Rs 20 debited from A/c XX1234", amountPaise = 2000L)
        val emailOne = row(
            id = 3L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 60_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val emailTwo = row(
            id = 4L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 120_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val proposals = LinkEngine.findLinks(listOf(smsOne, smsTwo, emailOne, emailTwo))
        assertEquals(2, proposals.size)
        assertEquals(setOf(1L, 2L), proposals.map { it.targetId }.toSet())
        assertEquals(setOf(3L, 4L), proposals.map { it.sourceId }.toSet())

        val refSms = row(
            id = 5L,
            sender = "AD-SAMPLEBK-S",
            timeMs = t0,
            body = "Rs 20 debited from A/c XX1234 Ref UPI111111111111",
            amountPaise = 2000L,
        )
        val refEmail = row(
            id = 6L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 60_000L,
            body = "Rs 20 debited from A/c XX1234 Ref UPI222222222222",
            amountPaise = 2000L,
        )
        assertTrue(LinkEngine.findLinks(listOf(refSms, refEmail)).isEmpty())
    }

    @Test
    fun `link engine counts an email hidden under a notification hidden under an sms`() {
        val sms = row(
            id = 1L,
            sender = "AD-SAMPLEBK-S",
            timeMs = t0,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val notification = row(
            id = 2L,
            sender = "NOTIF-com.google.android.gm",
            timeMs = t0 + 60_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        ).copy(linkedTxnId = 1L, linkKind = LinkKinds.DUPLICATE_NOTICE)
        val emailOne = row(
            id = 3L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 120_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        ).copy(linkedTxnId = 2L, linkKind = LinkKinds.DUPLICATE_NOTICE)
        val emailTwo = row(
            id = 4L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 180_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        assertTrue(LinkEngine.findLinks(listOf(sms, notification, emailOne, emailTwo)).isEmpty())
    }

    @Test
    fun `link engine carries absorbed email when notification hides under sms in the same run`() {
        val sms = row(
            id = 1L,
            sender = "AD-SAMPLEBK-S",
            timeMs = t0,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val notification = row(
            id = 2L,
            sender = "NOTIF-com.google.android.gm",
            timeMs = t0 + 60_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val emailOne = row(
            id = 3L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 120_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        ).copy(linkedTxnId = 2L, linkKind = LinkKinds.DUPLICATE_NOTICE)
        val emailTwo = row(
            id = 4L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 180_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        assertEquals(
            listOf(LinkProposal(sourceId = 2L, targetId = 1L, kind = LinkKinds.DUPLICATE_NOTICE)),
            LinkEngine.findLinks(listOf(notification, emailOne, sms, emailTwo)),
        )
    }

    @Test
    fun `link engine leaves second email visible when notification and two emails arrive together`() {
        val notification = row(
            id = 1L,
            sender = "NOTIF-com.google.android.gm",
            timeMs = t0,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val emailOne = row(
            id = 2L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 60_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val sms = row(
            id = 3L,
            sender = "AD-SAMPLEBK-S",
            timeMs = t0 + 120_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val emailTwo = row(
            id = 4L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 180_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val proposals = LinkEngine.findLinks(listOf(notification, emailOne, sms, emailTwo))
        assertTrue(proposals.any { it.sourceId == 1L && it.targetId == 3L })
        assertTrue(proposals.any { it.sourceId == 2L && it.targetId == 3L })
        assertTrue(proposals.none { it.sourceId == 4L })
    }

    @Test
    fun `link engine runs between notification email sms and second email keep second email visible`() {
        fun apply(rows: List<LinkableTxn>, proposals: List<LinkProposal>): List<LinkableTxn> {
            val bySource = proposals.associateBy { it.sourceId }
            return rows.map { tx ->
                val proposal = bySource[tx.id] ?: return@map tx
                tx.copy(linkedTxnId = proposal.targetId, linkKind = proposal.kind)
            }
        }
        var rows = listOf(
            row(
                id = 1L,
                sender = "NOTIF-com.google.android.gm",
                timeMs = t0,
                body = "Rs 20 debited from A/c XX1234",
                amountPaise = 2000L,
            ),
        )
        assertTrue(LinkEngine.findLinks(rows).isEmpty())

        rows = rows + row(
            id = 2L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 60_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val firstLinks = LinkEngine.findLinks(rows)
        assertEquals(
            listOf(LinkProposal(sourceId = 2L, targetId = 1L, kind = LinkKinds.DUPLICATE_NOTICE)),
            firstLinks,
        )
        rows = apply(rows, firstLinks)

        rows = rows + row(
            id = 3L,
            sender = "AD-SAMPLEBK-S",
            timeMs = t0 + 120_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val smsLinks = LinkEngine.findLinks(rows)
        assertEquals(
            listOf(LinkProposal(sourceId = 1L, targetId = 3L, kind = LinkKinds.DUPLICATE_NOTICE)),
            smsLinks,
        )
        rows = apply(rows, smsLinks)

        rows = rows + row(
            id = 4L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 180_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        assertTrue(LinkEngine.findLinks(rows).isEmpty())
        val visible = rows.filterNot { it.linkKind == LinkKinds.DUPLICATE_NOTICE && it.linkedTxnId != null }
        assertEquals(listOf(3L, 4L), visible.map { it.id })
    }

    @Test
    fun `link engine lets a visible notification absorb only one email`() {
        val notification = row(
            id = 1L,
            sender = "NOTIF-com.google.android.gm",
            timeMs = t0,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val emailOne = row(
            id = 2L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 60_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val emailTwo = row(
            id = 3L,
            sender = PaymentNotifications.GMAIL_EMAIL_SENDER,
            timeMs = t0 + 120_000L,
            body = "Rs 20 debited from A/c XX1234",
            amountPaise = 2000L,
        )
        val proposals = LinkEngine.findLinks(listOf(notification, emailOne, emailTwo))
        assertEquals(1, proposals.size)
        assertEquals(1L, proposals.single().targetId)
        assertTrue(proposals.single().sourceId in setOf(2L, 3L))
    }

    private fun cardRow(
        id: Long,
        sender: String,
        timeMs: Long,
        entry: String = "Slice",
        amountPaise: Long = 432_189L,
        pan: String? = null,
        body: String = "",
    ): LinkableTxn = LinkableTxn(
        id = id,
        entry = entry,
        sender = sender,
        amountPaise = amountPaise,
        dateMs = timeMs,
        smsTimeMs = timeMs,
        smsType = "transaction",
        pos = "$entry Card Bill",
        pan = pan,
        transactionType = "card_bill_payment",
        transactionCategory = null,
        body = body,
    )

    @Test
    fun `card repayment matches same issuer entry or matching last4 within forty eight hours`() {
        val sms = cardRow(1L, "AD-SAMPLEBK-S", t0, entry = "Slice")
        val emailSameEntryHoursLater = cardRow(
            2L,
            PaymentNotifications.GMAIL_EMAIL_SENDER,
            t0 + 47 * 60 * 60_000L,
            entry = "slice",
        )
        assertTrue(PaymentDuplicate.matchesCardRepayment(sms, emailSameEntryHoursLater))
        assertFalse(
            PaymentDuplicate.matchesCardRepayment(
                sms,
                emailSameEntryHoursLater.copy(smsTimeMs = t0 + 48 * 60 * 60_000L + 1),
            ),
        )
        val differentEntryMatchingLast4 = cardRow(
            3L,
            PaymentNotifications.GMAIL_EMAIL_SENDER,
            t0 + 5 * 60_000L,
            entry = "Other Issuer",
            pan = "XXXX1234",
        )
        val smsWithLast4 = sms.copy(pan = "1234")
        assertTrue(PaymentDuplicate.matchesCardRepayment(smsWithLast4, differentEntryMatchingLast4))
        assertFalse(
            PaymentDuplicate.matchesCardRepayment(
                smsWithLast4,
                differentEntryMatchingLast4.copy(pan = "5678"),
            ),
        )
        assertFalse(
            PaymentDuplicate.matchesCardRepayment(
                sms,
                differentEntryMatchingLast4.copy(pan = "1234"),
            ),
        )
        assertFalse(
            PaymentDuplicate.matchesCardRepayment(
                sms,
                emailSameEntryHoursLater.copy(amountPaise = 432_190L),
            ),
        )
        assertFalse(
            PaymentDuplicate.matchesCardRepayment(
                sms,
                emailSameEntryHoursLater.copy(transactionType = "credit"),
            ),
        )
    }

    @Test
    fun `card repayment with different references stays two`() {
        val sms = cardRow(
            1L,
            "AD-SAMPLEBK-S",
            t0,
            body = "Repayment of Rs.4,321.89 received for the slice credit card Ref 111111111111",
        )
        val email = cardRow(
            2L,
            PaymentNotifications.GMAIL_EMAIL_SENDER,
            t0 + 3 * 60 * 60_000L,
            body = "Payment received for your slice credit card Repayment Ref 222222222222",
        )
        assertFalse(PaymentDuplicate.matchesCardRepayment(sms, email))
        val shared = email.copy(body = "Payment received for your slice credit card Repayment Ref 111111111111")
        assertTrue(PaymentDuplicate.matchesCardRepayment(sms, shared))
    }

    private fun row(
        id: Long,
        sender: String,
        timeMs: Long,
        body: String,
        amountPaise: Long = 50_000L,
        pan: String? = "1234",
        pos: String? = "Sample Merchant",
    ): LinkableTxn = LinkableTxn(
        id = id,
        entry = "Sample Bank",
        sender = sender,
        amountPaise = amountPaise,
        dateMs = timeMs,
        smsTimeMs = timeMs,
        smsType = "transaction",
        pos = pos,
        pan = pan,
        transactionType = "upi",
        transactionCategory = "debit",
        body = body,
    )

    private val emailSender = PaymentNotifications.GMAIL_EMAIL_SENDER
    private val smsSender = "AD-SAMPLEBK-S"

    @Test
    fun `email pairs with matching payee sms even when a conflicting sms is closer in time`() {
        val smsAlpha = row(id = 1L, sender = smsSender, timeMs = t0, body = "Rs 50 debited", pos = "Shop Alpha")
        val smsBeta = row(id = 2L, sender = smsSender, timeMs = t0 + 20 * 60_000L, body = "Rs 50 debited", pos = "Shop Beta")
        val emailBeta = row(
            id = 3L,
            sender = emailSender,
            timeMs = t0 + 2 * 60_000L,
            body = "Rs 50 debited",
            pos = "Shop Beta",
        )
        val expected = listOf(LinkProposal(sourceId = 3L, targetId = 2L, kind = LinkKinds.DUPLICATE_NOTICE))
        for (rows in listOf(listOf(smsAlpha, smsBeta, emailBeta), listOf(emailBeta, smsBeta, smsAlpha))) {
            assertEquals(expected, LinkEngine.findLinks(rows))
        }
    }

    @Test
    fun `lone sms and email with differing names still merge including vpa versus shop name`() {
        val cases = listOf(
            "Shop Alpha" to "Shop Beta",
            "sample123@okaxis" to "Shop Beta",
            "Ravi Kumar" to "Sample Store",
            "Shop Alpha" to null,
        )
        for ((smsPos, emailPos) in cases) {
            val sms = row(id = 1L, sender = smsSender, timeMs = t0, body = "Rs 50 debited", pos = smsPos)
            val email = row(
                id = 2L,
                sender = emailSender,
                timeMs = t0 + 5 * 60_000L,
                body = "Rs 50 debited",
                pos = emailPos,
            )
            assertEquals(
                listOf(LinkProposal(sourceId = 2L, targetId = 1L, kind = LinkKinds.DUPLICATE_NOTICE)),
                LinkEngine.findLinks(listOf(sms, email)),
                "$smsPos / $emailPos",
            )
        }
    }

    @Test
    fun `conflicting payee email stays visible when two names exist on the other channel`() {
        val smsAlpha = row(id = 1L, sender = smsSender, timeMs = t0, body = "Rs 50 debited", pos = "Shop Alpha")
        val smsBeta = row(id = 2L, sender = smsSender, timeMs = t0 + 10 * 60_000L, body = "Rs 50 debited", pos = "Shop Beta")
        val emailGamma = row(
            id = 3L,
            sender = emailSender,
            timeMs = t0 + 5 * 60_000L,
            body = "Rs 50 debited",
            pos = "Shop Gamma",
        )
        assertTrue(LinkEngine.findLinks(listOf(smsAlpha, smsBeta, emailGamma)).isEmpty())
    }

    @Test
    fun `two sms and two emails pair by payee agreement independent of order`() {
        val smsAlpha = row(id = 1L, sender = smsSender, timeMs = t0, body = "Rs 20 debited", amountPaise = 2000L, pos = "Shop Alpha")
        val smsBeta = row(id = 2L, sender = smsSender, timeMs = t0 + 20 * 60_000L, body = "Rs 20 debited", amountPaise = 2000L, pos = "Shop Beta")
        val emailAlpha = row(
            id = 3L, sender = emailSender, timeMs = t0 + 19 * 60_000L, body = "Rs 20 debited",
            amountPaise = 2000L, pos = "Alpha Store",
        )
        val emailBeta = row(
            id = 4L, sender = emailSender, timeMs = t0 + 1 * 60_000L, body = "Rs 20 debited",
            amountPaise = 2000L, pos = "Beta Store",
        )
        val expected = setOf(
            LinkProposal(sourceId = 3L, targetId = 1L, kind = LinkKinds.DUPLICATE_NOTICE),
            LinkProposal(sourceId = 4L, targetId = 2L, kind = LinkKinds.DUPLICATE_NOTICE),
        )
        for (rows in listOf(
            listOf(smsAlpha, smsBeta, emailAlpha, emailBeta),
            listOf(emailBeta, emailAlpha, smsBeta, smsAlpha),
            listOf(smsBeta, emailAlpha, smsAlpha, emailBeta),
        )) {
            assertEquals(expected, LinkEngine.findLinks(rows).toSet())
        }
    }

    @Test
    fun `two emails one sms merge only the matching payee email`() {
        val smsAlpha = row(id = 1L, sender = smsSender, timeMs = t0, body = "Rs 20 debited", amountPaise = 2000L, pos = "Shop Alpha")
        val emailAlpha = row(
            id = 2L, sender = emailSender, timeMs = t0 + 10 * 60_000L, body = "Rs 20 debited",
            amountPaise = 2000L, pos = "Shop Alpha",
        )
        val emailBeta = row(
            id = 3L, sender = emailSender, timeMs = t0 + 1 * 60_000L, body = "Rs 20 debited",
            amountPaise = 2000L, pos = "Shop Beta",
        )
        assertEquals(
            listOf(LinkProposal(sourceId = 2L, targetId = 1L, kind = LinkKinds.DUPLICATE_NOTICE)),
            LinkEngine.findLinks(listOf(emailBeta, smsAlpha, emailAlpha)),
        )
    }

    @Test
    fun `two ordinary tea sms without references stay two rows`() {
        val teaOne = row(id = 1L, sender = smsSender, timeMs = t0, body = "Rs 20 debited", amountPaise = 2000L, pos = "Sample Tea Stall")
        val teaTwo = row(id = 2L, sender = smsSender, timeMs = t0 + 10 * 60_000L, body = "Rs 20 debited", amountPaise = 2000L, pos = "Sample Tea Stall")
        assertTrue(LinkEngine.findLinks(listOf(teaOne, teaTwo)).isEmpty())
    }

    @Test
    fun `payee relation agrees on shared tokens and conflicts only on distinct real names`() {
        assertEquals(PayeeRelation.AGREE, PayeeNames.relation("Shop Alpha", "Alpha Store"))
        assertEquals(PayeeRelation.AGREE, PayeeNames.relation("PUR/ACME MART/CITY", "Acme Mart"))
        assertEquals(PayeeRelation.AGREE, PayeeNames.relation("Mr Ravi Kumar", "Ravi Kumar"))
        assertEquals(PayeeRelation.NEUTRAL, PayeeNames.relation("sample123@okaxis", "Shop Beta"))
        assertTrue(PayeeNames.relation("sample@paytm", "sample@hdfcbank") != PayeeRelation.CONFLICT)
        assertEquals(PayeeRelation.NEUTRAL, PayeeNames.relation("Shop Alpha", null))
        assertEquals(PayeeRelation.CONFLICT, PayeeNames.relation("Shop Alpha", "Shop Beta"))
        assertEquals(PayeeRelation.CONFLICT, PayeeNames.relation("RAM", "RAMESH"))
        assertEquals(PayeeRelation.AGREE, PayeeNames.relation("राहुल शर्मा", "राहुल शर्मा"))
        assertEquals(PayeeRelation.CONFLICT, PayeeNames.relation("राहुल शर्मा", "प्रिया नायर"))
        val alpha = PaymentDuplicateKey(50_000L, false, "1234", t0, channel = PaymentChannel.SMS, payee = "Shop Alpha")
        val beta = PaymentDuplicateKey(50_000L, false, "1234", t0 + 60_000L, channel = PaymentChannel.GMAIL_EMAIL, payee = "Shop Beta")
        assertFalse(PaymentDuplicate.matches(alpha, beta))
        assertTrue(PaymentDuplicate.matches(alpha, beta, ignorePayeeConflict = true))
    }

    private fun alert(id: Long, sender: String, payee: String?, timeMs: Long) = LinkableTxn(
        id = id,
        entry = "Sample Bank",
        sender = sender,
        amountPaise = 2_000L,
        dateMs = timeMs,
        smsTimeMs = timeMs,
        smsType = "transaction",
        transactionType = "upi",
        pos = payee,
        pan = null,
        transactionCategory = null,
        body = "Rs 20 paid to $payee",
    )

    @Test
    fun `two apps alerting for one payment are one, one app alerting twice is two`() {
        val base = 1_797_000_000_000L
        val pay = alert(1, "NOTIF-com.example.pay", "Alpha Stores", base)
        val bankApp = alert(2, "NOTIF-com.example.bank", "ALPHA STORES", base + 5_000L)
        val payAgain = alert(3, "NOTIF-com.example.pay", "Alpha Stores", base + 600_000L)
        assertEquals(listOf(1L), PaymentDuplicate.matchingNotificationTargets(listOf(pay), bankApp).map { it.id })
        assertEquals(emptyList(), PaymentDuplicate.matchingNotificationTargets(listOf(pay), payAgain))
    }

    @Test
    fun `an alert naming another payee than the SMS is stored, never dropped`() {
        val base = 1_797_000_000_000L
        val sms = alert(1, "AD-SAMPLE-S", "Alpha Stores", base)
        val other = alert(2, "NOTIF-com.example.pay", "Kaveri Tea", base + 60_000L)
        val same = alert(3, "NOTIF-com.example.pay", "Alpha", base + 60_000L)
        assertEquals(emptyList(), PaymentDuplicate.matchingNotificationTargets(listOf(sms), other))
        assertEquals(listOf(1L), PaymentDuplicate.matchingNotificationTargets(listOf(sms), same).map { it.id })
    }

    @Test
    fun `an alert naming another payee than an email or app row is stored, never dropped`() {
        val base = 1_797_000_000_000L
        val email = alert(1, "MAIL-gmail", "Kaveri Tea", base)
        val otherApp = alert(2, "NOTIF-com.example.bank", "Meena Stores", base)
        val arriving = alert(3, "NOTIF-com.example.pay", "Alpha Stores", base + 60_000L)
        assertEquals(emptyList(), PaymentDuplicate.matchingNotificationTargets(listOf(email), arriving))
        assertEquals(emptyList(), PaymentDuplicate.matchingNotificationTargets(listOf(otherApp), arriving))

        val ref = "UPI123456789012"
        val emailWithRef = email.copy(body = "Rs 20 paid to Kaveri Tea Ref $ref", networkReferenceId = ref)
        val arrivingWithRef = arriving.copy(body = "Rs 20 paid to Alpha Stores Ref $ref", networkReferenceId = ref)
        assertEquals(listOf(1L), PaymentDuplicate.matchingNotificationTargets(listOf(emailWithRef), arrivingWithRef).map { it.id })
    }

    @Test
    fun `an old mail posted again keeps its own time, other apps use the post time`() {
        val mailTime = 1_797_000_000_000L
        val reposted = mailTime + 5L * 60L * 60L * 1000L
        val mail = "com.google.android.gm"
        assertEquals(mailTime, PaymentDuplicate.notificationTimeMs(mail, reposted, mailTime))
        assertEquals(reposted, PaymentDuplicate.notificationTimeMs(mail, reposted, 0L))
        assertEquals(reposted, PaymentDuplicate.notificationTimeMs(mail, reposted, reposted + 3_600_000L))
        assertEquals(reposted, PaymentDuplicate.notificationTimeMs("com.example.pay", reposted, mailTime))
    }
}
