package app.track.app.ui.split

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitPaymentDraft
import app.track.app.SplitResult
import app.track.app.SplitStore
import app.track.app.ui.formatInrPaise
import app.track.app.ui.formatPaiseForInput
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackIcons
import app.track.app.ui.TrackOutlinedButton
import app.track.app.ui.TrackTextButton
import app.track.core.parser.Paise
import kotlin.math.abs
import kotlinx.coroutines.launch

/** One payment that would clear a debt, worded from the point of view of the person it is listed under. */
internal data class SplitBalanceLine(
    val fromId: String,
    val toId: String,
    val text: String,
    val amountPaise: Paise,
)

internal data class SplitMemberBalance(
    val id: String,
    val name: String,
    val isMe: Boolean,
    val netPaise: Paise,
    val lines: List<SplitBalanceLine>,
)

/** Everyone in the group with their own side of the balances: you first, then open ones, then settled. */
internal fun splitMemberBalances(snapshot: SplitGroupSnapshot): List<SplitMemberBalance> {
    val members = snapshot.members.associateBy { it.id }
    val me = splitMeMember(snapshot)?.id
    fun nameOf(id: String) = if (id == me) "you" else splitMemberName(members, id)
    return snapshot.activeMembers.map { member ->
        val lines = snapshot.transfers
            .filter { it.fromId == member.id || it.toId == member.id }
            .map { transfer ->
                val pays = transfer.fromId == member.id
                val other = nameOf(if (pays) transfer.toId else transfer.fromId)
                val text = when {
                    member.isMe && pays -> "You owe $other"
                    member.isMe -> "$other owes you"
                    pays -> "Owes $other"
                    else -> "Gets back from $other"
                }
                SplitBalanceLine(transfer.fromId, transfer.toId, text, transfer.amountPaise)
            }
        SplitMemberBalance(
            id = member.id,
            name = addExpensePersonName(member),
            isMe = member.isMe,
            netPaise = lines.sumOf { if (it.fromId == member.id) -it.amountPaise else it.amountPaise },
            lines = lines,
        )
    }.sortedWith(
        compareBy({ !it.isMe }, { it.lines.isEmpty() }, { it.name.lowercase() }),
    )
}

internal fun splitMemberBalanceText(balance: SplitMemberBalance): String {
    val amount = splitAmountText(abs(balance.netPaise))
    return when {
        balance.lines.isEmpty() -> "Settled up"
        balance.netPaise > 0L -> if (balance.isMe) "You're owed $amount" else "Gets back $amount"
        else -> if (balance.isMe) "You owe $amount" else "Owes $amount"
    }
}

/** What saving [amountPaise] leaves against [owedPaise]; null when it clears it exactly or nothing is typed. */
internal fun settleUpLeftText(amountPaise: Paise, owedPaise: Paise): String? = when {
    amountPaise <= 0L || amountPaise == owedPaise -> null
    amountPaise < owedPaise -> "${formatInrPaise(owedPaise - amountPaise)} still left"
    else -> "${formatInrPaise(amountPaise - owedPaise)} more than owed"
}

/** Balances for everyone in the group, then a page to record one payment. */
@Composable
internal fun SettleUpFlow(
    snapshot: SplitGroupSnapshot,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    store: SplitStore = Graph.splitStore,
) {
    var fromId by rememberSaveable { mutableStateOf<String?>(null) }
    var toId by rememberSaveable { mutableStateOf<String?>(null) }
    var owed by rememberSaveable { mutableLongStateOf(0L) }
    var amountText by rememberSaveable { mutableStateOf("") }
    var dateMs by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    var saving by remember { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var duplicateQuestion by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun back() {
        if (fromId == null) {
            onClose()
        } else {
            fromId = null
            failed = false
        }
    }

    fun recordSave() {
        val from = fromId ?: return
        val to = toId ?: return
        if (saving) return
        saving = true
        failed = false
        scope.launch {
            val result = store.recordPayment(
                SplitPaymentDraft(
                    groupId = snapshot.group.id,
                    fromId = from,
                    toId = to,
                    amountPaise = parseRupeeInput(amountText),
                    dateMs = dateMs,
                ),
            )
            when (result) {
                is SplitResult.Ok -> onClose()
                is SplitResult.Failed -> {
                    saving = false
                    failed = true
                }
            }
        }
    }

    fun save() {
        val from = fromId ?: return
        val to = toId ?: return
        if (saving) return
        val amount = parseRupeeInput(amountText)
        val existing = splitSettleUpDuplicatePayments(
            snapshot = snapshot,
            fromId = from,
            toId = to,
            amountPaise = amount,
            dateMs = dateMs,
        ).firstOrNull()
        if (existing != null) {
            duplicateQuestion = splitSettleUpDuplicateQuestion(snapshot, existing)
        } else {
            recordSave()
        }
    }

    BackHandler(onBack = { back() })
    AnimatedContent(
        targetState = fromId != null,
        transitionSpec = { splitPageSlide(forward = targetState) },
        label = "settle-up-page",
        modifier = modifier
            .fillMaxSize()
            .background(TrackColors.Background),
    ) { paying ->
        if (paying) {
            PaymentPage(
                sentence = settleUpSentence(snapshot, fromId, toId),
                amountText = amountText,
                leftText = settleUpLeftText(parseRupeeInput(amountText), owed),
                dateMs = dateMs,
                saving = saving,
                failed = failed,
                onAmount = { amountText = it },
                onDate = { dateMs = it },
                onBack = { back() },
                onSave = { save() },
            )
        } else {
            BalancesPage(
                balances = splitMemberBalances(snapshot),
                onBack = { back() },
                onPick = { row ->
                    toId = row.toId
                    owed = row.amountPaise
                    amountText = formatPaiseForInput(row.amountPaise)
                    fromId = row.fromId
                },
            )
        }
    }

    duplicateQuestion?.let { question ->
        AlertDialog(
            onDismissRequest = { duplicateQuestion = null },
            containerColor = TrackColors.Surface,
            title = { Text("Add another payment?") },
            text = { Text(question) },
            confirmButton = {
                TrackTextButton(
                    onClick = {
                        duplicateQuestion = null
                        recordSave()
                    },
                ) {
                    Text("Add another")
                }
            },
            dismissButton = {
                TrackTextButton(onClick = { duplicateQuestion = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

private fun settleUpSentence(snapshot: SplitGroupSnapshot, fromId: String?, toId: String?): String {
    val members = snapshot.members.associateBy { it.id }
    val me = splitMeMember(snapshot)?.id
    val from = if (fromId == me) "You" else splitMemberName(members, fromId.orEmpty())
    val to = if (toId == me) "you" else splitMemberName(members, toId.orEmpty())
    return "$from paid $to"
}

@Composable
private fun BalancesPage(
    balances: List<SplitMemberBalance>,
    onBack: () -> Unit,
    onPick: (SplitBalanceLine) -> Unit,
) {
    var openId by rememberSaveable { mutableStateOf(balances.firstOrNull { it.isMe && it.lines.isNotEmpty() }?.id) }
    SplitFormScaffold(title = "Balances", onBack = onBack) {
        balances.forEach { balance ->
            val open = balance.id == openId
            val canOpen = balance.lines.isNotEmpty()
            PersonRow(
                name = balance.name,
                detail = splitMemberBalanceText(balance),
                quiet = !canOpen,
                modifier = if (canOpen) {
                    Modifier
                        .clickable(
                            role = Role.Button,
                            onClickLabel = if (open) "Hide details" else "Show details",
                            onClick = { openId = if (open) null else balance.id },
                        )
                        .semantics { stateDescription = if (open) "Open" else "Closed" }
                } else {
                    Modifier
                },
            ) {
                if (canOpen) {
                    Icon(
                        imageVector = if (open) SplitIcons.ChevronUp else TrackIcons.ChevronDown,
                        contentDescription = null,
                        tint = TrackColors.TextSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            AnimatedVisibility(visible = open) {
                Column(modifier = Modifier.padding(bottom = 8.dp)) {
                    balance.lines.forEach { line -> BalanceLine(line, onSettle = { onPick(line) }) }
                }
            }
        }
    }
}

/** Indented to sit under the person's name. */
@Composable
private fun BalanceLine(line: SplitBalanceLine, onSettle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(start = SplitPageInset + 56.dp, end = SplitPageInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "${line.text} ${splitAmountText(line.amountPaise)}",
            style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
            color = TrackColors.TextPrimary,
            modifier = Modifier.weight(1f),
        )
        TrackOutlinedButton(onClick = onSettle) { Text("Settle up", color = TrackColors.TextPrimary) }
    }
}

@Composable
private fun PaymentPage(
    sentence: String,
    amountText: String,
    leftText: String?,
    dateMs: Long,
    saving: Boolean,
    failed: Boolean,
    onAmount: (String) -> Unit,
    onDate: (Long) -> Unit,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    SplitFormScaffold(
        title = "Settle up",
        onBack = onBack,
        bottom = {
            if (failed) {
                Text(
                    text = "That didn't work. Try again.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.ErrorRed,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            SplitPrimaryButton(
                text = "Save payment",
                enabled = !saving && parseRupeeInput(amountText) > 0L,
                onClick = onSave,
            )
        },
    ) {
        Column(modifier = Modifier.padding(horizontal = SplitPageInset)) {
            SplitSentenceDateRow(
                phrase = {
                    Text(
                        text = sentence,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Normal,
                        color = TrackColors.TextPrimary,
                    )
                },
                date = {
                    DateButton(
                        label = addExpenseDateLabel(dateMs),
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
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "₹",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TrackColors.TextSecondary,
                )
                LineField(
                    value = amountText,
                    onValueChange = { onAmount(cleanRupeeInput(it)) },
                    label = "0",
                    spokenLabel = "Amount in rupees",
                    textStyle = splitAmountFieldStyle(amountText),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = leftText.takeIf { !saving } ?: "This records the payment only. No money is sent.",
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = TrackColors.TextSecondary,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
    if (showDatePicker) {
        ExpenseDatePicker(
            dateMs = dateMs,
            onDismiss = { showDatePicker = false },
            onPick = {
                showDatePicker = false
                onDate(it)
            },
        )
    }
}
