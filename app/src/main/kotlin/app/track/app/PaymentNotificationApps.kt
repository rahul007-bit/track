package app.track.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import app.track.core.parser.PaymentNotificationApp
import app.track.core.parser.PaymentNotifications

/** Launchable apps offered by the payment-notification picker. */
object PaymentNotificationApps {
    fun loadInstalled(context: Context): List<PaymentNotificationApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }.getOrDefault(emptyList())
        val ownPackage = context.packageName
        val byPackage = LinkedHashMap<String, String>()
        for (info in resolved) {
            val activity = info.activityInfo ?: continue
            val pkg = activity.applicationInfo?.packageName ?: activity.packageName ?: continue
            if (pkg == ownPackage || pkg in byPackage) continue
            val label = runCatching { info.loadLabel(pm).toString().trim() }.getOrNull().orEmpty()
            byPackage[pkg] = label.ifEmpty { pkg }
            if (label.isNotEmpty()) PaymentNotifications.rememberLabel(pkg, label)
        }
        return byPackage.map { (pkg, label) -> PaymentNotificationApp(pkg, label) }
    }

    /** Caches device app names for chosen packages so rows read "from HDFC Bank", not a package id. */
    fun rememberLabels(context: Context, packages: Set<String>) {
        val pm = context.packageManager
        for (pkg in packages) {
            val label = runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrNull() ?: continue
            PaymentNotifications.rememberLabel(pkg, label)
        }
    }
}
