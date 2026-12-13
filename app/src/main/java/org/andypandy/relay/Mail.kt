package org.andypandy.relay

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import javax.net.ssl.SSLException

// Pure email rules: content, the MIME message, SMTP replies and errors. No Android types.

private val RECEIVED = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)

// =?UTF-8?B? + ?= is 12 chars, so 60 base64 chars (45 bytes) keep each word at 72 <= 75.
private const val WORD_BYTES = 45

/** The subject saved when the text arrived (editable format), else the built-in one. */
fun emailSubject(entry: LogEntry): String {
    if (entry.kind != Kind.TEST && entry.subject.isNotBlank()) {
        return entry.subject
    }
    return when (entry.kind) {
        Kind.SMS -> "SIM ${entry.slot} / ${entry.sender}"
        Kind.CALL -> "SIM ${entry.slot} / Missed call"
        Kind.TEST -> "Relay test from SIM ${entry.slot}"
        Kind.RECEIVED -> entry.sender
    }
}

fun emailBody(entry: LogEntry, zone: ZoneId): String {
    if (entry.kind != Kind.SMS) {
        return entry.body
    }
    val time = RECEIVED.format(Instant.ofEpochMilli(entry.time).atZone(zone))
    return "${entry.body}\n\nReceived $time on SIM ${entry.slot}"
}

/** Header-injection guard: nothing placed in a header or an SMTP command keeps a CR or LF. */
fun headerSafe(text: String): String = text.replace("\r", "").replace("\n", "")

/** RFC 2047 B encoding, folded so no encoded word is longer than 75 chars. */
fun encodeSubject(subject: String): String {
    val words = mutableListOf<String>()
    var chunk = ByteArray(0)
    var i = 0
    val text = headerSafe(subject)
    while (i < text.length) {
        val end = text.offsetByCodePoints(i, 1)
        val bytes = text.substring(i, end).toByteArray(Charsets.UTF_8)
        if (chunk.size + bytes.size > WORD_BYTES) {
            words.add(encodedWord(chunk))
            chunk = ByteArray(0)
        }
        chunk += bytes
        i = end
    }
    words.add(encodedWord(chunk))
    return words.joinToString("\r\n ")
}

private fun encodedWord(bytes: ByteArray): String {
    return "=?UTF-8?B?" + Base64.getEncoder().encodeToString(bytes) + "?="
}

/** Body as base64 in 76-char lines, with CRLF line breaks in the text itself. */
fun encodeBody(body: String): String {
    val crlf = body.replace("\r\n", "\n").replace("\n", "\r\n")
    return Base64.getMimeEncoder().encodeToString(crlf.toByteArray(Charsets.UTF_8))
}

/**
 * The whole message, CRLF line breaks, without the final `.` line. Base64 lines and folded
 * header lines never start with `.`, so no dot-stuffing is needed.
 */
fun buildMessage(
    user: String,
    to: String,
    subject: String,
    body: String,
    date: ZonedDateTime,
    messageId: String,
): String {
    val headers = listOf(
        "From: Relay <${headerSafe(user)}>",
        "To: ${headerSafe(to)}",
        "Date: ${DateTimeFormatter.RFC_1123_DATE_TIME.format(date)}",
        "Message-ID: <${headerSafe(messageId)}>",
        "Subject: ${encodeSubject(subject)}",
        "MIME-Version: 1.0",
        "Content-Type: text/plain; charset=UTF-8",
        "Content-Transfer-Encoding: base64",
    )
    return headers.joinToString("\r\n") + "\r\n\r\n" + encodeBody(body)
}

/** `<random>@<domain of the username>`, or `relay.local` when the username has no domain. */
fun messageId(user: String, random: String): String {
    val domain = user.substringAfterLast('@', "").filter { it.isLetterOrDigit() || it in ".-" }
    return "$random@${domain.ifEmpty { "relay.local" }}"
}

data class Reply(val code: Int, val lines: List<String>)

/** Reads one SMTP reply. Multi-line replies use `250-...` until the last `250 ...` line. */
fun readReply(next: () -> String?): Reply {
    val lines = mutableListOf<String>()
    while (true) {
        val line = next() ?: throw IOException("Connection closed")
        val head = line.take(3)
        val separator = line.getOrNull(3)
        val digits = head.length == 3 && head.all { it in '0'..'9' }
        if (!digits || separator !in listOf(null, ' ', '-')) {
            throw IOException("Bad reply")
        }
        val code = head.toInt()
        lines.add(line.drop(4))
        if (separator != '-') {
            return Reply(code, lines)
        }
    }
}

/**
 * A send failure from any transport. [message] is short, shown in the activity log, and never
 * holds secrets. [permanent] failures are not retried.
 */
open class SendFailure(message: String, val permanent: Boolean) : IOException(message)

/** An SMTP failure. */
class SmtpException(message: String, permanent: Boolean) : SendFailure(message, permanent)

/** 534 and 535 are a rejected login; other 5xx refuse for good; 4xx try again later. */
fun smtpFailure(code: Int): SmtpException {
    return when (code) {
        534, 535 -> SmtpException("Login rejected", permanent = true)
        in 400..499 -> SmtpException("Server busy ($code)", permanent = false)
        in 500..599 -> SmtpException("Server refused ($code)", permanent = true)
        else -> SmtpException("Unexpected reply ($code)", permanent = true)
    }
}

/** Short text for any send error, for the activity log. Never includes secrets. */
fun errorText(e: Throwable): String {
    return when (e) {
        is SendFailure -> e.message.orEmpty()
        is UnknownHostException -> "Server not found"
        is SocketTimeoutException -> "Timed out"
        is SSLException -> "Secure connection failed"
        else -> "No connection"
    }
}

/** Whether a failure should not be retried. */
fun isPermanent(e: Throwable): Boolean = e is SendFailure && e.permanent

/** What the email dialog's fields hold. An empty [password] keeps the saved one. */
data class EmailForm(
    val to: String,
    val host: String,
    val port: String,
    val user: String,
    val password: String,
)

/** A form error: which field ("to", "host", "port", "user", "password") and what to say. */
data class FormError(val field: String, val message: String)

const val ADDRESS_HINT = "Enter an email address like name@example.com."

/** One `@`, something on both sides, no spaces. The server checks more strictly. */
fun isEmailAddress(text: String): Boolean {
    val parts = text.trim().split("@")
    val address = parts.size == 2 && parts[0].isNotEmpty() && parts[1].isNotEmpty()
    return address && text.trim().none { it.isWhitespace() }
}

fun validateEmail(form: EmailForm, hasSavedPassword: Boolean): FormError? {
    if (!isEmailAddress(form.to)) {
        return FormError("to", ADDRESS_HINT)
    }
    if (form.host.isBlank()) {
        return FormError("host", "Enter the mail server.")
    }
    val port = form.port.trim().toIntOrNull()
    if (port == null || port !in 1..65535) {
        return FormError("port", "Port must be a number from 1 to 65535.")
    }
    if (form.user.isBlank()) {
        return FormError("user", "Enter the username.")
    }
    if (form.password.isEmpty() && !hasSavedPassword) {
        return FormError("password", "Enter the app password.")
    }
    return null
}
