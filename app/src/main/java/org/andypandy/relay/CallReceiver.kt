package org.andypandy.relay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Texts a missed call (RINGING then IDLE, never OFFHOOK) when "Missed calls too" is on. */
class CallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) {
            return
        }
        val app = context.applicationContext
        val pending = goAsync()
        Forwarder.scope.launch {
            try {
                handle(app, intent)
            } catch (e: Exception) {
                // Never crash the receiver.
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun handle(context: Context, intent: Intent) {
        val stored = SettingsStore.get(context)
        if (!stored.missedCalls) {
            return
        }
        val event = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        @Suppress("DEPRECATION")
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
        val (slot, subId) = Forwarder.simOf(context, intent)
        val missed = lock.withLock {
            val step = callStep(SettingsStore.callState(context), event, number, slot)
            SettingsStore.setCallState(context, step.state)
            step.missed
        } ?: return
        val settings = Forwarder.effectiveSettings(context, stored)
        val caller = callerOf(missed.number)
        val roaming = Forwarder.isRoaming(context, subId)
        val decision = decideCall(settings, caller, missed.slot, Forwarder.limits, roaming)
        val n = missed.slot ?: settings.slot
        Forwarder.apply(context, decision, settings, n, subId, MISSED_CALL, caller, Kind.CALL)
    }

    private companion object {
        val lock = Mutex()
    }
}
