package io.github.seuj09.spdhost.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** What the screen shows about the engine. Process-wide (SpdhostApp). */
data class EngineState(
    val running: Boolean = false,
    val stopping: Boolean = false,
    val commands: List<String> = emptyList(),
    val lastRc: Int? = null,
    val refusal: String? = null,
    val log: List<String> = emptyList(),
    val events: List<String> = emptyList(),
    /** P1-5: hello / preflight / dump files / op result, folded from events. */
    val view: SessionView = SessionView(),
)

/**
 * Thread-safe engine state holder with [COALESCE_WINDOW_MS] (~65 ms) batching
 * for bursty `progress` and `log` updates, while critical/terminal transitions
 * (`hello`, `stage`, `preflight`, `dump-file`, `op`, `end`, `refused`,
 * `started`, `stopping`, `exited`) flush immediately.
 */
class EngineController(
    private val coalesceWindowMs: Long = COALESCE_WINDOW_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val _state = MutableStateFlow(EngineState())
    val state: StateFlow<EngineState> = _state.asStateFlow()

    private var latest: EngineState = EngineState()
    private var dirty = false
    private var lastEmitMs = Long.MIN_VALUE
    private var pendingFlush: ScheduledFuture<*>? = null

    private val flusher: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "engine-ui-flush").apply { isDaemon = true }
        }
    }

    @Volatile var session: EngineChild? = null

    fun log(msg: String) {
        val stamped = stamp(msg)
        synchronized(lock) {
            latest = latest.copy(log = (latest.log + stamped).takeLast(MAX_ENTRIES))
            emitOrDeferLocked(immediate = false)
        }
    }

    fun event(e: EngineEvent) {
        val stamped = stamp(e.summary())
        val immediate = e.ev != "progress"
        val now = clockMs()
        synchronized(lock) {
            latest = latest.copy(
                events = (latest.events + stamped).takeLast(MAX_ENTRIES),
                view = latest.view.reduce(e, now),
            )
            emitOrDeferLocked(immediate = immediate)
        }
    }

    /** Clears lastRc so a refusal is never hidden behind a prior rc=0. */
    fun refused(why: String) {
        val stamped = stamp("refused: $why")
        synchronized(lock) {
            latest = latest.copy(
                running = false,
                stopping = false,
                lastRc = null,
                refusal = why,
                log = (latest.log + stamped).takeLast(MAX_ENTRIES),
            )
            emitImmediateLocked()
        }
    }

    fun started(cmds: List<String>) {
        synchronized(lock) {
            latest = EngineState(running = true, commands = cmds, log = latest.log.takeLast(50))
            emitImmediateLocked()
        }
    }

    fun stopping() {
        synchronized(lock) {
            latest = latest.copy(stopping = true)
            emitImmediateLocked()
        }
    }

    fun exited(rc: Int?) {
        synchronized(lock) {
            latest = latest.copy(running = false, stopping = false, lastRc = rc)
            emitImmediateLocked()
        }
    }

    fun clearLog() {
        synchronized(lock) {
            latest = latest.copy(log = emptyList(), events = emptyList())
            emitImmediateLocked()
        }
    }

    fun clearRefusal() {
        synchronized(lock) {
            latest = latest.copy(refusal = null)
            emitImmediateLocked()
        }
    }

    /** Forces any coalesced log/progress updates to emit to [state] immediately. */
    fun flush() {
        synchronized(lock) {
            if (dirty) emitImmediateLocked()
        }
    }

    private fun emitOrDeferLocked(immediate: Boolean) {
        val now = clockMs()
        val elapsed = if (lastEmitMs == Long.MIN_VALUE) coalesceWindowMs else (now - lastEmitMs)
        if (immediate || coalesceWindowMs <= 0L || elapsed >= coalesceWindowMs) {
            emitImmediateLocked(now)
        } else {
            dirty = true
            val cur = pendingFlush
            if (cur == null || cur.isDone) {
                val delay = (coalesceWindowMs - elapsed).coerceAtLeast(1L)
                pendingFlush = flusher.schedule({
                    synchronized(lock) {
                        if (dirty) emitImmediateLocked(clockMs())
                    }
                }, delay, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun emitImmediateLocked(now: Long = clockMs()) {
        pendingFlush?.cancel(false)
        pendingFlush = null
        dirty = false
        lastEmitMs = now
        _state.value = latest
    }

    private fun stamp(s: String): String = TIME_FMT.get()!!.format(Date(clockMs())) + " " + s

    companion object {
        const val COALESCE_WINDOW_MS = 65L
        private const val MAX_ENTRIES = 200
        private val TIME_FMT = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
        }
    }
}
