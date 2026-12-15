package io.github.seuj09.spdhost.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.seuj09.spdhost.SpdhostApp
import io.github.seuj09.spdhost.dump.DumpFolderSummary
import io.github.seuj09.spdhost.dump.DumpState
import io.github.seuj09.spdhost.dump.Exporter
import io.github.seuj09.spdhost.engine.EngineState
import io.github.seuj09.spdhost.engine.formatBytes
import java.util.Locale

@Composable
fun DumpsTab(
    app: SpdhostApp,
    dumps: DumpState,
    engine: EngineState,
    modifier: Modifier = Modifier,
) {
    val ex by app.exports.state.collectAsStateWithLifecycle()
    var pendingDelete by remember { mutableStateOf<DumpFolderSummary?>(null) }

    val table = dumps.table
    val imgs = dumps.images
    val shown = imgs?.filterBy(table).orEmpty()
    val dir = dumps.dir

    val pickExportTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && dir != null) app.exports.export(uri, dir, shown)
    }

    pendingDelete?.let { victim ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete dump folder?") },
            text = { Text("Delete ${victim.name} (${victim.imageCount} image(s), ${formatBytes(victim.totalBytes)}) from app storage? This cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        app.dumps.deleteFolder(victim.dir)
                        pendingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Section("Saved Dump Folders (${dumps.folders.size})") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { app.dumps.newFolder() }, enabled = !engine.running && !ex.running) {
                    Text("New folder")
                }
                OutlinedButton(onClick = { app.dumps.refresh() }, enabled = !engine.running) {
                    Text("Refresh")
                }
            }
            dumps.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (dumps.folders.isEmpty()) {
                Text("No dump folders yet. Read a partition table or run a dump on the Device tab.", style = MaterialTheme.typography.bodySmall)
            } else {
                dumps.folders.forEach { f ->
                    val selected = dumps.dir == f.dir
                    val badges = buildList {
                        add("${f.imageCount} img")
                        add(formatBytes(f.totalBytes))
                        if (f.hasSums) add("SHA256SUMS")
                        if (f.hasTable) add("table")
                        if (f.partialCount > 0) add("${f.partialCount} partial")
                    }.joinToString(" · ")
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                (if (selected) "✓ " else "") + f.name,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(badges, style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!selected) {
                                    OutlinedButton(
                                        onClick = { app.dumps.selectFolder(f.dir) },
                                        enabled = !engine.running && !ex.running,
                                    ) { Text("Select") }
                                }
                                TextButton(
                                    onClick = { pendingDelete = f },
                                    enabled = !engine.running && !ex.running,
                                ) { Text("Delete", color = Color(0xFFC62828)) }
                            }
                        }
                    }
                }
            }
        }

        Section("Selected Folder: ${dir?.name ?: "None"}") {
            if (dir == null) {
                Text("Select or create a dump folder above.", style = MaterialTheme.typography.bodySmall)
            } else {
                Text(dir.absolutePath, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (imgs != null) {
                    Text(
                        "Verified table-filtered images: ${shown.size} of ${imgs.images.size}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (shown.isNotEmpty()) {
                        Mono(
                            shown.joinToString("\n") {
                                "%-14s %10s  %s".format(Locale.US, it.name, formatBytes(it.bytes), it.sha256?.take(12) ?: "no sha")
                            }
                        )
                    }
                } else {
                    Text("No images listed yet.", style = MaterialTheme.typography.bodySmall)
                }

                if (dumps.partials.isNotEmpty()) {
                    Text(
                        "Unfinished files (cancelled or failed dump, excluded from export):",
                        color = Color(0xFFB00020),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Mono(dumps.partials.joinToString("\n") { "PARTIAL  $it" })
                    if (dumps.partials.any { it.endsWith(".partial") }) {
                        OutlinedButton(onClick = { app.dumps.deletePartials() }, enabled = !engine.running && !ex.running) {
                            Text("Delete *.partial files")
                        }
                    }
                }
            }
        }

        Section("Export via SAF (SHA-256 verified)") {
            val big = shown.filter { Exporter.needsFat32Warning(it.bytes) }
            if (big.isNotEmpty()) {
                Text(
                    "Warning: ${big.joinToString { it.name }} ${if (big.size == 1) "is" else "are"} 4 GiB or larger. " +
                        "A FAT32 SD card or USB stick cannot hold such a file; pick exFAT or internal storage.",
                    color = Color(0xFFB00020),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { pickExportTree.launch(null) },
                    enabled = dir != null && shown.isNotEmpty() && !engine.running && !ex.running,
                ) {
                    Text(if (ex.running) "Exporting…" else "Export to folder…")
                }
                if (ex.running) {
                    OutlinedButton(onClick = { app.exports.cancel() }, enabled = !ex.cancelling) {
                        Text(if (ex.cancelling) "Cancelling…" else "Cancel export")
                    }
                }
            }
            ex.progress?.let { p ->
                LinearProgressIndicator(
                    progress = { p.fraction },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(p.summary(), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            }
            if (ex.lines.isNotEmpty()) {
                Mono(ex.lines.takeLast(40).joinToString("\n"))
            }
        }
    }
}
