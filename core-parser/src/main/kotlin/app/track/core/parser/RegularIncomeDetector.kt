package app.track.core.parser

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.min

enum class RegularIncomeCadence {
    MONTHLY,
    WEEKLY,
}

data class RegularIncomeRow(
    val id: Long,
    val amountPaise: Paise,
    val dateMs: Long,
    val transactionType: String? = null,
    val transactionCategory: String? = null,
    val category: String? = null,
    val pos: String? = null,
    val entry: String? = null,
    val pan: String? = null,
    val linkKind: String? = null,
    val linkedTxnId: Long? = null,
)

data class RegularIncomeCandidate(
    val payerKey: String,
    val displayName: String,
    val cadence: RegularIncomeCadence,
    val typicalPaise: Paise,
    val hitCount: Int,
    val txnIds: List<Long>,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val score: Int,
)

/**
 * Finds payers who send a similar credit on a monthly or weekly rhythm.
 *
 * Only credits with a pos take part. Refunds, peer returns, cashback/rewards,
 * self or own-account transfers, card repayments, wallet top-ups, settlements,
 * receipts, interest and duplicate notices never count. A credit is also
 * skipped when a non-credit row mirrors it (same amount and entry, same PAN
 * last4 when both known, within 10 minutes) or when its pos carries a digit
 * run of at least 9 digits ending in the credit's own PAN last4. Callers remove
 * business-scope rows before calling.
 *
 * Monthly gaps track the calendar month (same date next month ±3 days);
 * weekly gaps are 6–8 days. Extra credits from the same payer that do not fit
 * the cadence and amount band are skipped. At least 3 hits must fit the cadence
 * and sit within ±10% of the chain's median amount (±30% for known payout
 * senders matched on word boundaries), the median must be at least ₹1,000, and
 * the last hit must be within 62 days (monthly) or 21 days (weekly) of
 * [detect]'s now. Higher scores mean more hits and a more recent last hit;
 * output is sorted by score descending.
 */
object RegularIncomeDetector {
    const val MIN_TYPICAL_PAISE = 100_000L
    const val MIN_HITS = 3
    const val MONTHLY_DRIFT_DAYS = 3L
    const val WEEKLY_MIN_GAP_DAYS = 6L
    const val WEEKLY_MAX_GAP_DAYS = 8L
    const val MONTHLY_ACTIVE_DAYS = 62L
    const val WEEKLY_ACTIVE_DAYS = 21L
    const val AMOUNT_BAND_PERCENT = 10L
    const val PAYOUT_AMOUNT_BAND_PERCENT = 30L
    const val MIRROR_WINDOW_MS = 10L * 60L * 1000L
    const val MIN_ACCOUNT_DIGITS = 9

    private val creditTypes = setOf("credit", "upi_credit")
    private val excludedTransactionCategories = setOf(
        "refund",
        "interest",
        "rewards",
        "reward",
        "cashback",
        "card_repayment",
        "card_bill_payment",
        "self_transfer",
        "wallet_topup",
    )
    private val excludedCategories = setOf(
        Categories.REWARDS,
        Categories.SELF_TRANSFER,
        Categories.INTEREST,
        Categories.REFUND,
        Categories.TRANSFERS,
    ).mapTo(HashSet()) { it.lowercase() }
    private val excludedLinkKinds = setOf(
        LinkKinds.REFUND,
        LinkKinds.PEER_RETURN,
        LinkKinds.SELF_TRANSFER,
        LinkKinds.CARD_REPAYMENT,
        LinkKinds.WALLET_TOPUP,
        LinkKinds.DUPLICATE_NOTICE,
        LinkKinds.SETTLEMENT,
    )
    private val payoutSenderPatterns = listOf("stripe", "paypal", "payoneer", "wise", "github", "upwork", "adsense")
        .map { token ->
            Regex("""(?<![a-z0-9])${Regex.escape(token)}(?![a-z0-9])""", RegexOption.IGNORE_CASE)
        }
    private val cashbackRegex = Regex("""\bcash\s?back\b""", RegexOption.IGNORE_CASE)
    private val interestRegex = Regex("""\binterest\b|\bint\s+pd\b""", RegexOption.IGNORE_CASE)
    private val accountDigitRunRegex = Regex("""\d{${MIN_ACCOUNT_DIGITS},}""")
    private val whitespaceRegex = Regex("""\s+""")

    /**
     * Amount-indexed view of the non-credit rows in one input set, used to spot
     * mirrored own-account transfers: a credit is skipped when a non-credit row
     * has the same amount and entry (and the same PAN last4 when both are
     * known) within [MIRROR_WINDOW_MS]. Building it once makes each lookup a
     * single map access plus the rows sharing that amount.
     */
    class MirrorIndex(rows: List<RegularIncomeRow>) {
        private val nonCreditsByAmount: Map<Paise, List<RegularIncomeRow>> =
            rows.filter { it.transactionType !in creditTypes }
                .groupBy { it.amountPaise }

        fun hasMirror(credit: RegularIncomeRow): Boolean {
            if (credit.transactionType !in creditTypes) return false
            val entry = entryKey(credit.entry) ?: return false
            val candidates = nonCreditsByAmount[credit.amountPaise] ?: return false
            val creditPan = panLast4(credit.pan)
            for (other in candidates) {
                if (entryKey(other.entry) != entry) continue
                if (abs(other.dateMs - credit.dateMs) > MIRROR_WINDOW_MS) continue
                val otherPan = panLast4(other.pan)
                if (creditPan != null && otherPan != null && creditPan != otherPan) continue
                return true
            }
            return false
        }
    }

    /**
     * True when [row] is a credit the regular-income matcher may treat as
     * income: a credit type with a usable pos, not a refund, reward, interest,
     * transfer, card repayment, wallet top-up, settlement, receipt or duplicate,
     * and whose pos does not carry an account number ending in its own PAN last4.
     * Mirrored own-account transfers are checked by the [MirrorIndex] overload.
     */
    fun isEligibleCredit(row: RegularIncomeRow): Boolean {
        if (row.amountPaise <= 0L) return false
        if (row.transactionType !in creditTypes) return false
        val pos = normalizeDisplay(row.pos) ?: return false
        if (Categories.merchantKey(pos) == null) return false
        if (row.linkKind in excludedLinkKinds) return false
        val txnCategory = row.transactionCategory?.trim()?.lowercase().orEmpty()
        if (txnCategory in excludedTransactionCategories) return false
        if (txnCategory.endsWith("_settlement") || txnCategory.endsWith("_receipt")) return false
        val category = row.category?.trim()?.lowercase().orEmpty()
        if (category in excludedCategories) return false
        if (cashbackRegex.containsMatchIn(pos) || cashbackRegex.containsMatchIn(category)) return false
        if (interestRegex.containsMatchIn(pos)) return false
        if (posCarriesOwnAccountNumber(pos, row.pan)) return false
        return true
    }

    fun isEligibleCredit(row: RegularIncomeRow, mirrors: MirrorIndex): Boolean =
        isEligibleCredit(row) && !mirrors.hasMirror(row)

    fun detect(
        rows: List<RegularIncomeRow>,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<RegularIncomeCandidate> {
        val today = dayOf(nowMs, zone)
        val mirrors = MirrorIndex(rows)
        val groups = LinkedHashMap<String, MutableList<RegularIncomeRow>>()
        for (row in rows) {
            if (dayOf(row.dateMs, zone).isAfter(today)) continue
            if (!isEligibleCredit(row, mirrors)) continue
            val key = Categories.merchantKey(row.pos) ?: continue
            groups.getOrPut(key) { ArrayList() } += row
        }
        val candidates = ArrayList<RegularIncomeCandidate>(groups.size)
        for ((payerKey, payerRows) in groups) {
            val sorted = payerRows.sortedWith(compareBy({ it.dateMs }, { it.id }))
            val payout = payerRows.any { row ->
                isPayoutSender(payerKey, normalizeDisplay(row.pos).orEmpty())
            }
            val bandPercent = if (payout) PAYOUT_AMOUNT_BAND_PERCENT else AMOUNT_BAND_PERCENT
            val monthly = bestChain(sorted, zone, today, RegularIncomeCadence.MONTHLY, bandPercent)
            val weekly = bestChain(sorted, zone, today, RegularIncomeCadence.WEEKLY, bandPercent)
            val chosen: Pair<RegularIncomeCadence, List<RegularIncomeRow>> = when {
                monthly == null && weekly == null -> continue
                monthly == null -> RegularIncomeCadence.WEEKLY to weekly!!
                weekly == null -> RegularIncomeCadence.MONTHLY to monthly
                weekly.size > monthly.size -> RegularIncomeCadence.WEEKLY to weekly
                monthly.size > weekly.size -> RegularIncomeCadence.MONTHLY to monthly
                weekly.last().dateMs > monthly.last().dateMs -> RegularIncomeCadence.WEEKLY to weekly
                else -> RegularIncomeCadence.MONTHLY to monthly
            }
            val (cadence, chain) = chosen
            val typical = medianPaise(chain.map { it.amountPaise })
            if (typical < MIN_TYPICAL_PAISE) continue
            candidates += RegularIncomeCandidate(
                payerKey = payerKey,
                displayName = normalizeDisplay(chain.last().pos) ?: payerKey,
                cadence = cadence,
                typicalPaise = typical,
                hitCount = chain.size,
                txnIds = chain.map { it.id },
                firstSeenMs = chain.first().dateMs,
                lastSeenMs = chain.last().dateMs,
                score = scoreFor(chain.size, cadence, chain.last().dateMs, today, zone),
            )
        }
        return candidates.sortedWith(
            compareByDescending<RegularIncomeCandidate> { it.score }
                .thenByDescending { it.lastSeenMs }
                .thenBy { it.payerKey },
        )
    }

    /**
     * Rows of one payer that fit the cadence and amount band form a subsequence:
     * an extra credit between two regular hits (a bonus, a small family transfer,
     * a split credit) is skipped instead of splitting the chain. From each start
     * row the chain is extended greedily to the closest-amount row whose gap
     * from the current chain end fits the cadence, then validated against the
     * chain median. [rows] must be sorted by date and id.
     */
    private fun bestChain(
        rows: List<RegularIncomeRow>,
        zone: ZoneId,
        today: LocalDate,
        cadence: RegularIncomeCadence,
        bandPercent: Long,
    ): List<RegularIncomeRow>? {
        var best: List<RegularIncomeRow>? = null
        for (startIndex in rows.indices) {
            val start = rows[startIndex]
            if (start.amountPaise * (100L + bandPercent) < MIN_TYPICAL_PAISE * 100L) continue
            val chain = ArrayList<RegularIncomeRow>()
            chain += start
            var cursor = startIndex
            while (true) {
                val end = chain.last()
                var chosenIndex = -1
                var chosenDistance = Long.MAX_VALUE
                for (index in cursor + 1 until rows.size) {
                    val candidate = rows[index]
                    val status = gapStatus(end, candidate, zone, cadence)
                    if (status < 0) continue
                    if (status > 0) break
                    if (!withinBand(candidate.amountPaise, start.amountPaise, bandPercent)) continue
                    val distance = abs(candidate.amountPaise - start.amountPaise)
                    if (distance < chosenDistance) {
                        chosenDistance = distance
                        chosenIndex = index
                    }
                }
                if (chosenIndex < 0) break
                chain += rows[chosenIndex]
                cursor = chosenIndex
            }
            if (chain.size < MIN_HITS) continue
            if (!isActive(chain.last().dateMs, cadence, today, zone)) continue
            val median = medianPaise(chain.map { it.amountPaise })
            if (median < MIN_TYPICAL_PAISE) continue
            if (chain.any { !withinBand(it.amountPaise, median, bandPercent) }) continue
            if (best == null || chain.size > best.size ||
                (chain.size == best.size && chain.last().dateMs > best.last().dateMs)
            ) {
                best = chain.toList()
            }
        }
        return best
    }

    /** -1 when the gap is below the cadence window, 0 inside it, 1 above it. */
    private fun gapStatus(
        previous: RegularIncomeRow,
        next: RegularIncomeRow,
        zone: ZoneId,
        cadence: RegularIncomeCadence,
    ): Int {
        val previousDay = dayOf(previous.dateMs, zone)
        val nextDay = dayOf(next.dateMs, zone)
        val gap = ChronoUnit.DAYS.between(previousDay, nextDay)
        return when (cadence) {
            RegularIncomeCadence.WEEKLY -> when {
                gap < WEEKLY_MIN_GAP_DAYS -> -1
                gap > WEEKLY_MAX_GAP_DAYS -> 1
                else -> 0
            }
            RegularIncomeCadence.MONTHLY -> {
                val calendarMonth = ChronoUnit.DAYS.between(previousDay, previousDay.plusMonths(1))
                when {
                    gap < calendarMonth - MONTHLY_DRIFT_DAYS -> -1
                    gap > calendarMonth + MONTHLY_DRIFT_DAYS -> 1
                    else -> 0
                }
            }
        }
    }

    private fun isActive(
        lastSeenMs: Long,
        cadence: RegularIncomeCadence,
        today: LocalDate,
        zone: ZoneId,
    ): Boolean {
        val daysSince = ChronoUnit.DAYS.between(dayOf(lastSeenMs, zone), today)
        val window = when (cadence) {
            RegularIncomeCadence.MONTHLY -> MONTHLY_ACTIVE_DAYS
            RegularIncomeCadence.WEEKLY -> WEEKLY_ACTIVE_DAYS
        }
        return daysSince in 0..window
    }

    private fun scoreFor(
        hitCount: Int,
        cadence: RegularIncomeCadence,
        lastSeenMs: Long,
        today: LocalDate,
        zone: ZoneId,
    ): Int {
        val daysSince = ChronoUnit.DAYS.between(dayOf(lastSeenMs, zone), today).coerceAtLeast(0)
        val window = when (cadence) {
            RegularIncomeCadence.MONTHLY -> MONTHLY_ACTIVE_DAYS
            RegularIncomeCadence.WEEKLY -> WEEKLY_ACTIVE_DAYS
        }
        val recency = ((window - daysSince).coerceAtLeast(0) * 10 / window).toInt()
        return 40 + min(hitCount, 10) * 5 + recency
    }

    private fun withinBand(amountPaise: Paise, medianPaise: Paise, percent: Long): Boolean =
        abs(amountPaise - medianPaise) * 100L <= medianPaise * percent

    private fun isPayoutSender(payerKey: String, displayName: String): Boolean =
        payoutSenderPatterns.any { pattern ->
            pattern.containsMatchIn(payerKey) || pattern.containsMatchIn(displayName)
        }

    private fun medianPaise(values: Collection<Paise>): Paise {
        if (values.isEmpty()) return 0L
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[middle]
        } else {
            (sorted[middle - 1] + sorted[middle]) / 2L
        }
    }

    private fun dayOf(ms: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    private fun normalizeDisplay(pos: String?): String? =
        pos?.trim()?.replace(whitespaceRegex, " ")?.takeIf { it.isNotEmpty() }

    private fun entryKey(entry: String?): String? =
        entry?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    private fun panLast4(pan: String?): String? =
        pan?.filter(Char::isDigit)?.takeIf { it.isNotEmpty() }?.takeLast(4)

    private fun posCarriesOwnAccountNumber(pos: String, pan: String?): Boolean {
        val last4 = panLast4(pan) ?: return false
        return accountDigitRunRegex.findAll(pos).any { it.value.endsWith(last4) }
    }
}
