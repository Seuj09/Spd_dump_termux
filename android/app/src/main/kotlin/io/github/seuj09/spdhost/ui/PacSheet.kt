package io.github.seuj09.spdhost.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.seuj09.spdhost.dump.ExportRepo
import io.github.seuj09.spdhost.engine.PacRunner
import io.github.seuj09.spdhost.engine.formatBytes
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PacSheet(
    runner: PacRunner,
    exports: ExportRepo? = null,
    onNotify: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val sem = LocalSpdhostColors.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current
    val ui by runner.state.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var query by rememberSaveable { mutableStateOf("") }
    var selectedNames by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var exportingDir by remember { mutableStateOf(false) }
    var exportFeedback by rememberSaveable { mutableStateOf<String?>(null) }
    var exportFeedbackOk by rememberSaveable { mutableStateOf(true) }

    val pickPac = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { runner.importPac(it) }
    }
    val pickExportTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val dir = ui.extractedDir
        if (uri != null && dir != null && exports != null) {
            exportingDir = true
            exportFeedback = null
            exports.exportDirectory(uri, dir, dir.name) { ok, msg ->
                scope.launch {
                    exportingDir = false
                    exportFeedbackOk = ok
                    exportFeedback = msg
                    onNotify(msg)
                }
            }
        }
    }

    val extractable = remember(ui.info) {
        ui.info?.entries?.filter { it.extractable }.orEmpty()
    }
    LaunchedEffect(ui.stagedFile?.absolutePath) {
        selectedNames = emptyList()
        query = ""
        exportFeedback = null
    }
    LaunchedEffect(ui.extractedDir?.absolutePath) {
        exportFeedback = null
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = shapes.sheet,
        containerColor = glassSheetContainerColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    GlassIconTile(
                        icon = Icons.Rounded.Archive,
                        accent = sem.info,
                    )
                    Text(
                        text = "Firmware .pac Extractor",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                GlassOutlinedButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text("Done", style = MaterialTheme.typography.labelLarge)
                }
            }

            Text(
                "Inspect, CRC-check, and extract FDL1/FDL2, boot, vbmeta, or partition XML offline.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassButton(
                    onClick = { pickPac.launch(arrayOf("*/*")) },
                    enabled = !ui.busy,
                ) {
                    Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(
                        text = if (ui.stagedFile == null) "Pick .pac file…" else "Pick another .pac…",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (ui.stagedFile != null) {
                    GlassOutlinedButton(
                        onClick = { runner.clearStagedPac() },
                        enabled = !ui.busy,
                        accent = sem.danger,
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Clear")
                    }
                }
            }

            if (ui.busy) {
                Text(
                    ui.status ?: "Working…",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            ui.error?.let { err ->
                GlassBanner(accent = sem.danger) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Extraction error", fontWeight = FontWeight.SemiBold, color = sem.danger)
                        Mono(err)
                        TextButton(onClick = runner::clearError) { Text("Dismiss") }
                    }
                }
            }

            ui.info?.let { info ->
                GlassCard(shape = shapes.inner, contentPadding = 12.dp) {
                    Text(
                        ui.displayName ?: "firmware.pac",
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Mono(
                        buildString {
                            if (info.product.isNotBlank()) appendLine("product   ${info.product}")
                            if (info.firmware.isNotBlank()) appendLine("firmware  ${info.firmware}")
                            if (info.version.isNotBlank()) appendLine("version   ${info.version}")
                            appendLine("size      ${formatBytes(info.sizeBytes)}")
                            appendLine("files     ${extractable.size} extractable (${info.entries.size} total)")
                            if (info.headCrcLine.isNotBlank()) appendLine(info.headCrcLine)
                        }.trimEnd()
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GlassOutlinedButton(
                        onClick = runner::checkPac,
                        enabled = !ui.busy,
                    ) {
                        Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Verify CRCs")
                    }
                    GlassButton(
                        onClick = { runner.extractEntries(selectedNames) },
                        enabled = !ui.busy && extractable.isNotEmpty(),
                    ) {
                        Text(
                            text = if (selectedNames.isEmpty()) "Extract All (${extractable.size})"
                            else "Extract Selected (${selectedNames.size})",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                ui.checkResult?.let { chk ->
                    val accent = if (chk.ok) sem.success else sem.danger
                    GlassBanner(accent = accent) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                if (chk.ok) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(18.dp),
                            )
                            Column {
                                Text(
                                    if (chk.ok) "PAC header & data CRC OK" else "PAC CRC mismatch or error",
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Mono(chk.rawOutput)
                            }
                        }
                    }
                }

                ui.extractedDir?.let { dir ->
                    GlassBanner(accent = sem.success) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Extracted ${UserMessages.plural(ui.extractedFiles.size, "file")}",
                                fontWeight = FontWeight.SemiBold,
                                color = sem.success,
                            )
                            Mono(dir.absolutePath)
                            if (exportingDir) {
                                Text(
                                    "Exporting extracted files to folder…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                            exportFeedback?.let { fb ->
                                Text(
                                    text = fb,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = if (exportFeedbackOk) sem.success else sem.danger,
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (exports != null) {
                                    GlassButton(
                                        onClick = { pickExportTree.launch(null) },
                                        enabled = !ui.busy && !exportingDir,
                                    ) {
                                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.size(6.dp))
                                        Text("Export Extracted to Folder (SAF)", fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                GlassOutlinedButton(
                                    onClick = {
                                        copyToClipboard(ctx, "Extracted PAC folder", dir.absolutePath)
                                        onNotify("Extracted folder path copied")
                                    },
                                    enabled = !exportingDir,
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Copy output path")
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(
                    color = if (style == UiStyle.MINIMAL_OBSIDIAN) exp.surfaceBorder else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                )

                GlassSectionLabel("ENTRIES (${extractable.size})")

                GlassTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = "Search .pac entries",
                    placeholder = "FDL, boot, vbmeta, xml…",
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Search,
                    ),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                            }
                        }
                    } else null,
                    singleLine = true,
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlassOutlinedButton(
                        onClick = { selectedNames = extractable.map { it.name } },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) { Text("Select all", style = MaterialTheme.typography.labelMedium) }
                    GlassOutlinedButton(
                        onClick = {
                            selectedNames = extractable.filter {
                                val l = it.name.lowercase(Locale.US)
                                val id = it.id.lowercase(Locale.US)
                                "fdl" in l || "fdl" in id || l.endsWith(".xml")
                            }.map { it.name }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) { Text("FDL + XML", style = MaterialTheme.typography.labelMedium) }
                    GlassOutlinedButton(
                        onClick = { selectedNames = emptyList() },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) { Text("Clear", style = MaterialTheme.typography.labelMedium) }
                }

                val filtered = remember(extractable, query) {
                    val q = query.trim()
                    if (q.isEmpty()) extractable
                    else extractable.filter { e ->
                        e.name.contains(q, ignoreCase = true) || e.id.contains(q, ignoreCase = true)
                    }
                }

                Surface(
                    color = if (style == UiStyle.MINIMAL_OBSIDIAN) exp.canvas else sem.monoSurface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = shapes.inner,
                    border = if (style == UiStyle.MINIMAL_OBSIDIAN) BorderStroke(1.dp, exp.surfaceBorder) else null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(6.dp)) {
                        if (filtered.isEmpty()) {
                            Text(
                                text = "No entries match \"$query\".",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(8.dp),
                            )
                        } else {
                            filtered.forEach { e ->
                                val checked = e.name in selectedNames
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { on ->
                                            selectedNames = if (on) selectedNames + e.name else selectedNames - e.name
                                        },
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            e.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            buildString {
                                                append(e.id)
                                                append(" · ")
                                                append(formatBytes(e.sizeBytes))
                                                e.addr?.let { append(" · $it") }
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
