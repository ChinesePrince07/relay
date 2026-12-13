package org.andypandy.relay

// Pure rules added for parity: country codes, word conditions, safety limits. No Android types.

const val DUPLICATE_WINDOW_MS = 60_000L
const val MAX_PER_MINUTE = 15

const val NOTE_DUPLICATE = "Skipped: duplicate"
const val NOTE_TOO_MANY = "Skipped: too many texts in a minute"
const val NOTE_ROAMING = "Texts are off while roaming"

/** A saved number without a leading `+` has no country code. */
fun missingCountryCode(number: String): Boolean {
    val text = number.trim()
    return text.isNotEmpty() && !text.startsWith("+")
}

fun wordList(text: String): List<String> {
    return text.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

/**
 * Word conditions, matched case-insensitively against sender and body. [only] passes when it is
 * empty or any of its words appears; [never] blocks when any of its words appears.
 */
fun wordsAllow(only: String, never: String, sender: String, body: String): Boolean {
    val haystack = "$sender\n$body"
    val required = wordList(only)
    val blocked = wordList(never)
    if (blocked.any { haystack.contains(it, ignoreCase = true) }) {
        return false
    }
    return required.isEmpty() || required.any { haystack.contains(it, ignoreCase = true) }
}

/**
 * Always-on safety limits: the same sender and body once per minute, and at most
 * [MAX_PER_MINUTE] forwards per minute overall. Only forwards that pass are counted.
 */
class SafetyLimits(private val clock: () -> Long = System::currentTimeMillis) {
    private data class Sent(val at: Long, val sender: String, val body: String)

    // ponytail: in memory for the process; a restart clears it, which only loosens one minute.
    private var recent = listOf<Sent>()

    /** Returns the skip note, or null after recording the forward. */
    @Synchronized
    fun check(sender: String, body: String): String? {
        val now = clock()
        recent = recent.filter { now - it.at < DUPLICATE_WINDOW_MS }
        if (recent.any { it.sender == sender && it.body == body }) {
            return NOTE_DUPLICATE
        }
        if (recent.size >= MAX_PER_MINUTE) {
            return NOTE_TOO_MANY
        }
        recent = recent + Sent(now, sender, body)
        return null
    }
}
