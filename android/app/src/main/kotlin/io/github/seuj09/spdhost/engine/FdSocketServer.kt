package io.github.seuj09.spdhost.engine

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.util.Locale

/**
 * The app side of `--usb-fd-sock PATH` (README "USB fd socket", plan §7).
 *
 * Bound on a FILESYSTEM path in an app-private dir, never the abstract
 * namespace: a LocalSocket bound with Namespace.FILESYSTEM, wrapped in
 * LocalServerSocket(FileDescriptor). The path is unlinked in [close].
 *
 * Protocol:
 *  - Core connects, sends "HELLO 1\n"; we answer 'F' with a dup of the usbfs
 *    fd attached (SCM_RIGHTS via setFileDescriptorsForSend).
 *  - On post-FDL re-enumeration, core sends "REACQ vid=XXXX\n"; if
 *    [onReacquire] returns a valid fd >= 0, we dup it, send 'F' + SCM_RIGHTS,
 *    and close our dup. Otherwise (null handler, < 0, malformed, exception) we
 *    answer 'N' with no fd.
 */
class FdSocketServer(
    val path: File,
    private val myUid: Int,
    /** The child's pid when known; then the peer pid must match it too. */
    private val expectedPid: () -> Int? = { null },
    private val log: (String) -> Unit,
    /** Optional REACQ callback: given vendorId (e.g. 0x1782), returns new usbfs fd or < 0. */
    private val onReacquire: ((Int) -> Int)? = null,
) : Closeable {
    private val bound = LocalSocket(LocalSocket.SOCKET_STREAM)
    private val server: LocalServerSocket
    @Volatile private var closed = false
    @Volatile private var peer: LocalSocket? = null

    init {
        EngineArgv.checkSockPath(path.path)
        path.delete() // a stale socket from a killed session
        bound.bind(LocalSocketAddress(path.path, LocalSocketAddress.Namespace.FILESYSTEM))
        server = LocalServerSocket(bound.fileDescriptor)
    }

    /**
     * Blocks: accept one connection, hand over a dup of [usbFd], then service
     * any `REACQ vid=XXXX` requests until the core closes or [close] is called.
     */
    fun serve(usbFd: Int) {
        val s = try { server.accept() } catch (e: IOException) { if (!closed) log("socket accept: ${e.message}"); return }
        if (closed) { runCatching { s.close() }; return }
        peer = s
        try {
            val uid = runCatching { s.peerCredentials.uid }.getOrNull()
            if (uid != myUid) { log("socket: refused peer uid $uid (want $myUid)"); return }
            val want = expectedPid()
            val got = runCatching { s.peerCredentials.pid }.getOrNull()
            if (!peerPidOk(want, got)) { log("socket: refused peer pid $got (want $want)"); return }
            s.soTimeout = 10_000
            val input = s.inputStream
            val hello = readLine(input) ?: run { log("socket: core closed before HELLO"); return }
            if (hello != "HELLO 1") { log("socket: unexpected '$hello'; refused"); return }
            sendDupFd(s, usbFd)
            log("socket: usb fd handed to the core")
            s.soTimeout = 0
            while (!closed) {
                val line = readLine(input) ?: break
                if (line.startsWith("REACQ")) {
                    dispatchReacq(
                        line = line,
                        onReacquire = if (closed) null else onReacquire,
                        sendFd = { fd -> sendDupFd(s, fd) },
                        sendNo = {
                            s.outputStream.write('N'.code)
                            s.outputStream.flush()
                        },
                        log = log,
                    )
                } else {
                    log("socket: ignored '$line'")
                }
            }
        } catch (e: IOException) {
            if (!closed) log("socket: ${e.message}")
        } finally {
            runCatching { s.close() }
            peer = null
        }
    }

    private fun sendDupFd(s: LocalSocket, rawFd: Int) {
        // Send a dup so our own fd (owned by the UsbDeviceConnection) is
        // never closed by the socket layer.
        val dup = ParcelFileDescriptor.fromFd(rawFd)
        try {
            s.setFileDescriptorsForSend(arrayOf<FileDescriptor>(dup.fileDescriptor))
            s.outputStream.write('F'.code)
            s.outputStream.flush()
        } finally {
            s.setFileDescriptorsForSend(null)
            dup.close()
        }
    }

    private fun readLine(input: java.io.InputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 256) {
            val b = input.read()
            if (b < 0) return null
            if (b == '\n'.code) return sb.toString()
            sb.append(b.toChar())
        }
        return sb.toString()
    }

    /** Unblocks [serve] and unlinks the path. Idempotent. */
    override fun close() {
        if (closed) return
        closed = true
        runCatching { peer?.shutdownInput() }
        runCatching { peer?.close() }
        // accept() does not return on close() on every release: poke it.
        runCatching { LocalSocket().use { it.connect(LocalSocketAddress(path.path, LocalSocketAddress.Namespace.FILESYSTEM)) } }
        runCatching { server.close() }
        runCatching { bound.close() }
        path.delete()
    }

    companion object {
        private val REACQ_RE = Regex("""^REACQ\s+vid=([0-9a-fA-F]{1,4})$""")

        /** Unknown child pid: uid check only. Known: the peer must be it. */
        fun peerPidOk(expected: Int?, peer: Int?): Boolean = expected == null || expected == peer

        /** Parses `REACQ vid=1782` (case-insensitive hex). Null if malformed. */
        fun parseReacqVid(line: String): Int? {
            val m = REACQ_RE.matchEntire(line.trim()) ?: return null
            return m.groupValues[1].toIntOrNull(16)
        }

        /** Pure protocol handler for `REACQ vid=XXXX` (unit-tested on JVM). */
        fun dispatchReacq(
            line: String,
            onReacquire: ((Int) -> Int)?,
            sendFd: (Int) -> Unit,
            sendNo: () -> Unit,
            log: (String) -> Unit,
        ) {
            val vid = parseReacqVid(line)
            if (vid == null) {
                log("socket: malformed REACQ '$line'; answered N")
                sendNo()
                return
            }
            if (onReacquire == null) {
                log("socket: REACQ vid=%04x; answered N (no handler)".format(Locale.US, vid))
                sendNo()
                return
            }
            val newFd = try {
                onReacquire(vid)
            } catch (e: Exception) {
                log("socket: REACQ vid=%04x callback failed (${e.message}); answered N".format(Locale.US, vid))
                -1
            }
            if (newFd < 0) {
                log("socket: REACQ vid=%04x refused/timed out; answered N".format(Locale.US, vid))
                sendNo()
                return
            }
            try {
                sendFd(newFd)
                log("socket: REACQ vid=%04x handed new fd to core".format(Locale.US, vid))
            } catch (e: Exception) {
                log("socket: REACQ send failed (${e.message}); answering N")
                runCatching { sendNo() }
            }
        }
    }
}
