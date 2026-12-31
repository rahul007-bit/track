package app.track.app.ui.split

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.SplitDuplicateStore
import app.track.app.SplitExpenseRecord
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitPaymentEntity
import app.track.app.SplitResult
import app.track.app.SplitStore
import app.track.app.SplitSync
import app.track.app.ui.TrackAddFab
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackIconButton
import app.track.app.ui.TrackIcons
import app.track.app.ui.TrackTextButton
import app.track.app.ui.TrackTonalButton
import app.track.core.parser.Paise
import kotlin.math.abs
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

private sealed interface SplitGroupLoad {
    data object Loading : SplitGroupLoad
    data object Missing : SplitGroupLoad
    data class Ready(val snapshot: SplitGroupSnapshot) : SplitGroupLoad
}

/** Group page: where you stand, then expenses and payments by day. Actions show only when a caller handles them. */
@Composable
fun SplitGroupScreen(
    groupId: String,
    onBack: () -> Unit,
    onEditGroup: () -> Unit,
    modifier: Modifier = Modifier,
    onAddExpense: ((String) -> Unit)? = null,
    onOpenExpense: ((String) -> Unit)? = null,
    onOpenBalances: ((String) -> Unit)? = null,
    store: SplitStore = Graph.splitStore,
    sync: SplitSync = Graph.splitSync,
    duplicateStore: SplitDuplicateStore = Graph.splitDuplicates,
) {
    val load by produceState<SplitGroupLoad>(initialValue = SplitGroupLoad.Loading, groupId, store) {
        store.observeGroup(groupId).collect { snapshot ->
            value = if (snapshot != null) SplitGroupLoad.Ready(snapshot) else SplitGroupLoad.Missing
        }
    }
    val refresh = rememberSplitRefreshState(sync)
    val scope = rememberCoroutineScope()
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    var openPaymentId by rememberSaveable { mutableStateOf<String?>(null) }
    var paymentError by rememberSaveable { mutableStateOf<String?>(null) }
    var duplicateError by rememberSaveable { mutableStateOf<String?>(null) }
    val activity by remember(store) { store.observeActivity() }.collectAsState(initial = emptyList())
    var keptDuplicateKeys by remember(duplicateStore) { mutableStateOf(duplicateStore.keptBothKeys()) }

    when (val state = load) {
        SplitGroupLoad.Loading -> Column(
            modifier = modifier
                .fillMaxSize()
                .background(TrackColors.Background)
                .systemBarsPadding(),
        ) {
            SplitPageHeader(title = "", onBack = onBack)
        }

        SplitGroupLoad.Missing -> Column(
            modifier = modifier
                .fillMaxSize()
                .background(TrackColors.Background)
                .systemBarsPadding(),
        ) {
            SplitPageHeader(title = "", onBack = onBack)
            Text(
                text = "This group is no longer available.",
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        is SplitGroupLoad.Ready -> {
            val snapshot = state.snapshot
            val group = snapshot.group
            val net = splitGroupNetForMe(snapshot)
            val sections = remember(snapshot) { splitDaySections(snapshot) }
            val duplicatePairs = remember(snapshot, activity, keptDuplicateKeys) {
                splitDuplicatePaymentPairs(snapshot, activity)
                    .filter { it.key !in keptDuplicateKeys }
            }

            Column(
                modifier = modifier
                    .fillMaxSize()
                    .background(TrackColors.Background)
                    .systemBarsPadding(),
            ) {
                SplitPageHeader(
                    title = group.name,
                    onBack = onBack,
                    actions = {
                        TrackIconButton(
                            icon = TrackIcons.Edit,
                            contentDescription = if (snapshot.isDirect) "Edit person" else "Edit group",
                            active = false,
                            onClick = onEditGroup,
                        )
                    },
                )

                SplitRefreshErrorLine(refresh.error)

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    SplitRefreshBox(
                        state = refresh,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                top = 8.dp,
                                bottom = if (onAddExpense != null) 96.dp else 32.dp,
                            ),
                        ) {
                            item(key = "group-balance") {
                                GroupBalance(
                                    net = net,
                                    // With one other person the line would only repeat the amount above it.
                                    lines = if (snapshot.isDirect) emptyList() else splitOwesLines(snapshot),
                                    alone = snapshot.activeMembers.size == 1,
                                    onOpenBalances = onOpenBalances
                                        ?.takeIf { snapshot.transfers.isNotEmpty() }
                                        ?.let { open -> { open(group.id) } },
                                    onAddPerson = onEditGroup,
                                )
                            }

                            if (duplicatePairs.isNotEmpty() || duplicateError != null) {
                                item(key = "group-payment-duplicates") {
                                    Column(
                                        modifier = Modifier.padding(horizontal = SplitPageInset, vertical = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        duplicatePairs.forEach { pair ->
                                            val line = remember(snapshot, pair) {
                                                splitDuplicatePaymentPairLine(snapshot, pair)
                                            }
                                            Column {
                                                Text(
                                                    text = line,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = TrackColors.TextSecondary,
                                                )
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    TrackTextButton(
                                                        onClick = {
                                                            scope.launch {
                                                                when (store.removeDuplicatePayment(pair.first.id, pair.second.id)) {
                                                                    is SplitResult.Ok -> duplicateError = null
                                                                    is SplitResult.Failed ->
                                                                        duplicateError = "Couldn't remove it. Try again."
                                                                }
                                                            }
                                                        },
                                                    ) {
                                                        Text("Remove one", color = TrackColors.TextPrimary)
                                                    }
                                                    TrackTextButton(
                                                        onClick = {
                                                            duplicateStore.keepBoth(pair.key)
                                                            keptDuplicateKeys = keptDuplicateKeys + pair.key
                                                        },
                                                    ) {
                                                        Text("Keep both", color = TrackColors.TextSecondary)
                                                    }
                                                }
                                            }
                                        }
                                        duplicateError?.let { error ->
                                            Text(
                                                text = error,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = TrackColors.ErrorRed,
                                            )
                                        }
                                    }
                                }
                            }

                            if (sections.isEmpty()) {
                                item(key = "group-empty") {
                                    Text(
                                        text = "No expenses yet. Tap + to add one.",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = TrackColors.TextSecondary,
                                        modifier = Modifier.padding(horizontal = SplitPageInset, vertical = 32.dp),
                                    )
                                }
                            }
                            sections.forEach { section ->
                                item(key = "group-day-${section.day}") {
                                    Text(
                                        text = section.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = TrackColors.TextSecondary,
                                        modifier = Modifier
                                            .padding(horizontal = SplitPageInset)
                                            .padding(top = 24.dp, bottom = 4.dp),
                                    )
                                }
                                items(section.entries, key = { it.id }) { entry ->
                                    when (entry) {
                                        is SplitEntry.Expense -> SplitExpenseRow(
                                            record = entry.record,
                                            snapshot = snapshot,
                                            onClick = { onOpenExpense?.invoke(entry.id) },
                                        )

                                        is SplitEntry.Payment -> SplitPaymentRow(
                                            payment = entry.payment,
                                            snapshot = snapshot,
                                            onClick = {
                                                paymentError = null
                                                openPaymentId = entry.id
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (onAddExpense != null) {
                        TrackAddFab(
                            onClick = { onAddExpense(group.id) },
                            contentDescription = "Add expense",
                            containerColor = TrackColors.Accent,
                            contentColor = TrackColors.OnAccent,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .navigationBarsPadding()
                                .padding(16.dp),
                        )
                    }
                }

                snapshot.payments.firstOrNull { it.id == openPaymentId }?.let { payment ->
                    SplitRemovePaymentDialog(
                        paymentText = splitPaymentRowCopy(payment, snapshot).title,
                        error = paymentError,
                        onRemove = {
                            scope.launch {
                                when (store.deletePayment(payment.id)) {
                                    is SplitResult.Ok -> openPaymentId = null
                                    is SplitResult.Failed -> paymentError = "Couldn't remove it. Try again."
                                }
                            }
                        },
                        onDismiss = { openPaymentId = null },
                    )
                }
            }
        }
    }
}

/** Where you stand and who owes whom. All of it is one target that opens the balances. */
@Composable
private fun GroupBalance(
    net: Paise,
    lines: List<String>,
    alone: Boolean,
    onOpenBalances: (() -> Unit)?,
    onAddPerson: () -> Unit,
) {
    val direction = splitGroupDirection(net)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onOpenBalances != null) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = "See balances and settle up",
                        onClick = onOpenBalances,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = SplitPageInset, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            if (direction == null) {
                Text(
                    text = if (lines.isEmpty()) "All settled up" else "You're settled up",
                    style = MaterialTheme.typography.headlineSmall,
                    color = TrackColors.TextPrimary,
                )
            } else {
                Text(
                    text = direction,
                    style = MaterialTheme.typography.bodyLarge,
                    color = TrackColors.TextSecondary,
                )
                Text(
                    text = splitAmountText(abs(net)),
                    style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = if (net > 0L) TrackColors.IncomeGreen else TrackColors.TextPrimary,
                )
            }
            if (lines.isNotEmpty()) {
                val hidden = lines.size - SPLIT_OWES_LINE_LIMIT
                Column(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    lines.take(SPLIT_OWES_LINE_LIMIT).forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                            color = TrackColors.TextSecondary,
                        )
                    }
                    if (hidden > 0) {
                        Text(
                            text = "+$hidden more",
                            style = MaterialTheme.typography.bodyLarge,
                            color = TrackColors.Accent,
                        )
                    }
                }
            }
        }
        if (alone) TrackTonalButton(onClick = onAddPerson) { Text("Add people") }
    }
}

@Composable
private fun SplitExpenseRow(
    record: SplitExpenseRecord,
    snapshot: SplitGroupSnapshot,
    onClick: () -> Unit,
) {
    val copy = remember(record, snapshot) {
        splitExpenseRowCopy(record, snapshot)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "Edit", onClick = onClick)
            .heightIn(min = 68.dp)
            .clearAndSetSemantics { contentDescription = splitExpenseRowDescription(copy) }
            .padding(horizontal = SplitPageInset, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SplitBadge(
            icon = if (copy.isLoan) SplitIcons.Transfer else splitIconForCategory(copy.icon),
            modifier = Modifier.size(40.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = copy.title,
                style = MaterialTheme.typography.bodyLarge,
                color = TrackColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (copy.paidText.isNotBlank()) {
                Text(
                    text = copy.paidText,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = TrackColors.TextSecondary,
                )
            }
        }
        if (copy.notInvolved) {
            Text(
                text = "Not included",
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextSecondary,
            )
        } else if (copy.netAmount != null || copy.shareText != null || copy.netLabel != null || copy.shareLabel != null) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = copy.netAmount ?: copy.shareText.orEmpty(),
                    style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = if (copy.youGetBack) TrackColors.IncomeGreen else TrackColors.TextPrimary,
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    text = copy.netLabel ?: copy.shareLabel.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.TextSecondary,
                )
            }
        }
    }
}

/** Kept to one quiet line so the expenses stay the thing you read. */
@Composable
private fun SplitPaymentRow(
    payment: SplitPaymentEntity,
    snapshot: SplitGroupSnapshot,
    onClick: () -> Unit,
) {
    val copy = remember(payment, snapshot) {
        splitPaymentRowCopy(payment, snapshot)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "Remove payment", onClick = onClick)
            .heightIn(min = 48.dp)
            .clearAndSetSemantics { contentDescription = splitPaymentRowDescription(copy) }
            .padding(horizontal = SplitPageInset, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(modifier = Modifier.width(40.dp), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = SplitIcons.Transfer,
                contentDescription = null,
                tint = TrackColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = copy.title,
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
            color = TrackColors.TextSecondary,
            modifier = Modifier.weight(1f),
        )
    }
}