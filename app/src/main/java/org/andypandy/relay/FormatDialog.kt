package org.andypandy.relay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

const val PREVIEW_SENDER = "72975"
const val PREVIEW_BODY = "Your verification code is 482913. It expires in 10 minutes."

/** `Arrives as` > Edit: the text format and the email subject, each with a live preview. */
@Composable
fun FormatDialog(
    settings: Settings,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalRelayTheme.current
    var text by remember { mutableStateOf(settings.textFormat) }
    var subject by remember { mutableStateOf(settings.subjectFormat) }
    val now = remember { System.currentTimeMillis() }
    val shown = settings.copy(textFormat = text, subjectFormat = subject)
    val slot = settings.slot
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(t.bg, RoundedCornerShape(28.dp))
                .border(1.dp, t.cardBorder, RoundedCornerShape(28.dp))
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        ) {
            Text("Arrives as", style = style(t.display, t.displayWeight, 24.sp, t.fg))
            Text(
                "Use {sim}, {sender}, {body}, {time} and {date}.",
                modifier = Modifier.padding(top = 8.dp),
                style = style(t.body, FontWeight.Normal, 13.sp, t.muted, 18.sp),
            )
            val textPreview = renderText(shown, slot, PREVIEW_SENDER, PREVIEW_BODY, now)
            FormatField("Text format", text, false, textPreview) { text = it }
            val subjectPreview = renderSubject(shown, slot, PREVIEW_SENDER, PREVIEW_BODY, now)
            FormatField("Email subject", subject, true, subjectPreview) { subject = it }
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextAction("Reset", t.fg) {
                    text = DEFAULT_TEXT_FORMAT
                    subject = DEFAULT_SUBJECT_FORMAT
                }
                Spacer(Modifier.weight(1f))
                TextAction("Cancel", t.fg, onClick = onDismiss)
                PillButton("Save", t.accent, t.onAccent, t.accent) { onSave(text, subject) }
            }
        }
    }
}

@Composable
private fun FormatField(
    label: String,
    value: String,
    singleLine: Boolean,
    preview: String,
    onChange: (String) -> Unit,
) {
    val t = LocalRelayTheme.current
    Text(
        label,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
        style = style(t.label, t.labelWeight, 13.sp, t.muted),
    )
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = label },
        singleLine = singleLine,
        textStyle = style(t.body, FontWeight.Normal, 15.sp, t.fg, 20.sp),
        cursorBrush = SolidColor(t.accent),
        decorationBox = { inner -> FieldFrame(false) { inner() } },
    )
    Text(
        preview,
        modifier = Modifier.padding(top = 8.dp, start = 4.dp),
        style = style(t.body, FontWeight.Normal, 13.sp, t.fg, 18.sp),
    )
}
