package com.aegiscope.android

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class IocFeedStatus(
    val feedId: String,
    val lastAttemptEpochSeconds: Long?,
    val lastSuccessEpochSeconds: Long?,
    val revision: String?,
    val status: String,
    val error: String?
)

/**
 * On-device IOC store.
 *
 * Feed replacement is transactional: indicators are normalized and validated before
 * the old source snapshot is removed. A malformed/empty replacement therefore cannot
 * destroy the last known-good feed data.
 */
class IocDatabase(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DATABASE_NAME,
    null,
    DATABASE_VERSION
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE indicators (
                feed_id TEXT NOT NULL,
                type TEXT NOT NULL,
                value TEXT NOT NULL,
                category TEXT NOT NULL,
                severity TEXT NOT NULL,
                source TEXT NOT NULL,
                confidence TEXT NOT NULL,
                first_seen_epoch INTEGER,
                last_seen_epoch INTEGER,
                imported_at_epoch INTEGER NOT NULL,
                expires_at_epoch INTEGER,
                revoked INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (feed_id, type, value)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_indicators_lookup ON indicators(type, value, revoked)")
        db.execSQL(
            """
            CREATE TABLE feed_state (
                feed_id TEXT PRIMARY KEY,
                last_attempt_epoch INTEGER,
                last_success_epoch INTEGER,
                revision TEXT,
                status TEXT NOT NULL,
                error TEXT
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Future schema changes must use explicit, data-preserving migrations.
    }

    /**
     * Replaces one feed's complete snapshot. Any invalid indicator rejects the update
     * before the transaction begins; the previous snapshot remains available.
     */
    @Synchronized
    fun replaceFeed(
        feedId: String,
        indicators: List<ThreatIndicator>,
        revision: String?,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000
    ): Int {
        require(feedId.isNotBlank()) { "Feed identifier is required." }
        require(indicators.isNotEmpty()) { "Refusing to replace a feed with an empty indicator set." }

        val normalized = indicators.map { indicator ->
            val value = LocalIocMatcher.normalize(indicator.type, indicator.value)
                ?: throw IllegalArgumentException("Invalid ${indicator.type} indicator: ${indicator.value}")
            indicator.copy(value = value, source = indicator.source.ifBlank { feedId })
        }.distinctBy { it.type to it.value }

        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("indicators", "feed_id = ?", arrayOf(feedId))
            normalized.forEach { indicator ->
                val values = ContentValues().apply {
                    put("feed_id", feedId)
                    put("type", indicator.type.name)
                    put("value", indicator.value)
                    put("category", indicator.category)
                    put("severity", indicator.severity)
                    put("source", indicator.source)
                    put("confidence", indicator.confidence)
                    put("first_seen_epoch", indicator.firstSeenEpochSeconds ?: nowEpochSeconds)
                    put("last_seen_epoch", indicator.lastSeenEpochSeconds ?: nowEpochSeconds)
                    put("imported_at_epoch", nowEpochSeconds)
                    if (indicator.expiresAtEpochSeconds == null) putNull("expires_at_epoch")
                    else put("expires_at_epoch", indicator.expiresAtEpochSeconds)
                    put("revoked", 0)
                }
                db.insertOrThrow("indicators", null, values)
            }

            val state = ContentValues().apply {
                put("feed_id", feedId)
                put("last_attempt_epoch", nowEpochSeconds)
                put("last_success_epoch", nowEpochSeconds)
                put("revision", revision)
                put("status", "SUCCESS")
                putNull("error")
            }
            db.insertWithOnConflict("feed_state", null, state, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return normalized.size
    }

    /**
     * Incrementally merges a provider delta without deleting older, still-valid indicators.
     * ThreatFox's recent-IOC API is a rolling seven-day window, so replacing the
     * complete snapshot on every run would discard older indicators prematurely.
     */
    @Synchronized
    fun mergeFeed(
        feedId: String,
        indicators: List<ThreatIndicator>,
        revision: String?,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000
    ): Int {
        require(feedId.isNotBlank()) { "Feed identifier is required." }
        require(indicators.isNotEmpty()) { "Refusing to merge an empty indicator set." }
        val normalized = indicators.map { indicator ->
            val value = LocalIocMatcher.normalize(indicator.type, indicator.value)
                ?: throw IllegalArgumentException("Invalid ${indicator.type} indicator: ${indicator.value}")
            indicator.copy(value = value, source = indicator.source.ifBlank { feedId })
        }.distinctBy { it.type to it.value }

        val db = writableDatabase
        db.beginTransaction()
        try {
            normalized.forEach { indicator ->
                val values = ContentValues().apply {
                    put("feed_id", feedId)
                    put("type", indicator.type.name)
                    put("value", indicator.value)
                    put("category", indicator.category)
                    put("severity", indicator.severity)
                    put("source", indicator.source)
                    put("confidence", indicator.confidence)
                    put("first_seen_epoch", indicator.firstSeenEpochSeconds ?: nowEpochSeconds)
                    put("last_seen_epoch", indicator.lastSeenEpochSeconds ?: nowEpochSeconds)
                    put("imported_at_epoch", nowEpochSeconds)
                    if (indicator.expiresAtEpochSeconds == null) putNull("expires_at_epoch")
                    else put("expires_at_epoch", indicator.expiresAtEpochSeconds)
                    put("revoked", 0)
                }
                db.insertWithOnConflict("indicators", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            val state = ContentValues().apply {
                put("feed_id", feedId)
                put("last_attempt_epoch", nowEpochSeconds)
                put("last_success_epoch", nowEpochSeconds)
                put("revision", revision)
                put("status", "SUCCESS")
                putNull("error")
            }
            db.insertWithOnConflict("feed_state", null, state, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return normalized.size
    }

    @Synchronized
    fun recordFeedFailure(
        feedId: String,
        message: String,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000
    ) {
        require(feedId.isNotBlank())
        val db = writableDatabase
        val existing = db.query(
            "feed_state",
            arrayOf("last_success_epoch", "revision"),
            "feed_id = ?",
            arrayOf(feedId),
            null, null, null
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                val successIndex = cursor.getColumnIndexOrThrow("last_success_epoch")
                val revisionIndex = cursor.getColumnIndexOrThrow("revision")
                cursor.getLong(successIndex).takeUnless { cursor.isNull(successIndex) } to
                    cursor.getString(revisionIndex)
            } else null to null
        }
        val values = ContentValues().apply {
            put("feed_id", feedId)
            put("last_attempt_epoch", nowEpochSeconds)
            if (existing.first == null) putNull("last_success_epoch") else put("last_success_epoch", existing.first!!)
            put("revision", existing.second)
            put("status", "FAILED")
            put("error", message.take(500))
        }
        db.insertWithOnConflict("feed_state", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun loadActiveIndicators(nowEpochSeconds: Long = System.currentTimeMillis() / 1000): List<ThreatIndicator> {
        // Keep the local store bounded by removing indicators that have passed source expiry.
        writableDatabase.delete(
            "indicators",
            "expires_at_epoch IS NOT NULL AND expires_at_epoch <= ?",
            arrayOf(nowEpochSeconds.toString())
        )
        val result = ArrayList<ThreatIndicator>()
        readableDatabase.query(
            "indicators",
            arrayOf("type", "value", "category", "severity", "source", "confidence", "expires_at_epoch", "first_seen_epoch", "last_seen_epoch"),
            "revoked = 0 AND (expires_at_epoch IS NULL OR expires_at_epoch > ?)",
            arrayOf(nowEpochSeconds.toString()),
            null, null, "type, value"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val expiryIndex = cursor.getColumnIndexOrThrow("expires_at_epoch")
                val type = runCatching {
                    IndicatorType.valueOf(cursor.getString(cursor.getColumnIndexOrThrow("type")))
                }.getOrNull() ?: continue
                result += ThreatIndicator(
                    type = type,
                    value = cursor.getString(cursor.getColumnIndexOrThrow("value")),
                    category = cursor.getString(cursor.getColumnIndexOrThrow("category")),
                    severity = cursor.getString(cursor.getColumnIndexOrThrow("severity")),
                    source = cursor.getString(cursor.getColumnIndexOrThrow("source")),
                    confidence = cursor.getString(cursor.getColumnIndexOrThrow("confidence")),
                    expiresAtEpochSeconds = if (cursor.isNull(expiryIndex)) null else cursor.getLong(expiryIndex),
                    firstSeenEpochSeconds = cursor.getColumnIndexOrThrow("first_seen_epoch").let { if (cursor.isNull(it)) null else cursor.getLong(it) },
                    lastSeenEpochSeconds = cursor.getColumnIndexOrThrow("last_seen_epoch").let { if (cursor.isNull(it)) null else cursor.getLong(it) }
                )
            }
        }
        return result
    }

    @Synchronized
    fun indicatorCountsByFeed(nowEpochSeconds: Long = System.currentTimeMillis() / 1000): Map<String, Int> {
        val counts = linkedMapOf<String, Int>()
        readableDatabase.rawQuery(
            "SELECT feed_id, COUNT(*) FROM indicators WHERE revoked = 0 AND (expires_at_epoch IS NULL OR expires_at_epoch > ?) GROUP BY feed_id",
            arrayOf(nowEpochSeconds.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) counts[cursor.getString(0)] = cursor.getInt(1)
        }
        return counts
    }

    @Synchronized
    fun feedStatuses(): List<IocFeedStatus> {
        val result = ArrayList<IocFeedStatus>()
        readableDatabase.query(
            "feed_state",
            arrayOf("feed_id", "last_attempt_epoch", "last_success_epoch", "revision", "status", "error"),
            null, null, null, null, "feed_id"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                fun nullableLong(column: String): Long? {
                    val index = cursor.getColumnIndexOrThrow(column)
                    return if (cursor.isNull(index)) null else cursor.getLong(index)
                }
                result += IocFeedStatus(
                    feedId = cursor.getString(cursor.getColumnIndexOrThrow("feed_id")),
                    lastAttemptEpochSeconds = nullableLong("last_attempt_epoch"),
                    lastSuccessEpochSeconds = nullableLong("last_success_epoch"),
                    revision = cursor.getString(cursor.getColumnIndexOrThrow("revision")),
                    status = cursor.getString(cursor.getColumnIndexOrThrow("status")),
                    error = cursor.getString(cursor.getColumnIndexOrThrow("error"))
                )
            }
        }
        return result
    }

    @Synchronized
    fun revokeIndicator(feedId: String, type: IndicatorType, value: String): Boolean {
        val normalized = LocalIocMatcher.normalize(type, value) ?: return false
        val values = ContentValues().apply { put("revoked", 1) }
        return writableDatabase.update(
            "indicators",
            values,
            "feed_id = ? AND type = ? AND value = ?",
            arrayOf(feedId, type.name, normalized)
        ) > 0
    }

    companion object {
        private const val DATABASE_NAME = "aegiscope_ioc.db"
        private const val DATABASE_VERSION = 1
    }
}
