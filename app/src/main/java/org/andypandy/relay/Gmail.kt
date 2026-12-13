package org.andypandy.relay

import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Sending through the Gmail API as the signed-in user. Pure: tokens come from [GoogleTokens].

const val GMAIL_SEND_SCOPE = "https://www.googleapis.com/auth/gmail.send"
const val USERINFO_EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"
const val GMAIL_SEND_URL = "https://gmail.googleapis.com/gmail/v1/users/me/messages/send"
const val USERINFO_URL = "https://www.googleapis.com/oauth2/v3/userinfo"
const val SIGN_IN_AGAIN = "Sign in with Google again"

private val json = Json { ignoreUnknownKeys = true }

@Serializable
private data class GmailRaw(val raw: String)

@Serializable
private data class UserInfo(val email: String? = null)

/** Access tokens from Google. [token] throws a permanent [SendFailure] when UI is needed. */
interface GoogleTokens {
    fun token(): String
    fun clear(token: String)
}

/** URL-safe base64 without padding, as in Google's Gmail API samples. */
fun base64Url(text: String): String {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray(Charsets.UTF_8))
}

private fun bearer(token: String): Map<String, String> = mapOf("Authorization" to "Bearer $token")

fun gmailSendRequest(accessToken: String, message: String): HttpRequest {
    val headers = bearer(accessToken) + ("Content-Type" to "application/json; charset=UTF-8")
    val body = json.encodeToString(GmailRaw.serializer(), GmailRaw(base64Url(message)))
    return HttpRequest("POST", GMAIL_SEND_URL, headers, body)
}

fun userInfoRequest(accessToken: String): HttpRequest {
    return HttpRequest("GET", USERINFO_URL, bearer(accessToken))
}

/** The account address from a userinfo reply, or null. */
fun parseUserEmail(body: String): String? {
    val info = runCatching { json.decodeFromString(UserInfo.serializer(), body) }.getOrNull()
    return info?.email?.takeIf { isEmailAddress(it) }
}

/** null when Gmail accepted the message. Every Gmail error is worth another try. */
fun gmailFailure(code: Int): SendFailure? {
    if (code in 200..299) {
        return null
    }
    return SendFailure("Gmail refused ($code)", permanent = false)
}

class GmailTransport(
    private val from: String,
    private val tokens: GoogleTokens,
    private val http: Http,
) : EmailTransport {
    override fun send(to: String, subject: String, body: String) {
        val token = tokens.token()
        val response = http.call(gmailSendRequest(token, newMessage(from, to, subject, body)))
        if (response.code == 401) {
            // A stale cached token: drop it so the retry asks Google for a fresh one.
            runCatching { tokens.clear(token) }
        }
        gmailFailure(response.code)?.let { throw it }
    }
}
