package app.track.app

import app.track.core.parser.DataFields
import app.track.core.parser.GroupRef
import app.track.core.parser.LinkKinds
import app.track.core.parser.LinkProposal
import app.track.core.parser.PanField
import app.track.core.parser.PaymentNotificationText
import app.track.core.parser.PosField
import app.track.core.parser.RulePattern
import app.track.core.parser.RulesConfig
import app.track.core.parser.RulesEngine
import app.track.core.parser.SenderEntry
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PaymentNotificationIngestTest {

    private val t0 = 1_797_000_000_000L
    private val gmailSender = "NOTIF-com.google.android.gm"
    private val bankSender = "AD-SAMPLEBK-S"
    private val notificationBody = "Rs. 500 debited from A/c XX1234"
    private val smsBody = "Rs. 500 for Sample Merchant was debited from A/c XX1234"

    private class FakeState {
        val reviews = ArrayList<NeedsReviewEntity>()
        val transactions = ArrayList<TransactionEntity>()
        val knownAccounts = ArrayList<KnownAccountPan>()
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
                "allMerchantBehaviors" -> emptyList<MerchantBehaviorEntity>()
                "knownAccountPans" -> state.knownAccounts.toList()
                "merchantBehavior" -> null
                "transactionByFingerprint" -> state.transactions.firstOrNull { it.smsFingerprint == a[0] }
                "allTransactionsOnce" -> state.transactions.sortedWith(
                    compareBy({ it.dateMs }, { it.smsTimeMs }),
                )
                "selfTransferNames" -> emptyList<String>()
                "applyLinks" -> {
                    val proposals = (a[0] as List<*>).map { it as LinkProposal }
                    for (p in proposals) {
                        setLink(p.sourceId, p.targetId, p.kind)
                        if (p.kind == LinkKinds.SELF_TRANSFER) {
                            setLink(p.targetId, p.sourceId, p.kind)
                        }
                    }
                    Unit
                }
                "setLink" -> {
                    setLink(a[0] as Long, a[1] as Long, a[2] as String)
                    Unit
                }
                "backfillV2Metadata", "upgradeManualFromRule", "learnMerchantBehavior", "updateManualEntry",
                "repairEmergencyFundLabels", "clearSelfLinks" -> Unit
                else -> throw UnsupportedOperationException("Unexpected DAO call: ${method.name}")
            }
        }
        return Proxy.newProxyInstance(
            TrackDao::class.java.classLoader,
            arrayOf(TrackDao::class.java),
            handler,
        ) as TrackDao
    }

    private fun engine(): RulesEngine {
        val notificationPattern = RulePattern(
            regex = """Rs\.?\s*([\d,]+)\s+debited from A/c XX(\d{4})""",
            accountType = "bank",
            patternUid = "990101",
            sortUid = "1",
            smsType = "transaction",
            dataFields = DataFields(
                transactionType = "upi",
                transactionCategory = "debit",
                amount = GroupRef(1),
                pan = PanField(groupId = 2),
                pos = PosField(value = "Sample Merchant"),
            ),
        )
        val smsPattern = RulePattern(
            regex = """Rs\.?\s*([\d,]+)\s+for .+? was debited from A/c XX\d{4}""",
            accountType = "bank",
            patternUid = "990102",
            sortUid = "1",
            smsType = "transaction",
            dataFields = DataFields(
                transactionType = "upi",
                transactionCategory = "debit",
                amount = GroupRef(1),
                pan = PanField(value = "1234"),
                pos = PosField(value = "Sample Merchant"),
            ),
        )
        val notificationEntry = SenderEntry(
            fullName = "Sample Bank",
            name = "Sample",
            senderUid = "sample-notif",
            // headerOf("NOTIF-com.google.android.gm") is the package's uppercase middle segment.
            senders = listOf("com.google.android.gm"),
            patterns = listOf(notificationPattern),
        )
        val smsEntry = SenderEntry(
            fullName = "Sample Bank",
            name = "Sample",
            senderUid = "sample-sms",
            senders = listOf("AD-SAMPLEBK-S"),
            patterns = listOf(smsPattern),
        )
        return RulesEngine(RulesConfig("zzz_never_match", 0, "1", listOf(notificationEntry, smsEntry)))
    }

    private fun emptyEngine() = RulesEngine(RulesConfig("zzz_never_match", 0, "0", emptyList()))

    private fun payeeEngine(): RulesEngine {
        val notificationPattern = RulePattern(
            regex = """Rs\.?\s*([\d,]+)\s+paid to ([A-Za-z0-9 ]+?) from A/c XX(\d{4})""",
            accountType = "bank",
            patternUid = "990301",
            sortUid = "1",
            smsType = "transaction",
            dataFields = DataFields(
                transactionType = "upi",
                transactionCategory = "debit",
                amount = GroupRef(1),
                pan = PanField(groupId = 3),
                pos = PosField(groupId = 2),
            ),
        )
        val notificationEntry = SenderEntry(
            fullName = "Sample Pay",
            name = "SamplePay",
            senderUid = "sample-pay-app",
            senders = listOf("com.example.pay"),
            patterns = listOf(notificationPattern),
        )
        return RulesEngine(RulesConfig("zzz_never_match", 0, "1", listOf(notificationEntry)))
    }

    private val paySender = "NOTIF-com.example.pay"

    private fun contentEngine(): RulesEngine {
        val hdfcPattern = RulePattern(
            regex = """Rs\.?\s*([\d,]+(?:\.\d{1,2})?)\s+has been debited from your HDFC Bank Account XX(\d{4})""",
            accountType = "bank",
            patternUid = "990201",
            sortUid = "1",
            smsType = "transaction",
            dataFields = DataFields(
                transactionType = "upi",
                transactionCategory = "debit",
                amount = GroupRef(1),
                pan = PanField(groupId = 2),
                pos = PosField(value = "Sample Merchant"),
            ),
        )
        val hdfc = SenderEntry(
            fullName = "HDFC Bank",
            name = "HDFC",
            senderUid = "sample-hdfc",
            senders = listOf("AD-HDFCBK-S"),
            patterns = listOf(hdfcPattern),
        )
        return RulesEngine(RulesConfig("zzz_never_match", 0, "1", listOf(hdfc)))
    }

    private fun mailEngine(): RulesEngine {
        val iciciEmail = RulePattern(
            regex = """(?i)INR\s*([\d,]+(?:\.\d{1,2})?)\s+has been debited from your account ending\s*(\d{4})""",
            accountType = "bank",
            patternUid = "990401",
            sortUid = "1",
            smsType = "transaction",
            dataFields = DataFields(
                transactionType = "upi",
                transactionCategory = "debit",
                amount = GroupRef(1),
                pan = PanField(groupId = 2),
                pos = PosField(value = "ICICI Bank"),
            ),
        )
        val slice = SenderEntry("Slice", "Slice", "test-slice", listOf("SLCBNK"), emptyList())
        val icici = SenderEntry("ICICI Bank", "ICICI", "test-icici", listOf("ICICIB"), listOf(iciciEmail))
        val hdfc = SenderEntry("HDFC Bank", "HDFC", "test-hdfc", listOf("HDFCBK"), emptyList())
        return RulesEngine(RulesConfig("zzz_never_match", 0, "1", listOf(slice, icici, hdfc)))
    }

    private fun dateMs(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun seedTx(
        state: FakeState,
        sender: String,
        body: String,
        timeMs: Long,
        amountPaise: Long = 50_000L,
        transactionType: String = "upi",
        pan: String? = "1234",
    ): TransactionEntity {
        val row = TransactionEntity(
            id = state.nextTxId++,
            smsFingerprint = "seed-$sender-$timeMs",
            bodyHash = app.track.core.parser.SmsDedupe.bodyHash(body),
            sender = sender,
            body = body,
            amountPaise = amountPaise,
            dateMs = timeMs,
            smsTimeMs = timeMs,
            smsType = "transaction",
            pos = "Sample Merchant",
            pan = pan,
            transactionType = transactionType,
            transactionCategory = "debit",
            patternUid = "seed",
            entry = "Sample Bank",
        )
        state.transactions += row
        return row
    }

    @Test
    fun notificationTransactionIsStoredAndRepostIsIgnored() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        val first = ingestor.ingest(gmailSender, notificationBody, t0)
        assertEquals(IngestResult.TRANSACTION_NEW, first.result)
        val row = state.transactions.single()
        assertEquals(gmailSender, row.sender)
        assertEquals(50_000L, row.amountPaise)
        assertEquals("1234", row.pan)

        val repost = ingestor.ingest(gmailSender, notificationBody, t0 + 10 * 60_000L)
        assertEquals(IngestResult.TRANSACTION_DUPLICATE, repost.result)
        assertEquals(1, state.transactions.size)
    }

    @Test
    fun notificationDuplicateOfExistingSmsIsSkipped() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(bankSender, smsBody, t0).result)
        val duplicate = ingestor.ingest(gmailSender, notificationBody, t0 + 10 * 60_000L)
        assertEquals(IngestResult.TRANSACTION_DUPLICATE, duplicate.result)
        assertEquals(1, state.transactions.size)
        assertEquals(bankSender, state.transactions.single().sender)
    }

    @Test
    fun notificationWithDifferentPanAmountDirectionOrOverThirtyMinutesStaysSeparate() = runBlocking {
        val cases = listOf(
            Triple("other pan", notificationBody.replace("1234", "5678"), 10 * 60_000L),
            Triple("other amount", notificationBody.replace("500", "600"), 10 * 60_000L),
            Triple("over 30 min", notificationBody, 31 * 60_000L),
        )
        for ((label, notifBody, offsetMs) in cases) {
            val state = FakeState()
            val ingestor = SmsIngestor(engine(), fakeDao(state))
            assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(bankSender, smsBody, t0).result, label)
            val result = ingestor.ingest(gmailSender, notifBody, t0 + offsetMs)
            assertEquals(IngestResult.TRANSACTION_NEW, result.result, label)
            assertEquals(2, state.transactions.size, label)
        }
        val creditState = FakeState()
        seedTx(creditState, bankSender, "Rs. 500 credited to A/c XX1234", t0, transactionType = "credit")
        val creditIngestor = SmsIngestor(engine(), fakeDao(creditState))
        val opposite = creditIngestor.ingest(gmailSender, notificationBody, t0 + 5 * 60_000L)
        assertEquals(IngestResult.TRANSACTION_NEW, opposite.result)
        assertEquals(2, creditState.transactions.size)
    }

    @Test
    fun smsArrivingAfterNotificationMarksNotificationRowAsDuplicate() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(gmailSender, notificationBody, t0).result)
        assertEquals(
            IngestResult.TRANSACTION_NEW,
            ingestor.ingest(bankSender, smsBody, t0 + 10 * 60_000L).result,
        )
        ingestor.reconcileLinks()

        val notification = state.transactions.single { it.sender == gmailSender }
        val sms = state.transactions.single { it.sender == bankSender }
        assertEquals(sms.id, notification.linkedTxnId)
        assertEquals(LinkKinds.DUPLICATE_NOTICE, notification.linkKind)
        assertNull(sms.linkedTxnId)
        assertNull(sms.linkKind)
    }

    @Test
    fun smsWithSameTextAsEarlierNotificationIsKeptAndNotificationBecomesDuplicate() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(gmailSender, smsBody, t0).result)
        assertEquals(
            IngestResult.TRANSACTION_NEW,
            ingestor.ingest(bankSender, smsBody, t0 + 60_000L).result,
        )
        ingestor.reconcileLinks()

        val notification = state.transactions.single { it.sender == gmailSender }
        val sms = state.transactions.single { it.sender == bankSender }
        assertEquals(sms.id, notification.linkedTxnId)
        assertEquals(LinkKinds.DUPLICATE_NOTICE, notification.linkKind)
        assertNull(sms.linkKind)
    }

    @Test
    fun privacyDropsNonMoneyNotificationTextWithoutStoringAnything() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        val cases = listOf(
            "Your order has been delivered",
            "123456 is your OTP. Do not share with anyone.",
            "Flat 50% off on your next order. Shop now for Rs. 500 cashback.",
        )
        for (body in cases) {
            val result = ingestor.ingest(gmailSender, body, t0)
            assertEquals(IngestResult.IGNORED, result.result, body)
        }
        assertTrue(state.transactions.isEmpty())
        assertTrue(state.reviews.isEmpty())
    }

    @Test
    fun gmailBankAlertParsesByContentToItsBankEntry() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(contentEngine(), fakeDao(state))
        val body = "Rs.1,234.50 has been debited from your HDFC Bank Account XX9999 on 05-Jan-27."
        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(gmailSender, body, t0).result)
        val row = state.transactions.single()
        assertEquals("HDFC Bank", row.entry)
        assertEquals(123_450L, row.amountPaise)
        assertEquals("9999", row.pan)
        assertEquals(gmailSender, row.sender)
        assertEquals("transaction", row.smsType)
    }

    @Test
    fun contentParsedNotificationStillDedupesAgainstExistingSms() = runBlocking {
        val state = FakeState()
        seedTx(
            state,
            bankSender,
            "Synthetic seeded SMS body",
            t0,
            amountPaise = 123_450L,
            pan = "9999",
        )
        val ingestor = SmsIngestor(contentEngine(), fakeDao(state))
        val body = "Rs.1,234.50 has been debited from your HDFC Bank Account XX9999 on 05-Jan-27."
        val result = ingestor.ingest(gmailSender, body, t0 + 10 * 60_000L)
        assertEquals(IngestResult.TRANSACTION_DUPLICATE, result.result)
        assertEquals(1, state.transactions.size)
    }

    @Test
    fun unknownBankDebitFallsBackToShareParserTransaction() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(contentEngine(), fakeDao(state))
        val body = "Rs 500 debited from A/c XX1111"
        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(gmailSender, body, t0).result)
        val row = state.transactions.single()
        assertEquals("Gmail", row.entry)
        assertEquals(50_000L, row.amountPaise)
        assertEquals("1111", row.pan)
        assertEquals("upi", row.transactionType)
        assertEquals(false, row.isIncome)
        assertEquals(SmsIngestor.PATTERN_UID_NOTIFICATION_TEXT, row.patternUid)
        assertEquals(gmailSender, row.sender)
        assertEquals("transaction", row.smsType)
        assertTrue(state.reviews.isEmpty())
    }

    @Test
    fun shareFallbackNotificationDedupesAgainstExistingSms() = runBlocking {
        val state = FakeState()
        seedTx(
            state,
            bankSender,
            "Synthetic seeded SMS body",
            t0,
            amountPaise = 50_000L,
            pan = "1111",
        )
        val ingestor = SmsIngestor(contentEngine(), fakeDao(state))
        val result = ingestor.ingest(gmailSender, "Rs 500 debited from A/c XX1111", t0 + 10 * 60_000L)
        assertEquals(IngestResult.TRANSACTION_DUPLICATE, result.result)
        assertEquals(1, state.transactions.size)
    }

    @Test
    fun promoEmailNamingBankIsDropped() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(contentEngine(), fakeDao(state))
        val body = "Get 10% cashback on HDFC cards"
        assertEquals(IngestResult.IGNORED, ingestor.ingest(gmailSender, body, t0).result)
        assertTrue(state.transactions.isEmpty())
        assertTrue(state.reviews.isEmpty())
    }

    @Test
    fun unparsedMoneyNotificationGoesToReviewOnceAndRepostIsIgnored() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        // Devanagari rupee is outside the share parser's amount patterns, so all three parsers fail.
        val moneyBody = "रु. 500 debited from A/c XX1234 on 05-Jan-27. Avl Bal रु. 1,500.00"
        val first = ingestor.ingest(gmailSender, moneyBody, t0)
        assertEquals(IngestResult.NEEDS_REVIEW_NEW, first.result)
        val row = state.reviews.single()
        assertEquals(gmailSender, row.sender)
        assertEquals(false, row.dismissed)

        val repost = ingestor.ingest(gmailSender, moneyBody, t0 + 2 * 60 * 60_000L)
        assertEquals(IngestResult.NEEDS_REVIEW_DUPLICATE, repost.result)
        assertEquals(1, state.reviews.size)
        assertTrue(state.transactions.isEmpty())
    }

    @Test
    fun mailPaymentWithSecurityFooterStaysReviewableWhileOtpIsIgnored() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        // Devanagari rupee makes the share fallback fail, so review triage decides.
        val footer = "रु. 500 debited from A/c XX1234. Do not share your OTP/PIN."
        assertEquals(IngestResult.NEEDS_REVIEW_NEW, ingestor.ingest(gmailSender, footer, t0).result)
        val review = state.reviews.single()
        assertEquals(false, review.dismissed)
        val otp = "123456 is your OTP for a payment of Rs 500"
        assertEquals(IngestResult.IGNORED, ingestor.ingest(gmailSender, otp, t0 + 60_000L).result)
        assertEquals(1, state.reviews.size)
        assertTrue(state.transactions.isEmpty())
    }

    @Test
    fun mailTitleEntryWinsOverBankNamedLaterInBody() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(mailEngine(), fakeDao(state))
        val body = "Dear Customer, INR 1,250.00 has been debited from your account ending 1234 " +
            "towards ICICI Bank charges on 05-01-2027."
        val result = ingestor.ingest(
            sender = gmailSender,
            rawBody = body,
            smsTimeMs = t0,
            notificationTitle = "HDFC Bank InstaAlerts",
        )
        assertEquals(IngestResult.TRANSACTION_NEW, result.result)
        val row = state.transactions.single()
        assertEquals("HDFC Bank", row.entry)
        assertEquals(125_000L, row.amountPaise)
        assertEquals("1234", row.pan)
        assertEquals("upi", row.transactionType)
        assertEquals(SmsIngestor.PATTERN_UID_NOTIFICATION_TEXT, row.patternUid)
    }

    @Test
    fun mailLast4LinksToKnownAccountWhenSenderIsUnmapped() = runBlocking {
        val state = FakeState()
        state.knownAccounts += KnownAccountPan(entry = "HDFC Bank", pan = "1234")
        val ingestor = SmsIngestor(mailEngine(), fakeDao(state))
        val body = "Dear Customer, INR 500.00 debited from your account ending 1234 towards ICICI Bank on 05-01-2027."
        val result = ingestor.ingest(
            sender = gmailSender,
            rawBody = body,
            smsTimeMs = t0,
            notificationTitle = "Alerts",
        )
        assertEquals(IngestResult.TRANSACTION_NEW, result.result)
        val row = state.transactions.single()
        assertEquals("HDFC Bank", row.entry)
        assertEquals("1234", row.pan)
        assertEquals("upi", row.transactionType)
        assertEquals(50_000L, row.amountPaise)
    }

    @Test
    fun sliceMailAlertsIngestFromAssembledNotifications() = runBlocking {
        val subjectA = "Your UPI debit transactions on 05-January-2027"
        val bodyA = "Hi SAMPLE USER,\n" +
            "₹146 debited from your slice account xx1234 via UPI.\n" +
            "Transaction date\t05-Jan-27\n" +
            "To\tSAMPLE PAYEE ONE\n" +
            "RRN\t000000000001"
        val subjectB = "₹10 spent on your credit card"
        val bodyB = "Hi SAMPLE USER,\n" +
            "₹10 spent on your slice credit card xx5678 via UPI.\n" +
            "Transaction date\t04-Jan-27\n" +
            "To\tSample Snacks Corner\n" +
            "RRN\t000000000002"

        val stateA = FakeState()
        val ingestorA = SmsIngestor(mailEngine(), fakeDao(stateA))
        val assembledA = PaymentNotificationText.assemble("slice", subjectA, subjectA + bodyA)
        assertEquals(
            IngestResult.TRANSACTION_NEW,
            ingestorA.ingest(gmailSender, assembledA, t0, notificationTitle = "slice").result,
        )
        val rowA = stateA.transactions.single()
        assertEquals("Slice", rowA.entry)
        assertEquals(14_600L, rowA.amountPaise)
        assertEquals("1234", rowA.pan)
        assertEquals("SAMPLE PAYEE ONE", rowA.pos)
        assertEquals(dateMs(2027, 1, 5), rowA.dateMs)
        assertEquals("000000000001", rowA.networkReferenceId)
        assertEquals("upi", rowA.transactionType)
        assertEquals(false, rowA.isIncome)
        assertEquals(gmailSender, rowA.sender)
        assertEquals(SmsIngestor.PATTERN_UID_NOTIFICATION_TEXT, rowA.patternUid)

        val stateB = FakeState()
        val ingestorB = SmsIngestor(mailEngine(), fakeDao(stateB))
        val assembledB = PaymentNotificationText.assemble("slice", subjectB, subjectB + bodyB)
        assertEquals(
            IngestResult.TRANSACTION_NEW,
            ingestorB.ingest(gmailSender, assembledB, t0, notificationTitle = "slice").result,
        )
        val rowB = stateB.transactions.single()
        assertEquals("Slice", rowB.entry)
        assertEquals(1_000L, rowB.amountPaise)
        assertEquals("5678", rowB.pan)
        assertEquals("Sample Snacks Corner", rowB.pos)
        assertEquals(dateMs(2027, 1, 4), rowB.dateMs)
        assertEquals("000000000002", rowB.networkReferenceId)
        assertEquals("credit_card", rowB.transactionType)
        assertEquals(false, rowB.isIncome)
        assertEquals(gmailSender, rowB.sender)
    }

    @Test
    fun mailOtpPromoStatementAndBalanceOnlyNotificationsAreIgnored() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(mailEngine(), fakeDao(state))
        val cases = listOf(
            "HDFC Bank InstaAlerts" to
                "Dear Customer, 123456 is your OTP for a transaction of INR 1,234.00 on your HDFC Bank card. " +
                "Do not share it with anyone.",
            "HDFC Bank InstaAlerts" to
                "Dear Customer, Get 10% cashback on HDFC Bank credit cards. Shop now for INR 500.",
            "HDFC Bank InstaAlerts" to
                "Dear Customer, Your HDFC Bank credit card statement has been generated. " +
                "Total Amount Due: INR 5,000.00.",
            "slice" to "Dear Customer, Available Balance: INR 10,000.00 as on 05-01-2027.",
        )
        for ((title, body) in cases) {
            val result = ingestor.ingest(gmailSender, body, t0, notificationTitle = title)
            assertEquals(IngestResult.IGNORED, result.result, body)
        }
        assertTrue(state.transactions.isEmpty())
        assertTrue(state.reviews.isEmpty())
    }

    @Test
    fun failedStatementMandateFutureAndEmiConversionMailsAreIgnoredNotReview() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        val cases = listOf(
            "UPI payment of INR 1,999 to VPA x has failed. If the amount is debited, it will be refunded.",
            "Your SBI Card statement is ready. You have spent Rs 12,000 this month.",
            "Your SBI Card e-statement (01-11-2026 to 30-11-2026) is ready. You have spent Rs 12,000 this month.",
            "Standing instruction set up for Rs 5,000 from A/c XX1234.",
            "Your EMI of Rs 1,000 will be debited on 05-01-2027.",
            "Convert your purchase of Rs 10,000 at SampleMart into easy EMIs of Rs 1,000.",
        )
        for (body in cases) {
            val result = ingestor.ingest(gmailSender, body, t0)
            assertEquals(IngestResult.IGNORED, result.result, body)
        }
        assertTrue(state.transactions.isEmpty())
        assertTrue(state.reviews.isEmpty())
    }

    @Test
    fun estatementRecentTransactionStillIngests() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        val body = "Your e-statement (01-11-2026 to 30-11-2026) is ready. " +
            "Recent transaction: Rs 340 spent at SampleSnacks on 28-11-2026 on your credit card ending 1234."
        val result = ingestor.ingest(gmailSender, body, t0)
        assertEquals(IngestResult.TRANSACTION_NEW, result.result)
        val row = state.transactions.single()
        assertEquals(34_000L, row.amountPaise)
        assertEquals("SampleSnacks", row.pos)
        assertEquals("credit_card", row.transactionType)
        assertEquals(dateMs(2026, 11, 28), row.dateMs)
        assertTrue(state.reviews.isEmpty())
    }

    @Test
    fun sameAppNotificationsWithDifferentPayeesWithinThirtyMinutesStayTwo() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(payeeEngine(), fakeDao(state))
        assertEquals(
            IngestResult.TRANSACTION_NEW,
            ingestor.ingest(paySender, "Rs 500 paid to Shop Alpha from A/c XX1234", t0).result,
        )
        assertEquals(
            IngestResult.TRANSACTION_NEW,
            ingestor.ingest(paySender, "Rs 500 paid to Shop Beta from A/c XX1234", t0 + 10 * 60_000L).result,
        )
        assertEquals(2, state.transactions.size)
        assertEquals(listOf("Shop Alpha", "Shop Beta"), state.transactions.map { it.pos })
    }

    @Test
    fun identicalNotificationDaysLaterIsNewButOldPostTimeRepostIsIgnored() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(payeeEngine(), fakeDao(state))
        val body = "Rs 500 paid to Shop Alpha from A/c XX1234"
        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(paySender, body, t0).result)
        val reconnect = ingestor.ingest(paySender, body, t0)
        assertEquals(IngestResult.TRANSACTION_DUPLICATE, reconnect.result)
        val threeHoursLater = ingestor.ingest(paySender, body, t0 + 3 * 60 * 60_000L)
        assertEquals(IngestResult.TRANSACTION_NEW, threeHoursLater.result)
        val daysLater = ingestor.ingest(paySender, body, t0 + 3 * 24 * 60 * 60_000L)
        assertEquals(IngestResult.TRANSACTION_NEW, daysLater.result)
        assertEquals(3, state.transactions.size)
    }

    @Test
    fun twoTeaSmsWithoutReferencesTenMinutesApartBothStay() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(payeeEngineForSms(), fakeDao(state))
        val body = "Rs 20 paid to Sample Tea Stall from A/c XX1234"
        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(bankSender, body, t0).result)
        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest(bankSender, body, t0 + 10 * 60_000L).result)
        assertEquals(2, state.transactions.size)
    }

    private fun payeeEngineForSms(): RulesEngine {
        val pattern = RulePattern(
            regex = """Rs\.?\s*([\d,]+)\s+paid to ([A-Za-z0-9 ]+?) from A/c XX(\d{4})""",
            accountType = "bank",
            patternUid = "990302",
            sortUid = "1",
            smsType = "transaction",
            dataFields = DataFields(
                transactionType = "upi",
                transactionCategory = "debit",
                amount = GroupRef(1),
                pan = PanField(groupId = 3),
                pos = PosField(groupId = 2),
            ),
        )
        val entry = SenderEntry(
            fullName = "Sample Bank",
            name = "Sample",
            senderUid = "sample-sms-payee",
            senders = listOf(bankSender),
            patterns = listOf(pattern),
        )
        return RulesEngine(RulesConfig("zzz_never_match", 0, "1", listOf(entry)))
    }

    @Test
    fun smsRowParsesExactlyAsBeforeEvenWhenATitleIsSupplied() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(engine(), fakeDao(state))
        val result = ingestor.ingest(
            sender = bankSender,
            rawBody = smsBody,
            smsTimeMs = t0,
            notificationTitle = "HDFC Bank InstaAlerts",
        )
        assertEquals(IngestResult.TRANSACTION_NEW, result.result)
        val row = state.transactions.single()
        assertEquals("Sample Bank", row.entry)
        assertEquals(bankSender, row.sender)
        assertEquals(50_000L, row.amountPaise)
        assertEquals("1234", row.pan)
        assertEquals("Sample Merchant", row.pos)
        assertEquals("upi", row.transactionType)
        assertEquals("debit", row.transactionCategory)
        assertEquals("990102", row.patternUid)
        assertEquals("transaction", row.smsType)
        assertEquals(false, row.isIncome)
    }
}
