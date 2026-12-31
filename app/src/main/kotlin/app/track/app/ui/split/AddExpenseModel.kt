package app.track.app.ui.split

import app.track.app.SplitExpenseDraft
import app.track.app.SplitExpenseRecord
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitMemberEntity
import app.track.app.TransactionEntity
import app.track.app.ui.formatInrPaise
import app.track.app.ui.formatPaiseForInput
import app.track.app.ui.friendlyTitle
import app.track.core.parser.Paise
import app.track.core.split.SplitError
import app.track.core.split.SplitExpense
import app.track.core.split.SplitMethod
import app.track.core.split.sharesOf
import app.track.core.split.validateExpense
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * What the add-expense pages edit. People are in the split unless listed in [leftOut], and have
 * one share unless [weights] says otherwise, so a group that gains a person needs no fixing up.
 */
internal data class AddExpenseDraft(
    val dateMs: Long,
    val groupId: String? = null,
    val title: String = "",
    val amountText: String = "",
    val transactionId: Long? = null,
    val expenseId: String? = null,
    /** Null means you. Ignored while [payerAmounts] is filled in. */
    val payerId: String? = null,
    val payerAmounts: Map<String, String> = emptyMap(),
    val method: SplitMethod = SplitMethod.EQUAL,
    val leftOut: Set<String> = emptySet(),
    val exactTexts: Map<String, String> = emptyMap(),
    val weights: Map<String, Int> = emptyMap(),
) {
    val amountPaise: Paise get() = parseRupeeInput(amountText)

    fun weightOf(memberId: String): Int = weights[memberId] ?: 1

    /** Member ids belong to one group, so changing the group starts the who-paid and split choices over. */
    fun withGroup(id: String): AddExpenseDraft = if (id == groupId) {
        this
    } else {
        copy(
            groupId = id,
            payerId = null,
            payerAmounts = emptyMap(),
            method = SplitMethod.EQUAL,
            leftOut = emptySet(),
            exactTexts = emptyMap(),
            weights = emptyMap(),
        )
    }
}

private const val MAX_RUPEE_DIGITS = 9
internal const val MAX_SPLIT_WEIGHT = 99

/** Keeps digits and one decimal point with at most two places, so a pasted "₹1,200.50" just works. */
internal fun cleanRupeeInput(raw: String): String {
    val kept = raw.filter { it.isDigit() || it == '.' }
    val whole = kept.substringBefore('.').take(MAX_RUPEE_DIGITS)
    if ('.' !in kept) return whole
    val decimals = kept.substringAfter('.').filter { it.isDigit() }.take(2)
    return "${whole.ifEmpty { "0" }}.$decimals"
}

internal fun parseRupeeInput(text: String): Paise {
    val clean = cleanRupeeInput(text)
    val rupees = clean.substringBefore('.').toLongOrNull() ?: return 0L
    val paise = clean.substringAfter('.', "").padEnd(2, '0').toLongOrNull() ?: 0L
    return rupees * 100L + paise
}

/** People who can take part: everyone in the group, plus anyone removed since who is already in this expense. */
internal fun addExpenseMembers(
    snapshot: SplitGroupSnapshot,
    record: SplitExpenseRecord? = null,
): List<SplitMemberEntity> {
    val involved = record?.let { r -> (r.parts.map { it.memberId } + r.payers.map { it.memberId }).toSet() }.orEmpty()
    return snapshot.members.filter { !it.removed || it.id in involved }
}

/** A payment from the ledger, ready to split: only the group is left to choose. */
internal fun addExpenseDraftOf(tx: TransactionEntity): AddExpenseDraft = AddExpenseDraft(
    dateMs = tx.dateMs,
    title = friendlyTitle(tx),
    amountText = formatPaiseForInput(tx.amountPaise),
    transactionId = tx.id,
)

internal fun addExpenseDraftOf(
    record: SplitExpenseRecord,
    members: List<SplitMemberEntity>,
): AddExpenseDraft {
    val expense = record.expense
    val method = SplitMethod.entries.firstOrNull { it.name == expense.method } ?: SplitMethod.EQUAL
    val parts = record.parts.associate { it.memberId to it.value }
    val absent = members.map { it.id }.filter { it !in parts }
    val singlePayer = record.payers.singleOrNull()?.memberId
    return AddExpenseDraft(
        dateMs = expense.dateMs,
        groupId = expense.groupId,
        title = expense.title,
        amountText = formatPaiseForInput(expense.amountPaise),
        transactionId = expense.transactionId,
        expenseId = expense.id,
        payerId = singlePayer,
        payerAmounts = if (singlePayer != null) {
            emptyMap()
        } else {
            record.payers.associate { it.memberId to formatPaiseForInput(it.amountPaise) }
        },
        method = method,
        leftOut = if (method == SplitMethod.EQUAL) absent.toSet() else emptySet(),
        exactTexts = if (method == SplitMethod.EXACT) parts.mapValues { formatPaiseForInput(it.value) } else emptyMap(),
        weights = if (method == SplitMethod.SHARES) {
            absent.associateWith { 0 } + parts.mapValues { it.value.coerceIn(0L, MAX_SPLIT_WEIGHT.toLong()).toInt() }
        } else {
            emptyMap()
        },
    )
}

private fun meIdOf(members: List<SplitMemberEntity>): String? = members.firstOrNull { it.isMe }?.id

internal fun AddExpenseDraft.payers(members: List<SplitMemberEntity>): Map<String, Paise> {
    if (payerAmounts.isNotEmpty()) {
        return payerAmounts.mapValues { parseRupeeInput(it.value) }.filterValues { it > 0L }
    }
    val payer = payerId ?: meIdOf(members) ?: return emptyMap()
    return mapOf(payer to amountPaise)
}

internal fun AddExpenseDraft.parts(members: List<SplitMemberEntity>): Map<String, Long> {
    val ids = members.map { it.id }
    return when (method) {
        SplitMethod.EQUAL -> ids.filter { it !in leftOut }.associateWith { 0L }
        SplitMethod.EXACT -> ids.associateWith { parseRupeeInput(exactTexts[it].orEmpty()) }.filterValues { it > 0L }
        SplitMethod.SHARES -> ids.associateWith { weightOf(it).toLong() }.filterValues { it > 0L }
    }
}

private fun AddExpenseDraft.toEngine(members: List<SplitMemberEntity>) = SplitExpense(
    id = expenseId.orEmpty(),
    title = title.trim(),
    amountPaise = amountPaise,
    dateMs = dateMs,
    payers = payers(members),
    method = method,
    parts = parts(members),
)

internal fun AddExpenseDraft.error(members: List<SplitMemberEntity>): SplitError? =
    validateExpense(toEngine(members), members.mapTo(HashSet()) { it.id })

internal fun AddExpenseDraft.canSave(members: List<SplitMemberEntity>): Boolean =
    groupId != null && title.isNotBlank() && error(members) == null

internal fun AddExpenseDraft.toStoreDraft(members: List<SplitMemberEntity>): SplitExpenseDraft? {
    val group = groupId ?: return null
    return SplitExpenseDraft(
        id = expenseId,
        groupId = group,
        title = title.trim(),
        amountPaise = amountPaise,
        dateMs = dateMs,
        payers = payers(members),
        method = method,
        parts = parts(members),
        transactionId = transactionId,
    )
}

/** Each person's amount, or empty while the split does not add up yet. */
internal fun AddExpenseDraft.shares(members: List<SplitMemberEntity>): Map<String, Paise> {
    val expense = toEngine(members)
    if (expense.amountPaise <= 0L || expense.parts.isEmpty()) return emptyMap()
    return if (method == SplitMethod.EXACT) expense.parts else sharesOf(expense)
}

internal data class AddExpenseLine(val text: String, val needsFixing: Boolean = false)

/** The one line under the sentence: what each person pays, or what is still missing. Null until there is an amount. */
internal fun addExpenseResultLine(
    draft: AddExpenseDraft,
    members: List<SplitMemberEntity>,
): AddExpenseLine? {
    if (draft.amountPaise <= 0L) return null
    return addExpensePayerProblem(draft, members)
        ?.let { AddExpenseLine("Who paid: ${it.replaceFirstChar(Char::lowercase)}", needsFixing = true) }
        ?: addExpenseSplitLine(draft, members)
}

/** Null when what people paid adds up to the total. */
internal fun addExpensePayerProblem(draft: AddExpenseDraft, members: List<SplitMemberEntity>): String? {
    if (draft.payerAmounts.isEmpty() || draft.amountPaise <= 0L) return null
    return differenceText(draft.amountPaise - draft.payers(members).values.sum())
}

internal fun addExpenseSplitLine(draft: AddExpenseDraft, members: List<SplitMemberEntity>): AddExpenseLine? {
    if (draft.amountPaise <= 0L) return null
    val parts = draft.parts(members)
    if (draft.method == SplitMethod.EXACT) {
        differenceText(draft.amountPaise - parts.values.sum())?.let { return AddExpenseLine(it, needsFixing = true) }
    }
    if (parts.isEmpty()) return AddExpenseLine("Pick at least one person", needsFixing = true)
    val shares = draft.shares(members)
    if (draft.method == SplitMethod.EQUAL) {
        val smallest = shares.values.min()
        val each = "${if (shares.values.max() == smallest) "" else "About "}${formatInrPaise(smallest)} each"
        return AddExpenseLine(if (parts.size < members.size) "$each, ${parts.size} of ${members.size} people" else each)
    }
    val mine = meIdOf(members)?.let { shares[it] }
    return AddExpenseLine(if (mine == null) "You're not in this one" else "Your share is ${formatInrPaise(mine)}")
}

private fun differenceText(difference: Paise): String? = when {
    difference > 0L -> "${formatInrPaise(difference)} left"
    difference < 0L -> "${formatInrPaise(-difference)} too much"
    else -> null
}

internal fun addExpensePersonName(member: SplitMemberEntity): String =
    if (member.isMe) SPLIT_DEFAULT_ME_NAME else member.name.trim().ifEmpty { "Someone" }

internal fun addExpensePayerWord(draft: AddExpenseDraft, members: List<SplitMemberEntity>): String {
    val payers = draft.payers(members).keys
    if (payers.size > 1) return "${payers.size} people"
    val payer = members.firstOrNull { it.id == payers.firstOrNull() } ?: return "you"
    return if (payer.isMe) "you" else addExpensePersonName(payer)
}

internal fun addExpenseMethodWord(method: SplitMethod): String = when (method) {
    SplitMethod.EQUAL -> "equally"
    SplitMethod.EXACT -> "by amount"
    SplitMethod.SHARES -> "by shares"
}

internal fun addExpenseDateLabel(
    dateMs: Long,
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
): String = splitDayLabel(Instant.ofEpochMilli(dateMs).atZone(zone).toLocalDate(), today)


internal fun splitInitial(name: String): String =
    name.trim().firstOrNull()?.uppercase() ?: "?"

/** "You, Amit, Priya" under a group's name, so two similar groups are easy to tell apart. */
internal fun splitGroupPeopleLine(snapshot: SplitGroupSnapshot): String =
    snapshot.activeMembers.sortedByDescending { it.isMe }.joinToString(", ") { addExpensePersonName(it) }
