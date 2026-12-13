package org.andypandy.relay

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberFormat
import com.google.i18n.phonenumbers.Phonenumber.PhoneNumber
import java.text.Collator
import java.util.Locale

// Pure phone-number rules on libphonenumber: countries, parsing, validation, formats.

private val util: PhoneNumberUtil = PhoneNumberUtil.getInstance()

const val FALLBACK_COUNTRY = "US"

data class Country(val iso: String, val name: String, val code: Int) {
    val plusCode: String get() = "+$code"
}

/** What the phone knows about where it is: network, SIM and locale country (ISO codes). */
data class CountryHints(val network: String?, val sim: String?, val locale: String?)

/** The dialog's live line: [e164] when valid, else [error]; both null for an empty field. */
data class NumberCheck(val e164: String?, val display: String, val error: String?)

/** A typed international number split into its country and national number. */
data class Split(val iso: String, val national: String)

fun countryName(iso: String, locale: Locale): String {
    val name = Locale.Builder().setRegion(iso).build().getDisplayCountry(locale)
    return name.ifBlank { iso }
}

fun countryOf(iso: String, locale: Locale): Country {
    val code = util.getCountryCodeForRegion(iso)
    return Country(iso, countryName(iso, locale), code)
}

/** Every region libphonenumber knows, sorted by name in [locale]. */
fun allCountries(locale: Locale): List<Country> {
    val collator = Collator.getInstance(locale)
    val list = util.supportedRegions.map { countryOf(it, locale) }
    return list.sortedWith { a, b -> collator.compare(a.name, b.name) }
}

private fun supported(iso: String?): String? {
    val code = iso?.trim()?.uppercase(Locale.ROOT)
    if (code.isNullOrEmpty()) {
        return null
    }
    return if (code in util.supportedRegions) code else null
}

/** Network country, SIM country, locale country: known ones, in that order, no duplicates. */
fun suggestedCountries(hints: CountryHints): List<String> {
    val all = listOf(hints.network, hints.sim, hints.locale)
    return all.mapNotNull { supported(it) }.distinct()
}

/** Default for a new number: network, else SIM, else locale country, else US. */
fun defaultCountry(hints: CountryHints): String {
    return suggestedCountries(hints).firstOrNull() ?: FALLBACK_COUNTRY
}

/** Matches name or ISO code (letters) or calling code (digits, with or without `+`). */
fun searchCountries(all: List<Country>, query: String): List<Country> {
    val q = query.trim()
    if (q.isEmpty()) {
        return all
    }
    val digits = q.removePrefix("+").trim()
    if (digits.isNotEmpty() && digits.all { it.isDigit() }) {
        return all.filter { it.code.toString().startsWith(digits) }
    }
    val hits = all.filter {
        it.iso.equals(q, ignoreCase = true) || it.name.contains(q, ignoreCase = true)
    }
    // ISO matches first; the sort is stable, so names stay in order.
    return hits.sortedBy { !it.iso.equals(q, ignoreCase = true) }
}

/** `00` is the international prefix in most countries; treat it like `+`. */
private fun plusForm(typed: String): String {
    val text = typed.trim()
    if (text.startsWith("00")) {
        return "+" + text.drop(2)
    }
    return text
}

private fun isInternational(typed: String): Boolean = plusForm(typed).startsWith("+")

private fun parse(text: String, iso: String): PhoneNumber? {
    return try {
        util.parse(text, iso)
    } catch (e: NumberParseException) {
        null
    }
}

/** A pasted or typed `+` / `00` number that is valid: its country and national number. */
fun splitInternational(typed: String): Split? {
    if (!isInternational(typed)) {
        return null
    }
    val number = parse(plusForm(typed), "ZZ") ?: return null
    if (!util.isValidNumber(number)) {
        return null
    }
    val iso = util.getRegionCodeForNumber(number) ?: return null
    return Split(iso, util.getNationalSignificantNumber(number))
}

/** The country a check names: the typed `+` code's country, else the chosen one. */
private fun checkedCountry(typed: String, iso: String): String {
    if (!isInternational(typed)) {
        return iso
    }
    val digits = plusForm(typed).drop(1).filter { it.isDigit() }
    for (size in 1..3) {
        val code = digits.take(size).toIntOrNull() ?: continue
        val region = util.getRegionCodeForCountryCode(code)
        if (region != "ZZ" && region != "001") {
            return region
        }
    }
    return iso
}

fun checkNumber(typed: String, iso: String, locale: Locale): NumberCheck {
    if (typed.isBlank()) {
        return NumberCheck(null, "", null)
    }
    val number = parse(plusForm(typed), iso)
    if (number == null || !util.isValidNumber(number)) {
        val name = countryName(checkedCountry(typed, iso), locale)
        return NumberCheck(null, "", "That is not a valid number for $name.")
    }
    val e164 = util.format(number, PhoneNumberFormat.E164)
    val display = util.format(number, PhoneNumberFormat.INTERNATIONAL)
    return NumberCheck(e164, display, null)
}

/**
 * How the dialog opens for a saved number: a `+` number splits into its country and national
 * number; a legacy number without `+` goes into the field as it is, with [default].
 */
fun prefill(saved: String, default: String): Split {
    val split = splitInternational(saved)
    if (split != null) {
        return split
    }
    return Split(default, saved.trim())
}

/** Full number for display: international format when it parses, else as saved. */
fun displayNumber(saved: String): String {
    if (!saved.trim().startsWith("+")) {
        return saved
    }
    val number = parse(saved.trim(), "ZZ") ?: return saved
    return util.format(number, PhoneNumberFormat.INTERNATIONAL)
}
