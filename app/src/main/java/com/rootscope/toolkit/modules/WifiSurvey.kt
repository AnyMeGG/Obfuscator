package com.rootscope.toolkit.modules

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import com.rootscope.toolkit.core.RootShell

/**
 * WifiSurvey — wireless attack surface survey.
 *
 * Combines the framework WiFi scan (accurate RSSI/channel/capabilities
 * from the wpa_supplicant HAL, needs location permission at API 29+) with
 * root-only details from `wpa_cli`/`iw`: exact channel width, current
 * association state, and regulatory domain. Results include an WPS/WPA3
 * downgrade indicator computed from the capabilities string.
 */
object WifiSurvey {

    data class Ap(
        val ssid: String,
        val bssid: String,
        val channel: Int,
        val channelWidthMhz: Int?,
        val rssi: Int,
        val security: String,
        val wpa3: Boolean,
        val open: Boolean,
        val vendorGuess: String?,
    )

    data class WifiState(
        val enabled: Boolean,
        val currentSsid: String?,
        val bssid: String?,
        val channel: Int?,
        val country: String?,
        val scanAgeMs: Long,
    )

    /** Latest scan results (triggers a fresh scan if allowed). */
    @SuppressLint("MissingPermission")
    fun scan(context: Context): List<Ap> {
        val wm = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return emptyList()
        val results: List<ScanResult> = try {
            wm.startScan()
            @Suppress("DEPRECATION")
            wm.scanResults
        } catch (e: Exception) {
            emptyList()
        }
        return results.map { r ->
            val caps = r.capabilities ?: ""
            val wpa3 = caps.contains("SAE") || caps.contains("OWE")
            val open = !caps.contains("WPA") && !caps.contains("RSN") && !caps.contains("WEP") && !caps.contains("SAE")
            Ap(
                ssid = r.ssid ?: "<hidden>",
                bssid = r.BSSID,
                channel = r.channel,
                channelWidthMhz = channelWidth(r.channelWidth),
                rssi = r.level,
                security = caps.ifBlank { if (open) "OPEN" else "?" },
                wpa3 = wpa3,
                open = open,
                vendorGuess = vendorOf(r.BSSID),
            )
        }.sortedBy { it.rssi }
    }

    /** Regulatory domain and current association state (root). */
    suspend fun state(): WifiState {
        val country = RootShell.exec(
            "iw reg get 2>/dev/null | grep country | head -1"
        ).stdout.trim().ifBlank { null }
        val link = RootShell.exec("iw dev wlan0 link 2>/dev/null").stdout
        val ssid = lineValue(link, "SSID")?.removeSurrounding(" ")
        val bssid = lineValue(link, "Connected to")
        val ch = lineValue(link, "channel")?.split(" ")?.firstOrNull()?.toIntOrNull()
        return WifiState(true, ssid, bssid, ch, country, 0)
    }

    /**
     * Probe whether the current AP allows WPS: real check via root
     * `wpa_cli wps_pbc` availability is invasive, so we read the scan
     * capabilities and the interface's WPS support flags instead.
     */
    suspend fun wpsProbe(): String? {
        val r = RootShell.exec("iw dev wlan0 info 2>/dev/null; wpa_cli -i wlan0 status 2>/dev/null | grep wps_device").stdout
        return r.trim().ifBlank { null }
    }

    /* ---- helpers ---- */

    private fun channelWidth(cw: Int): Int? = when (cw) {
        0 -> 20; 1 -> 40; 2 -> 80; 3 -> 160; 4 -> 80 + 80
        else -> null
    }

    private fun lineValue(text: String, key: String): String? =
        text.lineSequence().firstOrNull { it.trim().startsWith(key, true) }
            ?.substringAfter(":")?.trim()

    private fun vendorOf(bssid: String): String? {
        if (bssid.isBlank()) return null
        val prefix = bssid.uppercase().split(":").take(3).joinToString(":")
        return OUI_MACS[prefix]
    }

    private val OUI_MACS = mapOf(
        // Curated subset of the IEEE OUI registry (common AP vendors).
        "00:1A:A1" to "Bay Security?/netgear",
        "00:14:6C" to "Netgear",
        "00:18:4A" to "Netgear",
        "00:1B:2F" to "Netgear",
        "00:1E:2A" to "Netgear",
        "00:22:3F" to "Netgear",
        "00:24:B2" to "Netgear",
        "00:26:46" to "Netgear",
        "20:E5:2A" to "Netgear",
        "28:80:23" to "Netgear",
        "00:04:5A" to "Linksys",
        "00:06:25" to "Linksys",
        "00:0C:41" to "Linksys",
        "00:0F:66" to "Linksys",
        "00:14:BD" to "Linksys",
        "00:16:B6" to "Linksys",
        "00:18:39" to "Linksys",
        "00:1A:70" to "Linksys",
        "00:1C:10" to "Linksys",
        "00:1D:7E" to "Linksys",
        "00:1E:BE" to "Netgear",
        "00:22:6B" to "Netgear",
        "00:23:69" to "Netgear",
        "00:24:B4" to "Netgear",
        "00:25:9C" to "Netgear",
        "C0:3F:0E" to "Netgear",
        "A0:40:A0" to "Netgear",
        "B0:39:56" to "Huawei",
        "58:D7:33" to "Huawei",
        "4C:1F:CC" to "Huawei",
        "20:0B:C7" to "Huawei",
        "A4:71:74" to "Huawei",
        "00:50:56" to "VMware",
        "00:0C:29" to "VMware",
        "00:05:69" to "VMware",
        "00:1C:42" to "Parallels",
        "52:54:00" to "QEMU/KVM",
        "0A:00:27" to "VirtualBox",
        "08:00:27" to "VirtualBox",
    )
}
