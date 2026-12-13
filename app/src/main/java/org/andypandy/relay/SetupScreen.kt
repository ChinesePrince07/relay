package org.andypandy.relay

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Live permission statuses, re-read on every onResume. */
data class Perms(
    val receive: Boolean = false,
    val send: Boolean = false,
    val phone: Boolean = false,
    val callLog: Boolean = false,
    val battery: Boolean = false,
)

@Composable
fun SetupScreen(
    settings: Settings,
    perms: Perms,
    sims: List<Sim>,
    scroll: ScrollState,
    focusEmail: Boolean,
    onFocused: () -> Unit,
    onLook: (String) -> Unit,
    iconPending: Boolean,
    onIcon: (String) -> Unit,
    onEditPhone: (Int?) -> Unit,
    onPhone: (Int) -> Unit,
    onEditEmail: () -> Unit,
    onEditAddress: (Int?) -> Unit,
    onAddress: (Int) -> Unit,
    onSwitchSim: () -> Unit,
    onAllowReceive: () -> Unit,
    onAllowSend: () -> Unit,
    onAllowBattery: () -> Unit,
    onTest: () -> Unit,
    onTestEmail: () -> Unit,
    onRoaming: () -> Unit,
    onNotify: () -> Unit,
) {
    val t = LocalRelayTheme.current
    ScreenHeader("Setup")

    SectionLabel("Look")
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val material = settings.look != "glyph"
        LookTile("Material", material, Modifier.weight(1f), { MaterialPreview() }) {
            onLook("material")
        }
        LookTile("Glyph", !material, Modifier.weight(1f), { GlyphPreview() }) {
            onLook("glyph")
        }
    }
    IconRow(settings, onIcon)
    if (iconPending) {
        Text(
            "The icon updates when you leave the app.",
            modifier = Modifier.padding(top = 4.dp),
            style = style(t.body, FontWeight.Normal, 13.sp, t.muted),
        )
    }

    SectionLabel("Phone numbers")
    Column {
        settings.phones.forEachIndexed { index, phone ->
            ToggleRow(
                title = phoneName(phone, index + 1),
                detail = displayNumber(phone.number),
                warn = missingCountryCode(phone.number),
                on = phone.enabled,
                onClick = { onEditPhone(phone.id) },
                onToggle = { onPhone(phone.id) },
            )
        }
        StatusRow("Add number", "", false, onClick = { onEditPhone(null) })
        val count = smsCountLine(settings.phones)
        if (count != null) {
            Text(
                count,
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
                style = style(t.body, FontWeight.Normal, 13.sp, t.muted, 18.sp),
            )
        }
    }

    // Home's Email tile opens Setup here when there are two or more addresses.
    // ponytail: 72dp leaves room for the status bar and top padding above the section.
    var emailTop by remember { mutableStateOf<Int?>(null) }
    val above = with(LocalDensity.current) { 72.dp.roundToPx() }
    LaunchedEffect(focusEmail, emailTop) {
        val top = emailTop
        if (focusEmail && top != null) {
            scroll.animateScrollTo((top - above).coerceAtLeast(0))
            onFocused()
        }
    }
    val email = settings.email
    Column(Modifier.onGloballyPositioned { emailTop = it.positionInParent().y.toInt() }) {
        SectionLabel("Email")
        StatusRow("Sending method", methodText(email), !email.configured, onClick = onEditEmail)
        if (email.configured) {
            for (recipient in settings.emails) {
                ToggleRow(
                    title = recipient.address,
                    detail = "",
                    warn = false,
                    on = recipient.enabled,
                    onClick = { onEditAddress(recipient.id) },
                    onToggle = { onAddress(recipient.id) },
                )
            }
            if (canAddEmail(email)) {
                StatusRow("Add email", "", false, onClick = { onEditAddress(null) })
            } else {
                ListRow(60.dp, null) { TwoLines("Add email", RELAY_ONE_ADDRESS) }
            }
        }
    }

    SectionLabel("Options")
    Column {
        if (sims.size >= 2) {
            StatusRow("Forward from", "SIM ${settings.slot}", false, onClick = onSwitchSim)
        }
        val roaming = "When off, a roaming SIM only forwards by email"
        SwitchRow("Text while roaming", roaming, settings.textWhileRoaming, onRoaming)
        val notify = "A notification without the text itself"
        SwitchRow("Tell me when a forward fails", notify, settings.notifyFailures, onNotify)
    }

    SectionLabel("Permissions")
    Column {
        PermRow("Read incoming texts", perms.receive && perms.phone, onAllowReceive)
        PermRow("Send texts", perms.send, onAllowSend)
        PermRow("Keep running in background", perms.battery, onAllowBattery)
    }

    val canTest = perms.send && smsTargets(settings).isNotEmpty()
    TestButton("Send a test text", canTest, 16.dp, onTest)
    val canTestEmail = settings.email.configured && settings.emails.any { it.active }
    TestButton("Send a test email", canTestEmail, 4.dp, onTestEmail)
}

private fun methodText(email: Email): String {
    return when (email.method) {
        EmailMethod.NONE -> "Set up"
        EmailMethod.GOOGLE -> "Google"
        EmailMethod.RELAY -> "Verified address"
        EmailMethod.SMTP -> email.host
    }
}

/** A destination row: the label area opens its dialog, the small switch is its own target. */
@Composable
private fun ToggleRow(
    title: String,
    detail: String,
    warn: Boolean,
    on: Boolean,
    onClick: () -> Unit,
    onToggle: () -> Unit,
) {
    val t = LocalRelayTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .topLine(t.line),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = "Edit $title" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                title,
                modifier = Modifier.weight(1f),
                style = style(t.body, FontWeight.Medium, 15.sp, t.fg),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail.isNotEmpty()) {
                Text(
                    detail,
                    modifier = Modifier.widthIn(max = 180.dp),
                    style = style(t.label, FontWeight.Normal, 12.sp, t.muted),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (warn) {
                WarnMark()
            }
        }
        Box(
            modifier = Modifier
                .heightIn(min = 56.dp)
                .widthIn(min = 48.dp)
                .clickable(role = Role.Switch, onClick = onToggle)
                .semantics { contentDescription = "$title ${if (on) "on" else "off"}" }
                .padding(start = 12.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            SmallSwitch(on, compact = true)
        }
    }
}

@Composable
private fun TestButton(text: String, enabled: Boolean, top: Dp, onClick: () -> Unit) {
    val t = LocalRelayTheme.current
    val shape = RoundedCornerShape(26.dp)
    var button = Modifier
        .padding(top = top, bottom = 8.dp)
        .fillMaxWidth()
        .height(52.dp)
        .background(if (enabled) t.accent else t.card, shape)
    button = if (enabled) {
        button.clickable(role = Role.Button, onClick = onClick)
    } else {
        button.semantics { disabled() }
    }
    Box(modifier = button, contentAlignment = Alignment.Center) {
        val color = if (enabled) t.onAccent else t.muted
        Text(text, style = style(t.body, FontWeight.SemiBold, 15.sp, color))
    }
}

@Composable
private fun PermRow(title: String, allowed: Boolean, onAllow: () -> Unit) {
    val status = if (allowed) "Allowed" else "Allow"
    StatusRow(title, status, !allowed, onClick = if (allowed) null else onAllow)
}

/** Row in the Permissions style: title left, a small status label right. */
@Composable
private fun StatusRow(
    title: String,
    status: String,
    danger: Boolean,
    warn: Boolean = false,
    onClick: (() -> Unit)?,
) {
    val t = LocalRelayTheme.current
    ListRow(56.dp, onClick, Role.Button) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                title,
                modifier = Modifier.weight(1f),
                style = style(t.body, FontWeight.Medium, 15.sp, t.fg),
            )
            val color = if (danger) t.danger else t.muted
            Text(
                status,
                modifier = Modifier.widthIn(max = 200.dp),
                style = style(t.label, FontWeight.Normal, 12.sp, color),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (warn) {
                WarnMark()
            }
        }
    }
}

@Composable
private fun LookTile(
    name: String,
    selected: Boolean,
    modifier: Modifier,
    preview: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val t = LocalRelayTheme.current
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = modifier
            .height(148.dp)
            .background(t.card, shape)
            .border(2.dp, if (selected) t.accent else t.cardBorder, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        preview()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(name, style = style(t.body, FontWeight.Medium, 15.sp, t.fg))
            RingDot(selected, 14.dp)
        }
    }
}

/** `App icon`: the current look's two launcher icons, the chosen one ringed like a look. */
@Composable
private fun IconRow(settings: Settings, onIcon: (String) -> Unit) {
    val t = LocalRelayTheme.current
    val glyph = settings.look == "glyph"
    val chosen = iconChoice(settings)
    Row(
        modifier = Modifier
            .padding(top = 12.dp)
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "App icon",
            modifier = Modifier.weight(1f),
            style = style(t.body, FontWeight.Medium, 15.sp, t.fg),
        )
        for (choice in listOf(ICON_A, ICON_B)) {
            IconChoice(glyph, choice, choice == chosen) { onIcon(choice) }
        }
    }
}

@Composable
private fun IconChoice(glyph: Boolean, choice: String, selected: Boolean, onClick: () -> Unit) {
    val t = LocalRelayTheme.current
    val b = choice == ICON_B
    val name = if (b) "Icon B" else "Icon A"
    Box(
        modifier = Modifier
            .size(64.dp)
            .border(2.dp, if (selected) t.accent else t.cardBorder, CircleShape)
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name }
            .padding(6.dp),
        contentAlignment = Alignment.Center,
    ) {
        IconPreview(glyph, b)
    }
}

// Like the look previews, the icon previews use literal colors: they show the real icons.

/** An adaptive icon as a round launcher shows it: the middle 72 of its 108 units. */
@Composable
private fun IconPreview(glyph: Boolean, b: Boolean) {
    val background = when {
        glyph -> Color(0xFF000000)
        b -> Color(0xFF36618E)
        else -> Color(0xFFD3E4FF)
    }
    val foreground = when {
        glyph && b -> R.drawable.ic_fg_glyph_b
        glyph -> R.drawable.ic_fg_glyph_a
        b -> R.drawable.ic_fg_material_b
        else -> R.drawable.ic_fg_material_a
    }
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(foreground),
            contentDescription = null,
            modifier = Modifier.requiredSize(78.dp),
        )
    }
}

// The two preview tiles use literal colors by design: each always shows its own look.

@Composable
private fun MaterialPreview() {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(88.dp)
            .background(Color(0xFFF7F9FF), shape)
            .border(1.dp, Color(0xFFD5D9E2), shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .background(Color(0xFF36618E), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text("ON", style = style(RobotoFlex, FontWeight.Bold, 22.sp, Color(0xFFFFFFFF)))
        }
        Bar(0.7f)
        Bar(0.45f)
    }
}

@Composable
private fun Bar(fraction: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth(fraction)
            .height(8.dp)
            .background(Color(0xFFD5D9E2), RoundedCornerShape(4.dp)),
    )
}

@Composable
private fun GlyphPreview() {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(88.dp)
            .background(Color(0xFF000000), shape)
            .border(1.dp, Color(0xFF3A3A3A), shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            "ON",
            modifier = Modifier.align(Alignment.Bottom),
            style = style(Doto, FontWeight.Black, 44.sp, Color(0xFFFFFFFF), 40.sp),
        )
        Box(
            modifier = Modifier
                .align(Alignment.Top)
                .size(10.dp)
                .background(Color(0xFFD71921), CircleShape),
        )
    }
}
