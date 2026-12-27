package io.github.seuj09.spdhost.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SimCard
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.TableRows
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.seuj09.spdhost.BuildConfig
import io.github.seuj09.spdhost.SpdhostApp
import io.github.seuj09.spdhost.dump.DumpState
import io.github.seuj09.spdhost.engine.CoreProbe
import io.github.seuj09.spdhost.engine.CoreRunner
import io.github.seuj09.spdhost.engine.EngineArgv
import io.github.seuj09.spdhost.engine.EngineGate
import io.github.seuj09.spdhost.engine.EngineService
import io.github.seuj09.spdhost.engine.EngineState
import io.github.seuj09.spdhost.engine.SessionArgs
import io.github.seuj09.spdhost.engine.SessionOptions
import io.github.seuj09.spdhost.engine.TransportMode
import io.github.seuj09.spdhost.engine.formatBytes
import io.github.seuj09.spdhost.loader.LoaderPair
import io.github.seuj09.spdhost.loader.LoaderPin
import io.github.seuj09.spdhost.loader.LoaderState
import io.github.seuj09.spdhost.loader.PackSource
import io.github.seuj09.spdhost.update.UpdateState
import io.github.seuj09.spdhost.usb.DeviceInfo
import io.github.seuj09.spdhost.usb.RootProbeState
import io.github.seuj09.spdhost.usb.RootStatus
import io.github.seuj09.spdhost.usb.ShizukuState
import io.github.seuj09.spdhost.usb.ShizukuStatus
import io.github.seuj09.spdhost.usb.UsbBroker
import io.github.seuj09.spdhost.usb.UsbState
import io.github.seuj09.spdhost.usb.device
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

private enum class AppTab(val label: String) {
    DEVICE("Device"),
    FLASH("Flash"),
    DUMPS("Dumps"),
    SETTINGS("Settings"),
}

private const val DUMP_PART_LIMIT = 40

private data class DumpPresetCardInfo(
    val title: String,
    val subtitle: String,
    val armLabel: String,
    val preset: SessionArgs.Preset,
    val icon: ImageVector,
)

private val HERO_DUMP_PRESET = DumpPresetCardInfo(
    title = "All Lite",
    subtitle = "Boot, vbmeta, system/vendor — skips userdata",
    armLabel = "Dump all_lite",
    preset = SessionArgs.Preset.AllLite,
    icon = Icons.Rounded.Save,
)

private val GRID_DUMP_PRESETS = listOf(
    DumpPresetCardInfo("Full Backup", "All readable minus userdata", "Dump all", SessionArgs.Preset.All, Icons.Rounded.Storage),
    DumpPresetCardInfo("IMEI / NV", "prodnv, fixnv & radio ID", "Dump IMEI/NV", SessionArgs.Preset.Imei, Icons.Rounded.SimCard),
    DumpPresetCardInfo("Modem", "Baseband, DSP & LTE/NR", "Dump modem", SessionArgs.Preset.Modem, Icons.Rounded.CellTower),
    DumpPresetCardInfo("Resign Set", "vbmeta, boot & chain", "Dump resign", SessionArgs.Preset.Resign, Icons.Rounded.VerifiedUser),
)

@Composable
fun AppRoot(
    app: SpdhostApp,
    onStart: (List<String>, String?) -> Unit,
    onStop: () -> Unit,
    onImport: () -> Unit,
) {
    val ctx = LocalContext.current
    val sem = LocalSpdhostColors.current
    val motion = LocalMotionConfig.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val welcomeAccepted by app.welcomeAccepted.collectAsStateWithLifecycle()
    val showChangelogOnStart by app.showChangelogOnStart.collectAsStateWithLifecycle()
    val changelogNeverShow by app.changelogNeverShow.collectAsStateWithLifecycle()
    var showSafetyReview by rememberSaveable { mutableStateOf(false) }
    var showChangelogManual by rememberSaveable { mutableStateOf(false) }

    // Unified single-page first-install Welcome + Quick Start + Safety Warning screen.
    if (!welcomeAccepted) {
        WelcomeGateScreen(reviewMode = false, onAccept = app::acceptWelcome)
        return
    }
    if (showSafetyReview) {
        BackHandler { showSafetyReview = false }
        WelcomeGateScreen(reviewMode = true, onAccept = { showSafetyReview = false })
        return
    }

    var tab by rememberSaveable { mutableStateOf(AppTab.DEVICE) }
    var showLogs by rememberSaveable { mutableStateOf(false) }
    var showOptions by rememberSaveable { mutableStateOf(false) }
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    var showAppearanceStudio by rememberSaveable { mutableStateOf(false) }
    var showCustomLoader by rememberSaveable { mutableStateOf(false) }
    var showPacSheet by rememberSaveable { mutableStateOf(false) }
    var showUnlockWizard by rememberSaveable { mutableStateOf(false) }
    var showFullTableSheet by rememberSaveable { mutableStateOf(false) }
    var selectedDumpParts by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }

    val usb by app.broker.state.collectAsStateWithLifecycle()
    val usbLog by app.broker.log.collectAsStateWithLifecycle()
    val root by app.root.status.collectAsStateWithLifecycle()
    val shizuku by app.shizuku.status.collectAsStateWithLifecycle()
    val core by app.core.collectAsStateWithLifecycle()
    val engine by app.engine.state.collectAsStateWithLifecycle()
    val loaders by app.loaders.state.collectAsStateWithLifecycle()
    val dumps by app.dumps.state.collectAsStateWithLifecycle()
    val options by app.options.state.collectAsStateWithLifecycle()
    val armed by app.arm.armed.collectAsStateWithLifecycle()
    val planUi by app.plans.state.collectAsStateWithLifecycle()
    val updates by app.updates.state.collectAsStateWithLifecycle()
    val unlock by app.unlock.state.collectAsStateWithLifecycle()
    val appearance by app.appearance.collectAsStateWithLifecycle()
    val isRootMode = options.transportMode == TransportMode.ROOT_DIRECT

    fun coreBinaryFile(): File = core?.takeIf { it.present }?.let { File(it.path) } ?: CoreRunner.corePath(ctx)

    // Track whether the most recent session was stopped by the user.
    var wasRunning by remember { mutableStateOf(engine.running) }
    var lastSessionStopped by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(engine.running, engine.stopping) {
        if (engine.running && !wasRunning) lastSessionStopped = false
        if (engine.stopping) lastSessionStopped = true
        wasRunning = engine.running
    }

    fun notify(msg: String) {
        scope.launch { snackbarHostState.showSnackbar(msg) }
    }

    fun openExternalUrl(url: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { notify("Couldn't open browser link") }
    }

    fun selectTransport(mode: TransportMode) {
        if (options.transportMode == mode) return
        app.options.update { it.copy(transportMode = mode) }
        when (mode) {
            TransportMode.ROOT_DIRECT -> {
                app.arm.cancel()
                app.root.probe(coreBinaryFile())
            }
            TransportMode.SHIZUKU -> {
                app.shizuku.refreshStatus()
                if (usb !is UsbState.NoDevice && usb !is UsbState.Opened) {
                    app.broker.rescan()
                }
            }
            TransportMode.NO_ROOT -> Unit
        }
    }

    fun startSession(cmds: List<String>, frpPart: String?) {
        if ("danger-erase" in cmds && "splloader" in cmds) {
            app.unlock.markStep3Started()
        }
        if (options.transportMode == TransportMode.ROOT_DIRECT) {
            if (root.state != RootProbeState.AVAILABLE) {
                app.root.probe(coreBinaryFile())
                notify(
                    if (root.state == RootProbeState.PROBING) "Probing root access…"
                    else "Checking root access — tap again once Root USB is ready",
                )
                return
            }
            EngineService.start(
                ctx = ctx,
                commands = cmds,
                frpPart = frpPart,
                transport = TransportMode.ROOT_DIRECT,
                rootWaitSec = options.rootWaitSec,
            )
            return
        }
        onStart(cmds, frpPart)
    }

    fun runDirectCommand(label: String, cmds: List<String>) {
        if (options.transportMode == TransportMode.ROOT_DIRECT) {
            startSession(cmds, null)
        } else if (usb is UsbState.Opened) {
            startSession(cmds, null)
        } else {
            app.arm.arm(label, cmds)
            notify("Armed: $label — hold boot key and plug OTG")
        }
    }

    fun runOrArm(label: String, build: (List<String>, String) -> List<String>) {
        val dir = app.dumps.dir() ?: return
        val loaderArgs = runCatching {
            SessionArgs.activeLoaders(app.loaders.root.absolutePath, loaders, options)
        }.getOrElse {
            app.engine.refused(it.message ?: "Pick a model or Custom Loaders first")
            return
        }
        runCatching { build(loaderArgs, dir.absolutePath) }
            .onSuccess { cmds ->
                if (options.transportMode == TransportMode.ROOT_DIRECT || usb is UsbState.Opened) {
                    startSession(cmds, null)
                } else {
                    app.arm.arm(label, cmds)
                    notify("Armed: $label — hold boot key and plug OTG")
                }
            }
            .onFailure { app.engine.refused(it.message ?: "Refused") }
    }

    fun requestPlan(title: String, frpPart: String? = null, build: (List<String>, String) -> List<String>) {
        if (!loaders.hasActiveLoader) {
            notify("Pick a model or Custom Loaders on the Device tab first")
            return
        }
        if (!dumps.hasStateTable) {
            notify("Read the partition table first")
            return
        }
        val dir = app.dumps.dir() ?: return
        val loaderArgs = runCatching {
            SessionArgs.activeLoaders(app.loaders.root.absolutePath, loaders, options)
        }.getOrElse {
            app.engine.refused(it.message ?: "Loader error")
            return
        }
        val cmds = runCatching { build(loaderArgs, dir.absolutePath) }
            .getOrElse {
                app.engine.refused(it.message ?: "Refused")
                return
            }
        app.plans.generatePlan(title, cmds, frpPart)
    }

    fun toggleDumpPart(name: String) {
        if (name in selectedDumpParts) {
            selectedDumpParts = selectedDumpParts - name
        } else if (selectedDumpParts.size < EngineArgv.MAX_DUMP_PRESETS) {
            selectedDumpParts = selectedDumpParts + name
        } else {
            notify("Maximum ${EngineArgv.MAX_DUMP_PRESETS} partitions per dump")
        }
    }

    fun dumpSelectedParts() {
        if (selectedDumpParts.isEmpty()) return
        val capped = selectedDumpParts.take(EngineArgv.MAX_DUMP_PRESETS)
        val preset = if (capped.size == 1) SessionArgs.Preset.One(capped.first())
        else SessionArgs.Preset.Many(capped)
        runOrArm("Dump ${UserMessages.plural(capped.size, "partition")}") { l, dir ->
            SessionArgs.dump(l, dir, preset, options.ending, options)
        }
    }

    // Auto-start armed BROM action the instant UsbBroker opens the phone.
    LaunchedEffect(usb, armed, engine.running) {
        if (usb is UsbState.Opened && !engine.running && armed != null) {
            app.arm.consumeIfArmed()?.let { action ->
                startSession(action.commands, action.frpPart)
            }
        }
    }

    // Refresh dump folder listing & table whenever a session completes.
    LaunchedEffect(engine.running) {
        if (!engine.running) app.dumps.refresh()
    }

    // Re-evaluate attached 1782:4d03 Diag devices when Diag Auto-Kick changes in No-Root or Shizuku mode.
    LaunchedEffect(options.kickMode) {
        if (!options.transportMode.isRootDirect) app.broker.rescan()
    }

    BackHandler(
        enabled = showLogs || showOptions || showDiagnostics || showAppearanceStudio || showCustomLoader ||
            showPacSheet || showUnlockWizard || showFullTableSheet || showChangelogManual,
    ) {
        showLogs = false
        showOptions = false
        showDiagnostics = false
        showAppearanceStudio = false
        showCustomLoader = false
        showPacSheet = false
        showUnlockWizard = false
        showFullTableSheet = false
        showChangelogManual = false
    }

    val anyModalOpen = showChangelogOnStart || showChangelogManual ||
        showLogs || showOptions || showDiagnostics || showAppearanceStudio || showCustomLoader ||
        showPacSheet || showUnlockWizard || showFullTableSheet || planUi.activePlan != null

    if (showChangelogOnStart) {
        ChangelogDialog(
            showAllInitially = false,
            neverShowCheckedInitially = changelogNeverShow,
            onDismiss = { never -> app.dismissChangelog(never) },
        )
    } else if (showChangelogManual) {
        ChangelogDialog(
            showAllInitially = true,
            neverShowCheckedInitially = changelogNeverShow,
            onDismiss = { showChangelogManual = false },
        )
    }

    if (showLogs) {
        val diag = buildString {
            appendLine("Mode:    ${options.transportMode.label}")
            if (isRootMode) appendLine("Root:    ${root.state.name} (${root.suProvider ?: "none"})")
            if (options.transportMode == TransportMode.SHIZUKU) {
                appendLine("Shizuku: ${shizuku.state.name} (uid=${shizuku.uid ?: "none"}, v=${shizuku.binderVersion ?: "?"})")
            }
            appendLine("Loader:  ${loaders.activeLabel ?: "none"}")
            appendLine("Online:  ${updates.isOnline}")
            appendLine("Table:   ${dumps.table?.rows?.size ?: 0} rows (state=${dumps.hasStateTable})")
            appendLine("Core:    ${core?.caps?.version ?: "unknown"} (${core?.caps?.caps?.size ?: 0} caps)")
        }
        LogsSheet(
            usbLog = usbLog,
            engine = engine,
            diagSummary = diag,
            onClear = {
                app.engine.clearLog()
                app.broker.clearLog()
            },
            onNotify = ::notify,
            onDismiss = { showLogs = false },
        )
    }

    if (showOptions) {
        OptionsSheet(
            options = options,
            onUpdate = app.options::update,
            onReset = {
                app.options.resetDefaults()
                notify("Session options reset to defaults")
            },
            onDismiss = { showOptions = false },
            onRootSelected = {
                app.arm.cancel()
                app.root.probe(coreBinaryFile())
            },
            onShizukuSelected = {
                app.shizuku.refreshStatus()
                if (usb !is UsbState.NoDevice && usb !is UsbState.Opened) {
                    app.broker.rescan()
                }
            },
        )
    }

    if (showDiagnostics) {
        ExpertDiagnosticsSheet(
            root = root,
            shizuku = shizuku,
            usb = usb,
            options = options,
            core = core,
            loaders = loaders,
            engineRunning = engine.running,
            onProbeRoot = { app.root.probe(coreBinaryFile()) },
            onProbeShizuku = { app.shizuku.refreshStatus() },
            onRequestShizukuPermission = { app.shizuku.requestPermission() },
            onScanRootUsb = { app.root.scanUsb(coreBinaryFile()) },
            onRescanNoRootUsb = app.broker::userRescan,
            onProbeNandId = {
                runOrArm("Probe NAND ID") { l, _ ->
                    SessionArgs.nandIdProbe(l, options)
                }
            },
            onDiagKickPing = {
                runCatching { SessionArgs.diagKickPing(options) }
                    .onSuccess { runDirectCommand("Diag Kick -> BROM", it) }
                    .onFailure { app.engine.refused(it.message ?: "Refused") }
            },
            onReconnectStagePing = {
                runCatching { SessionArgs.reconnectStagePing(options) }
                    .onSuccess { runDirectCommand("Reconnect Stage Probe", it) }
                    .onFailure { app.engine.refused(it.message ?: "Refused") }
            },
            onDismiss = { showDiagnostics = false },
        )
    }

    if (showAppearanceStudio) {
        AppearanceStudioSheet(
            appearance = appearance,
            onUpdate = app::setAppearance,
            onReset = {
                app.resetAppearance()
                notify("Appearance reset to defaults")
            },
            onDismiss = { showAppearanceStudio = false },
        )
    }

    if (showCustomLoader) {
        CustomLoaderDialog(
            existing = loaders.custom,
            busy = loaders.busy,
            onSave = { label, f1, a1, f2, a2, st, sa, clearStub, onResult ->
                app.loaders.saveCustomLoader(label, f1, a1, f2, a2, st, sa, clearStub, onResult)
            },
            onClearCustom = app.loaders::clearCustomLoader,
            onDismiss = { showCustomLoader = false },
        )
    }

    if (showPacSheet) {
        PacSheet(
            runner = app.pac,
            exports = app.exports,
            onNotify = ::notify,
            onDismiss = { showPacSheet = false },
        )
    }

    if (showUnlockWizard) {
        UnlockWizardSheet(
            app = app,
            unlock = unlock,
            loaders = loaders,
            dumps = dumps,
            engine = engine,
            options = options,
            planBusy = planUi.busy,
            onRunReadOnly = ::runOrArm,
            onRunRawSingleFdl = ::runDirectCommand,
            onRequestPlan = { title, build -> requestPlan(title, null, build) },
            onDismiss = { showUnlockWizard = false },
        )
    }

    if (showFullTableSheet && dumps.table != null) {
        val canRunDump = !engine.running &&
            EngineGate.refusal(core?.caps, BuildConfig.GIT_SHA) == null &&
            loaders.hasActiveLoader
        PartitionTableSheet(
            table = dumps.table!!,
            tableSource = dumps.tableSource,
            selectedParts = selectedDumpParts,
            canRunSession = canRunDump,
            armPrefix = if (isRootMode || usb is UsbState.Opened) "" else "Arm: ",
            onToggleSelect = ::toggleDumpPart,
            onClearSelect = { selectedDumpParts = emptyList() },
            onDumpSelected = ::dumpSelectedParts,
            onProbeSize = { name ->
                runOrArm("part-size $name") { l, dir ->
                    SessionArgs.partSize(l, dir, name, options.ending, options)
                }
            },
            onDismiss = { showFullTableSheet = false },
        )
    }

    planUi.activePlan?.let { pending ->
        PlanDialog(
            pending = pending,
            usb = usb,
            engineRunning = engine.running,
            isRootMode = isRootMode,
            onApproveAndRun = { p ->
                app.plans.dismissPlan()
                if (!isRootMode && !app.broker.isLiveDeviceAttached()) {
                    runCatching {
                        app.arm.arm(
                            label = p.title,
                            commands = p.execCommands,
                            frpPart = p.frpPart,
                            expiresAtEpochSec = p.plan.expiresAt,
                        )
                    }
                        .onSuccess { notify("Phone left BROM — plan armed; hold boot key and plug OTG to flash") }
                        .onFailure { app.engine.refused(it.message ?: "could not arm") }
                } else {
                    startSession(p.execCommands, p.frpPart)
                }
            },
            onArmAndRun = { p ->
                app.plans.dismissPlan()
                runCatching {
                    app.arm.arm(
                        label = p.title,
                        commands = p.execCommands,
                        frpPart = p.frpPart,
                        expiresAtEpochSec = p.plan.expiresAt,
                    )
                }
                    .onSuccess { notify("Armed: ${p.title} — plug phone in BROM mode") }
                    .onFailure { app.engine.refused(it.message ?: "could not arm") }
            },
            onDismiss = app.plans::dismissPlan,
        )
    }

    SpdhostBackdrop {
        Scaffold(
            modifier = Modifier.modalBlurBackdrop(anyModalOpen),
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                GlassTopBar(
                    title = {
                        Text(
                            text = "spdhost",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            softWrap = false,
                        )
                    },
                    actions = {
                        UsbBadge(usb = usb, isRootMode = isRootMode, root = root)
                        TopBarIconPill(
                            icon = Icons.Rounded.Terminal,
                            contentDescription = "Logs",
                            dotColor = when {
                                engine.running -> sem.info
                                engine.refusal != null -> sem.danger
                                else -> null
                            },
                            dotPulsing = engine.running,
                            onClick = { showLogs = true },
                        )
                        TopBarIconPill(
                            icon = Icons.Rounded.Tune,
                            contentDescription = "Session Options",
                            onClick = { showOptions = true },
                        )
                    },
                )
            },
            bottomBar = {
                GlassFloatingNavBar(
                    items = AppTab.entries.map {
                        NavDockItem(
                            label = it.label,
                            badge = it == AppTab.SETTINGS && updates.hasAppUpdate,
                        )
                    },
                    selectedIndex = tab.ordinal,
                    onSelect = { idx -> tab = AppTab.entries[idx] },
                )
            },
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                // Automatic App Update Notifier Banner (hidden on Settings tab where Updates card lives)
                AnimatedVisibility(visible = updates.showAppUpdateBanner && tab != AppTab.SETTINGS) {
                    val rel = updates.latest
                    if (rel != null && rel.latestAppVersion != null) {
                        GlassBanner(
                            accent = sem.success,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.SystemUpdate,
                                    contentDescription = null,
                                    tint = sem.success,
                                    modifier = Modifier.size(19.dp),
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = "App v${rel.latestAppVersion} available",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "Release ${rel.tagName} on GitHub",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(onClick = { openExternalUrl(rel.htmlUrl) }) {
                                    Text("Get", fontWeight = FontWeight.SemiBold)
                                }
                                IconButton(
                                    onClick = { app.updates.dismissAppUpdate(rel.latestAppVersion) },
                                    modifier = Modifier.size(26.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "Dismiss update banner",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Cross-tab refusal/error banner (only on non-Device tabs; Device tab shows it in HeroHardwareCard)
                if (tab != AppTab.DEVICE && engine.refusal != null && engine.lastRc == null && !engine.running) {
                    GlassBanner(
                        accent = sem.danger,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Error,
                                contentDescription = null,
                                tint = sem.danger,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Refused: ${engine.refusal}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = app.engine::clearRefusal,
                                modifier = Modifier.size(26.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Dismiss error",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                // Armed BROM banner
                armed?.let { a ->
                    GlassBanner(
                        accent = sem.info,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            PulsingStatusDot(color = sem.info, pulsing = true, size = 8.dp)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Armed: ${a.label}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    "Hold boot key on powered-off phone and plug OTG",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = app.arm::cancel) { Text("Cancel") }
                        }
                    }
                }

                AnimatedContent(
                    targetState = tab,
                    transitionSpec = {
                        if (motion.isReduced) {
                            fadeIn(motion.tweenSpec(160)) togetherWith fadeOut(motion.tweenSpec(120))
                        } else {
                            (fadeIn(motion.tweenSpec(200)) + slideInVertically(motion.tweenSpec(220)) { it / 28 }) togetherWith
                                (fadeOut(motion.tweenSpec(150)) + slideOutVertically(motion.tweenSpec(150)) { -it / 36 })
                        }
                    },
                    modifier = Modifier.weight(1f),
                    label = "tabSwitch",
                ) { activeTab ->
                    when (activeTab) {
                        AppTab.DEVICE -> DeviceDumpTab(
                            app = app,
                            usb = usb,
                            root = root,
                            shizuku = shizuku,
                            core = core,
                            engine = engine,
                            lastSessionStopped = lastSessionStopped,
                            loaders = loaders,
                            dumps = dumps,
                            options = options,
                            updates = updates,
                            selectedParts = selectedDumpParts,
                            onTogglePart = ::toggleDumpPart,
                            onSelectedPartsChange = { selectedDumpParts = it },
                            onDumpSelected = ::dumpSelectedParts,
                            onOpenFullTable = { showFullTableSheet = true },
                            onRunOrArm = ::runOrArm,
                            onRunDirect = ::runDirectCommand,
                            onSelectTransport = ::selectTransport,
                            onProbeRoot = { app.root.probe(coreBinaryFile()) },
                            onProbeShizuku = { app.shizuku.refreshStatus() },
                            onRequestShizukuPermission = { app.shizuku.requestPermission() },
                            onScanRootUsb = { app.root.scanUsb(coreBinaryFile()) },
                            onOpenDiagnostics = { showDiagnostics = true },
                            onStop = {
                                lastSessionStopped = true
                                onStop()
                            },
                            onImport = onImport,
                            onOpenCustomLoader = { showCustomLoader = true },
                            onOpenOptions = { showOptions = true },
                            onNotify = ::notify,
                            modifier = Modifier.fillMaxSize(),
                        )
                        AppTab.FLASH -> FlashTab(
                            app = app,
                            dumps = dumps,
                            engine = engine,
                            usb = usb,
                            core = core,
                            loaders = loaders,
                            options = options,
                            planUi = planUi,
                            unlock = unlock,
                            onRunReadOnly = ::runOrArm,
                            onRequestPlan = ::requestPlan,
                            onOpenUnlockWizard = { showUnlockWizard = true },
                            onGoToDevice = { tab = AppTab.DEVICE },
                            onNotify = ::notify,
                            modifier = Modifier.fillMaxSize(),
                        )
                        AppTab.DUMPS -> DumpsTab(
                            app = app,
                            dumps = dumps,
                            engine = engine,
                            onOpenPac = { showPacSheet = true },
                            onGoToDevice = { tab = AppTab.DEVICE },
                            onFlashImage = { file, name ->
                                app.plans.stageLocalImage(file, name)
                                tab = AppTab.FLASH
                                notify("Staged $name on Flash tab")
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        AppTab.SETTINGS -> AboutScreen(
                            core = core,
                            updates = updates,
                            appearance = appearance,
                            rootStatus = root,
                            showChangelogOnStartup = !changelogNeverShow,
                            onOpenAppearanceStudio = { showAppearanceStudio = true },
                            onOpenDiagnostics = { showDiagnostics = true },
                            onShowChangelogOnStartupChange = { show -> app.setChangelogNeverShow(!show) },
                            onRetryCore = app::probeCore,
                            onCheckUpdates = app.updates::checkNow,
                            onReviewSafety = { showSafetyReview = true },
                            onOpenChangelog = { showChangelogManual = true },
                            onOpenUrl = ::openExternalUrl,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopBarIconPill(
    icon: ImageVector,
    contentDescription: String,
    dotColor: Color? = null,
    dotPulsing: Boolean = false,
    onClick: () -> Unit,
) {
    val exp = LocalExpressiveColors.current
    val uiStyle = LocalUiStyle.current
    Surface(
        shape = CircleShape,
        color = exp.surface,
        border = if (uiStyle == UiStyle.MINIMAL_OBSIDIAN) {
            BorderStroke(1.dp, exp.surfaceBorder)
        } else {
            null
        },
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp),
            )
            if (dotColor != null) {
                PulsingStatusDot(
                    color = dotColor,
                    pulsing = dotPulsing,
                    size = 6.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 3.dp, end = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun UsbBadge(
    usb: UsbState,
    isRootMode: Boolean = false,
    root: RootStatus = RootStatus(),
) {
    val sem = LocalSpdhostColors.current
    val exp = LocalExpressiveColors.current
    val uiStyle = LocalUiStyle.current
    val (label, dot, pulsing) = if (isRootMode) {
        when (root.state) {
            RootProbeState.AVAILABLE -> Triple("root ok", if (uiStyle == UiStyle.MINIMAL_OBSIDIAN) exp.emerald else sem.success, true)
            RootProbeState.PROBING -> Triple("root…", sem.info, true)
            RootProbeState.UNAVAILABLE -> Triple("no root", sem.warning, false)
            RootProbeState.UNKNOWN -> Triple<String, Color?, Boolean>("root", null, false)
        }
    } else {
        when (usb) {
            is UsbState.Opened -> Triple("usb ok", if (uiStyle == UiStyle.MINIMAL_OBSIDIAN) exp.emerald else sem.success, true)
            is UsbState.Multiple, is UsbState.Denied, is UsbState.OpenFailed -> Triple("usb err", sem.danger, false)
            is UsbState.PermissionRequested, is UsbState.Granted, is UsbState.Found -> Triple("usb…", sem.info, true)
            is UsbState.Unsupported, is UsbState.Detached -> Triple("usb !", sem.warning, false)
            UsbState.NoDevice -> Triple<String, Color?, Boolean>("no usb", null, false)
        }
    }
    val bg = when {
        dot != null -> dot.copy(alpha = 0.16f)
        else -> exp.surface
    }
    val border = when {
        uiStyle == UiStyle.MINIMAL_OBSIDIAN ->
            BorderStroke(1.dp, dot?.copy(alpha = 0.45f) ?: exp.surfaceBorder)
        dot != null -> BorderStroke(1.dp, dot.copy(alpha = 0.30f))
        else -> null
    }
    Surface(
        shape = CircleShape,
        color = bg,
        border = border,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (dot != null) {
                PulsingStatusDot(
                    color = dot,
                    pulsing = pulsing,
                    size = 6.dp,
                )
            }
            Text(
                text = label,
                color = dot ?: MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

private fun formatEta(sec: Long): String = when {
    sec < 60L -> "~${sec}s"
    sec < 3600L -> "~${sec / 60}m ${sec % 60}s"
    else -> "~${sec / 3600}h ${(sec % 3600) / 60}m"
}

private fun computeBromPipelineStage(
    usb: UsbState,
    isRootMode: Boolean,
    root: RootStatus,
    engine: EngineState,
    lastSessionStopped: Boolean,
): Pair<Int, Boolean> {
    val v = engine.view
    val stageStr = v.stage?.lowercase(Locale.US).orEmpty()
    val hasErr = (engine.refusal != null && engine.lastRc == null) ||
        (engine.lastRc != null && engine.lastRc != 0 && !lastSessionStopped) ||
        (!isRootMode && (usb is UsbState.Multiple || usb is UsbState.Denied || usb is UsbState.OpenFailed)) ||
        (isRootMode && root.state == RootProbeState.UNAVAILABLE)
    val stage = when {
        v.dumpResult != null || v.otherOp != null || v.files.isNotEmpty() || v.preflight != null ||
            v.progressState != null || stageStr.contains("ready") || stageStr.contains("exec") ||
            stageStr.contains("dump") || stageStr.contains("write") || stageStr.contains("part") -> 3
        stageStr.contains("fdl2") || stageStr.contains("2") -> 2
        stageStr.contains("fdl1") || stageStr.contains("fdl") || stageStr.contains("1") -> 1
        v.hello != null || engine.running -> 0
        else -> 0
    }
    return stage to hasErr
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceDumpTab(
    app: SpdhostApp,
    usb: UsbState,
    root: RootStatus,
    shizuku: ShizukuStatus,
    core: CoreProbe?,
    engine: EngineState,
    lastSessionStopped: Boolean,
    loaders: LoaderState,
    dumps: DumpState,
    options: SessionOptions,
    updates: UpdateState,
    selectedParts: List<String>,
    onTogglePart: (String) -> Unit,
    onSelectedPartsChange: (List<String>) -> Unit,
    onDumpSelected: () -> Unit,
    onOpenFullTable: () -> Unit,
    onRunOrArm: (String, (List<String>, String) -> List<String>) -> Unit,
    onRunDirect: (String, List<String>) -> Unit,
    onSelectTransport: (TransportMode) -> Unit,
    onProbeRoot: () -> Unit,
    onProbeShizuku: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onScanRootUsb: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onStop: () -> Unit,
    onImport: () -> Unit,
    onOpenCustomLoader: () -> Unit,
    onOpenOptions: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sem = LocalSpdhostColors.current
    val density = LocalUiDensity.current
    val isRootMode = options.transportMode == TransportMode.ROOT_DIRECT
    var showLoaderPicker by rememberSaveable { mutableStateOf(false) }

    val triggerDownloadOnline: () -> Unit = {
        val rel = updates.latest
        val sha = updates.remoteFdlSha256
        when {
            !updates.isOnline -> onNotify("Offline — use Offline ZIP (SAF) or connect to internet")
            rel != null && rel.fdlPackUrl != null && sha != null -> {
                app.loaders.importOnline(rel, sha)
                onNotify("Downloading online FDL pack (${rel.tagName})…")
            }
            else -> {
                app.updates.checkNow()
                onNotify("Checking latest GitHub Release for FDL pack…")
            }
        }
    }

    if (showLoaderPicker) {
        QuickLoaderPickerDialog(
            s = loaders,
            updates = updates,
            onPick = { pair ->
                app.loaders.pick(pair)
                showLoaderPicker = false
            },
            onSelectCustom = { useCustom ->
                app.loaders.selectCustom(useCustom)
                showLoaderPicker = false
            },
            onImport = {
                showLoaderPicker = false
                onImport()
            },
            onDownloadOnline = {
                showLoaderPicker = false
                triggerDownloadOnline()
            },
            onOpenCustom = {
                showLoaderPicker = false
                onOpenCustomLoader()
            },
            onDismiss = { showLoaderPicker = false },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(density.sectionGap),
    ) {
        // 3-way pill segmented transport bar: No-Root | Shizuku | Root USB
        GlassSegmentedControl(
            items = listOf("No-Root", "Shizuku", "Root USB"),
            selectedIndex = options.transportMode.ordinal,
            onSelect = { idx -> onSelectTransport(TransportMode.entries[idx]) },
        )

        // Compact inline Shizuku bridge status / Grant strip when Shizuku mode is selected
        if (options.transportMode == TransportMode.SHIZUKU) {
            ShizukuStatusStrip(
                shizuku = shizuku,
                engineRunning = engine.running,
                onRequestShizukuPermission = onRequestShizukuPermission,
                onProbeShizuku = onProbeShizuku,
            )
        }

        // Inline amber banner when Root USB is unavailable/denied (never silently reverts)
        if (isRootMode && root.state == RootProbeState.UNAVAILABLE) {
            GlassBanner(accent = sem.warning) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = root.error ?: "Root access was denied or su could not run libspdhost.so.",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val compactBanner = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
                        GlassButton(
                            onClick = onProbeRoot,
                            enabled = !engine.running,
                            accent = sem.warning,
                            contentPadding = compactBanner,
                        ) {
                            Text("Retry", fontWeight = FontWeight.SemiBold)
                        }
                        GlassOutlinedButton(
                            onClick = { onSelectTransport(TransportMode.NO_ROOT) },
                            enabled = !engine.running,
                            contentPadding = compactBanner,
                        ) {
                            Text("Switch to No-Root")
                        }
                    }
                }
            }
        }

        // Expressive olive/lime Hero OR Minimal Obsidian flat ring Hero
        HeroHardwareCard(
            usb = usb,
            root = root,
            broker = app.broker,
            engine = engine,
            dumps = dumps,
            lastSessionStopped = lastSessionStopped,
            core = core,
            options = options,
            onProbeRoot = onProbeRoot,
            onScanRootUsb = onScanRootUsb,
            onOpenDiagnostics = onOpenDiagnostics,
            onStop = onStop,
            onClearRefusal = app.engine::clearRefusal,
            onPrimaryAction = {
                val caps = core?.caps?.caps.orEmpty()
                if (loaders.hasActiveLoader && "ops-dump" in caps) {
                    onRunOrArm("Read partition table") { l, dir ->
                        SessionArgs.parts(l, dir, options.ending, options)
                    }
                } else {
                    onRunDirect("BootROM Hello (ping)", SessionArgs.hello(options))
                }
            },
        )

        // Clean single-row Active Loader Strip (tap left to open loader selector, tap core pill for details)
        ActiveLoaderStrip(
            loaders = loaders,
            core = core,
            options = options,
            onOpenLoaderPicker = { showLoaderPicker = true },
            onRetryCore = app::probeCore,
            onOpenOptions = onOpenOptions,
        )

        // Quick Actions (Asymmetric Expressive Bento OR 2x2 Minimal Obsidian grid)
        QuickActionsBentoGrid(
            core = core,
            engine = engine,
            loaders = loaders,
            dumps = dumps,
            options = options,
            onRunOrArm = onRunOrArm,
            onRunDirect = onRunDirect,
        )

        LoaderCard(
            s = loaders,
            updates = updates,
            onImport = onImport,
            onDownloadOnline = triggerDownloadOnline,
            onCheckOnline = app.updates::checkNow,
            onPick = app.loaders::pick,
            onOpenCustom = onOpenCustomLoader,
            onSelectCustom = app.loaders::selectCustom,
            onNotify = onNotify,
        )

        DumpCard(
            app = app,
            d = dumps,
            e = engine,
            usb = usb,
            core = core,
            loaders = loaders,
            options = options,
            selectedParts = selectedParts,
            onTogglePart = onTogglePart,
            onSelectedPartsChange = onSelectedPartsChange,
            onDumpSelected = onDumpSelected,
            onOpenFullTable = onOpenFullTable,
            onRunOrArm = onRunOrArm,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShizukuStatusStrip(
    shizuku: ShizukuStatus,
    engineRunning: Boolean,
    onRequestShizukuPermission: () -> Unit,
    onProbeShizuku: () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val compactBtn = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
    when (shizuku.state) {
        ShizukuState.READY -> {
            val uidLabel = when (val uid = shizuku.uid) {
                0 -> "uid 0"
                2000 -> "uid 2000"
                null -> "active"
                else -> "uid $uid"
            }
            GlassBanner(accent = sem.success) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GlassPill(accent = sem.success) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            PulsingStatusDot(color = sem.success, pulsing = false, size = 6.dp)
                            Text(
                                text = "Shizuku Ready · $uidLabel",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = sem.success,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(
                        text = "Zero-popup USB",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        ShizukuState.PERMISSION_REQUIRED -> {
            GlassBanner(accent = sem.info) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Shizuku is running — grant permission for zero-popup USB auto-grant.",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        GlassButton(
                            onClick = onRequestShizukuPermission,
                            enabled = !engineRunning,
                            accent = sem.info,
                            contentPadding = compactBtn,
                        ) {
                            Text("Grant Shizuku", fontWeight = FontWeight.SemiBold)
                        }
                        GlassOutlinedButton(
                            onClick = onProbeShizuku,
                            enabled = !engineRunning,
                            contentPadding = compactBtn,
                        ) {
                            Text("Recheck")
                        }
                    }
                }
            }
        }
        ShizukuState.STOPPED,
        ShizukuState.NOT_INSTALLED,
        ShizukuState.UNAVAILABLE,
        ShizukuState.UNKNOWN -> {
            val notice = when (shizuku.state) {
                ShizukuState.NOT_INSTALLED -> "Shizuku not installed — falls back to Android USB prompt"
                ShizukuState.UNAVAILABLE -> shizuku.error?.takeIf { it.isNotBlank() }
                    ?.let { "$it — falls back to Android USB prompt" }
                    ?: "Shizuku unavailable — falls back to Android USB prompt"
                else -> "Shizuku not running — falls back to Android USB prompt"
            }
            GlassBanner(accent = sem.warning) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    GlassOutlinedButton(
                        onClick = onProbeShizuku,
                        enabled = !engineRunning,
                        contentPadding = compactBtn,
                    ) {
                        Text("Recheck")
                    }
                }
            }
        }
    }
}

@Composable
private fun headline(s: UsbState): Pair<String, Color> {
    val sem = LocalSpdhostColors.current
    return when (s) {
        UsbState.NoDevice -> "Plug in 1782:4d00 or tap an action to arm." to MaterialTheme.colorScheme.onSurfaceVariant
        is UsbState.Multiple -> "Refused: ${s.devices.size} Spreadtrum (1782) devices attached. Unplug all but one." to sem.danger
        is UsbState.Unsupported -> "Spreadtrum device ${s.device.vidPid} is not in BROM mode (4d00). Not opened." to sem.warning
        is UsbState.Found -> "Device found — grant USB permission" to sem.info
        is UsbState.PermissionRequested -> "Permission requested — answer the dialog or retry Grant USB" to sem.info
        is UsbState.Granted -> "Permission granted — ready to open" to sem.success
        is UsbState.Denied -> "USB permission denied" to sem.danger
        is UsbState.Opened -> "Connected ${s.device.vidPid} (fd ${s.fd})" to sem.success
        is UsbState.OpenFailed -> "Open failed: ${s.reason}" to sem.danger
        is UsbState.Detached -> "USB device detached" to sem.warning
    }
}

/**
 * Hero Hardware Status Card:
 * - Expressive: olive/lime tonal container with subtle corner orb accent, display heading,
 *   live 4-stage [BromPipelineStepper], full-pill primary CTA, and compact Rescan/Diagnostics pills.
 * - Minimal Obsidian: flat hairline card with centered [MinimalStatusRing], bold heading,
 *   monospace subtitle, and clean inline Rescan/Diagnostics controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroHardwareCard(
    usb: UsbState,
    root: RootStatus,
    broker: UsbBroker,
    engine: EngineState,
    dumps: DumpState,
    lastSessionStopped: Boolean,
    core: CoreProbe?,
    options: SessionOptions,
    onProbeRoot: () -> Unit,
    onScanRootUsb: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onStop: () -> Unit,
    onClearRefusal: () -> Unit,
    onPrimaryAction: () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val exp = LocalExpressiveColors.current
    val uiStyle = LocalUiStyle.current
    val shapes = LocalGlassShapes.current
    var showDetails by rememberSaveable { mutableStateOf(false) }

    val isRootMode = options.transportMode == TransportMode.ROOT_DIRECT
    val activeSlot = engine.view.activeSlot ?: dumps.activeSlot
    val gate = EngineGate.refusal(core?.caps, BuildConfig.GIT_SHA)
    val rootBromDev = root.devices.firstOrNull { it.isBrom }
    val rootDiagDev = root.devices.firstOrNull { it.isDiag }
    val rootHighlightDev = rootBromDev ?: rootDiagDev

    val (usbText, _) = if (isRootMode) {
        when (root.state) {
            RootProbeState.AVAILABLE -> {
                val prov = root.suProvider ?: "su"
                val devHint = when {
                    rootBromDev != null -> "BROM ${rootBromDev.vidPid} ready"
                    rootDiagDev != null -> "Diag ${rootDiagDev.vidPid} detected"
                    root.lastScanMs > 0L -> "${root.devices.size} USB device(s) on bus"
                    else -> "direct /dev/bus/usb (--wait ${options.rootWaitSec}s)"
                }
                "$prov ready · $devHint" to sem.success
            }
            RootProbeState.PROBING -> "Probing su & SELinux core execution…" to sem.info
            RootProbeState.UNAVAILABLE -> (root.error ?: "Root access denied or su unavailable") to sem.warning
            RootProbeState.UNKNOWN -> "Root Direct USB selected — tap Probe Root" to MaterialTheme.colorScheme.onSurfaceVariant
        }
    } else {
        headline(usb)
    }

    val heroHeading = when {
        engine.stopping -> "Stopping…"
        engine.running -> "Running"
        isRootMode && root.state == RootProbeState.AVAILABLE -> "Root Ready"
        isRootMode && root.state == RootProbeState.PROBING -> "Probing Root"
        isRootMode && root.state == RootProbeState.UNAVAILABLE -> "Root Unavailable"
        isRootMode -> "Root Standby"
        usb is UsbState.Opened -> "Connected"
        usb is UsbState.Found || usb is UsbState.PermissionRequested || usb is UsbState.Granted -> "USB Detected"
        usb is UsbState.Multiple || usb is UsbState.Denied || usb is UsbState.OpenFailed -> "USB Error"
        else -> "Waiting for BROM"
    }

    val eyebrowTag = when {
        engine.stopping -> "stopping"
        engine.running -> "running"
        isRootMode -> when (root.state) {
            RootProbeState.AVAILABLE -> "root ready"
            RootProbeState.PROBING -> "probing root"
            RootProbeState.UNAVAILABLE -> "root denied"
            RootProbeState.UNKNOWN -> "root standby"
        }
        usb is UsbState.Opened -> "brom online"
        usb is UsbState.Multiple || usb is UsbState.Denied || usb is UsbState.OpenFailed -> "usb error"
        usb is UsbState.Found || usb is UsbState.PermissionRequested || usb is UsbState.Granted -> "usb handshake"
        usb is UsbState.Unsupported || usb is UsbState.Detached -> "usb warning"
        else -> "standby"
    }

    val okCount = engine.view.files.count { it.state == "ok" }
    val wasStopped = lastSessionStopped && engine.lastRc != 0
    val hasSessionSummary = engine.running || engine.stopping ||
        (engine.refusal != null && engine.lastRc == null) ||
        engine.lastRc != null || wasStopped || gate != null

    val sessionSummaryText = when {
        engine.stopping -> "Stopping session…"
        engine.running -> engine.view.notificationText()
        engine.refusal != null && engine.lastRc == null -> engine.refusal
        engine.lastRc != null || wasStopped -> UserMessages.sessionSummary(
            engine.lastRc,
            stopped = wasStopped,
            logTail = engine.log,
            okFiles = okCount,
        )
        gate != null -> "Core check failed: $gate"
        else -> null
    }

    val heroSubtitle = when {
        engine.running || engine.stopping -> engine.view.notificationText()
        !isRootMode && usb is UsbState.NoDevice ->
            if (uiStyle == UiStyle.MINIMAL_OBSIDIAN) {
                "plug 1782:4d00 or tap an action to arm"
            } else {
                "Plug in 1782:4d00 or tap an action to arm."
            }
        else -> usbText
    }

    val (pipelineStage, pipelineError) = computeBromPipelineStage(
        usb = usb,
        isRootMode = isRootMode,
        root = root,
        engine = engine,
        lastSessionStopped = lastSessionStopped,
    )

    val canRunPrimary = gate == null && !engine.stopping
    val primaryLabel: String
    val primaryAction: () -> Unit
    val primaryEnabled: Boolean
    val primaryIsStop = engine.running

    when {
        engine.running -> {
            primaryLabel = if (engine.stopping) "Stopping…" else "Stop"
            primaryAction = onStop
            primaryEnabled = !engine.stopping
        }
        !isRootMode && (usb is UsbState.Found || usb is UsbState.Denied || usb is UsbState.PermissionRequested) -> {
            primaryLabel = if (usb is UsbState.PermissionRequested) "Retry Grant USB" else "Grant USB"
            primaryAction = broker::requestPermission
            primaryEnabled = true
        }
        !isRootMode && (usb is UsbState.Granted || usb is UsbState.OpenFailed) -> {
            primaryLabel = "Open USB"
            primaryAction = broker::open
            primaryEnabled = true
        }
        isRootMode && root.state != RootProbeState.AVAILABLE -> {
            primaryLabel = if (root.state == RootProbeState.PROBING) "Probing…" else "Probe Root"
            primaryAction = onProbeRoot
            primaryEnabled = root.state != RootProbeState.PROBING
        }
        isRootMode || usb is UsbState.Opened -> {
            primaryLabel = "Run"
            primaryAction = onPrimaryAction
            primaryEnabled = canRunPrimary
        }
        else -> {
            primaryLabel = "Arm & wait"
            primaryAction = onPrimaryAction
            primaryEnabled = canRunPrimary
        }
    }

    val v = engine.view
    val fileTotal = v.preflight?.files
    val liveLines = buildList {
        v.hello?.let { add(it) }
        v.preflight?.let { add(it.text()) }
        v.files.takeLast(8).forEach { f ->
            add("%-10s %-14s %s".format(Locale.US, f.state, f.name, formatBytes(f.bytes)))
        }
        v.dumpResult?.let { add(it) }
        v.otherOp?.let { add("op: $it") }
    }

    if (uiStyle == UiStyle.EXPRESSIVE) {
        // ==================== EXPRESSIVE HERO CARD ====================
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = exp.hero,
            contentColor = exp.onHero,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                // Subtle corner orb accent matching Auto · Device.png & Expressive · Device.png
                Canvas(modifier = Modifier.matchParentSize()) {
                    val radius = size.minDimension * 0.42f
                    drawCircle(
                        color = exp.heroOrb,
                        radius = radius,
                        center = Offset(size.width - radius * 0.35f, radius * 0.25f),
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Eyebrow + live device / slot pills
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = eyebrowTag,
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            color = exp.onHero.copy(alpha = 0.84f),
                            maxLines = 1,
                            softWrap = false,
                        )
                        val vidPid = if (isRootMode) rootHighlightDev?.vidPid else usb.device?.vidPid
                        if (vidPid != null) {
                            Surface(
                                shape = CircleShape,
                                color = exp.heroSecondaryPill,
                            ) {
                                Text(
                                    text = vidPid,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = exp.onHeroSecondaryPill,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                        if (activeSlot != null) {
                            Surface(
                                shape = CircleShape,
                                color = exp.heroSecondaryPill,
                            ) {
                                Text(
                                    text = "slot ${activeSlot.uppercase(Locale.US)}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = exp.onHeroSecondaryPill,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                        if (fileTotal != null && fileTotal > 0) {
                            Surface(
                                shape = CircleShape,
                                color = exp.heroSecondaryPill,
                            ) {
                                Text(
                                    text = "${v.files.size}/$fileTotal files",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = exp.onHeroSecondaryPill,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }

                    // Bold display heading + concise subtitle
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = heroHeading,
                            style = MaterialTheme.typography.displaySmall,
                            color = exp.onHero,
                        )
                        Text(
                            text = heroSubtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = exp.onHero.copy(alpha = 0.86f),
                        )
                    }

                    // Live 4-stage BROM pipeline stepper (BROM -> FDL1 -> FDL2 -> READY)
                    BromPipelineStepper(
                        activeStage = pipelineStage,
                        isError = pipelineError,
                        activeColor = exp.heroPrimaryPill,
                        inactiveColor = exp.onHero.copy(alpha = 0.22f),
                        labelColor = exp.onHero,
                    )

                    // Live progress bar & throughput metrics when running
                    if (engine.running) {
                        val ps = v.progressState
                        val frac = ps?.fraction
                        val barMod = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(CircleShape)
                        if (frac != null) {
                            LinearProgressIndicator(
                                progress = { frac },
                                modifier = barMod,
                                color = exp.heroPrimaryPill,
                                trackColor = exp.onHero.copy(alpha = 0.22f),
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = barMod,
                                color = exp.heroPrimaryPill,
                                trackColor = exp.onHero.copy(alpha = 0.22f),
                            )
                        }
                        if (ps != null && (ps.speedMbps != null || ps.etaSec != null)) {
                            val metrics = buildList {
                                ps.speedMbps?.let { add(String.format(Locale.US, "%.1f MB/s", it)) }
                                ps.etaSec?.let { add("ETA ${formatEta(it)}") }
                            }.joinToString(" · ")
                            if (metrics.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${ps.op} ${ps.name}".trim(),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = exp.onHero.copy(alpha = 0.85f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.size(8.dp))
                                    Text(
                                        text = metrics,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = exp.onHero,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }

                    // Full-pill primary CTA (Arm & wait / Stop / Run / Grant USB / Open USB)
                    GlassButton(
                        onClick = primaryAction,
                        enabled = primaryEnabled,
                        accent = if (primaryIsStop) exp.crimson else exp.heroPrimaryPill,
                        contentColor = if (primaryIsStop) Color.White else exp.onHeroPrimaryPill,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (primaryIsStop) {
                            Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                        }
                        Text(
                            text = primaryLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    // Compact secondary pills row: Rescan / Scan USB + Diagnostics + contextual Close/Info
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val secPad = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        if (isRootMode) {
                            if (root.state == RootProbeState.AVAILABLE) {
                                GlassButton(
                                    onClick = onScanRootUsb,
                                    enabled = !root.scanningUsb && !engine.running,
                                    accent = exp.heroSecondaryPill,
                                    contentColor = exp.onHeroSecondaryPill,
                                    shape = CircleShape,
                                    contentPadding = secPad,
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.size(5.dp))
                                    Text(if (root.scanningUsb) "Scanning…" else "Scan USB", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        } else {
                            GlassButton(
                                onClick = broker::userRescan,
                                enabled = !engine.running,
                                accent = exp.heroSecondaryPill,
                                contentColor = exp.onHeroSecondaryPill,
                                shape = CircleShape,
                                contentPadding = secPad,
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.size(5.dp))
                                Text("Rescan", fontWeight = FontWeight.SemiBold)
                            }
                            if (usb is UsbState.Opened) {
                                GlassButton(
                                    onClick = broker::close,
                                    enabled = !engine.running,
                                    accent = exp.heroSecondaryPill,
                                    contentColor = exp.onHeroSecondaryPill,
                                    shape = CircleShape,
                                    contentPadding = secPad,
                                ) {
                                    Text("Close", fontWeight = FontWeight.SemiBold)
                                }
                            }
                            if (usb.device != null && usb !is UsbState.Multiple) {
                                GlassButton(
                                    onClick = { showDetails = !showDetails },
                                    accent = exp.heroSecondaryPill,
                                    contentColor = exp.onHeroSecondaryPill,
                                    shape = CircleShape,
                                    contentPadding = secPad,
                                ) {
                                    Icon(Icons.Rounded.Info, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.size(5.dp))
                                    Text(if (showDetails) "Hide info" else "Info", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        GlassButton(
                            onClick = onOpenDiagnostics,
                            accent = exp.heroSecondaryPill,
                            contentColor = exp.onHeroSecondaryPill,
                            shape = CircleShape,
                            contentPadding = secPad,
                        ) {
                            Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.size(5.dp))
                            Text("Diagnostics", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    // Post-session summary / refusal callout
                    if (hasSessionSummary && !engine.running && sessionSummaryText != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = sessionSummaryText,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = exp.onHero,
                                modifier = Modifier.weight(1f),
                            )
                            if (engine.refusal != null && engine.lastRc == null) {
                                IconButton(onClick = onClearRefusal, modifier = Modifier.size(24.dp)) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "Dismiss error",
                                        tint = exp.onHero,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }

                    if (!isRootMode) {
                        if (usb is UsbState.Multiple) {
                            usb.devices.forEach { DeviceDetails(it) }
                        } else {
                            GlassReveal(visible = showDetails) {
                                usb.device?.let { DeviceDetails(it) }
                            }
                        }
                    }

                    if (liveLines.isNotEmpty()) {
                        Mono(liveLines.joinToString("\n"))
                    }
                }
            }
        }
    } else {
        // ==================== MINIMAL OBSIDIAN HERO CARD ====================
        val ringActive = (isRootMode && root.state == RootProbeState.AVAILABLE) ||
            (!isRootMode && usb is UsbState.Opened)
        val ringBusy = engine.running ||
            (isRootMode && root.state == RootProbeState.PROBING) ||
            (!isRootMode && (usb is UsbState.PermissionRequested || usb is UsbState.Found || usb is UsbState.Granted))
        val ringAccent = when {
            pipelineError -> exp.crimson
            engine.running -> sem.info
            else -> exp.emerald
        }

        Surface(
            shape = shapes.card,
            color = exp.surface,
            contentColor = exp.onHero,
            border = BorderStroke(1.dp, if (pipelineError) exp.crimson.copy(alpha = 0.45f) else exp.surfaceBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                MinimalStatusRing(
                    active = ringActive,
                    busy = ringBusy,
                    accent = ringAccent,
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = heroHeading,
                        style = MaterialTheme.typography.headlineSmall,
                        color = exp.onHero,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = heroSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }

                // Active USB / slot metadata badges when present
                val vidPid = if (isRootMode) rootHighlightDev?.vidPid else usb.device?.vidPid
                if (vidPid != null || activeSlot != null || (fileTotal != null && fileTotal > 0)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (vidPid != null) {
                            GlassPill(accent = exp.emerald) {
                                Text(
                                    text = vidPid,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                        if (activeSlot != null) {
                            GlassPill(accent = exp.emerald) {
                                Text(
                                    text = "slot ${activeSlot.uppercase(Locale.US)}",
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                        if (fileTotal != null && fileTotal > 0) {
                            GlassPill(accent = sem.info) {
                                Text(
                                    text = "${v.files.size}/$fileTotal files",
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }

                // Inline controls (contextual primary when needed + clean Rescan & Diagnostics)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val compactPad = PaddingValues(horizontal = 13.dp, vertical = 7.dp)
                    val needsExplicitPrimary = engine.running ||
                        (!isRootMode && (usb is UsbState.Found || usb is UsbState.Denied ||
                            usb is UsbState.PermissionRequested || usb is UsbState.Granted || usb is UsbState.OpenFailed)) ||
                        (isRootMode && root.state != RootProbeState.AVAILABLE)

                    if (needsExplicitPrimary) {
                        GlassButton(
                            onClick = primaryAction,
                            enabled = primaryEnabled,
                            accent = if (primaryIsStop) exp.crimson else exp.heroPrimaryPill,
                            contentColor = if (primaryIsStop) Color.White else exp.onHeroPrimaryPill,
                            contentPadding = compactPad,
                        ) {
                            if (primaryIsStop) {
                                Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.size(4.dp))
                            }
                            Text(primaryLabel, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    if (isRootMode) {
                        if (root.state == RootProbeState.AVAILABLE) {
                            GlassOutlinedButton(
                                onClick = onScanRootUsb,
                                enabled = !root.scanningUsb && !engine.running,
                                contentPadding = compactPad,
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.size(4.dp))
                                Text(if (root.scanningUsb) "Scanning…" else "Scan USB")
                            }
                        }
                    } else {
                        GlassOutlinedButton(
                            onClick = broker::userRescan,
                            enabled = !engine.running,
                            contentPadding = compactPad,
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.size(4.dp))
                            Text("Rescan")
                        }
                        if (usb is UsbState.Opened) {
                            GlassOutlinedButton(
                                onClick = broker::close,
                                enabled = !engine.running,
                                contentPadding = compactPad,
                            ) { Text("Close") }
                        }
                        if (usb.device != null && usb !is UsbState.Multiple) {
                            GlassOutlinedButton(
                                onClick = { showDetails = !showDetails },
                                contentPadding = compactPad,
                            ) {
                                Text(if (showDetails) "Hide info" else "Info")
                            }
                        }
                    }

                    GlassOutlinedButton(
                        onClick = onOpenDiagnostics,
                        contentPadding = compactPad,
                    ) {
                        Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Diagnostics")
                    }
                }

                // Live progress bar & throughput metrics
                if (engine.running) {
                    val ps = v.progressState
                    val frac = ps?.fraction
                    val barMod = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                    if (frac != null) {
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = barMod,
                            color = exp.emerald,
                            trackColor = exp.surfaceBorder,
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = barMod,
                            color = exp.emerald,
                            trackColor = exp.surfaceBorder,
                        )
                    }
                    if (ps != null && (ps.speedMbps != null || ps.etaSec != null)) {
                        val metrics = buildList {
                            ps.speedMbps?.let { add(String.format(Locale.US, "%.1f MB/s", it)) }
                            ps.etaSec?.let { add("ETA ${formatEta(it)}") }
                        }.joinToString(" · ")
                        if (metrics.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "${ps.op} ${ps.name}".trim(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.size(8.dp))
                                Text(
                                    text = metrics,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    color = exp.emerald,
                                )
                            }
                        }
                    }
                }

                // Session summary / refusal row
                if (hasSessionSummary && !engine.running && sessionSummaryText != null) {
                    val summaryColor = when {
                        wasStopped -> sem.warning
                        engine.refusal != null && engine.lastRc == null -> sem.danger
                        engine.lastRc == 0 -> exp.emerald
                        engine.lastRc != null || gate != null -> sem.danger
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = sessionSummaryText,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = summaryColor,
                            modifier = Modifier.weight(1f),
                        )
                        if (engine.refusal != null && engine.lastRc == null) {
                            IconButton(onClick = onClearRefusal, modifier = Modifier.size(24.dp)) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Dismiss error",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                if (!isRootMode) {
                    if (usb is UsbState.Multiple) {
                        usb.devices.forEach { DeviceDetails(it) }
                    } else {
                        GlassReveal(visible = showDetails) {
                            usb.device?.let { DeviceDetails(it) }
                        }
                    }
                }

                if (liveLines.isNotEmpty()) {
                    Mono(liveLines.joinToString("\n"))
                }
            }
        }
    }
}

/**
 * Single-row Active Loader Strip (`ACTIVE LOADER` / `<soc> · <variant>` + monospace `core <ver>` pill).
 * Tapping the loader opens the loader selector; tapping the core pill toggles CoreDetails.
 */
@Composable
private fun ActiveLoaderStrip(
    loaders: LoaderState,
    core: CoreProbe?,
    options: SessionOptions,
    onOpenLoaderPicker: () -> Unit,
    onRetryCore: () -> Unit,
    onOpenOptions: () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val exp = LocalExpressiveColors.current
    val uiStyle = LocalUiStyle.current
    val shapes = LocalGlassShapes.current
    var showCoreDetails by rememberSaveable { mutableStateOf(false) }

    val gate = EngineGate.refusal(core?.caps, BuildConfig.GIT_SHA)
    val customLoader = loaders.custom
    val selectedPair = loaders.selected
    val loaderLabel = when {
        loaders.useCustom && customLoader != null -> "custom · ${customLoader.label}"
        selectedPair != null -> "${selectedPair.soc} · ${selectedPair.model}"
        else -> "Select loader…"
    }
    val coreVersion = core?.caps?.version
    val coreLabel = when {
        gate != null -> "core err"
        coreVersion != null -> "core $coreVersion"
        core == null -> "core …"
        else -> "core ?"
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            shape = if (uiStyle == UiStyle.EXPRESSIVE) RoundedCornerShape(22.dp) else shapes.bento,
            color = exp.surface,
            border = if (uiStyle == UiStyle.MINIMAL_OBSIDIAN) {
                BorderStroke(1.dp, exp.surfaceBorder)
            } else {
                null
            },
            modifier = Modifier
                .fillMaxWidth()
                .clip(if (uiStyle == UiStyle.EXPRESSIVE) RoundedCornerShape(22.dp) else shapes.bento)
                .clickable(role = Role.Button, onClick = onOpenLoaderPicker),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = if (uiStyle == UiStyle.MINIMAL_OBSIDIAN) "ACTIVE LOADER" else "active loader",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = if (uiStyle == UiStyle.MINIMAL_OBSIDIAN) 0.9.sp else 0.2.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = loaderLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (loaders.hasActiveLoader) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.size(10.dp))

                if (uiStyle == UiStyle.EXPRESSIVE) {
                    val pillBg = if (gate != null) exp.dangerHero else exp.hero
                    val pillFg = if (gate != null) exp.onDangerHero else exp.onHero
                    Surface(
                        shape = CircleShape,
                        color = pillBg,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { showCoreDetails = !showCoreDetails },
                    ) {
                        Text(
                            text = coreLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = pillFg,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                } else {
                    Text(
                        text = coreLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = if (gate != null) exp.crimson else exp.emerald,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { showCoreDetails = !showCoreDetails }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }
        }

        GlassReveal(visible = showCoreDetails && core != null) {
            GlassCard {
                core?.let { CoreDetails(it, onRetry = onRetryCore) }
            }
        }

        options.activeOverridesSummary()?.let { summary ->
            GlassBanner(accent = sem.warning, onClick = onOpenOptions) {
                Text(
                    "Overrides: $summary (tap to edit)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickLoaderPickerDialog(
    s: LoaderState,
    updates: UpdateState,
    onPick: (LoaderPair) -> Unit,
    onSelectCustom: (Boolean) -> Unit,
    onImport: () -> Unit,
    onDownloadOnline: () -> Unit,
    onOpenCustom: () -> Unit,
    onDismiss: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    var socFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var modelQuery by rememberSaveable { mutableStateOf("") }
    val ix = s.index

    GlassModalDialog(onDismissRequest = onDismiss) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Select Loader",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            TextButton(onClick = onDismiss) { Text("Close") }
        }

        if (s.custom != null && ix != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GlassChip(
                    selected = !s.useCustom,
                    onClick = { onSelectCustom(false) },
                    label = if (s.packSource == PackSource.ONLINE_RELEASE) "Online pack" else "Pinned pack",
                )
                GlassChip(
                    selected = s.useCustom,
                    onClick = { onSelectCustom(true) },
                    label = "Custom (${s.custom.label})",
                )
            }
        }

        if (ix == null) {
            Text(
                text = "No FDL pack installed yet. Download the verified online pack, import an offline ZIP, or configure Custom (BYO) loaders.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (updates.isOnline) {
                    GlassButton(onClick = onDownloadOnline, modifier = Modifier.fillMaxWidth()) {
                        Text("Download Online FDL Pack", fontWeight = FontWeight.SemiBold)
                    }
                }
                GlassOutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                    Text("Import Offline ZIP (SAF)")
                }
                GlassOutlinedButton(onClick = onOpenCustom, modifier = Modifier.fillMaxWidth()) {
                    Text("Custom Loaders (BYO)")
                }
            }
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GlassChip(
                    selected = socFilter == null,
                    onClick = { socFilter = null },
                    label = "All (${ix.pairs.size})",
                )
                ix.socs.keys.forEach { soc ->
                    val count = ix.pairs.count { it.soc == soc }
                    GlassChip(
                        selected = socFilter == soc,
                        onClick = { socFilter = if (socFilter == soc) null else soc },
                        label = "$soc ($count)",
                    )
                }
            }

            GlassTextField(
                value = modelQuery,
                onValueChange = { modelQuery = it },
                label = "Search brand or model",
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Search,
                ),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = if (modelQuery.isNotEmpty()) {
                    { TextButton(onClick = { modelQuery = "" }) { Text("Clear") } }
                } else null,
            )

            val filtered = ix.pairs.filter { p ->
                (socFilter == null || p.soc == socFilter) &&
                    (modelQuery.isBlank() || p.id.contains(modelQuery, ignoreCase = true))
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (filtered.isEmpty()) {
                    Text(
                        text = "No matching models. Use Custom (BYO) for unlisted chips.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    filtered.forEach { p ->
                        val sel = !s.useCustom && s.selected == p
                        val label = (if (sel) "✓ " else "") + "${p.soc} · ${p.model}"
                        if (sel) {
                            GlassButton(
                                onClick = { onPick(p) },
                                enabled = !s.busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(label, fontWeight = FontWeight.SemiBold) }
                        } else {
                            GlassOutlinedButton(
                                onClick = { onPick(p) },
                                enabled = !s.busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(label) }
                        }
                    }
                }
            }

            GlassOutlinedButton(onClick = onOpenCustom, modifier = Modifier.fillMaxWidth()) {
                Text(if (s.custom != null) "Edit Custom (BYO)" else "Custom Loaders (BYO)")
            }
        }
    }
}

/**
 * Quick Actions:
 * - Expressive: Asymmetric Bento (tall left `Read table` + stacked right `BootROM ping` & `Smoke test`
 *   + full-width bottom pill `Chip UID` with trailing `read only`).
 * - Minimal Obsidian: Crisp 2x2 flat text-only card grid matching `Device.png`.
 */
@Composable
private fun QuickActionsBentoGrid(
    core: CoreProbe?,
    engine: EngineState,
    loaders: LoaderState,
    dumps: DumpState,
    options: SessionOptions,
    onRunOrArm: (String, (List<String>, String) -> List<String>) -> Unit,
    onRunDirect: (String, List<String>) -> Unit,
) {
    val exp = LocalExpressiveColors.current
    val uiStyle = LocalUiStyle.current
    val gate = EngineGate.refusal(core?.caps, BuildConfig.GIT_SHA)
    val caps = core?.caps?.caps.orEmpty()
    val canTrigger = !engine.running && gate == null
    val canWithLoader = canTrigger && loaders.hasActiveLoader
    val canReadTable = canWithLoader && "ops-dump" in caps

    val onReadTable: () -> Unit = {
        onRunOrArm("Read partition table") { l, dir ->
            SessionArgs.parts(l, dir, options.ending, options)
        }
    }
    val onBootRomPing: () -> Unit = {
        val cmds = SessionArgs.hello(options)
        onRunDirect("BootROM Hello (ping)", cmds)
    }
    val onSmokeTest: () -> Unit = {
        onRunOrArm("Smoke Test (parts + chip-uid)") { l, dir ->
            SessionArgs.smokeTest(l, dir, options.ending, options)
        }
    }
    val onChipUid: () -> Unit = {
        onRunOrArm("Read Chip UID") { l, _ ->
            SessionArgs.chipUid(l, options.ending, options)
        }
    }

    if (uiStyle == UiStyle.EXPRESSIVE) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BentoActionCard(
                    title = "Read\ntable",
                    containerColor = exp.bentoRead,
                    contentColor = exp.onBentoRead,
                    icon = Icons.Rounded.TableRows,
                    trailingTag = dumps.table?.let { "${it.rows.size}" },
                    tall = true,
                    enabled = canReadTable,
                    onClick = onReadTable,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BentoActionCard(
                        title = "BootROM ping",
                        containerColor = exp.bentoPing,
                        contentColor = exp.onBentoPing,
                        tall = false,
                        enabled = canTrigger,
                        onClick = onBootRomPing,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    BentoActionCard(
                        title = "Smoke test",
                        containerColor = exp.bentoSmoke,
                        contentColor = exp.onBentoSmoke,
                        tall = false,
                        enabled = canWithLoader,
                        onClick = onSmokeTest,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }

            BentoActionCard(
                title = "Chip UID",
                containerColor = exp.bentoUid,
                contentColor = exp.onBentoUid,
                trailingTag = "read only",
                tall = false,
                enabled = canWithLoader,
                onClick = onChipUid,
            )
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassSectionLabel("Quick actions", modifier = Modifier.padding(start = 2.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BentoActionCard(
                    title = "Read table",
                    subtitle = dumps.table?.let { "${it.rows.size} partitions" } ?: "partition list",
                    containerColor = exp.surface,
                    contentColor = exp.onHero,
                    enabled = canReadTable,
                    onClick = onReadTable,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                BentoActionCard(
                    title = "BootROM ping",
                    subtitle = "hello",
                    containerColor = exp.surface,
                    contentColor = exp.onHero,
                    enabled = canTrigger,
                    onClick = onBootRomPing,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BentoActionCard(
                    title = "Smoke test",
                    subtitle = "parts + uid",
                    containerColor = exp.surface,
                    contentColor = exp.onHero,
                    enabled = canWithLoader,
                    onClick = onSmokeTest,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                BentoActionCard(
                    title = "Chip UID",
                    subtitle = "read only",
                    containerColor = exp.surface,
                    contentColor = exp.onHero,
                    enabled = canWithLoader,
                    onClick = onChipUid,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LoaderCard(
    s: LoaderState,
    updates: UpdateState,
    onImport: () -> Unit,
    onDownloadOnline: () -> Unit,
    onCheckOnline: () -> Unit,
    onPick: (LoaderPair) -> Unit,
    onOpenCustom: () -> Unit,
    onSelectCustom: (Boolean) -> Unit,
    onNotify: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val focusManager = LocalFocusManager.current
    val sem = LocalSpdhostColors.current
    var showPackInfo by rememberSaveable { mutableStateOf(false) }
    var showModels by rememberSaveable { mutableStateOf(s.selected == null) }
    var socFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var modelQuery by rememberSaveable { mutableStateOf("") }

    // Auto-open the picker once a pack is loaded and no model is selected yet; still toggleable!
    LaunchedEffect(s.index != null) {
        if (s.index != null && s.selected == null) showModels = true
    }

    val hasOnlineUpdate = updates.hasFdlUpdateFor(s.installedPackSha256)
    val packBadge = when {
        s.useCustom && s.custom != null -> "Custom BYO"
        s.packSource == PackSource.ONLINE_RELEASE -> "Online · ${s.installedReleaseTag ?: "latest"}"
        s.index != null -> "Offline pinned"
        else -> null
    }

    Section(
        title = "Loaders",
        icon = Icons.Rounded.CloudDownload,
        badge = packBadge,
    ) {
        // Show only actionable status (custom warning, error, or empty prompt — active verified model is already in HeroHardwareCard)
        if (s.useCustom && s.custom != null) {
            GlassBanner(accent = sem.warning) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Warning, contentDescription = null, tint = sem.warning, modifier = Modifier.size(18.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Custom (unverified): ${s.custom.label}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "FDL1 ${s.custom.fdl1Addr} · FDL2 ${s.custom.fdl2Addr}" +
                                (s.custom.stubAddr?.let { " · stub $it" } ?: " · no stub"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else if (s.selected == null) {
            s.message?.let {
                Text(
                    it,
                    color = if (s.error) sem.danger else MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        if (s.busy) {
            val prog = s.downloadProgress
            val barMod = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
            if (prog != null && prog > 0f) {
                LinearProgressIndicator(progress = { prog }, modifier = barMod)
            } else {
                LinearProgressIndicator(modifier = barMod)
            }
            s.message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (s.error && (s.selected != null || s.useCustom)) {
            s.message?.let { Text(it, color = sem.danger, style = MaterialTheme.typography.bodySmall) }
        }

        // Online FDL update callout
        GlassReveal(visible = updates.isOnline && hasOnlineUpdate && !s.busy) {
            val rel = updates.latest
            if (rel != null) {
                GlassBanner(accent = sem.info) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = sem.info, modifier = Modifier.size(18.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = if (s.index == null) "Online FDL pack ready (${rel.tagName})"
                                else "FDL update available (${rel.tagName})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "HTTPS + SHA256SUMS verified",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onDownloadOnline) {
                            Text("Update", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Primary actions: Online FDL Update, Offline SAF Zip Import, or Custom Loaders (BYO)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (updates.isOnline) {
                GlassButton(onClick = onDownloadOnline, enabled = !s.busy && !updates.checking) {
                    Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(
                        when {
                            updates.checking -> "Checking…"
                            s.index == null -> "Download Online"
                            hasOnlineUpdate -> "Update Online (${updates.latest?.tagName ?: "new"})"
                            else -> "Re-sync Online"
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            GlassOutlinedButton(onClick = onImport, enabled = !s.busy) {
                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("Offline ZIP (SAF)")
            }
            GlassOutlinedButton(onClick = onOpenCustom, enabled = !s.busy) {
                Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text(if (s.custom != null) "Edit Custom" else "Custom (BYO)")
            }
        }

        // Quick switch between Installed Pack & Custom when both exist
        if (s.custom != null && s.index != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GlassChip(
                    selected = !s.useCustom,
                    onClick = { onSelectCustom(false) },
                    label = if (s.packSource == PackSource.ONLINE_RELEASE) "Online pack" else "Pinned pack",
                )
                GlassChip(
                    selected = s.useCustom,
                    onClick = { onSelectCustom(true) },
                    label = "Custom (${s.custom.label})",
                )
            }
        }

        // Expandable SHA / Release URL
        val detailsOpen = showPackInfo || s.index == null
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (s.index != null) {
                    "${UserMessages.plural(s.index.socs.size, "SoC")} · ${UserMessages.plural(s.index.pairs.size, "model")}"
                } else if (updates.isOnline) {
                    "Download online above or import fdl-pack zip offline"
                } else {
                    "Offline — import fdl-pack zip via SAF"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Row {
                if (updates.isOnline && !updates.checking && !s.busy) {
                    TextButton(onClick = onCheckOnline) { Text("Check") }
                }
                if (s.index != null) {
                    TextButton(onClick = { showPackInfo = !showPackInfo }) {
                        Icon(
                            if (showPackInfo) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(if (showPackInfo) "Hide SHA" else "Pack SHA")
                    }
                }
            }
        }
        GlassReveal(visible = detailsOpen) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val activeSha = s.installedPackSha256 ?: LoaderPin.PACK_SHA256
                Mono(
                    buildString {
                        appendLine("pack   $activeSha")
                        append("pinned ${LoaderPin.PACK_SHA256.take(16)}…  index ${LoaderPin.INDEX_SHA256.take(16)}…")
                        updates.remoteFdlSha256?.let { append("\nremote ${it.take(16)}… (${updates.latest?.tagName ?: "?"})") }
                    }
                )
                TextButton(onClick = {
                    copyToClipboard(ctx, "fdl-pack SHA-256", activeSha)
                    onNotify("fdl-pack SHA-256 copied")
                }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Copy pack SHA-256")
                }
            }
        }

        // Pack model picker with working Hide/Choose toggle even when s.selected == null
        val ix = s.index
        if (ix != null && !s.useCustom) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    if (s.selected != null) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = sem.success,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        s.selected?.let { "${it.soc} · ${it.model}" }
                            ?: "Select a model (${ix.pairs.size} available)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(onClick = { showModels = !showModels }) {
                    Text(
                        when {
                            showModels -> "Hide"
                            s.selected == null -> "Choose"
                            else -> "Change"
                        }
                    )
                }
            }
            GlassReveal(visible = showModels) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlassChip(
                            selected = socFilter == null,
                            onClick = { socFilter = null },
                            label = "All (${ix.pairs.size})",
                        )
                        ix.socs.keys.forEach { soc ->
                            val count = ix.pairs.count { it.soc == soc }
                            GlassChip(
                                selected = socFilter == soc,
                                onClick = { socFilter = if (socFilter == soc) null else soc },
                                label = "$soc ($count)",
                            )
                        }
                    }
                    GlassTextField(
                        value = modelQuery,
                        onValueChange = { modelQuery = it },
                        label = "Search brand or model",
                        keyboardOptions = KeyboardOptions(
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Search,
                        ),
                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        trailingIcon = if (modelQuery.isNotEmpty()) {
                            { TextButton(onClick = { modelQuery = "" }) { Text("Clear") } }
                        } else null,
                    )
                    val filteredPairs = ix.pairs.filter { p ->
                        (socFilter == null || p.soc == socFilter) &&
                            (modelQuery.isBlank() || p.id.contains(modelQuery, ignoreCase = true))
                    }
                    if (filteredPairs.isEmpty()) {
                        Text(
                            "No matching models in pack. Try Custom (BYO) for unlisted chips.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        filteredPairs.forEach { p ->
                            val sel = s.selected == p
                            val label = (if (sel) "✓ " else "") + "${p.soc} · ${p.model}"
                            if (sel) {
                                GlassButton(
                                    onClick = { onPick(p); showModels = false },
                                    enabled = !s.busy,
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(label, fontWeight = FontWeight.SemiBold) }
                            } else {
                                GlassOutlinedButton(
                                    onClick = { onPick(p); showModels = false },
                                    enabled = !s.busy,
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(label) }
                            }
                        }
                    }
                }
            }
        }
        s.lastCheck?.let { v ->
            if (!v.ok) Mono("REFUSED:\n" + v.reasons.joinToString("\n"))
        }
    }
}

/** Segmented Backup Hub: Presets / Individual / Table. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DumpCard(
    app: SpdhostApp,
    d: DumpState,
    e: EngineState,
    usb: UsbState,
    core: CoreProbe?,
    loaders: LoaderState,
    options: SessionOptions,
    selectedParts: List<String>,
    onTogglePart: (String) -> Unit,
    onSelectedPartsChange: (List<String>) -> Unit,
    onDumpSelected: () -> Unit,
    onOpenFullTable: () -> Unit,
    onRunOrArm: (String, (List<String>, String) -> List<String>) -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val exp = LocalExpressiveColors.current
    val uiStyle = LocalUiStyle.current
    val shapes = LocalGlassShapes.current
    val motion = LocalMotionConfig.current
    val focusManager = LocalFocusManager.current
    val ending = options.ending
    val isRootMode = options.transportMode == TransportMode.ROOT_DIRECT
    val isOpen = isRootMode || usb is UsbState.Opened
    val prefix = if (isOpen) "" else "Arm: "

    var hubTab by rememberSaveable { mutableIntStateOf(0) }
    var partFilter by rememberSaveable { mutableStateOf("") }
    var manualPartInput by rememberSaveable { mutableStateOf("") }
    var showJson by rememberSaveable { mutableStateOf(false) }

    val caps = core?.caps?.caps.orEmpty()
    val gate = EngineGate.refusal(core?.caps, BuildConfig.GIT_SHA)
    val why = when {
        e.running -> "A session is running"
        gate != null -> "Core check failed: $gate"
        !loaders.hasActiveLoader -> "Pick a model or configure Custom Loaders above first"
        "ops-dump" !in caps -> "This core lacks ops-dump support"
        else -> null
    }

    val table = d.table
    LaunchedEffect(table) {
        val valid = (table?.names.orEmpty()) + "splloader"
        val filtered = selectedParts.filter { it in valid }
        if (filtered != selectedParts) onSelectedPartsChange(filtered)
    }

    Section(
        title = "Backup Hub",
        icon = Icons.Rounded.Save,
        badge = table?.let { UserMessages.plural(it.rows.size, "part") },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Folder: ${d.dir?.name ?: "(created on first run)"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { app.dumps.newFolder() }, enabled = !e.running) {
                Text("New folder")
            }
        }

        why?.let {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }

        GlassSegmentedControl(
            items = listOf("Presets", "Individual", "Table"),
            selectedIndex = hubTab,
            onSelect = { hubTab = it },
        )

        AnimatedContent(
            targetState = hubTab,
            transitionSpec = {
                fadeIn(motion.tweenSpec(180)) togetherWith fadeOut(motion.tweenSpec(130))
            },
            label = "backupHubTab",
        ) { activeHub ->
            when (activeHub) {
                0 -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Narrow-screen safe After dump selector
                    GlassSectionLabel("After dump")
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SessionArgs.Ending.entries.filterNot { it.writeOnly }.forEach { en ->
                            GlassChip(
                                selected = en == ending,
                                onClick = { app.options.update { it.copy(ending = en) } },
                                label = en.label,
                            )
                        }
                    }

                    // Highlighted full-width All Lite hero card
                    val heroBg = if (uiStyle == UiStyle.EXPRESSIVE) exp.hero else exp.surface
                    val heroFg = exp.onHero
                    val heroBorder = if (uiStyle == UiStyle.MINIMAL_OBSIDIAN) {
                        BorderStroke(1.dp, exp.emerald.copy(alpha = 0.45f))
                    } else {
                        null
                    }
                    Surface(
                        color = heroBg,
                        contentColor = heroFg,
                        shape = shapes.inner,
                        border = heroBorder,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                GlassIconTile(
                                    icon = HERO_DUMP_PRESET.icon,
                                    accent = if (uiStyle == UiStyle.EXPRESSIVE) exp.heroPrimaryPill else exp.emerald,
                                    size = 40.dp,
                                    iconSize = 20.dp,
                                )
                                Column(Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = HERO_DUMP_PRESET.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = heroFg,
                                        )
                                        Surface(
                                            shape = CircleShape,
                                            color = if (uiStyle == UiStyle.EXPRESSIVE) exp.heroSecondaryPill else exp.navActivePill,
                                        ) {
                                            Text(
                                                text = "Recommended",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (uiStyle == UiStyle.EXPRESSIVE) exp.onHeroSecondaryPill else exp.navActiveText,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        text = HERO_DUMP_PRESET.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = heroFg.copy(alpha = 0.78f),
                                    )
                                }
                            }
                            GlassButton(
                                onClick = {
                                    onRunOrArm(HERO_DUMP_PRESET.armLabel) { l, dir ->
                                        SessionArgs.dump(l, dir, HERO_DUMP_PRESET.preset, ending, options)
                                    }
                                },
                                enabled = why == null,
                                accent = exp.heroPrimaryPill,
                                contentColor = exp.onHeroPrimaryPill,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("${prefix}Dump All Lite", fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    // 2-column Bento grid with equal row height
                    val tileAccents = listOf(
                        sem.info,
                        sem.warning,
                        sem.success,
                        MaterialTheme.colorScheme.tertiary,
                    )
                    GRID_DUMP_PRESETS.chunked(2).forEachIndexed { rowIdx, pair ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            pair.forEachIndexed { colIdx, p ->
                                BentoActionTile(
                                    title = p.title,
                                    subtitle = if (isOpen) p.subtitle else "Arm: ${p.subtitle}",
                                    icon = p.icon,
                                    accent = tileAccents[rowIdx * 2 + colIdx],
                                    enabled = why == null,
                                    badge = if (isOpen) null else "Arm",
                                    onClick = {
                                        onRunOrArm(p.armLabel) { l, dir ->
                                            SessionArgs.dump(l, dir, p.preset, ending, options)
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                )
                            }
                        }
                    }
                }

                1 -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Type up to ${EngineArgv.MAX_DUMP_PRESETS} partition names (space or comma separated), or pick from the Table tab.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val typedNames = manualPartInput
                        .split(Regex("""[\s,]+"""))
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                    val invalidTyped = typedNames.filter { !EngineArgv.partNameOk(it) }
                    val overCap = typedNames.size > EngineArgv.MAX_DUMP_PRESETS
                    val manualErr = when {
                        invalidTyped.isNotEmpty() -> "Invalid or skipped: ${invalidTyped.joinToString(", ")}"
                        overCap -> "Maximum ${EngineArgv.MAX_DUMP_PRESETS} partitions per dump (${typedNames.size} entered)"
                        else -> null
                    }
                    GlassTextField(
                        value = manualPartInput,
                        onValueChange = { manualPartInput = it },
                        label = "Partition names",
                        placeholder = "boot_a vbmeta_a splloader",
                        isError = manualErr != null,
                        supportingText = manualErr,
                        keyboardOptions = KeyboardOptions(
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                        trailingIcon = if (manualPartInput.isNotEmpty()) {
                            { TextButton(onClick = { manualPartInput = "" }) { Text("Clear") } }
                        } else null,
                    )
                    GlassButton(
                        onClick = {
                            if (typedNames.isEmpty() || manualErr != null) return@GlassButton
                            val preset = if (typedNames.size == 1) SessionArgs.Preset.One(typedNames.first())
                            else SessionArgs.Preset.Many(typedNames)
                            onRunOrArm("Dump ${typedNames.joinToString(", ")}") { l, dir ->
                                SessionArgs.dump(l, dir, preset, ending, options)
                            }
                        },
                        enabled = why == null && typedNames.isNotEmpty() && manualErr == null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (typedNames.isEmpty()) "${prefix}Dump named partitions"
                            else "${prefix}Dump ${UserMessages.plural(typedNames.size, "partition")}",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    // Selected chips summary (from Table tab / Full table sheet)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassSectionLabel(
                            "Selected (${selectedParts.size}/${EngineArgv.MAX_DUMP_PRESETS})",
                            modifier = Modifier.weight(1f),
                        )
                        if (selectedParts.isNotEmpty()) {
                            TextButton(onClick = { onSelectedPartsChange(emptyList()) }) { Text("Clear") }
                        } else {
                            TextButton(onClick = { hubTab = 2 }) { Text("Browse table") }
                        }
                    }
                    if (selectedParts.isEmpty()) {
                        Text(
                            "No table partitions selected yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            selectedParts.forEach { name ->
                                GlassChip(
                                    selected = true,
                                    onClick = { onSelectedPartsChange(selectedParts - name) },
                                    label = "$name  ×",
                                )
                            }
                        }
                        GlassButton(
                            onClick = onDumpSelected,
                            enabled = why == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("${prefix}Dump selected (${selectedParts.size})", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                else -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (table == null) {
                        Text(
                            "No partition table loaded yet. Read it from the phone first.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        GlassButton(
                            onClick = {
                                onRunOrArm("Read partition table") { l, dir ->
                                    SessionArgs.parts(l, dir, ending, options)
                                }
                            },
                            enabled = why == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.TableRows, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("${prefix}Read partition table", fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                PulsingStatusDot(
                                    color = if (table.verified) sem.success else sem.warning,
                                    pulsing = false,
                                    size = 7.dp,
                                )
                                Text(
                                    text = "${UserMessages.plural(table.rows.size, "part")} · " +
                                        if (table.verified) "verified" else "ESTIMATE",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (table.verified) sem.success else sem.warning,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                TextButton(onClick = onOpenFullTable) {
                                    Icon(Icons.Rounded.TableRows, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text("Full table")
                                }
                                TextButton(onClick = { showJson = !showJson }) {
                                    Text(if (showJson) "Hide JSON" else "JSON")
                                }
                            }
                        }
                        GlassReveal(visible = showJson) { Mono(table.toJson()) }
                        GlassTextField(
                            value = partFilter,
                            onValueChange = { partFilter = it },
                            label = "Filter partitions",
                            keyboardOptions = KeyboardOptions(
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Search,
                            ),
                            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            trailingIcon = if (partFilter.isNotEmpty()) {
                                { TextButton(onClick = { partFilter = "" }) { Text("Clear") } }
                            } else null,
                        )
                        val rows = table.rows.filter {
                            !it.name.startsWith("userdata") &&
                                (partFilter.isBlank() || it.name.contains(partFilter, ignoreCase = true))
                        }
                        val visible = if (partFilter.isBlank()) rows.take(DUMP_PART_LIMIT) else rows
                        val atCap = selectedParts.size >= EngineArgv.MAX_DUMP_PRESETS
                        if (atCap) {
                            Text(
                                "Selected maximum ${EngineArgv.MAX_DUMP_PRESETS} partitions per dump.",
                                style = MaterialTheme.typography.bodySmall,
                                color = sem.warning,
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if ("splloader" !in table.names && (partFilter.isBlank() || "splloader".contains(partFilter, ignoreCase = true))) {
                                val picked = "splloader" in selectedParts
                                GlassChip(
                                    selected = picked,
                                    enabled = picked || !atCap,
                                    onClick = { onTogglePart("splloader") },
                                    label = "splloader (256 KiB)",
                                )
                            }
                            visible.forEach { r ->
                                val allowed = EngineArgv.partNameOk(r.name)
                                val picked = r.name in selectedParts
                                GlassChip(
                                    selected = picked,
                                    enabled = allowed && (picked || !atCap),
                                    onClick = { onTogglePart(r.name) },
                                    label = "${r.name} (${formatBytes(r.bytes)})",
                                )
                            }
                        }
                        val hiddenCount = rows.size - visible.size
                        if (hiddenCount > 0) {
                            Text(
                                "+$hiddenCount more — filter above or open Full table",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (selectedParts.isNotEmpty()) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GlassButton(onClick = onDumpSelected, enabled = why == null) {
                                    Text("${prefix}Dump selected (${selectedParts.size})", fontWeight = FontWeight.SemiBold)
                                }
                                TextButton(onClick = { onSelectedPartsChange(emptyList()) }) { Text("Clear") }
                            }
                        }
                    }
                }
            }
        }
    }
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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val caps = p.caps
        val lines = buildList {
            add("path      ${p.path}")
            if (p.present) add("size      ${formatBytes(p.sizeBytes)} (${p.sizeBytes} B)")
            p.sha256?.let { add("sha256    $it") }
            if (caps != null) {
                caps.version?.let { add("version   $it") }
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
        GlassOutlinedButton(onClick = onRetry) { Text("Re-probe core") }
    }
}

@Composable
internal fun Section(
    title: String,
    icon: ImageVector? = null,
    badge: String? = null,
    content: @Composable () -> Unit,
) {
    GlassCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                if (icon != null) {
                    GlassIconTile(
                        icon = icon,
                        accent = MaterialTheme.colorScheme.primary,
                        size = 34.dp,
                        iconSize = 18.dp,
                    )
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (!badge.isNullOrBlank()) {
                GlassPill {
                    Text(
                        badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        content()
    }
}

@Composable
internal fun Mono(text: String) {
    val sem = LocalSpdhostColors.current
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current
    Surface(
        color = sem.monoSurface,
        shape = shapes.inner,
        border = BorderStroke(1.dp, exp.surfaceBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        SelectionContainer {
            Text(
                text = text,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}

internal fun copyToClipboard(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
