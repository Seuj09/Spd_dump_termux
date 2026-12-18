package io.github.seuj09.spdhost.engine

import java.io.File

/**
 * The environment the core child runs with (plan P1: env whitelist). Every
 * SPDHOST_* / SPD_* knob is CLI-only (transport tuning, BROM tracing, …), and
 * TERMUX_USB_FD would make the core wrap an fd the app did not hand over, so
 * all of them are stripped. Everything else is inherited.
 *
 * P2 confirm-plan needs an app-private state directory (mode 0700) for
 * table-last, pending plans, single-use nonces, and staged images, plus an
 * optional explicit FRP partition choice ("frp" or "persist"). CoreEnv.kt is
 * the single file permitted to name the SPDHOST_ prefix.
 */
object CoreEnv {
    private val ALLOWED_FRP_PARTS = setOf("frp", "persist")

    fun isStripped(key: String): Boolean =
        key.startsWith("SPDHOST_") || key.startsWith("SPD_") || key == "TERMUX_USB_FD"

    fun sanitize(env: MutableMap<String, String>) {
        env.keys.filter(::isStripped).forEach(env::remove)
    }

    /**
     * Applies the strictly validated P2 plan environment variables after
     * [sanitize]: `SPDHOST_STATE_DIR` (created with 0700 permissions) and
     * optional `SPDHOST_FRP_PART` ("frp" or "persist" only).
     */
    fun applyPlanEnv(env: MutableMap<String, String>, stateDir: File, frpPart: String? = null) {
        require(EngineArgv.isCleanAbsPath(stateDir.path)) {
            "stateDir must be a clean absolute path: ${stateDir.path}"
        }
        ensurePrivateDir(stateDir)
        env["SPDHOST_STATE_DIR"] = stateDir.absolutePath
        if (frpPart != null) {
            require(frpPart in ALLOWED_FRP_PARTS) { "unsupported FRP partition: $frpPart" }
            env["SPDHOST_FRP_PART"] = frpPart
        } else {
            env.remove("SPDHOST_FRP_PART")
        }
    }

    /** Convenience helper combining [sanitize] and [applyPlanEnv]. */
    fun sanitizeForPlan(env: MutableMap<String, String>, stateDir: File, frpPart: String? = null) {
        sanitize(env)
        applyPlanEnv(env, stateDir, frpPart)
    }

    /**
     * Returns validated, POSIX-single-quoted `KEY='VALUE'` assignments for
     * [RootEngineSession] (`su -c`). Keeps all `SPDHOST_` names strictly inside
     * [CoreEnv].
     */
    fun rootEnvAssignments(stateDir: File?, frpPart: String? = null): List<String> = buildList {
        if (stateDir != null) {
            require(EngineArgv.isCleanAbsPath(stateDir.path)) {
                "stateDir must be a clean absolute path: ${stateDir.path}"
            }
            ensurePrivateDir(stateDir)
            add("SPDHOST_STATE_DIR=${RootEngineSession.posixQuote(stateDir.absolutePath)}")
        }
        if (frpPart != null) {
            require(frpPart in ALLOWED_FRP_PARTS) { "unsupported FRP partition: $frpPart" }
            add("SPDHOST_FRP_PART=${RootEngineSession.posixQuote(frpPart)}")
        }
    }

    private fun ensurePrivateDir(dir: File) {
        if (!dir.isDirectory && !dir.mkdirs()) {
            throw IllegalStateException("cannot create private state dir ${dir.path}")
        }
        // Mode 0700: clear all bits first, then grant rwx to owner only.
        dir.setReadable(false, false)
        dir.setWritable(false, false)
        dir.setExecutable(false, false)
        dir.setReadable(true, true)
        dir.setWritable(true, true)
        dir.setExecutable(true, true)
    }
}
