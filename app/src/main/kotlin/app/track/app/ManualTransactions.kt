package app.track.app

import app.track.core.parser.Categories
import app.track.core.parser.Paise
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

enum class ManualTxKind(
    val label: String,
    val transactionType: String,
    val isIncome: Boolean,
) {
    SPEND("Spend", "upi", false),
    INCOME("Income", "upi_credit", true),
    TRANSFER("Transfer", "internal_transfer", false),
}

data class ManualTransactionDraft(
    val amountPaise: Paise,
    val kind: ManualTxKind,
    val date: LocalDate,
    val note: String,
    val category: String,
    val entry: String,
    val rawText: String? = null,
    val transactionType: String = kind.transactionType,
    val pan: String? = null,
    val categoryLockedByUser: Boolean = false,
    val networkReferenceId: String? = null,
)

fun ManualTransactionDraft.dateMs(zone: ZoneId = ZoneId.systemDefault()): Long =
    date.atStartOfDay(zone).toInstant().toEpochMilli()

fun ManualTransactionDraft.toEntity(zone: ZoneId = ZoneId.systemDefault()): TransactionEntity {
    val pos = note.trim().takeIf { it.isNotEmpty() }
    val raw = rawText?.trim()?.takeIf { it.isNotEmpty() }
    return TransactionEntity(
        smsFingerprint = "manual-${UUID.randomUUID()}",
        sender = if (raw != null) "Pasted" else "Manual",
        body = raw ?: pos ?: "Added manually",
        amountPaise = amountPaise,
        dateMs = dateMs(zone),
        smsTimeMs = 0L,
        smsType = "transaction",
        pos = pos,
        transactionType = transactionType,
        transactionCategory = null,
        patternUid = "manual",
        entry = entry,
        pan = pan,
        networkReferenceId = networkReferenceId,
        isIncome = kind.isIncome,
        dateLockedByUser = true,
        category = when {
            kind.isIncome && category in setOf(Categories.CREDITS, Categories.UNCATEGORIZED) ->
                Categories.INCOME
            else -> category.takeIf { it != Categories.UNCATEGORIZED }
        },
        categoryLockedByUser = categoryLockedByUser,
    )
}
