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
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.seuj09.spdhost.SpdhostApp
import io.github.seuj09.spdhost.dump.DumpState
import io.github.seuj09.spdhost.dump.Exporter
import io.github.seuj09.spdhost.engine.EngineArgv
import io.github.seuj09.spdhost.engine.EngineState
import io.github.seuj09.spdhost.engine.formatBytes
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DumpsTab(
    app: SpdhostApp,
    dumps: DumpState,
    engine: EngineState,
    onOpenPac: () -> Unit,
    onGoToDevice: () -> Unit,
    onFlashImage: (File, String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val sem = LocalSpdhostColors.current
    val ex by app.exports.state.collectAsStateWithLifecycle()
    var pendingDeletePath by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingDelete = pendingDeletePath?.let { path ->
        dumps.folders.firstOrNull { it.dir.absolutePath == path }
    }

    val table = dumps.table
    val imgs = dumps.images
    val tableFiltered = imgs?.filterBy(table).orEmpty()
    // Show all discovered images even when no table is loaded yet so users always see their dumps.
    val visibleImages = if (tableFiltered.isNotEmpty()) tableFiltered else imgs?.images.orEmpty()
    val exportableImages = if (tableFiltered.isNotEmpty()) tableFiltered else visibleImages
    val dir = dumps.dir

    val pickExportTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && dir != null) app.exports.export(uri, dir, exportableImages)
    }

    pendingDelete?.let { victim ->
        AlertDialog(
            onDismissRequest = { pendingDeletePath = null },
            shape = GlassDialogShape,
            containerColor = glassDialogContainerColor(),
            title = { Text("Delete dump folder?") },
            text = {
                Text(
                    "Delete ${victim.name} (${victim.imageCount} image(s), ${formatBytes(victim.totalBytes)}) " +
                        "from app storage? This cannot be undone."
                )
            },
            confirmButton = {
                GlassButton(
                    onClick = {
                        app.dumps.deleteFolder(victim.dir)
                        pendingDeletePath = null
                    },
                    accent = sem.danger,
                    contentColor = sem.onDanger,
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
            GlassOutlinedButton(onClick = onOpenPac) {
                Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("Open .pac Extractor…")
            }
        }

        // Saved Dump Folders
        Section("Saved Dump Folders (${dumps.folders.size})") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GlassOutlinedButton(onClick = { app.dumps.newFolder() }, enabled = !engine.running && !ex.running) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("New folder")
                }
                GlassOutlinedButton(onClick = { app.dumps.refresh() }, enabled = !engine.running) {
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
                GlassOutlinedButton(onClick = onGoToDevice) { Text("Go to Device tab") }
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
                    GlassBanner(
                        accent = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                (if (selected) "✓ " else "") + f.name,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                badges,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!selected) {
                                    GlassOutlinedButton(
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
                    GlassOutlinedButton(
                        onClick = { app.dumps.verifyCurrent() },
                        enabled = !dumps.verifying && !engine.running && (imgs?.images?.isNotEmpty() == true),
                    ) {
                        Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(if (dumps.verifying) "Verifying…" else "Verify SHA-256")
                    }
                }

                GlassReveal(visible = dumps.verifying) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }

                dumps.verifySummary?.let { summary ->
                    val ok = dumps.verifyOk
                    val accent = when (ok) {
                        true -> sem.success
                        false -> sem.danger
                        null -> sem.info
                    }
                    GlassBanner(accent = accent) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                if (ok == false) Icons.Rounded.Warning else Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                summary,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }

                if (visibleImages.isNotEmpty()) {
                    Text(
                        "${visibleImages.size} image(s)" + if (tableFiltered.isNotEmpty()) " (matched to partition table)" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        visibleImages.forEach { img ->
                            val file = File(dir, img.file)
                            val canDirectFlash = file.isFile && EngineArgv.writePartNameOk(img.name)
                            Surface(
                                color = sem.monoSurface.copy(alpha = 0.78f),
                                shape = GlassInnerShape,
                                border = glassSpecularBorder(),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                img.name,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                                style = MaterialTheme.typography.bodyMedium,
                                            )
                                            when (img.verified) {
                                                true -> GlassPill(accent = sem.success) {
                                                    Text("OK", style = MaterialTheme.typography.labelSmall, color = sem.success)
                                                }
                                                false -> GlassPill(accent = sem.danger) {
                                                    Text("FAIL", style = MaterialTheme.typography.labelSmall, color = sem.danger)
                                                }
                                                null -> Unit
                                            }
                                        }
                                        Text(
                                            "${formatBytes(img.bytes)} · ${img.sha256?.take(12) ?: "no sha"}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                    }
                                    if (canDirectFlash) {
                                        TextButton(
                                            onClick = { onFlashImage(file, img.file) },
                                            enabled = !engine.running,
                                        ) {
                                            Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.size(3.dp))
                                            Text("Flash")
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        "No images in this folder yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (dumps.partials.isNotEmpty()) {
                    GlassBanner(accent = sem.danger) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "Unfinished files (excluded from export):",
                                color = sem.danger,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Mono(dumps.partials.joinToString("\n") { "PARTIAL  $it" })
                            if (dumps.partials.any { it.endsWith(".partial") }) {
                                GlassOutlinedButton(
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
            val big = exportableImages.filter { Exporter.needsFat32Warning(it.bytes) }
            if (big.isNotEmpty()) {
                GlassBanner(accent = sem.warning) {
                    Text(
                        "${big.joinToString { it.name }} ${if (big.size == 1) "is" else "are"} 4 GiB+. " +
                            "FAT32 storage cannot hold files >= 4 GiB; choose exFAT or internal storage.",
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton(
                    onClick = { pickExportTree.launch(null) },
                    enabled = dir != null && exportableImages.isNotEmpty() && !engine.running && !ex.running,
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(if (ex.running) "Exporting…" else "Export to folder…", fontWeight = FontWeight.SemiBold)
                }
                if (ex.running) {
                    GlassOutlinedButton(onClick = { app.exports.cancel() }, enabled = !ex.cancelling) {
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
