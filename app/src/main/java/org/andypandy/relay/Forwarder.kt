package org.andypandy.relay

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** A SIM in use: [slot] is 1-based. */
data class Sim(val slot: Int, val subId: Int, val carrier: String)

/** The one send path: forwards, missed calls, retries and test texts all go through here. */
object Forwarder {
    const val EXTRA_ID = "org.andypandy.relay.ID"
    const val EXTRA_LINE = "org.andypandy.relay.LINE"
    const val EXTRA_KEY = "org.andypandy.relay.KEY"
    const val EXTRA_ATTEMPT = "org.andypandy.relay.ATTEMPT"

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val limits = SafetyLimits()
    private val lastId = AtomicLong(0L)

    /**
     * Logs a new entry (every line `sending`), then sends it. With no [targets] it only logs
     * the entry and its [note] (a skipped text). [subject] is the rendered email subject.
     */
    suspend fun forward(
        context: Context,
        slot: Int,
        subId: Int,
        sender: String,
        body: String,
        text: String,
        targets: List<Target>,
        kind: Kind = Kind.SMS,
        note: String = "",
        subject: String = "",
    ) {
        val now = System.currentTimeMillis()
        val deliveries = targets.map { deliveryOf(it, Status.SENDING, now) }
        val id = newId(now)
        val entry = LogEntry(id, now, slot, subId, sender, body, text, deliveries, kind = kind)
        ActivityLog.add(context, entry.copy(note = note, subject = subject))
        dispatch(context, id, targets.map { it.key }.toSet())
    }

    /** Forwards or logs what [decide] or [decideCall] returned for one received text or call. */
    suspend fun apply(
        context: Context,
        decision: Decision,
        settings: Settings,
        slot: Int,
        subId: Int,
        sender: String,
        body: String,
        kind: Kind,
    ) {
        val (targets, note) = when (decision) {
            is Decision.Skip -> return
            is Decision.Forward -> decision.targets to decision.note
            is Decision.Note -> emptyList<Target>() to decision.note
        }
        val now = System.currentTimeMillis()
        val text = renderText(settings, slot, sender, body, now)
        val subject = renderSubject(settings, slot, sender, body, now)
        forward(context, slot, subId, sender, body, text, targets, kind, note, subject)
    }

    /** Logs an entry that failed before it could be sent (the receiver never crashes). */
    suspend fun logFailure(
        context: Context,
        slot: Int,
        sender: String,
        body: String,
        targets: List<Target>,
    ) {
        val now = System.currentTimeMillis()
        val deliveries = targets.map { deliveryOf(it, Status.FAILED, now) }
        val text = formatForward(slot, sender, body)
        val id = newId(now)
        val entry = LogEntry(id, now, slot, -1, sender, body, text, deliveries, true)
        ActivityLog.add(context, entry)
        Alerts.failed(context, id)
    }

    /** Re-sends an entry to its failed destinations only. */
    suspend fun retry(context: Context, id: Long) {
        ActivityLog.load(context)
        val entry = ActivityLog.find(id) ?: return
        val now = System.currentTimeMillis()
        val busy = Mailer.busyIds(context)
        val keys = retryTargets(entry, now, busy).map { it.key }.toSet()
        if (keys.isEmpty()) {
            return
        }
        ActivityLog.update(context, id) { restartLines(it, keys, now) }
        dispatch(context, id, keys)
    }

    /** `Send a test text`: SMS lines only. */
    suspend fun sendTest(context: Context) {
        val settings = effectiveSettings(context, SettingsStore.get(context))
        test(context, settings, smsTargets(settings))
    }

    /** `Send a test text` from the number dialog: only that number, on or off. */
    suspend fun sendTestLine(context: Context, phoneId: Int) {
        val settings = effectiveSettings(context, SettingsStore.get(context))
        val index = settings.phones.indexOfFirst { it.id == phoneId }
        val phone = settings.phones.getOrNull(index)
        if (phone == null || phone.number.isEmpty()) {
            return
        }
        test(context, settings, listOf(phoneTarget(phone, index + 1)))
    }

    /**
     * `Send a test email`: to the address [recipientId] only, on or off; without one, to every
     * address that is on. Nothing when no way to send is set up.
     */
    suspend fun sendTestEmail(context: Context, recipientId: Int? = null) {
        val settings = effectiveSettings(context, SettingsStore.get(context))
        if (!settings.email.configured) {
            return
        }
        val chosen = if (recipientId == null) {
            settings.emails.filter { it.active }
        } else {
            settings.emails.filter { it.id == recipientId }
        }
        test(context, settings, chosen.map { emailTarget(it) })
    }

    private suspend fun test(context: Context, settings: Settings, targets: List<Target>) {
        if (targets.isEmpty()) {
            return
        }
        val sim = activeSims(context).firstOrNull { it.slot == settings.slot }
        val text = "Relay test from SIM ${settings.slot}"
        val subId = sim?.subId ?: -1
        forward(context, settings.slot, subId, "Relay test", text, text, targets, Kind.TEST)
    }

    /** `Send a test` in the devices sheet: my devices only, when signed in. */
    suspend fun sendTestDevices(context: Context) {
        val settings = effectiveSettings(context, SettingsStore.get(context))
        if (!settings.devices.configured) {
            return
        }
        test(context, settings, listOf(Target(DEVICES_LINE, "")))
    }

    /** SMS goes out now; email and my devices go to WorkManager (no sockets here). */
    private suspend fun dispatch(context: Context, id: Long, keys: Set<String>) {
        val chosen = ActivityLog.find(id)?.deliveries.orEmpty().filter { it.key in keys }
        val sms = chosen.filter { isSmsLine(it.line) }.map { it.key }.toSet()
        if (sms.isNotEmpty()) {
            send(context, id, sms)
        }
        for (queued in chosen.filter { isQueuedLine(it.line) }) {
            val attempt = queued.attempt
            try {
                if (queued.line == EMAIL_LINE) {
                    Mailer.enqueue(context, id, queued.key, attempt)
                } else {
                    DevicePusher.enqueue(context, id, attempt)
                }
            } catch (e: Exception) {
                ActivityLog.update(context, id) {
                    withQueuedResult(it, queued.key, attempt, false, "Could not queue")
                }
                Alerts.failed(context, id)
            }
        }
    }

    private suspend fun send(context: Context, id: Long, lines: Set<String>) {
        val entry = ActivityLog.find(id) ?: return
        try {
            val manager = smsManager(context, entry.subId)
            val parts = manager.divideMessage(entry.text)
            ActivityLog.update(context, id) { e ->
                val updated = e.deliveries.map {
                    if (it.key in lines) it.copy(parts = parts.size) else it
                }
                e.copy(deliveries = updated)
            }
            val current = ActivityLog.find(id) ?: return
            for (delivery in current.deliveries.filter { it.key in lines }) {
                try {
                    val intents = parts.indices.map { sentIntent(context, id, delivery, it) }
                    val sentIntents = ArrayList(intents)
                    val to = delivery.number
                    manager.sendMultipartTextMessage(to, null, parts, sentIntents, null)
                } catch (e: Exception) {
                    markFailed(context, id, setOf(delivery.key))
                }
            }
        } catch (e: Exception) {
            markFailed(context, id, lines)
        }
    }

    private suspend fun markFailed(context: Context, id: Long, lines: Set<String>) {
        ActivityLog.update(context, id) { e ->
            val updated = e.deliveries.map {
                val failed = it.copy(status = Status.FAILED, error = "Could not send")
                if (it.key in lines) failed else it
            }
            e.copy(deliveries = updated)
        }
        Alerts.failed(context, id)
    }

    private fun sentIntent(
        context: Context,
        id: Long,
        delivery: Delivery,
        part: Int,
    ): PendingIntent {
        // The path keeps every part of every destination a distinct PendingIntent.
        val path = "$id/${delivery.key}/${delivery.attempt}/$part"
        val intent = Intent(context, SentReceiver::class.java)
            .setData(Uri.parse("relay://sent/$path"))
            .putExtra(EXTRA_ID, id)
            .putExtra(EXTRA_KEY, delivery.key)
            .putExtra(EXTRA_ATTEMPT, delivery.attempt)
        val code = (id * 31 + delivery.key.hashCode() + delivery.attempt * 100 + part).toInt()
        return PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    /** A log id: the time, made unique within this process. */
    fun newId(now: Long): Long = lastId.updateAndGet { maxOf(it + 1, now) }

    private fun smsManager(context: Context, subId: Int): SmsManager {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val base = context.getSystemService(SmsManager::class.java)
            return if (subId >= 0) base.createForSubscriptionId(subId) else base
        }
        @Suppress("DEPRECATION")
        return if (subId >= 0) {
            SmsManager.getSmsManagerForSubscriptionId(subId)
        } else {
            SmsManager.getDefault()
        }
    }

    // SIM lookups. They need READ_PHONE_STATE; without it they return nothing.

    fun activeSims(context: Context): List<Sim> {
        val granted = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            return emptyList()
        }
        return try {
            val manager = context.getSystemService(SubscriptionManager::class.java)
            val infos = manager?.activeSubscriptionInfoList.orEmpty()
            infos.filter { it.simSlotIndex >= 0 }
                .map { Sim(it.simSlotIndex + 1, it.subscriptionId, carrierOf(it.carrierName)) }
                .sortedBy { it.slot }
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    private fun telephony(context: Context, subId: Int): TelephonyManager? {
        val base = context.getSystemService(TelephonyManager::class.java) ?: return null
        return if (subId >= 0) base.createForSubscriptionId(subId) else base
    }

    /** Whether the SIM [subId] is roaming now. Unknown counts as not roaming. */
    fun isRoaming(context: Context, subId: Int): Boolean {
        return runCatching { telephony(context, subId)?.isNetworkRoaming == true }
            .getOrDefault(false)
    }

    /** Network, SIM and locale country for the number dialog's default and suggestions. */
    fun countryHints(context: Context, subId: Int): CountryHints {
        val manager = runCatching { telephony(context, subId) }.getOrNull()
        val network = runCatching { manager?.networkCountryIso }.getOrNull()
        val sim = runCatching { manager?.simCountryIso }.getOrNull()
        val locale = context.resources.configuration.locales[0].country
        return CountryHints(network, sim, locale)
    }

    private fun carrierOf(name: CharSequence?): String = name?.toString()?.trim().orEmpty()

    /** With exactly one active SIM, that SIM's slot is the chosen slot. */
    fun effectiveSettings(context: Context, settings: Settings): Settings {
        val sims = activeSims(context)
        if (sims.size == 1) {
            return settings.copy(slot = sims[0].slot)
        }
        return settings
    }

    /** Reads (1-based slot or null, subscription id or -1) from an SMS or phone-state intent. */
    fun simOf(context: Context, intent: Intent): Pair<Int?, Int> {
        var subId = intent.getIntExtra("subscription", -1)
        if (subId < 0) {
            subId = intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1)
        }
        var slotIndex = intent.getIntExtra("android.telephony.extra.SLOT_INDEX", -1)
        if (slotIndex < 0 && subId >= 0) {
            slotIndex = activeSims(context).firstOrNull { it.subId == subId }?.slot?.minus(1) ?: -1
        }
        val slot = if (slotIndex >= 0) slotIndex + 1 else null
        return slot to subId
    }
}
