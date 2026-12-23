// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 Seuj09 — https://github.com/Seuj09/Spd_dump_termux
package io.github.seuj09.spdhost.engine

import io.github.seuj09.spdhost.usb.RootController
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/**
 * Root Direct USB execution of the packaged `libspdhost.so` via `su -c`.
 *  - Builds validated argv with [EngineArgv.rootSession] (`--events` + `--wait`).
 *  - Strictly POSIX single-quote escapes every argument and env value (zero shell injection).
 *  - Runs under `umask 0022`, writes the real core child PID to `runDir/p<hex>.pid`,
 *    captures `$rc`, and runs `chown -R <myUid>:<myUid>` on output/meta/state dirs and
 *    the events file before exiting `$rc` so app-UID tools retain full access.
 *  - [stop] sends `su -c "kill -INT <pid>"` (falling back to `-TERM` and `-KILL` after
 *    [KILL_AFTER_MS]), lock-guarded against startup races.
 *  - Tails `events.jsonl` with UTF-8-safe byte buffering.
 */
class RootEngineSession(
    private val core: File,
    private val runDir: File,
    private val myUid: Int,
    private val commands: List<String>,
    private val waitSec: Int = SessionOptions.DEFAULT_ROOT_WAIT_SEC,
    private val onLog: (String) -> Unit,
    private val onEvent: (EngineEvent) -> Unit,
    private val onExit: (Int?) -> Unit,
    private val stateDir: File? = null,
    private val frpPart: String? = null,
    private val chownDirs: List<File> = emptyList(),
    private val useMountMaster: Boolean = false,
) : EngineChild {
    private val stateLock = Any()
    @Volatile private var process: Process? = null
    @Volatile private var childPid: Int? = null
    @Volatile private var pidFile: File? = null
    @Volatile private var finished = false
    @Volatile var stopRequested = false
        private set

    override fun start() {
        val cancelledEarly = synchronized(stateLock) {
            if (stopRequested) {
                finished = true
                true
            } else {
                false
            }
        }
        if (cancelledEarly) {
            onLog("root session cancelled before exec")
            onExit(null)
            return
        }
        val n = Integer.toHexString((System.nanoTime() and 0xffffff).toInt())
        runDir.mkdirs()
        val events = File(runDir, "e$n.jsonl")
        val pFile = File(runDir, "p$n.pid")
        events.delete()
        pFile.delete()

        val argv = EngineArgv.rootSession(core.path, events.path, commands, waitSec)
        val envAssigns = CoreEnv.rootEnvAssignments(stateDir, frpPart)
        val chownPaths = collectChownPaths(commands, stateDir, events, chownDirs)
        val script = buildShellScript(
            argv = argv,
            pidFile = pFile,
            envAssignments = envAssigns,
            myUid = myUid,
            chownPaths = chownPaths,
        )

        val p = try {
            val pb = ProcessBuilder(RootController.suArgv(useMountMaster, script)).directory(runDir)
            CoreEnv.sanitize(pb.environment())
            pb.start()
        } catch (e: Exception) {
            synchronized(stateLock) { finished = true }
            onLog("root exec failed: ${e.message}")
            onExit(null)
            return
        }
        val stopNow = synchronized(stateLock) {
            process = p
            pidFile = pFile
            stopRequested
        }
        p.outputStream.close()
        onLog("started (root USB, wait ${waitSec}s): ${argv.drop(1).joinToString(" ")}")

        val readers = listOf(p.inputStream to "out", p.errorStream to "err").map { (st, tag) ->
            thread("root-core-$tag") { runCatching { st.bufferedReader().forEachLine { onLog("$tag: $it") } } }
        }
        val tail = thread("root-core-events") { tailEvents(events) }
        thread("root-core-wait") {
            var rc: Int? = null
            try {
                rc = runCatching { p.waitFor() }.getOrNull()
                synchronized(stateLock) { finished = true }
                readers.forEach { it.join(2_000) }
                tail.join(2_000)
                runCatching { events.delete() }
                runCatching { pFile.delete() }
                onLog("root core exited rc=${rc ?: "?"}")
            } finally {
                synchronized(stateLock) { finished = true }
                onExit(rc)
            }
        }
        if (stopNow) signalStop(p, pFile)
    }

    /** Sends `su -c "kill -INT <pid>"`, escalating to `-TERM` / `-KILL` after [KILL_AFTER_MS]. */
    override fun stop() {
        val targetProc: Process
        val targetPidFile: File?
        synchronized(stateLock) {
            if (finished || stopRequested) return
            stopRequested = true
            val p = process
            if (p == null) {
                onLog("stop requested before root core started; will cancel")
                return
            }
            targetProc = p
            targetPidFile = pidFile
        }
        signalStop(targetProc, targetPidFile)
    }

    private fun resolveTargetPid(pFile: File?): Int? {
        synchronized(stateLock) {
            childPid?.takeIf { it > 1 }?.let { return it }
        }
        val fromFile = pFile?.let(::readPidFile)?.takeIf { it > 1 }
        if (fromFile != null) {
            synchronized(stateLock) { if (childPid == null) childPid = fromFile }
        }
        return fromFile
    }

    private fun sendRootSignal(sig: String, id: Int) {
        if (id <= 1) return
        runCatching {
            val pb = ProcessBuilder(RootController.suArgv(useMountMaster, "kill -$sig $id")).redirectErrorStream(true)
            CoreEnv.sanitize(pb.environment())
            val kp = pb.start()
            kp.outputStream.close()
            runCatching { kp.inputStream.readBytes() }
            val w = thread("root-sig-wait") { runCatching { kp.waitFor() } }
            w.join(3_000L)
            if (w.isAlive) kp.destroy()
        }.onFailure { onLog("root kill -$sig $id failed: ${it.message}") }
    }

    private fun signalStop(p: Process, pFile: File?) {
        thread("root-core-kill") {
            var id = resolveTargetPid(pFile)
            val waitPidDeadline = System.currentTimeMillis() + 2_000L
            while (id == null && !finished && System.currentTimeMillis() < waitPidDeadline) {
                Thread.sleep(50)
                id = resolveTargetPid(pFile)
            }
            if (id != null && !finished) {
                onLog("stop (root): SIGINT to pid $id")
                sendRootSignal("INT", id)
            } else if (!finished) {
                onLog("stop (root): core pid unknown; will destroy after ${KILL_AFTER_MS} ms")
            }

            val t0 = System.currentTimeMillis()
            while (!finished && System.currentTimeMillis() - t0 < KILL_AFTER_MS) {
                Thread.sleep(100)
            }
            if (!finished) {
                val curId = resolveTargetPid(pFile) ?: id
                if (curId != null) {
                    onLog("stop (root): still running after ${KILL_AFTER_MS} ms; SIGTERM pid $curId")
                    sendRootSignal("TERM", curId)
                    val t1 = System.currentTimeMillis()
                    while (!finished && System.currentTimeMillis() - t1 < 2_000L) Thread.sleep(100)
                    if (!finished) {
                        onLog("stop (root): SIGKILL pid $curId")
                        sendRootSignal("KILL", curId)
                    }
                }
                if (!finished) {
                    onLog("stop (root): destroying su wrapper")
                    p.destroy()
                }
            }
        }
    }

    /**
     * UTF-8-safe byte-buffered newline tailer: raw bytes are accumulated in
     * [ByteArrayOutputStream] and decoded only once a complete `\n` byte arrives.
     */
    private fun tailEvents(f: File) {
        var pos = 0L
        val lineBuf = ByteArrayOutputStream(512)
        val chunk = ByteArray(8192)
        var lastRound = false
        while (true) {
            if (finished) lastRound = true
            if (f.isFile) runCatching {
                RandomAccessFile(f, "r").use { raf ->
                    val len = raf.length()
                    if (len > pos) {
                        raf.seek(pos)
                        var left = len - pos
                        while (left > 0L) {
                            val want = minOf(chunk.size.toLong(), left).toInt()
                            val r = raf.read(chunk, 0, want)
                            if (r <= 0) break
                            pos += r
                            left -= r
                            for (idx in 0 until r) {
                                val b = chunk[idx]
                                if (b == '\n'.code.toByte()) {
                                    val line = String(lineBuf.toByteArray(), Charsets.UTF_8)
                                    lineBuf.reset()
                                    EngineEvent.parse(line)?.let { ev ->
                                        if (ev.ev == "start") {
                                            ev["pid"]?.toIntOrNull()?.takeIf { it > 1 }?.let { parsed ->
                                                synchronized(stateLock) { childPid = parsed }
                                            }
                                        }
                                        onEvent(ev)
                                    }
                                } else if (lineBuf.size() < MAX_EVENT_LINE_BYTES) {
                                    lineBuf.write(b.toInt() and 0xff)
                                }
                            }
                        }
                    }
                }
            }
            if (lastRound) return
            Thread.sleep(100)
        }
    }

    companion object {
        const val KILL_AFTER_MS = 15_000L
        private const val MAX_EVENT_LINE_BYTES = 64 * 1024
        private val ORPHAN_PID_FILE = Regex("""^p[0-9a-fA-F]+\.pid$""")

        /**
         * Strict POSIX single-quote escaping: wraps in `'...'` and replaces
         * every embedded `'` with `'"'"'`. Rejects NUL bytes.
         */
        fun posixQuote(s: String): String {
            require('\u0000' !in s) { "NUL byte not allowed in shell argument" }
            return "'" + s.replace("'", "'\"'\"'") + "'"
        }

        /** Deletes orphaned `p*.pid` files left by killed root sessions. */
        fun pruneOrphanedPidFiles(runDir: File): Int {
            if (!runDir.isDirectory) return 0
            var removed = 0
            runDir.listFiles()?.forEach { f ->
                if (ORPHAN_PID_FILE.matches(f.name) && f.delete()) removed++
            }
            return removed
        }

        /** Reads a strictly positive child PID from [file], or null. */
        fun readPidFile(file: File): Int? = runCatching {
            if (!file.isFile) return null
            file.readText().trim().toIntOrNull()?.takeIf { it > 1 }
        }.getOrNull()

        /**
         * Collects all app-writable paths touched by a root session so the shell
         * wrapper can `chown -R <uid>:<uid>` them back on exit.
         */
        fun collectChownPaths(
            commands: List<String>,
            stateDir: File?,
            eventsFile: File,
            extraDirs: List<File> = emptyList(),
        ): List<String> {
            val out = LinkedHashSet<String>()
            fun addClean(path: String?) {
                if (path != null && EngineArgv.isCleanAbsPath(path)) out += path
            }
            addClean(eventsFile.absolutePath)
            stateDir?.let { addClean(it.absolutePath) }
            extraDirs.forEach { addClean(it.absolutePath) }
            SessionArgs.dirsToCreate(commands).forEach(::addClean)

            var i = 0
            while (i < commands.size) {
                when (commands[i]) {
                    "parts" -> {
                        commands.getOrNull(i + 1)?.let { File(it).parent?.let(::addClean) }
                        i += 2
                    }
                    "ops" -> {
                        when (commands.getOrNull(i + 1)) {
                            "dump" -> {
                                addClean(commands.getOrNull(i + 2))
                                i += 3
                            }
                            "misc-reboot", "set-active" -> {
                                addClean(commands.getOrNull(i + 3))
                                i += 4
                            }
                            else -> i++
                        }
                    }
                    else -> i++
                }
            }
            return out.toList()
        }

        /**
         * Builds the POSIX `sh` script executed under `su -c`. Pure & unit-testable.
         */
        fun buildShellScript(
            argv: List<String>,
            pidFile: File,
            envAssignments: List<String>,
            myUid: Int,
            chownPaths: List<String>,
        ): String {
            require(argv.isNotEmpty()) { "argv must not be empty" }
            require(EngineArgv.isCleanAbsPath(pidFile.absolutePath)) { "pidFile must be clean absolute path" }
            val sb = StringBuilder()
            sb.append("umask 0022\n")
            for (assign in envAssignments) {
                sb.append("export ").append(assign).append('\n')
            }
            val quotedCmd = argv.joinToString(" ") { posixQuote(it) }
            val quotedPid = posixQuote(pidFile.absolutePath)
            sb.append(quotedCmd).append(" &\n")
            sb.append("cpid=\$!\n")
            sb.append("printf '%s\\n' \"\$cpid\" > ").append(quotedPid).append('\n')
            sb.append("wait \"\$cpid\"\n")
            sb.append("rc=\$?\n")
            if (myUid >= 0 && chownPaths.isNotEmpty()) {
                val targets = chownPaths.joinToString(" ") { posixQuote(it) }
                sb.append("for _p in ").append(targets).append("; do [ -e \"\$_p\" ] && chown -R ")
                    .append(myUid).append(':').append(myUid).append(" \"\$_p\" 2>/dev/null || true; done\n")
            }
            sb.append("rm -f ").append(quotedPid).append(" 2>/dev/null || true\n")
            sb.append("exit \"\$rc\"")
            return sb.toString()
        }

        private fun thread(name: String, body: () -> Unit) =
            Thread(body).apply { this.name = name; isDaemon = true; start() }
    }
}
