package app.track.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.track.app.TransactionEntity
import app.track.core.parser.Paise
import java.time.LocalDate
import kotlin.math.abs

@Composable
fun BusinessScreen(
    transactions: List<TransactionEntity>,
    businessAccountKeys: Set<AccountKey>,
    filterState: LedgerFilterState,
    selectedAccount: AccountKey?,
    onSelectAccount: (AccountKey?) -> Unit,
    amountsHidden: Boolean,
    onToggleAmountsHidden: () -> Unit,
    onBack: () -> Unit,
    onOpenTransaction: (Long) -> Unit = {},
    excludedTransactionIds: Set<Long> = emptySet(),
) {
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    var showMonthStrip by rememberSaveable { mutableStateOf(false) }
    val activeMonth = filterState.selectedMonth
    val today = LocalDate.now()
    val derived = rememberBackgroundDerivedWithStatus(
        transactions,
        businessAccountKeys,
        selectedAccount,
        activeMonth,
        today,
        excludedTransactionIds,
        initial = BusinessSummary(month = activeMonth),
    ) {
        deriveBusinessSummary(
            transactions = transactions,
            businessAccountKeys = businessAccountKeys,
            month = activeMonth,
            selectedAccount = selectedAccount,
            today = today,
            excludedTransactionIds = excludedTransactionIds,
        )
    }
    val summary = derived.value
    val businessBars = remember(summary.months) {
        summary.months.map { MonthSpendBar(month = it.month, spendsPaise = it.takingsPaise) }
    }
    LaunchedEffect(businessBars) {
        if (businessBars.isNotEmpty()) filterState.onMonthBarsChanged(businessBars)
    }
    val pickerBars = remember(businessBars, activeMonth) {
        if (businessBars.any { it.month == activeMonth }) {
            businessBars
        } else {
            (businessBars + MonthSpendBar(month = activeMonth, spendsPaise = 0L)).sortedBy { it.month }
        }
    }
    val monthLabel = formatMonthLabel(activeMonth)
    val amountText: (Paise) -> String = { paise ->
        if (amountsHidden) "••••" else formatInrPaise(paise)
    }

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
                text = "Business",
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp),
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp),
            )
            TrackIconButton(
                icon = if (amountsHidden) TrackIcons.EyeOff else TrackIcons.Eye,
                contentDescription = if (amountsHidden) "Show amounts" else "Hide amounts",
                active = amountsHidden,
                onClick = onToggleAmountsHidden,
            )
        }

        PeriodSelectorBar(
            periodLabel = monthLabel,
            bars = pickerBars,
            activeMonth = activeMonth,
            isAllOrCustom = false,
            monthStripVisible = showMonthStrip,
            onToggleMonthStrip = { showMonthStrip = !showMonthStrip },
            onSelectMonth = { month ->
                filterState.selectedMonth = month
                showMonthStrip = false
            },
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
        )

        AnimatedVisibility(visible = showMonthStrip) {
            MonthBarStrip(
                bars = pickerBars,
                selectedMonth = activeMonth,
                isAllSelected = false,
                onSelectMonth = { month ->
                    filterState.selectedMonth = month
                    showMonthStrip = false
                },
                onSelectAll = {},
                showAll = false,
            )
        }

        if (!derived.isReady) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Reading business transactions…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.TextSecondary,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (summary.accounts.size > 1) {
                    item(key = "business-account-chips") {
                        BusinessAccountChips(
                            accounts = summary.accounts,
                            selectedAccount = selectedAccount,
                            onSelectAccount = onSelectAccount,
                        )
                    }
                }
                item(key = "business-numbers") {
                    BusinessNumbersCard(summary = summary, amountText = amountText)
                }
                if (summary.warnings.isNotEmpty()) {
                    item(key = "business-warnings") {
                        BusinessWarningRow(warnings = summary.warnings)
                    }
                }
                item(key = "business-daily") {
                    BusinessDailySection(
                        summary = summary,
                        monthLabel = monthLabel,
                        amountText = amountText,
                        amountsHidden = amountsHidden,
                        onOpenTransaction = onOpenTransaction,
                    )
                }
                item(key = "business-costs") {
                    BusinessCostsSection(
                        summary = summary,
                        monthLabel = monthLabel,
                        amountText = amountText,
                        onOpenTransaction = onOpenTransaction,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BusinessAccountChips(
    accounts: List<BusinessAccountOption>,
    selectedAccount: AccountKey?,
    onSelectAccount: (AccountKey?) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = selectedAccount == null,
            onClick = { onSelectAccount(null) },
            label = { Text("All accounts") },
        )
        for (account in accounts) {
            val selected = selectedAccount == account.key
            FilterChip(
                selected = selected,
                onClick = { onSelectAccount(if (selected) null else account.key) },
                label = { Text(account.label) },
            )
        }
    }
}

@Composable
private fun BusinessNumbersCard(
    summary: BusinessSummary,
    amountText: (Paise) -> String,
) {
    Surface(
        color = TrackColors.Surface,
        shape = CardShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Money in",
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
                AnimatedAmountText(
                    text = amountText(summary.takingsPaise),
                    style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                    color = TrackColors.IncomeGreen,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Settlements and other money in",
                    style = MaterialTheme.typography.labelSmall,
                    color = TrackColors.TextSecondary,
                )
            }
            HorizontalDivider(color = TrackColors.Divider)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Costs",
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                    )
                    AnimatedAmountText(
                        text = amountText(summary.costsPaise),
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        color = TrackColors.TextPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Left after costs",
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                    )
                    AnimatedAmountText(
                        text = amountText(summary.netPaise),
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        color = if (summary.netPaise < 0L) TrackColors.ErrorRed else TrackColors.TextPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Text(
                text = "Wallet receipts are counted when they settle, so they are not added twice",
                style = MaterialTheme.typography.labelSmall,
                color = TrackColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun BusinessWarningRow(warnings: List<BusinessSettlementWarning>) {
    val text = if (warnings.size == 1) {
        val warning = warnings.single()
        "${settlementProviderLabel(warning.provider)} paid out ${warning.excessPercent}% more than " +
            "the wallet receipts for ${formatShortDayMonth(warning.receiptDate)} " +
            "(settled ${formatShortDayMonth(warning.settlementDate)})"
    } else {
        val maxPercent = warnings.maxOf { it.excessPercent }
        "${warnings.size} settlements paid out more than 5% above that day's wallet receipts (up to $maxPercent% more)"
    }
    Surface(
        color = TrackColors.Surface,
        shape = CardShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = TrackColors.WarningAmber,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun Modifier.longPressOpensTransaction(
    transactionId: Long?,
    onOpenTransaction: (Long) -> Unit,
): Modifier {
    if (transactionId == null) return this
    val haptics = LocalHapticFeedback.current
    val latestOnOpen by rememberUpdatedState(onOpenTransaction)
    return this.pointerInput(transactionId) {
        detectTapGestures(
            onLongPress = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                latestOnOpen(transactionId)
            },
        )
    }
}

@Composable
private fun BusinessDailySection(
    summary: BusinessSummary,
    monthLabel: String,
    amountText: (Paise) -> String,
    amountsHidden: Boolean,
    onOpenTransaction: (Long) -> Unit,
) {
    val maxReceiptPaise = remember(summary.entries) {
        summary.entries
            .filterIsInstance<BusinessReceiptDay>()
            .maxOfOrNull { it.receiptPaise }
            ?.coerceAtLeast(1L)
            ?: 1L
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Money in by day",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Text(
                text = "By wallet receipt date",
                style = MaterialTheme.typography.labelSmall,
                color = TrackColors.TextSecondary,
            )
        }
        if (summary.entries.isEmpty()) {
            EmptyStateCard(
                title = "No money in for $monthLabel",
                subtitle = "Wallet receipts and settlements will appear here.",
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                summary.entries.forEachIndexed { index, entry ->
                    val shape = groupedItemShape(index, summary.entries.size)
                    when (entry) {
                        is BusinessReceiptDay -> BusinessReceiptDayRow(
                            day = entry,
                            maxReceiptPaise = maxReceiptPaise,
                            shape = shape,
                            amountText = amountText,
                            amountsHidden = amountsHidden,
                            onOpenTransaction = onOpenTransaction,
                        )

                        is BusinessSettlementLine -> BusinessSettlementLineRow(
                            line = entry,
                            shape = shape,
                            amountText = amountText,
                            onOpenTransaction = onOpenTransaction,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BusinessReceiptDayRow(
    day: BusinessReceiptDay,
    maxReceiptPaise: Paise,
    shape: RoundedCornerShape,
    amountText: (Paise) -> String,
    amountsHidden: Boolean,
    onOpenTransaction: (Long) -> Unit,
) {
    Surface(
        color = TrackColors.Surface,
        shape = shape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier
            .fillMaxWidth()
            .longPressOpensTransaction(day.sampleTxnId, onOpenTransaction),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.width(52.dp)) {
                    Text(
                        text = formatShortDayMonth(day.date),
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                        maxLines = 1,
                    )
                    Text(
                        text = settlementProviderLabel(day.provider),
                        style = MaterialTheme.typography.labelSmall,
                        color = TrackColors.TextSecondary,
                        maxLines = 1,
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 8.dp),
                ) {
                    AnimatedAmountText(
                        text = amountText(day.receiptPaise),
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                        maxLines = 1,
                    )
                    Text(
                        text = if (day.receiptCount == 1) "1 receipt" else "${day.receiptCount} receipts",
                        style = MaterialTheme.typography.labelSmall,
                        color = TrackColors.TextSecondary,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(6.dp))
                    val fraction = (day.receiptPaise.toFloat() / maxReceiptPaise.toFloat()).coerceIn(0.04f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(TrackColors.SurfaceVariant),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .fillMaxHeight()
                                .background(TrackColors.TextSecondary.copy(alpha = 0.55f)),
                        )
                    }
                }
                day.settlement?.let { settlement ->
                    Column(
                        modifier = Modifier.padding(start = 8.dp),
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text(
                            text = formatShortDayMonth(settlement.date),
                            style = MaterialTheme.typography.labelSmall,
                            color = TrackColors.TextSecondary,
                            maxLines = 1,
                        )
                        AnimatedAmountText(
                            text = amountText(settlement.amountPaise),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Medium,
                            color = TrackColors.TextSecondary,
                            maxLines = 1,
                            contentAlignment = Alignment.TopEnd,
                        )
                    }
                }
            }
            val (statusText, statusColor) = when (day.status) {
                BusinessSettlementStatus.SETTLED -> "Settled" to TrackColors.IncomeGreen
                BusinessSettlementStatus.DIFFERS -> {
                    val gapPaise = abs(day.gapPaise ?: 0L)
                    val text = if (amountsHidden) {
                        "Settlement differs"
                    } else {
                        "Settlement differs by ${formatInrPaise(gapPaise)}"
                    }
                    text to TrackColors.WarningAmber
                }

                BusinessSettlementStatus.NOT_SETTLED -> "Not settled yet" to TrackColors.WarningAmber
                BusinessSettlementStatus.AWAITING -> "Awaiting settlement" to TrackColors.TextSecondary
            }
            AnimatedAmountText(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = statusColor,
                modifier = Modifier.padding(start = 60.dp, top = 6.dp),
            )
        }
    }
}

@Composable
private fun BusinessSettlementLineRow(
    line: BusinessSettlementLine,
    shape: RoundedCornerShape,
    amountText: (Paise) -> String,
    onOpenTransaction: (Long) -> Unit,
) {
    Surface(
        color = TrackColors.Surface,
        shape = shape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier
            .fillMaxWidth()
            .longPressOpensTransaction(line.transactionId, onOpenTransaction),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatShortDayMonth(line.date),
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
                maxLines = 1,
                modifier = Modifier.width(52.dp),
            )
            Text(
                text = "${settlementProviderLabel(line.provider)} settlement",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp),
            )
            AnimatedAmountText(
                text = amountText(line.amountPaise),
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
                maxLines = 1,
                contentAlignment = Alignment.TopEnd,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun BusinessCostsSection(
    summary: BusinessSummary,
    monthLabel: String,
    amountText: (Paise) -> String,
    onOpenTransaction: (Long) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Costs",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Text(
                text = "Payments out of business accounts",
                style = MaterialTheme.typography.labelSmall,
                color = TrackColors.TextSecondary,
            )
        }
        if (summary.topPayees.isEmpty() && summary.topCategories.isEmpty()) {
            EmptyStateCard(
                title = "No costs for $monthLabel",
                subtitle = "Payments out of business accounts will appear here.",
            )
            return
        }
        if (summary.topPayees.isNotEmpty()) {
            Text(
                text = "Top payees",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextSecondary,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                summary.topPayees.forEachIndexed { index, bucket ->
                    BusinessCostBucketRow(
                        bucket = bucket,
                        countNoun = "payment",
                        shape = groupedItemShape(index, summary.topPayees.size),
                        amountText = amountText,
                        onOpenTransaction = onOpenTransaction,
                    )
                }
            }
        }
        if (summary.topCategories.isNotEmpty()) {
            Text(
                text = "Top categories",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextSecondary,
                modifier = if (summary.topPayees.isNotEmpty()) Modifier.padding(top = 4.dp) else Modifier,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                summary.topCategories.forEachIndexed { index, bucket ->
                    BusinessCostBucketRow(
                        bucket = bucket,
                        countNoun = "debit",
                        shape = groupedItemShape(index, summary.topCategories.size),
                        amountText = amountText,
                        onOpenTransaction = onOpenTransaction,
                    )
                }
            }
        }
    }
}

@Composable
private fun BusinessCostBucketRow(
    bucket: BusinessCostBucket,
    countNoun: String,
    shape: RoundedCornerShape,
    amountText: (Paise) -> String,
    onOpenTransaction: (Long) -> Unit,
) {
    Surface(
        color = TrackColors.Surface,
        shape = shape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier
            .fillMaxWidth()
            .longPressOpensTransaction(bucket.sampleTxnId, onOpenTransaction),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = bucket.label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                AnimatedAmountText(
                    text = amountText(bucket.amountPaise),
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                    maxLines = 1,
                    contentAlignment = Alignment.TopEnd,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val fraction = (bucket.sharePercent.coerceIn(0, 100)) / 100f
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(TrackColors.SurfaceVariant),
                ) {
                    if (fraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .fillMaxHeight()
                                .background(TrackColors.TextSecondary.copy(alpha = 0.55f)),
                        )
                    }
                }
                Text(
                    text = if (bucket.count == 1) "1 $countNoun" else "${bucket.count} ${countNoun}s",
                    style = MaterialTheme.typography.labelSmall,
                    color = TrackColors.TextSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}
