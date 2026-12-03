package com.rootscope.toolkit.modules

import com.rootscope.toolkit.core.RootShell
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Console — an interactive root shell for authorized operators.
 *
 * Streams stdout/stderr of a command to the UI as lines arrive (no fake
 * "simulated" terminal). Keeps command history locally. This is a one-shot
 * command runner rather than a persistent PTY: a persistent su shell would
 * require libsu and would be more fragile on rooted stock ROMs; one-shot
 * execution is the robust path on Magisk/suKit managers.
 */
object Console {

    data class Line(val text: String, val kind: Kind) {
        enum class Kind { INPUT, OUTPUT, ERROR, INFO }
    }

    private val _lines = MutableSharedFlow<Line>(
        replay = 512, extraBufferCapacity = 512,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val lines: SharedFlow<Line> = _lines

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _history = MutableStateFlow<List<String>>(emptyList())
    val history: StateFlow<List<String>> = _history

    private var runningJob: kotlinx.coroutines.Job? = null

    suspend fun submit(cmd: String) {
        val trimmed = cmd.trim()
        if (trimmed.isEmpty()) return
        _busy.value = true
        _lines.emit(Line(trimmed, Line.Kind.INPUT))
        _history.value = (_history.value + trimmed).takeLast(256)
        runningJob = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                val exit = RootShell.runStream(trimmed, combine = true) { line, _ ->
                    _lines.emit(Line(line, Line.Kind.OUTPUT))
                }
                _lines.emit(Line("[exit $exit]", Line.Kind.INFO))
            } catch (e: Exception) {
                _lines.emit(Line("error: ${e.message}", Line.Kind.ERROR))
            } finally {
                _busy.value = false
            }
        }
        runningJob?.join()
    }

    fun cancel() {
        runningJob?.cancel()
        _busy.value = false
    }

    fun clear() {
        _lines.resetReplayCache()
    }
}
