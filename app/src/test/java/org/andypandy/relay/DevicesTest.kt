package org.andypandy.relay

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import java.time.ZoneOffset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DevicesTest {
    private val signedIn = Devices(
        account = "me@gmail.com",
        deviceId = "phone-a",
        name = "Pixel",
        enabled = true,
        show = true,
        count = 2,
    )
    private val base = Settings(devices = signedIn)
    private val api = DevicesApi("https://relay.example.com/", Http { HttpResponse(200, "{}") })

    // Push request

    @Test
    fun pushRequestCarriesTheOriginalTextAndTheIdToken() {
        val text = "SIM 2 / Bank\nCode 1234"
        val entry = LogEntry(7, 1_700L, 2, 3, "Bank", "Code 1234", text, listOf())
        val request = api.pushRequest("id-token", pushBodyFor(entry, "phone-a"))
        assertEquals("POST", request.method)
        assertEquals("https://relay.example.com/api/devices/push", request.url)
        assertEquals("Bearer id-token", request.headers["Authorization"])
        val body = Json.parseToJsonElement(request.body!!).jsonObject
        assertEquals("phone-a", body["deviceId"]!!.jsonPrimitive.content)
        assertEquals("Bank", body["sender"]!!.jsonPrimitive.content)
        assertEquals("Code 1234", body["body"]!!.jsonPrimitive.content)
        assertEquals(2, body["sim"]!!.jsonPrimitive.int)
        assertEquals(1_700L, body["time"]!!.jsonPrimitive.long)
    }

    @Test
    fun setupRequestsUseTheDeviceEndpoints() {
        val register = api.registerRequest("t", "phone-a", "Pixel", "fcm-1")
        assertEquals("https://relay.example.com/api/devices/register", register.url)
        val body = Json.parseToJsonElement(register.body!!).jsonObject
        assertEquals("android", body["platform"]!!.jsonPrimitive.content)
        assertEquals("fcm-1", body["fcmToken"]!!.jsonPrimitive.content)
        val list = api.listRequest("t")
        assertEquals("GET", list.method)
        assertNull(list.body)
        assertEquals("https://relay.example.com/api/devices/list", list.url)
        val remove = api.removeRequest("t", "x")
        assertEquals("https://relay.example.com/api/devices/remove", remove.url)
    }

    @Test
    fun deviceListsParseAndSetupErrorsAreShort() {
        val reply = """{"devices":[{"id":"a","name":"Pixel","platform":"android","lastSeen":5}]}"""
        val ok = DevicesApi("https://r.example", Http { HttpResponse(200, reply) })
        assertEquals(listOf(DeviceInfo("a", "Pixel", "android", 5)), ok.list("t"))
        val full = DevicesApi("https://r.example", Http {
            HttpResponse(409, """{"error":"too_many_devices"}""")
        })
        try {
            full.register("t", "phone-a", "Pixel", "fcm")
            fail("expected a failure")
        } catch (e: SendFailure) {
            assertEquals("This account already has 10 devices. Remove one first.", e.message)
        }
        assertEquals("Sign in again.", devicesSetupError(401, ""))
        assertEquals("Server error (500)", devicesSetupError(500, "oops"))
    }

    // Failure mapping

    @Test
    fun pushFailuresMapLikeEmail() {
        assertNull(devicesPushFailure(200, """{"sent":1}"""))
        val auth = devicesPushFailure(401, """{"error":"bad_token"}""")!!
        assertEquals(DEVICES_SIGN_IN, auth.message)
        assertTrue(auth.permanent)
        assertTrue(devicesPushFailure(403, "")!!.permanent)
        val none = devicesPushFailure(409, """{"error":"no_devices"}""")
        assertTrue(none is NoDevices)
        assertEquals(NO_DEVICES, none!!.message)
        val limit = devicesPushFailure(429, """{"error":"limit"}""")!!
        assertFalse(limit.permanent)
        val down = devicesPushFailure(502, """{"error":"push_failed"}""")!!
        assertEquals("Relay server error (502)", down.message)
        assertFalse(down.permanent)
        assertFalse(devicesPushFailure(409, "not json")!!.permanent)
    }

    @Test
    fun aRejectedPushThrowsTheMappedFailure() {
        val api = DevicesApi("https://r.example", Http { HttpResponse(401, "{}") })
        val body = PushBody("phone-a", "Bank", "Hi", 1, 1L)
        try {
            api.push("t", body)
            fail("expected a failure")
        } catch (e: SendFailure) {
            assertEquals(DEVICES_SIGN_IN, e.message)
        }
    }

    @Test
    fun deviceResultsUpdateTheActivityRow() {
        val sending = Delivery(DEVICES_LINE, "", Status.SENDING, 1_000L, attempt = 2)
        val line = Delivery(1, "+14155550142", Status.SENT, 1_000L)
        val entry = entry(line, sending)
        val sent = withDevicesResult(entry, 2, null)
        assertEquals(Status.SENT, sent.deliveries[1].status)
        val failed = withDevicesResult(entry, 2, SendFailure(DEVICES_SIGN_IN, permanent = true))
        assertEquals(Status.FAILED, failed.deliveries[1].status)
        assertEquals(DEVICES_SIGN_IN, failureText(failed, 1_000L))
        val label = deliveryLabel(failed.deliveries[1], Status.FAILED)
        assertEquals("My devices failed: Sign in again", label)
        assertEquals("My devices sent", deliveryLabel(sent.deliveries[1], Status.SENT))
        // An older attempt's result is ignored.
        assertEquals(entry, withDevicesResult(entry, 1, null))
    }

    @Test
    fun noOtherDevicesIsAMutedNoteNotAFailure() {
        val sending = Delivery(DEVICES_LINE, "", Status.SENDING, 1_000L)
        val alone = withDevicesResult(entry(sending), 1, NoDevices())
        assertTrue(alone.deliveries.isEmpty())
        assertEquals(NO_DEVICES, alone.note)
        val later = 1_000L + SENDING_TIMEOUT_MS * 10
        assertFalse(isFailed(alone, later))
        assertTrue(retryTargets(alone, later).isEmpty())
        val roaming = entry(sending).copy(note = NOTE_ROAMING)
        assertEquals("$NOTE_ROAMING · $NO_DEVICES", withDevicesResult(roaming, 1, NoDevices()).note)
    }

    @Test
    fun aQueuedPushWaitsForTheNetworkInsteadOfTimingOut() {
        val sending = Delivery(DEVICES_LINE, "", Status.SENDING, 0L)
        val later = SENDING_TIMEOUT_MS * 3
        assertEquals(Status.SENDING, effectiveStatus(sending, later, emailBusy = true))
        assertEquals(Status.FAILED, effectiveStatus(sending, later, emailBusy = false))
    }

    // The no-re-forward rule

    @Test
    fun aReceivedPushIsShownOnlyFromAnotherDeviceAndNeverForwarded() {
        val data = mapOf(
            "kind" to "text",
            "sender" to "Bank",
            "body" to "Code 1234",
            "sim" to "1",
            "time" to "1700",
            "fromId" to "phone-b",
            "fromName" to "Work phone",
        )
        val text = pushedText(data)!!
        assertTrue(showPushed(text, signedIn))
        assertFalse(showPushed(text.copy(from = "phone-a"), signedIn))
        assertFalse(showPushed(text, signedIn.copy(show = false)))
        assertFalse(showPushed(text, Devices(show = true)))
        assertNull(pushedText(data + ("kind" to "other")))
        val received = receivedEntry(9L, text, 5_000L)
        assertEquals(Kind.RECEIVED, received.kind)
        assertEquals("Received from Work phone", received.note)
        assertEquals(1_700L, received.time)
        assertTrue(received.deliveries.isEmpty())
        // Even a broken row with deliveries is never retried, so it is never sent anywhere.
        val odd = received.copy(deliveries = listOf(Delivery(1, "+1", Status.FAILED, 0L)))
        assertTrue(retryTargets(odd, 10_000L).isEmpty())
        assertFalse(isFailed(received, 10_000L))
    }

    @Test
    fun receivedFieldsGetSafeDefaults() {
        val text = pushedText(mapOf("kind" to "text"))!!
        assertEquals("Unknown sender", text.sender)
        assertEquals("another device", text.fromName)
        assertEquals(42L, receivedEntry(1L, text, 42L).time)
    }

    // Settings and targets

    @Test
    fun oldSettingsLoadWithMyDevicesOff() {
        val old = preferencesOf(
            booleanPreferencesKey("on") to true,
            stringPreferencesKey("line1_number") to "+14155550142",
            booleanPreferencesKey("email_enabled") to false,
        )
        val s = SettingsStore.read(old)
        assertEquals(Devices(), s.devices)
        assertFalse(s.devices.configured)
        assertFalse(s.devices.active)
        assertEquals(listOf(1), activeTargets(s).map { it.line })
    }

    @Test
    fun myDevicesIsADestinationWhenSignedInAndOn() {
        assertEquals(listOf(DEVICES_LINE), activeTargets(base).map { it.line })
        assertFalse(Target(DEVICES_LINE, "").isSms)
        assertTrue(activeTargets(base.copy(devices = signedIn.copy(enabled = false))).isEmpty())
        // Not an SMS line: ready without SEND_SMS, and kept while roaming.
        assertTrue(isReady(base, receive = true, send = false))
        val roaming = base.copy(phones = lines("+14155550142"), textWhileRoaming = false)
        val decision = decide(roaming, "Bank", "Hi", 1, null, roaming = true)
        assertEquals(Decision.Forward(listOf(Target(DEVICES_LINE, "")), NOTE_ROAMING), decision)
    }

    @Test
    fun tileTextShowsSetUpOrTheDeviceCount() {
        assertEquals("Set up", devicesTileText(Devices()))
        assertEquals("Set up", devicesTileText(Devices(account = "me@gmail.com")))
        assertEquals("2 devices", devicesTileText(signedIn))
        assertEquals("1 device", devicesTileText(signedIn.copy(count = 1)))
    }

    @Test
    fun theFeatureIsHiddenWithoutServerOrFirebase() {
        assertTrue(devicesOffered("https://relay.example.com", hasFirebase = true))
        assertFalse(devicesOffered("https://relay.invalid", hasFirebase = true))
        assertFalse(devicesOffered("https://relay.example.com", hasFirebase = false))
        assertEquals("https://relay.example.com/app", webAppLink("https://relay.example.com/"))
    }

    @Test
    fun deviceRowsSayWhichIsThisPhone() {
        val utc = ZoneOffset.UTC
        val web = DeviceInfo("b", "iPhone", "web", 1_765_497_600_000L)
        assertEquals("Web · last seen Dec 12", deviceDetail(web, "a", utc))
        val mine = DeviceInfo("a", "P", "android")
        assertEquals("Android · this phone", deviceDetail(mine, "a", utc))
        assertEquals("Android", deviceDetail(DeviceInfo("c", "P", "android"), "a", utc))
    }

    private fun entry(vararg deliveries: Delivery): LogEntry {
        return LogEntry(1, 1_000L, 1, 3, "Bank", "Hi", "SIM 1 / Bank\nHi", deliveries.toList())
    }
}
