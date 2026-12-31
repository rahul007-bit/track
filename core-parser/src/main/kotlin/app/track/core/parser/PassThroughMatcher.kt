package app.track.core.parser

data class PassThroughRow(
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
    val linkLockedByUser: Boolean = false,
    val smsTimeMs: Long = 0L,
) {
    /** Arrival time when known; body dates are often day-only and can't order rows within a day. */
    val timeMs: Long get() = if (smsTimeMs > 0L) smsTimeMs else dateMs
}

data class PassThroughGroup(
    val outflowId: Long,
    val inflowIds: List<Long>,
) {
    val key: String get() = PassThroughMatcher.keyFor(outflowId, inflowIds)
}

/**
 * Suggests pass-throughs: one P2P debit on a bank account fully funded by one to
 * three P2P credits on the same account, each at least Rs 5,000, dated at or
 * before the debit and within 24 hours of it (arrival time when known).
 *
 * Credits must be open (unlinked, not user-locked), from a person or VPA, and
 * not refunds, rewards/cashback, interest, settlements/receipts, own-account
 * transfers, duplicate notices or payers labelled as regular income
 * ([incomePayerKeys]). Debits must be open P2P transfers too, excluding
 * merchants, bills, card repayments, wallet top-ups, self transfers (including
 * [ownTransferKeys]) and business-scope rows; callers filter business rows.
 *
 * Outflows are processed oldest first. Each picks the subset with the fewest
 * inflows, then the smallest total time gap, then the lowest sorted ids. An
 * inflow joins at most one group. Output follows outflow date, then id.
 */
object PassThroughMatcher {
    const val MIN_INFLOW_PAISE = 500_000L
    const val MAX_INFLOWS = 3
    const val WINDOW_MS = 24L * 60L * 60L * 1000L

    private val debitTypes = setOf("upi", "imps", "payment")
    private val creditTypes = setOf("credit", "upi_credit")
    private val excludedTxnCategories = setOf(
        "refund",
        "interest",
        "rewards",
        "reward",
        "cashback",
        "card_repayment",
        "card_bill_payment",
        "self_transfer",
        "wallet_topup",
        "upcoming",
        "unconfirmed",
        "autopay",
        "informational",
    )
    private val allowedDebitCategories = setOf("", "transfers", "uncategorized")
    private val excludedCreditCategories = setOf(
        Categories.REWARDS,
        Categories.SELF_TRANSFER,
        Categories.INTEREST,
        Categories.REFUND,
        Categories.TRANSFERS,
    ).mapTo(HashSet()) { it.lowercase() }
    private val vpaRegex = Regex("""^[a-z0-9][a-z0-9._-]{1,}@[a-z][a-z0-9.]{1,}$""", RegexOption.IGNORE_CASE)

    fun keyFor(outflowId: Long, inflowIds: Collection<Long>): String =
        "${LinkKinds.PASS_THROUGH}:$outflowId:" + inflowIds.sorted().joinToString(",")

    fun isEligibleOutflow(row: PassThroughRow, ownTransferKeys: Set<String> = emptySet()): Boolean {
        if (row.amountPaise <= 0L) return false
        if (row.transactionType !in debitTypes) return false
        if (!isOpen(row)) return false
        if (isExcludedTxnCategory(row.transactionCategory)) return false
        val category = row.category?.trim()?.lowercase().orEmpty()
        if (category !in allowedDebitCategories) return false
        val pos = row.pos?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val key = Categories.merchantKey(pos) ?: return false
        if (key in ownTransferKeys) return false
        if (Categories.isKnownMerchant(pos)) return false
        return isP2pPayee(pos, key)
    }

    fun isEligibleInflow(
        row: PassThroughRow,
        incomePayerKeys: Set<String> = emptySet(),
        ownTransferKeys: Set<String> = emptySet(),
    ): Boolean {
        if (row.amountPaise < MIN_INFLOW_PAISE) return false
        if (row.transactionType !in creditTypes) return false
        if (!isOpen(row)) return false
        if (isExcludedTxnCategory(row.transactionCategory)) return false
        val category = row.category?.trim()?.lowercase().orEmpty()
        if (category in excludedCreditCategories) return false
        val pos = row.pos?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val key = Categories.merchantKey(pos) ?: return false
        if (key in incomePayerKeys || key in ownTransferKeys) return false
        if (Categories.isKnownMerchant(pos)) return false
        if (!isP2pPayee(pos, key)) return false
        return RegularIncomeDetector.isEligibleCredit(
            RegularIncomeRow(
                id = row.id,
                amountPaise = row.amountPaise,
                dateMs = row.dateMs,
                transactionType = row.transactionType,
                transactionCategory = row.transactionCategory,
                category = row.category,
                pos = row.pos,
                entry = row.entry,
                pan = row.pan,
                linkKind = row.linkKind,
                linkedTxnId = row.linkedTxnId,
            ),
        )
    }

    fun findGroups(
        rows: List<PassThroughRow>,
        incomePayerKeys: Set<String> = emptySet(),
        ownTransferKeys: Set<String> = emptySet(),
        skipKeys: Set<String> = emptySet(),
    ): List<PassThroughGroup> {
        val inflows = rows.filter { isEligibleInflow(it, incomePayerKeys, ownTransferKeys) }
        val outflows = rows.asSequence()
            .filter { isEligibleOutflow(it, ownTransferKeys) }
            .sortedWith(compareBy({ it.timeMs }, { it.id }))
            .toList()
        if (inflows.isEmpty() || outflows.isEmpty()) return emptyList()
        val usedInflowIds = HashSet<Long>()
        val groups = ArrayList<PassThroughGroup>()
        for (outflow in outflows) {
            val candidates = inflows.asSequence()
                .filter { it.id !in usedInflowIds }
                .filter { sameAccount(it, outflow) }
                .filter { it.timeMs <= outflow.timeMs && outflow.timeMs - it.timeMs <= WINDOW_MS }
                .sortedWith(compareByDescending<PassThroughRow> { it.timeMs }.thenBy { it.id })
                .toList()
            val chosen = bestSubset(candidates, outflow, skipKeys) ?: continue
            usedInflowIds += chosen.map { it.id }
            groups += PassThroughGroup(
                outflowId = outflow.id,
                inflowIds = chosen.map { it.id }.sorted(),
            )
        }
        return groups
    }

    private data class Subset(
        val rows: List<PassThroughRow>,
        val totalGapMs: Long,
        val ids: List<Long>,
    )

    private fun bestSubset(
        candidates: List<PassThroughRow>,
        outflow: PassThroughRow,
        skipKeys: Set<String>,
    ): List<PassThroughRow>? {
        if (candidates.isEmpty()) return null
        val target = outflow.amountPaise
        var best: Subset? = null
        fun consider(rows: List<PassThroughRow>) {
            val ids = rows.map { it.id }.sorted()
            if (skipKeys.isNotEmpty() && keyFor(outflow.id, ids) in skipKeys) return
            val candidate = Subset(
                rows = rows,
                totalGapMs = rows.sumOf { outflow.timeMs - it.timeMs },
                ids = ids,
            )
            if (best == null || compareSubsets(candidate, best!!) < 0) best = candidate
        }

        for (row in candidates) {
            if (row.amountPaise == target) consider(listOf(row))
        }
        if (best == null) {
            for (i in candidates.indices) {
                for (j in i + 1 until candidates.size) {
                    if (candidates[i].amountPaise + candidates[j].amountPaise == target) {
                        consider(listOf(candidates[i], candidates[j]))
                    }
                }
            }
        }
        if (best == null) {
            val indicesByAmount = HashMap<Long, MutableList<Int>>()
            for ((index, row) in candidates.withIndex()) {
                indicesByAmount.getOrPut(row.amountPaise) { ArrayList() }.add(index)
            }
            for (i in candidates.indices) {
                for (j in i + 1 until candidates.size) {
                    val partial = candidates[i].amountPaise + candidates[j].amountPaise
                    if (partial >= target) continue
                    val indices = indicesByAmount[target - partial] ?: continue
                    for (k in indices) {
                        if (k <= j) continue
                        consider(listOf(candidates[i], candidates[j], candidates[k]))
                    }
                }
            }
        }
        return best?.rows
    }

    private fun compareSubsets(a: Subset, b: Subset): Int {
        if (a.rows.size != b.rows.size) return a.rows.size - b.rows.size
        if (a.totalGapMs != b.totalGapMs) return a.totalGapMs.compareTo(b.totalGapMs)
        for (i in a.ids.indices) {
            if (a.ids[i] != b.ids[i]) return a.ids[i].compareTo(b.ids[i])
        }
        return 0
    }

    private fun isOpen(row: PassThroughRow): Boolean =
        !row.linkLockedByUser && row.linkKind == null && row.linkedTxnId == null

    private fun isExcludedTxnCategory(raw: String?): Boolean {
        val category = raw?.trim()?.lowercase().orEmpty()
        if (category.isEmpty()) return false
        if (category in excludedTxnCategories) return true
        return category.endsWith("_settlement") || category.endsWith("_receipt")
    }

    private fun isP2pPayee(pos: String, key: String): Boolean =
        Categories.isPersonLikePayee(key) || vpaRegex.matches(pos.trim())

    private fun sameAccount(a: PassThroughRow, b: PassThroughRow): Boolean {
        val entryA = a.entry?.trim()?.lowercase().orEmpty()
        if (entryA.isEmpty() || entryA != b.entry?.trim()?.lowercase().orEmpty()) return false
        return panLast4(a.pan) == panLast4(b.pan)
    }

    private fun panLast4(pan: String?): String =
        pan?.filter(Char::isDigit)?.takeLast(4).orEmpty()
}
