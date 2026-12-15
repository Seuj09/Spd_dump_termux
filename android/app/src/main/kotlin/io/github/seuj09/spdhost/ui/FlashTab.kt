package io.github.seuj09.spdhost.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.SpdhostApp
import io.github.seuj09.spdhost.dump.DumpState
import io.github.seuj09.spdhost.engine.CoreProbe
import io.github.seuj09.spdhost.engine.EngineArgv
import io.github.seuj09.spdhost.engine.EngineState
import io.github.seuj09.spdhost.engine.PlanUiState
import io.github.seuj09.spdhost.engine.SessionArgs
import io.github.seuj09.spdhost.engine.formatBytes
import io.github.seuj09.spdhost.loader.LoaderState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlashTab(
    app: SpdhostApp,
    dumps: DumpState,
    engine: EngineState,
    core: CoreProbe?,
    loaders: LoaderState,
    planUi: PlanUiState,
    modifier: Modifier = Modifier,
) {
    val caps = core?.caps?.caps.orEmpty()
    val pair = loaders.selected
    val ix = loaders.index
    val table = dumps.table

    var ending by rememberSaveable { mutableStateOf(SessionArgs.Ending.RESET) }
    var targetPart by rememberSaveable { mutableStateOf<String?>(null) }
    var partQuery by rememberSaveable { mutableStateOf("") }
    var showPartList by rememberSaveable { mutableStateOf(false) }

    var restoreFolderPath by rememberSaveable { mutableStateOf<String?>(null) }
    var writeSlotMode by rememberSaveable { mutableStateOf(SessionArgs.WriteSlotMode.AUTO) }

    var activeSlot by rememberSaveable { mutableStateOf(SessionArgs.Slot.A) }
    var activeBcb by rememberSaveable { mutableStateOf<SessionArgs.RebootTarget?>(null) }

    var frpChoice by rememberSaveable { mutableStateOf<String?>(null) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { app.plans.stageImage(it) }
    }
    val xmlPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { app.plans.stageXml(it) }
    }

    val writableParts = table?.rows
        ?.map { it.name }
        ?.filter { EngineArgv.writePartNameOk(it) && !SessionArgs.isUnsuffixedAbPair(it, table) }
        .orEmpty()

    LaunchedEffect(table) {
        if (targetPart != null && targetPart !in writableParts) targetPart = null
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

    val blockReason = when {
        engine.running -> "A session is currently running."
        planUi.busy -> planUi.status ?: "Working…"
        pair == null || ix == null -> "Pick a verified model on the Device tab first."
        "confirm-plan" !in caps -> "This core does not advertise confirm-plan."
        table == null -> "Read the partition table on the Device tab first (required to bind table-sha256)."
        else -> null
    }

    fun requestPlan(title: String, frpPart: String? = null, build: (List<String>, String) -> List<String>) {
        val dir = app.dumps.dir() ?: return
        val loaderArgs = runCatching { SessionArgs.loaders(app.loaders.root.absolutePath, ix!!, pair!!) }
            .getOrElse { app.engine.refused(it.message ?: "loader error"); return }
        val cmds = runCatching { build(loaderArgs, dir.absolutePath) }
            .getOrElse { app.engine.refused(it.message ?: "refused"); return }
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
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Plan refused / failed", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                    Mono(err)
                    TextButton(onClick = app.plans::clearError) { Text("Dismiss") }
                }
            }
        }
        if (blockReason != null && !planUi.busy) {
            Card(Modifier.fillMaxWidth()) {
                Text(blockReason, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // Shared ending selector for writes that accept trailing reset / power-off.
        Section("Ending after write") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SessionArgs.Ending.entries.forEach { en ->
                    FilterChip(
                        selected = ending == en,
                        onClick = { ending = en },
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    Text("Pick .img / .bin")
                }
            }
            if (showPartList && writableParts.isNotEmpty()) {
                OutlinedTextField(
                    value = partQuery,
                    onValueChange = { partQuery = it },
                    label = { Text("Filter partitions") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val filtered = writableParts.filter { partQuery.isBlank() || it.contains(partQuery, ignoreCase = true) }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    filtered.take(40).forEach { p ->
                        FilterChip(
                            selected = targetPart == p,
                            onClick = { targetPart = p; showPartList = false },
                            label = { Text(p) },
                        )
                    }
                }
            }
            planUi.stagedImage?.let { img ->
                Mono("Staged: ${img.displayName}\nSize:   ${formatBytes(img.sizeBytes)}\nSHA256: ${img.sha256}")
            }
            Button(
                onClick = {
                    val p = targetPart ?: return@Button
                    val img = planUi.stagedImage ?: return@Button
                    requestPlan("write-part $p") { l, dir ->
                        SessionArgs.writePart(l, dir, p, img.file.absolutePath, ending, table)
                    }
                },
                enabled = blockReason == null && targetPart != null && planUi.stagedImage != null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Review Plan: Flash ${targetPart ?: "partition"}")
            }
        }

        // 2. Restore Dump Folder (write-parts / -a / -b)
        Section("Restore Dump Folder (write-parts)") {
            if (nonEmptyFolders.isEmpty()) {
                Text("No saved dump folders with images found.", style = MaterialTheme.typography.bodySmall)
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
                        SessionArgs.writeParts(l, dir, srcDir, writeSlotMode, ending)
                    }
                },
                enabled = blockReason == null && restoreFolderPath != null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Review Plan: ${writeSlotMode.cmd}")
            }
        }

        // 3. Slot & Reboot (ops set-active, ops misc-reboot)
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
                        SessionArgs.setActive(l, dir, activeSlot, ending, activeBcb)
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
                                SessionArgs.miscReboot(l, dir, target)
                            }
                        },
                        enabled = blockReason == null && "ops-misc" in caps,
                    ) {
                        Text("Reboot ${target.label}")
                    }
                }
            }
        }

        // 4. Dangerous Tools (verity, frp-reset, repartition)
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Dangerous Tools (requires typing 'dangerous' in review)", style = MaterialTheme.typography.titleMedium, color = Color(0xFFC62828))

                // dm-verity
                Text("dm-verity (vbmeta byte 0x7B; backs up vbmeta to meta/ first)", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            requestPlan("verity 0 (disable)") { l, dir ->
                                SessionArgs.verity(l, dir, SessionArgs.meta(dir), enable = false, ending = ending)
                            }
                        },
                        enabled = blockReason == null,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                    ) { Text("Disable Verity (0)") }
                    OutlinedButton(
                        onClick = {
                            requestPlan("verity 1 (enable)") { l, dir ->
                                SessionArgs.verity(l, dir, SessionArgs.meta(dir), enable = true, ending = ending)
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
                            SessionArgs.frpReset(l, dir, "${SessionArgs.meta(dir)}/${chosen}-before-$ts.img", ending)
                        }
                    },
                    enabled = blockReason == null && frpChoice != null,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                ) {
                    Text("Review Plan: FRP Reset${frpChoice?.let { " ($it)" } ?: ""}")
                }

                HorizontalDivider()

                // Repartition XML
                Text("Repartition from XML", style = MaterialTheme.typography.labelLarge)
                OutlinedButton(
                    onClick = { xmlPicker.launch(arrayOf("text/xml", "application/xml", "*/*")) },
                    enabled = !planUi.busy,
                ) {
                    Text("Pick partition XML…")
                }
                planUi.stagedXml?.let { xml ->
                    Mono("XML:    ${xml.displayName}\nSize:   ${formatBytes(xml.sizeBytes)}\nSHA256: ${xml.sha256}")
                }
                Button(
                    onClick = {
                        val xml = planUi.stagedXml ?: return@Button
                        requestPlan("repartition (${xml.displayName})") { l, dir ->
                            SessionArgs.repartition(l, dir, xml.file.absolutePath, ending)
                        }
                    },
                    enabled = blockReason == null && planUi.stagedXml != null,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Review Plan: Repartition")
                }
            }
        }
    }
}
