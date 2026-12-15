package io.github.seuj09.spdhost.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.seuj09.spdhost.BuildConfig
import io.github.seuj09.spdhost.SpdhostApp
import io.github.seuj09.spdhost.dump.DumpState
import io.github.seuj09.spdhost.engine.CoreProbe
import io.github.seuj09.spdhost.engine.EngineArgv
import io.github.seuj09.spdhost.engine.EngineGate
import io.github.seuj09.spdhost.engine.EngineState
import io.github.seuj09.spdhost.engine.SessionArgs
import io.github.seuj09.spdhost.engine.formatBytes
import io.github.seuj09.spdhost.loader.LoaderPair
import io.github.seuj09.spdhost.loader.LoaderPin
import io.github.seuj09.spdhost.loader.LoaderState
import io.github.seuj09.spdhost.usb.DeviceInfo
import io.github.seuj09.spdhost.usb.UsbBroker
import io.github.seuj09.spdhost.usb.UsbState
import io.github.seuj09.spdhost.usb.device
import java.util.Locale

private enum class AppTab(val title: String, val badge: String) {
    DEVICE("Device & Dump", "USB"),
    FLASH("Flash & Tools", "P2"),
    DUMPS("Dumps & Export", "DIR"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(
    app: SpdhostApp,
    onStart: (List<String>, String?) -> Unit,
    onStop: () -> Unit,
    onImport: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(AppTab.DEVICE) }
    var showNotice by rememberSaveable { mutableStateOf(false) }
    var showLogs by rememberSaveable { mutableStateOf(false) }

    val usb by app.broker.state.collectAsStateWithLifecycle()
    val usbLog by app.broker.log.collectAsStateWithLifecycle()
    val core by app.core.collectAsStateWithLifecycle()
    val engine by app.engine.state.collectAsStateWithLifecycle()
    val loaders by app.loaders.state.collectAsStateWithLifecycle()
    val dumps by app.dumps.state.collectAsStateWithLifecycle()
    val armed by app.arm.armed.collectAsStateWithLifecycle()
    val planUi by app.plans.state.collectAsStateWithLifecycle()

    // Auto-start armed BROM action the instant UsbBroker opens the phone.
    LaunchedEffect(usb, armed, engine.running) {
        if (usb is UsbState.Opened && !engine.running && armed != null) {
            app.arm.consumeIfArmed()?.let { action ->
                onStart(action.commands, action.frpPart)
            }
        }
    }

    // Refresh dump folder listing & table whenever a session completes.
    LaunchedEffect(engine.running) {
        if (!engine.running) app.dumps.refresh()
    }

    BackHandler(enabled = showNotice || showLogs) {
        showNotice = false
        showLogs = false
    }

    if (showLogs) {
        LogsDialog(usbLog = usbLog, engine = engine, onClear = app.engine::clearLog, onDismiss = { showLogs = false })
    }

    planUi.activePlan?.let { pending ->
        PlanDialog(
            pending = pending,
            usb = usb,
            engineRunning = engine.running,
            onApproveAndRun = { p ->
                app.plans.dismissPlan()
                onStart(p.execCommands, p.frpPart)
            },
            onArmAndRun = { p ->
                app.plans.dismissPlan()
                runCatching { app.arm.arm(p.title, p.execCommands, p.frpPart) }
                    .onFailure { app.engine.refused(it.message ?: "could not arm") }
            },
            onDismiss = app.plans::dismissPlan,
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(if (showNotice) "About / Notices" else "spdhost")
                        if (!showNotice) UsbBadge(usb)
                    }
                },
                actions = {
                    if (!showNotice) {
                        TextButton(onClick = { showLogs = true }) { Text("Logs") }
                    }
                    TextButton(onClick = { showNotice = !showNotice }) {
                        Text(if (showNotice) "Back" else "Notices")
                    }
                },
            )
        },
        bottomBar = {
            if (!showNotice) {
                NavigationBar {
                    AppTab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = { tab = t },
                            icon = { Text(t.badge, fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                            label = { Text(t.title, maxLines = 1) },
                        )
                    }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (!showNotice) {
                armed?.let { a ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Armed: ${a.label}",
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                Text(
                                    "Hold volume key and plug USB cable now",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                            }
                            TextButton(onClick = app.arm::cancel) { Text("Cancel") }
                        }
                    }
                }
            }
            if (showNotice) {
                NoticeScreen(Modifier.fillMaxSize())
            } else {
                when (tab) {
                    AppTab.DEVICE -> DeviceDumpTab(
                        app = app,
                        usb = usb,
                        core = core,
                        engine = engine,
                        loaders = loaders,
                        dumps = dumps,
                        onStart = onStart,
                        onStop = onStop,
                        onImport = onImport,
                        modifier = Modifier.weight(1f),
                    )
                    AppTab.FLASH -> FlashTab(
                        app = app,
                        dumps = dumps,
                        engine = engine,
                        core = core,
                        loaders = loaders,
                        planUi = planUi,
                        modifier = Modifier.weight(1f),
                    )
                    AppTab.DUMPS -> DumpsTab(
                        app = app,
                        dumps = dumps,
                        engine = engine,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun UsbBadge(usb: UsbState) {
    val (label, bg) = when (usb) {
        is UsbState.Opened -> "USB OK" to Color(0xFF2E7D32)
        is UsbState.Multiple, is UsbState.Denied, is UsbState.OpenFailed -> "USB ERR" to Color(0xFFC62828)
        is UsbState.PermissionRequested, is UsbState.Granted, is UsbState.Found -> "USB…" to Color(0xFF1565C0)
        is UsbState.Unsupported, is UsbState.Detached -> "USB !" to Color(0xFFEF6C00)
        UsbState.NoDevice -> "No USB" to Color(0xFF616161)
    }
    Surface(color = bg, shape = RoundedCornerShape(10.dp)) {
        Text(
            label,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun DeviceDumpTab(
    app: SpdhostApp,
    usb: UsbState,
    core: CoreProbe?,
    engine: EngineState,
    loaders: LoaderState,
    dumps: DumpState,
    onStart: (List<String>, String?) -> Unit,
    onStop: () -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showCoreDetails by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        UsbCard(usb, app.broker, engine.running)
        SessionProgressCard(engine, usb, core, app, onStart, onStop)
        LoaderCard(loaders, onImport, app.loaders::pick)
        DumpCard(app, dumps, engine, usb, core, loaders, onStart)
        Section("Native Core (libspdhost.so)") {
            val statusText = when {
                core == null -> "Probing caps…"
                !core.present -> "Missing in APK: ${core.error}"
                core.caps == null -> "Invalid caps (exit ${core.exitCode ?: "-"})"
                else -> "OK (${core.elapsedMs} ms · ${core.caps.caps.size} caps)"
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(statusText, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                TextButton(onClick = { showCoreDetails = !showCoreDetails }) {
                    Text(if (showCoreDetails) "Hide" else "Details")
                }
            }
            if (showCoreDetails && core != null) {
                CoreDetails(core, onRetry = app::probeCore)
            }
        }
    }
}

private fun headline(s: UsbState): Pair<String, Color> = when (s) {
    UsbState.NoDevice -> "No device. Plug phone in BROM mode (1782:4d00) or Arm an action." to Color.Gray
    is UsbState.Multiple -> "Refused: ${s.devices.size} Spreadtrum (1782) devices attached. Unplug all but one." to Color(0xFFC62828)
    is UsbState.Unsupported -> "Spreadtrum device ${s.device.vidPid} is not in BROM mode (4d00). Not opened." to Color(0xFFEF6C00)
    is UsbState.Found -> "Device found" to Color(0xFF1565C0)
    is UsbState.PermissionRequested -> "Permission requested. Answer the system dialog." to Color(0xFF1565C0)
    is UsbState.Granted -> "Permission granted" to Color(0xFF2E7D32)
    is UsbState.Denied -> "Permission denied" to Color(0xFFC62828)
    is UsbState.Opened -> "Opened ${s.device.vidPid}: fd ${s.fd}" to Color(0xFF2E7D32)
    is UsbState.OpenFailed -> "Open failed: ${s.reason}" to Color(0xFFC62828)
    is UsbState.Detached -> "Detached" to Color(0xFFEF6C00)
}

@Composable
private fun UsbCard(s: UsbState, broker: UsbBroker, engineRunning: Boolean) {
    var showDetails by rememberSaveable { mutableStateOf(false) }
    Section("USB Connection") {
        val (text, color) = headline(s)
        Text(text, color = color, fontWeight = FontWeight.Bold)
        if (s is UsbState.Multiple) {
            s.devices.forEach { DeviceDetails(it) }
        } else if (showDetails) {
            s.device?.let { DeviceDetails(it) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (s) {
                is UsbState.Found, is UsbState.Denied ->
                    Button(onClick = broker::requestPermission) { Text("Grant USB") }
                is UsbState.Granted, is UsbState.OpenFailed ->
                    Button(onClick = broker::open) { Text("Open") }
                is UsbState.Opened ->
                    OutlinedButton(onClick = broker::close, enabled = !engineRunning) { Text("Close") }
                else -> Unit
            }
            OutlinedButton(onClick = broker::rescan) { Text("Rescan") }
            if (s.device != null && s !is UsbState.Multiple) {
                TextButton(onClick = { showDetails = !showDetails }) {
                    Text(if (showDetails) "Hide info" else "Info")
                }
            }
        }
    }
}

@Composable
private fun SessionProgressCard(
    e: EngineState,
    usb: UsbState,
    core: CoreProbe?,
    app: SpdhostApp,
    onStart: (List<String>, String?) -> Unit,
    onStop: () -> Unit,
) {
    Section("Session") {
        val gate = EngineGate.refusal(core?.caps, BuildConfig.GIT_SHA)
        val (text, color) = when {
            e.stopping -> "Stopping (SIGINT sent)…" to Color(0xFFEF6C00)
            e.running -> e.view.notificationText() to Color(0xFF1565C0)
            e.refusal != null && e.lastRc == null -> "Refused: ${e.refusal}" to Color(0xFFC62828)
            e.lastRc != null -> "Last run exited rc=${e.lastRc}" to if (e.lastRc == 0) Color(0xFF2E7D32) else Color(0xFFC62828)
            gate != null -> "Caps gate: $gate" to Color(0xFFC62828)
            usb !is UsbState.Opened -> "Unplugged — tap any action to Arm & Wait" to Color.Gray
            else -> "Ready" to Color(0xFF2E7D32)
        }
        Text(text, color = color, fontWeight = FontWeight.Bold)
        if (e.running) {
            val frac = e.view.progressState?.fraction
            if (frac != null) {
                LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        val v = e.view
        val fileTotal = v.preflight?.files
        if (fileTotal != null && fileTotal > 0) {
            Text("Files: ${v.files.size} / $fileTotal", style = MaterialTheme.typography.bodySmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val canTrigger = !e.running && gate == null
            Button(
                onClick = {
                    val cmds = SessionArgs.hello()
                    if (usb is UsbState.Opened) onStart(cmds, null)
                    else app.arm.arm("BootROM Hello (ping)", cmds)
                },
                enabled = canTrigger,
            ) {
                Text(if (usb is UsbState.Opened) "Hello (ping)" else "Arm Hello")
            }
            OutlinedButton(onClick = onStop, enabled = e.running && !e.stopping) { Text("Stop") }
        }
        val lines = buildList {
            v.hello?.let { add(it) }
            v.preflight?.let { add(it.text()) }
            v.files.takeLast(8).forEach { f ->
                add("%-10s %-14s %s".format(Locale.US, f.state, f.name, formatBytes(f.bytes)))
            }
            v.dumpResult?.let { add(it) }
            v.otherOp?.let { add("op: $it") }
        }
        if (lines.isNotEmpty()) Mono(lines.joinToString("\n"))
    }
}

@Composable
private fun LoaderCard(s: LoaderState, onImport: () -> Unit, onPick: (LoaderPair) -> Unit) {
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    var showModels by rememberSaveable { mutableStateOf(false) }

    Section("Loaders (fdl-pack)") {
        s.message?.let {
            Text(it, color = if (s.error) Color(0xFFC62828) else Color.Unspecified, fontWeight = FontWeight.Bold)
        }
        Text(
            "Download matching fdl-pack-<sha7>.zip from GitHub Releases:\n" +
                "https://github.com/Seuj09/Spd_dump_termux/releases",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Mono("pack  ${LoaderPin.PACK_SHA256}\nindex ${LoaderPin.INDEX_SHA256.take(16)}…")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onImport, enabled = !s.busy) { Text("Import fdl-pack zip…") }
            TextButton(onClick = {
                copyToClipboard(ctx, "fdl-pack SHA-256", LoaderPin.PACK_SHA256)
                copied = true
            }) {
                Text(if (copied) "Copied!" else "Copy SHA-256")
            }
        }
        val ix = s.index ?: return@Section
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                s.selected?.let { "Model: ${it.soc} · ${it.model}" } ?: "No model selected (${ix.pairs.size} available)",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            TextButton(onClick = { showModels = !showModels }) {
                Text(if (showModels || s.selected == null) "Hide" else "Change")
            }
        }
        if (showModels || s.selected == null) {
            ix.pairs.forEach { p ->
                val sel = s.selected == p
                val label = (if (sel) "✓ " else "") + "${p.soc} · ${p.model}"
                if (sel) {
                    Button(onClick = { onPick(p); showModels = false }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) {
                        Text(label)
                    }
                } else {
                    OutlinedButton(onClick = { onPick(p); showModels = false }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) {
                        Text(label)
                    }
                }
            }
        }
        s.lastCheck?.let { v ->
            if (!v.ok) Mono("REFUSED:\n" + v.reasons.joinToString("\n"))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DumpCard(
    app: SpdhostApp,
    d: DumpState,
    e: EngineState,
    usb: UsbState,
    core: CoreProbe?,
    loaders: LoaderState,
    onStart: (List<String>, String?) -> Unit,
) {
    Section("Partition Table & Dump") {
        var ending by rememberSaveable { mutableStateOf(SessionArgs.Ending.RESET) }
        var selectedParts by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
        var showTable by rememberSaveable { mutableStateOf(false) }
        var partFilter by rememberSaveable { mutableStateOf("") }
        var showJson by rememberSaveable { mutableStateOf(false) }

        val caps = core?.caps?.caps.orEmpty()
        val pair = loaders.selected
        val ix = loaders.index
        val gate = EngineGate.refusal(core?.caps, BuildConfig.GIT_SHA)
        val why = when {
            e.running -> "A session is running"
            gate != null -> "Caps gate: $gate"
            pair == null || ix == null -> "Pick a model above first"
            "ops-dump" !in caps -> "This core lacks ops-dump cap"
            else -> null
        }

        Text("Active folder: ${d.dir?.name ?: "(created on first run)"}", style = MaterialTheme.typography.bodySmall)
        why?.let { Text(it, color = Color.Gray, style = MaterialTheme.typography.bodySmall) }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SessionArgs.Ending.entries.forEach { en ->
                FilterChip(
                    selected = en == ending,
                    onClick = { ending = en },
                    label = { Text(en.label) },
                )
            }
        }

        fun runOrArm(label: String, build: (List<String>, String) -> List<String>) {
            val dir = app.dumps.dir() ?: return
            val l = runCatching { SessionArgs.loaders(app.loaders.root.absolutePath, ix!!, pair!!) }
                .getOrElse { app.engine.refused(it.message ?: "loader error"); return }
            runCatching { build(l, dir.absolutePath) }
                .onSuccess { cmds ->
                    if (usb is UsbState.Opened) onStart(cmds, null)
                    else app.arm.arm(label, cmds)
                }
                .onFailure { app.engine.refused(it.message ?: "refused") }
        }

        val prefix = if (usb is UsbState.Opened) "" else "Arm: "
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { runOrArm("Read partition table") { l, dir -> SessionArgs.parts(l, dir, ending) } },
                enabled = why == null,
            ) { Text("${prefix}Read partition table") }
            OutlinedButton(onClick = { app.dumps.newFolder() }, enabled = !e.running) { Text("New folder") }
        }

        Text("Dump presets:", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                onClick = { runOrArm("Dump all_lite") { l, dir -> SessionArgs.dump(l, dir, SessionArgs.Preset.AllLite, ending) } },
                enabled = why == null,
            ) { Text("${prefix}all_lite") }
            OutlinedButton(
                onClick = { runOrArm("Dump all") { l, dir -> SessionArgs.dump(l, dir, SessionArgs.Preset.All, ending) } },
                enabled = why == null,
            ) { Text("${prefix}all") }
            OutlinedButton(
                onClick = { runOrArm("Dump IMEI/NV") { l, dir -> SessionArgs.dump(l, dir, SessionArgs.Preset.Imei, ending) } },
                enabled = why == null,
            ) { Text("${prefix}imei") }
            OutlinedButton(
                onClick = { runOrArm("Dump modem") { l, dir -> SessionArgs.dump(l, dir, SessionArgs.Preset.Modem, ending) } },
                enabled = why == null,
            ) { Text("${prefix}modem") }
            OutlinedButton(
                onClick = { runOrArm("Dump resign") { l, dir -> SessionArgs.dump(l, dir, SessionArgs.Preset.Resign, ending) } },
                enabled = why == null,
            ) { Text("${prefix}resign") }
        }

        val table = d.table
        LaunchedEffect(d.dir, table) {
            val valid = table?.names.orEmpty()
            selectedParts = selectedParts.filter { it in valid }
        }
        if (table != null) {
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Table: ${table.rows.size} rows · " + if (table.verified) "verified" else "ESTIMATE",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { showTable = !showTable }) {
                        Text(if (showTable) "Hide list" else "Select partitions")
                    }
                    TextButton(onClick = { showJson = !showJson }) {
                        Text(if (showJson) "Hide JSON" else "JSON")
                    }
                }
            }
            if (showJson) Mono(table.toJson())
            if (showTable) {
                OutlinedTextField(
                    value = partFilter,
                    onValueChange = { partFilter = it },
                    label = { Text("Search partitions") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val rows = table.rows.filter {
                    !it.name.startsWith("userdata") &&
                        (partFilter.isBlank() || it.name.contains(partFilter, ignoreCase = true))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    rows.forEach { r ->
                        val allowed = EngineArgv.partNameOk(r.name)
                        val picked = r.name in selectedParts
                        FilterChip(
                            selected = picked,
                            enabled = allowed,
                            onClick = {
                                selectedParts = if (picked) selectedParts - r.name else selectedParts + r.name
                            },
                            label = { Text("${r.name} (${formatBytes(r.bytes)})") },
                        )
                    }
                }
            }
            if (selectedParts.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val preset = if (selectedParts.size == 1) SessionArgs.Preset.One(selectedParts.first())
                            else SessionArgs.Preset.Many(selectedParts)
                            runOrArm("Dump ${selectedParts.size} partition(s)") { l, dir ->
                                SessionArgs.dump(l, dir, preset, ending)
                            }
                        },
                        enabled = why == null,
                    ) {
                        Text("${prefix}Dump selected (${selectedParts.size})")
                    }
                    TextButton(onClick = { selectedParts = emptyList() }) { Text("Clear") }
                }
            }
        }
    }
}

@Composable
private fun LogsDialog(
    usbLog: List<String>,
    engine: EngineState,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Session & USB Logs") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Engine Events", style = MaterialTheme.typography.labelLarge)
                Mono(if (engine.events.isEmpty()) "—" else engine.events.takeLast(60).joinToString("\n"))
                HorizontalDivider()
                Text("Engine Output", style = MaterialTheme.typography.labelLarge)
                Mono(if (engine.log.isEmpty()) "—" else engine.log.takeLast(80).joinToString("\n"))
                HorizontalDivider()
                Text("USB Broker", style = MaterialTheme.typography.labelLarge)
                Mono(if (usbLog.isEmpty()) "—" else usbLog.joinToString("\n"))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = { TextButton(onClick = onClear) { Text("Clear Engine Log") } },
    )
}

@Composable
private fun DeviceDetails(d: DeviceInfo) {
    val lines = buildList {
        add("vid:pid   ${d.vidPid}  (${d.vendorId}:${d.productId})")
        add("path      ${d.name}")
        d.manufacturer?.let { add("maker     $it") }
        d.product?.let { add("product   $it") }
        add("serial    ${d.serial ?: "(needs permission)"}")
        if (d.interfaces.isEmpty()) add("interfaces: none reported")
        d.interfaces.forEach { f ->
            add("iface %d class %02x/%02x/%02x".format(Locale.US, f.id, f.interfaceClass, f.subclass, f.protocol))
            f.endpoints.forEach { add("  $it") }
        }
    }
    Mono(lines.joinToString("\n"))
}

@Composable
private fun CoreDetails(p: CoreProbe, onRetry: () -> Unit) {
    val caps = p.caps
    val lines = buildList {
        add("path      ${p.path}")
        if (p.present) add("size      ${formatBytes(p.sizeBytes)} (${p.sizeBytes} B)")
        p.sha256?.let { add("sha256    $it") }
        if (caps != null) {
            add("build_sha ${caps.buildSha ?: "unknown"}")
            val match = when {
                caps.buildSha == null || BuildConfig.GIT_SHA == "unknown" -> "cannot compare"
                caps.buildSha == BuildConfig.GIT_SHA -> "matches the APK"
                else -> "DIFFERS from the APK (${BuildConfig.GIT_SHA.take(7)})"
            }
            add("          $match")
            add("protocol  ${caps.protocol ?: "?"}")
            add("caps      ${caps.caps.joinToString(" ")}")
        }
        p.error?.takeIf { p.present }?.let { add("stderr    $it") }
    }
    Mono(lines.joinToString("\n"))
    if (p.present && p.caps == null && p.output.isNotEmpty()) Mono("raw output:\n${p.output}")
    OutlinedButton(onClick = onRetry) { Text("Run caps again") }
}

@Composable
private fun NoticeScreen(modifier: Modifier) {
    val ctx = LocalContext.current
    val text = remember {
        runCatching { ctx.assets.open("NOTICE.txt").bufferedReader().use { it.readText() } }
            .getOrElse { "NOTICE.txt missing: ${it.message}" }
    }
    Column(modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
        Mono(
            "spdhost ${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})\n" +
                "commit ${BuildConfig.GIT_SHA}\n" +
                "source https://github.com/Seuj09/Spd_dump_termux\n"
        )
        Spacer(Modifier.height(8.dp))
        Mono(text)
    }
}

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
internal fun Mono(text: String) {
    SelectionContainer {
        Text(text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp)
    }
}

internal fun copyToClipboard(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
