package app.track.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplitPushTest {

    private class MemoryAccountStore(var account: SplitAccount? = null) : SplitAccountStore {
        override fun load(): SplitAccount? = account

        override fun save(account: SplitAccount) {
            this.account = account
        }

        override fun clear() {
            account = null
        }
    }

    private class MemoryRegistrationStore(var saved: SplitPushRegistration? = null) : SplitPushRegistrationStore {
        override fun load(): SplitPushRegistration? = saved

        override fun save(registration: SplitPushRegistration) {
            saved = registration
        }

        override fun clear() {
            saved = null
        }
    }

    private class FakeTokenSource(
        var token: String? = FCM_TOKEN,
        var available: Boolean = true,
    ) : SplitPushTokenSource {
        var deletes = 0
        var onDelete: (() -> Unit)? = null

        override suspend fun getToken(): String? = token

        override fun deleteToken() {
            deletes++
            onDelete?.invoke()
        }

        override fun isAvailable(): Boolean = available
    }

    private fun account(token: String = "token-1", userId: String = "user-1"): SplitAccount =
        SplitAccount(name = "Aarav", phone = "+15550000001", userId = userId, token = token)

    @Test
    fun `message filter accepts only signed-in split data pushes`() {
        val data = mapOf("type" to "split")
        assertEquals(SplitPushAction.RefreshNow, splitPushAction(data, signedIn = true, appInForeground = true))
        assertEquals(SplitPushAction.EnqueueSync, splitPushAction(data, signedIn = true, appInForeground = false))
        assertEquals(SplitPushAction.Ignore, splitPushAction(data, signedIn = false, appInForeground = true))
        assertEquals(SplitPushAction.Ignore, splitPushAction(mapOf("type" to "other"), signedIn = true, appInForeground = true))
        assertEquals(SplitPushAction.Ignore, splitPushAction(emptyMap(), signedIn = true, appInForeground = true))
        assertEquals(
            SplitPushAction.Ignore,
            splitPushAction(mapOf("type" to "split", "extra" to "x"), signedIn = false, appInForeground = false),
        )
    }

    @Test
    fun `token registration decisions cover missing changed and stale registrations`() {
        val account = account(token = "session-a")
        val now = 1_000_000L
        val saved = SplitPushRegistration(
            fcmToken = FCM_TOKEN,
            userId = account.userId,
            sessionKey = splitPushSessionKey(account.token),
            registeredAtMs = now,
        )
        assertEquals(SplitPushRegistrationAction.Register, splitPushRegistrationAction(null, FCM_TOKEN, account, now))
        assertEquals(
            SplitPushRegistrationAction.Register,
            splitPushRegistrationAction(null, FCM_TOKEN, account, now, force = true),
        )
        assertEquals(
            SplitPushRegistrationAction.UpToDate,
            splitPushRegistrationAction(saved, FCM_TOKEN, account, now + SPLIT_PUSH_REFRESH_MS - 1),
        )
        assertEquals(
            SplitPushRegistrationAction.Register,
            splitPushRegistrationAction(saved, FCM_TOKEN, account, now + SPLIT_PUSH_REFRESH_MS),
        )
        assertEquals(
            SplitPushRegistrationAction.Register,
            splitPushRegistrationAction(saved, "fcm-token-refreshed-0001", account, now),
        )
        assertEquals(
            SplitPushRegistrationAction.Register,
            splitPushRegistrationAction(saved, FCM_TOKEN, account(userId = "user-2"), now),
        )
        assertEquals(
            SplitPushRegistrationAction.Register,
            splitPushRegistrationAction(saved, FCM_TOKEN, account(token = "session-b"), now),
        )
        assertEquals(
            SplitPushRegistrationAction.Register,
            splitPushRegistrationAction(saved, FCM_TOKEN, account, now + SPLIT_PUSH_REFRESH_MS, force = true),
        )
        assertEquals(
            SplitPushRegistrationAction.Register,
            splitPushRegistrationAction(saved.copy(sessionKey = "tampered"), FCM_TOKEN, account, now),
        )
        assertNotEquals(account.token, splitPushSessionKey(account.token))
        assertEquals(64, splitPushSessionKey(account.token).length)
    }

    @Test
    fun `burst gate runs one trailing sync and clears after the burst`() {
        val gate = SplitPushBurstGate()
        assertTrue(gate.request())
        assertFalse(gate.request())
        assertTrue(gate.next())
        assertFalse(gate.request())
        assertFalse(gate.request())
        assertTrue(gate.next())
        assertFalse(gate.next())
        assertTrue(gate.request())
        assertTrue(gate.next())
        assertFalse(gate.next())
    }

    @Test
    fun `burst gate worker cold start and active drain`() {
        val gate = SplitPushBurstGate()
        assertTrue(gate.beginDrain())
        assertTrue(gate.next())
        assertFalse(gate.request())
        assertTrue(gate.next())
        assertFalse(gate.next())

        assertTrue(gate.request())
        assertTrue(gate.beginDrain())
        assertTrue(gate.next())
        assertFalse(gate.next())
    }

    private suspend fun newController(
        api: FakeSplitApi = FakeSplitApi(),
        accountStore: MemoryAccountStore = MemoryAccountStore(),
        registrationStore: MemoryRegistrationStore = MemoryRegistrationStore(),
        tokenSource: FakeTokenSource = FakeTokenSource(),
        nowMs: () -> Long = { 1_000L },
        retries: MutableList<Unit> = ArrayList(),
    ): Triple<SplitPushController, MemoryAccountStore, FakeSplitApi> {
        val auth = (api.createAccount("+15550000001", "123456", "Aarav") as SplitApiResult.Ok).value
        accountStore.account = SplitAccount("Aarav", "+15550000001", auth.userId, auth.token)
        val controller = SplitPushController(
            accounts = accountStore,
            api = api,
            tokens = tokenSource,
            store = registrationStore,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            clock = nowMs,
            onRetryNeeded = { retries += Unit },
        )
        return Triple(controller, accountStore, api)
    }

    @Test
    fun `registration sends token once then resends on token account session or age change`() = runBlocking {
        val api = FakeSplitApi()
        val registrationStore = MemoryRegistrationStore()
        val tokenSource = FakeTokenSource()
        var now = 10_000L
        val retries = ArrayList<Unit>()
        val auth = (api.createAccount("+15550000001", "123456", "Aarav") as SplitApiResult.Ok).value
        val initial = SplitAccount("Aarav", "+15550000001", auth.userId, auth.token)
        val accountStore = MemoryAccountStore(initial)
        val controller = SplitPushController(
            accounts = accountStore,
            api = api,
            tokens = tokenSource,
            store = registrationStore,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            clock = { now },
            onRetryNeeded = { retries += Unit },
        )

        assertEquals(SplitPushRegisterOutcome.Registered, controller.register(force = true))
        assertEquals(FCM_TOKEN, registrationStore.saved?.fcmToken)
        assertEquals(initial.userId, registrationStore.saved?.userId)
        assertEquals(splitPushSessionKey(initial.token), registrationStore.saved?.sessionKey)
        assertEquals(listOf(initial.token to FCM_TOKEN), api.pushTokenPutCalls)
        assertEquals(initial.token, api.pushTokens[FCM_TOKEN])

        assertEquals(SplitPushRegisterOutcome.UpToDate, controller.register())
        assertEquals(1, api.pushTokenPutCalls.size)

        tokenSource.token = FCM_TOKEN_2
        assertEquals(SplitPushRegisterOutcome.Registered, controller.register())
        assertEquals(FCM_TOKEN_2, registrationStore.saved?.fcmToken)
        assertEquals(2, api.pushTokenPutCalls.size)

        controller.onNewToken(FCM_TOKEN_3)
        yield()
        assertEquals(FCM_TOKEN_3, registrationStore.saved?.fcmToken)
        assertEquals(3, api.pushTokenPutCalls.size)
        tokenSource.token = FCM_TOKEN_3

        now += SPLIT_PUSH_REFRESH_MS
        assertEquals(SplitPushRegisterOutcome.Registered, controller.register())
        assertEquals(4, api.pushTokenPutCalls.size)

        val secondAuth = (api.login("+15550000001", "123456") as SplitApiResult.Ok).value
        accountStore.account = initial.copy(userId = secondAuth.userId, token = secondAuth.token)
        assertEquals(SplitPushRegisterOutcome.Registered, controller.register())
        assertEquals(5, api.pushTokenPutCalls.size)
        assertTrue(retries.isEmpty())
    }

    @Test
    fun `offline registration retries without saving success and missing token does not retry`() = runBlocking {
        val api = FakeSplitApi()
        val retries = ArrayList<Unit>()
        val (controller, _, _) = newController(api = api, retries = retries)
        api.offline = true
        assertEquals(SplitPushRegisterOutcome.Retry, controller.register(force = true))
        assertEquals(1, retries.size)

        api.offline = false
        val tokenless = FakeTokenSource(token = null, available = false)
        val auth = (api.login("+15550000001", "123456") as SplitApiResult.Ok).value
        val accountStore = MemoryAccountStore(SplitAccount("Aarav", "+15550000001", auth.userId, auth.token))
        val tokenlessRetries = ArrayList<Unit>()
        val unavailableController = SplitPushController(
            accounts = accountStore,
            api = api,
            tokens = tokenless,
            store = MemoryRegistrationStore(),
            clock = { 1_000L },
            onRetryNeeded = { tokenlessRetries += Unit },
        )
        assertEquals(SplitPushRegisterOutcome.NoToken, unavailableController.register(force = true))
        assertTrue(tokenlessRetries.isEmpty())

        val retryTokenless = FakeTokenSource(token = null, available = true)
        val retryController = SplitPushController(
            accounts = accountStore,
            api = api,
            tokens = retryTokenless,
            store = MemoryRegistrationStore(),
            clock = { 1_000L },
            onRetryNeeded = { tokenlessRetries += Unit },
        )
        assertEquals(SplitPushRegisterOutcome.Retry, retryController.register(force = true))
        assertEquals(1, tokenlessRetries.size)
    }

    @Test
    fun `sign out deletes server token then firebase token and survives offline`() = runBlocking {
        val api = FakeSplitApi()
        val registrationStore = MemoryRegistrationStore()
        val tokenSource = FakeTokenSource()
        val accountStore = MemoryAccountStore()
        val (controller, _, _) = newController(
            api = api,
            accountStore = accountStore,
            registrationStore = registrationStore,
            tokenSource = tokenSource,
        )
        val account = accountStore.account!!
        assertEquals(SplitPushRegisterOutcome.Registered, controller.register(force = true))
        assertNotNull(api.pushTokens[FCM_TOKEN])

        tokenSource.onDelete = {
            assertEquals(1, api.pushTokenDeleteCalls)
            assertTrue(api.pushTokens.isEmpty())
        }
        controller.onSigningOut(account)
        assertEquals(1, tokenSource.deletes)
        assertNull(registrationStore.saved)
        assertTrue(api.pushTokens.isEmpty())

        assertEquals(SplitPushRegisterOutcome.Registered, controller.register(force = true))
        tokenSource.onDelete = null
        api.offline = true
        controller.onSigningOut(account)
        assertEquals(2, tokenSource.deletes)
        assertNull(registrationStore.saved)
    }

    private companion object {
        const val FCM_TOKEN = "fcm-token-0123456789abcdef"
        const val FCM_TOKEN_2 = "fcm-token-0123456789abcde2"
        const val FCM_TOKEN_3 = "fcm-token-0123456789abcde3"
    }
}
