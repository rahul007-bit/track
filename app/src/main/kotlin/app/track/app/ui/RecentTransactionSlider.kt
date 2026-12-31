package app.track.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.track.app.TransactionEntity
import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds

/**
 * Home's recent-transactions carousel. The caller supplies the already-selected
 * base-ledger list (newest across accounts); this component only caps it at five,
 * so month/account filtering stays with the caller.
 */
@Composable
fun RecentTransactionSlider(
    items: List<TransactionEntity>,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
    amountsHidden: Boolean,
    onOpenTransaction: (TransactionEntity) -> Unit,
    onViewAll: () -> Unit,
    scrollState: LazyListState = rememberLazyListState(),
    modifier: Modifier = Modifier,
) {
    val recentItems = items.take(5)
    val snapFlingBehavior = rememberSnapFlingBehavior(lazyListState = scrollState)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Recent transactions",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TrackTextButton(
                onClick = onViewAll,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "View all →",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        if (recentItems.isEmpty()) {
            RecentTransactionsEmptyState(
                modifier = Modifier.padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 4.dp),
            )
        } else {
            val cardWidthFraction = if (recentItems.size == 1) 1f else 0.80f
            LazyRow(
                state = scrollState,
                flingBehavior = snapFlingBehavior,
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            ) {
                items(recentItems, key = { it.id }) { tx ->
                    RecentTransactionCard(
                        tx = tx,
                        linkedChildren = linkedChildrenByParentId[tx.id].orEmpty(),
                        amountsHidden = amountsHidden,
                        onClick = { onOpenTransaction(tx) },
                        modifier = Modifier.fillParentMaxWidth(cardWidthFraction),
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentTransactionCard(
    tx: TransactionEntity,
    linkedChildren: List<TransactionEntity>,
    amountsHidden: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val kind = classifyTx(tx)
    val offsetByLink = linkedChildren.any {
        it.linkKind == LinkKinds.REFUND || it.linkKind == LinkKinds.PEER_RETURN
    }
    val badgeBackground = when (kind) {
        TxKind.SPEND -> TrackColors.SurfaceVariant
        TxKind.INCOME -> TrackColors.IncomeGreen.copy(alpha = 0.12f)
        TxKind.CREDIT -> TrackColors.SurfaceVariant
        TxKind.TRANSFER -> TrackColors.SurfaceVariant
        TxKind.BILL -> TrackColors.SurfaceVariant
    }
    val badgeForeground = when (kind) {
        TxKind.SPEND -> TrackColors.TextPrimary
        TxKind.INCOME -> TrackColors.IncomeGreen
        TxKind.CREDIT -> TrackColors.IncomeGreen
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
    val meta = recentCardMeta(tx, linkedChildren)
    val metaColor = if (offsetByLink) TrackColors.IncomeGreen else TrackColors.TextSecondary
    val shape = RoundedCornerShape(16.dp)

    Surface(
        color = TrackColors.Surface,
        shape = shape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = modifier
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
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
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = metaColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedAmountText(
                    text = amount,
                    style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = amountColor,
                    maxLines = 1,
                )
                Text(
                    text = formatDisplayTimestamp(tx.dateMs, tx.smsTimeMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = TrackColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun RecentTransactionsEmptyState(modifier: Modifier = Modifier) {
    Surface(
        color = TrackColors.Surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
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
    }
}

internal fun recentCardMeta(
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
