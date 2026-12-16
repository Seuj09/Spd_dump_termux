package io.github.seuj09.spdhost.ui

import android.content.Intent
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.BuildConfig
import io.github.seuj09.spdhost.engine.EngineState

private enum class LogFilter(val label: String) {
    ALL("All"),
    EVENTS("Events"),
    OUTPUT("Output"),
    USB("USB"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogsSheet(
    usbLog: List<String>,
    engine: EngineState,
    onClear: () -> Unit,
    onNotify: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var filter by rememberSaveable { mutableStateOf(LogFilter.ALL) }
    val scroll = rememberScrollState()

    val bodyText = buildString {
        if (filter == LogFilter.ALL || filter == LogFilter.EVENTS) {
            if (filter == LogFilter.ALL) appendLine("=== Engine Events (${engine.events.size}) ===")
            appendLine(if (engine.events.isEmpty()) "(none)" else engine.events.takeLast(100).joinToString("\n"))
        }
        if (filter == LogFilter.ALL || filter == LogFilter.OUTPUT) {
            if (filter == LogFilter.ALL) appendLine("\n=== Engine Output (${engine.log.size}) ===")
            appendLine(if (engine.log.isEmpty()) "(none)" else engine.log.takeLast(120).joinToString("\n"))
        }
        if (filter == LogFilter.ALL || filter == LogFilter.USB) {
            if (filter == LogFilter.ALL) appendLine("\n=== USB Broker (${usbLog.size}) ===")
            appendLine(if (usbLog.isEmpty()) "(none)" else usbLog.joinToString("\n"))
        }
    }.trimEnd()

    val fullExportText = buildString {
        appendLine("Spdhost ${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_SHA.take(7)})")
        appendLine()
        appendLine("=== Engine Events ===")
        appendLine(if (engine.events.isEmpty()) "(none)" else engine.events.joinToString("\n"))
        appendLine()
        appendLine("=== Engine Output ===")
        appendLine(if (engine.log.isEmpty()) "(none)" else engine.log.joinToString("\n"))
        appendLine()
        appendLine("=== USB Broker ===")
        appendLine(if (usbLog.isEmpty()) "(none)" else usbLog.joinToString("\n"))
    }.trimEnd()

    // Auto-scroll to newest lines whenever logs update.
    LaunchedEffect(bodyText.length, filter) {
        scroll.scrollTo(scroll.maxValue)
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
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Session & USB Logs", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onDismiss) { Text("Done") }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LogFilter.entries.forEach { f ->
                    FilterChip(
                        selected = filter == f,
                        onClick = { filter = f },
                        label = { Text(f.label) },
                    )
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 380.dp),
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(scroll)
                        .padding(12.dp),
                ) {
                    Mono(bodyText)
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        copyToClipboard(ctx, "Spdhost logs", fullExportText)
                        onNotify("Logs copied to clipboard")
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Copy")
                }
                OutlinedButton(
                    onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Spdhost Logs (${BuildConfig.VERSION_NAME})")
                            putExtra(Intent.EXTRA_TEXT, fullExportText)
                        }
                        runCatching { ctx.startActivity(Intent.createChooser(send, "Share logs")) }
                            .onFailure { onNotify("No app available to share logs") }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Share")
                }
                OutlinedButton(
                    onClick = {
                        onClear()
                        onNotify("Engine logs cleared")
                    },
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Clear logs", modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
