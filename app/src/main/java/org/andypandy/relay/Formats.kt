package org.andypandy.relay

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Pure text rules: editable formats and send-failure lines. No Android types.

const val DEFAULT_TEXT_FORMAT = "SIM {sim} / {sender}\n{body}"
const val DEFAULT_SUBJECT_FORMAT = "SIM {sim} / {sender}"

private val FORMAT_TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
private val FORMAT_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)

// One pass: a placeholder or a typed backslash-n. Values put in are never expanded again.
private val TOKEN = Regex("""\{(\w+)\}|\\n""")

/**
 * Fills `{sim}`, `{sender}`, `{body}`, `{time}` (HH:mm) and `{date}` (yyyy-MM-dd). Unknown
 * placeholders stay as typed; a typed `\n` becomes a new line; a blank format uses [fallback].
 */
fun renderFormat(
    format: String,
    fallback: String,
    sim: Int,
    sender: String,
    body: String,
    time: Long,
    zone: ZoneId,
): String {
    val pattern = format.ifBlank { fallback }
    val at = Instant.ofEpochMilli(time).atZone(zone)
    return TOKEN.replace(pattern) { match ->
        when (match.groupValues[1]) {
            "" -> "\n"
            "sim" -> sim.toString()
            "sender" -> sender
            "body" -> body
            "time" -> FORMAT_TIME.format(at)
            "date" -> FORMAT_DATE.format(at)
            else -> match.value
        }
    }
}

fun renderText(settings: Settings, sim: Int, sender: String, body: String, time: Long): String {
    val zone = ZoneId.systemDefault()
    return renderFormat(settings.textFormat, DEFAULT_TEXT_FORMAT, sim, sender, body, time, zone)
}

/** The subject is one line: new lines in the format or the values become spaces. */
fun renderSubject(settings: Settings, sim: Int, sender: String, body: String, time: Long): String {
    val zone = ZoneId.systemDefault()
    val format = settings.subjectFormat
    val text = renderFormat(format, DEFAULT_SUBJECT_FORMAT, sim, sender, body, time, zone)
    return text.replace(Regex("""\s*[\r\n]+\s*"""), " ").trim()
}

/** One short line for an SmsManager sent result code (RESULT_ERROR_* and RESULT_*_ERROR). */
fun sendErrorText(code: Int): String {
    return when (code) {
        1 -> "Could not send"
        2 -> "Airplane mode or radio off"
        4 -> "No signal"
        5 -> "Too many texts at once. Android paused sending."
        7, 8 -> "Short codes are blocked"
        10 -> "Network refused the text"
        16, 17 -> "Network could not deliver it. Check the country code."
        else -> "Could not send (code $code)"
    }
}
