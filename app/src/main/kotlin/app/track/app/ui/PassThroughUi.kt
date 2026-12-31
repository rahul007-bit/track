package app.track.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.track.app.PassThroughAnswer
import app.track.app.TransactionEntity
import app.track.app.maskAccountNumbersInName
import app.track.core.parser.LinkKinds
import app.track.core.parser.PassThroughGroup

internal fun passThroughInflowRows(
    group: PassThroughGroup,
    transactionsById: Map<Long, TransactionEntity>,
): List<TransactionEntity> = group.inflowIds
    .mapNotNull { transactionsById[it] }
    .sortedWith(compareBy({ it.dateMs }, { it.id }))

internal fun passThroughInflows(linkedChildren: List<TransactionEntity>): List<TransactionEntity> =
    linkedChildren
        .filter { it.linkKind == LinkKinds.PASS_THROUGH }
        .sortedWith(compareBy({ it.dateMs }, { it.id }))

internal fun passThroughAmountsText(
    group: PassThroughGroup,
    transactionsById: Map<Long, TransactionEntity>,
    amountsHidden: Boolean,
): String {
    if (amountsHidden) return "••••"
    val inflows = passThroughInflowRows(group, transactionsById)
    return inflows.joinToString(" + ") { formatInrPaise(it.amountPaise) }.ifEmpty { "••••" }
}

internal fun passThroughInlineLine(
    group: PassThroughGroup,
    transactionsById: Map<Long, TransactionEntity>,
    amountsHidden: Boolean,
): String = "Passed on? ${passThroughAmountsText(group, transactionsById, amountsHidden)} came in earlier"

internal fun passThroughPayerNames(inflows: List<TransactionEntity>): String =
    inflows.map { maskAccountNumbersInName(friendlyTitle(it)) }
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(", ")
        .ifEmpty { "someone else" }

internal fun passThroughDetailLine(
    outflow: TransactionEntity,
    inflows: List<TransactionEntity>,
    amountsHidden: Boolean = false,
): String {
    val amount = if (amountsHidden) "••••" else formatInrPaise(outflow.amountPaise)
    return "Passed on: $amount came in from ${passThroughPayerNames(inflows)}"
}

@Composable
private fun PassThroughActionButtons(onAnswer: (PassThroughAnswer) -> Unit) {
    val padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    TrackTextButton(
        onClick = { onAnswer(PassThroughAnswer.ACCEPT) },
        contentPadding = padding,
    ) {
        Text(
            text = "Yes, passed on",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = TrackColors.TextPrimary,
        )
    }
    TrackTextButton(
        onClick = { onAnswer(PassThroughAnswer.DECLINE) },
        contentPadding = padding,
    ) {
        Text(
            text = "No",
            style = MaterialTheme.typography.labelMedium,
            color = TrackColors.TextSecondary,
        )
    }
    TrackTextButton(
        onClick = { onAnswer(PassThroughAnswer.SNOOZE) },
        contentPadding = padding,
    ) {
        Text(
            text = "Not now",
            style = MaterialTheme.typography.labelMedium,
            color = TrackColors.TextSecondary,
        )
    }
}

/** Quiet line plus three actions, shown directly under a candidate outflow row. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PassThroughInlinePrompt(
    group: PassThroughGroup,
    transactionsById: Map<Long, TransactionEntity>,
    amountsHidden: Boolean,
    onAnswer: (PassThroughGroup, PassThroughAnswer) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = passThroughInlineLine(group, transactionsById, amountsHidden),
            style = MaterialTheme.typography.bodySmall,
            color = TrackColors.TextSecondary,
            modifier = Modifier.padding(start = 8.dp),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            PassThroughActionButtons(onAnswer = { answer -> onAnswer(group, answer) })
        }
    }
}

/** Needs Review backstop card for one pending pass-through suggestion. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PassThroughQuestionCard(
    group: PassThroughGroup,
    transactionsById: Map<Long, TransactionEntity>,
    amountsHidden: Boolean,
    onAnswer: (PassThroughGroup, PassThroughAnswer) -> Unit,
    modifier: Modifier = Modifier,
) {
    val outflow = transactionsById[group.outflowId]
    val inflows = passThroughInflowRows(group, transactionsById)
    val amount = if (amountsHidden) {
        "••••"
    } else {
        outflow?.let { formatInrPaise(it.amountPaise) } ?: "••••"
    }
    val cameIn = passThroughAmountsText(group, transactionsById, amountsHidden)
    Surface(
        color = TrackColors.Surface,
        shape = CardShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Passed on $amount?",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Text(
                text = "$cameIn came in earlier from ${passThroughPayerNames(inflows)}",
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
            )
            Text(
                text = "Neither side will count in your totals.",
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
            )
            FlowRow(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                PassThroughActionButtons(onAnswer = { answer -> onAnswer(group, answer) })
            }
        }
    }
}
