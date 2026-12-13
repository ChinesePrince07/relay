package org.andypandy.relay

import java.io.IOException
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TransportTest {
    private val smtpSent = EmailTransport { _, _, _ -> }
    private val gmailSent = EmailTransport { _, _, _ -> }
    private val relaySent = EmailTransport { _, _, _ -> }
    private val made = mutableListOf<String>()

    private val maker = object : TransportMaker {
        override fun smtp(config: SmtpConfig, password: String): EmailTransport {
            made.add("smtp ${config.host}:${config.port} ${config.user} $password")
            return smtpSent
        }

        override fun gmail(from: String): EmailTransport {
            made.add("gmail $from")
            return gmailSent
        }

        override fun relay(token: String): EmailTransport {
            made.add("relay $token")
            return relaySent
        }
    }

    private val smtp = Email(
        enabled = true,
        method = EmailMethod.SMTP,
        host = "smtp.example.com",
        port = 587,
        user = "relay@example.com",
        hasPassword = true,
    )
    private val google = Email(
        enabled = true,
        method = EmailMethod.GOOGLE,
        from = "me@gmail.com",
    )
    private val relay = Email(
        enabled = true,
        method = EmailMethod.RELAY,
        hasToken = true,
    )

    private fun failure(block: () -> Unit): SendFailure {
        try {
            block()
        } catch (e: SendFailure) {
            return e
        }
        fail("expected a SendFailure")
        throw AssertionError()
    }

    @Test
    fun selectsTheTransportForTheSavedMethod() {
        assertSame(smtpSent, selectTransport(smtp, "pw", maker))
        assertSame(gmailSent, selectTransport(google, null, maker))
        assertSame(relaySent, selectTransport(relay, "v1.tok", maker))
        val expected = listOf(
            "smtp smtp.example.com:587 relay@example.com pw",
            "gmail me@gmail.com",
            "relay v1.tok",
        )
        assertEquals(expected, made)
    }

    @Test
    fun missingSetupOrSecretFailsForGood() {
        val none = failure { selectTransport(Email(enabled = true), null, maker) }
        assertEquals("Email not set up", none.message)
        assertTrue(none.permanent)
        val noPassword = failure { selectTransport(smtp, null, maker) }
        assertEquals("Save the password again", noPassword.message)
        assertTrue(noPassword.permanent)
        val noToken = failure { selectTransport(relay, null, maker) }
        assertEquals("Set up email again", noToken.message)
        assertTrue(noToken.permanent)
        val half = failure { selectTransport(relay.copy(hasToken = false), "x", maker) }
        assertEquals("Email not set up", half.message)
        assertTrue(made.isEmpty())
    }

    @Test
    fun configuredDependsOnTheMethod() {
        assertTrue(smtp.configured)
        assertTrue(google.configured)
        assertTrue(relay.configured)
        assertFalse(google.copy(from = "").configured)
        assertFalse(relay.copy(hasToken = false).configured)
        assertFalse(smtp.copy(method = EmailMethod.NONE).configured)
    }

    @Test
    fun oldSmtpOnlySettingsMigrateToSmtp() {
        assertEquals(EmailMethod.SMTP, storedMethod(null, "relay@gmail.com", hasPassword = true))
        assertEquals(EmailMethod.SMTP, storedMethod(null, "", hasPassword = true))
        assertEquals(EmailMethod.SMTP, storedMethod(null, "relay@gmail.com", hasPassword = false))
        assertEquals(EmailMethod.NONE, storedMethod(null, "", hasPassword = false))
        assertEquals(EmailMethod.GOOGLE, storedMethod("GOOGLE", "old@gmail.com", true))
        assertEquals(EmailMethod.RELAY, storedMethod("RELAY", "", false))
        assertEquals(EmailMethod.SMTP, storedMethod("junk", "u", true))
        // An existing, complete SMTP setup keeps working with no other change.
        val old = smtp.copy(method = storedMethod(null, smtp.user, smtp.hasPassword))
        assertTrue(old.configured)
        assertTrue(old.active)
        assertSame(smtpSent, selectTransport(old, "pw", maker))
    }

    @Test
    fun gmailRequestCarriesTheMessageAsBase64UrlRaw() {
        val message = "Subject: x\r\n\r\n??>>~~ ünïcode"
        val request = gmailSendRequest("ya29.token", message)
        assertEquals("POST", request.method)
        assertEquals("https://gmail.googleapis.com/gmail/v1/users/me/messages/send", request.url)
        assertEquals("Bearer ya29.token", request.headers["Authorization"])
        assertEquals("application/json; charset=UTF-8", request.headers["Content-Type"])
        val raw = Regex("\"raw\":\"([^\"]*)\"").find(request.body!!)!!.groupValues[1]
        assertFalse(raw.contains('+') || raw.contains('/') || raw.contains('='))
        assertEquals(message, String(Base64.getUrlDecoder().decode(raw), Charsets.UTF_8))
        assertEquals("{\"raw\":\"$raw\"}", request.body)
    }

    @Test
    fun userInfoRequestAndReply() {
        val request = userInfoRequest("tok")
        assertEquals("GET", request.method)
        assertEquals("https://www.googleapis.com/oauth2/v3/userinfo", request.url)
        assertEquals("Bearer tok", request.headers["Authorization"])
        val reply = """{"sub":"1","email":"me@gmail.com","email_verified":true}"""
        assertEquals("me@gmail.com", parseUserEmail(reply))
        assertNull(parseUserEmail("""{"sub":"1"}"""))
        assertNull(parseUserEmail("not json"))
    }

    private class FakeTokens(var fail: SendFailure? = null) : GoogleTokens {
        val cleared = mutableListOf<String>()

        override fun token(): String {
            fail?.let { throw it }
            return "tok-1"
        }

        override fun clear(token: String) {
            cleared.add(token)
        }
    }

    @Test
    fun gmailTransportSendsAndMapsFailures() {
        val seen = mutableListOf<HttpRequest>()
        var code = 200
        val http = Http { request ->
            seen.add(request)
            HttpResponse(code, "{}")
        }
        val tokens = FakeTokens()
        val transport = GmailTransport("me@gmail.com", tokens, http)
        transport.send("inbox@example.com", "SIM 1 / Bank", "Code 1234")
        assertEquals("Bearer tok-1", seen.single().headers["Authorization"])
        val raw = Regex("\"raw\":\"([^\"]*)\"").find(seen.single().body!!)!!.groupValues[1]
        val message = String(Base64.getUrlDecoder().decode(raw), Charsets.UTF_8)
        assertTrue(message.contains("From: Relay <me@gmail.com>\r\n"))
        assertTrue(message.contains("To: inbox@example.com\r\n"))

        code = 401
        val stale = failure { transport.send("inbox@example.com", "s", "b") }
        assertFalse(stale.permanent)
        assertEquals(listOf("tok-1"), tokens.cleared)
        for (other in listOf(400, 403, 429, 500, 503)) {
            code = other
            assertFalse(failure { transport.send("a@b.co", "s", "b") }.permanent)
        }
        tokens.fail = SendFailure(SIGN_IN_AGAIN, permanent = true)
        val signIn = failure { transport.send("a@b.co", "s", "b") }
        assertTrue(isPermanent(signIn))
        assertEquals("Sign in with Google again", errorText(signIn))
    }

    @Test
    fun relayRequestsHaveTheRightShape() {
        val api = RelayApi("https://relay.example.com/", Http { HttpResponse(200, "{}") })
        val register = api.registerRequest("me@example.com")
        assertEquals("POST", register.method)
        assertEquals("https://relay.example.com/api/register", register.url)
        assertEquals("""{"email":"me@example.com"}""", register.body)
        assertNull(register.headers["Authorization"])
        val verify = api.verifyRequest("ch1", "012345")
        assertEquals("https://relay.example.com/api/verify", verify.url)
        assertEquals("""{"challenge":"ch1","code":"012345"}""", verify.body)
        val send = api.sendRequest("v1.a.b", "Sub \"q\"", "line 1\nline 2")
        assertEquals("https://relay.example.com/api/send", send.url)
        assertEquals("Bearer v1.a.b", send.headers["Authorization"])
        assertEquals("""{"subject":"Sub \"q\"","body":"line 1\nline 2"}""", send.body)
        val revoke = api.revokeRequest("v1.a.b")
        assertEquals("https://relay.example.com/api/revoke", revoke.url)
        assertEquals("Bearer v1.a.b", revoke.headers["Authorization"])
    }

    @Test
    fun relayRepliesMapToResultsAndShortErrors() {
        var reply = HttpResponse(200, """{"challenge":"ch1"}""")
        val api = RelayApi("https://relay.example.com", Http { reply })
        assertEquals("ch1", api.register(" me@example.com "))
        reply = HttpResponse(200, """{"token":"v1.x.y","email":"me@example.com","extra":1}""")
        assertEquals(Device("v1.x.y", "me@example.com"), api.verify("ch1", "123456"))
        reply = HttpResponse(400, """{"error":"wrong_code"}""")
        assertEquals("Wrong code", failure { api.verify("ch1", "000000") }.message)
        reply = HttpResponse(429, """{"error":"too_many"}""")
        assertEquals("Too many tries. Wait an hour.", failure { api.register("a@b.co") }.message)
        reply = HttpResponse(410, """{"error":"expired"}""")
        assertEquals("Code expired. Tap Send again.", failure { api.verify("c", "1") }.message)
        reply = HttpResponse(400, """{"error":"bad_email"}""")
        assertEquals(ADDRESS_HINT, failure { api.register("x") }.message)
        reply = HttpResponse(502, "<html>")
        assertEquals("Server error (502)", failure { api.register("a@b.co") }.message)
    }

    @Test
    fun relayWithNoAnswerIsNoConnection() {
        val api = RelayApi("https://relay.example.com", Http { throw IOException("down") })
        try {
            api.register("a@b.co")
            fail("expected IOException")
        } catch (e: SendFailure) {
            fail("no answer is not a server error")
        } catch (e: IOException) {
            assertEquals("No connection", errorText(e))
        }
    }

    @Test
    fun relaySendFailuresAndPermanence() {
        var code = 200
        val api = RelayApi("https://relay.example.com", Http { HttpResponse(code, "{}") })
        val transport = RelayTransport(api, "v1.tok")
        transport.send("ignored@example.com", "s", "b")
        for (rejected in listOf(401, 403)) {
            code = rejected
            val e = failure { transport.send("x", "s", "b") }
            assertTrue(isPermanent(e))
            assertEquals("Set up email again", errorText(e))
        }
        for (other in listOf(400, 413, 429, 500, 502)) {
            code = other
            assertFalse(isPermanent(failure { transport.send("x", "s", "b") }))
        }
        assertNull(relaySendFailure(204))
    }

    @Test
    fun onlyTheThreeAuthFailuresArePermanent() {
        assertTrue(isPermanent(SendFailure(SIGN_IN_AGAIN, permanent = true)))
        assertTrue(isPermanent(relaySendFailure(401)!!))
        assertTrue(isPermanent(relaySendFailure(403)!!))
        assertTrue(isPermanent(smtpFailure(535)))
        assertFalse(isPermanent(gmailFailure(401)!!))
        assertFalse(isPermanent(relaySendFailure(500)!!))
        assertFalse(isPermanent(smtpFailure(421)))
        assertFalse(isPermanent(IOException("reset")))
    }

    @Test
    fun relayIsHiddenWhileTheBaseIsThePlaceholder() {
        assertFalse(relayEnabled("https://relay.invalid"))
        assertFalse(relayEnabled("https://relay.invalid/"))
        assertFalse(relayEnabled("not a url"))
        assertTrue(relayEnabled("https://relay.example.com"))
        assertTrue(relayEnabled("https://invalid.example.com"))
    }
}
