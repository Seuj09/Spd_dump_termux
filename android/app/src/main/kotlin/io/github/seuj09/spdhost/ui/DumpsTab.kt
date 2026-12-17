package io.github.seuj09.spdhost.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
    val totalDumpBytes = dumps.folders.sumOf { it.totalBytes }
    val totalDumpImages = dumps.folders.sumOf { it.imageCount }

    val pickExportTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && dir != null) app.exports.export(uri, dir, exportableImages)
    }

    pendingDelete?.let { victim ->
        Dialog(
            onDismissRequest = { pendingDeletePath = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                GlassModalCard(accent = sem.danger) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        GlassIconTile(
                            icon = Icons.Rounded.Delete,
                            accent = sem.danger,
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Delete dump folder?",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = victim.name,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(
                        text = "Delete ${victim.name} (${victim.imageCount} image(s), ${formatBytes(victim.totalBytes)}) " +
                            "from app storage? This cannot be undone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GlassOutlinedButton(
                            onClick = { pendingDeletePath = null },
                            modifier = Modifier.weight(1f),
                        ) { Text("Cancel") }
                        GlassButton(
                            onClick = {
                                app.dumps.deleteFolder(victim.dir)
                                pendingDeletePath = null
                            },
                            accent = sem.danger,
                            contentColor = sem.onDanger,
                            modifier = Modifier.weight(1f),
                        ) { Text("Delete", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 2-column Bento top header row: saved storage metric + Firmware .pac extractor
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassCard(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(20.dp),
                contentPadding = 14.dp,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    GlassIconTile(
                        icon = Icons.Rounded.Folder,
                        accent = MaterialTheme.colorScheme.primary,
                    )
                    GlassPill(
                        accent = if (dumps.folders.isNotEmpty()) MaterialTheme.colorScheme.primary else null,
                    ) {
                        Text(
                            text = "${dumps.folders.size} dir",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (dumps.folders.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = formatBytes(totalDumpBytes),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$totalDumpImages image(s) saved",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            BentoActionTile(
                title = "Firmware .pac",
                subtitle = "Extract FDL, boot & XML",
                icon = Icons.Rounded.Archive,
                accent = sem.info,
                badge = "unpac",
                onClick = onOpenPac,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
        }

        // Saved Dump Folders
        GlassSectionLabel("Dump archives")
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
                    GlassIconTile(
                        icon = Icons.Rounded.FolderCopy,
                        accent = MaterialTheme.colorScheme.primary,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "Saved Dump Folders",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Select a folder to verify, flash, or export",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                GlassPill {
                    Text(
                        text = "${dumps.folders.size}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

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
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = f.name,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (selected) {
                                    Spacer(Modifier.size(8.dp))
                                    GlassPill(accent = MaterialTheme.colorScheme.primary) {
                                        Text(
                                            text = "ACTIVE",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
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
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                                    ) { Text("Select") }
                                }
                                GlassOutlinedButton(
                                    onClick = { pendingDeletePath = f.dir.absolutePath },
                                    enabled = !engine.running && !ex.running,
                                    accent = sem.danger,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                                ) {
                                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text("Delete")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Selected Folder Details & SHA-256 Verification
        GlassSectionLabel("Inspect & verify")
        GlassCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                GlassIconTile(
                    icon = Icons.Rounded.VerifiedUser,
                    accent = when (dumps.verifyOk) {
                        true -> sem.success
                        false -> sem.danger
                        null -> sem.info
                    },
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = dir?.name ?: "No Folder Selected",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (dir == null) {
                            "Select or create a dump folder above."
                        } else {
                            "${visibleImages.size} image(s)" + if (tableFiltered.isNotEmpty()) " (matched to partition table)" else ""
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (dir != null) {
                Text(
                    dir.absolutePath,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                )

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
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                img.name,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            when (img.verified) {
                                                true -> GlassPill(accent = sem.success) {
                                                    Text(
                                                        "OK",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = sem.success,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                    )
                                                }
                                                false -> GlassPill(accent = sem.danger) {
                                                    Text(
                                                        "FAIL",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = sem.danger,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                    )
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
                                        GlassOutlinedButton(
                                            onClick = { onFlashImage(file, img.file) },
                                            enabled = !engine.running,
                                            accent = MaterialTheme.colorScheme.primary,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        ) {
                                            Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.size(3.dp))
                                            Text("Flash", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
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
                                    accent = sem.danger,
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
        GlassSectionLabel("SAF export")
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
                    GlassIconTile(
                        icon = Icons.Rounded.FolderOpen,
                        accent = sem.success,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "Export via SAF",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "SHA-256 verified copy to any storage folder",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (exportableImages.isNotEmpty()) {
                    GlassPill(accent = sem.success) {
                        Text(
                            text = "${exportableImages.size} ready",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = sem.success,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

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
