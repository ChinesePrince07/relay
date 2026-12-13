package org.andypandy.relay

import java.time.ZonedDateTime
import java.util.UUID

// One interface for the three ways to send. Pure: no Android types.

/** Sends one forwarded text by email. Blocking; the worker calls it off the main thread. */
fun interface EmailTransport {
    fun send(to: String, subject: String, body: String)
}

/** Builds the real transports in the worker and fakes in tests. */
interface TransportMaker {
    fun smtp(config: SmtpConfig, password: String): EmailTransport
    fun gmail(from: String): EmailTransport
    fun relay(token: String): EmailTransport
}

/**
 * The transport for the saved method. [secret] is the opened SMTP password or relay token,
 * null when none is saved or it can't be opened. Throws a permanent [SendFailure] otherwise.
 */
fun selectTransport(email: Email, secret: String?, make: TransportMaker): EmailTransport {
    if (!email.configured) {
        throw SendFailure("Email not set up", permanent = true)
    }
    return when (email.method) {
        EmailMethod.GOOGLE -> make.gmail(email.from)
        EmailMethod.RELAY -> {
            make.relay(secret ?: throw SendFailure("Set up email again", permanent = true))
        }
        EmailMethod.SMTP -> {
            val password = secret ?: throw SendFailure("Save the password again", permanent = true)
            make.smtp(SmtpConfig(email.host, email.port, email.user), password)
        }
        EmailMethod.NONE -> throw SendFailure("Email not set up", permanent = true)
    }
}

/** A fresh message for one send: dated now, with a new Message-ID. */
fun newMessage(from: String, to: String, subject: String, body: String): String {
    return buildMessage(
        user = from,
        to = to,
        subject = subject,
        body = body,
        date = ZonedDateTime.now(),
        messageId = messageId(from, UUID.randomUUID().toString()),
    )
}

class SmtpTransport(private val config: SmtpConfig, private val password: String) :
    EmailTransport {
    override fun send(to: String, subject: String, body: String) {
        sendMail(config, password, to, newMessage(config.user, to, subject, body))
    }
}
