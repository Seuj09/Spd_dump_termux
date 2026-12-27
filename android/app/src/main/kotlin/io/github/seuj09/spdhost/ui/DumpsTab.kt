package io.github.seuj09.spdhost.ui

import android.os.StatFs
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.seuj09.spdhost.SpdhostApp
import io.github.seuj09.spdhost.dump.DumpState
import io.github.seuj09.spdhost.dump.Exporter
import io.github.seuj09.spdhost.dump.ImageFile
import io.github.seuj09.spdhost.engine.EngineArgv
import io.github.seuj09.spdhost.engine.EngineState
import io.github.seuj09.spdhost.engine.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private enum class DumpFilter(val label: String) {
    ALL("All"),
    VERIFIED("Verified"),
    PARTIAL("Partial"),
}

private data class StorageStats(
    val freeBytes: Long = 0L,
    val totalBytes: Long = 0L,
) {
    val usedFraction: Float
        get() = if (totalBytes > 0L) {
            ((totalBytes - freeBytes).toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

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
    val ctx = LocalContext.current
    val sem = LocalSpdhostColors.current
    val exp = LocalExpressiveColors.current
    val uiStyle = LocalUiStyle.current
    val isDark = LocalIsDarkTheme.current
    val density = LocalUiDensity.current
    val ex by app.exports.state.collectAsStateWithLifecycle()

    var filter by rememberSaveable { mutableStateOf(DumpFilter.ALL) }
    var pendingDeletePath by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingDelete = pendingDeletePath?.let { path ->
        dumps.folders.firstOrNull { it.dir.absolutePath == path }
    }

    val table = dumps.table
    val imgs = dumps.images
    val tableFiltered = imgs?.filterBy(table).orEmpty()
    // Show all discovered images even when no table is loaded yet so users always see their dumps.
    val visibleImages = if (tableFiltered.isNotEmpty()) tableFiltered else imgs?.images.orEmpty()
    val dir = dumps.dir
    val totalDumpBytes = dumps.folders.sumOf { it.totalBytes }
    val totalDumpImages = dumps.folders.sumOf { it.imageCount }

    // Real free storage via StatFs off the main thread.
    var storageStats by remember { mutableStateOf<StorageStats?>(null) }
    LaunchedEffect(dir?.absolutePath, totalDumpBytes, dumps.folders.size) {
        val targetDir = dir ?: app.dumps.base ?: ctx.filesDir
        storageStats = withContext(Dispatchers.IO) {
            runCatching {
                if (!targetDir.exists()) targetDir.mkdirs()
                val statDir = if (targetDir.exists()) targetDir else ctx.filesDir
                val fs = StatFs(statDir.path)
                StorageStats(
                    freeBytes = fs.availableBytes,
                    totalBytes = fs.totalBytes,
                )
            }.getOrNull()
        }
    }

    // Perform File.isFile checks off the main/Composition thread.
    var directFlashable by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(dir?.absolutePath, visibleImages) {
        directFlashable = if (dir == null) {
            emptySet()
        } else {
            withContext(Dispatchers.IO) {
                visibleImages.filter { img ->
                    EngineArgv.writePartNameOk(img.name) && File(dir, img.file).isFile
                }.map { it.file }.toSet()
            }
        }
    }

    val filteredImages = remember(visibleImages, filter) {
        when (filter) {
            DumpFilter.ALL -> visibleImages
            DumpFilter.VERIFIED -> visibleImages.filter {
                it.verified == true || (it.verified == null && !it.sha256.isNullOrBlank())
            }
            DumpFilter.PARTIAL -> visibleImages.filter {
                it.verified == false || (it.verified == null && it.sha256.isNullOrBlank())
            }
        }
    }
    val showPartials = filter != DumpFilter.VERIFIED

    val pickExportTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && dir != null) app.exports.export(uri, dir, visibleImages)
    }

    pendingDelete?.let { victim ->
        GlassModalDialog(
            onDismissRequest = { pendingDeletePath = null },
            accent = sem.danger,
        ) {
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
                text = "Delete ${victim.name} (${UserMessages.plural(victim.imageCount, "image")}, ${formatBytes(victim.totalBytes)}) " +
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(density.sectionGap),
    ) {
        // Bold display header + All | Verified | Partial filter pills
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Dumps",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                GlassPill(accent = if (dumps.folders.isNotEmpty()) MaterialTheme.colorScheme.primary else null) {
                    Text(
                        text = "${UserMessages.plural(totalDumpImages, "img")} · ${formatBytes(totalDumpBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DumpFilter.entries.forEach { f ->
                    val isSelected = filter == f
                    val activeAccent = when {
                        uiStyle == UiStyle.MINIMAL_OBSIDIAN -> exp.emerald
                        isDark -> Color(0xFFECEFE8)
                        else -> Color(0xFF141F06)
                    }
                    GlassChip(
                        selected = isSelected,
                        onClick = { filter = f },
                        label = f.label,
                        accent = activeAccent,
                    )
                }
            }
        }

        // Real Free Storage Hero Card (StatFs)
        StorageHeroCard(
            stats = storageStats,
            totalDumpBytes = totalDumpBytes,
            uiStyle = uiStyle,
        )

        // Partition Image Rows (matching Auto · Dumps.png & Dumps.png)
        if (dir != null) {
            if (filteredImages.isNotEmpty() || (showPartials && dumps.partials.isNotEmpty())) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    filteredImages.forEachIndexed { idx, img ->
                        val canDirectFlash = img.file in directFlashable
                        DumpPartitionRow(
                            img = img,
                            index = idx,
                            uiStyle = uiStyle,
                            canDirectFlash = canDirectFlash,
                            enabled = !engine.running,
                            onFlash = { onFlashImage(File(dir, img.file), img.file) },
                        )
                    }

                    if (showPartials && dumps.partials.isNotEmpty()) {
                        dumps.partials.forEach { partialName ->
                            PartialPartitionRow(
                                name = partialName,
                                uiStyle = uiStyle,
                            )
                        }
                        if (dumps.partials.any { it.endsWith(".partial") }) {
                            GlassOutlinedButton(
                                onClick = { app.dumps.deletePartials() },
                                enabled = !engine.running && !ex.running,
                                accent = sem.danger,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Delete *.partial files")
                            }
                        }
                    }
                }
            } else {
                GlassCard {
                    Text(
                        text = when (filter) {
                            DumpFilter.ALL -> "No partition images in ${dir.name} yet."
                            DumpFilter.VERIFIED -> "No verified partition images in ${dir.name}."
                            DumpFilter.PARTIAL -> "No partial or unverified files in ${dir.name}."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Firmware .pac extractor (unpac) action card
        BentoActionCard(
            title = "Firmware .pac",
            subtitle = "Extract FDL, boot & partition XML",
            containerColor = if (uiStyle == UiStyle.EXPRESSIVE) exp.bentoPing else exp.surface,
            contentColor = if (uiStyle == UiStyle.EXPRESSIVE) exp.onBentoPing else exp.onHero,
            icon = Icons.Rounded.Archive,
            trailingTag = "unpac",
            onClick = onOpenPac,
        )

        // Verify SHA-256 & Active Folder Actions
        if (dir != null) {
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
                            text = dir.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = UserMessages.plural(visibleImages.size, "image") +
                                if (tableFiltered.isNotEmpty()) " · matched to partition table" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Text(
                    text = dir.absolutePath,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GlassOutlinedButton(
                        onClick = { app.dumps.verifyCurrent() },
                        enabled = !dumps.verifying && !engine.running && (imgs?.images?.isNotEmpty() == true),
                    ) {
                        Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(if (dumps.verifying) "Verifying…" else "Verify SHA-256")
                    }
                    GlassOutlinedButton(
                        onClick = { app.dumps.refresh() },
                        enabled = !engine.running,
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Refresh")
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
            }
        }

        // Saved Dump Folders switcher
        GlassCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                GlassIconTile(
                    icon = Icons.Rounded.FolderCopy,
                    accent = MaterialTheme.colorScheme.primary,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = "Saved Dump Folders",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Switch folders to verify, flash, or export",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GlassOutlinedButton(
                    onClick = { app.dumps.newFolder() },
                    enabled = !engine.running && !ex.running,
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("New folder")
                }
                GlassOutlinedButton(
                    onClick = { app.dumps.refresh() },
                    enabled = !engine.running,
                ) {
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
                        add(UserMessages.plural(f.imageCount, "img"))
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
                                fontFamily = FontFamily.Monospace,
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

        // Export via SAF (dataSync FGS)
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
                if (visibleImages.isNotEmpty()) {
                    GlassPill(accent = sem.success) {
                        Text(
                            text = "${visibleImages.size} ready",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = sem.success,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            val big = visibleImages.filter { Exporter.needsFat32Warning(it.bytes) }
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

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GlassButton(
                    onClick = { pickExportTree.launch(null) },
                    enabled = dir != null && visibleImages.isNotEmpty() && !engine.running && !ex.running,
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                )
                Text(p.summary(), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            }
            if (ex.lines.isNotEmpty()) {
                Mono(ex.lines.takeLast(40).joinToString("\n"))
            }
        }
    }
}

@Composable
private fun StorageHeroCard(
    stats: StorageStats?,
    totalDumpBytes: Long,
    uiStyle: UiStyle,
) {
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current
    val freeText = stats?.let { formatBytes(it.freeBytes) } ?: "—"
    val usedFrac = stats?.usedFraction ?: 0f
    val dumpsFrac = if (stats != null && stats.totalBytes > 0L) {
        (totalDumpBytes.toFloat() / stats.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    if (uiStyle == UiStyle.EXPRESSIVE) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 28.dp,
                topEnd = 12.dp,
                bottomStart = 28.dp,
                bottomEnd = 28.dp,
            ),
            color = exp.storageHero,
            contentColor = exp.onStorageHero,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "free storage",
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        color = exp.onStorageHero.copy(alpha = 0.80f),
                    )
                    Text(
                        text = freeText,
                        style = MaterialTheme.typography.displaySmall,
                        color = exp.onStorageHero,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Segmented pill storage bar matching Auto · Dumps.png
                val otherUsed = (usedFrac - dumpsFrac).coerceIn(0f, 1f)
                val primaryFill = otherUsed.coerceAtLeast(0.06f)
                val dumpFill = dumpsFrac.coerceAtMost(1f - primaryFill)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(CircleShape)
                        .background(exp.onStorageHero.copy(alpha = 0.22f)),
                ) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        if (primaryFill > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .weight(primaryFill)
                                    .background(exp.onStorageHero),
                            )
                        }
                        if (dumpFill > 0.005f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .weight(dumpFill)
                                    .background(exp.bentoPing),
                            )
                        }
                        val rest = (1f - primaryFill - dumpFill).coerceAtLeast(0.001f)
                        Spacer(modifier = Modifier.weight(rest))
                    }
                }
            }
        }
    } else {
        // Minimal Obsidian flat bordered storage card matching Dumps.png
        Surface(
            shape = shapes.card,
            color = exp.surface,
            border = BorderStroke(1.dp, exp.surfaceBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassSectionLabel("STORAGE")
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = freeText,
                        style = MaterialTheme.typography.headlineMedium,
                        color = exp.onHero,
                    )
                    Text(
                        text = "free",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(CircleShape)
                        .background(exp.surfaceBorder),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(usedFrac.coerceIn(0.04f, 1f))
                            .clip(CircleShape)
                            .background(exp.emerald),
                    )
                }
            }
        }
    }
}

@Composable
private fun DumpPartitionRow(
    img: ImageFile,
    index: Int,
    uiStyle: UiStyle,
    canDirectFlash: Boolean,
    enabled: Boolean,
    onFlash: () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current

    val shortSha = img.sha256?.let { s ->
        if (s.length > 10) "${s.take(4)}…${s.takeLast(4)}" else s
    }
    val statusLine = when (img.verified) {
        true -> if (shortSha != null) "verified · sha256 $shortSha" else "verified"
        false -> "mismatch · sha256 failed"
        null -> if (shortSha != null) "verified · sha256 $shortSha" else "unverified · no sha"
    }

    val squircleColor = when {
        img.verified == false -> exp.dangerHero
        img.name.equals("splloader", ignoreCase = true) -> exp.hero
        img.name.contains("persist", ignoreCase = true) -> exp.bentoPing
        img.name.contains("prodnv", ignoreCase = true) -> exp.bentoRead
        img.sha256.isNullOrBlank() -> exp.bentoUid
        else -> when (index % 3) {
            0 -> exp.hero
            1 -> exp.bentoPing
            else -> exp.bentoRead
        }
    }

    Surface(
        shape = if (uiStyle == UiStyle.EXPRESSIVE) RoundedCornerShape(22.dp) else shapes.inner,
        color = exp.surface,
        border = if (uiStyle == UiStyle.MINIMAL_OBSIDIAN) {
            BorderStroke(1.dp, if (img.verified == false) exp.crimson.copy(alpha = 0.50f) else exp.surfaceBorder)
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (uiStyle == UiStyle.EXPRESSIVE) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(squircleColor),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = img.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = statusLine,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (img.verified == false) sem.danger else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = formatBytes(img.bytes),
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = FontFamily.Monospace,
                    color = if (img.verified == false) exp.crimson else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                )
                if (canDirectFlash) {
                    GlassOutlinedButton(
                        onClick = onFlash,
                        enabled = enabled,
                        accent = if (uiStyle == UiStyle.MINIMAL_OBSIDIAN) exp.emerald else MaterialTheme.colorScheme.primary,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.size(3.dp))
                        Text("Flash", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun PartialPartitionRow(
    name: String,
    uiStyle: UiStyle,
) {
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current
    val baseName = name
        .removeSuffix(".partial")
        .removeSuffix(".unverified")
        .removeSuffix(".img")

    Surface(
        shape = if (uiStyle == UiStyle.EXPRESSIVE) RoundedCornerShape(22.dp) else shapes.inner,
        color = exp.surface,
        border = if (uiStyle == UiStyle.MINIMAL_OBSIDIAN) {
            BorderStroke(1.dp, exp.amber.copy(alpha = 0.40f))
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (uiStyle == UiStyle.EXPRESSIVE) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(exp.bentoUid),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = baseName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "partial · read stopped",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = if (name.lowercase(Locale.US).endsWith(".partial")) "partial" else "unverified",
                style = MaterialTheme.typography.labelLarge,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = exp.amber,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
