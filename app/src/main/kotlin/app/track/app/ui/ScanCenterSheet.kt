package app.track.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.track.app.ScanState
import app.track.app.ui.countWords
import app.track.core.parser.RulesEngine
import kotlinx.coroutines.launch

/**
 * Re-scans the inbox for transactions and bills, scoped to all senders or a
 * user-selected subset. Existing rows dedupe by SMS fingerprint; manual rows
 * are upgraded in place when a rule now understands them. This is the place to
 * apply new rules to old SMS; new SMS are still triaged on arrival.
 */
@Composable
fun ScanCenterSheet(
    senders: List<Pair<String, Int>>,
    scanState: ScanState,
    onScan: (Set<String>?) -> Unit,
    onTidyReview: suspend () -> Int,
    onDismiss: () -> Unit,
) {
    var allSenders by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var tidyResult by remember { mutableStateOf<String?>(null) }
    var tidying by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    TrackBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Scan SMS",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                TrackTextButton(onClick = onDismiss) {
                    Text("Done", color = TrackColors.TextPrimary)
                }
            }
            Text(
                text = "Reads your SMS again to find spends and bills that are not yet in the app. " +
                    "Existing transactions are not added twice.",
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
            )
            Text(
                text = "After an update, track checks your SMS again by itself. In a large inbox that covers the newest 50,000 from the last 12 months. " +
                    "Scan all SMS checks everything.",
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
            )

            Text(
                text = "Scope",
                style = MaterialTheme.typography.labelMedium,
                color = TrackColors.TextSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = allSenders,
                    onClick = { allSenders = true },
                    label = { Text("All senders") },
                )
                FilterChip(
                    selected = !allSenders,
                    onClick = { allSenders = false },
                    label = { Text("Selected (${selected.size})") },
                )
            }

            if (!allSenders) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = TrackColors.SurfaceVariant),
                    shape = ControlShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (senders.isEmpty()) {
                        Text(
                            text = "No review senders to choose from.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.TextSecondary,
                            modifier = Modifier.padding(12.dp),
                        )
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                            items(senders, key = { it.first }) { (sender, count) ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selected = if (sender in selected) selected - sender else selected + sender
                                        }
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = sender in selected,
                                        onCheckedChange = {
                                            selected = if (sender in selected) selected - sender else selected + sender
                                        },
                                    )
                                    Column {
                                        Text(
                                            text = RulesEngine.headerOf(sender),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = TrackColors.TextPrimary,
                                        )
                                        Text(
                                            text = countWords(count, "message in review", "messages in review"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TrackColors.TextSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Button(shape = ControlShape, 
                enabled = (allSenders || selected.isNotEmpty()) && scanState !is ScanState.Running,
                onClick = { onScan(if (allSenders) null else selected) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (scanState is ScanState.Running) {
                        "Scan in progress"
                    } else {
                        if (allSenders) "Scan all SMS" else "Scan ${selected.size} senders"
                    },
                )
            }

            TrackOutlinedButton(
                enabled = !tidying && scanState !is ScanState.Running,
                onClick = {
                    scope.launch {
                        tidying = true
                        tidyResult = runCatching { onTidyReview() }
                            .fold(
                                onSuccess = { count ->
                                    if (count == 1) {
                                        "Dismissed ${countWords(count, "message", "messages")} as not a payment. You can restore it from Not payments."
                                    } else {
                                        "Dismissed ${countWords(count, "message", "messages")} as not a payment. You can restore them from Not payments."
                                    }
                                },
                                onFailure = { "Couldn't tidy up. Try again." },
                            )
                        tidying = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (tidying) {
                    CircularProgressIndicator(
                        modifier = Modifier.padding(end = 8.dp),
                        strokeWidth = 2.dp,
                    )
                }
                Text("Tidy up non-payments")
            }
            tidyResult?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
            }

            ScanStatusCard(scanState)
        }
    }
}

@Composable
private fun ScanStatusCard(scanState: ScanState) {
    when (scanState) {
        ScanState.Idle -> Unit
        is ScanState.Running -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "${scanState.displayLabel} • ${formatScanCount(scanState.processed)} / " +
                        "${formatScanCount(scanState.total)} " +
                        if (scanState.phase == null) "SMS" else "checked",
                    style = MaterialTheme.typography.labelMedium,
                    color = TrackColors.TextPrimary,
                )
                LinearProgressIndicator(
                    progress = {
                        if (scanState.total <= 0) 0f
                        else scanState.processed.toFloat() / scanState.total.toFloat()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "${countWords(scanState.newTransactions, "transaction", "transactions")} • " +
                        "${countWords(scanState.newBills, "bill", "bills")} • " +
                        "${formatScanCount(scanState.newNeedsReview)} to review",
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
                Text(
                    text = "You can close this sheet; the scan keeps running in the background.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
            }
        }
        is ScanState.Completed -> {
            Card(
                colors = CardDefaults.cardColors(containerColor = TrackColors.SurfaceVariant),
                shape = ControlShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Scan finished: ${scanState.label}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                    )
                    Text(
                        text = "${formatScanCount(scanState.processed)} SMS checked • " +
                            "${formatScanCount(scanState.newTransactions)} new " +
                            "(${countWords(scanState.newBills, "bill", "bills")}) • " +
                            "${formatScanCount(scanState.newNeedsReview)} to review",
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
        is ScanState.Failed -> {
            Text(
                text = "Scan failed: ${scanState.message}",
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.ErrorRed,
            )
        }
    }
}
