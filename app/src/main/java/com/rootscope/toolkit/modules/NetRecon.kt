package com.rootscope.toolkit.modules

import com.rootscope.toolkit.core.Json
import com.rootscope.toolkit.core.Native
import com.rootscope.toolkit.core.RootShell
import org.json.JSONArray
import java.net.InetAddress
import java.net.NetworkInterface
import kotlin.math.min

/**
 * NetRecon — network discovery for the engagement subnet.
 *
 * Layered approach (fast paths first, root paths only where needed):
 *  1. Local interface inventory (Java NetworkInterface + native /sys walk).
 *  2. Neighbor discovery: native /proc/net/arp read first (instant, no
 *     root), then a root `ip neigh` sweep for completeness.
 *  3. Live-host sweep: parallel ICMP echo via root `ping -c1 -W1` (works
 *     where unprivileged ICMP sockets are blocked by SELinux policy) with
 *     a bounded concurrency, then ARP refresh to resolve MACs.
 *  4. TCP port scan: native rootscan (non-blocking connect scan) per host.
 */
object NetRecon {

    data class Host(
        val ip: String,
        val mac: String?,
        val alive: Boolean,
        val hostname: String?,
        val ports: List<PortResult>,
    )

    data class PortResult(val port: Int, val state: String, val banner: String)

    data class InterfaceInfo(
        val name: String,
        val ipCidr: String?,
        val mac: String?,
        val state: String,
    )

    /** Inventory of local interfaces with IPv4 addresses. */
    fun localInterfaces(): List<InterfaceInfo> {
        val sysState = HashMap<String, Pair<String, String>>() // name -> (mac, state)
        Json.parseArray(Native.sysInterfaces())?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                sysState[o.optString("name")] = o.optString("mac") to o.optString("state")
            }
        }
        val out = ArrayList<InterfaceInfo>()
        val seen = HashSet<String>()
        for (nif in NetworkInterface.getNetworkInterfaces() ?: return out) {
            for (addr in nif.inetAddresses) {
                if (addr is InetAddress && addr.address.size == 4) {
                    val prefix = nif.interfaceAddresses.firstOrNull {
                        it.address.hostAddress == addr.hostAddress
                    }?.networkPrefixLength ?: 24
                    val (mac, state) = sysState[nif.name] ?: (null to "unknown")
                    if (seen.add("${nif.name}/${addr.hostAddress}"))
                        out.add(InterfaceInfo(nif.name, "${addr.hostAddress}/$prefix", mac, state))
                    break
                }
            }
        }
        return out
    }

    /** DHCP/gateway defaults from the wlan interface (best effort). */
    suspend fun gatewayInfo(): Pair<String?, String?> {
        val route = RootShell.exec("ip route show 2>/dev/null").stdout
        val gw = route.lineSequence()
            .firstOrNull { it.startsWith("default") }
            ?.split(Regex("\\s+"))
            ?.getOrNull(2) // "default via GW dev IFACE metric N"
        val dhcp = RootShell.exec("getprop dhcp.wlan0.gateway 2>/dev/null").stdout.trim()
        return gw to dhcp.ifBlank { null }
    }

    /**
     * Discover live hosts on the subnet of [ifaceIp]/[prefix] using the ARP
     * table. Pings the broadcast/subnet first (root, bounded concurrency) so
     * quiet hosts still populate the neighbor cache.
     */
    suspend fun discoverHosts(ifaceIp: String, prefix: Int, maxHosts: Int = 256): List<Host> {
        val subnet = subnetOf(ifaceIp, prefix)
        val size = min(1 shl (32 - prefix), maxHosts)
        val targets = subnet.take(size)
        // Ping sweep to populate the ARP cache.
        targets.chunked(16).forEach { chunk ->
            val cmds = chunk.joinToString(" ") { ip -> "ping -c1 -W1 $ip >/dev/null 2>&1 &" }
            RootShell.exec(cmds, 12_000)
        }
        // Read the populated ARP cache via native reader.
        val arp = Json.parseArray(Native.procNetArp()) ?: JSONArray()
        val hosts = ArrayList<Host>()
        for (i in 0 until arp.length()) {
            val o = arp.getJSONObject(i)
            val ip = o.optString("ip")
            val flags = o.optString("flags")
            val mac = o.optString("mac").takeIf { it != "00:00:00:00:00:00" }
            if (mac != null && ip != ifaceIp)
                hosts.add(Host(ip, mac, true, null, emptyList()))
        }
        return hosts.sortedBy { ipToLong(it.ip) }
    }

    /**
     * Scan [host] ports [lo..hi] with the native connect scanner.
     * [onProgress] receives (donePort, totalPorts) as the scan advances.
     */
    suspend fun scanPorts(
        host: String, lo: Int, hi: Int, portsOnly: Boolean,
        onProgress: (suspend (Int, Int) -> Unit)? = null,
    ): List<PortResult> {
        onProgress?.invoke(lo, hi - lo + 1)
        val json = Native.tcpScan(host, lo, hi, portsOnly)
        val arr = Json.parseArray(json) ?: return emptyList()
        val out = ArrayList<PortResult>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(PortResult(o.optInt("port"), o.optString("state"), o.optString("banner")))
        }
        onProgress?.invoke(hi, hi - lo + 1)
        return out
    }

    /** The native scan already sweeps the range in one shot; chunked for
     * progress reporting on huge ranges. */
    suspend fun scanPortsChunked(
        host: String, lo: Int, hi: Int, chunk: Int = 512, portsOnly: Boolean = true,
        onProgress: (suspend (Int, Int) -> Unit)? = null,
    ): List<PortResult> {
        val out = ArrayList<PortResult>()
        var p = lo
        while (p <= hi) {
            val end = min(p + chunk - 1, hi)
            out += scanPorts(host, p, end, portsOnly, null)
            onProgress?.invoke(end, hi - lo + 1)
            p = end + 1
        }
        return out
    }

    /* ---- helpers ---- */

    private fun subnetOf(ip: String, prefix: Int): List<String> {
        val base = ipToLong(ip) and (-1L shl (32 - prefix)) and 0xFFFFFFFFL
        val size = 1L shl (32 - prefix)
        return (1 until size - 1).map { longToIp(base + it) } // skip network + broadcast
    }

    private fun ipToLong(ip: String): Long {
        val p = ip.split(".").map { it.toLong() }
        return ((p[0] shl 24) + (p[1] shl 16) + (p[2] shl 8) + p[3]) and 0xFFFFFFFFL
    }

    private fun longToIp(l: Long): String =
        "${(l shr 24) and 0xFF}.${(l shr 16) and 0xFF}.${(l shr 8) and 0xFF}.${l and 0xFF}"
}
