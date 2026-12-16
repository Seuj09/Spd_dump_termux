package io.github.seuj09.spdhost.ui

import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.seuj09.spdhost.BuildConfig
import io.github.seuj09.spdhost.engine.EngineState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LogFilter(val label: String) {
    ALL("All"),
    ERRORS("Errors"),
    EVENTS("Events"),
    OUTPUT("Output"),
    USB("USB"),
}

private enum class LogSeverity { ERROR, WARN, OK, INFO }

private data class TaggedLogLine(val source: String, val text: String, val severity: LogSeverity)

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

@OptIn(ExperimentalMaterial3Api::class)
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
    val sem = LocalSpdhostColors.current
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

    val errorCount = remember(allLines) { allLines.count { it.severity == LogSeverity.ERROR } }

    val filteredLines = remember(allLines, filter, search) {
        val q = search.trim()
        allLines.filter { line ->
            val catOk = when (filter) {
                LogFilter.ALL -> true
                LogFilter.ERRORS -> line.severity == LogSeverity.ERROR || line.severity == LogSeverity.WARN
                LogFilter.EVENTS -> line.source == "EV"
                LogFilter.OUTPUT -> line.source == "OUT"
                LogFilter.USB -> line.source == "USB"
            }
            catOk && (q.isEmpty() || line.text.contains(q, ignoreCase = true) || line.source.contains(q, ignoreCase = true))
        }
    }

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

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val content = if (filter == LogFilter.ALL && search.isBlank()) {
                fullExportText
            } else {
                buildString {
                    appendLine("=== spdhost filtered log (${filter.label}${if (search.isNotBlank()) ", query='$search'" else ""}) ===")
                    appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_SHA.take(12)}) · API ${Build.VERSION.SDK_INT}")
                    appendLine()
                    filteredLines.forEach { appendLine("[${it.source}] ${it.text}") }
                }.trimEnd()
            }
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                ?: error("Could not open file for writing")
        }.onSuccess {
            onNotify("Logs saved to file")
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
        shape = GlassSheetShape,
        containerColor = glassSheetContainerColor(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("Session & USB Logs", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${filteredLines.size} line(s) shown" + if (errorCount > 0) " · $errorCount error(s)" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (errorCount > 0) sem.danger else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onDismiss) { Text("Done") }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LogFilter.entries.forEach { f ->
                    val count = when (f) {
                        LogFilter.ALL -> allLines.size
                        LogFilter.ERRORS -> allLines.count { it.severity == LogSeverity.ERROR || it.severity == LogSeverity.WARN }
                        LogFilter.EVENTS -> engine.events.size
                        LogFilter.OUTPUT -> engine.log.size
                        LogFilter.USB -> usbLog.size
                    }
                    GlassChip(
                        selected = filter == f,
                        onClick = { filter = f },
                        label = "${f.label} ($count)",
                        accent = if (f == LogFilter.ERRORS && count > 0) sem.danger else MaterialTheme.colorScheme.primary,
                    )
                }
            }

            GlassTextField(
                value = search,
                onValueChange = { search = it },
                label = "Search logs",
                placeholder = "timeout, vbmeta, sha256, error…",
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
                color = sem.monoSurface,
                shape = GlassInnerShape,
                border = glassSpecularBorder(),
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

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassOutlinedButton(
                    onClick = {
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                        saveLauncher.launch("spdhost-log-$stamp.txt")
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(5.dp))
                    Text("Save")
                }
                GlassOutlinedButton(
                    onClick = {
                        copyToClipboard(ctx, "spdhost logs", fullExportText)
                        onNotify("Logs copied to clipboard")
                    },
                    modifier = Modifier.weight(1f),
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
                            putExtra(Intent.EXTRA_TEXT, fullExportText)
                        }
                        runCatching { ctx.startActivity(Intent.createChooser(send, "Share logs")) }
                            .onFailure { onNotify("No app found to share logs") }
                    },
                    modifier = Modifier.weight(1f),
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
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Clear logs", modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
