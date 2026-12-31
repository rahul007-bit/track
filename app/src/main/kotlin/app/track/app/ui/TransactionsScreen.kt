package app.track.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.Stable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import android.os.SystemClock
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.track.app.Graph
import app.track.app.BillAlertPaidEntity
import app.track.app.IncomeSourceEntity
import app.track.app.ManualTransactionDraft
import app.track.app.ScanState
import app.track.app.SplitTransactionLink
import app.track.app.SplitTransactionLinks
import app.track.app.TransactionEntity
import app.track.app.PassThroughAnswer
import app.track.app.currentRegularIncomeCandidate
import app.track.app.regularIncomeCreditIds
import app.track.core.parser.CardBillingConfig
import app.track.core.parser.CardCycleWindow
import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds
import app.track.core.parser.Paise
import app.track.core.parser.PassThroughGroup
import app.track.core.parser.RegularIncomeCandidate
import app.track.core.parser.RulesEngine
import app.track.app.ui.countWords
import app.track.app.ui.split.SplitTransactionDetailCopy
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

private class PendingSimilarUpdate(
    val title: String,
    val subtitle: String,
    val amountColor: Color,
    val candidates: List<TransactionEntity>,
    val onApply: suspend (List<Long>) -> Unit,
)

private data class TransactionsLedgerDerived(
    val ledger: LedgerDerived,
    val visibleTransactions: List<TransactionEntity>,
    val rankedSpendingRows: List<RankedSpendingRow> = emptyList(),
    val spendingWeeks: List<SpendingWeek> = emptyList(),
)

@Stable
private class TransactionsSheetState {
    var showAddTransaction by mutableStateOf(false)
    var editingManual by mutableStateOf<TransactionEntity?>(null)
    var pendingDelete by mutableStateOf<TransactionEntity?>(null)
    var showFilterSheet by mutableStateOf(false)
    var showSortSheet by mutableStateOf(false)
    var inspectedCardCycle by mutableStateOf<AccountBalanceSummary?>(null)
    var showCustomDateDialog by mutableStateOf(false)
    var showSpendsInfo by mutableStateOf(false)
    var inspectedSummaryKind by mutableStateOf<SummarySourceKind?>(null)
    var pendingSimilarUpdate by mutableStateOf<PendingSimilarUpdate?>(null)
}

@Stable
private class TransactionsCallbacks(
    val onUpdateCardBillingConfig: (String, CardBillingConfig) -> Unit,
    val onToggleIncomeBatch: suspend (ids: List<Long>, isIncome: Boolean) -> Unit,
    val onToggleExcludeFromExpenseBatch: suspend (ids: List<Long>, excluded: Boolean) -> Unit,
    val onSetCategoryBatch: suspend (ids: List<Long>, category: String) -> Unit,
    val onLearnMerchantBehavior: suspend (
        merchantKey: String,
        category: String?,
        incomeDefault: Boolean?,
        excludeExpenseDefault: Boolean?,
    ) -> Unit,
    val onUnlinkPair: suspend (ids: List<Long>) -> Unit,
    val onDonateTransaction: (TransactionEntity) -> Unit,
    val onAddManualTransaction: suspend (ManualTransactionDraft) -> Unit,
    val onUpdateManualTransaction: suspend (id: Long, draft: ManualTransactionDraft) -> Unit,
    val onDeleteManualTransaction: suspend (id: Long) -> Unit,
    val onUpdateTransactionNote: suspend (id: Long, note: String?) -> Unit,
    val onApplyIncomeSourceLabel: (String, String, String?) -> Unit,
    val onAnswerPassThrough: (PassThroughGroup, PassThroughAnswer) -> Unit,
    val onUndoPassThrough: suspend (Long) -> Unit,
    val onSplitTransaction: ((Long) -> Unit)?,
    val onOpenSplitLink: ((SplitTransactionLink) -> Unit)?,
)

private class TransactionsScreenLedger(
    val activeMonth: YearMonth,
    val effectiveBase: LedgerBaseIndex,
    val ledger: LedgerDerived,
    val visibleTransactions: List<TransactionEntity>,
    val rankedSpendingRows: List<RankedSpendingRow>,
    val spendingWeeks: List<SpendingWeek>,
    val passThroughByOutflow: Map<Long, PassThroughGroup>,
    val bankFilterByEntry: Map<Pair<String, String?>, AccountFilterOption.BankAccount>,
    val currentIncomeCandidate: RegularIncomeCandidate?,
    val regularIncomeEligibleIds: Set<Long>,
    val businessTxnIds: Set<Long>,
    val periodLabel: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TransactionsScreen(
    hasPermissions: Boolean,
    permissionDenied: Boolean = false,
    transactions: List<TransactionEntity>,
    monthBars: List<MonthSpendBar>,
    filterState: LedgerFilterState,
    transactionsState: TransactionsScreenState,
    learnedCategories: Map<String, String> = emptyMap(),
    reviewPromptCount: Int,
    scanState: ScanState,
    amountsHidden: Boolean,
    cardBillingConfigs: Map<String, CardBillingConfig> = emptyMap(),
    ledgerBase: LedgerBaseIndex? = null,
    onUpdateCardBillingConfig: (String, CardBillingConfig) -> Unit = { _, _ -> },
    onToggleAmountsHidden: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenNeedsReview: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onDismissScanStatus: () -> Unit,
    onToggleIncomeBatch: suspend (ids: List<Long>, isIncome: Boolean) -> Unit,
    onToggleExcludeFromExpenseBatch: suspend (ids: List<Long>, excluded: Boolean) -> Unit,
    onSetCategoryBatch: suspend (ids: List<Long>, category: String) -> Unit,
    onLearnMerchantBehavior: suspend (merchantKey: String, category: String?, incomeDefault: Boolean?, excludeExpenseDefault: Boolean?) -> Unit,
    onUnlinkPair: suspend (ids: List<Long>) -> Unit,
    onDonateTransaction: (TransactionEntity) -> Unit,
    onAddManualTransaction: suspend (ManualTransactionDraft) -> Unit,
    onUpdateManualTransaction: suspend (id: Long, draft: ManualTransactionDraft) -> Unit,
    onDeleteManualTransaction: suspend (id: Long) -> Unit,
    onUpdateTransactionNote: suspend (id: Long, note: String?) -> Unit = { _, _ -> },
    businessAccountKeys: Set<AccountKey> = emptySet(),
    businessTxnIds: Set<Long> = emptySet(),
    hasBusinessSetup: Boolean = false,
    incomeSources: List<IncomeSourceEntity> = emptyList(),
    regularIncomeCandidates: List<RegularIncomeCandidate> = emptyList(),
    onApplyIncomeSourceLabel: (String, String, String?) -> Unit = { _, _, _ -> },
    passThroughSuggestions: List<PassThroughGroup> = emptyList(),
    onAnswerPassThrough: (PassThroughGroup, PassThroughAnswer) -> Unit = { _, _ -> },
    onUndoPassThrough: suspend (Long) -> Unit = {},
    splitLinks: SplitTransactionLinks = SplitTransactionLinks(),
    splitDetailCopies: Map<Long, SplitTransactionDetailCopy> = emptyMap(),
    onSplitTransaction: ((Long) -> Unit)? = null,
    onOpenSplitLink: ((SplitTransactionLink) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val sheetState = remember { TransactionsSheetState() }
    val splitExcludedIds = splitLinks.excludedTransactionIds
    val callbacks = TransactionsCallbacks(
        onUpdateCardBillingConfig = onUpdateCardBillingConfig,
        onToggleIncomeBatch = onToggleIncomeBatch,
        onToggleExcludeFromExpenseBatch = onToggleExcludeFromExpenseBatch,
        onSetCategoryBatch = onSetCategoryBatch,
        onLearnMerchantBehavior = onLearnMerchantBehavior,
        onUnlinkPair = onUnlinkPair,
        onDonateTransaction = onDonateTransaction,
        onAddManualTransaction = onAddManualTransaction,
        onUpdateManualTransaction = onUpdateManualTransaction,
        onDeleteManualTransaction = onDeleteManualTransaction,
        onUpdateTransactionNote = onUpdateTransactionNote,
        onApplyIncomeSourceLabel = onApplyIncomeSourceLabel,
        onAnswerPassThrough = onAnswerPassThrough,
        onUndoPassThrough = onUndoPassThrough,
        onSplitTransaction = onSplitTransaction,
        onOpenSplitLink = onOpenSplitLink,
    )
    val billAlertMarkers by remember { Graph.db.dao().billAlertPaid() }
        .collectAsState(initial = emptyList())
    val activeMonth = resolveActiveMonth(monthBars, filterState.selectedMonth)
    val showAllMonths = filterState.showAllMonths
    val dateFilter = filterState.dateFilter
    val selectedAccounts = filterState.selectedAccounts
    val queryValue = transactionsState.query
    val typeFilterValue = transactionsState.selectedTypeFilter
    val categoryValue = transactionsState.selectedCategory
    val sortValue = transactionsState.sort
    val effectiveTypeFilter = typeFilterAfterSortChoice(typeFilterValue, sortValue)
    val today = LocalDate.now(ZoneId.systemDefault())

    LaunchedEffect(effectiveTypeFilter) {
        if (transactionsState.selectedTypeFilter != effectiveTypeFilter) {
            transactionsState.selectedTypeFilter = effectiveTypeFilter
        }
    }

    val ledgerData = rememberTransactionsScreenLedger(
        transactions = transactions,
        cardBillingConfigs = cardBillingConfigs,
        ledgerBase = ledgerBase,
        billAlertMarkers = billAlertMarkers,
        activeMonth = activeMonth,
        showAllMonths = showAllMonths,
        dateFilter = dateFilter,
        selectedAccounts = selectedAccounts,
        businessAccountKeys = businessAccountKeys,
        businessTxnIds = businessTxnIds,
        queryValue = queryValue,
        typeFilterValue = typeFilterValue,
        categoryValue = categoryValue,
        sortValue = sortValue,
        today = today,
        splitExcludedIds = splitExcludedIds,
        passThroughSuggestions = passThroughSuggestions,
        regularIncomeCandidates = regularIncomeCandidates,
        incomeSources = incomeSources,
    )

    Box(modifier = Modifier.fillMaxSize()) {
        TransactionsBody(
            ledgerData = ledgerData,
            filterState = filterState,
            transactionsState = transactionsState,
            sheetState = sheetState,
            monthBars = monthBars,
            hasPermissions = hasPermissions,
            permissionDenied = permissionDenied,
            reviewPromptCount = reviewPromptCount,
            scanState = scanState,
            amountsHidden = amountsHidden,
            hasBusinessSetup = hasBusinessSetup,
            today = today,
            splitExcludedIds = splitExcludedIds,
            onToggleAmountsHidden = onToggleAmountsHidden,
            onRequestPermissions = onRequestPermissions,
            onOpenNeedsReview = onOpenNeedsReview,
            onOpenAppSettings = onOpenAppSettings,
            onDismissScanStatus = onDismissScanStatus,
            onAnswerPassThrough = onAnswerPassThrough,
            onBack = onBack,
        )
        TransactionsFloatingControls(
            transactionsState = transactionsState,
            sheetState = sheetState,
            scope = scope,
        )
        TransactionsSheets(
            sheetState = sheetState,
            scope = scope,
            ledgerData = ledgerData,
            filterState = filterState,
            transactionsState = transactionsState,
            transactions = transactions,
            learnedCategories = learnedCategories,
            amountsHidden = amountsHidden,
            hasBusinessSetup = hasBusinessSetup,
            incomeSources = incomeSources,
            splitLinks = splitLinks,
            splitDetailCopies = splitDetailCopies,
            callbacks = callbacks,
        )
    }
}

@Composable
private fun rememberTransactionsScreenLedger(
    transactions: List<TransactionEntity>,
    cardBillingConfigs: Map<String, CardBillingConfig>,
    ledgerBase: LedgerBaseIndex?,
    billAlertMarkers: List<BillAlertPaidEntity>,
    activeMonth: YearMonth,
    showAllMonths: Boolean,
    dateFilter: DateFilter,
    selectedAccounts: Set<AccountFilterOption>,
    businessAccountKeys: Set<AccountKey>,
    businessTxnIds: Set<Long>,
    queryValue: String,
    typeFilterValue: TxFilter,
    categoryValue: String?,
    sortValue: TransactionSort,
    today: LocalDate,
    splitExcludedIds: Set<Long>,
    passThroughSuggestions: List<PassThroughGroup>,
    regularIncomeCandidates: List<RegularIncomeCandidate>,
    incomeSources: List<IncomeSourceEntity>,
): TransactionsScreenLedger {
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
    val screenLedger = rememberBackgroundDerived(
        effectiveBase,
        activeMonth,
        showAllMonths,
        dateFilter,
        selectedAccounts,
        cardBillingConfigs,
        businessAccountKeys,
        queryValue,
        typeFilterValue,
        categoryValue,
        sortValue,
        today,
        splitExcludedIds,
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
            excludedTransactionIds = splitExcludedIds,
        )
        val filtered = categorySearchAndTypeFilteredTransactions(
            transactions = ledger.allDateAndAccountFiltered,
            selectedTypeFilter = typeFilterAfterSortChoice(typeFilterValue, sortValue),
            selectedCategory = categoryValue,
            query = queryValue,
            linkedChildrenByParentId = ledger.linkedChildrenByParentId,
            zone = zone,
            sort = if (sortValue.groupsByDay) sortValue else TransactionSort.NEWEST_FIRST,
        )
        val spendingExcludedIds = splitExcludedIds + ledger.excludedBusinessTxnIds
        val rankedSpending = if (
            sortValue == TransactionSort.HIGHEST_SPEND || sortValue == TransactionSort.LOWEST_SPEND
        ) {
            rankedSpendingTransactions(
                transactions = filtered,
                linkedChildrenByParentId = ledger.linkedChildrenByParentId,
                sort = sortValue,
                zone = zone,
                excludedTransactionIds = spendingExcludedIds,
            )
        } else {
            emptyList()
        }
        val weeks = if (sortValue == TransactionSort.TOP_SPENDING_WEEKS) {
            val bounds = spendingPeriodBounds(
                activeMonth = activeMonth,
                showAllMonths = showAllMonths,
                dateFilter = dateFilter,
                today = today,
                zone = zone,
            )
            spendingWeeks(
                transactions = filtered,
                linkedChildrenByParentId = ledger.linkedChildrenByParentId,
                periodStart = bounds.start,
                periodEnd = bounds.end,
                zone = zone,
                excludedTransactionIds = spendingExcludedIds,
            )
        } else {
            emptyList()
        }
        val visible = when (sortValue) {
            TransactionSort.HIGHEST_SPEND, TransactionSort.LOWEST_SPEND ->
                rankedSpending.map { it.row.tx }
            TransactionSort.TOP_SPENDING_WEEKS ->
                weeks.flatMap { week -> week.rows.map { it.tx } }
            else -> filtered
        }
        TransactionsLedgerDerived(
            ledger = ledger,
            visibleTransactions = visible,
            rankedSpendingRows = rankedSpending,
            spendingWeeks = weeks,
        )
    }
    val ledger = screenLedger.ledger
    val passThroughByOutflow = remember(passThroughSuggestions) {
        passThroughSuggestions.associateBy { it.outflowId }
    }
    val bankFilterByEntry = remember(ledger.accountOptions) {
        ledger.accountOptions.filterIsInstance<AccountFilterOption.BankAccount>()
            .associateBy { it.entry to it.pan }
    }
    val currentIncomeCandidate = remember(regularIncomeCandidates, incomeSources) {
        currentRegularIncomeCandidate(
            candidates = regularIncomeCandidates,
            sources = incomeSources,
            nowMs = System.currentTimeMillis(),
        )
    }
    val regularIncomeEligibleIds = rememberBackgroundDerived(
        transactions,
        businessTxnIds,
        initial = emptySet(),
    ) {
        regularIncomeCreditIds(transactions, businessTxnIds)
    }
    val periodLabel = dateFilterLabel(dateFilter)
        ?: if (showAllMonths) "All months" else formatMonthLabel(activeMonth)
    return TransactionsScreenLedger(
        activeMonth = activeMonth,
        effectiveBase = effectiveBase,
        ledger = ledger,
        visibleTransactions = screenLedger.visibleTransactions,
        rankedSpendingRows = screenLedger.rankedSpendingRows,
        spendingWeeks = screenLedger.spendingWeeks,
        passThroughByOutflow = passThroughByOutflow,
        bankFilterByEntry = bankFilterByEntry,
        currentIncomeCandidate = currentIncomeCandidate,
        regularIncomeEligibleIds = regularIncomeEligibleIds,
        businessTxnIds = businessTxnIds,
        periodLabel = periodLabel,
    )
}

@Composable
private fun TransactionsBody(
    ledgerData: TransactionsScreenLedger,
    filterState: LedgerFilterState,
    transactionsState: TransactionsScreenState,
    sheetState: TransactionsSheetState,
    monthBars: List<MonthSpendBar>,
    hasPermissions: Boolean,
    permissionDenied: Boolean,
    reviewPromptCount: Int,
    scanState: ScanState,
    amountsHidden: Boolean,
    hasBusinessSetup: Boolean,
    today: LocalDate,
    splitExcludedIds: Set<Long>,
    onToggleAmountsHidden: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenNeedsReview: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onDismissScanStatus: () -> Unit,
    onAnswerPassThrough: (PassThroughGroup, PassThroughAnswer) -> Unit,
    onBack: (() -> Unit)?,
) {
    val listState = transactionsState.listState
    val underlineDrawOnUntilMs = remember { SystemClock.uptimeMillis() + UnderlineDrawOnWindowMillis }
    val selectedCategory = transactionsState.selectedCategory
    val dateFilter = filterState.dateFilter
    val selectedAccounts = filterState.selectedAccounts
    val chipsHeaderIndex = listOf(
        !hasPermissions,
        shouldShowBanner(scanState),
        reviewPromptCount > 0,
        ledgerData.ledger.allDateAndAccountFiltered.isNotEmpty(),
        ledgerData.ledger.accountBalances.isNotEmpty(),
        dateFilter != DateFilter.None ||
            selectedAccounts.isNotEmpty() ||
            selectedCategory != null,
    ).count { it }
    val chipsPinned by remember(chipsHeaderIndex) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex >= chipsHeaderIndex) {
                true
            } else {
                val layoutInfo = listState.layoutInfo
                val chipsItem = layoutInfo.visibleItemsInfo.firstOrNull { it.key == "type-filter-chips" }
                chipsItem != null && chipsItem.offset <= layoutInfo.viewportStartOffset
            }
        }
    }
    val headerElevated by animateDpAsState(
        targetValue = if (shouldElevateHeader(listState.canScrollBackward, chipsPinned, monthStripVisible = false)) {
            6.dp
        } else {
            0.dp
        },
        animationSpec = tween(200),
        label = "header-elevation",
    )
    val topFadeAlpha by animateFloatAsState(
        targetValue = if (shouldShowTopListFade(listState.canScrollBackward)) 1f else 0f,
        animationSpec = tween(ScrollFadeMillis),
        label = "list-top-fade",
    )
    val bottomFadeAlpha by animateFloatAsState(
        targetValue = if (listState.canScrollForward) 1f else 0f,
        animationSpec = tween(ScrollFadeMillis),
        label = "list-bottom-fade",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TrackColors.Background)
            .systemBarsPadding(),
    ) {
        TransactionsHeader(
            monthBars = monthBars,
            filterState = filterState,
            transactionsState = transactionsState,
            activeMonth = ledgerData.activeMonth,
            headerElevated = headerElevated,
            amountsHidden = amountsHidden,
            underlineDrawOnUntilMs = underlineDrawOnUntilMs,
            onToggleAmountsHidden = onToggleAmountsHidden,
            onBack = onBack,
        )
        TransactionsListPanel(
            ledgerData = ledgerData,
            filterState = filterState,
            transactionsState = transactionsState,
            sheetState = sheetState,
            hasPermissions = hasPermissions,
            permissionDenied = permissionDenied,
            reviewPromptCount = reviewPromptCount,
            scanState = scanState,
            amountsHidden = amountsHidden,
            hasBusinessSetup = hasBusinessSetup,
            today = today,
            splitExcludedIds = splitExcludedIds,
            chipsPinned = chipsPinned,
            topFadeAlpha = topFadeAlpha,
            bottomFadeAlpha = bottomFadeAlpha,
            underlineDrawOnUntilMs = underlineDrawOnUntilMs,
            onRequestPermissions = onRequestPermissions,
            onOpenAppSettings = onOpenAppSettings,
            onOpenNeedsReview = onOpenNeedsReview,
            onDismissScanStatus = onDismissScanStatus,
            onAnswerPassThrough = onAnswerPassThrough,
        )
    }
}

@Composable
private fun TransactionsHeader(
    monthBars: List<MonthSpendBar>,
    filterState: LedgerFilterState,
    transactionsState: TransactionsScreenState,
    activeMonth: YearMonth,
    headerElevated: Dp,
    amountsHidden: Boolean,
    underlineDrawOnUntilMs: Long,
    onToggleAmountsHidden: () -> Unit,
    onBack: (() -> Unit)?,
) {
    val listState = transactionsState.listState
    var searchFocused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val searchFocusRequester = remember { FocusRequester() }
    var query by transactionsState.queryState
    var searchOpen by transactionsState.searchOpenState
    var focusSearchPending by transactionsState.focusSearchPendingState

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) {
                if (searchFocused) {
                    searchFocused = false
                    focusManager.clearFocus()
                }
            }
        }
    }

    val searchVisible by remember {
        derivedStateOf {
            shouldShowInlineSearch(
                query = query,
                firstVisibleItemIndex = listState.firstVisibleItemIndex,
                summaryOrBalancesVisible = listState.layoutInfo.visibleItemsInfo.any {
                    it.key == "month-summary" || it.key == "account-balances"
                },
                searchOpen = searchOpen,
            )
        }
    }
    LaunchedEffect(searchVisible, focusSearchPending) {
        if (searchVisible && focusSearchPending) {
            focusSearchPending = false
            runCatching { searchFocusRequester.requestFocus() }
        }
    }
    val headerDivider = TrackColors.Divider
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(TrackColors.Background)
            // A hairline under the pinned header instead of a shadow, which bled into the
            // transparent status bar above it.
            .drawWithContent {
                drawContent()
                val fraction = (headerElevated / 6.dp).coerceIn(0f, 1f)
                if (fraction > 0f) {
                    val stroke = 1.dp.toPx()
                    drawLine(
                        color = headerDivider.copy(alpha = headerDivider.alpha * fraction),
                        start = Offset(0f, size.height - stroke / 2f),
                        end = Offset(size.width, size.height - stroke / 2f),
                        strokeWidth = stroke,
                    )
                }
            },
    ) {
        TopHeader(
            searchVisible = searchVisible,
            searchOpen = searchOpen,
            searchFocused = searchFocused,
            searchFocusRequester = searchFocusRequester,
            onSearchFocusChange = { searchFocused = it },
            query = query,
            onQueryChange = { query = it },
            onToggleSearch = {
                if (searchVisible) {
                    query = ""
                    searchOpen = false
                    focusSearchPending = false
                    focusManager.clearFocus()
                } else {
                    searchOpen = true
                    focusSearchPending = true
                }
            },
            amountsHidden = amountsHidden,
            onToggleAmountsHidden = onToggleAmountsHidden,
            onBack = onBack,
        )

        MonthTabStrip(
            bars = monthBars,
            selectedMonth = activeMonth.takeIf {
                !filterState.showAllMonths && filterState.dateFilter == DateFilter.None
            },
            allSelected = filterState.showAllMonths && filterState.dateFilter == DateFilter.None,
            onSelectMonth = { month ->
                filterState.selectedMonth = month
                filterState.showAllMonths = false
                filterState.dateFilter = DateFilter.None
            },
            onSelectAll = {
                filterState.showAllMonths = true
                filterState.dateFilter = DateFilter.None
            },
            modifier = Modifier.fillMaxWidth(),
            drawOnUntilMs = underlineDrawOnUntilMs,
        )
    }
}

@Composable
private fun TransactionsListPanel(
    ledgerData: TransactionsScreenLedger,
    filterState: LedgerFilterState,
    transactionsState: TransactionsScreenState,
    sheetState: TransactionsSheetState,
    hasPermissions: Boolean,
    permissionDenied: Boolean,
    reviewPromptCount: Int,
    scanState: ScanState,
    amountsHidden: Boolean,
    hasBusinessSetup: Boolean,
    today: LocalDate,
    splitExcludedIds: Set<Long>,
    chipsPinned: Boolean,
    topFadeAlpha: Float,
    bottomFadeAlpha: Float,
    underlineDrawOnUntilMs: Long,
    onRequestPermissions: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenNeedsReview: () -> Unit,
    onDismissScanStatus: () -> Unit,
    onAnswerPassThrough: (PassThroughGroup, PassThroughAnswer) -> Unit,
) {
    val listState = transactionsState.listState
    val sortValue = transactionsState.sort
    val query = transactionsState.query
    val visibleLimit = transactionsState.renderLimit
    val groupedByDay = sortValue.groupsByDay
    val flatSpendingSort = sortValue == TransactionSort.HIGHEST_SPEND ||
        sortValue == TransactionSort.LOWEST_SPEND
    val weekSpendingSort = sortValue == TransactionSort.TOP_SPENDING_WEEKS
    val visibleTransactions = ledgerData.visibleTransactions
    val renderedTransactions = remember(visibleTransactions, visibleLimit) {
        if (visibleTransactions.size <= visibleLimit) {
            visibleTransactions
        } else {
            visibleTransactions.take(visibleLimit)
        }
    }
    val renderedSpendingRows = remember(ledgerData.rankedSpendingRows, visibleLimit, flatSpendingSort) {
        if (flatSpendingSort) ledgerData.rankedSpendingRows.take(visibleLimit) else emptyList()
    }
    val renderedWeeks = remember(ledgerData.spendingWeeks, visibleLimit, weekSpendingSort) {
        if (weekSpendingSort) renderSpendingWeeks(ledgerData.spendingWeeks, visibleLimit) else emptyList()
    }
    val renderedRowCount = when {
        weekSpendingSort -> renderedWeeks.sumOf { it.rows.size }
        flatSpendingSort -> renderedSpendingRows.size
        else -> renderedTransactions.size
    }
    val linkedChildrenByParentId = ledgerData.ledger.linkedChildrenByParentId
    val businessTransactionIds = ledgerData.ledger.excludedBusinessTxnIds
    val refundExcludedParentIds = ledgerData.ledger.refundExcludedParentIds
    val dayGroups = remember(
        renderedTransactions,
        linkedChildrenByParentId,
        ledgerData.effectiveBase.paidTransactionIds,
        today,
        sortValue,
        splitExcludedIds,
        businessTransactionIds,
        refundExcludedParentIds,
    ) {
        if (groupedByDay) {
            groupTransactionsByDay(
                transactions = renderedTransactions,
                linkedChildrenByParentId = linkedChildrenByParentId,
                paidTransactionIds = ledgerData.effectiveBase.paidTransactionIds,
                zone = ZoneId.systemDefault(),
                daysAscending = sortValue == TransactionSort.OLDEST_FIRST,
                excludedTransactionIds = splitExcludedIds,
                businessTransactionIds = businessTransactionIds,
                excludedRefundParentIds = refundExcludedParentIds,
            )
        } else {
            emptyList()
        }
    }
    val dayGroupByItemKey = remember(dayGroups, groupedByDay) {
        if (groupedByDay) dayGroupsByItemKey(dayGroups) else emptyMap()
    }
    val weekByItemKey = remember(renderedWeeks, weekSpendingSort) {
        if (weekSpendingSort) spendingWeeksByItemKey(renderedWeeks) else emptyMap()
    }
    val pinnedOverlayHeightPx = remember { mutableIntStateOf(0) }
    val listFadeColor = TrackColors.Background
    LaunchedEffect(listState, renderedRowCount, visibleTransactions.size) {
        if (renderedRowCount >= visibleTransactions.size) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { lastVisible ->
                if (lastVisible >= renderedRowCount - 40) {
                    transactionsState.loadMore()
                }
            }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                // The bottom fade (and the top fade before the chips pin) draw in the list's
                // overlay pass; once pinned, the sticky strip paints the top fade inside its
                // own bounds so it cannot be clipped and moves with overscroll stretch.
                .drawWithContent {
                    drawContent()
                    if (!chipsPinned && topFadeAlpha > 0.001f) {
                        val topHeight = ListTopFadeDp.dp.toPx()
                        drawRect(
                            brush = topListFadeBrush(
                                color = listFadeColor,
                                alpha = topFadeAlpha,
                                startY = 0f,
                                endY = topHeight,
                            ),
                            topLeft = Offset(0f, 0f),
                            size = Size(size.width, topHeight),
                        )
                    }
                    if (bottomFadeAlpha > 0.001f) {
                        val bottomHeight = ListBottomFadeDp.dp.toPx()
                        val bottomTop = size.height - bottomHeight
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Transparent,
                                1f to listFadeColor.copy(alpha = bottomFadeAlpha),
                                startY = bottomTop,
                                endY = size.height,
                            ),
                            topLeft = Offset(0f, bottomTop),
                            size = Size(size.width, bottomHeight),
                        )
                    }
                },
            contentPadding = PaddingValues(bottom = 76.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            var topSpacerPending = true
            fun firstItemTopPadding(): Modifier = if (topSpacerPending) {
                topSpacerPending = false
                Modifier.padding(top = 16.dp)
            } else {
                Modifier
            }
            if (!hasPermissions) {
                item(key = "enable-sms-card") {
                    Column(modifier = firstItemTopPadding().padding(horizontal = ListRowInsetDp.dp)) {
                        EnableSmsHomeCard(
                            permissionDenied = permissionDenied,
                            onEnable = onRequestPermissions,
                            onOpenSettings = onOpenAppSettings,
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }

            if (shouldShowBanner(scanState)) {
                item(key = "scan-status-banner") {
                    Column(modifier = firstItemTopPadding().padding(horizontal = ListRowInsetDp.dp)) {
                        ScanStatusBanner(
                            state = scanState,
                            onDismiss = onDismissScanStatus,
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }

            if (reviewPromptCount > 0) {
                item(key = "needs-review-alert") {
                    Column(modifier = firstItemTopPadding().padding(horizontal = ListRowInsetDp.dp)) {
                        NeedsReviewPromptBanner(
                            count = reviewPromptCount,
                            onClick = onOpenNeedsReview,
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }

            if (ledgerData.ledger.allDateAndAccountFiltered.isNotEmpty()) {
                item(key = "month-summary") {
                    Column(modifier = firstItemTopPadding().padding(horizontal = ListRowInsetDp.dp)) {
                        MonthSummaryCard(
                            periodLabel = ledgerData.periodLabel,
                            summary = ledgerData.ledger.summary,
                            amountsHidden = amountsHidden,
                            onShowFormulaInfo = { sheetState.showSpendsInfo = true },
                            onSelectSummarySource = { kind -> sheetState.inspectedSummaryKind = kind },
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }

            if (ledgerData.ledger.accountBalances.isNotEmpty()) {
                item(key = "account-balances") {
                    Column(modifier = firstItemTopPadding().padding(horizontal = ListRowInsetDp.dp)) {
                        AccountBalanceStrip(
                            balances = ledgerData.ledger.accountBalances,
                            bankFilterByEntry = ledgerData.bankFilterByEntry,
                            selectedAccounts = filterState.selectedAccounts,
                            scrollState = transactionsState.accountStripScroll,
                            amountsHidden = amountsHidden,
                            onToggleAccount = { option ->
                                updateAccountSelectionForCycles(
                                    filterState,
                                    if (option in filterState.selectedAccounts) {
                                        filterState.selectedAccounts - option
                                    } else {
                                        setOf(option)
                                    },
                                    ledgerData.ledger.cardBalances,
                                )
                            },
                            onEditCardCycle = { sheetState.inspectedCardCycle = it },
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }

            if (filterState.dateFilter != DateFilter.None ||
                filterState.selectedAccounts.isNotEmpty() ||
                transactionsState.selectedCategory != null
            ) {
                item(key = "active-filters") {
                    Column(modifier = firstItemTopPadding().padding(horizontal = ListRowInsetDp.dp)) {
                        ActiveFilterPills(
                            dateFilter = filterState.dateFilter,
                            selectedAccounts = filterState.selectedAccounts,
                            selectedCategory = transactionsState.selectedCategory,
                            cardBalances = ledgerData.ledger.cardBalances,
                            onClearDate = { filterState.dateFilter = DateFilter.None },
                            onToggleCardCycleFilter = { window ->
                                val targetFilter = DateFilter.Custom(window.startMs, window.endInclusiveMs)
                                filterState.dateFilter = if (filterState.dateFilter == targetFilter) {
                                    DateFilter.None
                                } else {
                                    targetFilter
                                }
                            },
                            onEditCardCycle = { sheetState.inspectedCardCycle = it },
                            onRemoveAccount = { option ->
                                updateAccountSelectionForCycles(
                                    filterState,
                                    filterState.selectedAccounts - option,
                                    ledgerData.ledger.cardBalances,
                                )
                            },
                            onClearCategory = { transactionsState.selectedCategory = null },
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }

            item(key = "type-filter-chips") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 6.dp),
                ) {
                    TransactionsFilterTabs(
                        filterState = filterState,
                        transactionsState = transactionsState,
                        sheetState = sheetState,
                        drawOnUntilMs = underlineDrawOnUntilMs,
                    )
                }
            }

            if (visibleTransactions.isEmpty() && scanState !is ScanState.Running) {
                item(key = "empty-tx") {
                    Box(modifier = Modifier.padding(horizontal = ListRowInsetDp.dp)) {
                        EmptyStateCard(
                            title = if (sortValue.spendsOnly) {
                                "No spending in this period"
                            } else {
                                "No matching transactions"
                            },
                            subtitle = if (query.isNotBlank()) {
                                "No matches for \"$query\". Clear the search or adjust filters."
                            } else if (sortValue.spendsOnly) {
                                if (hasPermissions) {
                                    "Try another period or clear a filter."
                                } else {
                                    "Grant SMS access above to capture and import bank alerts."
                                }
                            } else if (hasPermissions) {
                                "Adjust filters or open Settings to scan another date range."
                            } else {
                                "Grant SMS access above to capture and import bank alerts."
                            },
                        )
                    }
                }
            } else if (groupedByDay) {
                dayGroups.forEach { day ->
                    item(key = "day-header-${day.date}") {
                        DayHeaderRow(
                            label = formatDayHeaderLabel(day.date, today),
                            spendsPaise = day.spendsPaise,
                            inflowPaise = day.inflowPaise,
                            amountsHidden = amountsHidden,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(TrackColors.Background)
                                .padding(horizontal = ListRowInsetDp.dp),
                        )
                    }
                    itemsIndexed(day.transactions, key = { _, tx -> tx.smsFingerprint }) { index, tx ->
                        TransactionListRow(
                            tx = tx,
                            shape = groupedItemShape(index, day.transactions.size),
                            linkedChildrenByParentId = linkedChildrenByParentId,
                            passThroughGroup = ledgerData.passThroughByOutflow[tx.id],
                            transactionsById = ledgerData.ledger.transactionsById,
                            expandedGroupIds = transactionsState.expandedGroupIds,
                            onToggleProvenance = { transactionsState.toggleExpandedGroup(tx.id) },
                            onInspect = { id -> transactionsState.inspectedTxId = id },
                            isBusiness = tx.id in ledgerData.businessTxnIds,
                            showBusinessTag = hasBusinessSetup,
                            amountsHidden = amountsHidden,
                            onAnswerPassThrough = onAnswerPassThrough,
                        )
                    }
                }
                if (renderedRowCount < visibleTransactions.size) {
                    item(key = "tx-load-more-footer") {
                        Text(
                            text = "Showing $renderedRowCount of ${visibleTransactions.size} transactions · scroll for more",
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = ListRowInsetDp.dp, vertical = 12.dp),
                        )
                    }
                }
            } else if (flatSpendingSort) {
                itemsIndexed(
                    renderedSpendingRows,
                    key = { _, ranked -> ranked.row.tx.smsFingerprint },
                ) { index, ranked ->
                    val tx = ranked.row.tx
                    TransactionListRow(
                        tx = tx,
                        shape = groupedItemShape(index, renderedSpendingRows.size),
                        rank = ranked.rank,
                        suppressAmountPrefix = true,
                        linkedChildrenByParentId = linkedChildrenByParentId,
                        passThroughGroup = ledgerData.passThroughByOutflow[tx.id],
                        transactionsById = ledgerData.ledger.transactionsById,
                        expandedGroupIds = transactionsState.expandedGroupIds,
                        onToggleProvenance = { transactionsState.toggleExpandedGroup(tx.id) },
                        onInspect = { id -> transactionsState.inspectedTxId = id },
                        isBusiness = tx.id in ledgerData.businessTxnIds,
                        showBusinessTag = hasBusinessSetup,
                        amountsHidden = amountsHidden,
                        onAnswerPassThrough = onAnswerPassThrough,
                    )
                }
                if (renderedRowCount < visibleTransactions.size) {
                    item(key = "tx-load-more-footer") {
                        Text(
                            text = "Showing $renderedRowCount of ${visibleTransactions.size} transactions · scroll for more",
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = ListRowInsetDp.dp, vertical = 12.dp),
                        )
                    }
                }
            } else {
                renderedWeeks.forEach { renderedWeek ->
                    val week = renderedWeek.week
                    item(key = spendingWeekHeaderKey(week.weekStart)) {
                        WeekHeaderRow(
                            week = week,
                            amountsHidden = amountsHidden,
                            currentYear = today.year,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(TrackColors.Background)
                                .padding(horizontal = ListRowInsetDp.dp),
                        )
                    }
                    itemsIndexed(
                        renderedWeek.rows,
                        key = { _, row -> row.tx.smsFingerprint },
                    ) { index, row ->
                        val tx = row.tx
                        TransactionListRow(
                            tx = tx,
                            shape = groupedItemShape(index, renderedWeek.rows.size),
                            suppressAmountPrefix = true,
                            linkedChildrenByParentId = linkedChildrenByParentId,
                            passThroughGroup = ledgerData.passThroughByOutflow[tx.id],
                            transactionsById = ledgerData.ledger.transactionsById,
                            expandedGroupIds = transactionsState.expandedGroupIds,
                            onToggleProvenance = { transactionsState.toggleExpandedGroup(tx.id) },
                            onInspect = { id -> transactionsState.inspectedTxId = id },
                            isBusiness = tx.id in ledgerData.businessTxnIds,
                            showBusinessTag = hasBusinessSetup,
                            amountsHidden = amountsHidden,
                            onAnswerPassThrough = onAnswerPassThrough,
                        )
                    }
                }
                if (renderedRowCount < visibleTransactions.size) {
                    item(key = "tx-load-more-footer") {
                        Text(
                            text = "Showing $renderedRowCount of ${visibleTransactions.size} transactions · scroll for more",
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = ListRowInsetDp.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        }

        // A LazyColumn pins only one sticky header at a time, so the filter tabs and the
        // current day's header are pinned together here, above the list.
        if (chipsPinned) {
            TransactionsPinnedOverlay(
                filterState = filterState,
                transactionsState = transactionsState,
                sheetState = sheetState,
                amountsHidden = amountsHidden,
                dayGroups = dayGroups,
                dayGroupByItemKey = dayGroupByItemKey,
                renderedWeeks = renderedWeeks,
                weekByItemKey = weekByItemKey,
                groupedByDay = groupedByDay,
                weekSpendingSort = weekSpendingSort,
                pinnedOverlayHeightPx = pinnedOverlayHeightPx,
                topFadeAlpha = topFadeAlpha,
                today = today,
            )
        }
    }
}

@Composable
private fun TransactionsFilterTabs(
    filterState: LedgerFilterState,
    transactionsState: TransactionsScreenState,
    sheetState: TransactionsSheetState,
    drawOnUntilMs: Long = 0L,
) {
    val selectedTypeFilter = transactionsState.selectedTypeFilter
    val sortValue = transactionsState.sort
    val activeFilterCount = (if (filterState.dateFilter != DateFilter.None) 1 else 0) +
        filterState.selectedAccounts.size
    FilterTabRow(
        selected = typeFilterAfterSortChoice(selectedTypeFilter, sortValue),
        onSelect = { filter -> applyTypeFilterChoice(transactionsState, filter) },
        activeFilterCount = activeFilterCount,
        onOpenFilters = { sheetState.showFilterSheet = true },
        sort = sortValue,
        onOpenSort = { sheetState.showSortSheet = true },
        scrollState = transactionsState.typeChipScroll,
        drawOnUntilMs = drawOnUntilMs,
    )
}

@Composable
private fun BoxScope.TransactionsPinnedOverlay(
    filterState: LedgerFilterState,
    transactionsState: TransactionsScreenState,
    sheetState: TransactionsSheetState,
    amountsHidden: Boolean,
    dayGroups: List<TransactionDayGroup>,
    dayGroupByItemKey: Map<Any, TransactionDayGroup>,
    renderedWeeks: List<RenderedSpendingWeek>,
    weekByItemKey: Map<Any, SpendingWeek>,
    groupedByDay: Boolean,
    weekSpendingSort: Boolean,
    pinnedOverlayHeightPx: MutableIntState,
    topFadeAlpha: Float,
    today: LocalDate,
) {
    val listState = transactionsState.listState
    val pinnedDay by remember(dayGroups, listState, groupedByDay) {
        derivedStateOf {
            if (groupedByDay) {
                pinnedDayGroup(listState.layoutInfo, dayGroupByItemKey, pinnedOverlayHeightPx.intValue)
            } else {
                null
            }
        }
    }
    val pinnedWeek by remember(renderedWeeks, weekByItemKey, listState, weekSpendingSort) {
        derivedStateOf {
            if (weekSpendingSort) {
                pinnedWeekGroup(listState.layoutInfo, weekByItemKey, pinnedOverlayHeightPx.intValue)
            } else {
                null
            }
        }
    }
    val listFadeColor = TrackColors.Background
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .align(Alignment.TopCenter)
            .drawWithContent {
                drawRect(color = listFadeColor)
                drawContent()
                if (topFadeAlpha > 0.001f) {
                    val fadeHeight = ListTopFadeDp.dp.toPx()
                    drawRect(
                        brush = topListFadeBrush(
                            color = listFadeColor,
                            alpha = topFadeAlpha,
                            startY = size.height,
                            endY = size.height + fadeHeight,
                        ),
                        topLeft = Offset(0f, size.height),
                        size = Size(size.width, fadeHeight),
                    )
                }
            },
    ) {
        Box(
            modifier = Modifier
                .onSizeChanged { pinnedOverlayHeightPx.intValue = it.height }
                .padding(top = 2.dp, bottom = 6.dp),
        ) {
            TransactionsFilterTabs(
                filterState = filterState,
                transactionsState = transactionsState,
                sheetState = sheetState,
            )
        }
        pinnedDay?.let { day ->
            DayHeaderRow(
                label = formatDayHeaderLabel(day.date, today),
                spendsPaise = day.spendsPaise,
                inflowPaise = day.inflowPaise,
                amountsHidden = amountsHidden,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ListRowInsetDp.dp),
            )
        }
        pinnedWeek?.let { week ->
            WeekHeaderRow(
                week = week,
                amountsHidden = amountsHidden,
                currentYear = today.year,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ListRowInsetDp.dp),
            )
        }
    }
}

@Composable
private fun BoxScope.TransactionsFloatingControls(
    transactionsState: TransactionsScreenState,
    sheetState: TransactionsSheetState,
    scope: CoroutineScope,
) {
    val listState = transactionsState.listState
    val showScrollShortcut by remember {
        derivedStateOf { shouldShowScrollShortcut(listState.firstVisibleItemIndex) }
    }
    ScrollToTopButton(
        visible = showScrollShortcut,
        onClick = { scope.launch { listState.animateScrollToItem(0) } },
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .navigationBarsPadding()
            .padding(end = 20.dp, bottom = 84.dp),
    )

    TrackAddFab(
        onClick = {
            sheetState.editingManual = null
            sheetState.showAddTransaction = true
        },
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .navigationBarsPadding()
            .padding(16.dp),
    )
}

private fun applyTypeFilterChoice(
    transactionsState: TransactionsScreenState,
    filter: TxFilter,
) {
    transactionsState.selectedTypeFilter = filter
    val nextSort = sortAfterTypeFilterChoice(transactionsState.sort, filter)
    if (transactionsState.sort != nextSort) transactionsState.sort = nextSort
}

private fun applyTransactionSortChoice(
    transactionsState: TransactionsScreenState,
    scope: CoroutineScope,
    next: TransactionSort,
) {
    val nextType = typeFilterAfterSortChoice(transactionsState.selectedTypeFilter, next)
    if (transactionsState.selectedTypeFilter != nextType) {
        transactionsState.selectedTypeFilter = nextType
    }
    if (transactionsState.sort != next) {
        transactionsState.sort = next
        scope.launch { transactionsState.listState.scrollToItem(0) }
    }
}

private fun updateAccountSelectionForCycles(
    filterState: LedgerFilterState,
    next: Set<AccountFilterOption>,
    cardBalances: List<AccountBalanceSummary>,
) {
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

@Composable
private fun TransactionsSheets(
    sheetState: TransactionsSheetState,
    scope: CoroutineScope,
    ledgerData: TransactionsScreenLedger,
    filterState: LedgerFilterState,
    transactionsState: TransactionsScreenState,
    transactions: List<TransactionEntity>,
    learnedCategories: Map<String, String>,
    amountsHidden: Boolean,
    hasBusinessSetup: Boolean,
    incomeSources: List<IncomeSourceEntity>,
    splitLinks: SplitTransactionLinks,
    splitDetailCopies: Map<Long, SplitTransactionDetailCopy>,
    callbacks: TransactionsCallbacks,
) {
    if (sheetState.showAddTransaction) {
        AddTransactionSheetHost(
            sheetState = sheetState,
            scope = scope,
            transactions = transactions,
            accountOptions = ledgerData.ledger.accountOptions,
            learnedCategories = learnedCategories,
            filterState = filterState,
            transactionsState = transactionsState,
            callbacks = callbacks,
        )
    }

    if (sheetState.showSortSheet) {
        SortSheetHost(
            sheetState = sheetState,
            transactionsState = transactionsState,
            scope = scope,
        )
    }

    if (sheetState.showFilterSheet) {
        FilterSheetHost(
            sheetState = sheetState,
            ledgerData = ledgerData,
            filterState = filterState,
            transactionsState = transactionsState,
        )
    }

    sheetState.inspectedCardCycle?.let { selectedCard ->
        CardCycleSheetHost(
            selectedCard = selectedCard,
            sheetState = sheetState,
            ledgerData = ledgerData,
            filterState = filterState,
            amountsHidden = amountsHidden,
            scope = scope,
            callbacks = callbacks,
        )
    }

    if (sheetState.showCustomDateDialog) {
        CustomDateDialogHost(sheetState = sheetState, filterState = filterState)
    }

    InspectedTransactionPagerHost(
        sheetState = sheetState,
        scope = scope,
        ledgerData = ledgerData,
        transactionsState = transactionsState,
        transactions = transactions,
        incomeSources = incomeSources,
        amountsHidden = amountsHidden,
        splitLinks = splitLinks,
        splitDetailCopies = splitDetailCopies,
        callbacks = callbacks,
    )

    sheetState.pendingSimilarUpdate?.let { pending ->
        SimilarTransactionsSheetHost(pending = pending, sheetState = sheetState, scope = scope)
    }

    sheetState.pendingDelete?.let { tx ->
        DeleteTransactionDialogHost(
            tx = tx,
            sheetState = sheetState,
            transactionsState = transactionsState,
            scope = scope,
            callbacks = callbacks,
        )
    }

    if (sheetState.showSpendsInfo) {
        SpendsInfoSheetHost(sheetState = sheetState, ledgerData = ledgerData, amountsHidden = amountsHidden)
    }

    sheetState.inspectedSummaryKind?.let { kind ->
        SummarySourceSheetHost(
            kind = kind,
            sheetState = sheetState,
            ledgerData = ledgerData,
            transactionsState = transactionsState,
            amountsHidden = amountsHidden,
            hasBusinessSetup = hasBusinessSetup,
        )
    }
}

@Composable
private fun AddTransactionSheetHost(
    sheetState: TransactionsSheetState,
    scope: CoroutineScope,
    transactions: List<TransactionEntity>,
    accountOptions: List<AccountFilterOption>,
    learnedCategories: Map<String, String>,
    filterState: LedgerFilterState,
    transactionsState: TransactionsScreenState,
    callbacks: TransactionsCallbacks,
) {
    val editing = sheetState.editingManual
    ManualTransactionSheet(
        initial = editing,
        accountOptions = accountOptions,
        learnedCategories = learnedCategories,
        onFindDuplicates = { draft ->
            findManualDuplicates(
                draft = draft,
                transactions = transactions,
                excludeId = editing?.id,
            )
        },
        onDismiss = {
            sheetState.showAddTransaction = false
            sheetState.editingManual = null
        },
        onSave = { draft ->
            scope.launch {
                if (editing != null) {
                    callbacks.onUpdateManualTransaction(editing.id, draft)
                } else {
                    callbacks.onAddManualTransaction(draft)
                }
                filterState.selectedMonth = YearMonth.from(draft.date)
                filterState.showAllMonths = false
                filterState.dateFilter = DateFilter.None
                transactionsState.selectedCategory = null
                transactionsState.selectedTypeFilter = TxFilter.ALL
                transactionsState.sort = TransactionSort.NEWEST_FIRST
                sheetState.showAddTransaction = false
                sheetState.editingManual = null
            }
        },
    )
}

@Composable
private fun SortSheetHost(
    sheetState: TransactionsSheetState,
    transactionsState: TransactionsScreenState,
    scope: CoroutineScope,
) {
    TransactionSortSheet(
        selected = transactionsState.sort,
        onSelect = { next ->
            sheetState.showSortSheet = false
            applyTransactionSortChoice(transactionsState, scope, next)
        },
        onDismiss = { sheetState.showSortSheet = false },
    )
}

@Composable
private fun FilterSheetHost(
    sheetState: TransactionsSheetState,
    ledgerData: TransactionsScreenLedger,
    filterState: LedgerFilterState,
    transactionsState: TransactionsScreenState,
) {
    DateAndAccountFilterSheet(
        dateFilter = filterState.dateFilter,
        accountOptions = ledgerData.ledger.accountOptions,
        selectedAccounts = filterState.selectedAccounts,
        cardBalances = ledgerData.ledger.cardBalances,
        onSelectDateFilter = { filterState.dateFilter = it },
        onOpenCustomDateRange = {
            sheetState.showFilterSheet = false
            sheetState.showCustomDateDialog = true
        },
        onToggleAccount = { option ->
            updateAccountSelectionForCycles(
                filterState,
                if (option in filterState.selectedAccounts) {
                    filterState.selectedAccounts - option
                } else {
                    filterState.selectedAccounts + option
                },
                ledgerData.ledger.cardBalances,
            )
        },
        onEditCardCycle = { card ->
            sheetState.showFilterSheet = false
            sheetState.inspectedCardCycle = card
        },
        onClearAll = {
            updateAccountSelectionForCycles(filterState, emptySet(), ledgerData.ledger.cardBalances)
            filterState.dateFilter = DateFilter.None
            transactionsState.selectedCategory = null
            transactionsState.selectedTypeFilter = TxFilter.ALL
        },
        onDismiss = { sheetState.showFilterSheet = false },
    )
}

@Composable
private fun CardCycleSheetHost(
    selectedCard: AccountBalanceSummary,
    sheetState: TransactionsSheetState,
    ledgerData: TransactionsScreenLedger,
    filterState: LedgerFilterState,
    amountsHidden: Boolean,
    scope: CoroutineScope,
    callbacks: TransactionsCallbacks,
) {
    val card = resolveLiveCardBalance(selectedCard, ledgerData.ledger.cardBalances)
    CardCycleConfigSheet(
        card = card,
        amountsHidden = amountsHidden,
        onSaveConfig = { updated ->
            callbacks.onUpdateCardBillingConfig(cardCycleConfigKey(card.entry, card.pan), updated)
        },
        onFilterToCycle = { window ->
            val cardOpt = findCardFilterOption(ledgerData.ledger.accountOptions, card)
            updateAccountSelectionForCycles(filterState, setOf(cardOpt), ledgerData.ledger.cardBalances)
            filterState.dateFilter = DateFilter.Custom(window.startMs, window.endInclusiveMs)
        },
        onMarkBillPaid = { dueDate ->
            scope.launch { markCardCycleBillPaid(Graph.db.dao(), card, dueDate) }
        },
        onUndoBillPaid = { dueDate ->
            scope.launch { undoCardCycleBillPaid(Graph.db.dao(), card, dueDate) }
        },
        onDismiss = { sheetState.inspectedCardCycle = null },
    )
}

@Composable
private fun CustomDateDialogHost(
    sheetState: TransactionsSheetState,
    filterState: LedgerFilterState,
) {
    CustomDateRangeDialog(
        onDismiss = { sheetState.showCustomDateDialog = false },
        onConfirm = { startMs, endMs ->
            sheetState.showCustomDateDialog = false
            filterState.dateFilter = DateFilter.Custom(startMs, endMs)
        },
    )
}

@Composable
private fun InspectedTransactionPagerHost(
    sheetState: TransactionsSheetState,
    scope: CoroutineScope,
    ledgerData: TransactionsScreenLedger,
    transactionsState: TransactionsScreenState,
    transactions: List<TransactionEntity>,
    incomeSources: List<IncomeSourceEntity>,
    amountsHidden: Boolean,
    splitLinks: SplitTransactionLinks,
    splitDetailCopies: Map<Long, SplitTransactionDetailCopy>,
    callbacks: TransactionsCallbacks,
) {
    val inspectedTxId = transactionsState.inspectedTxId
    val inspectedTx = inspectedTxId?.let { ledgerData.ledger.transactionsById[it] }
    if (inspectedTx != null) {
        val swipeList = if (ledgerData.visibleTransactions.any { it.id == inspectedTx.id }) {
            ledgerData.visibleTransactions
        } else {
            listOf(inspectedTx)
        }
        val initialIndex = swipeList.indexOfFirst { it.id == inspectedTx.id }.coerceAtLeast(0)
        TrackBottomSheet(
            onDismiss = { transactionsState.inspectedTxId = null },
            heightFraction = 0.66f,
        ) {
            val incomeGreen = TrackColors.IncomeGreen
            val textPrimary = TrackColors.TextPrimary
            val pagerState = rememberPagerState(initialPage = initialIndex) { swipeList.size.coerceAtLeast(1) }
            LaunchedEffect(inspectedTx.id) {
                val page = swipeList.indexOfFirst { it.id == inspectedTx.id }.coerceAtLeast(0)
                if (pagerState.currentPage != page) pagerState.scrollToPage(page)
            }
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) { page ->
                val tx = swipeList.getOrNull(page) ?: inspectedTx
                val parentTx = tx.linkedTxnId?.let { ledgerData.ledger.transactionsById[it] }
                val childTxs = ledgerData.ledger.linkedChildrenByParentId[tx.id].orEmpty()
                val merchantKey = Categories.merchantKey(tx.pos)
                val incomeSource = remember(incomeSources, merchantKey) {
                    merchantKey?.let { key -> incomeSources.firstOrNull { it.payerKey == key } }
                }
                val regularIncomeCredit = tx.id in ledgerData.regularIncomeEligibleIds
                val incomeCandidate = ledgerData.currentIncomeCandidate?.takeIf {
                    regularIncomeCredit && it.payerKey == merchantKey
                }
                TransactionDetailSheet(
                    tx = tx,
                    linkedParent = parentTx,
                    linkedChildren = childTxs,
                    regularIncomeLabel = if (regularIncomeCredit) incomeSource?.label else null,
                    regularIncomeCandidate = incomeCandidate,
                    regularIncomeAmountsHidden = amountsHidden,
                    onApplyRegularIncomeLabel = if (
                        merchantKey != null && (incomeSource?.label != null || incomeCandidate != null)
                    ) {
                        { label ->
                            val name = incomeSource?.let { regularIncomeDisplayName(it.displayName) }
                                ?: incomeCandidate?.let(::regularIncomeDisplayName)
                                ?: regularIncomeDisplayName(tx.pos.orEmpty()).ifEmpty { merchantKey }
                            callbacks.onApplyIncomeSourceLabel(merchantKey, name, label)
                        }
                    } else {
                        null
                    },
                    onSetCategory = { category ->
                        val plan = planCategoryChange(tx, transactions, category)
                        scope.launch {
                            callbacks.onSetCategoryBatch(listOf(tx.id), category)
                            val incomeFlag = when (category) {
                                Categories.INCOME, Categories.SALARY -> true
                                Categories.CREDITS -> false
                                else -> null
                            }
                            if (incomeFlag != null) callbacks.onToggleIncomeBatch(listOf(tx.id), incomeFlag)
                            plan.learning?.let { learn ->
                                callbacks.onLearnMerchantBehavior(
                                    learn.merchantKey,
                                    learn.category,
                                    learn.incomeDefault,
                                    learn.excludeExpenseDefault,
                                )
                            }
                            if (plan.similar.isNotEmpty()) {
                                sheetState.pendingSimilarUpdate = PendingSimilarUpdate(
                                    title = "Change earlier ones too?",
                                    subtitle = "New payments with this name will follow your choice. Pick any earlier ones to change.",
                                    amountColor = textPrimary,
                                    candidates = plan.similar,
                                    onApply = { ids ->
                                        callbacks.onSetCategoryBatch(ids, category)
                                        if (incomeFlag != null) callbacks.onToggleIncomeBatch(ids, incomeFlag)
                                    },
                                )
                            }
                        }
                    },
                    onToggleIncome = { newValue ->
                        val plan = planIncomeChange(tx, transactions, newValue)
                        scope.launch {
                            callbacks.onToggleIncomeBatch(listOf(tx.id), newValue)
                            plan.learning?.let { learn ->
                                callbacks.onLearnMerchantBehavior(
                                    learn.merchantKey,
                                    learn.category,
                                    learn.incomeDefault,
                                    learn.excludeExpenseDefault,
                                )
                            }
                            if (plan.similar.isNotEmpty()) {
                                sheetState.pendingSimilarUpdate = PendingSimilarUpdate(
                                    title = if (newValue) "Mark earlier ones as Income too?" else "Remove earlier ones from Income too?",
                                    subtitle = "New payments with this name will follow your choice. Pick any earlier ones to change.",
                                    amountColor = incomeGreen,
                                    candidates = plan.similar,
                                    onApply = { ids ->
                                        callbacks.onToggleIncomeBatch(ids, newValue)
                                    },
                                )
                            }
                        }
                    },
                    onToggleExcludeFromExpense = { excluded ->
                        val plan = planExcludeChange(tx, transactions, excluded)
                        scope.launch {
                            callbacks.onToggleExcludeFromExpenseBatch(listOf(tx.id), excluded)
                            plan.learning?.let { learn ->
                                callbacks.onLearnMerchantBehavior(
                                    learn.merchantKey,
                                    learn.category,
                                    learn.incomeDefault,
                                    learn.excludeExpenseDefault,
                                )
                            }
                            if (plan.similar.isNotEmpty()) {
                                sheetState.pendingSimilarUpdate = PendingSimilarUpdate(
                                    title = if (excluded) "Leave earlier ones out of Spends too?" else "Count earlier ones in Spends too?",
                                    subtitle = "New payments with this name will follow your choice. Pick any earlier ones to change.",
                                    amountColor = textPrimary,
                                    candidates = plan.similar,
                                    onApply = { ids ->
                                        callbacks.onToggleExcludeFromExpenseBatch(ids, excluded)
                                    },
                                )
                            }
                        }
                    },
                    onUnlink = { ids ->
                        scope.launch { callbacks.onUnlinkPair(ids) }
                    },
                    onSplit = if (
                        splitLinks.byTransactionId[tx.id] == null &&
                        (isMoneyOutForSplit(tx) || isMoneyInForSplit(tx))
                    ) {
                        callbacks.onSplitTransaction?.let { split -> { split(tx.id) } }
                    } else {
                        null
                    },
                    onOpenLinked = { linkedId -> transactionsState.inspectedTxId = linkedId },
                    linkedSplitCopy = splitLinks.byTransactionId[tx.id]?.let { splitDetailCopies[tx.id] },
                    onOpenLinkedSplit = splitLinks.byTransactionId[tx.id]
                        ?.let { link -> callbacks.onOpenSplitLink?.let { open -> { open(link) } } },
                    excludedReason = splitLinks.byTransactionId[tx.id]?.let { splitDetailCopies[tx.id]?.excludedNote },
                    onUndoPassThrough = if (
                        tx.linkKind == LinkKinds.PASS_THROUGH ||
                        childTxs.any { it.linkKind == LinkKinds.PASS_THROUGH }
                    ) {
                        val outflowId = if (tx.linkKind == LinkKinds.PASS_THROUGH) tx.linkedTxnId ?: tx.id else tx.id
                        { scope.launch { callbacks.onUndoPassThrough(outflowId) } }
                    } else {
                        null
                    },
                    onSaveNote = { note ->
                        scope.launch { callbacks.onUpdateTransactionNote(tx.id, note) }
                    },
                    onDonate = { callbacks.onDonateTransaction(tx) },
                    onEditManual = {
                        transactionsState.inspectedTxId = null
                        sheetState.editingManual = tx
                        sheetState.showAddTransaction = true
                    },
                    onDeleteManual = { sheetState.pendingDelete = tx },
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
}

@Composable
private fun SimilarTransactionsSheetHost(
    pending: PendingSimilarUpdate,
    sheetState: TransactionsSheetState,
    scope: CoroutineScope,
) {
    SimilarTransactionsSheet(
        title = pending.title,
        subtitle = pending.subtitle,
        candidates = pending.candidates,
        amountColor = pending.amountColor,
        onConfirm = { selectedIds ->
            sheetState.pendingSimilarUpdate = null
            if (selectedIds.isNotEmpty()) {
                scope.launch { pending.onApply(selectedIds) }
            }
        },
        onDismiss = { sheetState.pendingSimilarUpdate = null },
    )
}

@Composable
private fun DeleteTransactionDialogHost(
    tx: TransactionEntity,
    sheetState: TransactionsSheetState,
    transactionsState: TransactionsScreenState,
    scope: CoroutineScope,
    callbacks: TransactionsCallbacks,
) {
    AlertDialog(
        onDismissRequest = { sheetState.pendingDelete = null },
        title = { Text("Delete this transaction?") },
        text = { Text("This removes the transaction you added by hand from track. It cannot be undone.") },
        confirmButton = {
            TrackTextButton(
                onClick = {
                    sheetState.pendingDelete = null
                    transactionsState.inspectedTxId = null
                    scope.launch { callbacks.onDeleteManualTransaction(tx.id) }
                },
            ) {
                Text("Delete", color = TrackColors.ErrorRed)
            }
        },
        dismissButton = {
            TrackTextButton(onClick = { sheetState.pendingDelete = null }) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun SpendsInfoSheetHost(
    sheetState: TransactionsSheetState,
    ledgerData: TransactionsScreenLedger,
    amountsHidden: Boolean,
) {
    SpendsFormulaInfoSheet(
        periodLabel = ledgerData.periodLabel,
        breakdown = ledgerData.ledger.summaryBreakdown,
        amountsHidden = amountsHidden,
        onInspectKind = { kind ->
            sheetState.showSpendsInfo = false
            sheetState.inspectedSummaryKind = kind
        },
        onDismiss = { sheetState.showSpendsInfo = false },
    )
}

@Composable
private fun SummarySourceSheetHost(
    kind: SummarySourceKind,
    sheetState: TransactionsSheetState,
    ledgerData: TransactionsScreenLedger,
    transactionsState: TransactionsScreenState,
    amountsHidden: Boolean,
    hasBusinessSetup: Boolean,
) {
    SummarySourceSheet(
        kind = kind,
        periodLabel = ledgerData.periodLabel,
        items = summarySourceItems(ledgerData.ledger.summaryBreakdown, kind),
        linkedChildrenByParentId = ledgerData.ledger.linkedChildrenByParentId,
        amountsHidden = amountsHidden,
        showBusinessTags = hasBusinessSetup,
        businessTxnIds = ledgerData.businessTxnIds,
        onOpenTransaction = { tx ->
            sheetState.inspectedSummaryKind = null
            transactionsState.inspectedTxId = tx.id
        },
        onOpenInTransactions = { filter ->
            sheetState.inspectedSummaryKind = null
            applyTypeFilterChoice(transactionsState, filter)
        },
        onDismiss = { sheetState.inspectedSummaryKind = null },
    )
}

@Composable
private fun TopHeader(
    searchVisible: Boolean,
    searchOpen: Boolean,
    searchFocused: Boolean,
    searchFocusRequester: FocusRequester,
    onSearchFocusChange: (Boolean) -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    onToggleSearch: () -> Unit,
    amountsHidden: Boolean,
    onToggleAmountsHidden: () -> Unit,
    onBack: (() -> Unit)?,
) {
    val searchExpanded = searchVisible && searchFocused
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null && !searchExpanded) {
            HeaderIconButton(
                icon = TrackIcons.Back,
                contentDescription = "Back",
                active = false,
                onClick = onBack,
            )
            Spacer(Modifier.width(4.dp))
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .padding(end = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            // The title stays composed so this slot keeps one height; only one half is visible at a time.
            HeaderTitle(
                title = "Transactions",
                visible = !searchVisible,
            )
            HeaderSearchOverlay(
                visible = searchVisible,
                query = query,
                onQueryChange = onQueryChange,
                onFocusChange = onSearchFocusChange,
                focusRequester = searchFocusRequester,
                showDismiss = searchOpen && query.isEmpty(),
                onDismissSearch = onToggleSearch,
                modifier = Modifier.matchParentSize(),
            )
        }

        AnimatedVisibility(
            visible = !searchExpanded,
            enter = expandHorizontally(tween(200), expandFrom = Alignment.End) + fadeIn(tween(200)),
            exit = shrinkHorizontally(tween(200), shrinkTowards = Alignment.End) + fadeOut(tween(150)),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!searchVisible) {
                    HeaderIconButton(
                        icon = TrackIcons.Search,
                        contentDescription = "Search",
                        active = query.isNotEmpty(),
                        onClick = onToggleSearch,
                    )
                }
                HeaderIconButton(
                    icon = if (amountsHidden) TrackIcons.EyeOff else TrackIcons.Eye,
                    contentDescription = if (amountsHidden) "Show amounts" else "Hide amounts",
                    active = amountsHidden,
                    onClick = onToggleAmountsHidden,
                )
            }
        }
    }
}

/** One leg of the title/search swap; the outgoing half finishes before the incoming half starts. */
private const val HeaderSwapFadeMillis = 120

@Composable
private fun HeaderTitle(
    title: String,
    visible: Boolean,
) {
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(
            durationMillis = HeaderSwapFadeMillis,
            delayMillis = if (visible) HeaderSwapFadeMillis else 0,
        ),
        label = "header-title-alpha",
    )
    Box(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .alpha(alpha)
            .then(if (visible) Modifier else Modifier.clearAndSetSemantics {}),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp),
            fontWeight = FontWeight.Medium,
            color = TrackColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HeaderSearchOverlay(
    visible: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    focusRequester: FocusRequester,
    showDismiss: Boolean,
    onDismissSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(HeaderSwapFadeMillis, delayMillis = HeaderSwapFadeMillis)),
            exit = fadeOut(tween(HeaderSwapFadeMillis)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.CenterStart,
            ) {
                InlineSearchBar(
                    value = query,
                    onValueChange = onQueryChange,
                    onFocusChange = onFocusChange,
                    focusRequester = focusRequester,
                    showDismiss = showDismiss,
                    onDismissSearch = onDismissSearch,
                    enabled = visible,
                )
            }
        }
    }
}

@Composable
private fun InlineSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    focusRequester: FocusRequester,
    showDismiss: Boolean,
    onDismissSearch: () -> Unit,
    enabled: Boolean,
) {
    val focusManager = LocalFocusManager.current
    Surface(
        color = TrackColors.Surface,
        shape = ControlShape,
        border = BorderStroke(1.dp, if (value.isNotEmpty()) TrackColors.Accent else TrackColors.Divider),
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = TrackIcons.Search,
                contentDescription = null,
                tint = TrackColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = TrackColors.TextPrimary),
                cursorBrush = SolidColor(TrackColors.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .onFocusChanged { onFocusChange(it.isFocused) },
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) {
                            Text(
                                text = "Search by name or message",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TrackColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                },
            )
            if ((value.isNotEmpty() || showDismiss) && enabled) {
                Icon(
                    imageVector = TrackIcons.Close,
                    contentDescription = if (value.isNotEmpty()) "Clear search" else "Close search",
                    tint = TrackColors.TextSecondary,
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .clickable {
                            if (value.isNotEmpty()) onValueChange("") else onDismissSearch()
                        }
                        .padding(4.dp),
                )
            }
        }
    }
}

@Composable
private fun HeaderIconButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
) = TrackIconButton(icon, contentDescription, active, onClick)

/** 24dp row + 8dp vertical padding = one 40dp header block, with or without Edit. */
private val accountTileTitleMinHeight = 24.dp

@Composable
internal fun AccountBalanceStrip(
    balances: List<AccountBalanceSummary>,
    bankFilterByEntry: Map<Pair<String, String?>, AccountFilterOption.BankAccount>,
    selectedAccounts: Set<AccountFilterOption>,
    scrollState: LazyListState,
    amountsHidden: Boolean,
    onToggleAccount: (AccountFilterOption) -> Unit,
    onEditCardCycle: (AccountBalanceSummary) -> Unit,
) {
    val fadeColor = TrackColors.Background
    val leftFade by animateFloatAsState(
        targetValue = if (scrollState.canScrollBackward) 1f else 0f,
        animationSpec = tween(ScrollFadeMillis),
        label = "account-left-fade",
    )
    val rightFade by animateFloatAsState(
        targetValue = if (scrollState.canScrollForward) 1f else 0f,
        animationSpec = tween(ScrollFadeMillis),
        label = "account-right-fade",
    )
    LazyRow(
        state = scrollState,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .drawWithContent {
                drawContent()
                drawEdgeFades(
                    left = scrollState.canScrollBackward,
                    right = scrollState.canScrollForward,
                    color = fadeColor,
                    fadeWidth = 32.dp.toPx(),
                    leftAlpha = leftFade,
                    rightAlpha = rightFade,
                )
            },
    ) {
        items(balances, key = { "${it.entry}-${it.isCard}-${it.pan.orEmpty()}" }) { bal ->
            val option: AccountFilterOption = if (bal.isCard) {
                AccountFilterOption.CreditCard(entry = bal.entry, pan = bal.pan)
            } else {
                bankFilterByEntry[bal.entry to bal.pan] ?: AccountFilterOption.BankAccount(
                    entry = bal.entry,
                    pan = bal.pan,
                    singleBankForEntry = true,
                )
            }
            val selected = option in selectedAccounts ||
                AccountFilterOption.Source(bal.entry) in selectedAccounts
            Surface(
                color = if (selected) TrackColors.AccentSoft else TrackColors.Surface,
                shape = CardShape,
                border = BorderStroke(1.dp, if (selected) TrackColors.Accent else TrackColors.Divider),
                modifier = Modifier
                    .widthIn(min = 148.dp)
                    .clip(CardShape)
                    .clickable { onToggleAccount(option) },
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                    Row(
                        modifier = Modifier.heightIn(min = accountTileTitleMinHeight),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = option.label(),
                            style = MaterialTheme.typography.labelMedium,
                            color = TrackColors.TextSecondary,
                        )
                        if (bal.isCard) {
                            Text(
                                text = "Edit",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = TrackColors.TextPrimary,
                                modifier = Modifier
                                    .heightIn(min = accountTileTitleMinHeight)
                                    .clip(ChipShape)
                                    .clickable { onEditCardCycle(bal) }
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                            )
                        }
                    }
                    AnimatedAmountText(
                        text = if (amountsHidden) "••••" else formatInrPaise(bal.amountPaise),
                        style = TabularAmountStyle.copy(fontSize = 17.sp),
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                    )
                    val summary = bal.cycleSummary
                    val subtitleColor = when {
                        summary?.let { it.isCurrentOpenCycle && it.previousBillRemainingPaise > 0L } == true ->
                            TrackColors.WarningAmber
                        summary?.let { it.previousBillSettled || it.targetBillSettled || it.targetCyclePaidPaise > 0L } == true ->
                            TrackColors.IncomeGreen
                        else -> TrackColors.TextSecondary
                    }
                    val subtitleText = if (summary != null &&
                        !summary.isCurrentOpenCycle &&
                        summary.targetCyclePaidPaise > 0L &&
                        !amountsHidden &&
                        kotlin.math.abs(summary.targetCyclePaidPaise - summary.currentCycleSpendsPaise) >= 100L
                    ) {
                        "${formatCardCycleRange(summary.window)} • Paid ${formatInrPaise(summary.targetCyclePaidPaise)}"
                    } else {
                        bal.subtitle
                    }
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = subtitleColor,
                    )
                }
            }
        }
        item(key = "account-strip-end") {
            Spacer(Modifier.width(16.dp))
        }
    }
}

private fun topListFadeBrush(
    color: Color,
    alpha: Float,
    startY: Float,
    endY: Float,
): Brush = Brush.verticalGradient(
    0f to color.copy(alpha = alpha),
    1f to Color.Transparent,
    startY = startY,
    endY = endY,
)

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawEdgeFades(
    left: Boolean,
    right: Boolean,
    color: Color,
    fadeWidth: Float,
    solidInset: Float = 0f,
    leftAlpha: Float = 1f,
    rightAlpha: Float = 1f,
) {
    val solidStop = (solidInset / fadeWidth).coerceIn(0f, 1f)
    if (left && leftAlpha > 0.001f) {
        val edgeColor = color.copy(alpha = color.alpha * leftAlpha)
        val stops = if (solidStop > 0f) {
            arrayOf(0f to edgeColor, solidStop to edgeColor, 1f to Color.Transparent)
        } else {
            arrayOf(0f to edgeColor, 1f to Color.Transparent)
        }
        drawRect(
            brush = Brush.horizontalGradient(
                *stops,
                startX = 0f,
                endX = fadeWidth,
            ),
            topLeft = Offset(0f, 0f),
            size = Size(fadeWidth, size.height),
        )
    }
    if (right && rightAlpha > 0.001f) {
        val edgeColor = color.copy(alpha = color.alpha * rightAlpha)
        val solidStart = 1f - solidStop
        val stops = if (solidStop > 0f) {
            arrayOf(0f to Color.Transparent, solidStart to edgeColor, 1f to edgeColor)
        } else {
            arrayOf(0f to Color.Transparent, 1f to edgeColor)
        }
        drawRect(
            brush = Brush.horizontalGradient(
                *stops,
                startX = size.width - fadeWidth,
                endX = size.width,
            ),
            topLeft = Offset(size.width - fadeWidth, 0f),
            size = Size(fadeWidth, size.height),
        )
    }
}

internal fun cardCycleWindowFor(
    option: AccountFilterOption,
    cardBalances: List<AccountBalanceSummary>,
): CardCycleWindow? {
    if (option !is AccountFilterOption.CreditCard) return null
    val card = cardBalances.firstOrNull {
        it.entry == option.entry && (option.pan == null || it.pan == option.pan)
    } ?: cardBalances.singleOrNull { it.entry == option.entry }
    return card?.cycleSummary?.window
}

@Composable
internal fun ActiveFilterPills(
    dateFilter: DateFilter,
    selectedAccounts: Set<AccountFilterOption>,
    selectedCategory: String?,
    cardBalances: List<AccountBalanceSummary>,
    onClearDate: () -> Unit,
    onToggleCardCycleFilter: (CardCycleWindow) -> Unit,
    onEditCardCycle: (AccountBalanceSummary) -> Unit,
    onRemoveAccount: (AccountFilterOption) -> Unit,
    onClearCategory: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        dateFilterLabel(dateFilter)?.let { label ->
            ActiveFilterChip(label = label, selected = true, onClick = onClearDate)
        }
        selectedCategory?.let { category ->
            ActiveFilterChip(label = category, selected = true, onClick = onClearCategory)
        }
        for (account in selectedAccounts) {
            ActiveFilterChip(label = account.label(), selected = true, onClick = { onRemoveAccount(account) })
            if (account is AccountFilterOption.CreditCard) {
                val card = cardBalances.firstOrNull {
                    it.entry == account.entry && (account.pan == null || it.pan == account.pan)
                }
                val window = card?.cycleSummary?.window
                if (card != null && window != null) {
                    val cycleActive = dateFilter == DateFilter.Custom(window.startMs, window.endInclusiveMs)
                    if (!cycleActive) {
                        ActiveFilterChip(
                            label = "Cycle ${formatCardCycleRange(window)}",
                            selected = false,
                            onClick = { onToggleCardCycleFilter(window) },
                        )
                    }
                    ActiveFilterChip(
                        label = "Edit cycle",
                        selected = false,
                        onClick = { onEditCardCycle(card) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label)
                if (selected) {
                    Icon(
                        imageVector = TrackIcons.Close,
                        contentDescription = "Remove filter",
                        tint = TrackColors.TextSecondary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        },
    )
}

@Composable
internal fun NeedsReviewPromptBanner(
    count: Int,
    onClick: () -> Unit,
) {
    Surface(
        color = TrackColors.Surface,
        shape = CardShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = countWords(count, "new message needs review", "new messages need review"),
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Review",
                    style = MaterialTheme.typography.labelLarge,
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

@Composable
internal fun EnableSmsHomeCard(
    permissionDenied: Boolean,
    onEnable: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
        shape = CardShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Enable SMS tracking",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Text(
                text = if (permissionDenied) {
                    "Android blocked SMS as restricted. Open app settings to allow restricted settings (in ⋮ or App info) and enable SMS."
                } else {
                    "Grant SMS access to track expenses automatically on your device. " +
                        "If Android blocks it for a sideloaded APK, tap Open app settings to allow restricted settings and enable SMS."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (permissionDenied) TrackColors.WarningAmber else TrackColors.TextSecondary,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (permissionDenied) {
                    Button(shape = ControlShape, onClick = onOpenSettings) {
                        Text("Open app settings")
                    }
                    TrackOutlinedButton(onClick = onEnable) {
                        Text("Try again")
                    }
                } else {
                    Button(shape = ControlShape, onClick = onEnable) {
                        Text("Enable")
                    }
                    TrackOutlinedButton(onClick = onOpenSettings) {
                        Text("Open app settings")
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthSummaryCard(
    periodLabel: String,
    summary: MonthSummary,
    amountsHidden: Boolean,
    onShowFormulaInfo: () -> Unit,
    onSelectSummarySource: (SummarySourceKind) -> Unit,
) {
    val amountText: (Long) -> String = { paise ->
        if (amountsHidden) "••••" else formatInrPaise(paise)
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
        shape = CardShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = periodLabel,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(ControlShape)
                        .clickable(onClick = onShowFormulaInfo),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = TrackIcons.Info,
                        contentDescription = "How totals are calculated",
                        tint = TrackColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Spends",
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                    )
                    AnimatedAmountText(
                        text = amountText(summary.spendsPaise),
                        style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = TrackColors.TextPrimary,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Income",
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                    )
                    AnimatedAmountText(
                        text = amountText(summary.incomePaise),
                        style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = TrackColors.IncomeGreen,
                    )
                }
            }
            if (summary.creditsPaise > 0L || summary.savedByLinksPaise > 0L || summary.transfersPaise > 0L || summary.billCount > 0) {
                Spacer(Modifier.height(12.dp))
                SummaryNotesPillRow(
                    summary = summary,
                    amountsHidden = amountsHidden,
                    onSelectKind = onSelectSummarySource,
                )
            }
        }
    }
}

@Composable
private fun FilterTabRow(
    selected: TxFilter,
    onSelect: (TxFilter) -> Unit,
    activeFilterCount: Int,
    onOpenFilters: () -> Unit,
    sort: TransactionSort,
    onOpenSort: () -> Unit,
    scrollState: ScrollState,
    drawOnUntilMs: Long = 0L,
) {
    val fadeColor = TrackColors.Background
    val accent = TrackColors.Accent
    val leftFade by animateFloatAsState(
        targetValue = if (scrollState.canScrollBackward) 1f else 0f,
        animationSpec = tween(ScrollFadeMillis),
        label = "chips-left-fade",
    )
    val rightFade by animateFloatAsState(
        targetValue = if (scrollState.canScrollForward) 1f else 0f,
        animationSpec = tween(ScrollFadeMillis),
        label = "chips-right-fade",
    )
    val filterActive = activeFilterCount > 0
    val sortActive = sort != TransactionSort.NEWEST_FIRST
    val indicator = rememberUnderlineIndicatorState(selected, drawOnUntilMs)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .drawWithContent {
                drawContent()
                drawEdgeFades(
                    left = scrollState.canScrollBackward,
                    right = scrollState.canScrollForward,
                    color = fadeColor,
                    fadeWidth = ChipEdgeFadeBandDp.dp.toPx(),
                    solidInset = ChipRowInsetDp.dp.toPx(),
                    leftAlpha = leftFade,
                    rightAlpha = rightFade,
                )
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { indicator.onOverlayPositioned(it) }
                .drawWithContent {
                    drawContent()
                    val inset = ChipRowInsetDp.dp.toPx()
                    clipRect(left = inset, top = 0f, right = size.width - inset, bottom = size.height) {
                        indicator.drawInto(this, accent, 2.dp.toPx())
                    }
                },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ChipRowInsetDp.dp)
                    .horizontalScroll(scrollState),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClick = onOpenFilters)
                        .padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = TrackIcons.Filter,
                        contentDescription = null,
                        tint = if (filterActive) TrackColors.Accent else TrackColors.TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (filterActive) "Filter · $activeFilterCount" else "Filter",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (filterActive) TrackColors.Accent else TrackColors.TextSecondary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Row(
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClick = onOpenSort)
                        .padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = TrackIcons.Sort,
                        contentDescription = null,
                        tint = if (sortActive) TrackColors.Accent else TrackColors.TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (sortActive) sort.controlLabel else "Sort",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (sortActive) TrackColors.Accent else TrackColors.TextSecondary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .width(1.dp)
                        .height(20.dp)
                        .background(TrackColors.Divider),
                )
                for (filter in TxFilter.entries) {
                    UnderlineTab(
                        label = filter.label,
                        selected = selected == filter,
                        onClick = { onSelect(filter) },
                        indicator = indicator,
                        slotKey = filter,
                    )
                }
            }
        }
    }
}

@Composable
private fun TransactionListRow(
    tx: TransactionEntity,
    shape: Shape,
    rank: Int? = null,
    suppressAmountPrefix: Boolean = false,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>>,
    passThroughGroup: PassThroughGroup?,
    transactionsById: Map<Long, TransactionEntity>,
    expandedGroupIds: Set<Long>,
    onToggleProvenance: () -> Unit,
    onInspect: (Long) -> Unit,
    isBusiness: Boolean,
    showBusinessTag: Boolean,
    amountsHidden: Boolean,
    onAnswerPassThrough: (PassThroughGroup, PassThroughAnswer) -> Unit,
) {
    val linkedChildren = linkedChildrenByParentId[tx.id].orEmpty()
    val provenanceChildren = provenanceChildrenFor(tx, linkedChildrenByParentId)
    val isExpanded = tx.id in expandedGroupIds && provenanceChildren.isNotEmpty()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ListRowInsetDp.dp),
    ) {
        TransactionRow(
            tx = tx,
            linkedChildren = linkedChildren,
            shape = shape,
            rank = rank,
            suppressAmountPrefix = suppressAmountPrefix,
            provenanceCount = provenanceChildren.size,
            isProvenanceExpanded = isExpanded,
            onToggleProvenance = onToggleProvenance,
            onClick = { onInspect(tx.id) },
            onLongClick = { onInspect(tx.id) },
            isBusiness = isBusiness,
            showBusinessTag = showBusinessTag,
            amountsHidden = amountsHidden,
        )
        passThroughGroup?.let { group ->
            PassThroughInlinePrompt(
                group = group,
                transactionsById = transactionsById,
                amountsHidden = amountsHidden,
                onAnswer = onAnswerPassThrough,
                modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            )
        }
        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(tween(180)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(150)) + fadeOut(tween(150)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, top = 4.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                provenanceChildren.forEach { child ->
                    ProvenanceChildRow(
                        child = child,
                        amountsHidden = amountsHidden,
                        onClick = { onInspect(child.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TransactionSortSheet(
    selected: TransactionSort,
    onSelect: (TransactionSort) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetDrag = LocalSheetDragState.current
    TrackBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetDragRegion(sheetDrag)
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Sort",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                if (selected != TransactionSort.NEWEST_FIRST) {
                    TrackTextButton(onClick = { onSelect(TransactionSort.NEWEST_FIRST) }) {
                        Text("Reset")
                    }
                }
            }
            SortSectionHeading("By date")
            SortSheetOption(
                option = TransactionSort.NEWEST_FIRST,
                selected = selected,
                onSelect = onSelect,
            )
            HorizontalDivider(color = TrackColors.Divider)
            SortSheetOption(
                option = TransactionSort.OLDEST_FIRST,
                selected = selected,
                onSelect = onSelect,
            )
            SortSectionHeading("By spending", modifier = Modifier.padding(top = 12.dp))
            SortSheetOption(
                option = TransactionSort.HIGHEST_SPEND,
                selected = selected,
                onSelect = onSelect,
            )
            HorizontalDivider(color = TrackColors.Divider)
            SortSheetOption(
                option = TransactionSort.LOWEST_SPEND,
                selected = selected,
                onSelect = onSelect,
            )
            HorizontalDivider(color = TrackColors.Divider)
            SortSheetOption(
                option = TransactionSort.TOP_SPENDING_WEEKS,
                selected = selected,
                onSelect = onSelect,
            )
        }
    }
}

@Composable
private fun SortSectionHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = TrackColors.TextSecondary,
        modifier = modifier.padding(vertical = 4.dp),
    )
}

@Composable
private fun SortSheetOption(
    option: TransactionSort,
    selected: TransactionSort,
    onSelect: (TransactionSort) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .selectable(
                selected = option == selected,
                role = Role.RadioButton,
                onClick = { onSelect(option) },
            )
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = option.label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (option == selected) FontWeight.Medium else FontWeight.Normal,
            color = TrackColors.TextPrimary,
        )
        if (option == selected) {
            Icon(
                imageVector = TrackIcons.Check,
                contentDescription = null,
                tint = TrackColors.Accent,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** List item key (day header or transaction row) → its day, for the pinned day header. */
internal fun dayGroupsByItemKey(dayGroups: List<TransactionDayGroup>): Map<Any, TransactionDayGroup> {
    val map = HashMap<Any, TransactionDayGroup>()
    for (day in dayGroups) {
        map["day-header-${day.date}"] = day
        for (tx in day.transactions) map[tx.smsFingerprint] = day
    }
    return map
}

/** The day of the first list item still visible below the pinned filter tabs. */
private fun pinnedDayGroup(
    layoutInfo: LazyListLayoutInfo,
    dayGroupByItemKey: Map<Any, TransactionDayGroup>,
    overlayHeightPx: Int,
): TransactionDayGroup? {
    val threshold = layoutInfo.viewportStartOffset + overlayHeightPx
    return layoutInfo.visibleItemsInfo
        .firstOrNull { it.offset + it.size > threshold && it.key in dayGroupByItemKey }
        ?.let { dayGroupByItemKey[it.key] }
}

internal fun spendingWeeksByItemKey(
    renderedWeeks: List<RenderedSpendingWeek>,
): Map<Any, SpendingWeek> {
    val map = HashMap<Any, SpendingWeek>()
    for (rendered in renderedWeeks) {
        val week = rendered.week
        map[spendingWeekHeaderKey(week.weekStart)] = week
        for (row in rendered.rows) map[row.tx.smsFingerprint] = week
    }
    return map
}

/** The spending week of the first list item still visible below the pinned filter tabs. */
private fun pinnedWeekGroup(
    layoutInfo: LazyListLayoutInfo,
    weekByItemKey: Map<Any, SpendingWeek>,
    overlayHeightPx: Int,
): SpendingWeek? {
    val threshold = layoutInfo.viewportStartOffset + overlayHeightPx
    return layoutInfo.visibleItemsInfo
        .firstOrNull { it.offset + it.size > threshold && it.key in weekByItemKey }
        ?.let { weekByItemKey[it.key] }
}

@Composable
private fun WeekHeaderRow(
    week: SpendingWeek,
    amountsHidden: Boolean,
    currentYear: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .padding(top = 12.dp, bottom = 4.dp)
            .clearAndSetSemantics {
                contentDescription = spendingWeekContentDescription(
                    rank = week.rank,
                    start = week.rangeStart,
                    end = week.rangeEnd,
                    totalPaise = week.totalPaise,
                    amountsHidden = amountsHidden,
                    currentYear = currentYear,
                )
            },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = week.rank.toString(),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            color = TrackColors.TextPrimary,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(32.dp),
        )
        Text(
            text = formatSpendingWeekRange(week.rangeStart, week.rangeEnd, currentYear),
            style = MaterialTheme.typography.labelMedium,
            color = TrackColors.TextSecondary,
            modifier = Modifier.weight(1f),
        )
        AnimatedAmountText(
            text = if (amountsHidden) "••••" else formatInrPaise(week.totalPaise),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            color = TrackColors.TextPrimary,
            maxLines = 1,
            contentAlignment = Alignment.TopEnd,
        )
    }
}

@Composable
private fun DayHeaderRow(
    label: String,
    spendsPaise: Paise,
    inflowPaise: Paise,
    amountsHidden: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.padding(top = 10.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = TrackColors.TextSecondary,
            maxLines = 1,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (spendsPaise > 0L) {
                AnimatedAmountText(
                    text = if (amountsHidden) "••••" else formatInrPaise(spendsPaise),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextSecondary,
                    maxLines = 1,
                    contentAlignment = Alignment.TopEnd,
                )
            }
            if (inflowPaise > 0L) {
                AnimatedAmountText(
                    text = if (amountsHidden) "••••" else "+${formatInrPaise(inflowPaise)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.IncomeGreen,
                    maxLines = 1,
                    contentAlignment = Alignment.TopEnd,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TransactionRow(
    tx: TransactionEntity,
    linkedChildren: List<TransactionEntity>,
    shape: Shape,
    modifier: Modifier = Modifier,
    rank: Int? = null,
    suppressAmountPrefix: Boolean = false,
    provenanceCount: Int = 0,
    isProvenanceExpanded: Boolean = false,
    onToggleProvenance: (() -> Unit)? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    isBusiness: Boolean = false,
    showBusinessTag: Boolean = false,
    amountsHidden: Boolean = false,
) {
    val haptics = LocalHapticFeedback.current
    val kind = classifyTx(tx)
    val amount = if (amountsHidden) {
        "••••"
    } else {
        (if (suppressAmountPrefix) "" else amountPrefix(kind)) + formatInrPaise(tx.amountPaise)
    }
    val isOffsetByLink = linkedChildren.any {
        it.linkKind == LinkKinds.REFUND || it.linkKind == LinkKinds.PEER_RETURN
    }
    val badgeBg = when (kind) {
        TxKind.SPEND -> TrackColors.SurfaceVariant
        TxKind.INCOME -> TrackColors.IncomeGreen.copy(alpha = 0.12f)
        TxKind.CREDIT -> TrackColors.SurfaceVariant
        TxKind.TRANSFER -> TrackColors.SurfaceVariant
        TxKind.BILL -> TrackColors.SurfaceVariant
    }
    val badgeFg = when (kind) {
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
        kind == TxKind.TRANSFER || kind == TxKind.BILL || isOffsetByLink -> TrackColors.TextSecondary
        else -> TrackColors.TextPrimary
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
        shape = shape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick?.let { longClick ->
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        longClick()
                    }
                },
            ),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = 12.dp,
                    bottom = if (provenanceCount > 0 && onToggleProvenance != null) 8.dp else 12.dp,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (rank != null) {
                    Box(
                        modifier = Modifier.size(40.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = rank.toString(),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Medium,
                            color = TrackColors.TextSecondary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(badgeBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = badgeText(kind, tx),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = badgeFg,
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                ) {
                    Text(
                        text = friendlyTitle(tx, linkedChildren),
                        style = MaterialTheme.typography.bodyLarge,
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
                            text = friendlySubtitle(tx, linkedChildren),
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (showBusinessTag && isBusiness) {
                            BusinessTag()
                        }
                    }
                    tx.note?.trim()?.takeIf { it.isNotEmpty() }?.let { noteText ->
                        Text(
                            text = "Note: $noteText",
                            style = MaterialTheme.typography.labelSmall,
                            color = TrackColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    AnimatedAmountText(
                        text = amount,
                        style = TabularAmountStyle,
                        fontWeight = FontWeight.Medium,
                        color = amountColor,
                        contentAlignment = Alignment.TopEnd,
                    )
                    Text(
                        text = formatDisplayTimestamp(tx.dateMs, tx.smsTimeMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = TrackColors.TextSecondary,
                    )
                }
            }

            if (provenanceCount > 0 && onToggleProvenance != null) {
                val label = countWords(provenanceCount, "linked message")
                val toggleCd = if (isProvenanceExpanded) {
                    "Hide ${countWords(provenanceCount, "linked message")}"
                } else {
                    "Show ${countWords(provenanceCount, "linked message")}"
                }
                val chevronRotation by animateFloatAsState(
                    targetValue = if (isProvenanceExpanded) 180f else 0f,
                    animationSpec = tween(180),
                    label = "provenance-chevron",
                )
                HorizontalDivider(
                    color = TrackColors.Divider,
                    thickness = 0.5.dp,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .semantics { contentDescription = toggleCd }
                        .clickable(onClick = onToggleProvenance)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = TrackIcons.Link,
                            contentDescription = null,
                            tint = TrackColors.TextSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = TrackColors.TextPrimary,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (isProvenanceExpanded) "Hide" else "Show",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = TrackColors.TextPrimary,
                        )
                        Icon(
                            imageVector = TrackIcons.ChevronDown,
                            contentDescription = null,
                            tint = TrackColors.TextSecondary,
                            modifier = Modifier
                                .size(16.dp)
                                .rotate(chevronRotation),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProvenanceChildRow(
    child: TransactionEntity,
    amountsHidden: Boolean,
    onClick: () -> Unit,
) {
    val amount = if (amountsHidden) "••••" else formatInrPaise(child.amountPaise)
    val relation = provenanceRelationOf(child.linkKind)
    val accent = when (relation) {
        ProvenanceRelation.REFUND -> TrackColors.IncomeGreen
        ProvenanceRelation.SETTLEMENT -> TrackColors.TextSecondary
        ProvenanceRelation.DUPLICATE -> TrackColors.WarningAmber
        ProvenanceRelation.TRANSFER -> TrackColors.TextSecondary
        ProvenanceRelation.PASS_THROUGH -> TrackColors.TextSecondary
    }
    val relationText = friendlyLinkStatus(child, emptyList()) ?: friendlyTypeLabel(child)
    val sourceTitle = child.pos?.trim()?.takeIf { it.isNotEmpty() }
        ?: "${child.entry} · ${RulesEngine.headerOf(child.sender)}"
    val shape = ControlShape

    Surface(
        color = TrackColors.Surface,
        shape = shape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(28.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accent),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "$relationText · $sourceTitle",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatDisplayTimestamp(child.dateMs, child.smsTimeMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = TrackColors.TextSecondary,
                )
            }
            AnimatedAmountText(
                text = amount,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Medium,
                color = accent,
                maxLines = 1,
                contentAlignment = Alignment.TopEnd,
            )
        }
    }
}

@Composable
fun DetailField(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TrackColors.TextSecondary)
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = TrackColors.TextPrimary,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
internal fun EmptyStateCard(title: String, subtitle: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
        shape = CardShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = TrackColors.TextPrimary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

fun shouldShowBanner(state: ScanState): Boolean = when (state) {
    ScanState.Idle -> false
    is ScanState.Running -> !state.silent
    is ScanState.Completed -> !state.silent && (!state.isAutoCatchup || state.newTransactions > 0 || state.newNeedsReview > 0)
    is ScanState.Failed -> !state.silent
}

internal fun formatScanCount(value: Int): String = String.format(Locale.US, "%,d", value)

/** Labels already read as phrases ("Applying new rules", "All SMS"); no leading verb. */
internal fun scanRunningTitle(state: ScanState.Running): String =
    "${state.displayLabel} · ${formatScanCount(state.processed)} / ${formatScanCount(state.total)}"

internal fun scanCompletedSummary(state: ScanState.Completed): String =
    "${formatScanCount(state.processed)} SMS checked • " +
        "${formatScanCount(state.newTransactions)} new • " +
        "${formatScanCount(state.newNeedsReview)} to review"

@Composable
fun ScanStatusBanner(
    state: ScanState,
    onDismiss: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
        shape = CardShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            when (state) {
                is ScanState.Running -> {
                    Text(
                        text = scanRunningTitle(state),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (state.total > 0) {
                        LinearProgressIndicator(
                            progress = { state.processed.toFloat() / state.total.toFloat() },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Text(
                        text = "${countWords(state.newTransactions, "new transaction", "new transactions")} • " +
                            countWords(state.newNeedsReview, "needs review", "need review"),
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }

                is ScanState.Completed -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Scan complete (${state.label})",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = TrackColors.TextPrimary,
                            )
                            Text(
                                text = scanCompletedSummary(state),
                                style = MaterialTheme.typography.bodySmall,
                                color = TrackColors.TextSecondary,
                            )
                        }
                        TrackTextButton(onClick = onDismiss) {
                            Text("Dismiss")
                        }
                    }
                }

                is ScanState.Failed -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.ErrorRed,
                            modifier = Modifier.weight(1f),
                        )
                        TrackTextButton(onClick = onDismiss) {
                            Text("Dismiss")
                        }
                    }
                }

                ScanState.Idle -> Unit
            }
        }
    }
}
