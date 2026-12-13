package org.andypandy.relay

// Shared test helpers for the phone and email lists.

/** The two old lines as a list, as migration makes them (empty numbers dropped). */
fun lines(n1: String, on1: Boolean = true, n2: String = "", on2: Boolean = true): List<Phone> {
    return migratePhones(n1, on1, n2, on2)
}

/** The SMS target of phone [id] at [position] in the list, with no name. */
fun sms(id: Int, number: String, position: Int = id): Target {
    return Target(SMS_LINE, number, phoneKey(id), "Line $position")
}

fun mailTarget(address: String, id: Int = 3): Target = emailTarget(Recipient(id, address))
