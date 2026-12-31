package app.track.app.ui.split

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.SplitGroupSnapshot
import app.track.app.SplitPaymentEntity
import app.track.app.SplitResult
import app.track.app.SplitStore
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackOutlinedButton
import app.track.app.ui.TrackTextButton
import kotlinx.coroutines.launch

/** A payment already linked to a bank record: open it to unlink or remove it. */
@Composable
internal fun ExistingRepaymentFlow(
    paymentId: String,
    groups: List<SplitGroupSnapshot>,
    onClose: () -> Unit,
    store: SplitStore = Graph.splitStore,
) {
    val scope = rememberCoroutineScope()
    val snapshot = remember(groups, paymentId) {
        groups.firstOrNull { snapshot -> snapshot.payments.any { it.id == paymentId } }
    }
    val payment = snapshot?.payments?.firstOrNull { it.id == paymentId }
    if (snapshot != null && payment != null) {
        ExistingRepaymentPage(
            payment = payment,
            snapshot = snapshot,
            onBack = onClose,
            onUnlink = {
                scope.launch {
                    when (store.clearPaymentTransactionId(payment.id)) {
                        is SplitResult.Ok -> onClose()
                        is SplitResult.Failed -> Unit
                    }
                }
            },
            onRemove = {
                scope.launch {
                    when (store.deletePayment(payment.id)) {
                        is SplitResult.Ok -> onClose()
                        is SplitResult.Failed -> Unit
                    }
                }
            },
        )
    } else {
        SplitMissingPage(
            message = "This payment is no longer available.",
            onBack = onClose,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
internal fun RepaymentMatchPage(
    matches: List<SplitPaymentMatch>,
    personName: String,
    linking: Boolean,
    linkFailed: Boolean,
    onBack: () -> Unit,
    onLink: (SplitPaymentMatch) -> Unit,
    onAnother: () -> Unit,
) {
    val single = matches.singleOrNull()
    SplitFormScaffold(
        title = if (single != null) "Same payment?" else "Same payments?",
        onBack = onBack,
        bottom = {
            if (linkFailed) {
                Text(
                    text = "That didn't work. Try again.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.ErrorRed,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            if (single != null) {
                SplitPrimaryButton(
                    text = "Yes, link it",
                    enabled = !linking,
                    onClick = { onLink(single) },
                )
                Spacer(Modifier.height(8.dp))
                TrackOutlinedButton(
                    onClick = onAnother,
                    enabled = !linking,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                ) {
                    Text("No, it's another payment")
                }
            } else {
                TrackOutlinedButton(
                    onClick = onAnother,
                    enabled = !linking,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                ) {
                    Text("No, it's another payment")
                }
            }
        },
    ) {
        if (single != null) {
            Column(modifier = Modifier.padding(horizontal = SplitPageInset)) {
                Text(
                    text = splitPaymentMatchQuestion(single, personName),
                    style = MaterialTheme.typography.titleLarge,
                    color = TrackColors.TextPrimary,
                )
            }
        } else {
            Column(modifier = Modifier.padding(horizontal = SplitPageInset)) {
                Text(
                    text = "$personName already recorded this more than once. Pick the same one, or add another payment.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = TrackColors.TextSecondary,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            matches.forEach { match ->
                PersonRow(
                    name = match.placeLabel,
                    title = match.placeLabel,
                    detail = "${splitDateLabel(match.payment.dateMs)} · ${splitAmountText(match.payment.amountPaise)}",
                    icon = if (match.isDirect) SplitIcons.Transfer else splitGroupIcon(match.placeLabel),
                    modifier = Modifier.clickable(
                        enabled = !linking,
                        role = Role.Button,
                        onClickLabel = "Link this payment",
                    ) { onLink(match) },
                )
            }
        }
    }
}

@Composable
internal fun RepaymentTargetChoicePage(
    choices: List<RepaymentTargetChoice>,
    onBack: () -> Unit,
    onPick: (RepaymentTargetChoice) -> Unit,
) {
    SplitFormScaffold(title = "Which balance?", onBack = onBack) {
        choices.forEach { choice ->
            PersonRow(
                name = choice.placeLabel,
                title = choice.placeLabel,
                detail = choice.owedText,
                icon = if (choice.isDirect) SplitIcons.Transfer else splitGroupIcon(choice.placeLabel),
                modifier = Modifier.clickable(
                    role = Role.Button,
                    onClickLabel = "Record repayment here",
                    onClick = { onPick(choice) },
                ),
            )
        }
    }
}

@Composable
internal fun RepaymentPage(
    sentence: String,
    targetSummary: RepaymentTargetSummary?,
    amountText: String,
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
        title = "Repayment",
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
            if (targetSummary != null) {
                Text(
                    text = targetSummary.placeLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrackColors.TextSecondary,
                    modifier = Modifier.padding(top = 4.dp),
                )
                targetSummary.currentLine?.let { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = TrackColors.TextSecondary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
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
            targetSummary?.resultLine?.let { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = if (targetSummary.resultOverpaid) TrackColors.WarningAmber else TrackColors.TextSecondary,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            Text(
                text = "This records the payment only. No money is sent.",
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = TrackColors.TextSecondary,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                text = "It won't count in your spending or income totals.",
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextSecondary,
                modifier = Modifier.padding(top = 4.dp),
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

@Composable
private fun ExistingRepaymentPage(
    payment: SplitPaymentEntity,
    snapshot: SplitGroupSnapshot,
    onBack: () -> Unit,
    onUnlink: () -> Unit,
    onRemove: () -> Unit,
) {
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    val sentence = remember(payment, snapshot) { splitPaymentDetailSentence(payment, snapshot) }
    SplitFormScaffold(
        title = "Repayment",
        onBack = onBack,
        bottom = {
            if (payment.transactionId != null) {
                TrackOutlinedButton(
                    onClick = onUnlink,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                ) {
                    Text("Unlink", color = TrackColors.TextPrimary)
                }
                Spacer(Modifier.height(8.dp))
            }
            TrackOutlinedButton(
                onClick = { confirmRemove = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
            ) {
                Text("Remove payment", color = TrackColors.ErrorRed)
            }
        },
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = SplitPageInset)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = sentence,
                style = MaterialTheme.typography.titleLarge,
                color = TrackColors.TextPrimary,
            )
            Text(
                text = "This payment is linked to a bank payment. Unlink keeps the payment and counts the bank payment again. Remove payment deletes it for everyone.",
                style = MaterialTheme.typography.bodyMedium,
                color = TrackColors.TextSecondary,
            )
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove this payment?") },
            text = { Text("This changes everyone's balance in ${snapshot.group.name.ifBlank { "this group" }}.") },
            confirmButton = {
                TrackTextButton(
                    onClick = {
                        confirmRemove = false
                        onRemove()
                    },
                ) {
                    Text("Remove", color = TrackColors.ErrorRed)
                }
            },
            dismissButton = {
                TrackTextButton(onClick = { confirmRemove = false }) {
                    Text("Keep")
                }
            },
            containerColor = TrackColors.Surface,
        )
    }
}
