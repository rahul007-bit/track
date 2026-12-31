package app.track.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

internal const val SPLIT_PUSH_REFRESH_MS = 7L * 24L * 60L * 60L * 1000L

data class SplitPushRegistration(
    val fcmToken: String,
    val userId: String,
    val sessionKey: String,
    val registeredAtMs: Long,
)

interface SplitPushRegistrationStore {
    fun load(): SplitPushRegistration?
    fun save(registration: SplitPushRegistration)
    fun clear()
}

interface SplitPushTokenSource {
    suspend fun getToken(): String?
    fun deleteToken()
    fun isAvailable(): Boolean = true
}

internal enum class SplitPushAction { Ignore, RefreshNow, EnqueueSync }

internal fun splitPushAction(
    data: Map<String, String>,
    signedIn: Boolean,
    appInForeground: Boolean,
): SplitPushAction {
    if (!signedIn) return SplitPushAction.Ignore
    if (data["type"] != "split") return SplitPushAction.Ignore
    return if (appInForeground) SplitPushAction.RefreshNow else SplitPushAction.EnqueueSync
}

internal fun splitPushSessionKey(sessionToken: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(sessionToken.toByteArray(Charsets.UTF_8))
    return buildString(digest.size * 2) {
        for (byte in digest) {
            val value = byte.toInt() and 0xff
            append(HEX[value ushr 4])
            append(HEX[value and 0x0f])
        }
    }
}

private const val HEX = "0123456789abcdef"

internal enum class SplitPushRegistrationAction { Register, UpToDate }

internal fun splitPushRegistrationAction(
    saved: SplitPushRegistration?,
    fcmToken: String,
    account: SplitAccount,
    nowMs: Long,
    force: Boolean = false,
): SplitPushRegistrationAction {
    if (force || saved == null) return SplitPushRegistrationAction.Register
    if (saved.fcmToken != fcmToken) return SplitPushRegistrationAction.Register
    if (saved.userId != account.userId) return SplitPushRegistrationAction.Register
    if (saved.sessionKey != splitPushSessionKey(account.token)) return SplitPushRegistrationAction.Register
    val elapsed = nowMs - saved.registeredAtMs
    if (elapsed < 0L || elapsed >= SPLIT_PUSH_REFRESH_MS) return SplitPushRegistrationAction.Register
    return SplitPushRegistrationAction.UpToDate
}

internal fun splitPushRetryable(error: SplitApiError): Boolean = when (error) {
    SplitApiError.Offline, is SplitApiError.RateLimited, is SplitApiError.Locked -> true
    is SplitApiError.Server -> error.status >= 500
    else -> false
}

/** Coalesces a burst of push signals into at most one trailing sync after the one in progress. */
internal class SplitPushBurstGate {
    private var active = false
    private var pending = false

    /** Records a signal; true means the caller must start a drain loop (or enqueue its worker). */
    @Synchronized
    fun request(): Boolean {
        pending = true
        if (active) return false
        active = true
        return true
    }

    /** Called by a worker/suspend drain before looping; false when another active drain already covers it. */
    @Synchronized
    fun beginDrain(): Boolean {
        if (!active) {
            active = true
            pending = true
        }
        return pending
    }

    /** True when the drain loop should run another sync; false ends the drain atomically. */
    @Synchronized
    fun next(): Boolean {
        if (!pending) {
            active = false
            return false
        }
        pending = false
        return true
    }

    @Synchronized
    fun abort() {
        if (active) {
            active = false
            pending = false
        }
    }
}

sealed interface SplitPushRegisterOutcome {
    data object Registered : SplitPushRegisterOutcome
    data object UpToDate : SplitPushRegisterOutcome
    data object NoToken : SplitPushRegisterOutcome
    data object Retry : SplitPushRegisterOutcome
    data object Failed : SplitPushRegisterOutcome
}

interface SplitPushHooks {
    fun onSignedIn(account: SplitAccount)
    suspend fun onSigningOut(account: SplitAccount)
    fun onSessionCleared()
}

class SplitPushController(
    private val accounts: SplitAccountStore,
    private val api: SplitApiClient,
    private val tokens: SplitPushTokenSource,
    private val store: SplitPushRegistrationStore,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = System::currentTimeMillis,
    private val onRetryNeeded: () -> Unit = {},
) : SplitPushHooks {
    private val mutex = Mutex()

    override fun onSignedIn(account: SplitAccount) {
        scope.launch { register(accountHint = account, force = true) }
    }

    fun onAppStart(account: SplitAccount) {
        scope.launch { register(accountHint = account, force = false) }
    }

    fun onNewToken(token: String) {
        scope.launch {
            if (accounts.load() == null) {
                runCatching { tokens.deleteToken() }
                return@launch
            }
            register(suppliedToken = token, force = false)
        }
    }

    suspend fun register(
        accountHint: SplitAccount? = null,
        suppliedToken: String? = null,
        force: Boolean = false,
    ): SplitPushRegisterOutcome = mutex.withLock {
        val account = accountHint ?: accounts.load() ?: return SplitPushRegisterOutcome.UpToDate
        val current = accounts.load() ?: return SplitPushRegisterOutcome.UpToDate
        if (current.token != account.token || current.userId != account.userId) {
            return SplitPushRegisterOutcome.UpToDate
        }
        val fcmToken = suppliedToken?.takeIf { it.isNotBlank() }
            ?: tokens.getToken()?.takeIf { it.isNotBlank() }
            ?: run {
                if (!tokens.isAvailable()) return SplitPushRegisterOutcome.NoToken
                onRetryNeeded()
                return SplitPushRegisterOutcome.Retry
            }
        val action = splitPushRegistrationAction(store.load(), fcmToken, account, clock(), force)
        if (action == SplitPushRegistrationAction.UpToDate) return SplitPushRegisterOutcome.UpToDate
        return when (val result = api.putPushToken(account.token, fcmToken)) {
            is SplitApiResult.Ok -> {
                store.save(
                    SplitPushRegistration(
                        fcmToken = fcmToken,
                        userId = account.userId,
                        sessionKey = splitPushSessionKey(account.token),
                        registeredAtMs = clock(),
                    ),
                )
                SplitPushRegisterOutcome.Registered
            }
            is SplitApiResult.Failure -> if (splitPushRetryable(result.error)) {
                onRetryNeeded()
                SplitPushRegisterOutcome.Retry
            } else {
                SplitPushRegisterOutcome.Failed
            }
        }
    }

    override suspend fun onSigningOut(account: SplitAccount) {
        store.clear()
        try {
            api.deletePushToken(account.token)
        } catch (_: Throwable) {
        }
        try {
            tokens.deleteToken()
        } catch (_: Throwable) {
        }
    }

    override fun onSessionCleared() {
        store.clear()
        try {
            tokens.deleteToken()
        } catch (_: Throwable) {
        }
    }
}
