package com.aegiscope.android

import org.junit.Assert.*
import org.junit.Test

class NetworkParsingTest {
    private val dnsQuery = hex("123401000001000000000000076578616d706c6503636f6d0000010001")

    @Test fun decodesIpv4UdpAndPreservesDnsPayloadBounds() {
        val packet = ipv4UdpPacket("10.0.0.2", "8.8.8.8", 53000, 53, dnsQuery)
        val decoded = IpPacketDecoder.decode(packet)!!
        assertEquals(4, decoded.ipVersion)
        assertEquals("10.0.0.2", decoded.sourceAddress)
        assertEquals("8.8.8.8", decoded.destinationAddress)
        assertEquals(IpTransport.UDP, decoded.transport)
        assertEquals(53000, decoded.sourcePort)
        assertEquals(53, decoded.destinationPort)
        assertEquals(dnsQuery.size, decoded.payloadLength)
        assertTrue(decoded.isDnsCandidate)
        assertArrayEquals(dnsQuery, packet.copyOfRange(decoded.payloadOffset, decoded.payloadOffset + decoded.payloadLength))
    }

    @Test fun decodesIpv6Udp() {
        val packet = ByteArray(40 + 8 + 4)
        packet[0] = 0x60
        put16(packet, 4, 12)
        packet[6] = 17
        packet[7] = 64
        packet[8] = 0x20
        packet[9] = 0x01
        packet[23] = 1
        packet[24] = 0x20
        packet[25] = 0x01
        packet[39] = 2
        put16(packet, 40, 12345)
        put16(packet, 42, 443)
        put16(packet, 44, 12)
        packet[48] = 1; packet[49] = 2; packet[50] = 3; packet[51] = 4
        val decoded = IpPacketDecoder.decode(packet)!!
        assertEquals(6, decoded.ipVersion)
        assertEquals(IpTransport.UDP, decoded.transport)
        assertEquals(12345, decoded.sourcePort)
        assertEquals(443, decoded.destinationPort)
        assertEquals(4, decoded.payloadLength)
    }

    @Test fun rejectsTruncatedAndInvalidIpPackets() {
        assertNull(IpPacketDecoder.decode(byteArrayOf(0x45)))
        val malformed = ipv4UdpPacket("10.0.0.2", "8.8.8.8", 53000, 53, dnsQuery)
        put16(malformed, 2, 65535)
        assertNull(IpPacketDecoder.decode(malformed))
    }

    @Test fun parsesDnsQuestionAndAnswerWithCompressedOwnerName() {
        val response = hex(
            "123481800001000100000000" +
            "076578616d706c6503636f6d0000010001" +
            "c00c000100010000003c0004c0000201"
        )
        val parsed = DnsWireParser.parse(response)!!
        assertTrue(parsed.isResponse)
        assertEquals(0, parsed.responseCode)
        assertEquals("example.com", parsed.questions.single().name)
        assertEquals(1, parsed.questions.single().type)
        assertEquals("192.0.2.1", parsed.answers.single().value)
        assertEquals(60L, parsed.answers.single().ttlSeconds)
    }

    @Test fun parsesLengthPrefixedDnsOverTcpFrame() {
        val frame = byteArrayOf(0, dnsQuery.size.toByte()) + dnsQuery
        val parsed = DnsWireParser.parseTcpFrame(frame)!!
        assertEquals("example.com", parsed.questions.single().name)
        assertFalse(parsed.isResponse)
        assertNull(DnsWireParser.parseTcpFrame(frame.copyOf(frame.size - 1)))
    }

    @Test fun parsesDnsWithNonZeroPacketOffsetAndRelativeCompressionPointers() {
        val prefixed = byteArrayOf(9, 9, 9) + hex(
            "123481800001000100000000" +
            "076578616d706c6503636f6d0000010001" +
            "c00c000100010000003c0004c0000201"
        )
        val parsed = DnsWireParser.parse(prefixed, 3, prefixed.size - 3)!!
        assertEquals("example.com", parsed.questions.single().name)
        assertEquals("192.0.2.1", parsed.answers.single().value)
    }

    @Test fun parsesDnsQueryAndRejectsPointerLoop() {
        val parsed = DnsWireParser.parse(dnsQuery)!!
        assertFalse(parsed.isResponse)
        assertEquals("example.com", parsed.questions.single().name)
        assertEquals(1, parsed.questions.single().type)
        val loop = hex("000001000001000000000000c00c00010001")
        assertNull(DnsWireParser.parse(loop))
    }

    @Test fun normalizesAndMatchesDomainAndIpIndicatorsExactly() {
        val matcher = LocalIocMatcher(listOf(
            ThreatIndicator(IndicatorType.DOMAIN, "Bad.Example.com.", category = "c2", source = "unit-test"),
            ThreatIndicator(IndicatorType.IPV4, "192.0.2.10", category = "test"),
            ThreatIndicator(IndicatorType.IPV6, "2001:db8::1", category = "test")
        ))
        assertEquals("bad.example.com", matcher.matchDomain("BAD.EXAMPLE.COM.")?.observedValue)
        assertNull(matcher.matchDomain("sub.bad.example.com"))
        assertNull(matcher.matchDomain("notbad.example.com"))
        assertEquals("192.0.2.10", matcher.matchIp("192.0.2.10")?.observedValue)
        assertEquals(IndicatorType.IPV6, matcher.matchIp("2001:db8:0:0:0:0:0:1")?.indicator?.type)
    }

    @Test fun certPolskaDomainIndicatorsMatchOnlyTheListedDomainAndItsSubdomains() {
        val matcher = LocalIocMatcher(listOf(
            ThreatIndicator(
                IndicatorType.DOMAIN,
                "login-example.test",
                category = "cert-pl-warning-list",
                source = "CERT Polska / NASK Warning List"
            ),
            ThreatIndicator(
                IndicatorType.DOMAIN,
                "login-example.test",
                category = "malware-c2",
                source = "ThreatFox"
            )
        ))
        assertNotNull(matcher.matchDomain("login-example.test"))
        assertNotNull(matcher.matchDomain("secure.login-example.test"))
        assertNotNull(matcher.matchDomain("a.b.login-example.test"))
        assertNull(matcher.matchDomain("example.test"))
        assertNull(matcher.matchDomain("notlogin-example.test"))
    }

    @Test fun matchesIpv4AndIpv6CidrRangesLocally() {
        val matcher = LocalIocMatcher(listOf(
            ThreatIndicator(IndicatorType.IPV4, "192.0.2.129/24", category = "network-range", source = "Spamhaus DROP"),
            ThreatIndicator(IndicatorType.IPV6, "2001:db8:abcd:12::1/64", category = "network-range", source = "Spamhaus DROP")
        ))
        assertEquals("192.0.2.0/24", LocalIocMatcher.normalize(IndicatorType.IPV4, "192.0.2.129/24"))
        assertEquals("192.0.2.44", matcher.matchIp("192.0.2.44")?.observedValue)
        assertNull(matcher.matchIp("192.0.3.1"))
        assertNotNull(matcher.matchIp("2001:db8:abcd:12::99"))
        assertNull(matcher.matchIp("2001:db8:abcd:13::1"))
    }

    @Test fun ignoresInvalidAndExpiredIndicators() {
        val matcher = LocalIocMatcher(listOf(
            ThreatIndicator(IndicatorType.DOMAIN, "*.bad.example"),
            ThreatIndicator(IndicatorType.IPV4, "999.1.1.1"),
            ThreatIndicator(IndicatorType.DOMAIN, "expired.example", expiresAtEpochSeconds = 100)
        ))
        assertNull(matcher.matchDomain("bad.example"))
        assertNull(matcher.matchIp("999.1.1.1"))
        assertNull(matcher.matchDomain("expired.example", nowEpochSeconds = 100))
    }

    private fun ipv4UdpPacket(src: String, dst: String, srcPort: Int, dstPort: Int, payload: ByteArray): ByteArray {
        val packet = ByteArray(20 + 8 + payload.size)
        packet[0] = 0x45
        put16(packet, 2, packet.size)
        packet[8] = 64
        packet[9] = 17
        src.split('.').forEachIndexed { i, part -> packet[12 + i] = part.toInt().toByte() }
        dst.split('.').forEachIndexed { i, part -> packet[16 + i] = part.toInt().toByte() }
        put16(packet, 20, srcPort)
        put16(packet, 22, dstPort)
        put16(packet, 24, 8 + payload.size)
        payload.copyInto(packet, 28)
        return packet
    }

    private fun put16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value ushr 8).toByte()
        bytes[offset + 1] = value.toByte()
    }

    private fun hex(value: String): ByteArray {
        val clean = value.replace("\\s".toRegex(), "")
        return ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}
