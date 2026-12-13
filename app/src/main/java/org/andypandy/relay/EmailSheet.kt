package org.andypandy.relay

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.auth.api.identity.AuthorizationResult
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Page { CHOICES, RELAY, SMTP, STATUS }

/** Opened from the email tile and rows. Three ways to send, or the current setup. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmailSheet(
    current: Email,
    addresses: List<Recipient>,
    onTest: () -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalRelayTheme.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf(if (current.configured) Page.STATUS else Page.CHOICES) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val googleOffered = remember { GoogleAuth.available(context) }
    val back = if (current.configured) Page.STATUS else Page.CHOICES

    fun go(next: Page) {
        page = next
        error = null
    }

    // Runs one setup step off the main thread and turns failures into one short line.
    fun step(work: suspend () -> Unit) {
        if (busy) {
            return
        }
        busy = true
        error = null
        scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SendFailure) {
                error = e.message
            } catch (e: IOException) {
                error = "No connection"
            } catch (e: Exception) {
                error = "Something went wrong. Try again."
            }
            busy = false
        }
    }

    suspend fun saveGoogle(result: AuthorizationResult) {
        val account = withContext(Dispatchers.IO) { GoogleAuth.accountEmail(result) }
        EmailSetup.saveGoogle(context, account)
        go(Page.STATUS)
    }

    val consent = rememberLauncherForActivityResult(StartIntentSenderForResult()) { reply ->
        val result = if (reply.resultCode == Activity.RESULT_OK) {
            runCatching {
                GoogleAuth.client(context).getAuthorizationResultFromIntent(reply.data)
            }.getOrNull()
        } else {
            null
        }
        if (result == null) {
            error = "Google sign-in was cancelled."
        } else {
            step { saveGoogle(result) }
        }
    }

    fun startGoogle() = step {
        val request = GoogleAuth.request()
        val result = withContext(Dispatchers.IO) {
            try {
                GoogleAuth.await(GoogleAuth.client(context).authorize(request))
            } catch (e: Exception) {
                throw SendFailure("Google sign-in failed. Try again.", permanent = true)
            }
        }
        val pending = result.pendingIntent
        if (result.hasResolution() && pending != null) {
            consent.launch(IntentSenderRequest.Builder(pending.intentSender).build())
        } else {
            saveGoogle(result)
        }
    }

    // `Use another email`: the address, then the challenge once a code was sent.
    var address by remember { mutableStateOf("") }
    var challenge by remember { mutableStateOf<String?>(null) }
    var sentAt by remember { mutableLongStateOf(0L) }

    fun sendCode() {
        if (!isEmailAddress(address)) {
            error = ADDRESS_HINT
            return
        }
        step {
            val api = EmailSetup.relayApi()
            challenge = withContext(Dispatchers.IO) { api.register(address.trim()) }
            sentAt = System.currentTimeMillis()
        }
    }

    fun confirm(code: String) {
        val id = challenge ?: return
        if (code.trim().length != 6 || !code.trim().all { it.isDigit() }) {
            error = "Enter the 6-digit code."
            return
        }
        step {
            val api = EmailSetup.relayApi()
            val device = withContext(Dispatchers.IO) { api.verify(id, code) }
            EmailSetup.saveRelay(context, device)
            go(Page.STATUS)
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = t.bg,
        contentColor = t.fg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Email", style = style(t.display, t.displayWeight, 24.sp, t.fg))
            when (page) {
                Page.CHOICES -> Choices(
                    google = googleOffered,
                    relay = EmailSetup.relayOffered,
                    onGoogle = ::startGoogle,
                    onRelay = { go(Page.RELAY) },
                    onSmtp = { go(Page.SMTP) },
                    onBack = if (current.configured) ({ go(Page.STATUS) }) else null,
                )
                Page.RELAY -> RelaySteps(
                    address = address,
                    codeSent = challenge != null,
                    sentAt = sentAt,
                    onAddress = {
                        address = it
                        error = null
                    },
                    onSendCode = ::sendCode,
                    onConfirm = ::confirm,
                    onBack = {
                        challenge = null
                        go(back)
                    },
                )
                Page.SMTP -> SmtpForm(
                    current = current,
                    addresses = addresses,
                    onSave = { form ->
                        step {
                            EmailSetup.saveSmtp(context, form)
                            go(Page.STATUS)
                        }
                    },
                    onBack = { go(back) },
                )
                Page.STATUS -> Status(
                    current = current,
                    addresses = addresses,
                    onTest = onTest,
                    onChange = { go(Page.CHOICES) },
                    onRemove = {
                        step {
                            EmailSetup.remove(context)
                            onDismiss()
                        }
                    },
                )
            }
            if (busy) {
                Text("One moment…", style = style(t.body, FontWeight.Normal, 13.sp, t.muted, 18.sp))
            }
            val message = error
            if (message != null) {
                Text(message, style = style(t.body, FontWeight.Normal, 13.sp, t.danger, 18.sp))
            }
        }
    }
}

@Composable
private fun Choices(
    google: Boolean,
    relay: Boolean,
    onGoogle: () -> Unit,
    onRelay: () -> Unit,
    onSmtp: () -> Unit,
    onBack: (() -> Unit)?,
) {
    val t = LocalRelayTheme.current
    Text(
        "Get each text as an email.",
        style = style(t.body, FontWeight.Normal, 15.sp, t.muted, 21.sp),
    )
    if (google) {
        WideButton("Continue with Google", t.accent, t.onAccent, t.accent, onGoogle)
    }
    if (relay) {
        WideButton("Use another email", Color.Transparent, t.fg, t.cardBorder, onRelay)
    }
    WideButton(
        "Advanced: use my own mail server",
        Color.Transparent,
        t.accent,
        Color.Transparent,
        onSmtp,
    )
    if (onBack != null) {
        TextAction("Back", t.fg, onClick = onBack)
    }
}
