package io.github.seuj09.spdhost.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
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
import androidx.compose.material.icons.rounded.Usb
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import io.github.seuj09.spdhost.engine.SessionOptions
import io.github.seuj09.spdhost.engine.formatBytes
import io.github.seuj09.spdhost.loader.LoaderPair
import io.github.seuj09.spdhost.loader.LoaderPin
import io.github.seuj09.spdhost.loader.LoaderState
import io.github.seuj09.spdhost.loader.PackSource
import io.github.seuj09.spdhost.update.UpdateState
import io.github.seuj09.spdhost.usb.DeviceInfo
import io.github.seuj09.spdhost.usb.UsbBroker
import io.github.seuj09.spdhost.usb.UsbState
import io.github.seuj09.spdhost.usb.device
import kotlinx.coroutines.launch
import java.util.Locale

private enum class AppTab(val label: String, val icon: ImageVector) {
    DEVICE("Device", Icons.Rounded.Usb),
    FLASH("Flash", Icons.Rounded.Bolt),
    DUMPS("Dumps", Icons.Rounded.Folder),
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
    val isAmoled = LocalIsAmoled.current
    val glass = LocalLiquidGlass.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val welcomeAccepted by app.welcomeAccepted.collectAsStateWithLifecycle()
    val showChangelogOnStart by app.showChangelogOnStart.collectAsStateWithLifecycle()
    val changelogNeverShow by app.changelogNeverShow.collectAsStateWithLifecycle()
    var showSafetyReview by rememberSaveable { mutableStateOf(false) }
    var showChangelogManual by rememberSaveable { mutableStateOf(false) }

    // Unified single-page first-install Welcome + Quick Tutorial + Warning screen.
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
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showLogs by rememberSaveable { mutableStateOf(false) }
    var showOptions by rememberSaveable { mutableStateOf(false) }
    var showCustomLoader by rememberSaveable { mutableStateOf(false) }
    var showPacSheet by rememberSaveable { mutableStateOf(false) }
    var showUnlockWizard by rememberSaveable { mutableStateOf(false) }
    var showFullTableSheet by rememberSaveable { mutableStateOf(false) }
    var selectedDumpParts by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }

    val usb by app.broker.state.collectAsStateWithLifecycle()
    val usbLog by app.broker.log.collectAsStateWithLifecycle()
    val core by app.core.collectAsStateWithLifecycle()
    val engine by app.engine.state.collectAsStateWithLifecycle()
    val loaders by app.loaders.state.collectAsStateWithLifecycle()
    val dumps by app.dumps.state.collectAsStateWithLifecycle()
    val options by app.options.state.collectAsStateWithLifecycle()
    val armed by app.arm.armed.collectAsStateWithLifecycle()
    val planUi by app.plans.state.collectAsStateWithLifecycle()
    val updates by app.updates.state.collectAsStateWithLifecycle()
    val unlock by app.unlock.state.collectAsStateWithLifecycle()
    val themeMode by app.themeMode.collectAsStateWithLifecycle()
    val liquidGlass by app.liquidGlass.collectAsStateWithLifecycle()

    fun notify(msg: String) {
        scope.launch { snackbarHostState.showSnackbar(msg) }
    }

    fun openExternalUrl(url: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { notify("Couldn't open browser link") }
    }

    fun runOrArmWithLoaders(label: String, build: (List<String>, String) -> List<String>) {
        val dir = app.dumps.dir() ?: return
        val loaderArgs = runCatching {
            SessionArgs.activeLoaders(app.loaders.root.absolutePath, loaders, options)
        }.getOrElse {
            app.engine.refused(it.message ?: "Pick a model or Custom Loaders first")
            return
        }
        runCatching { build(loaderArgs, dir.absolutePath) }
            .onSuccess { cmds ->
                if (usb is UsbState.Opened) onStart(cmds, null)
                else {
                    app.arm.arm(label, cmds)
                    notify("Armed: $label — hold boot key and plug OTG")
                }
            }
            .onFailure { app.engine.refused(it.message ?: "Refused") }
    }

    fun requestUnlockPlan(title: String, build: (List<String>, String) -> List<String>) {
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
        app.plans.generatePlan(title, cmds, frpPart = null)
    }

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

    BackHandler(
        enabled = showAbout || showLogs || showOptions || showCustomLoader || showPacSheet ||
            showUnlockWizard || showFullTableSheet || showSafetyReview || showChangelogManual,
    ) {
        showAbout = false
        showLogs = false
        showOptions = false
        showCustomLoader = false
        showPacSheet = false
        showUnlockWizard = false
        showFullTableSheet = false
        showSafetyReview = false
        showChangelogManual = false
    }

    val anyModalOpen = showChangelogOnStart || showChangelogManual ||
        showLogs || showOptions || showCustomLoader || showPacSheet || showUnlockWizard ||
        showFullTableSheet || planUi.activePlan != null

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
            appendLine("Loader:  ${loaders.activeLabel ?: "none"}")
            appendLine("Online:  ${updates.isOnline}")
            appendLine("Table:   ${dumps.table?.rows?.size ?: 0} rows (state=${dumps.hasStateTable})")
            appendLine("Core:    ${core?.caps?.version ?: "unknown"} (${core?.caps?.caps?.size ?: 0} caps)")
        }
        LogsSheet(
            usbLog = usbLog,
            engine = engine,
            diagSummary = diag,
            onClear = app.engine::clearLog,
            onNotify = ::notify,
            onDismiss = { showLogs = false },
        )
    }

    if (showOptions) {
        OptionsSheet(
            options = options,
            themeMode = themeMode,
            liquidGlass = liquidGlass,
            onThemeChange = app::setThemeMode,
            onLiquidGlassChange = app::setLiquidGlass,
            onUpdate = app.options::update,
            onReset = {
                app.options.resetDefaults()
                notify("Session options reset to defaults")
            },
            onDismiss = { showOptions = false },
        )
    }

    if (showCustomLoader) {
        CustomLoaderDialog(
            existing = loaders.custom,
            busy = loaders.busy,
            onSave = { label, f1, a1, f2, a2, st, sa, clearStub ->
                app.loaders.saveCustomLoader(label, f1, a1, f2, a2, st, sa, clearStub)
            },
            onClearCustom = app.loaders::clearCustomLoader,
            onDismiss = { showCustomLoader = false },
        )
    }

    if (showPacSheet) {
        PacSheet(
            runner = app.pac,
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
            onRunReadOnly = ::runOrArmWithLoaders,
            onRunRawSingleFdl = { label, cmds ->
                if (usb is UsbState.Opened) onStart(cmds, null)
                else {
                    app.arm.arm(label, cmds)
                    notify("Armed: $label — hold boot key and plug OTG")
                }
            },
            onRequestPlan = ::requestUnlockPlan,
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
            armPrefix = if (usb is UsbState.Opened) "" else "Arm: ",
            onToggleSelect = { name ->
                selectedDumpParts = if (name in selectedDumpParts) selectedDumpParts - name else selectedDumpParts + name
            },
            onClearSelect = { selectedDumpParts = emptyList() },
            onDumpSelected = {
                if (selectedDumpParts.isNotEmpty()) {
                    val preset = if (selectedDumpParts.size == 1) SessionArgs.Preset.One(selectedDumpParts.first())
                    else SessionArgs.Preset.Many(selectedDumpParts)
                    runOrArmWithLoaders("Dump ${selectedDumpParts.size} partition(s)") { l, dir ->
                        SessionArgs.dump(l, dir, preset, options.ending, options)
                    }
                }
            },
            onProbeSize = { name ->
                runOrArmWithLoaders("part-size $name") { l, dir ->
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
            onApproveAndRun = { p ->
                app.plans.dismissPlan()
                onStart(p.execCommands, p.frpPart)
            },
            onArmAndRun = { p ->
                app.plans.dismissPlan()
                runCatching { app.arm.arm(p.title, p.execCommands, p.frpPart) }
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
                Column {
                    GlassTopBar(
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (showAbout) {
                                    IconButton(
                                        onClick = { showAbout = false },
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Rounded.ArrowBack,
                                            contentDescription = "Back",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                } else {
                                    BrandLogo(size = 26.dp)
                                }
                                Text(
                                    text = if (showAbout) "About" else "spdhost",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                if (!showAbout) UsbBadge(usb)
                            }
                        },
                        actions = {
                            if (!showAbout) {
                                IconButton(onClick = { showLogs = true }, modifier = Modifier.size(38.dp)) {
                                    Box {
                                        Icon(
                                            Icons.Rounded.Terminal,
                                            contentDescription = "Logs",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                        )
                                        if (engine.running || engine.refusal != null) {
                                            PulsingStatusDot(
                                                color = if (engine.running) sem.info else sem.danger,
                                                pulsing = engine.running,
                                                size = 7.dp,
                                                modifier = Modifier.align(Alignment.TopEnd),
                                            )
                                        }
                                    }
                                }
                                IconButton(onClick = { showOptions = true }, modifier = Modifier.size(38.dp)) {
                                    Icon(
                                        Icons.Rounded.Tune,
                                        contentDescription = "Options",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                IconButton(onClick = { showAbout = true }, modifier = Modifier.size(38.dp)) {
                                    Box {
                                        Icon(
                                            Icons.Rounded.Info,
                                            contentDescription = "About",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                        )
                                        if (updates.hasAppUpdate) {
                                            Box(
                                                Modifier
                                                    .size(7.dp)
                                                    .align(Alignment.TopEnd)
                                                    .background(sem.success, CircleShape),
                                            )
                                        }
                                    }
                                }
                            }
                        },
                    )
                    if (!glass && isAmoled) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            },
            bottomBar = {
                if (!showAbout) {
                    GlassFloatingNavBar(
                        items = AppTab.entries.map { NavDockItem(it.label, it.icon) },
                        selectedIndex = tab.ordinal,
                        onSelect = { idx -> tab = AppTab.entries[idx] },
                    )
                }
            },
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                if (!showAbout) {
                    // Automatic App Update Notifier Banner (when online & newer release found)
                    AnimatedVisibility(visible = updates.showAppUpdateBanner) {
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

                    // Persistent cross-tab refusal/error banner
                    if (engine.refusal != null && engine.lastRc == null && !engine.running) {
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
                }

                if (showAbout) {
                    AboutScreen(
                        core = core,
                        updates = updates,
                        themeMode = themeMode,
                        liquidGlass = liquidGlass,
                        showChangelogOnStartup = !changelogNeverShow,
                        onThemeChange = app::setThemeMode,
                        onLiquidGlassChange = app::setLiquidGlass,
                        onShowChangelogOnStartupChange = { show -> app.setChangelogNeverShow(!show) },
                        onRetryCore = app::probeCore,
                        onCheckUpdates = app.updates::checkNow,
                        onReviewSafety = { showSafetyReview = true },
                        onOpenChangelog = { showChangelogManual = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    AnimatedContent(
                        targetState = tab,
                        transitionSpec = {
                            (fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 28 }) togetherWith
                                (fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it / 36 })
                        },
                        modifier = Modifier.weight(1f),
                        label = "tabSwitch",
                    ) { activeTab ->
                        when (activeTab) {
                            AppTab.DEVICE -> DeviceDumpTab(
                                app = app,
                                usb = usb,
                                core = core,
                                engine = engine,
                                loaders = loaders,
                                dumps = dumps,
                                options = options,
                                updates = updates,
                                selectedParts = selectedDumpParts,
                                onSelectedPartsChange = { selectedDumpParts = it },
                                onOpenFullTable = { showFullTableSheet = true },
                                onStart = onStart,
                                onStop = onStop,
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
                                onStart = onStart,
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
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UsbBadge(usb: UsbState) {
    val sem = LocalSpdhostColors.current
    val (label, dot, pulsing) = when (usb) {
        is UsbState.Opened -> Triple("USB OK", sem.success, true)
        is UsbState.Multiple, is UsbState.Denied, is UsbState.OpenFailed -> Triple("USB ERR", sem.danger, false)
        is UsbState.PermissionRequested, is UsbState.Granted, is UsbState.Found -> Triple("USB…", sem.info, true)
        is UsbState.Unsupported, is UsbState.Detached -> Triple("USB !", sem.warning, false)
        UsbState.NoDevice -> Triple<String, Color?, Boolean>("No USB", null, false)
    }
    GlassPill(accent = dot) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            PulsingStatusDot(
                color = dot ?: MaterialTheme.colorScheme.onSurfaceVariant,
                pulsing = pulsing,
                size = 6.dp,
            )
            Text(
                text = label,
                color = dot ?: MaterialTheme.colorScheme.onSurface,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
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
    options: SessionOptions,
    updates: UpdateState,
    selectedParts: List<String>,
    onSelectedPartsChange: (List<String>) -> Unit,
    onOpenFullTable: () -> Unit,
    onStart: (List<String>, String?) -> Unit,
    onStop: () -> Unit,
    onImport: () -> Unit,
    onOpenCustomLoader: () -> Unit,
    onOpenOptions: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showCoreDetails by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        HeroHardwareCard(
            usb = usb,
            broker = app.broker,
            engine = engine,
            core = core,
            loaders = loaders,
            options = options,
            onStop = onStop,
            onOpenOptions = onOpenOptions,
        )

        QuickActionsBentoGrid(
            app = app,
            usb = usb,
            core = core,
            engine = engine,
            loaders = loaders,
            dumps = dumps,
            options = options,
            onStart = onStart,
            onNotify = onNotify,
        )

        LoaderCard(
            s = loaders,
            updates = updates,
            onImport = onImport,
            onDownloadOnline = {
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
            },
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
            onSelectedPartsChange = onSelectedPartsChange,
            onOpenFullTable = onOpenFullTable,
            onStart = onStart,
            onNotify = onNotify,
        )

        Section(
            title = "Native Core (libspdhost.so)",
            icon = Icons.Rounded.Memory,
            badge = core?.caps?.version?.let { "v$it" },
        ) {
            val statusText = when {
                core == null -> "Probing caps…"
                !core.present -> "Missing in APK: ${core.error}"
                core.caps == null -> "Invalid caps (exit ${core.exitCode ?: "-"})"
                else -> "v${core.caps.version ?: "?"} · OK (${core.elapsedMs} ms · ${core.caps.caps.size} caps)"
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { showCoreDetails = !showCoreDetails }) {
                    Text(if (showCoreDetails) "Hide" else "Details")
                }
            }
            GlassReveal(visible = showCoreDetails && core != null) {
                core?.let { CoreDetails(it, onRetry = app::probeCore) }
            }
        }
    }
}

@Composable
private fun headline(s: UsbState): Pair<String, Color> {
    val sem = LocalSpdhostColors.current
    return when (s) {
        UsbState.NoDevice -> "No device — plug BROM (1782:4d00) or Arm an action" to MaterialTheme.colorScheme.onSurfaceVariant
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
 * Full-width Hero Hardware Status Card: live USB headline + actions, active
 * loader / core strip, overrides callout, and live session progress.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroHardwareCard(
    usb: UsbState,
    broker: UsbBroker,
    engine: EngineState,
    core: CoreProbe?,
    loaders: LoaderState,
    options: SessionOptions,
    onStop: () -> Unit,
    onOpenOptions: () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    var showDetails by rememberSaveable { mutableStateOf(false) }

    val gate = EngineGate.refusal(core?.caps, BuildConfig.GIT_SHA)
    val (usbText, usbColor) = headline(usb)
    val (usbTag, usbAccent, usbPulsing) = when (usb) {
        is UsbState.Opened -> Triple("BROM ONLINE", sem.success, true)
        is UsbState.Multiple, is UsbState.Denied, is UsbState.OpenFailed -> Triple("USB ERROR", sem.danger, false)
        is UsbState.Found, is UsbState.PermissionRequested, is UsbState.Granted -> Triple("USB HANDSHAKE", sem.info, true)
        is UsbState.Unsupported, is UsbState.Detached -> Triple("USB WARNING", sem.warning, false)
        UsbState.NoDevice -> Triple("STANDBY", MaterialTheme.colorScheme.primary, false)
    }
    val statusAccent = if (engine.running) sem.info else usbAccent

    val heroAccent = when {
        engine.running -> sem.info
        usb is UsbState.Multiple || usb is UsbState.Denied || usb is UsbState.OpenFailed -> sem.danger
        engine.refusal != null && engine.lastRc == null -> sem.danger
        engine.lastRc != null && engine.lastRc != 0 -> sem.danger
        usb is UsbState.Opened -> sem.success
        usb is UsbState.Found || usb is UsbState.PermissionRequested || usb is UsbState.Granted -> sem.info
        usb is UsbState.Unsupported || usb is UsbState.Detached -> sem.warning
        else -> null
    }

    GlassCard(accent = heroAccent, contentPadding = 16.dp) {
        // Top hardware status row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlassIconTile(
                icon = Icons.Rounded.Usb,
                accent = statusAccent,
                size = 44.dp,
                iconSize = 22.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PulsingStatusDot(
                        color = statusAccent,
                        pulsing = engine.running || usbPulsing,
                        size = 7.dp,
                    )
                    Text(
                        text = when {
                            engine.stopping -> "STOPPING"
                            engine.running -> "SESSION ACTIVE"
                            else -> usbTag
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.7.sp,
                        color = statusAccent,
                        maxLines = 1,
                        softWrap = false,
                    )
                    usb.device?.let { dev ->
                        GlassPill(accent = usbAccent) {
                            Text(
                                text = dev.vidPid,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                Text(
                    text = usbText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = usbColor,
                )
            }
        }

        // Compact USB action strip
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val compact = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
            when (usb) {
                is UsbState.Found, is UsbState.Denied, is UsbState.PermissionRequested ->
                    GlassButton(onClick = broker::requestPermission, contentPadding = compact) {
                        Text(
                            if (usb is UsbState.PermissionRequested) "Retry Grant USB" else "Grant USB",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                is UsbState.Granted, is UsbState.OpenFailed ->
                    GlassButton(onClick = broker::open, contentPadding = compact) {
                        Text("Open", fontWeight = FontWeight.SemiBold)
                    }
                is UsbState.Opened ->
                    GlassOutlinedButton(onClick = broker::close, enabled = !engine.running, contentPadding = compact) {
                        Text("Close")
                    }
                else -> Unit
            }
            GlassOutlinedButton(onClick = broker::userRescan, enabled = !engine.running, contentPadding = compact) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.size(4.dp))
                Text("Rescan")
            }
            if (usb.device != null && usb !is UsbState.Multiple) {
                GlassOutlinedButton(onClick = { showDetails = !showDetails }, contentPadding = compact) {
                    Icon(Icons.Rounded.Info, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(if (showDetails) "Hide info" else "Info")
                }
            }
        }

        if (usb is UsbState.Multiple) {
            usb.devices.forEach { DeviceDetails(it) }
        } else {
            GlassReveal(visible = showDetails) {
                usb.device?.let { DeviceDetails(it) }
            }
        }

        // Model / Loader & Core quick status strip
        val customLoader = loaders.custom
        val selectedPair = loaders.selected
        val loaderLabel = when {
            loaders.useCustom && customLoader != null -> "Custom: ${customLoader.label}"
            selectedPair != null -> "${selectedPair.soc} · ${selectedPair.model}"
            else -> "No loader selected"
        }
        val loaderDot = when {
            loaders.useCustom && customLoader != null -> sem.warning
            selectedPair != null -> sem.success
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        val coreVersion = core?.caps?.version
        val coreLabel = when {
            gate != null -> "Core ERR"
            coreVersion != null -> "Core v$coreVersion"
            core == null -> "Core…"
            else -> "Core ?"
        }
        val coreAccent = when {
            gate != null -> sem.danger
            core?.caps != null -> sem.success
            else -> null
        }
        val stripBg = when {
            glass && isDark -> Color.White.copy(alpha = 0.055f)
            glass -> Color.White.copy(alpha = 0.64f)
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        }
        Surface(
            color = stripBg,
            shape = GlassInnerShape,
            border = glassSpecularBorder(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    GlassSectionLabel("Active loader")
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PulsingStatusDot(color = loaderDot, pulsing = false, size = 6.dp)
                        Text(
                            text = loaderLabel,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (loaders.hasActiveLoader) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                GlassPill(accent = coreAccent) {
                    Text(
                        text = coreLabel,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = coreAccent ?: MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        // Active SessionOptions overrides callout
        options.activeOverridesSummary()?.let { summary ->
            GlassBanner(accent = sem.warning, onClick = onOpenOptions) {
                Text(
                    "Overrides: $summary (tap to edit)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        // Live session status, progress bar, files counter, Stop button & concise output
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

        val okCount = engine.view.files.count { it.state == "ok" }
        val (sessionText, sessionColor) = when {
            engine.stopping -> "Stopping session…" to sem.warning
            engine.running -> engine.view.notificationText() to sem.info
            engine.refusal != null && engine.lastRc == null -> engine.refusal to sem.danger
            engine.lastRc != null -> UserMessages.sessionSummary(
                engine.lastRc,
                stopped = false,
                logTail = engine.log,
                okFiles = okCount,
            ) to if (engine.lastRc == 0) sem.success else sem.danger
            gate != null -> "Core check failed: $gate" to sem.danger
            usb !is UsbState.Opened -> "Unplugged — tap any action below to Arm & Wait" to MaterialTheme.colorScheme.onSurfaceVariant
            else -> "Connected & ready" to sem.success
        }

        val v = engine.view
        val fileTotal = v.preflight?.files

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = sessionText,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = sessionColor,
                modifier = Modifier.weight(1f),
            )
            if (fileTotal != null && fileTotal > 0) {
                GlassPill(accent = sem.info) {
                    Text(
                        text = "Files ${v.files.size}/$fileTotal",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = sem.info,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            if (engine.running) {
                GlassOutlinedButton(
                    onClick = onStop,
                    enabled = !engine.stopping,
                    accent = sem.danger,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Stop", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (engine.running) {
            val frac = v.progressState?.fraction
            val barMod = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
            if (frac != null) {
                LinearProgressIndicator(progress = { frac }, modifier = barMod)
            } else {
                LinearProgressIndicator(modifier = barMod)
            }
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

/** 2x2 Bento Quick-Action Grid; each tile Arm-and-Waits when unplugged. */
@Composable
private fun QuickActionsBentoGrid(
    app: SpdhostApp,
    usb: UsbState,
    core: CoreProbe?,
    engine: EngineState,
    loaders: LoaderState,
    dumps: DumpState,
    options: SessionOptions,
    onStart: (List<String>, String?) -> Unit,
    onNotify: (String) -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val gate = EngineGate.refusal(core?.caps, BuildConfig.GIT_SHA)
    val caps = core?.caps?.caps.orEmpty()
    val canTrigger = !engine.running && gate == null
    val canWithLoader = canTrigger && loaders.hasActiveLoader
    val canReadTable = canWithLoader && "ops-dump" in caps
    val isOpen = usb is UsbState.Opened
    val armBadge = if (isOpen) null else "Arm"

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GlassSectionLabel("Quick actions", modifier = Modifier.padding(start = 4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BentoActionTile(
                title = "Read Table",
                subtitle = if (isOpen) "Scan partition table" else "Arm: partition table",
                icon = Icons.Rounded.TableRows,
                accent = sem.success,
                enabled = canReadTable,
                badge = dumps.table?.let { "${it.rows.size}" } ?: armBadge,
                onClick = {
                    val dir = app.dumps.dir() ?: return@BentoActionTile
                    val l = runCatching {
                        SessionArgs.activeLoaders(app.loaders.root.absolutePath, loaders, options)
                    }.getOrElse {
                        app.engine.refused(it.message ?: "Pick a model first")
                        return@BentoActionTile
                    }
                    runCatching { SessionArgs.parts(l, dir.absolutePath, options.ending, options) }
                        .onSuccess { cmds ->
                            if (usb is UsbState.Opened) onStart(cmds, null)
                            else {
                                app.arm.arm("Read partition table", cmds)
                                onNotify("Armed: Read partition table — plug phone in BROM mode")
                            }
                        }
                        .onFailure { app.engine.refused(it.message ?: "Refused") }
                },
                modifier = Modifier.weight(1f),
            )
            BentoActionTile(
                title = "BootROM Ping",
                subtitle = if (isOpen) "Send BROM hello" else "Arm: BROM hello",
                icon = Icons.Rounded.PlayArrow,
                accent = sem.info,
                enabled = canTrigger,
                badge = armBadge,
                onClick = {
                    val cmds = SessionArgs.hello(options)
                    if (usb is UsbState.Opened) onStart(cmds, null)
                    else {
                        app.arm.arm("BootROM Hello (ping)", cmds)
                        onNotify("Armed BootROM Hello — plug phone now")
                    }
                },
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BentoActionTile(
                title = "Smoke Test",
                subtitle = if (isOpen) "Parts + chip UID" else "Arm: parts + chip UID",
                icon = Icons.Rounded.HealthAndSafety,
                accent = MaterialTheme.colorScheme.primary,
                enabled = canWithLoader,
                badge = armBadge,
                onClick = {
                    val dir = app.dumps.dir() ?: return@BentoActionTile
                    val loaderArgs = runCatching {
                        SessionArgs.activeLoaders(app.loaders.root.absolutePath, loaders, options)
                    }.getOrElse {
                        app.engine.refused(it.message ?: "Pick a model first")
                        return@BentoActionTile
                    }
                    val cmds = runCatching {
                        SessionArgs.smokeTest(loaderArgs, dir.absolutePath, options.ending, options)
                    }.getOrElse {
                        app.engine.refused(it.message ?: "Refused")
                        return@BentoActionTile
                    }
                    if (usb is UsbState.Opened) onStart(cmds, null)
                    else {
                        app.arm.arm("Smoke Test (parts + chip-uid)", cmds)
                        onNotify("Armed Smoke Test — plug phone now")
                    }
                },
                modifier = Modifier.weight(1f),
            )
            BentoActionTile(
                title = "Chip UID",
                subtitle = if (isOpen) "Read silicon ID" else "Arm: read chip UID",
                icon = Icons.Rounded.Fingerprint,
                accent = sem.warning,
                enabled = canWithLoader,
                badge = armBadge,
                onClick = {
                    val loaderArgs = runCatching {
                        SessionArgs.activeLoaders(app.loaders.root.absolutePath, loaders, options)
                    }.getOrElse {
                        app.engine.refused(it.message ?: "loader error")
                        return@BentoActionTile
                    }
                    val cmds = runCatching {
                        SessionArgs.chipUid(loaderArgs, options.ending, options)
                    }.getOrElse {
                        app.engine.refused(it.message ?: "refused")
                        return@BentoActionTile
                    }
                    if (usb is UsbState.Opened) onStart(cmds, null)
                    else {
                        app.arm.arm("Read Chip UID", cmds)
                        onNotify("Armed Chip UID — plug phone now")
                    }
                },
                modifier = Modifier.weight(1f),
            )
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
    val sem = LocalSpdhostColors.current
    var showPackInfo by rememberSaveable { mutableStateOf(false) }
    var showModels by rememberSaveable { mutableStateOf(false) }
    var socFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var modelQuery by rememberSaveable { mutableStateOf("") }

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
        // Active status pill banner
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
        } else if (s.selected != null) {
            GlassBanner(accent = sem.success) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = sem.success, modifier = Modifier.size(18.dp))
                    Text(
                        "Verified: ${s.selected.soc} · ${s.selected.model}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        } else {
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

        // Online FDL update callout when connected & newer pack (or no pack installed yet)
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
                Text(if (s.custom != null) "Edit Custom (BYO)" else "Custom (BYO)")
            }
        }

        // Quick switch between Installed Pack & Custom when both exist
        if (s.custom != null && s.index != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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

        // Expandable SHA / Release URL (auto-expanded only when pack not installed yet)
        val detailsOpen = showPackInfo || s.index == null
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (s.index != null) "Pack details (${s.index.socs.size} SoCs · ${s.index.pairs.size} models)"
                else if (updates.isOnline) "Download online above or import fdl-pack zip offline"
                else "Offline — download fdl-pack from GitHub Releases and import via SAF",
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
                Text(
                    "https://github.com/Seuj09/Spd_dump_termux/releases",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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

        // Pack model picker with SoC filter chips & smooth GlassReveal search
        val ix = s.index
        if (ix != null && !s.useCustom) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    s.selected?.let { "Model: ${it.soc} · ${it.model}" } ?: "Select a phone model (${ix.pairs.size} available)",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { showModels = !showModels }) {
                    Text(if (showModels || s.selected == null) "Hide" else "Change")
                }
            }
            GlassReveal(visible = showModels || s.selected == null) {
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
                            "No matching models in pack. Try Custom Loaders (BYO) for unlisted chips.",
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
    onSelectedPartsChange: (List<String>) -> Unit,
    onOpenFullTable: () -> Unit,
    onStart: (List<String>, String?) -> Unit,
    onNotify: (String) -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val isDark = LocalIsDarkTheme.current
    val glass = LocalLiquidGlass.current
    val ending = options.ending
    val isOpen = usb is UsbState.Opened
    val prefix = if (isOpen) "" else "Arm: "

    var hubTab by rememberSaveable { mutableStateOf(0) }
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

    fun runOrArm(label: String, build: (List<String>, String) -> List<String>) {
        val dir = app.dumps.dir() ?: return
        val l = runCatching { SessionArgs.activeLoaders(app.loaders.root.absolutePath, loaders, options) }
            .getOrElse { app.engine.refused(it.message ?: "Pick a model first"); return }
        runCatching { build(l, dir.absolutePath) }
            .onSuccess { cmds ->
                if (usb is UsbState.Opened) onStart(cmds, null)
                else {
                    app.arm.arm(label, cmds)
                    onNotify("Armed: $label — plug phone in BROM mode")
                }
            }
            .onFailure { app.engine.refused(it.message ?: "Refused") }
    }

    fun dumpSelected() {
        if (selectedParts.isEmpty()) return
        val preset = if (selectedParts.size == 1) SessionArgs.Preset.One(selectedParts.first())
        else SessionArgs.Preset.Many(selectedParts)
        runOrArm("Dump ${selectedParts.size} partition(s)") { l, dir ->
            SessionArgs.dump(l, dir, preset, ending, options)
        }
    }

    Section(
        title = "Backup Hub",
        icon = Icons.Rounded.Save,
        badge = table?.let { "${it.rows.size} parts" },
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
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(130)) },
            label = "backupHubTab",
        ) { activeHub ->
            when (activeHub) {
                0 -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Ending chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassSectionLabel("After dump", modifier = Modifier.weight(1f))
                        SessionArgs.Ending.entries.forEach { en ->
                            GlassChip(
                                selected = en == ending,
                                onClick = { app.options.update { it.copy(ending = en) } },
                                label = en.label,
                            )
                        }
                    }

                    // Highlighted full-width All Lite hero card
                    val primaryAccent = MaterialTheme.colorScheme.primary
                    val heroBg = when {
                        glass && isDark -> primaryAccent.copy(alpha = 0.14f)
                        glass -> primaryAccent.copy(alpha = 0.10f)
                        else -> primaryAccent.copy(alpha = if (isDark) 0.12f else 0.09f)
                    }
                    Surface(
                        color = heroBg,
                        shape = GlassInnerShape,
                        border = glassSpecularBorder(accent = primaryAccent, strong = true),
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
                                    accent = primaryAccent,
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
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        GlassPill(accent = primaryAccent) {
                                            Text(
                                                text = "Recommended",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = primaryAccent,
                                                maxLines = 1,
                                                softWrap = false,
                                            )
                                        }
                                    }
                                    Text(
                                        text = HERO_DUMP_PRESET.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            GlassButton(
                                onClick = {
                                    runOrArm(HERO_DUMP_PRESET.armLabel) { l, dir ->
                                        SessionArgs.dump(l, dir, HERO_DUMP_PRESET.preset, ending, options)
                                    }
                                },
                                enabled = why == null,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("${prefix}Dump All Lite", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    // 2-column Bento grid: Full Backup, IMEI / NV, Modem, Resign Set
                    val tileAccents = listOf(
                        sem.info,
                        sem.warning,
                        sem.success,
                        MaterialTheme.colorScheme.tertiary,
                    )
                    GRID_DUMP_PRESETS.chunked(2).forEachIndexed { rowIdx, pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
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
                                        runOrArm(p.armLabel) { l, dir ->
                                            SessionArgs.dump(l, dir, p.preset, ending, options)
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                1 -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Type one or more partition names (space or comma separated), or pick them on the Table tab.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val typedNames = manualPartInput
                        .split(Regex("""[\s,]+"""))
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                    val invalidTyped = typedNames.filter { !EngineArgv.partNameOk(it) }
                    GlassTextField(
                        value = manualPartInput,
                        onValueChange = { manualPartInput = it },
                        label = "Partition name(s)",
                        placeholder = "boot_a vbmeta_a splloader",
                        trailingIcon = if (manualPartInput.isNotEmpty()) {
                            { TextButton(onClick = { manualPartInput = "" }) { Text("Clear") } }
                        } else null,
                    )
                    if (invalidTyped.isNotEmpty()) {
                        Text(
                            "Invalid or skipped name(s): ${invalidTyped.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = sem.danger,
                        )
                    }
                    GlassButton(
                        onClick = {
                            if (typedNames.isEmpty() || invalidTyped.isNotEmpty()) return@GlassButton
                            val preset = if (typedNames.size == 1) SessionArgs.Preset.One(typedNames.first())
                            else SessionArgs.Preset.Many(typedNames)
                            runOrArm("Dump ${typedNames.joinToString(", ")}") { l, dir ->
                                SessionArgs.dump(l, dir, preset, ending, options)
                            }
                        },
                        enabled = why == null && typedNames.isNotEmpty() && invalidTyped.isEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (typedNames.isEmpty()) "${prefix}Dump named partition(s)"
                            else "${prefix}Dump ${typedNames.size} named partition(s)",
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
                        GlassSectionLabel("Selected (${selectedParts.size})", modifier = Modifier.weight(1f))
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
                            onClick = { dumpSelected() },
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
                                runOrArm("Read partition table") { l, dir -> SessionArgs.parts(l, dir, ending, options) }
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
                                    text = "${table.rows.size} parts · " + if (table.verified) "verified" else "ESTIMATE",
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
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if ("splloader" !in table.names && (partFilter.isBlank() || "splloader".contains(partFilter, ignoreCase = true))) {
                                val picked = "splloader" in selectedParts
                                GlassChip(
                                    selected = picked,
                                    onClick = {
                                        onSelectedPartsChange(if (picked) selectedParts - "splloader" else selectedParts + "splloader")
                                    },
                                    label = "splloader (256 KiB)",
                                )
                            }
                            visible.forEach { r ->
                                val allowed = EngineArgv.partNameOk(r.name)
                                val picked = r.name in selectedParts
                                GlassChip(
                                    selected = picked,
                                    enabled = allowed,
                                    onClick = {
                                        onSelectedPartsChange(if (picked) selectedParts - r.name else selectedParts + r.name)
                                    },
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
                                GlassButton(onClick = { dumpSelected() }, enabled = why == null) {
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
        GlassOutlinedButton(onClick = onRetry) { Text("Run caps again") }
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
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    Surface(
        color = if (glass && isDark) Color(0xFF040705).copy(alpha = 0.72f) else sem.monoSurface,
        shape = GlassInnerShape,
        border = BorderStroke(
            1.dp,
            if (glass && isDark) Color.White.copy(alpha = 0.08f) else sem.monoBorder,
        ),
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
