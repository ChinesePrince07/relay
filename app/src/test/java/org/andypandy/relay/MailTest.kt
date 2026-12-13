package org.andypandy.relay

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Base64
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MailTest {
    private val date = ZonedDateTime.of(2026, 12, 12, 9, 5, 0, 0, ZoneOffset.UTC)
    private val utc = ZoneId.of("UTC")

    private fun headers(message: String): String = message.substringBefore("\r\n\r\n")

    private fun bodyOf(message: String): String {
        val b64 = message.substringAfter("\r\n\r\n").replace("\r\n", "")
        return String(Base64.getDecoder().decode(b64), Charsets.UTF_8)
    }

    private fun words(header: String): List<String> {
        return Regex("""=\?UTF-8\?B\?([A-Za-z0-9+/=]*)\?=""").findAll(header)
            .map { it.value }
            .toList()
    }

    private fun decodeSubject(header: String): String {
        val bytes = words(header).map {
            Base64.getDecoder().decode(it.removePrefix("=?UTF-8?B?").removeSuffix("?="))
        }
        return bytes.joinToString("") { String(it, Charsets.UTF_8) }
    }

    private fun subjectHeader(message: String): String {
        val lines = headers(message).split("\r\n")
        val start = lines.indexOfFirst { it.startsWith("Subject: ") }
        val folded = lines.drop(start + 1).takeWhile { it.startsWith(" ") }
        return (listOf(lines[start]) + folded).joinToString("\r\n")
    }

    @Test
    fun asciiMessage() {
        val m = buildMessage("relay@gmail.com", "me@example.com", "SIM 1 / 72975", "Code 1234",
            date, "abc@gmail.com")
        val h = headers(m).split("\r\n")
        assertEquals("From: Relay <relay@gmail.com>", h[0])
        assertEquals("To: me@example.com", h[1])
        assertEquals("Date: Sat, 12 Dec 2026 09:05:00 GMT", h[2])
        assertEquals("Message-ID: <abc@gmail.com>", h[3])
        assertTrue(h.contains("MIME-Version: 1.0"))
        assertTrue(h.contains("Content-Type: text/plain; charset=UTF-8"))
        assertTrue(h.contains("Content-Transfer-Encoding: base64"))
        assertEquals("SIM 1 / 72975", decodeSubject(subjectHeader(m)))
        assertEquals("Code 1234", bodyOf(m))
        assertFalse(m.endsWith("\r\n"))
    }

    @Test
    fun chineseAndEmojiSubjectAndBody() {
        val subject = "SIM 2 / 招商银行 🏦 您的验证码是 482913，请勿泄露给他人 😀👍🏽 再次感谢您的使用"
        val body = "验证码 482913 🔐\n第二行 😀"
        val m = buildMessage("u@gmail.com", "me@example.com", subject, body, date, "x@gmail.com")
        val header = subjectHeader(m)
        val list = words(header)
        assertTrue(list.size > 1)
        for (word in list) {
            assertTrue("too long: ${word.length}", word.length <= 75)
            // Each word decodes on its own: no code point is split across words.
            val raw = Base64.getDecoder().decode(word.drop(10).dropLast(2))
            val text = String(raw, Charsets.UTF_8)
            assertEquals(raw.size, text.toByteArray(Charsets.UTF_8).size)
            assertFalse(text.contains('�'))
        }
        assertEquals(subject, decodeSubject(header))
        assertTrue(header.split("\r\n").drop(1).all { it.startsWith(" ") })
        assertEquals(body.replace("\n", "\r\n"), bodyOf(m))
    }

    @Test
    fun headerInjectionIsStripped() {
        val m = buildMessage(
            "relay@gmail.com\r\nBcc: evil@example.com",
            "me@example.com\nX-Evil: 1",
            "Hi\r\nBcc: evil@example.com",
            "body",
            date,
            "id\r\nX-Bad: 1@gmail.com",
        )
        val lines = headers(m).split("\r\n")
        assertTrue(lines.none { it.startsWith("Bcc:") || it.startsWith("X-") })
        assertEquals("From: Relay <relay@gmail.comBcc: evil@example.com>", lines[0])
        assertEquals("To: me@example.comX-Evil: 1", lines[1])
        assertEquals("HiBcc: evil@example.com", decodeSubject(subjectHeader(m)))
        assertEquals("ab", headerSafe("a\r\n\rb\n"))
    }

    @Test
    fun base64BodyLinesAreAtMost76Chars() {
        val body = "长".repeat(200) + "x".repeat(300)
        val m = buildMessage("u@gmail.com", "t@example.com", "s", body, date, "i@gmail.com")
        val lines = m.substringAfter("\r\n\r\n").split("\r\n")
        assertTrue(lines.size > 5)
        assertTrue(lines.all { it.length <= 76 })
        assertTrue(lines.dropLast(1).all { it.length == 76 })
        assertTrue(lines.none { it.startsWith(".") })
        assertEquals(body, bodyOf(m))
    }

    @Test
    fun messageIdUsesTheUsernameDomain() {
        assertEquals("r@gmail.com", messageId("me@gmail.com", "r"))
        assertEquals("r@relay.local", messageId("plainuser", "r"))
    }

    @Test
    fun subjectsAndBodiesPerKind() {
        val time = 1_765_530_300_000L // 2025-12-12 09:05 UTC
        val sms = LogEntry(1, time, 2, -1, "72975", "Code 1234", "x", emptyList())
        assertEquals("SIM 2 / 72975", emailSubject(sms))
        assertEquals("Code 1234\n\nReceived 2025-12-12 09:05 on SIM 2", emailBody(sms, utc))
        val call = sms.copy(sender = "Missed call", body = "Unknown caller", kind = Kind.CALL)
        assertEquals("SIM 2 / Missed call", emailSubject(call))
        assertEquals("Unknown caller", emailBody(call, utc))
        val test = sms.copy(body = "Relay test from SIM 2", kind = Kind.TEST)
        assertEquals("Relay test from SIM 2", emailSubject(test))
    }

    @Test
    fun singleLineReply() {
        val lines = listOf("220 smtp.gmail.com ESMTP ready").iterator()
        val reply = readReply { if (lines.hasNext()) lines.next() else null }
        assertEquals(220, reply.code)
        assertEquals(listOf("smtp.gmail.com ESMTP ready"), reply.lines)
    }

    @Test
    fun multiLineReplyStopsAtTheLastLine() {
        val lines = listOf("250-smtp.gmail.com", "250-SIZE 35882577", "250 AUTH LOGIN", "next")
            .iterator()
        val reply = readReply { lines.next() }
        assertEquals(250, reply.code)
        assertEquals(listOf("smtp.gmail.com", "SIZE 35882577", "AUTH LOGIN"), reply.lines)
        assertEquals("next", lines.next())
        assertEquals(354, readReply { "354" }.code)
    }

    @Test
    fun badOrMissingReplyThrows() {
        for (bad in listOf("hello", "25", "+12 x", "250x")) {
            try {
                readReply { bad }
                fail("no error for $bad")
            } catch (e: IOException) {
                assertEquals("Bad reply", e.message)
            }
        }
        try {
            readReply { null }
            fail()
        } catch (e: IOException) {
            assertEquals("Connection closed", e.message)
        }
    }

    // A scripted server: the replies are read in order, the client's lines are recorded.
    private fun run(vararg replies: String): Pair<String, Throwable?> {
        val input = ByteArrayInputStream(replies.joinToString("") { "$it\r\n" }.toByteArray())
        val output = ByteArrayOutputStream()
        val error = runCatching {
            SmtpClient(input, output).send("relay@gmail.com", "hunter2pass", "me@example.com",
                "MESSAGE")
        }.exceptionOrNull()
        return output.toString(Charsets.UTF_8.name()) to error
    }

    private fun b64(text: String) = Base64.getEncoder().encodeToString(text.toByteArray())

    @Test
    fun clientSendsTheWholeConversation() {
        val (sent, error) = run(
            "220 ready",
            "250-smtp.gmail.com",
            "250 AUTH LOGIN PLAIN",
            "334 VXNlcm5hbWU6",
            "334 UGFzc3dvcmQ6",
            "235 Accepted",
            "250 OK",
            "250 OK",
            "354 Go ahead",
            "250 Queued",
            "221 Bye",
        )
        assertNull(error)
        val expected = listOf(
            "EHLO [127.0.0.1]",
            "AUTH LOGIN",
            b64("relay@gmail.com"),
            b64("hunter2pass"),
            "MAIL FROM:<relay@gmail.com>",
            "RCPT TO:<me@example.com>",
            "DATA",
            "MESSAGE",
            ".",
            "QUIT",
            "",
        )
        assertEquals(expected.joinToString("\r\n"), sent)
    }

    @Test
    fun loginRejectedIsPermanentAndHasNoSecrets() {
        for (code in listOf("535 5.7.8 Bad credentials", "534 5.7.9 App password required")) {
            val (sent, error) = run("220 ready", "250 hi", "334 x", "334 y", code)
            assertTrue(error is SmtpException)
            assertTrue(isPermanent(error!!))
            assertEquals("Login rejected", errorText(error))
            assertFalse(error.message!!.contains("hunter2pass"))
            assertFalse(error.message!!.contains(b64("hunter2pass")))
            assertFalse(sent.contains("MAIL FROM"))
        }
    }

    @Test
    fun busyServerIsRetryable() {
        val (_, error) = run("220 ready", "250 hi", "334 x", "334 y", "235 ok", "250 ok",
            "451 4.3.0 Try again later")
        assertTrue(error is SmtpException)
        assertFalse(isPermanent(error!!))
        assertEquals("Server busy (451)", errorText(error))
        val (_, greeting) = run("421 Too many connections")
        assertFalse(isPermanent(greeting!!))
    }

    @Test
    fun otherFailuresMapToShortTexts() {
        assertEquals("Server refused (550)", errorText(smtpFailure(550)))
        assertTrue(isPermanent(smtpFailure(550)))
        assertEquals("No connection", errorText(IOException("reset")))
        assertFalse(isPermanent(IOException("reset")))
        assertEquals("Server not found", errorText(UnknownHostException("smtp.x")))
        assertEquals("Timed out", errorText(SocketTimeoutException()))
        assertEquals("Secure connection failed", errorText(SSLHandshakeException("bad cert")))
        val (_, closed) = run("220 ready")
        assertEquals("No connection", errorText(closed!!))
        assertFalse(isPermanent(closed))
    }

    @Test
    fun emailFormValidation() {
        val ok = EmailForm("me@example.com", "smtp.gmail.com", "465", "relay@gmail.com", "pw")
        assertNull(validateEmail(ok, hasSavedPassword = false))
        assertNull(validateEmail(ok.copy(password = ""), hasSavedPassword = true))
        assertEquals("password", validateEmail(ok.copy(password = ""), false)?.field)
        for (to in listOf("", "me", "@example.com", "me@", "a@b@c", "m e@example.com")) {
            assertEquals(to, "to", validateEmail(ok.copy(to = to), true)?.field)
        }
        for (port in listOf("", "0", "65536", "abc", "-1")) {
            assertEquals(port, "port", validateEmail(ok.copy(port = port), true)?.field)
        }
        assertNull(validateEmail(ok.copy(port = "65535"), true))
        assertNull(validateEmail(ok.copy(port = "1"), true))
        assertEquals("user", validateEmail(ok.copy(user = " "), true)?.field)
        assertEquals("host", validateEmail(ok.copy(host = ""), true)?.field)
    }
}
