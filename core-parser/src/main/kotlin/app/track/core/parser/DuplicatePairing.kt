package app.track.core.parser

import kotlin.math.abs

enum class PayeeRelation {
    AGREE,
    NEUTRAL,
    CONFLICT,
}

/**
 * Compares payees across channels without treating every spelling difference as a
 * different payment. VPAs and numeric/account-like identifiers are neutral (a bank
 * SMS often shows a VPA while the email shows a shop name). Two real names only
 * conflict when they share no meaningful token; callers decide whether a conflict
 * may still merge when it is the only candidate pair.
 */
object PayeeNames {
    private val genericWords = setOf(
        "mr", "ms", "mrs", "miss", "dr", "shri", "smt", "so", "sri",
        "shop", "shoppe", "store", "stores", "mart", "market", "services", "service",
        "enterprise", "enterprises", "traders", "trader", "trading", "agency", "agencies",
        "ltd", "limited", "pvt", "private", "co", "corp", "company", "india", "online",
        "payment", "payments", "pay", "pymt", "paym", "upi", "imps", "neft", "rtgs",
        "p2a", "p2m", "p2p", "pos", "pur", "purchase", "bank", "transfer", "transfers",
        "order", "merchant", "account", "acct", "acc", "ac", "no", "ref", "txn",
        "transaction", "trxn", "id", "the", "and", "of", "at", "to", "from", "for",
        "via", "on", "in", "by", "self", "a", "i",
    )
    private val whitespace = Regex("\\s+")

    private data class Info(
        val normalized: String,
        val meaningful: Set<String>,
        val handle: Boolean,
        val local: String,
    )

    private fun normalize(raw: String): String =
        raw.lowercase()
            .replace(Regex("""[^\p{L}\p{M}a-z0-9@]+"""), " ")
            .replace(whitespace, " ")
            .trim()

    private fun analyze(pos: String?): Info? {
        val raw = pos?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val normalized = normalize(raw)
        if (normalized.isEmpty()) return null
        val tokens = normalized.split(' ').filter { it.isNotEmpty() }
        val handle = '@' in raw || raw.any(Char::isDigit)
        val meaningful = tokens.asSequence()
            .map { it.replace("@", "") }
            .filter { it.length >= 2 && it !in genericWords && !it.all(Char::isDigit) }
            .toSet()
        if (!handle && meaningful.isEmpty()) return null
        val local = if ('@' in raw) {
            normalize(raw.substringBefore('@')).split(' ').filter { it.isNotEmpty() }.joinToString(" ")
        } else {
            ""
        }
        return Info(normalized = normalized, meaningful = meaningful, handle = handle, local = local)
    }

    fun relation(first: String?, second: String?): PayeeRelation {
        val a = analyze(first) ?: return PayeeRelation.NEUTRAL
        val b = analyze(second) ?: return PayeeRelation.NEUTRAL
        if (a.handle || b.handle) {
            if (a.handle && b.handle) {
                if (a.local.isNotEmpty() && a.local == b.local) return PayeeRelation.AGREE
                if (a.normalized == b.normalized) return PayeeRelation.AGREE
            }
            return PayeeRelation.NEUTRAL
        }
        if (a.meaningful.any { it in b.meaningful }) return PayeeRelation.AGREE
        if (a.normalized == b.normalized) return PayeeRelation.AGREE
        return PayeeRelation.CONFLICT
    }
}

/**
 * One-to-one duplicate pairing. References decide first (matching refs always
 * pair; conflicting refs never do), then payee agreement, then time closeness.
 * A pair with conflicting real-name payees is only allowed when it is the sole
 * candidate on both sides; any alternative blocks it so a real payment is not
 * hidden. The result does not depend on input order: rows are ordered by
 * content before the (exact) assignment, with a greedy fallback for very large
 * same-amount groups.
 */
internal object DuplicatePairing {
    data class Match(val source: LinkableTxn, val target: LinkableTxn)

    private const val EXACT_ASSIGNMENT_LIMIT = 200
    private const val MAX_TIME_UNITS_MS = 172_800_000L

    private val contentComparator = Comparator<LinkableTxn> { a, b ->
        var cmp = a.effectiveTimeMs().compareTo(b.effectiveTimeMs())
        if (cmp != 0) return@Comparator cmp
        cmp = a.sender.compareTo(b.sender)
        if (cmp != 0) return@Comparator cmp
        cmp = a.entry.compareTo(b.entry)
        if (cmp != 0) return@Comparator cmp
        cmp = (a.pos ?: "").lowercase().compareTo((b.pos ?: "").lowercase())
        if (cmp != 0) return@Comparator cmp
        cmp = (a.body ?: "").compareTo((b.body ?: ""))
        if (cmp != 0) return@Comparator cmp
        cmp = a.amountPaise.compareTo(b.amountPaise)
        if (cmp != 0) return@Comparator cmp
        a.id.compareTo(b.id)
    }

    private data class Candidate(
        val sourceIndex: Int,
        val targetIndex: Int,
        val refMatch: Boolean,
        val payee: PayeeRelation,
        val deltaMs: Long,
    )

    fun choose(
        sources: List<LinkableTxn>,
        targets: List<LinkableTxn>,
        maxWindowMs: Long,
        matches: (LinkableTxn, LinkableTxn) -> Boolean,
    ): List<Match> {
        if (sources.isEmpty() || targets.isEmpty()) return emptyList()
        val sourcesByAmount = sources.sortedWith(contentComparator).groupBy { it.amountPaise }
        val targetsByAmount = targets.sortedWith(contentComparator).groupBy { it.amountPaise }
        val result = ArrayList<Match>()
        for ((amount, amountSources) in sourcesByAmount) {
            val amountTargets = targetsByAmount[amount] ?: continue
            result += matchAmountGroup(amountSources, amountTargets, maxWindowMs, matches)
        }
        return result.sortedWith(
            compareBy({ it.source.effectiveTimeMs() }, { it.source.id }, { it.target.id }),
        )
    }

    private fun matchAmountGroup(
        sources: List<LinkableTxn>,
        targets: List<LinkableTxn>,
        maxWindowMs: Long,
        matches: (LinkableTxn, LinkableTxn) -> Boolean,
    ): List<Match> {
        val sourceTimes = LongArray(sources.size) { sources[it].effectiveTimeMs() }
        val targetTimes = LongArray(targets.size) { targets[it].effectiveTimeMs() }
        val sourceRefs = sources.map { PaymentDuplicate.refsOf(it.body, it.networkReferenceId) }
        val targetRefs = targets.map { PaymentDuplicate.refsOf(it.body, it.networkReferenceId) }
        val candidates = ArrayList<Candidate>()
        for (i in sources.indices) {
            val from = sourceTimes[i] - maxWindowMs
            val to = sourceTimes[i] + maxWindowMs
            for (j in targets.indices) {
                if (targetTimes[j] < from || targetTimes[j] > to) continue
                if (!matches(sources[i], targets[j])) continue
                val delta = abs(sourceTimes[i] - targetTimes[j])
                if (delta > maxWindowMs) continue
                val sharedRef = sourceRefs[i].isNotEmpty() && targetRefs[j].isNotEmpty() &&
                    sourceRefs[i].any { it in targetRefs[j] }
                candidates += Candidate(
                    sourceIndex = i,
                    targetIndex = j,
                    refMatch = sharedRef,
                    payee = PayeeNames.relation(sources[i].pos, targets[j].pos),
                    deltaMs = delta,
                )
            }
        }
        if (candidates.isEmpty()) return emptyList()
        val sourceDegree = IntArray(sources.size)
        val targetDegree = IntArray(targets.size)
        for (c in candidates) {
            sourceDegree[c.sourceIndex]++
            targetDegree[c.targetIndex]++
        }
        val allowed = candidates.filter { c ->
            c.refMatch ||
                c.payee != PayeeRelation.CONFLICT ||
                (sourceDegree[c.sourceIndex] == 1 && targetDegree[c.targetIndex] == 1)
        }
        if (allowed.isEmpty()) return emptyList()

        val activeSourceIds = allowed.map { it.sourceIndex }.distinct().sorted()
        val activeTargetIds = allowed.map { it.targetIndex }.distinct().sorted()
        val sourceSlot = HashMap<Int, Int>()
        activeSourceIds.forEachIndexed { idx, value -> sourceSlot[value] = idx }
        val targetSlot = HashMap<Int, Int>()
        activeTargetIds.forEachIndexed { idx, value -> targetSlot[value] = idx }

        val n = maxOf(activeSourceIds.size, activeTargetIds.size).coerceAtLeast(1)
        val timeUnits = MAX_TIME_UNITS_MS
        val payeeUnit = n.toLong() * timeUnits + 1L
        val refUnit = 2L * n * payeeUnit + n * timeUnits + 1L
        val pairUnit = n * refUnit + 1L

        fun weight(c: Candidate): Long {
            val payeeScore = when (c.payee) {
                PayeeRelation.AGREE -> 2L
                PayeeRelation.NEUTRAL -> 1L
                PayeeRelation.CONFLICT -> 0L
            }
            val timeScore = (MAX_TIME_UNITS_MS - c.deltaMs.coerceIn(0L, MAX_TIME_UNITS_MS))
                .coerceAtLeast(0L)
            return pairUnit +
                (if (c.refMatch) refUnit else 0L) +
                payeeScore * payeeUnit +
                timeScore
        }

        val activeS = activeSourceIds.size
        val activeT = activeTargetIds.size
        val matchesOut = if (n <= EXACT_ASSIGNMENT_LIMIT) {
            exactAssignment(activeS, activeT, n, allowed, sourceSlot, targetSlot) { weight(it) }
        } else {
            greedyAssignment(activeS, activeT, allowed, sourceSlot, targetSlot) { weight(it) }
        }
        return matchesOut.map {
            Match(sources[activeSourceIds[it.first]], targets[activeTargetIds[it.second]])
        }
    }

    private fun exactAssignment(
        activeS: Int,
        activeT: Int,
        n: Int,
        allowed: List<Candidate>,
        sourceSlot: Map<Int, Int>,
        targetSlot: Map<Int, Int>,
        weight: (Candidate) -> Long,
    ): List<Pair<Int, Int>> {
        val weights = Array(n) { LongArray(n) }
        val edgeFlags = Array(n) { BooleanArray(n) }
        var maxWeight = 0L
        for (c in allowed) {
            val i = sourceSlot.getValue(c.sourceIndex)
            val j = targetSlot.getValue(c.targetIndex)
            val w = weight(c)
            weights[i][j] = w
            edgeFlags[i][j] = true
            if (w > maxWeight) maxWeight = w
        }
        if (maxWeight == 0L) return emptyList()
        val cost = Array(n) { i ->
            LongArray(n) { j ->
                if (edgeFlags[i][j]) maxWeight - weights[i][j] else maxWeight
            }
        }
        val assignedCol = IntArray(n) { -1 }
        val u = LongArray(n + 1)
        val v = LongArray(n + 1)
        val p = IntArray(n + 1)
        val way = IntArray(n + 1)
        val inf = Long.MAX_VALUE / 4
        for (i in 1..n) {
            p[0] = i
            var j0 = 0
            val minv = LongArray(n + 1) { inf }
            val used = BooleanArray(n + 1)
            do {
                used[j0] = true
                val i0 = p[j0]
                var delta = inf
                var j1 = 0
                for (j in 1..n) {
                    if (used[j]) continue
                    val cur = cost[i0 - 1][j - 1] - u[i0] - v[j]
                    if (cur < minv[j]) {
                        minv[j] = cur
                        way[j] = j0
                    }
                    if (minv[j] < delta) {
                        delta = minv[j]
                        j1 = j
                    }
                }
                for (j in 0..n) {
                    if (used[j]) {
                        u[p[j]] += delta
                        v[j] -= delta
                    } else if (j > 0) {
                        minv[j] -= delta
                    }
                }
                j0 = j1
            } while (p[j0] != 0)
            do {
                val j1 = way[j0]
                p[j0] = p[j1]
                j0 = j1
            } while (j0 != 0)
        }
        for (j in 1..n) {
            val row = p[j]
            if (row > 0) assignedCol[row - 1] = j - 1
        }
        val pairs = ArrayList<Pair<Int, Int>>()
        for (i in 0 until activeS) {
            val j = assignedCol[i]
            if (j in 0 until activeT && edgeFlags[i][j]) pairs += i to j
        }
        return pairs
    }

    private fun greedyAssignment(
        activeS: Int,
        activeT: Int,
        allowed: List<Candidate>,
        sourceSlot: Map<Int, Int>,
        targetSlot: Map<Int, Int>,
        weight: (Candidate) -> Long,
    ): List<Pair<Int, Int>> {
        val sorted = allowed.sortedWith(
            compareByDescending<Candidate> { weight(it) }
                .thenBy { it.sourceIndex }
                .thenBy { it.targetIndex },
        )
        val usedSources = BooleanArray(activeS)
        val usedTargets = BooleanArray(activeT)
        val pairs = ArrayList<Pair<Int, Int>>()
        for (c in sorted) {
            val i = sourceSlot.getValue(c.sourceIndex)
            val j = targetSlot.getValue(c.targetIndex)
            if (usedSources[i] || usedTargets[j]) continue
            usedSources[i] = true
            usedTargets[j] = true
            pairs += i to j
        }
        return pairs
    }
}
