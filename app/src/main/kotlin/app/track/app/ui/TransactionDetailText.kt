package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.PaymentNotifications
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class TransactionMoreDetails(
    val typeLabel: String,
    val balanceAfter: String?,
    val reference: String?,
    val readFrom: String?,
    val donationEligible: Boolean,
    val ruleId: String?,
)

internal fun transactionDetailSummaryLine(
    tx: TransactionEntity,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val time = formatDisplayTimestamp(tx.dateMs, tx.smsTimeMs, nowMs, zone, alwaysShowYear = true)
    val entry = tx.entry.trim().takeIf { it.isNotEmpty() }
    val last4 = tx.pan?.trim()?.takeIf { it.isNotEmpty() }?.takeLast(4)?.let { "••$it" }
    val account = listOfNotNull(entry, last4).joinToString(" ")
    return if (account.isEmpty()) time else "$time · $account"
}

internal fun bankMessageLabel(tx: TransactionEntity): String? {
    if (tx.patternUid == "manual" && tx.sender != "Pasted") return null
    return transactionSourceLabel(tx)
}

internal fun linkedPaymentTarget(
    linkedParent: TransactionEntity?,
    linkedChildren: List<TransactionEntity>,
): TransactionEntity? {
    val passThrough = passThroughInflows(linkedChildren)
    if (passThrough.isNotEmpty()) return passThrough.first()
    return linkedParent ?: linkedChildren.firstOrNull()
}

internal fun transactionLinkedPaymentSentence(
    tx: TransactionEntity,
    linkedParent: TransactionEntity?,
    linkedChildren: List<TransactionEntity>,
    amountsHidden: Boolean = false,
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
): String? {
    val passThrough = passThroughInflows(linkedChildren)
    if (passThrough.isNotEmpty()) {
        val date = linkedPaymentDateLabel(passThrough.first().dateMs, zone)
        return "${passThroughDetailLine(tx, passThrough, amountsHidden)}, $date"
    }
    val counterpart = linkedParent ?: linkedChildren.firstOrNull() ?: return null
    val status = friendlyLinkStatus(tx, linkedChildren, showNotificationCopy = true) ?: "Linked payment"
    val amount = if (amountsHidden) "••••" else formatInrPaise(counterpart.amountPaise)
    val title = friendlyTitle(counterpart)
    val date = linkedPaymentDateLabel(counterpart.dateMs, zone)
    val copySource = when {
        status.startsWith("Also came as ") -> status.removePrefix("Also came as ")
        status == "Duplicate SMS merged" -> "SMS"
        else -> null
    }
    if (copySource != null) {
        val sourceText = when (copySource) {
            "SMS" -> "an SMS"
            "Gmail" -> "Gmail"
            else -> "a $copySource"
        }
        return "Also received as $sourceText · $amount · $title · $date"
    }
    if (status == "Passed on") {
        return "Passed on · $amount · $title · $date"
    }
    val phrase = if (linkedParent != null && (status == "Linked refund" || status == "Linked return")) {
        "Original payment"
    } else {
        linkedPaymentPhrase(status)
    }
    return "$phrase of $amount from $title, $date"
}

private fun linkedPaymentPhrase(status: String): String = when {
    status == "Linked refund" || status == "Refunded" -> "Refund"
    status == "Linked return" || status == "Returned" -> "Return"
    status == "Confirmed bill" || status == "Bill confirmed" -> "Confirmed bill"
    status == "Bill paid" -> "Bill payment"
    status == "Card bill payment" -> "Card bill payment"
    status == "Paid via AutoPay" -> "AutoPay payment"
    status == "Confirmed debit" -> "Confirmed debit"
    status == "Duplicate SMS merged" -> "Duplicate SMS"
    status.startsWith("Also came as ") -> status.removePrefix("Also came as ")
    status == "Self transfer" -> "Self transfer"
    status == "Wallet top-up" -> "Wallet top-up"
    status == "Settlement receipt" || status == "Settlement" -> "Settlement"
    status == "Passed on" -> "Passed on"
    else -> status
}

private fun linkedPaymentDateLabel(dateMs: Long, zone: ZoneId): String {
    val date = Instant.ofEpochMilli(dateMs).atZone(zone).toLocalDate()
    return date.format(linkedDayMonthYearFmt)
}

private val linkedDayMonthYearFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

internal fun transactionMoreDetails(
    tx: TransactionEntity,
    donationEligible: Boolean,
): TransactionMoreDetails? {
    val manual = tx.patternUid == "manual"
    val balance = tx.accountBalancePaise?.let { formatInrPaise(it) }
    val reference = tx.networkReferenceId?.trim()?.takeIf { it.isNotEmpty() }
    if (manual && balance == null && reference == null && !donationEligible) return null
    val readFrom = if (manual) {
        null
    } else {
        val sender = tx.sender.trim().takeIf {
            it.isNotEmpty() && !PaymentNotifications.isNotificationLikeSender(it)
        }
        listOfNotNull(transactionSourceLabel(tx), sender).joinToString(" · ")
    }
    return TransactionMoreDetails(
        typeLabel = friendlyTypeLabel(tx),
        balanceAfter = balance,
        reference = reference,
        readFrom = readFrom,
        donationEligible = donationEligible,
        ruleId = tx.patternUid.trim().takeIf { !manual && it.isNotEmpty() },
    )
}
