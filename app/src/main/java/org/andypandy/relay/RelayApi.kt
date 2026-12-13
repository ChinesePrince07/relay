package org.andypandy.relay

import java.net.URI
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Client for Relay's own server (`Use another email`). Pure: HTTP goes through [Http].

private val json = Json { ignoreUnknownKeys = true }

@Serializable
private data class RegisterBody(val email: String)

@Serializable
private data class ChallengeReply(val challenge: String)

@Serializable
private data class VerifyBody(val challenge: String, val code: String)

@Serializable
data class Device(val token: String, val email: String)

@Serializable
private data class SendBody(val subject: String, val body: String)

@Serializable
private data class ErrorReply(val error: String? = null)

/** False while the base URL is still the `.invalid` placeholder: the choice stays hidden. */
fun relayEnabled(base: String): Boolean {
    val host = runCatching { URI(base).host }.getOrNull() ?: return false
    return !host.endsWith(".invalid")
}

/** Short text for a failed register or verify, shown in the email sheet. */
fun relaySetupError(code: Int, body: String): String {
    val error = runCatching { json.decodeFromString(ErrorReply.serializer(), body).error }
        .getOrNull()
    return when (error) {
        "wrong_code" -> "Wrong code"
        "too_many" -> "Too many tries. Wait an hour."
        "expired" -> "Code expired. Tap Send again."
        "bad_email" -> ADDRESS_HINT
        else -> "Server error ($code)"
    }
}

/** null when sent. A rejected token (401/403) is permanent; everything else retries. */
fun relaySendFailure(code: Int): SendFailure? {
    return when (code) {
        in 200..299 -> null
        401, 403 -> SendFailure("Set up email again", permanent = true)
        429 -> SendFailure("Daily email limit reached", permanent = false)
        else -> SendFailure("Relay server error ($code)", permanent = false)
    }
}

/**
 * The four endpoints. Setup calls throw a [SendFailure] with the sheet's text, and IOException
 * when there is no answer (the sheet shows `No connection`).
 */
class RelayApi(base: String, private val http: Http) {
    private val base = base.trimEnd('/')

    fun registerRequest(email: String): HttpRequest {
        return post("/api/register", null, encode(RegisterBody.serializer(), RegisterBody(email)))
    }

    fun verifyRequest(challenge: String, code: String): HttpRequest {
        val body = encode(VerifyBody.serializer(), VerifyBody(challenge, code))
        return post("/api/verify", null, body)
    }

    fun sendRequest(token: String, subject: String, body: String): HttpRequest {
        return post("/api/send", token, encode(SendBody.serializer(), SendBody(subject, body)))
    }

    fun revokeRequest(token: String): HttpRequest = post("/api/revoke", token, "{}")

    /** Emails a code to [email]; returns the challenge id. */
    fun register(email: String): String {
        val response = http.call(registerRequest(email.trim()))
        check(response)
        return json.decodeFromString(ChallengeReply.serializer(), response.body).challenge
    }

    fun verify(challenge: String, code: String): Device {
        val response = http.call(verifyRequest(challenge, code.trim()))
        check(response)
        return json.decodeFromString(Device.serializer(), response.body)
    }

    fun send(token: String, subject: String, body: String) {
        relaySendFailure(http.call(sendRequest(token, subject, body)).code)?.let { throw it }
    }

    fun revoke(token: String) {
        http.call(revokeRequest(token))
    }

    private fun check(response: HttpResponse) {
        if (response.code !in 200..299) {
            throw SendFailure(relaySetupError(response.code, response.body), permanent = true)
        }
    }

    private fun post(path: String, token: String?, body: String): HttpRequest {
        val headers = mutableMapOf("Content-Type" to "application/json; charset=UTF-8")
        if (token != null) {
            headers["Authorization"] = "Bearer $token"
        }
        return HttpRequest("POST", base + path, headers, body)
    }

    private fun <T> encode(serializer: kotlinx.serialization.KSerializer<T>, value: T): String {
        return json.encodeToString(serializer, value)
    }
}

/** The server sends to the address inside the token, so [send]'s `to` is not used. */
class RelayTransport(private val api: RelayApi, private val token: String) : EmailTransport {
    override fun send(to: String, subject: String, body: String) {
        api.send(token, subject, body)
    }
}
