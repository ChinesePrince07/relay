package org.andypandy.relay

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DestinationsTest {
    private val n1 = "+14155550142"
    private val n2 = "+14155550187"
    private val n3 = "+442071838750"
    private val smtp = Email(
        enabled = true,
        method = EmailMethod.SMTP,
        user = "relay@example.com",
        hasPassword = true,
    )

    // Migration

    @Test
    fun twoLinesAndOneAddressMigrateIntoLists() {
        val old = preferencesOf(
            stringPreferencesKey("line1_number") to n1,
            booleanPreferencesKey("line1_enabled") to false,
            stringPreferencesKey("line2_number") to n2,
            stringPreferencesKey("email_to") to "me@example.com",
            stringPreferencesKey("smtp_user") to "relay@example.com",
            stringPreferencesKey("smtp_password_ciphertext") to "x",
            stringPreferencesKey("smtp_password_iv") to "y",
            booleanPreferencesKey("email_enabled") to true,
        )
        val s = SettingsStore.read(old)
        assertEquals(listOf(Phone(1, n1, "", false), Phone(2, n2)), s.phones)
        assertEquals(listOf(Recipient(3, "me@example.com")), s.emails)
        assertTrue(s.email.configured)
        val expected = listOf(sms(2, n2), mailTarget("me@example.com"))
        assertEquals(expected, activeTargets(s))
        assertEquals(FIRST_NEW_ID, SettingsStore.readDests(old).nextId)
    }

    @Test
    fun emptyLineTwoAndNoEmailSetUp() {
        val old = preferencesOf(
            stringPreferencesKey("line1_number") to n1,
            stringPreferencesKey("line2_number") to "",
            booleanPreferencesKey("line2_enabled") to true,
        )
        val s = SettingsStore.read(old)
        assertEquals(listOf(Phone(1, n1)), s.phones)
        assertTrue(s.emails.isEmpty())
        assertFalse(s.email.configured)
        assertEquals(listOf(sms(1, n1)), activeTargets(s))
    }

    @Test
    fun emptyLineOneMovesLineTwoUpAndAnAddressWithoutSetupWaits() {
        val old = preferencesOf(
            stringPreferencesKey("line2_number") to n2,
            stringPreferencesKey("email_to") to "me@example.com",
        )
        val s = SettingsStore.read(old)
        assertEquals(listOf(Phone(2, n2)), s.phones)
        assertEquals("Line 1", phoneName(s.phones[0], 1))
        assertEquals(listOf(Recipient(3, "me@example.com")), s.emails)
        assertFalse(s.email.configured)
        assertEquals(listOf(sms(2, n2, position = 1)), activeTargets(s))
    }

    @Test
    fun freshSettingsHaveEmptyLists() {
        val s = SettingsStore.read(emptyPreferences())
        assertTrue(s.phones.isEmpty())
        assertTrue(s.emails.isEmpty())
    }

    @Test
    fun savedListsWinOverTheOldKeysAndBadJsonFallsBack() {
        val saved = preferencesOf(
            stringPreferencesKey("line1_number") to n1,
            stringPreferencesKey("phones_json") to """[{"id":9,"number":"$n3","name":"Mum"}]""",
            stringPreferencesKey("emails_json") to "[]",
            intPreferencesKey("next_destination_id") to 12,
        )
        val dests = SettingsStore.readDests(saved)
        assertEquals(listOf(Phone(9, n3, "Mum")), dests.phones)
        assertTrue(dests.emails.isEmpty())
        assertEquals(12, dests.nextId)
        val broken = preferencesOf(
            stringPreferencesKey("line1_number") to n1,
            stringPreferencesKey("phones_json") to "not json",
        )
        assertEquals(listOf(Phone(1, n1)), SettingsStore.readDests(broken).phones)
    }

    // Stable ids

    @Test
    fun idsStayStableAndAreNeverReused() {
        var d = Dests(lines(n1, true, n2), listOf(Recipient(3, "a@x.com")), FIRST_NEW_ID)
        d = d.addPhone(n3, "")
        assertEquals(listOf(1, 2, 4), d.phones.map { it.id })
        d = d.removePhone(4).removePhone(1)
        d = d.addPhone(n3, "")
        assertEquals(listOf(2, 5), d.phones.map { it.id })
        d = d.removeEmail(3).addEmail("b@x.com")
        assertEquals(listOf(6), d.emails.map { it.id })
        assertEquals(7, d.nextId)
        // The counter is kept across saves, and never falls behind an id in use.
        assertEquals(9, nextDestId(9, d.phones, d.emails))
        assertEquals(7, nextDestId(null, d.phones, d.emails))
        assertEquals(FIRST_NEW_ID, nextDestId(null, emptyList(), emptyList()))
    }

    @Test
    fun undoPutsTheSameDestinationBackInItsPlace() {
        val start = Dests(lines(n1, true, n2), emptyList(), FIRST_NEW_ID).addPhone(n3, "Mum")
        val removed = start.removePhone(2)
        val back = removed.restorePhone(start.phones[1], 1)
        assertEquals(start.phones, back.phones)
        assertEquals(back, back.restorePhone(start.phones[1], 1))
        val mail = Dests(emptyList(), emptyList(), 4).addEmail("a@x.com").addEmail("b@x.com")
        val undone = mail.removeEmail(4).restoreEmail(mail.emails[0], 0)
        assertEquals(mail.emails, undone.emails)
    }

    @Test
    fun namesAreTrimmedAndCapped() {
        val long = "  A very long name for my mother  "
        val d = Dests(emptyList(), emptyList(), 4).addPhone(n1, long)
        assertEquals("A very long name for my", d.phones[0].name)
    }

    // Duplicates

    @Test
    fun duplicateNumbersCompareLikeSameNumber() {
        val phones = lines(n1, true, n2)
        assertTrue(isDuplicateNumber(phones, "(415) 555-0142", null))
        assertTrue(isDuplicateNumber(phones, "4155550187", null))
        assertFalse(isDuplicateNumber(phones, n1, exceptId = 1))
        assertFalse(isDuplicateNumber(phones, n3, null))
    }

    @Test
    fun duplicateAddressesIgnoreCaseAndSpaces() {
        val emails = listOf(Recipient(3, "Me@Example.com"))
        assertTrue(isDuplicateAddress(emails, " me@example.com ", null))
        assertFalse(isDuplicateAddress(emails, "me@example.com", exceptId = 3))
        assertFalse(isDuplicateAddress(emails, "you@example.com", null))
        val d = Dests(emptyList(), emails, 4)
        assertEquals(d, d.ensureEmail("ME@example.com"))
        assertEquals(2, d.ensureEmail("you@example.com").emails.size)
    }

    // Display names

    @Test
    fun displayNamesByPositionOrByName() {
        assertEquals("Line 3", phoneName(Phone(9, n1), 3))
        assertEquals("Line 1", phoneName(Phone(9, n1, "   "), 1))
        assertEquals("Mum", phoneName(Phone(9, n1, " Mum "), 2))
        val phones = listOf(Phone(4, n1), Phone(7, n2, "Work"), Phone(8, n3))
        assertEquals("Line 1", phoneName(phones, 4))
        assertEquals("Work", phoneName(phones, 7))
        assertEquals("Line 3", phoneName(phones, 8))
        val s = Settings(phones = phones)
        assertEquals(listOf("Line 1", "Work", "Line 3"), activeTargets(s).map { it.name })
    }

    // Per-recipient deliveries and retry

    @Test
    fun everyAddressIsItsOwnDelivery() {
        val off = Recipient(6, "c@x.com", false)
        val emails = listOf(Recipient(3, "a@x.com"), Recipient(5, "b@x.com"), off)
        val s = Settings(phones = lines(n1), emails = emails, email = smtp)
        val targets = activeTargets(s)
        assertEquals(listOf("phone1", "email3", "email5"), targets.map { it.key })
        // One address per email: recipients never see each other.
        assertEquals(listOf("a@x.com", "b@x.com"), targets.drop(1).map { it.number })
        val deliveries = targets.map { deliveryOf(it, Status.SENDING, 0) }
        val entry = LogEntry(1, 0, 1, -1, "Bank", "Hi", "Hi", deliveries)
        var e = withEmailResult(entry, "email3", 1, ok = false, error = "Mailbox full")
        e = withEmailResult(e, "email5", 1, ok = true)
        e = withSentResult(e, "phone1", 1, ok = true)
        val statuses = e.deliveries.map { it.status }
        assertEquals(listOf(Status.SENT, Status.FAILED, Status.SENT), statuses)
        assertEquals(listOf("email3"), retryTargets(e, 0).map { it.key })
        val retried = restartLines(e, setOf("email3"), 10)
        assertEquals(listOf(1, 2, 1), retried.deliveries.map { it.attempt })
        assertEquals("a@x.com failed: Mailbox full", deliveryLabel(e.deliveries[1], Status.FAILED))
        assertEquals("Line 1 sent", deliveryLabel(e.deliveries[0], Status.SENT))
    }

    @Test
    fun emailOffAsAWholeSendsToNoAddress() {
        val emails = listOf(Recipient(3, "a@x.com"), Recipient(5, "b@x.com"))
        val s = Settings(emails = emails, email = smtp.copy(enabled = false))
        assertTrue(activeTargets(s).isEmpty())
    }

    @Test
    fun testsGoToOneDestination() {
        val target = phoneTarget(Phone(7, n2, "Mum"), 2)
        assertEquals(Target(SMS_LINE, n2, "phone7", "Mum"), target)
        val mail = emailTarget(Recipient(5, "a@x.com"))
        assertEquals(Target(EMAIL_LINE, "a@x.com", "email5", "a@x.com"), mail)
    }

    // Old log entries

    @Test
    fun oldLogEntriesLoadWithTheirLabels() {
        val old = """[{"id":5,"time":1000,"slot":1,"sender":"Bank","body":"Hi",""" +
            """"text":"Hi","deliveries":[""" +
            """{"line":1,"number":"+1","status":"SENT"},""" +
            """{"line":2,"number":"+2","status":"FAILED","error":"No signal"},""" +
            """{"line":3,"number":"me@example.com","status":"SENT"},""" +
            """{"line":4,"number":"","status":"SENT"}]}]"""
        val entry = LOG_JSON.decodeFromString<List<LogEntry>>(old)[0]
        val labels = entry.deliveries.map { deliveryLabel(it, it.status) }
        val expected = listOf(
            "Line 1 sent",
            "Line 2 failed: No signal",
            "me@example.com sent",
            "My devices sent",
        )
        assertEquals(expected, labels)
        assertEquals(listOf("line1", "line2", "line3", "line4"), entry.deliveries.map { it.key })
        assertEquals(DEVICES_KEY, entry.deliveries[3].key)
        assertEquals(listOf("line2"), retryTargets(entry, 0).map { it.key })
        val emailWithoutAddress = Delivery(EMAIL_LINE, "", Status.SENT)
        assertEquals("Email sent", deliveryLabel(emailWithoutAddress, Status.SENT))
    }

    @Test
    fun newEntriesKeepTheNameFromSendTime() {
        val sent = deliveryOf(phoneTarget(Phone(7, n2, "Mum"), 2), Status.SENT, 0)
        val back = LOG_JSON.decodeFromString<Delivery>(LOG_JSON.encodeToString(sent))
        assertEquals(sent, back)
        // Renamed or removed later: Activity still reads the name it was sent under.
        assertEquals("Mum sent", deliveryLabel(back, Status.SENT))
        val third = deliveryOf(phoneTarget(Phone(9, n3), 3), Status.FAILED, 0)
        assertEquals("Line 3 failed", deliveryLabel(third, Status.FAILED))
    }

    // Relay keeps one address

    @Test
    fun relayIsFixedToItsVerifiedAddress() {
        assertFalse(canAddEmail(Email(method = EmailMethod.RELAY, hasToken = true)))
        assertTrue(canAddEmail(Email(method = EmailMethod.GOOGLE, from = "me@gmail.com")))
        assertTrue(canAddEmail(smtp))
        assertFalse(canAddEmail(Email()))
        val list = Dests(emptyList(), listOf(Recipient(3, "a@x.com"), Recipient(5, "b@x.com")), 6)
        assertEquals(listOf(Recipient(5, "B@x.com")), list.onlyEmail("B@x.com ").emails)
        val fresh = list.onlyEmail("c@x.com")
        assertEquals(listOf(Recipient(6, "c@x.com")), fresh.emails)
        assertEquals(7, fresh.nextId)
    }

    // Setup and Home text

    @Test
    fun smsCountLineFromThreeNumbersOn() {
        assertNull(smsCountLine(lines(n1, true, n2)))
        val three = lines(n1, true, n2) + Phone(4, n3)
        assertEquals("Each text is sent 3 times, once per number.", smsCountLine(three))
        assertNull(smsCountLine(three.map { if (it.id == 4) it.copy(enabled = false) else it }))
        val four = three + Phone(5, "+12125550100")
        assertEquals("Each text is sent 4 times, once per number.", smsCountLine(four))
    }

    @Test
    fun statusLineCountsEveryDestinationThatIsOn() {
        val emails = listOf(Recipient(3, "a@x.com"), Recipient(5, "b@x.com"))
        val phones = lines(n1, true, n2) + Phone(4, n3)
        val s = Settings(phones = phones, emails = emails, email = smtp)
        assertEquals("SIM 1 texts go to 5 destinations.", statusLine(s, true))
        val oneOff = s.copy(emails = listOf(emails[0], emails[1].copy(enabled = false)))
        assertEquals("SIM 1 texts go to 4 destinations.", statusLine(oneOff, true))
        val mailOff = s.copy(email = smtp.copy(enabled = false))
        assertEquals("SIM 1 texts go to 3 destinations.", statusLine(mailOff, true))
        val single = Settings(emails = emails.take(1), email = smtp)
        assertEquals("SIM 1 texts go to one destination.", statusLine(single, true))
    }

    @Test
    fun emailTileShowsTheAddressOrHowMany() {
        assertEquals("Set up", emailTileText(Settings()))
        assertEquals("Add address", emailTileText(Settings(email = smtp)))
        val one = Settings(emails = listOf(Recipient(3, "a@x.com")), email = smtp)
        assertEquals("a@x.com", emailTileText(one))
        val two = one.copy(emails = one.emails + Recipient(4, "b@x.com"))
        assertEquals("2 addresses", emailTileText(two))
    }

    // Home hero chips

    @Test
    fun noPhonesGivesOneAddNumberChipThenEmail() {
        val chips = homeChips(Settings(), devicesOffered = false)
        assertEquals(listOf(ChipKind.ADD_PHONE, ChipKind.EMAIL), chips.map { it.kind })
        assertEquals("Add number", chips[0].title)
        assertFalse(chips[0].hasValue)
        assertEquals("Set up", chips[1].detail)
        assertFalse(chips[1].hasValue)
    }

    @Test
    fun chipsKeepTheOrderPhonesEmailDevices() {
        val phones = listOf(Phone(4, n1, "Mom", true), Phone(7, "4155550187", "", false))
        val settings = Settings(phones = phones, email = smtp)
        val chips = homeChips(settings, devicesOffered = true)
        val kinds = chips.map { it.kind }
        val want = listOf(ChipKind.PHONE, ChipKind.PHONE, ChipKind.EMAIL, ChipKind.DEVICES)
        assertEquals(want, kinds)
        assertEquals("Mom", chips[0].title)
        assertEquals("ends 0142", chips[0].detail)
        assertEquals(4, chips[0].phoneId)
        assertTrue(chips[0].active)
        assertFalse(chips[0].warn)
        assertEquals("Line 2", chips[1].title)
        assertEquals(7, chips[1].phoneId)
        assertFalse(chips[1].active)
        assertTrue(chips[1].warn)
        assertTrue(chips[2].hasValue)
        assertEquals("Add address", chips[2].detail)
        assertEquals("My devices", chips[3].title)
        assertEquals("Set up", chips[3].detail)
        assertFalse(chips[3].hasValue)
    }

    @Test
    fun aPhoneWithoutNumberAsksForOne() {
        val settings = Settings(phones = listOf(Phone(2, "", "Work", true)))
        val chip = homeChips(settings, devicesOffered = false)[0]
        assertEquals("Work", chip.title)
        assertEquals("Add number", chip.detail)
        assertFalse(chip.hasValue)
    }

    @Test
    fun sourceLineOmitsAnUnknownCarrier() {
        assertEquals("SIM 1 · Verizon", sourceLine(1, "Verizon"))
        assertEquals("SIM 2", sourceLine(2, ""))
        assertEquals("SIM 2", sourceLine(2, "  "))
    }
}
