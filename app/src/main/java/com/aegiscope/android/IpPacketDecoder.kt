package com.aegiscope.android

import java.net.InetAddress

enum class IpTransport(val number: Int) {
    ICMP(1), TCP(6), UDP(17), ICMPV6(58), OTHER(-1);

    companion object {
        fun from(number: Int): IpTransport = entries.firstOrNull { it.number == number } ?: OTHER
    }
}

data class IpPacketMetadata(
    val ipVersion: Int,
    val sourceAddress: String,
    val destinationAddress: String,
    val transport: IpTransport,
    val sourcePort: Int?,
    val destinationPort: Int?,
    val tcpFlags: Int?,
    val payloadOffset: Int,
    val payloadLength: Int,
    val isFragment: Boolean
) {
    val isDnsCandidate: Boolean
        get() = transport == IpTransport.UDP || transport == IpTransport.TCP
            .let { transport == IpTransport.TCP || transport == IpTransport.UDP }
}

/**
 * Bounded, allocation-light decoder for IP packets read from a VpnService TUN.
 * It only extracts packet metadata; it does not forward, modify or persist packets.
 * Non-initial fragments and unsupported/malformed packets are returned without
 * transport ports rather than being guessed.
 */
object IpPacketDecoder {
    fun decode(packet: ByteArray, length: Int = packet.size): IpPacketMetadata? {
        if (length <= 0 || length > packet.size) return null
        return when ((packet[0].toInt() ushr 4) and 0x0f) {
            4 -> decodeIpv4(packet, length)
            6 -> decodeIpv6(packet, length)
            else -> null
        }
    }

    private fun decodeIpv4(data: ByteArray, length: Int): IpPacketMetadata? {
        if (length < 20) return null
        val headerLength = (data[0].toInt() and 0x0f) * 4
        if (headerLength < 20 || headerLength > length) return null
        val totalLength = u16(data, 2)
        if (totalLength < headerLength || totalLength > length) return null
        val fragmentField = u16(data, 6)
        val isFragment = (fragmentField and 0x3fff) != 0
        val nonInitialFragment = (fragmentField and 0x1fff) != 0
        val protocolNumber = data[9].toInt() and 0xff
        val source = address(data, 12, 4)
        val destination = address(data, 16, 4)
        val transport = IpTransport.from(protocolNumber)
        val transportOffset = headerLength
        if (nonInitialFragment) {
            return IpPacketMetadata(4, source, destination, transport, null, null, null,
                transportOffset, totalLength - transportOffset, true)
        }
        return withTransport(data, totalLength, 4, source, destination, transport,
            transportOffset, isFragment)
    }

    private fun decodeIpv6(data: ByteArray, length: Int): IpPacketMetadata? {
        if (length < 40) return null
        val payloadLength = u16(data, 4)
        val totalLength = 40 + payloadLength
        if (totalLength > length) return null
        val source = address(data, 8, 16)
        val destination = address(data, 24, 16)
        var nextHeader = data[6].toInt() and 0xff
        var offset = 40
        var isFragment = false
        var nonInitialFragment = false
        var extensionCount = 0

        while (extensionCount++ < 8) {
            when (nextHeader) {
                0, 43, 60 -> {
                    if (offset + 2 > totalLength) return null
                    val following = data[offset].toInt() and 0xff
                    val headerLength = ((data[offset + 1].toInt() and 0xff) + 1) * 8
                    if (headerLength < 8 || offset + headerLength > totalLength) return null
                    nextHeader = following
                    offset += headerLength
                }
                44 -> {
                    if (offset + 8 > totalLength) return null
                    val following = data[offset].toInt() and 0xff
                    val fragmentField = u16(data, offset + 2)
                    isFragment = true
                    nonInitialFragment = (fragmentField and 0xfff8) != 0
                    nextHeader = following
                    offset += 8
                    if (nonInitialFragment) break
                }
                51 -> {
                    if (offset + 2 > totalLength) return null
                    val following = data[offset].toInt() and 0xff
                    val headerLength = ((data[offset + 1].toInt() and 0xff) + 2) * 4
                    if (headerLength < 8 || offset + headerLength > totalLength) return null
                    nextHeader = following
                    offset += headerLength
                }
                else -> break
            }
            if (nonInitialFragment) break
        }
        if (extensionCount > 8 || nextHeader in setOf(0, 43, 44, 60, 51)) return null
        val transport = IpTransport.from(nextHeader)
        if (nonInitialFragment) {
            return IpPacketMetadata(6, source, destination, transport, null, null, null,
                offset, totalLength - offset, true)
        }
        return withTransport(data, totalLength, 6, source, destination, transport, offset, isFragment)
    }

    private fun withTransport(
        data: ByteArray,
        totalLength: Int,
        version: Int,
        source: String,
        destination: String,
        transport: IpTransport,
        offset: Int,
        isFragment: Boolean
    ): IpPacketMetadata? {
        if (offset > totalLength) return null
        var sourcePort: Int? = null
        var destinationPort: Int? = null
        var flags: Int? = null
        var payloadOffset = offset
        when (transport) {
            IpTransport.UDP -> {
                if (offset + 8 > totalLength) return null
                sourcePort = u16(data, offset)
                destinationPort = u16(data, offset + 2)
                val udpLength = u16(data, offset + 4)
                if (udpLength < 8) return null
                payloadOffset = offset + 8
                val availablePayload = totalLength - payloadOffset
                if (udpLength > totalLength - offset && !isFragment) return null
                return IpPacketMetadata(version, source, destination, transport, sourcePort,
                    destinationPort, null, payloadOffset,
                    minOf(availablePayload, udpLength - 8), isFragment)
            }
            IpTransport.TCP -> {
                if (offset + 20 > totalLength) return null
                sourcePort = u16(data, offset)
                destinationPort = u16(data, offset + 2)
                val tcpHeaderLength = ((data[offset + 12].toInt() ushr 4) and 0x0f) * 4
                if (tcpHeaderLength < 20 || offset + tcpHeaderLength > totalLength) return null
                flags = data[offset + 13].toInt() and 0xff
                payloadOffset = offset + tcpHeaderLength
            }
            else -> Unit
        }
        return IpPacketMetadata(version, source, destination, transport, sourcePort,
            destinationPort, flags, payloadOffset, totalLength - payloadOffset, isFragment)
    }

    private fun address(data: ByteArray, offset: Int, size: Int): String {
        val bytes = data.copyOfRange(offset, offset + size)
        return InetAddress.getByAddress(bytes).hostAddress ?: ""
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)
}
