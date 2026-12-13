package org.andypandy.relay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import kotlinx.coroutines.launch

/** Receives every incoming SMS and forwards the ones the rule picks. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) {
            return
        }
        val app = context.applicationContext
        val pending = goAsync()
        Forwarder.scope.launch {
            try {
                handle(app, intent)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun handle(context: Context, intent: Intent) {
        var sender = "Unknown sender"
        var body = ""
        var slot: Int? = null
        var settings: Settings? = null
        try {
            val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent).orEmpty()
            if (messages.isEmpty()) {
                return
            }
            sender = messages[0].displayOriginatingAddress ?: sender
            body = messages.joinToString("") { it.displayMessageBody.orEmpty() }
            val sim = Forwarder.simOf(context, intent)
            slot = sim.first
            settings = Forwarder.effectiveSettings(context, SettingsStore.get(context))
            val roaming = Forwarder.isRoaming(context, sim.second)
            val limits = Forwarder.limits
            val decision = decide(settings, sender, body, slot, limits, roaming)
            val n = slot ?: settings.slot
            Forwarder.apply(context, decision, settings, n, sim.second, sender, body, Kind.SMS)
        } catch (e: Exception) {
            val targets = settings?.let { activeTargets(it) }.orEmpty()
            val n = slot ?: settings?.slot ?: 1
            runCatching { Forwarder.logFailure(context, n, sender, body, targets) }
        }
    }
}
