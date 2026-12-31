package app.track.app.ui.split

import app.track.app.SplitActivityActions
import app.track.app.SplitActivityEntity
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitKinds
import app.track.app.SplitPaymentEntity
import app.track.app.toSplitExpense
import app.track.app.toSplitMember
import app.track.app.toSplitPayment
import app.track.core.parser.Paise
import app.track.core.split.SplitPayment
import app.track.core.split.netBalances
import app.track.core.split.whoPaysWhom
import java.time.ZoneId
import kotlin.math.abs

internal const val SPLIT_PAYMENT_MATCH_WINDOW_MS = 3L * 24L * 60L * 60L * 1000L

internal fun splitPaymentDatesWithinWindow(
    firstMs: Long,
    secondMs: Long,
    windowMs: Long = SPLIT_PAYMENT_MATCH_WINDOW_MS,
): Boolean {
    val distance = if (firstMs >= secondMs) firstMs - secondMs else secondMs - firstMs
    return distance <= windowMs
}

internal fun splitPlaceLabel(snapshot: SplitGroupSnapshot): String =
    if (snapshot.isDirect) "Just the two of you" else snapshot.group.name.trim().ifEmpty { "Group" }

internal fun splitPaymentsSameDirection(
    first: SplitPaymentEntity,
    second: SplitPaymentEntity,
): Boolean = first.fromId == second.fromId && first.toId == second.toId

internal fun splitPaymentsMatchShape(
    first: SplitPaymentEntity,
    second: SplitPaymentEntity,
    windowMs: Long = SPLIT_PAYMENT_MATCH_WINDOW_MS,
): Boolean =
    splitPaymentsSameDirection(first, second) &&
        first.amountPaise == second.amountPaise &&
        splitPaymentDatesWithinWindow(first.dateMs, second.dateMs, windowMs)

internal data class RepaymentTargetChoice(
    val groupId: String,
    val memberId: String,
    val placeLabel: String,
    val isDirect: Boolean,
    val owedText: String,
    /** Signed like SplitPersonPlace: positive when they owe you. */
    val netPaise: Paise,
)

internal sealed interface RepaymentTargetPlan {
    data class Use(val target: RepaymentTargetChoice) : RepaymentTargetPlan
    data class Choose(val choices: List<RepaymentTargetChoice>) : RepaymentTargetPlan
    data object Direct : RepaymentTargetPlan
}

/** Groups with this person (same name matching as [splitPeople]) where the simplified balance runs the payment's way. */
internal fun splitRepaymentTargetChoices(
    snapshots: List<SplitGroupSnapshot>,
    personName: String,
    friendPaysMe: Boolean,
): List<RepaymentTargetChoice> {
    val key = splitPersonKey(personName)
    if (key.isEmpty()) return emptyList()
    val choices = ArrayList<RepaymentTargetChoice>()
    for (snapshot in snapshots) {
        if (snapshot.group.deleted) continue
        for (member in snapshot.activeMembers) {
            if (member.isMe) continue
            if (splitPersonKey(member.name) != key) continue
            val net = splitPairNetPaise(snapshot, member.id)
            val matchesDirection = if (friendPaysMe) net > 0L else net < 0L
            if (!matchesDirection) continue
            val displayName = addExpensePersonName(member)
            val owedText = if (net > 0L) {
                "$displayName owes you ${splitAmountText(net)}"
            } else {
                "You owe $displayName ${splitAmountText(-net)}"
            }
            choices += RepaymentTargetChoice(
                groupId = snapshot.group.id,
                memberId = member.id,
                placeLabel = splitPlaceLabel(snapshot),
                isDirect = snapshot.isDirect,
                owedText = owedText,
                netPaise = net,
            )
        }
    }
    return choices.sortedWith(
        compareBy<RepaymentTargetChoice> { it.isDirect }
            .thenByDescending { abs(it.netPaise) }
            .thenBy { it.placeLabel.lowercase() }
            .thenBy { it.memberId },
    )
}

internal fun planRepaymentTarget(
    snapshots: List<SplitGroupSnapshot>,
    personName: String,
    friendPaysMe: Boolean,
): RepaymentTargetPlan {
    val choices = splitRepaymentTargetChoices(snapshots, personName, friendPaysMe)
    return when (choices.size) {
        0 -> RepaymentTargetPlan.Direct
        1 -> RepaymentTargetPlan.Use(choices.single())
        else -> RepaymentTargetPlan.Choose(choices)
    }
}

/** Per-pair balance after adding a payment, using the same simplified transfers the group page shows. */
internal fun splitPairNetAfterPayment(
    snapshot: SplitGroupSnapshot,
    memberId: String,
    friendPaysMe: Boolean,
    amountPaise: Paise,
): Paise {
    val me = splitMeMember(snapshot)?.id ?: return splitPairNetPaise(snapshot, memberId)
    if (amountPaise <= 0L) return splitPairNetPaise(snapshot, memberId)
    val members = snapshot.members.map { it.toSplitMember() }
    val expenses = snapshot.expenses.mapNotNull { record ->
        record.expense.toSplitExpense(record.parts, record.payers)
    }
    val payments = snapshot.payments.map { it.toSplitPayment() }
    val preview = SplitPayment(
        id = "repayment-preview",
        fromId = if (friendPaysMe) memberId else me,
        toId = if (friendPaysMe) me else memberId,
        amountPaise = amountPaise,
        dateMs = 0L,
    )
    val transfers = whoPaysWhom(netBalances(members, expenses, payments + preview))
    return splitPairNetPaise(transfers, memberId, me)
}

internal data class RepaymentTargetSummary(
    val placeLabel: String,
    val currentNetPaise: Paise,
    val afterNetPaise: Paise,
    val currentLine: String?,
    val resultLine: String?,
    val resultOverpaid: Boolean,
)

internal fun splitRepaymentTargetSummary(
    snapshot: SplitGroupSnapshot,
    memberId: String,
    personName: String,
    friendPaysMe: Boolean,
    amountPaise: Paise,
): RepaymentTargetSummary {
    val name = personName.trim().ifEmpty { "them" }
    val current = splitPairNetPaise(snapshot, memberId)
    val after = if (amountPaise <= 0L) {
        current
    } else {
        splitPairNetAfterPayment(snapshot, memberId, friendPaysMe, amountPaise)
    }
    val placeLabel = splitPlaceLabel(snapshot)
    val currentLine = when {
        current > 0L -> "$name owes you ${splitAmountText(current)}"
        current < 0L -> "You owe $name ${splitAmountText(-current)}"
        else -> null
    }
    val overpaid = (friendPaysMe && after < 0L) || (!friendPaysMe && after > 0L)
    val resultLine = when {
        amountPaise <= 0L -> null
        overpaid && friendPaysMe -> "You'll owe $name ${splitAmountText(-after)} after this"
        overpaid -> "$name will owe you ${splitAmountText(after)} after this"
        friendPaysMe && after > 0L && current > 0L && after < current ->
            "$name will still owe you ${splitAmountText(after)}"
        !friendPaysMe && after < 0L && current < 0L && after > current ->
            "You'll still owe $name ${splitAmountText(-after)}"
        after == 0L && current != 0L -> "Settled up after this"
        else -> null
    }
    return RepaymentTargetSummary(
        placeLabel = placeLabel,
        currentNetPaise = current,
        afterNetPaise = after,
        currentLine = currentLine,
        resultLine = resultLine,
        resultOverpaid = overpaid && amountPaise > 0L,
    )
}

internal data class SplitPaymentMatch(
    val payment: SplitPaymentEntity,
    val groupId: String,
    val memberId: String,
    val placeLabel: String,
    val isDirect: Boolean,
    val fromName: String = "",
    val toName: String = "",
    val meId: String? = null,
)

internal fun splitPaymentMatchesForPerson(
    snapshots: List<SplitGroupSnapshot>,
    personName: String,
    friendPaysMe: Boolean,
    amountPaise: Paise,
    bankDateMs: Long,
    windowMs: Long = SPLIT_PAYMENT_MATCH_WINDOW_MS,
): List<SplitPaymentMatch> {
    val key = splitPersonKey(personName)
    if (key.isEmpty() || amountPaise <= 0L) return emptyList()
    val matches = ArrayList<SplitPaymentMatch>()
    for (snapshot in snapshots) {
        if (snapshot.group.deleted) continue
        val me = splitMeMember(snapshot)?.id ?: continue
        val people = snapshot.activeMembers.filter { !it.isMe && splitPersonKey(it.name) == key }
        if (people.isEmpty()) continue
        for (member in people) {
            for (payment in snapshot.payments) {
                if (payment.deleted) continue
                if (payment.transactionId != null) continue
                if (payment.amountPaise != amountPaise) continue
                if (!splitPaymentDatesWithinWindow(payment.dateMs, bankDateMs, windowMs)) continue
                val directionMatches = if (friendPaysMe) {
                    payment.fromId == member.id && payment.toId == me
                } else {
                    payment.fromId == me && payment.toId == member.id
                }
                if (!directionMatches) continue
                val members = snapshot.members.associateBy { it.id }
                fun memberName(id: String): String =
                    members[id]?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Someone"
                matches += SplitPaymentMatch(
                    payment = payment,
                    groupId = snapshot.group.id,
                    memberId = member.id,
                    placeLabel = splitPlaceLabel(snapshot),
                    isDirect = snapshot.isDirect,
                    fromName = memberName(payment.fromId),
                    toName = memberName(payment.toId),
                    meId = me,
                )
            }
        }
    }
    return matches.sortedWith(
        compareBy<SplitPaymentMatch> { abs(it.payment.dateMs - bankDateMs) }
            .thenBy { it.placeLabel.lowercase() }
            .thenBy { it.payment.id },
    )
}

/** Best live unlinked twin for a remotely deleted payment: nearest date, then smallest id. */
internal fun findPaymentLinkTwin(
    deleted: SplitPaymentEntity,
    livePayments: List<SplitPaymentEntity>,
    windowMs: Long = SPLIT_PAYMENT_MATCH_WINDOW_MS,
): SplitPaymentEntity? = livePayments
    .filter { payment ->
        !payment.deleted &&
            payment.id != deleted.id &&
            payment.transactionId == null &&
            payment.fromId == deleted.fromId &&
            payment.toId == deleted.toId &&
            payment.amountPaise == deleted.amountPaise &&
            splitPaymentDatesWithinWindow(payment.dateMs, deleted.dateMs, windowMs)
    }
    .minWithOrNull(
        compareBy<SplitPaymentEntity> { abs(it.dateMs - deleted.dateMs) }.thenBy { it.id },
    )

internal fun splitPaymentMatchPlacePhrase(match: SplitPaymentMatch): String =
    if (match.isDirect) "with you" else "in ${match.placeLabel}"

internal fun splitPaymentAlreadyExistsClause(
    isDirect: Boolean,
    placeName: String,
    payment: SplitPaymentEntity,
    meId: String?,
    fromName: String,
    toName: String,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val amount = splitAmountText(payment.amountPaise)
    val direction = when {
        meId != null && payment.fromId == meId && payment.toId == meId -> "from $fromName to $toName"
        meId != null && payment.fromId == meId -> "to $toName"
        meId != null && payment.toId == meId -> "from $fromName"
        else -> "from $fromName to $toName"
    }
    val date = splitDateLabel(payment.dateMs, zone)
    val lead = if (isDirect) {
        "There's already a"
    } else {
        "${placeName.trim().ifEmpty { "This group" }} already has a"
    }
    return "$lead $amount payment $direction on $date"
}

internal fun splitPaymentMatchQuestion(
    match: SplitPaymentMatch,
    personName: String = "",
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val fromName = match.fromName.trim().ifEmpty {
        if (match.payment.fromId == match.meId) "you" else personName.trim().ifEmpty { "Someone" }
    }
    val toName = match.toName.trim().ifEmpty {
        if (match.payment.toId == match.meId) "you" else personName.trim().ifEmpty { "Someone" }
    }
    val clause = splitPaymentAlreadyExistsClause(
        isDirect = match.isDirect,
        placeName = match.placeLabel,
        payment = match.payment,
        meId = match.meId,
        fromName = fromName,
        toName = toName,
        zone = zone,
    )
    return "$clause. Is it the same payment?"
}

internal fun splitSettleUpDuplicatePayments(
    snapshot: SplitGroupSnapshot,
    fromId: String,
    toId: String,
    amountPaise: Paise,
    dateMs: Long,
    windowMs: Long = SPLIT_PAYMENT_MATCH_WINDOW_MS,
): List<SplitPaymentEntity> =
    snapshot.payments
        .filter { payment ->
            !payment.deleted &&
                payment.fromId == fromId &&
                payment.toId == toId &&
                payment.amountPaise == amountPaise &&
                splitPaymentDatesWithinWindow(payment.dateMs, dateMs, windowMs)
        }
        .sortedWith(compareBy<SplitPaymentEntity> { it.dateMs }.thenBy { it.id })

internal fun splitSettleUpDuplicateQuestion(
    snapshot: SplitGroupSnapshot,
    existing: SplitPaymentEntity,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val me = splitMeMember(snapshot)?.id
    val members = snapshot.members.associateBy { it.id }
    fun memberName(id: String): String =
        members[id]?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Someone"
    val clause = splitPaymentAlreadyExistsClause(
        isDirect = snapshot.isDirect,
        placeName = snapshot.group.name,
        payment = existing,
        meId = me,
        fromName = memberName(existing.fromId),
        toName = memberName(existing.toId),
        zone = zone,
    )
    return "$clause. Add another?"
}

internal data class SplitDuplicatePaymentPair(
    val first: SplitPaymentEntity,
    val second: SplitPaymentEntity,
) {
    val key: String get() = splitDuplicatePairKey(first.id, second.id)
}

internal fun splitDuplicatePairKey(firstId: String, secondId: String): String =
    if (firstId <= secondId) "$firstId:$secondId" else "$secondId:$firstId"

/**
 * Pairs of live payments in [snapshot] with the same direction, amount and dates within three days,
 * where activity shows they were added by two different members.
 */
internal fun splitDuplicatePaymentPairs(
    snapshot: SplitGroupSnapshot,
    activity: List<SplitActivityEntity>,
    windowMs: Long = SPLIT_PAYMENT_MATCH_WINDOW_MS,
): List<SplitDuplicatePaymentPair> {
    if (snapshot.group.deleted) return emptyList()
    val actorByPayment = HashMap<String, String>()
    val eventTimeByPayment = HashMap<String, Long>()
    for (event in activity) {
        if (event.groupId != snapshot.group.id) continue
        if (event.kind != SplitKinds.PAYMENT || event.action != SplitActivityActions.ADDED) continue
        val actor = event.actorMemberId ?: continue
        val previousTime = eventTimeByPayment[event.recordId]
        if (previousTime == null || event.atMs >= previousTime) {
            actorByPayment[event.recordId] = actor
            eventTimeByPayment[event.recordId] = event.atMs
        }
    }
    val live = snapshot.payments.filter { !it.deleted }.sortedWith(compareBy<SplitPaymentEntity> { it.id })
    val used = HashSet<String>()
    val pairs = ArrayList<SplitDuplicatePaymentPair>()
    for (i in live.indices) {
        val first = live[i]
        if (first.id in used) continue
        for (j in i + 1 until live.size) {
            val second = live[j]
            if (second.id in used) continue
            if (!splitPaymentsMatchShape(first, second, windowMs)) continue
            val actorA = actorByPayment[first.id] ?: continue
            val actorB = actorByPayment[second.id] ?: continue
            if (actorA == actorB) continue
            pairs += SplitDuplicatePaymentPair(first, second)
            used += first.id
            used += second.id
            break
        }
    }
    return pairs.sortedWith(compareBy({ it.first.dateMs }, { it.first.id }))
}

internal fun splitDuplicatePaymentPairLine(
    snapshot: SplitGroupSnapshot,
    pair: SplitDuplicatePaymentPair,
): String {
    val payment = pair.first
    val me = splitMeMember(snapshot)?.id
    val members = snapshot.members.associateBy { it.id }
    val amount = splitAmountText(payment.amountPaise)
    return when {
        payment.toId == me && payment.fromId != me ->
            "Two payments of $amount from ${splitMemberName(members, payment.fromId)}. Same one?"
        payment.fromId == me && payment.toId != me ->
            "Two payments of $amount to ${splitMemberName(members, payment.toId)}. Same one?"
        else -> {
            val from = splitMemberName(members, payment.fromId)
            val to = splitMemberName(members, payment.toId)
            "Two payments of $amount from $from to $to. Same one?"
        }
    }
}

internal data class SplitDuplicateRemovalPlan(
    val keepId: String,
    val deleteId: String,
    val linkToMove: Long?,
)

/** Always deletes the larger id so two phones pressing Remove one delete the same record. */
internal fun planDuplicatePaymentRemoval(
    first: SplitPaymentEntity,
    second: SplitPaymentEntity,
): SplitDuplicateRemovalPlan {
    val keep = if (first.id <= second.id) first else second
    val delete = if (first.id <= second.id) second else first
    val moveLink = delete.transactionId?.takeIf { keep.transactionId == null }
    return SplitDuplicateRemovalPlan(
        keepId = keep.id,
        deleteId = delete.id,
        linkToMove = moveLink,
    )
}
