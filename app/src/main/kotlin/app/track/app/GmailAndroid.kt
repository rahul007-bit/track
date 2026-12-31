package app.track.app

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeoutException
import java.util.concurrent.TimeUnit

internal const val GMAIL_STATE_PREFS_NAME = "gmail_state"

/** Gmail connection state lives in its own prefs file, never in track_prefs or backups. */
class PrefsGmailStateBackend(context: Context) : GmailStateBackend {
    private val prefs = context.applicationContext
        .getSharedPreferences(GMAIL_STATE_PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): String? = prefs.getString(KEY_STATE, null)

    override fun save(json: String) {
        prefs.edit().putString(KEY_STATE, json).apply()
    }

    private companion object {
        const val KEY_STATE = "state_json"
    }
}

class GmsGmailTokenSource(context: Context) : GmailTokenSource {
    private val appContext = context.applicationContext

    override suspend fun silentToken(email: String): GmailTokenResult {
        return runCatching {
            val request = GmailAuth.request(email)
            val task = withContext(Dispatchers.Main.immediate) {
                Identity.getAuthorizationClient(appContext).authorize(request)
            }
            val result = withContext(Dispatchers.IO) {
                Tasks.await(task, 45, TimeUnit.SECONDS)
            }
            when {
                result.hasResolution() -> GmailTokenResult.ConsentNeeded
                !result.accessToken.isNullOrBlank() -> GmailTokenResult.Token(result.accessToken!!)
                else -> GmailTokenResult.ConsentNeeded
            }
        }.getOrElse(::mapTokenError)
    }

    override suspend fun clearToken(token: String) {
        if (token.isBlank()) return
        runCatching {
            val request = ClearTokenRequest.builder().setToken(token).build()
            val task = withContext(Dispatchers.Main.immediate) {
                Identity.getAuthorizationClient(appContext).clearToken(request)
            }
            withContext(Dispatchers.IO) { Tasks.await(task, 20, TimeUnit.SECONDS) }
        }
    }

    /** AuthorizationClient.revokeAccess is available in play-services-auth 22.0.0; no server revoke call is needed. */
    override suspend fun revoke(email: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val request = RevokeAccessRequest.builder()
                .setAccount(Account(email.trim().lowercase(), GMAIL_GOOGLE_ACCOUNT_TYPE))
                .setScopes(listOf(Scope(GMAIL_SCOPE)))
                .build()
            val task = withContext(Dispatchers.Main.immediate) {
                Identity.getAuthorizationClient(appContext).revokeAccess(request)
            }
            Tasks.await(task, 45, TimeUnit.SECONDS)
            true
        }.getOrDefault(false)
    }

    private fun mapTokenError(error: Throwable): GmailTokenResult {
        val chain = generateSequence(error) { it.cause }
        val apiError = chain.filterIsInstance<ApiException>().firstOrNull()
        val timeout = chain.any { it is TimeoutException }
        return when {
            timeout -> GmailTokenResult.Failure("Offline. Will try again.", offline = true)
            apiError == null -> GmailTokenResult.Failure("Couldn't reach Google. Try again.")
            apiError.statusCode == CommonStatusCodes.SIGN_IN_REQUIRED -> GmailTokenResult.ConsentNeeded
            apiError.statusCode == CommonStatusCodes.NETWORK_ERROR ||
                apiError.statusCode == CommonStatusCodes.TIMEOUT ->
                GmailTokenResult.Failure("Offline. Will try again.", offline = true)
            else -> GmailTokenResult.Failure("Google sign-in didn't finish. Try again.")
        }
    }
}

sealed interface GmailAuthOutcome {
    data class Resolution(val intentSender: IntentSender) : GmailAuthOutcome
    data class Token(val accessToken: String) : GmailAuthOutcome
    data class Failed(val message: String) : GmailAuthOutcome
}

/**
 * Thin wrapper around Google Identity Services AuthorizationClient. Only the read-only
 * Gmail scope is ever requested; there is no server and no client secret.
 */
object GmailAuth {
    fun request(accountEmail: String?): AuthorizationRequest = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(GMAIL_SCOPE)))
        .apply {
            if (!accountEmail.isNullOrBlank()) {
                setAccount(Account(accountEmail.trim().lowercase(), GMAIL_GOOGLE_ACCOUNT_TYPE))
            } else {
                // Without this, Google silently reuses the account that already allowed track.
                setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
            }
        }
        .build()

    suspend fun authorize(activity: Activity, accountEmail: String?): GmailAuthOutcome {
        val client = Identity.getAuthorizationClient(activity)
        val result = runCatching {
            val task = withContext(Dispatchers.Main.immediate) {
                client.authorize(request(accountEmail))
            }
            withContext(Dispatchers.IO) { Tasks.await(task, 45, TimeUnit.SECONDS) }
        }.getOrElse { error ->
            return GmailAuthOutcome.Failed(authErrorMessage(error))
        }
        return when {
            result.hasResolution() && result.pendingIntent != null ->
                GmailAuthOutcome.Resolution(result.pendingIntent!!.intentSender)
            !result.accessToken.isNullOrBlank() -> GmailAuthOutcome.Token(result.accessToken!!)
            else -> GmailAuthOutcome.Failed("Google didn't return access. Try again.")
        }
    }

    suspend fun resultFromIntent(context: Context, data: Intent?): AuthorizationResult? {
        if (data == null) return null
        return withContext(Dispatchers.Main.immediate) {
            runCatching {
                Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            }.getOrNull()
        }
    }

    fun authErrorMessage(error: Throwable): String {
        val chain = generateSequence(error) { it.cause }
        val apiError = chain.filterIsInstance<ApiException>().firstOrNull()
        return when {
            chain.any { it is TimeoutException } -> "Offline. Check your connection"
            apiError == null -> "Couldn't reach Google. Try again."
            apiError.statusCode == CommonStatusCodes.NETWORK_ERROR ||
                apiError.statusCode == CommonStatusCodes.TIMEOUT ->
                "Offline. Check your connection"
            apiError.statusCode == CommonStatusCodes.DEVELOPER_ERROR ->
                "Google sign-in isn't set up for this build"
            else -> "Google sign-in didn't finish. Try again."
        }
    }
}

fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
