package app.track.core.parser

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

object LinkKinds {
    const val REFUND = "refund"
    const val PEER_RETURN = "peer_return"
    const val BILL_CONFIRMATION = "bill_confirmation"
    const val CARD_REPAYMENT = "card_repayment"
    const val AUTOPAY_ALERT = "autopay_alert"
    const val UNCONFIRMED_RESOLVED = "unconfirmed_resolved"
    const val DUPLICATE_NOTICE = "duplicate_notice"
    const val BILL_SETTLED = "bill_settled"
    const val SELF_TRANSFER = "self_transfer"
    const val WALLET_TOPUP = "wallet_topup"
    const val SETTLEMENT = "settlement"
    const val PASS_THROUGH = "pass_through"
}

data class LinkableTxn(
    val id: Long,
    val entry: String,
    val sender: String,
    val amountPaise: Paise,
    val dateMs: Long,
    val smsTimeMs: Long,
    val smsType: String,
    val pos: String?,
    val pan: String?,
    val transactionType: String?,
    val transactionCategory: String?,
    val networkReferenceId: String? = null,
    val accountBalancePaise: Paise? = null,
    val linkedTxnId: Long? = null,
    val linkKind: String? = null,
    val linkLockedByUser: Boolean = false,
    val body: String? = null,
) {
    fun effectiveTimeMs(): Long = if (smsTimeMs > 0L) smsTimeMs else dateMs
}

private fun LinkableTxn.isHiddenDuplicateNotice(): Boolean =
    linkKind == LinkKinds.DUPLICATE_NOTICE && linkedTxnId != null

data class LinkProposal(
    val sourceId: Long,
    val targetId: Long,
    val kind: String,
)

private data class UpcomingObligationKey(
    val entry: String,
    val amountPaise: Paise,
    val dueDate: LocalDate,
    val pan: String?,
)

/**
 * Pure deterministic event-linking engine (P1.5).
 * Pairs refunds, peer send-backs, biller confirmations, and card-repayment sides
 * without touching rows already linked or explicitly unlinked by the user.
 */
object LinkEngine {

    private const val CLOCK_SKEW_MS = 5L * 60L * 1000L
    private const val CONFIRMATION_WINDOW_MS = 48L * 60L * 60L * 1000L
    private const val AGGREGATOR_BILL_WINDOW_MS = 5L * 60L * 1000L
    private const val PEER_RETURN_WINDOW_MS = 7L * 24L * 60L * 60L * 1000L
    private const val REFUND_WINDOW_MS = 90L * 24L * 60L * 60L * 1000L
    private const val AUTOPAY_GRACE_MS = 48L * 60L * 60L * 1000L
    private const val DUPLICATE_NOTICE_WINDOW_MS = 48L * 60L * 60L * 1000L
    private const val BILL_SETTLEMENT_WINDOW_MS = 45L * 24L * 60L * 60L * 1000L
    private const val BILL_STATEMENT_REPLACE_WINDOW_MS = 25L * 24L * 60L * 60L * 1000L
    private const val BILL_STATEMENT_DUE_GAP_MS = 15L * 24L * 60L * 60L * 1000L
    private const val CARD_STATEMENT_TOLERANCE_PAISE = 100L
    private const val SELF_TRANSFER_WINDOW_MS = 6L * 60L * 60L * 1000L
    private const val WALLET_REFUND_WINDOW_MS = 72L * 60L * 60L * 1000L
    private const val CROSS_BANK_CREDIT_WINDOW_MS = 10L * 60L * 1000L
    private val crossBankIgnoredCreditCategories = setOf(
        "refund", "upcoming", "unconfirmed", "autopay",
        "phonepe_settlement", "googlepay_settlement", "paytm_settlement",
        "phonepe_receipt", "googlepay_receipt",
    )

    private val spendTypes = setOf("upi", "credit_card", "debit_card", "imps")
    private val settlementCategories = setOf("phonepe_settlement", "googlepay_settlement", "paytm_settlement")
    private val receiptCategories = setOf("phonepe_receipt", "googlepay_receipt")
    private val bankDebitTypes = setOf("upi", "imps", "debit_card")
    private val creditTypes = setOf("upi_credit", "credit")
    private val strongSelfTransferMarkers = listOf(
        "mobile linked", "mobile-linked", "self transfer", "own account",
        "own a/c", "own ac", "to self", "from self", "selfft",
    )
    private val upiRefPatterns = listOf(
        Regex("""(?i)\bUPI\s*Ref(?:\s*no\.?)?\s*[:\-]?\s*(\d{6,})"""),
        Regex("""(?i)\bUPI\s*[/:\-]\s*(?:(?:P2A|P2M|P2P)\s*[/:\-]\s*)?(\d{6,})"""),
        Regex("""(?i)\b(?:RRN|Ref(?:erence)?|Txn(?:\s*ID)?)(?:\s*No\.?)?\s*[:\-#]?\s*(\d{6,})"""),
    )
    private val standaloneUpiRef = Regex("""\b(\d{12})\b""")
    private val aggregatorFirstTokens = setOf(
        "slice", "cred", "paytm", "phonepe", "gpay", "bhim", "bbps",
        "mobikwik", "freecharge",
    )
    private val aggregatorPhrases = setOf("google pay", "amazon pay", "bharat billpay")
    private val sliceSuffixes = setOf(
        "small", "fin", "finance", "card", "credit", "payments", "payment", "india",
    )
    private val honorifics = setOf("mr", "ms", "mrs", "miss", "dr", "shri", "smt", "so")
    private val feeMarker = Regex("""\b(fee|fees|charges|annual\s+maintenance|amc)\b""", RegexOption.IGNORE_CASE)

    fun findLinks(
        transactions: List<LinkableTxn>,
        ownTransferNames: Set<String> = emptySet(),
    ): List<LinkProposal> {
        val allSorted = transactions.sortedBy { it.effectiveTimeMs() }
        val proposals = mutableListOf<LinkProposal>()
        val lockedIds = allSorted.filter { it.linkLockedByUser }.map { it.id }.toSet()
        val alreadyLinkedSourceIds = allSorted.filter { it.linkedTxnId != null }.map { it.id }.toMutableSet()
        val alreadyTargetedIds = allSorted.mapNotNull { it.linkedTxnId }.toMutableSet()
        val linksPointingTo = allSorted.filter { it.linkedTxnId != null }.groupBy { it.linkedTxnId!! }
        val currentLinkTarget = HashMap<Long, Long>()
        for (tx in allSorted) {
            tx.linkedTxnId?.let { currentLinkTarget[tx.id] = it }
        }

        fun isAvailable(tx: LinkableTxn): Boolean =
            tx.id !in lockedIds && tx.id !in alreadyLinkedSourceIds && tx.id !in alreadyTargetedIds

        fun record(source: LinkableTxn, target: LinkableTxn, kind: String) {
            proposals += LinkProposal(sourceId = source.id, targetId = target.id, kind = kind)
            alreadyLinkedSourceIds += source.id
            alreadyTargetedIds += target.id
        }

        fun repointCardRepaymentSources(oldTargetId: Long, newTarget: LinkableTxn) {
            for (source in linksPointingTo[oldTargetId].orEmpty()) {
                if (source.linkKind != LinkKinds.CARD_REPAYMENT) continue
                if (source.linkLockedByUser || source.id in lockedIds) continue
                if (currentLinkTarget[source.id] != oldTargetId) continue
                proposals += LinkProposal(sourceId = source.id, targetId = newTarget.id, kind = LinkKinds.CARD_REPAYMENT)
                currentLinkTarget[source.id] = newTarget.id
                alreadyLinkedSourceIds += source.id
            }
        }

        // 0. Mail copies -> real rows, one-to-one: a notification row may hide under one
        // SMS row, and an email row may hide under at most one SMS/visible notification row.
        // Two equal Gmail messages stay two rows unless they share a reference (handled at ingest).
        val smsTargets = allSorted.filter { tx ->
            PaymentDuplicate.channelOf(tx.sender) == PaymentChannel.SMS &&
                tx.id !in lockedIds &&
                !tx.isHiddenDuplicateNotice()
        }
        val existingNoticeChildren = allSorted.filter { it.isHiddenDuplicateNotice() }
        val existingEmailsByTarget = HashMap<Long, Int>()
        val existingNotificationsByTarget = HashMap<Long, Int>()
        val notificationTargetByChild = HashMap<Long, Long>()
        for (child in existingNoticeChildren) {
            val targetId = child.linkedTxnId ?: continue
            when (PaymentDuplicate.channelOf(child.sender)) {
                PaymentChannel.GMAIL_EMAIL ->
                    existingEmailsByTarget[targetId] = (existingEmailsByTarget[targetId] ?: 0) + 1
                PaymentChannel.NOTIFICATION -> {
                    existingNotificationsByTarget[targetId] = (existingNotificationsByTarget[targetId] ?: 0) + 1
                    notificationTargetByChild[child.id] = targetId
                }
                PaymentChannel.SMS -> Unit
            }
        }

        // An email hidden under a notification still uses up the SMS row's single email slot
        // once that notification is (or becomes) hidden under the SMS.
        fun emailsAbsorbedBy(targetId: Long): Int {
            var total = existingEmailsByTarget[targetId] ?: 0
            val seen = HashSet<Long>()
            val queue = ArrayDeque<Long>()
            queue += targetId
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                if (!seen.add(current)) continue
                for ((child, parent) in notificationTargetByChild) {
                    if (parent != current) continue
                    total += existingEmailsByTarget[child] ?: 0
                    queue += child
                }
            }
            return total
        }

        val notificationRows = allSorted
            .filter { PaymentDuplicate.channelOf(it.sender) == PaymentChannel.NOTIFICATION }
            .sortedWith(compareBy({ it.effectiveTimeMs() }, { it.id }))
        val availableNotifications = notificationRows.filter { notification ->
            // A notification may already be the target of an email; it still hides under an SMS.
            notification.transactionType != "card_bill_payment" &&
                notification.id !in lockedIds &&
                notification.linkedTxnId == null &&
                notification.id !in alreadyLinkedSourceIds
        }
        val smsWithNotificationSlot = smsTargets
            .filter { (existingNotificationsByTarget[it.id] ?: 0) < 1 }
        val notificationPairs = DuplicatePairing.choose(
            sources = availableNotifications,
            targets = smsWithNotificationSlot,
            maxWindowMs = SmsDedupe.SAME_REF_WINDOW_MS,
            matches = { source, target ->
                PaymentDuplicate.matches(
                    PaymentDuplicate.keyOf(source),
                    PaymentDuplicate.keyOf(target),
                    ignorePayeeConflict = true,
                )
            },
        )
        for ((notification, match) in notificationPairs) {
            proposals += LinkProposal(
                sourceId = notification.id,
                targetId = match.id,
                kind = LinkKinds.DUPLICATE_NOTICE,
            )
            alreadyLinkedSourceIds += notification.id
            existingNotificationsByTarget[match.id] = (existingNotificationsByTarget[match.id] ?: 0) + 1
            notificationTargetByChild[notification.id] = match.id
            repointCardRepaymentSources(notification.id, match)
        }

        val cardNotificationCandidates = notificationRows.filter { notification ->
            notification.transactionType == "card_bill_payment" &&
                notification.id !in lockedIds &&
                !notification.isHiddenDuplicateNotice() &&
                notification.linkedTxnId == null &&
                notification.id !in alreadyLinkedSourceIds
        }
        val cardNotificationPairs = ArrayList<Pair<LinkableTxn, LinkableTxn>>()
        for (notification in cardNotificationCandidates) {
            for (sms in smsTargets) {
                if (sms.transactionType != "card_bill_payment") continue
                if ((existingNotificationsByTarget[sms.id] ?: 0) >= 1) continue
                if (PaymentDuplicate.matchesCardRepayment(notification, sms)) {
                    cardNotificationPairs += notification to sms
                }
            }
        }
        cardNotificationPairs.sortWith(
            compareBy<Pair<LinkableTxn, LinkableTxn>> {
                abs(it.first.effectiveTimeMs() - it.second.effectiveTimeMs())
            }.thenBy { it.first.id }.thenBy { it.second.id },
        )
        val usedCardNotificationIds = HashSet<Long>()
        for ((notification, sms) in cardNotificationPairs) {
            if (notification.id in usedCardNotificationIds) continue
            if ((existingNotificationsByTarget[sms.id] ?: 0) >= 1) continue
            usedCardNotificationIds += notification.id
            proposals += LinkProposal(
                sourceId = notification.id,
                targetId = sms.id,
                kind = LinkKinds.DUPLICATE_NOTICE,
            )
            alreadyLinkedSourceIds += notification.id
            existingNotificationsByTarget[sms.id] = (existingNotificationsByTarget[sms.id] ?: 0) + 1
            notificationTargetByChild[notification.id] = sms.id
            repointCardRepaymentSources(notification.id, sms)
        }

        val emailAbsorbers = allSorted.filter { tx ->
            when (PaymentDuplicate.channelOf(tx.sender)) {
                PaymentChannel.SMS -> tx.id !in lockedIds && !tx.isHiddenDuplicateNotice()
                PaymentChannel.NOTIFICATION ->
                    tx.id !in lockedIds &&
                        !tx.isHiddenDuplicateNotice() &&
                        tx.id !in alreadyLinkedSourceIds &&
                        tx.linkedTxnId == null
                PaymentChannel.GMAIL_EMAIL -> false
            }
        }
        val emailRows = allSorted
            .filter { PaymentDuplicate.channelOf(it.sender) == PaymentChannel.GMAIL_EMAIL }
            .sortedWith(compareBy({ it.effectiveTimeMs() }, { it.id }))
        val availableEmails = emailRows.filter { email ->
            email.transactionType != "card_bill_payment" && isAvailable(email)
        }
        val absorbersWithEmailSlot = emailAbsorbers.filter { absorber ->
            when (PaymentDuplicate.channelOf(absorber.sender)) {
                PaymentChannel.SMS -> emailsAbsorbedBy(absorber.id) < 1
                PaymentChannel.NOTIFICATION -> (existingEmailsByTarget[absorber.id] ?: 0) < 1
                else -> false
            }
        }
        val emailPairs = DuplicatePairing.choose(
            sources = availableEmails,
            targets = absorbersWithEmailSlot,
            maxWindowMs = SmsDedupe.SAME_REF_WINDOW_MS,
            matches = { email, absorber ->
                PaymentDuplicate.matches(
                    PaymentDuplicate.keyOf(email),
                    PaymentDuplicate.keyOf(absorber),
                    ignorePayeeConflict = true,
                )
            },
        )
        for ((email, match) in emailPairs) {
            proposals += LinkProposal(
                sourceId = email.id,
                targetId = match.id,
                kind = LinkKinds.DUPLICATE_NOTICE,
            )
            alreadyLinkedSourceIds += email.id
            existingEmailsByTarget[match.id] = (existingEmailsByTarget[match.id] ?: 0) + 1
            repointCardRepaymentSources(email.id, match)
        }

        fun cardEmailTargetedOnlyByCardRepayment(email: LinkableTxn): Boolean {
            if (email.id !in alreadyTargetedIds) return true
            val targeting = linksPointingTo[email.id].orEmpty()
            if (targeting.isEmpty()) return true
            return targeting.all { it.linkKind == LinkKinds.CARD_REPAYMENT && !it.linkLockedByUser }
        }

        fun cardEmailSlotExhausted(target: LinkableTxn): Boolean = when (PaymentDuplicate.channelOf(target.sender)) {
            PaymentChannel.SMS -> emailsAbsorbedBy(target.id) >= 1
            PaymentChannel.NOTIFICATION -> (existingEmailsByTarget[target.id] ?: 0) >= 1
            else -> true
        }

        val cardEmailCandidates = emailRows.filter { email ->
            email.transactionType == "card_bill_payment" &&
                email.id !in lockedIds &&
                !email.isHiddenDuplicateNotice() &&
                email.linkedTxnId == null &&
                email.id !in alreadyLinkedSourceIds &&
                cardEmailTargetedOnlyByCardRepayment(email)
        }
        val cardEmailAbsorbers = emailAbsorbers.filter { it.transactionType == "card_bill_payment" }
        val cardEmailPairs = ArrayList<Pair<LinkableTxn, LinkableTxn>>()
        for (email in cardEmailCandidates) {
            for (absorber in cardEmailAbsorbers) {
                if (cardEmailSlotExhausted(absorber)) continue
                if (PaymentDuplicate.matchesCardRepayment(email, absorber)) {
                    cardEmailPairs += email to absorber
                }
            }
        }
        cardEmailPairs.sortWith(
            compareBy<Pair<LinkableTxn, LinkableTxn>> {
                abs(it.first.effectiveTimeMs() - it.second.effectiveTimeMs())
            }.thenBy { it.first.id }.thenBy { it.second.id },
        )
        val usedCardEmailIds = HashSet<Long>()
        for ((email, absorber) in cardEmailPairs) {
            if (email.id in usedCardEmailIds) continue
            if (cardEmailSlotExhausted(absorber)) continue
            usedCardEmailIds += email.id
            proposals += LinkProposal(
                sourceId = email.id,
                targetId = absorber.id,
                kind = LinkKinds.DUPLICATE_NOTICE,
            )
            alreadyLinkedSourceIds += email.id
            existingEmailsByTarget[absorber.id] = (existingEmailsByTarget[absorber.id] ?: 0) + 1
            repointCardRepaymentSources(email.id, absorber)
        }

        // 0b. Cross-bank credit copies: a UPI credit can arrive both from the account's own
        // bank and from a UPI app/PSP bank (e.g. GPay through SBI for a Kotak account). Both
        // alerts carry the same amount, account last 4 and payer within minutes, but their
        // reference numbers differ. Keep the account bank's row and hide the copy.
        val crossBankCopies = findCrossBankCreditCopies(allSorted, ::isAvailable)
        for (proposal in crossBankCopies) {
            proposals += proposal
            alreadyLinkedSourceIds += proposal.sourceId
        }

        val sorted = allSorted.filterNot { PaymentNotifications.isNotificationLikeSender(it.sender) }
        val byAmount = sorted.groupBy { it.amountPaise }
        val txnsByEntry = sorted.filter { it.smsType == "transaction" }.groupBy { it.entry }
        val utilityBillPays = sorted.filter { it.smsType == "transaction" && it.transactionType == "bill_pay" }
        val eligibleStatements = sorted.filter {
            it.smsType == "statement" &&
                (it.transactionType == null || it.transactionType == "utility_bill")
        }
        val statementsByEntry = eligibleStatements.groupBy { it.entry }
        val cardRepaymentTargetIds = allSorted
            .filter { it.linkKind == LinkKinds.CARD_REPAYMENT }
            .mapNotNull { it.linkedTxnId }
            .toMutableSet()
        val cardRepaymentWithDebit = allSorted
            .filter { it.linkKind == LinkKinds.CARD_REPAYMENT && it.linkedTxnId != null }
            .mapTo(HashSet()) { it.linkedTxnId!! }

        // 1. Card bill payment pairs: bank debit (e.g. ICICI -> "slice small fin") <-> card_bill_payment.
        // Mail/notification card repayments are valid targets too, but only while visible.
        val cardRepaymentRows = allSorted.filter { tx ->
            tx.smsType == "transaction" &&
                tx.transactionType == "card_bill_payment" &&
                !tx.isHiddenDuplicateNotice()
        }
        for (cardRepayment in cardRepaymentRows) {
            if (cardRepayment.id in lockedIds) continue
            if (cardRepayment.linkedTxnId != null || cardRepayment.linkKind != null) continue
            if (cardRepayment.id in alreadyLinkedSourceIds) continue
            if (cardRepayment.id in cardRepaymentWithDebit) continue

            val targetDebit = byAmount[cardRepayment.amountPaise].orEmpty()
                .filter { candidate ->
                    val sameBankBlankPos = candidate.pos.isNullOrBlank() && candidate.entry == cardRepayment.entry
                    val withinWindow =
                        abs(cardRepayment.effectiveTimeMs() - candidate.effectiveTimeMs()) <= CONFIRMATION_WINDOW_MS
                    val sameDay = sameLocalDay(cardRepayment.dateMs, candidate.dateMs) ||
                        sameLocalDay(cardRepayment.effectiveTimeMs(), candidate.effectiveTimeMs())
                    candidate.id != cardRepayment.id &&
                        isAvailable(candidate) &&
                        candidate.smsType == "transaction" &&
                        candidate.transactionType in bankDebitTypes &&
                        (withinWindow || (sameBankBlankPos && sameDay)) &&
                        (issuerMatches(candidate.pos, cardRepayment.entry) || sameBankBlankPos)
                }
                .minByOrNull { abs(cardRepayment.effectiveTimeMs() - it.effectiveTimeMs()) }

            if (targetDebit != null) {
                record(source = targetDebit, target = cardRepayment, kind = LinkKinds.CARD_REPAYMENT)
                cardRepaymentTargetIds += cardRepayment.id
            }
        }

        // 2. Biller confirmation -> payment debit (e.g. TPOWER "payment successful" -> ICICI/Slice debit).
        for (billerConfirm in sorted) {
            if (billerConfirm.smsType != "transaction" || billerConfirm.transactionType != "bill_pay") continue
            if (!isAvailable(billerConfirm)) continue

            val targetDebit = byAmount[billerConfirm.amountPaise].orEmpty()
                .filter { candidate ->
                    val diffMs = abs(billerConfirm.effectiveTimeMs() - candidate.effectiveTimeMs())
                    val nameOrAggregatorMatch = (diffMs <= CONFIRMATION_WINDOW_MS && billerMatches(candidate.pos, billerConfirm.entry, billerConfirm.pos)) ||
                        (diffMs <= AGGREGATOR_BILL_WINDOW_MS && isAggregatorPos(candidate.pos))
                    candidate.id != billerConfirm.id &&
                        isAvailable(candidate) &&
                        candidate.smsType == "transaction" &&
                        candidate.transactionType in spendTypes &&
                        candidate.transactionCategory != "upcoming" &&
                        candidate.transactionCategory != "unconfirmed" &&
                        candidate.entry != billerConfirm.entry &&
                        nameOrAggregatorMatch
                }
                .minByOrNull { candidate ->
                    val direct = if (billerMatches(candidate.pos, billerConfirm.entry, billerConfirm.pos)) 0 else 1
                    direct * 1_000_000_000L + abs(billerConfirm.effectiveTimeMs() - candidate.effectiveTimeMs())
                }

            if (targetDebit != null) {
                record(source = billerConfirm, target = targetDebit, kind = LinkKinds.BILL_CONFIRMATION)
            }
        }

        // 2b. Self transfer: debit from one own account -> credit in another own account.
        for (credit in sorted) {
            if (credit.smsType != "transaction" ||
                credit.transactionType !in creditTypes ||
                credit.transactionCategory == "refund" ||
                credit.transactionCategory in settlementCategories
            ) {
                continue
            }
            if (!isAvailable(credit)) continue
            val creditPos = credit.pos?.trim()?.lowercase()
            val creditText = listOfNotNull(credit.pos, credit.body)
                .joinToString(" ")
                .lowercase()
            val strongCredit = strongSelfTransferMarkers.any { creditText.contains(it) }
            val creditTimeMs = credit.effectiveTimeMs()
            val creditRef = upiRefOf(credit)

            val targetDebit = byAmount[credit.amountPaise].orEmpty()
                .filter { candidate ->
                    candidate.id != credit.id &&
                        isAvailable(candidate) &&
                        candidate.smsType == "transaction" &&
                        isSelfTransferDebitCandidate(candidate) &&
                        candidate.transactionCategory !in setOf("autopay", "upcoming", "unconfirmed", "refund") &&
                        differentOwnAccounts(candidate, credit) &&
                        abs(candidate.effectiveTimeMs() - creditTimeMs) <= SELF_TRANSFER_WINDOW_MS &&
                        (
                            (creditRef != null && upiRefOf(candidate) == creditRef) ||
                                (
                                    !Categories.isKnownMerchant(candidate.pos) &&
                                        selfTransferSideMatch(candidate, credit, creditPos, strongCredit, ownTransferNames)
                                    )
                            )
                }
                .minByOrNull { abs(it.effectiveTimeMs() - creditTimeMs) }

            if (targetDebit != null) {
                record(source = targetDebit, target = credit, kind = LinkKinds.SELF_TRANSFER)
            }
        }

        // 2c. Wallet top-up: railway wallet credit <-> funding bank UPI debit (same amount,
        // within the self-transfer window). The wallet credit is a transfer; the funding debit
        // is hidden so the later RWallet spend stays the only travel expense.
        for (walletCredit in sorted) {
            if (walletCredit.smsType != "transaction" ||
                walletCredit.transactionType != "internal_transfer" ||
                walletCredit.transactionCategory in receiptCategories
            ) {
                continue
            }
            if (!isAvailable(walletCredit)) continue
            val walletText = listOfNotNull(walletCredit.pos, walletCredit.body)
                .joinToString(" ")
                .lowercase()
            if (!walletText.contains("rwallet")) continue

            val fundingDebit = byAmount[walletCredit.amountPaise].orEmpty()
                .filter { candidate ->
                    candidate.id != walletCredit.id &&
                        isAvailable(candidate) &&
                        candidate.smsType == "transaction" &&
                        candidate.transactionType in bankDebitTypes &&
                        candidate.transactionCategory !in setOf("autopay", "upcoming", "unconfirmed", "refund") &&
                        candidate.entry != walletCredit.entry &&
                        abs(candidate.effectiveTimeMs() - walletCredit.effectiveTimeMs()) <= SELF_TRANSFER_WINDOW_MS &&
                        railwayWalletFundingMatches(candidate.pos)
                }
                .minByOrNull { abs(it.effectiveTimeMs() - walletCredit.effectiveTimeMs()) }

            if (fundingDebit != null) {
                record(source = fundingDebit, target = walletCredit, kind = LinkKinds.WALLET_TOPUP)
            }
        }

        // 2d. RWallet refund: railway wallet credit -> preceding RWallet spend debit
        // of the same amount within 72 hours. Top-up linking above keeps priority.
        for (walletRefund in sorted) {
            if (walletRefund.smsType != "transaction" ||
                walletRefund.transactionType != "internal_transfer"
            ) {
                continue
            }
            if (!isAvailable(walletRefund)) continue
            val refundText = listOfNotNull(walletRefund.pos, walletRefund.body)
                .joinToString(" ")
                .lowercase()
            if (!refundText.contains("rwallet")) continue
            val refundTimeMs = walletRefund.effectiveTimeMs()

            val targetDebit = byAmount[walletRefund.amountPaise].orEmpty()
                .filter { candidate ->
                    val debitTimeMs = candidate.effectiveTimeMs()
                    candidate.id != walletRefund.id &&
                        isAvailable(candidate) &&
                        candidate.smsType == "transaction" &&
                        candidate.transactionType == "wallet" &&
                        listOfNotNull(candidate.pos, candidate.body)
                            .joinToString(" ")
                            .lowercase()
                            .contains("rwallet") &&
                        debitTimeMs <= refundTimeMs &&
                        refundTimeMs - debitTimeMs <= WALLET_REFUND_WINDOW_MS
                }
                .maxByOrNull { it.effectiveTimeMs() }

            if (targetDebit != null) {
                record(source = walletRefund, target = targetDebit, kind = LinkKinds.REFUND)
            }
        }

        // 3. Explicit refund -> original spend debit (within 90 days).
        for (refund in sorted) {
            if (refund.smsType != "transaction" || refund.transactionCategory != "refund") continue
            if (!isAvailable(refund)) continue

            val targetDebit = byAmount[refund.amountPaise].orEmpty()
                .filter { candidate ->
                    candidate.id != refund.id &&
                        isAvailable(candidate) &&
                        candidate.smsType == "transaction" &&
                        candidate.transactionType in spendTypes &&
                        candidate.transactionCategory != "upcoming" &&
                        candidate.transactionCategory != "unconfirmed" &&
                        isPreceding(parent = candidate, child = refund, maxWindowMs = REFUND_WINDOW_MS) &&
                        refundMatches(candidate, refund)
                }
                .maxByOrNull { it.effectiveTimeMs() }

            if (targetDebit != null) {
                record(source = refund, target = targetDebit, kind = LinkKinds.REFUND)
            }
        }

        // 4. Peer send-back: upi_credit from Person X -> upi debit to Person X (within 7 days).
        for (credit in sorted) {
            if (credit.smsType != "transaction" ||
                credit.transactionType != "upi_credit" ||
                credit.transactionCategory == "refund"
            ) {
                continue
            }
            if (!isAvailable(credit)) continue
            val creditPos = credit.pos?.takeIf { it.isNotBlank() } ?: continue

            val matches = byAmount[credit.amountPaise].orEmpty().filter { candidate ->
                candidate.id != credit.id &&
                    isAvailable(candidate) &&
                    candidate.smsType == "transaction" &&
                    candidate.transactionType == "upi" &&
                    candidate.transactionCategory !in setOf("autopay", "upcoming", "unconfirmed") &&
                    isPreceding(parent = candidate, child = credit, maxWindowMs = PEER_RETURN_WINDOW_MS) &&
                    personNamesMatch(candidate.pos, creditPos)
            }

            // Pick closest preceding debit only if all matches refer to the same person (ambiguity guard).
            val distinctPayees = matches.map { normalizeNameTokens(it.pos.orEmpty()).sorted() }.distinct()
            if (distinctPayees.size == 1) {
                val targetDebit = matches.maxByOrNull { it.effectiveTimeMs() }
                if (targetDebit != null) {
                    record(source = credit, target = targetDebit, kind = LinkKinds.PEER_RETURN)
                }
            }
        }

        // 5. AutoPay alert -> actual AutoPay debit ("will be debited Rs. 949 on 26 Nov for
        // UPI AutoPay towards X" pairs with "Successfully paid Rs. 949 ... via UPI AutoPay").
        // Runs last: money-event links keep priority over alert annotations.
        for (alert in sorted) {
            if (alert.smsType != "transaction" || alert.transactionCategory != "upcoming") continue
            if (!isAvailable(alert)) continue

            val scheduledMs = alert.dateMs.takeIf { it > 0L } ?: alert.effectiveTimeMs()
            val alertPayee = alert.pos?.takeIf { it.isNotBlank() }

            val candidates = byAmount[alert.amountPaise].orEmpty().filter { candidate ->
                candidate.id != alert.id &&
                    isAvailable(candidate) &&
                    candidate.smsType == "transaction" &&
                    candidate.transactionType in bankDebitTypes &&
                    candidate.transactionCategory != "upcoming" &&
                    candidate.entry == alert.entry &&
                    candidate.effectiveTimeMs() >= scheduledMs - CLOCK_SKEW_MS &&
                    candidate.effectiveTimeMs() <= scheduledMs + AUTOPAY_GRACE_MS
            }
            val explicitAutopay = candidates
                .filter { it.transactionCategory == "autopay" && (alertPayee == null || tokensOverlap(alertPayee, it.pos.orEmpty())) }
                .minByOrNull { abs(it.effectiveTimeMs() - scheduledMs) }
            val target = explicitAutopay ?: candidates
                .filter { alertPayee != null && tokensOverlap(alertPayee, it.pos.orEmpty()) }
                .minByOrNull { abs(it.effectiveTimeMs() - scheduledMs) }

            if (target != null) {
                record(source = alert, target = target, kind = LinkKinds.AUTOPAY_ALERT)
            }
        }

        // 5b. Repeated upcoming reminders (same EMI/auto-debit notice sent many times):
        // hide all but one alert per obligation. Runs after AutoPay matching so an alert
        // already linked to a real debit survives with that link.
        val scheduledUpcoming = sorted.filter {
            it.smsType == "transaction" &&
                it.transactionCategory == "upcoming" &&
                it.dateMs > 0L
        }
        val upcomingByObligation = scheduledUpcoming.groupBy { alert ->
            UpcomingObligationKey(
                entry = alert.entry,
                amountPaise = alert.amountPaise,
                dueDate = localDayOf(alert.dateMs),
                pan = alert.pan?.trim()?.takeIf { it.isNotEmpty() },
            )
        }
        for ((_, group) in upcomingByObligation) {
            if (group.size < 2) continue
            val unlocked = group.filter { it.id !in lockedIds }
            val linkedAnchor = unlocked
                .filter { it.id in alreadyLinkedSourceIds && it.linkKind != LinkKinds.DUPLICATE_NOTICE }
                .maxByOrNull { it.effectiveTimeMs() }
            val anchor = linkedAnchor
                ?: unlocked.filter { isAvailable(it) }.maxByOrNull { it.effectiveTimeMs() }
                ?: continue
            for (alert in group) {
                if (alert.id == anchor.id || !isAvailable(alert)) continue
                record(source = alert, target = anchor, kind = LinkKinds.DUPLICATE_NOTICE)
            }
        }

        // 6. Fee-notice duplicate -> same-amount debit with a balance anchor. Banks sometimes
        // report one charge twice (generic "debit by transfer" plus an "annual maintenance
        // charges" notice); keep the balanced row and hide the notice.
        for (notice in sorted) {
            if (notice.smsType != "transaction" || notice.transactionType !in bankDebitTypes) continue
            if (!isAvailable(notice) || notice.accountBalancePaise != null) continue
            val noticePos = notice.pos?.takeIf { it.isNotBlank() } ?: continue
            if (!feeMarker.containsMatchIn(noticePos)) continue

            val targetDebit = byAmount[notice.amountPaise].orEmpty()
                .filter { candidate ->
                    candidate.id != notice.id &&
                        isAvailable(candidate) &&
                        candidate.smsType == "transaction" &&
                        candidate.transactionType in bankDebitTypes &&
                        candidate.entry == notice.entry &&
                        candidate.transactionCategory !in setOf("upcoming", "unconfirmed") &&
                        candidate.accountBalancePaise != null &&
                        abs(notice.effectiveTimeMs() - candidate.effectiveTimeMs()) <= DUPLICATE_NOTICE_WINDOW_MS
                }
                .minByOrNull { abs(notice.effectiveTimeMs() - it.effectiveTimeMs()) }

            if (targetDebit != null) {
                record(source = notice, target = targetDebit, kind = LinkKinds.DUPLICATE_NOTICE)
            }
        }

        // 7. Unconfirmed-debit notice -> matching real debit ("unable to confirm txn of Rs. X"
        // arrives alongside the actual debit SMS for the same payment; the notice row must not
        // linger as a ghost duplicate once the real debit is captured).
        for (unconfirmed in sorted) {
            if (unconfirmed.transactionCategory != "unconfirmed") continue
            if (!isAvailable(unconfirmed)) continue

            val targetDebit = byAmount[unconfirmed.amountPaise].orEmpty()
                .filter { candidate ->
                    candidate.id != unconfirmed.id &&
                        isAvailable(candidate) &&
                        candidate.smsType == "transaction" &&
                        candidate.transactionType in bankDebitTypes &&
                        candidate.transactionCategory != "unconfirmed" &&
                        candidate.transactionCategory != "upcoming" &&
                        candidate.entry == unconfirmed.entry &&
                        abs(unconfirmed.effectiveTimeMs() - candidate.effectiveTimeMs()) <= CONFIRMATION_WINDOW_MS
                }
                .minByOrNull { abs(unconfirmed.effectiveTimeMs() - it.effectiveTimeMs()) }

            if (targetDebit != null) {
                record(source = unconfirmed, target = targetDebit, kind = LinkKinds.UNCONFIRMED_RESOLVED)
            }
        }

        // 8. Superseded statement -> latest statement in the same billing cycle (reminders or revised bill).
        // Runs before settlement so all reminders collapse into the surviving statement first.
        for (olderStmt in eligibleStatements) {
            if (!isAvailable(olderStmt)) continue

            val paymentPool = if (olderStmt.transactionType == "utility_bill") {
                utilityBillPays
            } else {
                txnsByEntry[olderStmt.entry].orEmpty()
            }
            val newerStmt = statementsByEntry[olderStmt.entry].orEmpty()
                .filter { candidate ->
                    candidate.id != olderStmt.id &&
                        candidate.id !in lockedIds &&
                        candidate.id !in alreadyLinkedSourceIds &&
                        ((olderStmt.pos != null && candidate.pos == olderStmt.pos) ||
                            (olderStmt.pos == null && candidate.amountPaise == olderStmt.amountPaise)) &&
                        accountNumbersMatch(olderStmt.pan, candidate.pan) &&
                        candidate.effectiveTimeMs() > olderStmt.effectiveTimeMs() &&
                        candidate.effectiveTimeMs() - olderStmt.effectiveTimeMs() <= BILL_STATEMENT_REPLACE_WINDOW_MS &&
                        (olderStmt.dateMs <= 0L || candidate.dateMs <= 0L ||
                            abs(candidate.dateMs - olderStmt.dateMs) <= BILL_STATEMENT_DUE_GAP_MS) &&
                        paymentPool.none { pay ->
                            pay.id !in lockedIds &&
                                pay.effectiveTimeMs() >= olderStmt.effectiveTimeMs() - CLOCK_SKEW_MS &&
                                pay.effectiveTimeMs() <= candidate.effectiveTimeMs() &&
                                statementPaymentMatches(olderStmt, pay)
                        }
                }
                .maxByOrNull { it.effectiveTimeMs() }

            if (newerStmt != null) {
                record(source = olderStmt, target = newerStmt, kind = LinkKinds.DUPLICATE_NOTICE)
            }
        }

        // 9. Bill statement -> matching biller payment confirmation or card repayment.
        // A card repayment may already be the target of its bank debit (CARD_REPAYMENT);
        // the statement still settles against that same repayment row.
        val cardStatementByPaymentId = sorted
            .filter { it.smsType == "transaction" && it.transactionType == "card_bill_payment" }
            .filter { payment ->
                payment.id !in lockedIds &&
                    payment.id !in alreadyLinkedSourceIds &&
                    (payment.id !in alreadyTargetedIds || payment.id in cardRepaymentTargetIds)
            }
            .mapNotNull { payment ->
                statementsByEntry[payment.entry].orEmpty().asSequence()
                    .filter { stmt ->
                        stmt.id != payment.id &&
                            stmt.id !in lockedIds &&
                            stmt.id !in alreadyLinkedSourceIds &&
                            payment.effectiveTimeMs() >= stmt.effectiveTimeMs() - CLOCK_SKEW_MS &&
                            payment.effectiveTimeMs() <= settlementCutoffMs(stmt) &&
                            statementPaymentMatches(stmt, payment)
                    }
                    .minByOrNull { abs(it.effectiveTimeMs() - payment.effectiveTimeMs()) }
                    ?.let { payment.id to it.id }
            }
            .toMap()

        for (billStmt in eligibleStatements) {
            if (billStmt.id in lockedIds || billStmt.id in alreadyLinkedSourceIds) continue

            val stmtIssuedMs = billStmt.effectiveTimeMs()
            val cutoffMs = settlementCutoffMs(billStmt)
            val candidatePool = (txnsByEntry[billStmt.entry].orEmpty() + utilityBillPays).distinctBy { it.id }

            val targetBillPay = candidatePool
                .filter { candidate ->
                    val targetAvailable = if (candidate.transactionType == "card_bill_payment") {
                        cardStatementByPaymentId[candidate.id] == billStmt.id &&
                            candidate.id !in alreadyLinkedSourceIds
                    } else {
                        candidate.id !in alreadyTargetedIds
                    }
                    candidate.id != billStmt.id &&
                        candidate.id !in lockedIds &&
                        targetAvailable &&
                        candidate.effectiveTimeMs() >= stmtIssuedMs - CLOCK_SKEW_MS &&
                        candidate.effectiveTimeMs() <= cutoffMs &&
                        statementPaymentMatches(billStmt, candidate)
                }
                .minByOrNull { abs(it.effectiveTimeMs() - stmtIssuedMs) }

            if (targetBillPay != null) {
                record(source = billStmt, target = targetBillPay, kind = LinkKinds.BILL_SETTLED)
            }
        }

        return proposals
    }

    private fun statementPaymentMatches(billStmt: LinkableTxn, candidate: LinkableTxn): Boolean {
        if (candidate.transactionType != "card_bill_payment" &&
            !accountNumbersMatch(billStmt.pan, candidate.pan)
        ) {
            return false
        }
        return when (candidate.transactionType) {
            "bill_pay" ->
                (candidate.entry == billStmt.entry || billerMatches(billStmt.pos, candidate.entry, candidate.pos)) &&
                    withinBillTolerance(billStmt.amountPaise, candidate.amountPaise)
            "card_bill_payment" ->
                billStmt.transactionType != "utility_bill" &&
                    candidate.entry == billStmt.entry &&
                    abs(billStmt.amountPaise - candidate.amountPaise) <= CARD_STATEMENT_TOLERANCE_PAISE &&
                    (candidate.pan.isNullOrBlank() || accountNumbersMatch(billStmt.pan, candidate.pan))
            else -> false
        }
    }

    private fun settlementCutoffMs(stmt: LinkableTxn): Long {
        val issuedMs = stmt.effectiveTimeMs()
        return maxOf(
            stmt.dateMs + 14L * 24L * 60L * 60L * 1000L,
            issuedMs + BILL_SETTLEMENT_WINDOW_MS,
        ).coerceAtMost(issuedMs + BILL_SETTLEMENT_WINDOW_MS)
    }

    private fun accountNumbersMatch(a: String?, b: String?): Boolean {
        val da = a?.filter(Char::isDigit).orEmpty()
        val db = b?.filter(Char::isDigit).orEmpty()
        if (da == db) return true
        if (da.length >= 2 && db.length >= 2) {
            return (da.length < db.length && db.endsWith(da)) ||
                (db.length < da.length && db.endsWith(db))
        }
        return false
    }

    private fun findCrossBankCreditCopies(
        allRows: List<LinkableTxn>,
        isAvailable: (LinkableTxn) -> Boolean,
    ): List<LinkProposal> {
        val creditRows = allRows.filter { tx ->
            isAvailable(tx) &&
                tx.smsType == "transaction" &&
                tx.transactionType in creditTypes &&
                tx.transactionCategory !in crossBankIgnoredCreditCategories &&
                PaymentDuplicate.channelOf(tx.sender) == PaymentChannel.SMS &&
                PaymentDuplicate.panLast4(tx.pan) != null &&
                !tx.pos.isNullOrBlank()
        }
        if (creditRows.size < 2) return emptyList()

        val components = ArrayList<List<LinkableTxn>>()
        val groups = creditRows.groupBy { it.amountPaise to PaymentDuplicate.panLast4(it.pan) }
        for ((_, rows) in groups) {
            if (rows.size < 2) continue
            val sortedRows = rows.sortedWith(compareBy({ it.effectiveTimeMs() }, { it.id }))
            val adjacency = HashMap<Int, MutableList<Int>>()
            for (i in sortedRows.indices) {
                var j = i + 1
                while (j < sortedRows.size &&
                    sortedRows[j].effectiveTimeMs() - sortedRows[i].effectiveTimeMs() <= CROSS_BANK_CREDIT_WINDOW_MS
                ) {
                    if (isCrossBankCreditMirror(sortedRows[i], sortedRows[j])) {
                        adjacency.getOrPut(i) { ArrayList() } += j
                        adjacency.getOrPut(j) { ArrayList() } += i
                    }
                    j++
                }
            }
            val visited = HashSet<Int>()
            for (i in sortedRows.indices) {
                if (i !in adjacency || i in visited) continue
                val component = ArrayList<LinkableTxn>()
                val queue = ArrayDeque<Int>()
                queue += i
                visited += i
                while (queue.isNotEmpty()) {
                    val index = queue.removeFirst()
                    component += sortedRows[index]
                    for (next in adjacency[index].orEmpty()) {
                        if (visited.add(next)) queue += next
                    }
                }
                components += component
            }
        }
        if (components.isEmpty()) return emptyList()

        val mirrorIds = components.flatMapTo(HashSet()) { component -> component.map { it.id } }
        val historyCount = HashMap<Pair<String, String>, Int>()
        for (tx in allRows) {
            if (tx.id in mirrorIds || tx.smsType != "transaction" || tx.linkKind == LinkKinds.DUPLICATE_NOTICE) continue
            val last4 = PaymentDuplicate.panLast4(tx.pan) ?: continue
            val key = tx.entry to last4
            historyCount[key] = (historyCount[key] ?: 0) + 1
        }

        val proposals = ArrayList<LinkProposal>()
        for (component in components) {
            val last4 = PaymentDuplicate.panLast4(component.first().pan) ?: continue
            val entries = component.map { it.entry }.distinct()
            val ownerEntry = entries.maxWithOrNull(
                compareBy<String>(
                    { entry -> component.any { it.entry == entry && mentionsOwnBankAccount(it) } },
                    { entry -> historyCount[entry to last4] ?: 0 },
                    { entry -> component.filter { it.entry == entry }.maxOf { it.effectiveTimeMs() } },
                    { entry -> component.filter { it.entry == entry }.maxOf { it.id } },
                ),
            ) ?: continue
            val owners = component.filter { it.entry == ownerEntry }
            val copies = component.filter { it.entry != ownerEntry }
            val pairs = ArrayList<Pair<LinkableTxn, LinkableTxn>>()
            for (copy in copies) {
                for (owner in owners) {
                    if (isCrossBankCreditMirror(copy, owner)) pairs += copy to owner
                }
            }
            pairs.sortWith(
                compareBy<Pair<LinkableTxn, LinkableTxn>> {
                    abs(it.first.effectiveTimeMs() - it.second.effectiveTimeMs())
                }.thenBy { it.first.id }.thenBy { it.second.id },
            )
            val usedCopies = HashSet<Long>()
            val usedOwners = HashSet<Long>()
            for ((copy, owner) in pairs) {
                if (!usedCopies.add(copy.id) || !usedOwners.add(owner.id)) continue
                proposals += LinkProposal(sourceId = copy.id, targetId = owner.id, kind = LinkKinds.DUPLICATE_NOTICE)
            }
        }
        return proposals
    }

    private fun isCrossBankCreditMirror(first: LinkableTxn, second: LinkableTxn): Boolean {
        if (first.id == second.id || first.entry == second.entry) return false
        if (first.amountPaise != second.amountPaise) return false
        val firstLast4 = PaymentDuplicate.panLast4(first.pan) ?: return false
        val secondLast4 = PaymentDuplicate.panLast4(second.pan) ?: return false
        if (firstLast4 != secondLast4) return false
        if (abs(first.effectiveTimeMs() - second.effectiveTimeMs()) > CROSS_BANK_CREDIT_WINDOW_MS) return false
        return personNamesMatch(first.pos, second.pos)
    }

    /** True when the message says the bank name right before the account, e.g. "in your Kotak Bank AC 6055". */
    private fun mentionsOwnBankAccount(tx: LinkableTxn): Boolean {
        val body = tx.body?.lowercase() ?: return false
        val tokens = normalizeNameTokens(tx.entry).filter { it.length >= 3 && it != "bank" }
        return tokens.any { token ->
            val pattern = "\\byour\\s+(?:[a-z0-9]+\\s+){0,2}?" + Regex.escape(token) +
                "(?:\\s+bank)?\\s+(?:a/c|ac|account)\\b"
            Regex(pattern).containsMatchIn(body)
        }
    }

    private fun withinBillTolerance(billAmountPaise: Paise, paidAmountPaise: Paise): Boolean {
        val tolerance = maxOf(billAmountPaise / 10L, 10_000L)
        return abs(billAmountPaise - paidAmountPaise) <= tolerance
    }

    private fun isPreceding(parent: LinkableTxn, child: LinkableTxn, maxWindowMs: Long): Boolean {
        val parentT = parent.effectiveTimeMs()
        val childT = child.effectiveTimeMs()
        if (parentT > childT + CLOCK_SKEW_MS) return false
        return (childT - parentT) <= maxWindowMs
    }

    private fun issuerMatches(debitPos: String?, issuerEntry: String): Boolean {
        val pos = debitPos?.takeIf { it.isNotBlank() } ?: return false
        val issuerTokens = normalizeNameTokens(issuerEntry).filter { it.length >= 3 }
        val posTokens = normalizeNameTokens(pos)
        return issuerTokens.any { token -> posTokens.any { p -> p.contains(token) || token.contains(p) } }
    }

    private fun localDayOf(ms: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    private fun sameLocalDay(firstMs: Long, secondMs: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (firstMs <= 0L || secondMs <= 0L) return false
        return localDayOf(firstMs, zone) == localDayOf(secondMs, zone)
    }

    fun isAggregatorPos(pos: String?): Boolean {
        val tokens = pos?.let(::normalizeNameTokens).orEmpty()
        if (tokens.isEmpty()) return false
        val first = tokens.first()
        if (first in aggregatorFirstTokens) {
            if (first != "slice") return true
            return tokens.size <= 4 && tokens.drop(1).all { it in sliceSuffixes }
        }
        return tokens.take(2).joinToString(" ") in aggregatorPhrases
    }

    private fun isSelfTransferDebitCandidate(debit: LinkableTxn): Boolean {
        if (debit.transactionType in bankDebitTypes || debit.transactionType == "payment") return true
        if (debit.transactionType != "internal_transfer") return false
        val text = listOfNotNull(debit.pos, debit.body).joinToString(" ").lowercase()
        return strongSelfTransferMarkers.any { text.contains(it) }
    }

    private fun differentOwnAccounts(debit: LinkableTxn, credit: LinkableTxn): Boolean {
        if (debit.entry != credit.entry) return true
        val debitPan = debit.pan?.filter(Char::isDigit).orEmpty()
        val creditPan = credit.pan?.filter(Char::isDigit).orEmpty()
        if (debitPan.isEmpty() || creditPan.isEmpty()) return false
        if (debitPan == creditPan) return false
        val (shorter, longer) = if (debitPan.length <= creditPan.length) {
            debitPan to creditPan
        } else {
            creditPan to debitPan
        }
        return !longer.endsWith(shorter)
    }

    private fun upiRefOf(tx: LinkableTxn): String? {
        val fieldDigits = tx.networkReferenceId?.filter(Char::isDigit).orEmpty()
        if (fieldDigits.length >= 6) return fieldDigits
        for (text in listOfNotNull(tx.pos, tx.body)) {
            for (pattern in upiRefPatterns) {
                pattern.find(text)?.groupValues?.get(1)?.let { return it }
            }
        }
        tx.pos?.let { pos ->
            standaloneUpiRef.find(pos)?.groupValues?.get(1)?.let { return it }
        }
        return null
    }

    private fun selfTransferSideMatch(
        debit: LinkableTxn,
        credit: LinkableTxn,
        creditPos: String?,
        strongCredit: Boolean,
        ownTransferNames: Set<String>,
    ): Boolean {
        if (strongCredit) return true
        val debitPos = debit.pos?.takeIf { it.isNotBlank() } ?: return false
        if (tokensOverlap(debitPos, credit.entry)) return true
        if (creditPos != null && tokensOverlap(creditPos, debit.entry)) return true
        return Categories.isOwnTransferName(debitPos, ownTransferNames)
    }

    private fun railwayWalletFundingMatches(pos: String?): Boolean {
        val text = pos?.takeIf { it.isNotBlank() } ?: return false
        return tokensOverlap(text, "Indian Railways") || tokensOverlap(text, "IRCTC")
    }

    private fun billerMatches(debitPos: String?, billerEntry: String, billerPos: String?): Boolean {
        val pos = debitPos?.takeIf { it.isNotBlank() } ?: return false
        return tokensOverlap(pos, billerEntry) || (billerPos != null && tokensOverlap(pos, billerPos))
    }

    private fun refundMatches(debit: LinkableTxn, refund: LinkableTxn): Boolean {
        val dPos = debit.pos?.takeIf { it.isNotBlank() }
        val rPos = refund.pos?.takeIf { it.isNotBlank() }
        if (dPos != null && rPos != null) {
            return tokensOverlap(dPos, rPos)
        }
        return debit.entry == refund.entry
    }

    internal fun personNamesMatch(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        val tokensA = normalizeNameTokens(a)
        val tokensB = normalizeNameTokens(b)
        if (tokensA.isEmpty() || tokensB.isEmpty()) return false
        val (shorter, longer) = if (tokensA.size <= tokensB.size) tokensA to tokensB else tokensB to tokensA
        if (shorter.none { it.length >= 3 }) return false
        return shorter.all { s -> longer.any { l -> l == s } }
    }

    private fun tokensOverlap(a: String, b: String): Boolean {
        val tokensA = normalizeNameTokens(a).filter { it.length >= 3 }
        val tokensB = normalizeNameTokens(b).filter { it.length >= 3 }
        return tokensA.any { ta -> tokensB.any { tb -> ta == tb || ta.contains(tb) || tb.contains(ta) } }
    }

    private fun normalizeNameTokens(raw: String): List<String> =
        raw.lowercase()
            .replace(Regex("""[^\p{L}\p{M}a-z0-9\s]"""), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 2 && it !in honorifics }
}
