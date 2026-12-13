package org.andypandy.relay

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.launch

/** Gets one callback per sent SMS part and records sent or failed for that destination. */
class SentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(Forwarder.EXTRA_ID, -1L)
        // Sends queued before destination ids carried only the old line number.
        val line = intent.getIntExtra(Forwarder.EXTRA_LINE, -1)
        val key = intent.getStringExtra(Forwarder.EXTRA_KEY) ?: deliveryKey("", line)
        val attempt = intent.getIntExtra(Forwarder.EXTRA_ATTEMPT, -1)
        if (id < 0 || (line < 0 && !intent.hasExtra(Forwarder.EXTRA_KEY))) {
            return
        }
        val code = resultCode
        val ok = code == Activity.RESULT_OK
        val app = context.applicationContext
        val pending = goAsync()
        Forwarder.scope.launch {
            try {
                ActivityLog.update(app, id) { withSentResult(it, key, attempt, ok, code) }
                if (!ok) {
                    Alerts.failed(app, id)
                }
            } catch (e: Exception) {
                // Nothing else to do: the entry turns failed after the sending timeout.
            } finally {
                pending.finish()
            }
        }
    }
}
