package io.github.seuj09.spdhost.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import io.github.seuj09.spdhost.engine.formatBytes
import io.github.seuj09.spdhost.loader.LoaderState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_VISIBLE_PARTS = 40

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlashTab(
    app: SpdhostApp,
    dumps: DumpState,
    engine: EngineState,
    core: CoreProbe?,
    loaders: LoaderState,
    options: SessionOptions,
    planUi: PlanUiState,
    onGoToDevice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sem = LocalSpdhostColors.current
    val caps = core?.caps?.caps.orEmpty()
    val table = dumps.table
    val ending = options.ending

    var targetPart by rememberSaveable { mutableStateOf<String?>(null) }
    var partQuery by rememberSaveable { mutableStateOf("") }
    var showPartList by rememberSaveable { mutableStateOf(false) }

    var restoreFolderPath by rememberSaveable { mutableStateOf<String?>(null) }
    var writeSlotMode by rememberSaveable { mutableStateOf(SessionArgs.WriteSlotMode.AUTO) }

    var activeSlot by rememberSaveable { mutableStateOf(SessionArgs.Slot.A) }
    var activeBcb by rememberSaveable { mutableStateOf<SessionArgs.RebootTarget?>(null) }

    var safeErasePart by rememberSaveable { mutableStateOf<String?>(null) }
    var frpChoice by rememberSaveable { mutableStateOf<String?>(null) }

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

    val safeEraseOptions = table?.rows
        ?.map { it.name }
        ?.filter { it in EngineArgv.SAFE_ERASE_PARTS }
        .orEmpty()

    LaunchedEffect(table) {
        if (targetPart != null && targetPart !in writableParts) targetPart = null
        if (safeErasePart != null && safeErasePart !in safeEraseOptions) safeErasePart = null
        if (safeErasePart == null && safeEraseOptions.isNotEmpty()) safeErasePart = safeEraseOptions.first()
        val names = table?.names.orEmpty()
        val hasFrp = "frp" in names
        val hasPersist = "persist" in names
        frpChoice = when {
            hasFrp && hasPersist -> frpChoice?.takeIf { it == "frp" || it == "persist" } ?: "frp"
            hasFrp -> "frp"
            hasPersist -> "persist"
            else -> null
        }
    }

    val nonEmptyFolders = dumps.folders.filter { it.imageCount > 0 }
    LaunchedEffect(nonEmptyFolders) {
        if (restoreFolderPath == null || nonEmptyFolders.none { it.dir.absolutePath == restoreFolderPath }) {
            restoreFolderPath = nonEmptyFolders.firstOrNull()?.dir?.absolutePath
        }
    }

    val needsDeviceSetup = !loaders.hasActiveLoader || table == null
    val blockReason = when {
        engine.running -> "A session is currently running."
        planUi.busy -> planUi.status ?: "Working…"
        !loaders.hasActiveLoader -> "Pick a verified model or configure Custom Loaders on the Device tab first."
        "confirm-plan" !in caps -> "This core does not advertise confirm-plan."
        table == null -> "Read the partition table on the Device tab first (required to bind table-sha256)."
        else -> null
    }

    fun requestPlan(title: String, frpPart: String? = null, build: (List<String>, String) -> List<String>) {
        val dir = app.dumps.dir() ?: return
        val loaderArgs = runCatching {
            SessionArgs.activeLoaders(app.loaders.root.absolutePath, loaders, options)
        }.getOrElse {
            app.engine.refused(it.message ?: "loader error")
            return
        }
        val cmds = runCatching { build(loaderArgs, dir.absolutePath) }
            .getOrElse {
                app.engine.refused(it.message ?: "refused")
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
        if (planUi.busy) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(planUi.status ?: "Working…", fontWeight = FontWeight.Bold)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        planUi.error?.let { err ->
            Card(
                colors = CardDefaults.cardColors(containerColor = sem.dangerContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Plan refused / failed", fontWeight = FontWeight.Bold, color = sem.onDangerContainer)
                    Mono(err)
                    TextButton(onClick = app.plans::clearError) { Text("Dismiss") }
                }
            }
        }
        if (blockReason != null && !planUi.busy) {
            Card(
                colors = CardDefaults.cardColors(containerColor = sem.infoContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(blockReason, color = sem.onInfoContainer, style = MaterialTheme.typography.bodyMedium)
                    if (needsDeviceSetup) {
                        OutlinedButton(onClick = onGoToDevice) { Text("Go to Device tab") }
                    }
                }
            }
        }

        // Shared ending selector (synced with SessionOptionsRepo)
        Section("Ending after write") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SessionArgs.Ending.entries.forEach { en ->
                    FilterChip(
                        selected = ending == en,
                        onClick = { app.options.update { it.copy(ending = en) } },
                        label = { Text(en.label) },
                    )
                }
            }
            Text(
                "All writes run offline through `spdhost plan` first and execute strictly via single-use `--confirm-plan SHA`.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // 1. Single partition write-part
        Section("Flash Single Partition (write-part)") {
            Text(
                "Blocked from direct flash: misc, splloader, persist, frp, userdata. A/B pairs require explicit _a or _b.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { showPartList = !showPartList },
                    enabled = writableParts.isNotEmpty(),
                ) {
                    Text(targetPart?.let { "Target: $it" } ?: "Choose partition (${writableParts.size})")
                }
                OutlinedButton(
                    onClick = { imagePicker.launch(arrayOf("*/*")) },
                    enabled = !planUi.busy,
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Pick .img / .bin")
                }
            }
            if (showPartList && writableParts.isNotEmpty()) {
                OutlinedTextField(
                    value = partQuery,
                    onValueChange = { partQuery = it },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    label = { Text("Search partitions") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val filtered = writableParts.filter { partQuery.isBlank() || it.contains(partQuery, ignoreCase = true) }
                val visible = if (partQuery.isBlank()) filtered.take(MAX_VISIBLE_PARTS) else filtered
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    visible.forEach { p ->
                        FilterChip(
                            selected = targetPart == p,
                            onClick = { targetPart = p; showPartList = false },
                            label = { Text(p) },
                        )
                    }
                }
                val hiddenCount = filtered.size - visible.size
                if (hiddenCount > 0) {
                    Text(
                        "+$hiddenCount more partitions — type in Search above to filter",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            planUi.stagedImage?.let { img ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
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
            Button(
                onClick = {
                    val p = targetPart ?: return@Button
                    val img = planUi.stagedImage ?: return@Button
                    requestPlan("write-part $p") { l, dir ->
                        SessionArgs.writePart(l, dir, p, img.file.absolutePath, ending, table, options)
                    }
                },
                enabled = blockReason == null && targetPart != null && planUi.stagedImage != null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Review Plan: Flash ${targetPart ?: "partition"}")
            }
        }

        // 2. Flash Multiple Images (write-files)
        Section("Flash Multiple Images (write-files)") {
            Text(
                "Pick one or more partition images named after their target (e.g. boot_a.img, vbmeta_a.img). " +
                    "Each file is staged privately and SHA-256 bound in the review plan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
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
            Button(
                onClick = {
                    val batch = planUi.stagedBatch ?: return@Button
                    requestPlan("write-files (${batch.files.size} files)") { l, dir ->
                        SessionArgs.writeFiles(l, dir, batch.dir.absolutePath, ending, options)
                    }
                },
                enabled = blockReason == null && planUi.stagedBatch != null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Review Plan: Flash Batch (${planUi.stagedBatch?.files?.size ?: 0})")
            }
        }

        // 3. Restore Dump Folder (write-parts / -a / -b)
        Section("Restore Dump Folder (write-parts)") {
            if (nonEmptyFolders.isEmpty()) {
                Text(
                    "No saved dump folders with images found.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    nonEmptyFolders.forEach { f ->
                        FilterChip(
                            selected = restoreFolderPath == f.dir.absolutePath,
                            onClick = { restoreFolderPath = f.dir.absolutePath },
                            label = { Text("${f.name} (${f.imageCount})") },
                        )
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SessionArgs.WriteSlotMode.entries.forEach { m ->
                    FilterChip(
                        selected = writeSlotMode == m,
                        onClick = { writeSlotMode = m },
                        label = { Text(m.label) },
                    )
                }
            }
            Button(
                onClick = {
                    val srcDir = restoreFolderPath ?: return@Button
                    requestPlan("${writeSlotMode.cmd} (${srcDir.substringAfterLast('/')})") { l, dir ->
                        SessionArgs.writeParts(l, dir, srcDir, writeSlotMode, ending, options)
                    }
                },
                enabled = blockReason == null && restoreFolderPath != null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Review Plan: ${writeSlotMode.cmd}")
            }
        }

        // 4. Safe Wipe: cache / metadata (erase-part)
        Section("Safe Cache / Metadata Erase (erase-part)") {
            Text(
                "Strictly limited to cache or metadata partitions behind `--confirm-plan`. " +
                    "Never wipes userdata, persist, frp, misc, or boot.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (safeEraseOptions.isEmpty()) {
                Text(
                    if (table == null) "Read partition table first to detect cache/metadata."
                    else "Neither cache nor metadata was found in the saved partition table.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    safeEraseOptions.forEach { part ->
                        FilterChip(
                            selected = safeErasePart == part,
                            onClick = { safeErasePart = part },
                            label = { Text(part) },
                        )
                    }
                }
            }
            OutlinedButton(
                onClick = {
                    val part = safeErasePart ?: return@OutlinedButton
                    requestPlan("erase-part $part") { l, dir ->
                        SessionArgs.eraseSafePart(l, dir, part, ending, options)
                    }
                },
                enabled = blockReason == null && safeErasePart != null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("Review Plan: Erase ${safeErasePart ?: "cache/metadata"}")
            }
        }

        // 5. Slot & Reboot (ops set-active, ops misc-reboot)
        Section("Slot & Reboot (ops misc)") {
            Text("Set Active Slot", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SessionArgs.Slot.entries.forEach { s ->
                    FilterChip(
                        selected = activeSlot == s,
                        onClick = { activeSlot = s },
                        label = { Text(s.label) },
                    )
                }
            }
            Text("Optional BCB reboot after slot switch:", style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = activeBcb == null,
                    onClick = { activeBcb = null },
                    label = { Text("None (${ending.word})") },
                )
                SessionArgs.RebootTarget.entries.forEach { t ->
                    FilterChip(
                        selected = activeBcb == t,
                        onClick = { activeBcb = t },
                        label = { Text("BCB ${t.label}") },
                    )
                }
            }
            Button(
                onClick = {
                    requestPlan("set-active ${activeSlot.word}") { l, dir ->
                        SessionArgs.setActive(l, dir, activeSlot, ending, activeBcb, options)
                    }
                },
                enabled = blockReason == null && "ops-misc" in caps,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Review Plan: Set Active ${activeSlot.label}")
            }

            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Text("Reboot via misc BCB", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SessionArgs.RebootTarget.entries.forEach { target ->
                    OutlinedButton(
                        onClick = {
                            requestPlan("misc-reboot ${target.word}") { l, dir ->
                                SessionArgs.miscReboot(l, dir, target, options)
                            }
                        },
                        enabled = blockReason == null && "ops-misc" in caps,
                    ) {
                        Text("Reboot ${target.label}")
                    }
                }
            }
        }

        // 6. Dangerous Tools (verity, frp-reset, repartition)
        Card(
            colors = CardDefaults.cardColors(containerColor = sem.dangerContainer.copy(alpha = 0.55f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Warning, contentDescription = null, tint = sem.danger, modifier = Modifier.size(20.dp))
                    Text(
                        "Dangerous Tools (requires typing 'dangerous' in review)",
                        style = MaterialTheme.typography.titleMedium,
                        color = sem.danger,
                    )
                }

                // dm-verity
                Text("dm-verity (vbmeta byte 0x7B; backs up vbmeta to meta/ first)", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            requestPlan("verity 0 (disable)") { l, dir ->
                                SessionArgs.verity(l, dir, SessionArgs.meta(dir), enable = false, ending = ending, options = options)
                            }
                        },
                        enabled = blockReason == null,
                        colors = ButtonDefaults.buttonColors(containerColor = sem.danger, contentColor = sem.onDanger),
                    ) { Text("Disable Verity (0)") }
                    OutlinedButton(
                        onClick = {
                            requestPlan("verity 1 (enable)") { l, dir ->
                                SessionArgs.verity(l, dir, SessionArgs.meta(dir), enable = true, ending = ending, options = options)
                            }
                        },
                        enabled = blockReason == null,
                    ) { Text("Enable Verity (1)") }
                }

                HorizontalDivider()

                // FRP Reset
                Text("FRP Reset (backs up partition first, then erases)", style = MaterialTheme.typography.labelLarge)
                val names = table?.names.orEmpty()
                val hasBothFrp = "frp" in names && "persist" in names
                if (hasBothFrp) {
                    Text("Both 'frp' and 'persist' exist in the table; choose explicitly:", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("frp", "persist").forEach { opt ->
                            FilterChip(
                                selected = frpChoice == opt,
                                onClick = { frpChoice = opt },
                                label = { Text(opt) },
                            )
                        }
                    }
                } else if (frpChoice == null && table != null) {
                    Text("Neither 'frp' nor 'persist' found in saved partition table.", style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    onClick = {
                        val chosen = frpChoice ?: return@Button
                        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                        requestPlan("frp-reset ($chosen)", frpPart = chosen) { l, dir ->
                            SessionArgs.frpReset(l, dir, "${SessionArgs.meta(dir)}/${chosen}-before-$ts.img", ending, options)
                        }
                    },
                    enabled = blockReason == null && frpChoice != null,
                    colors = ButtonDefaults.buttonColors(containerColor = sem.danger, contentColor = sem.onDanger),
                ) {
                    Text("Review Plan: FRP Reset${frpChoice?.let { " ($it)" } ?: ""}")
                }

                HorizontalDivider()

                // Repartition XML
                Text("Repartition from XML", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { xmlPicker.launch(arrayOf("text/xml", "application/xml", "*/*")) },
                        enabled = !planUi.busy,
                    ) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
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
                Button(
                    onClick = {
                        val xml = planUi.stagedXml ?: return@Button
                        requestPlan("repartition (${xml.displayName})") { l, dir ->
                            SessionArgs.repartition(l, dir, xml.file.absolutePath, ending, options)
                        }
                    },
                    enabled = blockReason == null && planUi.stagedXml != null,
                    colors = ButtonDefaults.buttonColors(containerColor = sem.danger, contentColor = sem.onDanger),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Review Plan: Repartition")
                }
            }
        }
    }
}
