package io.github.seuj09.spdhost.ui

import android.net.Uri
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
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.loader.CustomLoader
import io.github.seuj09.spdhost.loader.CustomLoaderConfig

private data class AddrPreset(val label: String, val fdl1: String, val fdl2: String, val stub: String)

private val ADDR_PRESETS = listOf(
    AddrPreset("UMS9230 (T606/T616)", "0x65000800", "0x9efffe00", "0x65015f08"),
    AddrPreset("UMS512/312 (T610/T618/T310)", "0x5500", "0x9efffe00", "0x3ee8"),
    AddrPreset("SC9863A", "0x5000", "0x9efffe00", "0x4ee8"),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomLoaderDialog(
    existing: CustomLoaderConfig?,
    busy: Boolean,
    onSave: (
        label: String,
        fdl1Uri: Uri?,
        fdl1Addr: String,
        fdl2Uri: Uri?,
        fdl2Addr: String,
        stubUri: Uri?,
        stubAddr: String?,
        clearStub: Boolean,
    ) -> Unit,
    onClearCustom: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    var label by rememberSaveable { mutableStateOf(existing?.label ?: "Custom Chip") }
    var fdl1Addr by rememberSaveable { mutableStateOf(existing?.fdl1Addr ?: "0x65000800") }
    var fdl2Addr by rememberSaveable { mutableStateOf(existing?.fdl2Addr ?: "0x9efffe00") }
    var stubAddr by rememberSaveable { mutableStateOf(existing?.stubAddr ?: "") }
    var clearStub by rememberSaveable { mutableStateOf(false) }

    var fdl1Uri by remember { mutableStateOf<Uri?>(null) }
    var fdl2Uri by remember { mutableStateOf<Uri?>(null) }
    var stubUri by remember { mutableStateOf<Uri?>(null) }

    val pickFdl1 = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) fdl1Uri = uri
    }
    val pickFdl2 = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) fdl2Uri = uri
    }
    val pickStub = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            stubUri = uri
            clearStub = false
        }
    }

    val hasFdl1 = fdl1Uri != null || existing != null
    val hasFdl2 = fdl2Uri != null || existing != null
    val hasStubFile = (!clearStub && (stubUri != null || existing?.hasStub == true))
    val fdl1AddrValid = CustomLoader.isValidHexAddr(fdl1Addr)
    val fdl2AddrValid = CustomLoader.isValidHexAddr(fdl2Addr)
    val stubAddrTrim = stubAddr.trim()
    val stubValid = when {
        !hasStubFile && stubAddrTrim.isEmpty() -> true
        hasStubFile && CustomLoader.isValidHexAddr(stubAddrTrim) -> true
        else -> false
    }
    val canSave = !busy && label.isNotBlank() && hasFdl1 && hasFdl2 && fdl1AddrValid && fdl2AddrValid && stubValid

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom Loaders (BYO)") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    color = sem.warningContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = sem.onWarningContainer,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            "Custom loaders are unverified (not checked against the pinned fdl-pack). " +
                                "Write plans still SHA-256 bind every loader before execution.",
                            style = MaterialTheme.typography.bodySmall,
                            color = sem.onWarningContainer,
                        )
                    }
                }

                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Device / Chip Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("Quick address presets:", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ADDR_PRESETS.forEach { p ->
                        AssistChip(
                            onClick = {
                                fdl1Addr = p.fdl1
                                fdl2Addr = p.fdl2
                                if (hasStubFile) stubAddr = p.stub
                            },
                            label = { Text(p.label) },
                        )
                    }
                }

                HorizontalDivider()

                // FDL1
                Text("FDL1 (required)", style = MaterialTheme.typography.labelLarge)
                OutlinedButton(
                    onClick = { pickFdl1.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(
                        when {
                            fdl1Uri != null -> "New FDL1 picked"
                            existing != null -> "Keep ${existing.fdl1Name} (${existing.fdl1Sha256.take(8)}…)"
                            else -> "Pick FDL1 binary…"
                        }
                    )
                }
                OutlinedTextField(
                    value = fdl1Addr,
                    onValueChange = { fdl1Addr = it },
                    label = { Text("FDL1 load address (0x hex)") },
                    singleLine = true,
                    isError = !fdl1AddrValid,
                    supportingText = { if (!fdl1AddrValid) Text("Must start with 0x (e.g. 0x65000800 or 0x5500)") },
                    modifier = Modifier.fillMaxWidth(),
                )

                HorizontalDivider()

                // FDL2
                Text("FDL2 (required)", style = MaterialTheme.typography.labelLarge)
                OutlinedButton(
                    onClick = { pickFdl2.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(
                        when {
                            fdl2Uri != null -> "New FDL2 picked"
                            existing != null -> "Keep ${existing.fdl2Name} (${existing.fdl2Sha256.take(8)}…)"
                            else -> "Pick FDL2 binary…"
                        }
                    )
                }
                OutlinedTextField(
                    value = fdl2Addr,
                    onValueChange = { fdl2Addr = it },
                    label = { Text("FDL2 load address (0x hex)") },
                    singleLine = true,
                    isError = !fdl2AddrValid,
                    supportingText = { if (!fdl2AddrValid) Text("Must start with 0x (usually 0x9efffe00)") },
                    modifier = Modifier.fillMaxWidth(),
                )

                HorizontalDivider()

                // Optional stub
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("No-Verify Stub (optional)", style = MaterialTheme.typography.labelLarge)
                    if (hasStubFile || stubAddrTrim.isNotEmpty()) {
                        TextButton(onClick = {
                            stubUri = null
                            stubAddr = ""
                            clearStub = true
                        }) { Text("Clear stub") }
                    }
                }
                OutlinedButton(
                    onClick = { pickStub.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(
                        when {
                            stubUri != null -> "New stub picked"
                            !clearStub && existing?.hasStub == true -> "Keep ${existing.stubName ?: "stub.bin"}"
                            else -> "Pick exec_addr stub binary (optional)…"
                        }
                    )
                }
                OutlinedTextField(
                    value = stubAddr,
                    onValueChange = { stubAddr = it },
                    label = { Text("Stub address (0x hex, optional)") },
                    singleLine = true,
                    isError = !stubValid,
                    supportingText = {
                        if (!stubValid) {
                            Text(
                                if (hasStubFile) "Enter a valid 0x hex address for the picked stub"
                                else "Pick a stub binary file or leave address empty"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                if (existing != null) {
                    TextButton(
                        onClick = {
                            onClearCustom()
                            onDismiss()
                        },
                    ) {
                        Text("Remove saved custom loaders", color = sem.danger, fontWeight = FontWeight.Medium)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        label,
                        fdl1Uri,
                        fdl1Addr,
                        fdl2Uri,
                        fdl2Addr,
                        stubUri,
                        stubAddrTrim.ifEmpty { null },
                        clearStub,
                    )
                    onDismiss()
                },
                enabled = canSave,
            ) {
                Text("Save & Use")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
