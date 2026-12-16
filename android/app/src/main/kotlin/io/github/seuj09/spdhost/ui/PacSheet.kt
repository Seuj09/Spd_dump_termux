package io.github.seuj09.spdhost.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.seuj09.spdhost.engine.PacRunner
import io.github.seuj09.spdhost.engine.formatBytes
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PacSheet(
    runner: PacRunner,
    onNotify: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val sem = LocalSpdhostColors.current
    val ui by runner.state.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var query by rememberSaveable { mutableStateOf("") }
    var selectedNames by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }

    val pickPac = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { runner.importPac(it) }
    }

    val extractable = ui.info?.entries?.filter { it.extractable }.orEmpty()
    LaunchedEffect(ui.stagedFile?.absolutePath) {
        selectedNames = emptyList()
        query = ""
    }

    val isAmoled = LocalIsAmoled.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (isAmoled) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Offline .pac Extractor", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onDismiss) { Text("Done") }
            }

            Text(
                "Inspect, CRC-check, and extract FDL1/FDL2, boot, vbmeta, or partition XML directly from stock .pac firmware (offline via libspdhost.so unpac).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { pickPac.launch(arrayOf("*/*")) },
                    enabled = !ui.busy,
                ) {
                    Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(if (ui.stagedFile == null) "Pick .pac file…" else "Pick another .pac…")
                }
                if (ui.stagedFile != null) {
                    OutlinedButton(
                        onClick = { runner.clearStagedPac() },
                        enabled = !ui.busy,
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Clear")
                    }
                }
            }

            if (ui.busy) {
                Text(ui.status ?: "Working…", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            ui.error?.let { err ->
                Surface(
                    color = sem.dangerContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("unpac error", fontWeight = FontWeight.Bold, color = sem.onDangerContainer)
                        Mono(err)
                        TextButton(onClick = runner::clearError) { Text("Dismiss") }
                    }
                }
            }

            ui.info?.let { info ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(ui.displayName ?: "firmware.pac", fontWeight = FontWeight.Bold)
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
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = runner::checkPac,
                        enabled = !ui.busy,
                    ) {
                        Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Verify CRCs")
                    }
                    Button(
                        onClick = { runner.extractEntries(selectedNames) },
                        enabled = !ui.busy && extractable.isNotEmpty(),
                    ) {
                        Text(
                            if (selectedNames.isEmpty()) "Extract All (${extractable.size})"
                            else "Extract Selected (${selectedNames.size})"
                        )
                    }
                }

                ui.checkResult?.let { chk ->
                    Surface(
                        color = if (chk.ok) sem.successContainer else sem.dangerContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                if (chk.ok) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = if (chk.ok) sem.onSuccessContainer else sem.onDangerContainer,
                                modifier = Modifier.size(18.dp),
                            )
                            Column {
                                Text(
                                    if (chk.ok) "PAC header & data CRC OK" else "PAC CRC mismatch or error",
                                    fontWeight = FontWeight.Bold,
                                    color = if (chk.ok) sem.onSuccessContainer else sem.onDangerContainer,
                                )
                                Mono(chk.rawOutput)
                            }
                        }
                    }
                }

                ui.extractedDir?.let { dir ->
                    Surface(
                        color = sem.successContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "Extracted ${ui.extractedFiles.size} file(s)",
                                fontWeight = FontWeight.Bold,
                                color = sem.onSuccessContainer,
                            )
                            Mono(dir.absolutePath)
                            OutlinedButton(onClick = {
                                copyToClipboard(ctx, "Extracted PAC folder", dir.absolutePath)
                                onNotify("Extracted folder path copied")
                            }) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Copy output path")
                            }
                        }
                    }
                }

                HorizontalDivider()

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    label = { Text("Search .pac entries (FDL, boot, vbmeta, xml…)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { selectedNames = extractable.map { it.name } }) { Text("Select all") }
                    TextButton(onClick = {
                        selectedNames = extractable.filter {
                            val l = it.name.lowercase(Locale.US)
                            val id = it.id.lowercase(Locale.US)
                            "fdl" in l || "fdl" in id || l.endsWith(".xml")
                        }.map { it.name }
                    }) { Text("FDL + XML") }
                    TextButton(onClick = { selectedNames = emptyList() }) { Text("Clear") }
                }

                val filtered = extractable.filter { e ->
                    query.isBlank() ||
                        e.name.contains(query, ignoreCase = true) ||
                        e.id.contains(query, ignoreCase = true)
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(6.dp),
                    ) {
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
                                    Text(e.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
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
