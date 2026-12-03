package com.rootscope.toolkit.modules

import java.io.File
import java.io.RandomAccessFile

/**
 * PcapAnalyzer — reads classic pcap files written by rscap and computes
 * conversation/concentration statistics for the capture UI.
 *
 * Pure Kotlin, no dependencies, so it is unit-testable on the JVM (see
 * app/src/test). Parses the classic (non-npcapng) format with a 24-byte
 * global header and 16-byte per-record headers, linktype DLT_EN10MB (1).
 */
object PcapAnalyzer {

    data class PcapSummary(
        val packetCount: Long,
        val bytesTotal: Long,
        val firstTs: Double?,
        val lastTs: Double?,
        val byProtocol: Map<String, Long>,
        val conversations: List<Conv>,
    )

    data class Conv(
        val a: String, val b: String,
        val packets: Long, val bytes: Long,
        val proto: String,
    )

    /** Parse and summarize the pcap at [path]; null if not a classic pcap. */
    fun summarize(path: String): PcapSummary? = summarize(File(path))

    fun summarize(f: File): PcapSummary? {
        if (!f.isFile) return null
        RandomAccessFile(f, "r").use { raf ->
            val hdr = ByteArray(24)
            if (raf.readFully(hdr) < 24) return null
            val magic = be32(hdr, 0)
            val little = when (magic) {
                0xa1b2c3d4 -> true
                0xd4c3b2a1 -> false
                else -> return null
            }
            val linktype = if (little) le32(hdr, 20) else be32(hdr, 20)
            if (linktype != 1) return null // only DLT_EN10MB handled

            var packets = 0L
            var bytesTotal = 0L
            var firstTs: Double? = null
            var lastTs: Double? = null
            val byProto = HashMap<String, Long>()
            val convs = HashMap<String, ConvAgg>()

            val recHdr = ByteArray(16)
            while (raf.readFully(recHdr) == 16) {
                val sec = if (little) le32(recHdr, 0) else be32(recHdr, 0)
                val usec = if (little) le32(recHdr, 4) else be32(recHdr, 4)
                val inclLen = if (little) le32(recHdr, 8) else be32(recHdr, 8)
                if (inclLen <= 0 || inclLen > 1 shl 20) break
                val data = ByteArray(inclLen)
                if (raf.readFully(data) < inclLen) break

                val ts = sec + usec / 1e6
                if (firstTs == null) firstTs = ts
                lastTs = ts
                packets++
                bytesTotal += inclLen

                val frame = parseEthernet(data)
                val proto = frame?.proto ?: "other"
                byProto.merge(proto, 1L, Long::plus)

                if (frame != null) {
                    val pair = if (frame.src < frame.dst) frame.src to frame.dst else frame.dst to frame.src
                    val key = "${pair.first}⇔${pair.second}|${proto}"
                    convs.getOrPut(key) { ConvAgg(pair.first, pair.second, proto) }
                        .add(inclLen.toLong())
                }
            }
            return PcapSummary(
                packets, bytesTotal, firstTs, lastTs, byProto,
                convs.values.map { it.toConv() }.sortedByDescending { it.bytes },
            )
        }
    }

    private class ConvAgg(val a: String, val b: String, val proto: String) {
        var packets = 0L
        var bytes = 0L
        fun add(pktBytes: Long) { packets++; bytes += pktBytes }
        fun toConv() = Conv(a, b, packets, bytes, proto)
    }

    private data class FrameInfo(val src: String, val dst: String, val proto: String)

    private fun parseEthernet(d: ByteArray): FrameInfo? {
        if (d.size < 14) return null
        val etype = ((d[12].toInt() and 0xFF) shl 8) or (d[13].toInt() and 0xFF)
        return when (etype) {
            0x0800 -> parseIpv4(d, 14)
            0x0806 -> FrameInfo(mac(d, 0), mac(d, 6), "arp")
            0x86DD -> parseIpv6(d, 14)
            else -> null
        }
    }

    private fun parseIpv4(d: ByteArray, off: Int): FrameInfo? {
        if (d.size < off + 20) return null
        val ihl = (d[off].toInt() and 0xF) * 4
        val totalLen = ((d[off + 2].toInt() and 0xFF) shl 8) or (d[off + 3].toInt() and 0xFF)
        if (ihl < 20 || off + ihl > d.size) return null
        val src = ip4(d, off + 12)
        val dst = ip4(d, off + 16)
        val proto = when (d[off + 9].toInt() and 0xFF) {
            6 -> "tcp"
            17 -> "udp"
            1 -> "icmp"
            else -> "ip"
        }
        return FrameInfo(src, dst, proto)
    }

    private fun parseIpv6(d: ByteArray, off: Int): FrameInfo? {
        if (d.size < off + 40) return null
        val src = hex(d, off + 8, 16)
        val dst = hex(d, off + 24, 16)
        val proto = when (d[off + 6].toInt() and 0xFF) {
            6 -> "tcp6"
            17 -> "udp6"
            58 -> "icmp6"
            else -> "ip6"
        }
        return FrameInfo(src, dst, proto)
    }

    private val HEX = "0123456789abcdef"

    private fun ip4(d: ByteArray, off: Int): String =
        "${d[off].toInt() and 0xFF}.${d[off + 1].toInt() and 0xFF}.${d[off + 2].toInt() and 0xFF}.${d[off + 3].toInt() and 0xFF}"

    private fun mac(d: ByteArray, off: Int): String = (0 until 6).joinToString(":") {
        HEX[(d[off + it].toInt() shr 4) and 0xF] + "" + HEX[d[off + it].toInt() and 0xF]
    }

    private fun hex(d: ByteArray, off: Int, n: Int): String =
        (0 until n).joinToString("") { HEX[d[off + it].toInt() and 0xF] }

    private fun be32(b: ByteArray, o: Int): Int =
        (b[o].toInt() shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
        ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

    private fun le32(b: ByteArray, o: Int): Int =
        (b[o + 3].toInt() shl 24) or ((b[o + 2].toInt() and 0xFF) shl 16) or
        ((b[o + 1].toInt() and 0xFF) shl 8) or (b[o].toInt() and 0xFF)

    /** RandomAccessFile.readFully returning bytes read or -1 on EOF. */
    private fun RandomAccessFile.readFully(buf: ByteArray): Int {
        var got = 0
        while (got < buf.size) {
            val n = read(buf, got, buf.size - got)
            if (n < 0) return if (got == 0) -1 else got
            got += n
        }
        return got
    }
}
