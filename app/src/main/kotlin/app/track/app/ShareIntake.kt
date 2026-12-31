package app.track.app

import android.content.Intent
import android.text.Html

/** Reads ACTION_SEND text from an Intent. Android-only; the normalization stays in [SharedText]. */
internal object ShareIntake {

    fun read(intent: Intent?): String? {
        intent ?: return null
        val action = intent.action ?: return null
        val parts = when (action) {
            Intent.ACTION_SEND -> listOf(
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
            )
            Intent.ACTION_SEND_MULTIPLE -> intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT)
                ?.mapNotNull { part -> part?.toString() }
                .orEmpty()
            else -> return null
        }
        val html = intent.type?.equals("text/html", ignoreCase = true) == true
        val subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()
        return sharedShareText(
            action = action,
            htmlType = html,
            subject = subject,
            parts = parts,
            htmlToPlain = { source ->
                Html.fromHtml(source, Html.FROM_HTML_MODE_LEGACY).toString()
            },
        )
    }

    /** A re-delivered intent must not open a second sheet, so the carrier text goes away. */
    fun clear(intent: Intent?) {
        intent ?: return
        val action = intent.action ?: return
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return
        intent.removeExtra(Intent.EXTRA_TEXT)
        intent.removeExtra(Intent.EXTRA_SUBJECT)
        intent.action = null
    }
}
