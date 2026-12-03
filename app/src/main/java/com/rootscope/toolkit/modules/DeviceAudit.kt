package com.rootscope.toolkit.modules

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.TelephonyManager
import com.rootscope.toolkit.core.Json
import com.rootscope.toolkit.core.Native
import com.rootscope.toolkit.core.RootShell
import org.json.JSONObject

/**
 * DeviceAudit — hardware + system-level inventory for the engagement
 * baseline. Combines:
 *   - Build/SoC/screen/battery facts via the public API (fast path),
 *   - /proc + /sys facts via the native readers (no root needed),
 *   - root-only facts via RootShell (SELinux state, permissive status,
 *     kernel cmdline, root manager identity).
 */
object DeviceAudit {

    /** Placeholder replaced by the UI once a Display is available. */
    @Volatile var screenPlaceholder: String = "pending"

    data class Facts(
        val brand: String,
        val model: String,
        val device: String,
        val androidVersion: String,
        val sdk: Int,
        val securityPatch: String,
        val soc: String,
        val cpuCores: Int,
        val cpuFreqMaxKHz: Long,
        val cpuAbi: String,
        val ramTotalBytes: Long,
        val ramAvailBytes: Long,
        val batteryPct: Int?,
        val screenPx: String,
        val wifiMac: String?,
        val selinux: String,
        val rootManager: String?,
        val kernelRelease: String,
        val kernelVersion: String,
    )

    fun readBase(context: Context): Facts {
        val act = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo().also { act.getMemoryInfo(it) }
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        val pct = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 1..100 }
        val wm = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        @SuppressLint("MissingPermission") val winfo = try { wm?.connectionInfo } catch (e: Exception) { null }

        val cpuInfo = readCpu()
        return Facts(
            brand = Build.BRAND,
            model = Build.MODEL,
            device = Build.DEVICE,
            androidVersion = Build.VERSION.RELEASE,
            sdk = Build.VERSION.SDK_INT,
            securityPatch = Build.VERSION.SECURITY_PATCH,
            soc = readSoc(),
            cpuCores = Runtime.getRuntime().availableProcessors(),
            cpuFreqMaxKHz = cpuInfo.first,
            cpuAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "?",
            ramTotalBytes = mi.totalMem,
            ramAvailBytes = mi.availMem,
            batteryPct = pct,
            screenPx = screenPlaceholder,
            wifiMac = try { winfo?.macAddress } catch (e: Exception) { null },
            selinux = "pending-root-check",
            rootManager = null,
            kernelRelease = System.getProperty("os.name") ?: "Linux",
            kernelVersion = readUname(),
        )
    }

    /** Root-supplied facts (SELinux, root manager, /proc/cmdline). */
    suspend fun enrichWithRoot(f: Facts): Facts {
        val selinux = RootShell.exec("getenforce 2>/dev/null").stdout.trim().ifBlank { "unknown" }
        val rootMgr = RootShell.exec(
            "magisk -V 2>/dev/null | head -1; su -v 2>/dev/null | head -1"
        ).stdout.trim().ifBlank { null }
        val krel = RootShell.exec("uname -r").stdout.trim()
        val kver = RootShell.exec("uname -v").stdout.trim()
        return f.copy(selinux = selinux, rootManager = rootMgr, kernelRelease = krel.ifBlank { f.kernelRelease }, kernelVersion = kver.ifBlank { f.kernelVersion })
    }

    /* ---- /proc and /sys readers (unprivileged, via native layer) ---- */

    fun interfacesJson(): String = Native.sysInterfaces()
    fun mountsJson(): String = Native.procMounts()
    fun arpJson(): String = Native.procNetArp()
    fun tcpTableJson(): String = Native.procNetTcp()

    /* ---- private helpers ---- */

    private fun readCpu(): Pair<Long, String> {
        val max = sequenceOf("cpu0", "cpu1", "cpu2", "cpu3", "cpu4", "cpu5", "cpu6", "cpu7")
            .map { java.io.File("/sys/devices/system/cpu/$it/cpufreq/cpuinfo_max_freq").readTextOrNull() }
            .filterNotNull().maxOfOrNull { it.trim().toLongOrNull() ?: 0L } ?: 0L
        val model = java.io.File("/proc/cpuinfo").readTextOrNull()
            ?.lineSequence()?.firstOrNull { it.startsWith("model name", ignoreCase = true) } ?: ""
        return max to model
    }

    private fun readSoc(): String {
        val hardware = java.io.File("/proc/cpuinfo").readTextOrNull()
            ?.lineSequence()?.firstOrNull { it.startsWith("Hardware", ignoreCase = true) } ?: ""
        val soc = java.io.File("/sys/devices/soc0/soc_id").readTextOrNull() ?: ""
        val rev = java.io.File("/sys/devices/soc0/revision").readTextOrNull() ?: ""
        return listOf(hardware, soc, rev).filter { it.isNotBlank() }.joinToString(" ")
            .ifBlank { "${Build.HARDWARE} ${Build.BOARD}" }
    }

    /** Screen geometry — filled by the UI layer (needs a real Display). */
    fun screenGeometry(activity: android.app.Activity): String {
        val metrics = activity.resources.displayMetrics
        return "${metrics.widthPixels}x${metrics.heightPixels} @${metrics.densityDpi}dpi"
    }

    fun rememberScreen(activity: android.app.Activity) {
        screenPlaceholder = screenGeometry(activity)
    }

    /* ---- private helpers ---- */

    private fun readUname(): String = System.getProperty("os.version") ?: ""

    private fun java.io.File.readTextOrNull(): String? =
        try { if (isFile) readText() else null } catch (e: Exception) { null }
}
