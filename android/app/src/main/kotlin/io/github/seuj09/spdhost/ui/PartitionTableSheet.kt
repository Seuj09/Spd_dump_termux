package io.github.seuj09.spdhost.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.dump.PartRow
import io.github.seuj09.spdhost.dump.PartsTable
import io.github.seuj09.spdhost.engine.EngineArgv
import io.github.seuj09.spdhost.engine.formatBytes

/**
 * Full searchable Partition Table browser sheet (matches `menu.sh [4]` + `parts.sh`),
 * showing #, name, human size, exact bytes, slot tag, fixed `splloader` entry,
 * multi-select checkboxes for individual backup (capped at [EngineArgv.MAX_DUMP_PRESETS]),
 * and live `part-size` probe trigger.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PartitionTableSheet(
    table: PartsTable,
    tableSource: String?,
    selectedParts: List<String>,
    canRunSession: Boolean,
    armPrefix: String,
    onToggleSelect: (String) -> Unit,
    onClearSelect: () -> Unit,
    onDumpSelected: () -> Unit,
    onProbeSize: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val isDark = LocalIsDarkTheme.current
    val shapes = LocalGlassShapes.current
    val focusManager = LocalFocusManager.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by rememberSaveable { mutableStateOf("") }

    val maxSelect = EngineArgv.MAX_DUMP_PRESETS
    val atSelectionCap = selectedParts.size >= maxSelect

    val displayRows = remember(table) {
        buildList {
            if ("splloader" !in table.names) {
                add(PartRow(0, "splloader", 256L, 262_144L))
            }
            addAll(table.rows)
        }
    }

    val filtered = remember(displayRows, query) {
        val q = query.trim()
        if (q.isEmpty()) displayRows
        else displayRows.filter { it.name.contains(q, ignoreCase = true) || it.index.toString() == q }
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
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Partition Table (${table.rows.size})",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val meta = buildString {
                        append(if (table.verified) "Verified sizes" else "Estimated sizes")
                        if (table.isAb) append(" · A/B device")
                        if (!tableSource.isNullOrBlank()) append(" · from $tableSource")
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (table.verified) sem.success else sem.warning,
                    )
                }
                GlassOutlinedButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text("Done", style = MaterialTheme.typography.labelLarge)
                }
            }

            GlassTextField(
                value = query,
                onValueChange = { query = it },
                label = "Search partitions",
                placeholder = "boot, vbmeta, super, nv…",
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Search,
                ),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear", modifier = Modifier.size(18.dp))
                        }
                    }
                } else null,
            )

            if (atSelectionCap) {
                GlassBanner(accent = sem.warning) {
                    Text(
                        text = "Maximum $maxSelect partitions selected per dump. Deselect one to pick another, or use a preset.",
                        style = MaterialTheme.typography.bodySmall,
                        color = sem.warning,
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 400.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(filtered, key = { "${it.index}-${it.name}" }) { row ->
                    val allowed = EngineArgv.partNameOk(row.name)
                    val selected = row.name in selectedParts
                    val canTap = allowed && (selected || !atSelectionCap)
                    val slotTag = when {
                        row.name.endsWith("_a") -> "A"
                        row.name.endsWith("_b") -> "B"
                        row.index == 0 -> "FIXED"
                        else -> null
                    }
                    val rowBg = when {
                        style == UiStyle.MINIMAL_OBSIDIAN && selected -> exp.navActivePill
                        style == UiStyle.MINIMAL_OBSIDIAN -> exp.canvas
                        selected -> lerp(exp.surface, MaterialTheme.colorScheme.primary, if (isDark) 0.22f else 0.16f)
                        else -> sem.monoSurface
                    }
                    val rowBorder = when {
                        style == UiStyle.MINIMAL_OBSIDIAN && selected ->
                            BorderStroke(1.dp, exp.navActiveText.copy(alpha = 0.50f))
                        style == UiStyle.MINIMAL_OBSIDIAN ->
                            BorderStroke(1.dp, exp.surfaceBorder)
                        selected ->
                            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.40f))
                        else -> null
                    }
                    Surface(
                        shape = shapes.inner,
                        color = rowBg,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        border = rowBorder,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shapes.inner)
                            .clickable(enabled = canTap) { onToggleSelect(row.name) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = when {
                                    !canTap -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                                    selected -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(19.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "#${row.index}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = row.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (allowed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (slotTag != null) {
                                        GlassPill {
                                            Text(slotTag, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                                val sizeStr = buildString {
                                    append(formatBytes(row.bytes))
                                    if (row.bytes != null) append(" (${row.bytes} B)")
                                    if (!allowed) append(" · skipped by app")
                                }
                                Text(
                                    text = sizeStr,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (row.index > 0) {
                                TextButton(
                                    onClick = {
                                        onProbeSize(row.name)
                                        onDismiss()
                                    },
                                    enabled = canRunSession,
                                ) {
                                    Text("Size")
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(
                color = if (style == UiStyle.MINIMAL_OBSIDIAN) exp.surfaceBorder else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassButton(
                    onClick = {
                        onDumpSelected()
                        onDismiss()
                    },
                    enabled = canRunSession && selectedParts.isNotEmpty() && selectedParts.size <= maxSelect,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (selectedParts.isEmpty()) "Select partitions above (max $maxSelect)"
                        else "${armPrefix}Dump selected (${selectedParts.size}/$maxSelect)",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (selectedParts.isNotEmpty()) {
                    TextButton(onClick = onClearSelect) { Text("Clear") }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
