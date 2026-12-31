package app.track.app.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.track.app.TransactionEntity
import app.track.core.parser.Paise

enum class SummarySourceKind {
    SPENDS,
    INCOME,
    CREDITS,
    REFUNDED,
    TRANSFERS,
    BILLS,
    EXCLUDED,
}

internal fun summarySourceTitle(kind: SummarySourceKind): String = when (kind) {
    SummarySourceKind.SPENDS -> "Counted spends"
    SummarySourceKind.INCOME -> "Income"
    SummarySourceKind.CREDITS -> "Account credits"
    SummarySourceKind.REFUNDED -> "Refunded & returned"
    SummarySourceKind.TRANSFERS -> "Transfers & repayments"
    SummarySourceKind.BILLS -> "Bill & statement alerts"
    SummarySourceKind.EXCLUDED -> "Not counted or not yet confirmed"
}

internal fun summarySourceSubtitle(kind: SummarySourceKind): String = when (kind) {
    SummarySourceKind.SPENDS -> "Spends before refunds. Tap a row to see where it came from"
    SummarySourceKind.INCOME -> "Credits marked as Income. Tap a row to edit or see where it came from"
    SummarySourceKind.CREDITS -> "Incoming credits not marked as Income yet. Tap a row to see where it came from or mark it as Income"
    SummarySourceKind.REFUNDED -> "Refunds and money returned by people are taken off spends"
    SummarySourceKind.TRANSFERS -> "Money moved between your own accounts and card payments are not counted in Spends"
    SummarySourceKind.BILLS -> "Pending bill and statement alerts in this period."
    SummarySourceKind.EXCLUDED -> "Payments not counted in Spends or not yet confirmed"
}

internal fun summarySourceItems(breakdown: SummaryBreakdown, kind: SummarySourceKind): List<TransactionEntity> =
    when (kind) {
        SummarySourceKind.SPENDS -> breakdown.spendItems
        SummarySourceKind.INCOME -> breakdown.incomeItems
        SummarySourceKind.CREDITS -> breakdown.creditItems
        SummarySourceKind.REFUNDED -> breakdown.refundItems
        SummarySourceKind.TRANSFERS -> breakdown.transferItems
        SummarySourceKind.BILLS -> breakdown.billItems
        SummarySourceKind.EXCLUDED -> breakdown.excludedSpendItems
    }

internal fun summarySourceFilter(kind: SummarySourceKind): TxFilter? = when (kind) {
    SummarySourceKind.SPENDS -> TxFilter.SPENDS
    SummarySourceKind.INCOME -> TxFilter.INCOME
    SummarySourceKind.CREDITS -> TxFilter.CREDITS
    SummarySourceKind.TRANSFERS -> TxFilter.TRANSFERS
    SummarySourceKind.BILLS -> TxFilter.BILLS
    SummarySourceKind.REFUNDED, SummarySourceKind.EXCLUDED -> null
}

/** A summary chip: an amount (animated) plus its trailing word, or a static label. */
private data class SummaryPill(
    val kind: SummarySourceKind,
    val amountPaise: Paise?,
    val label: String,
    val dotColor: Color,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SummaryNotesPillRow(
    summary: MonthSummary,
    amountsHidden: Boolean,
    onSelectKind: (SummarySourceKind) -> Unit,
    modifier: Modifier = Modifier,
    chipBackground: Color? = null,
    chipBorder: Color? = null,
    textPrimary: Color? = null,
    textSecondary: Color? = null,
    incomeColor: Color? = null,
    warningColor: Color? = null,
) {
    val chipBg = chipBackground ?: TrackColors.SurfaceVariant
    val borderColor = chipBorder ?: TrackColors.Divider
    val primaryText = textPrimary ?: TrackColors.TextPrimary
    val secondaryText = textSecondary ?: TrackColors.TextSecondary
    val income = incomeColor ?: TrackColors.IncomeGreen
    val warning = warningColor ?: TrackColors.WarningAmber
    val amountText: (Paise) -> String = { paise ->
        if (amountsHidden) "••••" else formatInrPaise(paise)
    }
    val pills = buildList {
        if (summary.creditsPaise > 0L) {
            add(
                SummaryPill(
                    SummarySourceKind.CREDITS,
                    summary.creditsPaise,
                    "credits",
                    income,
                ),
            )
        }
        if (summary.savedByLinksPaise > 0L) {
            add(
                SummaryPill(
                    SummarySourceKind.REFUNDED,
                    summary.savedByLinksPaise,
                    "refunded",
                    income,
                ),
            )
        }
        if (summary.transfersPaise > 0L) {
            add(
                SummaryPill(
                    SummarySourceKind.TRANSFERS,
                    summary.transfersPaise,
                    "transfers",
                    secondaryText,
                ),
            )
        }
        if (summary.billCount > 0) {
            add(
                SummaryPill(
                    SummarySourceKind.BILLS,
                    null,
                    countWords(summary.billCount, "bill alert", "bill alerts"),
                    warning,
                ),
            )
        }
    }
    if (pills.isEmpty()) return

    val pillTextStyle = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(tween(180)),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        pills.forEach { pill ->
            val shape = ChipShape
            Surface(
                color = chipBg,
                shape = shape,
                border = BorderStroke(1.dp, borderColor),
                modifier = Modifier
                    .clip(shape)
                    .clickable { onSelectKind(pill.kind) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(pill.dotColor),
                    )
                    if (pill.amountPaise != null) {
                        AnimatedAmountText(
                            text = amountText(pill.amountPaise),
                            style = pillTextStyle,
                            fontWeight = FontWeight.Medium,
                            color = primaryText,
                            maxLines = 1,
                        )
                    }
                    Text(
                        text = pill.label,
                        style = pillTextStyle,
                        fontWeight = FontWeight.Medium,
                        color = primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = TrackIcons.ChevronRight,
                        contentDescription = null,
                        tint = secondaryText,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun SpendsFormulaInfoSheet(
    periodLabel: String,
    breakdown: SummaryBreakdown,
    amountsHidden: Boolean,
    onInspectKind: (SummarySourceKind) -> Unit,
    onDismiss: () -> Unit,
) {
    val amountText: (Paise) -> String = { paise ->
        if (amountsHidden) "••••" else formatInrPaise(paise)
    }
    val summary = breakdown.summary

    TrackBottomSheet(onDismiss = onDismiss) {
        val sheetDrag = LocalSheetDragState.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth().sheetDragRegion(sheetDrag)) {
                Text(
                    text = "How totals are calculated",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                Text(
                    text = "$periodLabel • Tap a row to see where it came from",
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
            }

            Surface(
                color = TrackColors.SurfaceVariant,
                shape = CardShape,
                border = BorderStroke(1.dp, TrackColors.Divider),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FormulaRow(
                        label = "Spends before refunds (${breakdown.spendItems.size})",
                        amount = amountText(breakdown.grossSpendsPaise),
                        color = TrackColors.TextPrimary,
                        clickable = breakdown.spendItems.isNotEmpty(),
                        onClick = { onInspectKind(SummarySourceKind.SPENDS) },
                    )
                    if (breakdown.linkedRefundOffsetsPaise > 0L) {
                        FormulaRow(
                            label = "Minus refunds matched to a spend",
                            amount = if (amountsHidden) "••••" else formatInrPaise(-breakdown.linkedRefundOffsetsPaise),
                            color = TrackColors.IncomeGreen,
                            clickable = breakdown.refundItems.isNotEmpty(),
                            onClick = { onInspectKind(SummarySourceKind.REFUNDED) },
                        )
                    }
                    if (breakdown.unlinkedRefundOffsetsPaise > 0L) {
                        FormulaRow(
                            label = "Minus other refunds",
                            amount = if (amountsHidden) "••••" else formatInrPaise(-breakdown.unlinkedRefundOffsetsPaise),
                            color = TrackColors.IncomeGreen,
                            clickable = breakdown.refundItems.isNotEmpty(),
                            onClick = { onInspectKind(SummarySourceKind.REFUNDED) },
                        )
                    }
                    HorizontalDivider(color = TrackColors.Divider)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Spends",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = TrackColors.TextPrimary,
                        )
                        Text(
                            text = amountText(summary.spendsPaise),
                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Medium,
                            color = TrackColors.TextPrimary,
                        )
                    }
                }
            }

            Text(
                text = "Not counted in Spends",
                style = MaterialTheme.typography.labelLarge,
                color = TrackColors.TextSecondary,
            )

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val extraRows = buildList {
                    if (breakdown.incomeItems.isNotEmpty()) {
                        add(
                            Triple(
                                SummarySourceKind.INCOME,
                                "Income (${breakdown.incomeItems.size})",
                                amountText(summary.incomePaise),
                            ),
                        )
                    }
                    if (breakdown.creditItems.isNotEmpty()) {
                        add(
                            Triple(
                                SummarySourceKind.CREDITS,
                                "Account credits (${breakdown.creditItems.size})",
                                amountText(summary.creditsPaise),
                            ),
                        )
                    }
                    if (breakdown.transferItems.isNotEmpty()) {
                        add(
                            Triple(
                                SummarySourceKind.TRANSFERS,
                                "Transfers & repayments (${breakdown.transferItems.size})",
                                amountText(summary.transfersPaise),
                            ),
                        )
                    }
                    if (breakdown.excludedSpendItems.isNotEmpty()) {
                        add(
                            Triple(
                                SummarySourceKind.EXCLUDED,
                                "Not counted or not yet confirmed (${breakdown.excludedSpendItems.size})",
                                amountText(breakdown.excludedSpendsPaise),
                            ),
                        )
                    }
                }
                if (extraRows.isEmpty()) {
                    Text(
                        text = "Transfers, duplicates, bill alerts, and anything excluded are not counted in Spends",
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                    )
                } else {
                    extraRows.forEachIndexed { index, (kind, label, value) ->
                        val shape = groupedItemShape(index, extraRows.size)
                        Surface(
                            color = TrackColors.SurfaceVariant,
                            shape = shape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .clickable { onInspectKind(kind) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TrackColors.TextPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.Medium,
                                    color = TrackColors.TextSecondary,
                                    modifier = Modifier.padding(end = 4.dp),
                                )
                                Icon(
                                    imageVector = TrackIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = TrackColors.TextSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormulaRow(
    label: String,
    amount: String,
    color: Color,
    clickable: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(if (clickable) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = TrackColors.TextSecondary,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Text(
            text = amount,
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            color = color,
        )
        if (clickable) {
            Icon(
                imageVector = TrackIcons.ChevronRight,
                contentDescription = null,
                tint = TrackColors.TextSecondary,
                modifier = Modifier.padding(start = 4.dp).size(14.dp),
            )
        }
    }
}

@Composable
internal fun SummarySourceSheet(
    kind: SummarySourceKind,
    periodLabel: String,
    items: List<TransactionEntity>,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
    amountsHidden: Boolean,
    onOpenTransaction: (TransactionEntity) -> Unit,
    onOpenInTransactions: ((TxFilter) -> Unit)? = null,
    showBusinessTags: Boolean = false,
    businessTxnIds: Set<Long> = emptySet(),
    onDismiss: () -> Unit,
) {
    val totalPaise = items.sumOf { it.amountPaise }
    val amountText: (Paise) -> String = { paise ->
        if (amountsHidden) "••••" else formatInrPaise(paise)
    }
    val matchingFilter = summarySourceFilter(kind)

    TrackBottomSheet(onDismiss = onDismiss) {
        val sheetDrag = LocalSheetDragState.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth().sheetDragRegion(sheetDrag)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = summarySourceTitle(kind),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    if (kind != SummarySourceKind.BILLS) {
                        Text(
                            text = amountText(totalPaise),
                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Medium,
                            color = when (kind) {
                                SummarySourceKind.CREDITS, SummarySourceKind.REFUNDED, SummarySourceKind.INCOME ->
                                    TrackColors.IncomeGreen
                                else -> TrackColors.TextPrimary
                            },
                        )
                    }
                }
                Text(
                    text = "$periodLabel • ${summarySourceSubtitle(kind)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }

            if (items.isEmpty()) {
                Text(
                    text = "No matching transactions in this period",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.TextSecondary,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    itemsIndexed(items, key = { _, tx -> tx.id }) { index, tx ->
                        val shape = groupedItemShape(index, items.size)
                        val linkedChildren = linkedChildrenByParentId[tx.id].orEmpty()
                        Surface(
                            color = TrackColors.SurfaceVariant,
                            shape = shape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .clickable { onOpenTransaction(tx) },
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = friendlyTitle(tx, linkedChildren),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = TrackColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                                    )
                                    if (showBusinessTags && tx.id in businessTxnIds) {
                                        BusinessTag(modifier = Modifier.padding(end = 8.dp))
                                    }
                                    Text(
                                        text = amountText(tx.amountPaise),
                                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.Medium,
                                        color = when (kind) {
                                            SummarySourceKind.CREDITS, SummarySourceKind.REFUNDED, SummarySourceKind.INCOME ->
                                                TrackColors.IncomeGreen
                                            SummarySourceKind.BILLS -> TrackColors.WarningAmber
                                            else -> TrackColors.TextPrimary
                                        },
                                    )
                                }
                                Text(
                                    text = "${transactionSourceLabel(tx)} • ${formatDisplayTimestamp(tx.dateMs, tx.smsTimeMs)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TrackColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = tx.body.trim(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TrackColors.TextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            if (matchingFilter != null && onOpenInTransactions != null && items.isNotEmpty()) {
                Button(
                    shape = ControlShape,
                    onClick = { onOpenInTransactions(matchingFilter) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Filter in Transactions")
                }
            }
        }
    }
}
