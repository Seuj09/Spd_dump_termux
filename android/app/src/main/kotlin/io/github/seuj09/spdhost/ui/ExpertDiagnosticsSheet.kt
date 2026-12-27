package io.github.seuj09.spdhost.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.engine.CoreProbe
import io.github.seuj09.spdhost.engine.SessionOptions
import io.github.seuj09.spdhost.engine.TransportMode
import io.github.seuj09.spdhost.loader.LoaderState
import io.github.seuj09.spdhost.usb.DeviceInfo
import io.github.seuj09.spdhost.usb.RootProbeState
import io.github.seuj09.spdhost.usb.RootStatus
import io.github.seuj09.spdhost.usb.RootUsbDevice
import io.github.seuj09.spdhost.usb.ShizukuState
import io.github.seuj09.spdhost.usb.ShizukuStatus
import io.github.seuj09.spdhost.usb.UsbState
import io.github.seuj09.spdhost.usb.device
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExpertDiagnosticsSheet(
    root: RootStatus,
    shizuku: ShizukuStatus,
    usb: UsbState,
    options: SessionOptions,
    core: CoreProbe?,
    loaders: LoaderState,
    engineRunning: Boolean,
    onProbeRoot: () -> Unit,
    onProbeShizuku: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onScanRootUsb: () -> Unit,
    onRescanNoRootUsb: () -> Unit,
    onProbeNandId: () -> Unit,
    onDiagKickPing: () -> Unit,
    onReconnectStagePing: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isRootMode = options.transportMode == TransportMode.ROOT_DIRECT

    val rootPillLabel = when (root.state) {
        RootProbeState.AVAILABLE -> "Root Ready"
        RootProbeState.PROBING -> "Probing…"
        RootProbeState.UNAVAILABLE -> "Unavailable"
        RootProbeState.UNKNOWN -> "Not Probed"
    }
    val rootPillAccent = when (root.state) {
        RootProbeState.AVAILABLE -> sem.success
        RootProbeState.PROBING -> sem.info
        RootProbeState.UNAVAILABLE -> sem.warning
        RootProbeState.UNKNOWN -> null
    }

    val shizukuPillLabel = when (shizuku.state) {
        ShizukuState.READY -> "Ready"
        ShizukuState.PERMISSION_REQUIRED -> "Permission Needed"
        ShizukuState.STOPPED -> "Stopped"
        ShizukuState.NOT_INSTALLED -> "Not Installed"
        ShizukuState.UNAVAILABLE -> "Unavailable"
        ShizukuState.UNKNOWN -> "Not Probed"
    }
    val shizukuPillAccent = when (shizuku.state) {
        ShizukuState.READY -> sem.success
        ShizukuState.PERMISSION_REQUIRED -> sem.info
        ShizukuState.STOPPED, ShizukuState.NOT_INSTALLED, ShizukuState.UNAVAILABLE -> sem.warning
        ShizukuState.UNKNOWN -> null
    }
    val shizukuBackendText = when (val uid = shizuku.uid) {
        0 -> "Root · uid 0"
        2000 -> "ADB shell · uid 2000"
        null -> when (shizuku.state) {
            ShizukuState.NOT_INSTALLED -> "Shizuku app not installed"
            ShizukuState.STOPPED -> "service not running"
            ShizukuState.UNKNOWN -> "not probed"
            else -> "unavailable"
        }
        else -> "uid $uid"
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    GlassIconTile(
                        icon = Icons.Rounded.Build,
                        accent = sem.info,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Expert Diagnostics",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Transport: ${options.transportMode.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                GlassOutlinedButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text("Done", style = MaterialTheme.typography.labelLarge)
                }
            }

            // 1. Root Environment Health
            GlassCard(shape = shapes.inner, contentPadding = 12.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Security,
                            contentDescription = null,
                            tint = rootPillAccent ?: MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        GlassSectionLabel("Root Environment Health")
                    }
                    GlassPill(accent = rootPillAccent) {
                        Text(
                            text = rootPillLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = rootPillAccent ?: MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                if (root.state == RootProbeState.PROBING) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }

                Mono(
                    buildString {
                        appendLine("su        ${root.suProvider ?: "not detected"}")
                        appendLine("pkg       ${root.packageName.ifBlank { "io.github.seuj09.spdhost" }}")
                        if (root.appUid >= 0) {
                            appendLine("app uid   ${root.appUid}")
                        }
                        appendLine(
                            "uid       ${
                                when (root.state) {
                                    RootProbeState.AVAILABLE -> "0 (root)"
                                    RootProbeState.PROBING -> "checking…"
                                    RootProbeState.UNAVAILABLE -> "denied / unavailable"
                                    RootProbeState.UNKNOWN -> "not probed"
                                }
                            }",
                        )
                        appendLine(
                            "selinux   ${
                                when {
                                    root.selinuxCoreOk -> "libspdhost.so caps OK"
                                    root.state == RootProbeState.UNKNOWN -> "untested"
                                    root.state == RootProbeState.PROBING -> "testing…"
                                    else -> "failed / blocked"
                                }
                            }",
                        )
                        appendLine(
                            "core      ${core?.caps?.version?.let { "v$it (${core.caps.caps.size} caps)" } ?: "unavailable"}",
                        )
                        root.error?.takeIf { it.isNotBlank() }?.let { appendLine("error     $it") }
                    }.trimEnd(),
                )

                GlassOutlinedButton(
                    onClick = onProbeRoot,
                    enabled = root.state != RootProbeState.PROBING && !engineRunning,
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Re-probe Root")
                }
            }

            // 2. Shizuku Bridge Health
            GlassCard(shape = shapes.inner, contentPadding = 12.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = shizukuPillAccent ?: MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        GlassSectionLabel("Shizuku Bridge Health")
                    }
                    GlassPill(accent = shizukuPillAccent) {
                        Text(
                            text = shizukuPillLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = shizukuPillAccent ?: MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                Mono(
                    buildString {
                        appendLine("state     ${shizuku.state.name.lowercase(Locale.US)}")
                        appendLine("backend   $shizukuBackendText")
                        appendLine("binder    ${shizuku.binderVersion?.let { "v$it" } ?: "not connected"}")
                        shizuku.lastGrantSummary?.takeIf { it.isNotBlank() }?.let {
                            appendLine("grant     $it")
                        }
                        shizuku.error?.takeIf { it.isNotBlank() }?.let {
                            appendLine("error     $it")
                        }
                    }.trimEnd(),
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GlassOutlinedButton(
                        onClick = onProbeShizuku,
                        enabled = !engineRunning,
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Check Shizuku")
                    }
                    if (shizuku.state == ShizukuState.PERMISSION_REQUIRED) {
                        GlassButton(
                            onClick = onRequestShizukuPermission,
                            enabled = !engineRunning,
                        ) {
                            Text("Grant Permission", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // 3. Live USB Bus Inspector
            GlassCard(shape = shapes.inner, contentPadding = 12.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Usb,
                            contentDescription = null,
                            tint = sem.info,
                            modifier = Modifier.size(18.dp),
                        )
                        GlassSectionLabel(if (isRootMode) "Live /dev/bus/usb Inspector" else "UsbBroker Bus Inspector")
                    }
                    if (isRootMode && root.lastScanMs > 0L) {
                        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(root.lastScanMs))
                        Text(
                            text = ts,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (isRootMode) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        GlassButton(
                            onClick = onScanRootUsb,
                            enabled = root.state == RootProbeState.AVAILABLE && !root.scanningUsb && !engineRunning,
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Scan /dev/bus/usb", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (root.scanningUsb) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    if (root.state != RootProbeState.AVAILABLE) {
                        Text(
                            "Grant root via Re-probe Root above to inspect /dev/bus/usb directly.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (root.devices.isEmpty()) {
                        Text(
                            if (root.lastScanMs == 0L) "Tap Scan /dev/bus/usb to enumerate attached USB devices."
                            else "No USB devices reported on /dev/bus/usb.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            root.devices.forEach { dev ->
                                RootUsbDeviceRow(dev)
                            }
                        }
                    }
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        GlassOutlinedButton(
                            onClick = onRescanNoRootUsb,
                            enabled = !engineRunning,
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Rescan UsbManager")
                        }
                        if (root.state == RootProbeState.AVAILABLE) {
                            GlassOutlinedButton(
                                onClick = onScanRootUsb,
                                enabled = !root.scanningUsb && !engineRunning,
                            ) {
                                Text("Scan /dev/bus/usb")
                            }
                        }
                    }
                    when (usb) {
                        is UsbState.Multiple -> {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                usb.devices.forEach { d -> NoRootUsbDeviceRow(d, stateLabel = "Multiple") }
                            }
                        }
                        else -> {
                            val d = usb.device
                            if (d != null) {
                                NoRootUsbDeviceRow(
                                    d,
                                    stateLabel = when (usb) {
                                        is UsbState.Opened -> "Opened (fd ${usb.fd})"
                                        is UsbState.Granted -> "Granted"
                                        is UsbState.Found -> "Found"
                                        is UsbState.PermissionRequested -> "Awaiting permission"
                                        is UsbState.Denied -> "Denied"
                                        is UsbState.OpenFailed -> "Open failed"
                                        is UsbState.Unsupported -> "Unsupported"
                                        is UsbState.Detached -> "Detached"
                                        else -> ""
                                    },
                                )
                            } else {
                                Text(
                                    "No Spreadtrum (1782) device attached via Android UsbManager.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(
                color = if (style == UiStyle.MINIMAL_OBSIDIAN) exp.surfaceBorder else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )

            // 3. Read-Only Hardware Probes
            GlassCard(shape = shapes.inner, contentPadding = 12.dp) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    GlassSectionLabel("Read-Only Hardware Probes")
                }
                Text(
                    "Non-destructive diagnostic commands. Launches a read-only session and closes this sheet so you can follow output on Device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton(
                        onClick = {
                            onDismiss()
                            onProbeNandId()
                        },
                        enabled = !engineRunning && loaders.hasActiveLoader,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Probe NAND ID (nand_id)", fontWeight = FontWeight.SemiBold)
                    }
                    if (!loaders.hasActiveLoader) {
                        Text(
                            "Select a phone model or Custom Loaders on Device to run Probe NAND ID.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    GlassOutlinedButton(
                        onClick = {
                            onDismiss()
                            onDiagKickPing()
                        },
                        enabled = !engineRunning,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Diag Kick -> BROM (--kick ping)")
                    }
                    GlassOutlinedButton(
                        onClick = {
                            onDismiss()
                            onReconnectStagePing()
                        },
                        enabled = !engineRunning,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.HealthAndSafety, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Reconnect Stage Probe (--stage)")
                    }
                }
            }
        }
    }
}

@Composable
private fun RootUsbDeviceRow(dev: RootUsbDevice) {
    val sem = LocalSpdhostColors.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current
    val tag = when {
        dev.isBrom -> "BROM" to sem.success
        dev.isDiag -> "DIAG" to sem.warning
        dev.isSprd -> "SPRD" to sem.info
        else -> null
    }
    Surface(
        color = if (style == UiStyle.MINIMAL_OBSIDIAN) exp.canvas else sem.monoSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = shapes.inner,
        border = if (style == UiStyle.MINIMAL_OBSIDIAN) {
            BorderStroke(1.dp, tag?.second?.copy(alpha = 0.45f) ?: exp.surfaceBorder)
        } else {
            tag?.second?.let { BorderStroke(1.dp, it.copy(alpha = 0.30f)) }
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${dev.vidPid}  bus ${dev.bus} dev ${dev.dev}",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = buildString {
                        if (dev.product.isNotBlank()) append(dev.product) else append("USB device")
                        if (dev.speed.isNotBlank()) append(" · ${dev.speed}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            tag?.let { (label, accent) ->
                Spacer(Modifier.size(8.dp))
                GlassPill(accent = accent) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun NoRootUsbDeviceRow(dev: DeviceInfo, stateLabel: String) {
    val sem = LocalSpdhostColors.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current
    val tag = when {
        dev.isBrom -> "BROM" to sem.success
        dev.isDiag -> "DIAG" to sem.warning
        dev.isSprd -> "SPRD" to sem.info
        else -> null
    }
    Surface(
        color = if (style == UiStyle.MINIMAL_OBSIDIAN) exp.canvas else sem.monoSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = shapes.inner,
        border = if (style == UiStyle.MINIMAL_OBSIDIAN) {
            BorderStroke(1.dp, tag?.second?.copy(alpha = 0.45f) ?: exp.surfaceBorder)
        } else {
            tag?.second?.let { BorderStroke(1.dp, it.copy(alpha = 0.30f)) }
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${dev.vidPid}  ${dev.name}",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = buildString {
                        append(dev.product ?: "Spreadtrum device")
                        if (stateLabel.isNotBlank()) append(" · $stateLabel")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            tag?.let { (label, accent) ->
                Spacer(Modifier.size(8.dp))
                GlassPill(accent = accent) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}
