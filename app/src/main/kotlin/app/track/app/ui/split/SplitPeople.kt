package app.track.app.ui.split

import app.track.app.SplitGroupSnapshot
import app.track.core.parser.Paise
import app.track.core.split.Transfer

/** One place you share costs with a person: a group, or just the two of you. */
internal data class SplitPersonPlace(
    val groupId: String,
    val name: String,
    val isDirect: Boolean,
    /** Positive when they owe you. */
    val netPaise: Paise,
)

internal data class SplitPerson(
    val name: String,
    val netPaise: Paise,
    val places: List<SplitPersonPlace>,
)

/** Per-pair balance from one group's simplified transfers; positive when [memberId] owes you. */
internal fun splitPairNetPaise(
    transfers: List<Transfer>,
    memberId: String,
    meId: String?,
): Paise {
    if (meId == null) return 0L
    return transfers.sumOf { transfer ->
        when {
            transfer.fromId == memberId && transfer.toId == meId -> transfer.amountPaise
            transfer.fromId == meId && transfer.toId == memberId -> -transfer.amountPaise
            else -> 0L
        }
    }
}

internal fun splitPairNetPaise(snapshot: SplitGroupSnapshot, memberId: String): Paise =
    splitPairNetPaise(snapshot.transfers, memberId, splitMeMember(snapshot)?.id)

/**
 * Everyone you share costs with, open balances first. Names are typed by you, so the same name in
 * two groups counts as one person here; nothing stored is merged.
 */
internal fun splitPeople(snapshots: List<SplitGroupSnapshot>): List<SplitPerson> =
    snapshots
        .flatMap { snapshot ->
            snapshot.activeMembers.filter { !it.isMe }.map { member ->
                val net = splitPairNetPaise(snapshot, member.id)
                addExpensePersonName(member) to
                    SplitPersonPlace(snapshot.group.id, snapshot.group.name, snapshot.isDirect, net)
            }
        }
        .groupBy { (name, _) -> splitPersonKey(name) }
        .values
        .map { found ->
            SplitPerson(
                name = found.first().first,
                netPaise = found.sumOf { it.second.netPaise },
                places = found.map { it.second }.sortedBy { !it.isDirect },
            )
        }
        .sortedWith(compareBy({ it.netPaise == 0L }, { it.name.lowercase() }))

internal fun splitPersonText(netPaise: Paise): String = when {
    netPaise > 0L -> "Owes you ${splitAmountText(netPaise)}"
    netPaise < 0L -> "You owe ${splitAmountText(-netPaise)}"
    else -> "Settled up"
}

internal data class SplitPersonEntryRef(
    val snapshot: SplitGroupSnapshot,
    val entry: SplitEntry,
)

/** Direct-group entries plus loans and payments with this person from shared groups, newest first. */
internal fun splitPersonEntryRefs(
    person: SplitPerson,
    snapshots: List<SplitGroupSnapshot>,
): List<SplitPersonEntryRef> {
    val placesByGroup = person.places.associateBy { it.groupId }
    val refs = ArrayList<SplitPersonEntryRef>()
    for (snapshot in snapshots) {
        val place = placesByGroup[snapshot.group.id] ?: continue
        val personIds = snapshot.activeMembers
            .filter { !it.isMe && splitPersonKey(it.name) == splitPersonKey(person.name) }
            .mapTo(HashSet()) { it.id }
        if (place.isDirect) {
            snapshot.expenses.forEach { record ->
                refs += SplitPersonEntryRef(snapshot, SplitEntry.Expense(record))
            }
            snapshot.payments.forEach { payment ->
                refs += SplitPersonEntryRef(snapshot, SplitEntry.Payment(payment))
            }
        } else {
            snapshot.expenses.forEach { record ->
                val loan = record.loanOrNull()
                if (loan != null && (loan.lenderId in personIds || loan.borrowerId in personIds)) {
                    refs += SplitPersonEntryRef(snapshot, SplitEntry.Expense(record))
                }
            }
            snapshot.payments.forEach { payment ->
                if (payment.fromId in personIds || payment.toId in personIds) {
                    refs += SplitPersonEntryRef(snapshot, SplitEntry.Payment(payment))
                }
            }
        }
    }
    return refs.sortedWith(
        compareByDescending<SplitPersonEntryRef> { it.entry.dateMs }.thenBy { it.entry.id },
    )
}

/** The name a group gets when it is made by picking people for an expense. */
internal fun splitAutoGroupName(names: List<String>): String = when {
    names.size <= 1 -> names.firstOrNull().orEmpty()
    names.size <= 3 -> "${names.dropLast(1).joinToString(", ")} and ${names.last()}"
    else -> "${names.take(2).joinToString(", ")} and ${names.size - 2} others"
}

/** The group made earlier for exactly these people, so picking them again doesn't make another. */
internal fun splitAutoGroupFor(snapshots: List<SplitGroupSnapshot>, names: List<String>): String? {
    val wanted = names.map(::splitPersonKey).toSet()
    return snapshots.firstOrNull { snapshot ->
        val people = snapshot.activeMembers.filter { !it.isMe }.map { it.name }
        !snapshot.isDirect &&
            people.map(::splitPersonKey).toSet() == wanted &&
            snapshot.group.name == splitAutoGroupName(people.sortedBy { it.lowercase() })
    }?.group?.id
}
