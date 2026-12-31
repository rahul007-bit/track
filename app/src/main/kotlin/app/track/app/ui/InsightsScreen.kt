package app.track.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.track.app.Graph
import app.track.app.TransactionEntity
import app.track.core.parser.CardBillingConfig

private data class InsightsLedgerDerived(
    val ledger: LedgerDerived,
    val categoryBreakdown: List<CategorySpendSummary>,
)

@Composable
fun InsightsScreen(
    transactions: List<TransactionEntity>,
    monthBars: List<MonthSpendBar>,
    filterState: LedgerFilterState,
    amountsHidden: Boolean,
    onToggleAmountsHidden: () -> Unit,
    cardBillingConfigs: Map<String, CardBillingConfig>,
    ledgerBase: LedgerBaseIndex? = null,
    businessAccountKeys: Set<AccountKey> = emptySet(),
    onUpdateCardBillingConfig: (String, CardBillingConfig) -> Unit,
    onOpenCategory: (String) -> Unit,
    onBack: () -> Unit,
    splitExcludedTransactionIds: Set<Long> = emptySet(),
) {
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    var showMonthStrip by rememberSaveable { mutableStateOf(false) }

    val billAlertMarkers by remember { Graph.db.dao().billAlertPaid() }
        .collectAsState(initial = emptyList())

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

    val screenLedger = remember(
        effectiveBase,
        activeMonth,
        showAllMonths,
        dateFilter,
        selectedAccounts,
        cardBillingConfigs,
        businessAccountKeys,
        splitExcludedTransactionIds,
    ) {
        val ledger = deriveFromBase(
            base = effectiveBase,
            activeMonth = activeMonth,
            showAllMonths = showAllMonths,
            dateFilter = dateFilter,
            selectedAccounts = selectedAccounts,
            cardBillingConfigs = cardBillingConfigs,
            businessAccountKeys = businessAccountKeys,
            excludedTransactionIds = splitExcludedTransactionIds,
        )
        InsightsLedgerDerived(
            ledger = ledger,
            categoryBreakdown = computeCategoryBreakdown(
                items = ledger.dateAndAccountFiltered,
                linkedChildrenByParentId = ledger.linkedChildrenByParentId,
                excludedTransactionIds = splitExcludedTransactionIds,
                excludedRefundParentIds = ledger.refundExcludedParentIds,
            ),
        )
    }
    val linkedChildrenByParentId = screenLedger.ledger.linkedChildrenByParentId
    val accountOptions = screenLedger.ledger.accountOptions
    val accountBalances = screenLedger.ledger.accountBalances
    val cardBalances = screenLedger.ledger.cardBalances
    val dateAndAccountFiltered = screenLedger.ledger.dateAndAccountFiltered
    val summary = screenLedger.ledger.summary
    val categoryBreakdown = screenLedger.categoryBreakdown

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
    val hasActiveFilters = dateFilter != DateFilter.None ||
        filterState.selectedAccounts.isNotEmpty()

    var showFilterSheet by remember { mutableStateOf(false) }
    var showCustomDateDialog by remember { mutableStateOf(false) }
    var inspectedCardCycle by remember { mutableStateOf<AccountBalanceSummary?>(null) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TrackColors.Background)
            .systemBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TrackIconButton(
                icon = TrackIcons.Back,
                contentDescription = "Back",
                active = false,
                onClick = onBack,
            )
            Text(
                text = "Insights",
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp),
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TrackIconButton(
                    icon = TrackIcons.Filter,
                    contentDescription = "Filters",
                    active = hasActiveFilters,
                    onClick = { showFilterSheet = true },
                )
                TrackIconButton(
                    icon = if (amountsHidden) TrackIcons.EyeOff else TrackIcons.Eye,
                    contentDescription = if (amountsHidden) "Show amounts" else "Hide amounts",
                    active = amountsHidden,
                    onClick = onToggleAmountsHidden,
                )
            }
        }

        PeriodSelectorBar(
            periodLabel = periodLabel,
            bars = monthBars,
            activeMonth = activeMonth,
            isAllOrCustom = filterState.showAllMonths || filterState.dateFilter != DateFilter.None,
            monthStripVisible = showMonthStrip,
            onToggleMonthStrip = { showMonthStrip = !showMonthStrip },
            onSelectMonth = { month ->
                filterState.selectedMonth = month
                filterState.showAllMonths = false
                filterState.dateFilter = DateFilter.None
            },
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
        )

        AnimatedVisibility(visible = showMonthStrip) {
            MonthBarStrip(
                bars = monthBars,
                selectedMonth = activeMonth,
                isAllSelected = filterState.showAllMonths && filterState.dateFilter == DateFilter.None,
                onSelectMonth = { month ->
                    filterState.selectedMonth = month
                    filterState.showAllMonths = false
                    filterState.dateFilter = DateFilter.None
                },
                onSelectAll = {
                    filterState.showAllMonths = true
                    filterState.dateFilter = DateFilter.None
                },
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (hasActiveFilters) {
                item(key = "insights-active-filters") {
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
                    Spacer(Modifier.height(8.dp))
                }
            }

            if (categoryBreakdown.isEmpty()) {
                item(key = "empty-categories") {
                    EmptyStateCard(
                        title = "No spends yet",
                        subtitle = "Spends for $periodLabel will appear here grouped by category.",
                    )
                }
            } else {
                itemsIndexed(categoryBreakdown, key = { _, row -> row.category }) { index, row ->
                    CategoryBreakdownRowCard(
                        row = row,
                        totalSpendsPaise = summary.spendsPaise,
                        isSelected = false,
                        amountsHidden = amountsHidden,
                        shape = groupedItemShape(index, categoryBreakdown.size),
                        onClick = { onOpenCategory(row.category) },
                    )
                }
            }
        }
    }

    if (showFilterSheet) {
        DateAndAccountFilterSheet(
            dateFilter = filterState.dateFilter,
            accountOptions = accountOptions,
            selectedAccounts = filterState.selectedAccounts,
            cardBalances = cardBalances,
            onSelectDateFilter = { filterState.dateFilter = it },
            onOpenCustomDateRange = {
                showFilterSheet = false
                showCustomDateDialog = true
            },
            onToggleAccount = { option ->
                updateAccountSelection(
                    if (option in filterState.selectedAccounts) {
                        filterState.selectedAccounts - option
                    } else {
                        filterState.selectedAccounts + option
                    },
                )
            },
            onEditCardCycle = { card ->
                showFilterSheet = false
                inspectedCardCycle = card
            },
            onClearAll = {
                updateAccountSelection(emptySet())
                filterState.dateFilter = DateFilter.None
            },
            onDismiss = { showFilterSheet = false },
        )
    }

    inspectedCardCycle?.let { selectedCard ->
        val card = resolveLiveCardBalance(selectedCard, cardBalances)
        CardCycleConfigSheet(
            card = card,
            amountsHidden = amountsHidden,
            onSaveConfig = { updated ->
                onUpdateCardBillingConfig(cardCycleConfigKey(card.entry, card.pan), updated)
            },
            onFilterToCycle = { window ->
                val cardOpt = findCardFilterOption(accountOptions, card)
                updateAccountSelection(setOf(cardOpt))
                filterState.dateFilter = DateFilter.Custom(window.startMs, window.endInclusiveMs)
            },
            onMarkBillPaid = { dueDate ->
                scope.launch { markCardCycleBillPaid(Graph.db.dao(), card, dueDate) }
            },
            onUndoBillPaid = { dueDate ->
                scope.launch { undoCardCycleBillPaid(Graph.db.dao(), card, dueDate) }
            },
            onDismiss = { inspectedCardCycle = null },
        )
    }

    if (showCustomDateDialog) {
        CustomDateRangeDialog(
            onDismiss = { showCustomDateDialog = false },
            onConfirm = { startMs, endMs ->
                showCustomDateDialog = false
                filterState.dateFilter = DateFilter.Custom(startMs, endMs)
            },
        )
    }
}
