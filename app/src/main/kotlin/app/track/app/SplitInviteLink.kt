package app.track.app

import java.net.URI
import java.util.Locale

const val SPLIT_INVITE_HOST = "track-split.rahulnixonbit.workers.dev"
const val SPLIT_INVITE_CODE_LENGTH = 22

fun isValidSplitInviteCode(code: String): Boolean =
    code.length == SPLIT_INVITE_CODE_LENGTH && code.all { ch ->
        ch in '0'..'9' || ch in 'a'..'z' || ch in 'A'..'Z'
    }

/**
 * Reads the 22-char invite code from `track://join/<code>` or
 * `https://track-split.rahulnixonbit.workers.dev/i/<code>`. Anything else is null.
 */
fun splitInviteCodeFromUri(uri: String?): String? {
    val text = uri?.trim()
    if (text.isNullOrBlank()) return null
    val parsed = runCatching { URI(text) }.getOrNull() ?: return null
    if (parsed.rawQuery != null || parsed.rawFragment != null || parsed.userInfo != null || parsed.port != -1) {
        return null
    }
    val scheme = parsed.scheme?.lowercase(Locale.ROOT)
    val host = parsed.host?.lowercase(Locale.ROOT)
    val path = parsed.path.orEmpty()
    val code = when {
        scheme == "track" && host == "join" && path.startsWith("/") -> path.substring(1)
        scheme == "https" && host == SPLIT_INVITE_HOST && path.startsWith("/i/") -> path.substring(3)
        else -> null
    } ?: return null
    if (code.contains('/')) return null
    return code.takeIf(::isValidSplitInviteCode)
}
