package app.track.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * No-UI share target: shares land here instead of MainActivity so they never start track inside
 * the sender's task. The shared text is forwarded to MainActivity in track's own task and this
 * activity finishes without ever appearing in Recents.
 */
class ShareReceiverActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = intent
        if (ShareIntake.read(incoming) != null) {
            startActivity(forwardShareIntent(incoming))
        }
        finish()
    }

    private fun forwardShareIntent(incoming: Intent): Intent =
        Intent(incoming).apply {
            setClass(this@ShareReceiverActivity, MainActivity::class.java)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
}
