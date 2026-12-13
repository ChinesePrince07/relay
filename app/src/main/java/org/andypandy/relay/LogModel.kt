package org.andypandy.relay

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Activity log data and the pure rules around it (cap, sent results, retry targets).

const val LOG_CAP = 500
const val SENDING_TIMEOUT_MS = 2 * 60 * 1000L

/** Unknown keys are ignored and new fields have defaults, so old log files still load. */
val LOG_JSON = Json { ignoreUnknownKeys = true }

@Serializable
enum class Status { SENDING, SENT, FAILED }

/**
 * What the entry is: it picks the email subject and body. RECEIVED is a text pushed from
 * another of my devices: logged only, never sent anywhere.
 */
@Serializable
enum class Kind { SMS, CALL, TEST, RECEIVED }

/** Destinations sent by a WorkManager job; they wait for the network instead of timing out. */
fun isQueuedLine(line: Int): Boolean = line == EMAIL_LINE || line == DEVICES_LINE

/**
 * One destination of one entry. [line] is the kind (see [SMS_LINE]); [dest] and [name] are the
 * destination id and display name at send time, both empty in entries made before ids.
 */
@Serializable
data class Delivery(
    val line: Int,
    val number: String,
    val status: Status = Status.SENDING,
    val at: Long = 0L,
    val attempt: Int = 1,
    val parts: Int = 1,
    val okParts: Int = 0,
    val error: String = "",
    /** SmsManager sent result code of a failed SMS line; null when none was reported. */
    val code: Int? = null,
    val dest: String = "",
    val name: String = "",
) {
    val key: String get() = deliveryKey(dest, line)
}

fun deliveryOf(target: Target, status: Status, now: Long): Delivery {
    val delivery = Delivery(target.line, target.number, status, now)
    return delivery.copy(dest = target.dest, name = target.name)
}

/** The name in Activity: the one saved at send time, else the old fixed labels. */
fun deliveryName(delivery: Delivery): String {
    if (delivery.name.isNotEmpty()) {
        return delivery.name
    }
    return when (delivery.line) {
        EMAIL_LINE -> delivery.number.ifEmpty { "Email" }
        DEVICES_LINE -> "My devices"
        else -> "Line ${delivery.line}"
    }
}

/** The key of the `My devices` delivery (it has no destination id). */
val DEVICES_KEY = deliveryKey("", DEVICES_LINE)

@Serializable
data class LogEntry(
    val id: Long,
    val time: Long,
    val slot: Int,
    val subId: Int = -1,
    val sender: String,
    val body: String,
    val text: String,
    val deliveries: List<Delivery>,
    val error: Boolean = false,
    val kind: Kind = Kind.SMS,
    /** Muted line, e.g. `Skipped: duplicate`. Empty for none. */
    val note: String = "",
    /** Email subject rendered when the text arrived; empty in older entries. */
    val subject: String = "",
    /** Whether the failure notification was already posted for this entry. */
    val notified: Boolean = false,
)

enum class LogFilter { ALL, SENT, FAILED }

/**
 * `sending` turns failed after [SENDING_TIMEOUT_MS], except for an email or devices delivery
 * whose work is still enqueued or running ([emailBusy]): it waits for the network and retries.
 */
fun effectiveStatus(delivery: Delivery, now: Long, emailBusy: Boolean = false): Status {
    val stale = now - delivery.at > SENDING_TIMEOUT_MS
    val waiting = isQueuedLine(delivery.line) && emailBusy
    if (delivery.status == Status.SENDING && stale && !waiting) {
        return Status.FAILED
    }
    return delivery.status
}

/** [busy] holds the ids of entries whose email work is still enqueued or running. */
fun isFailed(entry: LogEntry, now: Long, busy: Set<Long> = emptySet()): Boolean {
    if (entry.error && entry.deliveries.isEmpty()) {
        return true
    }
    return retryTargets(entry, now, busy).isNotEmpty()
}

/** Destinations a Retry re-sends to: only the failed ones. A received text has none. */
fun retryTargets(entry: LogEntry, now: Long, busy: Set<Long> = emptySet()): List<Delivery> {
    if (entry.kind == Kind.RECEIVED) {
        return emptyList()
    }
    val emailBusy = entry.id in busy
    return entry.deliveries.filter { effectiveStatus(it, now, emailBusy) == Status.FAILED }
}

/** The email worker's final word for one address and attempt. Older attempts are ignored. */
fun withEmailResult(
    entry: LogEntry,
    key: String,
    attempt: Int,
    ok: Boolean,
    error: String = "",
): LogEntry {
    return withQueuedResult(entry, key, attempt, ok, error)
}

/** A queued delivery's (email or my devices) final word for one attempt. */
fun withQueuedResult(
    entry: LogEntry,
    key: String,
    attempt: Int,
    ok: Boolean,
    error: String = "",
): LogEntry {
    val updated = entry.deliveries.map { d ->
        val stale = d.key != key || d.attempt != attempt || d.status != Status.SENDING
        when {
            stale -> d
            ok -> d.copy(status = Status.SENT, error = "")
            else -> d.copy(status = Status.FAILED, error = error)
        }
    }
    return entry.copy(deliveries = updated)
}

/** Newest first, never more than [cap] entries. */
fun addCapped(log: List<LogEntry>, entry: LogEntry, cap: Int = LOG_CAP): List<LogEntry> {
    return (listOf(entry) + log).take(cap)
}

/**
 * Applies one part's sent result. A failed part fails the line and keeps its result [code];
 * all parts ok means sent.
 */
fun withSentResult(
    entry: LogEntry,
    key: String,
    attempt: Int,
    ok: Boolean,
    code: Int = 1,
): LogEntry {
    val updated = entry.deliveries.map { d ->
        val stale = d.key != key || d.attempt != attempt || d.status != Status.SENDING
        when {
            stale -> d
            !ok -> d.copy(status = Status.FAILED, code = code, error = sendErrorText(code))
            d.okParts + 1 >= d.parts -> d.copy(status = Status.SENT, okParts = d.okParts + 1)
            else -> d.copy(okParts = d.okParts + 1)
        }
    }
    return entry.copy(deliveries = updated)
}

/** Marks the deliveries with the given keys as a new sending attempt (used by Retry). */
fun restartLines(entry: LogEntry, keys: Set<String>, now: Long): LogEntry {
    val updated = entry.deliveries.map { d ->
        if (d.key in keys) {
            val next = d.attempt + 1
            val reset = d.copy(status = Status.SENDING, at = now, attempt = next, okParts = 0)
            reset.copy(error = "", code = null)
        } else {
            d
        }
    }
    return entry.copy(deliveries = updated, error = false)
}

/** Every destination sent. Skipped entries (no deliveries) are not sent. */
fun isSent(entry: LogEntry, now: Long, busy: Set<Long> = emptySet()): Boolean {
    val emailBusy = entry.id in busy
    val deliveries = entry.deliveries
    return deliveries.isNotEmpty() && deliveries.all {
        effectiveStatus(it, now, emailBusy) == Status.SENT
    }
}

fun filterLog(
    log: List<LogEntry>,
    filter: LogFilter,
    now: Long,
    busy: Set<Long> = emptySet(),
): List<LogEntry> {
    return when (filter) {
        LogFilter.ALL -> log
        LogFilter.SENT -> log.filter { isSent(it, now, busy) }
        LogFilter.FAILED -> log.filter { isFailed(it, now, busy) }
    }
}

/** The short reason under a failed row: the first failed destination's error, by line. */
fun failureText(entry: LogEntry, now: Long, emailBusy: Boolean = false): String? {
    if (entry.error && entry.deliveries.isEmpty()) {
        return "Could not send"
    }
    val failed = entry.deliveries.sortedBy { it.line }.firstOrNull {
        effectiveStatus(it, now, emailBusy) == Status.FAILED
    } ?: return null
    return failed.error.ifEmpty { "Could not send" }
}
