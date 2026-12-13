package org.andypandy.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForwardingTest {
    private val base = Settings(
        on = true,
        mode = Mode.ALL,
        phones = lines("+14155550142", true, "+14155550187", true),
        emails = listOf(Recipient(3, "me@example.com")),
        slot = 1,
    )

    private fun targets(decision: Decision): List<Target> = (decision as Decision.Forward).targets

    private fun skipped(decision: Decision): Boolean = decision is Decision.Skip

    @Test
    fun everyTextForwardsToBothLines() {
        val d = decide(base, "72975", "Hello", 1)
        assertEquals(listOf(sms(1, "+14155550142"), sms(2, "+14155550187")), targets(d))
    }

    @Test
    fun masterOffSkips() {
        assertTrue(skipped(decide(base.copy(on = false), "72975", "Hello", 1)))
    }

    @Test
    fun wrongSlotSkipsAndUnknownSlotMatches() {
        assertTrue(skipped(decide(base, "72975", "Hello", 2)))
        assertFalse(skipped(decide(base, "72975", "Hello", null)))
        assertFalse(skipped(decide(base.copy(slot = 2), "72975", "Hello", 2)))
    }

    @Test
    fun loopGuardSkipsSavedNumbersEvenWhenDisabled() {
        assertTrue(skipped(decide(base, "(415) 555-0142", "Hi", 1)))
        assertTrue(skipped(decide(base, "4155550187", "Hi", 1)))
        val disabled = base.copy(phones = lines("+14155550142", true, "+14155550187", false))
        assertTrue(skipped(decide(disabled, "+1 415 555 0187", "Hi", 1)))
    }

    @Test
    fun codesMode() {
        val codes = base.copy(mode = Mode.CODES)
        assertFalse(skipped(decide(codes, "Bank", "Your code is 482913.", 1)))
        assertFalse(skipped(decide(codes, "Bank", "1234", 1)))
        assertFalse(skipped(decide(codes, "Bank", "Code:12345678!", 1)))
        assertTrue(skipped(decide(codes, "Bank", "Call 123 now", 1)))
        assertTrue(skipped(decide(codes, "Bank", "Ref 123456789", 1)))
        assertTrue(skipped(decide(codes, "Bank", "No digits here", 1)))
    }

    @Test
    fun sendersMode() {
        val senders = base.copy(mode = Mode.SENDERS, senders = "Chase, +1 (212) 555-0100, 72975")
        assertFalse(skipped(decide(senders, "CHASE Alerts", "x", 1)))
        assertFalse(skipped(decide(senders, "2125550100", "x", 1)))
        assertFalse(skipped(decide(senders, "+12125550100", "x", 1)))
        assertFalse(skipped(decide(senders, "72975", "x", 1)))
        assertTrue(skipped(decide(senders, "172975", "x", 1)))
        assertTrue(skipped(decide(senders, "Amex", "x", 1)))
        assertTrue(skipped(decide(base.copy(mode = Mode.SENDERS), "Chase", "x", 1)))
    }

    @Test
    fun disabledLineAndLineWithoutNumberAreLeftOut() {
        val oneOff = base.copy(phones = lines("+14155550142", false, "+14155550187"))
        assertEquals(listOf(sms(2, "+14155550187")), targets(decide(oneOff, "Bank", "x", 1)))
        val noNumber = base.copy(phones = lines("+14155550142", true, "", true))
        assertEquals(listOf(sms(1, "+14155550142")), targets(decide(noNumber, "Bank", "x", 1)))
        val none = base.copy(phones = lines("", true, "+14155550187", false))
        assertTrue(skipped(decide(none, "Bank", "x", 1)))
    }

    @Test
    fun numberMatching() {
        assertTrue(sameNumber("+14155550142", "(415) 555-0142"))
        assertTrue(sameNumber("+44 7700 900123", "7700900123"))
        assertTrue(sameNumber("72975", "72975"))
        assertFalse(sameNumber("72975", "172975"))
        assertFalse(sameNumber("Chase", "Chase"))
        assertFalse(sameNumber("+14155550142", "+14155550143"))
    }

    @Test
    fun formats() {
        val text = formatForward(1, "72975", "Your code is 1234")
        assertEquals("SIM 1 / 72975\nYour code is 1234", text)
        assertEquals("SIM 2 / Missed call\n+14155550100", formatMissedCall(2, "+14155550100"))
        assertEquals("SIM 1 / Missed call\nUnknown caller", formatMissedCall(1, null))
        assertEquals("SIM 1 / Missed call\nUnknown caller", formatMissedCall(1, ""))
    }

    private val mail = Email(
        enabled = true,
        method = EmailMethod.SMTP,
        user = "relay@gmail.com",
        hasPassword = true,
    )
    private val emailTarget = mailTarget("me@example.com")
    private val line1 = sms(1, "+14155550142")
    private val line2 = sms(2, "+14155550187")
    private val noLines = base.copy(phones = lines("", true, "+14155550187", false))

    @Test
    fun statusLines() {
        assertEquals("SIM 1 texts go to 2 destinations.", statusLine(base, true))
        assertEquals("SIM 1 texts go to 3 destinations.", statusLine(base.copy(email = mail), true))
        val one = base.copy(phones = lines("+14155550142", true, "+14155550187", false))
        assertEquals("SIM 1 texts go to one destination.", statusLine(one, true))
        val emailOnly = noLines.copy(email = mail)
        assertEquals("SIM 1 texts go to one destination.", statusLine(emailOnly, true))
        val none = base.copy(phones = lines("1234567", false, "", true))
        assertEquals("No destination picked yet.", statusLine(none, true))
        assertEquals("Paused. Texts stay on this phone.", statusLine(base.copy(on = false), true))
        assertEquals("Finish setup to start forwarding.", statusLine(base, false))
    }

    @Test
    fun decideWithEmailInEachCombination() {
        val both = listOf(line1, line2)
        assertEquals(both, targets(decide(base, "Bank", "x", 1)))
        assertEquals(both + emailTarget, targets(decide(base.copy(email = mail), "Bank", "x", 1)))
        val emailOnly = noLines.copy(email = mail)
        assertEquals(listOf(emailTarget), targets(decide(emailOnly, "Bank", "x", 1)))
        val oneAndEmail = base.copy(phones = lines("+14155550142", false, "+14155550187"))
            .copy(email = mail)
        assertEquals(listOf(line2, emailTarget), targets(decide(oneAndEmail, "Bank", "x", 1)))
        val emailOff = base.copy(email = mail.copy(enabled = false))
        assertEquals(both, targets(decide(emailOff, "Bank", "x", 1)))
        assertTrue(skipped(decide(noLines.copy(email = mail.copy(enabled = false)), "B", "x", 1)))
    }

    @Test
    fun emailNeedsAddressServerUserAndPassword() {
        val noAddress = decide(noLines.copy(email = mail, emails = emptyList()), "Bank", "x", 1)
        assertEquals(Decision.Skip("no destination"), noAddress)
        for (partial in listOf(
            mail.copy(host = ""),
            mail.copy(user = ""),
            mail.copy(hasPassword = false),
        )) {
            assertFalse(partial.configured)
            val decision = decide(noLines.copy(email = partial), "Bank", "x", 1)
            assertEquals(Decision.Skip("no destination"), decision)
        }
        assertTrue(mail.configured)
    }

    @Test
    fun loopGuardIsUnchangedWithEmail() {
        val withEmail = base.copy(email = mail)
        assertTrue(skipped(decide(withEmail, "+14155550142", "Hi", 1)))
        assertFalse(skipped(decide(withEmail, "me@example.com", "Hi", 1)))
    }

    @Test
    fun readiness() {
        // SMS lines active: needs RECEIVE_SMS and SEND_SMS.
        assertTrue(isReady(base, receive = true, send = true))
        assertFalse(isReady(base, receive = true, send = false))
        assertFalse(isReady(base, receive = false, send = true))
        // Email only: SEND_SMS is not needed.
        val emailOnly = noLines.copy(email = mail)
        assertTrue(isReady(emailOnly, receive = true, send = false))
        assertFalse(isReady(emailOnly, receive = false, send = true))
        // Email plus a line still needs SEND_SMS.
        assertFalse(isReady(base.copy(email = mail), receive = true, send = false))
        // No active destination at all.
        assertFalse(isReady(noLines, receive = true, send = true))
    }

    @Test
    fun missedCallWhenRingingThenIdle() {
        var s = CallState()
        s = callStep(s, "RINGING", null, 1).state
        val withNumber = callStep(s, "RINGING", "+14155550100", 1)
        assertNull(withNumber.missed)
        val end = callStep(withNumber.state, "IDLE", null, 1)
        assertEquals(MissedCall("+14155550100", 1), end.missed)
        assertEquals(CallState(), end.state)
    }

    @Test
    fun duplicateRingingKeepsFirstNumber() {
        val first = callStep(CallState(), "RINGING", "+14155550100", 2).state
        val again = callStep(first, "RINGING", null, null).state
        assertEquals(CallState(CallPhase.RINGING, "+14155550100", 2), again)
    }

    @Test
    fun answeredOrOutgoingCallIsNotMissed() {
        var s = callStep(CallState(), "RINGING", "+1", 1).state
        s = callStep(s, "OFFHOOK", null, 1).state
        assertNull(callStep(s, "IDLE", null, 1).missed)
        val outgoing = callStep(CallState(), "OFFHOOK", null, 1).state
        assertNull(callStep(outgoing, "IDLE", null, 1).missed)
        assertNull(callStep(CallState(), "IDLE", null, 1).missed)
    }

    @Test
    fun unknownCallerIsMissedWithoutNumber() {
        val s = callStep(CallState(), "RINGING", "", 1).state
        assertEquals(MissedCall(null, 1), callStep(s, "IDLE", null, 1).missed)
    }
}
