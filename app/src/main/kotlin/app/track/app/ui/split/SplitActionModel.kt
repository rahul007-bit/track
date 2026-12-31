package app.track.app.ui.split

import androidx.compose.runtime.saveable.Saver
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitMemberEntity
import app.track.core.parser.Paise
import java.time.ZoneId

internal enum class SplitMoneyDirection {
    MONEY_OUT,
    MONEY_IN,
}

internal enum class SplitAction(val label: String) {
    SHARED("Shared"),
    LENT("Lent"),
    BORROWED("Borrowed"),
    PAID_BACK("Paid back"),
}

internal fun splitActionChoices(direction: SplitMoneyDirection): List<SplitAction> = when (direction) {
    SplitMoneyDirection.MONEY_OUT -> listOf(SplitAction.SHARED, SplitAction.LENT, SplitAction.PAID_BACK)
    SplitMoneyDirection.MONEY_IN -> listOf(SplitAction.BORROWED, SplitAction.PAID_BACK)
}

internal fun splitHomeChoices(): List<SplitAction> = listOf(
    SplitAction.SHARED,
    SplitAction.LENT,
    SplitAction.BORROWED,
)

internal fun splitAnyoneOwesMe(snapshots: List<SplitGroupSnapshot>): Boolean =
    snapshots.any { snapshot ->
        val meId = splitMeMember(snapshot)?.id ?: return@any false
        snapshot.transfers.any { it.toId == meId && it.amountPaise > 0L }
    }

internal fun splitDefaultAction(direction: SplitMoneyDirection, anyoneOwesMe: Boolean): SplitAction = when (direction) {
    SplitMoneyDirection.MONEY_OUT -> SplitAction.SHARED
    SplitMoneyDirection.MONEY_IN -> if (anyoneOwesMe) SplitAction.PAID_BACK else SplitAction.BORROWED
}

internal fun splitDefaultAction(
    direction: SplitMoneyDirection,
    snapshots: List<SplitGroupSnapshot>,
): SplitAction = splitDefaultAction(direction, splitAnyoneOwesMe(snapshots))

internal fun splitHomeDefaultAction(): SplitAction = SplitAction.SHARED

internal fun splitActionHelper(choice: SplitAction, direction: SplitMoneyDirection): String = when (choice) {
    SplitAction.SHARED -> "Split this cost with people"
    SplitAction.LENT -> "They'll pay you back later"
    SplitAction.BORROWED -> "You'll pay them back later"
    SplitAction.PAID_BACK -> when (direction) {
        SplitMoneyDirection.MONEY_IN -> "They're returning money they owe you"
        SplitMoneyDirection.MONEY_OUT -> "You're returning money you owe them"
    }
}

internal fun splitActionTopLine(
    amountPaise: Paise,
    payee: String,
    dateMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): String = listOf(splitAmountText(amountPaise), payee.trim(), splitDateLabel(dateMs, zone))
    .filter { it.isNotEmpty() }
    .joinToString(" · ")

/** Row detail while picking a person to pay back or get paid back by, e.g. "owes you ₹500". */
internal fun splitOwedRowText(netPaise: Paise): String = when {
    netPaise > 0L -> "owes you ${splitAmountText(netPaise)}"
    netPaise < 0L -> "you owe ${splitAmountText(-netPaise)}"
    else -> "Settled up"
}

internal fun splitOwesInPaymentDirection(netPaise: Paise, friendPaysMe: Boolean): Boolean =
    if (friendPaysMe) netPaise > 0L else netPaise < 0L

internal fun splitPaidBackGroupOrder(
    snapshots: List<SplitGroupSnapshot>,
    friendPaysMe: Boolean,
): List<SplitGroupSnapshot> {
    val base = snapshots.filter { !it.isDirect }.sortedByDescending { it.lastActivityMs }
    val (owed, rest) = base.partition { splitOwesInPaymentDirection(splitGroupNetForMe(it), friendPaysMe) }
    return owed + rest
}

internal fun splitPaidBackPeopleOrder(
    people: List<SplitPerson>,
    friendPaysMe: Boolean,
): List<SplitPerson> {
    val (owed, rest) = people.partition { splitOwesInPaymentDirection(it.netPaise, friendPaysMe) }
    return owed + rest
}

internal fun splitValidPicked(
    picked: List<String>,
    snapshots: List<SplitGroupSnapshot>,
    added: List<SplitPersonWithPhone>,
): List<String> {
    val available = (splitPeople(snapshots).map { it.name } + added.map { it.name })
        .distinctBy(::splitPersonKey)
        .associateBy(::splitPersonKey)
    return picked.mapNotNull { available[splitPersonKey(it)] }.distinctBy(::splitPersonKey)
}

internal fun splitPickedPeople(
    picked: List<String>,
    snapshots: List<SplitGroupSnapshot>,
    added: List<SplitPersonWithPhone>,
): List<SplitPersonWithPhone> {
    val addedByKey = added.associateBy { splitPersonKey(it.name) }
    val knownByKey = splitPeople(snapshots).associateBy { splitPersonKey(it.name) }
    return picked.distinctBy(::splitPersonKey).map { name ->
        val key = splitPersonKey(name)
        val match = addedByKey[key]
        when {
            match != null -> SplitPersonWithPhone(name = knownByKey[key]?.name ?: match.name, phoneNational = match.phoneNational)
            else -> SplitPersonWithPhone(name = knownByKey[key]?.name ?: name)
        }
    }
}

internal fun splitShowsContinue(choice: SplitAction, pickedCount: Int, typedPicked: Boolean): Boolean =
    if (choice == SplitAction.SHARED) {
        pickedCount > 0
    } else {
        pickedCount > 0 && (pickedCount > 1 || typedPicked)
    }

internal fun splitGroupOtherMembers(snapshot: SplitGroupSnapshot): List<SplitMemberEntity> =
    snapshot.activeMembers.filter { !it.isMe }

internal sealed interface SplitGroupPickResolution {
    data class Member(val member: SplitMemberEntity) : SplitGroupPickResolution
    data class Choose(val members: List<SplitMemberEntity>) : SplitGroupPickResolution
    data object None : SplitGroupPickResolution
}

internal fun resolveSplitGroupPick(snapshot: SplitGroupSnapshot): SplitGroupPickResolution {
    val others = splitGroupOtherMembers(snapshot)
    return when (others.size) {
        0 -> SplitGroupPickResolution.None
        1 -> SplitGroupPickResolution.Member(others.single())
        else -> SplitGroupPickResolution.Choose(others)
    }
}

internal fun splitGroupMemberPrompt(groupName: String): String =
    "Who in ${groupName.trim().ifBlank { "this group" }}?"

internal data class SplitPickState(
    val picked: List<String> = emptyList(),
    val added: List<SplitPersonWithPhone> = emptyList(),
    val typedPickName: String? = null,
)

internal fun encodeSplitPickState(state: SplitPickState): ArrayList<String> {
    val values = ArrayList<String>()
    values += state.picked.size.toString()
    values += state.picked
    values += state.added.size.toString()
    values += encodeSplitPersonList(state.added)
    values += state.typedPickName.orEmpty()
    return values
}

internal fun decodeSplitPickState(values: List<String>): SplitPickState {
    var index = 0
    fun nextInt(): Int = values.getOrNull(index++)?.toIntOrNull() ?: 0
    val pickedCount = nextInt().coerceAtLeast(0)
    val picked = ArrayList<String>()
    repeat(pickedCount) {
        val value = values.getOrNull(index++) ?: return SplitPickState()
        picked += value
    }
    val addedCount = nextInt().coerceAtLeast(0)
    val encodedAdded = ArrayList<String>()
    repeat(addedCount) {
        val value = values.getOrNull(index++) ?: return SplitPickState()
        encodedAdded += value
    }
    val added = decodeSplitPersonList(encodedAdded)
    val typed = values.getOrNull(index)?.takeIf { it.isNotEmpty() }
    return SplitPickState(picked = picked, added = added, typedPickName = typed)
}

internal val SplitPickStateSaver: Saver<SplitPickState, ArrayList<String>> = Saver(
    save = { encodeSplitPickState(it) },
    restore = { decodeSplitPickState(it) },
)
