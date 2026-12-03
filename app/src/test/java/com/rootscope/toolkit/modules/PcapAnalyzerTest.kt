package com.rootscope.toolkit.modules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * PcapAnalyzer unit tests (pure JVM, no Android dependencies).
 *
 * Builds synthetic classic-pcap files in the exact format rscap writes
 * (24-byte global header, magic 0xa1b2c3d4 little-endian, linktype 1,
 * 16-byte record headers) and verifies parsing/statistics.
 */
class PcapAnalyzerTest {

    private fun le32(v: Int) = byteArrayOf(
        (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(),
        ((v shr 16) and 0xFF).toByte(), ((v shr 24) and 0xFF).toByte(),
    )
    private fun le16(v: Int) = byteArrayOf(
        (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(),
    )

    private fun globalHeader(): ByteArray = le32(0xa1b2c3d4) + le16(2) + le16(4) +
        le32(0) + le32(0) + le32(65535) + le32(1)

    private fun record(tsSec: Int, tsUsec: Int, data: ByteArray): ByteArray =
        le32(tsSec) + le32(tsUsec) + le32(data.size) + le32(data.size) + data

    /** Ethernet frame carrying an IPv4/UDP packet. */
    private fun ethIpv4(srcIp: String, dstIp: String, proto: Int, payloadLen: Int): ByteArray {
        val eth = ByteArray(14)
        // dst MAC 6, src MAC 6, ethertype 0x0800
        eth[12] = 0x08; eth[13] = 0x00
        val ihl = 20
        val udp = 8
        val total = ihl + udp + payloadLen
        val ip = ByteArray(ihl)
        ip[0] = 0x45
        ip[2] = ((total shr 8) and 0xFF).toByte(); ip[3] = (total and 0xFF).toByte()
        ip[8] = 64.toByte() // TTL
        ip[9] = proto.toByte()
        val s = srcIp.split(".").map { it.toInt() }
        val d = dstIp.split(".").map { it.toInt() }
        for (i in 0..3) { ip[12 + i] = s[i].toByte(); ip[16 + i] = d[i].toByte() }
        val udpHdr = ByteArray(8) // sport, dport, len, checksum
        val payload = ByteArray(payloadLen) { 0x41 }
        return eth + ip + udpHdr + payload
    }

    @Test
    fun rejectsNonPcap() {
        val f = File.createTempFile("bad", ".pcap").apply { writeBytes(byteArrayOf(1,2,3)) }
        assertNull(PcapAnalyzer.summarize(f))
        f.delete()
    }

    @Test
    fun parsesEmptyCapture() {
        val f = File.createTempFile("empty", ".pcap").apply { writeBytes(globalHeader()) }
        val s = PcapAnalyzer.summarize(f)
        assertNotNull(s)
        assertEquals(0L, s!!.packetCount)
        f.delete()
    }

    @Test
    fun countsPacketsAndProtocols() {
        val tcp = ethIpv4("10.0.0.1", "10.0.0.2", 6, 16)
        val udp = ethIpv4("10.0.0.2", "10.0.0.1", 17, 12)
        val arp = ByteArray(28) // ARP: no IP header; ethertype will mark it
        arp[12] = 0x08; arp[13] = 0x06
        val bytes = globalHeader() +
            record(100, 0, tcp) + record(100, 500_000, udp) + record(101, 0, arp)
        val f = File.createTempFile("proto", ".pcap").apply { writeBytes(bytes) }

        val s = PcapAnalyzer.summarize(f)!!
        assertEquals(3L, s.packetCount)
        assertEquals(1L, s.byProtocol["tcp"])
        assertEquals(1L, s.byProtocol["udp"])
        assertEquals(1L, s.byProtocol["arp"])
        assertEquals(1.0, s.firstTs!!, 1e-9)
        assertEquals(101.0, s.lastTs!!, 1e-9)
        assertEquals(3 * 16L + tcp.size + udp.size + arp.size, s.bytesTotal)
        f.delete()
    }

    @Test
    fun aggregatesConversations() {
        val p1 = ethIpv4("10.0.0.1", "10.0.0.2", 6, 40)
        val p2 = ethIpv4("10.0.0.2", "10.0.0.1", 6, 60)
        val p3 = ethIpv4("10.0.0.5", "10.0.0.6", 17, 20)
        val bytes = globalHeader() + record(1, 0, p1) + record(2, 0, p2) + record(3, 0, p3)
        val f = File.createTempFile("conv", ".pcap").apply { writeBytes(bytes) }

        val s = PcapAnalyzer.summarize(f)!!
        assertEquals(2, s.conversations.size)
        val conv = s.conversations.first { it.proto == "tcp" }
        assertEquals("10.0.0.1", conv.a)
        assertEquals("10.0.0.2", conv.b)
        assertEquals(2L, conv.packets)
        assertEquals((p1.size + p2.size).toLong(), conv.bytes)
        assertTrue(s.conversations[0].bytes >= s.conversations[1].bytes)
        f.delete()
    }

    @Test
    fun handlesBigEndianMagic() {
        fun be32(v: Int) = byteArrayOf(
            ((v shr 24) and 0xFF).toByte(), ((v shr 16) and 0xFF).toByte(),
            ((v shr 8) and 0xFF).toByte(), (v and 0xFF).toByte(),
        )
        fun be16(v: Int) = byteArrayOf(((v shr 8) and 0xFF).toByte(), (v and 0xFF).toByte())
        val gh = be32(0xa1b2c3d4) + be16(2) + be16(4) + be32(0) + be32(0) + be32(65535) + be32(1)
        val pkt = ethIpv4("1.2.3.4", "5.6.7.8", 6, 10)
        val rec = be32(5) + be32(0) + be32(pkt.size) + be32(pkt.size) + pkt
        val f = File.createTempFile("be", ".pcap").apply { writeBytes(gh + rec) }
        val s = PcapAnalyzer.summarize(f)
        assertNotNull(s)
        assertEquals(1L, s!!.packetCount)
        f.delete()
    }

    private operator fun ByteArray.plus(other: ByteArray): ByteArray {
        val out = ByteArray(size + other.size)
        System.arraycopy(this, 0, out, 0, size)
        System.arraycopy(other, 0, out, size, other.size)
        return out
    }
}
