package org.andypandy.relay

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color.TRANSPARENT
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
import android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.WorkManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {
    private var resumeTick by mutableIntStateOf(0)

    /** A screen asked for by the intent (the failure notification opens Activity). */
    var openScreen by mutableStateOf<String?>(null)

    /** The settings on screen, read in onStop to switch the launcher icon. */
    var latest: Settings? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            openScreen = intent?.getStringExtra(EXTRA_SCREEN)
        }
        applyBars(MaterialLook)
        setContent { RelayApp(this, resumeTick) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openScreen = intent.getStringExtra(EXTRA_SCREEN)
    }

    override fun onResume() {
        super.onResume()
        resumeTick++
    }

    override fun onStop() {
        super.onStop()
        val settings = latest
        if (settings != null && !isChangingConfigurations) {
            LauncherIcon.apply(this, settings)
        }
    }

    /** Bar icons follow the look, not the system dark mode. */
    fun applyBars(theme: RelayTheme) {
        val style = if (theme.darkIcons) {
            SystemBarStyle.light(TRANSPARENT, TRANSPARENT)
        } else {
            SystemBarStyle.dark(TRANSPARENT)
        }
        enableEdgeToEdge(style, style)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
    }

    companion object {
        const val EXTRA_SCREEN = "org.andypandy.relay.SCREEN"
    }
}

/** The id that stands for `a new one` in the number and address dialogs (real ids start at 1). */
private const val NEW = 0
private const val UNDO_MS = 5_000L

private fun granted(context: Context, permission: String): Boolean {
    return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}

private fun readPerms(context: Context): Perms {
    val power = context.getSystemService(PowerManager::class.java)
    return Perms(
        receive = granted(context, Manifest.permission.RECEIVE_SMS),
        send = granted(context, Manifest.permission.SEND_SMS),
        phone = granted(context, Manifest.permission.READ_PHONE_STATE),
        callLog = granted(context, Manifest.permission.READ_CALL_LOG),
        battery = power?.isIgnoringBatteryOptimizations(context.packageName) == true,
    )
}

private val SCREENS = listOf(
    "home" to "Home",
    "rule" to "Rule",
    "activity" to "Activity",
    "setup" to "Setup",
)

@Composable
private fun RelayApp(activity: MainActivity, resumeTick: Int) {
    val context = activity.applicationContext
    val scope = rememberCoroutineScope()
    val loaded by remember { SettingsStore.flow(context) }.collectAsState(initial = null)
    val asked by remember { SettingsStore.asked(context) }.collectAsState(initial = emptySet())
    val consented by remember { SettingsStore.consented(context) }.collectAsState(initial = null)
    val log by ActivityLog.entries.collectAsState()
    var perms by remember { mutableStateOf(readPerms(context)) }
    var sims by remember { mutableStateOf(emptyList<Sim>()) }
    var screen by rememberSaveable { mutableStateOf("home") }
    var filter by rememberSaveable { mutableStateOf(LogFilter.ALL) }
    // A phone or address id being edited, [NEW] for a new one, null for no dialog.
    var editLine by remember { mutableStateOf<Int?>(null) }
    var editAddress by remember { mutableStateOf<Int?>(null) }
    var focusEmail by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    var editEmail by remember { mutableStateOf(false) }
    var editDevices by remember { mutableStateOf(false) }
    val emailWork by remember {
        WorkManager.getInstance(context).getWorkInfosByTagFlow(Mailer.TAG)
    }.collectAsState(initial = emptyList())
    val busy = Mailer.busyIds(emailWork)
    var afterGrant by remember { mutableStateOf<(() -> Unit)?>(null) }
    val now by produceState(System.currentTimeMillis(), resumeTick) {
        while (true) {
            value = System.currentTimeMillis()
            delay(15_000)
        }
    }

    val launcher = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        perms = readPerms(context)
        sims = Forwarder.activeSims(context)
        afterGrant?.invoke()
        afterGrant = null
    }

    LaunchedEffect(resumeTick) {
        perms = readPerms(context)
        sims = Forwarder.activeSims(context)
        ActivityLog.load(context)
    }

    val settings = loaded
    SideEffect { activity.latest = settings }
    // Re-read on resume: onStop may have switched the launcher entry meanwhile.
    val iconPending = remember(settings, resumeTick) {
        settings != null && LauncherIcon.pending(context, settings)
    }
    val theme = lookFor(settings?.look ?: "material")
    LaunchedEffect(theme) { activity.applyBars(theme) }
    LaunchedEffect(sims, settings?.slot) {
        val only = sims.singleOrNull()
        if (settings != null && only != null && only.slot != settings.slot) {
            SettingsStore.setSlot(context, only.slot)
        }
    }
    LaunchedEffect(activity.openScreen) {
        val wanted = activity.openScreen ?: return@LaunchedEffect
        if (SCREENS.any { it.first == wanted }) {
            screen = wanted
        }
        activity.openScreen = null
    }
    BackHandler(screen != "home") { screen = "home" }

    // Asks for [permissions]; when they were permanently denied, opens the app's settings.
    fun request(permissions: List<String>, then: () -> Unit = {}) {
        val missing = permissions.filterNot { granted(context, it) }
        if (missing.isEmpty()) {
            then()
            return
        }
        val askable = missing.filterNot {
            it in asked && !activity.shouldShowRequestPermissionRationale(it)
        }
        if (askable.isEmpty()) {
            val uri = Uri.fromParts("package", context.packageName, null)
            activity.startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, uri))
            return
        }
        afterGrant = then
        scope.launch { SettingsStore.markAsked(context, askable) }
        launcher.launch(askable.toTypedArray())
    }

    fun editDests(change: (Dests) -> Dests) {
        scope.launch { SettingsStore.editDests(context, change) }
    }

    fun toggleLine(id: Int) {
        editDests { d -> d.updatePhone(id) { it.copy(enabled = !it.enabled) } }
    }

    /** Setup's switch: this address only. */
    fun toggleAddress(id: Int) {
        editDests { d -> d.updateEmail(id) { it.copy(enabled = !it.enabled) } }
    }

    /** Rule's checkbox shows email on and this address on; checking it turns both on. */
    fun checkAddress(id: Int) {
        val current = settings ?: return
        val recipient = current.emails.firstOrNull { it.id == id } ?: return
        if (current.email.enabled && recipient.enabled) {
            editDests { d -> d.updateEmail(id) { it.copy(enabled = false) } }
            return
        }
        scope.launch {
            SettingsStore.editDests(context) { d -> d.updateEmail(id) { it.copy(enabled = true) } }
            SettingsStore.setEmailEnabled(context, true)
        }
    }

    /** Home's Email label: the list in Setup for two or more addresses, else the sheet. */
    fun openEmail() {
        val current = settings ?: return
        if (current.email.configured && current.emails.size >= 2) {
            focusEmail = true
            screen = "setup"
        } else {
            editEmail = true
        }
    }

    // Remove asks nothing; `Undo` puts the same destination back for 5 seconds.
    fun offerUndo(message: String, restore: (Dests) -> Dests) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = withTimeoutOrNull(UNDO_MS) {
                snackbar.showSnackbar(message, "Undo", duration = SnackbarDuration.Indefinite)
            }
            if (result == SnackbarResult.ActionPerformed) {
                SettingsStore.editDests(context, restore)
            }
        }
    }

    fun removePhone(id: Int) {
        val phones = settings?.phones ?: return
        val index = phones.indexOfFirst { it.id == id }
        val phone = phones.getOrNull(index) ?: return
        editDests { it.removePhone(id) }
        offerUndo("${phoneName(phone, index + 1)} removed") { it.restorePhone(phone, index) }
    }

    fun removeAddress(id: Int) {
        val emails = settings?.emails ?: return
        val index = emails.indexOfFirst { it.id == id }
        val recipient = emails.getOrNull(index) ?: return
        editDests { it.removeEmail(id) }
        offerUndo("${recipient.address} removed") { it.restoreEmail(recipient, index) }
    }

    fun toggleEmail() {
        val email = settings?.email ?: return
        if (!email.configured) {
            editEmail = true
        } else {
            scope.launch { SettingsStore.setEmailEnabled(context, !email.enabled) }
        }
    }

    fun toggleDevices() {
        val devices = settings?.devices ?: return
        if (!devices.configured) {
            editDevices = true
        } else {
            scope.launch { SettingsStore.setDevicesEnabled(context, !devices.enabled) }
        }
    }

    // POST_NOTIFICATIONS is asked when `Show texts from other devices` is turned on.
    fun toggleShow() {
        val devices = settings?.devices ?: return
        if (devices.show) {
            scope.launch { SettingsStore.setDevicesShow(context, false) }
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            scope.launch { SettingsStore.setDevicesShow(context, true) }
            return
        }
        request(listOf(Manifest.permission.POST_NOTIFICATIONS)) {
            if (ReceivedTexts.canPost(context)) {
                scope.launch { SettingsStore.setDevicesShow(context, true) }
            }
        }
    }

    fun saveSenders(text: String) {
        scope.launch { SettingsStore.setSenders(context, text) }
    }

    fun toggleMissedCalls() {
        val current = settings ?: return
        if (current.missedCalls) {
            scope.launch { SettingsStore.setMissedCalls(context, false) }
            return
        }
        val calls = listOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_PHONE_STATE)
        request(calls) {
            if (calls.all { granted(context, it) }) {
                scope.launch { SettingsStore.setMissedCalls(context, true) }
            }
        }
    }

    fun toggleNotify() {
        val current = settings ?: return
        if (current.notifyFailures) {
            scope.launch { SettingsStore.setNotifyFailures(context, false) }
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            scope.launch { SettingsStore.setNotifyFailures(context, true) }
            return
        }
        request(listOf(Manifest.permission.POST_NOTIFICATIONS)) {
            if (Alerts.canPost(context)) {
                scope.launch { SettingsStore.setNotifyFailures(context, true) }
            }
        }
    }

    fun subIdOf(slot: Int): Int = sims.firstOrNull { it.slot == slot }?.subId ?: -1

    fun carrierOf(slot: Int): String = sims.firstOrNull { it.slot == slot }?.carrier.orEmpty()

    /** The next active SIM becomes the source, as `Forward from` in Setup does. */
    fun switchSim() {
        val slot = settings?.slot ?: return
        val next = sims.firstOrNull { it.slot != slot }
        if (next != null) {
            scope.launch { SettingsStore.setSlot(context, next.slot) }
        }
    }

    val colors = if (theme.darkIcons) {
        lightColorScheme(
            primary = theme.accent,
            onPrimary = theme.onAccent,
            background = theme.bg,
            onBackground = theme.fg,
            surface = theme.bg,
            onSurface = theme.fg,
            error = theme.danger,
        )
    } else {
        darkColorScheme(
            primary = theme.accent,
            onPrimary = theme.onAccent,
            background = theme.bg,
            onBackground = theme.fg,
            surface = theme.bg,
            onSurface = theme.fg,
            error = theme.danger,
        )
    }

    CompositionLocalProvider(LocalRelayTheme provides theme) {
        MaterialTheme(colorScheme = colors) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(theme.bg)
                    .imePadding(),
            ) {
                if (settings == null || consented == null) {
                    return@Column
                }
                if (consented == false) {
                    ConsentScreen(
                        onPrivacy = { openPrivacy(activity) },
                        onAgree = { scope.launch { SettingsStore.setConsented(context) } },
                        onDecline = { activity.finish() },
                    )
                    return@Column
                }
                // READ_PHONE_STATE is asked with RECEIVE_SMS, as on the Setup row.
                val ready = isReady(settings, perms.receive && perms.phone, perms.send)
                key(screen) {
                    val scroll = rememberScrollState()
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(scroll)
                            .statusBarsPadding()
                            .padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 16.dp),
                    ) {
                        when (screen) {
                            "rule" -> RuleScreen(
                                settings = settings,
                                onMode = { scope.launch { SettingsStore.setMode(context, it) } },
                                onSenders = ::saveSenders,
                                onLine = ::toggleLine,
                                onEditLine = { editLine = it ?: NEW },
                                onEmail = ::toggleEmail,
                                onEditEmail = { editEmail = true },
                                onAddress = ::checkAddress,
                                onEditAddress = { editAddress = it ?: NEW },
                                devicesOffered = DeviceAccount.offered,
                                onDevices = ::toggleDevices,
                                onEditDevices = { editDevices = true },
                                onMissedCalls = ::toggleMissedCalls,
                                onWords = { only, never ->
                                    scope.launch { SettingsStore.setWords(context, only, never) }
                                },
                                onFormats = { text, subject ->
                                    scope.launch {
                                        SettingsStore.setFormats(context, text, subject)
                                    }
                                },
                            )
                            "activity" -> ActivityScreen(
                                log = log,
                                now = now,
                                busy = busy,
                                filter = filter,
                                onFilter = { filter = it },
                                onRetry = { id ->
                                    Forwarder.scope.launch { Forwarder.retry(context, id) }
                                },
                                onClear = { scope.launch { ActivityLog.clear(context) } },
                            )
                            "setup" -> SetupScreen(
                                settings = settings,
                                perms = perms,
                                sims = sims,
                                scroll = scroll,
                                focusEmail = focusEmail,
                                onFocused = { focusEmail = false },
                                onLook = { scope.launch { SettingsStore.setLook(context, it) } },
                                iconPending = iconPending,
                                onIcon = { choice ->
                                    scope.launch {
                                        SettingsStore.setIcon(context, settings.look, choice)
                                    }
                                },
                                onEditPhone = { editLine = it ?: NEW },
                                onPhone = ::toggleLine,
                                onEditEmail = { editEmail = true },
                                onEditAddress = { editAddress = it ?: NEW },
                                onAddress = ::toggleAddress,
                                onSwitchSim = ::switchSim,
                                onAllowReceive = {
                                    request(
                                        listOf(
                                            Manifest.permission.RECEIVE_SMS,
                                            Manifest.permission.READ_PHONE_STATE,
                                        ),
                                    )
                                },
                                onAllowSend = { request(listOf(Manifest.permission.SEND_SMS)) },
                                onAllowBattery = { askBattery(activity) },
                                onTest = { Forwarder.scope.launch { Forwarder.sendTest(context) } },
                                onTestEmail = {
                                    Forwarder.scope.launch { Forwarder.sendTestEmail(context) }
                                },
                                onRoaming = {
                                    val next = !settings.textWhileRoaming
                                    scope.launch {
                                        SettingsStore.setTextWhileRoaming(context, next)
                                    }
                                },
                                onNotify = ::toggleNotify,
                            )
                            else -> HomeScreen(
                                settings = settings,
                                ready = ready,
                                model = Build.MODEL,
                                carrier = carrierOf(settings.slot),
                                log = log,
                                now = now,
                                busy = busy,
                                onToggle = {
                                    if (ready) {
                                        scope.launch { SettingsStore.setOn(context, !settings.on) }
                                    } else {
                                        screen = "setup"
                                    }
                                },
                                onSource = if (sims.size >= 2) ::switchSim else null,
                                onLine = ::toggleLine,
                                onEditLine = { editLine = it ?: NEW },
                                onEmail = ::toggleEmail,
                                onEditEmail = ::openEmail,
                                devicesOffered = DeviceAccount.offered,
                                onDevices = ::toggleDevices,
                                onEditDevices = { editDevices = true },
                                onAllActivity = { screen = "activity" },
                            )
                        }
                    }
                }
                SnackbarHost(snackbar, Modifier.padding(horizontal = 12.dp)) { data ->
                    val shape = RoundedCornerShape(16.dp)
                    Snackbar(
                        data,
                        modifier = Modifier.border(1.dp, theme.cardBorder, shape),
                        shape = shape,
                        containerColor = theme.card,
                        contentColor = theme.fg,
                        actionColor = theme.accent,
                    )
                }
                BottomBar(screen) {
                    focusEmail = false
                    screen = it
                }
            }

            val line = editLine
            if (line != null && settings != null) {
                val hints = remember(line) {
                    Forwarder.countryHints(context, subIdOf(settings.slot))
                }
                val phone = settings.phones.firstOrNull { it.id == line }
                NumberDialog(
                    title = if (phone == null) "Add number" else phoneName(settings.phones, line),
                    current = phone?.number.orEmpty(),
                    currentName = phone?.name.orEmpty(),
                    others = settings.phones.filterNot { it.id == line },
                    hints = hints,
                    canSend = perms.send,
                    onSave = { number, name ->
                        if (phone == null) {
                            editDests { it.addPhone(number, name) }
                        } else {
                            editDests { d ->
                                d.updatePhone(line) { it.copy(number = number, name = name) }
                            }
                        }
                        editLine = null
                    },
                    onRemove = {
                        removePhone(line)
                        editLine = null
                    },
                    onTest = { Forwarder.scope.launch { Forwarder.sendTestLine(context, line) } },
                    onDismiss = { editLine = null },
                )
            }
            val address = editAddress
            if (address != null && settings != null) {
                val recipient = settings.emails.firstOrNull { it.id == address }
                AddressDialog(
                    current = recipient,
                    others = settings.emails.filterNot { it.id == address },
                    relay = settings.email.method == EmailMethod.RELAY,
                    canTest = settings.email.configured,
                    onSave = { text ->
                        if (recipient == null) {
                            editDests { it.addEmail(text) }
                        } else {
                            editDests { d -> d.updateEmail(address) { it.copy(address = text) } }
                        }
                        editAddress = null
                    },
                    onRemove = {
                        removeAddress(address)
                        editAddress = null
                    },
                    onTest = {
                        Forwarder.scope.launch { Forwarder.sendTestEmail(context, address) }
                    },
                    onDismiss = { editAddress = null },
                )
            }
            if (editEmail && settings != null) {
                EmailSheet(
                    current = settings.email,
                    addresses = settings.emails,
                    onTest = { Forwarder.scope.launch { Forwarder.sendTestEmail(context) } },
                    onDismiss = { editEmail = false },
                )
            }
            if (editDevices && settings != null && DeviceAccount.offered) {
                DevicesSheet(
                    activity = activity,
                    current = settings.devices,
                    onSend = ::toggleDevices,
                    onShow = ::toggleShow,
                    onTest = { Forwarder.scope.launch { Forwarder.sendTestDevices(context) } },
                    onDismiss = { editDevices = false },
                )
            }
        }
    }
}

private fun openPrivacy(activity: MainActivity) {
    val uri = Uri.parse(BuildConfig.RELAY_API_BASE.trimEnd('/') + "/privacy")
    try {
        activity.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (e: ActivityNotFoundException) {
        // No browser: nothing to open.
    }
}

private fun askBattery(activity: MainActivity) {
    val uri = Uri.parse("package:${activity.packageName}")
    try {
        activity.startActivity(Intent(ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, uri))
    } catch (e: ActivityNotFoundException) {
        activity.startActivity(Intent(ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }
}

@Composable
private fun BottomBar(screen: String, onSelect: (String) -> Unit) {
    val t = LocalRelayTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(t.navBg)
            .topLine(t.line)
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
        ) {
            for ((id, label) in SCREENS) {
                val selected = screen == id
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics { this.selected = selected }
                        .clickable(role = Role.Tab) { onSelect(id) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                ) {
                    Dot(if (selected) t.accent else Color.Transparent, 6.dp)
                    val color = if (selected) t.fg else t.muted
                    Text(label, style = style(t.label, t.labelWeight, 12.sp, color))
                }
            }
        }
    }
}
