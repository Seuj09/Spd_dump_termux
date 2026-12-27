package io.github.seuj09.spdhost.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.TableRows
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.SpdhostApp
import io.github.seuj09.spdhost.dump.DumpState
import io.github.seuj09.spdhost.engine.CoreProbe
import io.github.seuj09.spdhost.engine.EngineArgv
import io.github.seuj09.spdhost.engine.EngineState
import io.github.seuj09.spdhost.engine.PlanUiState
import io.github.seuj09.spdhost.engine.SessionArgs
import io.github.seuj09.spdhost.engine.SessionOptions
import io.github.seuj09.spdhost.engine.TransportMode
import io.github.seuj09.spdhost.engine.UnlockState
import io.github.seuj09.spdhost.engine.formatBytes
import io.github.seuj09.spdhost.loader.LoaderState
import io.github.seuj09.spdhost.usb.UsbState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_VISIBLE_PARTS = 40
private val FLASH_PANELS = listOf("Write", "System", "Danger")

private fun stemFromFilename(name: String): String =
    name.substringAfterLast('/')
        .replace(Regex("\\.(img|bin|raw)$", RegexOption.IGNORE_CASE), "")
        .trim()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlashTab(
    app: SpdhostApp,
    dumps: DumpState,
    engine: EngineState,
    usb: UsbState,
    core: CoreProbe?,
    loaders: LoaderState,
    options: SessionOptions,
    planUi: PlanUiState,
    unlock: UnlockState,
    onRunReadOnly: (String, (List<String>, String) -> List<String>) -> Unit,
    onRequestPlan: (String, String?, (List<String>, String) -> List<String>) -> Unit,
    onOpenUnlockWizard: () -> Unit,
    onGoToDevice: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sem = LocalSpdhostColors.current
    val exp = LocalExpressiveColors.current
    val uiStyle = LocalUiStyle.current
    val shapes = LocalGlassShapes.current
    val density = LocalUiDensity.current
    val motion = LocalMotionConfig.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    val caps = core?.caps?.caps.orEmpty()
    val table = dumps.table
    val readEnding = options.ending
    val flashEnding = options.flashEnding
    val isRootMode = options.transportMode == TransportMode.ROOT_DIRECT
    val isLiveUsb = usb is UsbState.Opened
    val armPrefix = if (isRootMode || isLiveUsb) "" else "Arm: "
    val detectedSlot = engine.view.activeSlot ?: dumps.activeSlot

    var panelIdx by rememberSaveable { mutableIntStateOf(0) }

    var targetPartInput by rememberSaveable { mutableStateOf("") }
    var partQuery by rememberSaveable { mutableStateOf("") }
    var showPartList by rememberSaveable { mutableStateOf(false) }

    var restoreFolderPath by rememberSaveable { mutableStateOf<String?>(null) }
    var writeSlotMode by rememberSaveable { mutableStateOf(SessionArgs.WriteSlotMode.AUTO) }

    var activeSlot by rememberSaveable { mutableStateOf(SessionArgs.Slot.A) }
    var activeBcb by rememberSaveable { mutableStateOf<SessionArgs.RebootTarget?>(null) }

    var eraseTargetInput by rememberSaveable { mutableStateOf("cache") }
    var showEraseList by rememberSaveable { mutableStateOf(false) }
    var partSizeQuery by rememberSaveable { mutableStateOf("") }

    // C11: Never pre-select "frp" when both frp and persist exist in the table.
    var frpChoice by rememberSaveable { mutableStateOf<String?>(null) }

    // C1: Staged misc.img path for offline pack-slot (falls back to current dump's misc.img).
    var pickedMiscPath by rememberSaveable { mutableStateOf<String?>(null) }

    // Single-file SAF export state for packed misc-slot[ab].img and exported partition XMLs.
    var metaRefreshTick by remember { mutableIntStateOf(0) }
    var pendingExportFile by remember { mutableStateOf<File?>(null) }
    var exportingSingle by remember { mutableStateOf(false) }

    val saveImgDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val src = pendingExportFile
        pendingExportFile = null
        if (uri != null && src != null) {
            exportingSingle = true
            app.exports.exportSingleFile(uri, src) { _, msg ->
                scope.launch {
                    exportingSingle = false
                    onNotify(msg)
                }
            }
        }
    }
    val saveXmlDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/xml")) { uri ->
        val src = pendingExportFile
        pendingExportFile = null
        if (uri != null && src != null) {
            exportingSingle = true
            app.exports.exportSingleFile(uri, src) { _, msg ->
                scope.launch {
                    exportingSingle = false
                    onNotify(msg)
                }
            }
        }
    }

    var packedMiscFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var exportedXmlFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    LaunchedEffect(dumps.dir?.absolutePath, dumps.images, engine.running, metaRefreshTick) {
        val d = dumps.dir
        if (d == null) {
            packedMiscFiles = emptyList()
            exportedXmlFiles = emptyList()
        } else {
            val (packed, xmls) = withContext(Dispatchers.IO) {
                val metaDir = File(SessionArgs.meta(d.absolutePath))
                val files = metaDir.listFiles()?.filter { it.isFile && it.length() > 0L }.orEmpty()
                val miscs = files.filter {
                    it.name == "misc-slota.img" || it.name == "misc-slotb.img" ||
                        (it.name.startsWith("misc-slot") && it.name.endsWith(".img"))
                }.sortedByDescending { it.lastModified() }
                val xmlList = files.filter {
                    it.name.endsWith(".xml", ignoreCase = true) &&
                        (it.name.startsWith("partition_") || it.name.startsWith("partitions-"))
                }.sortedByDescending { it.lastModified() }
                miscs to xmlList
            }
            packedMiscFiles = packed
            exportedXmlFiles = xmls
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { app.plans.stageImage(it) }
    }
    val batchImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) app.plans.stageBatchImages(uris)
    }
    val xmlPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { app.plans.stageXml(it) }
    }
    val miscPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            app.plans.stageMiscInput(it) { file, err ->
                scope.launch {
                    if (file != null) {
                        pickedMiscPath = file.absolutePath
                        onNotify("Selected misc input: ${file.name}")
                    } else if (err != null) {
                        onNotify(err)
                    }
                }
            }
        }
    }

    var dumpMiscFile by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(dumps.dir?.absolutePath, dumps.images) {
        val d = dumps.dir
        dumpMiscFile = if (d == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                File(d, "misc.img").takeIf { it.isFile && it.length() > 0L }
            }
        }
    }

    var pickedMiscFile by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(pickedMiscPath) {
        val p = pickedMiscPath
        pickedMiscFile = if (p == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                File(p).takeIf { it.isFile && it.length() > 0L }
            }
        }
    }

    val activeMiscInput = pickedMiscFile ?: dumpMiscFile

    val writableParts = table?.rows
        ?.map { it.name }
        ?.filter { EngineArgv.writePartNameOk(it) && !SessionArgs.isUnsuffixedAbPair(it, table) }
        .orEmpty()

    val erasableParts = table?.rows
        ?.map { it.name }
        ?.filter { EngineArgv.erasePartNameOk(it) && !SessionArgs.isUnsuffixedAbPair(it, table) }
        .orEmpty()

    val tableNames = table?.names.orEmpty()
    val hasFrp = tableNames.any { it == "frp" || it == "frp_a" || it == "frp_b" }
    val hasPersist = tableNames.any { it == "persist" || it == "persist_a" || it == "persist_b" }
    val frpBothPresent = hasFrp && hasPersist
    val frpSingleDetected = hasFrp xor hasPersist

    // Auto-fill target partition from staged image filename (e.g. boot_a.img -> boot_a) when valid.
    LaunchedEffect(planUi.stagedImage?.file?.absolutePath) {
        val img = planUi.stagedImage ?: return@LaunchedEffect
        val stem = stemFromFilename(img.displayName)
        if (stem.isNotEmpty() && EngineArgv.writePartNameOk(stem) && !SessionArgs.isUnsuffixedAbPair(stem, table)) {
            targetPartInput = stem
        }
    }

    // C11: Auto-fill only when unambiguous; reset to null when both frp and persist exist.
    LaunchedEffect(hasFrp, hasPersist) {
        frpChoice = when {
            hasFrp && !hasPersist -> "frp"
            hasPersist && !hasFrp -> "persist"
            else -> null
        }
    }

    val nonEmptyFolders = dumps.folders.filter { it.imageCount > 0 }
    LaunchedEffect(nonEmptyFolders) {
        if (restoreFolderPath == null || nonEmptyFolders.none { it.dir.absolutePath == restoreFolderPath }) {
            restoreFolderPath = nonEmptyFolders.firstOrNull()?.dir?.absolutePath
        }
    }

    val hasStateTable = dumps.hasStateTable
    val busy = engine.running || planUi.busy

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(density.sectionGap),
    ) {
        // Bold display header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Flash",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            if (table != null) {
                GlassPill(accent = if (uiStyle == UiStyle.MINIMAL_OBSIDIAN) exp.emerald else sem.success) {
                    Text(
                        text = UserMessages.plural(table.rows.size, "part"),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        // 1. Top priority unlock restore alert
        GlassReveal(visible = unlock.needsRestore) {
            GlassBanner(accent = sem.danger) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GlassIconTile(
                            icon = Icons.Rounded.Warning,
                            accent = sem.danger,
                            size = 34.dp,
                            iconSize = 18.dp,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Bootloader unlock in progress — splloader restore required",
                                fontWeight = FontWeight.Bold,
                                color = sem.danger,
                            )
                            Text(
                                "Finish Step 6 Restore in the Unlock Wizard before rebooting Android.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    GlassButton(
                        onClick = onOpenUnlockWizard,
                        accent = sem.danger,
                        contentColor = sem.onDanger,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Open Unlock Wizard & Restore", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // 2. Plan staging / generation progress
        GlassReveal(visible = planUi.busy) {
            GlassCard {
                Text(planUi.status ?: "Working…", fontWeight = FontWeight.SemiBold)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }

        // 3. Plan info & error banners
        planUi.info?.let { msg ->
            GlassBanner(accent = sem.success) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = app.plans::clearInfo) { Text("OK") }
                }
            }
        }

        planUi.error?.let { err ->
            GlassBanner(accent = sem.danger) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Action couldn't be planned", fontWeight = FontWeight.SemiBold, color = sem.danger)
                    Text(err, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = app.plans::clearError) { Text("Dismiss") }
                }
            }
        }

        // 4. Inline readiness banner
        if (!loaders.hasActiveLoader || !hasStateTable || "confirm-plan" !in caps) {
            GlassBanner(accent = sem.info) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val msg = when {
                        !loaders.hasActiveLoader ->
                            "Select a phone model or Custom Loaders on the Device tab before flashing."
                        "confirm-plan" !in caps ->
                            "This native core build does not report confirm-plan support."
                        else ->
                            "Read your phone's partition table once so every write is verified against its layout."
                    }
                    Text(msg, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!loaders.hasActiveLoader) {
                            GlassButton(onClick = onGoToDevice) { Text("Go to Device tab") }
                        } else if (!hasStateTable) {
                            GlassButton(
                                onClick = {
                                    onRunReadOnly("Read partition table") { l, dir ->
                                        SessionArgs.parts(l, dir, readEnding, options)
                                    }
                                },
                                enabled = !busy,
                            ) {
                                Icon(Icons.Rounded.TableRows, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("${armPrefix}Read & Arm Partition Table")
                            }
                        }
                    }
                }
            }
        }

        // 5. 3-panel Segmented Hub control
        GlassSegmentedControl(
            items = FLASH_PANELS,
            selectedIndex = panelIdx,
            onSelect = { panelIdx = it },
        )

        AnimatedContent(
            targetState = panelIdx,
            transitionSpec = {
                fadeIn(motion.tweenSpec(180)) togetherWith fadeOut(motion.tweenSpec(130))
            },
            label = "flashHubPanel",
        ) { panel ->
            when (panel) {
                0 -> {
                    // ==================== PANEL 0: FLASH ====================
                    Column(verticalArrangement = Arrangement.spacedBy(density.sectionGap)) {
                        // Post-Flash Ending selector strip
                        GlassCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GlassSectionLabel("Post-Flash Ending")
                                if (table != null) {
                                    GlassPill(accent = sem.success) {
                                        Text(
                                            UserMessages.plural(table.rows.size, "part"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = sem.success,
                                        )
                                    }
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                SessionArgs.Ending.entries.forEach { en ->
                                    GlassChip(
                                        selected = flashEnding == en,
                                        onClick = { app.options.update { it.copy(flashEnding = en) } },
                                        label = en.label,
                                    )
                                }
                            }
                        }

                        // Single Partition (write-part)
                        GlassCard {
                            FlashCardHeader(
                                title = "Flash Single Partition",
                                subtitle = "Blocked: misc, splloader, persist, frp, userdata · A/B requires _a/_b",
                                icon = Icons.Rounded.FlashOn,
                                accent = MaterialTheme.colorScheme.primary,
                                badge = if (planUi.stagedImage != null) "Staged" else null,
                                badgeAccent = sem.success,
                            )
                            val cleanTarget = targetPartInput.trim()
                            val targetError = when {
                                cleanTarget.isEmpty() -> null
                                !EngineArgv.writePartNameOk(cleanTarget) ->
                                    "'$cleanTarget' is blocked or invalid for direct flash"
                                SessionArgs.isUnsuffixedAbPair(cleanTarget, table) ->
                                    "'$cleanTarget' is an A/B pair — use ${cleanTarget}_a or ${cleanTarget}_b"
                                else -> null
                            }

                            GlassTextField(
                                value = targetPartInput,
                                onValueChange = { targetPartInput = it },
                                label = "Target partition name",
                                placeholder = "boot_a, vbmeta_a, recovery",
                                isError = targetError != null,
                                supportingText = targetError,
                                keyboardOptions = KeyboardOptions(
                                    autoCorrectEnabled = false,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                trailingIcon = if (targetPartInput.isNotEmpty()) {
                                    {
                                        TextButton(onClick = { targetPartInput = "" }) { Text("Clear") }
                                    }
                                } else null,
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                GlassOutlinedButton(
                                    onClick = { imagePicker.launch(arrayOf("*/*")) },
                                    enabled = !planUi.busy,
                                ) {
                                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Pick .img / .bin")
                                }
                                GlassOutlinedButton(
                                    onClick = { showPartList = !showPartList },
                                    enabled = writableParts.isNotEmpty(),
                                ) {
                                    Text(
                                        if (writableParts.isEmpty()) "Table not loaded"
                                        else if (showPartList) "Hide table (${writableParts.size})"
                                        else "Pick from table (${writableParts.size})",
                                    )
                                }
                            }

                            GlassReveal(visible = showPartList && writableParts.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    GlassTextField(
                                        value = partQuery,
                                        onValueChange = { partQuery = it },
                                        label = "Filter table partitions",
                                        keyboardOptions = KeyboardOptions(
                                            autoCorrectEnabled = false,
                                            imeAction = ImeAction.Search,
                                        ),
                                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                                        leadingIcon = {
                                            Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                        },
                                    )
                                    val filtered = writableParts.filter {
                                        partQuery.isBlank() || it.contains(partQuery, ignoreCase = true)
                                    }
                                    val visible = if (partQuery.isBlank()) filtered.take(MAX_VISIBLE_PARTS) else filtered
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        visible.forEach { p ->
                                            GlassChip(
                                                selected = cleanTarget == p,
                                                onClick = { targetPartInput = p; showPartList = false },
                                                label = p,
                                            )
                                        }
                                    }
                                    val hidden = filtered.size - visible.size
                                    if (hidden > 0) {
                                        Text(
                                            "+$hidden more — type above to filter",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }

                            planUi.stagedImage?.let { img ->
                                Surface(
                                    color = sem.monoSurface,
                                    shape = shapes.inner,
                                    border = BorderStroke(1.dp, exp.surfaceBorder),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text("Staged image", style = MaterialTheme.typography.labelLarge)
                                            TextButton(onClick = app.plans::clearStagedImage, enabled = !planUi.busy) {
                                                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.size(4.dp))
                                                Text("Clear")
                                            }
                                        }
                                        Mono("File:   ${img.displayName}\nSize:   ${formatBytes(img.sizeBytes)}\nSHA256: ${img.sha256}")
                                    }
                                }
                            }

                            GlassButton(
                                onClick = {
                                    val img = planUi.stagedImage ?: return@GlassButton
                                    onRequestPlan("write-part $cleanTarget", null) { l, dir ->
                                        SessionArgs.writePart(l, dir, cleanTarget, img.file.absolutePath, flashEnding, table, options)
                                    }
                                },
                                enabled = !busy && cleanTarget.isNotEmpty() && targetError == null && planUi.stagedImage != null,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Review Plan: Flash ${cleanTarget.ifEmpty { "partition" }}", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        // Batch Flash (write-files)
                        GlassCard {
                            FlashCardHeader(
                                title = "Batch Flash Images",
                                subtitle = "Pick images named after their target partition (e.g. boot_a.img)",
                                icon = Icons.Rounded.Layers,
                                accent = sem.info,
                                badge = planUi.stagedBatch?.let { UserMessages.plural(it.files.size, "file") },
                                badgeAccent = sem.info,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                GlassOutlinedButton(
                                    onClick = { batchImagePicker.launch(arrayOf("*/*")) },
                                    enabled = !planUi.busy,
                                ) {
                                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Pick .img files…")
                                }
                                if (planUi.stagedBatch != null) {
                                    TextButton(onClick = app.plans::clearStagedBatch, enabled = !planUi.busy) {
                                        Text("Clear batch")
                                    }
                                }
                            }
                            planUi.stagedBatch?.let { batch ->
                                Mono(
                                    buildString {
                                        appendLine("Staged ${UserMessages.plural(batch.files.size, "file")} · ${formatBytes(batch.totalBytes)}")
                                        batch.files.forEach { f ->
                                            appendLine("  ${f.displayName} (${formatBytes(f.sizeBytes)}) ${f.sha256.take(12)}…")
                                        }
                                    }.trimEnd()
                                )
                            }
                            GlassButton(
                                onClick = {
                                    val batch = planUi.stagedBatch ?: return@GlassButton
                                    onRequestPlan("write-files (${UserMessages.plural(batch.files.size, "file")})", null) { l, dir ->
                                        SessionArgs.writeFiles(l, dir, batch.dir.absolutePath, flashEnding, options)
                                    }
                                },
                                enabled = !busy && planUi.stagedBatch != null,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    "Review Plan: Flash Batch (${planUi.stagedBatch?.files?.size ?: 0})",
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }

                        // Restore Dump Folder (write-parts / -a / -b)
                        GlassCard {
                            FlashCardHeader(
                                title = "Restore Dump Folder",
                                subtitle = "write-parts · auto, slot A, or slot B",
                                icon = Icons.Rounded.Restore,
                                accent = MaterialTheme.colorScheme.tertiary,
                                badge = if (nonEmptyFolders.isNotEmpty()) "${nonEmptyFolders.size} saved" else null,
                            )
                            if (nonEmptyFolders.isEmpty()) {
                                Text(
                                    "No saved dump folders with images yet. Run a backup on the Device tab first.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                GlassSectionLabel("Backup Folder")
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    nonEmptyFolders.forEach { f ->
                                        GlassChip(
                                            selected = restoreFolderPath == f.dir.absolutePath,
                                            onClick = { restoreFolderPath = f.dir.absolutePath },
                                            label = "${f.name} (${f.imageCount})",
                                        )
                                    }
                                }
                            }
                            GlassSectionLabel("Slot Mode")
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                SessionArgs.WriteSlotMode.entries.forEach { m ->
                                    GlassChip(
                                        selected = writeSlotMode == m,
                                        onClick = { writeSlotMode = m },
                                        label = m.label,
                                    )
                                }
                            }
                            GlassButton(
                                onClick = {
                                    val srcDir = restoreFolderPath ?: return@GlassButton
                                    onRequestPlan("${writeSlotMode.cmd} (${srcDir.substringAfterLast('/')})", null) { l, dir ->
                                        SessionArgs.writeParts(l, dir, srcDir, writeSlotMode, flashEnding, options)
                                    }
                                },
                                enabled = !busy && restoreFolderPath != null,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Review Plan: ${writeSlotMode.cmd}", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                1 -> {
                    // ==================== PANEL 1: SYSTEM ====================
                    Column(verticalArrangement = Arrangement.spacedBy(density.sectionGap)) {
                        // 2-column Bento Power Control row (equal height via IntrinsicSize.Max)
                        GlassSectionLabel("Power Control")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            BentoActionCard(
                                title = "Reboot System",
                                subtitle = if (isRootMode || isLiveUsb) "boot android" else "arm · reboot",
                                containerColor = if (uiStyle == UiStyle.EXPRESSIVE) exp.hero else exp.surface,
                                contentColor = exp.onHero,
                                icon = if (uiStyle == UiStyle.EXPRESSIVE) Icons.Rounded.RestartAlt else null,
                                enabled = !busy && loaders.hasActiveLoader,
                                onClick = {
                                    onRunReadOnly("Reboot to system") { l, _ ->
                                        SessionArgs.powerControl(l, SessionArgs.Ending.RESET, options)
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                            BentoActionCard(
                                title = "Power Off",
                                subtitle = if (isRootMode || isLiveUsb) "shut down" else "arm · power off",
                                containerColor = if (uiStyle == UiStyle.EXPRESSIVE) exp.bentoPing else exp.surface,
                                contentColor = if (uiStyle == UiStyle.EXPRESSIVE) exp.onBentoPing else exp.onHero,
                                icon = if (uiStyle == UiStyle.EXPRESSIVE) Icons.Rounded.PowerSettingsNew else null,
                                enabled = !busy && loaders.hasActiveLoader,
                                onClick = {
                                    onRunReadOnly("Power off") { l, _ ->
                                        SessionArgs.powerControl(l, SessionArgs.Ending.POWER_OFF, options)
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                        }

                        // Slot & Misc Reboot card
                        GlassCard {
                            FlashCardHeader(
                                title = "Slot & Misc Reboot",
                                subtitle = "ops set-active A/B · BCB reboot",
                                icon = Icons.Rounded.SwapHoriz,
                                accent = MaterialTheme.colorScheme.primary,
                                badge = detectedSlot?.let { "Slot ${it.uppercase(Locale.US)}" }
                                    ?: if ("ops-misc" in caps) "ops-misc" else null,
                                badgeAccent = if (detectedSlot != null) sem.success else null,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GlassSectionLabel("Set Active Slot (A/B)")
                                if (detectedSlot != null) {
                                    GlassPill(accent = sem.success) {
                                        Text(
                                            text = "Active: Slot ${detectedSlot.uppercase(Locale.US)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = sem.success,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SessionArgs.Slot.entries.forEach { s ->
                                    GlassChip(
                                        selected = activeSlot == s,
                                        onClick = { activeSlot = s },
                                        label = s.label,
                                    )
                                }
                            }
                            Text(
                                "Optional BCB reboot after slot switch:",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                GlassChip(
                                    selected = activeBcb == null,
                                    onClick = { activeBcb = null },
                                    label = "None (${readEnding.word})",
                                )
                                SessionArgs.RebootTarget.entries.forEach { t ->
                                    GlassChip(
                                        selected = activeBcb == t,
                                        onClick = { activeBcb = t },
                                        label = "BCB ${t.label}",
                                    )
                                }
                            }
                            GlassButton(
                                onClick = {
                                    onRequestPlan("set-active ${activeSlot.word}", null) { l, dir ->
                                        SessionArgs.setActive(l, dir, activeSlot, readEnding, activeBcb, options)
                                    }
                                },
                                enabled = !busy && "ops-misc" in caps,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Review Plan: Set Active ${activeSlot.label}", fontWeight = FontWeight.SemiBold)
                            }

                            HorizontalDivider(
                                Modifier.padding(vertical = 2.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            )

                            GlassSectionLabel("Reboot via Misc BCB")
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SessionArgs.RebootTarget.entries.forEach { target ->
                                    GlassOutlinedButton(
                                        onClick = {
                                            onRequestPlan("misc-reboot ${target.word}", null) { l, dir ->
                                                SessionArgs.miscReboot(l, dir, target, options)
                                            }
                                        },
                                        enabled = !busy && "ops-misc" in caps,
                                    ) {
                                        Text("Reboot ${target.label}")
                                    }
                                }
                            }
                        }

                        // Guarded misc Backup Restore card
                        GlassCard {
                            FlashCardHeader(
                                title = "Guarded misc Backup Restore",
                                subtitle = "SHA-256 verified meta/misc-before-*.img backups only · via PlanDialog",
                                icon = Icons.Rounded.Restore,
                                accent = sem.info,
                                badge = if (dumps.miscBackups.isNotEmpty()) "${dumps.miscBackups.size}" else null,
                                badgeAccent = sem.info,
                            )
                            if (dumps.miscBackups.isEmpty()) {
                                Text(
                                    "No misc backups found in this dump folder (meta/misc-before-*.img). Backups are recorded automatically before slot switches or BCB writes.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    dumps.miscBackups.forEach { backup ->
                                        val badgeColor = if (backup.verified) sem.success else sem.warning
                                        Surface(
                                            color = sem.monoSurface,
                                            shape = shapes.inner,
                                            border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.42f)),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        text = backup.name,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontWeight = FontWeight.SemiBold,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                    Spacer(Modifier.size(6.dp))
                                                    GlassPill(accent = badgeColor) {
                                                        Text(
                                                            text = if (backup.verified) "SHA-256 OK" else "Unverified",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = badgeColor,
                                                            maxLines = 1,
                                                            softWrap = false,
                                                        )
                                                    }
                                                }
                                                Text(
                                                    text = "${formatBytes(backup.bytes)} · sha256 ${backup.sha256.take(16)}…",
                                                    fontFamily = FontFamily.Monospace,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    GlassButton(
                                                        onClick = {
                                                            onRequestPlan("Restore misc (${backup.name})", null) { l, dir ->
                                                                SessionArgs.restoreMiscBackup(
                                                                    l,
                                                                    SessionArgs.meta(dir),
                                                                    backup.file.absolutePath,
                                                                    flashEnding,
                                                                    options,
                                                                )
                                                            }
                                                        },
                                                        enabled = backup.verified && !busy && loaders.hasActiveLoader && hasStateTable,
                                                    ) {
                                                        Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                                        Spacer(Modifier.size(6.dp))
                                                        Text(
                                                            if (backup.verified) "Review Plan: Restore misc" else "Unverified — Blocked",
                                                            fontWeight = FontWeight.SemiBold,
                                                        )
                                                    }
                                                    GlassOutlinedButton(
                                                        onClick = {
                                                            pendingExportFile = backup.file
                                                            saveImgDoc.launch(backup.name)
                                                        },
                                                        enabled = !exportingSingle,
                                                    ) {
                                                        Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                                                        Spacer(Modifier.size(4.dp))
                                                        Text("Save")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Guarded Partition Erase (erase-part)
                        GlassCard {
                            FlashCardHeader(
                                title = "Guarded Partition Erase",
                                subtitle = "Refuses persist, splloader, userdata, misc, and all",
                                icon = Icons.Rounded.CleaningServices,
                                accent = sem.warning,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                EngineArgv.SAFE_ERASE_PARTS.sorted().forEach { part ->
                                    GlassChip(
                                        selected = eraseTargetInput.trim() == part,
                                        onClick = { eraseTargetInput = part },
                                        label = part,
                                    )
                                }
                                if (erasableParts.isNotEmpty()) {
                                    GlassChip(
                                        selected = showEraseList,
                                        onClick = { showEraseList = !showEraseList },
                                        label = if (showEraseList) "Hide list" else "From table (${erasableParts.size})",
                                    )
                                }
                            }
                            GlassReveal(visible = showEraseList && erasableParts.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    erasableParts.take(36).forEach { part ->
                                        GlassChip(
                                            selected = eraseTargetInput.trim() == part,
                                            onClick = { eraseTargetInput = part; showEraseList = false },
                                            label = part,
                                        )
                                    }
                                }
                            }
                            val cleanErase = eraseTargetInput.trim()
                            val eraseErr = when {
                                cleanErase.isEmpty() -> null
                                !EngineArgv.erasePartNameOk(cleanErase) ->
                                    "'$cleanErase' is protected and cannot be erased"
                                SessionArgs.isUnsuffixedAbPair(cleanErase, table) ->
                                    "'$cleanErase' is an A/B pair — specify ${cleanErase}_a or ${cleanErase}_b"
                                else -> null
                            }
                            GlassTextField(
                                value = eraseTargetInput,
                                onValueChange = { eraseTargetInput = it },
                                label = "Partition to erase",
                                placeholder = "cache, metadata, boot_b…",
                                isError = eraseErr != null,
                                supportingText = eraseErr,
                                keyboardOptions = KeyboardOptions(
                                    autoCorrectEnabled = false,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                            )
                            val isSafeQuick = cleanErase in EngineArgv.SAFE_ERASE_PARTS
                            GlassOutlinedButton(
                                onClick = {
                                    onRequestPlan("erase-part $cleanErase", null) { l, dir ->
                                        SessionArgs.erasePart(l, dir, cleanErase, flashEnding, table, options)
                                    }
                                },
                                enabled = !busy && cleanErase.isNotEmpty() && eraseErr == null,
                                accent = if (isSafeQuick) null else sem.warning,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Review Plan: Erase ${cleanErase.ifEmpty { "partition" }}")
                            }
                        }

                        // Live Partition Size (part-size) + Offline pack-slot (C1)
                        GlassCard {
                            FlashCardHeader(
                                title = "Partition Probe & Offline Tools",
                                subtitle = "part-size · offline pack-slot misc builder",
                                icon = Icons.Rounded.Straighten,
                                accent = sem.info,
                            )
                            GlassSectionLabel("Check Live Partition Size (Read-Only)")
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val q = partSizeQuery.trim()
                                GlassTextField(
                                    value = partSizeQuery,
                                    onValueChange = { partSizeQuery = it },
                                    label = "Partition name",
                                    placeholder = "boot_a, super, misc…",
                                    keyboardOptions = KeyboardOptions(
                                        autoCorrectEnabled = false,
                                        imeAction = ImeAction.Done,
                                    ),
                                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                    modifier = Modifier.weight(1f),
                                )
                                GlassOutlinedButton(
                                    onClick = {
                                        onRunReadOnly("part-size $q") { l, dir ->
                                            SessionArgs.partSize(l, dir, q, readEnding, options)
                                        }
                                    },
                                    enabled = !busy && loaders.hasActiveLoader && q.isNotEmpty() && EngineArgv.partNameOk(q),
                                ) {
                                    Icon(Icons.Rounded.Straighten, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text("Check")
                                }
                            }

                            HorizontalDivider(
                                Modifier.padding(vertical = 2.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            )

                            // C1: Offline pack-slot requires input misc.img -> writes meta/misc-slot[ab].img
                            GlassSectionLabel("Offline pack-slot Misc Image")
                            Text(
                                text = when {
                                    pickedMiscFile != null -> "Input: ${pickedMiscFile!!.name} (picked) · outputs to meta/"
                                    dumpMiscFile != null -> "Input: ${dumpMiscFile!!.name} from active dump · outputs to meta/"
                                    else -> "Select an input misc.img (or dump misc first) to patch active slot offline into meta/."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (activeMiscInput != null) sem.success else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                GlassOutlinedButton(
                                    onClick = { miscPicker.launch(arrayOf("*/*")) },
                                    enabled = !planUi.busy,
                                ) {
                                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text(if (pickedMiscFile != null) "Change misc.img…" else "Pick misc.img…")
                                }
                                if (pickedMiscPath != null) {
                                    TextButton(onClick = { pickedMiscPath = null }, enabled = !planUi.busy) {
                                        Text(if (dumpMiscFile != null) "Use dump misc.img" else "Clear")
                                    }
                                }
                            }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SessionArgs.Slot.entries.forEach { slot ->
                                    GlassOutlinedButton(
                                        onClick = {
                                            val inFile = activeMiscInput ?: return@GlassOutlinedButton
                                            val dir = app.dumps.dir() ?: return@GlassOutlinedButton
                                            val out = File(SessionArgs.meta(dir.absolutePath), "misc-slot${slot.word}.img")
                                            app.plans.runPackSlot(slot, inFile, out) { ok, msg ->
                                                scope.launch {
                                                    if (ok) {
                                                        app.dumps.refresh()
                                                        metaRefreshTick++
                                                    }
                                                    onNotify(msg)
                                                }
                                            }
                                        },
                                        enabled = !planUi.busy && activeMiscInput != null,
                                    ) {
                                        Text("Pack Slot ${slot.word.uppercase(Locale.US)}")
                                    }
                                }
                            }
                            if (packedMiscFiles.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    packedMiscFiles.forEach { f ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "${f.name} (${formatBytes(f.length())})",
                                                fontFamily = FontFamily.Monospace,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Spacer(Modifier.size(8.dp))
                                            GlassOutlinedButton(
                                                onClick = {
                                                    pendingExportFile = f
                                                    saveImgDoc.launch(f.name)
                                                },
                                                enabled = !exportingSingle,
                                            ) {
                                                Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                                                Spacer(Modifier.size(4.dp))
                                                Text("Save to Downloads")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    // ==================== PANEL 2: DANGER ====================
                    Column(verticalArrangement = Arrangement.spacedBy(density.sectionGap)) {
                        // Bootloader Unlock Wizard hero card
                        BentoActionCard(
                            title = "Bootloader Unlock Wizard",
                            subtitle = unlock.lockStatus?.summary
                                ?: "6-step unlock & splloader restore",
                            containerColor = if (uiStyle == UiStyle.EXPRESSIVE) exp.dangerHero else exp.surface,
                            contentColor = if (uiStyle == UiStyle.EXPRESSIVE) exp.onDangerHero else exp.onHero,
                            icon = Icons.Rounded.LockOpen,
                            trailingTag = if (unlock.needsRestore) "restore" else unlock.stage.label.lowercase(Locale.US),
                            onClick = onOpenUnlockWizard,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        // Factory Reset (Recovery Wipe BCB)
                        GlassCard(accent = sem.danger) {
                            FlashCardHeader(
                                title = "Factory Reset (Recovery Wipe BCB)",
                                subtitle = "Backs up misc, writes recovery --wipe_data BCB, preserves persist",
                                icon = Icons.Rounded.DeleteForever,
                                accent = sem.danger,
                            )
                            GlassButton(
                                onClick = {
                                    onRequestPlan("Factory Reset (misc-wipe)", null) { l, dir ->
                                        SessionArgs.factoryResetWipe(l, dir, options)
                                    }
                                },
                                enabled = !busy && "ops-misc" in caps,
                                accent = sem.danger,
                                contentColor = sem.onDanger,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Review Plan: Factory Reset", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        // dm-verity
                        GlassCard(accent = sem.danger) {
                            FlashCardHeader(
                                title = "dm-verity",
                                subtitle = "vbmeta byte 0x7B · backs up vbmeta first",
                                icon = Icons.Rounded.VerifiedUser,
                                accent = sem.danger,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                GlassButton(
                                    onClick = {
                                        onRequestPlan("verity 0 (disable)", null) { l, dir ->
                                            SessionArgs.verity(
                                                l,
                                                dir,
                                                SessionArgs.meta(dir),
                                                enable = false,
                                                ending = flashEnding,
                                                options = options,
                                            )
                                        }
                                    },
                                    enabled = !busy,
                                    accent = sem.danger,
                                    contentColor = sem.onDanger,
                                    modifier = Modifier.weight(1f),
                                ) { Text("Disable (0)") }
                                GlassOutlinedButton(
                                    onClick = {
                                        onRequestPlan("verity 1 (enable)", null) { l, dir ->
                                            SessionArgs.verity(
                                                l,
                                                dir,
                                                SessionArgs.meta(dir),
                                                enable = true,
                                                ending = flashEnding,
                                                options = options,
                                            )
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f),
                                ) { Text("Enable (1)") }
                            }
                        }

                        // C11: FRP Reset — require explicit un-defaulted pick when both frp & persist exist
                        GlassCard(accent = sem.danger) {
                            FlashCardHeader(
                                title = "FRP Reset",
                                subtitle = "Backs up target first, then erases",
                                icon = Icons.Rounded.Shield,
                                accent = sem.danger,
                                badge = frpChoice,
                                badgeAccent = sem.danger,
                            )
                            val frpHint = when {
                                frpBothPresent -> "Both frp and persist exist in your table — pick the exact partition ro.frp.pst uses:"
                                hasFrp -> "Detected frp partition in table."
                                hasPersist -> "Detected persist partition in table."
                                table != null -> "Neither frp nor persist was named in the table — pick one explicitly:"
                                else -> "Read the partition table above, then choose the target partition:"
                            }
                            Text(
                                frpHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (frpBothPresent && frpChoice == null) sem.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("frp", "persist").forEach { opt ->
                                    GlassChip(
                                        selected = frpChoice == opt,
                                        onClick = { frpChoice = opt },
                                        label = opt,
                                        accent = sem.danger,
                                    )
                                }
                            }
                            val pickedFrp = frpChoice
                            GlassButton(
                                onClick = {
                                    val target = pickedFrp ?: return@GlassButton
                                    val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                                    // C11: Pass frpPart = null when only one exists; pass explicit target when ambiguous/absent.
                                    val overridePart = if (frpSingleDetected && ((hasFrp && target == "frp") || (hasPersist && target == "persist"))) {
                                        null
                                    } else {
                                        target
                                    }
                                    onRequestPlan("frp-reset ($target)", overridePart) { l, dir ->
                                        SessionArgs.frpReset(
                                            l,
                                            dir,
                                            "${SessionArgs.meta(dir)}/${target}-before-$ts.img",
                                            flashEnding,
                                            options,
                                        )
                                    }
                                },
                                enabled = !busy && pickedFrp != null,
                                accent = sem.danger,
                                contentColor = sem.onDanger,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = if (pickedFrp != null) "Review Plan: FRP Reset ($pickedFrp)"
                                    else "Select frp or persist above",
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }

                        // Repartition XML (+ Export Current XML & Validation Preview)
                        GlassCard(accent = sem.danger) {
                            FlashCardHeader(
                                title = "Repartition from XML",
                                subtitle = "Export current XML, edit a copy, then validate & plan",
                                icon = Icons.Rounded.TableRows,
                                accent = sem.danger,
                                badge = planUi.xmlPreview?.takeIf { it.ok }?.let { UserMessages.plural(it.entryCount, "part") },
                                badgeAccent = sem.warning,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                GlassOutlinedButton(
                                    onClick = {
                                        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                                        onRunReadOnly("Export partition XML") { l, dir ->
                                            SessionArgs.exportPartitionXml(
                                                l,
                                                dir,
                                                "${SessionArgs.meta(dir)}/partitions-$ts.xml",
                                                readEnding,
                                                options,
                                            )
                                        }
                                    },
                                    enabled = !busy && loaders.hasActiveLoader,
                                ) {
                                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(5.dp))
                                    Text("${armPrefix}Export current XML")
                                }
                                GlassOutlinedButton(
                                    onClick = { xmlPicker.launch(arrayOf("text/xml", "application/xml", "*/*")) },
                                    enabled = !planUi.busy,
                                ) {
                                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(5.dp))
                                    Text("Pick partition XML…")
                                }
                                if (planUi.stagedXml != null) {
                                    TextButton(onClick = app.plans::clearStagedXml, enabled = !planUi.busy) {
                                        Text("Clear XML")
                                    }
                                }
                            }
                            if (exportedXmlFiles.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    exportedXmlFiles.take(4).forEach { xmlFile ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "${xmlFile.name} (${formatBytes(xmlFile.length())})",
                                                fontFamily = FontFamily.Monospace,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Spacer(Modifier.size(8.dp))
                                            GlassOutlinedButton(
                                                onClick = {
                                                    pendingExportFile = xmlFile
                                                    saveXmlDoc.launch(xmlFile.name)
                                                },
                                                enabled = !exportingSingle,
                                            ) {
                                                Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                                                Spacer(Modifier.size(4.dp))
                                                Text("Save to Downloads")
                                            }
                                        }
                                    }
                                }
                            }
                            planUi.stagedXml?.let { xml ->
                                Mono("XML:    ${xml.displayName}\nSize:   ${formatBytes(xml.sizeBytes)}\nSHA256: ${xml.sha256}")
                            }
                            planUi.xmlPreview?.let { prev ->
                                if (prev.ok) {
                                    GlassBanner(accent = sem.warning) {
                                        Text(
                                            "Valid XML: ${UserMessages.plural(prev.entryCount, "partition")} — ${prev.partitionNames.take(12).joinToString(", ")}" +
                                                if (prev.partitionNames.size > 12) "…" else "",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                } else {
                                    GlassBanner(accent = sem.danger) {
                                        Text(
                                            prev.error ?: "Invalid XML",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sem.danger,
                                        )
                                    }
                                }
                            }
                            val xmlValid = planUi.stagedXml != null && planUi.xmlPreview?.ok != false
                            GlassButton(
                                onClick = {
                                    val xml = planUi.stagedXml ?: return@GlassButton
                                    onRequestPlan("repartition (${xml.displayName})", null) { l, dir ->
                                        SessionArgs.repartition(l, dir, xml.file.absolutePath, flashEnding, options)
                                    }
                                },
                                enabled = !busy && xmlValid,
                                accent = sem.danger,
                                contentColor = sem.onDanger,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Review Plan: Repartition", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        if (busy) {
            Text(
                "A session or plan check is currently running.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FlashCardHeader(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    badge: String? = null,
    badgeAccent: Color? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconTile(icon = icon, accent = accent)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!badge.isNullOrBlank()) {
            GlassPill(accent = badgeAccent) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeAccent ?: MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
