package io.github.seuj09.spdhost.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.SpdhostApp
import io.github.seuj09.spdhost.dump.DumpState
import io.github.seuj09.spdhost.engine.EngineState
import io.github.seuj09.spdhost.engine.SessionArgs
import io.github.seuj09.spdhost.engine.SessionOptions
import io.github.seuj09.spdhost.engine.UnlockStage
import io.github.seuj09.spdhost.engine.UnlockState
import io.github.seuj09.spdhost.engine.formatBytes
import io.github.seuj09.spdhost.loader.LoaderState

/**
 * Full 5-session Guided Bootloader Unlock wizard (complete parity with
 * `no-root/scripts/lib/unlock.sh`) plus standalone Lock Status check.
 *
 * Every destructive step goes through `spdhost plan` -> `--confirm-plan SHA`
 * and persists backup paths in [UnlockRepo] so Step 6 restore survives restarts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnlockWizardSheet(
    app: SpdhostApp,
    unlock: UnlockState,
    loaders: LoaderState,
    dumps: DumpState,
    engine: EngineState,
    options: SessionOptions,
    planBusy: Boolean,
    onRunReadOnly: (String, (List<String>, String) -> List<String>) -> Unit,
    onRunRawSingleFdl: (String, List<String>) -> Unit,
    onRequestPlan: (String, (List<String>, String) -> List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cbootPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { app.unlock.stageCustomCboot(it) }
    }

    val cbootFile = app.unlock.resolveCboot(app.loaders.root, loaders)
    val fdl1Addr = app.unlock.resolveFdl1Addr(loaders)
    val busy = unlock.busy || engine.running || planBusy
    val hasLoader = loaders.hasActiveLoader

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = GlassSheetShape,
        containerColor = glassSheetContainerColor(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.LockOpen, contentDescription = null, tint = sem.danger, modifier = Modifier.size(22.dp))
                    Text("Bootloader Unlock", style = MaterialTheme.typography.titleLarge)
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }

            if (unlock.busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            if (unlock.needsRestore) {
                GlassBanner(accent = sem.danger) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.Warning, contentDescription = null, tint = sem.danger, modifier = Modifier.size(18.dp))
                            Text(
                                "Restore required before booting",
                                fontWeight = FontWeight.Bold,
                                color = sem.danger,
                            )
                        }
                        Text(
                            "splloader was erased in Step 3. Your backup is safe in ${unlock.workDir?.name ?: "unlock-work"}. Finish Step 5 or jump straight to Step 6 Restore below.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            unlock.error?.let { err ->
                GlassBanner(accent = sem.danger) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(err, style = MaterialTheme.typography.bodySmall, color = sem.danger)
                        TextButton(onClick = app.unlock::clearError) { Text("Dismiss") }
                    }
                }
            }

            unlock.message?.let { msg ->
                GlassBanner(accent = sem.info) {
                    Text(msg, style = MaterialTheme.typography.bodySmall)
                }
            }

            // Prerequisites & cboot status
            GlassCard(contentPadding = 14.dp) {
                Text("Requirements & cboot", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = when {
                        !hasLoader -> "Select your phone's exact model on the Device tab first."
                        cbootFile != null && unlock.customCboot != null ->
                            "Using custom cboot: ${unlock.customCbootName ?: cbootFile.name} (${formatBytes(cbootFile.length())})"
                        cbootFile != null ->
                            "Model cboot found: ${cbootFile.name} (${formatBytes(cbootFile.length())})"
                        else ->
                            "No model-specific fdl2-cboot.bin found beside active FDL1 (generic 'universal' has none). Pick your model or load fdl2-cboot.bin below."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (cbootFile != null) sem.success else sem.warning,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassOutlinedButton(
                        onClick = { cbootPicker.launch(arrayOf("*/*")) },
                        enabled = !busy,
                    ) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(5.dp))
                        Text(if (unlock.customCboot != null) "Change cboot" else "Pick fdl2-cboot.bin")
                    }
                    if (unlock.customCboot != null) {
                        TextButton(onClick = app.unlock::clearCustomCboot, enabled = !busy) { Text("Clear") }
                    }
                }
            }

            // Standalone Lock Status Check
            GlassCard(contentPadding = 14.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Lock Status (read-only)", style = MaterialTheme.typography.titleMedium)
                    unlock.lockStatus?.let { st ->
                        GlassPill(accent = if (st.unlocked) sem.success else sem.warning) {
                            Text(
                                if (st.unlocked) "UNLOCKED" else "LOCKED",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (st.unlocked) sem.success else sem.warning,
                            )
                        }
                    }
                }
                Text(
                    "Reads 64 bytes at miscdata+8192 without modifying the phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                unlock.lockStatus?.let { st ->
                    Mono("${st.summary}\nData: ${st.asciiPreview}")
                }
                GlassOutlinedButton(
                    onClick = {
                        val out = app.unlock.statusOutputFile().absolutePath
                        onRunReadOnly("Read lock status") { l, _ ->
                            SessionArgs.readUnlockStatus(l, out, SessionArgs.Ending.RESET, options)
                        }
                        onDismiss()
                    },
                    enabled = !busy && hasLoader,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Check Lock Status")
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Text("Guided 6-Step Unlock Sequence", style = MaterialTheme.typography.titleMedium)
            Text(
                "Current stage: ${unlock.stage.label}. Between sessions, unplug and hold the boot key again before reconnecting.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // Step 1: Backup splloader + uboot (read-only)
            UnlockStepCard(
                step = 1,
                title = "Back up splloader & uboot (safe)",
                done = unlock.stage.stepIndex >= 1,
                detail = if (unlock.splBackup?.isFile == true && unlock.ubootBackup?.isFile == true) {
                    "Saved splloader.img (${formatBytes(unlock.splBackup.length())}) + ${unlock.ubootRow ?: "uboot"}."
                } else {
                    "Reads splloader (256 KiB) + uboot into crash-safe storage. Nothing is erased."
                },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton(
                        onClick = {
                            val (workDir, splFile) = app.unlock.prepareNewWorkDir()
                            onRunReadOnly("Unlock Step 1: Backup splloader + uboot") { l, dir ->
                                SessionArgs.unlockBackup(l, dir, splFile.absolutePath, workDir.absolutePath, options)
                            }
                            onDismiss()
                        },
                        enabled = !busy && hasLoader && !unlock.needsRestore,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Run Step 1 Backup")
                    }
                    if (unlock.workDir != null && unlock.stage == UnlockStage.IDLE) {
                        GlassOutlinedButton(
                            onClick = { app.unlock.verifyStep1Backup() },
                            enabled = !busy,
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // Step 2: Offline gen-spl-unlock
            UnlockStepCard(
                step = 2,
                title = "Build spl-unlock.bin (offline)",
                done = unlock.stage.stepIndex >= 2,
                detail = unlock.splUnlockFile?.let {
                    "Built ${it.name} (${formatBytes(it.length())})" + if (unlock.usedLegacy) " [legacy]" else ""
                } ?: "Patches signature check sites offline from your Step 1 splloader backup.",
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton(
                        onClick = { app.unlock.generateSplUnlock(legacy = false) },
                        enabled = !busy && unlock.splBackup?.isFile == true && !unlock.needsRestore,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Build spl-unlock.bin")
                    }
                    if (unlock.patchedZeroSites || unlock.stage.stepIndex >= 1) {
                        GlassOutlinedButton(
                            onClick = { app.unlock.generateSplUnlock(legacy = true) },
                            enabled = !busy && unlock.splBackup?.isFile == true && !unlock.needsRestore,
                        ) {
                            Text("Try Legacy")
                        }
                    }
                }
            }

            // Step 3: Erase splloader_bak + splloader (PLAN_DANGEROUS)
            UnlockStepCard(
                step = 3,
                title = "Erase splloader_bak & splloader",
                done = unlock.stage.stepIndex >= 3,
                danger = true,
                detail = "Phone will not boot Android until Step 6 restores your backup. Requires Plan confirmation.",
            ) {
                GlassButton(
                    onClick = {
                        onRequestPlan("Unlock Step 3: danger-erase splloader") { l, dir ->
                            SessionArgs.unlockEraseSpl(l, dir, options)
                        }
                        onDismiss()
                    },
                    enabled = !busy && hasLoader && dumps.hasStateTable && unlock.splUnlockFile != null && cbootFile != null,
                    accent = sem.danger,
                    contentColor = sem.onDanger,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Review Plan: Step 3 Erase")
                }
            }

            // Step 4: Flash fdl2-cboot onto active uboot
            UnlockStepCard(
                step = 4,
                title = "Flash fdl2-cboot onto ${unlock.ubootRow ?: "uboot"}",
                done = unlock.stage.stepIndex >= 4,
                danger = true,
                detail = "Temporarily writes model cboot to ${unlock.ubootRow ?: "uboot"} so the unlock loader can execute.",
            ) {
                GlassButton(
                    onClick = {
                        val row = unlock.ubootRow ?: return@GlassButton
                        val cb = cbootFile ?: return@GlassButton
                        onRequestPlan("Unlock Step 4: write-part-plain $row") { l, dir ->
                            SessionArgs.unlockFlashCboot(l, dir, row, cb.absolutePath, options)
                        }
                        onDismiss()
                    },
                    enabled = !busy && hasLoader && dumps.hasStateTable && unlock.stage.stepIndex >= 3 &&
                        unlock.ubootRow != null && cbootFile != null,
                    accent = sem.danger,
                    contentColor = sem.onDanger,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Review Plan: Step 4 Flash cboot")
                }
            }

            // Step 5: Send spl-unlock.bin as FDL1 (disconnect = success)
            UnlockStepCard(
                step = 5,
                title = "Run spl-unlock.bin (single FDL)",
                done = unlock.stage.stepIndex >= 5,
                detail = "Sends spl-unlock.bin at ${fdl1Addr ?: "FDL1 addr"} with no FDL2. USB disconnect is expected and indicates it ran. Check Lock Status right after.",
            ) {
                GlassButton(
                    onClick = {
                        val f = unlock.splUnlockFile ?: return@GlassButton
                        val addr = fdl1Addr ?: return@GlassButton
                        val cmds = SessionArgs.unlockSendLoader(f.absolutePath, addr, options)
                        onRunRawSingleFdl("Unlock Step 5: Send ${f.name}", cmds)
                        onDismiss()
                    },
                    enabled = !busy && unlock.splUnlockFile != null && fdl1Addr != null && unlock.stage.stepIndex >= 4,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Run Step 5 Unlock Loader")
                }
            }

            // Step 6: Mandatory Restore splloader + uboot
            UnlockStepCard(
                step = 6,
                title = "Restore splloader & ${unlock.ubootRow ?: "uboot"}",
                done = unlock.stage == UnlockStage.RESTORED,
                detail = "Restores your original backed-up splloader and uboot so the phone boots normally again.",
            ) {
                GlassButton(
                    onClick = {
                        val spl = unlock.splBackup ?: return@GlassButton
                        val uboot = unlock.ubootBackup ?: return@GlassButton
                        val row = unlock.ubootRow ?: return@GlassButton
                        onRequestPlan("Unlock Step 6: Restore splloader + $row") { l, dir ->
                            SessionArgs.unlockRestoreBackup(l, dir, spl.absolutePath, row, uboot.absolutePath, options)
                        }
                        onDismiss()
                    },
                    enabled = !busy && hasLoader && dumps.hasStateTable &&
                        unlock.splBackup?.isFile == true && unlock.ubootBackup?.isFile == true && unlock.ubootRow != null,
                    accent = sem.success,
                    contentColor = sem.onSuccess,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Review Plan: Step 6 Restore Backup")
                }
            }

            if (!unlock.needsRestore && unlock.stage != UnlockStage.IDLE) {
                GlassOutlinedButton(
                    onClick = app.unlock::resetWizard,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Reset Wizard State")
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun UnlockStepCard(
    step: Int,
    title: String,
    done: Boolean,
    detail: String,
    danger: Boolean = false,
    action: @Composable () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val accent = when {
        done -> sem.success
        danger -> sem.danger
        else -> null
    }
    GlassCard(accent = accent, contentPadding = 14.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Step $step · $title",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (danger && !done) sem.danger else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (done) {
                GlassPill(accent = sem.success) {
                    Text("Done", style = MaterialTheme.typography.labelSmall, color = sem.success, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        action()
    }
}
