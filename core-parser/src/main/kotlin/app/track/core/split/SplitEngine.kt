package app.track.core.split

import app.track.core.parser.Paise
import java.math.BigInteger

data class SplitMember(
    val id: String,
    val name: String,
)

enum class SplitMethod { EQUAL, EXACT, SHARES }

data class SplitExpense(
    val id: String,
    val title: String,
    val amountPaise: Paise,
    val dateMs: Long,
    /** Who paid what: at least one entry, each above zero, summing to [amountPaise]. */
    val payers: Map<String, Paise>,
    val method: SplitMethod,
    val parts: Map<String, Long> = emptyMap(),
)

data class SplitPayment(
    val id: String,
    val fromId: String,
    val toId: String,
    val amountPaise: Paise,
    val dateMs: Long,
)

data class Transfer(
    val fromId: String,
    val toId: String,
    val amountPaise: Paise,
)

sealed interface SplitError {
    data object AmountNotPositive : SplitError
    data object NoMembers : SplitError

    /** Amount minus sum of parts: positive = still left to assign, negative = too much. */
    data class ExactMismatch(val differencePaise: Paise) : SplitError

    data object NoPayers : SplitError
    data class PayerAmountNotPositive(val memberId: String, val amountPaise: Paise) : SplitError

    /** Amount minus sum of payers: positive = still left to assign, negative = too much. */
    data class PayerMismatch(val differencePaise: Paise) : SplitError

    data class NegativePart(val memberId: String, val value: Long) : SplitError
    data object AllWeightsZero : SplitError
    data class UnknownMember(val memberId: String) : SplitError
    data object PaymentToSelf : SplitError
}

sealed interface ExpenseView {
    /** [netPaise] is paid minus share: positive = gets back, negative = owes. */
    data class Involved(val sharePaise: Paise, val netPaise: Paise) : ExpenseView
    data object NotInvolved : ExpenseView
}

/** [netPaise] is this member's balance from the whole group; [transfers] are the simplified transfers touching them. */
data class MemberSummary(
    val memberId: String,
    val netPaise: Paise,
    val transfers: List<Transfer>,
)

/** Deterministic integer shares for a valid expense; the result adds up to the amount exactly. */
fun sharesOf(expense: SplitExpense): Map<String, Paise> = when (expense.method) {
    SplitMethod.EQUAL -> equalShares(expense.parts.keys, expense.amountPaise)
    SplitMethod.EXACT -> expense.parts.toSortedMap()
    SplitMethod.SHARES -> weightedShares(expense.parts, expense.amountPaise)
}

private fun equalShares(memberIds: Collection<String>, amountPaise: Paise): Map<String, Paise> {
    val ids = memberIds.sorted()
    if (ids.isEmpty()) return emptyMap()
    val count = ids.size.toLong()
    val base = Math.floorDiv(amountPaise, count)
    val leftover = Math.floorMod(amountPaise, count).toInt()
    val shares = LinkedHashMap<String, Paise>(ids.size)
    ids.forEachIndexed { index, id ->
        shares[id] = base + if (index < leftover) 1L else 0L
    }
    return shares
}

private fun weightedShares(parts: Map<String, Long>, amountPaise: Paise): Map<String, Paise> {
    val weighted = parts.entries.filter { it.value > 0L }.sortedBy { it.key }
    if (weighted.isEmpty()) return emptyMap()
    val totalWeight = weighted.fold(BigInteger.ZERO) { acc, entry -> acc + BigInteger.valueOf(entry.value) }
    val amount = BigInteger.valueOf(amountPaise)
    val floors = weighted.map { amount.multiply(BigInteger.valueOf(it.value)).divide(totalWeight) }
    val floored = floors.fold(BigInteger.ZERO) { acc, value -> acc + value }
    val leftover = amount.subtract(floored).toInt()
    val shares = LinkedHashMap<String, Paise>(weighted.size)
    weighted.forEachIndexed { index, entry ->
        shares[entry.key] = floors[index].toLong() + if (index < leftover) 1L else 0L
    }
    return shares
}

fun validateExpense(expense: SplitExpense, members: Collection<SplitMember>): SplitError? =
    validateExpense(expense, members.mapTo(HashSet()) { it.id })

fun validateExpense(expense: SplitExpense, memberIds: Set<String>): SplitError? {
    if (expense.amountPaise <= 0L) return SplitError.AmountNotPositive
    if (expense.parts.isEmpty()) return SplitError.NoMembers
    if (expense.payers.isEmpty()) return SplitError.NoPayers
    var payerSum = BigInteger.ZERO
    for ((memberId, paid) in expense.payers.toSortedMap()) {
        if (memberId !in memberIds) return SplitError.UnknownMember(memberId)
        if (paid <= 0L) return SplitError.PayerAmountNotPositive(memberId, paid)
        payerSum += BigInteger.valueOf(paid)
    }
    val payerDifference = BigInteger.valueOf(expense.amountPaise).subtract(payerSum)
    if (payerDifference.signum() != 0) return SplitError.PayerMismatch(clampToLong(payerDifference))
    var exactSum = BigInteger.ZERO
    var anyWeight = false
    for ((memberId, value) in expense.parts.toSortedMap()) {
        if (memberId !in memberIds) return SplitError.UnknownMember(memberId)
        when (expense.method) {
            SplitMethod.EQUAL -> Unit
            SplitMethod.EXACT -> {
                if (value < 0L) return SplitError.NegativePart(memberId, value)
                exactSum += BigInteger.valueOf(value)
            }
            SplitMethod.SHARES -> {
                if (value < 0L) return SplitError.NegativePart(memberId, value)
                if (value > 0L) anyWeight = true
            }
        }
    }
    return when (expense.method) {
        SplitMethod.EQUAL -> null
        SplitMethod.EXACT -> {
            val difference = BigInteger.valueOf(expense.amountPaise).subtract(exactSum)
            if (difference.signum() == 0) null else SplitError.ExactMismatch(clampToLong(difference))
        }
        SplitMethod.SHARES -> if (anyWeight) null else SplitError.AllWeightsZero
    }
}

fun validatePayment(payment: SplitPayment, members: Collection<SplitMember>): SplitError? =
    validatePayment(payment, members.mapTo(HashSet()) { it.id })

fun validatePayment(payment: SplitPayment, memberIds: Set<String>): SplitError? {
    if (payment.amountPaise <= 0L) return SplitError.AmountNotPositive
    if (payment.fromId == payment.toId) return SplitError.PaymentToSelf
    if (payment.fromId !in memberIds) return SplitError.UnknownMember(payment.fromId)
    if (payment.toId !in memberIds) return SplitError.UnknownMember(payment.toId)
    return null
}

private val LONG_MIN: BigInteger = BigInteger.valueOf(Long.MIN_VALUE)
private val LONG_MAX: BigInteger = BigInteger.valueOf(Long.MAX_VALUE)

private fun clampToLong(value: BigInteger): Long = when {
    value < LONG_MIN -> Long.MIN_VALUE
    value > LONG_MAX -> Long.MAX_VALUE
    else -> value.toLong()
}

/** Positive means the group owes them; every member is present, including zeros. Invalid entries are skipped. */
fun netBalances(
    members: Collection<SplitMember>,
    expenses: Collection<SplitExpense>,
    payments: Collection<SplitPayment>,
): Map<String, Paise> {
    val memberIds = members.mapTo(HashSet()) { it.id }
    val net = sortedMapOf<String, Paise>()
    for (id in memberIds.sorted()) net[id] = 0L
    for (expense in expenses) {
        if (validateExpense(expense, memberIds) != null) continue
        for ((memberId, paid) in expense.payers) {
            net[memberId] = net.getValue(memberId) + paid
        }
        for ((memberId, share) in sharesOf(expense)) {
            net[memberId] = net.getValue(memberId) - share
        }
    }
    for (payment in payments) {
        if (validatePayment(payment, memberIds) != null) continue
        net[payment.fromId] = net.getValue(payment.fromId) + payment.amountPaise
        net[payment.toId] = net.getValue(payment.toId) - payment.amountPaise
    }
    return net
}

/** Greedy largest-first settlement, ties by ascending id; at most n-1 transfers. */
fun whoPaysWhom(net: Map<String, Paise>): List<Transfer> {
    val balances = net.toMutableMap()
    val creditors = balances.keys.filter { balances.getValue(it) > 0L }.sorted().toMutableList()
    val debtors = balances.keys.filter { balances.getValue(it) < 0L }.sorted().toMutableList()
    val transfers = ArrayList<Transfer>()
    while (creditors.isNotEmpty() && debtors.isNotEmpty()) {
        val creditorId = pickCreditor(creditors, balances)
        val debtorId = pickDebtor(debtors, balances)
        val amount = minOf(balances.getValue(creditorId), -balances.getValue(debtorId))
        transfers += Transfer(debtorId, creditorId, amount)
        balances[creditorId] = balances.getValue(creditorId) - amount
        balances[debtorId] = balances.getValue(debtorId) + amount
        if (balances.getValue(creditorId) == 0L) creditors.remove(creditorId)
        if (balances.getValue(debtorId) == 0L) debtors.remove(debtorId)
    }
    return transfers
}

private fun pickCreditor(ids: List<String>, balances: Map<String, Paise>): String {
    var best = ids[0]
    for (index in 1 until ids.size) {
        val id = ids[index]
        if (balances.getValue(id) > balances.getValue(best)) best = id
    }
    return best
}

private fun pickDebtor(ids: List<String>, balances: Map<String, Paise>): String {
    var best = ids[0]
    for (index in 1 until ids.size) {
        val id = ids[index]
        if (balances.getValue(id) < balances.getValue(best)) best = id
    }
    return best
}

fun summaryFor(memberId: String, net: Map<String, Paise>): MemberSummary {
    val transfers = whoPaysWhom(net).filter { it.fromId == memberId || it.toId == memberId }
    return MemberSummary(
        memberId = memberId,
        netPaise = net[memberId] ?: 0L,
        transfers = transfers,
    )
}

fun viewOf(expense: SplitExpense, memberId: String): ExpenseView {
    val share = sharesOf(expense)[memberId]
    val paid = expense.payers[memberId] ?: 0L
    if (share == null && paid == 0L) return ExpenseView.NotInvolved
    val sharePaise = share ?: 0L
    return ExpenseView.Involved(sharePaise = sharePaise, netPaise = paid - sharePaise)
}
