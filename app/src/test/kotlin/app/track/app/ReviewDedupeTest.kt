package app.track.app

import app.track.core.parser.Categories
import app.track.core.parser.DataFields
import app.track.core.parser.GroupRef
import app.track.core.parser.LinkKinds
import app.track.core.parser.LinkProposal
import app.track.core.parser.PosField
import app.track.core.parser.RulePattern
import app.track.core.parser.RulesConfig
import app.track.core.parser.RulesEngine
import app.track.core.parser.SenderEntry
import app.track.core.parser.SmsDedupe
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReviewDedupeTest {

    private val t0 = 1_797_000_000_000L
    private val neutralBody = "Rs. 500 credited to your account from a customer"
    private val refBody = "Rs. 500 credited to your account. UPI Ref:123456789012"
    private val promoBody = "Personal Loan offer: get a Sample Bank personal loan of Rs. 50,000 disbursed instantly. Avail at https://bank.example/loan. T&C apply."
    private val dueBody = "Payment of INR 1,234 for Sample Bank Credit Card no. XX0000 is due on 05-Jan-27 with minimum amount due of INR 100. Ignore if paid."

    private class FakeState {
        val reviews = ArrayList<NeedsReviewEntity>()
        val transactions = ArrayList<TransactionEntity>()
        val billMarkers = ArrayList<BillAlertPaidEntity>()
        var nextReviewId = 1L
        var nextTxId = 1L
        var nextMarkerId = 1L
    }

    private fun insertReviewRow(
        state: FakeState,
        sender: String,
        body: String,
        smsTimeMs: Long,
        fingerprint: String,
        bodyHash: String? = SmsDedupe.bodyHash(body),
        dismissed: Boolean = false,
        dismissedReason: String? = null,
    ): NeedsReviewEntity {
        val id = state.nextReviewId++
        val row = NeedsReviewEntity(
            id = id,
            smsFingerprint = fingerprint,
            bodyHash = bodyHash,
            sender = sender,
            body = body,
            reason = "no_sender_rule",
            smsTimeMs = smsTimeMs,
            dismissed = dismissed,
            dismissedReason = dismissedReason,
        )
        state.reviews += row
        return row
    }

    private fun insertTxRow(
        state: FakeState,
        sender: String,
        body: String,
        smsTimeMs: Long,
        fingerprint: String,
        patternUid: String = "930010",
        bodyHash: String? = SmsDedupe.bodyHash(body),
        linkedTxnId: Long? = null,
        linkKind: String? = null,
        linkLockedByUser: Boolean = false,
        category: String? = null,
        categoryLockedByUser: Boolean = false,
        note: String? = null,
        isIncome: Boolean = false,
        excludeFromExpense: Boolean = false,
        dateMs: Long = smsTimeMs,
        dateLockedByUser: Boolean = false,
        donated: Boolean = false,
    ): TransactionEntity {
        val id = state.nextTxId++
        val row = TransactionEntity(
            id = id,
            smsFingerprint = fingerprint,
            bodyHash = bodyHash,
            sender = sender,
            body = body,
            amountPaise = 50_000,
            dateMs = dateMs,
            smsTimeMs = smsTimeMs,
            pos = "Sample Store",
            transactionType = "upi",
            transactionCategory = "debit",
            patternUid = patternUid,
            entry = "Sample Bank",
            linkedTxnId = linkedTxnId,
            linkKind = linkKind,
            linkLockedByUser = linkLockedByUser,
            isIncome = isIncome,
            excludeFromExpense = excludeFromExpense,
            category = category,
            categoryLockedByUser = categoryLockedByUser,
            note = note,
            donated = donated,
            dateLockedByUser = dateLockedByUser,
        )
        state.transactions += row
        return row
    }

    private fun fakeDao(state: FakeState): TrackDao {
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            val a = args ?: emptyArray()
            when (method.name) {
                "insertNeedsReview" -> {
                    val item = a[0] as NeedsReviewEntity
                    if (state.reviews.any { it.smsFingerprint == item.smsFingerprint }) {
                        -1L
                    } else {
                        val stored = item.copy(id = state.nextReviewId++)
                        state.reviews += stored
                        stored.id
                    }
                }
                "insertTransaction" -> {
                    val item = a[0] as TransactionEntity
                    if (state.transactions.any { it.smsFingerprint == item.smsFingerprint }) {
                        -1L
                    } else {
                        val id = if (item.id != 0L) item.id else state.nextTxId++
                        val stored = item.copy(id = id)
                        state.transactions += stored
                        stored.id
                    }
                }
                "reviewByBodyHash" -> state.reviews.filter { it.bodyHash == a[0] }
                "transactionsByBodyHash" -> state.transactions.filter { it.bodyHash == a[0] }
                "pendingReviewOnce" -> state.reviews.filter { !it.dismissed }.sortedByDescending { it.smsTimeMs }
                "allReviewOnce" -> state.reviews.sortedWith(compareBy({ it.smsTimeMs }, { it.id }))
                "allTransactionsOnce" -> state.transactions.sortedWith(compareBy({ it.dateMs }, { it.smsTimeMs }))
                "matchSuggestionsOnce" -> emptyList<MatchSuggestionEntity>()
                "markReviewParsed" -> {
                    val fp = a[0] as String
                    for (i in state.reviews.indices) {
                        if (state.reviews[i].smsFingerprint == fp) {
                            state.reviews[i] = state.reviews[i].copy(dismissed = true, dismissedReason = "parsed")
                        }
                    }
                    Unit
                }
                "markReviewParsedBatch" -> {
                    val fps = (a[0] as List<*>).map { it as String }.toSet()
                    for (i in state.reviews.indices) {
                        if (state.reviews[i].smsFingerprint in fps) {
                            state.reviews[i] = state.reviews[i].copy(dismissed = true, dismissedReason = "parsed")
                        }
                    }
                    Unit
                }
                "dismissReview" -> {
                    val id = a[0] as Long
                    val reason = a[1] as String
                    for (i in state.reviews.indices) {
                        if (state.reviews[i].id == id) {
                            state.reviews[i] = state.reviews[i].copy(dismissed = true, dismissedReason = reason)
                        }
                    }
                    Unit
                }
                "dismissReviewBatch" -> {
                    val ids = (a[0] as List<*>).map { it as Long }.toSet()
                    val reason = a[1] as String
                    for (i in state.reviews.indices) {
                        if (state.reviews[i].id in ids) {
                            state.reviews[i] = state.reviews[i].copy(dismissed = true, dismissedReason = reason)
                        }
                    }
                    Unit
                }
                "restoreReview" -> {
                    val id = a[0] as Long
                    for (i in state.reviews.indices) {
                        if (state.reviews[i].id == id) {
                            state.reviews[i] = state.reviews[i].copy(dismissed = false, dismissedReason = null)
                        }
                    }
                    Unit
                }
                "reviewRowsMissingBodyHash" -> state.reviews.filter { it.bodyHash == null }
                    .map { BodyHashRow(it.id, it.body) }
                "transactionRowsMissingBodyHash" -> state.transactions.filter { it.bodyHash == null }
                    .map { BodyHashRow(it.id, it.body) }
                "backfillReviewBodyHash" -> {
                    val id = a[0] as Long
                    val hash = a[1] as String
                    for (i in state.reviews.indices) {
                        if (state.reviews[i].id == id && state.reviews[i].bodyHash == null) {
                            state.reviews[i] = state.reviews[i].copy(bodyHash = hash)
                        }
                    }
                    Unit
                }
                "backfillTransactionBodyHash" -> {
                    val id = a[0] as Long
                    val hash = a[1] as String
                    for (i in state.transactions.indices) {
                        if (state.transactions[i].id == id && state.transactions[i].bodyHash == null) {
                            state.transactions[i] = state.transactions[i].copy(bodyHash = hash)
                        }
                    }
                    Unit
                }
                "transactionByFingerprint" -> state.transactions.firstOrNull { it.smsFingerprint == a[0] }
                "allMerchantBehaviors" -> emptyList<MerchantBehaviorEntity>()
                "knownAccountPans" -> emptyList<KnownAccountPan>()
                "merchantBehavior" -> null
                "selfTransferNames" -> emptyList<String>()
                "applyLinks" -> {
                    for (p in (a[0] as List<*>).map { it as LinkProposal }) {
                        for (i in state.transactions.indices) {
                            val tx = state.transactions[i]
                            if (tx.id == p.sourceId && !tx.linkLockedByUser) {
                                state.transactions[i] = tx.copy(linkedTxnId = p.targetId, linkKind = p.kind)
                            }
                            if (p.kind == LinkKinds.SELF_TRANSFER && tx.id == p.targetId && !tx.linkLockedByUser) {
                                state.transactions[i] = tx.copy(linkedTxnId = p.sourceId, linkKind = p.kind)
                            }
                        }
                    }
                    Unit
                }
                "setCategoryAuto" -> {
                    val ids = (a[0] as List<*>).map { it as Long }.toSet()
                    val category = a[1] as String?
                    for (i in state.transactions.indices) {
                        val tx = state.transactions[i]
                        if (tx.id in ids && !tx.categoryLockedByUser) {
                            state.transactions[i] = tx.copy(category = category)
                        }
                    }
                    Unit
                }
                "backfillV2Metadata", "upgradeManualFromRule", "learnMerchantBehavior",
                "updateManualEntry", "repairEmergencyFundLabels", "clearSelfTransferLinks",
                "clearStatementLinks", "clearLearnedSelfTransfer" -> Unit
                "updateTransactionSurvivor" -> {
                    val id = a[0] as Long
                    val category = a[1] as String?
                    val categoryLocked = a[2] as Boolean
                    val note = a[3] as String?
                    val isIncome = a[4] as Boolean
                    val exclude = a[5] as Boolean
                    val dateMs = a[6] as Long
                    val dateLocked = a[7] as Boolean
                    val donated = a[8] as Boolean
                    val linkedTxnId = a[9] as Long?
                    val linkKind = a[10] as String?
                    val linkLocked = a[11] as Boolean
                    for (i in state.transactions.indices) {
                        val tx = state.transactions[i]
                        if (tx.id == id && tx.patternUid != "manual") {
                            state.transactions[i] = tx.copy(
                                category = category,
                                categoryLockedByUser = categoryLocked,
                                note = note,
                                isIncome = isIncome,
                                excludeFromExpense = exclude,
                                dateMs = dateMs,
                                dateLockedByUser = dateLocked,
                                donated = donated,
                                linkedTxnId = linkedTxnId,
                                linkKind = linkKind,
                                linkLockedByUser = linkLocked,
                            )
                        }
                    }
                    Unit
                }
                "remapLinksPointingTo" -> {
                    val oldId = a[0] as Long
                    val newId = a[1] as Long
                    for (i in state.transactions.indices) {
                        val tx = state.transactions[i]
                        if (tx.linkedTxnId == oldId) {
                            state.transactions[i] = if (tx.id == newId) {
                                tx.copy(linkedTxnId = null, linkKind = null, linkLockedByUser = false)
                            } else {
                                tx.copy(linkedTxnId = newId)
                            }
                        }
                    }
                    Unit
                }
                "clearSelfLinks" -> {
                    for (i in state.transactions.indices) {
                        val tx = state.transactions[i]
                        if (tx.linkedTxnId == tx.id) {
                            state.transactions[i] = tx.copy(linkedTxnId = null, linkKind = null, linkLockedByUser = false)
                        }
                    }
                    Unit
                }
                "remapBillAlertPaid" -> {
                    val oldId = a[0] as Long
                    val newId = a[1] as Long
                    val updated = ArrayList<BillAlertPaidEntity>()
                    for (marker in state.billMarkers) {
                        if (marker.sourceType == "transaction" && marker.sourceId == oldId) {
                            if (updated.none { it.sourceType == marker.sourceType && it.sourceId == newId } &&
                                state.billMarkers.none { it !== marker && it.sourceType == marker.sourceType && it.sourceId == newId }
                            ) {
                                updated += marker.copy(sourceId = newId)
                            }
                        } else {
                            updated += marker
                        }
                    }
                    state.billMarkers.clear()
                    state.billMarkers += updated
                    Unit
                }
                "deleteDuplicateTransaction" -> {
                    val id = a[0] as Long
                    state.transactions.removeAll { it.id == id && it.patternUid != "manual" }
                    Unit
                }
                "resolveReviewToTransaction" -> {
                    val reviewId = a[0] as Long
                    val tx = a[1] as TransactionEntity
                    val stored = tx.copy(id = state.nextTxId++, dateLockedByUser = true)
                    state.transactions += stored
                    for (i in state.reviews.indices) {
                        if (state.reviews[i].id == reviewId) {
                            state.reviews[i] = state.reviews[i].copy(dismissed = true, dismissedReason = "resolved")
                        }
                    }
                    Unit
                }
                else -> throw UnsupportedOperationException("Unexpected DAO call: ${method.name}")
            }
        }
        return Proxy.newProxyInstance(
            TrackDao::class.java.classLoader,
            arrayOf(TrackDao::class.java),
            handler,
        ) as TrackDao
    }

    private fun emptyEngine() = RulesEngine(RulesConfig("zzz_never_match", 0, "0", emptyList()))

    private fun sampleBankEngine(): RulesEngine {
        val pattern = RulePattern(
            regex = """Rs\.?\s*([\d,]+)\s+debited from A/c XX\d{4} on \d{2}-[A-Za-z]{3}-\d{2} at \d{2}:\d{2}:\d{2}\. Avl Bal Rs\.? [\d,.]+""",
            accountType = "bank",
            patternUid = "990001",
            sortUid = "1",
            smsType = "transaction",
            dataFields = DataFields(
                transactionType = "upi",
                transactionCategory = "debit",
                amount = GroupRef(1),
                pos = PosField(value = "Sample Store"),
            ),
        )
        val entry = SenderEntry(
            fullName = "Sample Bank",
            name = "Sample",
            senderUid = "sample",
            senders = listOf("AD-SAMPLEBK-S", "AX-SAMPLEBK-S"),
            patterns = listOf(pattern),
        )
        return RulesEngine(RulesConfig("zzz_never_match", 0, "1", listOf(entry)))
    }

    @Test
    fun ingestionCollapsesRouteDuplicatesButKeepsSeparateEqualEvents() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))

        val first = ingestor.ingest("AD-SHOPXX-S", neutralBody, t0)
        assertEquals(IngestResult.NEEDS_REVIEW_NEW, first.result)
        val routeDup = ingestor.ingest("AX-SHOPXX-S", neutralBody, t0 + 5 * 60_000L)
        assertEquals(IngestResult.NEEDS_REVIEW_DUPLICATE, routeDup.result)
        assertEquals(1, state.reviews.size)

        // Same sender, identical token-less body hours apart can be a second real event.
        val later = ingestor.ingest("AD-SHOPXX-S", neutralBody, t0 + 3 * 60 * 60_000L)
        assertEquals(IngestResult.NEEDS_REVIEW_NEW, later.result)
        assertEquals(2, state.reviews.filter { !it.dismissed }.size)

        // Same sender with the same UPI reference is the same event even hours apart.
        val refFirst = ingestor.ingest("AD-SHOPXX-S", refBody, t0)
        assertEquals(IngestResult.NEEDS_REVIEW_NEW, refFirst.result)
        val refDup = ingestor.ingest("AD-SHOPXX-S", refBody, t0 + 2 * 60 * 60_000L)
        assertEquals(IngestResult.NEEDS_REVIEW_DUPLICATE, refDup.result)
    }

    @Test
    fun ingestionDedupesPhonePeTxnIdAcrossWordingAndSkipsLedgerDuplicates() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        val oldWording = "Rs 116 received from Customer A on Nov 27 2025, 11:4 AM for T0000000000000000000001 via PhonePe."
        val newWording = "You've received Rs.116 from Customer A via PhonePe for txn T0000000000000000000001. Download PhonePe Business App: https://phone.pe/PHONEPE/ppb"
        assertEquals(IngestResult.NEEDS_REVIEW_NEW, ingestor.ingest("CP-PHONPE-S", oldWording, t0).result)
        assertEquals(IngestResult.NEEDS_REVIEW_DUPLICATE, ingestor.ingest("AX-PHONPE-S", newWording, t0 + 60_000L).result)
        assertEquals(1, state.reviews.size)

        // Ledger already holds this event; the same SMS routed through another sender must not reach review.
        insertTxRow(state, "AD-BANKXX-S", neutralBody, t0, fingerprint = "seed-ledger-event", bodyHash = SmsDedupe.bodyHash(neutralBody))
        val ledgerDup = ingestor.ingest("ZX-SHOPXX-S", neutralBody, t0 + 5 * 60_000L)
        assertEquals(IngestResult.NEEDS_REVIEW_DUPLICATE, ledgerDup.result)
        assertEquals(1, state.reviews.size)
    }

    @Test
    fun ingestionParsedTransactionDedupesAcrossRoutesAndMinutes() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(sampleBankEngine(), fakeDao(state))
        val body = "Rs. 500 debited from A/c XX1234 on 05-Jan-27 at 10:00:00. Avl Bal Rs. 1,500.00"
        assertEquals(IngestResult.TRANSACTION_NEW, ingestor.ingest("AD-SAMPLEBK-S", body, t0).result)
        assertEquals(IngestResult.TRANSACTION_DUPLICATE, ingestor.ingest("AX-SAMPLEBK-S", body, t0 + 2 * 60_000L).result)
        assertEquals(1, state.transactions.size)
        assertTrue(state.transactions.single().bodyHash != null)
    }

    @Test
    fun ingestionAutoDismissesWithTriageReason() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        val result = ingestor.ingest("AD-SAMPLE-S", promoBody, t0)
        assertEquals(IngestResult.NEEDS_REVIEW_NEW, result.result)
        val row = state.reviews.single()
        assertTrue(row.dismissed)
        assertEquals("promo", row.dismissedReason)
    }

    @Test
    fun cleanupBackfillsDedupesReviewAndLedgerAndIsIdempotent() = runBlocking {
        val state = FakeState()
        insertReviewRow(state, "AD-SHOPXX-S", refBody, t0, "r1", bodyHash = null)
        insertReviewRow(state, "AD-SHOPXX-S", refBody, t0 + 2 * 60 * 60_000L, "r2", bodyHash = null)
        val separate = insertReviewRow(state, "AD-SHOPXX-S", neutralBody, t0 + 60_000L, "r3", bodyHash = null)
        val promo = insertReviewRow(state, "AD-SAMPLE-S", promoBody, t0, "r4", bodyHash = null)
        val due = insertReviewRow(state, "AD-SAMPLE-S", dueBody, t0, "r5", bodyHash = null)
        val otp = insertReviewRow(state, "AD-SAMPLE-S", "123456 is your OTP to login. Do not share with anyone.", t0, "r6", bodyHash = null)

        val settlementBody = "INR 2,141.00 credited to A/c no. XX0000 on 03-11-26 at 03:01:48 IST. Info - IFT/PB0000012345/PHONEPE/F. Chk Bal https://bank.example/bal"
        val txKeep = insertTxRow(state, "AD-AXISBK-S", settlementBody, t0, "tx1", bodyHash = null)
        val txDrop = insertTxRow(state, "AD-AXISBK-S", settlementBody, t0 + 3 * 60_000L, "tx2", bodyHash = null)
        val txLinkedChild = insertTxRow(
            state,
            "AD-AXISBK-S",
            "Total amt of Rs. 2,141.00 is due by 03/12/26 on Sample Bank Credit Card 0000.",
            t0 + 4 * 60_000L,
            "tx3",
            bodyHash = null,
            linkedTxnId = txDrop.id,
            linkKind = "duplicate_notice",
        )
        val txLockedChild = insertTxRow(
            state,
            "AD-AXISBK-S",
            "Locked sync notice for Sample Card.",
            t0 + 5 * 60_000L,
            "tx4",
            bodyHash = null,
            linkedTxnId = txDrop.id,
            linkKind = "duplicate_notice",
            linkLockedByUser = false,
        )
        val manual = insertTxRow(
            state,
            "Manual",
            settlementBody,
            t0,
            "manual-1",
            patternUid = "manual",
            bodyHash = null,
        )
        state.billMarkers += BillAlertPaidEntity(
            id = state.nextMarkerId++,
            sourceType = "transaction",
            sourceId = txDrop.id,
            paidAtMs = 1234L,
        )

        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        val changed = ingestor.dismissNonTransactions()
        assertEquals(3, changed)

        // Legacy rows received content hashes.
        assertTrue(state.reviews.all { it.bodyHash != null })
        assertTrue(state.transactions.all { it.bodyHash != null })
        assertTrue(state.reviews.single { it.id == separate.id }.dismissed.not())
        assertTrue(state.reviews.single { it.id == due.id }.dismissed.not())
        assertEquals("duplicate", state.reviews.single { it.id == 2L }.dismissedReason)
        assertEquals("promo", state.reviews.single { it.id == promo.id }.dismissedReason)
        assertEquals("auto", state.reviews.single { it.id == otp.id }.dismissedReason)

        // Duplicate ledger row removed; manual row kept; incoming links remapped to the survivor; marker remapped.
        assertNotNull(state.transactions.firstOrNull { it.id == txKeep.id })
        assertNull(state.transactions.firstOrNull { it.id == txDrop.id })
        assertNotNull(state.transactions.firstOrNull { it.id == manual.id })
        val child = state.transactions.single { it.id == txLinkedChild.id }
        assertEquals(txKeep.id, child.linkedTxnId)
        assertEquals("duplicate_notice", child.linkKind)
        val secondChild = state.transactions.single { it.id == txLockedChild.id }
        assertEquals(txKeep.id, secondChild.linkedTxnId)
        assertEquals("duplicate_notice", secondChild.linkKind)
        assertEquals(txKeep.id, state.billMarkers.single().sourceId)

        // Idempotent second pass changes nothing.
        val snapshot = state.reviews.toList()
        val txSnapshot = state.transactions.toList()
        assertEquals(0, ingestor.dismissNonTransactions())
        assertEquals(snapshot, state.reviews)
        assertEquals(txSnapshot, state.transactions)
    }

    @Test
    fun cleanupMergesUserEditsIntoSurvivorWithoutOverwritingLocks() = runBlocking {
        val state = FakeState()
        val body = "INR 1,000.00 credited to A/c no. XX0000 on 01-01-26 at 10:00:00 IST. Info - IFT/PB0000000001/PHONEPE/F. Chk Bal https://bank.example/bal"
        val survivor = insertTxRow(
            state,
            "AD-AXISBK-S",
            body,
            t0,
            "tx-early",
            category = "Dining",
            categoryLockedByUser = true,
            note = "Keep this note",
            dateMs = t0,
            dateLockedByUser = false,
        )
        val duplicate = insertTxRow(
            state,
            "AD-AXISBK-S",
            body,
            t0 + 3 * 60_000L,
            "tx-late",
            category = "Shopping",
            isIncome = true,
            excludeFromExpense = true,
            donated = true,
            dateMs = t0 - 86_400_000L,
            dateLockedByUser = true,
        )
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        ingestor.dismissNonTransactions()

        assertNull(state.transactions.firstOrNull { it.id == duplicate.id })
        val kept = state.transactions.single { it.id == survivor.id }
        assertEquals("Dining", kept.category)
        assertTrue(kept.categoryLockedByUser)
        assertEquals("Keep this note", kept.note)
        assertTrue(kept.isIncome)
        assertTrue(kept.excludeFromExpense)
        assertTrue(kept.donated)
        assertTrue(kept.dateLockedByUser)
        assertEquals(t0 - 86_400_000L, kept.dateMs)
    }

    @Test
    fun cleanupNeverMergesSmsIntoNotificationRowWithSameText() = runBlocking {
        val state = FakeState()
        val body = "INR 1,000.00 debited from A/c no. XX0000 on 01-01-26 at 10:00:00 IST. Info - UPI/sample@upi. Chk Bal https://bank.example/bal"
        val notification = insertTxRow(state, "NOTIF-com.google.android.gm", body, t0, "tx-notif")
        val sms = insertTxRow(state, "AD-AXISBK-S", body, t0 + 60_000L, "tx-sms")
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        ingestor.dismissNonTransactions()

        assertTrue(state.transactions.any { it.id == sms.id })
        assertTrue(state.transactions.any { it.id == notification.id })
    }

    @Test
    fun cleanupKeepsRowWithMostUserStateAsSurvivor() = runBlocking {
        val state = FakeState()
        val body = "INR 1,000.00 credited to A/c no. XX0000 on 01-01-26 at 10:00:00 IST. Info - IFT/PB0000000002/PHONEPE/F. Chk Bal https://bank.example/bal"
        val plain = insertTxRow(state, "AD-AXISBK-S", body, t0, "tx-early")
        val edited = insertTxRow(
            state,
            "AD-AXISBK-S",
            body,
            t0 + 3 * 60_000L,
            "tx-late",
            category = "Groceries",
            categoryLockedByUser = true,
            note = "Edited note",
            isIncome = true,
            dateMs = t0 - 1_000L,
            dateLockedByUser = true,
        )
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        ingestor.dismissNonTransactions()

        assertNull(state.transactions.firstOrNull { it.id == plain.id })
        val kept = state.transactions.single { it.id == edited.id }
        assertEquals("Groceries", kept.category)
        assertTrue(kept.categoryLockedByUser)
        assertEquals("Edited note", kept.note)
        assertTrue(kept.isIncome)
        assertTrue(kept.dateLockedByUser)
        assertEquals(t0 - 1_000L, kept.dateMs)
    }

    @Test
    fun cleanupRemapsLinksPointingToDuplicateAndAvoidsSelfLink() = runBlocking {
        val state = FakeState()
        val body = "INR 1,000.00 credited to A/c no. XX0000 on 01-01-26 at 10:00:00 IST. Info - IFT/PB0000000003/PHONEPE/F. Chk Bal https://bank.example/bal"
        val drop = insertTxRow(state, "AD-AXISBK-S", body, t0, "tx-drop")
        // The survivor is the row with user/rule link state, even though it arrived later.
        val keeper = insertTxRow(
            state,
            "AD-AXISBK-S",
            body,
            t0 + 3 * 60_000L,
            "tx-keeper",
            linkedTxnId = drop.id,
            linkKind = "duplicate_notice",
        )
        val other = insertTxRow(
            state,
            "AD-AXISBK-S",
            "AutoPay alert for Sample Card ending 0001 due on 05-Jan-27.",
            t0 + 4 * 60_000L,
            "tx-other",
            linkedTxnId = drop.id,
            linkKind = "autopay_alert",
            linkLockedByUser = true,
        )
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        ingestor.dismissNonTransactions()

        assertNull(state.transactions.firstOrNull { it.id == drop.id })
        val survived = state.transactions.single { it.id == keeper.id }
        // Remapping the survivor's own link to itself is avoided by clearing it.
        assertNull(survived.linkedTxnId)
        assertNull(survived.linkKind)
        assertFalse(survived.linkLockedByUser)
        val otherAfter = state.transactions.single { it.id == other.id }
        assertEquals(keeper.id, otherAfter.linkedTxnId)
        assertEquals("autopay_alert", otherAfter.linkKind)
        assertTrue(otherAfter.linkLockedByUser)
    }

    @Test
    fun cleanupCarriesDuplicateLinkOntoUnlinkedSurvivor() = runBlocking {
        val state = FakeState()
        val body = "INR 1,000.00 credited to A/c no. XX0000 on 01-01-26 at 10:00:00 IST. Info - IFT/PB0000000004/PHONEPE/F. Chk Bal https://bank.example/bal"
        val target = insertTxRow(
            state,
            "AD-AXISBK-S",
            "Separate transfer notice for Sample Card ending 0002.",
            t0 - 60_000L,
            "tx-target",
        )
        val survivor = insertTxRow(
            state,
            "AD-AXISBK-S",
            body,
            t0,
            "tx-survivor",
            category = "Dining",
            categoryLockedByUser = true,
            note = "Keep",
        )
        val linkedDuplicate = insertTxRow(
            state,
            "AD-AXISBK-S",
            body,
            t0 + 3 * 60_000L,
            "tx-linked-duplicate",
            linkedTxnId = target.id,
            linkKind = "self_transfer",
            linkLockedByUser = true,
        )
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        ingestor.dismissNonTransactions()

        assertNull(state.transactions.firstOrNull { it.id == linkedDuplicate.id })
        assertNotNull(state.transactions.firstOrNull { it.id == target.id })
        val kept = state.transactions.single { it.id == survivor.id }
        assertEquals(target.id, kept.linkedTxnId)
        assertEquals("self_transfer", kept.linkKind)
        assertTrue(kept.linkLockedByUser)
        assertEquals("Dining", kept.category)
        assertTrue(kept.categoryLockedByUser)
        assertEquals("Keep", kept.note)
    }

    @Test
    fun resolvingReviewThatDuplicatesLedgerIsDismissedNotDoubleBooked() = runBlocking {
        val state = FakeState()
        val body = "Rs. 700 credited to your account from a customer"
        val review = insertReviewRow(state, "AD-SHOPXX-S", body, t0, "r1")
        insertTxRow(state, "AD-BANKXX-S", body, t0 + 60_000L, "seed-tx", bodyHash = SmsDedupe.bodyHash(body))
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        val candidate = TransactionEntity(
            smsFingerprint = review.smsFingerprint,
            sender = review.sender,
            body = review.body,
            amountPaise = 70_000,
            dateMs = t0,
            smsTimeMs = t0,
            pos = "Sample Store",
            transactionType = "upi",
            transactionCategory = "debit",
            patternUid = "manual",
            entry = "Sample Bank",
        )
        ingestor.resolveReview(review.id, candidate)
        assertEquals(1, state.transactions.size)
        assertEquals("duplicate", state.reviews.single().dismissedReason)
    }

    @Test
    fun cleanupIngestsPendingReviewRowThatNowParses() = runBlocking {
        val state = FakeState()
        val body = "Rs. 500 debited from A/c XX1234 on 05-Jan-27 at 10:00:00. Avl Bal Rs. 1,500.00"
        val review = insertReviewRow(state, "AD-SAMPLEBK-S", body, t0, "r-parsed")
        val ingestor = SmsIngestor(sampleBankEngine(), fakeDao(state))
        val changed = ingestor.dismissNonTransactions()

        assertEquals(1, changed)
        val tx = state.transactions.single()
        assertEquals("r-parsed", tx.smsFingerprint)
        assertEquals("Sample Bank", tx.entry)
        assertEquals(50_000L, tx.amountPaise)
        val row = state.reviews.single { it.id == review.id }
        assertTrue(row.dismissed)
        assertEquals("parsed", row.dismissedReason)
    }

    @Test
    fun cleanupDoesNotDuplicateLedgerForParsedReviewRowAlreadyIngested() = runBlocking {
        val state = FakeState()
        val body = "Rs. 500 debited from A/c XX1234 on 05-Jan-27 at 10:00:00. Avl Bal Rs. 1,500.00"
        insertTxRow(state, "AD-SAMPLEBK-S", body, t0, "seed-tx")
        val review = insertReviewRow(state, "AD-SAMPLEBK-S", body, t0, "r-dup")
        val ingestor = SmsIngestor(sampleBankEngine(), fakeDao(state))
        val changed = ingestor.dismissNonTransactions()

        assertEquals(1, changed)
        assertEquals(1, state.transactions.size)
        assertEquals("seed-tx", state.transactions.single().smsFingerprint)
        val row = state.reviews.single { it.id == review.id }
        assertTrue(row.dismissed)
        assertEquals("duplicate", row.dismissedReason)
    }

    @Test
    fun cleanupReportsMonotonicProgressAndCountsNewTransactions() = runBlocking {
        val state = FakeState()
        val rowCount = 1_201
        for (i in 0 until rowCount) {
            val body = "Rs. ${100 + i} debited from A/c XX1234 on 05-Jan-27 at 10:00:00. Avl Bal Rs. 1,500.00"
            insertReviewRow(state, "AD-SAMPLEBK-S", body, t0 + i * 60_000L, "r-progress-$i")
        }
        val ingestor = SmsIngestor(sampleBankEngine(), fakeDao(state))
        val reports = ArrayList<ReviewCleanupProgress>()
        val changed = ingestor.dismissNonTransactions { reports += it }

        assertEquals(rowCount, changed)
        assertEquals(rowCount, state.transactions.size)
        assertEquals(0, reports.first().processed)
        assertEquals(rowCount, reports.first().total)
        assertEquals(rowCount, reports.last().processed)
        assertEquals(rowCount, reports.last().total)
        assertEquals(rowCount, reports.last().newTransactions)
        assertTrue(reports.size > 2)
        assertTrue(
            reports.zipWithNext().all { (earlier, later) ->
                later.processed > earlier.processed &&
                    later.newTransactions >= earlier.newTransactions
            },
        )
    }

    @Test
    fun cleanupDoesNotCountAlreadyIngestedReviewRowAsNewTransaction() = runBlocking {
        val state = FakeState()
        val body = "Rs. 500 debited from A/c XX1234 on 05-Jan-27 at 10:00:00. Avl Bal Rs. 1,500.00"
        insertTxRow(state, "AD-SAMPLEBK-S", body, t0, "r-dup", patternUid = "manual")
        insertReviewRow(state, "AD-SAMPLEBK-S", body, t0, "r-dup")
        val ingestor = SmsIngestor(sampleBankEngine(), fakeDao(state))
        val reports = ArrayList<ReviewCleanupProgress>()

        val changed = ingestor.dismissNonTransactions { reports += it }

        assertEquals(1, changed)
        assertEquals(1, state.transactions.size)
        assertEquals(1, reports.last().processed)
        assertEquals(0, reports.last().newTransactions)
    }

    @Test
    fun cleanupReconcilesLinksAfterInsertingParsedReviewRows() = runBlocking {
        val state = FakeState()
        // An existing self-transfer pair whose category the link reconcile assigns.
        insertTxRow(
            state,
            "AD-OTHER-S",
            "Synthetic self transfer debit body",
            t0,
            "tx-self-a",
            linkedTxnId = 2L,
            linkKind = LinkKinds.SELF_TRANSFER,
        )
        insertTxRow(
            state,
            "AD-OTHER-S",
            "Synthetic self transfer credit body",
            t0 + 60_000L,
            "tx-self-b",
            linkedTxnId = 1L,
            linkKind = LinkKinds.SELF_TRANSFER,
        )
        val body = "Rs. 500 debited from A/c XX1234 on 05-Jan-27 at 10:00:00. Avl Bal Rs. 1,500.00"
        insertReviewRow(state, "AD-SAMPLEBK-S", body, t0 + 120_000L, "r-inserted")
        val ingestor = SmsIngestor(sampleBankEngine(), fakeDao(state))

        ingestor.dismissNonTransactions()

        assertTrue(state.transactions.any { it.smsFingerprint == "r-inserted" })
        assertEquals(Categories.SELF_TRANSFER, state.transactions.single { it.id == 1L }.category)
        assertEquals(Categories.SELF_TRANSFER, state.transactions.single { it.id == 2L }.category)
    }

    @Test
    fun cleanupMarksParsedReviewFromPromotionalSenderWithoutLedgerRow() = runBlocking {
        val state = FakeState()
        val body = "Rs. 500 debited from A/c XX1234 on 05-Jan-27 at 10:00:00. Avl Bal Rs. 1,500.00"
        val review = insertReviewRow(state, "AD-SAMPLEBK-P", body, t0, "r-promo")
        val ingestor = SmsIngestor(sampleBankEngine(), fakeDao(state))
        val changed = ingestor.dismissNonTransactions()

        assertEquals(1, changed)
        assertTrue(state.transactions.isEmpty())
        val row = state.reviews.single { it.id == review.id }
        assertTrue(row.dismissed)
        assertEquals("parsed", row.dismissedReason)
    }
}
