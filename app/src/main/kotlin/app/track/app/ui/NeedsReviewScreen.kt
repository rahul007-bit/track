package app.track.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.NeedsReviewEntity
import app.track.app.PassThroughAnswer
import app.track.app.ScanState
import app.track.app.TransactionEntity
import app.track.app.ui.countWords
import app.track.core.parser.Categories
import app.track.core.parser.PassThroughGroup
import app.track.core.parser.RegularIncomeCandidate
import app.track.core.parser.RulesEngine
import kotlinx.coroutines.launch

private enum class ReviewFilter(val label: String) {
    ALL("All"),
    NEW_SENDER("New senders"),
    SPEND("Spends"),
    INCOME("Income"),
    BILLS("Bills"),
    UPCOMING("Upcoming"),
    UNCLEAR("Unclear"),
    NOT_TXN("Not payments"),
}

private const val REASON_NEW_SENDER = "no_sender_rule"

private enum class ManualSaveType(
    val label: String,
    val smsType: String,
    val transactionType: String,
    val transactionCategory: String?,
    val defaultPos: String? = null,
) {
    SPEND("Spend", "transaction", "upi", null),
    CASH("Cash withdrawal", "transaction", "debit_card", null, "ATM Cash Withdrawal"),
    CARD("Card spend", "transaction", "credit_card", null),
    INCOME("Income", "transaction", "upi_credit", null),
    BILL("Bill due", "statement", "bill_pay", null),
    TRANSFER("Transfer", "transaction", "internal_transfer", null),
}

private fun ReviewFilter.matches(kind: ReviewGuessKind): Boolean = when (this) {
    ReviewFilter.ALL -> true
    ReviewFilter.NEW_SENDER -> true
    ReviewFilter.SPEND -> kind == ReviewGuessKind.TXN_SPEND
    ReviewFilter.INCOME -> kind == ReviewGuessKind.TXN_INCOME
    ReviewFilter.BILLS -> kind == ReviewGuessKind.BILL
    ReviewFilter.UPCOMING -> kind == ReviewGuessKind.UPCOMING
    ReviewFilter.UNCLEAR -> kind == ReviewGuessKind.UNCLEAR
    ReviewFilter.NOT_TXN -> kind == ReviewGuessKind.NOT_TXN
}

private fun ReviewFilter.matchesItem(item: NeedsReviewEntity, kind: ReviewGuessKind): Boolean =
    if (this == ReviewFilter.NEW_SENDER) item.reason == REASON_NEW_SENDER else matches(kind)

private fun reviewReasonLabel(reason: String?): String = when (reason) {
    "auto" -> "Ignored automatically"
    "promo" -> "Offer or promo"
    "order" -> "Order update"
    "service" -> "Bank notice"
    "stats" -> "Business stats"
    "reminder" -> "Reminder"
    "duplicate" -> "Duplicate message"
    "sender" -> "Sender ignored"
    "user" -> "Ignored"
    "legacy" -> "Ignored earlier"
    "resolved" -> "Added as a transaction"
    "parsed" -> "Already added"
    else -> "Not a payment"
}

private const val REVIEW_PAGE_SIZE = 1_000

private data class NeedsReviewSnapshot(
    val actionable: List<Pair<NeedsReviewEntity, ReviewSuggestion>> = emptyList(),
    val pendingUnclear: List<Pair<NeedsReviewEntity, ReviewSuggestion>> = emptyList(),
    val notTxnLog: List<NeedsReviewEntity> = emptyList(),
    val senderCounts: List<Map.Entry<String, Int>> = emptyList(),
    val kindCounts: Map<ReviewGuessKind, Int> = emptyMap(),
    val actionableTotal: Int = 0,
    val newSenderCount: Int = 0,
    val poolSize: Int = 0,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NeedsReviewScreen(
    items: List<NeedsReviewEntity>,
    ignored: List<NeedsReviewEntity>,
    scanState: ScanState,
    initialSender: String? = null,
    onBack: () -> Unit,
    onResolveToTransaction: suspend (reviewId: Long, tx: TransactionEntity) -> Unit,
    onDismissItem: suspend (reviewId: Long) -> Unit,
    onDismissBySender: suspend (sender: String) -> Unit,
    onRestoreItem: suspend (reviewId: Long) -> Unit,
    onScan: (Set<String>?) -> Unit,
    onTidyReview: suspend () -> Int,
    onDonateReview: (List<NeedsReviewEntity>) -> Unit,
    regularIncomeCandidate: RegularIncomeCandidate? = null,
    amountsHidden: Boolean = false,
    onAnswerRegularIncome: (String?) -> Unit = {},
    passThroughSuggestion: PassThroughGroup? = null,
    transactionsById: Map<Long, TransactionEntity> = emptyMap(),
    onAnswerPassThrough: (PassThroughGroup, PassThroughAnswer) -> Unit = { _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var filter by remember { mutableStateOf(ReviewFilter.ALL) }
    var activeItem by remember { mutableStateOf<NeedsReviewEntity?>(null) }
    var senderFilter by remember(initialSender) {
        mutableStateOf(initialSender?.let(::setOf) ?: emptySet())
    }
    var showSenderSheet by remember { mutableStateOf(false) }
    var showScanSheet by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var pageLimit by remember(filter, senderFilter, query) { mutableStateOf(REVIEW_PAGE_SIZE) }
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val listState = rememberLazyListState()
    val showScrollShortcut by remember {
        derivedStateOf { shouldShowScrollShortcut(listState.firstVisibleItemIndex) }
    }

    val reviewSnapshot = rememberBackgroundDerived(
        items,
        ignored,
        senderFilter,
        query,
        pageLimit,
        initial = NeedsReviewSnapshot(),
    ) {
        val counts = HashMap<String, Int>(256)
        for (item in items) counts[item.sender] = (counts[item.sender] ?: 0) + 1
        for (item in ignored) counts[item.sender] = (counts[item.sender] ?: 0) + 1
        val senderCounts = counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })

        // Filter by sender & search first so inspecting a sender or search term classifies only
        // matching rows, and page unfiltered massive inboxes in 1K increments.
        val matchedPending = items.filter { row ->
            (senderFilter.isEmpty() || row.sender in senderFilter) &&
                (query.isBlank() ||
                    row.body.contains(query, ignoreCase = true) ||
                    row.sender.contains(query, ignoreCase = true))
        }
        val effectiveLimit = if (senderFilter.isNotEmpty() || query.isNotBlank()) {
            matchedPending.size
        } else {
            minOf(pageLimit, matchedPending.size)
        }
        val windowPending = if (effectiveLimit < matchedPending.size) {
            matchedPending.take(effectiveLimit)
        } else {
            matchedPending
        }
        val classified = windowPending.map { it to inferReviewSuggestion(it.sender, it.body) }
        val actionable = classified.filter { it.second.kind.isActionableReviewKind() }
        val pendingUnclear = classified.filter { it.second.kind == ReviewGuessKind.UNCLEAR }
        val matchedIgnored = ignored.filter { row ->
            (senderFilter.isEmpty() || row.sender in senderFilter) &&
                (query.isBlank() ||
                    row.body.contains(query, ignoreCase = true) ||
                    row.sender.contains(query, ignoreCase = true))
        }
        val kindCounts = HashMap<ReviewGuessKind, Int>()
        var actionableTotal = 0
        var newSenderCount = 0
        val pendingNotTxn = ArrayList<NeedsReviewEntity>()
        for (row in matchedPending) {
            val kind = reviewGuessKind(row)
            kindCounts[kind] = (kindCounts[kind] ?: 0) + 1
            if (kind.isActionableReviewKind()) {
                actionableTotal += 1
                if (row.reason == REASON_NEW_SENDER) newSenderCount += 1
            } else if (kind == ReviewGuessKind.NOT_TXN) {
                pendingNotTxn += row
            }
        }
        val notTxnLog = (pendingNotTxn + matchedIgnored).sortedByDescending { it.smsTimeMs }
        NeedsReviewSnapshot(
            actionable = actionable,
            pendingUnclear = pendingUnclear,
            notTxnLog = notTxnLog,
            senderCounts = senderCounts,
            kindCounts = kindCounts,
            actionableTotal = actionableTotal,
            newSenderCount = newSenderCount,
            poolSize = matchedPending.size,
        )
    }
    val actionable = reviewSnapshot.actionable
    val pendingUnclear = reviewSnapshot.pendingUnclear
    val notTxnLog = reviewSnapshot.notTxnLog
    val senderCounts = reviewSnapshot.senderCounts
    val kindCounts = reviewSnapshot.kindCounts

    val visiblePending = remember(actionable, pendingUnclear, filter) {
        val pool = if (filter == ReviewFilter.UNCLEAR) pendingUnclear else actionable
        pool.filter { filter != ReviewFilter.NOT_TXN && filter.matchesItem(it.first, it.second.kind) }
    }
    val visibleLog = remember(notTxnLog, filter) {
        if (filter == ReviewFilter.NOT_TXN) notTxnLog else emptyList()
    }
    val hasMorePending = filter != ReviewFilter.NOT_TXN &&
        senderFilter.isEmpty() &&
        query.isBlank() &&
        pageLimit < reviewSnapshot.poolSize
    LaunchedEffect(listState, visiblePending.size, hasMorePending) {
        if (!hasMorePending) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { lastVisible ->
                if (visiblePending.isNotEmpty() && lastVisible >= visiblePending.size - 40) {
                    pageLimit += REVIEW_PAGE_SIZE
                }
            }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(TrackColors.Background)
                .systemBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TrackIconButton(
                    icon = TrackIcons.Back,
                    contentDescription = "Back",
                    active = false,
                    onClick = onBack,
                )
                AnimatedContent(
                    targetState = if (selecting) {
                        "${selectedIds.size} selected"
                    } else {
                        "Review (${reviewSnapshot.actionableTotal})"
                    },
                    transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
                    label = "review-title",
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) { title ->
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                    )
                }
                if (selecting) {
                    TrackTextButton(
                        onClick = {
                            val all = visiblePending.map { it.first.id }.toSet()
                            selectedIds = if (selectedIds.containsAll(all)) emptySet() else all
                        },
                    ) {
                        Text("All", color = TrackColors.TextPrimary)
                    }
                    TrackTextButton(
                        onClick = {
                            selecting = false
                            selectedIds = emptySet()
                        },
                    ) {
                        Text("Done", color = TrackColors.TextPrimary)
                    }
                } else {
                    TrackIconButton(
                        icon = TrackIcons.Search,
                        contentDescription = if (searchOpen) "Close search" else "Search",
                        active = searchOpen,
                        onClick = { searchOpen = !searchOpen },
                    )
                    Spacer(Modifier.width(8.dp))
                    TrackIconButton(
                        icon = TrackIcons.Scan,
                        contentDescription = "Scan SMS",
                        active = false,
                        onClick = { showScanSheet = true },
                    )
                }
            }
            if (searchOpen) {
                TrackTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Search sender or message",
                    leadingIcon = TrackIcons.Search,
                    containerColor = TrackColors.Surface,
                    showClearButton = true,
                    accentWhenFilled = true,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (tab in ReviewFilter.entries) {
                    val count = when (tab) {
                        ReviewFilter.ALL -> reviewSnapshot.actionableTotal
                        ReviewFilter.NEW_SENDER -> reviewSnapshot.newSenderCount
                        ReviewFilter.NOT_TXN -> notTxnLog.size
                        ReviewFilter.SPEND -> kindCounts[ReviewGuessKind.TXN_SPEND] ?: 0
                        ReviewFilter.INCOME -> kindCounts[ReviewGuessKind.TXN_INCOME] ?: 0
                        ReviewFilter.BILLS -> kindCounts[ReviewGuessKind.BILL] ?: 0
                        ReviewFilter.UPCOMING -> kindCounts[ReviewGuessKind.UPCOMING] ?: 0
                        ReviewFilter.UNCLEAR -> kindCounts[ReviewGuessKind.UNCLEAR] ?: 0
                    }
                    FilterChip(
                        selected = filter == tab,
                        onClick = { filter = tab },
                        label = { Text("${tab.label} $count") },
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = senderFilter.isNotEmpty(),
                    onClick = { showSenderSheet = true },
                    label = {
                        Text(
                            if (senderFilter.isEmpty()) "All senders"
                            else "Senders (${senderFilter.size})",
                        )
                    },
                )
                if (senderFilter.isNotEmpty()) {
                    TrackTextButton(onClick = { senderFilter = emptySet() }) {
                        Text("Clear", color = TrackColors.TextSecondary)
                    }
                }
                if (!selecting && actionable.isNotEmpty()) {
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "Hold a card to share several",
                        style = MaterialTheme.typography.labelSmall,
                        color = TrackColors.TextSecondary,
                    )
                }
            }

            val listEmpty = if (filter == ReviewFilter.NOT_TXN) visibleLog.isEmpty() else visiblePending.isEmpty()
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    top = 16.dp,
                    end = 16.dp,
                    bottom = if (selecting) 96.dp else 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (regularIncomeCandidate != null) {
                    item(key = "review-regular-income-question") {
                        RegularIncomeQuestionCard(
                            candidate = regularIncomeCandidate,
                            amountsHidden = amountsHidden,
                            onAnswer = onAnswerRegularIncome,
                            modifier = Modifier.padding(bottom = 10.dp),
                        )
                    }
                }
                if (passThroughSuggestion != null) {
                    item(key = "review-pass-through-question") {
                        PassThroughQuestionCard(
                            group = passThroughSuggestion,
                            transactionsById = transactionsById,
                            amountsHidden = amountsHidden,
                            onAnswer = onAnswerPassThrough,
                            modifier = Modifier.padding(bottom = 10.dp),
                        )
                    }
                }
                if (listEmpty) {
                    item(key = "empty-review-screen") {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
                            shape = CardShape,
                            border = BorderStroke(1.dp, TrackColors.Divider),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = if (filter == ReviewFilter.NOT_TXN) {
                                        "No messages marked as not a payment yet"
                                    } else {
                                        "Nothing to review"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TrackColors.TextPrimary,
                                )
                                Text(
                                    text = when (filter) {
                                        ReviewFilter.NOT_TXN ->
                                            "Messages auto-dismissed or ignored by you will show up here so you can restore them."
                                        else ->
                                            "Unmatched messages will show up here so you can log or ignore them."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TrackColors.TextSecondary,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                } else if (filter == ReviewFilter.NOT_TXN) {
                    items(visibleLog, key = { "log-${it.id}" }) { item ->
                        NotTransactionLogCard(
                            item = item,
                            shape = RoundedCornerShape(16.dp),
                            onRestore = { scope.launch { onRestoreItem(item.id) } },
                            onDismiss = { scope.launch { onDismissItem(item.id) } },
                        )
                    }
                } else {
                    itemsIndexed(
                        visiblePending,
                        key = { _, pair -> pair.first.smsFingerprint },
                    ) { index, (item, suggestion) ->
                        ReviewTriageCard(
                            item = item,
                            suggestion = suggestion,
                            shape = groupedItemShape(index, visiblePending.size),
                            selecting = selecting,
                            selected = item.id in selectedIds,
                            onClick = {
                                if (selecting) {
                                    selectedIds = if (item.id in selectedIds) {
                                        selectedIds - item.id
                                    } else {
                                        selectedIds + item.id
                                    }
                                } else {
                                    activeItem = item
                                }
                            },
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                selecting = true
                                selectedIds = selectedIds + item.id
                            },
                            onDonate = { onDonateReview(listOf(item)) },
                        )
                    }
                    if (hasMorePending) {
                        item(key = "review-load-more-footer") {
                            Text(
                                text = "Showing latest ${visiblePending.size} of ${reviewSnapshot.poolSize} pending messages · scroll for more",
                                style = MaterialTheme.typography.bodySmall,
                                color = TrackColors.TextSecondary,
                                modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = selecting,
            enter = slideInVertically(tween(220)) { height -> height } + fadeIn(tween(160)),
            exit = slideOutVertically(tween(180)) { height -> height } + fadeOut(tween(120)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Surface(
                color = TrackColors.Surface,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                shadowElevation = 10.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${selectedIds.size} selected",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = TrackColors.TextPrimary,
                        )
                        Text(
                            text = "Shared together as one masked file",
                            style = MaterialTheme.typography.labelSmall,
                            color = TrackColors.TextSecondary,
                        )
                    }
                    Button(shape = ControlShape, 
                        onClick = {
                            val chosen = visiblePending
                                .map { it.first }
                                .filter { it.id in selectedIds }
                            if (chosen.isNotEmpty()) {
                                onDonateReview(chosen)
                                selecting = false
                                selectedIds = emptySet()
                            }
                        },
                        enabled = selectedIds.isNotEmpty(),
                    ) {
                        Text(
                            if (selectedIds.size == 1) {
                                "Share masked"
                            } else {
                                "Share ${selectedIds.size} masked"
                            },
                        )
                    }
                }
            }
        }

        ScrollToTopButton(
            visible = showScrollShortcut,
            onClick = { scope.launch { listState.animateScrollToItem(0) } },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 20.dp, bottom = if (selecting) 88.dp else 20.dp),
        )

        activeItem?.let { item ->
            val swipeList = visiblePending.map { it.first }
            val initialIndex = swipeList.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
            TrackBottomSheet(onDismiss = { activeItem = null }) {
                val pagerState = rememberPagerState(initialPage = initialIndex) {
                    swipeList.size.coerceAtLeast(1)
                }
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxWidth(),
                ) { page ->
                    val pageItem = swipeList.getOrNull(page) ?: item
                    val suggestion = inferReviewSuggestion(pageItem.sender, pageItem.body)
                    ReviewResolutionSheet(
                        item = pageItem,
                        suggestion = suggestion,
                        onSave = { tx ->
                            scope.launch {
                                onResolveToTransaction(pageItem.id, tx)
                                activeItem = null
                            }
                        },
                        onIgnore = {
                            scope.launch {
                                onDismissItem(pageItem.id)
                                activeItem = null
                            }
                        },
                        onIgnoreSender = {
                            scope.launch {
                                onDismissBySender(pageItem.sender)
                                activeItem = null
                            }
                        },
                        onDonate = { onDonateReview(listOf(pageItem)) },
                    )
                }
                if (swipeList.size > 1) {
                    Text(
                        text = "${pagerState.currentPage + 1} / ${swipeList.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TrackColors.TextSecondary,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(bottom = 10.dp),
                    )
                }
            }
        }

        if (showSenderSheet) {
            TrackBottomSheet(onDismiss = { showSenderSheet = false }) {
                SenderFilterSheet(
                    senders = senderCounts.map { it.key to it.value },
                    selected = senderFilter,
                    onToggle = { sender ->
                        senderFilter = if (sender in senderFilter) {
                            senderFilter - sender
                        } else {
                            senderFilter + sender
                        }
                    },
                    onClear = { senderFilter = emptySet() },
                    onDone = { showSenderSheet = false },
                )
            }
        }

        if (showScanSheet) {
            ScanCenterSheet(
                senders = senderCounts.map { it.key to it.value },
                scanState = scanState,
                onScan = onScan,
                onTidyReview = onTidyReview,
                onDismiss = { showScanSheet = false },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReviewTriageCard(
    item: NeedsReviewEntity,
    suggestion: ReviewSuggestion,
    shape: Shape,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDonate: () -> Unit,
) {
    val (tagText, tagBg, tagFg) = when (suggestion.kind) {        ReviewGuessKind.TXN_SPEND -> Triple(
            suggestion.amountPaise?.let { "Possible spend • ${formatInrPaise(it)}" } ?: "Possible spend",
            TrackColors.SurfaceVariant,
            TrackColors.TextPrimary,
        )
        ReviewGuessKind.TXN_INCOME -> Triple(
            suggestion.amountPaise?.let { "Possible income • ${formatInrPaise(it)}" } ?: "Possible income",
            TrackColors.IncomeGreen.copy(alpha = 0.16f),
            TrackColors.IncomeGreen,
        )
        ReviewGuessKind.BILL -> Triple(
            suggestion.amountPaise?.let { "Possible bill • ${formatInrPaise(it)}" } ?: "Possible bill",
            TrackColors.WarningAmber.copy(alpha = 0.16f),
            TrackColors.WarningAmber,
        )
        ReviewGuessKind.UPCOMING -> Triple(
            suggestion.amountPaise?.let { "Upcoming debit • ${formatInrPaise(it)}" } ?: "Upcoming debit",
            TrackColors.WarningAmber.copy(alpha = 0.16f),
            TrackColors.WarningAmber,
        )
        ReviewGuessKind.UNCLEAR -> Triple(
            formatReviewReason(item.reason),
            TrackColors.SurfaceVariant,
            TrackColors.TextSecondary,
        )
        ReviewGuessKind.NOT_TXN -> Triple(
            "Probably not a payment",
            TrackColors.SurfaceVariant,
            TrackColors.TextSecondary,
        )
    }

    val cardColor by androidx.compose.animation.animateColorAsState(
        targetValue = if (selected) TrackColors.AccentSoft else TrackColors.Surface,
        animationSpec = androidx.compose.animation.core.tween(180),
        label = "review-card-color",
    )
    Card(
        colors = CardDefaults.cardColors(containerColor = cardColor),
        shape = shape,
        border = BorderStroke(1.dp, if (selected) TrackColors.Accent else TrackColors.Divider),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (selecting) {
                        Checkbox(
                            checked = selected,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(
                                checkedColor = TrackColors.Accent,
                                uncheckedColor = TrackColors.TextSecondary,
                            ),
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = RulesEngine.headerOf(item.sender),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                    )
                }
                Surface(
                    color = tagBg,
                    shape = ChipShape,
                ) {
                    Text(
                        text = tagText,
                        style = MaterialTheme.typography.labelSmall,
                        color = tagFg,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            Text(
                text = item.body,
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${formatDisplayTimestamp(item.smsTimeMs, item.smsTimeMs)} • Tap to check it",
                    style = MaterialTheme.typography.labelSmall,
                    color = TrackColors.TextSecondary,
                    modifier = Modifier.weight(1f),
                )
                if (selecting) {
                    Unit
                } else if (item.donated) {
                    TrackTextButton(
                        onClick = onDonate,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(
                            text = "Shared · Share again",
                            style = MaterialTheme.typography.labelSmall,
                            color = TrackColors.IncomeGreen,
                        )
                    }
                } else {
                    TrackTextButton(
                        onClick = onDonate,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(
                            text = "Share masked",
                            style = MaterialTheme.typography.labelSmall,
                            color = TrackColors.WarningAmber,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotTransactionLogCard(
    item: NeedsReviewEntity,
    shape: Shape,
    onRestore: () -> Unit,
    onDismiss: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = TrackColors.SurfaceVariant),
        shape = shape,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = RulesEngine.headerOf(item.sender),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                Surface(
                    color = TrackColors.Surface,
                    shape = ChipShape,
                ) {
                    Text(
                        text = if (item.dismissed) reviewReasonLabel(item.dismissedReason) else "Waiting to be checked",
                        style = MaterialTheme.typography.labelSmall,
                        color = TrackColors.TextSecondary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            Text(
                text = item.body,
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                text = formatDisplayTimestamp(item.smsTimeMs, item.smsTimeMs),
                style = MaterialTheme.typography.labelSmall,
                color = TrackColors.TextSecondary,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                if (item.dismissed) {
                    TrackOutlinedButton(onClick = onRestore) {
                        Text("Restore to review", style = MaterialTheme.typography.labelMedium)
                    }
                } else {
                    TrackOutlinedButton(onClick = onDismiss) {
                        Text("Mark as not a payment", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun SenderFilterSheet(
    senders: List<Pair<String, Int>>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
    onDone: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Filter by sender",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Row {
                TrackTextButton(onClick = onClear) {
                    Text("Clear", color = TrackColors.TextSecondary)
                }
                TrackTextButton(onClick = onDone) {
                    Text("Done", color = TrackColors.TextPrimary)
                }
            }
        }
        Text(
            text = "Review and not-a-payment messages from the selected senders only.",
            style = MaterialTheme.typography.bodySmall,
            color = TrackColors.TextSecondary,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
            items(senders, key = { it.first }) { (sender, count) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggle(sender) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = sender in selected,
                        onCheckedChange = { onToggle(sender) },
                    )
                    Column(modifier = Modifier.padding(start = 4.dp)) {
                        Text(
                            text = RulesEngine.headerOf(sender),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TrackColors.TextPrimary,
                        )
                        Text(
                            text = countWords(count, "message", "messages"),
                            style = MaterialTheme.typography.labelSmall,
                            color = TrackColors.TextSecondary,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewResolutionSheet(
    item: NeedsReviewEntity,
    suggestion: ReviewSuggestion,
    onSave: (TransactionEntity) -> Unit,
    onIgnore: () -> Unit,
    onIgnoreSender: () -> Unit,
    onDonate: () -> Unit,
) {
    val header = remember(item.sender) { RulesEngine.headerOf(item.sender) }
    val isCashWithdrawal = remember(item.body) {
        Regex("""\b(atm|cash\s*wdl|cash\s*withdrawal|withdrawn\s+from)\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(item.body)
    }
    var saveType by remember(item.id) {
        mutableStateOf(
            when {
                suggestion.kind == ReviewGuessKind.TXN_INCOME -> ManualSaveType.INCOME
                suggestion.kind == ReviewGuessKind.BILL ||
                    suggestion.kind == ReviewGuessKind.UPCOMING -> ManualSaveType.BILL
                isCashWithdrawal -> ManualSaveType.CASH
                else -> ManualSaveType.SPEND
            },
        )
    }
    var amountText by remember(item.id) {
        mutableStateOf(formatPaiseForInput(suggestion.amountPaise))
    }
    var titleText by remember(item.id) { mutableStateOf("") }

    val parsedPaise = remember(amountText) { RulesEngine.parsePaise(amountText.trim()) }
    val sheetDrag = LocalSheetDragState.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = header,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Medium,
            color = TrackColors.TextPrimary,
            modifier = Modifier.sheetDragRegion(sheetDrag),
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = TrackColors.SurfaceVariant),
            shape = ControlShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = item.body,
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextPrimary,
                modifier = Modifier.padding(12.dp),
            )
        }

        if (item.donated) {
            DonationPromptCard(
                subtitle = "Send the masked copy again.",
                donated = true,
                onPreview = onDonate,
            )
        } else {
            DonationPromptCard(
                subtitle = "Preview this message with names, amounts, accounts and refs masked.",
                donated = false,
                onPreview = onDonate,
            )
        }

        Text(
            text = "Log as",
            style = MaterialTheme.typography.labelMedium,
            color = TrackColors.TextSecondary,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in ManualSaveType.entries) {
                FilterChip(
                    selected = saveType == option,
                    onClick = { saveType = option },
                    label = { Text(option.label) },
                )
            }
        }

        TrackTextField(
            value = amountText,
            onValueChange = { amountText = it },
            label = "Amount",
            prefix = "₹",
            placeholder = "0",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            textStyle = MaterialTheme.typography.titleMedium.copy(
                fontFeatureSettings = "tnum",
            ),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        TrackTextField(
            value = titleText,
            onValueChange = { titleText = it },
            label = "Payee / note (optional)",
            placeholder = saveType.defaultPos,
            singleLine = true,
            showClearButton = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Button(shape = ControlShape, 
            enabled = parsedPaise != null && parsedPaise > 0L,
            onClick = {
                val amount = parsedPaise ?: return@Button
                val pos = titleText.trim().takeIf { it.isNotEmpty() } ?: saveType.defaultPos
                val category = Categories.assign(
                    pos,
                    saveType.transactionType,
                    saveType.transactionCategory,
                    saveType.smsType,
                    body = item.body,
                )
                onSave(
                    TransactionEntity(
                        smsFingerprint = item.smsFingerprint,
                        sender = item.sender,
                        body = item.body,
                        amountPaise = amount,
                        dateMs = item.smsTimeMs,
                        smsTimeMs = item.smsTimeMs,
                        smsType = saveType.smsType,
                        pos = pos,
                        transactionType = saveType.transactionType,
                        transactionCategory = saveType.transactionCategory,
                        patternUid = "manual",
                        entry = Graph.engine.entryNameFor(item.sender) ?: header,
                        isIncome = saveType == ManualSaveType.INCOME,
                        category = category.takeIf { it != Categories.UNCATEGORIZED },
                    ),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Save ${saveType.label}")
        }

        Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TrackOutlinedButton(
                onClick = onIgnore,
                modifier = Modifier.weight(1f),
            ) {
                Text("Ignore message")
            }
            TrackTextButton(
                onClick = onIgnoreSender,
                modifier = Modifier.weight(1f),
            ) {
                Text("Ignore all $header", color = TrackColors.TextSecondary)
            }
        }
    }
}
