// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 Seuj09 — https://github.com/Seuj09/Spd_dump_termux
package io.github.seuj09.spdhost

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.seuj09.spdhost.engine.EngineLaunchPolicy
import io.github.seuj09.spdhost.engine.EngineService
import io.github.seuj09.spdhost.ui.AppRoot
import io.github.seuj09.spdhost.ui.SpdhostTheme

/**
 * singleTop (manifest): plugging the phone while the app is open delivers the
 * USB_DEVICE_ATTACHED intent here through onNewIntent instead of stacking a
 * second Activity.
 */
class MainActivity : ComponentActivity() {
    private val app get() = application as SpdhostApp

    // POST_NOTIFICATIONS is a runtime permission on 33+ only (ApiGates). A
    // denial does not block the session: the FGS still runs, its
    // notification is just hidden. Pending start lives on SpdhostApp so
    // Activity rotation while the permission dialog is open never drops it.
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        val pending = app.pendingStart
        app.pendingStart = null
        pending?.let { EngineService.start(this, it.commands, it.frpPart) }
    }

    /** From the UI or E8 tests: start a core session through the foreground service. */
    fun startEngine(commands: List<String>, frpPart: String? = null) {
        // D1: start the FGS only once the broker has the device open.
        EngineLaunchPolicy.startRefusal(app.broker.state.value)?.let {
            app.engine.refused(it)
            return
        }
        if (ApiGates.needsNotificationPermission(Build.VERSION.SDK_INT) &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            app.pendingStart = PendingEngineStart(commands, frpPart)
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        EngineService.start(this, commands, frpPart)
    }

    fun stopEngine() = EngineService.stop(this)

    // P1-4: SAF import of fdl-pack-<sha7>.zip. Copied into the app dir and
    // verified against the pinned sha; the Uri itself is not kept.
    private val packPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { app.loaders.import(it) }
    }

    fun importLoaderPack() = packPicker.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed"))

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // Only a fresh launch carries a new attach intent; a recreation
        // (rotation) replays the old one, which the broker would just rescan.
        if (savedInstanceState == null) app.broker.handleIntent(intent)
        setContent {
            val appearance by app.appearance.collectAsStateWithLifecycle()
            val dark = appearance.resolvedIsDark(isSystemInDarkTheme())
            LaunchedEffect(dark) {
                val barStyle = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }
            SpdhostTheme(appearance = appearance) {
                AppRoot(
                    app = app,
                    onStart = { cmds, frp -> startEngine(cmds, frp) },
                    onStop = ::stopEngine,
                    onImport = ::importLoaderPack,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        app.broker.handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // Catch attach/detach that happened while we were in the background.
        app.broker.rescan()
        app.updates.refreshConnectivity()
        if (app.shouldAutoCheckUpdates()) {
            app.updates.checkIfOnlineAndStale()
        }
    }
}
