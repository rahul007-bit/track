package app.track.app.ui.split

import app.track.app.SplitExpenseRecord
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitMemberEntity
import app.track.app.SplitPaymentEntity
import app.track.app.toSplitExpense
import app.track.app.ui.formatInrPaise
import app.track.app.ui.formatShortDayMonth
import app.track.core.parser.Categories
import app.track.core.parser.Paise
import app.track.core.split.ExpenseView
import app.track.core.split.loanOf
import app.track.core.split.viewOf
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal const val SPLIT_DEFAULT_ME_NAME = "You"

/** A settled group with no activity for longer than this is tucked behind the settled toggle. */
internal const val SPLIT_OLD_SETTLED_DAYS = 30L
private const val SPLIT_DAY_MS = 24L * 60L * 60L * 1000L

/** Split amounts are always shown, even when personal spending amounts are hidden. */
internal fun splitAmountText(amountPaise: Paise): String = formatInrPaise(amountPaise)

internal fun splitDateLabel(dateMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    formatShortDayMonth(Instant.ofEpochMilli(dateMs).atZone(zone).toLocalDate())

internal fun splitMeName(storedUserName: String?): String =
    storedUserName?.trim()?.takeIf { it.isNotEmpty() } ?: SPLIT_DEFAULT_ME_NAME

internal fun splitMeMember(snapshot: SplitGroupSnapshot): SplitMemberEntity? =
    snapshot.members.firstOrNull { it.isMe && !it.removed }

internal fun splitGroupNetForMe(snapshot: SplitGroupSnapshot): Paise {
    val me = splitMeMember(snapshot) ?: return 0L
    return snapshot.netBalances[me.id] ?: 0L
}

internal data class SplitOverallPosition(
    val owePaise: Paise,
    val owedPaise: Paise,
)

internal fun splitOverallPosition(snapshots: List<SplitGroupSnapshot>): SplitOverallPosition {
    var owe = 0L
    var owed = 0L
    for (snapshot in snapshots) {
        val net = splitGroupNetForMe(snapshot)
        if (net > 0L) owed += net
        if (net < 0L) owe += -net
    }
    return SplitOverallPosition(owePaise = owe, owedPaise = owed)
}

/** Quiet Home row subtitle: direction words plus Indian-formatted amounts. */
internal fun splitEntrySubtitle(snapshots: List<SplitGroupSnapshot>): String {
    if (snapshots.isEmpty()) return "Split costs with friends"
    val overall = splitOverallPosition(snapshots)
    return when {
        overall.owePaise > 0L && overall.owedPaise > 0L ->
            "You owe ${splitAmountText(overall.owePaise)} and you're owed " +
                splitAmountText(overall.owedPaise)

        overall.owePaise > 0L ->
            "You owe ${splitAmountText(overall.owePaise)}"

        overall.owedPaise > 0L ->
            "You're owed ${splitAmountText(overall.owedPaise)}"

        else -> "All settled up"
    }
}

/** One sentence at the top of Split home; null when there are no groups (empty state takes over). */
internal fun splitOverallSentence(snapshots: List<SplitGroupSnapshot>): String? {
    if (snapshots.isEmpty()) return null
    val overall = splitOverallPosition(snapshots)
    return when {
        overall.owePaise > 0L && overall.owedPaise > 0L ->
            "Overall, you owe ${splitAmountText(overall.owePaise)} and you're owed " +
                "${splitAmountText(overall.owedPaise)}."

        overall.owePaise > 0L ->
            "Overall, you owe ${splitAmountText(overall.owePaise)}."

        overall.owedPaise > 0L ->
            "Overall, you're owed ${splitAmountText(overall.owedPaise)}."

        else -> "You're all settled up."
    }
}

/** Short position label in a Split home row; settled groups read quiet "Settled up". */
internal fun splitGroupPositionText(netPaise: Paise): String = when {
    netPaise > 0L -> "You're owed ${splitAmountText(netPaise)}"
    netPaise < 0L -> "You owe ${splitAmountText(-netPaise)}"
    else -> "Settled up"
}

internal fun splitMemberName(membersById: Map<String, SplitMemberEntity>, memberId: String): String =
    membersById[memberId]?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Someone"

internal const val SPLIT_OWES_LINE_LIMIT = 3

/**
 * Who owes whom, one line per person who has to pay, so someone who owes several people stays on
 * one line ("Amit owes you ₹400 and Priya ₹200"). Lines about you come first.
 */
internal fun splitOwesLines(snapshot: SplitGroupSnapshot): List<String> {
    val members = snapshot.members.associateBy { it.id }
    val me = splitMeMember(snapshot)?.id
    return snapshot.transfers
        .groupBy { it.fromId }
        .entries
        .sortedWith(
            compareBy(
                { (fromId, owed) -> if (fromId == me || owed.any { it.toId == me }) 0 else 1 },
                { (fromId, _) -> splitMemberName(members, fromId).lowercase() },
            ),
        )
        .map { (fromId, owed) ->
            val targets = owed.sortedBy { if (it.toId == me) 0 else 1 }.map {
                val name = if (it.toId == me) "you" else splitMemberName(members, it.toId)
                "$name ${splitAmountText(it.amountPaise)}"
            }
            val list = if (targets.size == 1) {
                targets.single()
            } else {
                "${targets.dropLast(1).joinToString(", ")} and ${targets.last()}"
            }
            if (fromId == me) "You owe $list" else "${splitMemberName(members, fromId)} owes $list"
        }
}

internal fun isSplitOldSettled(snapshot: SplitGroupSnapshot, nowMs: Long): Boolean =
    splitGroupNetForMe(snapshot) == 0L &&
        nowMs - snapshot.lastActivityMs > SPLIT_OLD_SETTLED_DAYS * SPLIT_DAY_MS

internal data class SplitHomeGroups(
    val visible: List<SplitGroupSnapshot>,
    val hiddenOld: List<SplitGroupSnapshot>,
)

/**
 * Groups needing attention come first, then quiet settled ones, keeping the newest-first
 * order from storage within each part. Old settled groups only appear when [showOldSettled].
 */
internal fun splitHomeGroups(
    snapshots: List<SplitGroupSnapshot>,
    showOldSettled: Boolean,
    nowMs: Long,
): SplitHomeGroups {
    val ordered = snapshots.sortedBy { if (splitGroupNetForMe(it) != 0L) 0 else 1 }
    val fresh = ordered.filter { !isSplitOldSettled(it, nowMs) }
    val old = ordered.filter { isSplitOldSettled(it, nowMs) }
    return SplitHomeGroups(
        visible = if (showOldSettled) fresh + old else fresh,
        hiddenOld = old,
    )
}

internal fun splitOldSettledToggleLabel(hiddenCount: Int, expanded: Boolean): String = when {
    hiddenCount <= 0 -> ""
    expanded -> "Hide settled groups"
    hiddenCount == 1 -> "Show 1 settled group"
    else -> "Show $hiddenCount settled groups"
}

internal enum class SplitCategoryIcon {
    FOOD,
    CAB,
    TRAVEL,
    GROCERIES,
    STAY,
    HOME,
    BILLS,
    OTHER,
}

private val splitCategoryIcons: Map<String, SplitCategoryIcon> = mapOf(
    Categories.FOOD to SplitCategoryIcon.FOOD,
    Categories.GROCERIES to SplitCategoryIcon.GROCERIES,
    Categories.TRANSPORT to SplitCategoryIcon.CAB,
    Categories.FUEL to SplitCategoryIcon.CAB,
    Categories.TRAVEL to SplitCategoryIcon.TRAVEL,
    Categories.UTILITIES to SplitCategoryIcon.BILLS,
)

private val splitCabWords = setOf("cab", "taxi", "auto", "rickshaw", "uber", "ola")
private val splitTravelWords = setOf(
    "flight", "flights", "train", "airport", "trip", "ticket", "tickets",
    "bus", "metro", "parking", "toll", "luggage",
)
private val splitStayWords = setOf("hotel", "villa", "stay", "resort", "room", "rooms", "homestay", "lodge", "airbnb")
private val splitHomeWords = setOf("rent", "house", "maid", "cleaning", "plumber", "electrician", "repair", "repairs")
private val splitBillsWords = setOf(
    "wifi", "bill", "bills", "electricity", "recharge", "internet",
    "gas", "water", "maintenance", "dth", "broadband", "mobile",
)
private val splitGroceriesWords = setOf(
    "groceries", "grocery", "bigbasket", "zepto", "blinkit", "instamart", "vegetables",
    "vegetable", "milk", "supermarket", "kirana", "dmart", "fruits", "fruit", "sabzi",
)
private val splitFoodWords = setOf(
    "dinner", "lunch", "breakfast", "brunch", "cafe", "coffee", "chai", "tea", "pizza",
    "burger", "burgers", "restaurant", "shack", "swiggy", "zomato", "meal", "meals",
    "snacks", "snack", "biryani", "bar", "drinks", "drink", "thali", "ice", "cream",
    "food", "bakery", "cake", "sandwich", "dosa", "idli", "sweets",
)

/**
 * Guesses an icon for a split expense from its title. Existing [Categories] merchant
 * rules decide first; plain title words the merchant rules don't list fall back to
 * small everyday word sets.
 */
internal fun splitCategoryIconForTitle(title: String): SplitCategoryIcon {
    val pos = title.trim().takeIf { it.isNotEmpty() } ?: return SplitCategoryIcon.OTHER
    val tokens = pos.lowercase()
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
        .split(' ')
        .filter { it.isNotEmpty() }
    fun has(words: Set<String>): Boolean = tokens.any { it in words }
    // Merchant rules count a hotel as travel; a bed reads better than a plane.
    if (has(splitStayWords)) return SplitCategoryIcon.STAY
    val assigned = Categories.assign(pos, "upi", null, null)
    splitCategoryIcons[assigned]?.let { return it }
    return when {
        has(splitCabWords) -> SplitCategoryIcon.CAB
        has(splitTravelWords) -> SplitCategoryIcon.TRAVEL
        has(splitHomeWords) -> SplitCategoryIcon.HOME
        has(splitBillsWords) -> SplitCategoryIcon.BILLS
        has(splitGroceriesWords) -> SplitCategoryIcon.GROCERIES
        has(splitFoodWords) -> SplitCategoryIcon.FOOD
        else -> SplitCategoryIcon.OTHER
    }
}

internal data class SplitExpenseRowCopy(
    val title: String,
    val dateText: String,
    val paidText: String,
    val shareLabel: String?,
    val shareText: String?,
    val netLabel: String?,
    val netAmount: String?,
    val notInvolved: Boolean,
    val youGetBack: Boolean = false,
    val icon: SplitCategoryIcon,
    val isLoan: Boolean = false,
) {
    val metaText: String get() = if (paidText.isBlank()) dateText else "$dateText · $paidText"
    val netText: String? get() = netLabel?.let { "$it ${netAmount.orEmpty()}" }
}

internal fun splitExpenseRowDescription(copy: SplitExpenseRowCopy): String {
    val parts = mutableListOf(copy.title, copy.metaText)
    if (copy.notInvolved) {
        parts += "not included"
    } else {
        if (copy.shareLabel != null && copy.shareText != null) {
            parts += "${copy.shareLabel} ${copy.shareText}"
        }
        copy.netText?.let { parts += it }
    }
    return parts.filter { it.isNotBlank() }.joinToString(", ")
}

internal fun splitExpenseRowCopy(
    record: SplitExpenseRecord,
    snapshot: SplitGroupSnapshot,
    zone: ZoneId = ZoneId.systemDefault(),
): SplitExpenseRowCopy {
    val expense = record.expense
    val title = expense.title.trim()
    val membersById = snapshot.members.associateBy { it.id }
    val me = splitMeMember(snapshot)
    val payers = record.payers.filter { it.amountPaise > 0L }
    val amount = splitAmountText(expense.amountPaise)
    val paidText = when {
        payers.isEmpty() -> "No one paid $amount"
        payers.size == 1 && me != null && payers.single().memberId == me.id -> "You paid $amount"
        payers.size == 1 -> "${splitMemberName(membersById, payers.single().memberId)} paid $amount"
        else -> "${payers.size} people paid $amount"
    }
    val engineExpense = expense.toSplitExpense(record.parts, record.payers)
    val loan = engineExpense?.let { loanOf(it) }
    val dateText = splitDateLabel(expense.dateMs, zone)
    val icon = splitCategoryIconForTitle(title)
    if (loan != null) {
        val note = record.loanNote()
        return SplitExpenseRowCopy(
            title = splitLoanSentence(loan, snapshot, note = null),
            dateText = dateText,
            paidText = note.orEmpty(),
            shareLabel = null,
            shareText = null,
            netLabel = null,
            netAmount = null,
            notInvolved = false,
            icon = icon,
            isLoan = true,
        )
    }
    val view = if (me != null && engineExpense != null) viewOf(engineExpense, me.id) else null
    return if (view is ExpenseView.Involved) {
        val shareText = splitAmountText(view.sharePaise)
        val netLabel = when {
            view.netPaise > 0L -> "you get back"
            view.netPaise < 0L -> "you owe"
            else -> null
        }
        SplitExpenseRowCopy(
            title = title,
            dateText = dateText,
            paidText = paidText,
            shareLabel = "your share",
            shareText = shareText,
            netLabel = netLabel,
            netAmount = netLabel?.let { splitAmountText(kotlin.math.abs(view.netPaise)) },
            notInvolved = false,
            youGetBack = view.netPaise > 0L,
            icon = icon,
        )
    } else {
        SplitExpenseRowCopy(
            title = title,
            dateText = dateText,
            paidText = paidText,
            shareLabel = null,
            shareText = null,
            netLabel = null,
            netAmount = null,
            notInvolved = true,
            icon = icon,
        )
    }
}

internal data class SplitPaymentRowCopy(
    val title: String,
    val dateText: String,
) {
    val metaText: String get() = "$dateText · Payment"
}

internal fun splitPaymentRowDescription(copy: SplitPaymentRowCopy): String =
    "${copy.title}, ${copy.metaText}"

internal fun splitPaymentRowCopy(
    payment: SplitPaymentEntity,
    snapshot: SplitGroupSnapshot,
    zone: ZoneId = ZoneId.systemDefault(),
): SplitPaymentRowCopy {
    val membersById = snapshot.members.associateBy { it.id }
    val me = splitMeMember(snapshot)
    val from = splitMemberName(membersById, payment.fromId)
    val to = splitMemberName(membersById, payment.toId)
    val amount = splitAmountText(payment.amountPaise)
    val title = when {
        me != null && payment.fromId == me.id -> "You paid $to $amount"
        me != null && payment.toId == me.id -> "$from paid you $amount"
        else -> "$from paid $to $amount"
    }
    return SplitPaymentRowCopy(
        title = title,
        dateText = splitDateLabel(payment.dateMs, zone),
    )
}

internal sealed interface SplitEntry {
    val dateMs: Long
    val id: String

    data class Expense(val record: SplitExpenseRecord) : SplitEntry {
        override val dateMs: Long get() = record.expense.dateMs
        override val id: String get() = record.expense.id
    }

    data class Payment(val payment: SplitPaymentEntity) : SplitEntry {
        override val dateMs: Long get() = payment.dateMs
        override val id: String get() = payment.id
    }
}

internal data class SplitDaySection(
    val day: LocalDate,
    val label: String,
    val entries: List<SplitEntry>,
)

/** Expenses and payments grouped by day, newest first. */
internal fun splitDaySections(
    snapshot: SplitGroupSnapshot,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
): List<SplitDaySection> {
    val entries = snapshot.expenses.map { SplitEntry.Expense(it) } + snapshot.payments.map { SplitEntry.Payment(it) }
    return entries
        .groupBy { Instant.ofEpochMilli(it.dateMs).atZone(zone).toLocalDate() }
        .map { (day, dayEntries) ->
            SplitDaySection(
                day = day,
                label = splitDayLabel(day, today),
                entries = dayEntries.sortedWith(compareByDescending<SplitEntry> { it.dateMs }.thenBy { it.id }),
            )
        }
        .sortedByDescending { it.day }
}

internal fun splitDayLabel(day: LocalDate, today: LocalDate): String = when {
    day == today -> "Today"
    day == today.minusDays(1) -> "Yesterday"
    day.year == today.year -> formatShortDayMonth(day)
    else -> formatShortDayMonth(day)
}

/** "You're owed" above the big amount on a group page; null when there is nothing to settle. */
internal fun splitGroupDirection(netPaise: Paise): String? = when {
    netPaise > 0L -> "You're owed"
    netPaise < 0L -> "You owe"
    else -> null
}

/** Null when the person can be removed; otherwise a plain reason shown in place of Remove. */
internal fun splitRemoveBlockedReason(
    name: String,
    netPaise: Paise,
): String? {
    if (netPaise == 0L) return null
    val amount = splitAmountText(if (netPaise < 0L) -netPaise else netPaise)
    return "$name's balance is $amount."
}

/** Null when you can leave the group. */
internal fun splitLeaveBlockedReason(netPaise: Paise): String? =
    if (netPaise == 0L) null else "${splitGroupPositionText(netPaise)} here."

/** Null when the group can be deleted: nobody in it owes anything. */
internal fun splitDeleteBlockedReason(snapshot: SplitGroupSnapshot): String? =
    if (snapshot.netBalances.values.all { it == 0L }) {
        null
    } else {
        "Someone still has a balance here."
    }

internal data class SplitRemovableMember(
    val id: String,
    val name: String,
    val blockedReason: String?,
)

internal fun splitRemovableMembers(snapshot: SplitGroupSnapshot): List<SplitRemovableMember> =
    snapshot.activeMembers
        .filter { !it.isMe }
        .map { member ->
            val name = member.name.trim().takeIf { it.isNotEmpty() } ?: "Someone"
            SplitRemovableMember(
                id = member.id,
                name = name,
                blockedReason = splitRemoveBlockedReason(name, snapshot.netBalances[member.id] ?: 0L),
            )
        }

internal fun splitPersonKey(name: String): String = name.trim().lowercase()

/** Why [input] can't be added as a person, or null when it can. */
internal fun splitPersonNameError(
    existingNames: List<String>,
    input: String,
    meName: String = SPLIT_DEFAULT_ME_NAME,
): String? {
    val trimmed = input.trim()
    return when {
        trimmed.isEmpty() -> "Enter a name."
        splitPersonKey(trimmed) == splitPersonKey(meName) ||
            existingNames.any { splitPersonKey(it) == splitPersonKey(trimmed) } ->
            "That name is already in the group."

        else -> null
    }
}

internal fun splitCanAddPerson(
    existingNames: List<String>,
    input: String,
    meName: String = SPLIT_DEFAULT_ME_NAME,
): Boolean = splitPersonNameError(existingNames, input, meName) == null

internal fun splitDeleteGroupPrompt(groupName: String): String =
    "Deletes $groupName and its expenses. It can't be undone."
