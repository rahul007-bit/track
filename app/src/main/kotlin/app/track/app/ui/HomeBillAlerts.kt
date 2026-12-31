package app.track.app.ui

import app.track.app.BillAlertPaidEntity
import app.track.app.NeedsReviewEntity
import app.track.app.TransactionEntity
import app.track.core.parser.LinkKinds
import app.track.core.parser.Paise
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

data class HomeBillAlert(
    val id: String,
    val title: String,
    val amountPaise: Paise?,
    val smsTimeMs: Long,
    val dateMs: Long = smsTimeMs,
    val kind: ReviewGuessKind,
    val transaction: TransactionEntity? = null,
    val reviewId: Long? = null,
    val reviewSender: String? = null,
    val settled: Boolean = false,
) {
    init {
        require(kind == ReviewGuessKind.BILL || kind == ReviewGuessKind.UPCOMING) {
            "Home bill alerts must be bills or upcoming payments"
        }
        require((transaction != null) != (reviewId != null)) {
            "Home bill alerts must have exactly one source"
        }
    }
}

private val excludedHomeBillAlertLinkKinds = setOf(
    LinkKinds.BILL_CONFIRMATION,
    LinkKinds.DUPLICATE_NOTICE,
)

internal fun isHomeBillAlertTransaction(tx: TransactionEntity): Boolean =
    (tx.smsType == "statement" || tx.transactionCategory == "upcoming") &&
        tx.linkKind !in excludedHomeBillAlertLinkKinds &&
        (tx.linkKind != LinkKinds.BILL_SETTLED || tx.smsType == "statement")

internal fun homeBillAlertForTransaction(tx: TransactionEntity): HomeBillAlert? {
    if (!isHomeBillAlertTransaction(tx)) return null
    return HomeBillAlert(
        id = transactionAlertId(tx),
        title = tx.pos?.trim()?.takeIf { it.isNotEmpty() } ?: tx.sender,
        amountPaise = tx.amountPaise,
        smsTimeMs = tx.smsTimeMs,
        dateMs = homeBillAlertTime(tx),
        kind = if (tx.transactionCategory == "upcoming") {
            ReviewGuessKind.UPCOMING
        } else {
            ReviewGuessKind.BILL
        },
        transaction = tx,
        settled = tx.linkKind == LinkKinds.BILL_SETTLED || tx.linkKind == LinkKinds.AUTOPAY_ALERT,
    )
}

fun selectHomeBillAlerts(
    transactions: List<TransactionEntity>,
    reviewRows: List<NeedsReviewEntity>,
    selectedMonth: YearMonth,
    zone: ZoneId = ZoneId.systemDefault(),
    markers: List<BillAlertPaidEntity> = emptyList(),
): List<HomeBillAlert> {
    val paidReviewIds = markers
        .filter { it.sourceType == BILL_ALERT_SOURCE_REVIEW }
        .mapTo(HashSet()) { it.sourceId }
    val parsedAlerts = transactions
        .filter(::isHomeBillAlertTransaction)
        .filter { tx -> yearMonthAt(homeBillAlertTime(tx), zone) == selectedMonth }
        .sortedWith(
            compareByDescending<TransactionEntity> { homeBillAlertTime(it) }
                .thenByDescending { it.smsTimeMs }
                .thenBy { transactionAlertId(it) },
        )
        .distinctBy { it.smsFingerprint }
        .mapNotNull(::homeBillAlertForTransaction)

    val parsedFingerprints = parsedAlerts.map { it.transaction!!.smsFingerprint }.toSet()
    val reviewAlerts = reviewRows
        .filter { row ->
            val paidHistory = row.id in paidReviewIds && row.dismissedReason == "resolved"
            (!row.dismissed || paidHistory) &&
                row.smsFingerprint !in parsedFingerprints &&
                yearMonthAt(row.smsTimeMs, zone) == selectedMonth
        }
        .map { row -> row to inferReviewSuggestion(row.sender, row.body) }
        .filter { (_, suggestion) ->
            suggestion.kind == ReviewGuessKind.BILL || suggestion.kind == ReviewGuessKind.UPCOMING
        }
        .sortedWith(
            compareByDescending<Pair<NeedsReviewEntity, ReviewSuggestion>> { it.first.smsTimeMs }
                .thenBy { reviewAlertId(it.first) },
        )
        .distinctBy { it.first.smsFingerprint }
        .map { (row, suggestion) ->
            HomeBillAlert(
                id = reviewAlertId(row),
                title = row.sender,
                amountPaise = suggestion.amountPaise,
                smsTimeMs = row.smsTimeMs,
                kind = suggestion.kind,
                reviewId = row.id,
                reviewSender = row.sender,
                settled = row.id in paidReviewIds,
            )
        }

    return (parsedAlerts + reviewAlerts).sortedWith(
        compareByDescending<HomeBillAlert> { if (it.dateMs > 0L) it.dateMs else it.smsTimeMs }
            .thenByDescending { it.smsTimeMs }
            .thenBy { it.id },
    )
}

private const val BILL_ALERT_SOURCE_TRANSACTION = "transaction"
private const val BILL_ALERT_SOURCE_REVIEW = "review"

internal fun billAlertMarkerKey(alert: HomeBillAlert): Pair<String, Long>? =
    alert.transaction?.let { BILL_ALERT_SOURCE_TRANSACTION to it.id }
        ?: alert.reviewId?.let { BILL_ALERT_SOURCE_REVIEW to it }

internal fun billAlertPaidTransactionIds(markers: List<BillAlertPaidEntity>): Set<Long> =
    markers
        .filter { it.sourceType == BILL_ALERT_SOURCE_TRANSACTION }
        .mapTo(HashSet()) { it.sourceId }

internal const val CARD_BILL_PAID_SOURCE_PREFIX = "card_bill:"

internal fun cardBillPaidSourceType(entry: String, pan: String?): String =
    "$CARD_BILL_PAID_SOURCE_PREFIX${cardCycleConfigKey(entry, pan)}"

internal fun settledCardDueDatesByKey(markers: List<BillAlertPaidEntity>): Map<String, Set<LocalDate>> {
    if (markers.isEmpty()) return emptyMap()
    val result = HashMap<String, MutableSet<LocalDate>>()
    for (marker in markers) {
        if (!marker.sourceType.startsWith(CARD_BILL_PAID_SOURCE_PREFIX)) continue
        val key = marker.sourceType.removePrefix(CARD_BILL_PAID_SOURCE_PREFIX)
        val dueDate = runCatching { LocalDate.ofEpochDay(marker.sourceId) }.getOrNull() ?: continue
        result.getOrPut(key) { HashSet() }.add(dueDate)
    }
    return result
}

internal fun applyBillAlertPaidMarkers(
    alerts: List<HomeBillAlert>,
    markers: List<BillAlertPaidEntity>,
): List<HomeBillAlert> {
    if (markers.isEmpty()) return alerts
    val paidKeys = markers.mapTo(HashSet()) { it.sourceType to it.sourceId }
    return alerts.map { alert ->
        val key = billAlertMarkerKey(alert)
        if (key != null && key in paidKeys) alert.copy(settled = true) else alert
    }
}

private fun homeBillAlertTime(tx: TransactionEntity): Long =
    if (tx.dateMs > 0L) tx.dateMs else tx.smsTimeMs

private fun yearMonthAt(timeMs: Long, zone: ZoneId): YearMonth =
    YearMonth.from(Instant.ofEpochMilli(timeMs).atZone(zone).toLocalDate())

private fun transactionAlertId(tx: TransactionEntity): String = "transaction:${tx.smsFingerprint}"

private fun reviewAlertId(row: NeedsReviewEntity): String = "review:${row.smsFingerprint}"
