package com.aegiscope.android

import java.net.IDN
import java.net.InetAddress

enum class IndicatorType { DOMAIN, IPV4, IPV6 }

data class ThreatIndicator(
    val type: IndicatorType,
    val value: String,
    val category: String = "unknown",
    val severity: String = "medium",
    val source: String = "local-import",
    val confidence: String = "unknown",
    val expiresAtEpochSeconds: Long? = null,
    val firstSeenEpochSeconds: Long? = null,
    val lastSeenEpochSeconds: Long? = null
)

data class IndicatorMatch(
    val indicator: ThreatIndicator,
    val observedValue: String
)

/**
 * In-memory exact-match IOC index. Persistence/feed ingestion is deliberately
 * separate; matching never performs network lookups or sends telemetry.
 */
class LocalIocMatcher(indicators: Iterable<ThreatIndicator>) {
    // Keep every feed's copy of a value. One expired source must not hide
    // another still-valid source for the same normalized indicator.
    private val domains = HashMap<String, MutableList<ThreatIndicator>>()
    private val certPolskaDomains = HashMap<String, MutableList<ThreatIndicator>>()
    private val ips = HashMap<String, MutableList<ThreatIndicator>>()
    private val ipv4Ranges = ArrayList<Pair<ByteArray, Pair<Int, ThreatIndicator>>>()
    private val ipv6Ranges = ArrayList<Pair<ByteArray, Pair<Int, ThreatIndicator>>>()

    init {
        indicators.forEach { indicator ->
            val normalized = normalize(indicator.type, indicator.value) ?: return@forEach
            when (indicator.type) {
                IndicatorType.DOMAIN -> {
                    domains.getOrPut(normalized) { mutableListOf() }.add(indicator)
                    if (indicator.category == "cert-pl-warning-list") {
                        certPolskaDomains.getOrPut(normalized) { mutableListOf() }.add(indicator)
                    }
                }
                IndicatorType.IPV4, IndicatorType.IPV6 -> {
                    if ('/' in normalized) {
                        val address = normalized.substringBefore('/')
                        val prefix = normalized.substringAfter('/').toInt()
                        val bytes = runCatching { InetAddress.getByName(address).address }.getOrNull() ?: return@forEach
                        val target = if (bytes.size == 4) ipv4Ranges else ipv6Ranges
                        target += bytes to (prefix to indicator)
                    } else ips.getOrPut(normalized) { mutableListOf() }.add(indicator)
                }
            }
        }
    }

    fun matchDomain(domain: String, nowEpochSeconds: Long = System.currentTimeMillis() / 1000): IndicatorMatch? {
        val normalized = normalize(IndicatorType.DOMAIN, domain) ?: return null
        val indicator = domains[normalized]?.firstOrNull { isActive(it, nowEpochSeconds) } ?: run {
            val labels = normalized.split('.')
            (1 until labels.size).asSequence()
                .map { labels.drop(it).joinToString(".") }
                .flatMap { certPolskaDomains[it].orEmpty().asSequence() }
                .firstOrNull { isActive(it, nowEpochSeconds) }
        } ?: return null
        return IndicatorMatch(indicator, normalized)
    }

    fun matchIp(address: String, nowEpochSeconds: Long = System.currentTimeMillis() / 1000): IndicatorMatch? {
        val type = when {
            address.contains(':') -> IndicatorType.IPV6
            address.all { it.isDigit() || it == '.' } -> IndicatorType.IPV4
            else -> return null
        }
        val normalized = normalize(type, address) ?: return null
        val indicator = ips[normalized]?.firstOrNull { isActive(it, nowEpochSeconds) } ?: run {
            val bytes = runCatching { InetAddress.getByName(normalized).address }.getOrNull() ?: return null
            val ranges = if (bytes.size == 4) ipv4Ranges else ipv6Ranges
            ranges.asSequence()
                .filter { (network, rule) -> prefixMatches(bytes, network, rule.first) }
                .map { it.second.second }
                .firstOrNull { isActive(it, nowEpochSeconds) }
        } ?: return null
        return IndicatorMatch(indicator, normalized)
    }

    private fun isActive(indicator: ThreatIndicator, nowEpochSeconds: Long): Boolean =
        indicator.expiresAtEpochSeconds?.let { it > nowEpochSeconds } ?: true

    companion object {
        fun normalize(type: IndicatorType, raw: String): String? {
            val value = raw.trim()
            if (value.isEmpty()) return null
            return when (type) {
                IndicatorType.DOMAIN -> normalizeDomain(value)
                IndicatorType.IPV4 -> normalizeIpOrCidr(value, false)
                IndicatorType.IPV6 -> normalizeIpOrCidr(value, true)
            }
        }

        private fun normalizeDomain(raw: String): String? {
            val candidate = raw.removeSuffix(".")
            if (candidate.isEmpty() || candidate.length > 253 || candidate.contains('*') ||
                candidate.contains('/') || candidate.contains(':')) return null
            return try {
                val ascii = IDN.toASCII(candidate, IDN.USE_STD3_ASCII_RULES).lowercase()
                if (ascii.split('.').any { it.isEmpty() || it.length > 63 }) null else ascii
            } catch (_: IllegalArgumentException) {
                null
            }
        }

        private fun normalizeIpOrCidr(raw: String, ipv6: Boolean): String? {
            val address = raw.substringBefore('/')
            val prefixText = raw.substringAfter('/', missingDelimiterValue = "")
            val hasPrefix = '/' in raw
            val bytes = parseIpBytes(address, ipv6) ?: return null
            if (!hasPrefix) return InetAddress.getByAddress(bytes).hostAddress.lowercase()
            val maxPrefix = if (ipv6) 128 else 32
            val prefix = prefixText.toIntOrNull()?.takeIf { it in 0..maxPrefix } ?: return null
            val masked = bytes.copyOf()
            for (i in masked.indices) {
                val bits = (prefix - i * 8).coerceIn(0, 8)
                val mask = if (bits == 0) 0 else (0xff shl (8 - bits)) and 0xff
                masked[i] = (masked[i].toInt() and mask).toByte()
            }
            return InetAddress.getByAddress(masked).hostAddress.lowercase() + "/" + prefix
        }

        private fun parseIpBytes(raw: String, ipv6: Boolean): ByteArray? {
            if (raw.isBlank()) return null
            if (ipv6) {
                if (raw.any { !(it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':') } ||
                    raw.count { it == ':' } < 2) return null
            } else if (raw.any { !(it.isDigit() || it == '.') }) return null
            return try {
                InetAddress.getByName(raw).address.takeIf { it.size == (if (ipv6) 16 else 4) }
            } catch (_: Exception) { null }
        }

        private fun prefixMatches(address: ByteArray, network: ByteArray, prefix: Int): Boolean {
            if (address.size != network.size) return false
            val fullBytes = prefix / 8
            val remainingBits = prefix % 8
            for (i in 0 until fullBytes) if (address[i] != network[i]) return false
            if (remainingBits == 0) return true
            val mask = (0xff shl (8 - remainingBits)) and 0xff
            return (address[fullBytes].toInt() and mask) == (network[fullBytes].toInt() and mask)
        }
    }
}
