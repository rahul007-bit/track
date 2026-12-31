package app.track.core.parser

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.min

data class BusinessAccountRow(
    val entry: String,
    val pan: String?,
    val dateMs: Long,
    val amountPaise: Paise,
    val transactionType: String? = null,
    val transactionCategory: String? = null,
    val pos: String? = null,
)

data class BusinessAccountCandidate(
    val entry: String,
    val pan: String?,
    val score: Int,
    val reasons: List<String>,
    val settlementDays: Int = 0,
    val receiptDays: Int = 0,
    val medianPayersPerDay: Double = 0.0,
)

/**
 * Finds bank accounts that look like a shop or business rather than a personal account.
 *
 * Only these strong signals can qualify an account in the last 90 days:
 * - wallet settlement credits (`*_settlement`) on at least 8 distinct days, or
 * - mapped wallet receipts (`*_receipt`) on at least 15 distinct days with a median
 *   of at least 3 distinct payers per receipt day, or
 * - credits straight into the bank from at least 40 different payers over at least 20 days,
 *   with 3 or more payers on at least 5 of those days, or
 * - payouts from a payment gateway or card machine on at least 8 distinct days.
 *
 * Receipts arrive under the wallet entry (PhonePe / Google Pay), so they count for
 * the account that receives that provider's settlements only when exactly one
 * account receives them. Salary, refunds, family transfers, a personal
 * account's UPI credits, cheque payments alone and receipt streams with fewer payers never qualify.
 * Frequent clearing/cheque debits and many payers per day only add supporting score
 * and reasons.
 */
object BusinessAccountDetector {
    const val WINDOW_DAYS = 90
    const val MIN_SETTLEMENT_DAYS = 8
    const val MIN_RECEIPT_DAYS = 15
    const val MIN_MEDIAN_PAYERS = 3.0
    const val MIN_CLEARING_PAYMENTS = 5
    const val MIN_DIRECT_DAYS = 20
    const val MIN_DIRECT_PAYERS = 40
    const val MIN_DIRECT_BUSY_DAYS = 5
    const val MIN_GATEWAY_DAYS = 8

    private const val MIN_SUPPORTING_RECEIPT_DAYS = 5
    private const val BUSY_DAY_PAYERS = 3

    private val providerLabels = mapOf(
        "phonepe" to "PhonePe",
        "googlepay" to "Google Pay",
        "paytm" to "Paytm",
    )
    private val providerOrder = mapOf("phonepe" to 0, "googlepay" to 1, "paytm" to 2)
    private val creditTypes = setOf("credit", "upi_credit")
    private val clearingRegex = Regex("""(?i)\b(clg|clearing|cheque|chq)\b""")
    private val notIncomeCategories = setOf("refund", "cashback", "reward", "interest")
    private val gatewayRegex = Regex(
        """(?i)\b(razorpay|cashfree|payu|pine ?labs|bharatpe|ccavenue|instamojo|easebuzz|mswipe|ezetap|worldline)""",
    )
    private val gatewayLabels = mapOf(
        "razorpay" to "Razorpay",
        "cashfree" to "Cashfree",
        "payu" to "PayU",
        "pinelabs" to "Pine Labs",
        "bharatpe" to "BharatPe",
        "ccavenue" to "CCAvenue",
        "instamojo" to "Instamojo",
        "easebuzz" to "Easebuzz",
        "mswipe" to "Mswipe",
        "ezetap" to "Ezetap",
        "worldline" to "Worldline",
    )
    // Reference numbers differ on every payment and would make one payer look like many.
    private val referenceRegex = Regex("""\S*\d{4,}\S*""")
    private val whitespaceRegex = Regex("""\s+""")

    private data class AccountKey(val entry: String, val pan: String?)

    private class AccountActivity {
        val settlementDaysByProvider = HashMap<String, MutableSet<LocalDate>>()
        val directPayersByDay = HashMap<LocalDate, MutableSet<String>>()
        val gatewayDays = HashMap<String, MutableSet<LocalDate>>()
        var clearingPayments = 0
    }

    private class ReceiptActivity {
        val payersByDay = HashMap<LocalDate, MutableSet<String>>()
        val daysByProvider = HashMap<String, MutableSet<LocalDate>>()
    }

    fun findCandidates(
        rows: List<BusinessAccountRow>,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<BusinessAccountCandidate> {
        fun dayOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val today = dayOf(nowMs)
        val startDay = today.minusDays(WINDOW_DAYS.toLong())
        fun inWindow(row: BusinessAccountRow): Boolean {
            val day = dayOf(row.dateMs)
            return !day.isBefore(startDay) && !day.isAfter(today)
        }

        val accounts = LinkedHashMap<AccountKey, AccountActivity>()
        val receiptRows = ArrayList<Pair<String, BusinessAccountRow>>()

        for (row in rows) {
            val receiptProvider = providerOf(row.transactionCategory, "_receipt")
            if (receiptProvider != null) {
                if (inWindow(row)) receiptRows += receiptProvider to row
                continue
            }
            if (row.amountPaise <= 0L || !inWindow(row)) continue
            val key = AccountKey(row.entry, row.pan?.takeIf { it.isNotBlank() })
            val settlementProvider = providerOf(row.transactionCategory, "_settlement")
            if (settlementProvider != null) {
                val activity = accounts.getOrPut(key) { AccountActivity() }
                activity.settlementDaysByProvider
                    .getOrPut(settlementProvider) { HashSet() }
                    .add(dayOf(row.dateMs))
                continue
            }
            if (row.transactionType in creditTypes) {
                if (row.transactionCategory?.trim()?.lowercase() in notIncomeCategories) continue
                val payer = normalizePayer(row.pos?.replace(referenceRegex, " ")) ?: continue
                val activity = accounts.getOrPut(key) { AccountActivity() }
                val gateway = gatewayRegex.find(payer)?.groupValues?.get(1)?.replace(" ", "")
                if (gateway != null) {
                    activity.gatewayDays.getOrPut(gateway) { HashSet() }.add(dayOf(row.dateMs))
                } else {
                    activity.directPayersByDay.getOrPut(dayOf(row.dateMs)) { HashSet() }.add(payer)
                }
                continue
            }
            val pos = row.pos?.trim().orEmpty()
            if (pos.isEmpty() || !clearingRegex.containsMatchIn(pos)) continue
            accounts.getOrPut(key) { AccountActivity() }.clearingPayments++
        }

        val settlementAccountsByProvider = HashMap<String, MutableSet<AccountKey>>()
        for ((key, activity) in accounts) {
            for (provider in activity.settlementDaysByProvider.keys) {
                settlementAccountsByProvider.getOrPut(provider) { HashSet() } += key
            }
        }
        val receiptAccountByProvider = settlementAccountsByProvider.mapNotNull { (provider, keys) ->
            keys.singleOrNull()?.let { provider to it }
        }.toMap()

        val receiptActivityByAccount = HashMap<AccountKey, ReceiptActivity>()
        for ((provider, row) in receiptRows) {
            val key = receiptAccountByProvider[provider] ?: continue
            val payer = normalizePayer(row.pos) ?: continue
            val day = dayOf(row.dateMs)
            val activity = receiptActivityByAccount.getOrPut(key) { ReceiptActivity() }
            activity.payersByDay.getOrPut(day) { HashSet() }.add(payer)
            activity.daysByProvider.getOrPut(provider) { HashSet() }.add(day)
        }

        val candidates = ArrayList<BusinessAccountCandidate>()
        for ((key, activity) in accounts) {
            val settlementDays = activity.settlementDaysByProvider.values
                .flatten()
                .toSet()
                .size
            val receipts = receiptActivityByAccount[key]
            val receiptDays = receipts?.payersByDay?.size ?: 0
            val medianPayers = median(receipts?.payersByDay?.values?.map { it.size }.orEmpty())

            val settlementQualifies = settlementDays >= MIN_SETTLEMENT_DAYS
            val receiptQualifies = receiptDays >= MIN_RECEIPT_DAYS && medianPayers >= MIN_MEDIAN_PAYERS
            val directDays = activity.directPayersByDay
            val directPayers = directDays.values.flatten().toSet().size
            val directQualifies = directDays.size >= MIN_DIRECT_DAYS &&
                directPayers >= MIN_DIRECT_PAYERS &&
                directDays.values.count { it.size >= BUSY_DAY_PAYERS } >= MIN_DIRECT_BUSY_DAYS
            val gatewayDays = activity.gatewayDays.values.flatten().toSet().size
            val gatewayQualifies = gatewayDays >= MIN_GATEWAY_DAYS
            if (!settlementQualifies && !receiptQualifies && !directQualifies && !gatewayQualifies) continue

            val reasons = ArrayList<String>()
            var score = 0

            if (settlementQualifies) {
                val topProvider = topProvider(activity.settlementDaysByProvider.mapValues { it.value.size })
                reasons += "Gets ${providerLabel(topProvider)} settlements most days"
                score += 50 + min(settlementDays - MIN_SETTLEMENT_DAYS, 20)
            }
            if (receiptQualifies && receipts != null) {
                val topProvider = topProvider(receipts.daysByProvider.mapValues { it.value.size })
                reasons += "Gets ${providerLabel(topProvider)} payments from many people most days"
                score += 40 + min(receiptDays - MIN_RECEIPT_DAYS, 20) + min(medianPayers.toInt(), 5)
            } else if (receiptDays >= MIN_SUPPORTING_RECEIPT_DAYS && medianPayers >= MIN_MEDIAN_PAYERS) {
                reasons += "Gets payments from many people most days"
                score += 10
            }
            if (gatewayQualifies) {
                val gateway = topProvider(activity.gatewayDays.mapValues { it.value.size })
                reasons += "Gets regular payouts from ${gatewayLabels[gateway] ?: "a payment company"}"
                score += 45 + min(gatewayDays - MIN_GATEWAY_DAYS, 20)
            }
            if (directQualifies) {
                reasons += "Gets payments from many different people"
                score += 40 + min(directDays.size - MIN_DIRECT_DAYS, 20)
            }
            if (activity.clearingPayments >= MIN_CLEARING_PAYMENTS) {
                reasons += "Pays traders by cheque or clearing often"
                score += 10
            }

            candidates += BusinessAccountCandidate(
                entry = key.entry,
                pan = key.pan,
                score = score.coerceAtMost(100),
                reasons = reasons,
                settlementDays = settlementDays,
                receiptDays = receiptDays,
                medianPayersPerDay = medianPayers,
            )
        }
        return candidates.sortedWith(
            compareByDescending<BusinessAccountCandidate> { it.score }
                .thenBy { it.entry }
                .thenBy { it.pan.orEmpty() },
        )
    }

    private fun providerOf(category: String?, suffix: String): String? {
        val normalized = category?.trim()?.lowercase() ?: return null
        if (!normalized.endsWith(suffix)) return null
        return normalized.removeSuffix(suffix).takeIf { it.isNotEmpty() }
    }

    private fun providerLabel(provider: String?): String {
        if (provider == null) return "wallet"
        return providerLabels[provider] ?: provider.replaceFirstChar { it.uppercase() }
    }

    private fun topProvider(daysByProvider: Map<String, Int>): String? =
        daysByProvider.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Int>> { it.value }
                    .thenBy { providerOrder[it.key] ?: Int.MAX_VALUE }
                    .thenBy { it.key },
            )
            .firstOrNull()
            ?.key

    private fun normalizePayer(pos: String?): String? =
        pos?.trim()
            ?.lowercase()
            ?.replace(whitespaceRegex, " ")
            ?.takeIf { it.isNotEmpty() }

    private fun median(values: Collection<Int>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[middle].toDouble()
        } else {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        }
    }
}
