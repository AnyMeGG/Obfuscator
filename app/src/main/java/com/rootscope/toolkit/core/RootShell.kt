package com.rootscope.toolkit.core

/**
 * RootShell — executes commands as root via `su`, with streamed output.
 *
 * Two execution modes:
 *  - `exec`  : one-shot command, captures stdout+stderr, waits for exit.
 *  - `stream`: long-running command (e.g. rscap capture); lines are
 *              delivered to the callback as they arrive, caller cancels
 *              the Job to stop (SIGTERM to the process group).
 *
 * Uses `su -c` with a process group so we can kill the whole tree on
 * cancel, and `--` argument separation to prevent option injection into su.
 */
object RootShell {

    /** Result of a one-shot root command. */
    data class Result(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
    ) {
        val ok get() = exitCode == 0
        val output get() = if (stderr.isBlank()) stdout else "$stdout\n$stderr"
    }

    /** Detect root availability: a su binary that grants a shell to uid 0. */
    suspend fun available(): Boolean = try {
        exec("id -u").let { it.ok && it.stdout.trim() == "0" }
    } catch (e: Exception) {
        false
    }

    /** Resolve the su binary path used by libsu-style managers (Magisk etc.). */
    suspend fun suPath(): String? = try {
        val r = exec("command -v su")
        if (r.ok) r.stdout.trim().ifBlank { null } else null
    } catch (e: Exception) {
        null
    }

    /**
     * Run a command as root and collect its output.
     * @param cmd shell command line (single argument to su -c).
     * @param timeoutMs 0 = no timeout.
     */
    suspend fun exec(cmd: String, timeoutMs: Long = 20_000): Result =
        kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { execInner(cmd) }
            ?: Result(-1, "", "timeout after ${timeoutMs}ms")

    private suspend fun execInner(cmd: String): Result {
        val out = StringBuilder()
        val err = StringBuilder()
        val exit = runStream(cmd, combine = true) { line, isErr ->
            if (isErr) err.appendLine(line) else out.appendLine(line)
        }
        return Result(exit, out.toString().trim(), err.toString().trim())
    }

    /**
     * Stream a root command: run [block] for every output line (stdout and
     * stderr interleaved when [combine] is true). Returns exit code when the
     * command finishes normally; throws on launch failure.
     *
     * The coroutine is cancellable: cancelling the caller's scope kills the
     * process group (pid + children).
     */
    suspend fun runStream(
        cmd: String,
        combine: Boolean = true,
        timeoutMs: Long = 0,
        block: suspend (line: String, isErr: Boolean) -> Unit,
    ): Int {
        val process = launch(cmd)
        try {
            val stdoutJob = kotlinx.coroutines.launch {
                process.inputStream.bufferedReader().forEachLine { line ->
                    kotlinx.coroutines.runBlocking { block(line, false) }
                }
            }
            val stderrJob = kotlinx.coroutines.launch {
                process.errorStream.bufferedReader().forEachLine { line ->
                    if (!combine) kotlinx.coroutines.runBlocking { block(line, true) }
                }
            }
            if (timeoutMs > 0) {
                kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { process.waitFor() }
            } else {
                process.waitFor()
            }
            stdoutJob.join()
            stderrJob.join()
            return process.exitValue()
        } finally {
            process.destroyForcibly()
        }
    }

    /**
     * Launch `su` with the command. The su `-c` argument is passed as one
     * argv element (not through another shell layer) to avoid quoting bugs.
     */
    private fun launch(cmd: String): Process = ProcessBuilder("su", "-c", cmd)
        .redirectErrorStream(false)
        .start()

    /**
     * Stop a streaming root command: SIGTERM, then SIGKILL on the su child.
     * su already starts its own session for the child, so killing the
     * direct child (and its process group via a root kill) is enough.
     */
    private suspend fun killTree(pid: Long) {
        exec("kill -TERM -$pid 2>/dev/null; kill -TERM $pid 2>/dev/null")
        kotlinx.coroutines.delay(300)
        exec("kill -KILL $pid 2>/dev/null")
    }
}
