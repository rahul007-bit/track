package app.track.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.track.app.AccountProfileEntity
import app.track.app.AccountRoles
import app.track.app.BillAlertPaidEntity
import app.track.app.Graph
import app.track.app.ManualTransactionDraft
import app.track.app.NeedsReviewEntity
import app.track.app.PassThroughAnswer
import app.track.app.ScanState
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitPhoneInvite
import app.track.app.TransactionEntity
import app.track.core.parser.BusinessAccountCandidate
import app.track.core.parser.CardBillingConfig
import app.track.core.parser.CardCycleWindow
import app.track.core.parser.PassThroughGroup
import app.track.core.parser.RegularIncomeCandidate
import app.track.app.ui.split.SplitHomeEntry
import kotlinx.coroutines.launch
import java.time.YearMonth
import java.time.ZoneId

/**
 * Slim Home hub: summary graph, month-aware bills/alerts, account strip and
 * the recent-transactions slider. The ledger, search and category analysis live
 * on their own screens.
 */
@Composable
fun HomeScreen(
    hasPermissions: Boolean,
    permissionDenied: Boolean = false,
    transactions: List<TransactionEntity>,
    reviewRows: List<NeedsReviewEntity>,
    monthBars: List<MonthSpendBar>,
    filterState: LedgerFilterState,
    homeState: HomeScreenState,
    learnedCategories: Map<String, String> = emptyMap(),
    reviewPromptCount: Int,
    scanState: ScanState,
    amountsHidden: Boolean,
    cardBillingConfigs: Map<String, CardBillingConfig> = emptyMap(),
    ledgerBase: LedgerBaseIndex? = null,
    accountProfiles: List<AccountProfileEntity> = emptyList(),
    businessCandidates: List<BusinessAccountCandidate> = emptyList(),
    businessAccountKeys: Set<AccountKey> = emptySet(),
    businessTxnIds: Set<Long> = emptySet(),
    hasBusinessSetup: Boolean = false,
    onSetAccountRole: (String, String?, String) -> Unit = { _, _, _ -> },
    regularIncomeCandidate: RegularIncomeCandidate? = null,
    onAnswerRegularIncome: (RegularIncomeCandidate, String?) -> Unit = { _, _ -> },
    passThroughSuggestions: List<PassThroughGroup> = emptyList(),
    onAnswerPassThrough: (PassThroughGroup, PassThroughAnswer) -> Unit = { _, _ -> },
    onUpdateCardBillingConfig: (String, CardBillingConfig) -> Unit = { _, _ -> },
    onToggleAmountsHidden: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenSettings: () -> Unit,
    showPaymentNotificationsDot: Boolean = false,
    onOpenBusiness: (() -> Unit)? = null,
    onOpenNeedsReview: () -> Unit,
    onOpenNeedsReviewForSender: (String) -> Unit = { onOpenNeedsReview() },
    onOpenAppSettings: () -> Unit,
    onDismissScanStatus: () -> Unit,
    onOpenInsights: () -> Unit,
    onOpenTransactions: () -> Unit,
    onOpenTransactionsSearch: () -> Unit = onOpenTransactions,
    onOpenTransactionsWithFilter: (TxFilter) -> Unit = { onOpenTransactions() },
    onOpenCardCycleInTransactions: (AccountFilterOption.CreditCard?, CardCycleWindow) -> Unit = { _, _ ->
        onOpenTransactions()
    },
    onOpenTransaction: (TransactionEntity) -> Unit,
    onOpenReminders: (() -> Unit)? = null,
    focusedBillAlert: HomeBillAlert? = null,
    onFocusedBillAlertConsumed: () -> Unit = {},
    onAddManualTransaction: suspend (ManualTransactionDraft) -> Unit,
    splitSnapshots: List<SplitGroupSnapshot> = emptyList(),
    splitInvites: List<SplitPhoneInvite> = emptyList(),
    onOpenSplit: (() -> Unit)? = null,
    splitExcludedTransactionIds: Set<Long> = emptySet(),
) {
    val scope = rememberCoroutineScope()
    val dao = Graph.db.dao()
    val billAlertPaidFlow = remember(dao) { dao.billAlertPaid() }
    val billAlertMarkers by billAlertPaidFlow.collectAsState(initial = emptyList())

    val activeMonth = resolveActiveMonth(monthBars, filterState.selectedMonth)
    val showAllMonths = filterState.showAllMonths
    val dateFilter = filterState.dateFilter
    val selectedAccounts = filterState.selectedAccounts

    val effectiveBase = ledgerBase ?: rememberBackgroundDerived(
        transactions,
        cardBillingConfigs,
        billAlertMarkers,
        initial = LedgerBaseIndex(),
    ) {
        buildLedgerBaseIndex(
            transactions = transactions,
            cardBillingConfigs = cardBillingConfigs,
            markers = billAlertMarkers,
        )
    }

    val homeLedger = remember(
        effectiveBase,
        reviewRows,
        activeMonth,
        showAllMonths,
        dateFilter,
        selectedAccounts,
        cardBillingConfigs,
        billAlertMarkers,
        businessAccountKeys,
        splitExcludedTransactionIds,
    ) {
        val zone = ZoneId.systemDefault()
        val ledger = deriveFromBase(
            base = effectiveBase,
            activeMonth = activeMonth,
            showAllMonths = showAllMonths,
            dateFilter = dateFilter,
            selectedAccounts = selectedAccounts,
            cardBillingConfigs = cardBillingConfigs,
            businessAccountKeys = businessAccountKeys,
            zone = zone,
            excludedTransactionIds = splitExcludedTransactionIds,
        )
        val reviewByMonth = homeState.reviewRowsByMonth(reviewRows, zone)
        val rawAlerts = selectHomeBillAlerts(
            transactions = effectiveBase.statementAndUpcomingTxns,
            reviewRows = reviewByMonth[activeMonth].orEmpty(),
            selectedMonth = activeMonth,
            zone = zone,
            markers = billAlertMarkers,
        )
        HomeLedgerDerived(
            ledger = ledger,
            billAlerts = applyBillAlertPaidMarkers(rawAlerts, billAlertMarkers),
        )
    }
    val linkedChildrenByParentId = homeLedger.ledger.linkedChildrenByParentId
    val transactionsById = homeLedger.ledger.transactionsById
    val passThroughByOutflow = remember(passThroughSuggestions) {
        passThroughSuggestions.associateBy { it.outflowId }
    }
    val recent = homeLedger.ledger.recent
    val accountOptions = homeLedger.ledger.accountOptions
    val bankFilterByEntry = remember(accountOptions) {
        accountOptions.filterIsInstance<AccountFilterOption.BankAccount>()
            .associateBy { it.entry to it.pan }
    }
    val accountBalances = homeLedger.ledger.accountBalances
    val cardBalances = homeLedger.ledger.cardBalances
    val homeCardBills = homeLedger.ledger.homeCardBills
    val nextCardBill = homeLedger.ledger.nextCardBill
    val billAlerts = homeLedger.billAlerts
    val summary = homeLedger.ledger.summary
    val summaryBreakdown = homeLedger.ledger.summaryBreakdown
    val unansweredBusinessAccount = remember(businessCandidates, accountProfiles) {
        unansweredBusinessCandidate(businessCandidates, accountProfiles)
    }

    // Selecting a card applies its 20th–19th window so the summary and list agree with the tile.
    // Dropping a card clears that window, but keeps any unrelated custom date range.
    val updateAccountSelection: (Set<AccountFilterOption>) -> Unit = { next ->
        val previous = filterState.selectedAccounts
        filterState.selectedAccounts = next
        val addedWindow = (next - previous).firstNotNullOfOrNull { cardCycleWindowFor(it, cardBalances) }
        val droppedCycleWindow = (previous - next)
            .mapNotNull { cardCycleWindowFor(it, cardBalances) }
            .any { filterState.dateFilter == DateFilter.Custom(it.startMs, it.endInclusiveMs) }
        when {
            addedWindow != null ->
                filterState.dateFilter = DateFilter.Custom(addedWindow.startMs, addedWindow.endInclusiveMs)
            droppedCycleWindow -> filterState.dateFilter = DateFilter.None
        }
    }

    val periodLabel = dateFilterLabel(dateFilter)
        ?: if (showAllMonths) "All months" else formatMonthLabel(activeMonth)

    var showAddTransaction by remember { mutableStateOf(false) }
    var inspectedCardCycle by remember { mutableStateOf<AccountBalanceSummary?>(null) }
    var inspectedBillAlert by remember { mutableStateOf<HomeBillAlert?>(null) }
    var showSpendsInfo by remember { mutableStateOf(false) }
    var inspectedSummaryKind by remember { mutableStateOf<SummarySourceKind?>(null) }

    LaunchedEffect(focusedBillAlert) {
        val alert = focusedBillAlert ?: return@LaunchedEffect
        inspectedBillAlert = alert
        onFocusedBillAlertConsumed()
    }

    fun saveBillAlertPaid(
        alert: HomeBillAlert,
        marker: BillAlertPaidEntity?,
        linkedTxnId: Long? = marker?.linkedTxnId,
        evidenceText: String? = marker?.evidenceText,
    ) {
        val updated = billAlertPaidMarker(
            alert = alert,
            existing = marker,
            paidAtMs = System.currentTimeMillis(),
            linkedTxnId = linkedTxnId,
            evidenceText = evidenceText,
        ) ?: return
        scope.launch {
            dao.upsertBillAlertPaid(updated)
            alert.reviewId?.let { reviewId -> dao.dismissReview(reviewId, "resolved") }
        }
    }

    fun undoBillAlertPaid(alert: HomeBillAlert, marker: BillAlertPaidEntity?) {
        val undo = billAlertPaidUndo(alert, marker) ?: return
        scope.launch {
            dao.clearBillAlertPaid(undo.sourceType, undo.sourceId)
            undo.reviewIdToRestore?.let { reviewId -> dao.restoreReview(reviewId) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TrackColors.Background)
            .systemBarsPadding(),
    ) {
        HomeHeader(
            amountsHidden = amountsHidden,
            onToggleAmountsHidden = onToggleAmountsHidden,
            onOpenSettings = onOpenSettings,
            onOpenBusiness = onOpenBusiness,
            showPaymentNotificationsDot = showPaymentNotificationsDot,
        )

        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = homeState.listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!hasPermissions) {
                    item(key = "home-enable-sms-card") {
                        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                            EnableSmsHomeCard(
                                permissionDenied = permissionDenied,
                                onEnable = onRequestPermissions,
                                onOpenSettings = onOpenAppSettings,
                            )
                        }
                    }
                }

                if (shouldShowBanner(scanState)) {
                    item(key = "home-scan-status-banner") {
                        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                            ScanStatusBanner(
                                state = scanState,
                                onDismiss = onDismissScanStatus,
                            )
                        }
                    }
                }

                if (reviewPromptCount > 0) {
                    item(key = "home-needs-review-alert") {
                        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                            NeedsReviewPromptBanner(
                                count = reviewPromptCount,
                                onClick = onOpenNeedsReview,
                            )
                        }
                    }
                }

                item(key = "home-search-launcher") {
                    HomeSearchLauncher(
                        onClick = onOpenTransactionsSearch,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }

                unansweredBusinessAccount?.let { candidate ->
                    item(key = "home-business-account-question") {
                        BusinessAccountQuestionCard(
                            candidate = candidate,
                            onAnswer = { role -> onSetAccountRole(candidate.entry, candidate.pan, role) },
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }

                regularIncomeCandidate?.let { candidate ->
                    item(key = "home-regular-income-question") {
                        RegularIncomeQuestionCard(
                            candidate = candidate,
                            amountsHidden = amountsHidden,
                            onAnswer = { label -> onAnswerRegularIncome(candidate, label) },
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }

                if (filterState.dateFilter != DateFilter.None || filterState.selectedAccounts.isNotEmpty()) {
                    item(key = "home-active-filters") {
                        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                            ActiveFilterPills(
                                dateFilter = filterState.dateFilter,
                                selectedAccounts = filterState.selectedAccounts,
                                selectedCategory = null,
                                cardBalances = cardBalances,
                                onClearDate = { filterState.dateFilter = DateFilter.None },
                                onToggleCardCycleFilter = { window ->
                                    val targetFilter = DateFilter.Custom(window.startMs, window.endInclusiveMs)
                                    filterState.dateFilter = if (filterState.dateFilter == targetFilter) {
                                        DateFilter.None
                                    } else {
                                        targetFilter
                                    }
                                },
                                onEditCardCycle = { inspectedCardCycle = it },
                                onRemoveAccount = { updateAccountSelection(filterState.selectedAccounts - it) },
                                onClearCategory = {},
                            )
                        }
                    }
                }

                item(key = "home-summary") {
                    HomeSummaryGraph(
                        summary = summary,
                        bars = monthBars,
                        selectedMonth = activeMonth,
                        periodLabel = periodLabel,
                        amountsHidden = amountsHidden,
                        onMonthSelected = { month ->
                            filterState.selectedMonth = month
                            filterState.showAllMonths = false
                            filterState.dateFilter = DateFilter.None
                        },
                        onOpenInsights = onOpenInsights,
                        onShowFormulaInfo = { showSpendsInfo = true },
                        onSelectSummarySource = { kind -> inspectedSummaryKind = kind },
                        businessExcluded = homeLedger.ledger.excludedBusinessCount > 0,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }

                if (onOpenSplit != null) {
                    item(key = "home-split-entry") {
                        SplitHomeEntry(
                            snapshots = splitSnapshots,
                            onClick = onOpenSplit,
                            modifier = Modifier.padding(horizontal = 16.dp),
                            waitingInvites = splitInvites.size,
                        )
                    }
                }

                item(key = "home-recent-transactions") {
                    RecentActivityCard(
                        items = recent,
                        totalCount = homeLedger.ledger.dateAndAccountFiltered.size,
                        linkedChildrenByParentId = linkedChildrenByParentId,
                        amountsHidden = amountsHidden,
                        onOpenTransaction = onOpenTransaction,
                        onViewAll = onOpenTransactions,
                        modifier = Modifier.padding(horizontal = 16.dp),
                        onLongPressTransaction = onOpenTransaction,
                        businessTxnIds = businessTxnIds,
                        showBusinessTags = hasBusinessSetup,
                        transactionsById = transactionsById,
                        passThroughByOutflow = passThroughByOutflow,
                        onAnswerPassThrough = onAnswerPassThrough,
                    )
                }

                item(key = "home-bills-alerts") {
                    HomeBillAlertsSection(
                        nextCardBill = nextCardBill,
                        cardBills = homeCardBills,
                        alerts = billAlerts,
                        transactionsById = transactionsById,
                        markers = billAlertMarkers,
                        periodLabel = formatMonthLabel(activeMonth),
                        amountsHidden = amountsHidden,
                        onOpenAlert = { alert -> inspectedBillAlert = alert },
                        onEditCardCycle = { inspectedCardCycle = it },
                        onOpenReminders = onOpenReminders,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }

                if (accountBalances.isNotEmpty()) {
                    item(key = "home-account-balances") {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Accounts & cards",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = TrackColors.TextPrimary,
                                )
                                if (filterState.selectedAccounts.isNotEmpty()) {
                                    HomeActionPill(
                                        label = "Show all",
                                        onClick = { updateAccountSelection(emptySet()) },
                                    )
                                }
                            }
                            AccountBalanceStrip(
                                balances = accountBalances,
                                bankFilterByEntry = bankFilterByEntry,
                                selectedAccounts = filterState.selectedAccounts,
                                scrollState = homeState.accountStripScroll,
                                amountsHidden = amountsHidden,
                                onToggleAccount = { option ->
                                    updateAccountSelection(
                                        if (option in filterState.selectedAccounts) {
                                            filterState.selectedAccounts - option
                                        } else {
                                            setOf(option)
                                        },
                                    )
                                },
                                onEditCardCycle = { inspectedCardCycle = it },
                            )
                        }
                    }
                }
            }

            TrackAddFab(
                onClick = { showAddTransaction = true },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(16.dp),
            )
        }
    }

    if (showAddTransaction) {
        ManualTransactionSheet(
            initial = null,
            accountOptions = accountOptions,
            learnedCategories = learnedCategories,
            onFindDuplicates = { draft ->
                findManualDuplicates(
                    draft = draft,
                    transactions = transactions,
                )
            },
            onDismiss = { showAddTransaction = false },
            onSave = { draft ->
                scope.launch {
                    onAddManualTransaction(draft)
                    filterState.selectedMonth = YearMonth.from(draft.date)
                    filterState.showAllMonths = false
                    filterState.dateFilter = DateFilter.None
                    showAddTransaction = false
                }
            },
        )
    }

    inspectedCardCycle?.let { selectedCard ->
        val card = resolveLiveCardBalance(selectedCard, cardBalances, homeCardBills)
        CardCycleConfigSheet(
            card = card,
            amountsHidden = amountsHidden,
            onSaveConfig = { updated ->
                onUpdateCardBillingConfig(cardCycleConfigKey(card.entry, card.pan), updated)
            },
            onFilterToCycle = { window ->
                val cardOption = findCardFilterOption(accountOptions, card)
                inspectedCardCycle = null
                onOpenCardCycleInTransactions(cardOption, window)
            },
            onMarkBillPaid = { dueDate ->
                scope.launch { markCardCycleBillPaid(dao, card, dueDate) }
            },
            onUndoBillPaid = { dueDate ->
                scope.launch { undoCardCycleBillPaid(dao, card, dueDate) }
            },
            onDismiss = { inspectedCardCycle = null },
        )
    }

    inspectedBillAlert?.let { snapshot ->
        // A paid review row is dismissed and leaves the list, so keep the open sheet on its snapshot.
        val alert = billAlerts.firstOrNull { it.id == snapshot.id }
            ?: applyBillAlertPaidMarkers(listOf(snapshot), billAlertMarkers).single()
        val marker = billAlertMarker(alert, billAlertMarkers)
        val paidTransaction = billAlertPaidTransaction(alert, transactionsById, marker)
        val linkedEvidence = if (billAlertSettledByLinkEngine(alert)) {
            null
        } else {
            marker?.linkedTxnId?.let(transactionsById::get)
        }
        val candidates = remember(transactions, alert.id) {
            billAlertLinkCandidates(transactions, alert)
        }
        BillAlertDetailSheet(
            alert = alert,
            marker = marker,
            paidTransaction = paidTransaction,
            linkedEvidence = linkedEvidence,
            candidates = candidates,
            amountsHidden = amountsHidden,
            onMarkPaid = { draft ->
                saveBillAlertPaid(
                    alert = alert,
                    marker = marker,
                    linkedTxnId = draft.linkedTxnId,
                    evidenceText = draft.evidenceText,
                )
            },
            onUndo = { undoBillAlertPaid(alert, marker) },
            onLinkTransaction = { tx -> saveBillAlertPaid(alert, marker, linkedTxnId = tx.id) },
            onClearLink = { saveBillAlertPaid(alert, marker, linkedTxnId = null) },
            onSaveEvidence = { text -> saveBillAlertPaid(alert, marker, evidenceText = text) },
            onClearEvidence = { saveBillAlertPaid(alert, marker, evidenceText = null) },
            onOpenTransaction = { tx ->
                inspectedBillAlert = null
                onOpenTransaction(tx)
            },
            onOpenReview = {
                inspectedBillAlert = null
                val sender = alert.reviewSender
                if (sender != null) {
                    onOpenNeedsReviewForSender(sender)
                } else {
                    onOpenNeedsReview()
                }
            },
            onDismiss = { inspectedBillAlert = null },
        )
    }

    if (showSpendsInfo) {
        SpendsFormulaInfoSheet(
            periodLabel = periodLabel,
            breakdown = summaryBreakdown,
            amountsHidden = amountsHidden,
            onInspectKind = { kind ->
                showSpendsInfo = false
                inspectedSummaryKind = kind
            },
            onDismiss = { showSpendsInfo = false },
        )
    }

    inspectedSummaryKind?.let { kind ->
        SummarySourceSheet(
            kind = kind,
            periodLabel = periodLabel,
            items = summarySourceItems(summaryBreakdown, kind),
            linkedChildrenByParentId = linkedChildrenByParentId,
            amountsHidden = amountsHidden,
            showBusinessTags = hasBusinessSetup,
            businessTxnIds = businessTxnIds,
            onOpenTransaction = { tx ->
                inspectedSummaryKind = null
                onOpenTransaction(tx)
            },
            onOpenInTransactions = { filter ->
                inspectedSummaryKind = null
                onOpenTransactionsWithFilter(filter)
            },
            onDismiss = { inspectedSummaryKind = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BusinessAccountQuestionCard(
    candidate: BusinessAccountCandidate,
    onAnswer: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = businessAccountLabel(candidate.entry, candidate.pan)
    Surface(
        color = TrackColors.Surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Is $label a business account?",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Text(
                text = candidate.reasons.firstOrNull() ?: "Has regular business activity",
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
            )
            FlowRow(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TrackTonalButton(onClick = { onAnswer(AccountRoles.BUSINESS) }) {
                    Text("Yes, business")
                }
                TrackOutlinedButton(onClick = { onAnswer(AccountRoles.PERSONAL) }) {
                    Text("No, personal")
                }
            }
        }
    }
}

@Composable
private fun HomeSearchLauncher(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = ControlShape
    Surface(
        color = TrackColors.Surface,
        shape = shape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = TrackIcons.Search,
                contentDescription = null,
                tint = TrackColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "Search",
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private data class HomeLedgerDerived(
    val ledger: LedgerDerived,
    val billAlerts: List<HomeBillAlert>,
)

/**
 * Picks the next card obligation deterministically: an unpaid previous bill
 * (earliest previous due date) outranks upcoming cycle due dates. Settlement is
 * never inferred here - only the cycle summary's own fields decide.
 */
internal fun selectNextCardBill(balances: List<AccountBalanceSummary>): AccountBalanceSummary? {
    val cardCycles = balances
        .filter { it.isCard }
        .mapNotNull { balance ->
            balance.cycleSummary?.let { summary -> balance to summary }
        }
    val unpaidPrevious = cardCycles
        .filter { (_, summary) -> summary.previousBillRemainingPaise > 0L }
        .minWithOrNull(
            compareBy(
                { (_, summary) -> summary.previousDueDate },
                { (balance, _) -> balance.entry },
                { (balance, _) -> balance.pan.orEmpty() },
            ),
        )
    val next = unpaidPrevious ?: cardCycles.minWithOrNull(
        compareBy(
            { (_, summary) -> summary.window.dueDate },
            { (balance, _) -> balance.entry },
            { (balance, _) -> balance.pan.orEmpty() },
        ),
    )
    return next?.first
}

internal fun selectHomeCardBillForMonth(
    balances: List<AccountBalanceSummary>,
    selectedMonth: YearMonth,
    currentMonth: YearMonth,
    showAllMonths: Boolean,
): AccountBalanceSummary? = if (!showAllMonths && selectedMonth == currentMonth) {
    selectNextCardBill(balances)
} else {
    null
}

internal fun selectHomeCardBillsForMonth(
    balances: List<AccountBalanceSummary>,
    selectedMonth: YearMonth,
    currentMonth: YearMonth,
    showAllMonths: Boolean,
): List<AccountBalanceSummary> {
    if (showAllMonths) return emptyList()
    return balances
        .filter { it.isCard && it.cycleSummary != null }
        .sortedWith(
            compareByDescending<AccountBalanceSummary> {
                val s = it.cycleSummary!!
                s.isCurrentOpenCycle && s.previousBillRemainingPaise > 0L
            }
                .thenBy {
                    val s = it.cycleSummary!!
                    if (s.isCurrentOpenCycle && s.previousBillRemainingPaise > 0L) s.previousDueDate else s.window.dueDate
                }
                .thenByDescending { (it.cycleSummary?.currentCycleSpendsPaise ?: 0L) > 0L }
                .thenBy { it.entry }
                .thenBy { it.pan.orEmpty() },
        )
}

@Composable
private fun HomeHeader(
    amountsHidden: Boolean,
    onToggleAmountsHidden: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenBusiness: (() -> Unit)?,
    showPaymentNotificationsDot: Boolean = false,
) {
    val accent = TrackColors.Accent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "track",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            HandDrawnUnderline(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .width(44.dp)
                    .height(5.dp),
                color = accent,
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onOpenBusiness != null) {
                HomeActionPill(
                    label = "Business",
                    onClick = onOpenBusiness,
                )
            }
            TrackIconButton(
                icon = if (amountsHidden) TrackIcons.EyeOff else TrackIcons.Eye,
                contentDescription = if (amountsHidden) "Show amounts" else "Hide amounts",
                active = amountsHidden,
                onClick = onToggleAmountsHidden,
            )
            TrackIconButton(
                icon = TrackIcons.Settings,
                contentDescription = "Settings",
                active = false,
                onClick = onOpenSettings,
                showDot = showPaymentNotificationsDot,
            )
        }
    }
}

@Composable
fun TrackLoadingSkeleton() {
    val transition = rememberInfiniteTransition(label = "startup-skeleton")
    val pulse by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeleton-pulse",
    )
    val barColor = TrackColors.SurfaceVariant.copy(alpha = pulse)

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
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "track",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                HandDrawnUnderline(
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .width(44.dp)
                        .height(5.dp),
                )
            }
            Text(
                text = "Loading transactions…",
                style = MaterialTheme.typography.labelMedium,
                color = TrackColors.TextSecondary,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(
                color = TrackColors.Surface,
                shape = ControlShape,
                border = BorderStroke(1.dp, TrackColors.Divider),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 14.dp, vertical = 15.dp)
                        .width(180.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(barColor),
                )
            }

            Surface(
                color = TrackColors.Surface,
                shape = CardShape,
                border = BorderStroke(1.dp, TrackColors.Divider),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(88.dp)
                                .height(18.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(barColor),
                        )
                        Box(
                            modifier = Modifier
                                .width(78.dp)
                                .height(26.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(barColor),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.width(54.dp).height(12.dp).clip(RoundedCornerShape(4.dp)).background(barColor))
                            Box(Modifier.width(118.dp).height(28.dp).clip(RoundedCornerShape(8.dp)).background(barColor))
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.width(54.dp).height(12.dp).clip(RoundedCornerShape(4.dp)).background(barColor))
                            Box(Modifier.width(72.dp).height(28.dp).clip(RoundedCornerShape(8.dp)).background(barColor))
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(68.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        listOf(42.dp, 36.dp, 58.dp, 46.dp, 40.dp, 30.dp).forEach { barHeight ->
                            Box(
                                modifier = Modifier
                                    .width(24.dp)
                                    .height(barHeight)
                                    .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                    .background(barColor),
                            )
                        }
                    }
                }
            }

            Surface(
                color = TrackColors.Surface,
                shape = CardShape,
                border = BorderStroke(1.dp, TrackColors.Divider),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    repeat(3) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(barColor),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(Modifier.width(150.dp).height(14.dp).clip(RoundedCornerShape(4.dp)).background(barColor))
                                Box(Modifier.width(105.dp).height(11.dp).clip(RoundedCornerShape(4.dp)).background(barColor))
                            }
                            Box(Modifier.width(56.dp).height(16.dp).clip(RoundedCornerShape(6.dp)).background(barColor))
                        }
                    }
                }
            }
        }
    }
}
