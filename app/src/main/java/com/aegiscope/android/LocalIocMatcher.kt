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
    private val domains = HashMap<String, ThreatIndicator>()
    private val ips = HashMap<String, ThreatIndicator>()

    init {
        indicators.forEach { indicator ->
            val normalized = normalize(indicator.type, indicator.value) ?: return@forEach
            if (indicator.type == IndicatorType.DOMAIN) domains[normalized] = indicator
            else ips[normalized] = indicator
        }
    }

    fun matchDomain(domain: String, nowEpochSeconds: Long = System.currentTimeMillis() / 1000): IndicatorMatch? {
        val normalized = normalize(IndicatorType.DOMAIN, domain) ?: return null
        val indicator = domains[normalized] ?: return null
        if (indicator.expiresAtEpochSeconds?.let { it <= nowEpochSeconds } == true) return null
        return IndicatorMatch(indicator, normalized)
    }

    fun matchIp(address: String, nowEpochSeconds: Long = System.currentTimeMillis() / 1000): IndicatorMatch? {
        val type = when {
            address.contains(':') -> IndicatorType.IPV6
            address.all { it.isDigit() || it == '.' } -> IndicatorType.IPV4
            else -> return null
        }
        val normalized = normalize(type, address) ?: return null
        val indicator = ips[normalized] ?: return null
        if (indicator.expiresAtEpochSeconds?.let { it <= nowEpochSeconds } == true) return null
        return IndicatorMatch(indicator, normalized)
    }

    companion object {
        fun normalize(type: IndicatorType, raw: String): String? {
            val value = raw.trim()
            if (value.isEmpty()) return null
            return when (type) {
                IndicatorType.DOMAIN -> normalizeDomain(value)
                IndicatorType.IPV4 -> normalizeIpv4(value)
                IndicatorType.IPV6 -> normalizeIpv6(value)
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

        private fun normalizeIpv4(raw: String): String? {
            val parts = raw.split('.')
            if (parts.size != 4) return null
            val octets = parts.map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
            return octets.joinToString(".")
        }

        private fun normalizeIpv6(raw: String): String? {
            if (raw.any { !(it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':') }) return null
            if (raw.count { it == ':' } < 2) return null
            return try {
                InetAddress.getByName(raw).takeIf { it.address.size == 16 }?.hostAddress?.lowercase()
            } catch (_: Exception) {
                null
            }
        }
    }
}
