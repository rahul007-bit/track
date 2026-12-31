package app.track.app.ui.split

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import app.track.app.Graph
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitInviteNotice
import app.track.app.SplitMemberEntity
import app.track.app.SplitPaymentDraft
import app.track.app.SplitPendingPhoneStore
import app.track.app.SplitResult
import app.track.app.SplitStore
import app.track.app.SplitStoreError
import app.track.app.SplitSync
import app.track.app.splitPendingInviteSummary
import app.track.app.ui.ControlShape
import app.track.app.ui.drawHandDrawnUnderline
import app.track.app.ui.formatInrPaise
import app.track.app.ui.formatPaiseForInput
import app.track.app.ui.rememberUnderlineIndicatorState
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackIcons
import app.track.app.ui.TrackTextButton
import app.track.app.ui.UnderlineTab
import app.track.core.split.SplitMethod
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private enum class SplitFlowOrigin {
    EDIT_LOAN,
    EDIT_EXPENSE,
    NEW_IN_GROUP,
    NEW_FROM_TRANSACTION,
    NEW_FROM_HOME,
}

/** In reading order: a later page slides in from the right, going back slides it away again. */
private enum class AddExpensePage {
    SPLIT,
    KIND,
    FORM,
    WHO,
    WHO_PAID,
    SEVERAL_PAID,
    HOW,
    LOAN,
    GROUP_PERSON,
    PAYMENT_MATCH,
    PAYMENT_TARGET,
    PAYMENT_LOADING,
    PAYMENT_FORM,
}

private const val PageSlideMillis = 220
internal val SplitPageInset = 24.dp
private const val GroupPersonFromSplit = "split"
private const val GroupPersonFromLoan = "loan"

internal fun splitPageSlide(forward: Boolean): ContentTransform {
    val direction = if (forward) 1 else -1
    return (slideInHorizontally(tween(PageSlideMillis)) { direction * it / 5 } + fadeIn(tween(PageSlideMillis)))
        .togetherWith(
            slideOutHorizontally(tween(PageSlideMillis)) { -direction * it / 5 } +
                fadeOut(tween(PageSlideMillis / 2)),
        )
}

/**
 * Adding or editing one expense, loan or repayment. With a bank payment or from Split home it
 * opens on the Split page; editing a record or adding inside a known group skips it.
 */
@Composable
internal fun AddExpenseFlow(
    start: AddExpenseDraft,
    groups: List<SplitGroupSnapshot>,
    onClose: () -> Unit,
    onSaved: (groupId: String) -> Unit,
    modifier: Modifier = Modifier,
    meName: String? = null,
    store: SplitStore = Graph.splitStore,
    sync: SplitSync = Graph.splitSync,
    pendingPhones: SplitPendingPhoneStore = Graph.splitPendingPhones,
    onNeedAccount: (String) -> Unit = {},
    inviteNotice: SplitInviteNotice? = null,
    transactionDirection: SplitMoneyDirection? = null,
) {
    val scope = rememberCoroutineScope()
    val account by sync.account.collectAsState()
    val startGroup = remember(groups, start.groupId) { groups.firstOrNull { it.group.id == start.groupId } }
    val startRecord = remember(startGroup, start.expenseId) {
        start.expenseId?.let { id -> startGroup?.expenses?.firstOrNull { it.expense.id == id } }
    }
    val initialOrigin = remember(startGroup, startRecord, start) {
        when {
            startRecord != null && startGroup != null && loanDraftOf(startRecord, startGroup) != null ->
                SplitFlowOrigin.EDIT_LOAN
            startRecord != null || start.expenseId != null -> SplitFlowOrigin.EDIT_EXPENSE
            start.groupId != null -> SplitFlowOrigin.NEW_IN_GROUP
            start.transactionId != null -> SplitFlowOrigin.NEW_FROM_TRANSACTION
            else -> SplitFlowOrigin.NEW_FROM_HOME
        }
    }
    val originName = rememberSaveable { mutableStateOf(initialOrigin.name) }
    val origin = remember(originName.value) {
        SplitFlowOrigin.entries.firstOrNull { it.name == originName.value } ?: SplitFlowOrigin.NEW_FROM_HOME
    }
    val firstPage = when (origin) {
        SplitFlowOrigin.EDIT_LOAN -> AddExpensePage.LOAN
        SplitFlowOrigin.EDIT_EXPENSE -> AddExpensePage.FORM
        SplitFlowOrigin.NEW_IN_GROUP -> AddExpensePage.KIND
        SplitFlowOrigin.NEW_FROM_TRANSACTION, SplitFlowOrigin.NEW_FROM_HOME -> AddExpensePage.SPLIT
    }
    var page by rememberSaveable { mutableStateOf(firstPage) }
    val fromSplitStart = origin == SplitFlowOrigin.NEW_FROM_TRANSACTION || origin == SplitFlowOrigin.NEW_FROM_HOME
    val transactionFlow = origin == SplitFlowOrigin.NEW_FROM_TRANSACTION
    val homeFlow = origin == SplitFlowOrigin.NEW_FROM_HOME
    val initialLoanDraft = remember(startGroup, startRecord, start) {
        val recordLoan = if (startGroup != null && startRecord != null) {
            loanDraftOf(startRecord, startGroup)
        } else {
            null
        }
        recordLoan ?: LoanDraft(
            dateMs = start.dateMs,
            groupId = start.groupId,
            kind = SplitLoanKind.LENT,
            amountText = start.amountText,
            note = "",
            transactionId = start.transactionId,
            expenseId = start.expenseId,
        )
    }
    var draft by rememberSaveable(stateSaver = AddExpenseDraftSaver) { mutableStateOf(start) }
    var loanDraft by rememberSaveable(stateSaver = LoanDraftSaver) { mutableStateOf(initialLoanDraft) }
    val directionName = rememberSaveable { mutableStateOf(transactionDirection?.name.orEmpty()) }
    val direction = remember(directionName.value) {
        SplitMoneyDirection.entries.firstOrNull { it.name == directionName.value }
    }
    val activeDirection = direction ?: SplitMoneyDirection.MONEY_OUT
    val friendPaysMe = direction == SplitMoneyDirection.MONEY_IN
    val initialChoice = remember {
        when {
            transactionFlow && direction != null -> splitDefaultAction(direction, groups)
            homeFlow -> splitHomeDefaultAction()
            else -> SplitAction.SHARED
        }
    }
    var choiceName by rememberSaveable { mutableStateOf(initialChoice.name) }
    val choice = remember(choiceName) {
        SplitAction.entries.firstOrNull { it.name == choiceName } ?: SplitAction.SHARED
    }
    val splitChoices = remember(transactionFlow, homeFlow, activeDirection) {
        when {
            transactionFlow -> splitActionChoices(activeDirection)
            homeFlow -> splitHomeChoices()
            else -> emptyList()
        }
    }
    val sourcePayee = rememberSaveable { mutableStateOf(if (transactionFlow) start.title else "") }
    val sourceAmountPaise = rememberSaveable { mutableLongStateOf(if (transactionFlow) start.amountPaise else 0L) }
    val sourceDateMs = rememberSaveable { mutableLongStateOf(if (transactionFlow) start.dateMs else 0L) }
    val sourceTransactionId = rememberSaveable {
        mutableLongStateOf(if (transactionFlow) start.transactionId ?: -1L else -1L)
    }
    var pickState by rememberSaveable(stateSaver = SplitPickStateSaver) { mutableStateOf(SplitPickState()) }
    var saving by remember { mutableStateOf(false) }
    var saveMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var madeGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var pickFailed by rememberSaveable { mutableStateOf(false) }
    var localInviteNotice by rememberSaveable(stateSaver = SplitInviteNoticeSaver) {
        mutableStateOf<SplitInviteNotice?>(null)
    }
    val shownInviteNotice = inviteNotice ?: localInviteNotice
    var selectedGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var groupPersonOrigin by rememberSaveable { mutableStateOf(GroupPersonFromSplit) }
    var repayPersonName by rememberSaveable { mutableStateOf("") }
    var repayPersonPhone by rememberSaveable { mutableStateOf("") }
    var repayPickedGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var repayPickedMemberId by rememberSaveable { mutableStateOf<String?>(null) }
    var repayGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var repayMemberId by rememberSaveable { mutableStateOf<String?>(null) }
    var repayAmountText by rememberSaveable { mutableStateOf(formatPaiseForInput(sourceAmountPaise.value)) }
    var repayDateMs by rememberSaveable { mutableLongStateOf(sourceDateMs.value) }
    var repaySaving by remember { mutableStateOf(false) }
    var repayFailed by rememberSaveable { mutableStateOf(false) }
    var repayLinking by remember { mutableStateOf(false) }
    var repayLinkFailed by rememberSaveable { mutableStateOf(false) }
    var selectedSnapshot by remember { mutableStateOf<SplitGroupSnapshot?>(null) }

    val group = groups.firstOrNull { it.group.id == draft.groupId }
    val members = remember(group, draft.expenseId) {
        group?.let { g -> addExpenseMembers(g, g.expenses.firstOrNull { it.expense.id == draft.expenseId }) }.orEmpty()
    }
    val loanGroup = groups.firstOrNull { it.group.id == loanDraft.groupId }
    val loanMembers = remember(loanGroup, loanDraft.expenseId) {
        loanGroup?.let { g ->
            addExpenseMembers(g, g.expenses.firstOrNull { it.expense.id == loanDraft.expenseId })
        }.orEmpty()
    }
    val selectedGroup = selectedGroupId?.let { id -> groups.firstOrNull { it.group.id == id } }
    val selectedGroupPeople = remember(selectedGroup) {
        selectedGroup?.activeMembers?.filter { !it.isMe }.orEmpty()
    }
    val matches = remember(groups, repayPersonName, friendPaysMe, sourceAmountPaise.value, sourceDateMs.value) {
        if (repayPersonName.isBlank()) {
            emptyList()
        } else {
            splitPaymentMatchesForPerson(
                snapshots = groups,
                personName = repayPersonName,
                friendPaysMe = friendPaysMe,
                amountPaise = sourceAmountPaise.value,
                bankDateMs = sourceDateMs.value,
            )
        }
    }
    val targetChoices = remember(groups, repayPersonName, friendPaysMe) {
        if (repayPersonName.isBlank()) {
            emptyList()
        } else {
            splitRepaymentTargetChoices(groups, repayPersonName, friendPaysMe)
        }
    }
    val targetSnapshot = groups.firstOrNull { it.group.id == repayGroupId } ?: selectedSnapshot
    val targetSummary = remember(targetSnapshot, repayMemberId, repayPersonName, friendPaysMe, repayAmountText) {
        val snapshot = targetSnapshot
        val member = repayMemberId
        if (snapshot == null || member == null) {
            null
        } else {
            splitRepaymentTargetSummary(
                snapshot = snapshot,
                memberId = member,
                personName = repayPersonName,
                friendPaysMe = friendPaysMe,
                amountPaise = parseRupeeInput(repayAmountText),
            )
        }
    }

    /** Picking people makes their group right away; without a saved expense it would be left over empty. */
    fun discardMadeGroup(then: () -> Unit) {
        val id = madeGroupId
        madeGroupId = null
        if (id == null) {
            then()
        } else {
            scope.launch {
                store.deleteGroup(id)
                pendingPhones.removeGroup(id)
                then()
            }
        }
    }

    fun trackMadeGroup(groupId: String, made: Boolean) {
        val previous = madeGroupId
        madeGroupId = when {
            made -> groupId
            previous == groupId -> previous
            else -> null
        }
        if (previous != null && previous != groupId) {
            scope.launch {
                store.deleteGroup(previous)
                pendingPhones.removeGroup(previous)
            }
        }
    }

    fun openForm(groupId: String, made: Boolean) {
        trackMadeGroup(groupId, made)
        draft = draft.withGroup(groupId)
        page = AddExpensePage.FORM
    }

    suspend fun finishPickedGroup(groupId: String, picked: List<SplitPersonWithPhone>) {
        val pendingCount = storePendingPhonesForGroup(store, pendingPhones, groupId, picked)
        if (pendingCount > 0) {
            if (account == null) {
                onNeedAccount(groupId)
            } else {
                val outcomes = sync.sendPendingInvites(groupId)
                localInviteNotice = splitPendingInviteSummary(outcomes)
            }
        }
    }

    fun updatePickState(next: SplitPickState, typedName: String? = pickState.typedPickName) {
        val keptTyped = typedName?.takeIf { typed ->
            next.picked.any { splitPersonKey(it) == splitPersonKey(typed) }
        }
        pickState = next.copy(typedPickName = keptTyped)
    }

    fun pickPeople(picked: List<SplitPersonWithPhone>) {
        if (picking) return
        val names = picked.map { it.name.trim() }.filter { it.isNotEmpty() }.sortedBy { it.lowercase() }
        if (names.isEmpty()) return
        val existing = if (names.size > 1) splitAutoGroupFor(groups, names) else null
        if (existing != null) {
            openForm(existing, made = false)
            return
        }
        picking = true
        pickFailed = false
        scope.launch {
            val owner = splitMeName(meName)
            val result = if (names.size == 1) {
                store.directGroup(names.single(), owner)
            } else {
                store.createGroup(splitAutoGroupName(names), owner, names)
            }
            when (result) {
                is SplitResult.Ok -> {
                    picking = false
                    val groupId = result.value.id
                    val made = groups.none { it.group.id == groupId }
                    openForm(groupId, made = made)
                    finishPickedGroup(groupId, picked)
                }
                is SplitResult.Failed -> {
                    picking = false
                    pickFailed = true
                }
            }
        }
    }

    fun chooseLoan(kind: SplitLoanKind) {
        val latestLoanGroup = groups.firstOrNull { it.group.id == loanDraft.groupId }
        val others = latestLoanGroup?.activeMembers?.filter { !it.isMe }.orEmpty()
        loanDraft = loanDraft.copy(
            kind = kind,
            groupId = loanDraft.groupId ?: start.groupId,
            personId = loanDraft.personId ?: others.singleOrNull()?.id,
            fixedLenderId = null,
            fixedBorrowerId = null,
        )
        page = AddExpensePage.LOAN
    }

    fun createLoanForPerson(person: SplitPersonWithPhone) {
        if (picking) return
        val kind = if (choice == SplitAction.LENT) SplitLoanKind.LENT else SplitLoanKind.BORROWED
        val name = person.name.trim()
        if (name.isEmpty()) return
        picking = true
        pickFailed = false
        scope.launch {
            val owner = splitMeName(meName)
            when (val result = store.directGroup(name, owner)) {
                is SplitResult.Ok -> {
                    val groupId = result.value.id
                    val made = groups.none { it.group.id == groupId }
                    val snapshot = runCatching { store.observeGroup(groupId).first() }.getOrNull()
                    val memberId = snapshot?.activeMembers
                        ?.firstOrNull { !it.isMe && splitPersonKey(it.name) == splitPersonKey(name) }
                        ?.id
                    picking = false
                    if (page != AddExpensePage.SPLIT) {
                        if (made) {
                            store.deleteGroup(groupId)
                            pendingPhones.removeGroup(groupId)
                        }
                        return@launch
                    }
                    if (memberId == null) {
                        pickFailed = true
                        return@launch
                    }
                    trackMadeGroup(groupId, made)
                    loanDraft = loanDraft.copy(
                        kind = kind,
                        groupId = groupId,
                        personId = memberId,
                        fixedLenderId = null,
                        fixedBorrowerId = null,
                    )
                    page = AddExpensePage.LOAN
                    finishPickedGroup(groupId, listOf(person))
                }
                is SplitResult.Failed -> {
                    picking = false
                    pickFailed = true
                }
            }
        }
    }

    fun createDirectGroupForPayment(name: String, phone: String) {
        if (picking) return
        picking = true
        pickFailed = false
        scope.launch {
            val owner = splitMeName(meName)
            when (val result = store.directGroup(name, owner)) {
                is SplitResult.Ok -> {
                    val groupId = result.value.id
                    val made = groups.none { it.group.id == groupId }
                    val snapshot = runCatching { store.observeGroup(groupId).first() }.getOrNull()
                    val memberId = snapshot?.activeMembers
                        ?.firstOrNull { !it.isMe && splitPersonKey(it.name) == splitPersonKey(name) }
                        ?.id
                    if (page != AddExpensePage.PAYMENT_LOADING) {
                        if (made) {
                            store.deleteGroup(groupId)
                            pendingPhones.removeGroup(groupId)
                        }
                        picking = false
                        return@launch
                    }
                    if (memberId == null) {
                        picking = false
                        pickFailed = true
                        page = AddExpensePage.SPLIT
                        return@launch
                    }
                    val previous = madeGroupId
                    madeGroupId = when {
                        made -> groupId
                        previous == groupId -> previous
                        else -> null
                    }
                    if (previous != null && previous != groupId) {
                        store.deleteGroup(previous)
                        pendingPhones.removeGroup(previous)
                    }
                    picking = false
                    repayGroupId = groupId
                    repayMemberId = memberId
                    selectedSnapshot = snapshot
                    repayFailed = false
                    page = AddExpensePage.PAYMENT_FORM
                    val picked = listOf(SplitPersonWithPhone(name, phone))
                    val pendingCount = storePendingPhonesForGroup(store, pendingPhones, groupId, picked)
                    if (pendingCount > 0 && account != null) {
                        sync.sendPendingInvites(groupId)
                    }
                }
                is SplitResult.Failed -> {
                    picking = false
                    pickFailed = true
                    if (page == AddExpensePage.PAYMENT_LOADING) page = AddExpensePage.SPLIT
                }
            }
        }
    }

    fun advancePaidBackAfterMatches(
        name: String = repayPersonName,
        phone: String = repayPersonPhone,
        pickedGroupId: String? = repayPickedGroupId,
        pickedMemberId: String? = repayPickedMemberId,
    ) {
        if (pickedGroupId != null && pickedMemberId != null) {
            repayGroupId = pickedGroupId
            repayMemberId = pickedMemberId
            selectedSnapshot = groups.firstOrNull { it.group.id == pickedGroupId } ?: selectedSnapshot
            repayFailed = false
            page = AddExpensePage.PAYMENT_FORM
            return
        }
        when (val plan = planRepaymentTarget(groups, name, friendPaysMe)) {
            is RepaymentTargetPlan.Use -> {
                repayGroupId = plan.target.groupId
                repayMemberId = plan.target.memberId
                selectedSnapshot = groups.firstOrNull { it.group.id == plan.target.groupId }
                repayFailed = false
                page = AddExpensePage.PAYMENT_FORM
            }
            is RepaymentTargetPlan.Choose -> {
                repayGroupId = null
                repayMemberId = null
                page = AddExpensePage.PAYMENT_TARGET
            }
            RepaymentTargetPlan.Direct -> {
                page = AddExpensePage.PAYMENT_LOADING
                createDirectGroupForPayment(name, phone)
            }
        }
    }

    fun beginPaidBack(name: String, phone: String, pickedGroupId: String?, pickedMemberId: String?) {
        val trimmed = name.trim()
        repayPersonName = trimmed
        repayPersonPhone = phone
        repayPickedGroupId = pickedGroupId
        repayPickedMemberId = pickedMemberId
        repayGroupId = null
        repayMemberId = null
        repayAmountText = formatPaiseForInput(sourceAmountPaise.value)
        repayDateMs = sourceDateMs.value
        repayFailed = false
        repayLinkFailed = false
        repaySaving = false
        repayLinking = false
        selectedSnapshot = pickedGroupId?.let { id -> groups.firstOrNull { it.group.id == id } }
        val found = splitPaymentMatchesForPerson(
            snapshots = groups,
            personName = trimmed,
            friendPaysMe = friendPaysMe,
            amountPaise = sourceAmountPaise.value,
            bankDateMs = sourceDateMs.value,
        )
        if (found.isNotEmpty()) {
            page = AddExpensePage.PAYMENT_MATCH
        } else {
            advancePaidBackAfterMatches(trimmed, phone, pickedGroupId, pickedMemberId)
        }
    }

    fun continueWithGroupMember(snapshot: SplitGroupSnapshot, member: SplitMemberEntity) {
        val name = member.name.trim()
        val keepTyped = pickState.typedPickName?.takeIf { splitPersonKey(it) == splitPersonKey(name) }
        updatePickState(pickState.copy(picked = listOf(name)), keepTyped)
        trackMadeGroup(snapshot.group.id, made = false)
        when (choice) {
            SplitAction.PAID_BACK -> beginPaidBack(name, "", snapshot.group.id, member.id)
            SplitAction.LENT, SplitAction.BORROWED -> {
                val kind = if (choice == SplitAction.LENT) SplitLoanKind.LENT else SplitLoanKind.BORROWED
                loanDraft = loanDraft.copy(
                    kind = kind,
                    groupId = snapshot.group.id,
                    personId = member.id,
                    fixedLenderId = null,
                    fixedBorrowerId = null,
                )
                pickFailed = false
                page = AddExpensePage.LOAN
            }
            SplitAction.SHARED -> Unit
        }
    }

    fun pickSinglePerson(person: SplitPersonWithPhone) {
        if (picking) return
        val keepTyped = pickState.typedPickName?.takeIf { splitPersonKey(it) == splitPersonKey(person.name) }
        updatePickState(pickState.copy(picked = listOf(person.name)), keepTyped)
        when (choice) {
            SplitAction.PAID_BACK -> beginPaidBack(person.name, person.phoneNational, null, null)
            SplitAction.LENT, SplitAction.BORROWED -> createLoanForPerson(person)
            SplitAction.SHARED -> Unit
        }
    }

    fun pickGroup(snapshot: SplitGroupSnapshot) {
        if (picking) return
        if (choice == SplitAction.SHARED) {
            openForm(snapshot.group.id, made = false)
            return
        }
        when (val resolution = resolveSplitGroupPick(snapshot)) {
            is SplitGroupPickResolution.Member -> continueWithGroupMember(snapshot, resolution.member)
            is SplitGroupPickResolution.Choose, SplitGroupPickResolution.None -> {
                selectedGroupId = snapshot.group.id
                groupPersonOrigin = GroupPersonFromSplit
                page = AddExpensePage.GROUP_PERSON
            }
        }
    }

    fun toggleSharedPerson(name: String) {
        if (picking) return
        val key = splitPersonKey(name)
        val existing = pickState.picked.firstOrNull { splitPersonKey(it) == key }
        val picked = if (existing != null) {
            pickState.picked.filterNot { splitPersonKey(it) == key }
        } else {
            pickState.picked + name
        }
        updatePickState(pickState.copy(picked = picked))
        pickFailed = false
    }

    fun changeChoice(next: SplitAction) {
        if (next == choice || picking) return
        choiceName = next.name
        val valid = splitValidPicked(pickState.picked, groups, pickState.added)
        val validKeys = valid.map(::splitPersonKey).toSet()
        val typed = pickState.typedPickName?.takeIf { splitPersonKey(it) in validKeys }
        pickState = pickState.copy(picked = valid, typedPickName = typed)
        pickFailed = false
        saveMessage = null
    }

    fun continuePressed() {
        if (picking) return
        val picked = splitPickedPeople(pickState.picked, groups, pickState.added)
        if (picked.isEmpty()) return
        if (choice == SplitAction.SHARED) {
            pickPeople(picked)
        } else {
            pickSinglePerson(picked.last())
        }
    }

    fun returnToSplitFromPayment() {
        val reset = {
            repayPersonName = ""
            repayPersonPhone = ""
            repayPickedGroupId = null
            repayPickedMemberId = null
            repayGroupId = null
            repayMemberId = null
            repayFailed = false
            repayLinkFailed = false
            repaySaving = false
            repayLinking = false
            selectedSnapshot = null
            selectedGroupId = null
            pickFailed = false
            page = AddExpensePage.SPLIT
        }
        discardMadeGroup(reset)
    }

    fun back() {
        when (page) {
            AddExpensePage.SPLIT -> discardMadeGroup(onClose)
            AddExpensePage.KIND -> onClose()
            AddExpensePage.FORM -> {
                if (fromSplitStart) {
                    discardMadeGroup { page = AddExpensePage.SPLIT }
                } else {
                    discardMadeGroup(onClose)
                }
            }
            AddExpensePage.WHO, AddExpensePage.WHO_PAID, AddExpensePage.HOW -> page = AddExpensePage.FORM
            AddExpensePage.SEVERAL_PAID -> page = AddExpensePage.WHO_PAID
            AddExpensePage.LOAN -> {
                when {
                    origin == SplitFlowOrigin.EDIT_LOAN -> discardMadeGroup(onClose)
                    fromSplitStart -> discardMadeGroup {
                        loanDraft = loanDraft.copy(
                            groupId = null,
                            personId = null,
                            fixedLenderId = null,
                            fixedBorrowerId = null,
                        )
                        page = AddExpensePage.SPLIT
                    }
                    origin == SplitFlowOrigin.NEW_IN_GROUP -> discardMadeGroup {
                        loanDraft = loanDraft.copy(groupId = start.groupId, personId = null)
                        page = AddExpensePage.KIND
                    }
                    else -> discardMadeGroup(onClose)
                }
            }
            AddExpensePage.GROUP_PERSON -> {
                if (groupPersonOrigin == GroupPersonFromLoan) {
                    page = AddExpensePage.LOAN
                } else {
                    selectedGroupId = null
                    page = AddExpensePage.SPLIT
                }
            }
            AddExpensePage.PAYMENT_MATCH,
            AddExpensePage.PAYMENT_TARGET,
            AddExpensePage.PAYMENT_LOADING,
            AddExpensePage.PAYMENT_FORM,
            -> returnToSplitFromPayment()
        }
    }

    fun save() {
        if (page == AddExpensePage.LOAN) {
            val storeDraft = loanDraft.toStoreDraft(loanMembers) ?: return
            if (saving) return
            saving = true
            saveMessage = null
            scope.launch {
                when (val result = store.saveExpense(storeDraft)) {
                    is SplitResult.Ok -> {
                        madeGroupId = null
                        onSaved(result.value.groupId)
                    }
                    is SplitResult.Failed -> {
                        saving = false
                        saveMessage = when (result.error) {
                            SplitStoreError.ExpenseNotFound -> "This loan was deleted."
                            SplitStoreError.GroupNotFound -> "This group is no longer available."
                            else -> "That didn't work. Try again."
                        }
                    }
                }
            }
            return
        }
        val storeDraft = draft.toStoreDraft(members) ?: return
        if (saving) return
        saving = true
        saveMessage = null
        scope.launch {
            // An expense belongs to one group, so moving it means saving it there and removing the old one.
            val movedFrom = storeDraft.id?.takeIf { storeDraft.groupId != start.groupId }
            when (val result = store.saveExpense(if (movedFrom != null) storeDraft.copy(id = null) else storeDraft)) {
                is SplitResult.Ok -> {
                    if (movedFrom != null) store.deleteExpense(movedFrom)
                    madeGroupId = null
                    onSaved(result.value.groupId)
                }
                is SplitResult.Failed -> {
                    saving = false
                    saveMessage = when (result.error) {
                        SplitStoreError.ExpenseNotFound -> "This expense was deleted."
                        SplitStoreError.GroupNotFound -> "This group is no longer available."
                        else -> "That didn't work. Try again."
                    }
                }
            }
        }
    }

    fun savePayment() {
        val group = repayGroupId ?: return
        val person = repayMemberId ?: return
        val amount = parseRupeeInput(repayAmountText)
        if (amount <= 0L || repaySaving) return
        val txId = sourceTransactionId.value.takeIf { it >= 0L } ?: return
        repaySaving = true
        repayFailed = false
        scope.launch {
            val snapshot = store.observeGroup(group).first()
            val meId = snapshot?.members?.firstOrNull { it.isMe }?.id
            if (meId == null) {
                repaySaving = false
                repayFailed = true
                return@launch
            }
            val draft = SplitPaymentDraft(
                groupId = group,
                fromId = if (friendPaysMe) person else meId,
                toId = if (friendPaysMe) meId else person,
                amountPaise = amount,
                dateMs = repayDateMs,
                transactionId = txId,
            )
            when (store.recordPayment(draft)) {
                is SplitResult.Ok -> {
                    madeGroupId = null
                    onSaved(group)
                }
                is SplitResult.Failed -> {
                    repaySaving = false
                    repayFailed = true
                }
            }
        }
    }

    fun linkExistingPayment(match: SplitPaymentMatch) {
        if (repayLinking) return
        val txId = sourceTransactionId.value.takeIf { it >= 0L } ?: return
        repayLinking = true
        repayLinkFailed = false
        scope.launch {
            when (store.linkPaymentTransactionId(match.payment.id, txId)) {
                is SplitResult.Ok -> {
                    madeGroupId = null
                    onSaved(match.groupId)
                }
                is SplitResult.Failed -> {
                    repayLinking = false
                    repayLinkFailed = true
                }
            }
        }
    }

    fun delete() {
        val id = if (page == AddExpensePage.LOAN) loanDraft.expenseId else draft.expenseId
        id ?: return
        if (saving) return
        saving = true
        saveMessage = null
        scope.launch {
            when (val result = store.deleteExpense(id)) {
                is SplitResult.Ok -> onClose()
                is SplitResult.Failed -> {
                    saving = false
                    saveMessage = when (result.error) {
                        SplitStoreError.ExpenseNotFound ->
                            if (page == AddExpensePage.LOAN) "This loan was deleted." else "This expense was deleted."
                        else -> "That didn't work. Try again."
                    }
                }
            }
        }
    }

    LaunchedEffect(page, matches) {
        if (page == AddExpensePage.PAYMENT_MATCH && matches.isEmpty()) {
            advancePaidBackAfterMatches()
        }
    }
    LaunchedEffect(page, targetChoices) {
        if (page == AddExpensePage.PAYMENT_TARGET && targetChoices.size <= 1) {
            advancePaidBackAfterMatches()
        }
    }

    BackHandler(onBack = { back() })
    AnimatedContent(
        targetState = page,
        transitionSpec = {
            splitPageSlide(forward = targetState.ordinal > initialState.ordinal)
        },
        label = "add-expense-page",
        modifier = modifier
            .fillMaxSize()
            .background(TrackColors.Background),
    ) { shown ->
        when (shown) {
            AddExpensePage.SPLIT -> SplitActionPage(
                choice = choice,
                choices = splitChoices,
                direction = activeDirection,
                topLine = if (transactionFlow) {
                    splitActionTopLine(sourceAmountPaise.value, sourcePayee.value, sourceDateMs.value)
                } else {
                    null
                },
                snapshots = groups,
                meName = splitMeName(meName),
                pickState = pickState,
                onPickStateChange = { next ->
                    val keptTyped = next.typedPickName?.takeIf { typed ->
                        next.picked.any { splitPersonKey(it) == splitPersonKey(typed) }
                    }
                    pickState = next.copy(typedPickName = keptTyped)
                    pickFailed = false
                },
                busy = picking,
                failed = pickFailed,
                onBack = { back() },
                onChoice = { changeChoice(it) },
                onPickGroup = { pickGroup(it) },
                onToggleSharedPerson = { toggleSharedPerson(it) },
                onPickSinglePerson = { pickSinglePerson(it) },
                onContinue = { continuePressed() },
                ownPhoneE164 = account?.phone,
            )

            AddExpensePage.KIND -> AddKindPage(
                onBack = { back() },
                onShared = { page = AddExpensePage.FORM },
                onLent = { chooseLoan(SplitLoanKind.LENT) },
                onBorrowed = { chooseLoan(SplitLoanKind.BORROWED) },
            )

            AddExpensePage.WHO -> WhoPage(
                snapshots = groups,
                selectedId = draft.groupId,
                meName = splitMeName(meName),
                busy = picking,
                failed = pickFailed,
                onBack = { back() },
                onPickGroup = { openForm(it, made = false) },
                onPickPeople = { picked -> pickPeople(picked) },
                ownPhoneE164 = account?.phone,
            )

            AddExpensePage.LOAN -> LoanPage(
                draft = loanDraft,
                groupName = loanGroup?.group?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "this group",
                members = loanMembers,
                saving = saving,
                saveMessage = saveMessage,
                notice = shownInviteNotice,
                onBack = { back() },
                onDraft = { loanDraft = it },
                onPickPerson = {
                    val groupId = loanDraft.groupId
                    if (groupId != null) {
                        selectedGroupId = groupId
                        groupPersonOrigin = GroupPersonFromLoan
                        page = AddExpensePage.GROUP_PERSON
                    } else {
                        page = if (fromSplitStart) AddExpensePage.SPLIT else AddExpensePage.KIND
                    }
                },
                onSave = { save() },
                onDelete = { delete() },
            )

            AddExpensePage.GROUP_PERSON -> {
                val snapshot = selectedGroup
                if (snapshot != null) {
                    val title = if (groupPersonOrigin == GroupPersonFromLoan && snapshot.isDirect) {
                        "Who is this with?"
                    } else {
                        splitGroupMemberPrompt(snapshot.group.name)
                    }
                    val selectedId = if (groupPersonOrigin == GroupPersonFromLoan) {
                        loanDraft.personId
                    } else {
                        pickState.picked.firstOrNull()?.let { picked ->
                            snapshot.activeMembers
                                .firstOrNull { splitPersonKey(it.name) == splitPersonKey(picked) }
                                ?.id
                        }
                    }
                    GroupPersonPage(
                        people = selectedGroupPeople,
                        selectedId = selectedId,
                        onBack = { back() },
                        onPick = { memberId ->
                            val member = snapshot.activeMembers.firstOrNull { it.id == memberId }
                            if (member != null) {
                                if (groupPersonOrigin == GroupPersonFromLoan) {
                                    pickState = pickState.copy(picked = listOf(member.name.trim()))
                                    loanDraft = loanDraft.copy(
                                        personId = memberId,
                                        fixedLenderId = null,
                                        fixedBorrowerId = null,
                                    )
                                    page = AddExpensePage.LOAN
                                } else {
                                    continueWithGroupMember(snapshot, member)
                                }
                            }
                        },
                        title = title,
                    )
                } else {
                    SplitMissingPage(
                        message = "This group is no longer available.",
                        onBack = { back() },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            AddExpensePage.FORM -> FormPage(
                draft = draft,
                groupName = group?.group?.name.orEmpty(),
                groupMissing = draft.groupId != null && group == null,
                members = members,
                saving = saving,
                saveMessage = saveMessage,
                notice = shownInviteNotice,
                onBack = { back() },
                onDraft = { draft = it },
                onOpen = { page = it },
                onSave = { save() },
                onDelete = { delete() },
            )

            AddExpensePage.WHO_PAID -> WhoPaidPage(
                draft = draft,
                members = members,
                onBack = { back() },
                onPick = { id ->
                    draft = draft.copy(payerId = id, payerAmounts = emptyMap())
                    page = AddExpensePage.FORM
                },
                onSeveral = {
                    if (draft.payerAmounts.isEmpty()) {
                        val current = draft.payers(members).keys.firstOrNull()
                        if (current != null) {
                            draft = draft.copy(payerAmounts = mapOf(current to draft.amountText))
                        }
                    }
                    page = AddExpensePage.SEVERAL_PAID
                },
            )

            AddExpensePage.SEVERAL_PAID -> SeveralPaidPage(
                draft = draft,
                members = members,
                onBack = { back() },
                onDraft = { draft = it },
                onDone = { page = AddExpensePage.FORM },
            )

            AddExpensePage.HOW -> HowPage(
                draft = draft,
                members = members,
                onBack = { back() },
                onDraft = { draft = it },
                onDone = { page = AddExpensePage.FORM },
            )

            AddExpensePage.PAYMENT_LOADING -> SplitFormScaffold(title = "Repayment", onBack = { back() }) {}

            AddExpensePage.PAYMENT_MATCH -> {
                if (matches.isEmpty()) {
                    SplitFormScaffold(title = "Repayment", onBack = { back() }) {}
                } else {
                    RepaymentMatchPage(
                        matches = matches,
                        personName = repayPersonName,
                        linking = repayLinking,
                        linkFailed = repayLinkFailed,
                        onBack = { back() },
                        onLink = { linkExistingPayment(it) },
                        onAnother = {
                            repayLinkFailed = false
                            advancePaidBackAfterMatches()
                        },
                    )
                }
            }

            AddExpensePage.PAYMENT_TARGET -> {
                if (targetChoices.size <= 1) {
                    SplitFormScaffold(title = "Repayment", onBack = { back() }) {}
                } else {
                    RepaymentTargetChoicePage(
                        choices = targetChoices,
                        onBack = { back() },
                        onPick = { target ->
                            repayGroupId = target.groupId
                            repayMemberId = target.memberId
                            selectedSnapshot = groups.firstOrNull { it.group.id == target.groupId }
                            repayFailed = false
                            page = AddExpensePage.PAYMENT_FORM
                        },
                    )
                }
            }

            AddExpensePage.PAYMENT_FORM -> RepaymentPage(
                sentence = if (friendPaysMe) "$repayPersonName paid you" else "You paid $repayPersonName",
                targetSummary = targetSummary,
                amountText = repayAmountText,
                dateMs = repayDateMs,
                saving = repaySaving,
                failed = repayFailed,
                onAmount = { repayAmountText = it },
                onDate = { repayDateMs = it },
                onBack = { back() },
                onSave = { savePayment() },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormPage(
    draft: AddExpenseDraft,
    groupName: String,
    groupMissing: Boolean,
    members: List<SplitMemberEntity>,
    saving: Boolean,
    saveMessage: String?,
    notice: SplitInviteNotice?,
    onBack: () -> Unit,
    onDraft: (AddExpenseDraft) -> Unit,
    onOpen: (AddExpensePage) -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    val titleFocus = remember { FocusRequester() }
    val amountFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        when {
            draft.title.isBlank() -> titleFocus.requestFocus()
            draft.amountText.isBlank() -> amountFocus.requestFocus()
        }
    }

    SplitFormScaffold(
        title = if (draft.expenseId == null) "Add expense" else "Edit expense",
        onBack = onBack,
        actions = {
            if (draft.expenseId != null) {
                TrackTextButton(onClick = { confirmDelete = true }, enabled = !saving) {
                    Text("Delete")
                }
            }
        },
        notice = notice?.let { value ->
            {
                Text(
                    text = value.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (value.isError) TrackColors.ErrorRed else TrackColors.TextSecondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = SplitPageInset, vertical = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        },
        bottom = {
            val message = saveMessage ?: if (groupMissing && !saving) {
                "This group is no longer available."
            } else {
                null
            }
            if (message != null) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.ErrorRed,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            SplitPrimaryButton(
                text = "Save",
                enabled = !saving && !groupMissing && draft.canSave(members),
                onClick = onSave,
            )
        },
    ) {
        Column(modifier = Modifier.padding(horizontal = SplitPageInset)) {
            SplitSentenceDateRow(
                phrase = {
                    SentenceText("With")
                    Box(modifier = Modifier.padding(horizontal = 8.dp)) {
                        SentenceWord(
                            text = groupName,
                            onClick = { onOpen(AddExpensePage.WHO) },
                            actionLabel = "Change who it is with",
                        )
                    }
                },
                date = {
                    DateButton(
                        label = addExpenseDateLabel(draft.dateMs),
                        onClick = {
                            focusManager.clearFocus()
                            showDatePicker = true
                        },
                    )
                },
            )

            Spacer(Modifier.height(16.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SplitBadge(icon = splitIconForCategory(splitCategoryIconForTitle(draft.title)))
                LineField(
                    value = draft.title,
                    onValueChange = { onDraft(draft.copy(title = it)) },
                    label = "Title",
                    textStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(onNext = { amountFocus.requestFocus() }),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(titleFocus),
                )
            }

            Spacer(Modifier.height(16.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "₹",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TrackColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(36.dp),
                )
                LineField(
                    value = draft.amountText,
                    onValueChange = { onDraft(draft.copy(amountText = cleanRupeeInput(it))) },
                    label = "0",
                    spokenLabel = "Amount in rupees",
                    textStyle = splitAmountFieldStyle(draft.amountText),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(amountFocus),
                )
            }

            Spacer(Modifier.height(16.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                SentenceText("Paid by")
                SentenceWord(
                    text = addExpensePayerWord(draft, members),
                    onClick = { onOpen(AddExpensePage.WHO_PAID) },
                    actionLabel = "Change who paid",
                )
                SentenceText("and split")
                SentenceWord(
                    text = addExpenseMethodWord(draft.method),
                    onClick = { onOpen(AddExpensePage.HOW) },
                    actionLabel = "Change how it is split",
                )
            }
            ResultLine(line = addExpenseResultLine(draft, members), modifier = Modifier.padding(top = 8.dp))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this expense?") },
            text = { Text("This changes everyone's balance in $groupName.") },
            confirmButton = {
                TrackTextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) {
                    Text("Delete", color = TrackColors.ErrorRed)
                }
            },
            dismissButton = {
                TrackTextButton(onClick = { confirmDelete = false }) {
                    Text("Keep")
                }
            },
            containerColor = TrackColors.Surface,
        )
    }

    if (showDatePicker) {
        ExpenseDatePicker(
            dateMs = draft.dateMs,
            onDismiss = { showDatePicker = false },
            onPick = {
                showDatePicker = false
                onDraft(draft.copy(dateMs = it))
            },
        )
    }
}

@Composable
private fun WhoPaidPage(
    draft: AddExpenseDraft,
    members: List<SplitMemberEntity>,
    onBack: () -> Unit,
    onPick: (String) -> Unit,
    onSeveral: () -> Unit,
) {
    val several = draft.payerAmounts.isNotEmpty()
    val payer = draft.payers(members).keys.singleOrNull().takeIf { !several }
    SplitFormScaffold(title = "Who paid?", onBack = onBack) {
        members.forEach { member ->
            PersonRow(
                name = addExpensePersonName(member),
                modifier = Modifier.selectable(
                    selected = member.id == payer,
                    role = Role.RadioButton,
                    onClick = { onPick(member.id) },
                ),
            ) {
                if (member.id == payer) SelectedTick()
            }
        }
        ActionRow(text = "More than one person", onClick = onSeveral) {
            if (several) SelectedTick()
        }
    }
}

@Composable
private fun SeveralPaidPage(
    draft: AddExpenseDraft,
    members: List<SplitMemberEntity>,
    onBack: () -> Unit,
    onDraft: (AddExpenseDraft) -> Unit,
    onDone: () -> Unit,
) {
    val problem = addExpensePayerProblem(draft, members)
    SplitFormScaffold(
        title = "Who paid what?",
        onBack = onBack,
        bottom = {
            FooterLine(
                when {
                    draft.amountPaise <= 0L -> null
                    problem != null -> AddExpenseLine(problem, needsFixing = true)
                    else -> AddExpenseLine("Adds up to ${formatInrPaise(draft.amountPaise)}")
                },
            )
            SplitPrimaryButton(text = "Done", onClick = onDone)
        },
    ) {
        members.forEach { member ->
            PersonRow(name = addExpensePersonName(member)) {
                RowAmountField(
                    value = draft.payerAmounts[member.id].orEmpty(),
                    spokenLabel = "${addExpensePersonName(member)} paid, in rupees",
                    onValueChange = { onDraft(draft.copy(payerAmounts = draft.payerAmounts + (member.id to it))) },
                )
            }
        }
    }
}

@Composable
private fun HowPage(
    draft: AddExpenseDraft,
    members: List<SplitMemberEntity>,
    onBack: () -> Unit,
    onDraft: (AddExpenseDraft) -> Unit,
    onDone: () -> Unit,
) {
    val shares = draft.shares(members)
    SplitFormScaffold(
        title = "How to split",
        onBack = onBack,
        bottom = {
            FooterLine(addExpenseSplitLine(draft, members))
            SplitPrimaryButton(text = "Done", onClick = onDone)
        },
    ) {
        MethodTabs(selected = draft.method, onSelect = { onDraft(draft.copy(method = it)) })
        Spacer(Modifier.height(8.dp))
        members.forEach { member ->
            val name = addExpensePersonName(member)
            when (draft.method) {
                SplitMethod.EQUAL -> {
                    val included = member.id !in draft.leftOut
                    PersonRow(
                        name = name,
                        quiet = !included,
                        modifier = Modifier.toggleable(value = included, role = Role.Checkbox) { checked ->
                            onDraft(
                                draft.copy(
                                    leftOut = if (checked) draft.leftOut - member.id else draft.leftOut + member.id,
                                ),
                            )
                        },
                    ) {
                        shares[member.id]?.let { RowAmount(formatInrPaise(it)) }
                        Checkbox(
                            checked = included,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(
                                checkedColor = TrackColors.Accent,
                                checkmarkColor = TrackColors.OnAccent,
                                uncheckedColor = TrackColors.TextSecondary,
                            ),
                            modifier = Modifier.padding(start = 16.dp),
                        )
                    }
                }

                SplitMethod.EXACT -> PersonRow(name = name) {
                    RowAmountField(
                        value = draft.exactTexts[member.id].orEmpty(),
                        spokenLabel = "$name's share, in rupees",
                        onValueChange = { onDraft(draft.copy(exactTexts = draft.exactTexts + (member.id to it))) },
                    )
                }

                SplitMethod.SHARES -> PersonRow(
                    name = name,
                    detail = shares[member.id]?.let { formatInrPaise(it) } ?: "Not included",
                ) {
                    ShareStepper(
                        name = name,
                        count = draft.weightOf(member.id),
                        onChange = { onDraft(draft.copy(weights = draft.weights + (member.id to it))) },
                    )
                }
            }
        }
    }
}

/** Header, scrolling content and an optional bottom area that stays just above the keyboard. */
@Composable
internal fun SplitFormScaffold(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    notice: (@Composable () -> Unit)? = null,
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TrackColors.Background)
            .systemBarsPadding()
            .imePadding(),
    ) {
        SplitPageHeader(title = title, onBack = onBack, actions = actions)
        notice?.invoke()
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(top = 8.dp, bottom = 24.dp),
            content = content,
        )
        if (bottom != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = SplitPageInset, vertical = 12.dp),
                content = bottom,
            )
        }
    }
}

/** The big amount steps down a size once it gets long enough to crowd a small screen. */
@Composable
internal fun splitAmountFieldStyle(text: String): TextStyle =
    (if (text.length > 8) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displaySmall)
        .copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")

/**
 * A sentence/phrase with the date button on its right when both fit on one line.
 * When they don't, the phrase keeps the full first line and the date drops below it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SplitSentenceDateRow(
    phrase: @Composable () -> Unit,
    date: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) { phrase() }
        date()
    }
}

@Composable
internal fun DateButton(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(ControlShape)
            .clickable(role = Role.Button, onClickLabel = "Change date", onClick = onClick)
            .padding(start = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = SplitIcons.Calendar,
            contentDescription = null,
            tint = TrackColors.TextSecondary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            color = TrackColors.TextPrimary,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun SentenceText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal),
        color = TrackColors.TextSecondary,
        modifier = Modifier.padding(bottom = 4.dp),
    )
}

/** A word in the sentence you can tap; the hand-drawn stroke is what marks it as changeable. */
@Composable
internal fun SentenceWord(
    text: String,
    onClick: () -> Unit,
    actionLabel: String,
    modifier: Modifier = Modifier,
) {
    val accent = TrackColors.Accent
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(ControlShape)
            .clickable(role = Role.Button, onClickLabel = actionLabel, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            color = TrackColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .drawBehind {
                    drawHandDrawnUnderline(
                        left = 0f,
                        top = size.height - 3.dp.toPx(),
                        width = size.width,
                        height = 5.dp.toPx(),
                        color = accent,
                        strokeWidth = 1.5.dp.toPx(),
                    )
                }
                .padding(bottom = 4.dp),
        )
    }
}

@Composable
internal fun LineField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    spokenLabel: String = label,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    var focused by remember { mutableStateOf(false) }
    val line = if (focused) TrackColors.Accent else TrackColors.TextSecondary.copy(alpha = 0.32f)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = textStyle.copy(color = TrackColors.TextPrimary),
        cursorBrush = SolidColor(TrackColors.Accent),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        visualTransformation = visualTransformation,
        modifier = modifier
            .semantics { contentDescription = spokenLabel }
            .onFocusChanged { focused = it.isFocused },
        decorationBox = { field ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .drawBehind {
                        val stroke = (if (focused) 2.dp else 1.dp).toPx()
                        val y = size.height - stroke / 2
                        drawLine(
                            color = line,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = stroke,
                        )
                    }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = label,
                        style = textStyle.copy(fontWeight = FontWeight.Normal),
                        color = TrackColors.TextSecondary.copy(alpha = 0.72f),
                        maxLines = 1,
                    )
                }
                field()
            }
        },
    )
}

@Composable
private fun ResultLine(line: AddExpenseLine?, modifier: Modifier = Modifier) {
    Text(
        text = line?.text.orEmpty(),
        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
        fontWeight = FontWeight.Normal,
        color = if (line?.needsFixing == true) TrackColors.WarningAmber else TrackColors.TextSecondary,
        modifier = modifier,
    )
}

@Composable
private fun FooterLine(line: AddExpenseLine?) {
    ResultLine(line = line, modifier = Modifier.padding(bottom = 12.dp))
}

@Composable
internal fun PersonRow(
    name: String,
    modifier: Modifier = Modifier,
    title: String = name,
    detail: String? = null,
    icon: ImageVector? = null,
    quiet: Boolean = false,
    inset: Dp = SplitPageInset,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(horizontal = inset, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(TrackColors.SurfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = TrackColors.TextPrimary,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Text(
                    text = splitInitial(name),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (quiet) TrackColors.TextSecondary else TrackColors.TextPrimary,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (quiet) TrackColors.TextSecondary else TrackColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = TrackColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
    }
}

@Composable
private fun ActionRow(
    text: String,
    onClick: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = SplitPageInset, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = SplitIcons.Users,
                contentDescription = null,
                tint = TrackColors.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = TrackColors.TextPrimary,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp),
        )
        trailing()
    }
}

@Composable
internal fun SelectedTick() {
    Icon(
        imageVector = TrackIcons.Check,
        contentDescription = null,
        tint = TrackColors.Accent,
        modifier = Modifier.size(20.dp),
    )
}

@Composable
internal fun RowAmount(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
        color = TrackColors.TextPrimary,
        maxLines = 1,
    )
}

@Composable
private fun RowAmountField(
    value: String,
    spokenLabel: String,
    onValueChange: (String) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "₹",
            style = MaterialTheme.typography.bodyLarge,
            color = TrackColors.TextSecondary,
        )
        LineField(
            value = value,
            onValueChange = { onValueChange(cleanRupeeInput(it)) },
            label = "0",
            spokenLabel = spokenLabel,
            textStyle = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
            modifier = Modifier.width(96.dp),
        )
    }
}

@Composable
private fun ShareStepper(name: String, count: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepButton(symbol = "−", label = "Fewer shares for $name", enabled = count > 0) { onChange(count - 1) }
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            color = TrackColors.TextPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(28.dp),
        )
        StepButton(symbol = "+", label = "More shares for $name", enabled = count < MAX_SPLIT_WEIGHT) {
            onChange(count + 1)
        }
    }
}

@Composable
private fun StepButton(symbol: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = symbol,
            style = MaterialTheme.typography.titleLarge,
            color = if (enabled) TrackColors.TextPrimary else TrackColors.TextSecondary.copy(alpha = 0.4f),
        )
    }
}

@Composable
private fun MethodTabs(selected: SplitMethod, onSelect: (SplitMethod) -> Unit) {
    val indicator = rememberUnderlineIndicatorState(selected)
    val accent = TrackColors.Accent
    Row(
        modifier = Modifier
            .padding(horizontal = SplitPageInset - 6.dp)
            .onGloballyPositioned { indicator.onOverlayPositioned(it) }
            .drawWithContent {
                drawContent()
                indicator.drawInto(this, accent, 2.dp.toPx())
            },
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        listOf(
            SplitMethod.EQUAL to "Equal",
            SplitMethod.EXACT to "Amounts",
            SplitMethod.SHARES to "Shares",
        ).forEach { (method, label) ->
            UnderlineTab(
                label = label,
                selected = method == selected,
                onClick = { onSelect(method) },
                indicator = indicator,
                slotKey = method,
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExpenseDatePicker(dateMs: Long, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val zone = ZoneId.systemDefault()
    val current = Instant.ofEpochMilli(dateMs).atZone(zone)
    val state = rememberDatePickerState(
        initialSelectedDateMillis = current.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
    )
    val colors = DatePickerDefaults.colors(
        containerColor = TrackColors.Surface,
        titleContentColor = TrackColors.TextSecondary,
        headlineContentColor = TrackColors.TextPrimary,
        weekdayContentColor = TrackColors.TextSecondary,
        dayContentColor = TrackColors.TextPrimary,
        selectedDayContainerColor = TrackColors.Accent,
        selectedDayContentColor = TrackColors.OnAccent,
        todayContentColor = TrackColors.Accent,
        todayDateBorderColor = TrackColors.Accent,
        dividerColor = TrackColors.Divider,
    )
    DatePickerDialog(
        colors = colors,
        onDismissRequest = onDismiss,
        confirmButton = {
            TrackTextButton(
                onClick = {
                    val picked = state.selectedDateMillis ?: return@TrackTextButton
                    val date = Instant.ofEpochMilli(picked).atZone(ZoneOffset.UTC).toLocalDate()
                    onPick(date.atTime(current.toLocalTime()).atZone(zone).toInstant().toEpochMilli())
                },
            ) {
                Text("Done")
            }
        },
        dismissButton = {
            TrackTextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    ) {
        DatePicker(state = state, colors = colors)
    }
}

private fun Map<String, String>.flat(): ArrayList<String> =
    ArrayList(flatMap { listOf(it.key, it.value) })

private fun unflat(list: Any?): Map<String, String> =
    (list as List<*>).chunked(2).associate { (key, value) -> key as String to value as String }

private val AddExpenseDraftSaver: Saver<AddExpenseDraft, ArrayList<Any?>> = Saver(
    save = {
        arrayListOf(
            it.dateMs,
            it.groupId,
            it.title,
            it.amountText,
            it.transactionId,
            it.expenseId,
            it.payerId,
            it.payerAmounts.flat(),
            it.method.name,
            ArrayList(it.leftOut),
            it.exactTexts.flat(),
            it.weights.mapValues { weight -> weight.value.toString() }.flat(),
        )
    },
    restore = {
        AddExpenseDraft(
            dateMs = it[0] as Long,
            groupId = it[1] as String?,
            title = it[2] as String,
            amountText = it[3] as String,
            transactionId = it[4] as Long?,
            expenseId = it[5] as String?,
            payerId = it[6] as String?,
            payerAmounts = unflat(it[7]),
            method = SplitMethod.valueOf(it[8] as String),
            leftOut = (it[9] as List<*>).mapTo(HashSet()) { id -> id as String },
            exactTexts = unflat(it[10]),
            weights = unflat(it[11]).mapValues { weight -> weight.value.toInt() },
        )
    },
)
