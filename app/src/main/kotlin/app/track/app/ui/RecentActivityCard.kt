package app.track.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.track.app.PassThroughAnswer
import app.track.app.TransactionEntity
import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds
import app.track.core.parser.PassThroughGroup

/**
 * Compact paper-ledger slip for Home showing the newest transactions at a glance
 * with a clear footer action into the full ledger.
 */
@Composable
fun RecentActivityCard(
    items: List<TransactionEntity>,
    totalCount: Int,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
    amountsHidden: Boolean,
    onOpenTransaction: (TransactionEntity) -> Unit,
    onViewAll: () -> Unit,
    modifier: Modifier = Modifier,
    onLongPressTransaction: ((TransactionEntity) -> Unit)? = null,
    businessTxnIds: Set<Long> = emptySet(),
    showBusinessTags: Boolean = false,
    transactionsById: Map<Long, TransactionEntity> = emptyMap(),
    passThroughByOutflow: Map<Long, PassThroughGroup> = emptyMap(),
    onAnswerPassThrough: (PassThroughGroup, PassThroughAnswer) -> Unit = { _, _ -> },
) {
    val recentItems = items.take(4)
    val cardShape = CardShape

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Recent activity",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                if (totalCount > 0) {
                    Text(
                        text = "$totalCount",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = TrackColors.TextSecondary,
                    )
                }
            }
            HomeActionPill(
                label = "See all",
                onClick = onViewAll,
            )
        }

        Surface(
            color = TrackColors.Surface,
            shape = cardShape,
            border = BorderStroke(1.dp, TrackColors.Divider),
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape),
        ) {
            if (recentItems.isEmpty()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "No transactions yet",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                    )
                    Text(
                        text = "New spends and credits will appear here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    recentItems.forEachIndexed { index, tx ->
                        RecentActivityRow(
                            tx = tx,
                            linkedChildren = linkedChildrenByParentId[tx.id].orEmpty(),
                            amountsHidden = amountsHidden,
                            onClick = { onOpenTransaction(tx) },
                            onLongClick = onLongPressTransaction?.let { longPress -> { longPress(tx) } },
                            isBusiness = tx.id in businessTxnIds,
                            showBusinessTag = showBusinessTags,
                        )
                        passThroughByOutflow[tx.id]?.let { group ->
                            PassThroughInlinePrompt(
                                group = group,
                                transactionsById = transactionsById,
                                amountsHidden = amountsHidden,
                                onAnswer = onAnswerPassThrough,
                                modifier = Modifier.padding(start = 56.dp, end = 8.dp, bottom = 8.dp),
                            )
                        }
                        if (index < recentItems.lastIndex) {
                            HorizontalDivider(
                                color = TrackColors.Divider,
                                thickness = 0.5.dp,
                                modifier = Modifier.padding(start = 64.dp, end = 16.dp),
                            )
                        }
                    }
                    HorizontalDivider(color = TrackColors.Divider)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button, onClick = onViewAll)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (totalCount > recentItems.size) {
                                "View all $totalCount transactions"
                            } else {
                                "View all transactions"
                            },
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Medium,
                            color = TrackColors.TextPrimary,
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentActivityRow(
    tx: TransactionEntity,
    linkedChildren: List<TransactionEntity>,
    amountsHidden: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    isBusiness: Boolean = false,
    showBusinessTag: Boolean = false,
) {
    val haptics = LocalHapticFeedback.current
    val kind = classifyTx(tx)
    val offsetByLink = linkedChildren.any {
        it.linkKind == LinkKinds.REFUND || it.linkKind == LinkKinds.PEER_RETURN
    }
    val badgeBackground = when (kind) {
        TxKind.SPEND -> TrackColors.SurfaceVariant
        TxKind.INCOME -> TrackColors.IncomeGreen.copy(alpha = 0.12f)
        TxKind.CREDIT -> TrackColors.IncomeGreen.copy(alpha = 0.12f)
        TxKind.TRANSFER -> TrackColors.SurfaceVariant
        TxKind.BILL -> TrackColors.WarningAmber.copy(alpha = 0.12f)
    }
    val badgeForeground = when (kind) {
        TxKind.SPEND -> TrackColors.TextPrimary
        TxKind.INCOME, TxKind.CREDIT -> TrackColors.IncomeGreen
        TxKind.TRANSFER -> TrackColors.TextSecondary
        TxKind.BILL -> TrackColors.WarningAmber
    }
    val amountColor = when {
        tx.transactionCategory == "unconfirmed" -> TrackColors.WarningAmber
        tx.excludeFromExpense -> TrackColors.TextSecondary
        kind == TxKind.INCOME || kind == TxKind.CREDIT -> TrackColors.IncomeGreen
        kind == TxKind.TRANSFER || kind == TxKind.BILL || offsetByLink -> TrackColors.TextSecondary
        else -> TrackColors.TextPrimary
    }
    val amount = if (amountsHidden) "••••" else amountPrefix(kind) + formatInrPaise(tx.amountPaise)
    val meta = recentActivityMeta(tx, linkedChildren)
    val metaColor = if (offsetByLink) TrackColors.IncomeGreen else TrackColors.TextSecondary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick?.let { longClick ->
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        longClick()
                    }
                },
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(ControlShape)
                .background(badgeBackground),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = badgeText(kind, tx),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = badgeForeground,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = friendlyTitle(tx, linkedChildren),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = metaColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (showBusinessTag && isBusiness) {
                    BusinessTag()
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            AnimatedAmountText(
                text = amount,
                style = TabularAmountStyle,
                fontWeight = FontWeight.Medium,
                color = amountColor,
                maxLines = 1,
                contentAlignment = Alignment.TopEnd,
            )
            Text(
                text = formatDisplayTimestamp(tx.dateMs, tx.smsTimeMs),
                style = MaterialTheme.typography.labelSmall,
                color = TrackColors.TextSecondary,
                maxLines = 1,
            )
        }
    }
}

/** Quiet text link for section headers: label plus a small chevron, no pill or fill. */
@Composable
internal fun HomeActionPill(
    label: String,
    onClick: () -> Unit,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    modifier: Modifier = Modifier,
    contentColor: Color? = null,
    minTouchHeight: Dp = 40.dp,
) {
    val tint = contentColor ?: TrackColors.TextSecondary
    Row(
        modifier = modifier
            .heightIn(min = minTouchHeight)
            .clip(ControlShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
        )
        Icon(
            imageVector = TrackIcons.ChevronRight,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
    }
}

internal fun recentActivityMeta(
    tx: TransactionEntity,
    linkedChildren: List<TransactionEntity>,
): String {
    settlementSubtitle(tx, linkedChildren)?.let { return it }
    val category = when {
        tx.category == Categories.SELF_TRANSFER -> Categories.SELF_TRANSFER
        tx.isIncome && (tx.category.isNullOrBlank() || tx.category == Categories.CREDITS) -> Categories.INCOME
        else -> tx.category
            ?.takeIf { it.isNotBlank() && it != Categories.UNCATEGORIZED }
            ?: friendlyTypeLabel(tx)
    }
    val status = friendlyLinkStatus(tx, linkedChildren)
        ?.takeIf { !it.contains(category, ignoreCase = true) }
    val account = if (!tx.pos.isNullOrBlank()) {
        val last4 = tx.pan?.filter(Char::isDigit)?.takeLast(4)
        if (last4.isNullOrBlank()) tx.entry else "${tx.entry} ••$last4"
    } else {
        null
    }
    return buildList {
        add(category)
        if (status != null) add(status) else account?.let(::add)
    }.joinToString(" • ")
}
