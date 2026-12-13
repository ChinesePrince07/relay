package org.andypandy.relay

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/** The two launcher icons each look offers. */
const val ICON_A = "a"
const val ICON_B = "b"

/** The launcher `activity-alias` entries in the manifest, one enabled at a time. */
const val ALIAS_MATERIAL_A = "org.andypandy.relay.IconMaterialA"
const val ALIAS_MATERIAL_B = "org.andypandy.relay.IconMaterialB"
const val ALIAS_GLYPH_A = "org.andypandy.relay.IconGlyphA"
const val ALIAS_GLYPH_B = "org.andypandy.relay.IconGlyphB"

val ICON_ALIASES = listOf(ALIAS_MATERIAL_A, ALIAS_MATERIAL_B, ALIAS_GLYPH_A, ALIAS_GLYPH_B)

/** The alias the manifest enables; it stays on until the app sets a component state. */
const val DEFAULT_ALIAS = ALIAS_MATERIAL_A

/** The stored icon choice for the current look. */
fun iconChoice(settings: Settings): String {
    return if (settings.look == "glyph") settings.iconGlyph else settings.iconMaterial
}

fun iconAlias(look: String, choice: String): String {
    val b = choice == ICON_B
    if (look == "glyph") {
        return if (b) ALIAS_GLYPH_B else ALIAS_GLYPH_A
    }
    return if (b) ALIAS_MATERIAL_B else ALIAS_MATERIAL_A
}

/** The alias to enable for [settings], or null when [enabled] already is that alias. */
fun aliasToEnable(settings: Settings, enabled: String?): String? {
    val wanted = iconAlias(settings.look, iconChoice(settings))
    return if (wanted == enabled) null else wanted
}

/** Whether an alias in component [state] shows in the launcher. */
fun aliasOn(alias: String, state: Int): Boolean {
    if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
        return true
    }
    return state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && alias == DEFAULT_ALIAS
}

object LauncherIcon {
    fun enabled(context: Context): String? {
        val pm = context.packageManager
        return ICON_ALIASES.firstOrNull { alias ->
            aliasOn(alias, pm.getComponentEnabledSetting(ComponentName(context, alias)))
        }
    }

    fun pending(context: Context, settings: Settings): Boolean {
        return aliasToEnable(settings, enabled(context)) != null
    }

    /**
     * Switches the launcher entry. The launcher may close the app when it changes, so this
     * runs only from onStop. The new alias goes on first so there is always one entry.
     */
    fun apply(context: Context, settings: Settings) {
        val wanted = aliasToEnable(settings, enabled(context)) ?: return
        val pm = context.packageManager
        val on = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val off = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        val flags = PackageManager.DONT_KILL_APP
        pm.setComponentEnabledSetting(ComponentName(context, wanted), on, flags)
        for (alias in ICON_ALIASES - wanted) {
            pm.setComponentEnabledSetting(ComponentName(context, alias), off, flags)
        }
    }
}
