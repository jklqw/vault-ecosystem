package ir.jklqw.vaultsync.firewall

import java.net.InetAddress
import java.nio.charset.StandardCharsets

data class ParsedIpPacket(
    val version: Int,
    val protocolName: String,
    val sourceIp: String,
    val destIp: String,
    val destPort: Int,
    val dnsQueryDomain: String? = null
)

/**
 * Pure Kotlin IPv4/IPv6 + RFC 1035 DNS Query inspector (inspired by NetGuard / RethinkDNS).
 * Extracts exact destination IP, port, AND queried tracker domain name from blocked UDP:53 DNS packets.
 */
object IpPacketParser {

    fun parse(buffer: ByteArray, length: Int): ParsedIpPacket? {
        if (length < 20) return null
        val version = (buffer[0].toInt() ushr 4) and 0x0F
        return when (version) {
            4 -> parseIpv4(buffer, length)
            6 -> parseIpv6(buffer, length)
            else -> null
        }
    }

    private fun parseIpv4(buf: ByteArray, length: Int): ParsedIpPacket? {
        val ihl = (buf[0].toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl) return null

        val protoNum = buf[9].toInt() and 0xFF
        val src = InetAddress.getByAddress(buf.copyOfRange(12, 16)).hostAddress.orEmpty()
        val dst = InetAddress.getByAddress(buf.copyOfRange(16, 20)).hostAddress.orEmpty()

        val dstPort = if ((protoNum == 6 || protoNum == 17) && length >= ihl + 4) {
            ((buf[ihl + 2].toInt() and 0xFF) shl 8) or (buf[ihl + 3].toInt() and 0xFF)
        } else 0

        val dnsDomain = if (protoNum == 17 && dstPort == 53 && length > ihl + 8 + 12) {
            parseDnsQuestionDomain(buf, ihl + 8, length)
        } else null

        return ParsedIpPacket(
            version = 4,
            protocolName = if (dnsDomain != null) "DNS" else protoName(protoNum),
            sourceIp = src,
            destIp = dst,
            destPort = dstPort,
            dnsQueryDomain = dnsDomain
        )
    }

    private fun parseIpv6(buf: ByteArray, length: Int): ParsedIpPacket? {
        if (length < 40) return null
        val nextHeader = buf[6].toInt() and 0xFF
        val src = InetAddress.getByAddress(buf.copyOfRange(8, 24)).hostAddress.orEmpty()
        val dst = InetAddress.getByAddress(buf.copyOfRange(24, 40)).hostAddress.orEmpty()

        val dstPort = if ((nextHeader == 6 || nextHeader == 17) && length >= 44) {
            ((buf[42].toInt() and 0xFF) shl 8) or (buf[43].toInt() and 0xFF)
        } else 0

        val dnsDomain = if (nextHeader == 17 && dstPort == 53 && length > 40 + 8 + 12) {
            parseDnsQuestionDomain(buf, 40 + 8, length)
        } else null

        return ParsedIpPacket(
            version = 6,
            protocolName = if (dnsDomain != null) "DNS" else protoName(nextHeader),
            sourceIp = src,
            destIp = dst,
            destPort = dstPort,
            dnsQueryDomain = dnsDomain
        )
    }

    /**
     * Parses QNAME from RFC 1035 DNS header (12 bytes header followed by length-prefixed labels).
     */
    private fun parseDnsQuestionDomain(buf: ByteArray, dnsStart: Int, totalLen: Int): String? {
        var pos = dnsStart + 12
        if (pos >= totalLen) return null
        val labels = ArrayList<String>()
        var guard = 0
        while (pos < totalLen && guard < 32) {
            guard += 1
            val len = buf[pos].toInt() and 0xFF
            if (len == 0) break
            if ((len and 0xC0) != 0) break // pointer compression not expected in first QNAME
            pos += 1
            if (pos + len > totalLen) return null
            labels.add(String(buf, pos, len, StandardCharsets.US_ASCII))
            pos += len
        }
        return if (labels.isNotEmpty()) labels.joinToString(".") else null
    }

    private fun protoName(proto: Int): String = when (proto) {
        1 -> "ICMP"
        6 -> "TCP"
        17 -> "UDP"
        58 -> "ICMPv6"
        else -> "IP($proto)"
    }
}
