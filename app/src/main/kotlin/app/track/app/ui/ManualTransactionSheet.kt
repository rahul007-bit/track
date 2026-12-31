package app.track.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.track.app.ManualTransactionDraft
import app.track.app.ManualTxKind
import app.track.app.SharedImportAnalysis
import app.track.app.TransactionEntity
import app.track.app.sharedImportNote
import app.track.core.parser.Categories
import app.track.core.parser.RulesEngine
import app.track.core.parser.TextTransactionParser
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val formDateFmt = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ManualTransactionSheet(
    initial: TransactionEntity? = null,
    accountOptions: List<AccountFilterOption> = emptyList(),
    learnedCategories: Map<String, String> = emptyMap(),
    shareImport: SharedImportAnalysis? = null,
    initialPasteText: String? = null,
    onFindDuplicates: (ManualTransactionDraft) -> List<TransactionEntity> = { emptyList() },
    onDismiss: () -> Unit,
    onSave: (ManualTransactionDraft) -> Unit,
) {
    val editing = initial != null
    val sharedFill = remember(shareImport?.text) {
        shareImport?.let { sharedPasteFill(it, accountOptions) }
    }
    val stateKey = Triple(initial?.id, shareImport?.text, initialPasteText)
    var kind by remember(stateKey) {
        mutableStateOf(sharedFill?.kind ?: initial?.let(::kindOf) ?: ManualTxKind.SPEND)
    }
    var amountText by remember(stateKey) {
        mutableStateOf(sharedFill?.amountText ?: initial?.let { formatPaiseForInput(it.amountPaise) } ?: "")
    }
    var note by remember(stateKey) { mutableStateOf(sharedFill?.note ?: initial?.pos.orEmpty()) }
    var date by remember(stateKey) {
        mutableStateOf(
            sharedFill?.date
                ?: initial?.let { Instant.ofEpochMilli(it.dateMs).atZone(ZoneId.systemDefault()).toLocalDate() }
                ?: LocalDate.now(),
        )
    }
    var categoryOverride by remember(stateKey) {
        mutableStateOf(
            when {
                sharedFill != null -> sharedFill.category
                initial?.categoryLockedByUser != true -> null
                initial.category == null -> Categories.UNCATEGORIZED
                else -> initial.category
            },
        )
    }
    var categoryTouched by remember(stateKey) {
        mutableStateOf(sharedFill == null && initial?.categoryLockedByUser == true)
    }
    var sourceEntry by remember(stateKey) {
        mutableStateOf(sharedFill?.sourceEntry ?: initial?.entry ?: "Cash")
    }
    var sourcePan by remember(stateKey) {
        mutableStateOf(sharedFill?.sourcePan ?: initial?.pan)
    }
    var sourceIsCard by remember(stateKey) {
        mutableStateOf(sharedFill?.sourceIsCard ?: (initial?.transactionType == "credit_card"))
    }
    var reference by remember(stateKey) {
        mutableStateOf(sharedFill?.reference ?: initial?.networkReferenceId)
    }
    var pastedText by remember(stateKey) {
        mutableStateOf(
            initialPasteText
                ?: shareImport?.text
                ?: if (initial?.sender == "Pasted") initial.body else "",
        )
    }
    var pasteExpanded by remember(stateKey) { mutableStateOf(pastedText.isNotBlank()) }
    var pasteMessage by remember(stateKey) {
        mutableStateOf(
            shareImport?.let { sharedImportNote(it.outcome, sharedFill?.message) },
        )
    }
    var showDatePicker by remember { mutableStateOf(false) }
    var saved by remember(stateKey) { mutableStateOf(false) }
    var duplicateDraft by remember(stateKey) { mutableStateOf<ManualTransactionDraft?>(null) }
    var duplicateCandidates by remember(stateKey) {
        mutableStateOf<List<TransactionEntity>>(emptyList())
    }
    var selectedDuplicateId by remember(stateKey) { mutableStateOf<Long?>(null) }

    val amountPaise = RulesEngine.parsePaise(amountText.trim())?.takeIf { it > 0L }
    val autoCategory = run {
        val pos = note.trim().takeIf { it.isNotEmpty() }
        val learned = Categories.merchantKeys(pos).firstNotNullOfOrNull { learnedCategories[it] }
        val assigned = Categories.assign(pos, kind.transactionType, null, "transaction", learned)
        if (kind == ManualTxKind.INCOME && assigned == Categories.CREDITS) {
            Categories.INCOME
        } else {
            assigned
        }
    }
    val category = categoryOverride ?: autoCategory
    val baseSources = remember(accountOptions, kind) { manualSources(accountOptions, kind) }
    val sourceOptions = remember(baseSources, sourceEntry, sourcePan, sourceIsCard) {
        val selectedIsKnown = baseSources.any {
            it.entry == sourceEntry && it.pan == sourcePan && it.isCard == sourceIsCard
        }
        if (selectedIsKnown) {
            baseSources
        } else {
            baseSources + ManualSource(
                label = manualSourceLabel(sourceEntry, sourcePan, sourceIsCard),
                entry = sourceEntry,
                pan = sourcePan,
                isCard = sourceIsCard,
            )
        }
    }
    val transactionType = if (sourceIsCard && kind == ManualTxKind.SPEND) {
        "credit_card"
    } else {
        kind.transactionType
    }
    val entry = sourceEntry
    val pan = sourcePan
    val selectedSource = sourceOptions.firstOrNull {
        it.entry == sourceEntry && it.pan == sourcePan && it.isCard == sourceIsCard
    } ?: sourceOptions.first()
    val allCategories = remember(kind, category) {
        val base = if (kind == ManualTxKind.INCOME) Categories.credit() else Categories.spend()
        if (category in base) base else base + category
    }
    val sourceListState = rememberLazyListState()
    LaunchedEffect(selectedSource) {
        val index = sourceOptions.indexOf(selectedSource)
        val layout = sourceListState.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
        val fullyVisible = item != null && item.offset >= 0 &&
            item.offset + item.size <= layout.viewportEndOffset
        if (index >= 0 && !fullyVisible) {
            sourceListState.animateScrollToItem(index)
        }
    }
    val categoryListState = rememberLazyListState()
    LaunchedEffect(category) {
        val index = allCategories.indexOf(category)
        val layout = categoryListState.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
        val fullyVisible = item != null && item.offset >= 0 &&
            item.offset + item.size <= layout.viewportEndOffset
        if (index >= 0 && !fullyVisible) {
            categoryListState.animateScrollToItem(index)
        }
    }
    val dateLabel = when (date) {
        LocalDate.now() -> "Today"
        LocalDate.now().minusDays(1) -> "Yesterday"
        else -> date.format(formDateFmt)
    }
    val sheetDrag = LocalSheetDragState.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(
        amountText,
        note,
        date,
        kind,
        sourceEntry,
        sourcePan,
        sourceIsCard,
        category,
    ) {
        if (duplicateDraft != null) {
            duplicateDraft = null
            duplicateCandidates = emptyList()
            selectedDuplicateId = null
        }
    }

    TrackBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetDragRegion(sheetDrag),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = if (editing) "Edit transaction" else "Add transaction",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TrackColors.TextPrimary,
                )
                Text(
                    text = if (editing) {
                        "Update this transaction you added by hand"
                    } else if (shareImport != null) {
                        "Shared from another app. Check the filled details before adding."
                    } else {
                        "Add cash or an offline spend, or paste an SMS or email."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TrackColors.TextSecondary,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (option in ManualTxKind.entries) {
                    FilterChip(
                        selected = kind == option,
                        onClick = {
                            kind = option
                            val validCategories = if (option == ManualTxKind.INCOME) {
                                Categories.credit()
                            } else {
                                Categories.spend()
                            }
                            if (category !in validCategories) {
                                categoryOverride = null
                                categoryTouched = false
                            }
                            if (option != ManualTxKind.SPEND && sourceIsCard) {
                                sourceEntry = "Cash"
                                sourcePan = null
                                sourceIsCard = false
                            }
                        },
                        label = {
                            Text(option.label, maxLines = 1, softWrap = false)
                        },
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "${when (kind) {
                        ManualTxKind.SPEND -> "Paid with"
                        ManualTxKind.INCOME -> "Received in"
                        ManualTxKind.TRANSFER -> "Account"
                    }} · ${selectedSource.label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = TrackColors.TextSecondary,
                )
                LazyRow(
                    state = sourceListState,
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(sourceOptions) { _, source ->
                        FilterChip(
                            selected = sourceEntry == source.entry &&
                                sourcePan == source.pan &&
                                sourceIsCard == source.isCard,
                            onClick = {
                                sourceEntry = source.entry
                                sourcePan = source.pan
                                sourceIsCard = source.isCard
                            },
                            label = {
                                Text(
                                    source.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                    }
                }
            }

            if (!pasteExpanded) {
                Surface(
                    color = TrackColors.SurfaceVariant,
                    shape = ControlShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ControlShape)
                        .clickable { pasteExpanded = true },
                ) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Have the SMS or email?",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TrackColors.TextPrimary,
                        )
                        Text(
                            text = "Paste text",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = TrackColors.TextSecondary,
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TrackTextField(
                        value = pastedText,
                        onValueChange = {
                            pastedText = it.take(4000)
                            pasteMessage = null
                        },
                        label = if (shareImport != null) {
                            "Shared text"
                        } else {
                            "Paste SMS or email text"
                        },
                        placeholder = "Paste an SMS or email text",
                        singleLine = false,
                        minLines = 3,
                        maxLines = 6,
                        showClearButton = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TrackTextButton(
                            enabled = pastedText.isNotBlank(),
                            onClick = {
                                val candidate = TextTransactionParser.parse(pastedText)
                                if (candidate == null) {
                                    pasteMessage = "No amount found in that text."
                                } else {
                                    val fill = manualPasteFill(candidate, accountOptions)
                                    kind = fill.kind
                                    amountText = fill.amountText
                                    note = fill.note
                                    date = fill.date
                                    categoryOverride = fill.category
                                    categoryTouched = false
                                    sourceEntry = fill.sourceEntry
                                    sourcePan = fill.sourcePan
                                    sourceIsCard = fill.sourceIsCard
                                    reference = fill.reference
                                    pasteMessage = fill.message
                                    focusManager.clearFocus()
                                }
                            },
                        ) {
                            Text("Fill details")
                        }
                    }
                    pasteMessage?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (message.startsWith("No ")) {
                                TrackColors.WarningAmber
                            } else {
                                TrackColors.TextSecondary
                            },
                        )
                    }
                }
            }

            TrackTextField(
                value = amountText,
                onValueChange = { amountText = it.take(14) },
                label = "Amount",
                prefix = "₹",
                placeholder = "0",
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                textStyle = MaterialTheme.typography.headlineSmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            TrackTextField(
                value = note,
                onValueChange = { note = it.take(80) },
                label = "Payee or note (optional)",
                placeholder = when (kind) {
                    ManualTxKind.SPEND -> "e.g. Chai, auto, groceries"
                    ManualTxKind.INCOME -> "e.g. Cashback, sold something"
                    ManualTxKind.TRANSFER -> "e.g. Moved to savings"
                },
                singleLine = true,
                showClearButton = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Category · $category",
                    style = MaterialTheme.typography.labelMedium,
                    color = TrackColors.TextSecondary,
                )
                LazyRow(
                    state = categoryListState,
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(allCategories) { _, option ->
                        FilterChip(
                            selected = category == option,
                            onClick = {
                                categoryOverride = option
                                categoryTouched = true
                            },
                            label = {
                                Text(
                                    option,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                    }
                }
            }

            Surface(
                color = TrackColors.SurfaceVariant,
                shape = ControlShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ControlShape)
                    .clickable { showDatePicker = true },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Date",
                            style = MaterialTheme.typography.labelMedium,
                            color = TrackColors.TextSecondary,
                        )
                        Text(
                            text = dateLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TrackColors.TextPrimary,
                        )
                    }
                    Text(
                        text = "Change",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                    )
                }
            }

            Spacer(Modifier.height(2.dp))

            val pendingDraft = duplicateDraft
            if (pendingDraft == null) {
                Button(shape = ControlShape, 
                    enabled = amountPaise != null && !saved,
                    onClick = {
                        if (saved) return@Button
                        val amount = amountPaise ?: return@Button
                        val draft = ManualTransactionDraft(
                            amountPaise = amount,
                            kind = kind,
                            date = date,
                            note = note,
                            category = category,
                            entry = entry,
                            rawText = if (editing) null else pastedText,
                            transactionType = transactionType,
                            pan = pan,
                            categoryLockedByUser = categoryTouched,
                            networkReferenceId = reference,
                        )
                        val duplicates = onFindDuplicates(draft)
                        if (duplicates.isEmpty()) {
                            saved = true
                            onSave(draft)
                        } else {
                            duplicateDraft = draft
                            duplicateCandidates = duplicates
                            selectedDuplicateId = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (editing) "Save changes" else "Add ${kind.label.lowercase()}")
                }
            } else {
                val selected = duplicateCandidates.firstOrNull { it.id == selectedDuplicateId }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Possible duplicate",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.WarningAmber,
                    )
                    Text(
                        text = "A transaction with the same amount and date already exists. Tap a row to check it before adding.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TrackColors.TextSecondary,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        duplicateCandidates.forEachIndexed { index, tx ->
                            TransactionRow(
                                tx = tx,
                                linkedChildren = emptyList(),
                                shape = groupedItemShape(index, duplicateCandidates.size),
                                onClick = { selectedDuplicateId = tx.id },
                            )
                        }
                    }
                    if (selected == null) {
                        Text(
                            text = "Tap a row to see its details.",
                            style = MaterialTheme.typography.labelMedium,
                            color = TrackColors.TextSecondary,
                        )
                    } else {
                        Surface(
                            color = TrackColors.SurfaceVariant,
                            shape = ControlShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = friendlyTitle(selected),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = TrackColors.TextPrimary,
                                )
                                Text(
                                    text = formatInrPaise(selected.amountPaise),
                                    style = MaterialTheme.typography.headlineSmall.copy(
                                        fontFeatureSettings = "tnum",
                                    ),
                                    fontWeight = FontWeight.Medium,
                                    color = TrackColors.TextPrimary,
                                )
                                DetailField("Bank / Source", selected.entry)
                                DetailField("Type", friendlyTypeLabel(selected))
                                DetailField(
                                    "Time",
                                    formatDisplayTimestamp(selected.dateMs, selected.smsTimeMs),
                                )
                                DetailField(
                                    "Category",
                                    selected.category ?: Categories.UNCATEGORIZED,
                                )
                                Text(
                                    text = transactionSourceLabel(selected),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TrackColors.TextSecondary,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                                Text(
                                    text = selected.body,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TrackColors.TextPrimary,
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TrackOutlinedButton(
                            onClick = {
                                duplicateDraft = null
                                duplicateCandidates = emptyList()
                                selectedDuplicateId = null
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Cancel")
                        }
                        Button(shape = ControlShape, 
                            enabled = !saved,
                            onClick = {
                                if (saved) return@Button
                                saved = true
                                onSave(pendingDraft)
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (editing) "Save anyway" else "Add anyway")
                        }
                    }
                }
            }
        }
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TrackTextButton(
                    enabled = pickerState.selectedDateMillis != null,
                    onClick = {
                        val selected = pickerState.selectedDateMillis ?: return@TrackTextButton
                        date = Instant.ofEpochMilli(selected).atZone(ZoneOffset.UTC).toLocalDate()
                        showDatePicker = false
                    },
                ) {
                    Text("Set")
                }
            },
            dismissButton = {
                TrackTextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel")
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}

private fun kindOf(tx: TransactionEntity): ManualTxKind = when (classifyTx(tx)) {
    TxKind.INCOME -> ManualTxKind.INCOME
    TxKind.TRANSFER -> ManualTxKind.TRANSFER
    else -> ManualTxKind.SPEND
}

private data class ManualSource(
    val label: String,
    val entry: String,
    val pan: String?,
    val isCard: Boolean,
)

private fun manualSources(
    accountOptions: List<AccountFilterOption>,
    kind: ManualTxKind,
): List<ManualSource> {
    val sources = mutableListOf(ManualSource("Cash", "Cash", null, false))
    for (option in accountOptions) {
        when (option) {
            is AccountFilterOption.Source -> sources += ManualSource(
                label = option.label(),
                entry = option.entry,
                pan = null,
                isCard = false,
            )
            is AccountFilterOption.BankAccount -> sources += ManualSource(
                label = option.label(),
                entry = option.entry,
                pan = option.pan,
                isCard = false,
            )
            is AccountFilterOption.CreditCard -> if (kind == ManualTxKind.SPEND) {
                sources += ManualSource(
                    label = option.label(),
                    entry = option.entry,
                    pan = option.pan,
                    isCard = true,
                )
            }
        }
    }
    return sources.distinctBy { Triple(it.entry, it.pan, it.isCard) }
}
