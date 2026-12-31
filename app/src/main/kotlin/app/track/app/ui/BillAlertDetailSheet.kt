package app.track.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.track.app.BillAlertPaidEntity
import app.track.app.TransactionEntity
import java.time.ZoneId

private const val MAX_LINK_CANDIDATES = 20

/**
 * Payment rows a user can attach as evidence. Bill and upcoming rows stay out so an alert is
 * never linked to itself, and the alert's own transaction is always excluded.
 */
internal fun billAlertLinkCandidates(
    transactions: List<TransactionEntity>,
    alert: HomeBillAlert,
    limit: Int = MAX_LINK_CANDIDATES,
): List<TransactionEntity> {
    if (limit <= 0) return emptyList()
    val ownTransactionId = alert.transaction?.id
    return transactions.asSequence()
        .filter { it.id != ownTransactionId }
        .filter { it.smsType != "statement" && it.transactionCategory != "upcoming" }
        .sortedWith(
            compareByDescending<TransactionEntity> { if (it.dateMs > 0L) it.dateMs else it.smsTimeMs }
                .thenByDescending { it.id },
        )
        .take(limit)
        .toList()
}

internal fun billAlertPaidMarker(
    alert: HomeBillAlert,
    existing: BillAlertPaidEntity?,
    paidAtMs: Long,
    linkedTxnId: Long? = existing?.linkedTxnId,
    evidenceText: String? = existing?.evidenceText,
): BillAlertPaidEntity? {
    val key = billAlertMarkerKey(alert) ?: return null
    return BillAlertPaidEntity(
        id = existing?.id ?: 0L,
        sourceType = key.first,
        sourceId = key.second,
        paidAtMs = existing?.paidAtMs ?: paidAtMs,
        linkedTxnId = linkedTxnId,
        evidenceText = evidenceText?.trim()?.take(500)?.takeIf { it.isNotEmpty() },
    )
}

/** Evidence held locally while the alert is unpaid; only the explicit action writes it. */
internal data class BillAlertPaidDraft(
    val linkedTxnId: Long? = null,
    val evidenceText: String? = null,
)

internal fun billAlertPaidDraft(
    linkedTxnId: Long?,
    evidenceText: String,
): BillAlertPaidDraft = BillAlertPaidDraft(
    linkedTxnId = linkedTxnId,
    evidenceText = evidenceText.trim().take(500).takeIf { it.isNotEmpty() },
)

internal data class BillAlertPaidUndo(
    val sourceType: String,
    val sourceId: Long,
    val reviewIdToRestore: Long?,
)

internal fun billAlertPaidUndo(
    alert: HomeBillAlert,
    marker: BillAlertPaidEntity?,
): BillAlertPaidUndo? {
    if (marker == null) return null
    val key = billAlertMarkerKey(alert) ?: return null
    if (marker.sourceType != key.first || marker.sourceId != key.second) return null
    return BillAlertPaidUndo(
        sourceType = key.first,
        sourceId = key.second,
        reviewIdToRestore = alert.reviewId,
    )
}

@Composable
internal fun BillAlertDetailSheet(
    alert: HomeBillAlert,
    marker: BillAlertPaidEntity?,
    paidTransaction: TransactionEntity?,
    linkedEvidence: TransactionEntity?,
    candidates: List<TransactionEntity>,
    amountsHidden: Boolean,
    onMarkPaid: (BillAlertPaidDraft) -> Unit,
    onUndo: () -> Unit,
    onLinkTransaction: (TransactionEntity) -> Unit,
    onClearLink: () -> Unit,
    onSaveEvidence: (String) -> Unit,
    onClearEvidence: () -> Unit,
    onOpenTransaction: (TransactionEntity) -> Unit,
    onOpenReview: () -> Unit,
    onDismiss: () -> Unit,
) {
    var showLinkPicker by remember(alert.id, marker?.linkedTxnId) { mutableStateOf(false) }
    var evidenceDraft by remember(alert.id, marker?.evidenceText) { mutableStateOf("") }
    var stagedPayment by remember(alert.id, marker) { mutableStateOf<TransactionEntity?>(null) }
    val settledByLinkEngine = billAlertSettledByLinkEngine(alert)
    val canEditPaid = !settledByLinkEngine
    val staging = marker == null
    val shownLink = if (staging) stagedPayment else linkedEvidence
    val amountText = billAlertAmountText(alert, paidTransaction, amountsHidden)

    val selectLink: (TransactionEntity) -> Unit = { candidate ->
        showLinkPicker = false
        if (staging) {
            stagedPayment = candidate
        } else {
            onLinkTransaction(candidate)
        }
    }
    val clearLink: () -> Unit = {
        if (staging) {
            stagedPayment = null
        } else {
            onClearLink()
        }
    }

    TrackBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetDragRegion(LocalSheetDragState.current),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = displayBillAlertTitle(alert),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = billAlertStatusLine(
                            alert = alert,
                            paidTransaction = paidTransaction,
                            zone = ZoneId.systemDefault(),
                            nowMs = System.currentTimeMillis(),
                            marker = marker,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (alert.settled) TrackColors.IncomeGreen else TrackColors.TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    amountText?.let { text ->
                        Text(
                            text = text,
                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Medium,
                            color = if (alert.settled) TrackColors.IncomeGreen else TrackColors.TextPrimary,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
                val sourceTransaction = alert.transaction
                if (sourceTransaction != null) {
                    CompactTextAction(
                        text = "View transaction",
                        onClick = { onOpenTransaction(sourceTransaction) },
                        horizontalPadding = 0.dp,
                    )
                } else if (marker == null) {
                    CompactTextAction(
                        text = "Open review",
                        onClick = onOpenReview,
                        horizontalPadding = 0.dp,
                    )
                }
            }

            HorizontalDivider(color = TrackColors.Divider)

            if (!canEditPaid) {
                PaidStateRow(note = "Paid by a linked payment")
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Payment message",
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (shownLink != null) {
                            CompactTextAction(
                                text = "Remove link",
                                onClick = clearLink,
                                color = TrackColors.ErrorRed,
                            )
                        }
                        CompactTextAction(
                            text = if (shownLink != null) "Change" else "Link payment",
                            onClick = { showLinkPicker = !showLinkPicker },
                        )
                    }
                }

                shownLink?.let { evidence ->
                    Surface(
                        color = TrackColors.SurfaceVariant,
                        shape = ControlShape,
                        border = BorderStroke(1.dp, TrackColors.Divider),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = if (amountsHidden) "Linked payment" else friendlyTitle(evidence),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TrackColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = formatDisplayTimestamp(evidence.dateMs, evidence.smsTimeMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TrackColors.TextSecondary,
                                )
                            }
                            Text(
                                text = if (amountsHidden) "••••" else formatInrPaise(evidence.amountPaise),
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Medium,
                                color = TrackColors.TextPrimary,
                            )
                        }
                    }
                }

                if (showLinkPicker) {
                    if (candidates.isEmpty()) {
                        Text(
                            text = "No transactions found",
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.TextSecondary,
                        )
                    } else {
                        candidates.forEachIndexed { index, candidate ->
                            val shape = groupedItemShape(index, candidates.size)
                            Surface(
                                color = TrackColors.SurfaceVariant,
                                shape = shape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .clickable { selectLink(candidate) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = if (amountsHidden) "Payment" else friendlyTitle(candidate),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = TrackColors.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = formatDisplayTimestamp(candidate.dateMs, candidate.smsTimeMs),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TrackColors.TextSecondary,
                                        )
                                    }
                                    Text(
                                        text = if (amountsHidden) "••••" else formatInrPaise(candidate.amountPaise),
                                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.Medium,
                                        color = TrackColors.TextPrimary,
                                    )
                                }
                            }
                        }
                    }
                }

                val storedEvidence = marker?.evidenceText
                if (storedEvidence != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Pasted text",
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.TextSecondary,
                        )
                        CompactTextAction(
                            text = "Clear text",
                            onClick = onClearEvidence,
                            color = TrackColors.ErrorRed,
                        )
                    }
                    Surface(
                        color = TrackColors.SurfaceVariant,
                        shape = ControlShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (amountsHidden) {
                                "Saved text is hidden while amounts are hidden"
                            } else {
                                storedEvidence
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.TextPrimary,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                } else {
                    Text(
                        text = "Paste text",
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                    )
                    TrackTextField(
                        value = evidenceDraft,
                        onValueChange = { evidenceDraft = it.take(500) },
                        placeholder = "Payment message or note",
                        singleLine = false,
                        maxLines = 4,
                        textStyle = MaterialTheme.typography.bodySmall,
                        showClearButton = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!staging) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TrackOutlinedButton(
                                onClick = { onSaveEvidence(evidenceDraft) },
                                enabled = evidenceDraft.isNotBlank(),
                            ) {
                                Text("Save text")
                            }
                        }
                    }
                }

                if (staging) {
                    Button(shape = ControlShape, 
                        onClick = { onMarkPaid(billAlertPaidDraft(stagedPayment?.id, evidenceDraft)) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TrackColors.Accent,
                            contentColor = TrackColors.OnAccent,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Mark as paid")
                    }
                } else {
                    PaidStateRow(
                        note = if (linkedEvidence != null) {
                            "Payment linked"
                        } else {
                            "Marked paid by you"
                        },
                        onUndo = onUndo,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = TrackColors.TextPrimary,
    horizontalPadding: Dp = 8.dp,
) {
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(ControlShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = color,
        )
    }
}

@Composable
private fun PaidStateRow(
    note: String,
    onUndo: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Paid",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.IncomeGreen,
            )
            Text(
                text = note,
                style = MaterialTheme.typography.labelSmall,
                color = TrackColors.TextSecondary,
            )
        }
        if (onUndo != null) {
            TrackTextButton(onClick = onUndo) {
                Text("Undo")
            }
        }
    }
}
