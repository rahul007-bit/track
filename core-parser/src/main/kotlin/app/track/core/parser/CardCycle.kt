package app.track.core.parser

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

data class CardBillingConfig(
    val statementDay: Int = DEFAULT_STATEMENT_DAY,
    val dueDay: Int = DEFAULT_DUE_DAY,
) {
    init {
        require(statementDay in 1..28) { "statementDay must be in 1..28" }
        require(dueDay in 1..28) { "dueDay must be in 1..28" }
    }

    companion object {
        const val DEFAULT_STATEMENT_DAY = 19
        const val DEFAULT_DUE_DAY = 5
    }
}

data class CardCycleLinkedRefund(
    val id: Long = 0L,
    val dateMs: Long,
    val amountPaise: Paise,
)

data class CardCycleTxn(
    val id: Long,
    val amountPaise: Paise,
    val dateMs: Long,
    val smsTimeMs: Long,
    val smsType: String,
    val transactionType: String?,
    val transactionCategory: String?,
    val excludeFromExpense: Boolean = false,
    val linkedRefundPaise: Paise = 0L,
    val linkedTxnId: Long? = null,
    val linkedRefunds: List<CardCycleLinkedRefund> = emptyList(),
    val linkKind: String? = null,
)

data class CardCycleWindow(
    val startDate: LocalDate,
    val closeDate: LocalDate,
    val dueDate: LocalDate,
    val startMs: Long,
    val endInclusiveMs: Long,
)

data class CardCycleSummary(
    val window: CardCycleWindow,
    val isCurrentOpenCycle: Boolean,
    val currentCycleSpendsPaise: Paise,
    val previousCycleBilledPaise: Paise,
    val previousCyclePaidPaise: Paise,
    val previousBillRemainingPaise: Paise,
    val previousDueDate: LocalDate,
    val totalOutstandingPaise: Paise,
    val targetBillSettled: Boolean = false,
    val previousCycleSmsNetPaise: Paise = 0L,
    val targetCyclePaidPaise: Paise = 0L,
    val previousBillMarkedPaid: Boolean = false,
    val targetBillMarkedPaid: Boolean = false,
) {
    val previousBillSettled: Boolean
        get() = previousCycleBilledPaise > 0L && previousBillRemainingPaise == 0L
}

object CardCycleCalculator {

    private const val DUE_GRACE_DAYS = 5L

    /**
     * Cycle closing in [closeMonth]: starts the day after the prior month's [statementDay]
     * (e.g. 21 Oct – 20 Nov when `statementDay = 20`). If `dueDay <= statementDay`, the bill
     * comes due in the following month (e.g. 5 Dec); otherwise in [closeMonth].
     */
    fun windowClosingIn(
        closeMonth: YearMonth,
        config: CardBillingConfig,
        zone: ZoneId = ZoneId.systemDefault(),
    ): CardCycleWindow {
        val prevClose = closeMonth.minusMonths(1).atDay(config.statementDay)
        val startDate = prevClose.plusDays(1)
        val closeDate = closeMonth.atDay(config.statementDay)
        val dueMonth = if (config.dueDay <= config.statementDay) closeMonth.plusMonths(1) else closeMonth
        val dueDate = dueMonth.atDay(config.dueDay)
        val startMs = startDate.atStartOfDay(zone).toInstant().toEpochMilli()
        val endInclusiveMs = closeDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
        return CardCycleWindow(
            startDate = startDate,
            closeDate = closeDate,
            dueDate = dueDate,
            startMs = startMs,
            endInclusiveMs = endInclusiveMs,
        )
    }

    /** Billing cycle that contains [referenceDate]. */
    fun openWindowForDate(
        referenceDate: LocalDate,
        config: CardBillingConfig,
        zone: ZoneId = ZoneId.systemDefault(),
    ): CardCycleWindow {
        val baseMonth = YearMonth.from(referenceDate)
        val closeMonth = if (referenceDate.dayOfMonth > config.statementDay) {
            baseMonth.plusMonths(1)
        } else {
            baseMonth
        }
        return windowClosingIn(closeMonth, config, zone)
    }

    fun summarize(
        cardTransactions: List<CardCycleTxn>,
        config: CardBillingConfig,
        today: LocalDate,
        selectedMonth: YearMonth? = null,
        zone: ZoneId = ZoneId.systemDefault(),
        manuallySettledDueDates: Set<LocalDate> = emptySet(),
    ): CardCycleSummary {
        val currentOpenWindow = openWindowForDate(today, config, zone)
        val targetWindow = if (selectedMonth == null || selectedMonth == YearMonth.from(currentOpenWindow.closeDate)) {
            currentOpenWindow
        } else {
            val selectedWindow = windowClosingIn(selectedMonth, config, zone)
            if (selectedWindow.closeDate.isAfter(currentOpenWindow.closeDate)) currentOpenWindow else selectedWindow
        }
        val isOpen = targetWindow == currentOpenWindow
        val targetCloseMonth = YearMonth.from(targetWindow.closeDate)
        val prevWindow = windowClosingIn(targetCloseMonth.minusMonths(1), config, zone)

        val prevStartMs = prevWindow.startMs
        val prevCloseMs = prevWindow.endInclusiveMs
        val targetStartMs = targetWindow.startMs
        val targetCloseMs = targetWindow.endInclusiveMs
        val graceEndMs = prevWindow.dueDate.plusDays(DUE_GRACE_DAYS + 1)
            .atStartOfDay(zone).toInstant().toEpochMilli() - 1L

        val prevPrevWindow = windowClosingIn(targetCloseMonth.minusMonths(2), config, zone)
        val prevPrevGraceEndMs = minOf(
            prevCloseMs,
            prevPrevWindow.dueDate.plusDays(DUE_GRACE_DAYS + 1)
                .atStartOfDay(zone).toInstant().toEpochMilli() - 1L,
        )

        // Repayments inside prevWindow that fell within prevPrevWindow's due-date grace window
        // settled prevPrevWindow (e.g. Oct 31 paying Sep 20–Oct 19), never Oct 20–Nov 19.
        val prevCharges = netChargesInRange(cardTransactions, prevStartMs, prevCloseMs, zone)
        val prevPostGracePayments = if (prevCloseMs > prevPrevGraceEndMs) {
            paymentsInRange(cardTransactions, prevPrevGraceEndMs + 1L, prevCloseMs, zone)
        } else {
            0L
        }

        // Authoritative statement SMS sent after prev cycle closed overrides partial local spend history.
        val prevStatementAmount = latestStatementAmountInRange(
            cardTransactions = cardTransactions,
            startMs = prevCloseMs + 1L,
            endMs = graceEndMs,
            zone = zone,
        )
        val prevRawNet = prevCharges - prevPostGracePayments
        val prevComputedBilled = maxOf(0L, prevRawNet)
        val prevBilled = prevStatementAmount ?: prevComputedBilled
        val prevCreditCarry = if (prevStatementAmount == null) minOf(0L, prevRawNet) else 0L

        // Repayments inside `(prevClose .. min(targetEnd, dueDate + grace)]` settle the closed prev bill,
        // whether paid in the same calendar month (e.g. Nov 30) or by the next month's due date (Dec 5).
        val graceEndInWindowMs = minOf(graceEndMs, targetCloseMs)
        val gracePayments = paymentsInRange(cardTransactions, prevCloseMs + 1L, graceEndInWindowMs, zone)

        // Grace-window repayments settle the closed prior cycle cleanly: surface the full
        // repayment made in that window without letting local spend history gaps bleed into next cycle.
        val paidTowardPrevBill = gracePayments
        val prevSettledByPayment = isSettledByPayment(
            paidPaise = paidTowardPrevBill,
            billedPaise = prevBilled,
            hasAuthoritativeStatement = prevStatementAmount != null,
        )
        val effectivePrevBilled = maxOf(prevBilled, paidTowardPrevBill)
        val prevRemaining = if (prevSettledByPayment) {
            0L
        } else {
            maxOf(0L, effectivePrevBilled - paidTowardPrevBill)
        }

        val postGracePayments = if (targetCloseMs > graceEndInWindowMs) {
            paymentsInRange(cardTransactions, graceEndInWindowMs + 1L, targetCloseMs, zone)
        } else {
            0L
        }
        val latePaidToPrev = minOf(prevRemaining, postGracePayments)
        val totalPrevPaidBeforeManual = paidTowardPrevBill + latePaidToPrev
        val finalPrevRemainingBeforeManual = maxOf(0L, prevRemaining - latePaidToPrev)
        val prevMarkedPaid = prevWindow.dueDate in manuallySettledDueDates && finalPrevRemainingBeforeManual > 0L
        val totalPrevPaid = if (prevMarkedPaid) effectivePrevBilled else totalPrevPaidBeforeManual
        val finalPrevRemaining = if (prevMarkedPaid) 0L else finalPrevRemainingBeforeManual
        val midCyclePrepay = maxOf(0L, postGracePayments - latePaidToPrev)

        val currentCycleRawCharges = netChargesInRange(cardTransactions, targetStartMs, targetCloseMs, zone)
        val currentCycleNet = currentCycleRawCharges - midCyclePrepay

        val totalOutstanding = currentCycleNet +
            prevCreditCarry +
            if (isOpen) finalPrevRemaining else 0L

        var targetPaid = 0L
        var targetMarkedPaid = false
        val targetSettled = if (isOpen) {
            false
        } else {
            val targetGraceEndMs = targetWindow.dueDate.plusDays(DUE_GRACE_DAYS + 1)
                .atStartOfDay(zone).toInstant().toEpochMilli() - 1L
            val targetStatementAmount = latestStatementAmountInRange(
                cardTransactions = cardTransactions,
                startMs = targetCloseMs + 1L,
                endMs = targetGraceEndMs,
                zone = zone,
            )
            targetPaid = paymentsInRange(cardTransactions, targetCloseMs + 1L, targetGraceEndMs, zone)
            val targetBilled = targetStatementAmount ?: maxOf(0L, currentCycleNet)
            val smsSettled = isSettledByPayment(
                paidPaise = targetPaid,
                billedPaise = targetBilled,
                hasAuthoritativeStatement = targetStatementAmount != null,
            )
            targetMarkedPaid = targetWindow.dueDate in manuallySettledDueDates &&
                !smsSettled &&
                targetBilled > 0L
            if (targetMarkedPaid) {
                targetPaid = maxOf(targetPaid, targetBilled)
            }
            smsSettled || targetMarkedPaid
        }

        return CardCycleSummary(
            window = targetWindow,
            isCurrentOpenCycle = isOpen,
            currentCycleSpendsPaise = currentCycleNet,
            previousCycleBilledPaise = prevBilled,
            previousCyclePaidPaise = totalPrevPaid,
            previousBillRemainingPaise = finalPrevRemaining,
            previousDueDate = prevWindow.dueDate,
            totalOutstandingPaise = totalOutstanding,
            targetBillSettled = targetSettled,
            previousCycleSmsNetPaise = prevCharges,
            targetCyclePaidPaise = targetPaid,
            previousBillMarkedPaid = prevMarkedPaid,
            targetBillMarkedPaid = targetMarkedPaid,
        )
    }

    /**
     * A bill is settled by a repayment when the repayment covers it, or (only when there is
     * no authoritative statement SMS, so the billed amount is tracked spends) when the gap is
     * within 10% of the tracked amount.
     */
    internal fun isSettledByPayment(
        paidPaise: Paise,
        billedPaise: Paise,
        hasAuthoritativeStatement: Boolean,
    ): Boolean {
        if (paidPaise <= 0L || billedPaise <= 0L) return false
        if (paidPaise >= billedPaise) return true
        if (hasAuthoritativeStatement) return false
        return billedPaise - paidPaise <= billedPaise / 10L
    }

    private fun eventTimeMs(tx: CardCycleTxn): Long =
        if (tx.dateMs > 0L) tx.dateMs else tx.smsTimeMs

    private fun isCycleSpend(tx: CardCycleTxn): Boolean =
        tx.smsType == "transaction" &&
            tx.transactionType == "credit_card" &&
            !tx.excludeFromExpense

    private fun isCycleRefund(tx: CardCycleTxn): Boolean =
        tx.smsType == "transaction" &&
            !tx.excludeFromExpense &&
            (
                tx.transactionCategory == "refund" ||
                    tx.linkKind == LinkKinds.REFUND ||
                    tx.linkKind == LinkKinds.PEER_RETURN
                )

    private fun netChargesInRange(
        cardTransactions: List<CardCycleTxn>,
        startMs: Long,
        endMs: Long,
        zone: ZoneId,
    ): Paise {
        val spendIdsInRange = cardTransactions.asSequence()
            .filter { isCycleSpend(it) && eventTimeMs(it) in startMs..endMs }
            .mapTo(HashSet()) { it.id }

        // Linked refund events that fall in this cycle window; a refund dated outside the
        // window is deducted in its own cycle instead of netting this cycle's purchase.
        val refundsByParent = HashMap<Long, LinkedHashMap<Long, Paise>>()
        fun addRefundEvent(parentId: Long, refundId: Long, amountPaise: Paise) {
            refundsByParent.getOrPut(parentId) { LinkedHashMap() }[refundId] = amountPaise
        }
        for (tx in cardTransactions) {
            if (tx.linkKind == LinkKinds.REFUND || tx.linkKind == LinkKinds.PEER_RETURN) {
                // Refund rows are handled as their own rows below when they point at a parent.
                continue
            }
            for (refund in tx.linkedRefunds) {
                if (refund.dateMs in startMs..endMs) {
                    addRefundEvent(tx.id, refund.id, refund.amountPaise)
                }
            }
        }
        for (refund in cardTransactions) {
            if (!isCycleRefund(refund)) continue
            if (eventTimeMs(refund) !in startMs..endMs) continue
            val parentId = refund.linkedTxnId ?: continue
            addRefundEvent(parentId, refund.id, refund.amountPaise)
        }

        var spends = 0L
        for (tx in cardTransactions) {
            if (!isCycleSpend(tx) || eventTimeMs(tx) !in startMs..endMs) continue
            val linkedInRange = refundsByParent[tx.id]?.values?.sumOf { it }
                ?: if (tx.linkedRefunds.isEmpty()) tx.linkedRefundPaise else 0L
            spends += tx.amountPaise - linkedInRange
        }

        val refundsOutsideParentCycle = cardTransactions
            .filter { refund ->
                isCycleRefund(refund) &&
                    eventTimeMs(refund) in startMs..endMs &&
                    (refund.linkedTxnId == null || refund.linkedTxnId !in spendIdsInRange)
            }
            .sumOf { it.amountPaise }
        return spends - refundsOutsideParentCycle
    }

    private fun paymentsInRange(
        cardTransactions: List<CardCycleTxn>,
        startMs: Long,
        endMs: Long,
        zone: ZoneId,
    ): Paise = cardTransactions
        .filter {
            it.smsType == "transaction" &&
                it.transactionType == "card_bill_payment" &&
                eventTimeMs(it) in startMs..endMs
        }
        .sumOf { it.amountPaise }

    private fun latestStatementAmountInRange(
        cardTransactions: List<CardCycleTxn>,
        startMs: Long,
        endMs: Long,
        zone: ZoneId,
    ): Paise? = cardTransactions
        .filter {
            it.smsType == "statement" &&
                it.transactionType != "utility_bill" &&
                (it.smsTimeMs.takeIf { s -> s > 0L } ?: it.dateMs) in startMs..endMs
        }
        .maxByOrNull { it.smsTimeMs.takeIf { s -> s > 0L } ?: it.dateMs }
        ?.amountPaise
}
