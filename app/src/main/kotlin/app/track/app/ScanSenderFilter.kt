package app.track.app

/**
 * DLT category `-P` marks promotional traffic (marketing/RCS fragments); it is
 * never a bank event, so a scan should not fingerprint or enqueue it and it
 * must not reach Needs Review.
 * Integration point: the core `SmsTriage.isPromotionalSender` will own this rule.
 */
internal object ScanSenderFilter {

    fun isPromotional(sender: String?): Boolean =
        !sender.isNullOrBlank() && sender.trim().endsWith("-P", ignoreCase = true)
}
