package app.track.app

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import app.track.app.ota.OtaRulesFiles
import app.track.app.ota.OtaStore
import app.track.app.ota.RulesPack
import app.track.app.ota.selectRules
import app.track.core.parser.Categories
import app.track.core.parser.MailSenderRule
import app.track.core.parser.PaymentNotifications
import app.track.core.parser.RulesEngine
import app.track.core.parser.RulesLoader
import app.track.core.parser.SmsFingerprint
import kotlinx.coroutines.flow.MutableStateFlow

/** Process-wide wiring for the small app; one database, one rules engine. */
object Graph {
    lateinit var db: TrackDatabase
        private set
    lateinit var engine: RulesEngine
        private set
    lateinit var ingestor: SmsIngestor
        private set
    lateinit var scanner: CatchupScanner
        private set
    lateinit var notifications: NotificationSettingsStore
        private set
    lateinit var paymentNotifications: PaymentNotificationSettings
        private set
    lateinit var ota: OtaStore
        private set
    lateinit var splitStore: SplitStore
        private set
    lateinit var splitSync: SplitSync
        private set
    lateinit var splitPush: SplitPushController
        private set
    lateinit var splitPendingPhones: SplitPendingPhoneStore
        private set
    lateinit var splitDuplicates: SplitDuplicateStore
        private set
    lateinit var gmailStore: GmailStore
        private set
    lateinit var gmail: GmailManager
        private set
    lateinit var rulesMailSenders: MutableStateFlow<List<MailSenderRule>?>
        private set

    private lateinit var appContext: Context

    fun init(context: Context) {
        val appContext = context.applicationContext
        this.appContext = appContext
        db = Room.databaseBuilder(appContext, TrackDatabase::class.java, "track.db")
            .addMigrations(
                MIGRATION_1_2,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10,
                MIGRATION_10_11,
                MIGRATION_11_12,
                MIGRATION_12_13,
                MIGRATION_13_14,
                MIGRATION_14_15,
                MIGRATION_15_16,
                MIGRATION_16_17,
                MIGRATION_17_18,
                MIGRATION_18_19,
                MIGRATION_19_20,
                MIGRATION_20_21,
                MIGRATION_21_22,
            )
            .build()
        val bundledJson = appContext.assets.open("rules/our-rules.json").bufferedReader().use {
            it.readText()
        }
        val bundled = RulesPack(bundledJson, CatchupScanner.RULES_REVISION)
        val downloaded = OtaRulesFiles.read(appContext)
        val chosen = selectRules(bundled, downloaded)
        if (downloaded != null && chosen !== downloaded) {
            OtaRulesFiles.clear(appContext)
        }
        engine = RulesEngine(RulesLoader.load(chosen.json))
        ingestor = SmsIngestor(engine, db.dao()) { block -> db.withTransaction { block() } }
        splitStore = SplitStore(
            dao = db.splitDao(),
            inTransaction = { block -> db.withTransaction { block() } },
            onChanged = { groupId -> splitSync.onLocalChange(groupId) },
        )
        splitPendingPhones = PrefsSplitPendingPhoneStore(appContext)
        splitDuplicates = PrefsSplitDuplicateStore(appContext)
        val splitAccounts = KeystoreSplitAccountStore(appContext)
        val splitApi = SplitApi(BuildConfig.SPLIT_API_URL)
        splitPush = SplitPushController(
            accounts = splitAccounts,
            api = splitApi,
            tokens = FirebaseSplitPushTokenSource(appContext),
            store = PrefsSplitPushRegistrationStore(appContext),
            onRetryNeeded = { SplitPushScheduler.enqueueTokenRetry(appContext) },
        )
        splitSync = SplitSync(
            dao = db.splitDao(),
            accounts = splitAccounts,
            api = splitApi,
            inTransaction = { block -> db.withTransaction { block() } },
            notifier = object : SplitSyncNotifier {
                override fun onNotice(notice: SplitSyncNotice) {
                    SplitNotifications.notify(appContext, notice)
                }

                override fun onSignedOut() {
                    SplitNotifications.clearAll(appContext)
                }
            },
            notificationStore = PrefsSplitNotificationStore(appContext),
            pendingPhones = splitPendingPhones,
            pushHooks = splitPush,
        )
        ota = OtaStore(
            appContext,
            bundledRulesRevision = bundled.revision,
            initialRulesRevision = chosen.revision,
        )
        scanner = CatchupScanner(appContext, ingestor)
        notifications = NotificationSettingsStore(appContext)
        paymentNotifications = PaymentNotificationSettings(appContext)
        PaymentNotificationApps.rememberLabels(appContext, paymentNotifications.current.packages)
        rulesMailSenders = MutableStateFlow(engine.mailSenderRules)
        gmailStore = GmailStore(PrefsGmailStateBackend(appContext))
        gmail = GmailManager(
            store = gmailStore,
            tokens = GmsGmailTokenSource(appContext),
            api = GmailApi(),
            rulesSenders = { rulesMailSenders.value },
            ingest = { sender, _, title, rawBody, timeMs, messageId ->
                val mailSender = PaymentNotifications.gmailEmailSender()
                val report = ingestor.ingest(
                    sender = mailSender,
                    rawBody = rawBody,
                    smsTimeMs = timeMs,
                    precomputedFingerprint = SmsFingerprint.compute(
                        mailSender,
                        "$messageId\n$rawBody",
                        timeMs,
                    ),
                    notificationTitle = title,
                    mailEntryHint = sender.entry,
                )
                if (report.result == IngestResult.TRANSACTION_NEW) {
                    paymentNotifications.markTransactionCreated()
                }
                report.result
            },
            onReconnectNeeded = { email -> GmailNotifications.notifyReconnect(appContext, email) },
        )
    }

    /**
     * Swaps in freshly downloaded rules without a restart. Returns true when SMS parsing
     * rules changed; a sender-list-only change returns false so no SMS rescan starts.
     */
    fun adoptRules(rules: RulesPack): Boolean {
        val newEngine = RulesEngine(RulesLoader.load(rules.json))
        val smsChanged = newEngine.smsRulesSignature != engine.smsRulesSignature
        engine = newEngine
        ingestor.updateEngine(newEngine)
        ota.markRulesRevision(rules.revision)
        rulesMailSenders.value = newEngine.mailSenderRules
        return smsChanged
    }
}
