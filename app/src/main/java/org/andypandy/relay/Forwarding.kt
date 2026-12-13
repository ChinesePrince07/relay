package org.andypandy.relay

// Pure forwarding rules. No Android types in this file, so it runs in plain JVM unit tests.

enum class Mode { ALL, CODES, SENDERS }

/**
 * A delivery's kind. Old entries used 1 and 2 for the two SMS lines; every new SMS delivery
 * uses [SMS_LINE] and the destination id tells them apart.
 */
const val SMS_LINE = 1
const val EMAIL_LINE = 3
const val DEVICES_LINE = 4
const val DEFAULT_SMTP_HOST = "smtp.gmail.com"
const val DEFAULT_SMTP_PORT = 465

/** How email is sent. NONE until one of the three ways is set up. */
enum class EmailMethod { NONE, GOOGLE, RELAY, SMTP }

/**
 * How email is sent, shared by every address in the list. Secrets never live here, only
 * whether one is saved. [from] is the Google account for GOOGLE (empty otherwise).
 */
data class Email(
    val enabled: Boolean = false,
    val method: EmailMethod = EmailMethod.NONE,
    val from: String = "",
    val host: String = DEFAULT_SMTP_HOST,
    val port: Int = DEFAULT_SMTP_PORT,
    val user: String = "",
    val hasPassword: Boolean = false,
    val hasToken: Boolean = false,
) {
    val configured: Boolean
        get() = when (method) {
            EmailMethod.NONE -> false
            EmailMethod.GOOGLE -> from.isNotBlank()
            EmailMethod.RELAY -> hasToken
            EmailMethod.SMTP -> host.isNotBlank() && user.isNotBlank() && hasPassword
        }
    val active: Boolean get() = enabled && configured
}

/**
 * `My devices`. [account] is the signed-in Google address, set once this phone is registered;
 * [enabled] is `Send texts from this phone`, [show] is `Show texts from other devices`.
 * [deviceId] is random and kept for this install; [count] is the last known number of devices.
 */
data class Devices(
    val account: String = "",
    val deviceId: String = "",
    val name: String = "",
    val enabled: Boolean = false,
    val show: Boolean = false,
    val count: Int = 0,
) {
    val configured: Boolean get() = account.isNotBlank() && deviceId.isNotBlank()
    val active: Boolean get() = enabled && configured
}

/**
 * The stored method. Settings saved before methods existed have no method key: any saved
 * SMTP username or password means that setup is SMTP, so it keeps working after the update.
 */
fun storedMethod(raw: String?, smtpUser: String, hasPassword: Boolean): EmailMethod {
    val parsed = raw?.let { runCatching { EmailMethod.valueOf(it) }.getOrNull() }
    if (parsed != null) {
        return parsed
    }
    return if (smtpUser.isNotEmpty() || hasPassword) EmailMethod.SMTP else EmailMethod.NONE
}

data class Settings(
    val on: Boolean = true,
    val mode: Mode = Mode.ALL,
    val senders: String = "",
    val phones: List<Phone> = emptyList(),
    val emails: List<Recipient> = emptyList(),
    val email: Email = Email(),
    val slot: Int = 1,
    val missedCalls: Boolean = false,
    val look: String = "material",
    /** Launcher icon per look, [ICON_A] or [ICON_B]. */
    val iconMaterial: String = ICON_A,
    val iconGlyph: String = ICON_A,
    val textWhileRoaming: Boolean = true,
    val onlyWords: String = "",
    val neverWords: String = "",
    val textFormat: String = DEFAULT_TEXT_FORMAT,
    val subjectFormat: String = DEFAULT_SUBJECT_FORMAT,
    val notifyFailures: Boolean = false,
    val devices: Devices = Devices(),
)

/**
 * One destination: [line] is its kind, [SMS_LINE], [EMAIL_LINE] ([number] holds the address
 * then) or [DEVICES_LINE] ([number] is empty). [dest] is the destination id (empty for my
 * devices) and [name] its display name at send time.
 */
data class Target(
    val line: Int,
    val number: String,
    val dest: String = "",
    val name: String = "",
) {
    val isSms: Boolean get() = isSmsLine(line)
    val key: String get() = deliveryKey(dest, line)
}

fun isSmsLine(line: Int): Boolean = line == 1 || line == 2

/** What tells deliveries apart: the destination id, or `line{n}` in entries made before ids. */
fun deliveryKey(dest: String, line: Int): String = dest.ifEmpty { "line$line" }

sealed interface Decision {
    /** Not logged: the rule does not want this text. */
    data class Skip(val reason: String) : Decision

    /** Sent to [targets]; [note] is a muted line on the entry (empty for none). */
    data class Forward(val targets: List<Target>, val note: String = "") : Decision

    /** Logged with no deliveries and [note], never counted as failed. */
    data class Note(val note: String) : Decision
}

private val CODE = Regex("""(?<!\d)\d{4,8}(?!\d)""")
private val PHONE_CHARS = Regex("""\+?[\d\s\-()]+""")

fun digitsOf(text: String): String = text.filter { it.isDigit() }

/** Same number when the last 10 digits match (or all digits, when shorter). */
fun sameNumber(a: String, b: String): Boolean {
    val da = digitsOf(a)
    val db = digitsOf(b)
    if (da.isEmpty() || db.isEmpty()) {
        return false
    }
    return da.takeLast(10) == db.takeLast(10)
}

fun hasCode(body: String): Boolean = CODE.containsMatchIn(body)

/** Entries are comma-separated. Digit entries compare as numbers, text entries as substrings. */
fun senderMatches(entries: String, sender: String): Boolean {
    val list = entries.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    return list.any { entry ->
        val isNumber = PHONE_CHARS.matches(entry) && digitsOf(entry).isNotEmpty()
        if (isNumber) {
            sameNumber(entry, sender)
        } else {
            sender.contains(entry, ignoreCase = true)
        }
    }
}

/** Enabled and configured destinations, in dot order: numbers, addresses, my devices. */
fun activeTargets(settings: Settings): List<Target> {
    val sms = settings.phones.mapIndexedNotNull { index, phone ->
        if (phone.active) phoneTarget(phone, index + 1) else null
    }
    val email = if (settings.email.active) {
        settings.emails.filter { it.active }.map { emailTarget(it) }
    } else {
        emptyList()
    }
    val devices = Target(DEVICES_LINE, "").takeIf { settings.devices.active }
    return sms + email + listOfNotNull(devices)
}

fun phoneTarget(phone: Phone, position: Int): Target {
    return Target(SMS_LINE, phone.number, phoneKey(phone.id), phoneName(phone, position))
}

fun emailTarget(recipient: Recipient): Target {
    return Target(EMAIL_LINE, recipient.address, emailKey(recipient.id), recipient.address)
}

fun smsTargets(settings: Settings): List<Target> = activeTargets(settings).filter { it.isSms }

/**
 * Home is ready when texts can be read, at least one destination is active, and SEND_SMS is
 * granted if an SMS line is among them.
 */
fun isReady(settings: Settings, receive: Boolean, send: Boolean): Boolean {
    val targets = activeTargets(settings)
    val needsSend = targets.any { it.isSms }
    return receive && targets.isNotEmpty() && (send || !needsSend)
}

/** A null slot means the SIM could not be determined: treat it as matching. */
fun slotMatches(settings: Settings, slot: Int?): Boolean = slot == null || slot == settings.slot

/**
 * [limits] are the always-on safety limits (null only in tests of the rule itself); [roaming]
 * is whether the receiving SIM is roaming now.
 */
fun decide(
    settings: Settings,
    sender: String,
    body: String,
    slot: Int?,
    limits: SafetyLimits? = null,
    roaming: Boolean = false,
): Decision {
    if (!settings.on) {
        return Decision.Skip("off")
    }
    if (!slotMatches(settings, slot)) {
        return Decision.Skip("other SIM")
    }
    val loop = settings.phones.any { it.number.isNotEmpty() && sameNumber(it.number, sender) }
    if (loop) {
        return Decision.Skip("loop")
    }
    if (settings.mode == Mode.CODES && !hasCode(body)) {
        return Decision.Skip("no code")
    }
    if (settings.mode == Mode.SENDERS && !senderMatches(settings.senders, sender)) {
        return Decision.Skip("sender not listed")
    }
    if (!wordsAllow(settings.onlyWords, settings.neverWords, sender, body)) {
        return Decision.Skip("words")
    }
    val targets = activeTargets(settings)
    if (targets.isEmpty()) {
        return Decision.Skip("no destination")
    }
    return limitAndRoam(settings, targets, sender, body, limits, roaming)
}

/** A missed call: the switch, SIM and destinations, then the same limits and roaming rule. */
fun decideCall(
    settings: Settings,
    caller: String,
    slot: Int?,
    limits: SafetyLimits?,
    roaming: Boolean,
): Decision {
    if (!settings.on || !slotMatches(settings, slot)) {
        return Decision.Skip("off or other SIM")
    }
    val targets = activeTargets(settings)
    if (targets.isEmpty()) {
        return Decision.Skip("no destination")
    }
    return limitAndRoam(settings, targets, MISSED_CALL, caller, limits, roaming)
}

private fun limitAndRoam(
    settings: Settings,
    targets: List<Target>,
    sender: String,
    body: String,
    limits: SafetyLimits?,
    roaming: Boolean,
): Decision {
    val limited = limits?.check(sender, body)
    if (limited != null) {
        return Decision.Note(limited)
    }
    if (!roaming || settings.textWhileRoaming || targets.none { it.isSms }) {
        return Decision.Forward(targets)
    }
    val kept = targets.filterNot { it.isSms }
    if (kept.isEmpty()) {
        return Decision.Note(NOTE_ROAMING)
    }
    return Decision.Forward(kept, NOTE_ROAMING)
}

const val MISSED_CALL = "Missed call"

fun formatForward(slot: Int, sender: String, body: String): String = "SIM $slot / $sender\n$body"

fun callerOf(number: String?): String = if (number.isNullOrBlank()) "Unknown caller" else number

fun formatMissedCall(slot: Int, number: String?): String {
    return formatForward(slot, MISSED_CALL, callerOf(number))
}

/** Status line under the big ON / OFF, as in the prototype's renderVals(). */
fun statusLine(settings: Settings, ready: Boolean): String {
    if (!ready) {
        return "Finish setup to start forwarding."
    }
    if (!settings.on) {
        return "Paused. Texts stay on this phone."
    }
    val sim = "SIM ${settings.slot}"
    val count = activeTargets(settings).size
    return when (count) {
        0 -> "No destination picked yet."
        1 -> "$sim texts go to one destination."
        else -> "$sim texts go to $count destinations."
    }
}

// Missed-call state machine. Android sends RINGING twice (with and without the number).

enum class CallPhase { IDLE, RINGING, OFFHOOK }

data class CallState(
    val phase: CallPhase = CallPhase.IDLE,
    val number: String? = null,
    val slot: Int? = null,
)

data class MissedCall(val number: String?, val slot: Int?)

data class CallStep(val state: CallState, val missed: MissedCall?)

/** [event] is one of "RINGING", "OFFHOOK", "IDLE" (TelephonyManager.EXTRA_STATE values). */
fun callStep(state: CallState, event: String, number: String?, slot: Int?): CallStep {
    return when (event) {
        "RINGING" -> {
            if (state.phase == CallPhase.RINGING) {
                val merged = state.copy(
                    number = state.number ?: number?.takeIf { it.isNotBlank() },
                    slot = state.slot ?: slot,
                )
                CallStep(merged, null)
            } else {
                val ringing = CallState(CallPhase.RINGING, number?.takeIf { it.isNotBlank() }, slot)
                CallStep(ringing, null)
            }
        }
        "OFFHOOK" -> CallStep(CallState(CallPhase.OFFHOOK), null)
        "IDLE" -> {
            val missed = if (state.phase == CallPhase.RINGING) {
                MissedCall(state.number, state.slot)
            } else {
                null
            }
            CallStep(CallState(), missed)
        }
        else -> CallStep(state, null)
    }
}
