package org.andypandy.relay

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParityTest {
    private val email = Email(
        enabled = true,
        method = EmailMethod.SMTP,
        user = "u",
        hasPassword = true,
    )
    private val base = Settings(
        phones = lines("+14155550142"),
        emails = listOf(Recipient(3, "me@example.com")),
        email = email,
    )
    private val smsTarget = sms(1, "+14155550142")
    private val mailTarget = mailTarget("me@example.com")

    // Send failures

    @Test
    fun resultCodesMapToShortLines() {
        assertEquals("Could not send", sendErrorText(1))
        assertEquals("Airplane mode or radio off", sendErrorText(2))
        assertEquals("No signal", sendErrorText(4))
        assertEquals("Too many texts at once. Android paused sending.", sendErrorText(5))
        assertEquals("Short codes are blocked", sendErrorText(7))
        assertEquals("Short codes are blocked", sendErrorText(8))
        assertEquals("Network refused the text", sendErrorText(10))
        val country = "Network could not deliver it. Check the country code."
        assertEquals(country, sendErrorText(16))
        assertEquals(country, sendErrorText(17))
        assertEquals("Could not send (code 3)", sendErrorText(3))
        assertEquals("Could not send (code 99)", sendErrorText(99))
    }

    @Test
    fun failedSmsKeepsItsCodeAndRetryClearsIt() {
        val start = entry(Delivery(1, "+1", Status.SENDING, at = 0))
        val failed = withSentResult(start, "line1", 1, ok = false, code = 16)
        val d = failed.deliveries[0]
        assertEquals(Status.FAILED, d.status)
        assertEquals(16, d.code)
        val country = "Network could not deliver it. Check the country code."
        assertEquals(country, failureText(failed, 0))
        val retried = restartLines(failed, setOf("line1"), 10)
        assertNull(retried.deliveries[0].code)
        assertEquals("", retried.deliveries[0].error)
        assertNull(failureText(retried, 10))
    }

    @Test
    fun failureTextPicksTheFirstFailedLine() {
        val e = entry(
            Delivery(EMAIL_LINE, "a@b", Status.FAILED, error = "Login rejected"),
            Delivery(2, "+2", Status.FAILED, error = "No signal", code = 4),
            Delivery(1, "+1", Status.SENT),
        )
        assertEquals("No signal", failureText(e, 0))
        val noError = entry(Delivery(1, "+1", Status.FAILED))
        assertEquals("Could not send", failureText(noError, 0))
        val crashed = entry().copy(error = true)
        assertEquals("Could not send", failureText(crashed, 0))
    }

    // Country code

    @Test
    fun missingPlusIsDetected() {
        assertTrue(missingCountryCode("4155550142"))
        assertTrue(missingCountryCode(" 415 555 0142"))
        assertFalse(missingCountryCode("+14155550142"))
        assertFalse(missingCountryCode(" +1 415"))
        assertFalse(missingCountryCode(""))
    }

    // Safety limits

    @Test
    fun sameSenderAndBodyOnlyOncePerMinute() {
        var now = 0L
        val limits = SafetyLimits { now }
        assertNull(limits.check("Bank", "Code 1234"))
        now = 59_999
        assertEquals(NOTE_DUPLICATE, limits.check("Bank", "Code 1234"))
        assertNull(limits.check("Bank", "Code 5678"))
        assertNull(limits.check("Shop", "Code 1234"))
        now = 60_000
        assertNull(limits.check("Bank", "Code 1234"))
    }

    @Test
    fun atMostFifteenPerMinute() {
        var now = 0L
        val limits = SafetyLimits { now }
        for (i in 1..MAX_PER_MINUTE) {
            now = i * 1_000L
            assertNull(limits.check("S$i", "B"))
        }
        assertEquals(NOTE_TOO_MANY, limits.check("S16", "B"))
        // A skipped text is not counted: once the first forward ages out, one more fits.
        now = 61_000
        assertNull(limits.check("S16", "B"))
        assertEquals(NOTE_TOO_MANY, limits.check("S17", "B"))
    }

    @Test
    fun limitsLogANoteAndNeverFail() {
        var now = 0L
        val limits = SafetyLimits { now }
        assertTrue(decide(base, "Bank", "x", 1, limits) is Decision.Forward)
        val again = decide(base, "Bank", "x", 1, limits)
        assertEquals(Decision.Note(NOTE_DUPLICATE), again)
        // A rule skip is not counted against the limits.
        val codes = base.copy(mode = Mode.CODES)
        assertTrue(decide(codes, "Shop", "no code", 1, limits) is Decision.Skip)
        assertTrue(decide(base, "Shop", "no code", 1, limits) is Decision.Forward)
        val skipped = entry().copy(note = NOTE_DUPLICATE)
        assertFalse(isFailed(skipped, now))
        assertTrue(retryTargets(skipped, now).isEmpty())
        assertNull(failureText(skipped, now))
    }

    @Test
    fun missedCallsUseTheSameLimitsAndRoamingRule() {
        val limits = SafetyLimits { 0L }
        val first = decideCall(base, "+1 555", 1, limits, roaming = false)
        val both = listOf(smsTarget, mailTarget)
        assertEquals(Decision.Forward(both), first)
        assertEquals(Decision.Note(NOTE_DUPLICATE), decideCall(base, "+1 555", 1, limits, false))
        val off = base.copy(textWhileRoaming = false)
        val roamed = decideCall(off, "+1 777", 1, limits, roaming = true)
        assertEquals(Decision.Forward(listOf(mailTarget), NOTE_ROAMING), roamed)
        assertTrue(decideCall(base.copy(on = false), "+1 888", 1, limits, false) is Decision.Skip)
    }

    // Roaming switch

    @Test
    fun roamingSwitch() {
        val both = listOf(smsTarget, mailTarget)
        assertEquals(Decision.Forward(both), decide(base, "Bank", "x", 1, roaming = true))
        val off = base.copy(textWhileRoaming = false)
        assertEquals(Decision.Forward(both), decide(off, "Bank", "x", 1, roaming = false))
        val emailOnly = Decision.Forward(listOf(mailTarget), NOTE_ROAMING)
        assertEquals(emailOnly, decide(off, "Bank", "x", 1, roaming = true))
        val smsOnly = off.copy(email = Email())
        assertEquals(Decision.Note(NOTE_ROAMING), decide(smsOnly, "Bank", "x", 1, roaming = true))
        val mailOnly = off.copy(phones = emptyList())
        val plain = Decision.Forward(listOf(mailTarget))
        assertEquals(plain, decide(mailOnly, "Bank", "x", 1, roaming = true))
    }

    // Word conditions

    @Test
    fun wordConditionsOnTheirOwn() {
        assertTrue(wordsAllow("", "", "Bank", "hello"))
        assertTrue(wordsAllow("code, otp", "", "Bank", "Your OTP is 1"))
        assertFalse(wordsAllow("code, otp", "", "Bank", "hello"))
        assertTrue(wordsAllow("chase", "", "CHASE alerts", "hello"))
        assertFalse(wordsAllow("", "promo", "Shop", "Big PROMO today"))
        assertFalse(wordsAllow("", "shop", "Shop", "hello"))
        assertTrue(wordsAllow("", "promo, ", "Shop", "hello"))
        assertFalse(wordsAllow("code", "promo", "Shop", "promo code 1234"))
        assertTrue(wordsAllow("code", "promo", "Shop", "code 1234"))
        assertTrue(wordsAllow(" , ", " ,", "Shop", "anything"))
    }

    @Test
    fun wordConditionsApplyOnTopOfEachMode() {
        val senders = "Bank"
        val body = "Your code is 123456"
        val cases = listOf(
            Triple("", "", true),
            Triple("code", "", true),
            Triple("promo", "", false),
            Triple("", "code", false),
            Triple("", "promo", true),
            Triple("code", "bank", false),
            Triple("bank", "promo", true),
        )
        for (mode in Mode.values()) {
            for ((only, never, allowed) in cases) {
                val s = base.copy(mode = mode, senders = senders)
                    .copy(onlyWords = only, neverWords = never)
                val forwarded = decide(s, "Bank", body, 1) is Decision.Forward
                assertEquals("$mode only=$only never=$never", allowed, forwarded)
            }
            // The mode still decides first: a text the mode rejects stays skipped.
            val s = base.copy(mode = mode, senders = "Chase", onlyWords = "hello")
            val forwarded = decide(s, "Bank", "hello", 1) is Decision.Forward
            assertEquals("$mode rejects first", mode == Mode.ALL, forwarded)
        }
    }

    // Formats

    private val zone = ZoneId.of("America/Los_Angeles")
    private val time = ZonedDateTime.of(2026, 3, 4, 9, 5, 0, 0, zone).toInstant().toEpochMilli()

    private fun render(format: String, fallback: String = DEFAULT_TEXT_FORMAT): String {
        return renderFormat(format, fallback, 2, "72975", "Code 1234", time, zone)
    }

    @Test
    fun defaultFormatMatchesTheOldText() {
        assertEquals(formatForward(2, "72975", "Code 1234"), render(DEFAULT_TEXT_FORMAT))
        assertEquals("SIM 2 / 72975", render(DEFAULT_SUBJECT_FORMAT, DEFAULT_SUBJECT_FORMAT))
    }

    @Test
    fun eachPlaceholder() {
        assertEquals("2", render("{sim}"))
        assertEquals("72975", render("{sender}"))
        assertEquals("Code 1234", render("{body}"))
        assertEquals("09:05", render("{time}"))
        assertEquals("2026-03-04", render("{date}"))
        val all = render("[{sim}|{sender}] {date} {time}: {body}")
        assertEquals("[2|72975] 2026-03-04 09:05: Code 1234", all)
    }

    @Test
    fun unknownPlaceholdersStayAsTyped() {
        assertEquals("{name} {SIM} { sim } {} 2", render("{name} {SIM} { sim } {} {sim}"))
    }

    @Test
    fun valuesAreNotExpandedAgain() {
        val out = renderFormat("{body}", "", 1, "{sim}", "say {sender}", time, zone)
        assertEquals("say {sender}", out)
    }

    @Test
    fun emptyFormatFallsBackToTheDefault() {
        assertEquals(render(DEFAULT_TEXT_FORMAT), render(""))
        assertEquals(render(DEFAULT_TEXT_FORMAT), render("   \n"))
    }

    @Test
    fun newlines() {
        assertEquals("72975\nCode 1234", render("{sender}\n{body}"))
        assertEquals("72975\nCode 1234", render("{sender}\\n{body}"))
        val subject = renderSubject(
            Settings(subjectFormat = "{sender}\n{body}"),
            1,
            "Bank",
            "line one\nline two",
            time,
        )
        assertEquals("Bank line one line two", subject)
    }

    @Test
    fun savedSubjectIsUsedForEmail() {
        val e = entry().copy(slot = 2, sender = "72975", subject = "OTP from 72975")
        assertEquals("OTP from 72975", emailSubject(e))
        assertEquals("SIM 2 / 72975", emailSubject(e.copy(subject = "")))
        assertEquals("Relay test from SIM 2", emailSubject(e.copy(kind = Kind.TEST)))
    }

    // Activity filters

    @Test
    fun sentChipShowsOnlyFullySentEntries() {
        val sent = entry(Delivery(1, "+1", Status.SENT)).copy(id = 1)
        val failed = entry(Delivery(1, "+1", Status.FAILED)).copy(id = 2)
        val skipped = entry().copy(id = 3, note = NOTE_TOO_MANY)
        val mixed = entry(Delivery(1, "+1", Status.SENT), Delivery(2, "+2", Status.SENDING, at = 0))
        val log = listOf(sent, failed, skipped, mixed.copy(id = 4))
        assertEquals(listOf(1L), filterLog(log, LogFilter.SENT, 0).map { it.id })
        assertEquals(listOf(2L), filterLog(log, LogFilter.FAILED, 0).map { it.id })
        assertEquals(log, filterLog(log, LogFilter.ALL, 0))
    }

    // Compatibility

    @Test
    fun oldLogEntriesStillLoad() {
        val old = """[{"id":5,"time":1,"slot":1,"sender":"Bank","body":"Hi","text":"x",""" +
            """"deliveries":[{"line":1,"number":"+1","status":"FAILED","at":1}]}]"""
        val log = LOG_JSON.decodeFromString<List<LogEntry>>(old)
        val e = log.single()
        assertNull(e.deliveries[0].code)
        assertEquals("", e.note)
        assertEquals("", e.subject)
        assertFalse(e.notified)
        assertEquals("Could not send", failureText(e, 1))
        val round = LOG_JSON.decodeFromString<List<LogEntry>>(LOG_JSON.encodeToString(log))
        assertEquals(log, round)
    }

    @Test
    fun oldSettingsGetTheNewDefaults() {
        val fresh = SettingsStore.read(emptyPreferences())
        assertEquals(Settings(), fresh)
        val old = preferencesOf(
            booleanPreferencesKey("on") to false,
            stringPreferencesKey("mode") to "CODES",
            stringPreferencesKey("line1_number") to "+14155550142",
        )
        val s = SettingsStore.read(old)
        assertFalse(s.on)
        assertEquals(Mode.CODES, s.mode)
        assertTrue(s.textWhileRoaming)
        assertEquals("", s.onlyWords)
        assertEquals("", s.neverWords)
        assertEquals(DEFAULT_TEXT_FORMAT, s.textFormat)
        assertEquals(DEFAULT_SUBJECT_FORMAT, s.subjectFormat)
        assertFalse(s.notifyFailures)
    }

    private fun entry(vararg deliveries: Delivery): LogEntry {
        return LogEntry(1, 1_000L, 1, 3, "Bank", "Hi", "SIM 1 / Bank\nHi", deliveries.toList())
    }
}
