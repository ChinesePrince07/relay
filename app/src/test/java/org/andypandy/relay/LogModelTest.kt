package org.andypandy.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogModelTest {
    private fun entry(id: Long, vararg deliveries: Delivery): LogEntry {
        return LogEntry(id, 1_000L, 1, 3, "Bank", "Hi", "SIM 1 / Bank\nHi", deliveries.toList())
    }

    @Test
    fun capKeepsNewest500() {
        var log = emptyList<LogEntry>()
        for (i in 1L..LOG_CAP + 20L) {
            log = addCapped(log, entry(i))
        }
        assertEquals(LOG_CAP, log.size)
        assertEquals(LOG_CAP + 20L, log.first().id)
        assertEquals(21L, log.last().id)
    }

    @Test
    fun retryTargetsAreOnlyFailedLines() {
        val e = entry(
            1,
            Delivery(1, "+1", Status.SENT, at = 0),
            Delivery(2, "+2", Status.FAILED, at = 0),
        )
        assertEquals(listOf(2), retryTargets(e, 1_000).map { it.line })
        assertTrue(isFailed(e, 1_000))
    }

    @Test
    fun sendingTurnsFailedAfterTwoMinutes() {
        val e = entry(1, Delivery(1, "+1", Status.SENDING, at = 0))
        assertTrue(retryTargets(e, SENDING_TIMEOUT_MS).isEmpty())
        assertFalse(isFailed(e, SENDING_TIMEOUT_MS))
        assertEquals(listOf(1), retryTargets(e, SENDING_TIMEOUT_MS + 1).map { it.line })
    }

    @Test
    fun allPartsOkMeansSentAndAnyFailedPartFails() {
        val start = entry(1, Delivery(1, "+1", parts = 2), Delivery(2, "+2", parts = 2))
        var e = withSentResult(start, "line1", 1, ok = true)
        assertEquals(Status.SENDING, e.deliveries[0].status)
        e = withSentResult(e, "line1", 1, ok = true)
        assertEquals(Status.SENT, e.deliveries[0].status)
        e = withSentResult(e, "line2", 1, ok = false)
        e = withSentResult(e, "line2", 1, ok = true)
        assertEquals(Status.FAILED, e.deliveries[1].status)
    }

    @Test
    fun retryRestartsOnlyGivenLinesAndIgnoresOldCallbacks() {
        val e = entry(
            1,
            Delivery(1, "+1", Status.SENT, at = 0),
            Delivery(2, "+2", Status.FAILED, at = 0),
        )
        val retried = restartLines(e, setOf("line2"), now = 5_000)
        assertEquals(Status.SENT, retried.deliveries[0].status)
        assertEquals(Status.SENDING, retried.deliveries[1].status)
        assertEquals(2, retried.deliveries[1].attempt)
        val stale = withSentResult(retried, "line2", attempt = 1, ok = false)
        assertEquals(Status.SENDING, stale.deliveries[1].status)
        val fresh = withSentResult(retried, "line2", attempt = 2, ok = true)
        assertEquals(Status.SENT, fresh.deliveries[1].status)
    }

    @Test
    fun entryThatCrashedBeforeSendingCountsAsFailed() {
        val e = entry(1).copy(error = true)
        assertTrue(isFailed(e, 0))
        assertTrue(retryTargets(e, 0).isEmpty())
    }

    @Test
    fun oldLogFilesStillLoad() {
        // Written by the first version: no kind, no delivery error, no email delivery.
        val old = """[{"id":5,"time":1000,"slot":1,"subId":3,"sender":"Bank","body":"Hi",""" +
            """"text":"SIM 1 / Bank\nHi","deliveries":[{"line":1,"number":"+1",""" +
            """"status":"SENT","at":1000,"parts":1,"okParts":1}]}]"""
        val log = LOG_JSON.decodeFromString<List<LogEntry>>(old)
        assertEquals(1, log.size)
        assertEquals(Kind.SMS, log[0].kind)
        assertEquals("", log[0].deliveries[0].error)
        assertEquals(Status.SENT, log[0].deliveries[0].status)
        val again = LOG_JSON.decodeFromString<List<LogEntry>>(LOG_JSON.encodeToString(log))
        assertEquals(log, again)
    }

    @Test
    fun emailDeliveryStoresTheAddressAndRoundTrips() {
        val e = entry(1, Delivery(EMAIL_LINE, "me@example.com", Status.FAILED, error = "Timed out"))
            .copy(kind = Kind.CALL)
        val back = LOG_JSON.decodeFromString<LogEntry>(LOG_JSON.encodeToString(e))
        assertEquals(e, back)
    }

    @Test
    fun emailResultAppliesOnlyToTheCurrentAttempt() {
        val start = entry(1, Delivery(1, "+1"), Delivery(EMAIL_LINE, "me@example.com"))
        val key = "line$EMAIL_LINE"
        val failed = withEmailResult(start, key, attempt = 1, ok = false, error = "Login rejected")
        assertEquals(Status.SENDING, failed.deliveries[0].status)
        assertEquals(Status.FAILED, failed.deliveries[1].status)
        assertEquals("Login rejected", failed.deliveries[1].error)
        assertEquals(listOf(EMAIL_LINE), retryTargets(failed, 0).map { it.line })
        val retried = restartLines(failed, setOf(key), now = 5)
        assertEquals("", retried.deliveries[1].error)
        assertEquals(2, retried.deliveries[1].attempt)
        val stale = withEmailResult(retried, key, attempt = 1, ok = true)
        assertEquals(Status.SENDING, stale.deliveries[1].status)
        assertEquals(Status.SENT, withEmailResult(retried, key, 2, ok = true).deliveries[1].status)
    }

    @Test
    fun queuedEmailDoesNotTimeOut() {
        val e = entry(7, Delivery(1, "+1", at = 0), Delivery(EMAIL_LINE, "me@example.com", at = 0))
        val late = SENDING_TIMEOUT_MS + 1
        // Work still enqueued or running: only the SMS line counts as failed.
        assertEquals(listOf(1), retryTargets(e, late, setOf(7L)).map { it.line })
        // Work gone: the usual 2-minute rule applies to email too.
        assertEquals(listOf(1, EMAIL_LINE), retryTargets(e, late).map { it.line })
        val emailOnly = entry(8, Delivery(EMAIL_LINE, "me@example.com", at = 0))
        assertFalse(isFailed(emailOnly, late, setOf(8L)))
        assertTrue(isFailed(emailOnly, late, setOf(7L)))
    }

    @Test
    fun reasonLineCarriesTheEmailError() {
        val e = entry(
            1,
            Delivery(1, "+1", Status.SENT),
            Delivery(EMAIL_LINE, "me@example.com", Status.FAILED, error = "Login rejected"),
        )
        assertEquals("Login rejected", failureText(e, 0))
        val label = deliveryLabel(e.deliveries[1], Status.FAILED)
        assertEquals("me@example.com failed: Login rejected", label)
        assertEquals("Line 1 sent", deliveryLabel(e.deliveries[0], Status.SENT))
        val ok = withEmailResult(entry(2, Delivery(EMAIL_LINE, "a@b")), "line3", 1, ok = true)
        assertEquals(null, failureText(ok, 0))
    }
}
