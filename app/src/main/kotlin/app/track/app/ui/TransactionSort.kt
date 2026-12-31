package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.Paise
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

enum class TransactionSort(
    val label: String,
    val controlLabel: String = label,
) {
    NEWEST_FIRST("Newest first"),
    OLDEST_FIRST("Oldest first"),
    HIGHEST_SPEND("Highest spend"),
    LOWEST_SPEND("Lowest spend"),
    TOP_SPENDING_WEEKS("Top spending weeks", controlLabel = "Top weeks"),
    ;

    val spendsOnly: Boolean
        get() = this == HIGHEST_SPEND || this == LOWEST_SPEND || this == TOP_SPENDING_WEEKS

    /** Newest and oldest keep day groups. */
    val groupsByDay: Boolean
        get() = this == NEWEST_FIRST || this == OLDEST_FIRST
}

internal fun transactionSortFromSavedName(name: String?): TransactionSort = when (name) {
    "BIGGEST_FIRST" -> TransactionSort.HIGHEST_SPEND
    "SMALLEST_FIRST" -> TransactionSort.LOWEST_SPEND
    else -> TransactionSort.entries.firstOrNull { it.name == name } ?: TransactionSort.NEWEST_FIRST
}

internal fun isSpendCompatibleTypeFilter(filter: TxFilter): Boolean =
    filter == TxFilter.ALL || filter == TxFilter.SPENDS

internal fun typeFilterAfterSortChoice(current: TxFilter, chosenSort: TransactionSort): TxFilter =
    if (chosenSort.spendsOnly && !isSpendCompatibleTypeFilter(current)) TxFilter.ALL else current

internal fun sortAfterTypeFilterChoice(currentSort: TransactionSort, chosenFilter: TxFilter): TransactionSort =
    if (currentSort.spendsOnly && !isSpendCompatibleTypeFilter(chosenFilter)) {
        TransactionSort.NEWEST_FIRST
    } else {
        currentSort
    }

internal fun newestFirstTransactionComparator(zone: ZoneId): Comparator<TransactionEntity> =
    compareByDescending<TransactionEntity> {
        Instant.ofEpochMilli(it.dateMs).atZone(zone).toLocalDate().toEpochDay()
    }.thenByDescending {
        effectiveTimeMs(it)
    }.thenByDescending { it.id }

/** Date orders only; spending orders use [rankedSpendingTransactions] and [spendingWeeks]. */
fun sortTransactions(
    transactions: List<TransactionEntity>,
    sort: TransactionSort,
    zone: ZoneId = ZoneId.systemDefault(),
): List<TransactionEntity> = when (sort) {
    TransactionSort.OLDEST_FIRST -> transactions.sortedWith(
        compareBy<TransactionEntity> {
            Instant.ofEpochMilli(it.dateMs).atZone(zone).toLocalDate().toEpochDay()
        }.thenBy {
            effectiveTimeMs(it)
        }.thenBy { it.id },
    )
    else -> transactions.sortedWith(newestFirstTransactionComparator(zone))
}

internal data class SpendingRow(
    val tx: TransactionEntity,
    val countedPaise: Paise,
)

internal data class RankedSpendingRow(
    val rank: Int,
    val row: SpendingRow,
)

internal data class SpendingWeek(
    val rank: Int,
    val weekStart: LocalDate,
    val rangeStart: LocalDate,
    val rangeEnd: LocalDate,
    val totalPaise: Paise,
    val rows: List<SpendingRow>,
)

internal data class RenderedSpendingWeek(
    val week: SpendingWeek,
    val rows: List<SpendingRow>,
)

internal data class SpendingPeriodBounds(
    val start: LocalDate?,
    val end: LocalDate?,
)

private fun spendingRowComparator(
    descending: Boolean,
    zone: ZoneId,
): Comparator<SpendingRow> {
    val newest = newestFirstTransactionComparator(zone)
    return Comparator { first, second ->
        val byCounted = if (descending) {
            second.countedPaise.compareTo(first.countedPaise)
        } else {
            first.countedPaise.compareTo(second.countedPaise)
        }
        if (byCounted != 0) byCounted else newest.compare(first.tx, second.tx)
    }
}

internal fun rankedSpendingTransactions(
    transactions: List<TransactionEntity>,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>> = emptyMap(),
    sort: TransactionSort,
    zone: ZoneId = ZoneId.systemDefault(),
    excludedTransactionIds: Set<Long> = emptySet(),
): List<RankedSpendingRow> {
    require(sort == TransactionSort.HIGHEST_SPEND || sort == TransactionSort.LOWEST_SPEND)
    val descending = sort == TransactionSort.HIGHEST_SPEND
    val includedTxnIds = transactions.mapTo(HashSet()) { it.id }
    val rows = transactions.mapNotNull { tx ->
        countedSpendPaiseOrNull(
            tx,
            linkedChildrenByParentId,
            excludedTransactionIds,
            includedTxnIds,
        )?.let { counted ->
            SpendingRow(tx = tx, countedPaise = counted)
        }
    }
    return rows.sortedWith(spendingRowComparator(descending, zone))
        .mapIndexed { index, row -> RankedSpendingRow(rank = index + 1, row = row) }
}

internal fun spendingPeriodBounds(
    activeMonth: YearMonth,
    showAllMonths: Boolean,
    dateFilter: DateFilter,
    today: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
): SpendingPeriodBounds = when (dateFilter) {
    DateFilter.None -> if (showAllMonths) {
        SpendingPeriodBounds(start = null, end = null)
    } else {
        SpendingPeriodBounds(
            start = activeMonth.atDay(1),
            end = activeMonth.atEndOfMonth(),
        )
    }
    DateFilter.Last7Days -> SpendingPeriodBounds(start = today.minusDays(7), end = null)
    DateFilter.Last30Days -> SpendingPeriodBounds(start = today.minusDays(30), end = null)
    is DateFilter.Custom -> SpendingPeriodBounds(
        start = Instant.ofEpochMilli(dateFilter.startMs).atZone(zone).toLocalDate(),
        end = Instant.ofEpochMilli(dateFilter.endMs).atZone(zone).toLocalDate(),
    )
}

internal fun spendingWeeks(
    transactions: List<TransactionEntity>,
    linkedChildrenByParentId: Map<Long, List<TransactionEntity>> = emptyMap(),
    periodStart: LocalDate? = null,
    periodEnd: LocalDate? = null,
    zone: ZoneId = ZoneId.systemDefault(),
    excludedTransactionIds: Set<Long> = emptySet(),
): List<SpendingWeek> {
    val rowsByWeek = LinkedHashMap<LocalDate, MutableList<SpendingRow>>()
    val includedTxnIds = transactions.mapTo(HashSet()) { it.id }
    for (tx in transactions) {
        val date = Instant.ofEpochMilli(tx.dateMs).atZone(zone).toLocalDate()
        if (periodStart != null && date < periodStart) continue
        if (periodEnd != null && date > periodEnd) continue
        val counted = countedSpendPaiseOrNull(
            tx,
            linkedChildrenByParentId,
            excludedTransactionIds,
            includedTxnIds,
        ) ?: continue
        val weekStart = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        rowsByWeek.getOrPut(weekStart) { mutableListOf() }.add(
            SpendingRow(tx = tx, countedPaise = counted),
        )
    }
    val rowComparator = spendingRowComparator(descending = true, zone = zone)
    val weeks = rowsByWeek.entries.map { (weekStart, rows) ->
        val weekEnd = weekStart.plusDays(6)
        val rangeStart = if (periodStart != null && periodStart > weekStart) periodStart else weekStart
        val rangeEnd = if (periodEnd != null && periodEnd < weekEnd) periodEnd else weekEnd
        SpendingWeek(
            rank = 0,
            weekStart = weekStart,
            rangeStart = rangeStart,
            rangeEnd = rangeEnd,
            totalPaise = rows.sumOf { it.countedPaise },
            rows = rows.sortedWith(rowComparator),
        )
    }.sortedWith(
        compareByDescending<SpendingWeek> { it.totalPaise }
            .thenByDescending { it.weekStart },
    )
    return weeks.mapIndexed { index, week -> week.copy(rank = index + 1) }
}

/**
 * Limits rendered rows without changing a week's total or rank, which are computed
 * from all rows before paging.
 */
internal fun renderSpendingWeeks(
    weeks: List<SpendingWeek>,
    rowLimit: Int,
): List<RenderedSpendingWeek> {
    var remaining = rowLimit.coerceAtLeast(0)
    val result = ArrayList<RenderedSpendingWeek>()
    for (week in weeks) {
        if (remaining <= 0) break
        val rows = week.rows.take(remaining)
        if (rows.isNotEmpty()) {
            result += RenderedSpendingWeek(week = week, rows = rows)
            remaining -= rows.size
        }
    }
    return result
}

internal fun spendingWeekHeaderKey(weekStart: LocalDate): String = "week-header-$weekStart"

private val weekMonthAbbrevFmt = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
private val weekMonthLongFmt = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)

internal fun formatSpendingWeekRange(
    start: LocalDate,
    end: LocalDate,
    currentYear: Int,
): String {
    if (start == end) {
        val base = "${start.dayOfMonth} ${start.format(weekMonthAbbrevFmt)}"
        return if (start.year == currentYear) base else "$base ${start.year}"
    }
    if (start.year == end.year && start.month == end.month) {
        val base = "${start.dayOfMonth} – ${end.dayOfMonth} ${end.format(weekMonthAbbrevFmt)}"
        return if (start.year == currentYear) base else "$base ${end.year}"
    }
    if (start.year == end.year) {
        val base = "${start.dayOfMonth} ${start.format(weekMonthAbbrevFmt)} – " +
            "${end.dayOfMonth} ${end.format(weekMonthAbbrevFmt)}"
        return if (start.year == currentYear) base else "$base ${end.year}"
    }
    return "${start.dayOfMonth} ${start.format(weekMonthAbbrevFmt)} ${start.year} – " +
        "${end.dayOfMonth} ${end.format(weekMonthAbbrevFmt)} ${end.year}"
}

internal fun formatSpendingWeekAccessibilityRange(
    start: LocalDate,
    end: LocalDate,
    currentYear: Int,
): String {
    if (start == end) {
        val base = "${start.dayOfMonth} ${start.format(weekMonthLongFmt)}"
        return if (start.year == currentYear) base else "$base ${start.year}"
    }
    if (start.year == end.year && start.month == end.month) {
        val base = "${start.dayOfMonth} to ${end.dayOfMonth} ${end.format(weekMonthLongFmt)}"
        return if (start.year == currentYear) base else "$base ${end.year}"
    }
    if (start.year == end.year) {
        val base = "${start.dayOfMonth} ${start.format(weekMonthLongFmt)} to " +
            "${end.dayOfMonth} ${end.format(weekMonthLongFmt)}"
        return if (start.year == currentYear) base else "$base ${end.year}"
    }
    return "${start.dayOfMonth} ${start.format(weekMonthLongFmt)} ${start.year} to " +
        "${end.dayOfMonth} ${end.format(weekMonthLongFmt)} ${end.year}"
}

internal fun spendingWeekContentDescription(
    rank: Int,
    start: LocalDate,
    end: LocalDate,
    totalPaise: Paise,
    amountsHidden: Boolean = false,
    currentYear: Int = LocalDate.now().year,
): String {
    val range = formatSpendingWeekAccessibilityRange(start, end, currentYear)
    val total = if (amountsHidden) {
        "amount hidden"
    } else {
        "${formatInrPaiseSpoken(totalPaise)} rupees"
    }
    return "Number $rank, $range, $total"
}
