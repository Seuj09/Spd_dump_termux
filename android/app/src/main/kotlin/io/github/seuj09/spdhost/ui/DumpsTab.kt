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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.seuj09.spdhost.SpdhostApp
import io.github.seuj09.spdhost.dump.DumpState
import io.github.seuj09.spdhost.dump.Exporter
import io.github.seuj09.spdhost.engine.EngineState
import io.github.seuj09.spdhost.engine.formatBytes
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DumpsTab(
    app: SpdhostApp,
    dumps: DumpState,
    engine: EngineState,
    onOpenPac: () -> Unit,
    onGoToDevice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sem = LocalSpdhostColors.current
    val ex by app.exports.state.collectAsStateWithLifecycle()
    // Survives rotation: store canonical folder path instead of non-Parcelable DumpFolderSummary.
    var pendingDeletePath by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingDelete = pendingDeletePath?.let { path ->
        dumps.folders.firstOrNull { it.dir.absolutePath == path }
    }

    val table = dumps.table
    val imgs = dumps.images
    val shown = imgs?.filterBy(table).orEmpty()
    val dir = dumps.dir

    val pickExportTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && dir != null) app.exports.export(uri, dir, shown)
    }

    pendingDelete?.let { victim ->
        AlertDialog(
            onDismissRequest = { pendingDeletePath = null },
            title = { Text("Delete dump folder?") },
            text = {
                Text(
                    "Delete ${victim.name} (${victim.imageCount} image(s), ${formatBytes(victim.totalBytes)}) " +
                        "from app storage? This cannot be undone."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        app.dumps.deleteFolder(victim.dir)
                        pendingDeletePath = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = sem.danger,
                        contentColor = sem.onDanger,
                    ),
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePath = null }) { Text("Cancel") }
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
        // Offline .pac Extractor card
        Section("Firmware .pac Extractor (unpac)") {
            Text(
                "Extract FDL1/FDL2, boot, vbmeta, or partition XML directly from stock .pac firmware on-device.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onOpenPac) {
                Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("Open .pac Extractor…")
            }
        }

        // Saved Dump Folders
        Section("Saved Dump Folders (${dumps.folders.size})") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { app.dumps.newFolder() }, enabled = !engine.running && !ex.running) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("New folder")
                }
                OutlinedButton(onClick = { app.dumps.refresh() }, enabled = !engine.running) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Refresh")
                }
            }
            dumps.message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (dumps.folders.isEmpty()) {
                Text(
                    "No dump folders yet. Read a partition table or run a backup on the Device tab.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = onGoToDevice) { Text("Go to Device tab") }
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
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                (if (selected) "✓ " else "") + f.name,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                badges,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!selected) {
                                    OutlinedButton(
                                        onClick = { app.dumps.selectFolder(f.dir) },
                                        enabled = !engine.running && !ex.running,
                                    ) { Text("Select") }
                                }
                                TextButton(
                                    onClick = { pendingDeletePath = f.dir.absolutePath },
                                    enabled = !engine.running && !ex.running,
                                ) {
                                    Icon(Icons.Rounded.Delete, contentDescription = null, tint = sem.danger, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text("Delete", color = sem.danger)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Selected Folder Details & SHA-256 Verification
        Section("Selected Folder: ${dir?.name ?: "None"}") {
            if (dir == null) {
                Text(
                    "Select or create a dump folder above.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(dir.absolutePath, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = { app.dumps.verifyCurrent() },
                        enabled = !dumps.verifying && !engine.running && (imgs?.images?.isNotEmpty() == true),
                    ) {
                        Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(if (dumps.verifying) "Verifying…" else "Verify SHA-256")
                    }
                }

                if (dumps.verifying) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }

                dumps.verifySummary?.let { summary ->
                    val ok = dumps.verifyOk
                    val bg = when (ok) {
                        true -> sem.successContainer
                        false -> sem.dangerContainer
                        null -> sem.infoContainer
                    }
                    val fg = when (ok) {
                        true -> sem.onSuccessContainer
                        false -> sem.onDangerContainer
                        null -> sem.onInfoContainer
                    }
                    Surface(color = bg, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                if (ok == false) Icons.Rounded.Warning else Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = fg,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(summary, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = fg)
                        }
                    }
                }

                if (imgs != null) {
                    Text(
                        "Verified table-filtered images: ${shown.size} of ${imgs.images.size}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (shown.isNotEmpty()) {
                        Mono(
                            shown.joinToString("\n") { img ->
                                val tag = when (img.verified) {
                                    true -> " [OK]"
                                    false -> " [FAIL]"
                                    null -> ""
                                }
                                "%-14s %10s  %s%s".format(
                                    Locale.US,
                                    img.name,
                                    formatBytes(img.bytes),
                                    img.sha256?.take(12) ?: "no sha",
                                    tag,
                                )
                            }
                        )
                    }
                } else {
                    Text(
                        "No images listed yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (dumps.partials.isNotEmpty()) {
                    Surface(
                        color = sem.dangerContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "Unfinished files (cancelled or failed dump, excluded from export):",
                                color = sem.onDangerContainer,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Mono(dumps.partials.joinToString("\n") { "PARTIAL  $it" })
                            if (dumps.partials.any { it.endsWith(".partial") }) {
                                OutlinedButton(
                                    onClick = { app.dumps.deletePartials() },
                                    enabled = !engine.running && !ex.running,
                                ) {
                                    Text("Delete *.partial files")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Export via SAF (dataSync FGS)
        Section("Export via SAF (SHA-256 verified)") {
            val big = shown.filter { Exporter.needsFat32Warning(it.bytes) }
            if (big.isNotEmpty()) {
                Surface(
                    color = sem.warningContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "Warning: ${big.joinToString { it.name }} ${if (big.size == 1) "is" else "are"} 4 GiB or larger. " +
                            "A FAT32 SD card or USB stick cannot hold such a file; pick exFAT or internal storage.",
                        color = sem.onWarningContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { pickExportTree.launch(null) },
                    enabled = dir != null && shown.isNotEmpty() && !engine.running && !ex.running,
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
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
