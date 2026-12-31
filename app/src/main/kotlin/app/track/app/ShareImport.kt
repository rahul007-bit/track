package app.track.app

import app.track.core.parser.ReviewSuggester
import app.track.core.parser.ReviewSuggestion
import app.track.core.parser.ReviewSuggestionKind
import app.track.core.parser.TextTransactionCandidate
import app.track.core.parser.TextTransactionParser

/**
 * Cleans text handed over by a share target before the Add sheet sees it.
 * Kept free of Android types so the normalization stays unit-testable; the
 * intent reading and HTML conversion live in [ShareIntake].
 */
internal object SharedText {
    const val MAX_LENGTH = 4000

    fun compose(
        subject: String?,
        body: String?,
        html: Boolean,
        htmlToPlain: (String) -> String = { it },
    ): String? {
        val raw = body?.takeIf { it.isNotBlank() } ?: return null
        val plain = if (html) htmlToPlain(raw) else raw
        val normalized = normalize(plain)
        if (normalized.isEmpty()) return null
        val cleanSubject = normalize(subject.orEmpty())
        val merged = if (cleanSubject.isEmpty() || normalized.startsWith(cleanSubject, ignoreCase = true)) {
            normalized
        } else {
            "$cleanSubject\n\n$normalized"
        }
        return merged.take(MAX_LENGTH).trimEnd().ifEmpty { null }
    }

    fun normalize(text: String): String =
        text.replace('\u00A0', ' ')
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .trim()
            .replace(Regex("\n{3,}"), "\n\n")
}

/** First share wins until the sheet consumes it; a replayed intent never replaces the text. */
internal fun pendingShare(current: String?, candidate: String?): String? =
    current ?: candidate?.takeIf { it.isNotBlank() }

internal const val SHARE_ACTION_SEND = "android.intent.action.SEND"
internal const val SHARE_ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"

/** Picks the first usable text part of a share payload after HTML and subject cleanup. */
internal fun sharedShareText(
    action: String?,
    htmlType: Boolean,
    subject: String?,
    parts: List<String?>,
    htmlToPlain: (String) -> String = { it },
): String? {
    val candidates = when (action) {
        SHARE_ACTION_SEND -> parts.take(1)
        SHARE_ACTION_SEND_MULTIPLE -> parts
        else -> return null
    }
    return candidates.firstNotNullOfOrNull { part ->
        SharedText.compose(
            subject = subject,
            body = part,
            html = htmlType,
            htmlToPlain = htmlToPlain,
        )
    }
}

internal enum class SharedImportOutcome {
    /** The text reads like a real money event; open the sheet with parsed values. */
    TRANSACTION,

    /** An amount but no clear money direction, or no amount at all; open and let the user check. */
    UNCLEAR,

    /** Thinks this is not a money event at all; show the result state, never a blank Add form. */
    NOT_TRANSACTION,
}

internal data class SharedImportAnalysis(
    val text: String,
    val outcome: SharedImportOutcome,
    val suggestion: ReviewSuggestion,
    val candidate: TextTransactionCandidate?,
)

internal fun sharedImportOutcome(kind: ReviewSuggestionKind): SharedImportOutcome = when (kind) {
    ReviewSuggestionKind.SPEND,
    ReviewSuggestionKind.INCOME,
    ReviewSuggestionKind.BILL,
    ReviewSuggestionKind.UPCOMING,
    -> SharedImportOutcome.TRANSACTION

    ReviewSuggestionKind.UNCLEAR -> SharedImportOutcome.UNCLEAR
    ReviewSuggestionKind.NOT_TXN -> SharedImportOutcome.NOT_TRANSACTION
}

internal fun analyzeSharedText(text: String): SharedImportAnalysis {
    val suggestion = ReviewSuggester.suggest(text)
    return SharedImportAnalysis(
        text = text,
        outcome = sharedImportOutcome(suggestion.kind),
        suggestion = suggestion,
        candidate = TextTransactionParser.parse(text),
    )
}

/** Quiet line under the paste field; a filled-amount line wins when the parse produced one. */
internal fun sharedImportNote(outcome: SharedImportOutcome, fillMessage: String?): String? =
    when (outcome) {
        SharedImportOutcome.TRANSACTION -> fillMessage ?: "Check the details."
        SharedImportOutcome.UNCLEAR -> if (fillMessage == null) {
            "Couldn't tell if money came in or went out. Check the amount and details."
        } else {
            "Couldn't tell if money came in or went out. Check the details."
        }
        SharedImportOutcome.NOT_TRANSACTION -> null
    }
