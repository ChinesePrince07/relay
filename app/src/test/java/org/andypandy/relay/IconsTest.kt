package org.andypandy.relay

import android.content.pm.PackageManager
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IconsTest {
    private val material = Settings(look = "material")
    private val glyph = Settings(look = "glyph")

    @Test
    fun eachLookAndChoiceHasItsAlias() {
        val none = null
        assertEquals(ALIAS_MATERIAL_A, aliasToEnable(material.copy(iconMaterial = ICON_A), none))
        assertEquals(ALIAS_MATERIAL_B, aliasToEnable(material.copy(iconMaterial = ICON_B), none))
        assertEquals(ALIAS_GLYPH_A, aliasToEnable(glyph.copy(iconGlyph = ICON_A), none))
        assertEquals(ALIAS_GLYPH_B, aliasToEnable(glyph.copy(iconGlyph = ICON_B), none))
    }

    @Test
    fun theOtherLooksChoiceDoesNotMatter() {
        val both = Settings(iconMaterial = ICON_B, iconGlyph = ICON_A)
        assertEquals(ALIAS_MATERIAL_B, aliasToEnable(both.copy(look = "material"), null))
        assertEquals(ALIAS_GLYPH_A, aliasToEnable(both.copy(look = "glyph"), null))
    }

    @Test
    fun existingGlyphInstallsMoveToGlyphA() {
        // Settings from before icons have a look but no icon keys; the manifest default is on.
        val old = SettingsStore.read(preferencesOf(stringPreferencesKey("look") to "glyph"))
        assertEquals(ICON_A, old.iconGlyph)
        assertEquals(ALIAS_GLYPH_A, aliasToEnable(old, DEFAULT_ALIAS))
        assertNull(aliasToEnable(material, DEFAULT_ALIAS))
    }

    @Test
    fun noChangeWhenTheWantedAliasIsOn() {
        assertNull(aliasToEnable(material.copy(iconMaterial = ICON_B), ALIAS_MATERIAL_B))
        assertNull(aliasToEnable(glyph.copy(iconGlyph = ICON_B), ALIAS_GLYPH_B))
        assertEquals(ALIAS_GLYPH_B, aliasToEnable(glyph.copy(iconGlyph = ICON_B), ALIAS_GLYPH_A))
    }

    @Test
    fun onlyTheManifestDefaultIsOnInTheDefaultState() {
        val default = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        val enabled = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val disabled = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        assertTrue(aliasOn(DEFAULT_ALIAS, default))
        assertFalse(aliasOn(ALIAS_GLYPH_A, default))
        assertTrue(aliasOn(ALIAS_GLYPH_A, enabled))
        assertFalse(aliasOn(DEFAULT_ALIAS, disabled))
    }
}
