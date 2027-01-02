package app.track.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.track.app.BillAlertPaidEntity
import app.track.app.TransactionEntity
import app.track.core.parser.LinkKinds
import app.track.core.parser.RulesEngine
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

private const val COLLAPSED_OTHER_BILLS_LIMIT = 4

internal const val CARD_DOT_WIDTH_DP = 6f
internal const val CARD_DOT_ACTIVE_WIDTH_DP = 18f
internal const val CARD_DOT_GAP_DP = 6f
internal const val CARD_DOT_PADDING_DP = 12f
private val CARD_DOT_TOUCH_HEIGHT = 32.dp
private const val CARD_DOT_MOTION_MS = 120

@Composable
fun HomeBillAlertsSection(
    nextCardBill: AccountBalanceSummary?,
    alerts: List<HomeBillAlert>,
    transactionsById: Map<Long, TransactionEntity>,
    markers: List<BillAlertPaidEntity>,
    periodLabel: String,
    amountsHidden: Boolean,
    onOpenAlert: (HomeBillAlert) -> Unit,
    onEditCardCycle: (AccountBalanceSummary) -> Unit,
    onOpenReminders: (() -> Unit)? = null,
    cardBills: List<AccountBalanceSummary> = listOfNotNull(nextCardBill),
    modifier: Modifier = Modifier,
) {
    val cycleCards = remember(cardBills, nextCardBill) {
        cardBills.ifEmpty { listOfNotNull(nextCardBill) }
    }
    val otherAlerts = remember(alerts, cycleCards) {
        selectOtherBillAlerts(alerts, hasCardPager = cycleCards.isNotEmpty())
    }
    var showAllOther by remember(otherAlerts.size) { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Bills & alerts",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            onOpenReminders?.let { open ->
                HomeActionPill(
                    label = "Reminders",
                    onClick = open,
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        if (cycleCards.isEmpty() && otherAlerts.isEmpty()) {
            Surface(
                color = TrackColors.Surface,
                shape = CardShape,
                border = BorderStroke(1.dp, TrackColors.Divider),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "No bill alerts",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                    )
                    Text(
                        text = "No bill alerts found for $periodLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (cycleCards.isNotEmpty()) {
                    val pagerState = rememberPagerState(pageCount = { cycleCards.size })
                    val density = LocalDensity.current
                    // Cards wrap their text; every page then takes the tallest one's height.
                    var tallestCardPx by remember(cycleCards, density) { mutableIntStateOf(0) }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        HorizontalPager(
                            state = pagerState,
                            pageSpacing = 12.dp,
                            beyondViewportPageCount = cycleCards.size - 1,
                            modifier = Modifier.fillMaxWidth(),
                        ) { pageIndex ->
                            val card = cycleCards[pageIndex]
                            NextCardBillCard(
                                account = card,
                                amountsHidden = amountsHidden,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = with(density) { tallestCardPx.toDp() })
                                    .onSizeChanged { tallestCardPx = maxOf(tallestCardPx, it.height) }
                                    .graphicsLayer {
                                        val pageOffset = abs(
                                            (pagerState.currentPage - pageIndex) +
                                                pagerState.currentPageOffsetFraction,
                                        )
                                        val settled = (1f - pageOffset).coerceIn(0f, 1f)
                                        val scale = 0.94f + 0.06f * settled
                                        scaleX = scale
                                        scaleY = scale
                                        alpha = 0.6f + 0.4f * settled
                                    },
                                onClick = { onEditCardCycle(card) },
                            )
                        }
                        if (cycleCards.size > 1) {
                            CardBillPagerDots(
                                pagerState = pagerState,
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            )
                        }
                    }
                }

                if (otherAlerts.isNotEmpty()) {
                    val visibleOther = if (showAllOther || otherAlerts.size <= COLLAPSED_OTHER_BILLS_LIMIT) {
                        otherAlerts
                    } else {
                        otherAlerts.take(COLLAPSED_OTHER_BILLS_LIMIT)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        visibleOther.forEach { alert ->
                            val marker = billAlertMarker(alert, markers)
                            HomeBillAlertCard(
                                alert = alert,
                                marker = marker,
                                paidTransaction = billAlertPaidTransaction(alert, transactionsById, marker),
                                amountsHidden = amountsHidden,
                                onClick = { onOpenAlert(alert) },
                            )
                        }
                        if (otherAlerts.size > COLLAPSED_OTHER_BILLS_LIMIT) {
                            Text(
                                text = if (showAllOther) "Show fewer" else "Show all ${otherAlerts.size} bills",
                                color = TrackColors.TextSecondary,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .align(Alignment.End)
                                    .heightIn(min = 40.dp)
                                    .clip(ControlShape)
                                    .clickable(role = Role.Button) { showAllOther = !showAllOther }
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CardBillPagerDots(
    pagerState: PagerState,
    modifier: Modifier = Modifier,
) {
    val pageCount = pagerState.pageCount
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val inactiveColor = TrackColors.TextSecondary.copy(alpha = 0.28f)
    val activeColor = TrackColors.Accent
    val pagePosition = pagerState.currentPagePosition()

    Box(
        modifier = modifier
            .heightIn(min = CARD_DOT_TOUCH_HEIGHT)
            .pointerInput(pageCount) {
                detectTapGestures { offset ->
                    val centers = dotTrackCenters(pagerState.currentPagePosition(), pageCount)
                    val page = nearestDotIndex(trackDp(offset.x, density), centers)
                    scope.launch { pagerState.animateScrollToPage(page) }
                }
            }
            .pointerInput(pageCount) {
                var centers: List<Float> = emptyList()
                var requestedPage = -1
                fun scrub(xPx: Float) {
                    if (centers.isEmpty()) return
                    val page = pagePositionForDotX(trackDp(xPx, density), centers)
                        .roundToInt()
                        .coerceIn(0, pageCount - 1)
                    if (page != requestedPage) {
                        requestedPage = page
                        scope.launch { pagerState.animateScrollToPage(page) }
                    }
                }
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        centers = dotTrackCenters(pagerState.currentPagePosition(), pageCount)
                        requestedPage = -1
                        scrub(offset.x)
                    },
                    onDragEnd = { requestedPage = -1 },
                    onDragCancel = { requestedPage = -1 },
                ) { change, _ ->
                    change.consume()
                    scrub(change.position.x)
                }
            }
            .padding(
                horizontal = CARD_DOT_PADDING_DP.dp,
                vertical = (CARD_DOT_TOUCH_HEIGHT - CARD_DOT_WIDTH_DP.dp) / 2,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(CARD_DOT_GAP_DP.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(pageCount) { index ->
                val fraction = dotActiveFraction(pagePosition, index)
                val width by animateDpAsState(
                    targetValue = CARD_DOT_WIDTH_DP.dp +
                        (CARD_DOT_ACTIVE_WIDTH_DP - CARD_DOT_WIDTH_DP).dp * fraction,
                    animationSpec = tween(durationMillis = CARD_DOT_MOTION_MS),
                    label = "card-dot-width",
                )
                val color by animateColorAsState(
                    targetValue = lerp(inactiveColor, activeColor, fraction),
                    animationSpec = tween(durationMillis = CARD_DOT_MOTION_MS),
                    label = "card-dot-color",
                )
                Box(
                    modifier = Modifier
                        .height(CARD_DOT_WIDTH_DP.dp)
                        .width(width)
                        .clip(CircleShape)
                        .background(color),
                )
            }
        }
    }
}

private fun PagerState.currentPagePosition(): Float =
    (currentPage + currentPageOffsetFraction)
        .coerceIn(0f, (pageCount - 1).coerceAtLeast(0).toFloat())

private fun trackDp(xPx: Float, density: Density): Float =
    xPx / density.density - CARD_DOT_PADDING_DP

/** How active dot [index] is at a continuous [pagePosition]: 1 on its page, 0 one page away. */
internal fun dotActiveFraction(pagePosition: Float, index: Int): Float =
    (1f - abs(pagePosition - index)).coerceIn(0f, 1f)

/** Dot centres in dp from the start of the visual track for a continuous page position. */
internal fun dotTrackCenters(pagePosition: Float, pageCount: Int): List<Float> {
    if (pageCount <= 0) return emptyList()
    var cursor = 0f
    return List(pageCount) { index ->
        val width = CARD_DOT_WIDTH_DP +
            (CARD_DOT_ACTIVE_WIDTH_DP - CARD_DOT_WIDTH_DP) * dotActiveFraction(pagePosition, index)
        val center = cursor + width / 2f
        cursor += width + CARD_DOT_GAP_DP
        center
    }
}

/** Maps an x position (dp from the track start) to a continuous page across the dot centres. */
internal fun pagePositionForDotX(xDp: Float, centers: List<Float>): Float {
    if (centers.size <= 1) return 0f
    if (xDp <= centers.first()) return 0f
    if (xDp >= centers.last()) return centers.lastIndex.toFloat()
    for (index in 0 until centers.lastIndex) {
        val left = centers[index]
        val right = centers[index + 1]
        if (xDp <= right) {
            return if (right <= left) index.toFloat() else index + (xDp - left) / (right - left)
        }
    }
    return centers.lastIndex.toFloat()
}

internal fun nearestDotIndex(xDp: Float, centers: List<Float>): Int {
    if (centers.isEmpty()) return 0
    var bestIndex = 0
    var bestDistance = Float.MAX_VALUE
    for (index in centers.indices) {
        val distance = abs(xDp - centers[index])
        if (distance < bestDistance) {
            bestDistance = distance
            bestIndex = index
        }
    }
    return bestIndex
}

internal fun isCreditCardBillAlert(alert: HomeBillAlert): Boolean {
    val tx = alert.transaction
    if (tx != null && tx.smsType == "statement" && tx.transactionType == null) {
        return true
    }
    val title = alert.title.lowercase()
    return title.contains("credit card") || title.contains("card bill")
}

private fun selectOtherBillAlerts(
    alerts: List<HomeBillAlert>,
    hasCardPager: Boolean,
): List<HomeBillAlert> {
    val seen = HashSet<Pair<String, Long>>()
    return alerts
        .filter { alert -> !hasCardPager || !isCreditCardBillAlert(alert) }
        .filter { alert ->
            val key = displayBillAlertTitle(alert).lowercase() to (alert.amountPaise ?: -1L)
            seen.add(key)
        }
}

internal fun displayBillAlertTitle(alert: HomeBillAlert): String {
    val tx = alert.transaction
    if (tx != null && isCreditCardBillAlert(alert)) {
        val base = if (tx.entry.endsWith("Card", ignoreCase = true)) {
            tx.entry
        } else {
            "${tx.entry} Card"
        }
        val last4 = tx.pan?.filter(Char::isDigit)?.takeIf { it.isNotEmpty() }?.takeLast(4)
        return if (last4 != null) "$base ••$last4" else base
    }
    val senderHeader = RulesEngine.headerOf(alert.reviewSender ?: alert.title).uppercase()
    return friendlySenderNameByHeader[senderHeader] ?: alert.title
}

private val friendlySenderNameByHeader = mapOf(
    "EPYLTR" to "ePayLater",
    "PAYLTR" to "ePayLater",
    "RHFLCO" to "Repco Home Finance",
    "MSEDCL" to "MSEDCL Electricity",
    "KOTAKB" to "Kotak Bank",
    "SBICRD" to "SBI Card",
    "MYSBIC" to "SBI Card",
    "ICICIT" to "ICICI Bank",
    "INDUSB" to "IndusInd Bank",
    "AXISBK" to "Axis Bank",
)

@Composable
private fun HomeBillAlertCard(
    alert: HomeBillAlert,
    marker: BillAlertPaidEntity?,
    paidTransaction: TransactionEntity?,
    amountsHidden: Boolean,
    onClick: () -> Unit,
) {
    val upcoming = alert.kind == ReviewGuessKind.UPCOMING
    val relationColor = when {
        alert.settled -> TrackColors.IncomeGreen
        upcoming -> TrackColors.TextSecondary
        else -> TrackColors.WarningAmber
    }
    val badge = when {
        alert.settled -> "Paid"
        upcoming -> "Next"
        else -> "Due"
    }
    val shape = CardShape
    val shownAmountPaise = billAlertAmountPaise(alert, paidTransaction)
    val amountText = billAlertAmountText(alert, paidTransaction, amountsHidden)

    Surface(
        color = TrackColors.Surface,
        shape = shape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(ControlShape)
                    .background(relationColor.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = relationColor,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = displayBillAlertTitle(alert),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = billAlertStatusLine(
                        alert = alert,
                        paidTransaction = paidTransaction,
                        zone = ZoneId.systemDefault(),
                        nowMs = System.currentTimeMillis(),
                        marker = marker,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            amountText?.let { text ->
                AnimatedAmountText(
                    text = text,
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = if (shownAmountPaise == null) TrackColors.TextSecondary else relationColor,
                    maxLines = 1,
                    contentAlignment = Alignment.TopEnd,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }
}

internal fun billAlertMarker(
    alert: HomeBillAlert,
    markers: List<BillAlertPaidEntity>,
): BillAlertPaidEntity? {
    val key = billAlertMarkerKey(alert) ?: return null
    return markers.firstOrNull { it.sourceType == key.first && it.sourceId == key.second }
}

internal fun billAlertSettledByLinkEngine(alert: HomeBillAlert): Boolean =
    alert.transaction?.linkKind == LinkKinds.BILL_SETTLED ||
        alert.transaction?.linkKind == LinkKinds.AUTOPAY_ALERT

internal fun billAlertPaidTransaction(
    alert: HomeBillAlert,
    transactionsById: Map<Long, TransactionEntity>,
    marker: BillAlertPaidEntity? = null,
): TransactionEntity? {
    if (!alert.settled) return null
    val linkedTxnId = if (billAlertSettledByLinkEngine(alert)) {
        alert.transaction?.linkedTxnId
    } else {
        marker?.linkedTxnId
    }
    return linkedTxnId?.let(transactionsById::get)
}

/**
 * A settled alert must not read as "paid on the bill date for the statement amount", so it shows
 * the payment row's date and amount when one exists, the user's manual marker when the alert was
 * paid by hand, and says "bill from" only when neither is available.
 */
internal fun billAlertStatusLine(
    alert: HomeBillAlert,
    paidTransaction: TransactionEntity?,
    zone: ZoneId,
    nowMs: Long,
    marker: BillAlertPaidEntity? = null,
): String {
    if (alert.settled) {
        if (paidTransaction != null) {
            return "Paid ${formatDisplayTimestamp(dateMs = paidTransaction.dateMs, smsTimeMs = 0L, nowMs = nowMs, zone = zone)}"
        }
        if (marker != null && !billAlertSettledByLinkEngine(alert)) {
            return "Paid · marked by you"
        }
        val billDateMs = if (alert.dateMs > 0L) alert.dateMs else alert.smsTimeMs
        return "Paid · bill from ${formatDisplayTimestamp(dateMs = billDateMs, smsTimeMs = 0L, nowMs = nowMs, zone = zone)}"
    }
    val status = if (alert.kind == ReviewGuessKind.UPCOMING) "Upcoming" else "Bill due"
    return "$status · ${formatBillAlertTimestamp(alert, zone, nowMs)}"
}

/** A settled alert has no paid amount until its payment row is resolved. */
internal fun billAlertAmountPaise(alert: HomeBillAlert, paidTransaction: TransactionEntity?): Long? =
    if (alert.settled) paidTransaction?.amountPaise else alert.amountPaise

internal fun billAlertAmountText(
    alert: HomeBillAlert,
    paidTransaction: TransactionEntity?,
    amountsHidden: Boolean,
): String? {
    val amountPaise = billAlertAmountPaise(alert, paidTransaction)
    return when {
        alert.settled && amountPaise == null -> null
        amountsHidden -> "••••"
        amountPaise == null -> "Amount unclear"
        else -> formatInrPaise(amountPaise)
    }
}

private fun formatBillAlertTimestamp(alert: HomeBillAlert, zone: ZoneId, nowMs: Long): String {
    val effectiveDateMs = if (alert.dateMs > 0L) alert.dateMs else alert.smsTimeMs
    val showClock = alert.smsTimeMs > 0L &&
        Instant.ofEpochMilli(effectiveDateMs).atZone(zone).toLocalDate() ==
        Instant.ofEpochMilli(alert.smsTimeMs).atZone(zone).toLocalDate()
    return formatDisplayTimestamp(
        dateMs = effectiveDateMs,
        smsTimeMs = if (showClock) alert.smsTimeMs else 0L,
        nowMs = nowMs,
        zone = zone,
    )
}
