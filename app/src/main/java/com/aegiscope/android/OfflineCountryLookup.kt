package com.aegiscope.android

import android.content.Context
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.Locale
import java.util.zip.GZIPInputStream

data class DestinationCountry(val code: String, val name: String)

/**
 * Offline IPv4 range lookup. Input rows are numeric inclusive ranges:
 * start,end,ISO-3166-1-alpha-2. The database is loaded once before flow callbacks.
 * No DNS, socket, HTTP, or Android location APIs are used here.
 */
class OfflineCountryLookup private constructor(
    private val starts: LongArray,
    private val ends: LongArray,
    private val countryIndexes: ShortArray,
    private val countryCodes: Array<String>
) {
    fun lookup(ipAddress: String): DestinationCountry? {
        val value = parseIpv4(ipAddress) ?: return null
        if (!isPublicIpv4(value)) return null
        var low = 0
        var high = starts.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            when {
                value < starts[mid] -> high = mid - 1
                value > ends[mid] -> low = mid + 1
                else -> {
                    val code = countryCodes[countryIndexes[mid].toInt()]
                    val name = Locale("", code).getDisplayCountry(Locale.ENGLISH).ifBlank { code }
                    return DestinationCountry(code, name)
                }
            }
        }
        return null
    }

    companion object {
        private const val ASSET_NAME = "server-country-ipv4-num.csv.gz"

        fun fromAssets(context: Context): OfflineCountryLookup {
            return runCatching {
                context.assets.open(ASSET_NAME).use { input ->
                    GZIPInputStream(input).use(::fromCsv)
                }
            }.getOrElse { empty() }
        }

        internal fun fromCsv(input: InputStream): OfflineCountryLookup {
            var starts = LongArray(16_384)
            var ends = LongArray(16_384)
            var indexes = ShortArray(16_384)
            var size = 0
            val codes = ArrayList<String>()
            val codeIndexes = HashMap<String, Short>()
            BufferedReader(InputStreamReader(input, Charsets.UTF_8), 64 * 1024).use { reader ->
                reader.forEachLine { line ->
                    val fields = line.trim().split(',')
                    if (fields.size < 3) return@forEachLine
                    val start = fields[0].trim().toLongOrNull() ?: return@forEachLine
                    val end = fields[1].trim().toLongOrNull() ?: return@forEachLine
                    val code = fields[2].trim().uppercase(Locale.ROOT)
                    if (start < 0L || end < start || end > 4_294_967_295L ||
                        code.length != 2 || !code.all { it in 'A'..'Z' }
                    ) return@forEachLine
                    val index = codeIndexes[code] ?: run {
                        if (codes.size >= Short.MAX_VALUE.toInt()) return@forEachLine
                        val next = codes.size.toShort()
                        codes.add(code)
                        codeIndexes[code] = next
                        next
                    }
                    if (size == starts.size) {
                        starts = starts.copyOf(starts.size * 2)
                        ends = ends.copyOf(ends.size * 2)
                        indexes = indexes.copyOf(indexes.size * 2)
                    }
                    starts[size] = start
                    ends[size] = end
                    indexes[size] = index
                    size++
                }
            }
            return OfflineCountryLookup(
                starts.copyOf(size), ends.copyOf(size), indexes.copyOf(size), codes.toTypedArray()
            )
        }

        fun empty() = OfflineCountryLookup(LongArray(0), LongArray(0), ShortArray(0), emptyArray())

        /** Strict dotted-quad parser; never resolves hostnames or accepts IPv6. */
        internal fun parseIpv4(value: String): Long? {
            val parts = value.split('.')
            if (parts.size != 4) return null
            var result = 0L
            for (part in parts) {
                if (part.isEmpty() || part.length > 3 || part.any { !it.isDigit() }) return null
                val octet = part.toIntOrNull() ?: return null
                if (octet !in 0..255) return null
                result = (result shl 8) or octet.toLong()
            }
            return result
        }

        /** Suppress private, shared, loopback, link-local, documentation and multicast ranges. */
        internal fun isPublicIpv4(ip: Long): Boolean {
            val a = ((ip ushr 24) and 0xff).toInt()
            val b = ((ip ushr 16) and 0xff).toInt()
            val c = ((ip ushr 8) and 0xff).toInt()
            return when {
                a == 0 || a == 10 || a == 127 || a >= 224 -> false
                a == 100 && b in 64..127 -> false
                a == 169 && b == 254 -> false
                a == 172 && b in 16..31 -> false
                a == 192 && b == 168 -> false
                a == 192 && b == 0 && c == 0 -> false
                a == 192 && b == 0 && c == 2 -> false
                a == 198 && b in 18..19 -> false
                a == 198 && b == 51 && c == 100 -> false
                a == 203 && b == 0 && c == 113 -> false
                else -> true
            }
        }
    }
}
