package com.aegiscope.android

import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Process
import java.util.Locale

data class AppNetworkUsage(val wifiBytes: Long?, val mobileBytes: Long?)

object AppDataUsageReader {
    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return try {
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            ) == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    fun read(context: Context, packageName: String, start: Long, end: Long): AppNetworkUsage? {
        if (!hasUsageAccess(context)) return null
        val appInfo = try {
            context.packageManager.getApplicationInfo(packageName, 0)
        } catch (_: Exception) {
            return null
        }
        val manager = context.getSystemService(Context.NETWORK_STATS_SERVICE) as? NetworkStatsManager
            ?: return null
        val wifi = queryBytes(manager, ConnectivityManager.TYPE_WIFI, appInfo.uid, start, end)
        val mobile = queryBytes(manager, ConnectivityManager.TYPE_MOBILE, appInfo.uid, start, end)
        return if (wifi == null && mobile == null) null else AppNetworkUsage(wifi, mobile)
    }

    private fun queryBytes(manager: NetworkStatsManager, type: Int, uid: Int, start: Long, end: Long): Long? {
        var stats: NetworkStats? = null
        return try {
            stats = manager.queryDetailsForUid(type, null, start, end, uid)
            val bucket = NetworkStats.Bucket()
            var total = 0L
            while (stats.hasNextBucket()) {
                if (stats.getNextBucket(bucket)) total += bucket.rxBytes + bucket.txBytes
            }
            total
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        } finally {
            try { stats?.close() } catch (_: Exception) {}
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        do {
            value /= 1024.0
            unit++
        } while (value >= 1024.0 && unit < units.lastIndex)
        return String.format(Locale.getDefault(), "%.2f %s", value, units[unit])
    }
}
