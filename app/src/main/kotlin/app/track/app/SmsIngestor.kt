package app.track.app

import app.track.app.ui.businessAccountKeys
import app.track.app.ui.businessAccountTxnIds
import app.track.core.parser.Categories
import app.track.core.parser.CreditPayer
import app.track.core.parser.LinkEngine
import app.track.core.parser.LinkKinds
import app.track.core.parser.LinkProposal
import app.track.core.parser.LinkableTxn
import app.track.core.parser.MailSenderBanks
import app.track.core.parser.Outcome
import app.track.core.parser.PaymentDuplicate
import app.track.core.parser.PaymentNotifications
import app.track.core.parser.RulesEngine
import app.track.core.parser.SettlementConfidence
import app.track.core.parser.SettlementMatcher
import app.track.core.parser.SmsDedupe
import app.track.core.parser.SmsFingerprint
import app.track.core.parser.SmsIdentity
import app.track.core.parser.SmsTriage
import app.track.core.parser.TextTransactionCandidate
import app.track.core.parser.TextTransactionParser
import app.track.core.parser.TextTxDirection
import app.track.core.parser.TriageReason
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class IngestResult {
    TRANSACTION_NEW,
    TRANSACTION_DUPLICATE,
    NEEDS_REVIEW_NEW,
    NEEDS_REVIEW_DUPLICATE,
    IGNORED,
}

data class IngestReport(
    val result: IngestResult,
    val smsType: String? = null,
    val isBill: Boolean = false,
)

/** Progress of one [SmsIngestor.dismissNonTransactions] pass over pending review rows. */
data class ReviewCleanupProgress(
    val processed: Int,
    val total: Int,
    val newTransactions: Int = 0,
    val newBills: Int = 0,
)

private const val REVIEW_PROGRESS_EVERY_ROWS = 500

/** One inbox row handed to [SmsIngestor.ingestChunk]. */
data class IncomingSms(
    val sender: String,
    val rawBody: String,
    val smsTimeMs: Long,
)

/**
 * One read of the tables consulted while a group of SMS is categorized. A
 * full-inbox scan would otherwise re-read `merchant_behaviors` and re-aggregate
 * every account PAN for each parsed row. The snapshot is rebuilt per ingest
 * chunk, so a correction the user makes while a long scan runs applies to the
 * next chunk instead of being masked until the scan ends.
 */
internal class IngestLookups(
    val behaviors: Map<String, MerchantBehaviorEntity>,
    val learnedCategories: Map<String, String>,
    knownAccounts: List<KnownAccountPan>,
) {
    val ownTransferNames: Set<String> = learnedCategories
        .filterValues { it == Categories.SELF_TRANSFER }
        .keys
        .filterTo(HashSet()) { !isGenericTransferWord(it) }

    /** Grows as this chunk inserts rows, matching what `knownAccountPans` would return. */
    val ownAccounts: MutableList<Pair<String, String?>> = knownAccounts
        .mapTo(ArrayList(knownAccounts.size)) { it.entry to it.pan }
    private val ownAccountKeys = ownAccounts.toHashSet()

    fun behaviorFor(pos: String?): MerchantBehaviorEntity? =
        Categories.merchantKeys(pos).firstNotNullOfOrNull { behaviors[it] }

    fun rememberAccount(entry: String, pan: String?, smsType: String, transactionType: String?) {
        if (!isOwnAccountPan(pan, smsType, transactionType)) return
        val pair = entry to pan
        if (ownAccountKeys.add(pair)) ownAccounts += pair
    }

    companion object {
        private val genericTransferWords = setOf(
            "transfer", "transfers", "self transfer", "payment", "payments",
            "upi", "imps", "neft", "rtgs", "credit", "debit", "bank", "card",
        )

        private fun isGenericTransferWord(key: String): Boolean =
            key in genericTransferWords

        private val ownAccountTypes =
            setOf("upi", "imps", "debit_card", "credit", "upi_credit", "credit_card")

        /** Same filter as `TrackDao.knownAccountPans`; billers/lenders never count. */
        fun isOwnAccountPan(pan: String?, smsType: String, transactionType: String?): Boolean =
            !pan.isNullOrEmpty() && smsType == "transaction" && transactionType in ownAccountTypes
    }
}

/**
 * Per-chunk cache of existing review/transaction rows keyed by content hash so
 * duplicate checks do not re-query the same body for every SMS in a scan slice.
 */
internal class IngestDedupeIndex(private val dao: TrackDao) {
    private val loadedReviewHashes = HashSet<String>()
    private val loadedTransactionHashes = HashSet<String>()
    private val reviewsByHash = HashMap<String, MutableList<NeedsReviewEntity>>()
    private val transactionsByHash = HashMap<String, MutableList<TransactionEntity>>()

    suspend fun reviews(bodyHash: String): List<NeedsReviewEntity> {
        if (loadedReviewHashes.add(bodyHash)) {
            reviewsByHash[bodyHash] = dao.reviewByBodyHash(bodyHash).toMutableList()
        }
        return reviewsByHash[bodyHash].orEmpty()
    }

    suspend fun transactions(bodyHash: String): List<TransactionEntity> {
        if (loadedTransactionHashes.add(bodyHash)) {
            transactionsByHash[bodyHash] = dao.transactionsByBodyHash(bodyHash).toMutableList()
        }
        return transactionsByHash[bodyHash].orEmpty()
    }

    fun rememberReview(row: NeedsReviewEntity) {
        val hash = row.bodyHash ?: return
        if (hash in loadedReviewHashes) {
            reviewsByHash.getOrPut(hash) { ArrayList() }.add(row)
        }
    }

    fun rememberTransaction(row: TransactionEntity) {
        val hash = row.bodyHash ?: return
        if (hash in loadedTransactionHashes) {
            transactionsByHash.getOrPut(hash) { ArrayList() }.add(row)
        }
    }
}

/**
 * Single parse-and-persist pipeline shared by live broadcasts and catch-up scans
 * so both paths normalize, fingerprint, and deduplicate identically.
 *
 * [runInTransaction] lets bulk work commit once: Room only notifies Flow
 * observers at commit, so a scanned chunk causes one UI invalidation rather
 * than one per inserted row.
 */
class SmsIngestor(
    engine: RulesEngine,
    private val dao: TrackDao,
    private val runInTransaction: suspend (suspend () -> Unit) -> Unit = { block -> block() },
) {
    @Volatile
    private var engine: RulesEngine = engine

    private val linkMutex = Mutex()

    fun updateEngine(engine: RulesEngine) {
        this.engine = engine
    }

    suspend fun hasLegacyRows(): Boolean = dao.countLegacyRows() > 0

    /** Same numeric/personal-sender rule [RulesEngine.parse] applies, for scan prefilters. */
    fun isPersonalSender(sender: String): Boolean = RulesEngine.isPersonalSender(sender)

    suspend fun ingestChunk(messages: List<IncomingSms>): List<IngestReport> {
        if (messages.isEmpty()) return emptyList()
        val reports = ArrayList<IngestReport>(messages.size)
        runInTransaction {
            val lookups = buildLookups()
            val dedupe = IngestDedupeIndex(dao)
            for (message in messages) {
                reports += ingestInternal(
                    sender = message.sender,
                    rawBody = message.rawBody,
                    smsTimeMs = message.smsTimeMs,
                    precomputedFingerprint = null,
                    lookups = lookups,
                    dedupe = dedupe,
                )
            }
        }
        return reports
    }

    suspend fun resetSelfTransferState() {
        linkMutex.withLock {
            runInTransaction {
                dao.clearSelfTransferLinks()
                // Keep learning the user chose (a locked Self Transfer row for the
                // payee); drop only the automatic entries. Keyed by merchantKeys,
                // the same forms categorize and learning use.
                val preservedKeys = dao.userLockedSelfTransferPos()
                    .flatMap { Categories.merchantKeys(it) }
                    .toSet()
                val automaticKeys = dao.selfTransferNames().filter { it !in preservedKeys }
                for (chunk in automaticKeys.chunked(500)) {
                    dao.deleteSelfTransferBehaviors(chunk)
                }
            }
        }
    }

    suspend fun resetStatementLinks() {
        linkMutex.withLock {
            runInTransaction {
                dao.clearStatementLinks()
            }
        }
    }

    suspend fun resetSettlementLinks() {
        linkMutex.withLock {
            runInTransaction {
                dao.clearSettlementLinks()
            }
        }
    }

    suspend fun reconcileLinks() {
        linkMutex.withLock {
            runInTransaction {
                reconcileLinksLocked()
            }
        }
    }

    /**
     * Records the user's regular-income answer for [payerKey] and applies it to
     * the payer's existing eligible credits. A null [label] only snoozes the
     * question for 14 days; a label flags those credits, sets the category
     * (Salary for salary; Income for loose credits otherwise) and learns that
     * category and the payer's income default so future credits follow.
     */
    suspend fun applyIncomeSourceAnswer(
        payerKey: String,
        displayName: String,
        label: String?,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        require(label == null || label in IncomeSourceLabels.answerable) { "Unknown income label: $label" }
        val key = payerKey.trim()
        val name = maskAccountNumbersInName(displayName).ifEmpty { key }
        linkMutex.withLock {
            runInTransaction {
                if (label == null) {
                    dao.upsertIncomeSource(
                        IncomeSourceEntity(
                            payerKey = key,
                            label = null,
                            displayName = name,
                            answeredMs = nowMs,
                            snoozedUntilMs = nowMs + IncomeSourceLabels.SNOOZE_MS,
                        ),
                    )
                    return@runInTransaction
                }
                val transactions = dao.allTransactionsOnce()
                val businessKeys = businessAccountKeys(dao.accountProfilesOnce())
                val businessIds = businessAccountTxnIds(transactions, businessKeys)
                val ids = incomeCreditIds(transactions, businessIds, key)
                if (ids.isNotEmpty()) {
                    when (label) {
                        IncomeSourceLabels.NOT_INCOME -> dao.clearRegularIncomeCredits(ids)
                        IncomeSourceLabels.SALARY -> dao.setSalaryIncomeCredits(ids)
                        else -> dao.setRegularIncomeCredits(ids)
                    }
                }
                val existingBehavior = if (label == IncomeSourceLabels.SALARY) null else dao.merchantBehavior(key)
                val clearLearnedIncomeCategory = existingBehavior?.category == Categories.SALARY ||
                    existingBehavior?.category == Categories.INCOME
                when (label) {
                    IncomeSourceLabels.SALARY -> dao.learnMerchantBehavior(
                        merchantKey = key,
                        category = Categories.SALARY,
                        incomeDefault = true,
                    )
                    IncomeSourceLabels.NOT_INCOME -> dao.learnMerchantBehavior(
                        merchantKey = key,
                        incomeDefault = false,
                        clearCategory = clearLearnedIncomeCategory,
                    )
                    else -> dao.learnMerchantBehavior(
                        merchantKey = key,
                        category = Categories.INCOME,
                        incomeDefault = true,
                    )
                }
                dao.upsertIncomeSource(
                    IncomeSourceEntity(
                        payerKey = key,
                        label = label,
                        displayName = name,
                        answeredMs = nowMs,
                        snoozedUntilMs = null,
                    ),
                )
            }
        }
    }

    /**
     * Forgets a regular-income answer and the income learning it created, so
     * future credits from the payer are treated normally. Existing rows keep
     * their flags; a separately taught non-income category is kept.
     */
    suspend fun removeIncomeSource(payerKey: String) {
        val key = payerKey.trim()
        linkMutex.withLock {
            runInTransaction {
                dao.deleteIncomeSource(key)
                dao.clearIncomeLearning(key)
            }
        }
    }

    /**
     * Confirms a pass-through suggestion: every inflow becomes a user-locked
     * `pass_through` child of the outflow and the group is recorded as accepted.
     * Stale suggestions (any side already linked or locked, or no longer summing
     * to the outflow) are ignored.
     */
    suspend fun acceptPassThrough(
        outflowId: Long,
        inflowIds: List<Long>,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val ids = inflowIds.distinct().sorted()
        if (ids.isEmpty()) return
        linkMutex.withLock {
            runInTransaction {
                val byId = dao.allTransactionsOnce().associateBy { it.id }
                val outflow = byId[outflowId] ?: return@runInTransaction
                if (!isOpenForPassThrough(outflow)) return@runInTransaction
                val inflows = ids.map { byId[it] ?: return@runInTransaction }
                if (inflows.any { !isOpenForPassThrough(it) }) return@runInTransaction
                if (inflows.sumOf { it.amountPaise } != outflow.amountPaise) return@runInTransaction
                dao.linkPassThroughChildren(ids, outflowId)
                dao.upsertMatchSuggestion(
                    passThroughDecisionRow(outflowId, ids, MatchSuggestionStatus.ACCEPTED, nowMs),
                )
            }
        }
    }

    suspend fun declinePassThrough(
        outflowId: Long,
        inflowIds: List<Long>,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        recordPassThroughDecision(outflowId, inflowIds, MatchSuggestionStatus.DECLINED, nowMs)
    }

    suspend fun snoozePassThrough(
        outflowId: Long,
        inflowIds: List<Long>,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        recordPassThroughDecision(outflowId, inflowIds, MatchSuggestionStatus.SNOOZED, nowMs)
    }

    private suspend fun recordPassThroughDecision(
        outflowId: Long,
        inflowIds: List<Long>,
        status: String,
        nowMs: Long,
    ) {
        val ids = inflowIds.distinct().sorted()
        if (ids.isEmpty()) return
        linkMutex.withLock {
            runInTransaction {
                dao.upsertMatchSuggestion(passThroughDecisionRow(outflowId, ids, status, nowMs))
            }
        }
    }

    /** Unlinks a confirmed pass-through and records it as declined so it never returns. */
    suspend fun undoPassThrough(outflowId: Long, nowMs: Long = System.currentTimeMillis()) {
        linkMutex.withLock {
            runInTransaction {
                val childIds = dao.allTransactionsOnce()
                    .filter { it.linkedTxnId == outflowId && it.linkKind == LinkKinds.PASS_THROUGH }
                    .map { it.id }
                    .sorted()
                if (childIds.isEmpty()) return@runInTransaction
                dao.unlinkAndLock(childIds)
                dao.upsertMatchSuggestion(
                    passThroughDecisionRow(outflowId, childIds, MatchSuggestionStatus.DECLINED, nowMs),
                )
            }
        }
    }

    private fun isOpenForPassThrough(tx: TransactionEntity): Boolean =
        !tx.linkLockedByUser && tx.linkKind == null && tx.linkedTxnId == null

    private suspend fun reconcileLinksLocked() {
        dao.repairEmergencyFundLabels()
        var allEntities = dao.allTransactionsOnce()
        val ownNames = dao.selfTransferNames().toMutableSet()
        for (pass in 0 until 2) {
            val proposals = LinkEngine.findLinks(
                allEntities.map { it.toLinkable() },
                ownNames,
            )
            // A pass that finds nothing leaves the input unchanged; the next pass
            // would see the same rows and find nothing too.
            if (proposals.isEmpty()) break
            dao.applyLinks(proposals)
            allEntities = dao.allTransactionsOnce()
            learnSelfTransferNames(proposals, allEntities, ownNames)
        }
        val settlementLinks = SettlementMatcher.findGroups(
            allEntities.map { it.toSettlementCandidate() },
        ).asSequence()
            .filter { it.confidence == SettlementConfidence.AUTO }
            .flatMap { group ->
                group.receiptIds.asSequence().map { receiptId ->
                    LinkProposal(sourceId = receiptId, targetId = group.settlementId, kind = LinkKinds.SETTLEMENT)
                }
            }
            .toList()
        if (settlementLinks.isNotEmpty()) {
            dao.applyLinks(settlementLinks)
            allEntities = dao.allTransactionsOnce()
        }
        val refreshed = allEntities
        val byId = refreshed.associateBy { it.id }
        val categoryUpdates = HashMap<String?, MutableList<Long>>()
        fun queueCategoryUpdate(id: Long, category: String?) {
            categoryUpdates.getOrPut(category) { ArrayList() }.add(id)
        }
        for (tx in refreshed) {
            if (tx.linkKind != LinkKinds.BILL_CONFIRMATION) continue
            val parent = tx.linkedTxnId?.let { byId[it] } ?: continue
            if (parent.categoryLockedByUser) continue
            if (!LinkEngine.isAggregatorPos(parent.pos)) continue
            val billCategory = Categories.assign(tx.pos, tx.transactionType, tx.transactionCategory, tx.smsType)
            if (billCategory != Categories.UNCATEGORIZED && parent.category != billCategory) {
                queueCategoryUpdate(parent.id, billCategory)
            }
        }

        val selfTransferKeys = mutableSetOf<String>()
        for (tx in refreshed) {
            if (tx.linkKind != LinkKinds.SELF_TRANSFER) continue
            if (!tx.categoryLockedByUser && tx.category != Categories.SELF_TRANSFER) {
                queueCategoryUpdate(tx.id, Categories.SELF_TRANSFER)
            }
            val counterpart = tx.linkedTxnId?.let { byId[it] }
            if (counterpart != null && !counterpart.categoryLockedByUser && counterpart.category != Categories.SELF_TRANSFER) {
                queueCategoryUpdate(counterpart.id, Categories.SELF_TRANSFER)
            }
            if (!tx.categoryLockedByUser &&
                tx.transactionType in setOf("upi", "imps", "debit_card") &&
                tx.pos != null
            ) {
                val key = Categories.merchantKey(tx.pos)
                if (key != null && dao.merchantBehavior(key)?.category == null) {
                    dao.learnMerchantBehavior(key, category = Categories.SELF_TRANSFER)
                    selfTransferKeys += key
                }
            }
        }
        if (selfTransferKeys.isNotEmpty()) {
            for (tx in refreshed) {
                if (tx.categoryLockedByUser || tx.category == Categories.SELF_TRANSFER) continue
                if (Categories.merchantKeys(tx.pos).any { it in selfTransferKeys }) {
                    queueCategoryUpdate(tx.id, Categories.SELF_TRANSFER)
                }
            }
        }

        for (tx in refreshed) {
            if (tx.categoryLockedByUser) continue
            if (tx.linkKind == LinkKinds.SELF_TRANSFER) continue
            if (tx.category != Categories.TRANSFERS) continue
            if (Categories.isOwnTransferName(tx.pos, ownNames)) {
                queueCategoryUpdate(tx.id, Categories.SELF_TRANSFER)
            }
        }
        flushCategoryUpdates(categoryUpdates)
    }

    private suspend fun flushCategoryUpdates(updates: Map<String?, List<Long>>) {
        for ((category, ids) in updates) {
            for (chunk in ids.distinct().chunked(500)) {
                dao.setCategoryAuto(chunk, category)
            }
        }
    }

    private suspend fun learnSelfTransferNames(
        proposals: List<LinkProposal>,
        rows: List<TransactionEntity>,
        ownNames: MutableSet<String>,
    ) {
        val byId = rows.associateBy { it.id }
        for (p in proposals) {
            if (p.kind != LinkKinds.SELF_TRANSFER) continue
            val pos = byId[p.sourceId]?.pos?.takeIf { it.isNotBlank() } ?: continue
            if (!Categories.isPersonLikePayee(pos)) continue
            val key = Categories.merchantKey(pos) ?: continue
            if (!ownNames.add(key)) continue
            if (dao.merchantBehavior(key)?.category == null) {
                dao.learnMerchantBehavior(key, category = Categories.SELF_TRANSFER)
            }
        }
    }

    suspend fun backfillCategories() {
        runInTransaction {
            backfillCategoriesLocked()
        }
    }

    /**
     * One-time upgrade repair: fill the missing Info payer as pos, re-type
     * notification-text card repayments, drop junk footer-word learning, seed
     * income defaults from agreeing user-locked credits, then reconcile links.
     * Batches updates so a large ledger stays a handful of queries.
     */
    suspend fun repairLearningAndCardMail() {
        linkMutex.withLock {
            runInTransaction {
                val initial = dao.allTransactionsOnce()
                val posUpdates = HashMap<String, MutableList<Long>>()
                for (tx in initial) {
                    if (tx.patternUid != "923005" && tx.patternUid != "923006") continue
                    if (!tx.pos.isNullOrBlank()) continue
                    val payer = CreditPayer.payerFromBody(tx.body) ?: continue
                    posUpdates.getOrPut(payer) { ArrayList() }.add(tx.id)
                }
                for ((payer, ids) in posUpdates) {
                    for (chunk in ids.chunked(500)) dao.setPosBatch(chunk, payer)
                }

                val retypedIds = HashSet<Long>()
                val retypeGroups = HashMap<String, MutableList<Long>>()
                val oldFooterKeys = HashSet<String>()
                for (tx in initial) {
                    if (tx.patternUid != PATTERN_UID_NOTIFICATION_TEXT) continue
                    if (!PaymentNotifications.isNotificationLikeSender(tx.sender)) continue
                    if (!TextTransactionParser.isCardBillRepayment(tx.body)) continue
                    val newPos = TextTransactionParser.cardBillPos(tx.entry)
                    val oldKey = Categories.merchantKey(tx.pos)
                    if (oldKey != null &&
                        oldKey != Categories.merchantKey(newPos) &&
                        TextTransactionParser.isFooterContactWord(oldKey)
                    ) {
                        oldFooterKeys += oldKey
                    }
                    retypedIds += tx.id
                    val desiredCategory = if (tx.categoryLockedByUser) tx.category else Categories.TRANSFERS
                    if (tx.transactionType != "card_bill_payment" ||
                        tx.isIncome ||
                        tx.pos != newPos ||
                        tx.category != desiredCategory
                    ) {
                        retypeGroups.getOrPut(newPos) { ArrayList() }.add(tx.id)
                    }
                }
                for ((pos, ids) in retypeGroups) {
                    for (chunk in ids.chunked(500)) {
                        dao.markNotificationCardRepaymentBatch(chunk, pos, Categories.TRANSFERS)
                    }
                }

                val behaviors = dao.allMerchantBehaviors().associateBy { it.merchantKey }.toMutableMap()
                if (oldFooterKeys.isNotEmpty()) {
                    val usedKeys = HashSet<String>()
                    for (tx in initial) {
                        if (tx.id in retypedIds) continue
                        val pos = tx.pos ?: continue
                        usedKeys += Categories.merchantKeys(pos)
                    }
                    for (payer in posUpdates.keys) usedKeys += Categories.merchantKeys(payer)
                    for (key in oldFooterKeys) {
                        if (key in usedKeys) continue
                        if (behaviors.remove(key) != null) dao.deleteMerchantBehavior(key)
                    }
                }

                val refreshed = dao.allTransactionsOnce()
                val creditTypes = setOf("credit", "upi_credit")
                val creditsByKey = HashMap<String, MutableList<TransactionEntity>>()
                for (tx in refreshed) {
                    if (tx.smsType != "transaction" || tx.transactionType !in creditTypes) continue
                    val key = Categories.merchantKey(tx.pos) ?: continue
                    creditsByKey.getOrPut(key) { ArrayList() }.add(tx)
                }
                for ((key, rows) in creditsByKey) {
                    val existing = behaviors[key]
                    if (existing?.incomeDefault != null) continue
                    val locked = rows.filter { it.categoryLockedByUser }
                    if (locked.isEmpty()) continue
                    val choices = locked.map { it.isIncome }.distinct()
                    if (choices.size != 1) continue
                    val incomeDefault = choices.single()
                    dao.insertMerchantBehavior(
                        MerchantBehaviorEntity(
                            merchantKey = key,
                            category = existing?.category,
                            incomeDefault = incomeDefault,
                            excludeExpenseDefault = existing?.excludeExpenseDefault,
                        ),
                    )
                    // Only payments after the user's first choice follow it; older ones were left as they were.
                    val firstChoiceMs = locked.minOf { it.dateMs }
                    val unlockedIds = rows.filter {
                        !it.categoryLockedByUser && it.linkKind == null && it.dateMs >= firstChoiceMs
                    }.map { it.id }
                    for (chunk in unlockedIds.chunked(500)) {
                        if (incomeDefault) dao.setRegularIncomeCredits(chunk) else dao.clearRegularIncomeCredits(chunk)
                    }
                }

                reconcileLinksLocked()
            }
        }
    }

    private suspend fun backfillCategoriesLocked() {
        val lookups = buildLookups()
        val updates = HashMap<String?, MutableList<Long>>()
        for (tx in dao.allTransactionsOnce()) {
            if (tx.categoryLockedByUser || tx.linkKind == LinkKinds.SELF_TRANSFER) continue
            val assigned = applySelfTransferMention(
                categorize(
                    tx.pos,
                    tx.transactionType,
                    tx.transactionCategory,
                    tx.smsType,
                    lookups,
                    tx.body,
                ),
                tx.body,
                tx.entry,
                tx.pan,
                tx.transactionCategory,
                lookups,
            )
            val stored = assigned.takeIf { it != Categories.UNCATEGORIZED }
            if (tx.category != stored) {
                updates.getOrPut(stored) { ArrayList() }.add(tx.id)
            }
        }
        flushCategoryUpdates(updates)
    }

    suspend fun addManual(draft: ManualTransactionDraft) {
        val entity = resolveManualCategory(draft)
        dao.insertTransaction(applyBehaviorDefaults(entity))
    }

    suspend fun updateManual(id: Long, draft: ManualTransactionDraft) {
        val entity = resolveManualCategory(draft)
        val withBehavior = applyBehaviorDefaults(entity)
        dao.updateManualTransaction(
            id = id,
            amountPaise = withBehavior.amountPaise,
            dateMs = withBehavior.dateMs,
            pos = withBehavior.pos,
            entry = withBehavior.entry,
            transactionType = withBehavior.transactionType ?: "upi",
            isIncome = withBehavior.isIncome,
            category = withBehavior.category,
            categoryLockedByUser = withBehavior.categoryLockedByUser,
            pan = withBehavior.pan,
        )
    }

    suspend fun resolveReview(reviewId: Long, tx: TransactionEntity) {
        val bodyHash = tx.bodyHash ?: SmsDedupe.bodyHash(tx.body)
        val identity = SmsIdentity(tx.sender, tx.body, tx.smsTimeMs)
        val ledgerAlreadyHoldsEvent = dao.transactionsByBodyHash(bodyHash).any { existing ->
            existing.patternUid != "manual" &&
                SmsDedupe.isDuplicate(
                    SmsIdentity(existing.sender, existing.body, existing.smsTimeMs),
                    identity,
                )
        }
        if (ledgerAlreadyHoldsEvent) {
            dao.dismissReview(reviewId, "duplicate")
            return
        }
        val lookups = buildLookups()
        val assigned = applySelfTransferMention(
            categorize(
                tx.pos,
                tx.transactionType,
                tx.transactionCategory,
                tx.smsType,
                lookups,
                tx.body,
            ),
            tx.body,
            tx.entry,
            tx.pan,
            tx.transactionCategory,
            lookups,
        ).takeIf { it != Categories.UNCATEGORIZED }
        val category = if (tx.isIncome && (assigned == null || assigned == Categories.CREDITS)) {
            Categories.INCOME
        } else {
            assigned
        }
        val categorized = tx.copy(category = category, bodyHash = bodyHash)
        dao.resolveReviewToTransaction(reviewId, applyBehaviorDefaults(categorized))
    }

    private suspend fun resolveManualCategory(draft: ManualTransactionDraft): TransactionEntity {
        val entity = draft.toEntity()
        val category = if (entity.categoryLockedByUser) {
            entity.category
        } else {
            val lookups = buildLookups()
            val rawText = draft.rawText?.trim()?.takeIf { it.isNotEmpty() }
            val assigned = applySelfTransferMention(
                categorize(
                    entity.pos,
                    entity.transactionType,
                    entity.transactionCategory,
                    entity.smsType,
                    lookups,
                    rawText,
                ),
                rawText,
                entity.entry,
                entity.pan,
                entity.transactionCategory,
                lookups,
            ).takeIf { it != Categories.UNCATEGORIZED }
            if (entity.isIncome && (assigned == null || assigned == Categories.CREDITS)) {
                Categories.INCOME
            } else {
                assigned
            }
        }
        return entity.copy(category = category)
    }

    /** Manual rows stored the sender header as their account name; rules know the canonical one. */
    suspend fun canonicalizeManualEntries() {
        runInTransaction {
            for (tx in dao.allTransactionsOnce()) {
                if (tx.patternUid != "manual") continue
                val canonical = engine.entryNameFor(tx.sender) ?: continue
                if (tx.entry != canonical) {
                    dao.updateManualEntry(tx.id, canonical)
                }
            }
        }
    }

    private fun categorize(
        pos: String?,
        transactionType: String?,
        transactionCategory: String?,
        smsType: String?,
        lookups: IngestLookups,
        body: String?,
    ): String {
        val learnedCategory = Categories.merchantKeys(pos)
            .firstNotNullOfOrNull { lookups.learnedCategories[it] }
        val assigned = Categories.assign(pos, transactionType, transactionCategory, smsType, learnedCategory, body)
        if (assigned != Categories.TRANSFERS) return assigned
        return if (lookups.ownTransferNames.isNotEmpty() &&
            Categories.isOwnTransferName(pos, lookups.ownTransferNames)
        ) {
            Categories.SELF_TRANSFER
        } else {
            assigned
        }
    }

    private val settlementTransactionCategories = setOf(
        "phonepe_settlement", "googlepay_settlement", "paytm_settlement",
    )

    /**
     * A row that looks like a generic transfer but mentions another of the user's
     * own accounts (bank name or masked PAN) is a self transfer.
     */
    private fun applySelfTransferMention(
        category: String,
        body: String?,
        entry: String,
        pan: String?,
        transactionCategory: String?,
        lookups: IngestLookups,
    ): String {
        if (body == null) return category
        if (transactionCategory in settlementTransactionCategories) return category
        if (category != Categories.TRANSFERS &&
            category != Categories.UNCATEGORIZED &&
            category != Categories.CREDITS
        ) {
            return category
        }
        return if (Categories.mentionsOtherAccount(body, entry, pan, lookups.ownAccounts)) {
            Categories.SELF_TRANSFER
        } else {
            category
        }
    }

    private suspend fun buildLookups(): IngestLookups {
        val behaviors = dao.allMerchantBehaviors()
        return IngestLookups(
            behaviors = behaviors.associateBy { it.merchantKey },
            learnedCategories = behaviors.mapNotNull { b -> b.category?.let { b.merchantKey to it } }.toMap(),
            knownAccounts = dao.knownAccountPans(),
        )
    }

    /** Pending review rows, captured before a scan so it does not re-parse its own inserts. */
    suspend fun pendingReviewSnapshot(): List<NeedsReviewEntity> = dao.pendingReviewOnce()

    /** Highest review row id now; scan completion counts pending rows created after this baseline. */
    suspend fun maxReviewId(): Long = dao.maxReviewId()

    /** Pending review rows created after [baselineId] that are still pending after cleanup. */
    suspend fun pendingReviewCountSince(baselineId: Long): Int = dao.pendingReviewCountSince(baselineId)

    /**
     * Review maintenance: backfill content hashes, collapse duplicate SMS/rows,
     * remove duplicate ledger rows created before ingestion dedupe existed, then
     * triage pending rows (dismissed rows are kept, restorable, with a reason).
     * Rows that now parse are ingested as transactions and reconciled before
     * returning, so callers that only tidy review still link the new rows.
     * [onProgress] is called
     * at the start of the triage loop and every [REVIEW_PROGRESS_EVERY_ROWS]
     * rows (plus the final row) with cumulative counts; it never writes.
     * Idempotent; safe to run after every scan / periodic upkeep.
     */
    suspend fun dismissNonTransactions(
        candidates: List<NeedsReviewEntity>? = null,
        onProgress: ((ReviewCleanupProgress) -> Unit)? = null,
    ): Int {
        var parsedCount = 0
        var dismissedCount = 0
        runInTransaction {
            backfillBodyHashesLocked()
            val duplicateReviewIds = dedupeReviewRowsLocked()
            dismissedCount += duplicateReviewIds.size
            dedupeTransactionsLocked()
            val rows = candidates?.filter { it.id !in duplicateReviewIds } ?: dao.pendingReviewOnce()
            val parsedFingerprints = ArrayList<String>()
            val dismissByReason = HashMap<String, MutableList<Long>>()
            var lookups: IngestLookups? = null
            var dedupe: IngestDedupeIndex? = null
            var resolvedParsedCount = 0
            var newTransactions = 0
            var newBills = 0
            if (rows.isNotEmpty()) {
                onProgress?.invoke(ReviewCleanupProgress(processed = 0, total = rows.size))
            }
            for ((index, item) in rows.withIndex()) {
                val outcome = engine.parse(item.sender, normalizeTransportBody(item.body), item.smsTimeMs)
                if (outcome is Outcome.Parsed) {
                    if (SmsTriage.isPromotionalSender(item.sender)) {
                        parsedFingerprints += item.smsFingerprint
                    } else {
                        val sharedLookups = lookups ?: buildLookups().also { lookups = it }
                        val sharedDedupe = dedupe ?: IngestDedupeIndex(dao).also { dedupe = it }
                        val report = ingestInternal(
                            sender = item.sender,
                            rawBody = item.body,
                            smsTimeMs = item.smsTimeMs,
                            precomputedFingerprint = item.smsFingerprint,
                            lookups = sharedLookups,
                            dedupe = sharedDedupe,
                        )
                        if (report.result == IngestResult.TRANSACTION_NEW) {
                            newTransactions++
                            if (report.isBill) newBills++
                        }
                        resolvedParsedCount++
                    }
                } else if (outcome is Outcome.Informational) {
                    dismissByReason.getOrPut(TriageReason.AUTO.key) { ArrayList() } += item.id
                } else {
                    val reason = SmsTriage.classify(item.sender, item.body)
                    if (reason != null) {
                        dismissByReason.getOrPut(reason.key) { ArrayList() } += item.id
                    }
                }
                val processed = index + 1
                if (onProgress != null &&
                    (processed % REVIEW_PROGRESS_EVERY_ROWS == 0 || processed == rows.size)
                ) {
                    onProgress(ReviewCleanupProgress(processed, rows.size, newTransactions, newBills))
                }
            }
            if (parsedFingerprints.isNotEmpty() || dismissByReason.isNotEmpty()) {
                for (chunk in parsedFingerprints.distinct().chunked(500)) {
                    dao.markReviewParsedBatch(chunk)
                }
                for ((reason, ids) in dismissByReason) {
                    for (chunk in ids.distinct().chunked(500)) {
                        dao.dismissReviewBatch(chunk, reason)
                    }
                }
            }
            if (newTransactions > 0) {
                reconcileLinksLocked()
            }
            parsedCount = parsedFingerprints.size + resolvedParsedCount
            dismissedCount += dismissByReason.values.sumOf { it.size }
        }
        return parsedCount + dismissedCount
    }

    private suspend fun backfillBodyHashesLocked() {
        for (row in dao.reviewRowsMissingBodyHash()) {
            dao.backfillReviewBodyHash(row.id, SmsDedupe.bodyHash(row.body))
        }
        for (row in dao.transactionRowsMissingBodyHash()) {
            dao.backfillTransactionBodyHash(row.id, SmsDedupe.bodyHash(row.body))
        }
    }

    /**
     * Pending review rows that duplicate an earlier review row (or a ledger
     * transaction) are dismissed with reason `duplicate`; the earliest row of a
     * duplicate cluster stays. A dismissed duplicate is never used to chain
     * collapse later rows, so two real equal events stay separate.
     */
    private suspend fun dedupeReviewRowsLocked(): Set<Long> {
        val allRows = dao.allReviewOnce()
        if (allRows.isEmpty()) return emptySet()
        val transactionByHash = dao.allTransactionsOnce()
            .filter { it.patternUid != "manual" }
            .groupBy { it.bodyHash ?: SmsDedupe.bodyHash(it.body) }
        val canonicalByHash = HashMap<String, MutableList<NeedsReviewEntity>>()
        val canonicalByPhonePe = HashMap<String, MutableList<NeedsReviewEntity>>()
        val dismissedIds = HashSet<Long>()
        for (row in allRows) {
            val hash = row.bodyHash ?: SmsDedupe.bodyHash(row.body)
            val identity = SmsIdentity(row.sender, row.body, row.smsTimeMs)
            val phonePeIds = SmsDedupe.phonePeTxnIds(row.body)
            if (row.dismissed) {
                canonicalByHash.getOrPut(hash) { ArrayList() }.add(row)
                for (id in phonePeIds) canonicalByPhonePe.getOrPut(id) { ArrayList() }.add(row)
                continue
            }
            if (PaymentNotifications.isGmailEmailSender(row.sender)) {
                // Distinct Gmail messages are not body deduped; only shared references merge at insert.
                canonicalByHash.getOrPut(hash) { ArrayList() }.add(row)
                for (id in phonePeIds) canonicalByPhonePe.getOrPut(id) { ArrayList() }.add(row)
                continue
            }
            var duplicate = transactionByHash[hash]?.any { tx ->
                SmsDedupe.isDuplicate(
                    SmsIdentity(tx.sender, tx.body, tx.smsTimeMs),
                    identity,
                )
            } == true
            if (!duplicate) {
                duplicate = canonicalByHash[hash]?.any { earlier ->
                    SmsDedupe.isDuplicate(
                        SmsIdentity(earlier.sender, earlier.body, earlier.smsTimeMs),
                        identity,
                    )
                } == true
            }
            if (!duplicate) {
                duplicate = phonePeIds.any { id ->
                    canonicalByPhonePe[id]?.any { earlier ->
                        SmsDedupe.isDuplicate(
                            SmsIdentity(earlier.sender, earlier.body, earlier.smsTimeMs),
                            identity,
                        )
                    } == true
                }
            }
            if (duplicate) {
                dao.dismissReview(row.id, "duplicate")
                dismissedIds += row.id
            } else {
                canonicalByHash.getOrPut(hash) { ArrayList() }.add(row)
                for (id in phonePeIds) canonicalByPhonePe.getOrPut(id) { ArrayList() }.add(row)
            }
        }
        return dismissedIds
    }

    /**
     * Removes legacy duplicate transaction rows (same event re-delivered across
     * routes or scans). The survivor is the row carrying the most user state
     * (locked fields / note / flags / links), earliest on ties; user fields from
     * the removed duplicates are merged into it without overwriting a survivor's
     * locked values. Links pointing at a removed duplicate move to the survivor
     * (self-links are cleared), a removed duplicate's link carries over when the
     * survivor has none, and bill-alert markers move to the surviving row.
     * Manual rows are never deleted.
     */
    private suspend fun dedupeTransactionsLocked() {
        // Notification rows are deduped at ingest and linked to their SMS by LinkEngine;
        // merging them here could delete the SMS in favour of the notification.
        val transactions = dao.allTransactionsOnce()
            .filter { it.patternUid != "manual" && !PaymentNotifications.isNotificationLikeSender(it.sender) }
            .sortedWith(compareBy({ it.smsTimeMs }, { it.id }))
        val groups = transactions.groupBy { it.bodyHash ?: SmsDedupe.bodyHash(it.body) }
        val removedToSurvivor = LinkedHashMap<Long, Long>()
        for (group in groups.values) {
            if (group.size < 2) continue
            val clusters = ArrayList<MutableList<TransactionEntity>>()
            val anchors = ArrayList<TransactionEntity>()
            for (tx in group) {
                val identity = SmsIdentity(tx.sender, tx.body, tx.smsTimeMs)
                var clusterIndex = -1
                for (i in anchors.indices) {
                    if (SmsDedupe.isDuplicate(
                            SmsIdentity(anchors[i].sender, anchors[i].body, anchors[i].smsTimeMs),
                            identity,
                        )
                    ) {
                        clusterIndex = i
                        break
                    }
                }
                if (clusterIndex >= 0) {
                    clusters[clusterIndex] += tx
                } else {
                    clusters += arrayListOf(tx)
                    anchors += tx
                }
            }
            for (cluster in clusters) {
                if (cluster.size < 2) continue
                var survivor = cluster[0]
                var bestScore = userStateScore(survivor)
                for (i in 1 until cluster.size) {
                    val score = userStateScore(cluster[i])
                    if (score > bestScore) {
                        survivor = cluster[i]
                        bestScore = score
                    }
                }
                val duplicates = cluster.filter { it.id != survivor.id }
                val mergedPreview = mergeUserState(survivor, duplicates)
                // Two different user-locked links cannot both be carried onto one row;
                // keep a duplicate with a conflicting locked link instead of losing it.
                val removable = duplicates.filter { duplicate ->
                    !(duplicate.linkLockedByUser &&
                        mergedPreview.linkLockedByUser &&
                        (duplicate.linkedTxnId != mergedPreview.linkedTxnId || duplicate.linkKind != mergedPreview.linkKind))
                }
                if (removable.isEmpty()) continue
                val merged = mergeUserState(survivor, removable)
                if (merged != survivor) {
                    dao.updateTransactionSurvivor(
                        id = survivor.id,
                        category = merged.category,
                        categoryLockedByUser = merged.categoryLockedByUser,
                        note = merged.note,
                        isIncome = merged.isIncome,
                        excludeFromExpense = merged.excludeFromExpense,
                        dateMs = merged.dateMs,
                        dateLockedByUser = merged.dateLockedByUser,
                        donated = merged.donated,
                        linkedTxnId = merged.linkedTxnId,
                        linkKind = merged.linkKind,
                        linkLockedByUser = merged.linkLockedByUser,
                        scope = merged.scope,
                    )
                }
                for (duplicate in removable) {
                    removedToSurvivor[duplicate.id] = survivor.id
                }
            }
        }
        if (removedToSurvivor.isEmpty()) return
        for (row in dao.matchSuggestionsOnce()) {
            val remapped = remapPassThroughSuggestion(row, removedToSurvivor) ?: continue
            dao.deleteMatchSuggestion(row.key)
            dao.upsertMatchSuggestion(remapped)
        }
        for ((oldId, newId) in removedToSurvivor) {
            dao.remapLinksPointingTo(oldId, newId)
            dao.remapBillAlertPaid(oldId, newId)
            dao.deleteDuplicateTransaction(oldId)
        }
        dao.clearSelfLinks()
    }

    private fun userStateScore(tx: TransactionEntity): Int {
        var score = 0
        if (tx.categoryLockedByUser) score += 4
        if (tx.note != null) score += 4
        if (tx.dateLockedByUser) score += 4
        if (tx.linkLockedByUser) score += 4
        if (tx.scope != null) score += 4
        if (tx.category != null) score += 1
        if (tx.isIncome) score += 1
        if (tx.excludeFromExpense) score += 1
        if (tx.donated) score += 1
        if (tx.linkedTxnId != null || tx.linkKind != null) score += 1
        return score
    }

    private fun mergeUserState(
        survivor: TransactionEntity,
        duplicates: List<TransactionEntity>,
    ): TransactionEntity {
        var merged = survivor
        for (duplicate in duplicates) {
            var category = merged.category
            var categoryLocked = merged.categoryLockedByUser
            if (!categoryLocked) {
                if (duplicate.categoryLockedByUser) {
                    category = duplicate.category
                    categoryLocked = true
                } else if (category == null && duplicate.category != null) {
                    category = duplicate.category
                }
            }
            var dateMs = merged.dateMs
            var dateLocked = merged.dateLockedByUser
            if (!dateLocked && duplicate.dateLockedByUser) {
                dateMs = duplicate.dateMs
                dateLocked = true
            }
            var linkedTxnId = merged.linkedTxnId
            var linkKind = merged.linkKind
            var linkLocked = merged.linkLockedByUser
            if (linkedTxnId == null && linkKind == null &&
                (duplicate.linkedTxnId != null || duplicate.linkKind != null)
            ) {
                linkedTxnId = duplicate.linkedTxnId
                linkKind = duplicate.linkKind
                linkLocked = duplicate.linkLockedByUser
            } else if (!linkLocked && duplicate.linkLockedByUser &&
                (duplicate.linkedTxnId != null || duplicate.linkKind != null)
            ) {
                linkedTxnId = duplicate.linkedTxnId
                linkKind = duplicate.linkKind
                linkLocked = true
            }
            merged = merged.copy(
                category = category,
                categoryLockedByUser = categoryLocked,
                note = merged.note ?: duplicate.note,
                isIncome = merged.isIncome || duplicate.isIncome,
                excludeFromExpense = merged.excludeFromExpense || duplicate.excludeFromExpense,
                dateMs = dateMs,
                dateLockedByUser = dateLocked,
                donated = merged.donated || duplicate.donated,
                linkedTxnId = linkedTxnId,
                linkKind = linkKind,
                linkLockedByUser = linkLocked,
                scope = merged.scope ?: duplicate.scope,
            )
        }
        return merged
    }

    /** Learned per-merchant defaults for income marking and expense exclusion. */
    private suspend fun applyBehaviorDefaults(
        entity: TransactionEntity,
        lookups: IngestLookups? = null,
    ): TransactionEntity {
        val behavior = if (lookups != null) lookups.behaviorFor(entity.pos) else behaviorFor(entity.pos)
        behavior ?: return entity
        val isCredit = entity.transactionType in setOf("upi_credit", "credit") ||
            entity.transactionCategory == "refund"
        val isSpend = entity.smsType == "transaction" &&
            entity.transactionCategory !in setOf("refund", "upcoming", "unconfirmed", "informational") &&
            entity.transactionType !in setOf("internal_transfer", "card_bill_payment", "bill_pay")
        return entity.copy(
            isIncome = if (isCredit) behavior.incomeDefault ?: entity.isIncome else entity.isIncome,
            excludeFromExpense = if (isSpend) {
                behavior.excludeExpenseDefault ?: entity.excludeFromExpense
            } else {
                entity.excludeFromExpense
            },
        )
    }

    private suspend fun behaviorFor(pos: String?): MerchantBehaviorEntity? =
        Categories.merchantKeys(pos).firstNotNullOfOrNull { dao.merchantBehavior(it) }

    suspend fun ingest(
        sender: String,
        rawBody: String,
        smsTimeMs: Long,
        precomputedFingerprint: String? = null,
        notificationTitle: String? = null,
        mailEntryHint: String? = null,
    ): IngestReport = ingestInternal(
        sender = sender,
        rawBody = rawBody,
        smsTimeMs = smsTimeMs,
        precomputedFingerprint = precomputedFingerprint,
        lookups = null,
        dedupe = IngestDedupeIndex(dao),
        notificationTitle = notificationTitle,
        mailEntryHint = mailEntryHint,
    )

    /**
     * [lookups] is supplied by chunked scans; single messages build it lazily so
     * an ignored SMS never reads the behavior/PAN tables.
     */
    private suspend fun ingestInternal(
        sender: String,
        rawBody: String,
        smsTimeMs: Long,
        precomputedFingerprint: String?,
        lookups: IngestLookups?,
        dedupe: IngestDedupeIndex,
        notificationTitle: String? = null,
        mailEntryHint: String? = null,
    ): IngestReport {
        if (SmsTriage.isPromotionalSender(sender)) return IngestReport(IngestResult.IGNORED)
        val body = normalizeTransportBody(rawBody)
        val isGmailEmail = PaymentNotifications.isGmailEmailSender(sender)
        val isNotification = PaymentNotifications.isNotificationLikeSender(sender)
        val mailEntry = if (isNotification && PaymentNotifications.isMailSender(sender)) {
            val title = notificationTitle?.trim()?.takeIf { it.isNotEmpty() }
            mailEntryHint?.trim()?.takeIf { it.isNotEmpty() }
                ?: title?.let(MailSenderBanks::entryForSender)
                ?: MailSenderBanks.entryForBodyStart(body)
        } else {
            null
        }
        fun fingerprint(): String = precomputedFingerprint ?: SmsFingerprint.compute(sender, body, smsTimeMs)

        val primary = engine.parse(sender, body, smsTimeMs)
        val outcome: Outcome = if (isNotification &&
            (primary is Outcome.NoSenderRule || primary is Outcome.SenderNoPatternMatch)
        ) {
            if (mailEntry != null) {
                engine.parseByEntryName(body, mailEntry, smsTimeMs)
            } else {
                engine.parseByContent(body, smsTimeMs)
            }
        } else {
            primary
        }

        return when (outcome) {
            is Outcome.Parsed -> {
                val bodyHash = SmsDedupe.bodyHash(body)
                val identity = SmsIdentity(sender, body, smsTimeMs)
                val isBill = outcome.smsType == "statement" || outcome.transactionType == "bill_pay"
                val candidate = parsedLinkable(outcome, sender, body, smsTimeMs)
                if (isGmailEmail) {
                    // Gmail emails from distinct messages stay separate unless they share a reference;
                    // cross-channel pairing with SMS/notifications happens one-to-one in LinkEngine.
                    if (isGmailEmailDuplicate(candidate, smsTimeMs)) {
                        dao.markReviewParsed(fingerprint())
                        return IngestReport(IngestResult.TRANSACTION_DUPLICATE, outcome.smsType, isBill)
                    }
                } else if (isNotification && isNotificationDuplicate(
                        sender = sender,
                        body = body,
                        bodyHash = bodyHash,
                        candidate = candidate,
                        smsTimeMs = smsTimeMs,
                        dedupe = dedupe,
                    )
                ) {
                    dao.markReviewParsed(fingerprint())
                    return IngestReport(IngestResult.TRANSACTION_DUPLICATE, outcome.smsType, isBill)
                }
                // An SMS never yields to an earlier notification/email row with the same text: the SMS
                // is inserted and LinkEngine marks the mail row as the duplicate.
                if (!isGmailEmail && dedupe.transactions(bodyHash).any { existing ->
                        existing.patternUid != "manual" &&
                            (isNotification || !PaymentNotifications.isNotificationLikeSender(existing.sender)) &&
                            SmsDedupe.isDuplicate(
                                SmsIdentity(existing.sender, existing.body, existing.smsTimeMs),
                                identity,
                            )
                    }
                ) {
                    dao.markReviewParsed(fingerprint())
                    return IngestReport(IngestResult.TRANSACTION_DUPLICATE, outcome.smsType, isBill)
                }
                val effective = lookups ?: buildLookups()
                val categoryLabel = applySelfTransferMention(
                    categorize(
                        outcome.pos,
                        outcome.transactionType,
                        outcome.transactionCategory,
                        outcome.smsType,
                        effective,
                        body,
                    ),
                    body,
                    outcome.entry,
                    outcome.pan,
                    outcome.transactionCategory,
                    effective,
                )
                val parsed = TransactionEntity(
                    smsFingerprint = fingerprint(),
                    bodyHash = bodyHash,
                    sender = sender,
                    body = body,
                    amountPaise = outcome.amountPaise,
                    dateMs = outcome.dateMs ?: smsTimeMs,
                    smsTimeMs = smsTimeMs,
                    smsType = outcome.smsType,
                    pos = outcome.pos,
                    pan = outcome.pan,
                    accountBalancePaise = outcome.accountBalancePaise,
                    networkReferenceId = outcome.networkReferenceId,
                    transactionType = outcome.transactionType,
                    transactionCategory = outcome.transactionCategory,
                    patternUid = outcome.patternUid,
                    entry = outcome.entry,
                    category = categoryLabel.takeIf { it != Categories.UNCATEGORIZED },
                )
                val stored = applyBehaviorDefaults(parsed, effective)
                val insertedId = dao.insertTransaction(stored)
                if (insertedId != -1L) dedupe.rememberTransaction(stored.copy(id = insertedId))
                effective.rememberAccount(
                    entry = outcome.entry,
                    pan = outcome.pan,
                    smsType = outcome.smsType,
                    transactionType = outcome.transactionType,
                )
                if (insertedId == -1L) {
                    val existing = dao.transactionByFingerprint(parsed.smsFingerprint)
                    if (existing != null && existing.patternUid == "manual") {
                        val genericPos = setOf("debit card", "bank", "transfer", "upi", "spent", "payment", "card")
                        val existingPos = existing.pos?.trim()?.lowercase()
                        val rulePosWins = existingPos == null || existingPos in genericPos
                        dao.upgradeManualFromRule(
                            fingerprint = parsed.smsFingerprint,
                            smsType = outcome.smsType,
                            transactionType = outcome.transactionType,
                            transactionCategory = outcome.transactionCategory,
                            pos = if (rulePosWins) outcome.pos else null,
                            pan = outcome.pan,
                            accountBalancePaise = outcome.accountBalancePaise,
                            networkReferenceId = outcome.networkReferenceId,
                            entry = outcome.entry,
                            patternUid = outcome.patternUid,
                            category = categoryLabel.takeIf { it != Categories.UNCATEGORIZED },
                        )
                    } else {
                        dao.backfillV2Metadata(
                            fingerprint = parsed.smsFingerprint,
                            smsTimeMs = smsTimeMs,
                            dateMs = outcome.dateMs,
                            smsType = outcome.smsType,
                            pos = outcome.pos,
                            transactionType = outcome.transactionType,
                            transactionCategory = outcome.transactionCategory,
                            category = categoryLabel.takeIf { it != Categories.UNCATEGORIZED },
                            pan = outcome.pan,
                            accountBalancePaise = outcome.accountBalancePaise,
                            networkReferenceId = outcome.networkReferenceId,
                        )
                    }
                }
                dao.markReviewParsed(parsed.smsFingerprint)
                IngestReport(
                    result = if (insertedId != -1L) IngestResult.TRANSACTION_NEW else IngestResult.TRANSACTION_DUPLICATE,
                    smsType = outcome.smsType,
                    isBill = outcome.smsType == "statement" || outcome.transactionType == "bill_pay",
                )
            }

            is Outcome.NoSenderRule, is Outcome.SenderNoPatternMatch, is Outcome.MatchedNoAmount -> {
                if (isNotification) {
                    ingestUnparsedNotification(
                        primary = primary,
                        resolved = outcome,
                        sender = sender,
                        body = body,
                        smsTimeMs = smsTimeMs,
                        fingerprint = fingerprint(),
                        dedupe = dedupe,
                        mailEntry = mailEntry,
                        lookups = lookups,
                    )
                } else {
                    val reason = when (outcome) {
                        is Outcome.NoSenderRule -> "no_sender_rule"
                        is Outcome.SenderNoPatternMatch -> "sender_no_pattern_match"
                        else -> "matched_no_amount"
                    }
                    insertReview(fingerprint(), sender, body, smsTimeMs, reason, dedupe)
                }
            }

            // Blacklisted / personal / informational matches are not money events.
            else -> IngestReport(IngestResult.IGNORED)
        }
    }

    private fun parsedLinkable(
        outcome: Outcome.Parsed,
        sender: String,
        body: String,
        smsTimeMs: Long,
    ): LinkableTxn = LinkableTxn(
        id = 0L,
        entry = outcome.entry,
        sender = sender,
        amountPaise = outcome.amountPaise,
        dateMs = outcome.dateMs ?: smsTimeMs,
        smsTimeMs = smsTimeMs,
        smsType = outcome.smsType,
        pos = outcome.pos,
        pan = outcome.pan,
        transactionType = outcome.transactionType,
        transactionCategory = outcome.transactionCategory,
        networkReferenceId = outcome.networkReferenceId,
        accountBalancePaise = outcome.accountBalancePaise,
        body = body,
    )

    /**
     * A notification payment is a duplicate of an existing row when the same app
     * notification is reposted/updated (identical text close to the stored post
     * time, so re-reading a still-visible old notification on reconnect uses its
     * original post time and still dedupes), or matches an existing row by amount,
     * direction, account last-4, reference/time and payee rules. Same-channel
     * notifications without a shared reference never merge except that repost.
     */
    private suspend fun isNotificationDuplicate(
        sender: String,
        body: String,
        bodyHash: String,
        candidate: LinkableTxn,
        smsTimeMs: Long,
        dedupe: IngestDedupeIndex,
    ): Boolean {
        val normalized = SmsDedupe.normalizedBody(body)
        val repost = dedupe.transactions(bodyHash).any { existing ->
            PaymentNotifications.isNotificationSender(existing.sender) &&
                existing.sender == sender &&
                SmsDedupe.normalizedBody(existing.body) == normalized &&
                kotlin.math.abs(existing.smsTimeMs - smsTimeMs) <= PaymentNotifications.DUPLICATE_WINDOW_MS
        }
        if (repost) return true
        // Shared references may match a payment up to 24h apart; the 30-minute window is
        // applied inside PaymentDuplicate.matches for rows without a shared reference.
        val window = SmsDedupe.SAME_REF_WINDOW_MS
        val nearby = dao.transactionsByAmountAndTime(
            amountPaise = candidate.amountPaise,
            fromMs = smsTimeMs - window,
            toMs = smsTimeMs + window,
        )
        if (nearby.isEmpty()) return false
        // The same app updating its notification ("Paid" growing into "Paid. View receipt").
        val updated = nearby.any { existing ->
            existing.sender == sender &&
                existing.amountPaise == candidate.amountPaise &&
                kotlin.math.abs(existing.smsTimeMs - smsTimeMs) <= PaymentNotifications.DUPLICATE_WINDOW_MS &&
                SmsDedupe.normalizedBody(existing.body).let { it.contains(normalized) || normalized.contains(it) }
        }
        if (updated) return true
        return PaymentDuplicate.matchingNotificationTargets(nearby.map { it.toLinkable() }, candidate).isNotEmpty()
    }

    /** Email vs email only merges on a shared reference within 24h; distinct Gmail messages stay distinct. */
    private suspend fun isGmailEmailDuplicate(candidate: LinkableTxn, smsTimeMs: Long): Boolean {
        val window = SmsDedupe.SAME_REF_WINDOW_MS
        val nearby = dao.transactionsByAmountAndTime(
            amountPaise = candidate.amountPaise,
            fromMs = smsTimeMs - window,
            toMs = smsTimeMs + window,
        )
        if (nearby.isEmpty()) return false
        val candidateKey = PaymentDuplicate.keyOf(candidate)
        if (candidateKey.refs.isEmpty()) return false
        return nearby.asSequence()
            .map { it.toLinkable() }
            .filter { PaymentNotifications.isGmailEmailSender(it.sender) }
            .any { existing ->
                val key = PaymentDuplicate.keyOf(existing)
                key.refs.isNotEmpty() && key.refs.any { it in candidateKey.refs } &&
                    PaymentDuplicate.matches(key, candidateKey)
            }
    }

    /**
     * Last resort for a notification whose text no rule or content brand matched:
     * share parser fills a detected transaction when it sees amount + direction;
     * otherwise only a money event reaches Needs review, and the rest is dropped.
     */
    private suspend fun ingestUnparsedNotification(
        primary: Outcome,
        resolved: Outcome,
        sender: String,
        body: String,
        smsTimeMs: Long,
        fingerprint: String,
        dedupe: IngestDedupeIndex,
        mailEntry: String?,
        lookups: IngestLookups?,
    ): IngestReport {
        if (!PaymentNotifications.isReviewableMoneyEvent(sender, body)) {
            return IngestReport(IngestResult.IGNORED)
        }
        val share = parseSharedNotification(body, smsTimeMs)
        if (share != null) {
            return ingestSharedNotification(
                sender = sender,
                body = body,
                smsTimeMs = smsTimeMs,
                candidate = share,
                fingerprint = fingerprint,
                dedupe = dedupe,
                mailEntry = mailEntry,
                lookups = lookups,
            )
        }
        if (PaymentNotifications.isNotificationLikeSender(sender) &&
            TextTransactionParser.isNonPaymentNotice(body)
        ) {
            return IngestReport(IngestResult.IGNORED)
        }
        val reason = when {
            primary is Outcome.NoSenderRule -> "no_sender_rule"
            primary is Outcome.SenderNoPatternMatch -> "sender_no_pattern_match"
            primary is Outcome.MatchedNoAmount -> "matched_no_amount"
            resolved is Outcome.SenderNoPatternMatch -> "sender_no_pattern_match"
            resolved is Outcome.MatchedNoAmount -> "matched_no_amount"
            else -> "no_sender_rule"
        }
        return insertReview(fingerprint, sender, body, smsTimeMs, reason, dedupe)
    }

    private fun parseSharedNotification(body: String, smsTimeMs: Long): TextTransactionCandidate? {
        val zone = ZoneId.systemDefault()
        val referenceMs = if (smsTimeMs > 0L) smsTimeMs else System.currentTimeMillis()
        val today: LocalDate = Instant.ofEpochMilli(referenceMs).atZone(zone).toLocalDate()
        return TextTransactionParser.parse(body, today, strict = true)?.takeIf { it.amountPaise > 0L }
    }

    private suspend fun ingestSharedNotification(
        sender: String,
        body: String,
        smsTimeMs: Long,
        candidate: TextTransactionCandidate,
        fingerprint: String,
        dedupe: IngestDedupeIndex,
        mailEntry: String?,
        lookups: IngestLookups?,
    ): IngestReport {
        val bodyHash = SmsDedupe.bodyHash(body)
        val zone = ZoneId.systemDefault()
        val dateMs = candidate.date.atStartOfDay(zone).toInstant().toEpochMilli()
        val transactionType = candidate.transactionType
        val isCardRepayment = transactionType == "card_bill_payment"
        val pan = candidate.accountLast4 ?: candidate.cardLast4
        val effective = lookups ?: buildLookups()
        val isMail = PaymentNotifications.isMailSender(sender)
        val knownEntry = if (isMail && mailEntry == null) knownAccountEntry(pan, effective) else null
        val entry = mailEntry
            ?: knownEntry
            ?: engine.contentBrandFor(body)
            ?: PaymentNotifications.sourceLabel(sender)
            ?: sender
        val pos = if (isCardRepayment) TextTransactionParser.cardBillPos(entry) else candidate.payee
        val isCredit = !isCardRepayment && candidate.direction == TextTxDirection.INCOME
        val refundCategory = if (isCredit && candidate.category == Categories.REFUND) "refund" else null
        val baseCategory = if (isCardRepayment) {
            Categories.TRANSFERS
        } else {
            when {
                // Like SMS credits: money in counts as income only once the user (or learning) says so.
                isCredit && candidate.category in setOf(Categories.UNCATEGORIZED, Categories.INCOME) ->
                    Categories.CREDITS
                candidate.category != Categories.UNCATEGORIZED -> candidate.category
                else -> null
            }
        }
        val learnedCategory = Categories.merchantKeys(pos).firstNotNullOfOrNull { effective.learnedCategories[it] }
        val category = if (!isCardRepayment && learnedCategory != null && baseCategory != Categories.REFUND) {
            val learned = categorize(pos, transactionType, null, "transaction", effective, body)
            if (learned != Categories.UNCATEGORIZED) learned else baseCategory
        } else {
            baseCategory
        }
        val linkable = LinkableTxn(
            id = 0L,
            entry = entry,
            sender = sender,
            amountPaise = candidate.amountPaise,
            dateMs = dateMs,
            smsTimeMs = smsTimeMs,
            smsType = "transaction",
            pos = pos,
            pan = pan,
            transactionType = transactionType,
            transactionCategory = refundCategory,
            networkReferenceId = candidate.reference,
            body = body,
        )
        val duplicate = if (PaymentNotifications.isGmailEmailSender(sender)) {
            isGmailEmailDuplicate(linkable, smsTimeMs)
        } else {
            isNotificationDuplicate(sender, body, bodyHash, linkable, smsTimeMs, dedupe)
        }
        if (duplicate) {
            dao.markReviewParsed(fingerprint)
            return IngestReport(IngestResult.TRANSACTION_DUPLICATE, "transaction", false)
        }
        val entity = TransactionEntity(
            smsFingerprint = fingerprint,
            bodyHash = bodyHash,
            sender = sender,
            body = body,
            amountPaise = candidate.amountPaise,
            dateMs = dateMs,
            smsTimeMs = smsTimeMs,
            smsType = "transaction",
            pos = pos,
            pan = pan,
            networkReferenceId = candidate.reference,
            transactionType = transactionType,
            transactionCategory = refundCategory,
            patternUid = PATTERN_UID_NOTIFICATION_TEXT,
            entry = entry,
            isIncome = false,
            category = category,
        )
        val withBehavior = if (isCardRepayment) entity else applyBehaviorDefaults(entity, effective)
        val storedEntity = when {
            !withBehavior.isIncome && withBehavior.category == Categories.INCOME ->
                withBehavior.copy(category = Categories.CREDITS)
            withBehavior.isIncome && withBehavior.category == Categories.CREDITS ->
                withBehavior.copy(category = Categories.INCOME)
            else -> withBehavior
        }
        val insertedId = dao.insertTransaction(storedEntity)
        if (insertedId != -1L) dedupe.rememberTransaction(storedEntity.copy(id = insertedId))
        effective.rememberAccount(entry, pan, "transaction", transactionType)
        dao.markReviewParsed(fingerprint)
        return IngestReport(
            result = if (insertedId != -1L) IngestResult.TRANSACTION_NEW else IngestResult.TRANSACTION_DUPLICATE,
            smsType = "transaction",
            isBill = false,
        )
    }

    private fun knownAccountEntry(pan: String?, lookups: IngestLookups): String? {
        val last4 = pan?.filter(Char::isDigit)?.takeLast(4)?.takeIf { it.length == 4 } ?: return null
        return lookups.ownAccounts
            .asSequence()
            .filter { it.second?.filter(Char::isDigit)?.takeLast(4) == last4 }
            .map { it.first }
            .distinct()
            .singleOrNull()
    }

    private suspend fun insertReview(
        fingerprint: String,
        sender: String,
        body: String,
        smsTimeMs: Long,
        reason: String,
        dedupe: IngestDedupeIndex,
    ): IngestReport {
        val bodyHash = SmsDedupe.bodyHash(body)
        val identity = SmsIdentity(sender, body, smsTimeMs)
        val normalized = SmsDedupe.normalizedBody(body)
        val isGmailEmail = PaymentNotifications.isGmailEmailSender(sender)
        val duplicate = if (isGmailEmail) {
            // Reviews from distinct Gmail messages stay separate too; only a shared reference merges.
            val refs = SmsDedupe.refsOf(body)
            refs.isNotEmpty() && (
                dedupe.transactions(bodyHash).any { existing ->
                    PaymentNotifications.isGmailEmailSender(existing.sender) &&
                        SmsDedupe.refsOf(existing.body).any { it in refs }
                } || dedupe.reviews(bodyHash).any { existing ->
                    PaymentNotifications.isGmailEmailSender(existing.sender) &&
                        SmsDedupe.refsOf(existing.body).any { it in refs }
                }
            )
        } else {
            val notificationRepost = PaymentNotifications.isNotificationSender(sender) && (
                dedupe.transactions(bodyHash).any { existing ->
                    existing.sender == sender && SmsDedupe.normalizedBody(existing.body) == normalized
                } || dedupe.reviews(bodyHash).any { existing ->
                    existing.sender == sender && SmsDedupe.normalizedBody(existing.body) == normalized
                }
            )
            notificationRepost || dedupe.transactions(bodyHash).any { existing ->
                existing.patternUid != "manual" &&
                    SmsDedupe.isDuplicate(
                        SmsIdentity(existing.sender, existing.body, existing.smsTimeMs),
                        identity,
                    )
            } || dedupe.reviews(bodyHash).any { existing ->
                SmsDedupe.isDuplicate(
                    SmsIdentity(existing.sender, existing.body, existing.smsTimeMs),
                    identity,
                )
            }
        }
        if (duplicate) return IngestReport(IngestResult.NEEDS_REVIEW_DUPLICATE)
        val triageReason = SmsTriage.classifyNotification(sender, body)
        val entity = NeedsReviewEntity(
            smsFingerprint = fingerprint,
            bodyHash = bodyHash,
            sender = sender,
            body = body,
            reason = reason,
            smsTimeMs = smsTimeMs,
            dismissed = triageReason != null,
            dismissedReason = triageReason?.key,
        )
        val insertedId = dao.insertNeedsReview(entity)
        if (insertedId != -1L) dedupe.rememberReview(entity.copy(id = insertedId))
        return IngestReport(
            result = if (insertedId != -1L) IngestResult.NEEDS_REVIEW_NEW else IngestResult.NEEDS_REVIEW_DUPLICATE,
        )
    }

    companion object {
        const val PATTERN_UID_NOTIFICATION_TEXT = "notification_text"

        fun normalizeTransportBody(body: String): String = body.replace('\u000C', '\n')
    }
}
