package org.andypandy.relay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private const val RESEND_WAIT_MS = 60_000L

/** `Use another email`: step 1 the address, step 2 the 6-digit code. */
@Composable
fun RelaySteps(
    address: String,
    codeSent: Boolean,
    sentAt: Long,
    onAddress: (String) -> Unit,
    onSendCode: () -> Unit,
    onConfirm: (String) -> Unit,
    onBack: () -> Unit,
) {
    val t = LocalRelayTheme.current
    if (!codeSent) {
        Field("Email address", address, "name@example.com", KeyboardType.Email) {
            onAddress(it)
        }
        WideButton("Send code", t.accent, t.onAccent, t.accent, onSendCode)
        TextAction("Back", t.fg, onClick = onBack)
        return
    }
    var code by remember { mutableStateOf("") }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sentAt) {
        now = System.currentTimeMillis()
        while (now - sentAt < RESEND_WAIT_MS) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    Note("We sent a code to ${address.trim()}.", t.muted)
    Field("Code", code, "6 digits", KeyboardType.NumberPassword) { typed ->
        code = typed.filter { it.isDigit() }.take(6)
    }
    WideButton("Confirm", t.accent, t.onAccent, t.accent) { onConfirm(code) }
    val wait = ((RESEND_WAIT_MS - (now - sentAt)) / 1000).coerceAtLeast(0)
    Row(verticalAlignment = Alignment.CenterVertically) {
        val label = if (wait > 0) "Send again (${wait}s)" else "Send again"
        TextAction(label, t.accent, enabled = wait == 0L, onClick = onSendCode)
        Spacer(Modifier.weight(1f))
        TextAction("Back", t.fg, onClick = onBack)
    }
}

/**
 * `Advanced`: the manual SMTP form. The saved password is never shown. `Send to` is
 * asked only while the address list is empty; otherwise the list in Setup is used.
 */
@Composable
fun SmtpForm(
    current: Email,
    addresses: List<Recipient>,
    onSave: (EmailForm) -> Unit,
    onBack: () -> Unit,
) {
    val t = LocalRelayTheme.current
    val smtp = current.method == EmailMethod.SMTP
    val askTo = addresses.isEmpty()
    var to by remember { mutableStateOf(addresses.firstOrNull()?.address.orEmpty()) }
    var host by remember { mutableStateOf(if (smtp) current.host else DEFAULT_SMTP_HOST) }
    var port by remember {
        mutableStateOf((if (smtp) current.port else DEFAULT_SMTP_PORT).toString())
    }
    var user by remember { mutableStateOf(if (smtp) current.user else "") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<FormError?>(null) }
    val saved = smtp && current.hasPassword
    val bad = error?.field
    if (askTo) {
        Field("Send to", to, "name@example.com", KeyboardType.Email, bad == "to") {
            to = it
            error = null
        }
    }
    Field("Mail server", host, DEFAULT_SMTP_HOST, KeyboardType.Uri, bad == "host") {
        host = it
        error = null
    }
    Field("Port", port, "$DEFAULT_SMTP_PORT", KeyboardType.Number, bad == "port") {
        port = it
        error = null
    }
    Field("Username", user, "name@gmail.com", KeyboardType.Email, bad == "user") {
        user = it
        error = null
    }
    val hint = if (saved) "Saved" else ""
    Field("App password", password, hint, KeyboardType.Password, bad == "password", true) {
        password = it
        error = null
    }
    Note("Gmail needs an app password, not your normal password.", t.muted)
    val message = error?.message
    if (message != null) {
        Note(message, t.danger)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextAction("Back", t.fg, onClick = onBack)
        Spacer(Modifier.weight(1f))
        PillButton("Save", t.accent, t.onAccent, t.accent) {
            val form = EmailForm(to, host, port, user, password)
            error = validateEmail(form, saved)
            if (error == null) {
                onSave(form)
            }
        }
    }
}

/** The current setup: how it sends, where the addresses are, test, change and remove. */
@Composable
fun Status(
    current: Email,
    addresses: List<Recipient>,
    onTest: () -> Unit,
    onChange: () -> Unit,
    onRemove: () -> Unit,
) {
    val t = LocalRelayTheme.current
    val relayTo = addresses.firstOrNull()?.address.orEmpty()
    val line = when (current.method) {
        EmailMethod.GOOGLE -> "Sending as ${current.from}"
        EmailMethod.RELAY -> "Sending to $relayTo"
        else -> "Sending through ${current.host}"
    }
    Note(line, t.fg, 15.sp)
    if (current.method != EmailMethod.RELAY) {
        Note("Add or remove addresses in Setup, under Email.", t.muted)
    }
    var tested by remember { mutableStateOf(false) }
    WideButton("Send a test email", Color.Transparent, t.fg, t.cardBorder) {
        tested = true
        onTest()
    }
    if (tested) {
        Note("Test queued. See Activity for the result.", t.muted)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextAction("Change", t.accent, onClick = onChange)
        Spacer(Modifier.weight(1f))
        TextAction("Remove", t.danger, onClick = onRemove)
    }
}

@Composable
fun WideButton(
    text: String,
    background: Color,
    color: Color,
    border: Color,
    onClick: () -> Unit,
) {
    val modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 56.dp)
    PillButton(text, background, color, border, modifier, onClick = onClick)
}

@Composable
fun Note(text: String, color: Color, size: TextUnit = 13.sp) {
    val t = LocalRelayTheme.current
    val lineHeight = if (size == 13.sp) 18.sp else 21.sp
    Text(
        text,
        style = style(t.body, FontWeight.Normal, size, color, lineHeight),
    )
}

@Composable
fun Field(
    label: String,
    value: String,
    hint: String,
    keyboard: KeyboardType,
    error: Boolean = false,
    secret: Boolean = false,
    onChange: (String) -> Unit,
) {
    val t = LocalRelayTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = style(t.label, t.labelWeight, 13.sp, t.muted))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = label },
            singleLine = true,
            textStyle = style(t.body, FontWeight.Normal, 16.sp, t.fg),
            cursorBrush = SolidColor(t.accent),
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            visualTransformation = if (secret) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
            decorationBox = { inner ->
                FieldFrame(error) {
                    Box {
                        if (value.isEmpty()) {
                            Text(
                                hint,
                                style = style(t.body, FontWeight.Normal, 16.sp, t.muted),
                            )
                        }
                        inner()
                    }
                }
            },
        )
    }
}
