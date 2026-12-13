package org.andypandy.relay

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

@Composable
fun HomeScreen(
    settings: Settings,
    ready: Boolean,
    model: String,
    carrier: String,
    log: List<LogEntry>,
    now: Long,
    busy: Set<Long>,
    onToggle: () -> Unit,
    onSource: (() -> Unit)?,
    onLine: (Int) -> Unit,
    onEditLine: (Int?) -> Unit,
    onEmail: () -> Unit,
    onEditEmail: () -> Unit,
    devicesOffered: Boolean,
    onDevices: () -> Unit,
    onEditDevices: () -> Unit,
    onAllActivity: () -> Unit,
) {
    val t = LocalRelayTheme.current
    val on = settings.on && ready
    ScreenHeader("Relay", model)
    Hero(
        on = on,
        status = statusLine(settings, ready),
        source = sourceLine(settings.slot, carrier),
        onToggle = onToggle,
        onSource = onSource,
    ) {
        for (chip in homeChips(settings, devicesOffered)) {
            val onEdit: () -> Unit = when (chip.kind) {
                ChipKind.PHONE -> fun() { onEditLine(chip.phoneId) }
                ChipKind.ADD_PHONE -> fun() { onEditLine(null) }
                ChipKind.EMAIL -> onEditEmail
                ChipKind.DEVICES -> onEditDevices
            }
            val onChipToggle: () -> Unit = when (chip.kind) {
                ChipKind.PHONE -> fun() { onLine(chip.phoneId) }
                ChipKind.ADD_PHONE -> fun() {}
                ChipKind.EMAIL -> onEmail
                ChipKind.DEVICES -> onDevices
            }
            DestChip(chip, onEdit, onChipToggle)
        }
    }
    Row(
        modifier = Modifier
            .padding(top = 20.dp)
            .fillMaxWidth()
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("Latest", style = style(t.label, t.labelWeight, 13.sp, t.muted))
        Box(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onAllActivity),
            contentAlignment = Alignment.Center,
        ) {
            val link = style(t.body, FontWeight.Normal, 14.sp, t.fg)
            Text("All activity", style = link.copy(textDecoration = TextDecoration.Underline))
        }
    }
    if (log.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .topLine(t.line),
            contentAlignment = Alignment.CenterStart,
        ) {
            val empty = style(t.body, FontWeight.Normal, 14.sp, t.muted)
            Text("No texts forwarded yet.", style = empty)
        }
    }
    for (entry in log.take(LATEST_COUNT)) {
        LatestRow(entry, now, entry.id in busy, onAllActivity)
    }
}

/** How many entries Home shows under `Latest`. */
const val LATEST_COUNT = 10

/**
 * The only card on Home: state and switch, the status and source lines, then one row of
 * destination [chips] that scrolls sideways, so the card never grows with the count.
 */
@Composable
private fun Hero(
    on: Boolean,
    status: String,
    source: String,
    onToggle: () -> Unit,
    onSource: (() -> Unit)?,
    chips: @Composable () -> Unit,
) {
    val t = LocalRelayTheme.current
    val shape = RoundedCornerShape(28.dp)
    Column(
        modifier = Modifier
            .padding(top = 16.dp)
            .fillMaxWidth()
            .background(t.heroBg, shape)
            .border(1.dp, t.heroBorder, shape)
            .padding(20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Forwarding", style = style(t.label, t.labelWeight, 13.sp, t.heroSub))
            Dot(if (on) t.heroDot else t.heroDotOff, 10.dp)
        }
        Row(
            modifier = Modifier
                .padding(top = 4.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Shrinks to fit beside the switch instead of pushing it out of the card.
            BasicText(
                if (on) "ON" else "OFF",
                modifier = Modifier.weight(1f),
                style = style(t.display, t.displayWeight, 84.sp, t.heroFg, 0.9.em, (-2).sp),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 40.sp, maxFontSize = 84.sp),
            )
            HeroToggle(on, onToggle)
        }
        Text(
            status,
            modifier = Modifier.padding(top = 4.dp),
            style = style(t.body, FontWeight.Normal, 14.sp, t.heroSub, 20.sp),
        )
        SourceLine(source, onSource)
        ChipRow(chips)
    }
}

/** `SIM 1 · carrier`; with two SIMs a tap switches SIM, like `Forward from` in Setup. */
@Composable
private fun SourceLine(source: String, onSource: (() -> Unit)?) {
    val t = LocalRelayTheme.current
    val tap = if (onSource == null) {
        Modifier
    } else {
        Modifier.clickable(role = Role.Button, onClickLabel = "Switch SIM", onClick = onSource)
    }
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .then(tap),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            source,
            style = style(t.label, FontWeight.Normal, 13.sp, t.heroMuted),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ChipRow(chips: @Composable () -> Unit) {
    val t = LocalRelayTheme.current
    val scroll = rememberScrollState()
    Row(
        modifier = Modifier
            .padding(top = 4.dp)
            .fillMaxWidth()
            .trailingFade(scroll, t.heroBg)
            .horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        chips()
    }
}

@Composable
private fun HeroToggle(on: Boolean, onToggle: () -> Unit) {
    val t = LocalRelayTheme.current
    val colors = SwitchColors(t.htogOn, t.htogOff, t.htogBorder, t.htogKnobOn, t.htogKnobOff)
    val modifier = Modifier
        .semantics {
            contentDescription = "Turn forwarding on or off"
            stateDescription = if (on) "On" else "Off"
        }
        .clickable(role = Role.Switch, onClick = onToggle)
    SwitchTrack(on, 88.dp, 48.dp, 36.dp, colors, modifier)
}

/**
 * A destination pill: the label area opens the editor, the compact switch on the right toggles.
 * Without a number (or email setup) there is no switch and the whole chip opens the editor.
 */
@Composable
private fun DestChip(chip: HomeChip, onEdit: () -> Unit, onToggle: () -> Unit) {
    val t = LocalRelayTheme.current
    val shape = RoundedCornerShape(CHIP_DP / 2)
    val title = chip.title
    Row(
        modifier = Modifier
            .height(CHIP_DP)
            .widthIn(max = 180.dp)
            .clip(shape)
            .background(t.heroChip, shape)
            .border(1.dp, t.heroChipBorder, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxHeight()
                .clickable(role = Role.Button, onClick = onEdit)
                .semantics { contentDescription = "Edit $title" }
                .padding(start = 18.dp, end = if (chip.hasValue) 4.dp else 18.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                title,
                style = style(t.body, FontWeight.SemiBold, 14.sp, t.heroFg, 18.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    chip.detail,
                    modifier = Modifier.weight(1f, fill = false),
                    style = style(t.label, FontWeight.Normal, 12.sp, t.heroSub, 16.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (chip.warn) {
                    WarnMark(t.heroWarn)
                }
            }
        }
        if (chip.hasValue) {
            val active = chip.active
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(min = 48.dp)
                    .clickable(role = Role.Switch, onClick = onToggle)
                    .semantics { contentDescription = "$title ${if (active) "on" else "off"}" }
                    .padding(start = 4.dp, end = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                ChipSwitch(active)
            }
        }
    }
}

/** The 48x28 switch in hero colors, so it reads on both the accent and the dark hero. */
@Composable
private fun ChipSwitch(on: Boolean) {
    val t = LocalRelayTheme.current
    val colors = SwitchColors(t.htogOn, t.htogOff, t.heroSwBorder, t.htogKnobOn, t.htogKnobOff)
    SwitchTrack(on, 48.dp, 28.dp, 20.dp, colors)
}

private val CHIP_DP = 52.dp

private const val FADE_DP = 28

/** Fades into [color] at the trailing edge while more content is hidden past it. */
private fun Modifier.trailingFade(state: ScrollState, color: Color): Modifier = drawWithContent {
    drawContent()
    if (state.value < state.maxValue) {
        val fade = FADE_DP.dp.toPx()
        val left = size.width - fade
        val clear = color.copy(alpha = 0f)
        val brush = Brush.horizontalGradient(listOf(clear, color), left, size.width)
        drawRect(brush, topLeft = Offset(left, 0f), size = Size(fade, size.height))
    }
}

fun endsText(number: String): String {
    if (number.isEmpty()) {
        return "Add number"
    }
    return "ends ${digitsOf(number).takeLast(4)}"
}

@Composable
private fun LatestRow(entry: LogEntry, now: Long, emailBusy: Boolean, onOpen: () -> Unit) {
    val t = LocalRelayTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .topLine(t.line)
            .clickable(role = Role.Button, onClickLabel = "Open activity", onClick = onOpen)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                entry.sender,
                style = style(t.body, FontWeight.Medium, 15.sp, t.fg),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                oneLine(entry.body),
                style = style(t.body, FontWeight.Normal, 13.sp, t.muted),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ReasonLine(entry, now, emailBusy)
        }
        Text(hhmm(entry.time), style = style(t.label, FontWeight.Normal, 12.sp, t.muted))
    }
}
