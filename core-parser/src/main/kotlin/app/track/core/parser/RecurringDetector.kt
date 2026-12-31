package app.track.core.parser

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

enum class RecurringCadence {
    WEEKLY,
    MONTHLY,
}

data class RecurringCandidateTxn(
    val id: Long,
    val entry: String,
    val pos: String?,
    val amountPaise: Paise,
    val dateMs: Long,
    val smsType: String = "transaction",
    val transactionType: String? = null,
    val transactionCategory: String? = null,
    val category: String? = null,
    val linkKind: String? = null,
    val excludeFromExpense: Boolean = false,
)

data class DetectedRecurringPayment(
    val merchantKey: String,
    val title: String,
    val cadence: RecurringCadence,
    val typicalAmountPaise: Paise,
    val category: String?,
    val entry: String,
    val lastPaidMs: Long,
    val nextDueMs: Long,
    val occurrenceCount: Int,
    val isAutoPay: Boolean,
)

/**
 * Pure detector that surfaces monthly and weekly recurring payments from transaction history
 * so users can convert them into bill/payment reminders in one tap.
 */
object RecurringDetector {

    private val excludedLinkKinds = setOf(
        LinkKinds.DUPLICATE_NOTICE,
        LinkKinds.UNCONFIRMED_RESOLVED,
        LinkKinds.SELF_TRANSFER,
        LinkKinds.CARD_REPAYMENT,
        LinkKinds.BILL_CONFIRMATION,
        LinkKinds.BILL_SETTLED,
    )
    private val excludedTxnTypes = setOf(
        "internal_transfer",
        "card_bill_payment",
        "upi_credit",
        "credit",
    )
    private val excludedTxnCategories = setOf(
        "refund",
        "upcoming",
        "unconfirmed",
        "informational",
    )
    private val genericMerchantKeys = setOf(
        "bank",
        "upi",
        "transfer",
        "payment",
        "card",
        "debit card",
        "credit card",
        "atm cash withdrawal",
        "slice",
        "cred",
        "paytm",
        "phonepe",
        "gpay",
        "google pay",
        "amazon pay",
    )

    fun detect(
        transactions: List<RecurringCandidateTxn>,
        existingKeys: Set<String> = emptySet(),
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<DetectedRecurringPayment> {
        val grouped = transactions
            .asSequence()
            .filter(::isEligible)
            .mapNotNull { tx ->
                val key = Categories.merchantKey(tx.pos) ?: return@mapNotNull null
                if (key in genericMerchantKeys || key in existingKeys) return@mapNotNull null
                key to tx
            }
            .groupBy({ it.first }, { it.second })

        val results = mutableListOf<DetectedRecurringPayment>()
        for ((key, txns) in grouped) {
            val byDay = txns
                .groupBy { Instant.ofEpochMilli(it.dateMs).atZone(zone).toLocalDate() }
                .entries
                .sortedBy { it.key }
                .map { (day, dayTxns) -> day to dayTxns.maxBy { it.dateMs } }

            if (byDay.size < 2) continue

            val dates = byDay.map { it.first }
            val cycleAmounts = byDay.map { it.second.amountPaise }
            val gaps = (1 until dates.size).map { idx -> ChronoUnit.DAYS.between(dates[idx - 1], dates[idx]) }
            val sortedGaps = gaps.sorted()
            val medianGap = sortedGaps[sortedGaps.size / 2]
            val hasAutoPay = byDay.any { (_, tx) -> tx.transactionCategory == "autopay" }
            val latest = byDay.last().second

            val cadence = when {
                medianGap in 6L..8L && dates.size >= 3 && gaps.all { abs(it - medianGap) <= 2L } ->
                    RecurringCadence.WEEKLY

                medianGap in 25L..35L && isMonthlyPattern(cycleAmounts, dates, gaps, medianGap) ->
                    RecurringCadence.MONTHLY

                else -> null
            } ?: continue

            val nextDueDate = when (cadence) {
                RecurringCadence.WEEKLY -> advanceWeeklyDueDate(dates.last(), today)
                RecurringCadence.MONTHLY -> advanceMonthlyDueDate(dates, today)
            }

            results += DetectedRecurringPayment(
                merchantKey = key,
                title = latest.pos?.trim()?.takeIf { it.isNotEmpty() } ?: key,
                cadence = cadence,
                typicalAmountPaise = medianAmount(cycleAmounts),
                category = latest.category,
                entry = latest.entry,
                lastPaidMs = latest.dateMs,
                nextDueMs = nextDueDate.atStartOfDay(zone).toInstant().toEpochMilli(),
                occurrenceCount = byDay.size,
                isAutoPay = hasAutoPay,
            )
        }

        return results.sortedWith(
            compareByDescending<DetectedRecurringPayment> { it.isAutoPay }
                .thenBy { it.nextDueMs }
                .thenByDescending { it.occurrenceCount }
                .thenBy { it.title },
        )
    }

    private fun isEligible(tx: RecurringCandidateTxn): Boolean {
        if (tx.amountPaise <= 0L || tx.dateMs <= 0L) return false
        if (tx.excludeFromExpense) return false
        if (tx.smsType != "transaction") return false
        if (tx.linkKind in excludedLinkKinds) return false
        if (tx.transactionType in excludedTxnTypes) return false
        if (tx.transactionCategory in excludedTxnCategories) return false
        if (tx.category == Categories.SELF_TRANSFER) return false
        return true
    }

    private fun isMonthlyPattern(
        amounts: List<Paise>,
        dates: List<LocalDate>,
        gaps: List<Long>,
        medianGap: Long,
    ): Boolean {
        val distinctMonths = dates.map { YearMonth.from(it) }.distinct().size
        if (distinctMonths < 2) return false
        val amountsStable = amountsWithinQuarter(amounts)
        if (dates.size == 2) {
            if (gaps.single() !in 25L..35L) return false
            return amountsStable
        }
        if (!amountsStable && distinctMonths < 3) return false
        return gaps.count { abs(it - medianGap) <= 6L } >= gaps.size - 1
    }

    private fun amountsWithinQuarter(amounts: List<Paise>): Boolean {
        val max = amounts.maxOrNull() ?: return false
        return max > 0L && amounts.all { max - it <= max / 4 }
    }

    /** Median amount; an even count averages the two middle amounts with half-up rounding. */
    private fun medianAmount(amounts: List<Paise>): Paise {
        val sorted = amounts.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid] + 1L) / 2L
        }
    }

    private fun advanceWeeklyDueDate(lastDate: LocalDate, today: LocalDate): LocalDate {
        var next = lastDate.plusWeeks(1)
        val floor = today.minusDays(2)
        while (next.isBefore(floor)) {
            next = next.plusWeeks(1)
        }
        return next
    }

    private fun advanceMonthlyDueDate(dates: List<LocalDate>, today: LocalDate): LocalDate {
        val sortedDays = dates.map { it.dayOfMonth }.sorted()
        val typicalDay = sortedDays[(sortedDays.size - 1) / 2]
        val lastMonth = YearMonth.from(dates.last())
        var targetMonth = lastMonth.plusMonths(1)
        val floor = today.minusDays(2)
        var candidate = targetMonth.atDay(typicalDay.coerceAtMost(targetMonth.lengthOfMonth()))
        while (candidate.isBefore(floor)) {
            targetMonth = targetMonth.plusMonths(1)
            candidate = targetMonth.atDay(typicalDay.coerceAtMost(targetMonth.lengthOfMonth()))
        }
        return candidate
    }
}
