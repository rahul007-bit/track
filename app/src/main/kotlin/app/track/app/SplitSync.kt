package app.track.app

import android.content.Context
import androidx.work.Constraints
import app.track.app.ui.split.findPaymentLinkTwin
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

sealed interface SplitSyncState {
    data object Idle : SplitSyncState
    data object Syncing : SplitSyncState
    data object Offline : SplitSyncState
    data object SignedOut : SplitSyncState
}

sealed interface SplitSyncError {
    data object NotSignedIn : SplitSyncError
    data object WrongLogin : SplitSyncError
    data class Locked(val retryAfterSec: Long) : SplitSyncError
    data class RateLimited(val retryAfterSec: Long?) : SplitSyncError
    data object PhoneTaken : SplitSyncError
    data object BadRequest : SplitSyncError
    data object OwnNumber : SplitSyncError
    data object BadMember : SplitSyncError
    data object BadInvite : SplitSyncError
    data object BadGroup : SplitSyncError
    data object BadRecord : SplitSyncError
    data object GroupFull : SplitSyncError
    data object NotFound : SplitSyncError
    data object GroupNotFound : SplitSyncError
    data object NotShared : SplitSyncError
    data object Offline : SplitSyncError
    data class ChooseMember(val candidates: List<SplitJoinCandidate>) : SplitSyncError
    data class Server(val status: Int) : SplitSyncError
}

sealed interface SplitSyncResult<out T> {
    data class Ok<T>(val value: T) : SplitSyncResult<T>
    data class Failed(val error: SplitSyncError) : SplitSyncResult<Nothing>
}

/**
 * Uploads local split changes and pulls server changes one group at a time. All sync work is
 * serialized; records are applied and the cursor saved in a single transaction.
 */
class SplitSync(
    private val dao: SplitDao,
    private val accounts: SplitAccountStore,
    private val api: SplitApiClient,
    private val inTransaction: suspend (suspend () -> Unit) -> Unit = { block -> block() },
    private val clock: () -> Long = System::currentTimeMillis,
    private val notifier: SplitSyncNotifier? = null,
    private val notificationStore: SplitNotificationStore = MemorySplitNotificationStore(),
    private val pendingPhones: SplitPendingPhoneStore = MemorySplitPendingPhoneStore(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val changeDelayMs: Long = CHANGE_DELAY_MS,
    pollingEnabled: Boolean = true,
    private val pushHooks: SplitPushHooks? = null,
) {
    private val syncMutex = Mutex()
    private val checkMutex = Mutex()
    private val pushGate = SplitPushBurstGate()
    private val pushDrainMutex = Mutex()

    private val _account = MutableStateFlow(runCatching { accounts.load() }.getOrNull())
    val account: StateFlow<SplitAccount?> = _account.asStateFlow()

    private val _state = MutableStateFlow<SplitSyncState>(
        if (_account.value == null) SplitSyncState.SignedOut else SplitSyncState.Idle,
    )
    val state: StateFlow<SplitSyncState> = _state.asStateFlow()

    private val _phoneInvites = MutableStateFlow<List<SplitPhoneInvite>>(emptyList())
    val phoneInvites: StateFlow<List<SplitPhoneInvite>> = _phoneInvites.asStateFlow()

    private val pollEngine = SplitPollEngine()
    private val poller = SplitPoller(
        scope = scope,
        engine = pollEngine,
        nowMs = clock,
        check = { checkForChanges() },
    )

    init {
        pollEngine.setSignedIn(_account.value != null, clock())
        if (pollingEnabled) poller.start()
    }

    private val changeLock = Any()
    private val changePending = HashSet<String>()
    private val changeDraining = HashSet<String>()

    suspend fun createAccount(phone: String, pin: String, name: String): SplitSyncResult<SplitAccount> =
        syncMutex.withLock {
            when (val result = api.createAccount(phone.trim(), pin.trim(), name.trim())) {
                is SplitApiResult.Failure -> accountFailure(result.error)
                is SplitApiResult.Ok -> {
                    val auth = result.value
                    val account = SplitAccount(
                        name = auth.name,
                        phone = phone.trim(),
                        userId = auth.userId,
                        token = auth.token,
                    )
                    persistAccount(account)
                    _state.value = SplitSyncState.Idle
                    pushHooks?.onSignedIn(account)
                    SplitSyncResult.Ok(account)
                }
            }
        }

    suspend fun login(phone: String, pin: String): SplitSyncResult<SplitAccount> =
        syncMutex.withLock {
            when (val result = api.login(phone.trim(), pin.trim())) {
                is SplitApiResult.Failure -> accountFailure(result.error)
                is SplitApiResult.Ok -> {
                    val auth = result.value
                    val account = SplitAccount(
                        name = auth.name,
                        phone = phone.trim(),
                        userId = auth.userId,
                        token = auth.token,
                    )
                    persistAccount(account)
                    _state.value = SplitSyncState.Idle
                    pushHooks?.onSignedIn(account)
                    restoreGroupsLocked(account)
                    if (_account.value == null) {
                        SplitSyncResult.Failed(SplitSyncError.NotSignedIn)
                    } else {
                        SplitSyncResult.Ok(account)
                    }
                }
            }
        }

    suspend fun updateAccount(
        name: String? = null,
        pin: String? = null,
        currentPin: String? = null,
    ): SplitSyncResult<Unit> = syncMutex.withLock {
        val account = _account.value ?: return@withLock signedOut()
        val result = api.updateAccount(account.token, name?.trim(), pin?.trim(), currentPin?.trim())
        when (result) {
            is SplitApiResult.Failure -> authedFailure(result.error)
            is SplitApiResult.Ok -> {
                if (name != null) {
                    val updated = account.copy(name = name.trim())
                    persistAccount(updated)
                }
                _state.value = SplitSyncState.Idle
                SplitSyncResult.Ok(Unit)
            }
        }
    }

    /** Signs out but keeps the sync states, so shared groups show the signed-out line and resume on sign-in. */
    suspend fun logout() {
        syncMutex.withLock {
            val account = _account.value
            if (account != null) {
                runCatching { pushHooks?.onSigningOut(account) }
                runCatching { api.logout(account.token) }
            }
            accounts.clear()
            _account.value = null
            _state.value = SplitSyncState.SignedOut
            clearLocalNoticeState()
            pollEngine.setSignedIn(false, clock())
            poller.wake()
        }
    }

    /** Makes the group shareable, uploads everything in it and returns the invite url. */
    suspend fun shareGroup(groupId: String): SplitSyncResult<String> = syncMutex.withLock {
        val account = _account.value ?: return@withLock signedOut()
        when (val prepared = ensureSharedAndSyncedLocked(account, groupId)) {
            is SplitSyncResult.Failed -> return@withLock prepared
            is SplitSyncResult.Ok -> Unit
        }
        when (val invite = api.createInvite(account.token, groupId)) {
            is SplitApiResult.Failure -> authedFailure(invite.error)
            is SplitApiResult.Ok -> {
                _state.value = SplitSyncState.Idle
                SplitSyncResult.Ok(invite.value.url)
            }
        }
    }

    /** Invites [phone] (E.164) by number, sharing the group first when needed; no link is created. */
    suspend fun inviteByPhone(
        groupId: String,
        phone: String,
        memberId: String? = null,
    ): SplitSyncResult<Unit> = syncMutex.withLock {
        val account = _account.value ?: return@withLock signedOut()
        val trimmed = phone.trim()
        if (trimmed.isEmpty()) return@withLock SplitSyncResult.Failed(SplitSyncError.BadRequest)
        when (val prepared = ensureSharedAndSyncedLocked(account, groupId)) {
            is SplitSyncResult.Failed -> return@withLock prepared
            is SplitSyncResult.Ok -> Unit
        }
        when (val invite = api.createPhoneInvite(account.token, groupId, trimmed, memberId)) {
            is SplitApiResult.Failure -> authedFailure(invite.error)
            is SplitApiResult.Ok -> {
                _state.value = SplitSyncState.Idle
                SplitSyncResult.Ok(Unit)
            }
        }
    }

    /** Sends the waiting invite for one member; the stored number is dropped when it is sent or rejected. */
    suspend fun inviteMemberByPhone(
        groupId: String,
        memberId: String,
        phoneE164: String,
    ): SplitSyncResult<Unit> {
        pendingPhones.put(groupId, memberId, phoneE164)
        val result = inviteByPhone(groupId, phoneE164, memberId)
        when (result) {
            is SplitSyncResult.Ok -> pendingPhones.remove(groupId, memberId)
            is SplitSyncResult.Failed -> if (!splitInviteKeepsStoredPhone(result.error)) {
                pendingPhones.remove(groupId, memberId)
            }
        }
        return result
    }

    data class SplitPendingInviteOutcome(
        val memberId: String,
        val error: SplitSyncError?,
    )

    /** Sends every waiting phone invite stored for [groupId]. */
    suspend fun sendPendingInvites(groupId: String): List<SplitPendingInviteOutcome> {
        val outcomes = ArrayList<SplitPendingInviteOutcome>()
        for ((memberId, phone) in pendingPhones.forGroup(groupId)) {
            val member = dao.memberIncludingDeleted(memberId)
            if (member == null || member.deleted || member.isMe || member.removed || member.userId != null) {
                pendingPhones.remove(groupId, memberId)
                continue
            }
            val result = inviteMemberByPhone(groupId, memberId, phone)
            outcomes += SplitPendingInviteOutcome(
                memberId = memberId,
                error = (result as? SplitSyncResult.Failed)?.error,
            )
        }
        return outcomes
    }

    private suspend fun ensureSharedAndSyncedLocked(
        account: SplitAccount,
        groupId: String,
    ): SplitSyncResult<Unit> {
        dao.group(groupId) ?: return SplitSyncResult.Failed(SplitSyncError.GroupNotFound)
        val members = dao.membersOnce(groupId)
        val me = members.firstOrNull { it.isMe && !it.removed } ?: members.firstOrNull { it.isMe }
            ?: return SplitSyncResult.Failed(SplitSyncError.BadGroup)
        _state.value = SplitSyncState.Syncing
        inTransaction {
            val state = dao.syncState(groupId)
            val alreadyShared = state != null && state.shared
            val cursor = if (alreadyShared) state?.cursor ?: 0L else 0L
            val activityCursor = if (alreadyShared) state?.activityCursor ?: 0L else 0L
            if (!alreadyShared || cursor == 0L) dao.markActivityKept(groupId)
            dao.upsertSyncState(
                SplitSyncStateEntity(
                    groupId = groupId,
                    shared = true,
                    cursor = cursor,
                    activityCursor = activityCursor,
                ),
            )
            dao.markGroupPending(groupId)
            // Others see the account name on the invite page and in the group, never the local "You".
            if (account.name.isNotBlank() && me.name != account.name) {
                dao.upsertMember(
                    me.copy(
                        name = account.name,
                        updatedAtMs = nextSplitUpdatedAt(me.updatedAtMs, clock()),
                        pending = true,
                    ),
                )
            }
            dao.markMembersPending(groupId)
            dao.linkMeMember(groupId, account.userId)
            dao.markExpensesPending(groupId)
            dao.markPaymentsPending(groupId)
        }
        val syncError = syncGroupLocked(account, groupId)
        if (syncError != null) return finishSyncError(syncError)
        return SplitSyncResult.Ok(Unit)
    }

    suspend fun revokeInvite(groupId: String): SplitSyncResult<Unit> = syncMutex.withLock {
        val account = _account.value ?: return@withLock signedOut()
        when (val result = api.deleteInvite(account.token, groupId)) {
            is SplitApiResult.Failure -> authedFailure(result.error)
            is SplitApiResult.Ok -> {
                _state.value = SplitSyncState.Idle
                SplitSyncResult.Ok(Unit)
            }
        }
    }

    suspend fun previewInvite(code: String): SplitSyncResult<SplitInvitePreview> {
        val trimmed = code.trim()
        if (!isValidSplitInviteCode(trimmed)) return SplitSyncResult.Failed(SplitSyncError.BadInvite)
        return when (val result = api.previewInvite(trimmed)) {
            is SplitApiResult.Failure -> SplitSyncResult.Failed(accountError(result.error))
            is SplitApiResult.Ok -> SplitSyncResult.Ok(result.value)
        }
    }

    /** Joins the group behind [code] and pulls it; returns the group id. */
    suspend fun joinInvite(
        code: String,
        choice: SplitJoinChoice = SplitJoinChoice(canChoose = true),
    ): SplitSyncResult<String> = syncMutex.withLock {
        val account = _account.value ?: return@withLock signedOut()
        val trimmed = code.trim()
        if (!isValidSplitInviteCode(trimmed)) return@withLock SplitSyncResult.Failed(SplitSyncError.BadInvite)
        _state.value = SplitSyncState.Syncing
        val groupId = when (val joined = api.joinInvite(account.token, trimmed, choice)) {
            is SplitApiResult.Failure -> return@withLock authedFailure(joined.error)
            is SplitApiResult.Ok -> joined.value
        }
        joinGroupLocked(account, groupId)
    }

    /** Accepts a waiting phone invite, joins its group and pulls it silently like a link join. */
    suspend fun acceptPhoneInvite(
        inviteId: String,
        choice: SplitJoinChoice = SplitJoinChoice(canChoose = true),
    ): SplitSyncResult<String> = syncMutex.withLock {
        val account = _account.value ?: return@withLock signedOut()
        _state.value = SplitSyncState.Syncing
        val groupId = when (val accepted = api.acceptPhoneInvite(account.token, inviteId, choice)) {
            is SplitApiResult.Failure -> {
                if (accepted.error == SplitApiError.BadInvite || accepted.error == SplitApiError.NotFound) {
                    removeInviteLocally(inviteId)
                }
                return@withLock authedFailure(accepted.error)
            }
            is SplitApiResult.Ok -> accepted.value
        }
        removeInviteLocally(inviteId)
        joinGroupLocked(account, groupId)
    }

    suspend fun declinePhoneInvite(inviteId: String): SplitSyncResult<Unit> = syncMutex.withLock {
        val account = _account.value ?: return@withLock signedOut()
        when (val result = api.declinePhoneInvite(account.token, inviteId)) {
            is SplitApiResult.Failure -> authedFailure(result.error)
            is SplitApiResult.Ok -> {
                removeInviteLocally(inviteId)
                _state.value = SplitSyncState.Idle
                SplitSyncResult.Ok(Unit)
            }
        }
    }

    private suspend fun joinGroupLocked(account: SplitAccount, groupId: String): SplitSyncResult<String> {
        inTransaction {
            val state = dao.syncState(groupId)
            val alreadyShared = state != null && state.shared
            val cursor = if (alreadyShared) state?.cursor ?: 0L else 0L
            val activityCursor = if (alreadyShared) state?.activityCursor ?: 0L else 0L
            if (!alreadyShared || cursor == 0L) dao.markActivityKept(groupId)
            dao.upsertSyncState(
                SplitSyncStateEntity(
                    groupId = groupId,
                    shared = true,
                    cursor = cursor,
                    activityCursor = activityCursor,
                ),
            )
        }
        val syncError = syncGroupLocked(account, groupId)
        if (syncError != null) return finishSyncError(syncError)
        _state.value = SplitSyncState.Idle
        return SplitSyncResult.Ok(groupId)
    }

    /** Relinks this phone with the groups the signed-in account is in; returns how many the server lists. */
    suspend fun restoreGroups(): SplitSyncResult<Int> = syncMutex.withLock {
        val account = _account.value ?: return@withLock signedOut()
        val result = restoreGroupsLocked(account)
        if (_account.value?.token == account.token) pushHooks?.onSignedIn(account)
        result
    }

    /** Full sync: every shared group, then waiting invites. Also pull-to-refresh's action. */
    suspend fun syncAll(): SplitSyncResult<Unit> = syncMutex.withLock {
        val account = _account.value ?: return@withLock signedOut()
        val ids = dao.sharedGroupIds()
        if (ids.isNotEmpty()) _state.value = SplitSyncState.Syncing
        var firstError: SplitSyncError? = null
        for (id in ids) {
            val error = syncGroupLocked(account, id)
            when {
                error == null -> Unit
                error == SplitApiError.Unauthorized -> {
                    signOutLocally()
                    return@withLock SplitSyncResult.Failed(SplitSyncError.NotSignedIn)
                }
                error == SplitApiError.Offline -> {
                    _state.value = SplitSyncState.Offline
                    return@withLock SplitSyncResult.Failed(SplitSyncError.Offline)
                }
                else -> if (firstError == null) firstError = accountError(error)
            }
        }
        when (val inviteError = refreshPhoneInvitesLocked(account)) {
            null, SplitApiError.NotFound -> Unit
            SplitApiError.Unauthorized -> {
                signOutLocally()
                return@withLock SplitSyncResult.Failed(SplitSyncError.NotSignedIn)
            }
            SplitApiError.Offline -> {
                _state.value = SplitSyncState.Offline
                return@withLock SplitSyncResult.Failed(SplitSyncError.Offline)
            }
            else -> if (firstError == null) firstError = accountError(inviteError)
        }
        _state.value = SplitSyncState.Idle
        if (firstError != null) SplitSyncResult.Failed(firstError) else SplitSyncResult.Ok(Unit)
    }

    /** Pull-to-refresh alias for a full sync of groups and invites. */
    suspend fun refreshAll(): SplitSyncResult<Unit> = syncAll()

    suspend fun syncGroup(id: String): SplitSyncResult<Unit> = syncMutex.withLock {
        val account = _account.value ?: return@withLock signedOut()
        val state = dao.syncState(id)
        if (state == null || !state.shared) return@withLock SplitSyncResult.Failed(SplitSyncError.NotShared)
        _state.value = SplitSyncState.Syncing
        finishSync(syncGroupLocked(account, id))
    }

    /** Quiet change check for the foreground poller: syncs only changed groups and refreshes invites. */
    internal suspend fun checkForChanges(): SplitPollOutcome = checkMutex.withLock {
        val account = _account.value ?: return@withLock SplitPollOutcome.Ok
        val changes = when (val result = api.changes(account.token)) {
            is SplitApiResult.Failure -> return@withLock pollOutcomeFailure(result.error)
            is SplitApiResult.Ok -> result.value
        }
        syncMutex.withLock {
            val current = _account.value
            if (current == null || current.token != account.token) {
                SplitPollOutcome.Ok
            } else {
                applyChangesLocked(account, changes)
            }
        }
    }

    private suspend fun applyChangesLocked(account: SplitAccount, changes: SplitChanges): SplitPollOutcome {
        var firstFailure: SplitPollOutcome.Failed? = null
        fun record(error: SplitApiError): SplitPollOutcome? = when (error) {
            SplitApiError.Unauthorized -> {
                signOutLocally()
                SplitPollOutcome.Unauthorized
            }
            SplitApiError.Offline -> SplitPollOutcome.Failed()
            else -> {
                val retryAfterMs = when (error) {
                    is SplitApiError.RateLimited -> error.retryAfterSec?.times(1000L)
                    is SplitApiError.Locked -> error.retryAfterSec?.times(1000L)
                    else -> null
                }
                if (firstFailure == null) firstFailure = SplitPollOutcome.Failed(retryAfterMs)
                null
            }
        }
        val localShared = dao.sharedGroupIds().toSet()
        val listedIds = HashSet<String>(changes.groups.size)
        for (group in changes.groups) {
            listedIds += group.id
            val state = dao.syncState(group.id)
            val unknown = state == null || !state.shared
            val changed = !unknown && (group.seq > state!!.cursor || state.activityCursor < state.cursor)
            if (!unknown && !changed) continue
            if (unknown) {
                inTransaction {
                    dao.markActivityKept(group.id)
                    dao.upsertSyncState(
                        SplitSyncStateEntity(groupId = group.id, shared = true, cursor = 0L, activityCursor = 0L),
                    )
                }
            }
            val error = syncGroupLocked(account, group.id)
            if (error != null) {
                record(error)?.let { return it }
            }
        }
        for (id in localShared) {
            if (id in listedIds) continue
            val state = dao.syncState(id)
            if (state == null || !state.shared) continue
            val error = syncGroupLocked(account, id)
            if (error != null) {
                record(error)?.let { return it }
            }
        }
        if (changes.phoneInvites > 0 || _phoneInvites.value.isNotEmpty()) {
            val inviteError = refreshPhoneInvitesLocked(account)
            if (inviteError != null && inviteError != SplitApiError.NotFound) {
                record(inviteError)?.let { return it }
            }
        }
        return firstFailure ?: SplitPollOutcome.Ok
    }

    private fun pollOutcomeFailure(error: SplitApiError): SplitPollOutcome = when (error) {
        SplitApiError.Unauthorized -> {
            signOutLocally()
            SplitPollOutcome.Unauthorized
        }
        SplitApiError.NotFound -> {
            fallbackFullSync()
            SplitPollOutcome.Unsupported
        }
        SplitApiError.Offline -> SplitPollOutcome.Failed()
        is SplitApiError.RateLimited -> SplitPollOutcome.Failed(error.retryAfterSec?.times(1000L))
        is SplitApiError.Locked -> SplitPollOutcome.Failed(error.retryAfterSec?.times(1000L))
        else -> SplitPollOutcome.Failed()
    }

    private suspend fun refreshPhoneInvitesLocked(account: SplitAccount): SplitApiError? =
        when (val result = api.phoneInvites(account.token)) {
            is SplitApiResult.Failure -> result.error
            is SplitApiResult.Ok -> {
                applyPhoneInvites(result.value)
                null
            }
        }

    private fun applyPhoneInvites(invites: List<SplitPhoneInvite>) {
        val stored = notificationStore.notifiedInviteIds()
        val fresh = invites.filter { it.id !in stored }
        _phoneInvites.value = invites
        notificationStore.setNotifiedInviteIds(invites.mapTo(HashSet()) { it.id })
        if (fresh.isNotEmpty() && !notificationsSuppressed()) {
            runCatching { notifier?.onNotice(SplitSyncNotice.Invites(fresh)) }
        }
    }

    private fun removeInviteLocally(inviteId: String) {
        val remaining = _phoneInvites.value.filterNot { it.id == inviteId }
        _phoneInvites.value = remaining
        notificationStore.setNotifiedInviteIds(remaining.mapTo(HashSet()) { it.id })
    }

    private fun notificationsSuppressed(): Boolean = pollEngine.foreground && pollEngine.splitVisible

    /** Call when the app comes to the foreground. */
    fun onAppForeground() {
        pollEngine.onForeground(clock())
        poller.wake()
        if (pollEngine.disabled) fallbackFullSync()
    }

    fun onAppBackground() {
        pollEngine.onBackground()
        poller.wake()
    }

    /** Reports whether a Split page is on screen; controls the 5 s poll and notification quietness. */
    fun setSplitPageVisible(visible: Boolean) {
        pollEngine.setSplitVisible(visible, clock())
        poller.wake()
    }

    /** A Split page opened: check for changes now. */
    fun onSplitPageOpened() {
        pollEngine.requestImmediate(clock())
        poller.wake()
        if (pollEngine.disabled) fallbackFullSync()
    }

    private fun fallbackFullSync() {
        if (_account.value == null) return
        scope.launch {
            if (dao.sharedGroupCount() > 0) syncAll()
        }
    }

    /** Call after a split write; syncs the group shortly after edits stop. */
    fun onLocalChange(groupId: String) {
        if (_account.value == null) return
        val start = synchronized(changeLock) {
            changePending.add(groupId)
            changeDraining.add(groupId)
        }
        if (start) scope.launch { drainChanges(groupId) }
    }

    val isSignedIn: Boolean get() = _account.value != null
    val isAppForeground: Boolean get() = pollEngine.foreground

    fun onPushPending(): Boolean {
        if (_account.value == null) return false
        return pushGate.request()
    }

    /** Foreground push: triggers the same full sync and notification path as the periodic refresh. */
    fun onPushReceived() {
        if (_account.value == null) return
        if (!pushGate.request()) return
        scope.launch {
            try {
                drainPushSyncs()
            } catch (cancelled: CancellationException) {
                pushGate.abort()
                throw cancelled
            } catch (_: Throwable) {
                pushGate.abort()
            }
        }
    }

    suspend fun runPushSync(): SplitSyncResult<Unit> {
        if (_account.value == null) {
            _state.value = SplitSyncState.SignedOut
            return SplitSyncResult.Ok(Unit)
        }
        if (!pushGate.beginDrain()) return SplitSyncResult.Ok(Unit)
        return try {
            drainPushSyncs()
        } catch (cancelled: CancellationException) {
            pushGate.abort()
            throw cancelled
        } catch (error: Throwable) {
            pushGate.abort()
            throw error
        }
    }

    private suspend fun drainPushSyncs(): SplitSyncResult<Unit> = pushDrainMutex.withLock {
        var result: SplitSyncResult<Unit> = SplitSyncResult.Ok(Unit)
        while (pushGate.next()) {
            result = runPeriodicSync()
        }
        result
    }

    /** Periodic worker entry: syncs groups and invites when signed in; transient failures ask for a retry. */
    suspend fun runPeriodicSync(): SplitSyncResult<Unit> {
        if (_account.value == null) {
            _state.value = SplitSyncState.SignedOut
            return SplitSyncResult.Ok(Unit)
        }
        return syncAll()
    }

    private suspend fun drainChanges(groupId: String) {
        while (true) {
            delay(changeDelayMs)
            val hasChange = synchronized(changeLock) { changePending.remove(groupId) }
            if (!hasChange) {
                val stop = synchronized(changeLock) {
                    if (changePending.contains(groupId)) {
                        false
                    } else {
                        changeDraining.remove(groupId)
                        true
                    }
                }
                if (stop) return
                continue
            }
            if (_account.value == null) continue
            if (dao.syncState(groupId)?.shared == true) syncGroup(groupId)
        }
    }

    private suspend fun restoreGroupsLocked(account: SplitAccount): SplitSyncResult<Int> {
        _state.value = SplitSyncState.Syncing
        val serverIds = when (val result = api.groups(account.token)) {
            is SplitApiResult.Failure -> return when (result.error) {
                SplitApiError.Unauthorized -> {
                    signOutLocally()
                    SplitSyncResult.Failed(SplitSyncError.NotSignedIn)
                }
                SplitApiError.Offline -> {
                    _state.value = SplitSyncState.Offline
                    SplitSyncResult.Failed(SplitSyncError.Offline)
                }
                else -> {
                    _state.value = SplitSyncState.Idle
                    SplitSyncResult.Failed(accountError(result.error))
                }
            }
            is SplitApiResult.Ok -> result.value
        }
        val serverSet = serverIds.toSet()
        for (id in dao.sharedGroupIds()) {
            if (id !in serverSet) hideRemovedGroup(id)
        }
        var firstError: SplitSyncError? = null
        for (id in serverIds) {
            val state = dao.syncState(id)
            if (state == null || !state.shared) {
                inTransaction {
                    dao.markActivityKept(id)
                    dao.upsertSyncState(
                        SplitSyncStateEntity(groupId = id, shared = true, cursor = 0L, activityCursor = 0L),
                    )
                }
            } else if (state.cursor == 0L) {
                inTransaction { dao.markActivityKept(id) }
            }
            val error = syncGroupLocked(account, id)
            when {
                error == null -> Unit
                error == SplitApiError.Unauthorized -> {
                    signOutLocally()
                    return SplitSyncResult.Failed(SplitSyncError.NotSignedIn)
                }
                error == SplitApiError.Offline -> {
                    _state.value = SplitSyncState.Offline
                    return SplitSyncResult.Failed(SplitSyncError.Offline)
                }
                else -> if (firstError == null) firstError = accountError(error)
            }
        }
        _state.value = SplitSyncState.Idle
        return if (firstError != null) SplitSyncResult.Failed(firstError) else SplitSyncResult.Ok(serverIds.size)
    }

    /** Returns null on success (including a 404 that removed us), or the API error that stopped it. */
    private suspend fun syncGroupLocked(account: SplitAccount, groupId: String): SplitApiError? {
        val initialState = dao.syncState(groupId)
        if (initialState == null || !initialState.shared) return null
        var cursor = initialState.cursor
        var more = false
        var first = true
        while (true) {
            val page = buildPendingPage(groupId)
            if (!first && page.isEmpty() && !more) break
            val response = when (val result = api.sync(account.token, groupId, cursor, page)) {
                is SplitApiResult.Failure -> {
                    if (result.error == SplitApiError.NotFound) {
                        hideRemovedGroup(groupId)
                        return null
                    }
                    return result.error
                }
                is SplitApiResult.Ok -> result.value
            }
            val previousCursor = cursor
            applyResponse(account, groupId, page, response)
            cursor = response.cursor
            more = response.more
            first = false
            if (page.isEmpty() && more && cursor == previousCursor) break
        }
        val group = dao.groupIncludingDeleted(groupId)
        val activityError = pullActivity(account, groupId)
        if (group != null && group.deleted) {
            dao.deleteSyncState(groupId)
            pendingPhones.removeGroup(groupId)
        }
        return if (activityError == SplitApiError.Unauthorized) activityError else null
    }

    /**
     * Pulls activity pages for a shared group. Any failure except an expired sign-in is ignored:
     * the record sync already succeeded and the next sync resumes from the saved cursor.
     */
    private suspend fun pullActivity(account: SplitAccount, groupId: String): SplitApiError? {
        val state = dao.syncState(groupId) ?: return null
        if (!state.shared) return null
        val notify = state.activityCursor > 0L
        var cursor = state.activityCursor
        val pending = ArrayList<SplitActivityEvent>()
        while (true) {
            val response = when (val result = api.activity(account.token, groupId, cursor)) {
                is SplitApiResult.Failure -> {
                    if (notify && pending.isNotEmpty()) notifyActivityEvents(groupId, pending)
                    return result.error
                }
                is SplitApiResult.Ok -> result.value
            }
            applyActivityPage(groupId, response, complete = !response.more)
            if (notify) pending += response.events
            if (!response.more) break
            if (response.cursor == cursor) break
            cursor = response.cursor
        }
        if (notify && pending.isNotEmpty()) notifyActivityEvents(groupId, pending)
        return null
    }

    private suspend fun notifyActivityEvents(groupId: String, events: List<SplitActivityEvent>) {
        if (events.isEmpty()) return
        val members = dao.membersOnce(groupId)
        val me = members.firstOrNull { it.isMe }?.id
        val groupName = dao.groupIncludingDeleted(groupId)?.name.orEmpty()
        val names = members.associate { it.id to it.name }
        val plan = planSplitActivityNotifications(
            groupId = groupId,
            groupName = groupName,
            meMemberId = me,
            events = events,
            memberNames = names,
            nowMs = clock(),
            alreadyNotified = notificationStore.notifiedActivityKeys(),
            notify = true,
        )
        if (plan.keys.isNotEmpty()) notificationStore.addNotifiedActivityKeys(plan.keys)
        val notice = plan.notice ?: return
        if (notificationsSuppressed()) return
        runCatching { notifier?.onNotice(notice) }
    }

    private suspend fun applyActivityPage(
        groupId: String,
        response: SplitActivityResponse,
        complete: Boolean,
    ) {
        inTransaction {
            val keptAdded = dao.keptAddedKeys(groupId).toHashSet()
            for (event in response.events) {
                if (event.action == SplitActivityActions.ADDED &&
                    "${event.kind}:${event.recordId}" in keptAdded
                ) {
                    continue
                }
                dao.deleteSupersededLocalActivity(groupId, event.recordId, event.atMs)
                dao.insertActivity(listOf(event.toEntity(groupId)))
            }
            val state = dao.syncState(groupId)
            if (state != null) {
                // Groups older than the activity log have records without events; without this
                // they would look behind on every change check.
                val caughtUp = if (complete) maxOf(response.cursor, state.cursor) else response.cursor
                dao.upsertSyncState(state.copy(activityCursor = caughtUp))
            }
            if (complete) dao.deleteReplacedLocalActivity(groupId)
        }
    }

    private fun SplitActivityEvent.toEntity(groupId: String): SplitActivityEntity = SplitActivityEntity(
        groupId = groupId,
        serverSeq = seq,
        atMs = atMs,
        actorMemberId = actorMemberId,
        action = action,
        kind = kind,
        recordId = recordId,
        text = name ?: title,
        previousText = previousName ?: previousTitle,
        amountPaise = amountPaise,
        previousAmountPaise = previousAmountPaise,
        memberIds = memberIds.filter { it.isNotBlank() }.distinct().sorted().joinToString(","),
        fromId = fromId,
        toId = toId,
        changed = changed.joinToString(","),
        kept = false,
    )

    private suspend fun buildPendingPage(groupId: String): List<SplitServerRecord> {
        val page = ArrayList<SplitServerRecord>(SYNC_PAGE_SIZE)
        dao.pendingGroup(groupId)?.let { group ->
            page += SplitServerRecord.Group(
                id = group.id,
                updatedAtMs = group.updatedAtMs,
                deleted = group.deleted,
                name = group.name,
                createdAtMs = group.createdAtMs,
            )
        }
        if (page.size < SYNC_PAGE_SIZE) {
            val pendingMembers = dao.pendingMembers(groupId)
            val me = pendingMembers.firstOrNull { it.isMe }
            if (me != null && page.size < SYNC_PAGE_SIZE) page += me.toRecord()
            for (member in pendingMembers) {
                if (page.size >= SYNC_PAGE_SIZE) break
                if (member.id == me?.id) continue
                page += member.toRecord()
            }
        }
        if (page.size < SYNC_PAGE_SIZE) {
            for (expense in dao.pendingExpenses(groupId)) {
                if (page.size >= SYNC_PAGE_SIZE) break
                page += expense.toRecord()
            }
        }
        if (page.size < SYNC_PAGE_SIZE) {
            for (payment in dao.pendingPayments(groupId)) {
                if (page.size >= SYNC_PAGE_SIZE) break
                page += payment.toRecord()
            }
        }
        return page
    }

    private fun SplitMemberEntity.toRecord(): SplitServerRecord.Member = SplitServerRecord.Member(
        id = id,
        updatedAtMs = updatedAtMs,
        deleted = deleted,
        name = name,
        removed = removed,
        userId = userId,
    )

    private suspend fun SplitExpenseEntity.toRecord(): SplitServerRecord.Expense {
        val parts = if (deleted) dao.partsForUpload(id, updatedAtMs) else dao.partsOnce(id)
        val payers = if (deleted) dao.payersForUpload(id, updatedAtMs) else dao.payersOnce(id)
        return SplitServerRecord.Expense(
            id = id,
            updatedAtMs = updatedAtMs,
            deleted = deleted,
            title = title,
            amountPaise = amountPaise,
            dateMs = dateMs,
            method = method,
            payers = payers.associate { it.memberId to it.amountPaise },
            parts = parts.associate { it.memberId to it.value },
        )
    }

    private fun SplitPaymentEntity.toRecord(): SplitServerRecord.Payment = SplitServerRecord.Payment(
        id = id,
        updatedAtMs = updatedAtMs,
        deleted = deleted,
        fromId = fromId,
        toId = toId,
        amountPaise = amountPaise,
        dateMs = dateMs,
    )

    private suspend fun applyResponse(
        account: SplitAccount,
        groupId: String,
        uploaded: List<SplitServerRecord>,
        response: SplitSyncResponse,
    ) {
        inTransaction {
            for (record in uploaded) clearUploadedPending(record)
            for (record in response.changes) {
                applyServerRecord(groupId, record, account.userId)
            }
            rescueDeletedPaymentLinks(groupId)
            val state = dao.syncState(groupId)
            dao.upsertSyncState(
                SplitSyncStateEntity(
                    groupId = groupId,
                    shared = true,
                    cursor = response.cursor,
                    activityCursor = state?.activityCursor ?: 0L,
                ),
            )
        }
    }

    /**
     * Late rescue for a link left on a remotely deleted payment: move it to a live unlinked twin
     * when one exists, local-only. Queried per applied batch so interrupted syncs recover later.
     */
    private suspend fun rescueDeletedPaymentLinks(groupId: String) {
        val deletedRows = dao.deletedPaymentsWithTransactionId(groupId)
        if (deletedRows.isEmpty()) return
        for (row in deletedRows) {
            val transactionId = row.transactionId ?: continue
            val twin = findPaymentLinkTwin(row, dao.paymentsOnce(groupId)) ?: continue
            if (dao.countLiveExpenseLinks(transactionId) > 0 ||
                dao.countLivePaymentLinks(transactionId) > 0
            ) {
                continue
            }
            dao.setPaymentTransactionId(row.id, null)
            dao.setPaymentTransactionId(twin.id, transactionId)
        }
    }

    private suspend fun clearUploadedPending(record: SplitServerRecord) {
        when (record) {
            is SplitServerRecord.Group -> dao.clearPendingGroup(record.id, record.updatedAtMs)
            is SplitServerRecord.Member -> dao.clearPendingMember(record.id, record.updatedAtMs)
            is SplitServerRecord.Expense -> dao.clearPendingExpense(record.id, record.updatedAtMs)
            is SplitServerRecord.Payment -> dao.clearPendingPayment(record.id, record.updatedAtMs)
        }
    }

    /** Returns true when this added a new, live expense or payment that was not stored locally before. */
    private suspend fun applyServerRecord(groupId: String, record: SplitServerRecord, myUserId: String): Boolean =
        when (record) {
            is SplitServerRecord.Group -> {
                if (record.id != groupId) return false
                val existing = dao.groupIncludingDeleted(groupId)
                if (existing != null && existing.pending && existing.updatedAtMs > record.updatedAtMs) return false
                dao.upsertGroup(
                    SplitGroupEntity(
                        id = groupId,
                        name = record.name,
                        createdAtMs = record.createdAtMs,
                        updatedAtMs = record.updatedAtMs,
                        deleted = record.deleted,
                        pending = false,
                    ),
                )
                false
            }
            is SplitServerRecord.Member -> {
                val existing = dao.memberIncludingDeleted(record.id)
                if (existing != null && existing.groupId != groupId) return false
                if (existing != null && existing.pending && existing.updatedAtMs > record.updatedAtMs) return false
                val isMe = record.userId != null && record.userId == myUserId
                if (isMe && !record.deleted) dao.clearOtherMeMembers(groupId, record.id)
                dao.upsertMember(
                    SplitMemberEntity(
                        id = record.id,
                        groupId = groupId,
                        name = record.name,
                        isMe = isMe,
                        removed = record.removed,
                        updatedAtMs = record.updatedAtMs,
                        deleted = record.deleted,
                        userId = record.userId,
                        pending = false,
                    ),
                )
                false
            }
            is SplitServerRecord.Expense -> {
                val existing = dao.expenseIncludingDeleted(record.id)
                if (existing != null && existing.groupId != groupId) return false
                if (existing != null && existing.pending && existing.updatedAtMs > record.updatedAtMs) return false
                dao.upsertExpense(
                    SplitExpenseEntity(
                        id = record.id,
                        groupId = groupId,
                        title = record.title,
                        amountPaise = record.amountPaise,
                        dateMs = record.dateMs,
                        method = record.method,
                        transactionId = existing?.transactionId,
                        updatedAtMs = record.updatedAtMs,
                        deleted = record.deleted,
                        pending = false,
                    ),
                )
                applyExpenseRelations(record)
                existing == null && !record.deleted
            }
            is SplitServerRecord.Payment -> {
                val existing = dao.paymentIncludingDeleted(record.id)
                if (existing != null && existing.groupId != groupId) return false
                if (existing != null && existing.pending && existing.updatedAtMs > record.updatedAtMs) return false
                dao.upsertPayment(
                    SplitPaymentEntity(
                        id = record.id,
                        groupId = groupId,
                        fromId = record.fromId,
                        toId = record.toId,
                        amountPaise = record.amountPaise,
                        dateMs = record.dateMs,
                        transactionId = existing?.transactionId,
                        updatedAtMs = record.updatedAtMs,
                        deleted = record.deleted,
                        pending = false,
                    ),
                )
                existing == null && !record.deleted
            }
        }

    private suspend fun applyExpenseRelations(record: SplitServerRecord.Expense) {
        val currentParts = dao.partsOnce(record.id)
        val droppedParts = currentParts.map { it.memberId }.filter { it !in record.parts }
        if (droppedParts.isNotEmpty()) dao.markPartsDeleted(record.id, droppedParts, record.updatedAtMs)
        if (record.parts.isNotEmpty()) {
            dao.upsertParts(
                record.parts.map { (memberId, value) ->
                    SplitExpensePartEntity(
                        expenseId = record.id,
                        memberId = memberId,
                        value = value,
                        updatedAtMs = record.updatedAtMs,
                        deleted = false,
                    )
                },
            )
        }
        val currentPayers = dao.payersOnce(record.id)
        val droppedPayers = currentPayers.map { it.memberId }.filter { it !in record.payers }
        if (droppedPayers.isNotEmpty()) dao.markPayersDeleted(record.id, droppedPayers, record.updatedAtMs)
        if (record.payers.isNotEmpty()) {
            dao.upsertPayers(
                record.payers.map { (memberId, amountPaise) ->
                    SplitExpensePayerEntity(
                        expenseId = record.id,
                        memberId = memberId,
                        amountPaise = amountPaise,
                        updatedAtMs = record.updatedAtMs,
                        deleted = false,
                    )
                },
            )
        }
    }

    private suspend fun hideRemovedGroup(groupId: String) {
        inTransaction {
            val me = dao.membersOnce(groupId).firstOrNull { it.isMe && !it.deleted }
            if (me != null) {
                val now = nextSplitUpdatedAt(me.updatedAtMs, clock())
                dao.upsertMember(me.copy(removed = true, pending = false, updatedAtMs = now))
            }
            dao.deleteSyncState(groupId)
        }
        pendingPhones.removeGroup(groupId)
    }

    private fun persistAccount(account: SplitAccount) {
        accounts.save(account)
        _account.value = account
        pollEngine.setSignedIn(true, clock())
        poller.wake()
    }

    private fun clearLocalNoticeState() {
        _phoneInvites.value = emptyList()
        notificationStore.clear()
        pendingPhones.clear()
        runCatching { notifier?.onSignedOut() }
    }

    private fun signOutLocally() {
        accounts.clear()
        _account.value = null
        _state.value = SplitSyncState.SignedOut
        clearLocalNoticeState()
        runCatching { pushHooks?.onSessionCleared() }
        pollEngine.setSignedIn(false, clock())
        poller.wake()
    }

    private fun signedOut(): SplitSyncResult.Failed {
        _state.value = SplitSyncState.SignedOut
        return SplitSyncResult.Failed(SplitSyncError.NotSignedIn)
    }

    private fun accountFailure(error: SplitApiError): SplitSyncResult.Failed {
        if (error == SplitApiError.Offline) _state.value = SplitSyncState.Offline
        return SplitSyncResult.Failed(accountError(error))
    }

    private fun authedFailure(error: SplitApiError): SplitSyncResult.Failed {
        if (error == SplitApiError.Unauthorized) {
            signOutLocally()
            return SplitSyncResult.Failed(SplitSyncError.NotSignedIn)
        }
        if (error == SplitApiError.Offline) {
            _state.value = SplitSyncState.Offline
            return SplitSyncResult.Failed(SplitSyncError.Offline)
        }
        _state.value = SplitSyncState.Idle
        return SplitSyncResult.Failed(accountError(error))
    }

    private fun finishSync(error: SplitApiError?): SplitSyncResult<Unit> = if (error == null) {
        _state.value = SplitSyncState.Idle
        SplitSyncResult.Ok(Unit)
    } else {
        finishSyncError(error)
    }

    private fun finishSyncError(error: SplitApiError): SplitSyncResult.Failed = when (error) {
        SplitApiError.Unauthorized -> {
            signOutLocally()
            SplitSyncResult.Failed(SplitSyncError.NotSignedIn)
        }
        SplitApiError.Offline -> {
            _state.value = SplitSyncState.Offline
            SplitSyncResult.Failed(SplitSyncError.Offline)
        }
        else -> {
            _state.value = SplitSyncState.Idle
            SplitSyncResult.Failed(accountError(error))
        }
    }

    private fun accountError(error: SplitApiError): SplitSyncError = when (error) {
        SplitApiError.Offline -> SplitSyncError.Offline
        SplitApiError.WrongLogin -> SplitSyncError.WrongLogin
        SplitApiError.Unauthorized -> SplitSyncError.NotSignedIn
        is SplitApiError.Locked -> SplitSyncError.Locked(error.retryAfterSec ?: 0L)
        SplitApiError.PhoneTaken -> SplitSyncError.PhoneTaken
        SplitApiError.BadRequest -> SplitSyncError.BadRequest
        SplitApiError.OwnNumber -> SplitSyncError.OwnNumber
        SplitApiError.BadMember -> SplitSyncError.BadMember
        SplitApiError.BadInvite -> SplitSyncError.BadInvite
        SplitApiError.BadGroup -> SplitSyncError.BadGroup
        SplitApiError.BadRecord -> SplitSyncError.BadRecord
        SplitApiError.GroupFull -> SplitSyncError.GroupFull
        SplitApiError.NotFound -> SplitSyncError.NotFound
        is SplitApiError.RateLimited -> SplitSyncError.RateLimited(error.retryAfterSec)
        is SplitApiError.ChooseMember -> SplitSyncError.ChooseMember(error.candidates)
        is SplitApiError.Server -> SplitSyncError.Server(error.status)
    }

    private companion object {
        const val SYNC_PAGE_SIZE = 200
        const val CHANGE_DELAY_MS = 2_000L
    }
}

class SplitSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo =
        SplitPushNotifications.foregroundInfo(applicationContext)

    override suspend fun doWork(): Result {
        val result = try {
            if (inputData.getBoolean(INPUT_PUSH, false)) {
                Graph.splitSync.runPushSync()
            } else {
                Graph.splitSync.runPeriodicSync()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return Result.retry()
        }
        return when (result) {
            is SplitSyncResult.Ok -> Result.success()
            is SplitSyncResult.Failed -> when (val error = result.error) {
                SplitSyncError.Offline, is SplitSyncError.RateLimited, is SplitSyncError.Locked -> Result.retry()
                is SplitSyncError.Server -> if (error.status >= 500) Result.retry() else Result.success()
                else -> Result.success()
            }
        }
    }

    companion object {
        const val INPUT_PUSH = "split_push"
    }
}

object SplitSyncScheduler {
    private const val PERIODIC_WORK = "split-sync"

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<SplitSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
            )
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }
}
