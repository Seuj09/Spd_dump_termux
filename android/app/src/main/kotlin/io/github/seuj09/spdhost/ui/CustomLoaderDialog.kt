package io.github.seuj09.spdhost.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            GlassModalCard {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GlassIconTile(
                        icon = Icons.Rounded.Memory,
                        accent = MaterialTheme.colorScheme.primary,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Custom Loaders",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Stage FDL1, FDL2 & optional no-verify stub",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

                // Scrollable Body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 430.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassBanner(accent = sem.warning) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = sem.warning,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                "Custom loaders are unverified. Write plans still SHA-256 bind every loader before running.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }

                    GlassTextField(
                        value = label,
                        onValueChange = { label = it },
                        label = "Device / Chip Label",
                        singleLine = true,
                    )

                    GlassSectionLabel("QUICK ADDRESS PRESETS")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ADDR_PRESETS.forEach { p ->
                            val matches = fdl1Addr.equals(p.fdl1, ignoreCase = true) &&
                                fdl2Addr.equals(p.fdl2, ignoreCase = true)
                            GlassChip(
                                selected = matches,
                                onClick = {
                                    fdl1Addr = p.fdl1
                                    fdl2Addr = p.fdl2
                                    if (hasStubFile) stubAddr = p.stub
                                },
                                label = p.label,
                            )
                        }
                    }

                    // FDL1 Card
                    GlassCard(shape = GlassInnerShape, contentPadding = 12.dp) {
                        GlassSectionLabel("FDL1 (REQUIRED)")
                        GlassOutlinedButton(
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
                        GlassTextField(
                            value = fdl1Addr,
                            onValueChange = { fdl1Addr = it },
                            label = "FDL1 load address (0x hex)",
                            placeholder = "0x65000800",
                            singleLine = true,
                            trailingIcon = if (!fdl1AddrValid) {
                                {
                                    Icon(
                                        Icons.Rounded.Error,
                                        contentDescription = null,
                                        tint = sem.danger,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                null
                            },
                        )
                        if (!fdl1AddrValid) {
                            Text(
                                text = "Must start with 0x (e.g. 0x65000800 or 0x5500)",
                                style = MaterialTheme.typography.labelSmall,
                                color = sem.danger,
                            )
                        }
                    }

                    // FDL2 Card
                    GlassCard(shape = GlassInnerShape, contentPadding = 12.dp) {
                        GlassSectionLabel("FDL2 (REQUIRED)")
                        GlassOutlinedButton(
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
                        GlassTextField(
                            value = fdl2Addr,
                            onValueChange = { fdl2Addr = it },
                            label = "FDL2 load address (0x hex)",
                            placeholder = "0x9efffe00",
                            singleLine = true,
                            trailingIcon = if (!fdl2AddrValid) {
                                {
                                    Icon(
                                        Icons.Rounded.Error,
                                        contentDescription = null,
                                        tint = sem.danger,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                null
                            },
                        )
                        if (!fdl2AddrValid) {
                            Text(
                                text = "Must start with 0x (usually 0x9efffe00)",
                                style = MaterialTheme.typography.labelSmall,
                                color = sem.danger,
                            )
                        }
                    }

                    // Optional No-Verify Stub Card
                    GlassCard(shape = GlassInnerShape, contentPadding = 12.dp) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlassSectionLabel("NO-VERIFY STUB (OPTIONAL)")
                            if (hasStubFile || stubAddrTrim.isNotEmpty()) {
                                GlassOutlinedButton(
                                    onClick = {
                                        stubUri = null
                                        stubAddr = ""
                                        clearStub = true
                                    },
                                    accent = sem.warning,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Text("Clear stub", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        GlassOutlinedButton(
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
                        GlassTextField(
                            value = stubAddr,
                            onValueChange = { stubAddr = it },
                            label = "Stub address (0x hex, optional)",
                            placeholder = "0x65015f08",
                            singleLine = true,
                            trailingIcon = if (!stubValid) {
                                {
                                    Icon(
                                        Icons.Rounded.Error,
                                        contentDescription = null,
                                        tint = sem.danger,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                null
                            },
                        )
                        if (!stubValid) {
                            Text(
                                text = if (hasStubFile) "Enter a valid 0x hex address for the picked stub"
                                else "Pick a stub binary file or leave address empty",
                                style = MaterialTheme.typography.labelSmall,
                                color = sem.danger,
                            )
                        }
                    }

                    if (existing != null) {
                        GlassOutlinedButton(
                            onClick = {
                                onClearCustom()
                                onDismiss()
                            },
                            accent = sem.danger,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Remove saved custom loaders", fontWeight = FontWeight.Medium)
                        }
                    }
                }

                // Footer Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassOutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Cancel")
                    }
                    GlassButton(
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
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Save & Use", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
