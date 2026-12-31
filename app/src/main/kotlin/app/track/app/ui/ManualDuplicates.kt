package app.track.app.ui

import app.track.app.ManualTransactionDraft
import app.track.app.ManualTxKind
import app.track.app.TransactionEntity
import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds
import java.time.Instant
import java.time.ZoneId

fun findManualDuplicates(
    draft: ManualTransactionDraft,
    transactions: List<TransactionEntity>,
    excludeId: Long? = null,
    zone: ZoneId = ZoneId.systemDefault(),
): List<TransactionEntity> {
    val draftKeys = Categories.merchantKeys(draft.note)
    val derivedKinds = setOf(
        LinkKinds.DUPLICATE_NOTICE,
        LinkKinds.UNCONFIRMED_RESOLVED,
        LinkKinds.BILL_CONFIRMATION,
        LinkKinds.BILL_SETTLED,
    )
    return transactions.asSequence()
        .filter { it.id != excludeId }
        .filter { it.linkKind !in derivedKinds }
        .filter { it.amountPaise == draft.amountPaise }
        .filter {
            Instant.ofEpochMilli(it.dateMs).atZone(zone).toLocalDate() == draft.date
        }
        .filter { kindMatches(draft.kind, it) }
        .filter { tx ->
            val txKeys = Categories.merchantKeys(tx.pos)
            draftKeys.isEmpty() || txKeys.isEmpty() ||
                draftKeys.any { draftKey ->
                    txKeys.any { txKey ->
                        draftKey == txKey || draftKey.contains(txKey) || txKey.contains(draftKey)
                    }
                }
        }
        .sortedByDescending { it.id }
        .take(5)
        .toList()
}

private fun kindMatches(kind: ManualTxKind, tx: TransactionEntity): Boolean =
    when (kind) {
        ManualTxKind.SPEND -> classifyTx(tx) == TxKind.SPEND
        ManualTxKind.INCOME -> classifyTx(tx) == TxKind.INCOME || classifyTx(tx) == TxKind.CREDIT
        ManualTxKind.TRANSFER -> classifyTx(tx) == TxKind.TRANSFER
    }
