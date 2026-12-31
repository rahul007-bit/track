package app.track.app

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.fragment.app.FragmentActivity
import app.track.app.ui.AccountKey
import app.track.app.ui.AppMessageDuration
import app.track.app.ui.AppMessageHost
import app.track.app.ui.AppMessages
import app.track.app.ui.BusinessScreen
import app.track.app.ui.ControlShape
import app.track.app.ui.DateFilter
import app.track.app.ui.DonationRequest
import app.track.app.ui.LedgerBaseIndex
import app.track.app.ui.bankAccountSettings
import app.track.app.ui.buildLedgerBaseIndex
import app.track.app.ui.businessAccountKeys
import app.track.app.ui.businessAccountTxnIds
import app.track.app.ui.decodeAccountKey
import app.track.app.ui.defaultSelectedMonth
import app.track.app.ui.detectBusinessAccountCandidates
import app.track.app.ui.DonationScreen
import app.track.app.ui.encodeAccountKey
import app.track.app.ui.HomeBillAlert
import app.track.app.ui.HomeScreen
import app.track.app.ui.TrackLoadingSkeleton
import app.track.app.ui.InsightsScreen
import app.track.app.ui.LauncherIconBadge
import app.track.app.ui.ManualTransactionSheet
import app.track.app.ui.MonthSpendBar
import app.track.app.ui.NeedsReviewScreen
import app.track.app.ui.OnboardingFlow
import app.track.app.ui.RemindersScreen
import app.track.app.ui.SettingsScreen
import app.track.app.ui.SharedTextResultSheet
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackTheme
import app.track.app.ui.TransactionsScreen
import app.track.app.ui.TransactionSort
import app.track.app.ui.TxFilter
import app.track.app.ui.actionableReviewItems
import app.track.app.ui.applySystemBarStyles
import app.track.app.ui.buildAccountFilterOptions
import app.track.app.ui.findManualDuplicates
import app.track.app.ui.hasBusinessSetup
import app.track.app.ui.homeBillAlertForTransaction
import app.track.app.ui.monthSpendBars
import app.track.app.ui.paletteFor
import app.track.app.ui.rememberBackgroundDerived
import app.track.app.ui.rememberBackgroundDerivedWithStatus
import app.track.app.ui.rememberHomeScreenState
import app.track.app.ui.rememberLedgerFilterState
import app.track.app.ui.rememberTransactionsScreenState
import app.track.app.ui.regularIncomeDisplayName
import app.track.app.ota.hasAppUpdate
import app.track.app.ui.SettingsTopic
import app.track.app.ui.isMoneyInForSplit
import app.track.app.ui.split.AddExpenseDraft
import app.track.app.ui.split.AddExpenseFlow
import app.track.app.ui.split.EditGroupScreen
import app.track.app.ui.split.ExistingRepaymentFlow
import app.track.app.ui.split.NewGroupScreen
import app.track.app.ui.split.SettleUpFlow
import app.track.app.ui.split.SplitAccountScreen
import app.track.app.ui.split.SplitActivityScreen
import app.track.app.ui.split.SplitGroupScreen
import app.track.app.ui.split.SplitHomeScreen
import app.track.app.ui.split.SplitInviteNoticeSaver
import app.track.app.ui.split.SplitJoinScreen
import app.track.app.ui.split.SplitMissingPage
import app.track.app.ui.split.SplitMoneyDirection
import app.track.app.ui.split.SplitPersonScreen
import app.track.app.ui.split.addExpenseDraftOf
import app.track.app.ui.split.addExpenseMembers
import app.track.app.ui.split.splitMeName
import app.track.app.ui.split.splitPeople
import app.track.app.ui.split.splitPersonKey
import app.track.app.ui.split.splitReturningSignInVisible
import app.track.app.ui.split.splitSetupCardVisible
import app.track.app.ui.split.splitTransactionDetailCopies
import app.track.app.ota.OtaNotifications
import app.track.app.ota.OtaScheduler
import app.track.core.parser.BusinessAccountCandidate
import app.track.core.parser.Categories
import app.track.core.parser.DetectedRecurringPayment
import app.track.core.parser.PassThroughGroup
import app.track.core.parser.PaymentNotifications
import app.track.core.parser.RecurringDetector
import app.track.core.parser.RegularIncomeCandidate
import app.track.core.parser.TextTransactionParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

internal enum class AppScreen {
    HOME,
    TRANSACTIONS,
    INSIGHTS,
    BUSINESS,
    SETTINGS,
    NEEDS_REVIEW,
    REMINDERS,
    SPLIT,
    SPLIT_NEW_GROUP,
    SPLIT_ACTIVITY,
    SPLIT_GROUP,
    SPLIT_EXPENSE,
    SPLIT_REPAYMENT,
    SPLIT_SETTLE,
    SPLIT_EDIT_GROUP,
    SPLIT_PERSON,
    SPLIT_ACCOUNT,
    SPLIT_JOIN,
    ;

    fun isSplitScreen(): Boolean = name.startsWith("SPLIT")
}

private val appScreenSaver = Saver<AppScreen, String>(
    save = { it.name },
    restore = { name -> AppScreen.entries.firstOrNull { it.name == name } ?: AppScreen.HOME },
)

private val appScreenHistorySaver = Saver<List<AppScreen>, ArrayList<String>>(
    save = { screens -> ArrayList(screens.map { it.name }) },
    restore = { names ->
        names.mapNotNull { name -> AppScreen.entries.firstOrNull { it.name == name } }
    },
)

@Stable
internal class AppScreenNavigator(
    private val screenState: MutableState<AppScreen>,
    private val historyState: MutableState<List<AppScreen>>,
) {
    val screen: AppScreen get() = screenState.value
    val history: List<AppScreen> get() = historyState.value

    fun open(target: AppScreen) {
        if (target == screenState.value) return
        historyState.value = historyState.value + screenState.value
        screenState.value = target
    }

    fun goBack() {
        val backStack = historyState.value
        screenState.value = backStack.lastOrNull() ?: AppScreen.HOME
        if (backStack.isNotEmpty()) historyState.value = backStack.dropLast(1)
    }

    /** Swaps the current screen without adding a history entry (new group -> its group page). */
    fun replace(target: AppScreen) {
        screenState.value = target
    }
}

private const val KEY_PENDING_SHARE = "track_pending_share"
private const val KEY_PENDING_INVITE = "track_pending_invite"
private const val KEY_PENDING_SPLIT_TARGET = "track_pending_split_target"
private const val KEY_PENDING_NOTIFICATION_TARGET = "track_pending_notification_target"

private fun encodeSplitNotificationTarget(target: SplitNotificationTarget?): String? = when (target) {
    null -> null
    SplitNotificationTarget.Home -> "home"
    is SplitNotificationTarget.Group -> "group:${target.groupId}"
}

private fun decodeSplitNotificationTarget(value: String?): SplitNotificationTarget? = when {
    value == "home" -> SplitNotificationTarget.Home
    value != null && value.startsWith("group:") && value.removePrefix("group:").isNotBlank() ->
        SplitNotificationTarget.Group(value.removePrefix("group:"))
    else -> null
}

class MainActivity : FragmentActivity() {
    private val pendingNotificationTarget = mutableStateOf<NotificationLaunchTarget?>(null)
    private val pendingSharedText = mutableStateOf<String?>(null)
    private val pendingSplitInvite = mutableStateOf<String?>(null)
    private val pendingSplitNotificationTarget = mutableStateOf<SplitNotificationTarget?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Transparent system bars let the app draw its own background, scrims and sheets
        // behind them; the palette effect below only adjusts the icon appearance.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )
        window.setBackgroundDrawable(
            ColorDrawable(paletteFor(Graph.scanner.themePalette.value).Background.toArgb()),
        )
        // A share held through the lock or onboarding survives rotation; extras alone would not.
        pendingSharedText.value = savedInstanceState?.getString(KEY_PENDING_SHARE)
        pendingNotificationTarget.value =
            decodeNotificationLaunchTarget(savedInstanceState?.getString(KEY_PENDING_NOTIFICATION_TARGET))
        pendingSplitInvite.value = savedInstanceState?.getString(KEY_PENDING_INVITE)
        pendingSplitNotificationTarget.value =
            decodeSplitNotificationTarget(savedInstanceState?.getString(KEY_PENDING_SPLIT_TARGET))
        consumeLaunchIntents(intent, skipSplitInvite = savedInstanceState != null)
        setContent {
            val themePalette by Graph.scanner.themePalette.collectAsState()
            val accent by Graph.scanner.accent.collectAsState()
            val palette = paletteFor(themePalette)
            LaunchedEffect(palette.Background) {
                window.setBackgroundDrawable(ColorDrawable(palette.Background.toArgb()))
            }
            LaunchedEffect(palette.isLight) {
                applySystemBarStyles(sheetOpen = false, isLightTheme = palette.isLight)
            }
            TrackTheme(paletteType = themePalette, accentType = accent) {
                Box(modifier = Modifier.fillMaxSize()) {
                    TrackRoot(
                        pendingNotificationTarget = pendingNotificationTarget,
                        pendingSharedText = pendingSharedText,
                        pendingSplitInvite = pendingSplitInvite,
                        pendingSplitNotificationTarget = pendingSplitNotificationTarget,
                    )
                    AppMessageHost()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeLaunchIntents(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PENDING_SHARE, pendingSharedText.value)
        outState.putString(
            KEY_PENDING_NOTIFICATION_TARGET,
            encodeNotificationLaunchTarget(pendingNotificationTarget.value),
        )
        outState.putString(KEY_PENDING_INVITE, pendingSplitInvite.value)
        outState.putString(
            KEY_PENDING_SPLIT_TARGET,
            encodeSplitNotificationTarget(pendingSplitNotificationTarget.value),
        )
    }

    private fun consumeLaunchIntents(intent: Intent?, skipSplitInvite: Boolean = false) {
        consumeNotificationIntent(intent)
        consumeSharedTextIntent(intent)
        if (!skipSplitInvite) consumeSplitInviteIntent(intent)
    }

    private fun consumeSplitInviteIntent(intent: Intent?) {
        val code = splitInviteCodeFromUri(intent?.dataString) ?: return
        pendingSplitInvite.value = code
    }

    private fun consumeNotificationIntent(intent: Intent?) {
        val dispatchKind = TrackNotifications.parseDispatchKind(intent)
        if (dispatchKind != null) {
            lifecycleScope.launch(Dispatchers.IO) {
                TrackNotifications.evaluateAndDispatch(applicationContext, forceKind = dispatchKind)
            }
        }
        var target = TrackNotifications.parseLaunchTarget(intent)
        if (target == null && intent?.getBooleanExtra(OtaNotifications.EXTRA_OPEN_UPDATES, false) == true) {
            // Notice posted by a build before the typed Updates target existed.
            target = NotificationLaunchTarget.Updates
        }
        if (target != null) pendingNotificationTarget.value = target
        TrackNotifications.clearLaunchExtras(intent)
        intent?.removeExtra(OtaNotifications.EXTRA_OPEN_UPDATES)
        val splitTarget = splitNotificationTarget(
            groupId = intent?.getStringExtra(SPLIT_EXTRA_OPEN_GROUP),
            openHome = intent?.getBooleanExtra(SPLIT_EXTRA_OPEN_HOME, false) == true,
        )
        if (splitTarget != null) pendingSplitNotificationTarget.value = splitTarget
        intent?.removeExtra(SPLIT_EXTRA_OPEN_GROUP)
        intent?.removeExtra(SPLIT_EXTRA_OPEN_HOME)
    }

    private fun consumeSharedTextIntent(intent: Intent?) {
        val text = ShareIntake.read(intent)
        pendingSharedText.value = pendingShare(pendingSharedText.value, text)
        ShareIntake.clear(intent)
    }
}

private val smsPermissions = arrayOf(
    Manifest.permission.RECEIVE_SMS,
    Manifest.permission.READ_SMS,
)

private fun hasSmsPermissions(context: Context): Boolean =
    smsPermissions.all {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

private fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    )
    context.startActivity(intent)
}

private fun openNotificationListenerSettings(context: Context) {
    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
}

@Composable
private fun TrackLockedScreen(launcherIcon: LauncherIcon, onUnlock: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TrackColors.Background)
            .systemBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LauncherIconBadge(
                icon = launcherIcon,
                size = 72.dp,
                shape = RoundedCornerShape(20.dp),
            )
            Text(
                text = "track",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Text(
                text = "Locked. Unlock to view transactions.",
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextSecondary,
            )
            Spacer(Modifier.height(8.dp))
            Button(shape = ControlShape, onClick = onUnlock) {
                Text("Unlock with fingerprint or PIN")
            }
            Text(
                text = "track never sees your PIN or biometrics.",
                style = MaterialTheme.typography.labelSmall,
                color = TrackColors.TextSecondary,
            )
        }
    }
}

private data class RootLedgerDerived(
    val monthBars: List<MonthSpendBar> = listOf(MonthSpendBar(YearMonth.now(), 0L)),
    val learnedCategories: Map<String, String> = emptyMap(),
    val detectedRecurring: List<DetectedRecurringPayment> = emptyList(),
    val needsReview: List<NeedsReviewEntity> = emptyList(),
    val actionableReview: List<NeedsReviewEntity> = emptyList(),
    val ignoredReview: List<NeedsReviewEntity> = emptyList(),
    val latestActionableReviewMs: Long = 0L,
    val businessCandidates: List<BusinessAccountCandidate> = emptyList(),
    val businessTxnIds: Set<Long> = emptySet(),
    val regularIncomeCandidates: List<RegularIncomeCandidate> = emptyList(),
    val passThroughSuggestions: List<PassThroughGroup> = emptyList(),
)

private fun deriveRootLedger(
    transactions: List<TransactionEntity>,
    reviewRows: List<NeedsReviewEntity>,
    merchantBehaviors: List<MerchantBehaviorEntity>,
    recurringReminders: List<RecurringReminderEntity>,
    businessKeys: Set<AccountKey>,
    incomeSources: List<IncomeSourceEntity> = emptyList(),
    matchSuggestions: List<MatchSuggestionEntity> = emptyList(),
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
    splitExcludedTransactionIds: Set<Long> = emptySet(),
): RootLedgerDerived {
    val needsReview = reviewRows.filter { !it.dismissed }
    val actionableReview = actionableReviewItems(needsReview)
    val resolvedFingerprints = transactions.mapTo(HashSet()) { it.smsFingerprint }
    val businessTxnIds = businessAccountTxnIds(transactions, businessKeys)
    val ownTransferKeys = merchantBehaviors.asSequence()
        .filter { it.category == Categories.SELF_TRANSFER }
        .mapTo(HashSet()) { it.merchantKey }
    return RootLedgerDerived(
        monthBars = monthSpendBars(
            transactions = transactions,
            excludedTxnIds = splitExcludedTransactionIds,
            businessTxnIds = businessTxnIds,
        ),
        businessTxnIds = businessTxnIds,
        regularIncomeCandidates = detectRegularIncomeCandidates(
            transactions = transactions,
            businessTxnIds = businessTxnIds,
            nowMs = nowMs,
            zone = zone,
        ),
        passThroughSuggestions = derivePassThroughSuggestions(
            transactions = transactions,
            businessTxnIds = businessTxnIds,
            incomeSources = incomeSources,
            ownTransferKeys = ownTransferKeys,
            decisions = matchSuggestions,
            nowMs = nowMs,
        ),
        learnedCategories = merchantBehaviors
            .mapNotNull { behavior -> behavior.category?.let { behavior.merchantKey to it } }
            .toMap(),
        detectedRecurring = RecurringDetector.detect(
            transactions = transactions.map { it.toRecurringCandidate() },
            existingKeys = recurringReminders.mapTo(HashSet()) { it.merchantKey },
        ),
        needsReview = needsReview,
        actionableReview = actionableReview,
        ignoredReview = reviewRows.filter {
            it.dismissed &&
                it.dismissedReason != "resolved" &&
                it.dismissedReason != "parsed" &&
                it.smsFingerprint !in resolvedFingerprints
        },
        latestActionableReviewMs = actionableReview.maxOfOrNull { it.smsTimeMs } ?: 0L,
        businessCandidates = detectBusinessAccountCandidates(transactions),
    )
}

@Composable
private fun TrackRoot(
    pendingNotificationTarget: MutableState<NotificationLaunchTarget?>,
    pendingSharedText: MutableState<String?>,
    pendingSplitInvite: MutableState<String?>,
    pendingSplitNotificationTarget: MutableState<SplitNotificationTarget?>,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(hasSmsPermissions(context)) }
    var permissionDeniedOnce by remember { mutableStateOf(false) }
    var notificationGranted by remember {
        mutableStateOf(TrackNotifications.hasNotificationPermission(context))
    }
    var notificationListenerGranted by remember {
        mutableStateOf(PaymentNotificationAccess.isGranted(context))
    }
    val paymentNotificationPrefs by Graph.paymentNotifications.state.collectAsState()
    var notificationAttempted by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val allGranted = result.values.all { allowed -> allowed }
        granted = allGranted
        if (!allGranted) permissionDeniedOnce = true
    }
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { notifGranted ->
        notificationAttempted = true
        val allowed = notifGranted && TrackNotifications.hasNotificationPermission(context)
        notificationGranted = allowed
        if (allowed) {
            Graph.notifications.enableDefaultsIfUnset()
            scope.launch(Dispatchers.IO) {
                TrackNotifications.evaluateAndDispatch(context)
            }
        }
    }

    val onboardingComplete by Graph.scanner.onboardingComplete.collectAsState()
    val themePalette by Graph.scanner.themePalette.collectAsState()
    val accent by Graph.scanner.accent.collectAsState()
    val amountsHidden by Graph.scanner.amountsHidden.collectAsState()
    val cardBillingConfigs by Graph.scanner.cardBillingConfigs.collectAsState()
    val launcherIcon by Graph.scanner.launcherIcon.collectAsState()
    val scanState by Graph.scanner.state.collectAsState()
    val backupState by BackupManager.state.collectAsState()
    val loadedTransactions by remember {
        Graph.db.dao().transactions().map<List<TransactionEntity>, List<TransactionEntity>?> { it }
    }.collectAsState(initial = null)
    val transactions = loadedTransactions.orEmpty()
    val merchantBehaviors by Graph.db.dao().merchantBehaviors().collectAsState(initial = emptyList())
    val activeScan = scanState is ScanState.Running
    var reviewRows by remember { mutableStateOf<List<NeedsReviewEntity>>(emptyList()) }
    LaunchedEffect(activeScan) {
        if (!activeScan) {
            Graph.db.dao().allReview().collect { reviewRows = it }
        }
    }
    val recurringReminders by Graph.db.dao().recurringReminders().collectAsState(initial = emptyList())
    val accountProfiles by remember { Graph.db.dao().accountProfiles() }.collectAsState(initial = emptyList())
    val businessKeys = remember(accountProfiles) { businessAccountKeys(accountProfiles) }
    val incomeSourceRows by remember { Graph.db.dao().incomeSources() }.collectAsState(initial = emptyList())
    val matchSuggestionRows by remember { Graph.db.dao().matchSuggestions() }.collectAsState(initial = emptyList())
    val businessSetup = remember(businessKeys) {
        hasBusinessSetup(businessKeys)
    }
    val notifPrefs by Graph.notifications.preferences.collectAsState()
    val splitSnapshots by remember { Graph.splitStore.observeGroupSnapshots() }
        .collectAsState(initial = null)
    val splitLinks = remember(splitSnapshots) { splitTransactionLinks(splitSnapshots.orEmpty()) }
    val splitExcludedTxIds = splitLinks.excludedTransactionIds
    val splitDetailCopies = remember(splitSnapshots, splitLinks) {
        splitTransactionDetailCopies(splitSnapshots.orEmpty(), splitLinks)
    }

    val rootLedgerState = rememberBackgroundDerivedWithStatus(
        transactions,
        reviewRows,
        merchantBehaviors,
        recurringReminders,
        businessKeys,
        incomeSourceRows,
        matchSuggestionRows,
        splitExcludedTxIds,
        initial = RootLedgerDerived(),
    ) {
        deriveRootLedger(
            transactions,
            reviewRows,
            merchantBehaviors,
            recurringReminders,
            businessKeys,
            incomeSourceRows,
            matchSuggestionRows,
            splitExcludedTransactionIds = splitExcludedTxIds,
        )
    }
    val rootLedger = rootLedgerState.value
    // Answered prompts hide at once; the ledger re-derive that drops them can take seconds on big inboxes.
    val answeredPassThroughKeys = remember { mutableStateListOf<String>() }
    val passThroughSuggestions = remember(rootLedger.passThroughSuggestions, answeredPassThroughKeys.size) {
        rootLedger.passThroughSuggestions.filter { it.key !in answeredPassThroughKeys }
    }
    val transactionsById = remember(transactions, passThroughSuggestions) {
        val ids = passThroughSuggestions.firstOrNull()?.let { listOf(it.outflowId) + it.inflowIds }.orEmpty().toHashSet()
        if (ids.isEmpty()) emptyMap() else transactions.filter { it.id in ids }.associateBy { it.id }
    }
    val applyPassThroughAnswer: (PassThroughGroup, PassThroughAnswer) -> Unit = { group, answer ->
        if (group.key !in answeredPassThroughKeys) answeredPassThroughKeys += group.key
        scope.launch {
            when (answer) {
                PassThroughAnswer.ACCEPT -> Graph.ingestor.acceptPassThrough(group.outflowId, group.inflowIds)
                PassThroughAnswer.DECLINE -> Graph.ingestor.declinePassThrough(group.outflowId, group.inflowIds)
                PassThroughAnswer.SNOOZE -> Graph.ingestor.snoozePassThrough(group.outflowId, group.inflowIds)
            }
        }
    }
    val undoPassThrough: suspend (Long) -> Unit = { outflowId ->
        Graph.ingestor.undoPassThrough(outflowId)
    }
    val currentIncomeCandidate = remember(rootLedger.regularIncomeCandidates, incomeSourceRows) {
        currentRegularIncomeCandidate(
            candidates = rootLedger.regularIncomeCandidates,
            sources = incomeSourceRows,
            nowMs = System.currentTimeMillis(),
        )
    }
    val applyIncomeSourceAnswer: (String, String, String?) -> Unit = { payerKey, displayName, label ->
        scope.launch {
            Graph.ingestor.applyIncomeSourceAnswer(
                payerKey = payerKey,
                displayName = displayName,
                label = label,
            )
        }
    }
    val answerIncomeCandidate: (RegularIncomeCandidate, String?) -> Unit = { candidate, label ->
        applyIncomeSourceAnswer(candidate.payerKey, regularIncomeDisplayName(candidate), label)
    }
    val monthBars = rootLedger.monthBars
    val billAlertMarkers by remember { Graph.db.dao().billAlertPaid() }.collectAsState(initial = emptyList())
    val ledgerBaseState = rememberBackgroundDerivedWithStatus(
        transactions,
        cardBillingConfigs,
        billAlertMarkers,
        initial = LedgerBaseIndex(),
    ) {
        buildLedgerBaseIndex(
            transactions = transactions,
            cardBillingConfigs = cardBillingConfigs,
            markers = billAlertMarkers,
        )
    }
    val ledgerBase = ledgerBaseState.value
    var initialDataLoaded by remember { mutableStateOf(false) }
    val firstSnapshot = loadedTransactions
    val readyNow = firstSnapshot != null &&
        (firstSnapshot.isEmpty() || (rootLedgerState.isReady && ledgerBaseState.isReady))
    if (readyNow && !initialDataLoaded) {
        initialDataLoaded = true
    }
    val homeFilter = rememberLedgerFilterState(defaultSelectedMonth(monthBars))
    val ledgerFilter = rememberLedgerFilterState(defaultSelectedMonth(monthBars))
    val homeMonthBars = rememberBackgroundDerived(
        monthBars,
        transactions,
        rootLedger.businessTxnIds,
        splitExcludedTxIds,
        homeFilter.selectedAccounts,
        initial = monthBars,
    ) {
        val accounts = homeFilter.selectedAccounts
        if (accounts.isEmpty()) {
            monthBars
        } else {
            monthSpendBars(
                transactions = transactions,
                excludedTxnIds = splitExcludedTxIds,
                selectedAccounts = accounts,
                businessTxnIds = rootLedger.businessTxnIds,
            )
        }
    }
    val ledgerMonthBars = rememberBackgroundDerived(
        monthBars,
        transactions,
        rootLedger.businessTxnIds,
        splitExcludedTxIds,
        ledgerFilter.selectedAccounts,
        initial = monthBars,
    ) {
        val accounts = ledgerFilter.selectedAccounts
        if (accounts.isEmpty()) {
            monthBars
        } else {
            monthSpendBars(
                transactions = transactions,
                excludedTxnIds = splitExcludedTxIds,
                selectedAccounts = accounts,
                businessTxnIds = rootLedger.businessTxnIds,
            )
        }
    }
    val businessFilter = rememberLedgerFilterState(defaultSelectedMonth(monthBars))
    var businessAccountKey by rememberSaveable { mutableStateOf("") }
    val businessSelectedAccount = remember(businessAccountKey) { decodeAccountKey(businessAccountKey) }
    var reviewInitialSender by rememberSaveable { mutableStateOf<String?>(null) }
    val transactionsState = rememberTransactionsScreenState()
    val homeState = rememberHomeScreenState()
    val hasTransactions = transactions.isNotEmpty()
    LaunchedEffect(monthBars, hasTransactions) {
        if (hasTransactions) {
            homeFilter.onMonthBarsChanged(monthBars)
            ledgerFilter.onMonthBarsChanged(monthBars)
        }
    }
    val learnedCategories = rootLedger.learnedCategories
    val detectedRecurring = rootLedger.detectedRecurring
    val needsReview = rootLedger.needsReview
    val actionableReview = rootLedger.actionableReview
    val ignoredReview = rootLedger.ignoredReview
    val actionableReviewCount = actionableReview.size
    val reviewSeenAtMs by Graph.scanner.reviewSeenAtMs.collectAsState()
    val latestActionableReviewMs = rootLedger.latestActionableReviewMs
    val unseenReviewCount = remember(actionableReview, reviewSeenAtMs) {
        actionableReview.count { it.smsTimeMs > reviewSeenAtMs }
    }

    val screenState = rememberSaveable(stateSaver = appScreenSaver) {
        mutableStateOf(AppScreen.HOME)
    }
    val screenHistory = rememberSaveable(stateSaver = appScreenHistorySaver) {
        mutableStateOf(emptyList<AppScreen>())
    }
    val navigator = remember(screenState, screenHistory) {
        AppScreenNavigator(screenState, screenHistory)
    }
    val screen = navigator.screen
    val openScreen: (AppScreen) -> Unit = remember(navigator) { { navigator.open(it) } }
    val goBack: () -> Unit = remember(navigator) { { navigator.goBack() } }
    val splitActivityCount by remember { Graph.splitStore.observeActivityCount() }
        .collectAsState(initial = 0)
    val splitSync = Graph.splitSync
    val splitAccount by splitSync.account.collectAsState()
    val splitSyncState by splitSync.state.collectAsState()
    val splitInvites by splitSync.phoneInvites.collectAsState()
    val splitSetupDismissed by Graph.scanner.splitSetupDismissed.collectAsState()
    var splitGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var splitPersonName by rememberSaveable { mutableStateOf("") }
    var splitShowOldSettled by rememberSaveable { mutableStateOf(false) }
    // The account page continues with this after it succeeds: "share"/"copy"/"stop"/"phone" an invite, or "join".
    var splitAccountNext by rememberSaveable { mutableStateOf("") }
    var splitInviteResume by rememberSaveable { mutableStateOf<String?>(null) }
    var splitInviteResumeGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var splitPhoneInviteResume by rememberSaveable { mutableStateOf<String?>(null) }
    var splitExpenseInviteNotice by rememberSaveable(stateSaver = SplitInviteNoticeSaver) {
        mutableStateOf<SplitInviteNotice?>(null)
    }
    var splitJoinCode by rememberSaveable { mutableStateOf<String?>(null) }
    var splitJoinAuto by rememberSaveable { mutableStateOf(false) }
    var splitHasSharedGroups by remember { mutableStateOf(false) }
    LaunchedEffect(splitSyncState, splitAccount, splitSnapshots) {
        splitHasSharedGroups = Graph.db.splitDao().sharedGroupCount() > 0
    }
    // The add-expense pages start with this group already chosen, or ask first when it is null.
    var splitExpenseGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var splitExpenseId by rememberSaveable { mutableStateOf<String?>(null) }
    // Set while splitting a payment from the ledger; saving then returns to that payment.
    var splitExpenseTxId by rememberSaveable { mutableStateOf<Long?>(null) }
    var splitRepaymentPaymentId by rememberSaveable { mutableStateOf<String?>(null) }
    val openSplitExpense: (String?, String?) -> Unit = { groupId, expenseId ->
        splitExpenseTxId = null
        splitExpenseInviteNotice = null
        splitExpenseGroupId = groupId
        splitExpenseId = expenseId
        openScreen(AppScreen.SPLIT_EXPENSE)
    }
    val openSplitForTransaction: (Long) -> Unit = { txId ->
        splitExpenseTxId = txId
        splitExpenseInviteNotice = null
        splitExpenseGroupId = null
        splitExpenseId = null
        openScreen(AppScreen.SPLIT_EXPENSE)
    }
    val openSplitLink: (SplitTransactionLink) -> Unit = { link ->
        when (link.kind) {
            SplitTransactionLinkKind.SHARED_EXPENSE, SplitTransactionLinkKind.LOAN -> {
                splitExpenseInviteNotice = null
                splitExpenseGroupId = link.groupId
                splitExpenseId = link.recordId
                splitExpenseTxId = link.transactionId
                openScreen(AppScreen.SPLIT_EXPENSE)
            }
            SplitTransactionLinkKind.PAYMENT -> {
                splitRepaymentPaymentId = link.recordId
                openScreen(AppScreen.SPLIT_REPAYMENT)
            }
        }
    }
    var settingsTopic by rememberSaveable { mutableStateOf<SettingsTopic?>(null) }
    var gmailOpen by rememberSaveable { mutableStateOf(false) }
    var reminderFocusId by rememberSaveable { mutableStateOf<Long?>(null) }
    var focusedBillAlert by remember { mutableStateOf<HomeBillAlert?>(null) }
    // Recent Home cards and other ledger entry points open the transaction detail directly.
    val openTransactionDetail: (Long) -> Unit = remember(openScreen, transactionsState) {
        { transactionId ->
            transactionsState.inspectedTxId = transactionId
            openScreen(AppScreen.TRANSACTIONS)
        }
    }
    var donationRequests by remember { mutableStateOf<List<DonationRequest>>(emptyList()) }
    val setAccountRole: (String, String?, String) -> Unit = { entry, pan, role ->
        scope.launch {
            Graph.db.dao().upsertAccountProfile(
                AccountProfileEntity(
                    entry = entry,
                    pan = pan.orEmpty(),
                    role = role,
                    answeredMs = System.currentTimeMillis(),
                ),
            )
        }
    }
    val bankSettings = remember(transactions, accountProfiles) {
        bankAccountSettings(transactions, accountProfiles)
    }

    // Ensure existing transactions are linked and categorized on first launch after upgrades.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            Graph.scanner.resumePendingScanIfAny()
            Graph.scanner.runStartupMaintenanceIfNeeded {
                Graph.scanner.repairSelfTransferStateIfNeeded()
                Graph.scanner.repairStatementLinksIfNeeded()
                Graph.ingestor.resetSelfTransferState()
                Graph.ingestor.backfillCategories()
                Graph.ingestor.reconcileLinks()
                Graph.ingestor.canonicalizeManualEntries()
            }
            Graph.scanner.repairCrossBankCreditDuplicatesIfNeeded()
            Graph.scanner.repairLearningAndCardMailIfNeeded()
            TrackNotifications.evaluateAndDispatch(context)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, onboardingComplete) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = hasSmsPermissions(context)
                notificationGranted = TrackNotifications.hasNotificationPermission(context)
                notificationListenerGranted = PaymentNotificationAccess.isGranted(context)
                TrackNotificationListener.reconnectIfNeeded(
                    context = context,
                    enabled = Graph.paymentNotifications.current.enabled,
                )
                GmailScheduler.requestOnResume(context)
                OtaScheduler.requestOnResume(context)
                if (granted) permissionDeniedOnce = false
                if (onboardingComplete && granted) {
                    Graph.scanner.triggerAutoCatchupIfNeeded()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        TrackNotificationListener.reconnectIfNeeded(
            context = context,
            enabled = Graph.paymentNotifications.current.enabled,
        )
        GmailScheduler.requestOnResume(context)
        OtaScheduler.requestOnResume(context)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            onboardingComplete &&
            granted
        ) {
            Graph.scanner.triggerAutoCatchupIfNeeded()
        }
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val biometricLock by Graph.scanner.biometricLock.collectAsState()
    val deviceAuthAvailable = remember { DeviceAuth.isAvailable(context) }
    var unlocked by remember { mutableStateOf(false) }
    var authInFlight by remember { mutableStateOf(false) }
    var authCancelled by remember { mutableStateOf(false) }
    var backgroundedAtElapsed by remember { mutableStateOf<Long?>(null) }
    val hostActivity = context as? FragmentActivity

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val outcome = BackupManager.export(context, uri)
                AppMessages.show(outcome.message, AppMessageDuration.LONG)
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val outcome = BackupManager.restore(context, uri)
                if (outcome.ok) {
                    // The process restarts right after a restore, so a system Toast outlives it.
                    Toast.makeText(context, outcome.message, Toast.LENGTH_LONG).show()
                    BackupManager.restart(context)
                } else {
                    AppMessages.show(outcome.message, AppMessageDuration.LONG)
                }
            }
        }
    }

    fun requestAuth(title: String, subtitle: String, onSuccess: () -> Unit) {
        if (!deviceAuthAvailable || hostActivity == null) {
            onSuccess()
            return
        }
        if (authInFlight) return
        authInFlight = true
        DeviceAuth.request(
            activity = hostActivity,
            title = title,
            subtitle = subtitle,
            onSuccess = {
                authInFlight = false
                authCancelled = false
                onSuccess()
            },
            onError = {
                authInFlight = false
                authCancelled = true
            },
        )
    }

    fun promptAuth(title: String, subtitle: String, onSuccess: () -> Unit) {
        if (!biometricLock) {
            onSuccess()
            return
        }
        requestAuth(title, subtitle, onSuccess)
    }

    LaunchedEffect(biometricLock, deviceAuthAvailable) {
        if (!biometricLock || !deviceAuthAvailable) {
            unlocked = true
        } else if (!unlocked) {
            authCancelled = false
            promptAuth("Unlock track", "Use your fingerprint or device PIN") { unlocked = true }
        }
    }

    LaunchedEffect(onboardingComplete, unlocked, notificationGranted) {
        if (onboardingComplete && unlocked && notificationGranted) {
            Graph.notifications.enableDefaultsIfUnset()
        }
    }

    DisposableEffect(lifecycleOwner, biometricLock, deviceAuthAvailable) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (biometricLock && deviceAuthAvailable && !authInFlight) {
                        backgroundedAtElapsed = SystemClock.elapsedRealtime()
                    }
                }
                Lifecycle.Event.ON_START -> {
                    if (biometricLock && deviceAuthAvailable && !authInFlight) {
                        if (AppLock.shouldRelock(
                                backgroundedAtElapsed = backgroundedAtElapsed,
                                nowElapsed = SystemClock.elapsedRealtime(),
                            )
                        ) {
                            backgroundedAtElapsed = null
                            authCancelled = false
                            unlocked = false
                        }
                        if (!unlocked && !authCancelled) {
                            promptAuth("Unlock track", "Use your fingerprint or device PIN") { unlocked = true }
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (!onboardingComplete) {
        OnboardingFlow(
            hasPermissions = granted,
            permissionDenied = permissionDeniedOnce,
            hasNotificationPermission = notificationGranted,
            canRequestNotificationPermission = TrackNotifications.canRequestNotificationPermission(context),
            notificationAttempted = notificationAttempted,
            hasNotificationListenerAccess = notificationListenerGranted,
            scanState = scanState,
            biometricAvailable = deviceAuthAvailable,
            onRequestPermissions = { launcher.launch(smsPermissions) },
            onRequestNotificationPermission = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
            onOpenNotificationListenerSettings = { openNotificationListenerSettings(context) },
            onEnablePaymentNotifications = { packages ->
                Graph.paymentNotifications.enableWithPackages(packages)
                TrackNotificationListener.onFeatureEnabled(context)
            },
            onOpenAppSettings = { openAppSettings(context) },
            onStartScan = { Graph.scanner.startScan(it) },
            onSetBiometricLock = { Graph.scanner.setBiometricLock(it) },
            onFinish = {
                Graph.paymentNotifications.markSettingSeen()
                Graph.scanner.markOnboardingComplete()
            },
        )
        return
    }

    LaunchedEffect(pendingNotificationTarget.value, unlocked, onboardingComplete) {
        val target = pendingNotificationTarget.value ?: return@LaunchedEffect
        if (!unlocked || !onboardingComplete) return@LaunchedEffect
        val dao = Graph.db.dao()
        val billAlerts = if (target is NotificationLaunchTarget.Bill) {
            withContext(Dispatchers.IO) {
                dao.allTransactionsOnce().mapNotNull(::homeBillAlertForTransaction)
            }
        } else {
            emptyList()
        }
        val transactionIds = billAlerts.mapNotNullTo(HashSet()) { it.transaction?.id }
        val reminderIds = if (target is NotificationLaunchTarget.Reminder) {
            withContext(Dispatchers.IO) {
                dao.recurringRemindersOnce()
                    .filter { !it.dismissed }
                    .mapTo(HashSet()) { it.id }
            }
        } else {
            emptySet()
        }
        val destination = resolveNotificationTarget(target, transactionIds, reminderIds)
        pendingNotificationTarget.value = null
        when (destination) {
            is NotificationDestination.LedgerRange -> {
                transactionsState.query = ""
                transactionsState.selectedTypeFilter = TxFilter.ALL
                transactionsState.selectedCategory = null
                transactionsState.sort = TransactionSort.NEWEST_FIRST
                transactionsState.searchOpen = false
                transactionsState.focusSearchPending = false
                transactionsState.inspectedTxId = null
                ledgerFilter.selectedAccounts = emptySet()
                ledgerFilter.showAllMonths = false
                ledgerFilter.dateFilter = DateFilter.Custom(
                    destination.startMs,
                    destination.endInclusiveMs,
                )
                reminderFocusId = null
                openScreen(AppScreen.TRANSACTIONS)
            }

            is NotificationDestination.BillDetail -> {
                val alert = billAlerts.first { it.transaction?.id == destination.transactionId }
                reminderFocusId = null
                transactionsState.inspectedTxId = null
                ledgerFilter.selectedMonth = YearMonth.from(
                    Instant.ofEpochMilli(alert.dateMs).atZone(ZoneId.systemDefault()),
                )
                ledgerFilter.showAllMonths = false
                ledgerFilter.dateFilter = DateFilter.None
                ledgerFilter.selectedAccounts = emptySet()
                focusedBillAlert = alert
                openScreen(AppScreen.HOME)
            }

            is NotificationDestination.ReminderFocus -> {
                reminderFocusId = destination.reminderId
                openScreen(AppScreen.REMINDERS)
            }

            is NotificationDestination.RemindersOverview -> {
                reminderFocusId = null
                destination.unavailableMessage?.let { message ->
                    AppMessages.show(message)
                }
                openScreen(AppScreen.REMINDERS)
            }

            NotificationDestination.GmailSettings -> {
                settingsTopic = SettingsTopic.CONNECTIONS
                gmailOpen = true
                openScreen(AppScreen.SETTINGS)
            }

            NotificationDestination.ScanSettings -> {
                settingsTopic = SettingsTopic.SMS
                openScreen(AppScreen.SETTINGS)
            }

            NotificationDestination.UpdatesSettings -> {
                settingsTopic = SettingsTopic.UPDATES
                openScreen(AppScreen.SETTINGS)
            }
        }
    }

    // Split pages poll faster while visible, stay quiet for notifications on screen, and clear what was seen.
    val splitScreenVisible = screen.isSplitScreen() && unlocked && onboardingComplete
    LaunchedEffect(splitScreenVisible) { splitSync.setSplitPageVisible(splitScreenVisible) }
    DisposableEffect(Unit) { onDispose { splitSync.setSplitPageVisible(false) } }
    LaunchedEffect(screen, unlocked, onboardingComplete) {
        if (unlocked && onboardingComplete && screen.isSplitScreen()) splitSync.onSplitPageOpened()
    }
    LaunchedEffect(screen, splitGroupId, unlocked) {
        if (!unlocked) return@LaunchedEffect
        when (screen) {
            AppScreen.SPLIT_GROUP -> splitGroupId?.let { SplitNotifications.clearGroup(context, it) }
            AppScreen.SPLIT_ACTIVITY -> SplitNotifications.clearGroupNotifications(context)
            AppScreen.SPLIT -> SplitNotifications.clearInvites(context)
            else -> Unit
        }
    }

    // An invite link waits for the lock and onboarding, then opens on its join page.
    LaunchedEffect(pendingSplitInvite.value, unlocked, onboardingComplete, initialDataLoaded) {
        val code = pendingSplitInvite.value ?: return@LaunchedEffect
        if (!unlocked || !onboardingComplete || !initialDataLoaded) return@LaunchedEffect
        pendingSplitInvite.value = null
        splitJoinCode = code
        splitJoinAuto = false
        openScreen(AppScreen.SPLIT_JOIN)
    }

    // A Split notification opens its group, or Activity if that group is gone; an invite opens Split home.
    LaunchedEffect(
        pendingSplitNotificationTarget.value,
        unlocked,
        onboardingComplete,
        initialDataLoaded,
        splitSnapshots,
    ) {
        val target = pendingSplitNotificationTarget.value ?: return@LaunchedEffect
        if (!unlocked || !onboardingComplete || !initialDataLoaded) return@LaunchedEffect
        val snapshots = splitSnapshots ?: return@LaunchedEffect
        pendingSplitNotificationTarget.value = null
        when (target) {
            SplitNotificationTarget.Home -> openScreen(AppScreen.SPLIT)
            is SplitNotificationTarget.Group -> {
                if (snapshots.any { it.group.id == target.groupId }) {
                    splitGroupId = target.groupId
                    openScreen(AppScreen.SPLIT_GROUP)
                } else {
                    openScreen(AppScreen.SPLIT_ACTIVITY)
                }
            }
        }
    }

    var sharedSheetText by rememberSaveable { mutableStateOf<String?>(null) }
    var sharedPasteText by rememberSaveable { mutableStateOf<String?>(null) }
    var sharedResultText by rememberSaveable { mutableStateOf<String?>(null) }

    // Hold a share through the lock and onboarding, then route it once the app is usable.
    LaunchedEffect(pendingSharedText.value, unlocked, onboardingComplete) {
        val text = pendingSharedText.value ?: return@LaunchedEffect
        if (!unlocked || !onboardingComplete) return@LaunchedEffect
        pendingSharedText.value = null
        sharedSheetText = null
        sharedPasteText = null
        if (analyzeSharedText(text).outcome == SharedImportOutcome.NOT_TRANSACTION) {
            sharedResultText = text
        } else {
            sharedResultText = null
            sharedSheetText = text
        }
    }

    val addSharedDraft: (ManualTransactionDraft) -> Unit = { draft ->
        scope.launch {
            Graph.ingestor.addManual(draft)
            AppMessages.show("${draft.kind.label} added")
            ledgerFilter.selectedMonth = YearMonth.from(draft.date)
            ledgerFilter.showAllMonths = false
            ledgerFilter.dateFilter = DateFilter.None
            sharedSheetText = null
            sharedPasteText = null
            navigator.open(AppScreen.HOME)
        }
    }

    if (biometricLock && deviceAuthAvailable && !unlocked) {
        TrackLockedScreen(
            launcherIcon = launcherIcon,
            onUnlock = {
                authCancelled = false
                promptAuth("Unlock track", "Use your fingerprint or device PIN") { unlocked = true }
            },
        )
        return
    }

    if (!initialDataLoaded) {
        TrackLoadingSkeleton()
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TrackColors.Background),
    ) {
    BackHandler(enabled = screen != AppScreen.HOME) {
        if (screen == AppScreen.REMINDERS) reminderFocusId = null
        if (screen == AppScreen.SPLIT_ACCOUNT) splitAccountNext = ""
        if (screen == AppScreen.SPLIT_JOIN) {
            splitJoinCode = null
            splitJoinAuto = false
        }
        goBack()
    }
    AnimatedContent(
        targetState = screen,
        transitionSpec = {
            val forward = targetState.ordinal > initialState.ordinal
            (slideInHorizontally(tween(240)) { width -> if (forward) width / 5 else -width / 5 } +
                fadeIn(tween(200)))
                .togetherWith(
                    slideOutHorizontally(tween(200)) { width -> if (forward) -width / 8 else width / 8 },
                )
                .apply { targetContentZIndex = 1f }
        },
        label = "app-screen",
    ) { currentScreen ->
    when (currentScreen) {
        AppScreen.HOME -> HomeScreen(
            hasPermissions = granted,
            permissionDenied = permissionDeniedOnce,
            transactions = transactions,
            reviewRows = reviewRows,
            monthBars = homeMonthBars,
            filterState = homeFilter,
            homeState = homeState,
            learnedCategories = learnedCategories,
            reviewPromptCount = unseenReviewCount,
            scanState = scanState,
            amountsHidden = amountsHidden,
            cardBillingConfigs = cardBillingConfigs,
            ledgerBase = ledgerBase,
            accountProfiles = accountProfiles,
            businessCandidates = rootLedger.businessCandidates,
            businessAccountKeys = businessKeys,
            businessTxnIds = rootLedger.businessTxnIds,
            hasBusinessSetup = businessSetup,
            onSetAccountRole = setAccountRole,
            regularIncomeCandidate = currentIncomeCandidate,
            onAnswerRegularIncome = answerIncomeCandidate,
            passThroughSuggestions = passThroughSuggestions,
            onAnswerPassThrough = applyPassThroughAnswer,
            onUpdateCardBillingConfig = { cardKey, config -> Graph.scanner.setCardBillingConfig(cardKey, config) },
            onToggleAmountsHidden = { Graph.scanner.setAmountsHidden(!amountsHidden) },
            onRequestPermissions = { launcher.launch(smsPermissions) },
            onOpenSettings = {
                settingsTopic = null
                openScreen(AppScreen.SETTINGS)
            },
            showPaymentNotificationsDot = PaymentNotifications.shouldShowNewDot(
                paymentNotificationPrefs.seenSetting,
            ),
            onOpenBusiness = if (businessSetup) {
                { openScreen(AppScreen.BUSINESS) }
            } else {
                null
            },
            onOpenNeedsReview = {
                reviewInitialSender = null
                Graph.scanner.markReviewSeen(latestActionableReviewMs)
                openScreen(AppScreen.NEEDS_REVIEW)
            },
            onOpenNeedsReviewForSender = { sender ->
                reviewInitialSender = sender
                Graph.scanner.markReviewSeen(latestActionableReviewMs)
                openScreen(AppScreen.NEEDS_REVIEW)
            },
            onOpenAppSettings = { openAppSettings(context) },
            onDismissScanStatus = { Graph.scanner.dismissStatus() },
            onOpenInsights = {
                ledgerFilter.selectedMonth = homeFilter.selectedMonth
                ledgerFilter.showAllMonths = false
                ledgerFilter.dateFilter = DateFilter.None
                ledgerFilter.selectedAccounts = homeFilter.selectedAccounts
                openScreen(AppScreen.INSIGHTS)
            },
            onOpenTransactions = {
                ledgerFilter.selectedMonth = homeFilter.selectedMonth
                ledgerFilter.showAllMonths = false
                ledgerFilter.dateFilter = DateFilter.None
                ledgerFilter.selectedAccounts = homeFilter.selectedAccounts
                transactionsState.query = ""
                transactionsState.selectedTypeFilter = TxFilter.ALL
                transactionsState.selectedCategory = null
                transactionsState.sort = TransactionSort.NEWEST_FIRST
                transactionsState.searchOpen = false
                transactionsState.focusSearchPending = false
                transactionsState.resetRenderLimit()
                openScreen(AppScreen.TRANSACTIONS)
            },
            onOpenTransactionsSearch = {
                ledgerFilter.selectedMonth = homeFilter.selectedMonth
                ledgerFilter.showAllMonths = false
                ledgerFilter.dateFilter = DateFilter.None
                ledgerFilter.selectedAccounts = homeFilter.selectedAccounts
                transactionsState.query = ""
                transactionsState.selectedTypeFilter = TxFilter.ALL
                transactionsState.selectedCategory = null
                transactionsState.sort = TransactionSort.NEWEST_FIRST
                transactionsState.searchOpen = true
                transactionsState.focusSearchPending = true
                transactionsState.resetRenderLimit()
                openScreen(AppScreen.TRANSACTIONS)
            },
            onOpenTransactionsWithFilter = { filter ->
                ledgerFilter.selectedMonth = homeFilter.selectedMonth
                ledgerFilter.showAllMonths = false
                ledgerFilter.dateFilter = DateFilter.None
                ledgerFilter.selectedAccounts = homeFilter.selectedAccounts
                transactionsState.query = ""
                transactionsState.selectedTypeFilter = filter
                transactionsState.selectedCategory = null
                transactionsState.sort = TransactionSort.NEWEST_FIRST
                transactionsState.searchOpen = false
                transactionsState.focusSearchPending = false
                transactionsState.resetRenderLimit()
                openScreen(AppScreen.TRANSACTIONS)
            },
            onOpenCardCycleInTransactions = { cardOption, window ->
                ledgerFilter.selectedMonth = homeFilter.selectedMonth
                ledgerFilter.showAllMonths = false
                ledgerFilter.selectedAccounts = if (cardOption != null) setOf(cardOption) else emptySet()
                ledgerFilter.dateFilter = DateFilter.Custom(window.startMs, window.endInclusiveMs)
                transactionsState.query = ""
                transactionsState.selectedTypeFilter = TxFilter.ALL
                transactionsState.selectedCategory = null
                transactionsState.sort = TransactionSort.NEWEST_FIRST
                transactionsState.searchOpen = false
                transactionsState.focusSearchPending = false
                transactionsState.resetRenderLimit()
                openScreen(AppScreen.TRANSACTIONS)
            },
            onOpenTransaction = { tx -> openTransactionDetail(tx.id) },
            onOpenReminders = {
                reminderFocusId = null
                openScreen(AppScreen.REMINDERS)
            },
            focusedBillAlert = focusedBillAlert,
            onFocusedBillAlertConsumed = { focusedBillAlert = null },
            onAddManualTransaction = { draft ->
                Graph.ingestor.addManual(draft)
                AppMessages.show("${draft.kind.label} added")
                transactionsState.query = ""
                transactionsState.selectedTypeFilter = TxFilter.ALL
                transactionsState.selectedCategory = null
                transactionsState.sort = TransactionSort.NEWEST_FIRST
            },
            splitSnapshots = splitSnapshots.orEmpty(),
            splitInvites = splitInvites,
            onOpenSplit = if (splitSnapshots != null) {
                { openScreen(AppScreen.SPLIT) }
            } else {
                null
            },
            splitExcludedTransactionIds = splitExcludedTxIds,
        )

        AppScreen.TRANSACTIONS -> TransactionsScreen(
            hasPermissions = granted,
            permissionDenied = permissionDeniedOnce,
            transactions = transactions,
            monthBars = ledgerMonthBars,
            filterState = ledgerFilter,
            transactionsState = transactionsState,
            learnedCategories = learnedCategories,
            reviewPromptCount = unseenReviewCount,
            scanState = scanState,
            amountsHidden = amountsHidden,
            cardBillingConfigs = cardBillingConfigs,
            ledgerBase = ledgerBase,
            onUpdateCardBillingConfig = { cardKey, config -> Graph.scanner.setCardBillingConfig(cardKey, config) },
            onToggleAmountsHidden = { Graph.scanner.setAmountsHidden(!amountsHidden) },
            onRequestPermissions = { launcher.launch(smsPermissions) },
            onOpenNeedsReview = {
                Graph.scanner.markReviewSeen(latestActionableReviewMs)
                openScreen(AppScreen.NEEDS_REVIEW)
            },
            onOpenAppSettings = { openAppSettings(context) },
            onDismissScanStatus = { Graph.scanner.dismissStatus() },
            onToggleIncomeBatch = { ids, isIncome -> Graph.db.dao().setIncomeFlagBatch(ids, isIncome) },
            onToggleExcludeFromExpenseBatch = { ids, excluded ->
                Graph.db.dao().setExcludeFromExpenseBatch(ids, excluded)
            },
            onSetCategoryBatch = { ids, category ->
                Graph.db.dao().setCategoryBatch(
                    ids,
                    category.takeIf { it != Categories.UNCATEGORIZED },
                )
            },
            onLearnMerchantBehavior = { merchantKey, category, income, excludeExpense ->
                Graph.db.dao().learnMerchantBehavior(merchantKey, category, income, excludeExpense)
            },
            onUnlinkPair = { ids -> Graph.db.dao().unlinkAndLock(ids) },
            onDonateTransaction = { tx ->
                donationRequests = listOf(
                    DonationRequest(
                        sender = tx.sender,
                        body = tx.body,
                        payee = tx.pos,
                        transactionId = tx.id,
                    ),
                )
            },
            onAddManualTransaction = { draft ->
                Graph.ingestor.addManual(draft)
                AppMessages.show("${draft.kind.label} added")
            },
            onUpdateManualTransaction = { id, draft ->
                Graph.ingestor.updateManual(id, draft)
                AppMessages.show("Transaction updated")
            },
            onDeleteManualTransaction = { id ->
                Graph.db.dao().deleteManualTransaction(id)
                Graph.ingestor.reconcileLinks()
                AppMessages.show("Transaction deleted")
            },
            onUpdateTransactionNote = { id, note ->
                Graph.db.dao().updateTransactionNote(id, note)
            },
            businessAccountKeys = businessKeys,
            businessTxnIds = rootLedger.businessTxnIds,
            hasBusinessSetup = businessSetup,
            incomeSources = incomeSourceRows,
            regularIncomeCandidates = rootLedger.regularIncomeCandidates,
            onApplyIncomeSourceLabel = applyIncomeSourceAnswer,
            passThroughSuggestions = passThroughSuggestions,
            onAnswerPassThrough = applyPassThroughAnswer,
            onUndoPassThrough = undoPassThrough,
            splitLinks = splitLinks,
            splitDetailCopies = splitDetailCopies,
            onSplitTransaction = if (splitSnapshots != null) openSplitForTransaction else null,
            onOpenSplitLink = if (splitSnapshots != null) openSplitLink else null,
            onBack = goBack,
        )

        AppScreen.INSIGHTS -> InsightsScreen(
            transactions = transactions,
            monthBars = ledgerMonthBars,
            filterState = ledgerFilter,
            amountsHidden = amountsHidden,
            onToggleAmountsHidden = { Graph.scanner.setAmountsHidden(!amountsHidden) },
            cardBillingConfigs = cardBillingConfigs,
            ledgerBase = ledgerBase,
            businessAccountKeys = businessKeys,
            onUpdateCardBillingConfig = { cardKey, config ->
                Graph.scanner.setCardBillingConfig(cardKey, config)
            },
            onOpenCategory = { category ->
                transactionsState.query = ""
                transactionsState.selectedTypeFilter = TxFilter.ALL
                transactionsState.selectedCategory = category
                transactionsState.sort = TransactionSort.NEWEST_FIRST
                transactionsState.searchOpen = false
                transactionsState.focusSearchPending = false
                openScreen(AppScreen.TRANSACTIONS)
            },
            onBack = goBack,
            splitExcludedTransactionIds = splitExcludedTxIds,
        )

        AppScreen.BUSINESS -> BusinessScreen(
            transactions = transactions,
            businessAccountKeys = businessKeys,
            filterState = businessFilter,
            selectedAccount = businessSelectedAccount,
            onSelectAccount = { account -> businessAccountKey = encodeAccountKey(account) },
            amountsHidden = amountsHidden,
            onToggleAmountsHidden = { Graph.scanner.setAmountsHidden(!amountsHidden) },
            onBack = goBack,
            onOpenTransaction = { id -> openTransactionDetail(id) },
            excludedTransactionIds = splitExcludedTxIds,
        )

        AppScreen.SETTINGS -> {
            LaunchedEffect(splitAccount) {
                if (splitAccount == null && settingsTopic == SettingsTopic.SPLIT_ACCOUNT) settingsTopic = null
            }
            val otaManifest by Graph.ota.manifest.collectAsState()
            SettingsScreen(
                topic = settingsTopic,
                onOpenTopic = { settingsTopic = it },
                gmailOpen = gmailOpen,
                onGmailOpenChange = { value -> gmailOpen = value },
                updateVersion = otaManifest?.takeIf { it.hasAppUpdate(BuildConfig.VERSION_CODE) }?.versionName,
                hasPermissions = granted,
                scanState = scanState,
                backupState = backupState,
                onDismissBackupStatus = { BackupManager.dismissStatus() },
                transactionCount = transactions.size,
                needsReviewCount = actionableReviewCount,
                themePalette = themePalette,
                onSelectTheme = { Graph.scanner.setThemePalette(it) },
                accent = accent,
                onSelectAccent = { Graph.scanner.setAccent(it) },
                launcherIcon = launcherIcon,
                onSelectLauncherIcon = { Graph.scanner.setLauncherIcon(it) },
                biometricLock = biometricLock,
                biometricAvailable = deviceAuthAvailable,
                bankAccounts = bankSettings,
                showBusinessAccounts = businessSetup ||
                    accountProfiles.isNotEmpty() ||
                    rootLedger.businessCandidates.isNotEmpty(),
                onSetAccountRole = setAccountRole,
                splitAccount = splitAccount,
                onSplitSignedOut = { settingsTopic = null },
                paymentNotificationsEnabled = paymentNotificationPrefs.enabled,
                paymentNotificationPackages = paymentNotificationPrefs.packages,
                showPaymentNotificationsDot = PaymentNotifications.shouldShowNewDot(
                    paymentNotificationPrefs.seenSetting,
                ),
                hasNotificationListenerAccess = notificationListenerGranted,
                onSetPaymentNotificationsEnabled = { enabled ->
                    Graph.paymentNotifications.setEnabled(enabled)
                    if (enabled) TrackNotificationListener.onFeatureEnabled(context)
                },
                onSetPaymentNotificationPackage = { packageName, selected ->
                    Graph.paymentNotifications.setPackageSelected(packageName, selected)
                    if (selected) TrackNotificationListener.catchUpIfConnected()
                },
                onMarkPaymentNotificationsSettingSeen = { Graph.paymentNotifications.markSettingSeen() },
                onOpenNotificationListenerSettings = { openNotificationListenerSettings(context) },
                showRegularIncome = incomeSourceRows.isNotEmpty() ||
                    rootLedger.regularIncomeCandidates.isNotEmpty(),
                incomeSources = incomeSourceRows,
                onApplyIncomeSourceLabel = applyIncomeSourceAnswer,
                onRemoveIncomeSource = { payerKey ->
                    scope.launch { Graph.ingestor.removeIncomeSource(payerKey) }
                },
                onSetBiometricLock = { enabled ->
                    if (enabled) {
                        requestAuth(
                            title = "Enable app lock",
                            subtitle = "Confirm it's you to turn on the lock",
                        ) {
                            unlocked = true
                            Graph.scanner.setBiometricLock(true)
                        }
                    } else {
                        Graph.scanner.setBiometricLock(false)
                        unlocked = true
                    }
                },
                onBack = goBack,
                onExportBackup = { exportLauncher.launch(BackupManager.suggestedFileName()) },
                onRestoreBackup = { importLauncher.launch(arrayOf("*/*")) },
                onOpenNeedsReview = {
                    reviewInitialSender = null
                    Graph.scanner.markReviewSeen(latestActionableReviewMs)
                    openScreen(AppScreen.NEEDS_REVIEW)
                },
                onRequestPermissions = { launcher.launch(smsPermissions) },
                onOpenAppSettings = { openAppSettings(context) },
                onStartScan = { Graph.scanner.startScan(it) },
                onDismissScanStatus = { Graph.scanner.dismissStatus() },
                onOpenReminders = {
                    reminderFocusId = null
                    openScreen(AppScreen.REMINDERS)
                },
            )
        }

        AppScreen.REMINDERS -> {
            RemindersScreen(
                preferences = notifPrefs,
                detectedPayments = detectedRecurring,
                reminders = recurringReminders,
                highlightReminderId = reminderFocusId,
                onBack = {
                    reminderFocusId = null
                    goBack()
                },
                onSetDailyEnabled = { Graph.notifications.setDailyEnabled(it) },
                onSetWeeklyEnabled = { Graph.notifications.setWeeklyEnabled(it) },
                onSetRemindersEnabled = { Graph.notifications.setRemindersEnabled(it) },
                onAddDetectedReminder = { item ->
                    Graph.db.dao().upsertRecurringReminder(
                        RecurringReminderEntity(
                            merchantKey = item.merchantKey,
                            title = item.title,
                            amountPaise = item.typicalAmountPaise,
                            cadence = item.cadence.name,
                            nextDueMs = item.nextDueMs,
                            remindDaysBefore = 1,
                            enabled = true,
                            dismissed = false,
                            source = "detected",
                            category = item.category,
                        ),
                    )
                    AppMessages.show("Reminder added for ${item.title}")
                },
                onDismissDetectedPayment = { item ->
                    Graph.db.dao().upsertRecurringReminder(
                        RecurringReminderEntity(
                            merchantKey = item.merchantKey,
                            title = item.title,
                            amountPaise = item.typicalAmountPaise,
                            cadence = item.cadence.name,
                            nextDueMs = item.nextDueMs,
                            remindDaysBefore = 1,
                            enabled = false,
                            dismissed = true,
                            source = "detected",
                            category = item.category,
                        ),
                    )
                },
                onAddManualReminder = { entity ->
                    Graph.db.dao().upsertRecurringReminder(entity)
                    AppMessages.show("Reminder saved")
                },
                onToggleReminderEnabled = { id, enabled ->
                    Graph.db.dao().setRecurringReminderEnabled(id, enabled)
                },
                onDeleteReminder = { id ->
                    Graph.db.dao().deleteRecurringReminder(id)
                },
                onOpenAppSettings = { openAppSettings(context) },
            )
        }

        AppScreen.SPLIT -> {
            val splitSignedIn = splitAccount != null
            SplitHomeScreen(
                snapshots = splitSnapshots.orEmpty(),
                onBack = goBack,
                onOpenGroup = { groupId ->
                    splitGroupId = groupId
                    openScreen(AppScreen.SPLIT_GROUP)
                },
                onOpenPerson = { name ->
                    val places = splitPeople(splitSnapshots.orEmpty())
                        .firstOrNull { splitPersonKey(it.name) == splitPersonKey(name) }
                        ?.places.orEmpty()
                    val only = places.singleOrNull()?.takeIf { it.isDirect }
                    if (only != null) {
                        splitGroupId = only.groupId
                        openScreen(AppScreen.SPLIT_GROUP)
                    } else {
                        splitPersonName = name
                        openScreen(AppScreen.SPLIT_PERSON)
                    }
                },
                onCreateGroup = { openScreen(AppScreen.SPLIT_NEW_GROUP) },
                onAddExpense = { openSplitExpense(null, null) },
                showOldSettled = splitShowOldSettled,
                onShowOldSettledChange = { splitShowOldSettled = it },
                showSignInAgain = splitSyncState == SplitSyncState.SignedOut && splitHasSharedGroups,
                showSetupCard = splitSetupCardVisible(splitSignedIn, splitSetupDismissed, splitHasSharedGroups),
                showReturningSignIn = splitReturningSignInVisible(
                    signedIn = splitSignedIn,
                    dismissed = splitSetupDismissed,
                    hasGroups = splitSnapshots.orEmpty().isNotEmpty(),
                ),
                onSignIn = {
                    splitAccountNext = "signin"
                    openScreen(AppScreen.SPLIT_ACCOUNT)
                },
                onSignInForInvite = { inviteId ->
                    splitPhoneInviteResume = inviteId
                    splitAccountNext = "signin"
                    openScreen(AppScreen.SPLIT_ACCOUNT)
                },
                autoAcceptInviteId = splitPhoneInviteResume,
                onAutoAcceptConsumed = { splitPhoneInviteResume = null },
                onSetUp = {
                    splitAccountNext = "setup"
                    openScreen(AppScreen.SPLIT_ACCOUNT)
                },
                onDismissSetup = { Graph.scanner.dismissSplitSetup() },
                hasActivity = splitActivityCount > 0,
                onOpenActivity = { openScreen(AppScreen.SPLIT_ACTIVITY) },
                invites = splitInvites,
            )
        }

        AppScreen.SPLIT_ACTIVITY -> SplitActivityScreen(
            onBack = goBack,
            onOpen = { groupId, personName ->
                if (personName != null) {
                    val places = splitPeople(splitSnapshots.orEmpty())
                        .firstOrNull { splitPersonKey(it.name) == splitPersonKey(personName) }
                        ?.places.orEmpty()
                    val only = places.singleOrNull()?.takeIf { it.isDirect }
                    when {
                        only != null -> {
                            splitGroupId = only.groupId
                            openScreen(AppScreen.SPLIT_GROUP)
                        }
                        places.isNotEmpty() -> {
                            splitPersonName = personName
                            openScreen(AppScreen.SPLIT_PERSON)
                        }
                        else -> {
                            splitGroupId = groupId
                            openScreen(AppScreen.SPLIT_GROUP)
                        }
                    }
                } else {
                    splitGroupId = groupId
                    openScreen(AppScreen.SPLIT_GROUP)
                }
            },
        )

        AppScreen.SPLIT_ACCOUNT -> SplitAccountScreen(
            startInLogin = splitAccountNext == "signin",
            onBack = {
                splitAccountNext = ""
                splitInviteResume = null
                splitInviteResumeGroupId = null
                splitPhoneInviteResume = null
                navigator.goBack()
            },
            onDone = {
                val next = splitAccountNext
                splitAccountNext = ""
                when (next) {
                    "share", "copy", "stop" -> {
                        splitInviteResume = next
                        splitInviteResumeGroupId = splitGroupId
                        navigator.goBack()
                    }

                    "send_pending" -> {
                        splitInviteResume = "send_pending"
                        navigator.goBack()
                        openScreen(AppScreen.SPLIT_EDIT_GROUP)
                    }

                    "send_pending_expense" -> {
                        val groupId = splitInviteResumeGroupId
                        splitInviteResume = null
                        splitInviteResumeGroupId = null
                        navigator.goBack()
                        if (groupId != null) {
                            scope.launch {
                                val outcomes = splitSync.sendPendingInvites(groupId)
                                splitExpenseInviteNotice = splitPendingInviteSummary(outcomes)
                            }
                        }
                    }

                    "join" -> {
                        splitJoinAuto = true
                        navigator.goBack()
                    }

                    else -> navigator.goBack()
                }
            },
        )

        AppScreen.SPLIT_JOIN -> {
            val code = splitJoinCode
            if (code == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(TrackColors.Background),
                )
            } else {
                SplitJoinScreen(
                    code = code,
                    onBack = {
                        splitJoinCode = null
                        splitJoinAuto = false
                        navigator.goBack()
                    },
                    onJoined = { groupId ->
                        splitJoinCode = null
                        splitJoinAuto = false
                        splitGroupId = groupId
                        navigator.replace(AppScreen.SPLIT_GROUP)
                    },
                    onNeedAccount = {
                        splitAccountNext = "join"
                        openScreen(AppScreen.SPLIT_ACCOUNT)
                    },
                    autoJoin = splitJoinAuto,
                    onAutoJoinConsumed = { splitJoinAuto = false },
                )
            }
        }

        AppScreen.SPLIT_PERSON -> {
            val person = remember(splitSnapshots, splitPersonName) {
                splitPeople(splitSnapshots.orEmpty())
                    .firstOrNull { splitPersonKey(it.name) == splitPersonKey(splitPersonName) }
            }
            if (person != null) {
                SplitPersonScreen(
                    person = person,
                    onBack = goBack,
                    onOpenPlace = { groupId ->
                        splitGroupId = groupId
                        openScreen(AppScreen.SPLIT_GROUP)
                    },
                    onAddExpense = {
                        scope.launch {
                            val result = Graph.splitStore.directGroup(person.name, splitMeName(null))
                            if (result is SplitResult.Ok) openSplitExpense(result.value.id, null)
                        }
                    },
                    snapshots = splitSnapshots.orEmpty(),
                )
            } else {
                SplitMissingPage(
                    message = "This person is no longer in your groups.",
                    onBack = goBack,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        AppScreen.SPLIT_NEW_GROUP -> NewGroupScreen(
            onBack = goBack,
            onCreated = { groupId, hasPendingInvites ->
                splitGroupId = groupId
                navigator.replace(AppScreen.SPLIT_GROUP)
                if (hasPendingInvites) {
                    splitInviteResumeGroupId = groupId
                    if (splitAccount == null) {
                        splitAccountNext = "send_pending"
                        openScreen(AppScreen.SPLIT_ACCOUNT)
                    } else {
                        splitInviteResume = "send_pending"
                        openScreen(AppScreen.SPLIT_EDIT_GROUP)
                    }
                }
            },
        )

        AppScreen.SPLIT_GROUP -> {
            val groupId = splitGroupId
            if (groupId == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(TrackColors.Background),
                )
            } else {
                SplitGroupScreen(
                    groupId = groupId,
                    onBack = goBack,
                    onEditGroup = { openScreen(AppScreen.SPLIT_EDIT_GROUP) },
                    onAddExpense = { openSplitExpense(it, null) },
                    onOpenBalances = { openScreen(AppScreen.SPLIT_SETTLE) },
                    onOpenExpense = { openSplitExpense(groupId, it) },
                )
            }
        }

        AppScreen.SPLIT_EDIT_GROUP -> {
            val snapshot = splitSnapshots?.firstOrNull { it.group.id == splitGroupId }
            if (snapshot != null) {
                EditGroupScreen(
                    snapshot = snapshot,
                    onBack = goBack,
                    // Past the group page as well, since that group is gone.
                    onDeleted = {
                        goBack()
                        goBack()
                    },
                    resumeInviteAction = splitInviteResume.takeIf { splitInviteResumeGroupId == snapshot.group.id },
                    onResumeInviteActionConsumed = {
                        splitInviteResume = null
                        splitInviteResumeGroupId = null
                    },
                    onNeedAccount = { action ->
                        splitInviteResumeGroupId = snapshot.group.id
                        splitAccountNext = action
                        openScreen(AppScreen.SPLIT_ACCOUNT)
                    },
                )
            } else {
                SplitMissingPage(
                    message = "This group is no longer available.",
                    onBack = goBack,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        AppScreen.SPLIT_SETTLE -> {
            val snapshot = splitSnapshots?.firstOrNull { it.group.id == splitGroupId }
            if (snapshot != null) {
                SettleUpFlow(
                    snapshot = snapshot,
                    onClose = goBack,
                )
            } else {
                SplitMissingPage(
                    message = "This group is no longer available.",
                    onBack = goBack,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        AppScreen.SPLIT_EXPENSE -> {
            val groups = splitSnapshots
            if (groups != null) {
                val payment = splitExpenseTxId?.let { id -> transactions.firstOrNull { it.id == id } }
                val start = remember(splitExpenseGroupId, splitExpenseId, splitExpenseTxId) {
                    val group = groups.firstOrNull { it.group.id == splitExpenseGroupId }
                    val record = group?.expenses?.firstOrNull { it.expense.id == splitExpenseId }
                    when {
                        group != null && record != null ->
                            addExpenseDraftOf(record, addExpenseMembers(group, record))
                        payment != null -> addExpenseDraftOf(payment)
                        else -> AddExpenseDraft(dateMs = System.currentTimeMillis(), groupId = splitExpenseGroupId)
                    }
                }
                val transactionDirection = remember(splitExpenseTxId) {
                    payment?.let { tx ->
                        if (isMoneyInForSplit(tx)) SplitMoneyDirection.MONEY_IN else SplitMoneyDirection.MONEY_OUT
                    }
                }
                AddExpenseFlow(
                    start = start,
                    groups = groups,
                    onClose = {
                        splitExpenseInviteNotice = null
                        goBack()
                    },
                    onSaved = { savedGroupId ->
                        val returnToCaller = splitExpenseGroupId != null || splitExpenseTxId != null
                        splitExpenseInviteNotice = null
                        splitGroupId = savedGroupId
                        if (returnToCaller) goBack() else navigator.replace(AppScreen.SPLIT_GROUP)
                    },
                    inviteNotice = splitExpenseInviteNotice,
                    onNeedAccount = { groupId ->
                        splitExpenseGroupId = groupId
                        splitInviteResumeGroupId = groupId
                        splitAccountNext = "send_pending_expense"
                        openScreen(AppScreen.SPLIT_ACCOUNT)
                    },
                    transactionDirection = transactionDirection,
                )
            }
        }

        AppScreen.SPLIT_REPAYMENT -> {
            if (splitSnapshots == null) {
                TrackLoadingSkeleton()
            } else {
                val paymentId = splitRepaymentPaymentId
                if (paymentId != null) {
                    ExistingRepaymentFlow(
                        paymentId = paymentId,
                        groups = splitSnapshots.orEmpty(),
                        onClose = {
                            splitRepaymentPaymentId = null
                            goBack()
                        },
                    )
                } else {
                    SplitMissingPage(
                        message = "This payment is no longer available.",
                        onBack = {
                            splitRepaymentPaymentId = null
                            goBack()
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        AppScreen.NEEDS_REVIEW -> {
            NeedsReviewScreen(
                items = needsReview,
                ignored = ignoredReview,
                scanState = scanState,
                initialSender = reviewInitialSender,
                onBack = {
                    reviewInitialSender = null
                    goBack()
                },
                onResolveToTransaction = { reviewId, tx ->
                    Graph.ingestor.resolveReview(reviewId, tx)
                    Graph.ingestor.reconcileLinks()
                },
                onDismissItem = { reviewId -> Graph.db.dao().dismissReview(reviewId, "user") },
                onDismissBySender = { sender -> Graph.db.dao().dismissReviewBySender(sender, "sender") },
                onRestoreItem = { reviewId -> Graph.db.dao().restoreReview(reviewId) },
                onScan = { senders ->
                    Graph.scanner.startScan(
                        if (senders == null) ScanWindow.AllTime else ScanWindow.Senders(senders),
                    )
                },
                onTidyReview = {
                    Graph.ingestor.dismissNonTransactions()
                },
                onDonateReview = { items ->
                    donationRequests = items.map { item ->
                        DonationRequest(
                            sender = item.sender,
                            body = item.body,
                            payee = runCatching { TextTransactionParser.parse(item.body)?.payee }.getOrNull(),
                            reviewId = item.id,
                        )
                    }
                },
                regularIncomeCandidate = currentIncomeCandidate,
                amountsHidden = amountsHidden,
                onAnswerRegularIncome = { label ->
                    currentIncomeCandidate?.let { answerIncomeCandidate(it, label) }
                },
                passThroughSuggestion = passThroughSuggestions.firstOrNull(),
                transactionsById = transactionsById,
                onAnswerPassThrough = applyPassThroughAnswer,
            )
        }
    }
    }

    if (donationRequests.isNotEmpty()) {
        val requests = donationRequests
        DonationScreen(
            requests = requests,
            onBack = { donationRequests = emptyList() },
            onShared = {
                scope.launch {
                    for (request in requests) {
                        request.reviewId?.let { Graph.db.dao().markReviewDonated(it) }
                        request.transactionId?.let { Graph.db.dao().markTransactionDonated(it) }
                    }
                }
            },
        )
    }

    sharedResultText?.let { text ->
        SharedTextResultSheet(
            text = text,
            onAddManually = {
                sharedResultText = null
                sharedPasteText = text
            },
            onClose = { sharedResultText = null },
        )
    }

    sharedSheetText?.let { text ->
        val analysis = remember(text) { analyzeSharedText(text) }
        val sharedAccountOptions = remember(transactions) {
            buildAccountFilterOptions(transactions)
        }
        ManualTransactionSheet(
            shareImport = analysis,
            accountOptions = sharedAccountOptions,
            learnedCategories = learnedCategories,
            onFindDuplicates = { draft -> findManualDuplicates(draft, transactions) },
            onDismiss = { sharedSheetText = null },
            onSave = addSharedDraft,
        )
    }

    sharedPasteText?.let { text ->
        val sharedAccountOptions = remember(transactions) {
            buildAccountFilterOptions(transactions)
        }
        ManualTransactionSheet(
            initialPasteText = text,
            accountOptions = sharedAccountOptions,
            learnedCategories = learnedCategories,
            onFindDuplicates = { draft -> findManualDuplicates(draft, transactions) },
            onDismiss = { sharedPasteText = null },
            onSave = addSharedDraft,
        )
    }
    }
}
