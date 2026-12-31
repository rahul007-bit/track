package app.track.app.ui

import app.track.app.ManualTxKind
import app.track.app.SharedImportAnalysis
import app.track.core.parser.Categories
import app.track.core.parser.ReviewSuggestionKind
import app.track.core.parser.TextTransactionCandidate
import app.track.core.parser.TextTxDirection
import java.time.LocalDate

/** Values the Add sheet takes from a parsed SMS, email or shared text. */
internal data class ManualPasteFill(
    val kind: ManualTxKind,
    val amountText: String,
    val note: String,
    val date: LocalDate,
    val category: String?,
    val sourceEntry: String,
    val sourcePan: String?,
    val sourceIsCard: Boolean,
    val message: String,
    val reference: String? = null,
)

internal fun manualSourceLabel(entry: String, pan: String?, isCard: Boolean): String {
    val base = if (isCard && !entry.endsWith("Card", ignoreCase = true)) "$entry Card" else entry
    return if (pan != null) "$base ••${pan.takeLast(4)}" else base
}

private fun entryMatches(entry: String, source: String): Boolean =
    entry.equals(source, ignoreCase = true) ||
        entry.contains(source, ignoreCase = true) ||
        source.contains(entry, ignoreCase = true)

internal fun manualPasteFill(
    candidate: TextTransactionCandidate,
    accountOptions: List<AccountFilterOption>,
): ManualPasteFill {
    val kind = when (candidate.direction) {
        TextTxDirection.SPEND -> ManualTxKind.SPEND
        TextTxDirection.INCOME -> ManualTxKind.INCOME
        TextTxDirection.TRANSFER -> ManualTxKind.TRANSFER
    }
    val baseMessage = "Filled ${formatInrPaise(candidate.amountPaise)} · ${candidate.category}"
    val base = ManualPasteFill(
        kind = kind,
        amountText = formatPaiseForInput(candidate.amountPaise),
        note = candidate.payee.orEmpty(),
        date = candidate.date,
        category = candidate.category.takeUnless { it == Categories.UNCATEGORIZED },
        sourceEntry = "Cash",
        sourcePan = null,
        sourceIsCard = false,
        message = baseMessage,
        reference = candidate.reference,
    )
    val last4 = (candidate.accountLast4 ?: candidate.cardLast4)?.filter(Char::isDigit)?.takeLast(4)
    if (candidate.isCard) {
        if (last4 == null && candidate.source == null) return base
        val cardOptions = accountOptions.filterIsInstance<AccountFilterOption.CreditCard>()
        val byLast4 = last4?.let { digits ->
            cardOptions.firstOrNull { option ->
                option.pan?.filter(Char::isDigit)?.takeLast(4) == digits || digits in option.panAliases
            }
        }
        val byName = candidate.source?.let { source ->
            cardOptions.firstOrNull { entryMatches(it.entry, source) }
        }
        val known = byLast4 ?: byName?.takeIf { last4 == null || it.pan == null }
        val entry = known?.entry ?: candidate.source ?: "Card"
        val pan = known?.pan ?: last4
        val sourceLabel = known?.label() ?: manualSourceLabel(entry, pan, isCard = true)
        return base.copy(
            sourceEntry = entry,
            sourcePan = pan,
            sourceIsCard = true,
            message = "$baseMessage · $sourceLabel",
        )
    }

    val source = candidate.source
    if (last4 == null && source == null) return base
    val bankOptions = accountOptions.filterIsInstance<AccountFilterOption.BankAccount>()
    val byLast4 = last4?.let { digits ->
        val matches = bankOptions.filter { option ->
            option.pan?.filter(Char::isDigit)?.takeLast(4) == digits || digits in option.panAliases
        }
        when {
            matches.isEmpty() -> null
            source == null -> matches.firstOrNull()
            else -> matches.firstOrNull { entryMatches(it.entry, source) } ?: matches.singleOrNull()
        }
    }
    val byNameBank = source?.let { name ->
        bankOptions.firstOrNull { entryMatches(it.entry, name) }
    }
    val byNameSource = source?.let { name ->
        accountOptions.filterIsInstance<AccountFilterOption.Source>()
            .firstOrNull { entryMatches(it.entry, name) }
    }
    val knownBank = byLast4 ?: byNameBank?.takeIf { last4 == null || it.pan == null }
    val entry = knownBank?.entry ?: byNameBank?.entry ?: byNameSource?.entry ?: source ?: "Bank"
    val pan = knownBank?.pan ?: last4
    val sourceLabel = knownBank?.label() ?: manualSourceLabel(entry, pan, isCard = false)
    return base.copy(
        sourceEntry = entry,
        sourcePan = pan,
        sourceIsCard = false,
        message = "$baseMessage · $sourceLabel",
    )
}

/**
 * Fill for a shared text. The parser's candidate wins; when it skipped the amount,
 * the classifier's explicit amount still fills the field so the user starts somewhere.
 */
internal fun sharedPasteFill(
    analysis: SharedImportAnalysis,
    accountOptions: List<AccountFilterOption>,
    today: LocalDate = LocalDate.now(),
): ManualPasteFill? {
    analysis.candidate?.let { return manualPasteFill(it, accountOptions) }
    val amount = analysis.suggestion.amountPaise ?: return null
    return manualPasteFill(
        candidate = TextTransactionCandidate(
            amountPaise = amount,
            direction = when (analysis.suggestion.kind) {
                ReviewSuggestionKind.INCOME -> TextTxDirection.INCOME
                else -> TextTxDirection.SPEND
            },
            date = today,
            payee = null,
            category = Categories.UNCATEGORIZED,
        ),
        accountOptions = accountOptions,
    )
}
