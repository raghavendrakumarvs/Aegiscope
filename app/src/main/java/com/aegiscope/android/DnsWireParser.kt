package com.aegiscope.android

import java.net.InetAddress

data class DnsQuestion(val name: String, val type: Int, val recordClass: Int)

data class DnsAnswer(
    val name: String,
    val type: Int,
    val recordClass: Int,
    val ttlSeconds: Long,
    val value: String
)

data class DnsMessage(
    val transactionId: Int,
    val isResponse: Boolean,
    val responseCode: Int,
    val questions: List<DnsQuestion>,
    val answers: List<DnsAnswer>
)

/** Safe DNS wire-format parser for visible DNS messages (normally UDP/TCP port 53). */
object DnsWireParser {
    /** Parse one complete DNS-over-TCP length-prefixed frame. TCP stream reassembly is caller-owned. */
    fun parseTcpFrame(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): DnsMessage? {
        if (offset < 0 || length < 14 || offset + length > data.size) return null
        val dnsLength = u16(data, offset)
        if (dnsLength < 12 || dnsLength != length - 2) return null
        return parse(data, offset + 2, dnsLength)
    }

    fun parse(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): DnsMessage? {
        if (offset < 0 || length < 12 || offset + length > data.size) return null
        val end = offset + length
        return try {
            val id = u16(data, offset)
            val flags = u16(data, offset + 2)
            val questionCount = u16(data, offset + 4)
            val answerCount = u16(data, offset + 6)
            if (questionCount > 32 || answerCount > 128) return null
            var cursor = offset + 12
            val questions = ArrayList<DnsQuestion>(questionCount)
            repeat(questionCount) {
                val name = readName(data, cursor, end, offset) ?: return null
                cursor = name.nextOffset
                if (cursor + 4 > end) return null
                questions += DnsQuestion(name.value, u16(data, cursor), u16(data, cursor + 2))
                cursor += 4
            }

            val answers = ArrayList<DnsAnswer>()
            repeat(answerCount) {
                val name = readName(data, cursor, end, offset) ?: return null
                cursor = name.nextOffset
                if (cursor + 10 > end) return null
                val type = u16(data, cursor)
                val recordClass = u16(data, cursor + 2)
                val ttl = u32(data, cursor + 4)
                val rdLength = u16(data, cursor + 8)
                val rdata = cursor + 10
                val rdataEnd = rdata + rdLength
                if (rdataEnd > end) return null
                val value = when {
                    type == 1 && rdLength == 4 -> InetAddress.getByAddress(data.copyOfRange(rdata, rdataEnd)).hostAddress
                    type == 28 && rdLength == 16 -> InetAddress.getByAddress(data.copyOfRange(rdata, rdataEnd)).hostAddress
                    type == 5 -> readName(data, rdata, end, offset)?.value ?: ""
                    else -> ""
                }
                if (value.isNotEmpty()) answers += DnsAnswer(name.value, type, recordClass, ttl, value)
                cursor = rdataEnd
            }
            DnsMessage(id, (flags and 0x8000) != 0, flags and 0x000f, questions, answers)
        } catch (_: IndexOutOfBoundsException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private data class DecodedName(val value: String, val nextOffset: Int)

    private fun readName(data: ByteArray, start: Int, messageEnd: Int, messageBase: Int): DecodedName? {
        if (start < 0 || start >= messageEnd) return null
        val labels = ArrayList<String>()
        val visited = HashSet<Int>()
        var cursor = start
        var nextOffset = -1
        var jumps = 0
        while (true) {
            if (cursor >= messageEnd) return null
            val size = data[cursor].toInt() and 0xff
            when {
                size == 0 -> {
                    if (nextOffset < 0) nextOffset = cursor + 1
                    break
                }
                (size and 0xc0) == 0xc0 -> {
                    if (cursor + 1 >= messageEnd || ++jumps > 16) return null
                    val pointer = messageBase + (((size and 0x3f) shl 8) or (data[cursor + 1].toInt() and 0xff))
                    if (pointer < messageBase || pointer >= messageEnd || !visited.add(pointer)) return null
                    if (nextOffset < 0) nextOffset = cursor + 2
                    cursor = pointer
                }
                size and 0xc0 != 0 || size > 63 -> return null
                else -> {
                    if (cursor + 1 + size > messageEnd) return null
                    val labelBytes = data.copyOfRange(cursor + 1, cursor + 1 + size)
                    val label = labelBytes.toString(Charsets.US_ASCII)
                    if (label.any { it.code < 0x21 || it.code > 0x7e }) return null
                    labels += label
                    if (labels.size > 127) return null
                    cursor += size + 1
                }
            }
        }
        return DecodedName(labels.joinToString(".").lowercase(), nextOffset)
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)

    private fun u32(data: ByteArray, offset: Int): Long =
        ((data[offset].toLong() and 0xff) shl 24) or
            ((data[offset + 1].toLong() and 0xff) shl 16) or
            ((data[offset + 2].toLong() and 0xff) shl 8) or
            (data[offset + 3].toLong() and 0xff)
}
