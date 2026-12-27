package io.github.seuj09.spdhost.ui

import android.content.Intent
import android.os.Build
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.seuj09.spdhost.BuildConfig
import io.github.seuj09.spdhost.engine.EngineState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LogFilter(val label: String) {
    ALL("All"),
    ERRORS("Issues"),
    EVENTS("Events"),
    OUTPUT("Output"),
    USB("USB"),
}

private enum class LogSeverity { ERROR, WARN, OK, INFO }

private data class TaggedLogLine(val source: String, val text: String, val severity: LogSeverity)

private fun isIssueSeverity(s: LogSeverity): Boolean =
    s == LogSeverity.ERROR || s == LogSeverity.WARN

private fun classifyLine(line: String): LogSeverity {
    val low = line.lowercase(Locale.US)
    return when {
        "error" in low || "fail" in low || "refus" in low || "mismatch" in low ||
            "suspect" in low || "denied" in low || "exception" in low -> LogSeverity.ERROR
        "warn" in low || "timeout" in low || "unverified" in low || "retry" in low -> LogSeverity.WARN
        "\"state\":\"ok\"" in low || "passed" in low || "verified" in low || "fdl2 is running" in low -> LogSeverity.OK
        else -> LogSeverity.INFO
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LogsSheet(
    usbLog: List<String>,
    engine: EngineState,
    diagSummary: String = "",
    onClear: () -> Unit,
    onNotify: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val focusManager = LocalFocusManager.current
    val sem = LocalSpdhostColors.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var filter by rememberSaveable { mutableStateOf(LogFilter.ALL) }
    var search by rememberSaveable { mutableStateOf("") }
    val scroll = rememberScrollState()

    val allLines = remember(engine.events, engine.log, usbLog) {
        buildList {
            engine.events.takeLast(150).forEach { add(TaggedLogLine("EV", it, classifyLine(it))) }
            engine.log.takeLast(200).forEach { add(TaggedLogLine("OUT", it, classifyLine(it))) }
            usbLog.forEach { add(TaggedLogLine("USB", it, classifyLine(it))) }
        }
    }

    val totalRawCount = engine.events.size + engine.log.size + usbLog.size
    val issueCount = remember(allLines) { allLines.count { isIssueSeverity(it.severity) } }
    val hasErrors = remember(allLines) { allLines.any { it.severity == LogSeverity.ERROR } }
    val shownEventsCount = remember(allLines) { allLines.count { it.source == "EV" } }
    val shownOutputCount = remember(allLines) { allLines.count { it.source == "OUT" } }
    val shownUsbCount = remember(allLines) { allLines.count { it.source == "USB" } }

    val filteredLines = remember(allLines, filter, search) {
        val q = search.trim()
        allLines.filter { line ->
            val catOk = when (filter) {
                LogFilter.ALL -> true
                LogFilter.ERRORS -> isIssueSeverity(line.severity)
                LogFilter.EVENTS -> line.source == "EV"
                LogFilter.OUTPUT -> line.source == "OUT"
                LogFilter.USB -> line.source == "USB"
            }
            catOk && (q.isEmpty() || line.text.contains(q, ignoreCase = true) || line.source.contains(q, ignoreCase = true))
        }
    }

    val isFiltered = filter != LogFilter.ALL || search.isNotBlank()

    val fullExportText = remember(engine.events, engine.log, usbLog, diagSummary) {
        buildString {
            appendLine("=== spdhost diagnostic log ===")
            appendLine("App:     ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}, sha ${BuildConfig.GIT_SHA.take(12)})")
            appendLine("Android: API ${Build.VERSION.SDK_INT} (${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"})")
            if (diagSummary.isNotBlank()) appendLine(diagSummary.trim())
            appendLine("Time:    ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
            appendLine()
            appendLine("=== Engine Events (${engine.events.size}) ===")
            appendLine(if (engine.events.isEmpty()) "(none)" else engine.events.joinToString("\n"))
            appendLine()
            appendLine("=== Engine Output (${engine.log.size}) ===")
            appendLine(if (engine.log.isEmpty()) "(none)" else engine.log.joinToString("\n"))
            appendLine()
            appendLine("=== USB Broker (${usbLog.size}) ===")
            appendLine(if (usbLog.isEmpty()) "(none)" else usbLog.joinToString("\n"))
        }.trimEnd()
    }

    val activeExportText = remember(isFiltered, fullExportText, filteredLines, filter, search, diagSummary) {
        if (!isFiltered) {
            fullExportText
        } else {
            buildString {
                appendLine("=== spdhost filtered log (${filter.label}${if (search.isNotBlank()) ", query='${search.trim()}'" else ""}) ===")
                appendLine("App:     ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}, sha ${BuildConfig.GIT_SHA.take(12)})")
                appendLine("Android: API ${Build.VERSION.SDK_INT} (${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"})")
                if (diagSummary.isNotBlank()) appendLine(diagSummary.trim())
                appendLine()
                if (filteredLines.isEmpty()) {
                    appendLine("(no matching lines)")
                } else {
                    filteredLines.forEach { appendLine("[${it.source}] ${it.text}") }
                }
            }.trimEnd()
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(activeExportText.toByteArray(Charsets.UTF_8)) }
                ?: error("Could not open file for writing")
        }.onSuccess {
            onNotify(if (isFiltered) "Filtered logs saved" else "Logs saved to file")
        }.onFailure {
            onNotify("Couldn't save logs file — try another folder")
        }
    }

    LaunchedEffect(filteredLines.size, filter) {
        scroll.scrollTo(scroll.maxValue)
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
                        text = "Session & USB Logs",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val summaryLine = buildString {
                        append("${UserMessages.plural(filteredLines.size, "line")} shown")
                        if (totalRawCount > allLines.size) append(" (${allLines.size} of $totalRawCount)")
                        if (issueCount > 0) append(" · ${UserMessages.plural(issueCount, "issue")}")
                    }
                    Text(
                        summaryLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            hasErrors -> sem.danger
                            issueCount > 0 -> sem.warning
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                GlassOutlinedButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text("Done", style = MaterialTheme.typography.labelLarge)
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LogFilter.entries.forEach { f ->
                    val count = when (f) {
                        LogFilter.ALL -> allLines.size
                        LogFilter.ERRORS -> issueCount
                        LogFilter.EVENTS -> shownEventsCount
                        LogFilter.OUTPUT -> shownOutputCount
                        LogFilter.USB -> shownUsbCount
                    }
                    GlassChip(
                        selected = filter == f,
                        onClick = { filter = f },
                        label = "${f.label} ($count)",
                        accent = if (f == LogFilter.ERRORS && count > 0) {
                            if (hasErrors) sem.danger else sem.warning
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }
            }

            GlassTextField(
                value = search,
                onValueChange = { search = it },
                label = "Search logs",
                placeholder = "timeout, vbmeta, sha256, error…",
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Search,
                ),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = if (search.isNotEmpty()) {
                    {
                        IconButton(onClick = { search = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                        }
                    }
                } else null,
            )

            Surface(
                color = if (style == UiStyle.MINIMAL_OBSIDIAN) exp.canvas else sem.monoSurface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = shapes.inner,
                border = if (style == UiStyle.MINIMAL_OBSIDIAN) {
                    BorderStroke(1.dp, exp.surfaceBorder)
                } else {
                    BorderStroke(1.dp, sem.monoBorder.copy(alpha = 0.55f))
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 170.dp, max = 340.dp),
            ) {
                SelectionContainer {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(scroll)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (filteredLines.isEmpty()) {
                            Text(
                                text = if (search.isNotBlank()) "No log lines match \"$search\"." else "No logs recorded yet.",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            filteredLines.forEach { line ->
                                val tint = when (line.severity) {
                                    LogSeverity.ERROR -> sem.danger
                                    LogSeverity.WARN -> sem.warning
                                    LogSeverity.OK -> sem.success
                                    LogSeverity.INFO -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
                                }
                                Text(
                                    text = "[${line.source}] ${line.text}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    color = tint,
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(
                color = if (style == UiStyle.MINIMAL_OBSIDIAN) exp.surfaceBorder else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            )

            val btnPad = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassOutlinedButton(
                    onClick = {
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                        saveLauncher.launch("spdhost-log-$stamp.txt")
                    },
                    contentPadding = btnPad,
                ) {
                    Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(5.dp))
                    Text(if (isFiltered) "Save view" else "Save")
                }
                GlassOutlinedButton(
                    onClick = {
                        copyToClipboard(ctx, "spdhost logs", activeExportText)
                        onNotify(if (isFiltered) "Filtered logs copied" else "Logs copied to clipboard")
                    },
                    contentPadding = btnPad,
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(5.dp))
                    Text("Copy")
                }
                GlassOutlinedButton(
                    onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "spdhost logs (${BuildConfig.VERSION_NAME})")
                            putExtra(Intent.EXTRA_TEXT, activeExportText)
                        }
                        runCatching { ctx.startActivity(Intent.createChooser(send, "Share logs")) }
                            .onFailure { onNotify("No app found to share logs") }
                    },
                    contentPadding = btnPad,
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(5.dp))
                    Text("Share")
                }
                GlassOutlinedButton(
                    onClick = {
                        onClear()
                        onNotify("Logs cleared")
                    },
                    accent = sem.danger,
                    contentPadding = btnPad,
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(5.dp))
                    Text("Clear")
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
