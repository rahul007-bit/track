package app.track.core.parser

object GmailCopy {
    fun relativeTime(msAgo: Long): String {
        val elapsed = msAgo.coerceAtLeast(0L)
        val minutes = elapsed / 60_000L
        return when {
            minutes < 1L -> "just now"
            minutes < 60L -> "$minutes min ago"
            minutes < 24L * 60L -> "${minutes / 60L} h ago"
            else -> "${minutes / (24L * 60L)} d ago"
        }
    }

    fun accountStatus(account: GmailAccountState, nowMs: Long, checking: Boolean = false): String {
        val checked = when {
            checking && account.lastCheckMs <= 0L -> "Reading the last 30 days of bank emails"
            checking -> "Checking now"
            account.lastCheckMs <= 0L -> "Not checked yet"
            else -> "Last checked ${relativeTime(nowMs - account.lastCheckMs)}"
        }
        return when {
            account.needsReconnect -> "Needs reconnect · $checked"
            account.lastError != null && !checking -> "${account.lastError} · $checked"
            else -> "Connected · $checked"
        }
    }

    fun connectionsSummary(state: GmailPrefsState): String = when {
        state.accounts.isEmpty() -> "Gmail not connected"
        state.accounts.any { it.needsReconnect } -> "Gmail needs reconnecting"
        state.accounts.size == 1 -> "Gmail connected"
        else -> "Gmail connected · ${state.accounts.size} accounts"
    }

    fun senderSubtitle(sender: MailSender): String =
        (sender.addresses + sender.domains).joinToString(", ")

    fun suggestionCount(count: Int): String = if (count <= 1) "" else "$count emails"
}
