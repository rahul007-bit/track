package app.track.app

import app.track.core.split.SplitExpense
import app.track.core.split.SplitMember
import app.track.core.split.SplitMethod
import app.track.core.split.SplitPayment
import app.track.core.split.netBalances
import java.util.UUID

/**
 * In-memory split server that follows cloudflare/split-api/API.md (newest wins, ties keep the
 * stored record, 5-minute clock clamp, server-only userId, member removal, deleted groups,
 * invites, per-request change limit and per-response page limit).
 */
internal class FakeSplitApi : SplitApiClient {
    var nowMs: Long = 1_000_000L
    var pageLimit: Int = 500
    var offline: Boolean = false
    var beforeSyncResponse: (suspend () -> Unit)? = null
    var activityPageLimit: Int = 500
    var activityError: SplitApiError? = null
    var beforeActivityResponse: (suspend () -> Unit)? = null
    val activitySinceCalls = ArrayList<Long>()
    var changesError: SplitApiError? = null
    var changesCalls: Int = 0
    var phoneInvitesCalls: Int = 0
    var groupsCalls: Int = 0
    var requestCount: Int = 0
    var inviteCreateCalls: Int = 0
    var lastPhoneInviteMemberId: String? = null
    var lastPhoneInvitePhone: String? = null
    var phoneInviteCreateCalls: Int = 0
    private var phoneInviteDailyLimit: Int = 20
    var beforeChangesResponse: (suspend () -> Unit)? = null
    val pushTokens = LinkedHashMap<String, String>()
    val pushTokenPutCalls = ArrayList<Pair<String, String>>()
    var pushTokenDeleteCalls = 0

    fun setPhoneInviteDailyLimit(limit: Int) {
        phoneInviteDailyLimit = limit
    }

    /** Turns the group into one that existed before the server kept an activity log. */
    fun forgetActivity(groupId: String) {
        activityEvents.remove(groupId)
    }

    fun expirePhoneInvite(id: String) {
        phoneInvitesById[id]?.status = "expired"
    }

    val syncCalls: Int get() = syncCallCount
    val activityCalls: Int get() = activityCallCount
    private var activityCallCount = 0
    val sentRecords: List<SplitServerRecord> get() = sent.toList()
    var maxChangesInRequest: Int = 0
        private set

    private var syncCallCount = 0
    private val sent = ArrayList<SplitServerRecord>()

    private data class User(
        val userId: String,
        val phone: String,
        var pin: String,
        var name: String,
    )

    private data class Stored(
        val groupId: String,
        val record: SplitServerRecord,
        val seq: Long,
    )

    private data class Invite(
        val code: String,
        val groupId: String,
        val invitedBy: String,
    )

    private data class PhoneInvite(
        val id: String,
        val groupId: String,
        val targetPhone: String,
        val inviterUserId: String,
        val createdAtMs: Long,
        var status: String = "pending",
        var memberId: String? = null,
    )

    private val phoneInvitesById = LinkedHashMap<String, PhoneInvite>()
    private val phoneInviteCallsByUser = HashMap<String, Int>()

    private val usersByPhone = LinkedHashMap<String, User>()
    private val usersById = LinkedHashMap<String, User>()
    private val tokens = HashMap<String, String>()
    private val wrongPinTries = HashMap<String, Int>()
    private val lockCount = HashMap<String, Int>()
    private val lockedUntilMs = HashMap<String, Long>()
    private var tokenCounter = 0

    private val records = LinkedHashMap<String, Stored>()
    private val idOwner = HashMap<String, Pair<String, String>>()
    private val activityEvents = LinkedHashMap<String, MutableList<SplitActivityEvent>>()
    private var nextSeq = 1L

    private val invitesByCode = LinkedHashMap<String, Invite>()
    private val inviteByGroup = HashMap<String, String>()
    private var inviteCounter = 0

    override suspend fun createAccount(phone: String, pin: String, name: String): SplitApiResult<SplitAccountAuth> {
        requestCount++
        if (offline) return offline()
        if (!PHONE.matches(phone) || !PIN.matches(pin) || name.isBlank() || name.length > 60) {
            return SplitApiResult.Failure(SplitApiError.BadRequest)
        }
        if (usersByPhone.containsKey(phone)) return SplitApiResult.Failure(SplitApiError.PhoneTaken)
        val user = User(
            userId = UUID.randomUUID().toString(),
            phone = phone,
            pin = pin,
            name = name,
        )
        usersByPhone[phone] = user
        usersById[user.userId] = user
        return SplitApiResult.Ok(issueToken(user))
    }

    override suspend fun login(phone: String, pin: String): SplitApiResult<SplitAccountAuth> {
        requestCount++
        if (offline) return offline()
        val user = usersByPhone[phone] ?: return SplitApiResult.Failure(SplitApiError.WrongLogin)
        val lockedUntil = lockedUntilMs[phone]
        if (lockedUntil != null && lockedUntil > nowMs) {
            return SplitApiResult.Failure(SplitApiError.Locked(ceilSeconds(lockedUntil - nowMs)))
        }
        if (user.pin != pin) {
            val tries = (wrongPinTries[phone] ?: 0) + 1
            wrongPinTries[phone] = tries
            if (tries >= 5) {
                wrongPinTries[phone] = 0
                val count = (lockCount[phone] ?: 0) + 1
                lockCount[phone] = count
                val duration = minOf(24L * 60L * 60L * 1000L, 15L * 60L * 1000L * (1L shl (count - 1).coerceAtMost(6)))
                lockedUntilMs[phone] = nowMs + duration
                return SplitApiResult.Failure(SplitApiError.Locked(duration / 1000L))
            }
            return SplitApiResult.Failure(SplitApiError.WrongLogin)
        }
        wrongPinTries.remove(phone)
        lockedUntilMs.remove(phone)
        lockCount.remove(phone)
        return SplitApiResult.Ok(issueToken(user))
    }

    override suspend fun updateAccount(
        token: String,
        name: String?,
        pin: String?,
        currentPin: String?,
    ): SplitApiResult<Unit> {
        requestCount++
        if (offline) return offline()
        val user = currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        if (pin != null) {
            if (currentPin == null || currentPin != user.pin) {
                return SplitApiResult.Failure(SplitApiError.WrongLogin)
            }
            user.pin = pin
            val iterator = tokens.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.value == user.userId && entry.key != token) iterator.remove()
            }
        }
        if (name != null) {
            if (name.isBlank() || name.length > 60) return SplitApiResult.Failure(SplitApiError.BadRequest)
            user.name = name
        }
        return SplitApiResult.Ok(Unit)
    }

    override suspend fun logout(token: String): SplitApiResult<Unit> {
        requestCount++
        if (offline) return offline()
        currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        tokens.remove(token)
        pushTokens.entries.removeAll { it.value == token }
        return SplitApiResult.Ok(Unit)
    }

    override suspend fun putPushToken(token: String, fcmToken: String): SplitApiResult<Unit> {
        requestCount++
        if (offline) return offline()
        currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        if (!FCM_TOKEN.matches(fcmToken)) return SplitApiResult.Failure(SplitApiError.BadRequest)
        pushTokenPutCalls += token to fcmToken
        pushTokens[fcmToken] = token
        return SplitApiResult.Ok(Unit)
    }

    override suspend fun deletePushToken(token: String): SplitApiResult<Unit> {
        requestCount++
        if (offline) return offline()
        currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        pushTokenDeleteCalls++
        pushTokens.entries.removeAll { it.value == token }
        return SplitApiResult.Ok(Unit)
    }

    override suspend fun groups(token: String): SplitApiResult<List<String>> {
        requestCount++
        groupsCalls++
        if (offline) return offline()
        val user = currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        val ids = records.values
            .filter { it.record is SplitServerRecord.Group && !it.record.deleted }
            .map { it.groupId }
            .filter { groupId -> findMemberByUserId(groupId, user.userId)?.removed == false }
        return SplitApiResult.Ok(ids)
    }

    override suspend fun changes(token: String): SplitApiResult<SplitChanges> {
        requestCount++
        changesCalls++
        changesError?.let { return SplitApiResult.Failure(it) }
        if (offline) return offline()
        val user = currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        val groupIds = records.values
            .filter { it.record is SplitServerRecord.Group }
            .map { it.groupId }
            .distinct()
            .filter { groupId ->
                val member = findMemberByUserId(groupId, user.userId)
                member != null && !member.removed && !member.deleted
            }
        val groups = groupIds.map { groupId ->
            val seq = records.values.filter { it.groupId == groupId }.maxOfOrNull { it.seq } ?: 0L
            SplitChangesGroup(groupId, seq)
        }.sortedBy { it.id }
        val invites = openPhoneInvites(user).size
        beforeChangesResponse?.invoke()
        return SplitApiResult.Ok(SplitChanges(groups, invites))
    }

    override suspend fun sync(
        token: String,
        groupId: String,
        since: Long,
        changes: List<SplitServerRecord>,
    ): SplitApiResult<SplitSyncResponse> {
        requestCount++
        if (offline) return offline()
        val user = currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        if (changes.size > 200) return SplitApiResult.Failure(SplitApiError.BadRequest)
        syncCallCount++
        maxChangesInRequest = maxOf(maxChangesInRequest, changes.size)
        sent += changes
        val groupStored = records[groupId]?.takeIf { it.record is SplitServerRecord.Group }
        val creating = groupStored == null
        if (creating) {
            val groupRecords = changes.filter { it is SplitServerRecord.Group }
            val linkedMembers = changes.filter { it is SplitServerRecord.Member && it.userId == user.userId }
            if (groupRecords.size != 1 || groupRecords.single().id != groupId || linkedMembers.size != 1) {
                return SplitApiResult.Failure(SplitApiError.BadGroup)
            }
        } else {
            val group = groupStored.record as SplitServerRecord.Group
            val member = findMemberByUserId(groupId, user.userId)
            val allowed = if (group.deleted) {
                member != null && !member.deleted
            } else {
                member != null && !member.removed && !member.deleted
            }
            if (!allowed) return SplitApiResult.Failure(SplitApiError.NotFound)
        }
        val groupDeleted = groupStored?.let { (it.record as SplitServerRecord.Group).deleted } == true
        val rejectedWinners = ArrayList<SplitServerRecord>()
        if (!groupDeleted) {
            for (change in changes) {
                val owner = idOwner[change.id]
                if (owner != null && owner != (groupId to kindOf(change))) {
                    return SplitApiResult.Failure(SplitApiError.BadRecord)
                }
                if (change is SplitServerRecord.Group && change.id != groupId) {
                    return SplitApiResult.Failure(SplitApiError.BadRecord)
                }
                if (!validRecord(change)) return SplitApiResult.Failure(SplitApiError.BadRecord)
            }
            val creatingCallerMemberId = if (creating) {
                changes.filterIsInstance<SplitServerRecord.Member>()
                    .firstOrNull { it.userId == user.userId }
                    ?.id
            } else {
                null
            }
            for (change in changes) {
                val existing = records[change.id]
                val incomingTs = effectiveTime(change.updatedAtMs)
                if (existing == null) {
                    val actorId = if (creating) creatingCallerMemberId else findMemberByUserId(groupId, user.userId)?.id
                    val canonical = canonicalIncoming(groupId, user, change, existing = null, creating = creating)
                    val stored = canonical.withUpdatedAt(incomingTs)
                    val seq = store(groupId, stored, newSeq = true)
                    buildChangeEvent(null, stored, actorId, user.userId)?.let { event ->
                        addActivityEvent(groupId, event.copy(seq = seq, atMs = stored.updatedAtMs))
                    }
                } else if (incomingTs > existing.record.updatedAtMs) {
                    val actorId = if (creating) creatingCallerMemberId else findMemberByUserId(groupId, user.userId)?.id
                    val canonical = canonicalIncoming(groupId, user, change, existing.record, creating = creating)
                    val stored = canonical.withUpdatedAt(incomingTs)
                    val seq = store(groupId, stored, newSeq = true)
                    buildChangeEvent(existing.record, stored, actorId, user.userId)?.let { event ->
                        addActivityEvent(groupId, event.copy(seq = seq, atMs = stored.updatedAtMs))
                    }
                } else {
                    rejectedWinners += existing.record
                }
            }
        }
        val fresh = records.values
            .filter { it.groupId == groupId && it.seq > since }
            .sortedBy { it.seq }
        val page = fresh.take(pageLimit)
        val more = fresh.size > page.size
        val resultChanges = ArrayList<SplitServerRecord>(page.map { it.record })
        val seen = resultChanges.mapTo(HashSet()) { it.id }
        for (winner in rejectedWinners) {
            if (seen.add(winner.id)) resultChanges += winner
        }
        val response = SplitSyncResponse(
            cursor = page.lastOrNull()?.seq ?: since,
            changes = resultChanges,
            more = more,
        )
        beforeSyncResponse?.invoke()
        return SplitApiResult.Ok(response)
    }

    override suspend fun activity(
        token: String,
        groupId: String,
        since: Long,
    ): SplitApiResult<SplitActivityResponse> {
        requestCount++
        activityCallCount++
        activitySinceCalls += since
        activityError?.let { return SplitApiResult.Failure(it) }
        if (offline) return offline()
        val user = currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        if (since < 0L) return SplitApiResult.Failure(SplitApiError.BadRequest)
        val group = records[groupId]?.record as? SplitServerRecord.Group
            ?: return SplitApiResult.Failure(SplitApiError.NotFound)
        val member = findMemberByUserId(groupId, user.userId)
        val allowed = if (group.deleted) {
            member != null && !member.deleted
        } else {
            member != null && !member.removed && !member.deleted
        }
        if (!allowed) return SplitApiResult.Failure(SplitApiError.NotFound)
        val all = activityEvents[groupId].orEmpty()
            .filter { it.seq > since }
            .sortedBy { it.seq }
        val page = all.take(activityPageLimit)
        val more = all.size > page.size
        val response = SplitActivityResponse(
            cursor = page.lastOrNull()?.seq ?: since,
            events = page,
            more = more,
        )
        beforeActivityResponse?.invoke()
        return SplitApiResult.Ok(response)
    }

    override suspend fun createInvite(token: String, groupId: String): SplitApiResult<SplitInvite> {
        requestCount++
        inviteCreateCalls++
        if (offline) return offline()
        val user = currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        val group = activeGroupFor(groupId, user) ?: return SplitApiResult.Failure(SplitApiError.NotFound)
        if (group.deleted) return SplitApiResult.Failure(SplitApiError.NotFound)
        inviteByGroup[groupId]?.let { code ->
            invitesByCode[code]?.let { return SplitApiResult.Ok(SplitInvite(it.code, inviteUrl(it.code))) }
        }
        val code = (++inviteCounter).toString().padStart(SPLIT_INVITE_CODE_LENGTH, 'A')
        // Like the server, the invite shows the creator's member name from the group.
        val invitedBy = findMemberByUserId(groupId, user.userId)?.name ?: user.name
        val invite = Invite(code = code, groupId = groupId, invitedBy = invitedBy)
        invitesByCode[code] = invite
        inviteByGroup[groupId] = code
        return SplitApiResult.Ok(SplitInvite(code, inviteUrl(code)))
    }

    override suspend fun deleteInvite(token: String, groupId: String): SplitApiResult<Unit> {
        requestCount++
        if (offline) return offline()
        val user = currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        activeGroupFor(groupId, user) ?: return SplitApiResult.Failure(SplitApiError.NotFound)
        inviteByGroup.remove(groupId)?.let { invitesByCode.remove(it) }
        return SplitApiResult.Ok(Unit)
    }

    override suspend fun previewInvite(code: String): SplitApiResult<SplitInvitePreview> {
        requestCount++
        if (offline) return offline()
        val invite = invitesByCode[code] ?: return SplitApiResult.Failure(SplitApiError.BadInvite)
        val group = records[invite.groupId]?.record as? SplitServerRecord.Group
            ?: return SplitApiResult.Failure(SplitApiError.BadInvite)
        if (group.deleted) return SplitApiResult.Failure(SplitApiError.BadInvite)
        val people = records.values.count {
            it.groupId == invite.groupId && it.record is SplitServerRecord.Member &&
                !it.record.deleted && !(it.record as SplitServerRecord.Member).removed
        }
        return SplitApiResult.Ok(
            SplitInvitePreview(groupName = group.name, invitedBy = invite.invitedBy, people = people),
        )
    }

    override suspend fun joinInvite(
        token: String,
        code: String,
        choice: SplitJoinChoice,
    ): SplitApiResult<String> {
        requestCount++
        if (offline) return offline()
        val user = currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        val invite = invitesByCode[code] ?: return SplitApiResult.Failure(SplitApiError.BadInvite)
        val group = records[invite.groupId]?.record as? SplitServerRecord.Group
        if (group == null || group.deleted) return SplitApiResult.Failure(SplitApiError.BadInvite)
        val groupId = invite.groupId
        return joinWithChoice(groupId, user, choice, claimInviteMemberId = null) {
            for (pending in phoneInvitesById.values) {
                if (pending.groupId == groupId && pending.targetPhone == user.phone && pending.status == "pending") {
                    pending.status = "closed"
                }
            }
        }
    }

    override suspend fun createPhoneInvite(
        token: String,
        groupId: String,
        phone: String,
        memberId: String?,
    ): SplitApiResult<Unit> {
        requestCount++
        phoneInviteCreateCalls++
        if (offline) return offline()
        val user = currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        val group = activeGroupFor(groupId, user) ?: return SplitApiResult.Failure(SplitApiError.NotFound)
        if (group.deleted) return SplitApiResult.Failure(SplitApiError.NotFound)
        if (!PHONE.matches(phone)) return SplitApiResult.Failure(SplitApiError.BadRequest)
        if (memberId != null) {
            if (!UUID_PATTERN.matches(memberId)) return SplitApiResult.Failure(SplitApiError.BadMember)
            val stored = records[memberId]
            val member = stored?.record as? SplitServerRecord.Member
            if (
                stored == null || member == null || stored.groupId != groupId ||
                member.deleted || member.removed || member.userId != null
            ) {
                return SplitApiResult.Failure(SplitApiError.BadMember)
            }
        }
        if (phone == user.phone) return SplitApiResult.Failure(SplitApiError.OwnNumber)
        val used = (phoneInviteCallsByUser[user.userId] ?: 0) + 1
        phoneInviteCallsByUser[user.userId] = used
        if (used > phoneInviteDailyLimit) return SplitApiResult.Failure(SplitApiError.RateLimited(3600))
        val targetUser = usersByPhone[phone]
        if (targetUser != null) {
            val member = findMemberByUserId(groupId, targetUser.userId)
            if (member != null && !member.removed && !member.deleted) return SplitApiResult.Ok(Unit)
        }
        val waitingElsewhere = phoneInvitesById.values.count {
            it.targetPhone == phone && it.status == "pending" && it.groupId != groupId && phoneInviteOpen(it)
        }
        if (waitingElsewhere >= 20) return SplitApiResult.Ok(Unit)
        val existing = phoneInvitesById.values.firstOrNull {
            it.groupId == groupId && it.targetPhone == phone
        }
        if (existing != null) {
            if (existing.status == "pending") {
                existing.memberId = memberId
                lastPhoneInviteMemberId = memberId
                lastPhoneInvitePhone = phone
                return SplitApiResult.Ok(Unit)
            }
            if (existing.status == "declined" && existing.inviterUserId == user.userId) {
                return SplitApiResult.Ok(Unit)
            }
        }
        val invite = PhoneInvite(
            id = UUID.randomUUID().toString(),
            groupId = groupId,
            targetPhone = phone,
            inviterUserId = user.userId,
            createdAtMs = nowMs,
            memberId = memberId,
        )
        phoneInvitesById[invite.id] = invite
        lastPhoneInviteMemberId = memberId
        lastPhoneInvitePhone = phone
        return SplitApiResult.Ok(Unit)
    }

    override suspend fun phoneInvites(token: String): SplitApiResult<List<SplitPhoneInvite>> {
        requestCount++
        phoneInvitesCalls++
        if (offline) return offline()
        val user = currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        val invites = openPhoneInvites(user).map { invite ->
            val group = records[invite.groupId]?.record as SplitServerRecord.Group
            SplitPhoneInvite(
                id = invite.id,
                groupName = group.name,
                invitedBy = usersById[invite.inviterUserId]?.name.orEmpty(),
                people = activeMemberCount(invite.groupId),
                createdAtMs = invite.createdAtMs,
            )
        }
        return SplitApiResult.Ok(invites)
    }

    override suspend fun acceptPhoneInvite(
        token: String,
        id: String,
        choice: SplitJoinChoice,
    ): SplitApiResult<String> {
        requestCount++
        if (offline) return offline()
        val user = currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        val invite = phoneInvitesById[id] ?: return SplitApiResult.Failure(SplitApiError.BadInvite)
        if (invite.targetPhone != user.phone) return SplitApiResult.Failure(SplitApiError.BadInvite)
        if (invite.status == "accepted") {
            val member = findMemberByUserId(invite.groupId, user.userId)
            return if (member != null && !member.removed && !member.deleted) {
                SplitApiResult.Ok(invite.groupId)
            } else {
                SplitApiResult.Failure(SplitApiError.BadInvite)
            }
        }
        if (invite.status != "pending" || !phoneInviteOpen(invite)) {
            return SplitApiResult.Failure(SplitApiError.BadInvite)
        }
        return joinWithChoice(invite.groupId, user, choice, claimInviteMemberId = invite.memberId) {
            invite.status = "accepted"
        }
    }

    private fun joinWithChoice(
        groupId: String,
        user: User,
        choice: SplitJoinChoice,
        claimInviteMemberId: String?,
        onCommitted: () -> Unit,
    ): SplitApiResult<String> {
        val existing = records.values
            .filter { it.groupId == groupId && it.record is SplitServerRecord.Member }
            .map { it.record as SplitServerRecord.Member }
            .firstOrNull { it.userId == user.userId }
        if (existing != null && !existing.removed && !existing.deleted) {
            onCommitted()
            return SplitApiResult.Ok(groupId)
        }
        var claimId: String? = null
        if (existing == null) {
            if (claimInviteMemberId != null) {
                val storedInvited = records[claimInviteMemberId]
                val invitedMember = storedInvited?.record as? SplitServerRecord.Member
                if (
                    storedInvited != null && invitedMember != null && storedInvited.groupId == groupId &&
                    invitedMember.userId == null && !invitedMember.removed && !invitedMember.deleted
                ) {
                    claimId = invitedMember.id
                }
            }
            if (claimId == null) {
                val candidates = unclaimedCandidates(groupId, user.name)
                when {
                    choice.asNew -> Unit
                    choice.memberId != null -> {
                        val chosen = candidates.firstOrNull { it.id == choice.memberId }
                        when {
                            chosen != null -> claimId = chosen.id
                            candidates.isEmpty() -> Unit
                            candidates.size == 1 && candidateIsSettled(groupId, candidates.single().id) ->
                                claimId = candidates.single().id
                            else -> return SplitApiResult.Failure(SplitApiError.ChooseMember(candidates))
                        }
                    }
                    choice.canChoose -> {
                        if (candidates.size == 1) {
                            if (candidateIsSettled(groupId, candidates.single().id)) {
                                claimId = candidates.single().id
                            } else {
                                return SplitApiResult.Failure(SplitApiError.ChooseMember(candidates))
                            }
                        } else if (candidates.size > 1) {
                            return SplitApiResult.Failure(SplitApiError.ChooseMember(candidates))
                        }
                    }
                    else -> {
                        if (candidates.size == 1 && candidateIsSettled(groupId, candidates.single().id)) {
                            claimId = candidates.single().id
                        }
                    }
                }
            }
        }
        if (existing == null && claimId == null && activeMemberCount(groupId) >= MAX_MEMBERS) {
            return SplitApiResult.Failure(SplitApiError.GroupFull)
        }
        val now = nowMs
        val member: SplitServerRecord.Member = when {
            claimId != null -> {
                val current = records.getValue(claimId).record as SplitServerRecord.Member
                current.copy(
                    name = user.name,
                    userId = user.userId,
                    removed = false,
                    deleted = false,
                    updatedAtMs = now,
                )
            }
            existing != null -> existing.copy(
                removed = false,
                deleted = false,
                updatedAtMs = maxOf(now, existing.updatedAtMs + 1L),
            )
            else -> SplitServerRecord.Member(
                id = UUID.randomUUID().toString(),
                updatedAtMs = now,
                deleted = false,
                name = user.name,
                removed = false,
                userId = user.userId,
            )
        }
        val seq = store(groupId, member, newSeq = true)
        addActivityEvent(
            groupId,
            SplitActivityEvent(
                seq = seq,
                atMs = member.updatedAtMs,
                actorMemberId = member.id,
                action = SplitActivityActions.JOINED,
                kind = SplitKinds.MEMBER,
                recordId = member.id,
                name = member.name,
            ),
        )
        onCommitted()
        return SplitApiResult.Ok(groupId)
    }

    private fun normalizePersonName(name: String): String =
        name.trim().replace(Regex("\\s+"), " ").lowercase()

    private fun namesMatchForJoin(accountName: String, memberName: String): Boolean {
        val a = normalizePersonName(accountName)
        val b = normalizePersonName(memberName)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        return a.substringBefore(' ') == b.substringBefore(' ')
    }

    private fun unclaimedCandidates(groupId: String, accountName: String): List<SplitJoinCandidate> =
        records.values
            .filter { it.groupId == groupId && it.record is SplitServerRecord.Member && !it.record.deleted }
            .map { it.record as SplitServerRecord.Member }
            .filter { it.userId == null && !it.removed && namesMatchForJoin(accountName, it.name) }
            .map { SplitJoinCandidate(it.id, it.name) }
            .sortedWith(compareBy({ it.name }, { it.id }))

    private fun candidateIsSettled(groupId: String, memberId: String): Boolean {
        val members = records.values
            .filter { it.groupId == groupId && it.record is SplitServerRecord.Member && !it.record.deleted }
            .map { record ->
                val member = record.record as SplitServerRecord.Member
                SplitMember(member.id, member.name)
            }
        val expenses = records.values.mapNotNull { record ->
            val expense = record.record as? SplitServerRecord.Expense ?: return@mapNotNull null
            if (record.groupId != groupId || expense.deleted) return@mapNotNull null
            val method = SplitMethod.entries.firstOrNull { it.name == expense.method } ?: return@mapNotNull null
            SplitExpense(
                id = expense.id,
                title = expense.title,
                amountPaise = expense.amountPaise,
                dateMs = expense.dateMs,
                payers = expense.payers,
                method = method,
                parts = expense.parts,
            )
        }
        val payments = records.values.mapNotNull { record ->
            val payment = record.record as? SplitServerRecord.Payment ?: return@mapNotNull null
            if (record.groupId != groupId || payment.deleted) return@mapNotNull null
            SplitPayment(
                id = payment.id,
                fromId = payment.fromId,
                toId = payment.toId,
                amountPaise = payment.amountPaise,
                dateMs = payment.dateMs,
            )
        }
        val balances = netBalances(members, expenses, payments)
        return balances[memberId] == 0L
    }

    override suspend fun declinePhoneInvite(token: String, id: String): SplitApiResult<Unit> {
        requestCount++
        if (offline) return offline()
        val user = currentUser(token) ?: return SplitApiResult.Failure(SplitApiError.Unauthorized)
        val invite = phoneInvitesById[id]
        if (invite != null && invite.targetPhone == user.phone && invite.status == "pending") {
            invite.status = "declined"
        }
        return SplitApiResult.Ok(Unit)
    }

    private fun openPhoneInvites(user: User): List<PhoneInvite> = phoneInvitesById.values
        .filter { it.targetPhone == user.phone && it.status == "pending" && phoneInviteOpen(it) }
        .sortedWith(compareByDescending<PhoneInvite> { it.createdAtMs }.thenBy { it.id })
        .take(20)

    private fun phoneInviteOpen(invite: PhoneInvite): Boolean {
        val group = records[invite.groupId]?.record as? SplitServerRecord.Group ?: return false
        if (group.deleted) return false
        val inviter = findMemberByUserId(invite.groupId, invite.inviterUserId) ?: return false
        if (inviter.removed || inviter.deleted) return false
        val targetUser = usersByPhone[invite.targetPhone] ?: return true
        val member = findMemberByUserId(invite.groupId, targetUser.userId)
        return member == null || member.removed || member.deleted
    }

    private fun activeMemberCount(groupId: String): Int = records.values.count {
        it.groupId == groupId && it.record is SplitServerRecord.Member &&
            !it.record.deleted && !(it.record as SplitServerRecord.Member).removed
    }

    private fun issueToken(user: User): SplitAccountAuth {
        val token = "token-${++tokenCounter}"
        tokens[token] = user.userId
        return SplitAccountAuth(token = token, userId = user.userId, name = user.name)
    }

    private fun currentUser(token: String): User? = tokens[token]?.let(usersById::get)

    private fun offline(): SplitApiResult.Failure = SplitApiResult.Failure(SplitApiError.Offline)

    private fun inviteUrl(code: String): String = "https://$SPLIT_INVITE_HOST/i/$code"

    private fun ceilSeconds(ms: Long): Long = (ms + 999L) / 1000L

    private fun effectiveTime(ts: Long): Long = if (ts > nowMs + FIVE_MINUTES_MS) nowMs else ts

    private fun activeGroupFor(groupId: String, user: User): SplitServerRecord.Group? {
        val group = records[groupId]?.record as? SplitServerRecord.Group ?: return null
        val member = findMemberByUserId(groupId, user.userId) ?: return null
        if (member.removed || member.deleted) return null
        return group
    }

    private fun findMemberByUserId(groupId: String, userId: String): SplitServerRecord.Member? = records.values
        .filter { it.groupId == groupId && it.record is SplitServerRecord.Member }
        .map { it.record as SplitServerRecord.Member }
        .firstOrNull { it.userId == userId }

    private fun store(groupId: String, record: SplitServerRecord, newSeq: Boolean): Long {
        val seq = if (newSeq) nextSeq++ else records.getValue(record.id).seq
        records[record.id] = Stored(groupId, record, seq)
        idOwner[record.id] = groupId to kindOf(record)
        return seq
    }

    private fun addActivityEvent(groupId: String, event: SplitActivityEvent) {
        activityEvents.getOrPut(groupId) { ArrayList() }.add(event)
    }

    private fun expenseMemberIds(record: SplitServerRecord.Expense): List<String> =
        (record.payers.keys + record.parts.keys).filter { it.isNotBlank() }.distinct().sorted()

    private fun buildChangeEvent(
        old: SplitServerRecord?,
        new: SplitServerRecord,
        actorId: String?,
        callerUserId: String,
    ): SplitActivityEvent? {
        fun base(
            action: String,
            kind: String,
            recordId: String,
            name: String? = null,
            previousName: String? = null,
            title: String? = null,
            previousTitle: String? = null,
            amountPaise: Long? = null,
            previousAmountPaise: Long? = null,
            memberIds: List<String> = emptyList(),
            fromId: String? = null,
            toId: String? = null,
            changed: List<String> = emptyList(),
        ) = SplitActivityEvent(
            seq = 0,
            atMs = 0,
            actorMemberId = actorId,
            action = action,
            kind = kind,
            recordId = recordId,
            name = name,
            previousName = previousName,
            title = title,
            previousTitle = previousTitle,
            amountPaise = amountPaise,
            previousAmountPaise = previousAmountPaise,
            memberIds = memberIds,
            fromId = fromId,
            toId = toId,
            changed = changed,
        )

        if (old == null) {
            if (new.deleted) return null
            return when (new) {
                is SplitServerRecord.Group -> base(
                    action = SplitActivityActions.ADDED,
                    kind = SplitKinds.GROUP,
                    recordId = new.id,
                    name = new.name,
                )
                is SplitServerRecord.Member -> {
                    if (new.removed || (new.userId != null && new.userId == callerUserId)) return null
                    base(
                        action = SplitActivityActions.ADDED,
                        kind = SplitKinds.MEMBER,
                        recordId = new.id,
                        name = new.name,
                    )
                }
                is SplitServerRecord.Expense -> base(
                    action = SplitActivityActions.ADDED,
                    kind = SplitKinds.EXPENSE,
                    recordId = new.id,
                    title = new.title,
                    amountPaise = new.amountPaise,
                    memberIds = expenseMemberIds(new),
                )
                is SplitServerRecord.Payment -> base(
                    action = SplitActivityActions.ADDED,
                    kind = SplitKinds.PAYMENT,
                    recordId = new.id,
                    amountPaise = new.amountPaise,
                    fromId = new.fromId,
                    toId = new.toId,
                )
            }
        }

        if (!old.deleted && new.deleted) {
            return when (new) {
                is SplitServerRecord.Group -> base(
                    action = SplitActivityActions.DELETED,
                    kind = SplitKinds.GROUP,
                    recordId = new.id,
                    name = new.name.ifBlank { (old as? SplitServerRecord.Group)?.name.orEmpty() },
                )
                is SplitServerRecord.Member -> base(
                    action = SplitActivityActions.DELETED,
                    kind = SplitKinds.MEMBER,
                    recordId = new.id,
                    name = new.name.ifBlank { (old as? SplitServerRecord.Member)?.name.orEmpty() },
                )
                is SplitServerRecord.Expense -> {
                    val oldExpense = old as? SplitServerRecord.Expense
                    base(
                        action = SplitActivityActions.DELETED,
                        kind = SplitKinds.EXPENSE,
                        recordId = new.id,
                        title = new.title.ifBlank { oldExpense?.title.orEmpty() },
                        amountPaise = if (new.amountPaise > 0L) new.amountPaise else oldExpense?.amountPaise,
                        memberIds = (expenseMemberIds(new) + oldExpense?.let(::expenseMemberIds).orEmpty())
                            .distinct()
                            .sorted(),
                    )
                }
                is SplitServerRecord.Payment -> {
                    val oldPayment = old as? SplitServerRecord.Payment
                    base(
                        action = SplitActivityActions.DELETED,
                        kind = SplitKinds.PAYMENT,
                        recordId = new.id,
                        amountPaise = if (new.amountPaise > 0L) new.amountPaise else oldPayment?.amountPaise,
                        fromId = new.fromId.ifBlank { oldPayment?.fromId.orEmpty() },
                        toId = new.toId.ifBlank { oldPayment?.toId.orEmpty() },
                    )
                }
            }
        }
        if (old.deleted && !new.deleted) {
            return when (new) {
                is SplitServerRecord.Group -> base(
                    action = SplitActivityActions.RESTORED,
                    kind = SplitKinds.GROUP,
                    recordId = new.id,
                    name = new.name,
                )
                is SplitServerRecord.Member -> base(
                    action = SplitActivityActions.RESTORED,
                    kind = SplitKinds.MEMBER,
                    recordId = new.id,
                    name = new.name,
                )
                is SplitServerRecord.Expense -> base(
                    action = SplitActivityActions.RESTORED,
                    kind = SplitKinds.EXPENSE,
                    recordId = new.id,
                    title = new.title,
                    amountPaise = new.amountPaise,
                    memberIds = expenseMemberIds(new),
                )
                is SplitServerRecord.Payment -> base(
                    action = SplitActivityActions.RESTORED,
                    kind = SplitKinds.PAYMENT,
                    recordId = new.id,
                    amountPaise = new.amountPaise,
                    fromId = new.fromId,
                    toId = new.toId,
                )
            }
        }
        if (new.deleted) return null
        return when (new) {
            is SplitServerRecord.Group -> {
                val oldGroup = old as? SplitServerRecord.Group
                if (oldGroup != null && oldGroup.name != new.name) {
                    base(
                        action = SplitActivityActions.EDITED,
                        kind = SplitKinds.GROUP,
                        recordId = new.id,
                        name = new.name,
                        previousName = oldGroup.name,
                    )
                } else {
                    null
                }
            }
            is SplitServerRecord.Member -> {
                val oldMember = old as? SplitServerRecord.Member ?: return null
                when {
                    oldMember.removed != new.removed -> {
                        val action = if (new.removed) {
                            if (actorId != null && actorId == new.id) SplitActivityActions.LEFT else SplitActivityActions.REMOVED
                        } else {
                            SplitActivityActions.RESTORED
                        }
                        base(
                            action = action,
                            kind = SplitKinds.MEMBER,
                            recordId = new.id,
                            name = new.name,
                            previousName = if (oldMember.name != new.name) oldMember.name else null,
                        )
                    }
                    oldMember.name != new.name -> base(
                        action = SplitActivityActions.EDITED,
                        kind = SplitKinds.MEMBER,
                        recordId = new.id,
                        name = new.name,
                        previousName = oldMember.name,
                    )
                    else -> null
                }
            }
            is SplitServerRecord.Expense -> {
                val oldExpense = old as? SplitServerRecord.Expense ?: return null
                val beforeMembers = expenseMemberIds(oldExpense)
                val afterMembers = expenseMemberIds(new)
                val changed = ArrayList<String>()
                val titleChanged = oldExpense.title != new.title
                val amountChanged = oldExpense.amountPaise != new.amountPaise
                if (titleChanged) changed += "title"
                if (amountChanged) changed += "amount"
                if (oldExpense.dateMs != new.dateMs) changed += "date"
                if (splitPayersChanged(oldExpense.payers, oldExpense.amountPaise, new.payers, new.amountPaise)) {
                    changed += "payers"
                }
                val splitChanged = oldExpense.method != new.method ||
                    if (new.method == "EQUAL") {
                        oldExpense.parts.keys != new.parts.keys
                    } else {
                        oldExpense.parts != new.parts
                    }
                if (splitChanged) changed += "split"
                if (beforeMembers.toSet() != afterMembers.toSet()) changed += "people"
                if (changed.isEmpty()) return null
                base(
                    action = SplitActivityActions.EDITED,
                    kind = SplitKinds.EXPENSE,
                    recordId = new.id,
                    title = new.title,
                    previousTitle = if (titleChanged) oldExpense.title else null,
                    amountPaise = new.amountPaise,
                    previousAmountPaise = if (amountChanged) oldExpense.amountPaise else null,
                    memberIds = (beforeMembers + afterMembers).distinct().sorted(),
                    changed = changed,
                )
            }
            is SplitServerRecord.Payment -> {
                val oldPayment = old as? SplitServerRecord.Payment ?: return null
                val changed = ArrayList<String>()
                val amountChanged = oldPayment.amountPaise != new.amountPaise
                if (amountChanged) changed += "amount"
                if (oldPayment.dateMs != new.dateMs) changed += "date"
                if (oldPayment.fromId != new.fromId || oldPayment.toId != new.toId) changed += "people"
                if (changed.isEmpty()) return null
                base(
                    action = SplitActivityActions.EDITED,
                    kind = SplitKinds.PAYMENT,
                    recordId = new.id,
                    amountPaise = new.amountPaise,
                    previousAmountPaise = if (amountChanged) oldPayment.amountPaise else null,
                    fromId = new.fromId,
                    toId = new.toId,
                    changed = changed,
                )
            }
        }
    }

    private fun kindOf(record: SplitServerRecord): String = when (record) {
        is SplitServerRecord.Group -> SplitKinds.GROUP
        is SplitServerRecord.Member -> SplitKinds.MEMBER
        is SplitServerRecord.Expense -> SplitKinds.EXPENSE
        is SplitServerRecord.Payment -> SplitKinds.PAYMENT
    }

    private fun SplitServerRecord.withUpdatedAt(updatedAtMs: Long): SplitServerRecord = when (this) {
        is SplitServerRecord.Group -> copy(updatedAtMs = updatedAtMs)
        is SplitServerRecord.Member -> copy(updatedAtMs = updatedAtMs)
        is SplitServerRecord.Expense -> copy(updatedAtMs = updatedAtMs)
        is SplitServerRecord.Payment -> copy(updatedAtMs = updatedAtMs)
    }

    private fun canonicalIncoming(
        groupId: String,
        user: User,
        change: SplitServerRecord,
        existing: SplitServerRecord?,
        creating: Boolean,
    ): SplitServerRecord = when (change) {
        is SplitServerRecord.Group -> change
        is SplitServerRecord.Member -> {
            val stored = existing as? SplitServerRecord.Member
            val lockedName = stored != null && stored.userId != null && stored.userId != user.userId
            val name = if (lockedName) stored!!.name else change.name
            val userId = when {
                stored != null -> stored.userId
                creating && change.userId == user.userId -> user.userId
                else -> null
            }
            change.copy(name = name, userId = userId)
        }
        is SplitServerRecord.Expense -> change
        is SplitServerRecord.Payment -> change
    }

    private fun validRecord(record: SplitServerRecord): Boolean {
        if (record.id.isBlank()) return false
        if (record.deleted) return true
        return when (record) {
            is SplitServerRecord.Group -> record.name.length <= 60
            is SplitServerRecord.Member -> record.name.isNotBlank() && record.name.length <= 60
            is SplitServerRecord.Expense -> {
                if (record.title.isBlank() || record.title.length > 120) return false
                if (record.amountPaise <= 0L) return false
                if (record.method.isBlank() || record.method.length > 20) return false
                if (record.payers.isEmpty() || record.parts.isEmpty()) return false
                if (record.payers.values.any { it <= 0L } || record.payers.values.sum() != record.amountPaise) return false
                if (record.parts.values.any { it < 0L }) return false
                when (record.method) {
                    "EXACT" -> record.parts.values.sum() == record.amountPaise
                    "SHARES" -> record.parts.values.any { it > 0L }
                    else -> true
                }
            }
            is SplitServerRecord.Payment -> {
                record.fromId.isNotBlank() && record.toId.isNotBlank() &&
                    record.fromId != record.toId && record.amountPaise > 0L
            }
        }
    }

    private companion object {
        val PHONE = Regex("^\\+[0-9]{8,15}$")
        val PIN = Regex("^[0-9]{6}$")
        val UUID_PATTERN = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
        const val FIVE_MINUTES_MS = 5L * 60L * 1000L
        const val MAX_MEMBERS = 50
        val FCM_TOKEN = Regex("^[A-Za-z0-9_.:+-]{20,4096}$")
    }
}
