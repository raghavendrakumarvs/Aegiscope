package com.aegiscope.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.zip.ZipInputStream

/**
 * Stores the user's personal abuse.ch API key as AES-GCM ciphertext.
 * The AES key is generated inside Android Keystore and is never exported.
 */
object IocCredentialStore {
    private const val PREFS = "aegiscope_ioc_credentials"
    private const val VALUE_KEY = "abuse_ch_key_ciphertext"
    private const val KEY_ALIAS = "aegiscope_abuse_ch_key_v1"

    fun hasKey(context: Context): Boolean = !readKey(context).isNullOrBlank()

    fun saveKey(context: Context, rawKey: String) {
        val key = rawKey.trim()
        require(key.length in 16..256 && key.all { it.code in 33..126 }) {
            "The API key format is not valid."
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val encrypted = cipher.doFinal(key.toByteArray(StandardCharsets.UTF_8))
        val payload = cipher.iv + encrypted
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(VALUE_KEY, Base64.encodeToString(payload, Base64.NO_WRAP))
            .apply()
    }

    fun readKey(context: Context): String? {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(VALUE_KEY, null)
            ?: return null
        return runCatching {
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            require(payload.size > 12)
            val iv = payload.copyOfRange(0, 12)
            val encrypted = payload.copyOfRange(12, payload.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(VALUE_KEY).apply()
        runCatching {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (store.containsAlias(KEY_ALIAS)) store.deleteEntry(KEY_ALIAS)
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}

data class IocSyncSummary(
    val successfulFeeds: Int,
    val failedFeeds: Int,
    val importedIndicators: Int,
    val details: List<String>
)

/** Downloads only public threat-intelligence feeds; observed device traffic is never sent. */
object IocFeedSync {
    private const val MAX_RESPONSE_BYTES = 20 * 1024 * 1024
    private const val THREATFOX_URL = "https://threatfox-api.abuse.ch/api/v1/"
    private const val URLHAUS_EXPORT_BASE = "https://urlhaus-api.abuse.ch/v2/files/exports/"

    @Synchronized
    fun run(context: Context, apiKey: String? = null): IocSyncSummary {
        var succeeded = 0
        var failed = 0
        var imported = 0
        val details = mutableListOf<String>()
        IocDatabase(context).use { database ->
            fun execute(feedId: String, action: () -> Int) {
                try {
                    val count = action()
                    succeeded++
                    imported += count
                    details += "$feedId: $count indicators updated"
                } catch (error: Exception) {
                    failed++
                    database.recordFeedFailure(feedId, safeError(error))
                    details += "$feedId: ${safeError(error)}"
                }
            }

            val certLastSuccess = database.feedStatuses()
                .firstOrNull { it.feedId == "cert-polska" }?.lastSuccessEpochSeconds ?: 0L
            val currentTime = System.currentTimeMillis() / 1000
            if (currentTime - certLastSuccess >= TimeUnit.MINUTES.toSeconds(15)) {
                execute("cert-polska") { refreshCertPolska(database) }
            } else {
                details += "CERT Polska: 15-minute refresh interval not yet due"
            }

            execute("feodo-tracker") {
                val indicators = fetchFeodoRecommended()
                database.replaceFeed("feodo-tracker", indicators, "recommended-ip-list")
            }

            val spamhausLastAttempt = database.feedStatuses()
                .firstOrNull { it.feedId == "spamhaus-drop" }?.lastAttemptEpochSeconds ?: 0L
            val now = System.currentTimeMillis() / 1000
            if (now - spamhausLastAttempt >= TimeUnit.HOURS.toSeconds(24)) {
                execute("spamhaus-drop") {
                    val (indicators, sourceRevision) = fetchSpamhausDrop()
                    database.replaceFeed("spamhaus-drop", indicators, sourceRevision)
                }
            } else {
                details += "Spamhaus DROP: daily refresh interval not yet due"
            }

            if (!apiKey.isNullOrBlank()) {
                execute("threatfox") {
                    database.mergeFeed("threatfox", fetchThreatFox(apiKey), "get_iocs:7d")
                }
                execute("urlhaus") {
                    database.mergeFeed("urlhaus", fetchUrlhaus(apiKey), "recent.csv")
                }
            } else {
                details += "ThreatFox and URLhaus: optional personal key not configured"
            }
        }
        return IocSyncSummary(succeeded, failed, imported, details)
    }

    internal fun fetchCertPolska(): List<ThreatIndicator> {
        val bytes = request(
            URL("https://hole.cert.pl/domains/v2/domains.txt"),
            "GET",
            mapOf("Accept" to "text/plain")
        )
        val now = System.currentTimeMillis() / 1000
        val indicators = String(bytes, StandardCharsets.UTF_8).removePrefix("\uFEFF").lineSequence()
            .map { it.trim().removeSuffix(".") }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { raw ->
                val value = LocalIocMatcher.normalize(IndicatorType.DOMAIN, raw) ?: return@mapNotNull null
                ThreatIndicator(
                    type = IndicatorType.DOMAIN,
                    value = value,
                    category = "cert-pl-warning-list",
                    severity = "high",
                    source = "CERT Polska / NASK Warning List",
                    confidence = "provider-curated",
                    expiresAtEpochSeconds = now + TimeUnit.DAYS.toSeconds(180)
                )
            }
            .distinctBy { it.value }
            .toList()
        require(indicators.isNotEmpty()) { "CERT Polska returned no valid domains; previous data was retained." }
        require(indicators.size <= 500_000) { "CERT Polska response exceeds the local indicator safety limit." }
        return indicators
    }

    @Synchronized
    internal fun refreshCertPolska(database: IocDatabase): Int {
        val now = System.currentTimeMillis() / 1000
        val lastSuccess = database.feedStatuses()
            .firstOrNull { it.feedId == "cert-polska" }?.lastSuccessEpochSeconds ?: 0L
        if (now - lastSuccess < TimeUnit.MINUTES.toSeconds(15)) return 0
        val indicators = fetchCertPolska()
        return database.replaceFeed("cert-polska", indicators, "CERT Polska Warning List v2; 6-month source window")
    }

    internal fun fetchFeodoRecommended(): List<ThreatIndicator> {
        val bytes = request(
            URL("https://feodotracker.abuse.ch/downloads/ipblocklist_recommended.txt"),
            "GET",
            mapOf("Accept" to "text/plain")
        )
        val now = System.currentTimeMillis() / 1000
        val feedText = String(bytes, StandardCharsets.UTF_8)
        val publishedText = feedText.lineSequence()
            .firstOrNull { it.contains("Last updated:", ignoreCase = true) }
            ?.substringAfter("Last updated:", "")
            ?.trim()
            ?.removeSuffix("UTC")
            ?.trim()
        val publishedAt = publishedText?.let { parseUtc(it) }
            ?: throw IllegalStateException("Feodo Tracker feed is missing a valid last-updated timestamp.")
        require(publishedAt <= now + TimeUnit.HOURS.toSeconds(1) &&
            now - publishedAt <= TimeUnit.HOURS.toSeconds(48)) {
            "Feodo Tracker feed is older than 48 hours; stale indicators were not refreshed."
        }
        val indicators = feedText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { raw ->
                val type = if (raw.contains(':')) IndicatorType.IPV6 else IndicatorType.IPV4
                val value = LocalIocMatcher.normalize(type, raw) ?: return@mapNotNull null
                ThreatIndicator(
                    type = type,
                    value = value,
                    category = "botnet-command-and-control",
                    severity = "high",
                    source = "Feodo Tracker / abuse.ch",
                    confidence = "provider-recommended",
                    expiresAtEpochSeconds = publishedAt + TimeUnit.HOURS.toSeconds(48),
                    firstSeenEpochSeconds = publishedAt,
                    lastSeenEpochSeconds = publishedAt
                )
            }
            .distinctBy { it.type to it.value }
            .toList()
        require(indicators.isNotEmpty()) { "Feodo Tracker returned no valid recommended indicators; previous data was retained." }
        require(indicators.size <= 20_000) { "Feodo Tracker response exceeds the local indicator safety limit." }
        return indicators
    }

    internal fun fetchSpamhausDrop(): Pair<List<ThreatIndicator>, String> {
        val now = System.currentTimeMillis() / 1000
        val indicators = ArrayList<ThreatIndicator>()
        val sourceMetadata = ArrayList<String>()
        listOf(
            "https://www.spamhaus.org/drop/drop_v4.json" to IndicatorType.IPV4,
            "https://www.spamhaus.org/drop/drop_v6.json" to IndicatorType.IPV6
        ).forEach { (feedUrl, type) ->
            val bytes = request(URL(feedUrl), "GET", mapOf("Accept" to "application/json"))
            val text = String(bytes, StandardCharsets.UTF_8).trim()
            val objects = if (text.startsWith("[")) {
                val array = org.json.JSONArray(text)
                (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            } else {
                text.lineSequence().mapNotNull { line ->
                    val candidate = line.trim().removeSuffix(",")
                    if (!candidate.startsWith("{")) null else runCatching { JSONObject(candidate) }.getOrNull()
                }.toList()
            }
            val metadata = objects.lastOrNull()
            val copyright = metadata?.optString("copyright").orEmpty().trim()
            val sourceTimestamp = metadata?.optString("timestamp").orEmpty().trim()
            require(copyright.isNotBlank()) { "Spamhaus DROP response did not include its required attribution text." }
            sourceMetadata += listOf(type.name, "timestamp=$sourceTimestamp", "copyright=$copyright").joinToString("; ")

            objects.forEach objectLoop@{ item ->
                val raw = item.optString("cidr").trim()
                if (raw.isBlank()) return@objectLoop
                val normalized = LocalIocMatcher.normalize(type, raw) ?: return@objectLoop
                if ('/' !in normalized) return@objectLoop
                indicators += ThreatIndicator(
                    type = type,
                    value = normalized,
                    category = "high-confidence-malicious-network",
                    severity = "critical",
                    source = "Spamhaus DROP",
                    confidence = "provider-curated",
                    expiresAtEpochSeconds = now + TimeUnit.DAYS.toSeconds(2)
                )
                require(indicators.size <= 20_000) { "Spamhaus DROP response exceeds the local indicator safety limit." }
            }
        }
        require(indicators.isNotEmpty()) { "Spamhaus DROP returned no valid CIDR ranges; previous data was retained." }
        val revision = "Downloaded=$now; " + sourceMetadata.joinToString(" | ")
        return indicators.distinctBy { it.type to it.value } to revision
    }

    internal fun fetchThreatFox(apiKey: String): List<ThreatIndicator> {
        val body = """{"query":"get_iocs","days":7}"""
        val bytes = request(
            URL(THREATFOX_URL),
            "POST",
            mapOf("Auth-Key" to apiKey, "Content-Type" to "application/json", "Accept" to "application/json"),
            body.toByteArray(StandardCharsets.UTF_8)
        )
        val root = JSONObject(String(bytes, StandardCharsets.UTF_8))
        val status = root.optString("query_status")
        require(status == "ok") { "ThreatFox API returned status: ${status.ifBlank { "unknown" }}." }
        val data = root.optJSONArray("data") ?: throw IllegalStateException("ThreatFox response did not contain indicator data.")
        val now = System.currentTimeMillis() / 1000
        val indicators = ArrayList<ThreatIndicator>()
        for (index in 0 until data.length()) {
            val item = data.optJSONObject(index) ?: continue
            val type = when (item.optString("ioc_type").lowercase(Locale.ROOT)) {
                "domain" -> IndicatorType.DOMAIN
                "ipv4" -> IndicatorType.IPV4
                "ipv6" -> IndicatorType.IPV6
                else -> continue // URL, hash, file and IP:port indicators are outside exact DNS/IP matching.
            }
            val raw = item.optString("ioc")
            val normalized = LocalIocMatcher.normalize(type, raw) ?: continue
            val firstSeen = parseUtc(item.optString("first_seen")) ?: now
            val expiry = firstSeen + TimeUnit.DAYS.toSeconds(180)
            if (expiry <= now) continue
            val confidence = item.optInt("confidence_level", -1).takeIf { it >= 0 }?.toString() ?: "unknown"
            indicators += ThreatIndicator(
                type = type,
                value = normalized,
                category = item.optString("threat_type", "unknown"),
                severity = "unknown",
                source = "ThreatFox / abuse.ch",
                confidence = confidence,
                expiresAtEpochSeconds = expiry,
                firstSeenEpochSeconds = firstSeen,
                lastSeenEpochSeconds = parseUtc(item.optString("last_seen")) ?: firstSeen
            )
            require(indicators.size <= 150_000) { "ThreatFox response exceeds the local indicator safety limit." }
        }
        require(indicators.isNotEmpty()) { "ThreatFox returned no supported, valid domain or IP indicators; previous data was retained." }
        return indicators.distinctBy { it.type to it.value }
    }

    internal fun fetchUrlhaus(apiKey: String): List<ThreatIndicator> {
        val safeKey = java.net.URLEncoder.encode(apiKey, "UTF-8")
        val bytes = request(
            URL(URLHAUS_EXPORT_BASE + safeKey + "/recent.csv"),
            "GET",
            mapOf("Accept" to "text/csv")
        )
        val csvBytes = if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            ZipInputStream(bytes.inputStream()).use { zip ->
                require(zip.nextEntry != null) { "URLhaus returned an empty archive." }
                readBounded(zip)
            }
        } else bytes
        val csv = String(csvBytes, StandardCharsets.UTF_8).removePrefix("\uFEFF")
        val rows = parseCsv(csv).filter { it.isNotEmpty() && !it[0].trimStart().startsWith("#") }
        require(rows.size >= 2) { "URLhaus export contained no data rows; previous data was retained." }
        val headers = rows.first().map { it.trim().lowercase(Locale.ROOT) }
        val urlIndex = headers.indexOf("url")
        val statusIndex = headers.indexOf("url_status")
        val dateAddedIndex = headers.indexOf("dateadded")
        require(urlIndex >= 0 && statusIndex >= 0) { "URLhaus export is missing the expected URL/status columns." }
        val now = System.currentTimeMillis() / 1000
        val indicators = ArrayList<ThreatIndicator>()
        rows.drop(1).forEach { row ->
            if (row.size <= maxOf(urlIndex, statusIndex)) return@forEach
            if (!row[statusIndex].equals("online", true)) return@forEach
            val host = runCatching { URI(row[urlIndex].trim()).host }.getOrNull()?.trim('[', ']') ?: return@forEach
            val addedAt = if (dateAddedIndex >= 0 && row.size > dateAddedIndex) parseUtc(row[dateAddedIndex]) else null
            val expiry = (addedAt ?: now) + TimeUnit.DAYS.toSeconds(30)
            if (expiry <= now) return@forEach
            val type = when {
                host.contains(':') -> IndicatorType.IPV6
                host.all { it.isDigit() || it == '.' } -> IndicatorType.IPV4
                else -> IndicatorType.DOMAIN
            }
            val normalized = LocalIocMatcher.normalize(type, host) ?: return@forEach
            indicators += ThreatIndicator(
                type = type,
                value = normalized,
                category = "malware-distribution",
                severity = "high",
                source = "URLhaus / abuse.ch and Spamhaus",
                confidence = "source-reported",
                expiresAtEpochSeconds = expiry,
                firstSeenEpochSeconds = addedAt
            )
            require(indicators.size <= 150_000) { "URLhaus response exceeds the local indicator safety limit." }
        }
        require(indicators.isNotEmpty()) { "URLhaus returned no supported online domain/IP indicators; previous data was retained." }
        return indicators.distinctBy { it.type to it.value }
    }

    private fun request(
        url: URL,
        method: String,
        headers: Map<String, String>,
        body: ByteArray? = null
    ): ByteArray {
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            headers.forEach { (name, value) -> setRequestProperty(name, value) }
            setRequestProperty("User-Agent", "Aegiscope-Android/2.0")
            if (body != null) {
                doOutput = true
                outputStream.use { it.write(body) }
            }
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.use { readBounded(it) } ?: ByteArray(0)
            if (code !in 200..299) {
                // Never include response bodies or request paths in errors: URLhaus
                // requires the personal Auth-Key in the export URL path.
                throw IllegalStateException("HTTP $code from " + url.host)
            }
            return response
        } finally {
            connection.disconnect()
        }
    }

    private fun readBounded(input: java.io.InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= MAX_RESPONSE_BYTES) { "Feed response exceeds the 20 MB safety limit." }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun parseCsv(input: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        fun finishField() { row += field.toString(); field.setLength(0) }
        fun finishRow() { finishField(); rows += row; row = mutableListOf() }
        while (i < input.length) {
            val ch = input[i]
            if (quoted) {
                if (ch == '"' && i + 1 < input.length && input[i + 1] == '"') {
                    field.append('"'); i++
                } else if (ch == '"') quoted = false else field.append(ch)
            } else {
                when (ch) {
                    '"' -> if (field.isEmpty()) quoted = true else field.append(ch)
                    ',' -> finishField()
                    '\n' -> finishRow()
                    '\r' -> { finishRow(); if (i + 1 < input.length && input[i + 1] == '\n') i++ }
                    else -> field.append(ch)
                }
            }
            require(field.length <= 8192) { "URLhaus CSV field exceeds the safety limit." }
            require(rows.size <= 200_000) { "URLhaus CSV contains too many rows." }
            i++
        }
        require(!quoted) { "URLhaus CSV contains an unterminated quoted field." }
        if (field.isNotEmpty() || row.isNotEmpty()) finishRow()
        return rows
    }

    private fun parseUtc(value: String): Long? = runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = false
        }.parse(value)?.time?.div(1000)
    }.getOrNull()

    private fun safeError(error: Exception): String =
        (error.message ?: error.javaClass.simpleName).replace(Regex("(?i)(auth-key|api[_-]?key)[^ ]*"), "credential").take(400)
}

class CertPolskaRefreshWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        return try {
            IocDatabase(applicationContext).use { database ->
                IocFeedSync.refreshCertPolska(database)
            }
            Result.success()
        } catch (error: Exception) {
            runCatching {
                IocDatabase(applicationContext).use { database ->
                    database.recordFeedFailure("cert-polska", error.javaClass.simpleName)
                }
            }
            Result.retry()
        }
    }
}

class IocFeedRefreshWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        return try {
            IocFeedSync.run(applicationContext, IocCredentialStore.readKey(applicationContext))
            // Per-source failures are persisted for the UI; the next scheduled cycle retries
            // them without violating provider-specific download intervals.
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

object IocFeedRefreshScheduler {
    private const val PERIODIC_NAME = "aegiscope-ioc-feed-refresh"
    private const val MANUAL_NAME = "aegiscope-ioc-feed-refresh-manual"
    private const val PREFS = "aegiscope_ioc_settings"
    private const val KEY_INTERVAL_HOURS = "refresh_interval_hours"
    val SUPPORTED_INTERVALS_HOURS = listOf(6, 12, 24, 48)

    fun intervalHours(context: Context): Int {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_INTERVAL_HOURS, 6)
        return stored.takeIf { it in SUPPORTED_INTERVALS_HOURS } ?: 6
    }

    fun setIntervalHours(context: Context, hours: Int) {
        require(hours in SUPPORTED_INTERVALS_HOURS) { "Unsupported IOC refresh interval." }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_INTERVAL_HOURS, hours).apply()
        schedule(context)
    }

    fun schedule(context: Context) {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val request = PeriodicWorkRequestBuilder<IocFeedRefreshWorker>(
            intervalHours(context).toLong(), TimeUnit.HOURS
        ).setConstraints(constraints).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
        val certRequest = PeriodicWorkRequestBuilder<CertPolskaRefreshWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "aegiscope-cert-polska-refresh",
            ExistingPeriodicWorkPolicy.UPDATE,
            certRequest
        )
    }

    fun refreshNow(context: Context) {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val request = OneTimeWorkRequestBuilder<IocFeedRefreshWorker>()
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            MANUAL_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }
}
