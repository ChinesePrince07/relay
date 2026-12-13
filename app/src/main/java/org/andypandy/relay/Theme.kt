package org.andypandy.relay

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

// Tokens ported 1:1 from the .th-material and .th-glyph classes in design/Main.dc.html.

val RobotoFlex = FontFamily(
    Font(R.font.robotoflex_400, FontWeight.Normal),
    Font(R.font.robotoflex_500, FontWeight.Medium),
    Font(R.font.robotoflex_600, FontWeight.SemiBold),
    Font(R.font.robotoflex_700, FontWeight.Bold),
)

val Doto = FontFamily(Font(R.font.doto_900, FontWeight.Black))

val Inter = FontFamily(
    Font(R.font.inter_400, FontWeight.Normal),
    Font(R.font.inter_500, FontWeight.Medium),
    Font(R.font.inter_600, FontWeight.SemiBold),
)

val SpaceMono = FontFamily(Font(R.font.spacemono_400, FontWeight.Normal))

data class RelayTheme(
    val name: String,
    val bg: Color,
    val fg: Color,
    val muted: Color,
    val card: Color,
    val cardBorder: Color,
    val line: Color,
    val accent: Color,
    val onAccent: Color,
    val danger: Color,
    val failDot: Color,
    val display: FontFamily,
    val displayWeight: FontWeight,
    val body: FontFamily,
    val label: FontFamily,
    val labelWeight: FontWeight,
    val heroBg: Color,
    val heroBorder: Color,
    val heroFg: Color,
    val heroSub: Color,
    val heroDot: Color,
    val heroDotOff: Color,
    /** The source line under the status sentence. */
    val heroMuted: Color,
    /** Destination chips inside the hero: fill, outline, switch outline, warning mark. */
    val heroChip: Color,
    val heroChipBorder: Color,
    val heroSwBorder: Color,
    val heroWarn: Color,
    val htogOn: Color,
    val htogKnobOn: Color,
    val htogOff: Color,
    val htogKnobOff: Color,
    val htogBorder: Color,
    val swOn: Color,
    val swKnobOn: Color,
    val swOff: Color,
    val swKnobOff: Color,
    val swBorder: Color,
    val chipBorder: Color,
    val navBg: Color,
    /** Dark status and navigation bar icons (Material) or light icons (Glyph). */
    val darkIcons: Boolean,
)

val MaterialLook = RelayTheme(
    name = "material",
    bg = Color(0xFFF7F9FF),
    fg = Color(0xFF181C20),
    muted = Color(0xFF42474E),
    card = Color(0xFFECEEF4),
    cardBorder = Color(0xFFECEEF4),
    line = Color(0xFFD5D9E2),
    accent = Color(0xFF36618E),
    onAccent = Color(0xFFFFFFFF),
    danger = Color(0xFFBA1A1A),
    failDot = Color(0xFFBA1A1A),
    display = RobotoFlex,
    displayWeight = FontWeight.SemiBold,
    body = RobotoFlex,
    label = RobotoFlex,
    labelWeight = FontWeight.SemiBold,
    heroBg = Color(0xFF36618E),
    heroBorder = Color(0xFF36618E),
    heroFg = Color(0xFFFFFFFF),
    heroSub = Color(0xFFE3EEFF),
    heroDot = Color(0xFFD1E4FF),
    heroDotOff = Color(0xFF7F9CBD),
    heroMuted = Color(0xFFC9D8EC),
    heroChip = Color(0xFF2F5A86),
    heroChipBorder = Color(0xFF5A82AD),
    heroSwBorder = Color(0xFFB7CBE4),
    heroWarn = Color(0xFFFFDAD6),
    htogOn = Color(0xFFD1E4FF),
    htogKnobOn = Color(0xFF001D36),
    htogOff = Color(0xFF274C74),
    htogKnobOff = Color(0xFFB7CBE4),
    htogBorder = Color.Transparent,
    swOn = Color(0xFF36618E),
    swKnobOn = Color(0xFFFFFFFF),
    swOff = Color(0xFFDFE2EA),
    swKnobOff = Color(0xFF72777F),
    swBorder = Color(0xFF72777F),
    chipBorder = Color(0xFF72777F),
    navBg = Color(0xFFECEEF4),
    darkIcons = true,
)

val GlyphLook = RelayTheme(
    name = "glyph",
    bg = Color(0xFF000000),
    fg = Color(0xFFFFFFFF),
    muted = Color(0xFF9A9A9A),
    card = Color(0xFF111111),
    cardBorder = Color(0xFF262626),
    line = Color(0xFF1F1F1F),
    accent = Color(0xFFD71921),
    onAccent = Color(0xFFFFFFFF),
    danger = Color(0xFFFF6B6E),
    failDot = Color(0xFFD71921),
    display = Doto,
    displayWeight = FontWeight.Black,
    body = Inter,
    label = SpaceMono,
    labelWeight = FontWeight.Normal,
    heroBg = Color(0xFF111111),
    heroBorder = Color(0xFF262626),
    heroFg = Color(0xFFFFFFFF),
    heroSub = Color(0xFFC8C8C8),
    heroDot = Color(0xFFD71921),
    heroDotOff = Color(0xFF555555),
    heroMuted = Color(0xFF9A9A9A),
    heroChip = Color(0xFF000000),
    heroChipBorder = Color(0xFF3A3A3A),
    heroSwBorder = Color(0xFF3A3A3A),
    heroWarn = Color(0xFFFF6B6E),
    htogOn = Color(0xFFD71921),
    htogKnobOn = Color(0xFFFFFFFF),
    htogOff = Color(0xFF000000),
    htogKnobOff = Color(0xFF8A8A8A),
    htogBorder = Color(0xFF3A3A3A),
    swOn = Color(0xFFD71921),
    swKnobOn = Color(0xFFFFFFFF),
    swOff = Color(0xFF000000),
    swKnobOff = Color(0xFF8A8A8A),
    swBorder = Color(0xFF3A3A3A),
    chipBorder = Color(0xFF3A3A3A),
    navBg = Color(0xFF000000),
    darkIcons = false,
)

fun lookFor(name: String): RelayTheme = if (name == "glyph") GlyphLook else MaterialLook

val LocalRelayTheme = staticCompositionLocalOf { MaterialLook }
