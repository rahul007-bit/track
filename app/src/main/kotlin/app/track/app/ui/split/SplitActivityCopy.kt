package app.track.app.ui.split

import androidx.compose.runtime.saveable.Saver
import app.track.app.SplitActivityActions
import app.track.app.SplitActivityEntity
import app.track.app.SplitGroupEntity
import app.track.app.SplitKinds
import app.track.app.SplitMemberEntity
import app.track.app.SplitGroupSnapshot
import app.track.app.ui.formatDayHeaderLabel
import app.track.core.split.SplitLoan
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal sealed interface SplitActivityFilter {
    val label: String

    data object Everything : SplitActivityFilter {
        override val label: String get() = "Everything"
    }

    data class Group(val groupId: String, val name: String) : SplitActivityFilter {
        override val label: String get() = name.trim().ifEmpty { "Group" }
    }

    data class Person(val key: String, val name: String) : SplitActivityFilter {
        override val label: String get() = name.trim().ifEmpty { "Someone" }
    }
}

internal val SplitActivityFilterSaver: Saver<SplitActivityFilter, ArrayList<String>> = Saver(
    save = { filter ->
        when (filter) {
            SplitActivityFilter.Everything -> arrayListOf("all")
            is SplitActivityFilter.Group -> arrayListOf("group", filter.groupId, filter.name)
            is SplitActivityFilter.Person -> arrayListOf("person", filter.key, filter.name)
        }
    },
    restore = { values ->
        when (values.getOrNull(0)) {
            "group" -> SplitActivityFilter.Group(values.getOrNull(1).orEmpty(), values.getOrNull(2).orEmpty())
            "person" -> SplitActivityFilter.Person(values.getOrNull(1).orEmpty(), values.getOrNull(2).orEmpty())
            else -> SplitActivityFilter.Everything
        }
    },
)

internal data class SplitActivityRow(
    val key: String,
    val id: Long,
    val groupId: String,
    val atMs: Long,
    val serverSeq: Long?,
    val day: LocalDate,
    val dayLabel: String,
    val sentence: String,
    val meta: String,
    val clickable: Boolean,
    val targetGroupId: String,
    val targetPersonName: String?,
    val involvedPersonKeys: Set<String>,
)

internal data class SplitActivityDaySection(
    val day: LocalDate,
    val label: String,
    val rows: List<SplitActivityRow>,
)

internal data class SplitActivityFeed(
    val rows: List<SplitActivityRow>,
    val groupOptions: List<SplitActivityFilter.Group>,
    val personOptions: List<SplitActivityFilter.Person>,
)

private const val SplitActivityExpenseChangedTitle = "title"
private const val SplitActivityExpenseChangedAmount = "amount"
private const val SplitActivityExpenseChangedDate = "date"
private const val SplitActivityExpenseChangedPayers = "payers"
private const val SplitActivityExpenseChangedSplit = "split"
private const val SplitActivityExpenseChangedPeople = "people"

private val splitActivityTimeFormat = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

internal fun buildSplitActivityFeed(
    activity: List<SplitActivityEntity>,
    groups: List<SplitGroupEntity>,
    members: List<SplitMemberEntity>,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
    snapshots: List<SplitGroupSnapshot> = emptyList(),
): SplitActivityFeed {
    val groupsById = groups.associateBy { it.id }
    val membersByGroup = members.groupBy { it.groupId }
    val loansByGroup = snapshots.associate { snapshot ->
        snapshot.group.id to snapshot.liveLoansByExpenseId()
    }
    val rows = activity.map { event ->
        val group = groupsById[event.groupId]
        val groupMembers = membersByGroup[event.groupId].orEmpty()
        val meMember = groupMembers.firstOrNull { it.isMe && !it.removed && !it.deleted }
            ?: groupMembers.firstOrNull { it.isMe && !it.deleted }
            ?: groupMembers.firstOrNull { it.isMe }
        val names = HashMap<String, String>(groupMembers.size)
        for (member in groupMembers) {
            val name = member.name.trim()
            if (name.isNotEmpty() && member.id !in names) names[member.id] = name
        }
        val isDirect = group?.name?.isBlank() == true
        val otherMember = if (isDirect) {
            groupMembers.firstOrNull { !it.isMe && !it.deleted && !it.removed }
                ?: groupMembers.firstOrNull { !it.isMe && !it.deleted }
        } else {
            null
        }
        val otherName = otherMember?.name?.trim()?.takeIf { it.isNotEmpty() }
        val groupName = group?.name?.trim().orEmpty()
        val contextName = when {
            isDirect -> otherName ?: groupName.ifEmpty { "Split" }
            groupName.isNotEmpty() -> groupName
            else -> "Split"
        }
        val sentence = splitActivitySentence(
            event = event,
            memberNames = names,
            meMemberId = meMember?.id,
            loan = loansByGroup[event.groupId]?.get(event.recordId),
        )
        val localTime = Instant.ofEpochMilli(event.atMs).atZone(zone)
        val day = localTime.toLocalDate()
        val activeMe = group != null && !group.deleted &&
            groupMembers.any { it.isMe && !it.removed && !it.deleted }
        SplitActivityRow(
            key = "activity-${event.id}",
            id = event.id,
            groupId = event.groupId,
            atMs = event.atMs,
            serverSeq = event.serverSeq,
            day = day,
            dayLabel = formatDayHeaderLabel(day, today),
            sentence = sentence,
            meta = "$contextName · ${localTime.format(splitActivityTimeFormat).lowercase(Locale.ENGLISH)}",
            clickable = activeMe,
            targetGroupId = event.groupId,
            targetPersonName = if (isDirect) otherName else null,
            involvedPersonKeys = splitActivityInvolvedKeys(event, names, meMember?.id),
        )
    }.sortedWith(
        compareByDescending<SplitActivityRow> { it.atMs }
            .thenByDescending { it.serverSeq ?: Long.MIN_VALUE }
            .thenByDescending { it.id },
    )

    val activityGroupIds = activity.mapTo(HashSet()) { it.groupId }
    val groupOptions = groups.mapNotNull { group ->
        if (group.id !in activityGroupIds || group.deleted || group.name.isBlank()) return@mapNotNull null
        val active = membersByGroup[group.id].orEmpty().any { it.isMe && !it.removed && !it.deleted }
        if (!active) null else SplitActivityFilter.Group(group.id, group.name.trim())
    }
    val peopleByKey = LinkedHashMap<String, String>()
    for (group in groups) {
        if (group.deleted) continue
        val groupMembers = membersByGroup[group.id].orEmpty()
        if (groupMembers.none { it.isMe && !it.removed && !it.deleted }) continue
        for (member in groupMembers) {
            if (member.isMe || member.removed || member.deleted) continue
            val name = member.name.trim().takeIf { it.isNotEmpty() } ?: continue
            peopleByKey.putIfAbsent(splitPersonKey(name), name)
        }
    }
    val personOptions = peopleByKey.entries
        .sortedBy { it.key }
        .map { SplitActivityFilter.Person(it.key, it.value) }
    return SplitActivityFeed(rows = rows, groupOptions = groupOptions, personOptions = personOptions)
}

internal fun splitActivityFilteredSections(
    rows: List<SplitActivityRow>,
    filter: SplitActivityFilter,
): List<SplitActivityDaySection> {
    val visible = when (filter) {
        SplitActivityFilter.Everything -> rows
        is SplitActivityFilter.Group -> rows.filter { it.groupId == filter.groupId }
        is SplitActivityFilter.Person -> rows.filter { filter.key in it.involvedPersonKeys }
    }
    val sections = ArrayList<SplitActivityDaySection>()
    var currentDay: LocalDate? = null
    var currentRows = ArrayList<SplitActivityRow>()
    for (row in visible) {
        if (row.day != currentDay) {
            if (currentDay != null && currentRows.isNotEmpty()) {
                sections += SplitActivityDaySection(currentDay, currentRows.first().dayLabel, currentRows)
            }
            currentDay = row.day
            currentRows = ArrayList()
        }
        currentRows += row
    }
    if (currentDay != null && currentRows.isNotEmpty()) {
        sections += SplitActivityDaySection(currentDay, currentRows.first().dayLabel, currentRows)
    }
    return sections
}

private fun splitActivityInvolvedKeys(
    event: SplitActivityEntity,
    names: Map<String, String>,
    meMemberId: String?,
): Set<String> {
    val keys = HashSet<String>()
    fun addName(name: String?) {
        val trimmed = name?.trim()?.takeIf { it.isNotEmpty() } ?: return
        keys += splitPersonKey(trimmed)
    }
    fun addMember(memberId: String?, fallbackName: String? = null) {
        if (memberId == null || memberId == meMemberId) return
        addName(names[memberId] ?: fallbackName)
    }
    addMember(event.actorMemberId)
    when (event.kind) {
        SplitKinds.PAYMENT -> {
            addMember(event.fromId)
            addMember(event.toId)
        }
        SplitKinds.EXPENSE -> {
            event.memberIds.split(',').forEach { id -> addMember(id.trim()) }
        }
        SplitKinds.MEMBER -> addMember(event.recordId, event.text)
    }
    return keys
}

internal fun splitActivitySentence(
    event: SplitActivityEntity,
    memberNames: Map<String, String>,
    meMemberId: String?,
    loan: SplitLoan? = null,
): String {
    val context = SplitActivitySentenceContext(memberNames, meMemberId)
    return when (event.kind) {
        SplitKinds.GROUP -> splitActivityGroupSentence(event, context)
        SplitKinds.MEMBER -> splitActivityMemberSentence(event, context)
        SplitKinds.EXPENSE -> splitActivityExpenseSentence(event, context, loan)
        SplitKinds.PAYMENT -> splitActivityPaymentSentence(event, context)
        else -> {
            val actor = context.actor(event.actorMemberId)
            when (actor) {
                "You" -> "You changed something"
                null -> "Something changed"
                else -> "$actor changed something"
            }
        }
    }
}

private class SplitActivitySentenceContext(
    private val names: Map<String, String>,
    val meMemberId: String?,
) {
    fun loanSentence(loan: SplitLoan, note: String?): String =
        splitLoanSentenceFromNames(loan, names, meMemberId, note)

    fun nameOf(memberId: String?): String? =
        memberId?.let { names[it] }?.trim()?.takeIf { it.isNotEmpty() }

    fun actor(actorMemberId: String?): String? = when {
        actorMemberId == null -> null
        actorMemberId == meMemberId -> "You"
        else -> nameOf(actorMemberId)
    }

    fun memberName(recordId: String, fallback: String? = null): String {
        if (recordId == meMemberId) return "you"
        return nameOf(recordId)
            ?: fallback?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Someone"
    }

    fun memberNameStart(recordId: String, fallback: String? = null): String {
        if (recordId == meMemberId) return "You"
        return nameOf(recordId)
            ?: fallback?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Someone"
    }
}

private fun splitActivityGroupSentence(event: SplitActivityEntity, context: SplitActivitySentenceContext): String {
    val actor = context.actor(event.actorMemberId)
    val name = event.text?.trim()?.takeIf { it.isNotEmpty() } ?: "Unnamed group"
    return when (event.action) {
        SplitActivityActions.ADDED -> when (actor) {
            "You" -> "You created the group"
            null -> "The group was created"
            else -> "$actor created the group"
        }
        SplitActivityActions.EDITED -> when (actor) {
            "You" -> "You renamed the group to $name"
            null -> "The group was renamed to $name"
            else -> "$actor renamed the group to $name"
        }
        SplitActivityActions.DELETED -> when (actor) {
            "You" -> "You deleted the group"
            null -> "The group was deleted"
            else -> "$actor deleted the group"
        }
        SplitActivityActions.RESTORED -> when (actor) {
            "You" -> "You restored the group"
            null -> "The group was restored"
            else -> "$actor restored the group"
        }
        else -> when (actor) {
            "You" -> "You changed the group"
            null -> "The group changed"
            else -> "$actor changed the group"
        }
    }
}

private fun splitActivityMemberSentence(event: SplitActivityEntity, context: SplitActivitySentenceContext): String {
    val actor = context.actor(event.actorMemberId)
    val recordId = event.recordId
    val isMe = recordId == context.meMemberId
    val newName = event.text?.trim()?.takeIf { it.isNotEmpty() }
        ?: context.nameOf(recordId)
        ?: "Someone"
    val previousName = event.previousText?.trim()?.takeIf { it.isNotEmpty() }
    val target = context.memberName(recordId, event.text)
    val targetStart = context.memberNameStart(recordId, event.text)
    fun removedSentence(): String = when (actor) {
        "You" -> if (isMe) "You were removed" else "You removed $target"
        null -> if (isMe) "You were removed" else "$targetStart was removed"
        else -> if (isMe) "$actor removed you" else "$actor removed $target"
    }
    return when (event.action) {
        SplitActivityActions.JOINED -> if (isMe) "You joined" else "$targetStart joined"
        SplitActivityActions.LEFT -> if (isMe) "You left" else "$targetStart left"
        SplitActivityActions.ADDED -> when (actor) {
            "You" -> if (isMe) "You were added" else "You added $target"
            null -> if (isMe) "You were added" else "$targetStart was added"
            else -> if (isMe) "$actor added you" else "$actor added $target"
        }
        SplitActivityActions.REMOVED, SplitActivityActions.DELETED -> removedSentence()
        SplitActivityActions.RESTORED -> when (actor) {
            "You" -> if (isMe) "You were added back" else "You added $target back"
            null -> if (isMe) "You were added back" else "$targetStart was added back"
            else -> if (isMe) "$actor added you back" else "$actor added $target back"
        }
        SplitActivityActions.EDITED -> {
            if (previousName == null) {
                when (actor) {
                    "You" -> if (isMe) "You renamed yourself to $newName" else "You changed a name to $newName"
                    null -> if (isMe) "You were renamed to $newName" else "A name was changed to $newName"
                    else -> if (isMe) "$actor renamed you to $newName" else "$actor changed a name to $newName"
                }
            } else {
                val selfRename = event.actorMemberId != null && event.actorMemberId == recordId
                when {
                    selfRename && actor == "You" -> "You renamed yourself to $newName"
                    selfRename && actor != null -> "$actor renamed to $newName"
                    actor == "You" -> if (isMe) "You renamed yourself to $newName" else "You renamed $previousName to $newName"
                    actor == null -> "$previousName was renamed to $newName"
                    isMe -> "$actor renamed you to $newName"
                    else -> "$actor renamed $previousName to $newName"
                }
            }
        }
        else -> when (actor) {
            "You" -> "You changed a person"
            null -> "A person changed"
            else -> "$actor changed a person"
        }
    }
}

private fun splitActivityChangedFields(changed: List<String>): String {
    val names = changed.map {
        when (it) {
            SplitActivityExpenseChangedTitle -> "name"
            SplitActivityExpenseChangedPayers -> "payer"
            else -> it
        }
    }
    return names.dropLast(1).joinToString(", ") + " and " + names.last()
}

private fun splitActivityExpenseSentence(
    event: SplitActivityEntity,
    context: SplitActivitySentenceContext,
    loan: SplitLoan?,
): String {
    if (loan != null && event.action == SplitActivityActions.ADDED) {
        val note = event.text?.trim()?.takeIf { it.isNotEmpty() && it != SPLIT_LOAN_DEFAULT_TITLE }
        return context.loanSentence(loan, note)
    }
    val actor = context.actor(event.actorMemberId)
    val title = event.text?.trim()?.takeIf { it.isNotEmpty() } ?: "an expense"
    val amount = event.amountPaise?.let { splitAmountText(it) }
    val amountSuffix = amount?.let { ", $it" }.orEmpty()
    val previousAmount = event.previousAmountPaise?.let { splitAmountText(it) }
    val previousTitle = event.previousText?.trim()?.takeIf { it.isNotEmpty() }
    return when (event.action) {
        SplitActivityActions.ADDED -> when (actor) {
            "You" -> "You added $title$amountSuffix"
            null -> if (amount != null) "$title, $amount was added" else "$title was added"
            else -> "$actor added $title$amountSuffix"
        }
        SplitActivityActions.DELETED -> when (actor) {
            "You" -> "You deleted $title$amountSuffix"
            null -> if (amount != null) "$title, $amount was deleted" else "$title was deleted"
            else -> "$actor deleted $title$amountSuffix"
        }
        SplitActivityActions.RESTORED -> when (actor) {
            "You" -> "You restored $title$amountSuffix"
            null -> if (amount != null) "$title, $amount was restored" else "$title was restored"
            else -> "$actor restored $title$amountSuffix"
        }
        SplitActivityActions.EDITED -> {
            val changed = event.changed.split(',')
                .map { it.trim() }
                .filter {
                    it == SplitActivityExpenseChangedTitle ||
                        it == SplitActivityExpenseChangedAmount ||
                        it == SplitActivityExpenseChangedDate ||
                        it == SplitActivityExpenseChangedPayers ||
                        it == SplitActivityExpenseChangedSplit ||
                        it == SplitActivityExpenseChangedPeople
                }
                .distinct()
            when {
                changed.isEmpty() -> when (actor) {
                    "You" -> "You edited $title"
                    null -> "$title was edited"
                    else -> "$actor edited $title"
                }
                changed.size > 1 -> {
                    val what = splitActivityChangedFields(changed)
                    val now = if (amount != null && SplitActivityExpenseChangedAmount in changed) ", now $amount" else ""
                    when (actor) {
                        "You" -> "You changed the $what of $title$now"
                        null -> "The $what of $title changed$now"
                        else -> "$actor changed the $what of $title$now"
                    }
                }
                else -> when (changed.single()) {
                    SplitActivityExpenseChangedTitle -> {
                        val oldTitle = previousTitle ?: "the old title"
                        when (actor) {
                            "You" -> "You renamed $oldTitle to $title"
                            null -> "$oldTitle was renamed to $title"
                            else -> "$actor renamed $oldTitle to $title"
                        }
                    }
                    SplitActivityExpenseChangedAmount -> when {
                        previousAmount != null && amount != null -> when (actor) {
                            "You" -> "You changed $title from $previousAmount to $amount"
                            null -> "$title changed from $previousAmount to $amount"
                            else -> "$actor changed $title from $previousAmount to $amount"
                        }
                        amount != null -> when (actor) {
                            "You" -> "You changed the amount for $title to $amount"
                            null -> "The amount for $title changed to $amount"
                            else -> "$actor changed the amount for $title to $amount"
                        }
                        else -> when (actor) {
                            "You" -> "You changed the amount for $title"
                            null -> "The amount for $title changed"
                            else -> "$actor changed the amount for $title"
                        }
                    }
                    SplitActivityExpenseChangedSplit -> when (actor) {
                        "You" -> "You changed how $title is split"
                        null -> "How $title is split changed"
                        else -> "$actor changed how $title is split"
                    }
                    SplitActivityExpenseChangedPayers -> when (actor) {
                        "You" -> "You changed who paid for $title"
                        null -> "Who paid for $title changed"
                        else -> "$actor changed who paid for $title"
                    }
                    SplitActivityExpenseChangedDate -> when (actor) {
                        "You" -> "You changed the date for $title"
                        null -> "The date for $title changed"
                        else -> "$actor changed the date for $title"
                    }
                    else -> when (actor) {
                        "You" -> "You changed who's in $title"
                        null -> "Who's in $title changed"
                        else -> "$actor changed who's in $title"
                    }
                }
            }
        }
        else -> when (actor) {
            "You" -> "You changed $title$amountSuffix"
            null -> "$title changed"
            else -> "$actor changed $title$amountSuffix"
        }
    }
}

private fun splitActivityPaymentSentence(event: SplitActivityEntity, context: SplitActivitySentenceContext): String {
    val actor = context.actor(event.actorMemberId)
    val actorId = event.actorMemberId
    val amount = event.amountPaise?.let { splitAmountText(it) }
    val paymentNoun = if (amount != null) "$amount payment" else "payment"
    val fromId = event.fromId
    val toId = event.toId
    val fromIsMe = fromId != null && fromId == context.meMemberId
    val toIsMe = toId != null && toId == context.meMemberId
    val fromMid = if (fromIsMe) "you" else context.nameOf(fromId) ?: "Someone"
    val fromStart = if (fromIsMe) "You" else context.nameOf(fromId) ?: "Someone"
    val toMid = if (toIsMe) "you" else context.nameOf(toId) ?: "Someone"
    val actorIsSide = actorId != null && (actorId == fromId || actorId == toId)
    fun paidSentence(): String = when {
        fromIsMe -> "You paid $toMid ${amount.orEmpty()}".trimEnd()
        toIsMe -> "$fromStart paid you ${amount.orEmpty()}".trimEnd()
        else -> "$fromStart paid $toMid ${amount.orEmpty()}".trimEnd()
    }
    fun directionPhrase(): String = when {
        actorId != null && actorId == fromId -> " to $toMid"
        actorId != null && actorId == toId -> " from $fromMid"
        else -> " from $fromMid to $toMid"
    }
    return when (event.action) {
        SplitActivityActions.ADDED -> when {
            actor == null -> "A $paymentNoun from $fromMid to $toMid was added"
            actorIsSide -> paidSentence()
            else -> "$actor recorded that $fromMid paid $toMid ${amount.orEmpty()}".trimEnd()
        }
        SplitActivityActions.DELETED -> when (actor) {
            null -> "A $paymentNoun from $fromMid to $toMid was removed"
            else -> "$actor removed a $paymentNoun${directionPhrase()}"
        }
        SplitActivityActions.RESTORED -> when (actor) {
            null -> "A $paymentNoun from $fromMid to $toMid was restored"
            else -> "$actor restored a $paymentNoun${directionPhrase()}"
        }
        SplitActivityActions.EDITED -> {
            val previousAmount = event.previousAmountPaise?.let { splitAmountText(it) }
            val changed = event.changed.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            when {
                actor == null -> when {
                    previousAmount != null && amount != null ->
                        "A payment from $fromMid to $toMid changed from $previousAmount to $amount"
                    else -> "A payment from $fromMid to $toMid was changed"
                }
                previousAmount != null && amount != null && (changed.isEmpty() || "amount" in changed) ->
                    "$actor changed a payment${directionPhrase()} from $previousAmount to $amount"
                else -> "$actor changed a $paymentNoun${directionPhrase()}"
            }
        }
        else -> when (actor) {
            "You" -> "You changed a payment"
            null -> "A payment changed"
            else -> "$actor changed a payment"
        }
    }
}
