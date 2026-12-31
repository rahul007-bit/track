package app.track.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.cancellation.CancellationException

internal const val SPLIT_PUSH_PREFS = "split_push"

class PrefsSplitPushRegistrationStore(context: Context) : SplitPushRegistrationStore {
    private val prefs = context.applicationContext.getSharedPreferences(SPLIT_PUSH_PREFS, Context.MODE_PRIVATE)

    override fun load(): SplitPushRegistration? {
        val token = prefs.getString(KEY_TOKEN, null) ?: return null
        val userId = prefs.getString(KEY_USER_ID, null) ?: return null
        val sessionKey = prefs.getString(KEY_SESSION_KEY, null) ?: return null
        val registeredAtMs = prefs.getLong(KEY_REGISTERED_AT_MS, -1L)
        if (registeredAtMs < 0L) return null
        return SplitPushRegistration(token, userId, sessionKey, registeredAtMs)
    }

    override fun save(registration: SplitPushRegistration) {
        prefs.edit()
            .putString(KEY_TOKEN, registration.fcmToken)
            .putString(KEY_USER_ID, registration.userId)
            .putString(KEY_SESSION_KEY, registration.sessionKey)
            .putLong(KEY_REGISTERED_AT_MS, registration.registeredAtMs)
            .commit()
    }

    override fun clear() {
        prefs.edit().clear().commit()
    }

    private companion object {
        const val KEY_TOKEN = "fcm_token"
        const val KEY_USER_ID = "user_id"
        const val KEY_SESSION_KEY = "session_key"
        const val KEY_REGISTERED_AT_MS = "registered_at_ms"
    }
}

object SplitPushFirebase {
    fun isInitialized(context: Context): Boolean = runCatching {
        FirebaseApp.getApps(context.applicationContext).any { it.name == FirebaseApp.DEFAULT_APP_NAME }
    }.getOrDefault(false)

    fun ensureInitialized(context: Context): Boolean = runCatching {
        if (isInitialized(context)) {
            true
        } else {
            FirebaseApp.initializeApp(context.applicationContext) != null
        }
    }.getOrDefault(false)
}

@Suppress("DEPRECATION")
class FirebaseSplitPushTokenSource(context: Context) : SplitPushTokenSource {
    private val appContext = context.applicationContext

    override suspend fun getToken(): String? {
        if (!SplitPushFirebase.ensureInitialized(appContext)) return null
        val task = try {
            FirebaseMessaging.getInstance().token
        } catch (_: Throwable) {
            null
        } ?: return null
        return suspendCancellableCoroutine { continuation ->
            task.addOnCompleteListener { finished ->
                if (!continuation.isActive) return@addOnCompleteListener
                val token = if (finished.isSuccessful) finished.result?.takeIf { it.isNotBlank() } else null
                continuation.resume(token)
            }
        }
    }

    override fun deleteToken() {
        if (!SplitPushFirebase.isInitialized(appContext)) return
        try {
            FirebaseMessaging.getInstance().deleteToken()
        } catch (_: Throwable) {
        }
    }

    override fun isAvailable(): Boolean = runCatching {
        appContext.packageManager.getApplicationInfo("com.google.android.gms", 0)
        true
    }.getOrDefault(false)
}

@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
class SplitPushMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        val action = splitPushAction(
            data = message.data,
            signedIn = Graph.splitSync.isSignedIn,
            appInForeground = Graph.splitSync.isAppForeground,
        )
        when (action) {
            SplitPushAction.Ignore -> Unit
            SplitPushAction.RefreshNow -> Graph.splitSync.onPushReceived()
            SplitPushAction.EnqueueSync -> {
                if (Graph.splitSync.onPushPending()) SplitPushScheduler.enqueueSync(this)
            }
        }
    }

    override fun onNewToken(token: String) {
        Graph.splitPush.onNewToken(token)
    }
}

object SplitPushScheduler {
    private const val PUSH_SYNC_WORK = "split-push-sync"
    private const val TOKEN_WORK = "split-push-token"

    fun enqueueSync(context: Context) {
        val request = OneTimeWorkRequestBuilder<SplitSyncWorker>()
            .setInputData(workDataOf(SplitSyncWorker.INPUT_PUSH to true))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(PUSH_SYNC_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun enqueueTokenRetry(context: Context) {
        val request = OneTimeWorkRequestBuilder<SplitPushTokenWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(TOKEN_WORK, ExistingWorkPolicy.KEEP, request)
    }
}

class SplitPushTokenWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        when (Graph.splitPush.register()) {
            SplitPushRegisterOutcome.Retry -> Result.retry()
            else -> Result.success()
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        Result.retry()
    }
}

internal object SplitPushNotifications {
    private const val CHANNEL_ID = "split_background_sync"
    internal const val NOTIFICATION_ID = 499_998

    fun foregroundInfo(context: Context): ForegroundInfo {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Shared groups sync",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Brief background check for shared group changes"
            },
        )
        val pendingIntent = splitPendingIntent(
            context,
            SplitNotificationTarget.Home,
            NOTIFICATION_ID,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(LauncherIcon.notificationSmallIcon(context))
            .setContentTitle("Shared groups")
            .setContentText("Checking for changes")
            .setContentIntent(pendingIntent)
            .setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }
}
