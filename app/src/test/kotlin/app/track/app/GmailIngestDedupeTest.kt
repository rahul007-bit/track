package app.track.app

import app.track.core.parser.DataFields
import app.track.core.parser.DateField
import app.track.core.parser.GroupRef
import app.track.core.parser.LinkKinds
import app.track.core.parser.LinkProposal
import app.track.core.parser.PanField
import app.track.core.parser.PaymentNotifications
import app.track.core.parser.PosField
import app.track.core.parser.RulePattern
import app.track.core.parser.RulesConfig
import app.track.core.parser.RulesEngine
import app.track.core.parser.SenderEntry
import app.track.core.parser.SmsDedupe
import app.track.core.parser.SmsFingerprint
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GmailIngestDedupeTest {

    private val t0 = 1_797_000_000_000L
    private val notificationSender = "NOTIF-com.google.android.gm"
    private val emailSender = PaymentNotifications.GMAIL_EMAIL_SENDER
    private val smsSender = "AD-SAMPLEBK-S"

    private enum class Channel { SMS, EMAIL, NOTIFICATION }

    private data class Event(
        val channel: Channel,
        val body: String,
        val messageId: String? = null,
    )

    private class FakeState {
        val reviews = ArrayList<NeedsReviewEntity>()
        val transactions = ArrayList<TransactionEntity>()
        val knownAccounts = ArrayList<KnownAccountPan>()
        val behaviors = LinkedHashMap<String, MerchantBehaviorEntity>()
        var nextReviewId = 1L
        var nextTxId = 1L
    }

    private fun fakeDao(state: FakeState): TrackDao {
        fun setLink(sourceId: Long, targetId: Long, kind: String) {
            for (i in state.transactions.indices) {
                val tx = state.transactions[i]
                if (tx.id == sourceId && !tx.linkLockedByUser) {
                    state.transactions[i] = tx.copy(linkedTxnId = targetId, linkKind = kind)
                }
            }
        }
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            val a = args ?: emptyArray()
            when (method.name) {
                "transactionsByBodyHash" -> state.transactions.filter { it.bodyHash == a[0] }
                "reviewByBodyHash" -> state.reviews.filter { it.bodyHash == a[0] }
                "transactionsByAmountAndTime" -> {
                    val amount = a[0] as Long
                    val from = a[1] as Long
                    val to = a[2] as Long
                    state.transactions.filter { tx ->
                        tx.amountPaise == amount &&
                            (tx.smsTimeMs in from..to || tx.dateMs in from..to)
                    }
                }
                "insertTransaction" -> {
                    val item = a[0] as TransactionEntity
                    if (state.transactions.any { it.smsFingerprint == item.smsFingerprint }) {
                        -1L
                    } else {
                        val id = if (item.id != 0L) item.id else state.nextTxId++
                        state.transactions += item.copy(id = id)
                        id
                    }
                }
                "insertNeedsReview" -> {
                    val item = a[0] as NeedsReviewEntity
                    if (state.reviews.any { it.smsFingerprint == item.smsFingerprint }) {
                        -1L
                    } else {
                        val id = state.nextReviewId++
                        state.reviews += item.copy(id = id)
                        id
                    }
                }
                "markReviewParsed" -> {
                    val fp = a[0] as String
                    for (i in state.reviews.indices) {
                        if (state.reviews[i].smsFingerprint == fp) {
                            state.reviews[i] = state.reviews[i].copy(dismissed = true, dismissedReason = "parsed")
                        }
                    }
                    Unit
                }
                "allMerchantBehaviors" -> state.behaviors.values.toList()
                "knownAccountPans" -> state.knownAccounts.toList()
                "merchantBehavior" -> state.behaviors[a[0] as String]
                "transactionByFingerprint" -> state.transactions.firstOrNull { it.smsFingerprint == a[0] }
                "allTransactionsOnce" -> state.transactions.sortedWith(compareBy({ it.dateMs }, { it.smsTimeMs }))
                "selfTransferNames" -> emptyList<String>()
                "applyLinks" -> {
                    val proposals = (a[0] as List<*>).map { it as LinkProposal }
                    for (p in proposals) {
                        setLink(p.sourceId, p.targetId, p.kind)
                        if (p.kind == LinkKinds.SELF_TRANSFER) setLink(p.targetId, p.sourceId, p.kind)
                    }
                    Unit
                }
                "setLink" -> {
                    setLink(a[0] as Long, a[1] as Long, a[2] as String)
                    Unit
                }
                "learnMerchantBehavior" -> {
                    val key = a[0] as String
                    val existing = state.behaviors[key]
                    val category = a[1] as String?
                    val incomeDefault = a[2] as Boolean?
                    val excludeDefault = a[3] as Boolean?
                    val clearCategory = a.getOrNull(4) as? Boolean ?: false
                    state.behaviors[key] = MerchantBehaviorEntity(
                        merchantKey = key,
                        category = if (clearCategory) null else category ?: existing?.category,
                        incomeDefault = incomeDefault ?: existing?.incomeDefault,
                        excludeExpenseDefault = excludeDefault ?: existing?.excludeExpenseDefault,
                    )
                    Unit
                }
                "backfillV2Metadata", "upgradeManualFromRule", "updateManualEntry",
                "repairEmergencyFundLabels", "clearSelfLinks" -> Unit
                else -> throw UnsupportedOperationException("Unexpected DAO call: ${method.name}")
            }
        }
        return java.lang.reflect.Proxy.newProxyInstance(
            TrackDao::class.java.classLoader,
            arrayOf(TrackDao::class.java),
            handler,
        ) as TrackDao
    }

    private fun engine(debitPos: String = "Sample Merchant"): RulesEngine {
        val smsPattern = RulePattern(
            regex = """(?:Rs\.?|INR|₹)\s*([\d,]+(?:\.\d{1,2})?)\s+debited from A/c XX(\d{4})(?:\s+Ref\s+(\w+))?""",
            accountType = "bank",
            patternUid = "991101",
            sortUid = "1",
            smsType = "transaction",
            dataFields = DataFields(
                transactionType = "upi",
                transactionCategory = "debit",
                amount = GroupRef(1),
                pan = PanField(groupId = 2),
                networkReferenceId = GroupRef(3),
                pos = PosField(value = debitPos),
            ),
        )
        val smsEntry = SenderEntry(
            fullName = "Sample Bank",
            name = "Sample",
            senderUid = "sample-sms",
            senders = listOf(smsSender),
            patterns = listOf(smsPattern),
        )
        val hdfcMailEntry = SenderEntry("HDFC Bank", "HDFC", "sample-hdfc", listOf("HDFCBK"), emptyList())
        val iciciMailEntry = SenderEntry("ICICI Bank", "ICICI", "sample-icici", listOf("ICICIB"), emptyList())
        val cardBillPattern = RulePattern(
            regex = """(?i)Repayment of (?:INR|Rs)[.,\s]*([\d,]*\.?\d{0,2}) received for the slice credit card""",
            accountType = "credit_card",
            patternUid = "921006",
            sortUid = "921006",
            smsType = "transaction",
            dataFields = DataFields(
                transactionType = "card_bill_payment",
                amount = GroupRef(1),
                date = DateField(useSmsTime = true),
                pos = PosField(value = "Slice Card Bill", setNoPos = true),
            ),
        )
        val sliceEntry = SenderEntry(
            "Slice",
            "Slice",
            "sample-slice",
            listOf("SLCBNK"),
            listOf(cardBillPattern),
        )
        return RulesEngine(
            RulesConfig("zzz_never_match", 0, "1", listOf(smsEntry, hdfcMailEntry, iciciMailEntry, sliceEntry)),
        )
    }

    private fun visibleRows(state: FakeState): List<TransactionEntity> =
        state.transactions.filterNot { it.linkKind == LinkKinds.DUPLICATE_NOTICE && it.linkedTxnId != null }

    private fun ingestEmail(
        ingestor: SmsIngestor,
        body: String,
        timeMs: Long,
        messageId: String,
        notificationTitle: String = "HDFC Bank InstaAlerts",
    ) = runBlocking {
        ingestor.ingest(
            sender = emailSender,
            rawBody = body,
            smsTimeMs = timeMs,
            precomputedFingerprint = SmsFingerprint.compute(emailSender, "$messageId\n$body", timeMs),
            notificationTitle = notificationTitle,
        )
    }

    private fun ingestNotification(
        ingestor: SmsIngestor,
        body: String,
        timeMs: Long,
        notificationTitle: String = "HDFC Bank InstaAlerts",
    ) = runBlocking {
        ingestor.ingest(
            sender = notificationSender,
            rawBody = body,
            smsTimeMs = timeMs,
            notificationTitle = notificationTitle,
        )
    }

    private fun <T> permutations(items: List<T>): List<List<T>> {
        if (items.size <= 1) return listOf(items)
        val result = ArrayList<List<T>>()
        for (index in items.indices) {
            val rest = items.toMutableList().also { it.removeAt(index) }
            for (tail in permutations(rest)) result += listOf(items[index]) + tail
        }
        return result
    }

    private fun ingestEvent(ingestor: SmsIngestor, event: Event, timeMs: Long) {
        when (event.channel) {
            Channel.SMS -> assertEquals(
                IngestResult.TRANSACTION_NEW,
                runBlocking { ingestor.ingest(smsSender, event.body, timeMs).result },
            )
            Channel.EMAIL -> ingestEmail(ingestor, event.body, timeMs, event.messageId!!)
            Channel.NOTIFICATION -> ingestNotification(ingestor, event.body, timeMs)
        }
    }

    @Test
    fun `sms then email then notification makes one row`() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        val sms = "₹500 debited from A/c XX1234 Ref UPI111111111111"
        val email = "Dear Customer, ₹500 debited from A/c XX1234 Ref UPI111111111111"
        val notification = "₹500 debited from A/c XX1234 Ref UPI111111111111"
        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(smsSender, sms, t0).result)
        assertEquals(IngestResult.TRANSACTION_NEW, ingestEmail(ingestor, email, t0 + 5 * 60_000L, "m1").result)
        assertEquals(IngestResult.TRANSACTION_DUPLICATE, ingestNotification(ingestor, notification, t0 + 6 * 60_000L).result)
        ingestor.reconcileLinks()
        assertEquals(1, visibleRows(state).size)
        assertEquals(smsSender, visibleRows(state).single().sender)
    }

    @Test
    fun `email then notification then sms makes one visible row`() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        val sms = "₹500 debited from A/c XX1234 Ref UPI111111111111"
        val email = "Dear Customer, ₹500 debited from A/c XX1234 Ref UPI111111111111"
        val notification = "₹500 debited from A/c XX1234 Ref UPI111111111111"
        assertEquals(IngestResult.TRANSACTION_NEW, ingestEmail(ingestor, email, t0, "m1").result)
        assertEquals(IngestResult.TRANSACTION_DUPLICATE, ingestNotification(ingestor, notification, t0 + 60_000L).result)
        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(smsSender, sms, t0 + 120_000L).result)
        ingestor.reconcileLinks()
        assertEquals(1, visibleRows(state).size)
        val smsRow = state.transactions.single { it.sender == smsSender }
        val emailRow = state.transactions.single { it.sender == emailSender }
        assertEquals(smsRow.id, emailRow.linkedTxnId)
        assertEquals(LinkKinds.DUPLICATE_NOTICE, emailRow.linkKind)
    }

    @Test
    fun `notification then sms then email makes one visible row`() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        val sms = "₹500 debited from A/c XX1234 Ref UPI111111111111"
        val email = "Dear Customer, ₹500 debited from A/c XX1234 Ref UPI111111111111"
        val notification = "₹500 debited from A/c XX1234 Ref UPI111111111111"
        assertEquals(IngestResult.TRANSACTION_NEW, ingestNotification(ingestor, notification, t0).result)
        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(smsSender, sms, t0 + 60_000L).result)
        ingestor.reconcileLinks()
        assertEquals(1, visibleRows(state).size)
        assertEquals(IngestResult.TRANSACTION_NEW, ingestEmail(ingestor, email, t0 + 120_000L, "m1").result)
        ingestor.reconcileLinks()
        assertEquals(1, visibleRows(state).size)
    }

    @Test
    fun `notification then email then sms also makes one visible row`() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        val sms = "₹500 debited from A/c XX1234 Ref UPI111111111111"
        val email = "Dear Customer, ₹500 debited from A/c XX1234 Ref UPI111111111111"
        val notification = "₹500 debited from A/c XX1234 Ref UPI111111111111"
        assertEquals(IngestResult.TRANSACTION_NEW, ingestNotification(ingestor, notification, t0).result)
        assertEquals(IngestResult.TRANSACTION_NEW, ingestEmail(ingestor, email, t0 + 60_000L, "m1").result)
        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(smsSender, sms, t0 + 120_000L).result)
        ingestor.reconcileLinks()
        assertEquals(1, visibleRows(state).size)
        assertEquals(smsSender, visibleRows(state).single().sender)
    }

    @Test
    fun `same reference beyond thirty minutes still dedupes`() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        val sms = "₹500 debited from A/c XX1234 Ref UPI111111111111"
        val email = "Dear Customer, ₹500 debited from A/c XX1234 Ref UPI111111111111"
        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(smsSender, sms, t0).result)
        assertEquals(IngestResult.TRANSACTION_NEW, ingestEmail(ingestor, email, t0 + 2 * 60 * 60_000L, "m1").result)
        ingestor.reconcileLinks()
        assertEquals(1, visibleRows(state).size)
        assertEquals(smsSender, visibleRows(state).single().sender)
    }

    @Test
    fun `two different gmail messages identical body without references stay two`() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        val email = "Dear Customer, ₹20 debited from A/c XX1234"
        assertEquals(IngestResult.TRANSACTION_NEW, ingestEmail(ingestor, email, t0, "msg-1").result)
        assertEquals(IngestResult.TRANSACTION_NEW, ingestEmail(ingestor, email, t0, "msg-2").result)
        ingestor.reconcileLinks()
        assertEquals(2, visibleRows(state).size)
        assertTrue(visibleRows(state).all { it.sender == emailSender })
        assertEquals(2000L, visibleRows(state).first().amountPaise)
    }

    @Test
    fun `two emails with the same reference merge`() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        val email = "Dear Customer, ₹20 debited from A/c XX1234 Ref UPI111111111111"
        assertEquals(IngestResult.TRANSACTION_NEW, ingestEmail(ingestor, email, t0, "msg-1").result)
        assertEquals(
            IngestResult.TRANSACTION_DUPLICATE,
            ingestEmail(ingestor, email, t0 + 60_000L, "msg-2").result,
        )
        assertEquals(1, visibleRows(state).size)
    }

    @Test
    fun `refund email wording stays a refund credit next to the debit sms`() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        assertEquals(
            IngestResult.TRANSACTION_NEW,
            ingestor.ingest(smsSender, "₹20 debited from A/c XX1234 Ref UPI111111111111", t0).result,
        )
        assertEquals(
            IngestResult.TRANSACTION_NEW,
            ingestEmail(
                ingestor,
                "Dear Customer, ₹20 refunded to A/c XX1234 from Sample Merchant Ref REF111111111",
                t0 + 60 * 60_000L,
                "refund-1",
            ).result,
        )
        assertEquals(
            IngestResult.TRANSACTION_NEW,
            ingestEmail(
                ingestor,
                "Dear Customer, ₹20 debited from A/c XX1234 Ref UPI111111111111",
                t0 + 60_000L,
                "msg-1",
            ).result,
        )
        ingestor.reconcileLinks()
        val visible = visibleRows(state)
        assertEquals(2, visible.size)
        val refund = visible.single { it.sender == emailSender }
        assertEquals("credit", refund.transactionType)
        assertEquals("REF111111111", refund.networkReferenceId)
        assertEquals("Refund", refund.category)
        assertEquals("refund", refund.transactionCategory)
        assertEquals(false, refund.isIncome)
    }

    @Test
    fun `money in from an email starts as a credit like an SMS does`() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        ingestEmail(
            ingestor,
            "Dear Customer, Rs 750.00 credited to A/c XX1234 from RAVI KUMAR by UPI on 28-12-26",
            t0,
            "credit-1",
        )
        val row = state.transactions.single()
        assertEquals(false, row.isIncome)
        assertEquals("Credits", row.category)
    }

    @Test
    fun `email and payment notification merge across channels without references in both orders`() = runBlocking {
        val email = "Dear Customer, ₹20 debited from A/c XX1234"
        val notification = "₹20 debited from A/c XX1234"
        for (emailFirst in listOf(true, false)) {
            val state = FakeState()
            val ingestor = SmsIngestor(engine(), fakeDao(state))
            if (emailFirst) {
                assertEquals(IngestResult.TRANSACTION_NEW, ingestEmail(ingestor, email, t0, "msg-1").result)
                ingestNotification(ingestor, notification, t0 + 60_000L)
            } else {
                assertEquals(IngestResult.TRANSACTION_NEW, ingestNotification(ingestor, notification, t0).result)
                assertEquals(IngestResult.TRANSACTION_NEW, ingestEmail(ingestor, email, t0 + 60_000L, "msg-1").result)
            }
            ingestor.reconcileLinks()
            assertEquals(1, visibleRows(state).size, "emailFirst=$emailFirst")
        }
    }

    @Test
    fun `notification email sms then second email keeps second email visible after each reconcile`() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        val body = "₹20 debited from A/c XX1234"
        val emailBody = "Dear Customer, ₹20 debited from A/c XX1234"
        assertEquals(IngestResult.TRANSACTION_NEW, ingestNotification(ingestor, body, t0).result)
        ingestor.reconcileLinks()

        assertEquals(IngestResult.TRANSACTION_NEW, ingestEmail(ingestor, emailBody, t0 + 60_000L, "m1").result)
        ingestor.reconcileLinks()
        val notificationRow = state.transactions.single { it.sender == notificationSender }
        val firstEmail = state.transactions.single { it.sender == emailSender }
        assertEquals(notificationRow.id, firstEmail.linkedTxnId)

        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(smsSender, body, t0 + 120_000L).result)
        ingestor.reconcileLinks()
        assertEquals(1, visibleRows(state).size)
        val smsRow = visibleRows(state).single()
        assertEquals(smsSender, smsRow.sender)
        assertEquals(smsRow.id, state.transactions.single { it.id == notificationRow.id }.linkedTxnId)

        assertEquals(
            IngestResult.TRANSACTION_NEW,
            ingestEmail(ingestor, emailBody, t0 + 180_000L, "m2").result,
        )
        ingestor.reconcileLinks()
        val visible = visibleRows(state)
        assertEquals(2, visible.size)
        assertTrue(visible.any { it.sender == smsSender })
        assertTrue(visible.any { it.sender == emailSender && it.smsTimeMs == t0 + 180_000L })
    }

    @Test
    fun `two emails one sms twenty rupees twice in every arrival order with and without references`() = runBlocking {
        val cases = listOf(
            "refs" to listOf(
                Event(Channel.SMS, "₹20 debited from A/c XX1234 Ref UPI111111111111"),
                Event(Channel.EMAIL, "Dear Customer, ₹20 debited from A/c XX1234 Ref UPI111111111111", "msg-1"),
                Event(Channel.EMAIL, "Dear Customer, ₹20 debited from A/c XX1234 Ref UPI222222222222", "msg-2"),
            ),
            "no refs" to listOf(
                Event(Channel.SMS, "₹20 debited from A/c XX1234 at Shop Alpha"),
                Event(Channel.EMAIL, "Dear Customer, ₹20 debited from A/c XX1234 at Shop Alpha", "msg-1"),
                Event(Channel.EMAIL, "Dear Customer, ₹20 debited from A/c XX1234 at Shop Beta", "msg-2"),
            ),
        )
        for ((label, events) in cases) {
            for (order in permutations(events)) {
                val state = FakeState()
                val ingestor = SmsIngestor(engine(debitPos = "Merchant"), fakeDao(state))
                order.forEachIndexed { index, event ->
                    ingestEvent(ingestor, event, t0 + index * 60_000L)
                }
                ingestor.reconcileLinks()
                assertEquals(2, visibleRows(state).size, "$label ${order.map { it.channel }}")
                assertTrue(visibleRows(state).any { it.sender == smsSender }, "$label")
                assertTrue(visibleRows(state).any { it.sender == emailSender }, "$label")
                assertTrue(visibleRows(state).sumOf { it.amountPaise } == 4000L, "$label")
            }
        }
    }

    @Test
    fun `two sms two emails twenty rupees twice in every arrival order with and without references`() = runBlocking {
        val cases = listOf(
            "refs" to listOf(
                Event(Channel.SMS, "₹20 debited from A/c XX1234 Ref UPI111111111111"),
                Event(Channel.SMS, "₹20 debited from A/c XX1234 Ref UPI222222222222"),
                Event(Channel.EMAIL, "Dear Customer, ₹20 debited from A/c XX1234 Ref UPI111111111111", "msg-1"),
                Event(Channel.EMAIL, "Dear Customer, ₹20 debited from A/c XX1234 Ref UPI222222222222", "msg-2"),
            ),
            "no refs" to listOf(
                Event(Channel.SMS, "₹20 debited from A/c XX1234 at Shop Alpha"),
                Event(Channel.SMS, "₹20 debited from A/c XX1234 at Shop Beta"),
                Event(Channel.EMAIL, "Dear Customer, ₹20 debited from A/c XX1234 at Shop Alpha", "msg-1"),
                Event(Channel.EMAIL, "Dear Customer, ₹20 debited from A/c XX1234 at Shop Beta", "msg-2"),
            ),
        )
        for ((label, events) in cases) {
            for (order in permutations(events)) {
                val state = FakeState()
                val ingestor = SmsIngestor(engine(debitPos = "Merchant"), fakeDao(state))
                order.forEachIndexed { index, event ->
                    ingestEvent(ingestor, event, t0 + index * 60_000L)
                }
                ingestor.reconcileLinks()
                assertEquals(2, visibleRows(state).size, "$label ${order.map { it.channel }}")
                assertEquals(2, visibleRows(state).count { it.sender == smsSender }, "$label")
                assertTrue(visibleRows(state).sumOf { it.amountPaise } == 4000L, "$label")
            }
        }
    }

    @Test
    fun `two equal sms payments and two matching emails stay two rows in every order`() = runBlocking {
        val smsOne = Event(Channel.SMS, "₹500 debited from A/c XX1234 Ref UPI111111111111")
        val smsTwo = Event(Channel.SMS, "₹500 debited from A/c XX1234 Ref UPI222222222222")
        val emailOne = Event(Channel.EMAIL, "Dear Customer, ₹500 debited from A/c XX1234 Ref UPI111111111111", "m1")
        val emailTwo = Event(Channel.EMAIL, "Dear Customer, ₹500 debited from A/c XX1234 Ref UPI222222222222", "m2")
        for (order in permutations(listOf(smsOne, smsTwo, emailOne, emailTwo))) {
            val state = FakeState()
            val ingestor = SmsIngestor(engine(), fakeDao(state))
            order.forEachIndexed { index, event -> ingestEvent(ingestor, event, t0 + index * 60_000L) }
            ingestor.reconcileLinks()
            assertEquals(2, visibleRows(state).size, order.map { it.channel }.toString())
            assertEquals(2, visibleRows(state).count { it.sender == smsSender })
        }
    }

    private val cardSmsSender = "VA-SLCBNK-S"
    private val sliceCardSms = "Repayment of Rs.4,321.89 received for the slice credit card. " +
        "The amount has been credited to your card account - slice"
    private val sliceCardMail = "Payment received for your slice credit card Hi TEST USER NAME, " +
        "We\u2019ve received your repayment of \u20B94,321.89 for the slice credit card. " +
        "The amount has been successfully credited to your card account. " +
        "Thank you for staying on top of your payments &#128156; Cheers, Team slice Make now epic! " +
        "To talk to us, drop an email to help@slice.bank.in \u00A9 slice small finance bank. All rights reserved."

    private fun ingestCardEvent(
        ingestor: SmsIngestor,
        event: String,
        timeMs: Long,
        index: Int,
    ) {
        when (event) {
            "SMS" -> runBlocking { ingestor.ingest(cardSmsSender, sliceCardSms, timeMs) }
            "NOTIFICATION" -> ingestNotification(ingestor, sliceCardMail, timeMs, notificationTitle = "Slice")
            "EMAIL" -> ingestEmail(ingestor, sliceCardMail, timeMs, "card-msg-$index", notificationTitle = "Slice")
            "DEBIT" -> runBlocking {
                ingestor.ingest(smsSender, "Rs 4321.89 debited from A/c XX1234 Ref UPI111111111111", timeMs)
            }
        }
        runBlocking { ingestor.reconcileLinks() }
    }

    @Test
    fun `card repayment sms notification and email make one visible sms in every order`() {
        for (order in permutations(listOf("SMS", "NOTIFICATION", "EMAIL"))) {
            val state = FakeState()
            val ingestor = SmsIngestor(engine(), fakeDao(state))
            order.forEachIndexed { index, event ->
                ingestCardEvent(ingestor, event, t0 + index * 30_000L, index)
            }
            val visible = visibleRows(state)
            assertEquals(1, visible.size, "$order -> ${state.transactions}")
            val row = visible.single()
            assertEquals(cardSmsSender, row.sender, "$order")
            assertEquals("card_bill_payment", row.transactionType, "$order")
            assertEquals(false, row.isIncome, "$order")
            assertEquals("Slice Card Bill", row.pos, "$order")
            assertEquals("Slice", row.entry, "$order")
            assertEquals(432_189L, row.amountPaise, "$order")
        }
    }

    @Test
    fun `card repayment with bank debit present makes one visible card payment in every order`() {
        for (order in permutations(listOf("SMS", "NOTIFICATION", "EMAIL", "DEBIT"))) {
            val state = FakeState()
            val ingestor = SmsIngestor(engine(debitPos = "slice small fin"), fakeDao(state))
            order.forEachIndexed { index, event ->
                ingestCardEvent(ingestor, event, t0 + index * 30_000L, index)
            }
            val visible = visibleRows(state)
            assertEquals(2, visible.size, "$order -> ${state.transactions}")
            val cardRow = visible.single { it.transactionType == "card_bill_payment" }
            assertEquals(cardSmsSender, cardRow.sender, "$order")
            assertEquals(false, cardRow.isIncome, "$order")
            val debitRow = visible.single { it.sender == smsSender }
            assertEquals(LinkKinds.CARD_REPAYMENT, debitRow.linkKind, "$order")
            assertEquals(cardRow.id, debitRow.linkedTxnId, "$order")
            val emailRows = state.transactions.filter { it.sender == emailSender }
            assertTrue(emailRows.all { it.linkKind == LinkKinds.DUPLICATE_NOTICE }, "$order")
            assertEquals(432_189L, cardRow.amountPaise, "$order")
        }
    }

    @Test
    fun `shared notification applies learned not income category and exclude defaults`() {
        val state = FakeState()
        state.behaviors["acme t"] = MerchantBehaviorEntity(
            merchantKey = "acme t",
            incomeDefault = false,
        )
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        ingestEmail(
            ingestor,
            "Dear Customer, Rs 5,000 credited to your account ending 4321 from ACME T on 05-01-2027.",
            t0,
            "learn-1",
            notificationTitle = "HDFC Bank",
        )
        val credit = state.transactions.single()
        assertEquals(false, credit.isIncome)
        assertEquals("Credits", credit.category)
        assertTrue(credit.category != "Income")

        state.behaviors["swiggy"] = MerchantBehaviorEntity(
            merchantKey = "swiggy",
            category = "Groceries",
            excludeExpenseDefault = true,
        )
        ingestEmail(
            ingestor,
            "Dear Customer, Rs 250 debited from A/c XX1234 to Swiggy on 04-12-26.",
            t0 + 60_000L,
            "learn-2",
            notificationTitle = "HDFC Bank",
        )
        val spend = state.transactions.single { it.amountPaise == 25_000L }
        assertEquals("Groceries", spend.category)
        assertEquals(true, spend.excludeFromExpense)
        assertEquals(false, spend.isIncome)
    }

    @Test
    fun `shared notification learned salary wins over parser credit guess`() {
        val state = FakeState()
        state.behaviors["acme t"] = MerchantBehaviorEntity(
            merchantKey = "acme t",
            category = "Salary",
            incomeDefault = true,
        )
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        ingestEmail(
            ingestor,
            "Dear Customer, Rs 5,000 credited to your account ending 4321 from ACME T on 05-01-2027.",
            t0,
            "learn-3",
            notificationTitle = "HDFC Bank",
        )
        val credit = state.transactions.single()
        assertEquals(true, credit.isIncome)
        assertEquals("Salary", credit.category)
    }

    @Test
    fun `gmail email sender is the mail path sender distinct from notifications`() {
        assertTrue(SmsDedupe.refsOf("UPI Ref 111111111111").contains("111111111111"))
        assertTrue(PaymentNotifications.isMailSender(emailSender))
        assertTrue(PaymentNotifications.isGmailEmailSender(emailSender))
        assertTrue(PaymentNotifications.isNotificationLikeSender(emailSender))
        assertTrue(!PaymentNotifications.isNotificationSender(emailSender))
        assertEquals("Gmail", PaymentNotifications.sourceLabel(emailSender))
        assertTrue(PaymentNotifications.isMailSender(notificationSender))
        assertTrue(PaymentNotifications.isNotificationSender(notificationSender))
    }
}
