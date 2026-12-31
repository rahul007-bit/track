package app.track.app.ui.split

import app.track.app.SplitInviteNotice
import app.track.app.SplitJoinCandidate
import androidx.compose.runtime.saveable.Saver

internal data class SplitPersonWithPhone(
    val name: String,
    val phoneNational: String = "",
)

internal fun encodeSplitPersonList(people: List<SplitPersonWithPhone>): ArrayList<String> =
    ArrayList(people.map { "${it.name}\u0000${it.phoneNational}" })

internal fun decodeSplitPersonList(values: List<String>): List<SplitPersonWithPhone> =
    values.map { value ->
        val split = value.indexOf('\u0000')
        if (split < 0) SplitPersonWithPhone(value) else SplitPersonWithPhone(
            name = value.substring(0, split),
            phoneNational = value.substring(split + 1),
        )
    }

internal val SplitPersonListSaver: Saver<List<SplitPersonWithPhone>, ArrayList<String>> = Saver(
    save = { people -> encodeSplitPersonList(people) },
    restore = { values -> decodeSplitPersonList(values) },
)

internal const val SPLIT_FOREIGN_PHONE_MESSAGE = "Only +91 numbers can be invited."
internal const val SPLIT_BAD_PHONE_MESSAGE = "Enter a 10-digit phone number."
internal const val SPLIT_CONTACT_UNREADABLE_MESSAGE = "Couldn't read that contact. Type the number instead."
internal const val SPLIT_OWN_PHONE_MESSAGE = "That's your own number."
internal const val SPLIT_DUPLICATE_PHONE_MESSAGE = "Already added."
internal const val SPLIT_INVITE_PENDING_LINE_SUFFIX = "Invite will be sent"

internal data class SplitContactPhone(
    val national: String? = null,
    val error: String? = null,
)

/** Accepts Indian numbers from contacts: spaces/punctuation, 0 prefix, +91 or 91 prefix. */
internal fun parseSplitContactPhone(raw: String): SplitContactPhone {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return SplitContactPhone(error = SPLIT_BAD_PHONE_MESSAGE)
    val digits = trimmed.filter(Char::isDigit)
    if (trimmed.startsWith("+")) {
        if (digits.isEmpty() || "91".startsWith(digits)) return SplitContactPhone(error = SPLIT_BAD_PHONE_MESSAGE)
        if (!digits.startsWith("91")) return SplitContactPhone(error = SPLIT_FOREIGN_PHONE_MESSAGE)
        if (digits.length != 12) return SplitContactPhone(error = SPLIT_BAD_PHONE_MESSAGE)
        return SplitContactPhone(national = digits.drop(2))
    }
    if (trimmed.startsWith("00")) {
        if (digits.startsWith("0091")) {
            if (digits.length == 14) return SplitContactPhone(national = digits.drop(4))
            return SplitContactPhone(error = SPLIT_BAD_PHONE_MESSAGE)
        }
        if (digits.length >= 3) return SplitContactPhone(error = SPLIT_FOREIGN_PHONE_MESSAGE)
        return SplitContactPhone(error = SPLIT_BAD_PHONE_MESSAGE)
    }
    val national = when {
        digits.length == 10 -> digits
        digits.length == 11 && digits.startsWith("0") -> digits.drop(1)
        digits.length == 12 && digits.startsWith("91") -> digits.drop(2)
        else -> null
    }
    return if (national != null) {
        SplitContactPhone(national = national)
    } else {
        SplitContactPhone(error = SPLIT_BAD_PHONE_MESSAGE)
    }
}

/** Keeps a pasted +91/00 number readable while it is incomplete, rejects foreign ones plainly. */
internal fun splitPhoneFieldUpdate(raw: String): Pair<String, String?> {
    val trimmed = raw.trim()
    if (trimmed.startsWith("+") || trimmed.startsWith("00")) {
        val parsed = parseSplitContactPhone(trimmed)
        if (parsed.national != null) return parsed.national to null
        if (parsed.error == SPLIT_FOREIGN_PHONE_MESSAGE) return "" to parsed.error
        return trimmed.take(16) to null
    }
    return splitPhoneInput(trimmed) to null
}

internal fun splitPhoneFieldNational(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.startsWith("+") || trimmed.startsWith("00")) {
        val parsed = parseSplitContactPhone(trimmed)
        return parsed.national.orEmpty()
    }
    return splitPhoneInput(trimmed)
}

internal fun splitPhonePretty(national: String): String =
    if (national.length == 10) "${national.take(5)} ${national.drop(5)}" else national

internal fun splitPhoneE164(national: String): String? =
    national.takeIf { it.length == 10 && it.all(Char::isDigit) }?.let { "+91$it" }

internal fun splitPhoneInviteListLine(national: String): String =
    "${splitPhonePretty(national)} · $SPLIT_INVITE_PENDING_LINE_SUFFIX"

internal fun splitPersonPhoneError(
    raw: String,
    existingE164: Collection<String>,
    ownPhoneE164: String?,
): String? {
    if (raw.isBlank()) return null
    val parsed = parseSplitContactPhone(raw)
    if (parsed.error != null) return parsed.error
    val e164 = splitPhoneE164(parsed.national.orEmpty()) ?: return SPLIT_BAD_PHONE_MESSAGE
    if (ownPhoneE164 != null && ownPhoneE164 == e164) return SPLIT_OWN_PHONE_MESSAGE
    if (e164 in existingE164) return SPLIT_DUPLICATE_PHONE_MESSAGE
    return null
}

internal fun splitPersonPhoneErrorNational(
    national: String,
    existingE164: Collection<String>,
    ownPhoneE164: String?,
): String? {
    if (national.isBlank()) return null
    if (national.length != 10 || !national.all(Char::isDigit)) return SPLIT_BAD_PHONE_MESSAGE
    return splitPersonPhoneError(national, existingE164, ownPhoneE164)
}

internal data class SplitChooseMemberCopy(
    val title: String,
    val candidateRows: List<String>,
    val newRow: String,
)

internal fun splitChooseMemberCopy(candidates: List<SplitJoinCandidate>): SplitChooseMemberCopy {
    val names = candidates.map { it.name.trim().ifEmpty { "Someone" } }
    return if (candidates.size == 1) {
        SplitChooseMemberCopy(
            title = "Are you ${names.single()}?",
            candidateRows = listOf("Yes, that's me"),
            newRow = "I'm someone new",
        )
    } else {
        SplitChooseMemberCopy(
            title = "Which one is you?",
            candidateRows = names,
            newRow = "I'm someone new",
        )
    }
}

internal fun encodeSplitJoinCandidates(candidates: List<SplitJoinCandidate>?): ArrayList<String> {
    val values = ArrayList<String>()
    if (candidates == null) {
        values += "0"
    } else {
        values += "1"
        values += candidates.size.toString()
        candidates.forEach { candidate ->
            values += candidate.id
            values += candidate.name
        }
    }
    return values
}

internal fun decodeSplitJoinCandidates(values: List<String>): List<SplitJoinCandidate>? {
    if (values.firstOrNull() != "1") return null
    val count = values.getOrNull(1)?.toIntOrNull() ?: return null
    val restored = ArrayList<SplitJoinCandidate>(count)
    var index = 2
    repeat(count) {
        val id = values.getOrNull(index) ?: return null
        val name = values.getOrNull(index + 1) ?: return null
        restored += SplitJoinCandidate(id, name)
        index += 2
    }
    return restored
}

internal val SplitJoinCandidatesSaver: Saver<List<SplitJoinCandidate>?, ArrayList<String>> = Saver(
    save = { candidates -> encodeSplitJoinCandidates(candidates) },
    restore = { values -> decodeSplitJoinCandidates(values) },
)

internal fun encodeSplitInviteNotice(notice: SplitInviteNotice?): ArrayList<String>? =
    if (notice == null) null else arrayListOf(if (notice.isError) "1" else "0", notice.message)

internal fun decodeSplitInviteNotice(values: List<String>): SplitInviteNotice? =
    if (values.size != 2) null else SplitInviteNotice(values[1], isError = values[0] == "1")

internal val SplitInviteNoticeSaver: Saver<SplitInviteNotice?, ArrayList<String>> = Saver(
    save = { notice -> encodeSplitInviteNotice(notice) },
    restore = { values -> decodeSplitInviteNotice(values) },
)
