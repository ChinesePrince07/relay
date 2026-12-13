package org.andypandy.relay

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.IOException
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Opened from the `My devices` tile and row: sign in, or this phone's devices and switches. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesSheet(
    activity: Activity,
    current: Devices,
    onSend: () -> Unit,
    onShow: () -> Unit,
    onTest: () -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalRelayTheme.current
    val context = activity.applicationContext
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var devices by remember { mutableStateOf<List<DeviceInfo>?>(null) }

    // Runs one step off the main thread and turns failures into one short line.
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

    LaunchedEffect(current.configured) {
        if (current.configured) {
            step { devices = DeviceAccount.list(context) }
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
            Text("My devices", style = style(t.display, t.displayWeight, 24.sp, t.fg))
            if (!current.configured) {
                Note("Get texts on your other devices for free.", t.fg, 15.sp)
                WideButton("Continue with Google", t.accent, t.onAccent, t.accent) {
                    step {
                        DeviceAccount.signIn(activity)
                        // The list effect is skipped while this step is busy, so load it here.
                        devices = DeviceAccount.list(context)
                    }
                }
            } else {
                SignedIn(
                    current = current,
                    devices = devices,
                    onRename = { name -> step { DeviceAccount.rename(context, name) } },
                    onRemove = { id -> step { devices = DeviceAccount.remove(context, id) } },
                    onSend = onSend,
                    onShow = onShow,
                    onTest = onTest,
                    onSignOut = {
                        step {
                            DeviceAccount.signOut(context)
                            devices = null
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
private fun SignedIn(
    current: Devices,
    devices: List<DeviceInfo>?,
    onRename: (String) -> Unit,
    onRemove: (String) -> Unit,
    onSend: () -> Unit,
    onShow: () -> Unit,
    onTest: () -> Unit,
    onSignOut: () -> Unit,
) {
    val t = LocalRelayTheme.current
    Note("Signed in as ${current.account}", t.fg, 15.sp)
    var name by remember(current.name) { mutableStateOf(current.name) }
    Field("This device", name, "Phone name", KeyboardType.Text) { name = it.take(40) }
    if (name.isNotBlank() && name.trim() != current.name) {
        PillButton("Save", t.accent, t.onAccent, t.accent) { onRename(name) }
    }

    SectionLabel("Signed-in devices")
    Column {
        val zone = ZoneId.systemDefault()
        for (device in devices.orEmpty()) {
            val mine = device.id == current.deviceId
            DeviceRow(device.name, deviceDetail(device, current.deviceId, zone), mine) {
                onRemove(device.id)
            }
        }
    }

    WebLink()

    Column {
        val sendHelp = "Forwarded texts go to your other devices"
        SwitchRow("Send texts from this phone", sendHelp, current.enabled, onSend)
        val showHelp = "As notifications on this phone"
        SwitchRow("Show texts from other devices", showHelp, current.show, onShow)
    }
    var tested by remember { mutableStateOf(false) }
    WideButton("Send a test", Color.Transparent, t.fg, t.cardBorder) {
        tested = true
        onTest()
    }
    if (tested) {
        Note("Test queued. See Activity for the result.", t.muted)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.weight(1f))
        TextAction("Sign out", t.danger, onClick = onSignOut)
    }
}

@Composable
private fun DeviceRow(name: String, detail: String, mine: Boolean, onRemove: () -> Unit) {
    val t = LocalRelayTheme.current
    ListRow(56.dp, null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(
                    name,
                    style = style(t.body, FontWeight.Medium, 15.sp, t.fg),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(detail, style = style(t.body, FontWeight.Normal, 13.sp, t.muted))
            }
            // This phone leaves with `Sign out`, which also unregisters it.
            if (!mine) {
                TextAction("Remove", t.danger, onClick = onRemove)
            }
        }
    }
}

/** The web address for iPhones and browsers, with `Copy link`. */
@Composable
private fun WebLink() {
    val t = LocalRelayTheme.current
    val context = LocalContext.current
    val link = DeviceAccount.webLink
    var copied by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Note("On an iPhone, open this in Safari:", t.muted)
            Note(link, t.fg, 15.sp)
        }
        TextAction(if (copied) "Copied" else "Copy link", t.accent) {
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(ClipData.newPlainText("Relay link", link))
            copied = true
        }
    }
}
