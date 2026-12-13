package org.andypandy.relay

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

const val SMTP_TIMEOUT_MS = 20_000

/** Where and how to log in. The password is passed separately and never stored here. */
data class SmtpConfig(val host: String, val port: Int, val user: String)

/**
 * A minimal SMTP client over an already open stream pair (TLS socket in the app, a scripted
 * fake in tests). Checks every reply code and throws [SmtpException] or an IOException.
 */
class SmtpClient(input: InputStream, private val output: OutputStream) {
    private val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8))

    fun send(user: String, password: String, to: String, message: String) {
        expect(read(), 220)
        command("EHLO [127.0.0.1]", 250)
        command("AUTH LOGIN", 334)
        command(base64(user), 334)
        command(base64(password), 235)
        command("MAIL FROM:<${headerSafe(user)}>", 250)
        command("RCPT TO:<${headerSafe(to)}>", 250, 251)
        command("DATA", 354)
        write(message + "\r\n.")
        expect(read(), 250)
        // ponytail: the mail is accepted at this point; a bad QUIT reply must not resend it.
        runCatching { command("QUIT", 221) }
    }

    private fun command(line: String, vararg ok: Int) {
        write(line)
        expect(read(), *ok)
    }

    private fun write(line: String) {
        output.write((line + "\r\n").toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun read(): Reply = readReply { reader.readLine() }

    private fun expect(reply: Reply, vararg ok: Int) {
        if (reply.code !in ok) {
            throw smtpFailure(reply.code)
        }
    }

    private fun base64(text: String): String {
        return Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))
    }
}

/** Opens implicit TLS to [config], verifies the hostname, and sends one message. */
fun sendMail(config: SmtpConfig, password: String, to: String, message: String) {
    val plain = Socket()
    try {
        plain.connect(InetSocketAddress(config.host, config.port), SMTP_TIMEOUT_MS)
        plain.soTimeout = SMTP_TIMEOUT_MS
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val socket = factory.createSocket(plain, config.host, config.port, true) as SSLSocket
        socket.use {
            it.soTimeout = SMTP_TIMEOUT_MS
            it.startHandshake()
            val verifier = HttpsURLConnection.getDefaultHostnameVerifier()
            if (!verifier.verify(config.host, it.session)) {
                throw SSLPeerUnverifiedException("Hostname mismatch")
            }
            SmtpClient(it.inputStream, it.outputStream).send(config.user, password, to, message)
        }
    } finally {
        runCatching { plain.close() }
    }
}
