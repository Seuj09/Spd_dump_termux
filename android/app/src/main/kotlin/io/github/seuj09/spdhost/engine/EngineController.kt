package io.github.seuj09.spdhost.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

class EngineController {
    private val _state = MutableStateFlow(EngineState())
    val state: StateFlow<EngineState> = _state.asStateFlow()

    @Volatile var session: EngineChild? = null

    fun log(msg: String) = _state.update { it.copy(log = (it.log + stamp(msg)).takeLast(200)) }

    fun event(e: EngineEvent) = _state.update {
        it.copy(
            events = (it.events + stamp(e.summary())).takeLast(200),
            view = it.view.reduce(e),
        )
    }

    /** Clears lastRc so a refusal is never hidden behind a prior rc=0. */
    fun refused(why: String) = _state.update {
        it.copy(
            running = false,
            stopping = false,
            lastRc = null,
            refusal = why,
            log = (it.log + stamp("refused: $why")).takeLast(200),
        )
    }

    fun started(cmds: List<String>) = _state.update {
        EngineState(running = true, commands = cmds, log = it.log.takeLast(50))
    }

    fun stopping() = _state.update { it.copy(stopping = true) }

    fun exited(rc: Int?) = _state.update { it.copy(running = false, stopping = false, lastRc = rc) }

    fun clearLog() = _state.update { it.copy(log = emptyList(), events = emptyList()) }

    fun clearRefusal() = _state.update { it.copy(refusal = null) }

    private fun stamp(s: String) =
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()) + " " + s
}
