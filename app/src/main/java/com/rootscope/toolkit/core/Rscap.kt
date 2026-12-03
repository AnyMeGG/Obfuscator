package com.rootscope.toolkit.core

import android.content.Context
import java.io.File

/**
 * Rscap — installs and drives the native rscap capture executable
 * (built from cpp/rscap.c, shipped inside the APK as librscap.so and
 * copied to app files, then executed via su).
 */
object Rscap {

    private var installed: File? = null

    /** Copy librscap.so out of the APK native lib dir and chmod +x it. */
    @Synchronized
    fun ensureInstalled(context: Context): File? {
        installed?.let { if (it.isFile && it.canExecute()) return it }
        return try {
            val src = File(context.applicationInfo.nativeLibraryDir, "librscap.so")
            if (!src.isFile) return null
            val binDir = File(context.filesDir, "bin").apply { mkdirs() }
            val dst = File(binDir, "rscap")
            if (dst.isFile) dst.delete()
            src.copyTo(dst, overwrite = true)
            // The root side does the real chmod; also do it app-side so the
            // file is executable even before the first su run.
            RootShell.exec("chmod 755 '${dst.absolutePath}'")
            Runtime.getRuntime().exec(arrayOf("chmod", "755", dst.absolutePath)).waitFor()
            installed = dst
            dst
        } catch (e: Exception) {
            null
        }
    }

    data class Params(
        val iface: String,
        val outPath: String,
        val snap: Int = 65535,
        val filter: String? = null,
        val limitMb: Int = 512,
        val limitPkt: Long = 0L,
        val promisc: Boolean = false,
        val timeoutMs: Int = 1000,
    ) {
        fun toArgv(): String {
            val sb = StringBuilder()
            sb.append("--iface ").append(shellQuote(iface))
            sb.append(" --out ").append(shellQuote(outPath))
            sb.append(" --snap ").append(snap)
            filter?.takeIf { it.isNotBlank() }?.let {
                sb.append(" --filter ").append(shellQuote(it))
            }
            if (limitMb > 0) sb.append(" --limit-mb ").append(limitMb)
            if (limitPkt > 0) sb.append(" --limit-pkt ").append(limitPkt)
            if (promisc) sb.append(" --promisc")
            sb.append(" --timeout-ms ").append(timeoutMs)
            return sb.toString()
        }

        private fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
    }

    /**
     * Run a capture session as root until it exits (limit reached or
     * stopped via [stop]). [onLine] receives rscap's stderr status lines.
     * Returns the process exit code (0 = clean stop).
     */
    suspend fun run(context: Context, params: Params, onLine: (String) -> Unit): Int {
        val bin = ensureInstalled(context)
            ?: throw IllegalStateException("rscap binary not found in APK native libs")
        val argv = "${shellQuote(bin.absolutePath)} ${params.toArgv()}"
        return RootShell.runStream(argv, combine = true) { line, _ -> onLine(line) }
    }

    /** SIGTERM the running capture (rscap traps it and closes the pcap cleanly). */
    suspend fun stop() {
        RootShell.exec("pkill -INT -f rscap 2>/dev/null; pkill -TERM -f rscap 2>/dev/null", 5_000)
    }

    private fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
