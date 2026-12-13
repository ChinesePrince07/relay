package org.andypandy.relay

import kotlinx.serialization.Serializable

// Phone numbers and email addresses as lists with stable ids. Pure: no Android types.

const val NAME_MAX = 24
const val ALREADY_LISTED = "Already in the list."
const val RELAY_ONE_ADDRESS = "Add more addresses by using Google or your own mail server."

/** Ids 1 and 2 are the two old lines, 3 the old single address; new ids start after them. */
const val FIRST_NEW_ID = 4

/** A phone destination. [id] is never reused; [name] is optional. */
@Serializable
data class Phone(
    val id: Int,
    val number: String,
    val name: String = "",
    val enabled: Boolean = true,
) {
    val active: Boolean get() = enabled && number.isNotEmpty()
}

/** An email address. Every address gets its own email, sent the one shared way. */
@Serializable
data class Recipient(val id: Int, val address: String, val enabled: Boolean = true) {
    val active: Boolean get() = enabled && address.isNotBlank()
}

fun phoneKey(id: Int): String = "phone$id"

fun emailKey(id: Int): String = "email$id"

/** The name if set, else `Line {position}` (1-based place in the list). */
fun phoneName(phone: Phone, position: Int): String {
    return phone.name.trim().ifEmpty { "Line $position" }
}

fun phoneName(phones: List<Phone>, id: Int): String {
    val index = phones.indexOfFirst { it.id == id }
    if (index < 0) {
        return "Line ${phones.size + 1}"
    }
    return phoneName(phones[index], index + 1)
}

/** The two old lines in order, names empty, empty numbers dropped. */
fun migratePhones(number1: String?, on1: Boolean?, number2: String?, on2: Boolean?): List<Phone> {
    val first = Phone(1, number1.orEmpty(), "", on1 ?: true)
    val second = Phone(2, number2.orEmpty(), "", on2 ?: true)
    return listOf(first, second).filter { it.number.isNotEmpty() }
}

/** The old single `Send to` becomes the first address. */
fun migrateEmails(to: String?): List<Recipient> {
    val address = to.orEmpty().trim()
    if (address.isEmpty()) {
        return emptyList()
    }
    return listOf(Recipient(3, address))
}

/** The next free id: past every id in use and every id handed out before ([stored]). */
fun nextDestId(stored: Int?, phones: List<Phone>, emails: List<Recipient>): Int {
    val used = (phones.map { it.id } + emails.map { it.id }).maxOrNull() ?: 0
    return maxOf(stored ?: FIRST_NEW_ID, used + 1)
}

fun isDuplicateNumber(phones: List<Phone>, number: String, exceptId: Int?): Boolean {
    return phones.any { it.id != exceptId && sameNumber(it.number, number) }
}

fun isDuplicateAddress(emails: List<Recipient>, address: String, exceptId: Int?): Boolean {
    val wanted = address.trim()
    return emails.any { it.id != exceptId && it.address.trim().equals(wanted, ignoreCase = true) }
}

/** Both lists and the id counter, changed together and saved as one. */
data class Dests(
    val phones: List<Phone>,
    val emails: List<Recipient>,
    val nextId: Int,
) {
    fun addPhone(number: String, name: String): Dests {
        val phone = Phone(nextId, number, name.trim().take(NAME_MAX).trim())
        return copy(phones = phones + phone, nextId = nextId + 1)
    }

    fun updatePhone(id: Int, change: (Phone) -> Phone): Dests {
        return copy(phones = phones.map { if (it.id == id) change(it) else it })
    }

    fun removePhone(id: Int): Dests = copy(phones = phones.filterNot { it.id == id })

    /** Undo: the same destination back in its old place. */
    fun restorePhone(phone: Phone, index: Int): Dests {
        if (phones.any { it.id == phone.id }) {
            return this
        }
        val list = phones.toMutableList()
        list.add(index.coerceIn(0, list.size), phone)
        return copy(phones = list)
    }

    fun addEmail(address: String): Dests {
        val recipient = Recipient(nextId, address.trim())
        return copy(emails = emails + recipient, nextId = nextId + 1)
    }

    /** Adds [address] unless it is already in the list. */
    fun ensureEmail(address: String): Dests {
        if (address.isBlank() || isDuplicateAddress(emails, address, null)) {
            return this
        }
        return addEmail(address)
    }

    fun updateEmail(id: Int, change: (Recipient) -> Recipient): Dests {
        return copy(emails = emails.map { if (it.id == id) change(it) else it })
    }

    fun removeEmail(id: Int): Dests = copy(emails = emails.filterNot { it.id == id })

    fun restoreEmail(recipient: Recipient, index: Int): Dests {
        if (emails.any { it.id == recipient.id }) {
            return this
        }
        val list = emails.toMutableList()
        list.add(index.coerceIn(0, list.size), recipient)
        return copy(emails = list)
    }

    /** Relay sends only to the address it verified: the list becomes exactly that one. */
    fun onlyEmail(address: String): Dests {
        val kept = emails.firstOrNull { isDuplicateAddress(listOf(it), address, null) }
        if (kept != null) {
            return copy(emails = listOf(kept.copy(address = address.trim())))
        }
        return copy(emails = emptyList()).addEmail(address)
    }
}

/** More addresses need Google or SMTP; relay is fixed to its one verified address. */
fun canAddEmail(email: Email): Boolean = email.configured && email.method != EmailMethod.RELAY

/** The muted line under the numbers: every number that is on costs one SMS per text. */
fun smsCountLine(phones: List<Phone>): String? {
    val on = phones.count { it.active }
    if (on < 3) {
        return null
    }
    return "Each text is sent $on times, once per number."
}

/** The Email tile's detail: the address when there is one, else how many. */
fun emailTileText(settings: Settings): String {
    if (!settings.email.configured) {
        return "Set up"
    }
    val count = settings.emails.size
    return when (count) {
        0 -> "Add address"
        1 -> settings.emails[0].address
        else -> "$count addresses"
    }
}

/** What a Home chip opens and toggles. */
enum class ChipKind { PHONE, ADD_PHONE, EMAIL, DEVICES }

/** One destination chip on the Home hero card; [phoneId] is set for [ChipKind.PHONE]. */
data class HomeChip(
    val kind: ChipKind,
    val title: String,
    val detail: String,
    val active: Boolean,
    val warn: Boolean,
    val hasValue: Boolean,
    val phoneId: Int = 0,
)

/** The Home chips in order: phone numbers (or one `Add number`), `Email`, `My devices`. */
fun homeChips(settings: Settings, devicesOffered: Boolean): List<HomeChip> {
    val chips = mutableListOf<HomeChip>()
    settings.phones.forEachIndexed { index, phone ->
        val title = phoneName(phone, index + 1)
        val warn = missingCountryCode(phone.number)
        val hasValue = phone.number.isNotEmpty()
        val detail = endsText(phone.number)
        chips += HomeChip(ChipKind.PHONE, title, detail, phone.active, warn, hasValue, phone.id)
    }
    if (settings.phones.isEmpty()) {
        chips += HomeChip(ChipKind.ADD_PHONE, "Add number", "Forward by text", false, false, false)
    }
    val email = settings.email
    val mail = emailTileText(settings)
    chips += HomeChip(ChipKind.EMAIL, "Email", mail, email.active, false, email.configured)
    if (devicesOffered) {
        val devices = settings.devices
        val detail = devicesTileText(devices)
        val on = devices.active
        chips += HomeChip(ChipKind.DEVICES, "My devices", detail, on, false, devices.configured)
    }
    return chips
}

/** The muted line under the status sentence, e.g. `SIM 1 · Verizon`. */
fun sourceLine(slot: Int, carrier: String): String {
    val name = carrier.trim()
    if (name.isEmpty()) {
        return "SIM $slot"
    }
    return "SIM $slot · $name"
}
