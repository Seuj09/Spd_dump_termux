package io.github.seuj09.spdhost.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.SpdhostApp
import io.github.seuj09.spdhost.dump.DumpState
import io.github.seuj09.spdhost.engine.CoreProbe
import io.github.seuj09.spdhost.engine.EngineArgv
import io.github.seuj09.spdhost.engine.EngineState
import io.github.seuj09.spdhost.engine.PlanUiState
import io.github.seuj09.spdhost.engine.SessionArgs
import io.github.seuj09.spdhost.engine.SessionOptions
import io.github.seuj09.spdhost.engine.UnlockState
import io.github.seuj09.spdhost.engine.formatBytes
import io.github.seuj09.spdhost.loader.LoaderState
import io.github.seuj09.spdhost.usb.UsbState
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_VISIBLE_PARTS = 40
private val FLASH_PANELS = listOf("Flash", "System", "Danger")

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
    onStart: (List<String>, String?) -> Unit,
    onOpenUnlockWizard: () -> Unit,
    onGoToDevice: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sem = LocalSpdhostColors.current
    val caps = core?.caps?.caps.orEmpty()
    val table = dumps.table
    val ending = options.ending
    val isLiveUsb = usb is UsbState.Opened
    val armPrefix = if (isLiveUsb) "" else "Arm: "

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
    var frpChoice by rememberSaveable { mutableStateOf("frp") }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { app.plans.stageImage(it) }
    }
    val batchImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) app.plans.stageBatchImages(uris)
    }
    val xmlPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { app.plans.stageXml(it) }
    }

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

    // Auto-fill target partition from staged image filename (e.g. boot_a.img -> boot_a) when valid.
    LaunchedEffect(planUi.stagedImage?.file?.absolutePath) {
        val img = planUi.stagedImage ?: return@LaunchedEffect
        val stem = stemFromFilename(img.displayName)
        if (stem.isNotEmpty() && EngineArgv.writePartNameOk(stem) && !SessionArgs.isUnsuffixedAbPair(stem, table)) {
            targetPartInput = stem
        }
    }

    LaunchedEffect(hasFrp, hasPersist) {
        if (hasFrp && !hasPersist) frpChoice = "frp"
        else if (hasPersist && !hasFrp) frpChoice = "persist"
    }

    val nonEmptyFolders = dumps.folders.filter { it.imageCount > 0 }
    LaunchedEffect(nonEmptyFolders) {
        if (restoreFolderPath == null || nonEmptyFolders.none { it.dir.absolutePath == restoreFolderPath }) {
            restoreFolderPath = nonEmptyFolders.firstOrNull()?.dir?.absolutePath
        }
    }

    val hasStateTable = dumps.hasStateTable
    val busy = engine.running || planUi.busy
    val canPlan = !busy && loaders.hasActiveLoader && "confirm-plan" in caps && hasStateTable

    fun runOrArmReadOnly(label: String, build: (List<String>, String) -> List<String>) {
        val dir = app.dumps.dir() ?: return
        val loaderArgs = runCatching {
            SessionArgs.activeLoaders(app.loaders.root.absolutePath, loaders, options)
        }.getOrElse {
            app.engine.refused(it.message ?: "Pick a model or Custom Loaders first")
            return
        }
        runCatching { build(loaderArgs, dir.absolutePath) }
            .onSuccess { cmds ->
                if (isLiveUsb) onStart(cmds, null)
                else {
                    app.arm.arm(label, cmds)
                    onNotify("Armed: $label — hold boot key and plug OTG")
                }
            }
            .onFailure { app.engine.refused(it.message ?: "Refused") }
    }

    fun requestPlan(title: String, frpPart: String? = null, build: (List<String>, String) -> List<String>) {
        if (!loaders.hasActiveLoader) {
            onNotify("Pick a model or Custom Loaders on the Device tab first")
            return
        }
        if (!hasStateTable) {
            onNotify("Tap 'Read & Arm Partition Table' at the top first")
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
                                "Finish Step 6 Restore in the Bootloader Unlock wizard before rebooting Android.",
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
            GlassCard(contentPadding = 14.dp) {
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

        // 4. Inline readiness banner — never forces hunting across tabs
        if (!loaders.hasActiveLoader || !hasStateTable || "confirm-plan" !in caps) {
            GlassBanner(accent = sem.info) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val msg = when {
                        !loaders.hasActiveLoader ->
                            "Select a phone model or Custom Loaders on the Device tab before flashing."
                        "confirm-plan" !in caps ->
                            "This native core build does not report confirm-plan support."
                        else ->
                            "Read your phone's partition table once so every write is verified against its real layout. You can still pick files and configure targets below now."
                    }
                    Text(msg, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!loaders.hasActiveLoader) {
                            GlassButton(onClick = onGoToDevice) { Text("Go to Device tab") }
                        } else if (!hasStateTable) {
                            GlassButton(
                                onClick = {
                                    runOrArmReadOnly("Read partition table") { l, dir ->
                                        SessionArgs.parts(l, dir, ending, options)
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
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(130)) },
            label = "flashHubPanel",
        ) { panel ->
            when (panel) {
                0 -> {
                    // ==================== PANEL 0: FLASH ====================
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        // Ending selector strip
                        GlassCard(contentPadding = 14.dp) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GlassSectionLabel("After Write")
                                if (table != null) {
                                    GlassPill(accent = sem.success) {
                                        Text(
                                            "${table.rows.size} parts",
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
                                        selected = ending == en,
                                        onClick = { app.options.update { it.copy(ending = en) } },
                                        label = en.label,
                                    )
                                }
                            }
                        }

                        // Single Partition (write-part)
                        GlassCard(contentPadding = 16.dp) {
                            FlashCardHeader(
                                title = "Flash Single Partition",
                                subtitle = "write-part · filename auto-fills target",
                                icon = Icons.Rounded.FlashOn,
                                accent = MaterialTheme.colorScheme.primary,
                                badge = if (planUi.stagedImage != null) "Staged" else null,
                                badgeAccent = sem.success,
                            )
                            Text(
                                "Pick an image and choose or type the target partition. Blocked from direct flash: misc, splloader, persist, frp, userdata. A/B slots require _a or _b.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                placeholder = "e.g. boot_a, vbmeta_a, recovery",
                                trailingIcon = if (targetPartInput.isNotEmpty()) {
                                    {
                                        TextButton(onClick = { targetPartInput = "" }) { Text("Clear") }
                                    }
                                } else null,
                            )
                            targetError?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = sem.danger)
                            }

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
                                    shape = GlassInnerShape,
                                    border = glassSpecularBorder(),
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
                                    requestPlan("write-part $cleanTarget") { l, dir ->
                                        SessionArgs.writePart(l, dir, cleanTarget, img.file.absolutePath, ending, table, options)
                                    }
                                },
                                enabled = !busy && cleanTarget.isNotEmpty() && targetError == null && planUi.stagedImage != null,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Review Plan: Flash ${cleanTarget.ifEmpty { "partition" }}", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        // Batch Flash (write-files)
                        GlassCard(contentPadding = 16.dp) {
                            FlashCardHeader(
                                title = "Batch Flash Images",
                                subtitle = "write-files · targets matched by filename",
                                icon = Icons.Rounded.Layers,
                                accent = sem.info,
                                badge = planUi.stagedBatch?.let { "${it.files.size} files" },
                                badgeAccent = sem.info,
                            )
                            Text(
                                "Pick one or more images named after their target partition (e.g. boot_a.img, vbmeta_a.img).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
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
                                        appendLine("Staged ${batch.files.size} file(s) · ${formatBytes(batch.totalBytes)}")
                                        batch.files.forEach { f ->
                                            appendLine("  ${f.displayName} (${formatBytes(f.sizeBytes)}) ${f.sha256.take(12)}…")
                                        }
                                    }.trimEnd()
                                )
                            }
                            GlassButton(
                                onClick = {
                                    val batch = planUi.stagedBatch ?: return@GlassButton
                                    requestPlan("write-files (${batch.files.size} files)") { l, dir ->
                                        SessionArgs.writeFiles(l, dir, batch.dir.absolutePath, ending, options)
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
                        GlassCard(contentPadding = 16.dp) {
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
                                    requestPlan("${writeSlotMode.cmd} (${srcDir.substringAfterLast('/')})") { l, dir ->
                                        SessionArgs.writeParts(l, dir, srcDir, writeSlotMode, ending, options)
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
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        // 2-column Bento Power Control row
                        GlassSectionLabel("Power Control")
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            BentoActionTile(
                                title = "Reboot System",
                                subtitle = if (isLiveUsb) "Boot into Android" else "Arm: reboot Android",
                                icon = Icons.Rounded.RestartAlt,
                                accent = sem.success,
                                enabled = !busy && loaders.hasActiveLoader,
                                badge = if (isLiveUsb) "Live" else "Arm",
                                onClick = {
                                    runOrArmReadOnly("Reboot to system") { l, _ ->
                                        SessionArgs.powerControl(l, SessionArgs.Ending.RESET, options)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                            BentoActionTile(
                                title = "Power Off",
                                subtitle = if (isLiveUsb) "Shut down device" else "Arm: power off",
                                icon = Icons.Rounded.PowerSettingsNew,
                                accent = sem.info,
                                enabled = !busy && loaders.hasActiveLoader,
                                badge = if (isLiveUsb) "Live" else "Arm",
                                onClick = {
                                    runOrArmReadOnly("Power off") { l, _ ->
                                        SessionArgs.powerControl(l, SessionArgs.Ending.POWER_OFF, options)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }

                        // Slot & Misc Reboot card
                        GlassCard(contentPadding = 16.dp) {
                            FlashCardHeader(
                                title = "Slot & Misc Reboot",
                                subtitle = "ops set-active A/B · BCB reboot",
                                icon = Icons.Rounded.SwapHoriz,
                                accent = MaterialTheme.colorScheme.primary,
                                badge = if ("ops-misc" in caps) "ops-misc" else null,
                            )
                            GlassSectionLabel("Set Active Slot (A/B)")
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
                                    label = "None (${ending.word})",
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
                                    requestPlan("set-active ${activeSlot.word}") { l, dir ->
                                        SessionArgs.setActive(l, dir, activeSlot, ending, activeBcb, options)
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SessionArgs.RebootTarget.entries.forEach { target ->
                                    GlassOutlinedButton(
                                        onClick = {
                                            requestPlan("misc-reboot ${target.word}") { l, dir ->
                                                SessionArgs.miscReboot(l, dir, target, options)
                                            }
                                        },
                                        enabled = !busy && "ops-misc" in caps,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text("Reboot ${target.label}")
                                    }
                                }
                            }
                        }

                        // Guarded Partition Erase (erase-part)
                        GlassCard(contentPadding = 16.dp) {
                            FlashCardHeader(
                                title = "Guarded Partition Erase",
                                subtitle = "erase-part · protected targets refused",
                                icon = Icons.Rounded.CleaningServices,
                                accent = sem.warning,
                            )
                            Text(
                                "Quick wipe for cache/metadata, or enter any non-protected partition name. Permanently refuses persist, splloader, userdata, misc, and all.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                            )
                            eraseErr?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = sem.danger) }
                            val isSafeQuick = cleanErase in EngineArgv.SAFE_ERASE_PARTS
                            GlassOutlinedButton(
                                onClick = {
                                    requestPlan("erase-part $cleanErase") { l, dir ->
                                        SessionArgs.erasePart(l, dir, cleanErase, ending, table, options)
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

                        // Live Partition Size (part-size) + Offline pack-slot
                        GlassCard(contentPadding = 16.dp) {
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
                                GlassTextField(
                                    value = partSizeQuery,
                                    onValueChange = { partSizeQuery = it },
                                    label = "Partition name",
                                    placeholder = "boot_a, super, misc…",
                                    modifier = Modifier.weight(1f),
                                )
                                val q = partSizeQuery.trim()
                                GlassOutlinedButton(
                                    onClick = {
                                        runOrArmReadOnly("part-size $q") { l, dir ->
                                            SessionArgs.partSize(l, dir, q, ending, options)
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

                            GlassSectionLabel("Offline pack-slot Misc Image")
                            Text(
                                "Generates a standalone slot A/B misc image in your current dump folder without connecting a phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SessionArgs.Slot.entries.forEach { slot ->
                                    GlassOutlinedButton(
                                        onClick = {
                                            val dir = app.dumps.dir() ?: return@GlassOutlinedButton
                                            val out = File(dir, "misc-slot${slot.word}.img")
                                            app.plans.runPackSlot(slot, out) { ok, msg ->
                                                if (ok) app.dumps.refresh()
                                                onNotify(msg)
                                            }
                                        },
                                        enabled = !planUi.busy,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text("Pack Slot ${slot.word.uppercase(Locale.US)}")
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    // ==================== PANEL 2: DANGER ====================
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        GlassSectionLabel("High-Risk Device Operations")

                        // Highlighted crimson Bento hero tile for Bootloader Unlock Wizard
                        BentoActionTile(
                            title = "Bootloader Unlock Wizard",
                            subtitle = unlock.lockStatus?.summary
                                ?: "Check lock status & run guided unlock / splloader restore",
                            icon = Icons.Rounded.LockOpen,
                            accent = sem.danger,
                            badge = if (unlock.needsRestore) "Restore needed" else unlock.stage.label,
                            onClick = onOpenUnlockWizard,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        // Factory Reset (Recovery Wipe BCB)
                        GlassCard(accent = sem.danger, contentPadding = 16.dp) {
                            FlashCardHeader(
                                title = "Factory Reset (Recovery Wipe BCB)",
                                subtitle = "ops misc-reboot wipe · preserves persist",
                                icon = Icons.Rounded.DeleteForever,
                                accent = sem.danger,
                            )
                            Text(
                                "Backs up misc, writes the recovery --wipe_data BCB, verifies read-back, and reboots into recovery to format userdata (never erases persist).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            GlassButton(
                                onClick = {
                                    requestPlan("Factory Reset (misc-wipe)") { l, dir ->
                                        SessionArgs.factoryResetWipe(l, dir, options)
                                    }
                                },
                                enabled = !busy && "ops-misc" in caps,
                                accent = sem.danger,
                                contentColor = sem.onDanger,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Review Plan: Factory Reset (Wipe BCB)", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        // dm-verity
                        GlassCard(accent = sem.danger, contentPadding = 16.dp) {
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
                                        requestPlan("verity 0 (disable)") { l, dir ->
                                            SessionArgs.verity(
                                                l,
                                                dir,
                                                SessionArgs.meta(dir),
                                                enable = false,
                                                ending = ending,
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
                                        requestPlan("verity 1 (enable)") { l, dir ->
                                            SessionArgs.verity(
                                                l,
                                                dir,
                                                SessionArgs.meta(dir),
                                                enable = true,
                                                ending = ending,
                                                options = options,
                                            )
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f),
                                ) { Text("Enable (1)") }
                            }
                        }

                        // FRP Reset — always selectable (frp / persist)
                        GlassCard(accent = sem.danger, contentPadding = 16.dp) {
                            FlashCardHeader(
                                title = "FRP Reset",
                                subtitle = "backs up partition first, then erases",
                                icon = Icons.Rounded.Shield,
                                accent = sem.danger,
                                badge = frpChoice,
                                badgeAccent = sem.danger,
                            )
                            val frpHint = when {
                                hasFrp && hasPersist -> "Both frp and persist exist in your table — pick the one `ro.frp.pst` uses:"
                                hasFrp -> "Detected frp partition in table."
                                hasPersist -> "Detected persist partition in table."
                                table != null -> "Neither frp nor persist was named in the table; choose explicitly if needed:"
                                else -> "Choose target partition (read partition table above before running):"
                            }
                            Text(
                                frpHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                            GlassButton(
                                onClick = {
                                    val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                                    requestPlan("frp-reset ($frpChoice)", frpPart = frpChoice) { l, dir ->
                                        SessionArgs.frpReset(
                                            l,
                                            dir,
                                            "${SessionArgs.meta(dir)}/${frpChoice}-before-$ts.img",
                                            ending,
                                            options,
                                        )
                                    }
                                },
                                enabled = !busy,
                                accent = sem.danger,
                                contentColor = sem.onDanger,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Review Plan: FRP Reset ($frpChoice)", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        // Repartition XML (+ Export Current XML & Validation Preview)
                        GlassCard(accent = sem.danger, contentPadding = 16.dp) {
                            FlashCardHeader(
                                title = "Repartition from XML",
                                subtitle = "export current XML, validate & review plan",
                                icon = Icons.Rounded.TableRows,
                                accent = sem.danger,
                                badge = planUi.xmlPreview?.takeIf { it.ok }?.let { "${it.entryCount} parts" },
                                badgeAccent = sem.warning,
                            )
                            Text(
                                "Export the phone's current XML first, edit a copy, then pick it below to validate and plan.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                GlassOutlinedButton(
                                    onClick = {
                                        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                                        runOrArmReadOnly("Export partition XML") { l, dir ->
                                            SessionArgs.exportPartitionXml(
                                                l,
                                                dir,
                                                "${SessionArgs.meta(dir)}/partitions-$ts.xml",
                                                ending,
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
                            planUi.stagedXml?.let { xml ->
                                Mono("XML:    ${xml.displayName}\nSize:   ${formatBytes(xml.sizeBytes)}\nSHA256: ${xml.sha256}")
                            }
                            planUi.xmlPreview?.let { prev ->
                                if (prev.ok) {
                                    GlassBanner(accent = sem.warning) {
                                        Text(
                                            "Valid XML: ${prev.entryCount} partition(s) — ${prev.partitionNames.take(12).joinToString(", ")}" +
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
                                    requestPlan("repartition (${xml.displayName})") { l, dir ->
                                        SessionArgs.repartition(l, dir, xml.file.absolutePath, ending, options)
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

        if (!canPlan && loaders.hasActiveLoader && hasStateTable) {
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
