package app.track.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.track.core.parser.CardCycleSummary
import app.track.core.parser.Paise

/**
 * The previous bill wins when it still has a balance for the open cycle; a selected closed
 * cycle is reported from its own settlement before any earlier carry-forward remainder.
 * A closed cycle is only reported as paid when [CardCycleSummary.targetBillSettled] proves it.
 */
internal enum class NextBillState {
    PREVIOUS_BILL_DUE,
    PREVIOUS_BILL_SETTLED,
    CURRENT_CYCLE,
    CLOSED_BILL_SETTLED,
    CLOSED_CYCLE_PART_PAID,
    CLOSED_CYCLE,
}

internal fun nextBillState(summary: CardCycleSummary): NextBillState = when {
    !summary.isCurrentOpenCycle && summary.targetBillSettled -> NextBillState.CLOSED_BILL_SETTLED
    summary.previousBillRemainingPaise > 0L -> NextBillState.PREVIOUS_BILL_DUE
    summary.isCurrentOpenCycle && summary.previousBillSettled -> NextBillState.PREVIOUS_BILL_SETTLED
    summary.isCurrentOpenCycle -> NextBillState.CURRENT_CYCLE
    summary.targetCyclePaidPaise > 0L -> NextBillState.CLOSED_CYCLE_PART_PAID
    else -> NextBillState.CLOSED_CYCLE
}

/**
 * Renders the next card-cycle obligation from [account]'s [CardCycleSummary].
 * The caller picks the card; this component only presents the summary it is given.
 */
@Composable
fun NextCardBillCard(
    account: AccountBalanceSummary,
    amountsHidden: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val summary = account.cycleSummary ?: return
    val state = nextBillState(summary)
    val amountText: (Paise) -> String = { paise ->
        if (amountsHidden) "••••" else formatInrPaise(paise)
    }

    val title = if (summary.isCurrentOpenCycle) "Next card bill" else "Card bill"
    val dueDate = if (state == NextBillState.PREVIOUS_BILL_DUE) {
        summary.previousDueDate
    } else {
        summary.window.dueDate
    }
    val dueColor = when (state) {
        NextBillState.PREVIOUS_BILL_DUE -> TrackColors.WarningAmber
        NextBillState.CLOSED_BILL_SETTLED -> TrackColors.IncomeGreen
        else -> TrackColors.TextSecondary
    }
    val badge = when (state) {
        NextBillState.PREVIOUS_BILL_DUE -> "Due" to TrackColors.WarningAmber
        NextBillState.CLOSED_BILL_SETTLED -> "Settled" to TrackColors.IncomeGreen
        else -> null
    }

    val headlineLabel = when (state) {
        NextBillState.PREVIOUS_BILL_DUE -> "Previous bill remaining"
        NextBillState.CLOSED_BILL_SETTLED -> if (summary.targetBillMarkedPaid) "Bill marked paid by you" else "Bill paid"
        NextBillState.PREVIOUS_BILL_SETTLED, NextBillState.CURRENT_CYCLE,
        NextBillState.CLOSED_CYCLE_PART_PAID, NextBillState.CLOSED_CYCLE ->
            "Spends in this billing cycle"
    }
    val headlinePaise = when (state) {
        NextBillState.PREVIOUS_BILL_DUE -> summary.previousBillRemainingPaise
        NextBillState.CLOSED_BILL_SETTLED -> summary.targetCyclePaidPaise
        else -> summary.currentCycleSpendsPaise
    }
    val headlineColor = when (state) {
        NextBillState.PREVIOUS_BILL_DUE -> TrackColors.WarningAmber
        NextBillState.CLOSED_BILL_SETTLED -> TrackColors.IncomeGreen
        else -> TrackColors.TextPrimary
    }
    val support = when (state) {
        NextBillState.PREVIOUS_BILL_DUE -> when {
            summary.isCurrentOpenCycle -> BillLine(
                label = "Spends in this billing cycle",
                amountPaise = summary.currentCycleSpendsPaise,
                color = TrackColors.TextPrimary,
            )
            summary.targetBillSettled -> BillLine(
                label = if (summary.targetBillMarkedPaid) "Bill marked paid by you" else "Bill paid",
                amountPaise = summary.targetCyclePaidPaise,
                color = TrackColors.IncomeGreen,
            )
            else -> BillLine(
                label = "Spends in this billing cycle",
                amountPaise = summary.currentCycleSpendsPaise,
                color = TrackColors.TextPrimary,
            )
        }
        NextBillState.PREVIOUS_BILL_SETTLED -> BillLine(
            label = if (summary.previousBillMarkedPaid) "Last bill marked paid by you" else "Last bill paid",
            amountPaise = summary.previousCyclePaidPaise,
            color = TrackColors.IncomeGreen,
        )
        NextBillState.CLOSED_BILL_SETTLED -> BillLine(
            label = "Spends in this billing cycle",
            amountPaise = summary.currentCycleSpendsPaise,
            color = TrackColors.TextPrimary,
        )
        NextBillState.CLOSED_CYCLE_PART_PAID -> BillLine(
            label = "Paid",
            amountPaise = summary.targetCyclePaidPaise,
            color = TrackColors.IncomeGreen,
        )
        NextBillState.CURRENT_CYCLE, NextBillState.CLOSED_CYCLE -> null
    }
    val overpaidNote = if (state == NextBillState.CLOSED_BILL_SETTLED && !summary.targetBillMarkedPaid) {
        formatCycleOverpaidNote(
            paidPaise = summary.targetCyclePaidPaise,
            trackedPaise = summary.currentCycleSpendsPaise,
            amountText = amountText,
        )
    } else {
        null
    }

    val shape = CardShape
    val clickModifier = if (onClick != null) {
        Modifier
            .clip(shape)
            .clickable(onClick = onClick)
    } else {
        Modifier
    }
    val cycleFooter = if (state == NextBillState.PREVIOUS_BILL_DUE) {
        "Cycle ${formatCardCycleRange(summary.window)} · Due ${
            formatShortDayMonth(summary.window.dueDate)
        }"
    } else {
        "Cycle ${formatCardCycleRange(summary.window)}"
    }

    Surface(
        color = TrackColors.Surface,
        shape = shape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = modifier.then(clickModifier),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(ControlShape)
                        .background(TrackColors.SurfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = TrackIcons.Cards,
                        contentDescription = null,
                        tint = TrackColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium,
                        color = TrackColors.TextSecondary,
                    )
                    Text(
                        text = accountLabel(account),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                badge?.let { (text, color) ->
                    BillStatusBadge(text = text, color = color)
                }
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = headlineLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "Due ${formatShortDayMonth(dueDate)}",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = dueColor,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                AnimatedAmountText(
                    text = amountText(headlinePaise),
                    style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = headlineColor,
                )
            }

            support?.let { line ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = TrackColors.Divider)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = line.label,
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        AnimatedAmountText(
                            text = amountText(line.amountPaise),
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Medium,
                            color = line.color,
                            maxLines = 1,
                            contentAlignment = Alignment.TopEnd,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                    overpaidNote?.let { note ->
                        AnimatedAmountText(
                            text = note,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = TrackColors.TextSecondary,
                        )
                    }
                }
            }

            Text(
                text = cycleFooter,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = TrackColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private data class BillLine(
    val label: String,
    val amountPaise: Paise,
    val color: Color,
)

@Composable
private fun BillStatusBadge(text: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.12f),
        shape = ChipShape,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = color,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

private fun accountLabel(account: AccountBalanceSummary): String {
    val base = if (account.entry.endsWith("Card", ignoreCase = true)) {
        account.entry
    } else {
        "${account.entry} Card"
    }
    val last4 = account.pan?.takeIf { it.isNotBlank() }?.takeLast(4)
    return if (last4 != null) "$base ••$last4" else base
}
