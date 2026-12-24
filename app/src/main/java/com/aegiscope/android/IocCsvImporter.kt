package com.aegiscope.android

/**
 * Strict CSV importer for user-supplied IOC feeds.
 * Required columns: type,value
 * Optional columns: category,severity,confidence,source,expires_at_epoch
 * Supported types: domain, ipv4, ipv6, ip (inferred).
 * Wildcards, CIDRs and URL paths are intentionally rejected.
 */
object IocCsvImporter {
    private const val MAX_ROWS = 100_000
    private const val MAX_FIELD_LENGTH = 2048

    data class Result(val indicators: List<ThreatIndicator>, val rejectedRows: Int = 0)

    fun parse(csv: String, defaultSource: String = "csv-import"): Result {
        require(csv.isNotBlank()) { "CSV file is empty." }
        val rows = parseRows(csv)
        require(rows.isNotEmpty()) { "CSV file has no header." }

        val headers = rows.first().mapIndexed { index, header ->
            (if (index == 0) header.removePrefix("\uFEFF") else header).trim().lowercase()
        }
        require(headers.distinct().size == headers.size) { "CSV header contains duplicate columns." }
        val typeIndex = headers.indexOf("type")
        val valueIndex = headers.indexOf("value")
        require(typeIndex >= 0 && valueIndex >= 0) { "CSV must contain type and value columns." }

        val optional = listOf("category", "severity", "confidence", "source", "expires_at_epoch")
            .associateWith { headers.indexOf(it) }

        val indicators = ArrayList<ThreatIndicator>()
        rows.drop(1).forEachIndexed { index, row ->
            val rowNumber = index + 2
            if (row.all { it.isBlank() }) return@forEachIndexed
            require(row.size == headers.size) { "CSV row ${rowNumber} has ${row.size} fields; expected ${headers.size}." }

            val rawType = row[typeIndex].trim().lowercase()
            val rawValue = row[valueIndex].trim()
            val type = when (rawType) {
                "domain" -> IndicatorType.DOMAIN
                "ipv4" -> IndicatorType.IPV4
                "ipv6" -> IndicatorType.IPV6
                "ip" -> if (rawValue.contains(':')) IndicatorType.IPV6 else IndicatorType.IPV4
                else -> throw IllegalArgumentException("CSV row ${rowNumber} has unsupported type '${rawType}'.")
            }
            val normalized = LocalIocMatcher.normalize(type, rawValue)
                ?: throw IllegalArgumentException("CSV row ${rowNumber} contains an invalid ${rawType} indicator.")

            fun field(name: String, fallback: String): String {
                val idx = optional[name] ?: -1
                if (idx < 0) return fallback
                return row[idx].trim().ifBlank { fallback }
            }

            val expiryText = field("expires_at_epoch", "")
            val expiry = if (expiryText.isBlank()) null else expiryText.toLongOrNull()
                ?: throw IllegalArgumentException("CSV row ${rowNumber} has an invalid expires_at_epoch value.")
            val category = field("category", "unknown")
            val severity = field("severity", "medium")
            val confidence = field("confidence", "unknown")
            val source = field("source", defaultSource)
            listOf(category, severity, confidence, source).forEach {
                require(it.length <= MAX_FIELD_LENGTH) { "CSV row ${rowNumber} contains a field that is too long." }
            }

            indicators += ThreatIndicator(
                type = type,
                value = normalized,
                category = category,
                severity = severity,
                source = source,
                confidence = confidence,
                expiresAtEpochSeconds = expiry
            )
            require(indicators.size <= MAX_ROWS) { "CSV exceeds the ${MAX_ROWS} indicator limit." }
        }
        require(indicators.isNotEmpty()) { "CSV contains no valid indicators." }
        return Result(indicators.distinctBy { it.type to it.value })
    }

    private fun parseRows(input: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var quoteClosed = false
        var i = 0

        fun finishField() {
            require(field.length <= MAX_FIELD_LENGTH) { "CSV field exceeds ${MAX_FIELD_LENGTH} characters." }
            row += field.toString()
            field.setLength(0)
            quoteClosed = false
        }
        fun finishRow() {
            finishField()
            rows += row
            row = ArrayList()
            require(rows.size <= MAX_ROWS + 1) { "CSV exceeds the ${MAX_ROWS} indicator limit." }
        }

        while (i < input.length) {
            val ch = input[i]
            if (quoted) {
                when {
                    ch == '"' && i + 1 < input.length && input[i + 1] == '"' -> {
                        field.append('"'); i++
                    }
                    ch == '"' -> { quoted = false; quoteClosed = true }
                    else -> field.append(ch)
                }
            } else {
                when {
                    quoteClosed && ch != ',' && ch != '\n' && ch != '\r' && !ch.isWhitespace() ->
                        throw IllegalArgumentException("Unexpected character after a quoted CSV field.")
                    ch == '"' && field.isEmpty() && !quoteClosed -> quoted = true
                    ch == ',' -> finishField()
                    ch == '\n' -> finishRow()
                    ch == '\r' -> {
                        finishRow()
                        if (i + 1 < input.length && input[i + 1] == '\n') i++
                    }
                    else -> if (!quoteClosed) field.append(ch)
                }
            }
            i++
        }
        require(!quoted) { "CSV contains an unterminated quoted field." }
        if (field.isNotEmpty() || row.isNotEmpty() || quoteClosed) finishRow()
        return rows
    }
}
