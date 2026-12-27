package io.github.seuj09.spdhost.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.loader.CustomLoader
import io.github.seuj09.spdhost.loader.CustomLoaderConfig
import kotlinx.coroutines.launch

private data class AddrPreset(val label: String, val fdl1: String, val fdl2: String, val stub: String)

private val ADDR_PRESETS = listOf(
    AddrPreset("UMS9230 (T606/T616)", "0x65000800", "0x9efffe00", "0x65015f08"),
    AddrPreset("UMS512/312 (T610/T618/T310)", "0x5500", "0x9efffe00", "0x3ee8"),
    AddrPreset("SC9863A", "0x5000", "0x9efffe00", "0x4ee8"),
)

private fun resolveUriDisplayName(ctx: Context, uri: Uri): String {
    val queried = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
    return queried?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "selected binary"
}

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
        onResult: (ok: Boolean, error: String?) -> Unit,
    ) -> Unit,
    onClearCustom: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val focusManager = LocalFocusManager.current
    val sem = LocalSpdhostColors.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val scope = rememberCoroutineScope()
    val dividerColor = if (style == UiStyle.MINIMAL_OBSIDIAN) {
        exp.surfaceBorder
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    }

    var label by rememberSaveable { mutableStateOf(existing?.label ?: "Custom Chip") }
    var fdl1Addr by rememberSaveable { mutableStateOf(existing?.fdl1Addr ?: "0x65000800") }
    var fdl2Addr by rememberSaveable { mutableStateOf(existing?.fdl2Addr ?: "0x9efffe00") }
    var stubAddr by rememberSaveable { mutableStateOf(existing?.stubAddr ?: "") }
    var clearStub by rememberSaveable { mutableStateOf(false) }

    // Persist picked URIs and display names across rotation.
    var fdl1UriStr by rememberSaveable { mutableStateOf<String?>(null) }
    var fdl1PickedName by rememberSaveable { mutableStateOf<String?>(null) }
    var fdl2UriStr by rememberSaveable { mutableStateOf<String?>(null) }
    var fdl2PickedName by rememberSaveable { mutableStateOf<String?>(null) }
    var stubUriStr by rememberSaveable { mutableStateOf<String?>(null) }
    var stubPickedName by rememberSaveable { mutableStateOf<String?>(null) }

    var saving by remember { mutableStateOf(false) }
    var inlineError by rememberSaveable { mutableStateOf<String?>(null) }
    val isBusy = busy || saving

    val fdl1Uri = remember(fdl1UriStr) { fdl1UriStr?.let(Uri::parse) }
    val fdl2Uri = remember(fdl2UriStr) { fdl2UriStr?.let(Uri::parse) }
    val stubUri = remember(stubUriStr) { stubUriStr?.let(Uri::parse) }

    val pickFdl1 = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            fdl1UriStr = uri.toString()
            fdl1PickedName = resolveUriDisplayName(ctx, uri)
            inlineError = null
        }
    }
    val pickFdl2 = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            fdl2UriStr = uri.toString()
            fdl2PickedName = resolveUriDisplayName(ctx, uri)
            inlineError = null
        }
    }
    val pickStub = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            stubUriStr = uri.toString()
            stubPickedName = resolveUriDisplayName(ctx, uri)
            clearStub = false
            inlineError = null
        }
    }

    val hasFdl1 = fdl1Uri != null || existing != null
    val hasFdl2 = fdl2Uri != null || existing != null
    val hasStubFile = (!clearStub && (stubUri != null || existing?.hasStub == true))
    val fdl1AddrValid = CustomLoader.isValidHexAddr(fdl1Addr)
    val fdl2AddrValid = CustomLoader.isValidHexAddr(fdl2Addr)
    val stubAddrTrim = stubAddr.trim()
    val stubValid = when {
        hasStubFile -> CustomLoader.isValidHexAddr(stubAddrTrim)
        stubAddrTrim.isEmpty() -> true
        else -> CustomLoader.isValidHexAddr(stubAddrTrim)
    }
    val canSave = !isBusy && label.isNotBlank() && hasFdl1 && hasFdl2 && fdl1AddrValid && fdl2AddrValid && stubValid

    val hexKeyboard = KeyboardOptions(
        keyboardType = KeyboardType.Ascii,
        autoCorrectEnabled = false,
        imeAction = ImeAction.Done,
    )

    GlassModalDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
    ) {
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

        if (isBusy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        inlineError?.let { err ->
            GlassBanner(accent = sem.danger) {
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = sem.danger,
                )
            }
        }

        HorizontalDivider(color = dividerColor)

        // Scrollable Body (flattened layout — no card-in-card nesting)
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
                onValueChange = { label = it; inlineError = null },
                label = "Device / Chip Label",
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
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
                            stubAddr = p.stub
                            inlineError = null
                        },
                        label = p.label,
                    )
                }
            }

            HorizontalDivider(color = dividerColor)

            // FDL1
            GlassSectionLabel("FDL1 (REQUIRED)")
            GlassOutlinedButton(
                onClick = { pickFdl1.launch(arrayOf("*/*")) },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text(
                    text = when {
                        fdl1PickedName != null -> "Picked: $fdl1PickedName"
                        existing != null -> "Keep ${existing.fdl1Name} (${existing.fdl1Sha256.take(8)}…)"
                        else -> "Pick FDL1 binary…"
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            GlassTextField(
                value = fdl1Addr,
                onValueChange = { fdl1Addr = it; inlineError = null },
                label = "FDL1 load address (0x hex)",
                placeholder = "0x65000800",
                singleLine = true,
                isError = !fdl1AddrValid,
                supportingText = if (!fdl1AddrValid) "Must start with 0x (e.g. 0x65000800 or 0x5500)" else null,
                keyboardOptions = hexKeyboard,
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                trailingIcon = if (!fdl1AddrValid) {
                    { Icon(Icons.Rounded.Error, contentDescription = null, tint = sem.danger, modifier = Modifier.size(18.dp)) }
                } else null,
            )

            HorizontalDivider(color = dividerColor)

            // FDL2
            GlassSectionLabel("FDL2 (REQUIRED)")
            GlassOutlinedButton(
                onClick = { pickFdl2.launch(arrayOf("*/*")) },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text(
                    text = when {
                        fdl2PickedName != null -> "Picked: $fdl2PickedName"
                        existing != null -> "Keep ${existing.fdl2Name} (${existing.fdl2Sha256.take(8)}…)"
                        else -> "Pick FDL2 binary…"
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            GlassTextField(
                value = fdl2Addr,
                onValueChange = { fdl2Addr = it; inlineError = null },
                label = "FDL2 load address (0x hex)",
                placeholder = "0x9efffe00",
                singleLine = true,
                isError = !fdl2AddrValid,
                supportingText = if (!fdl2AddrValid) "Must start with 0x (usually 0x9efffe00)" else null,
                keyboardOptions = hexKeyboard,
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                trailingIcon = if (!fdl2AddrValid) {
                    { Icon(Icons.Rounded.Error, contentDescription = null, tint = sem.danger, modifier = Modifier.size(18.dp)) }
                } else null,
            )

            HorizontalDivider(color = dividerColor)

            // Optional No-Verify Stub
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassSectionLabel("NO-VERIFY STUB (OPTIONAL)")
                if (hasStubFile || stubAddrTrim.isNotEmpty()) {
                    GlassOutlinedButton(
                        onClick = {
                            stubUriStr = null
                            stubPickedName = null
                            stubAddr = ""
                            clearStub = true
                            inlineError = null
                        },
                        enabled = !isBusy,
                        accent = sem.warning,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text("Clear stub", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            GlassOutlinedButton(
                onClick = { pickStub.launch(arrayOf("*/*")) },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text(
                    text = when {
                        stubPickedName != null -> "Picked: $stubPickedName"
                        !clearStub && existing?.hasStub == true -> "Keep ${existing.stubName ?: "stub.bin"}"
                        else -> "Pick exec_addr stub binary (optional)…"
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            GlassTextField(
                value = stubAddr,
                onValueChange = { stubAddr = it; inlineError = null },
                label = "Stub address (0x hex, optional)",
                placeholder = "0x65015f08",
                singleLine = true,
                isError = !stubValid,
                supportingText = when {
                    !stubValid -> "Enter a valid 0x hex address for the stub"
                    !hasStubFile && stubAddrTrim.isNotEmpty() -> "Pick a stub binary above to use this address (ignored otherwise)"
                    else -> null
                },
                keyboardOptions = hexKeyboard,
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                trailingIcon = if (!stubValid) {
                    { Icon(Icons.Rounded.Error, contentDescription = null, tint = sem.danger, modifier = Modifier.size(18.dp)) }
                } else null,
            )

            if (existing != null) {
                GlassOutlinedButton(
                    onClick = {
                        onClearCustom()
                        onDismiss()
                    },
                    enabled = !isBusy,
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
                enabled = !isBusy,
                modifier = Modifier.weight(1f),
            ) {
                Text("Cancel")
            }
            GlassButton(
                onClick = {
                    inlineError = null
                    saving = true
                    onSave(
                        label,
                        fdl1Uri,
                        fdl1Addr,
                        fdl2Uri,
                        fdl2Addr,
                        stubUri,
                        if (hasStubFile) stubAddrTrim.ifEmpty { null } else null,
                        clearStub || !hasStubFile,
                    ) { ok, err ->
                        scope.launch {
                            saving = false
                            if (ok) {
                                onDismiss()
                            } else {
                                inlineError = err ?: "Couldn't save custom loaders"
                            }
                        }
                    }
                },
                enabled = canSave,
                modifier = Modifier.weight(1f),
            ) {
                Text(if (isBusy) "Saving…" else "Save & Use", fontWeight = FontWeight.Bold)
            }
        }
    }
}
