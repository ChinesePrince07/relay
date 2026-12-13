package org.andypandy.relay

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NumbersTest {
    private val en = Locale.US

    private fun valid(typed: String, iso: String): Boolean {
        return checkNumber(typed, iso, en).e164 != null
    }

    // Default country and suggestions

    @Test
    fun defaultCountryPrefersNetworkThenSimThenLocaleThenUs() {
        assertEquals("GB", defaultCountry(CountryHints("gb", "us", "CN")))
        assertEquals("US", defaultCountry(CountryHints(null, "us", "CN")))
        assertEquals("US", defaultCountry(CountryHints("", "us", "CN")))
        assertEquals("CN", defaultCountry(CountryHints(null, " ", "CN")))
        assertEquals("HK", defaultCountry(CountryHints("xx", null, "hk")))
        assertEquals("US", defaultCountry(CountryHints(null, null, null)))
        assertEquals("US", defaultCountry(CountryHints("", "", "")))
    }

    @Test
    fun suggestionsHaveNoDuplicates() {
        assertEquals(listOf("US"), suggestedCountries(CountryHints("us", "US", "us")))
        assertEquals(listOf("HK", "US"), suggestedCountries(CountryHints("hk", "us", "HK")))
        assertEquals(listOf("GB", "US", "CN"), suggestedCountries(CountryHints("gb", "us", "cn")))
        assertEquals(emptyList<String>(), suggestedCountries(CountryHints(null, "", "zz")))
    }

    // Pasted + / 00 numbers

    @Test
    fun pastedPlusOrDoubleZeroSwitchesTheCountry() {
        assertEquals(Split("US", "6502530000"), splitInternational("+1 (650) 253-0000"))
        assertEquals(Split("GB", "7400123456"), splitInternational("0044 7400 123456"))
        assertEquals(Split("CN", "13800138000"), splitInternational("+86 138 0013 8000"))
        assertEquals(Split("HK", "51234567"), splitInternational("+852 5123 4567"))
        assertNull(splitInternational("650 253 0000"))
        assertNull(splitInternational("+1 23"))
        assertNull(splitInternational("+"))
    }

    // Validation per country

    @Test
    fun validationUsesTheChosenCountry() {
        assertTrue(valid("(650) 253-0000", "US"))
        assertTrue(!valid("123 456 7890", "US"))
        assertTrue(valid("138 0013 8000", "CN"))
        assertTrue(!valid("12345", "CN"))
        assertTrue(valid("5123 4567", "HK"))
        assertTrue(!valid("1234 5678", "HK"))
        assertTrue(valid("07400 123456", "GB"))
        assertTrue(!valid("0123", "GB"))
        // A UK mobile is not a US number.
        assertTrue(!valid("07400 123456", "US"))
    }

    @Test
    fun invalidNamesTheCountry() {
        val check = checkNumber("12345", "CN", en)
        assertNull(check.e164)
        assertEquals("That is not a valid number for China.", check.error)
        val plus = checkNumber("+44 12", "US", en)
        assertEquals("That is not a valid number for United Kingdom.", plus.error)
        assertEquals(NumberCheck(null, "", null), checkNumber("  ", "US", en))
    }

    // Storage and display

    @Test
    fun savedAsE164() {
        assertEquals("+16502530000", checkNumber("(650) 253-0000", "US", en).e164)
        assertEquals("+447400123456", checkNumber("07400 123456", "GB", en).e164)
        assertEquals("+8613800138000", checkNumber("138-0013-8000", "CN", en).e164)
        assertEquals("+85251234567", checkNumber("5123 4567", "HK", en).e164)
        assertEquals("+447400123456", checkNumber("0044 7400 123456", "US", en).e164)
    }

    @Test
    fun displayedInInternationalFormat() {
        assertEquals("+1 650-253-0000", checkNumber("6502530000", "US", en).display)
        assertEquals("+44 7400 123456", displayNumber("+447400123456"))
        assertEquals("+852 5123 4567", displayNumber("+85251234567"))
        assertEquals("4155550142", displayNumber("4155550142"))
        assertEquals("", displayNumber(""))
    }

    // Legacy numbers saved without +

    @Test
    fun legacyNumberPrefillsWithTheDefaultCountry() {
        assertEquals(Split("US", "4155550142"), prefill("4155550142", "US"))
        assertEquals(Split("HK", ""), prefill("", "HK"))
        assertEquals(Split("GB", "7400123456"), prefill("+447400123456", "US"))
        // One tap on Save fixes it: the prefilled field is valid and saves with +.
        val start = prefill("4155550142", "US")
        assertEquals("+14155550142", checkNumber(start.national, start.iso, en).e164)
        assertTrue(missingCountryCode("4155550142"))
    }

    // Picker search

    @Test
    fun pickerSearchMatchesNameIsoAndCode() {
        val all = allCountries(en)
        assertTrue(all.size > 200)
        // Sorted the way people read names: Åland sits between Afghanistan and Albania.
        val names = all.map { it.name }
        assertEquals("Afghanistan", names.first())
        assertTrue(names.indexOf("Åland Islands") < names.indexOf("Albania"))
        assertTrue(searchCountries(all, "united k").any { it.iso == "GB" })
        assertEquals("GB", searchCountries(all, "gb").first().iso)
        assertEquals("HK", searchCountries(all, "Hk").first().iso)
        assertEquals(listOf("HK"), searchCountries(all, "+852").map { it.iso })
        assertEquals(listOf("HK"), searchCountries(all, "852").map { it.iso })
        assertTrue(searchCountries(all, "+1").any { it.iso == "US" })
        assertTrue(searchCountries(all, "86").any { it.iso == "CN" })
        assertEquals(all, searchCountries(all, "  "))
        assertEquals(emptyList<Country>(), searchCountries(all, "qqqq"))
    }

    @Test
    fun countryNamesFollowThePhoneLanguage() {
        assertEquals("Germany", countryOf("DE", en).name)
        assertEquals("Deutschland", countryOf("DE", Locale.GERMANY).name)
        assertEquals("+49", countryOf("DE", en).plusCode)
    }
}
