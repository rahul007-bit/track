package app.track.core.parser

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

enum class SettlementConfidence {
    AUTO,
    SUGGEST,
}

data class SettlementCandidate(
    val id: Long,
    val dateMs: Long,
    val amountPaise: Paise,
    val category: String?,
    val linkedTxnId: Long? = null,
    val linkLockedByUser: Boolean = false,
    val linkKind: String? = null,
    val declaredReceiptCount: Int? = null,
)

data class SettlementGroup(
    val settlementId: Long,
    val receiptIds: List<Long>,
    val gapPaise: Paise,
    val confidence: SettlementConfidence,
)

/**
 * Pairs wallet settlement credits with the same provider's receipts from the
 * preceding local day (or whole-day catch-up windows D-2..D-1 and D-3..D-1).
 * Already linked, user-locked and Paytm rows are left untouched.
 */
object SettlementMatcher {
    private enum class Provider { PHONEPE, GOOGLE_PAY }

    private val receiptProviders = mapOf(
        "phonepe_receipt" to Provider.PHONEPE,
        "googlepay_receipt" to Provider.GOOGLE_PAY,
    )
    private val settlementProviders = mapOf(
        "phonepe_settlement" to Provider.PHONEPE,
        "googlepay_settlement" to Provider.GOOGLE_PAY,
    )
    private val googlePayCountRegex = Regex("""\bfor\s+(\d+)\s+transactions?\b""", RegexOption.IGNORE_CASE)
    private const val AUTO_MIN_GAP_PAISE = 100L
    private const val MAX_WINDOW_DAYS = 3

    fun noticeReceiptCount(category: String?, body: String?): Int? {
        if (category != "googlepay_settlement" || body.isNullOrEmpty()) return null
        return googlePayCountRegex.find(body)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    fun findGroups(
        rows: List<SettlementCandidate>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<SettlementGroup> {
        fun localDay(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

        val receiptsByProvider = HashMap<Provider, MutableMap<LocalDate, MutableList<SettlementCandidate>>>()
        for (row in rows) {
            val provider = receiptProviders[row.category] ?: continue
            if (!isOpen(row)) continue
            val day = localDay(row.dateMs)
            receiptsByProvider.getOrPut(provider) { HashMap() }
                .getOrPut(day) { ArrayList() }
                .add(row)
        }
        val settlements = rows.mapNotNull { row ->
            val provider = settlementProviders[row.category] ?: return@mapNotNull null
            if (!isOpen(row) || row.amountPaise <= 0L) return@mapNotNull null
            Triple(provider, localDay(row.dateMs), row)
        }.sortedWith(compareBy({ it.third.dateMs }, { it.third.id }))

        val usedReceiptIds = HashSet<Long>()
        val groups = ArrayList<SettlementGroup>()
        for ((provider, settlementDay, settlement) in settlements) {
            val receiptsByDay = receiptsByProvider[provider].orEmpty()
            for (windowDays in 1..MAX_WINDOW_DAYS) {
                val candidates = ArrayList<SettlementCandidate>()
                for (daysBack in windowDays downTo 1) {
                    receiptsByDay[settlementDay.minusDays(daysBack.toLong())].orEmpty()
                        .filter { it.id !in usedReceiptIds }
                        .forEach { candidates += it }
                }
                if (candidates.isEmpty()) continue
                candidates.sortWith(compareBy({ it.dateMs }, { it.id }))
                val sumPaise = candidates.sumOf { it.amountPaise }
                val gapPaise = sumPaise - settlement.amountPaise
                val absGap = abs(gapPaise)
                val autoTolerance = maxOf(AUTO_MIN_GAP_PAISE, settlement.amountPaise / 100L)
                val auto = absGap <= autoTolerance
                val suggest = absGap * 20L <= settlement.amountPaise
                val initialConfidence = when {
                    auto -> SettlementConfidence.AUTO
                    suggest -> SettlementConfidence.SUGGEST
                    else -> null
                } ?: continue
                val countMatches = settlement.declaredReceiptCount == null ||
                    settlement.declaredReceiptCount == candidates.size
                val confidence = if (initialConfidence == SettlementConfidence.AUTO && !countMatches) {
                    SettlementConfidence.SUGGEST
                } else {
                    initialConfidence
                }
                val receiptIds = candidates.map { it.id }
                usedReceiptIds += receiptIds
                groups += SettlementGroup(
                    settlementId = settlement.id,
                    receiptIds = receiptIds,
                    gapPaise = gapPaise,
                    confidence = confidence,
                )
                break
            }
        }
        return groups
    }

    private fun isOpen(row: SettlementCandidate): Boolean =
        row.linkedTxnId == null && row.linkKind == null && !row.linkLockedByUser
}
