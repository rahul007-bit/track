package app.track.core.parser

/** One launchable app offered in the payment-notification app picker. */
data class PaymentNotificationApp(
    val packageName: String,
    val label: String,
)

data class InstalledPaymentApps(
    val suggested: List<PaymentNotificationApp>,
    val other: List<PaymentNotificationApp>,
)

/**
 * Shared, Android-free rules for reading payment notifications: sender naming,
 * package filter, text assembly, privacy gate and Settings copy.
 */
object PaymentNotifications {
    const val SENDER_PREFIX = "NOTIF-"
    const val DUPLICATE_WINDOW_MS = 30L * 60_000L
    const val GMAIL_PACKAGE = "com.google.android.gm"
    const val OUTLOOK_PACKAGE = "com.microsoft.office.outlook"
    const val GMAIL_EMAIL_SENDER = "MAIL-gmail"

    val mailPackages: Set<String> = setOf(GMAIL_PACKAGE, OUTLOOK_PACKAGE)

    val builtinSuggestedPackages: List<String> = listOf(
        GMAIL_PACKAGE,
        OUTLOOK_PACKAGE,
        "com.phonepe.app",
        "com.google.android.apps.nbu.paisa.user",
        "net.one97.paytm",
        "in.org.npci.upiapp",
        "com.snapwork.hdfc",
        "com.csam.icici.bank.imobile",
        "com.sbi.lotusintouch",
        "com.axis.mobile",
        "com.kotak.bank.mobilebanking",
        "com.bankofbaroda.mconnect",
        "com.pnb.mobilebanking",
        "com.canarabank.mobility",
        "com.unionbankofindia.unipay",
        "com.indusind.indusmobile",
        "com.yesbank.mobilebanking",
        "com.rblbank.rblmobilebanking",
        "com.idfcfirstbank.mobile",
        "com.federalbank.fednet",
    )

    private val builtinLabels: Map<String, String> = mapOf(
        GMAIL_PACKAGE to "Gmail",
        OUTLOOK_PACKAGE to "Outlook",
        "com.phonepe.app" to "PhonePe",
        "com.google.android.apps.nbu.paisa.user" to "Google Pay",
        "net.one97.paytm" to "Paytm",
        "in.org.npci.upiapp" to "BHIM",
        "com.snapwork.hdfc" to "HDFC Bank",
        "com.csam.icici.bank.imobile" to "ICICI Bank",
        "com.sbi.lotusintouch" to "SBI YONO",
        "com.axis.mobile" to "Axis Bank",
        "com.kotak.bank.mobilebanking" to "Kotak Bank",
        "com.bankofbaroda.mconnect" to "Bank of Baroda",
        "com.pnb.mobilebanking" to "PNB",
        "com.canarabank.mobility" to "Canara Bank",
        "com.unionbankofindia.unipay" to "Union Bank",
        "com.indusind.indusmobile" to "IndusInd Bank",
        "com.yesbank.mobilebanking" to "YES Bank",
        "com.rblbank.rblmobilebanking" to "RBL Bank",
        "com.idfcfirstbank.mobile" to "IDFC FIRST Bank",
        "com.federalbank.fednet" to "Federal Bank",
    )

    /** Stable sender stored on rows sourced from an app notification. */
    fun senderFor(packageName: String): String = SENDER_PREFIX + packageName.trim()

    fun isNotificationSender(sender: String): Boolean = sender.trim().startsWith(SENDER_PREFIX)

    fun gmailEmailSender(): String = GMAIL_EMAIL_SENDER

    fun isGmailEmailSender(sender: String): Boolean =
        sender.trim().equals(GMAIL_EMAIL_SENDER, ignoreCase = true)

    fun isNotificationLikeSender(sender: String): Boolean =
        isNotificationSender(sender) || isGmailEmailSender(sender)

    fun isMailSender(sender: String): Boolean =
        packageFromSender(sender) in mailPackages || isGmailEmailSender(sender)

    fun packageFromSender(sender: String): String? {
        val trimmed = sender.trim()
        if (!trimmed.startsWith(SENDER_PREFIX)) return null
        return trimmed.removePrefix(SENDER_PREFIX).takeIf { it.isNotBlank() }
    }

    /** App names read from the device (PackageManager), so rows say "HDFC Bank" not a package id. */
    private val deviceLabels = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun rememberLabel(packageName: String, label: String) {
        val clean = label.trim()
        if (packageName.isNotBlank() && clean.isNotEmpty()) deviceLabels[packageName] = clean
    }

    fun labelForPackage(packageName: String): String =
        builtinLabels[packageName] ?: deviceLabels[packageName] ?: packageName

    /** Display label for "from Gmail" style provenance, or null for ordinary SMS rows. */
    fun sourceLabel(sender: String): String? {
        if (isGmailEmailSender(sender)) return "Gmail"
        val packageName = packageFromSender(sender) ?: return null
        return labelForPackage(packageName)
    }

    /**
     * Pure routing for one notification seen by TrackNotificationListener. The Gmail
     * trigger is independent of payment-notification reading settings; when reading is
     * off (or Gmail is not a chosen app) only [triggerGmailCheck] can be true.
     */
    fun listenerDecision(
        postingPackage: String?,
        notificationAccessGranted: Boolean,
        gmailConnected: Boolean,
        featureEnabled: Boolean,
        chosenPackages: Set<String>,
        ownPackage: String,
        isGroupSummary: Boolean,
        isOngoing: Boolean,
        isForegroundService: Boolean,
    ): NotificationListenerDecision {
        if (!notificationAccessGranted) return NotificationListenerDecision(false, false)
        val packageName = postingPackage?.trim().orEmpty()
        val triggerGmailCheck = gmailConnected && packageName == GMAIL_PACKAGE
        val readPaymentNotification = shouldRead(
            featureEnabled = featureEnabled,
            chosenPackages = chosenPackages,
            ownPackage = ownPackage,
            postingPackage = packageName,
            isGroupSummary = isGroupSummary,
            isOngoing = isOngoing,
            isForegroundService = isForegroundService,
        )
        return NotificationListenerDecision(triggerGmailCheck, readPaymentNotification)
    }

    fun shouldRead(
        featureEnabled: Boolean,
        chosenPackages: Set<String>,
        ownPackage: String,
        postingPackage: String?,
        isGroupSummary: Boolean,
        isOngoing: Boolean,
        isForegroundService: Boolean,
    ): Boolean {
        if (!featureEnabled) return false
        val packageName = postingPackage?.trim().orEmpty()
        if (packageName.isEmpty()) return false
        if (packageName == ownPackage.trim()) return false
        if (packageName !in chosenPackages) return false
        if (isGroupSummary || isOngoing || isForegroundService) return false
        return true
    }

    private val amountRegex = Regex("""(?i)(?:\brs\.?|\binr\b|₹)\s*[0-9]""")

    /** Cheap first gate: text without a rupee amount is dropped before anything is queued or stored. */
    fun mentionsAmount(body: String): Boolean = amountRegex.containsMatchIn(body)

    /** True only for text that isn't triaged as noise and still looks like a money movement or due. */
    fun isReviewableMoneyEvent(sender: String, body: String): Boolean {
        val notification = isNotificationLikeSender(sender) || isMailSender(sender)
        if (notification) {
            val clean = RulesEngine.normalize(body)
            if (TextTransactionParser.parse(clean, strict = true) != null) return true
            if (TextTransactionParser.isNonPaymentNotice(clean)) return false
        }
        return SmsTriage.classifyNotification(sender, body) == null && SmsTriage.looksLikeMoneyEvent(body)
    }

    fun settingsSummary(enabled: Boolean, selectedLabels: List<String>): String {
        if (!enabled) return "Off"
        val labels = selectedLabels.mapNotNull { it.trim().takeIf(String::isNotEmpty) }.distinct()
        if (labels.isEmpty()) return "On, no apps chosen"
        if (labels.size <= 2) return "On · " + labels.joinToString(", ")
        return "On · " + labels.take(2).joinToString(", ") + " + ${labels.size - 2} more"
    }

    /** One-line listener status for the Payment notifications sheet; only times are stored, never text. */
    fun statusText(
        connected: Boolean,
        lastSeenMs: Long,
        lastTransactionMs: Long,
        nowMs: Long,
    ): String {
        if (!connected) return "Not connected. Turn notification access off and on again."
        if (lastSeenMs <= 0L && lastTransactionMs <= 0L) return "Connected. Nothing read yet"
        val notification = if (lastSeenMs > 0L) {
            "Last notification " + elapsedLabel((nowMs - lastSeenMs).coerceAtLeast(0L))
        } else {
            "No notifications read"
        }
        if (lastTransactionMs <= 0L) return "Connected. $notification, no payments added yet"
        val payment = "last payment " + elapsedLabel((nowMs - lastTransactionMs).coerceAtLeast(0L))
        return "Connected. $notification, $payment"
    }

    private fun elapsedLabel(elapsedMs: Long): String {
        val minutes = elapsedMs / 60_000L
        return when {
            minutes < 1L -> "just now"
            minutes < 60L -> "$minutes min ago"
            minutes < 24L * 60L -> "${minutes / 60L} h ago"
            else -> "${minutes / (24L * 60L)} d ago"
        }
    }

    /** Labels for the chosen packages, preferring installed app labels and falling back to built-ins. */
    fun selectedLabels(
        selectedPackages: Set<String>,
        installedApps: List<PaymentNotificationApp>,
    ): List<String> {
        val labelByPackage = installedApps.associate { it.packageName to it.label }
        return selectedPackages
            .map { pkg -> labelByPackage[pkg] ?: labelForPackage(pkg) }
            .distinct()
            .sortedBy { it.lowercase() }
    }

    /** Existing users see the new dot until they open the Settings row; onboarding marks it seen. */
    fun shouldShowNewDot(seenSetting: Boolean): Boolean = !seenSetting

    fun splitInstalledApps(
        apps: List<PaymentNotificationApp>,
        excludePackage: String? = null,
    ): InstalledPaymentApps {
        val suggestedOrder = builtinSuggestedPackages.withIndex().associate { it.value to it.index }
        val filtered = apps
            .filter { it.packageName.isNotBlank() && it.packageName != excludePackage }
            .distinctBy { it.packageName }
        val (suggested, other) = filtered.partition { app ->
            app.packageName in suggestedOrder || app.label.contains("bank", ignoreCase = true)
        }
        return InstalledPaymentApps(
            suggested = suggested.sortedWith(
                compareBy(
                    { suggestedOrder[it.packageName] ?: Int.MAX_VALUE },
                    { it.label.lowercase() },
                    { it.packageName },
                ),
            ),
            other = other.sortedWith(
                compareBy({ it.label.lowercase() }, { it.packageName }),
            ),
        )
    }
}

/** Builds one normalized body from notification text extras, dropping repeated pieces. */
object PaymentNotificationText {
    private val whitespace = Regex("\\s+")

    fun assemble(
        title: String?,
        text: String?,
        bigText: String?,
        textLines: List<String>? = null,
    ): String {
        val pieces = ArrayList<String>(4)
        title?.let(pieces::add)
        text?.let(pieces::add)
        bigText?.let(pieces::add)
        textLines?.forEach(pieces::add)

        val kept = ArrayList<String>(pieces.size)
        for (raw in pieces) {
            val piece = whitespace.replace(raw, " ").trim()
            if (piece.isEmpty()) continue
            val lower = piece.lowercase()
            val existingIndex = kept.indexOfFirst { existing ->
                val e = existing.lowercase()
                e == lower ||
                    (minOf(e.length, lower.length) >= 4 && (e.contains(lower) || lower.contains(e)))
            }
            if (existingIndex < 0) {
                kept += piece
            } else if (piece.length > kept[existingIndex].length) {
                kept[existingIndex] = piece
            }
        }
        return kept.joinToString(" ")
    }
}

data class NotificationListenerDecision(
    val triggerGmailCheck: Boolean,
    val readPaymentNotification: Boolean,
)

enum class PaymentChannel {
    SMS,
    GMAIL_EMAIL,
    NOTIFICATION,
}

/** Same-payment duplicate key shared by ingestion and LinkEngine. */
data class PaymentDuplicateKey(
    val amountPaise: Paise,
    val isCredit: Boolean,
    val panLast4: String?,
    val timeMs: Long,
    val refs: Set<String> = emptySet(),
    val channel: PaymentChannel = PaymentChannel.SMS,
    val payee: String? = null,
    val sender: String? = null,
)

object PaymentDuplicate {
    const val CARD_REPAYMENT_DUPLICATE_WINDOW_MS = 48L * 60L * 60L * 1000L

    fun isCredit(transactionType: String?, transactionCategory: String?): Boolean =
        transactionType in setOf("credit", "upi_credit") || transactionCategory == "refund"

    fun panLast4(pan: String?): String? =
        pan?.filter(Char::isDigit)?.takeLast(4)?.takeIf { it.isNotEmpty() }

    fun channelOf(sender: String): PaymentChannel = when {
        PaymentNotifications.isGmailEmailSender(sender) -> PaymentChannel.GMAIL_EMAIL
        PaymentNotifications.isNotificationSender(sender) -> PaymentChannel.NOTIFICATION
        else -> PaymentChannel.SMS
    }

    fun refsOf(body: String?, networkReferenceId: String?): Set<String> {
        val refs = HashSet<String>()
        if (!body.isNullOrBlank()) refs += SmsDedupe.refsOf(body)
        val explicit = networkReferenceId?.trim()?.uppercase()?.filterNot(Char::isWhitespace)
        if (!explicit.isNullOrEmpty() && explicit.length >= 4 && explicit.any(Char::isDigit)) {
            refs += explicit
        }
        return refs
    }

    fun keyOf(tx: LinkableTxn): PaymentDuplicateKey = PaymentDuplicateKey(
        amountPaise = tx.amountPaise,
        isCredit = isCredit(tx.transactionType, tx.transactionCategory),
        panLast4 = panLast4(tx.pan),
        timeMs = tx.effectiveTimeMs(),
        refs = refsOf(tx.body, tx.networkReferenceId),
        channel = channelOf(tx.sender),
        payee = tx.pos,
        sender = tx.sender,
    )

    /**
     * Same-payment rule across SMS, mail notification and Gmail email rows:
     * - amount and direction must match, and known account last-4s must agree;
     * - two rows carrying references are duplicates only when they share a reference
     *   (within 24h), so two genuine equal payments with different references stay two;
     * - Gmail email vs Gmail email never merges without a shared reference;
     * - two notifications from one app never merge without a shared reference (the caller
     *   recognises a repost/update by its text); two apps may alert for one payment;
     * - across channels without a shared reference, rows match only within 30 minutes.
     * Payee conflicts are resolved by the pairing caller (a lone differing name still
     * merges; an alternative or same-channel evidence blocks it).
     */
    fun matches(
        first: PaymentDuplicateKey,
        second: PaymentDuplicateKey,
        ignorePayeeConflict: Boolean = false,
    ): Boolean {
        if (first.amountPaise != second.amountPaise) return false
        if (first.isCredit != second.isCredit) return false
        if (first.panLast4 != null && second.panLast4 != null && first.panLast4 != second.panLast4) {
            return false
        }
        val deltaMs = kotlin.math.abs(first.timeMs - second.timeMs)
        val bothHaveRefs = first.refs.isNotEmpty() && second.refs.isNotEmpty()
        val sharedRef = bothHaveRefs && first.refs.any { it in second.refs }
        if (bothHaveRefs) {
            return sharedRef && deltaMs <= SmsDedupe.SAME_REF_WINDOW_MS
        }
        if (first.channel == PaymentChannel.GMAIL_EMAIL && second.channel == PaymentChannel.GMAIL_EMAIL) {
            return false
        }
        if (first.channel == PaymentChannel.NOTIFICATION && second.channel == PaymentChannel.NOTIFICATION &&
            first.sender == second.sender
        ) {
            return false
        }
        if (!ignorePayeeConflict && PayeeNames.relation(first.payee, second.payee) == PayeeRelation.CONFLICT) {
            return false
        }
        return deltaMs <= PaymentNotifications.DUPLICATE_WINDOW_MS
    }

    /**
     * Card bill repayments arrive both as issuer SMS and as mail/notification
     * copies. They match on amount, compatible last-4 and either the same issuer
     * entry or a matching last-4, within 48 hours; differing references stay two.
     */
    fun matchesCardRepayment(first: LinkableTxn, second: LinkableTxn): Boolean {
        if (first.id == second.id) return false
        if (first.smsType != "transaction" || second.smsType != "transaction") return false
        if (first.transactionType != "card_bill_payment" || second.transactionType != "card_bill_payment") {
            return false
        }
        if (first.amountPaise != second.amountPaise) return false
        val firstLast4 = panLast4(first.pan)
        val secondLast4 = panLast4(second.pan)
        if (firstLast4 != null && secondLast4 != null && firstLast4 != secondLast4) return false
        val sameEntry = first.entry.trim().equals(second.entry.trim(), ignoreCase = true)
        val bothLast4Match = firstLast4 != null && secondLast4 != null && firstLast4 == secondLast4
        if (!sameEntry && !bothLast4Match) return false
        val deltaMs = kotlin.math.abs(first.effectiveTimeMs() - second.effectiveTimeMs())
        if (deltaMs > CARD_REPAYMENT_DUPLICATE_WINDOW_MS) return false
        val firstRefs = refsOf(first.body, first.networkReferenceId)
        val secondRefs = refsOf(second.body, second.networkReferenceId)
        if (firstRefs.isNotEmpty() && secondRefs.isNotEmpty() &&
            firstRefs.none { it in secondRefs }
        ) {
            return false
        }
        return true
    }

    /** Closest matching row (ties by id), skipping rows already hidden as duplicate notices. */
    fun findDuplicate(
        existing: List<LinkableTxn>,
        candidate: LinkableTxn,
        allowedChannels: Set<PaymentChannel>? = null,
        excludeIds: Set<Long> = emptySet(),
    ): LinkableTxn? {
        val eligible = existing.asSequence()
            .filter { it.id != candidate.id && it.id !in excludeIds }
            .filterNot { it.linkKind == LinkKinds.DUPLICATE_NOTICE && it.linkedTxnId != null }
            .filter { allowedChannels == null || channelOf(it.sender) in allowedChannels }
            .toList()
        if (eligible.isEmpty()) return null
        val targets = matchingTargets(eligible, candidate)
        if (targets.isEmpty()) return null
        return targets.minWithOrNull(
            compareBy<LinkableTxn> {
                kotlin.math.abs(it.effectiveTimeMs() - candidate.effectiveTimeMs())
            }.thenBy { it.id },
        )
    }

    private fun matchingTargets(existing: List<LinkableTxn>, candidate: LinkableTxn): List<LinkableTxn> {
        val key = keyOf(candidate)
        val base = existing.asSequence()
            .filter { it.id != candidate.id }
            .filterNot { it.linkKind == LinkKinds.DUPLICATE_NOTICE && it.linkedTxnId != null }
            .filter { matches(keyOf(it), key, ignorePayeeConflict = true) }
            .toList()
        if (base.isEmpty()) return emptyList()
        val candidateRefs = key.refs
        val nonConflict = base.filter { target ->
            val targetRefs = refsOf(target.body, target.networkReferenceId)
            val sharedRef = candidateRefs.isNotEmpty() && targetRefs.isNotEmpty() &&
                candidateRefs.any { it in targetRefs }
            sharedRef || PayeeNames.relation(target.pos, candidate.pos) != PayeeRelation.CONFLICT
        }
        if (nonConflict.isNotEmpty()) return nonConflict
        return if (base.size == 1) base else emptyList()
    }

    /**
     * Rows that make an arriving notification redundant, so it is not stored at all.
     * A row on any channel naming a different payee (with no shared reference) is
     * left out: that notification is stored and [LinkEngine] hides it reversibly,
     * so a real second payment is never lost.
     */
    fun matchingNotificationTargets(
        existing: List<LinkableTxn>,
        candidate: LinkableTxn,
    ): List<LinkableTxn> = matchingTargets(existing, candidate).filterNot {
        PayeeNames.relation(it.pos, candidate.pos) == PayeeRelation.CONFLICT &&
            refsOf(it.body, it.networkReferenceId).intersect(refsOf(candidate.body, candidate.networkReferenceId)).isEmpty()
    }

    /**
     * When the event a notification announces happened. Mail apps post an old mail again
     * whenever their list changes, which renews the post time but not the mail's own time.
     */
    fun notificationTimeMs(postingPackage: String, postTimeMs: Long, whenMs: Long): Long {
        val isMail = postingPackage in PaymentNotifications.mailPackages
        val plausible = whenMs in (postTimeMs - MAIL_TIME_MAX_AGE_MS)..(postTimeMs + 60_000L)
        return if (isMail && plausible) whenMs else postTimeMs
    }

    private const val MAIL_TIME_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
}
