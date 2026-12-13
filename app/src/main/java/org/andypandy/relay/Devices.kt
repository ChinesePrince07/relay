package org.andypandy.relay

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// `My devices`: pure rules and the relay server's device API. HTTP goes through [Http], so
// everything here runs in plain JVM tests.

const val NO_DEVICES = "No other devices signed in"
const val DEVICES_SIGN_IN = "Sign in again"
const val DEVICES_PLATFORM = "android"

private val json = Json { ignoreUnknownKeys = true }
private val SEEN = DateTimeFormatter.ofPattern("MMM d", Locale.US)

@Serializable
data class DeviceInfo(
    val id: String,
    val name: String,
    val platform: String,
    val lastSeen: Long = 0L,
)

@Serializable
private data class DeviceList(val devices: List<DeviceInfo> = emptyList())

@Serializable
private data class DeviceRegisterBody(
    val deviceId: String,
    val name: String,
    val platform: String,
    val fcmToken: String,
)

@Serializable
private data class DeviceRemoveBody(val deviceId: String)

/** What the sending phone pushes: the original sender and text, not the rendered format. */
@Serializable
data class PushBody(
    val deviceId: String,
    val sender: String,
    val body: String,
    val sim: Int,
    val time: Long,
)

@Serializable
private data class DeviceErrorReply(val error: String? = null)

/** The server found no device but this one: shown muted, never counted as failed. */
class NoDevices : SendFailure(NO_DEVICES, permanent = true)

/** Hidden unless the relay server is set up and the build has a Firebase config. */
fun devicesOffered(base: String, hasFirebase: Boolean): Boolean {
    return hasFirebase && relayEnabled(base)
}

/** Home tile detail: `Set up`, or how many devices are signed in. */
fun devicesTileText(devices: Devices): String {
    if (!devices.configured) {
        return "Set up"
    }
    return if (devices.count == 1) "1 device" else "${devices.count} devices"
}

/** Under a device's name in the sheet, e.g. `Web · last seen Dec 12`. */
fun deviceDetail(info: DeviceInfo, thisId: String, zone: ZoneId): String {
    val kind = if (info.platform == "web") "Web" else "Android"
    if (info.id == thisId) {
        return "$kind · this phone"
    }
    if (info.lastSeen <= 0L) {
        return kind
    }
    val day = SEEN.format(Instant.ofEpochMilli(info.lastSeen).atZone(zone))
    return "$kind · last seen $day"
}

/** `{base}/app`, the web receiver for iPhones and browsers. */
fun webAppLink(base: String): String = base.trimEnd('/') + "/app"

/** The push request for one log entry; [deviceId] is this phone's id. */
fun pushBodyFor(entry: LogEntry, deviceId: String): PushBody {
    return PushBody(deviceId, entry.sender, entry.body, entry.slot, entry.time)
}

/** null when pushed. 401/403 and no other device are permanent; the rest retries. */
fun devicesPushFailure(code: Int, body: String): SendFailure? {
    if (code in 200..299) {
        return null
    }
    val error = runCatching { json.decodeFromString(DeviceErrorReply.serializer(), body).error }
        .getOrNull()
    return when {
        code == 401 || code == 403 -> SendFailure(DEVICES_SIGN_IN, permanent = true)
        code == 409 && error == "no_devices" -> NoDevices()
        code == 429 -> SendFailure("Daily limit reached", permanent = false)
        else -> SendFailure("Relay server error ($code)", permanent = false)
    }
}

/** Short text for a failed register, list or remove, shown in the sheet. */
fun devicesSetupError(code: Int, body: String): String {
    val error = runCatching { json.decodeFromString(DeviceErrorReply.serializer(), body).error }
        .getOrNull()
    return when {
        code == 401 || code == 403 -> "Sign in again."
        error == "too_many_devices" -> "This account already has 10 devices. Remove one first."
        else -> "Server error ($code)"
    }
}

/** The devices result for the queued [DEVICES_KEY] delivery of one attempt. */
fun withDevicesResult(entry: LogEntry, attempt: Int, failure: SendFailure?): LogEntry {
    if (failure !is NoDevices) {
        val ok = failure == null
        return withQueuedResult(entry, DEVICES_KEY, attempt, ok, failure?.message.orEmpty())
    }
    val current = entry.deliveries.firstOrNull {
        it.line == DEVICES_LINE && it.attempt == attempt && it.status == Status.SENDING
    } ?: return entry
    val note = listOf(entry.note, NO_DEVICES).filter { it.isNotEmpty() }.distinct()
    return entry.copy(deliveries = entry.deliveries - current, note = note.joinToString(" · "))
}

/** A text pushed by another of my devices, as the data FCM delivers. */
data class PushedText(
    val sender: String,
    val body: String,
    val sim: Int,
    val time: Long,
    val from: String,
    val fromName: String,
)

/** Reads FCM data; null when it is not a pushed text. */
fun pushedText(data: Map<String, String>): PushedText? {
    if (data["kind"] != "text") {
        return null
    }
    return PushedText(
        sender = data["sender"].orEmpty().ifEmpty { "Unknown sender" },
        body = data["body"].orEmpty(),
        sim = data["sim"]?.toIntOrNull() ?: 0,
        time = data["time"]?.toLongOrNull() ?: 0L,
        from = data["fromId"].orEmpty(),
        fromName = data["fromName"].orEmpty().ifEmpty { "another device" },
    )
}

/**
 * Whether a pushed text is shown here. Never this phone's own text, never when `Show texts
 * from other devices` is off. There is no "forward" answer: a received push is only shown and
 * logged, so a phone that both sends and receives can't loop.
 */
fun showPushed(text: PushedText, devices: Devices): Boolean {
    return devices.configured && devices.show && text.from != devices.deviceId
}

/** The Activity row for a shown push: no deliveries, so nothing is sent or retried. */
fun receivedEntry(id: Long, text: PushedText, now: Long): LogEntry {
    val time = if (text.time > 0) text.time else now
    return LogEntry(
        id = id,
        time = time,
        slot = text.sim,
        sender = text.sender,
        body = text.body,
        text = text.body,
        deliveries = emptyList(),
        kind = Kind.RECEIVED,
        note = "Received from ${text.fromName}",
    )
}

/** The relay server's `/api/devices/` endpoints, authorised with a Firebase ID token. */
class DevicesApi(base: String, private val http: Http) {
    private val base = base.trimEnd('/')

    fun registerRequest(idToken: String, deviceId: String, name: String, fcm: String): HttpRequest {
        val body = DeviceRegisterBody(deviceId, name, DEVICES_PLATFORM, fcm)
        return request("POST", "register", idToken, encode(DeviceRegisterBody.serializer(), body))
    }

    fun listRequest(idToken: String): HttpRequest = request("GET", "list", idToken, null)

    fun removeRequest(idToken: String, deviceId: String): HttpRequest {
        val body = encode(DeviceRemoveBody.serializer(), DeviceRemoveBody(deviceId))
        return request("POST", "remove", idToken, body)
    }

    fun pushRequest(idToken: String, push: PushBody): HttpRequest {
        return request("POST", "push", idToken, encode(PushBody.serializer(), push))
    }

    fun register(idToken: String, deviceId: String, name: String, fcm: String): List<DeviceInfo> {
        return devices(http.call(registerRequest(idToken, deviceId, name, fcm)))
    }

    fun list(idToken: String): List<DeviceInfo> = devices(http.call(listRequest(idToken)))

    fun remove(idToken: String, deviceId: String): List<DeviceInfo> {
        return devices(http.call(removeRequest(idToken, deviceId)))
    }

    /** Throws the [devicesPushFailure] when the push did not go out. */
    fun push(idToken: String, push: PushBody) {
        val response = http.call(pushRequest(idToken, push))
        devicesPushFailure(response.code, response.body)?.let { throw it }
    }

    private fun devices(response: HttpResponse): List<DeviceInfo> {
        if (response.code !in 200..299) {
            val text = devicesSetupError(response.code, response.body)
            throw SendFailure(text, permanent = true)
        }
        return json.decodeFromString(DeviceList.serializer(), response.body).devices
    }

    private fun request(method: String, path: String, idToken: String, body: String?): HttpRequest {
        val headers = mutableMapOf("Authorization" to "Bearer $idToken")
        if (body != null) {
            headers["Content-Type"] = "application/json; charset=UTF-8"
        }
        return HttpRequest(method, "$base/api/devices/$path", headers, body)
    }

    private fun <T> encode(serializer: KSerializer<T>, value: T): String {
        return json.encodeToString(serializer, value)
    }
}
