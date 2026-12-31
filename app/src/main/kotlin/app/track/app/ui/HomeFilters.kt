package app.track.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.track.app.BillAlertPaidEntity
import app.track.app.TrackDao
import app.track.app.TransactionEntity
import app.track.core.parser.CardBillingConfig
import app.track.core.parser.CardCycleCalculator
import app.track.core.parser.CardCycleWindow
import app.track.core.parser.Categories
import app.track.core.parser.Paise
import app.track.core.parser.RulesEngine
import java.time.LocalDate
import java.time.YearMonth

data class MonthSpendBar(
    val month: YearMonth,
    val spendsPaise: Paise,
)

/**
 * Default month for Home, Ledger, Insights and Business: the current month when it is listed,
 * otherwise the newest listed month before it. A future month is never picked automatically.
 */
fun defaultSelectedMonth(
    monthBars: List<MonthSpendBar>,
    currentMonth: YearMonth = YearMonth.now(),
): YearMonth =
    monthBars.map { it.month }.filter { it <= currentMonth }.maxOrNull() ?: currentMonth

/** Keeps the chosen month while it is listed; otherwise resolves the default month. */
fun resolveActiveMonth(
    monthBars: List<MonthSpendBar>,
    selectedMonth: YearMonth,
    currentMonth: YearMonth = YearMonth.now(),
): YearMonth =
    if (monthBars.any { it.month == selectedMonth }) {
        selectedMonth
    } else {
        defaultSelectedMonth(monthBars, currentMonth)
    }

sealed interface AccountFilterOption {
    fun label(): String
    fun matches(tx: TransactionEntity): Boolean

    data class Source(val entry: String) : AccountFilterOption {
        override fun label(): String = entry
        override fun matches(tx: TransactionEntity): Boolean = tx.entry == entry
    }

    data class BankAccount(
        val entry: String,
        val pan: String?,
        val singleBankForEntry: Boolean,
        val panAliases: Set<String> = emptySet(),
    ) : AccountFilterOption {
        override fun label(): String =
            if (pan != null) "$entry ••${pan.takeLast(4)}" else "$entry Bank"

        override fun matches(tx: TransactionEntity): Boolean {
            if (tx.entry != entry) return false
            if (isCardTransaction(tx)) return false
            if (pan == null) return true
            val txPan = tx.pan?.filter(Char::isDigit)?.takeIf { it.isNotEmpty() }
            return txPan == null && singleBankForEntry ||
                txPan == pan ||
                txPan in panAliases
        }
    }

    data class CreditCard(
        val entry: String,
        val pan: String?,
        val singleCardForEntry: Boolean = true,
        val panAliases: Set<String> = emptySet(),
    ) : AccountFilterOption {
        override fun label(): String {
            val base = if (entry.endsWith("Card", ignoreCase = true)) entry else "$entry Card"
            return if (pan != null) "$base ••${pan.takeLast(4)}" else base
        }

        override fun matches(tx: TransactionEntity): Boolean {
            if (tx.entry != entry) return false
            if (!isCardTransaction(tx)) return false
            val txPan = tx.pan?.filter(Char::isDigit)?.takeIf { it.isNotEmpty() }
            return pan == null ||
                (singleCardForEntry && txPan == null) ||
                (!txPan.isNullOrEmpty() && (txPan == pan || pan.endsWith(txPan) || txPan in panAliases))
        }
    }
}

sealed interface DateFilter {
    data object None : DateFilter
    data object Last7Days : DateFilter
    data object Last30Days : DateFilter
    data class Custom(val startMs: Long, val endMs: Long) : DateFilter
}

fun buildAccountFilterOptions(
    transactions: List<TransactionEntity>,
    today: LocalDate = LocalDate.now(),
    cardBillingConfigs: Map<String, CardBillingConfig> = emptyMap(),
): List<AccountFilterOption> {
    val result = mutableListOf<AccountFilterOption>()
    val bankAccountTypes = setOf("upi", "imps", "debit_card", "credit", "upi_credit")
    val byEntry = transactions.groupBy { it.entry }.toSortedMap()
    for ((entry, txs) in byEntry) {
        val panMap = buildCanonicalPanMap(txs.mapNotNull { it.pan })
        val aliasesByCanonical = panMap.entries.groupBy({ it.value }, { it.key }).mapValues { it.value.toSet() }

        val bankTxns = txs.filter {
            !isCardTransaction(it) && it.transactionType in bankAccountTypes
        }
        val bankPans = bankTxns
            .mapNotNull { it.pan?.filter(Char::isDigit)?.takeIf(String::isNotEmpty)?.let { d -> panMap[d] ?: d } }
            .distinct()
            .sorted()
        if (bankPans.size == 1) {
            val canonical = bankPans.first()
            result += AccountFilterOption.BankAccount(
                entry = entry,
                pan = canonical,
                singleBankForEntry = true,
                panAliases = aliasesByCanonical[canonical].orEmpty(),
            )
        } else if (bankPans.size > 1) {
            for (canonical in bankPans) {
                result += AccountFilterOption.BankAccount(
                    entry = entry,
                    pan = canonical,
                    singleBankForEntry = false,
                    panAliases = aliasesByCanonical[canonical].orEmpty(),
                )
            }
        } else if (bankTxns.any { it.accountBalancePaise != null }) {
            result += AccountFilterOption.BankAccount(
                entry = entry,
                pan = null,
                singleBankForEntry = true,
            )
        }

        val cardTxns = txs.filter { isCardTransaction(it) }
        if (cardTxns.isNotEmpty()) {
            val cardPans = cardTxns
                .mapNotNull { it.pan?.filter(Char::isDigit)?.takeIf(String::isNotEmpty)?.let { d -> panMap[d] ?: d } }
                .distinct()
                .sorted()
            if (cardPans.size <= 1) {
                val canonical = cardPans.firstOrNull()
                result += AccountFilterOption.CreditCard(
                    entry = entry,
                    pan = canonical,
                    singleCardForEntry = true,
                    panAliases = canonical?.let { aliasesByCanonical[it] }.orEmpty(),
                )
            } else {
                for (canonical in cardPans) {
                    result += AccountFilterOption.CreditCard(
                        entry = entry,
                        pan = canonical,
                        singleCardForEntry = false,
                        panAliases = aliasesByCanonical[canonical].orEmpty(),
                    )
                }
            }
        }
    }
    val cutoffMs = accountActivityCutoffMs(today)
    val visibleBalances = computeAccountBalances(
        transactions = transactions,
        today = today,
        cardBillingConfigs = cardBillingConfigs,
    )
    return result.filter { option ->
        val recentlyActive = transactions.any { option.matches(it) && effectiveTimeMs(it) >= cutoffMs }
        if (recentlyActive) return@filter true
        when (option) {
            is AccountFilterOption.Source -> true
            is AccountFilterOption.BankAccount -> visibleBalances.any {
                !it.isCard && it.entry == option.entry && (option.pan == null || it.pan == option.pan)
            }
            is AccountFilterOption.CreditCard -> visibleBalances.any {
                it.isCard && it.entry == option.entry && (option.pan == null || it.pan == option.pan)
            }
        }
    }
}

internal fun findCardFilterOption(
    accountOptions: List<AccountFilterOption>,
    card: AccountBalanceSummary,
): AccountFilterOption.CreditCard {
    val cards = accountOptions.filterIsInstance<AccountFilterOption.CreditCard>()
    return cards.firstOrNull { it.entry == card.entry && it.pan == card.pan }
        ?: cards.firstOrNull { it.entry == card.entry && (card.pan == null || it.pan == null) }
        ?: AccountFilterOption.CreditCard(entry = card.entry, pan = card.pan)
}

fun dateFilterLabel(filter: DateFilter): String? = when (filter) {
    DateFilter.None -> null
    DateFilter.Last7Days -> "Last 7 days"
    DateFilter.Last30Days -> "Last 30 days"
    is DateFilter.Custom -> formatDateRangePill(filter.startMs, filter.endMs)
}

internal fun stepMonthBackward(
    bars: List<MonthSpendBar>,
    activeMonth: YearMonth,
    isAllOrCustom: Boolean,
): YearMonth? {
    if (bars.isEmpty()) return null
    if (isAllOrCustom) return bars.last().month
    val idx = bars.indexOfFirst { it.month == activeMonth }
    return if (idx > 0) bars[idx - 1].month else null
}

internal fun stepMonthForward(
    bars: List<MonthSpendBar>,
    activeMonth: YearMonth,
    isAllOrCustom: Boolean,
): YearMonth? {
    if (bars.isEmpty() || isAllOrCustom) return null
    val idx = bars.indexOfFirst { it.month == activeMonth }
    return if (idx in 0 until bars.lastIndex) bars[idx + 1].month else null
}

@Composable
internal fun PeriodSelectorBar(
    periodLabel: String,
    bars: List<MonthSpendBar>,
    activeMonth: YearMonth,
    isAllOrCustom: Boolean,
    monthStripVisible: Boolean,
    onToggleMonthStrip: () -> Unit,
    onSelectMonth: (YearMonth) -> Unit,
    modifier: Modifier = Modifier,
) {
    val prevMonth = stepMonthBackward(bars, activeMonth, isAllOrCustom)
    val nextMonth = stepMonthForward(bars, activeMonth, isAllOrCustom)
    val chevronRotation by animateFloatAsState(
        targetValue = if (monthStripVisible) 180f else 0f,
        animationSpec = tween(180),
        label = "period-chevron",
    )

    Surface(
        color = if (monthStripVisible) TrackColors.AccentSoft else TrackColors.Surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (monthStripVisible) TrackColors.Accent else TrackColors.Divider,
        ),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp))
                    .clickable(enabled = prevMonth != null, role = Role.Button) {
                        prevMonth?.let(onSelectMonth)
                    }
                    .alpha(if (prevMonth != null) 1f else 0.35f)
                    .semantics { contentDescription = "Previous month" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = TrackIcons.ChevronLeft,
                    contentDescription = null,
                    tint = TrackColors.TextPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onToggleMonthStrip)
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = TrackIcons.Insights,
                    contentDescription = null,
                    tint = TrackColors.Accent,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = periodLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = TrackColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (monthStripVisible) "Hide" else "Months",
                    style = MaterialTheme.typography.labelSmall,
                    color = TrackColors.Accent,
                )
                Spacer(Modifier.width(2.dp))
                Icon(
                    imageVector = TrackIcons.ChevronDown,
                    contentDescription = if (monthStripVisible) "Collapse months" else "Expand months",
                    tint = TrackColors.Accent,
                    modifier = Modifier
                        .size(16.dp)
                        .rotate(chevronRotation),
                )
            }

            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp))
                    .clickable(enabled = nextMonth != null, role = Role.Button) {
                        nextMonth?.let(onSelectMonth)
                    }
                    .alpha(if (nextMonth != null) 1f else 0.35f)
                    .semantics { contentDescription = "Next month" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = TrackIcons.ChevronRight,
                    contentDescription = null,
                    tint = TrackColors.TextPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
fun MonthBarStrip(
    bars: List<MonthSpendBar>,
    selectedMonth: YearMonth?,
    isAllSelected: Boolean,
    onSelectMonth: (YearMonth) -> Unit,
    onSelectAll: () -> Unit,
    showAll: Boolean = true,
) {
    val listState = rememberLazyListState()
    val maxSpend = bars.maxOfOrNull { it.spendsPaise }?.coerceAtLeast(1L) ?: 1L

    LaunchedEffect(bars.size, selectedMonth, isAllSelected) {
        if (bars.isEmpty() || isAllSelected) return@LaunchedEffect
        val targetIndex = bars.indexOfFirst { it.month == selectedMonth }.takeIf { it >= 0 } ?: bars.lastIndex
        listState.animateScrollToItem(maxOf(0, targetIndex - 1))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (showAll) {
            Surface(
                color = if (isAllSelected) TrackColors.AccentSoft else TrackColors.Surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isAllSelected) TrackColors.Accent else TrackColors.Divider,
                ),
                modifier = Modifier
                    .width(56.dp)
                    .height(98.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onSelectAll),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "All",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isAllSelected) TrackColors.Accent else TrackColors.TextSecondary,
                    )
                }
            }

            Spacer(Modifier.width(8.dp))
        }

        LazyRow(
            state = listState,
            contentPadding = PaddingValues(end = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.weight(1f),
        ) {
            items(bars, key = { it.month.toString() }) { bar ->
                val selected = !isAllSelected && bar.month == selectedMonth
                val fraction = if (bar.spendsPaise <= 0L) 0f else {
                    (bar.spendsPaise.toDouble() / maxSpend.toDouble()).toFloat().coerceIn(0.14f, 1f)
                }
                val barHeight = if (fraction == 0f) 6.dp else (8 + (40 * fraction)).dp

                Surface(
                    color = if (selected) TrackColors.Surface else Color.Transparent,
                    shape = RoundedCornerShape(12.dp),
                    border = if (selected) BorderStroke(1.dp, TrackColors.Divider) else null,
                    modifier = Modifier
                        .width(60.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectMonth(bar.month) },
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = formatCompactInrPaise(bar.spendsPaise),
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = if (selected) TrackColors.TextPrimary else TrackColors.TextSecondary,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier.height(48.dp),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(18.dp)
                                    .height(barHeight)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(
                                        when {
                                            bar.spendsPaise <= 0L -> TrackColors.SurfaceVariant
                                            selected -> TrackColors.Accent
                                            else -> TrackColors.Accent.copy(alpha = 0.65f)
                                        },
                                    ),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = formatShortMonthLabel(bar.month),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) TrackColors.TextPrimary else TrackColors.TextSecondary,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AccountsFilterSheet(
    options: List<AccountFilterOption>,
    selectedAccounts: Set<AccountFilterOption>,
    cardBalances: List<AccountBalanceSummary> = emptyList(),
    onToggleAccount: (AccountFilterOption) -> Unit,
    onClearAccounts: () -> Unit,
    onEditCardCycle: (AccountBalanceSummary) -> Unit = {},
    onDismiss: () -> Unit,
) {
    TrackBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Accounts & Cards",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                if (selectedAccounts.isNotEmpty()) {
                    TrackTextButton(onClick = onClearAccounts) {
                        Text("Clear")
                    }
                }
            }
            Text(
                text = "Filter by bank, card or account",
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
            )

            if (options.isEmpty()) {
                Text(
                    text = "No accounts found yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.TextSecondary,
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = selectedAccounts.isEmpty(),
                        onClick = onClearAccounts,
                        label = { Text("All accounts") },
                    )
                    for (option in options) {
                        FilterChip(
                            selected = option in selectedAccounts,
                            onClick = { onToggleAccount(option) },
                            label = { Text(option.label()) },
                        )
                    }
                }
            }

            if (cardBalances.isNotEmpty()) {
                HorizontalDivider(color = TrackColors.Divider)
                Text(
                    text = "Credit card billing cycles",
                    style = MaterialTheme.typography.titleSmall,
                    color = TrackColors.TextPrimary,
                )
                for (card in cardBalances) {
                    val label = if (card.pan != null) "${card.entry} ••${card.pan}" else card.entry
                    Surface(
                        color = TrackColors.SurfaceVariant,
                        shape = ControlShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(ControlShape)
                            .clickable { onEditCardCycle(card) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = TrackColors.TextPrimary,
                                )
                                Text(
                                    text = card.subtitle,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = if (card.cycleSummary?.let { it.isCurrentOpenCycle && it.previousBillRemainingPaise > 0L } == true) {
                                        TrackColors.WarningAmber
                                    } else {
                                        TrackColors.TextSecondary
                                    },
                                )
                            }
                            Text(
                                text = "Configure",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = TrackColors.TextSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DateAndAccountFilterSheet(
    dateFilter: DateFilter,
    accountOptions: List<AccountFilterOption>,
    selectedAccounts: Set<AccountFilterOption>,
    cardBalances: List<AccountBalanceSummary> = emptyList(),
    onSelectDateFilter: (DateFilter) -> Unit,
    onOpenCustomDateRange: () -> Unit,
    onToggleAccount: (AccountFilterOption) -> Unit,
    onEditCardCycle: ((AccountBalanceSummary) -> Unit)? = null,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    TrackBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Filters",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                TrackTextButton(onClick = onClearAll) {
                    Text("Reset all")
                }
            }

            Text(
                text = "Date window",
                style = MaterialTheme.typography.titleSmall,
                color = TrackColors.TextPrimary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = dateFilter == DateFilter.None,
                    onClick = { onSelectDateFilter(DateFilter.None) },
                    label = { Text("Selected month") },
                )
                FilterChip(
                    selected = dateFilter == DateFilter.Last7Days,
                    onClick = { onSelectDateFilter(DateFilter.Last7Days) },
                    label = { Text("Last 7 days") },
                )
                FilterChip(
                    selected = dateFilter == DateFilter.Last30Days,
                    onClick = { onSelectDateFilter(DateFilter.Last30Days) },
                    label = { Text("Last 30 days") },
                )
                for (card in cardBalances) {
                    val window = card.cycleSummary?.window ?: continue
                    val matchesCycle = dateFilter == DateFilter.Custom(window.startMs, window.endInclusiveMs)
                    val label = if (cardBalances.size == 1) {
                        "Card cycle (${formatCardCycleRange(window)})"
                    } else {
                        "${card.entry} cycle (${formatCardCycleRange(window)})"
                    }
                    FilterChip(
                        selected = matchesCycle,
                        onClick = {
                            onSelectDateFilter(
                                if (matchesCycle) DateFilter.None else DateFilter.Custom(window.startMs, window.endInclusiveMs),
                            )
                        },
                        label = { Text(label) },
                    )
                }
                TrackOutlinedButton(onClick = onOpenCustomDateRange) {
                    val customText = (dateFilter as? DateFilter.Custom)?.let {
                        formatDateRangePill(it.startMs, it.endMs)
                    } ?: "Custom dates…"
                    Text(customText)
                }
            }

            HorizontalDivider(color = TrackColors.Divider)

            Text(
                text = "Accounts & Cards",
                style = MaterialTheme.typography.titleSmall,
                color = TrackColors.TextPrimary,
            )
            if (accountOptions.isEmpty()) {
                Text(
                    text = "No accounts found yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (option in accountOptions) {
                        FilterChip(
                            selected = option in selectedAccounts,
                            onClick = { onToggleAccount(option) },
                            label = { Text(option.label()) },
                        )
                    }
                }
            }

            if (onEditCardCycle != null && cardBalances.isNotEmpty()) {
                HorizontalDivider(color = TrackColors.Divider)
                Text(
                    text = "Credit card billing cycles",
                    style = MaterialTheme.typography.titleSmall,
                    color = TrackColors.TextPrimary,
                )
                for (card in cardBalances) {
                    val label = if (card.pan != null) "${card.entry} ••${card.pan}" else card.entry
                    Surface(
                        color = TrackColors.SurfaceVariant,
                        shape = ControlShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(ControlShape)
                            .clickable { onEditCardCycle(card) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = TrackColors.TextPrimary,
                                )
                                Text(
                                    text = card.subtitle,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = TrackColors.TextSecondary,
                                )
                            }
                            Text(
                                text = "Configure",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = TrackColors.TextSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SimilarTransactionsSheet(
    title: String,
    subtitle: String,
    candidates: List<TransactionEntity>,
    amountColor: Color,
    onConfirm: (List<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedIds by remember(candidates) {
        mutableStateOf(candidates.map { it.id }.toSet())
    }
    val allSelected = selectedIds.size == candidates.size

    TrackBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                    modifier = Modifier.weight(1f),
                )
                TrackTextButton(
                    onClick = {
                        selectedIds = if (allSelected) emptySet() else candidates.map { it.id }.toSet()
                    },
                ) {
                    Text(if (allSelected) "None" else "Select all")
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(candidates, key = { _, item -> item.id }) { index, item ->
                    val checked = item.id in selectedIds
                    val shape = groupedItemShape(index, candidates.size)
                    Surface(
                        color = TrackColors.SurfaceVariant,
                        shape = shape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .clickable {
                                selectedIds = if (checked) selectedIds - item.id else selectedIds + item.id
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    selectedIds = if (isChecked) selectedIds + item.id else selectedIds - item.id
                                },
                            )
                            Column(modifier = Modifier.weight(1f).padding(start = 6.dp)) {
                                Text(
                                    text = friendlyTitle(item),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TrackColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = item.body,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TrackColors.TextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                                Text(
                                    text = "${formatDisplayTimestamp(item.dateMs, item.smsTimeMs)} • ${RulesEngine.headerOf(item.sender)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TrackColors.TextSecondary,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            Text(
                                text = formatInrPaise(item.amountPaise),
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = amountColor,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TrackOutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Only this one")
                }
                Button(shape = ControlShape, 
                    enabled = selectedIds.isNotEmpty(),
                    onClick = { onConfirm(selectedIds.toList()) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Update (${selectedIds.size})")
                }
            }
        }
    }
}

@Composable
fun CategoryBreakdownRowCard(
    row: CategorySpendSummary,
    totalSpendsPaise: Paise,
    isSelected: Boolean,
    amountsHidden: Boolean,
    shape: Shape,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val isRefund = row.amountPaise < 0L
    val fillFraction = if (isRefund) {
        0f
    } else if (totalSpendsPaise > 0L && row.amountPaise > 0L) {
        (row.amountPaise.toFloat() / totalSpendsPaise.toFloat()).coerceIn(0.02f, 1f)
    } else {
        0f
    }
    val barColor = if (isSelected) TrackColors.Accent else TrackColors.TextSecondary.copy(alpha = 0.55f)
    val pctText = when {
        isRefund -> "Refund"
        totalSpendsPaise <= 0L -> "—"
        row.sharePercent == 0 -> "<1%"
        else -> "${row.sharePercent}%"
    }
    val amountText = if (amountsHidden) "••••" else formatInrPaise(row.amountPaise)

    Surface(
        color = if (isSelected) TrackColors.AccentSoft else TrackColors.Surface,
        shape = shape,
        border = if (isSelected) BorderStroke(1.dp, TrackColors.Accent) else BorderStroke(1.dp, TrackColors.Divider),
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${row.category} · ${row.count}",
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                )
                AnimatedAmountText(
                    text = "$pctText · $amountText",
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = when {
                        isRefund -> TrackColors.IncomeGreen
                        isSelected -> TrackColors.Accent
                        else -> TrackColors.TextPrimary
                    },
                    maxLines = 1,
                    contentAlignment = Alignment.TopEnd,
                )
            }
            if (!isRefund) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(TrackColors.Divider),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fillFraction)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(4.dp))
                            .background(barColor),
                    )
                }
            }
        }
    }
}

internal fun resolveLiveCardBalance(
    selected: AccountBalanceSummary,
    cardBalances: List<AccountBalanceSummary>,
    extraCards: List<AccountBalanceSummary> = emptyList(),
): AccountBalanceSummary =
    cardBalances.firstOrNull { it.entry == selected.entry && it.pan == selected.pan }
        ?: extraCards.firstOrNull { it.entry == selected.entry && it.pan == selected.pan }
        ?: selected

internal suspend fun markCardCycleBillPaid(
    dao: TrackDao,
    card: AccountBalanceSummary,
    dueDate: LocalDate,
) {
    dao.upsertBillAlertPaid(
        BillAlertPaidEntity(
            sourceType = cardBillPaidSourceType(card.entry, card.pan),
            sourceId = dueDate.toEpochDay(),
            paidAtMs = System.currentTimeMillis(),
        ),
    )
}

internal suspend fun undoCardCycleBillPaid(
    dao: TrackDao,
    card: AccountBalanceSummary,
    dueDate: LocalDate,
) {
    dao.clearBillAlertPaid(
        sourceType = cardBillPaidSourceType(card.entry, card.pan),
        sourceId = dueDate.toEpochDay(),
    )
}

@Composable
fun CardCycleConfigSheet(
    card: AccountBalanceSummary,
    amountsHidden: Boolean,
    onSaveConfig: (CardBillingConfig) -> Unit,
    onFilterToCycle: (CardCycleWindow) -> Unit,
    onMarkBillPaid: ((LocalDate) -> Unit)? = null,
    onUndoBillPaid: ((LocalDate) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val initial = card.cycleConfig ?: CardBillingConfig()
    var statementDay by remember(card.entry, card.pan, initial) { mutableStateOf(initial.statementDay) }
    var dueDay by remember(card.entry, card.pan, initial) { mutableStateOf(initial.dueDay) }
    val amountText: (Paise) -> String = { paise ->
        if (amountsHidden) "••••" else formatInrPaise(paise)
    }

    TrackBottomSheet(onDismiss = onDismiss) {
        val sheetDrag = LocalSheetDragState.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth().sheetDragRegion(sheetDrag)) {
                Text(
                    text = if (card.pan != null) "${card.entry} ••${card.pan}" else card.entry,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                card.cycleSummary?.let { summary ->
                    val dueLabel = formatShortDayMonth(summary.window.dueDate)
                    Text(
                        text = "Cycle ${formatCardCycleRange(summary.window)} · Due $dueLabel",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = TrackColors.TextSecondary,
                    )
                }
            }

            card.cycleSummary?.let { summary ->
                Surface(
                    color = TrackColors.SurfaceVariant,
                    shape = CardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Spends in this billing cycle",
                                style = MaterialTheme.typography.bodySmall,
                                color = TrackColors.TextSecondary,
                            )
                            Text(
                                text = amountText(summary.currentCycleSpendsPaise),
                                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Medium,
                                color = TrackColors.TextPrimary,
                            )
                        }
                        if (summary.isCurrentOpenCycle &&
                            (summary.previousCycleBilledPaise > 0L || summary.previousBillRemainingPaise > 0L)
                        ) {
                            val dueLabel = formatShortDayMonth(summary.previousDueDate)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Last bill (due $dueLabel)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TrackColors.TextSecondary,
                                )
                                if (summary.previousBillRemainingPaise == 0L) {
                                    Text(
                                        text = "Paid ${amountText(summary.previousCyclePaidPaise)}",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.Medium,
                                        color = TrackColors.IncomeGreen,
                                    )
                                } else {
                                    Text(
                                        text = "${amountText(summary.previousBillRemainingPaise)} unpaid",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.Medium,
                                        color = TrackColors.WarningAmber,
                                    )
                                }
                            }
                            if (summary.previousBillRemainingPaise > 0L && onMarkBillPaid != null) {
                                TrackOutlinedButton(
                                    onClick = { onMarkBillPaid(summary.previousDueDate) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = "Mark last bill as paid",
                                        color = TrackColors.TextPrimary,
                                    )
                                }
                            } else if (summary.previousBillMarkedPaid && onUndoBillPaid != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Last bill marked paid by you",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TrackColors.IncomeGreen,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TrackTextButton(
                                        onClick = { onUndoBillPaid(summary.previousDueDate) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    ) {
                                        Text("Undo", color = TrackColors.TextPrimary)
                                    }
                                }
                            } else if (summary.previousBillRemainingPaise == 0L) {
                                formatCycleSmsGapNote(
                                    paidPaise = summary.previousCyclePaidPaise,
                                    smsNetPaise = summary.previousCycleSmsNetPaise,
                                    amountText = amountText,
                                )?.let { note ->
                                    Text(
                                        text = note,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = TrackColors.TextSecondary,
                                    )
                                }
                            }
                        } else if (!summary.isCurrentOpenCycle && summary.targetCyclePaidPaise > 0L) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Bill paid (due ${formatShortDayMonth(summary.window.dueDate)})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TrackColors.TextSecondary,
                                )
                                Text(
                                    text = "Paid ${amountText(summary.targetCyclePaidPaise)}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.Medium,
                                    color = TrackColors.IncomeGreen,
                                )
                            }
                            if (summary.targetBillMarkedPaid && onUndoBillPaid != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Bill marked paid by you",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TrackColors.IncomeGreen,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TrackTextButton(
                                        onClick = { onUndoBillPaid(summary.window.dueDate) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    ) {
                                        Text("Undo", color = TrackColors.TextPrimary)
                                    }
                                }
                            } else {
                                formatCycleSmsGapNote(
                                    paidPaise = summary.targetCyclePaidPaise,
                                    smsNetPaise = summary.currentCycleSpendsPaise,
                                    amountText = amountText,
                                )?.let { note ->
                                    Text(
                                        text = note,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = TrackColors.TextSecondary,
                                    )
                                }
                            }
                        } else if (!summary.isCurrentOpenCycle && !summary.targetBillSettled && summary.currentCycleSpendsPaise > 0L && onMarkBillPaid != null) {
                            TrackOutlinedButton(
                                onClick = { onMarkBillPaid(summary.window.dueDate) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Mark bill as paid",
                                    color = TrackColors.TextPrimary,
                                )
                            }
                        }
                        HorizontalDivider(color = TrackColors.Divider)
                        val bottomLabel = when {
                            !summary.isCurrentOpenCycle && summary.targetCyclePaidPaise > 0L ->
                                if (summary.targetBillSettled) "Bill paid" else "Paid so far"
                            !summary.isCurrentOpenCycle -> "Total for this cycle"
                            summary.totalOutstandingPaise < 0L -> "Credit balance"
                            summary.previousBillRemainingPaise > 0L -> "Total owed (cycle + unpaid bill)"
                            else -> "Total for this cycle"
                        }
                        val bottomAmount = if (!summary.isCurrentOpenCycle && summary.targetCyclePaidPaise > 0L) {
                            summary.targetCyclePaidPaise
                        } else {
                            summary.totalOutstandingPaise
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = bottomLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = TrackColors.TextPrimary,
                            )
                            Text(
                                text = amountText(bottomAmount),
                                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Medium,
                                color = TrackColors.TextPrimary,
                            )
                        }
                    }
                }
            }

            Text(
                text = "Billing schedule",
                style = MaterialTheme.typography.titleSmall,
                color = TrackColors.TextPrimary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CycleDayStepper(
                    label = "Cycle closes on day",
                    day = statementDay,
                    onDecrement = { if (statementDay > 1) statementDay-- },
                    onIncrement = { if (statementDay < 28) statementDay++ },
                    modifier = Modifier.weight(1f),
                )
                CycleDayStepper(
                    label = "Bill due on day",
                    day = dueDay,
                    onDecrement = { if (dueDay > 1) dueDay-- },
                    onIncrement = { if (dueDay < 28) dueDay++ },
                    modifier = Modifier.weight(1f),
                )
            }
            val previewWindow = remember(statementDay, dueDay) {
                CardCycleCalculator.openWindowForDate(
                    referenceDate = java.time.LocalDate.now(),
                    config = CardBillingConfig(statementDay = statementDay, dueDay = dueDay),
                )
            }
            AnimatedContent(
                targetState = previewWindow,
                transitionSpec = {
                    fadeIn(tween(160)).togetherWith(fadeOut(tween(120)))
                },
                label = "cycle-preview",
            ) { win ->
                Text(
                    text = "Preview: ${formatCardCycleRange(win)} · Due ${formatShortDayMonth(win.dueDate)}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = TrackColors.TextSecondary,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                card.cycleSummary?.window?.let { window ->
                    TrackOutlinedButton(
                        onClick = {
                            onFilterToCycle(window)
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Show transactions")
                    }
                }
                Button(shape = ControlShape, 
                    onClick = {
                        onSaveConfig(CardBillingConfig(statementDay = statementDay, dueDay = dueDay))
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Save cycle")
                }
            }
        }
    }
}

@Composable
private fun CycleDayStepper(
    label: String,
    day: Int,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = TrackColors.SurfaceVariant,
        shape = ControlShape,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = TrackColors.TextSecondary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = TrackColors.Surface,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDecrement),
                ) {
                    Text(
                        text = "-",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
                AnimatedContent(
                    targetState = day,
                    transitionSpec = {
                        val upwards = targetState > initialState
                        val enterOffset: (Int) -> Int = { fullHeight ->
                            if (upwards) fullHeight / 2 else -fullHeight / 2
                        }
                        val exitOffset: (Int) -> Int = { fullHeight ->
                            if (upwards) -fullHeight / 2 else fullHeight / 2
                        }
                        (slideInVertically(tween(160), enterOffset) + fadeIn(tween(140)))
                            .togetherWith(slideOutVertically(tween(140), exitOffset) + fadeOut(tween(110)))
                            .using(SizeTransform(clip = false))
                    },
                    label = "cycle-day-tick",
                ) { animatedDay ->
                    Text(
                        text = animatedDay.toString(),
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                    )
                }
                Surface(
                    color = TrackColors.Surface,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onIncrement),
                ) {
                    Text(
                        text = "+",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}
