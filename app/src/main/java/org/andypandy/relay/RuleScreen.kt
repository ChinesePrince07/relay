package org.andypandy.relay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun RuleScreen(
    settings: Settings,
    onMode: (Mode) -> Unit,
    onSenders: (String) -> Unit,
    onLine: (Int) -> Unit,
    onEditLine: (Int?) -> Unit,
    onEmail: () -> Unit,
    onEditEmail: () -> Unit,
    onAddress: (Int) -> Unit,
    onEditAddress: (Int?) -> Unit,
    devicesOffered: Boolean,
    onDevices: () -> Unit,
    onEditDevices: () -> Unit,
    onMissedCalls: () -> Unit,
    onWords: (String, String) -> Unit,
    onFormats: (String, String) -> Unit,
) {
    val t = LocalRelayTheme.current
    var only by remember { mutableStateOf(settings.onlyWords) }
    var never by remember { mutableStateOf(settings.neverWords) }
    var editFormats by remember { mutableStateOf(false) }
    val sim = "SIM ${settings.slot}"
    ScreenHeader("$sim rule", "Saved")

    SectionLabel("Forward")
    Column {
        ModeRow("Every text", "Anything that lands on $sim", settings.mode == Mode.ALL) {
            onMode(Mode.ALL)
        }
        ModeRow("Codes only", "Texts with a 4 to 8 digit code", settings.mode == Mode.CODES) {
            onMode(Mode.CODES)
        }
        val senders = settings.mode == Mode.SENDERS
        ModeRow("Chosen senders", "Only numbers on your list", senders) {
            onMode(Mode.SENDERS)
        }
        if (senders) {
            val help = "Numbers or names, separated by commas."
            TextSetting(settings.senders, "+15551234567, Chase", help, "Senders", 30.dp, onSenders)
        }
    }
    val wordsHelp = "Words, separated by commas. Checks the sender and the text."
    WordsLabel("Only if the text contains")
    TextSetting(only, "code, bank", wordsHelp, "Only if the text contains", 0.dp) {
        only = it
        onWords(only, never)
    }
    WordsLabel("Never if the text contains")
    TextSetting(never, "promo, sale", wordsHelp, "Never if the text contains", 0.dp) {
        never = it
        onWords(only, never)
    }

    SectionLabel("Send to")
    Column {
        settings.phones.forEachIndexed { index, phone ->
            val title = phoneName(phone, index + 1)
            SendToRow(title, endsText(phone.number), phone.active, { onEditLine(phone.id) }) {
                onLine(phone.id)
            }
        }
        val email = settings.email
        if (!email.configured) {
            SendToRow("Email", "Set up", false, onEditEmail, onEmail)
        } else if (settings.emails.isEmpty()) {
            val add = { onEditAddress(null) }
            SendToRow("Email", "Add address", false, add, add)
        }
        if (email.configured) {
            for (recipient in settings.emails) {
                val checked = email.enabled && recipient.enabled
                val edit = { onEditAddress(recipient.id) }
                SendToRow(recipient.address, "Email", checked, edit) { onAddress(recipient.id) }
            }
        }
        if (devicesOffered) {
            val devices = settings.devices
            val detail = devicesTileText(devices)
            SendToRow("My devices", detail, devices.active, onEditDevices, onDevices)
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
    ) {
        Box(Modifier.weight(1f)) {
            SectionLabel("Arrives as")
        }
        TextAction("Edit", t.fg) { editFormats = true }
    }
    if (editFormats) {
        val save = { text: String, subject: String ->
            onFormats(text, subject)
            editFormats = false
        }
        FormatDialog(settings, save) { editFormats = false }
    }
    val now = System.currentTimeMillis()
    val preview = renderText(settings, settings.slot, PREVIEW_SENDER, PREVIEW_BODY, now)
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(t.card, shape)
            .border(1.dp, t.cardBorder, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if ('\n' in preview) {
            val first = preview.substringBefore('\n')
            Text(first, style = style(t.label, FontWeight.Normal, 12.sp, t.muted))
        }
        val rest = preview.substringAfter('\n')
        Text(rest, style = style(t.body, FontWeight.Normal, 14.sp, t.fg, 20.sp))
    }

    Spacer(Modifier.height(12.dp))
    val calls = "Sends a text with the caller's number"
    SwitchRow("Missed calls too", calls, settings.missedCalls, onMissedCalls)
}

@Composable
private fun ModeRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    ListRow(60.dp, onClick, Role.RadioButton) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RingDot(selected, 16.dp)
            TwoLines(title, subtitle)
        }
    }
}

/** Label area opens the editor; the checkbox on the right is its own 48dp toggle. */
@Composable
private fun SendToRow(
    title: String,
    detail: String,
    checked: Boolean,
    onEdit: () -> Unit,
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
                .clickable(role = Role.Button, onClick = onEdit)
                .semantics { contentDescription = "Edit $title" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                title,
                modifier = Modifier.weight(1f, fill = false),
                style = style(t.body, FontWeight.Medium, 15.sp, t.fg),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                detail,
                modifier = Modifier.weight(1f),
                style = style(t.label, FontWeight.Normal, 12.sp, t.muted),
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .heightIn(min = 56.dp)
                .widthIn(min = 48.dp)
                .clickable(role = Role.Checkbox, onClick = onToggle)
                .semantics { contentDescription = "$title ${if (checked) "on" else "off"}" }
                .padding(start = 14.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            CheckBox(checked)
        }
    }
}

@Composable
private fun WordsLabel(text: String) {
    val t = LocalRelayTheme.current
    Text(
        text,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
        style = style(t.body, FontWeight.Medium, 15.sp, t.fg),
    )
}

/** A one-line text setting that saves on every change, with a hint and a help line. */
@Composable
private fun TextSetting(
    saved: String,
    hint: String,
    help: String,
    description: String,
    indent: Dp,
    onChange: (String) -> Unit,
) {
    val t = LocalRelayTheme.current
    var text by remember { mutableStateOf(saved) }
    Column(modifier = Modifier.padding(start = indent, bottom = 12.dp)) {
        BasicTextField(
            value = text,
            onValueChange = {
                text = it
                onChange(it)
            },
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = description },
            singleLine = true,
            textStyle = style(t.body, FontWeight.Normal, 15.sp, t.fg),
            cursorBrush = SolidColor(t.accent),
            decorationBox = { inner ->
                FieldFrame(false) {
                    if (text.isEmpty()) {
                        Text(hint, style = style(t.body, FontWeight.Normal, 15.sp, t.muted))
                    }
                    inner()
                }
            },
        )
        Text(
            help,
            modifier = Modifier.padding(top = 6.dp),
            style = style(t.body, FontWeight.Normal, 13.sp, t.muted),
        )
    }
}
