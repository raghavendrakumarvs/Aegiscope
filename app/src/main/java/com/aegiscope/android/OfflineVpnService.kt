package com.aegiscope.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.util.concurrent.atomic.AtomicBoolean

class OfflineVpnService : VpnService() {
    companion object {
        const val ACTION_START = "com.aegiscope.android.action.START_FIREWALL"
        const val ACTION_STOP = "com.aegiscope.android.action.STOP_FIREWALL"
        const val EXTRA_BLOCKED_PACKAGES = "blocked_packages"
        const val EXTRA_EMERGENCY_MODE = "emergency_mode"
        const val PREFS = "aegiscope_firewall"
        const val KEY_ACTIVE = "active"
        const val KEY_ACTIVE_PACKAGES = "active_packages"
        const val KEY_EMERGENCY = "emergency_mode"
        const val KEY_ERROR = "last_error"
        private const val CHANNEL_ID = "aegiscope_firewall"
        private const val NOTIFICATION_ID = 4101
    }

    private var vpnInterface: ParcelFileDescriptor? = null
    private var packetThread: Thread? = null
    private val running = AtomicBoolean(false)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val packages = intent.getStringArrayListExtra(EXTRA_BLOCKED_PACKAGES).orEmpty()
                val emergency = intent.getBooleanExtra(EXTRA_EMERGENCY_MODE, false)
                startFirewall(packages, emergency)
            }
            ACTION_STOP -> {
                stopFirewall()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun startFirewall(requestedPackages: List<String>, emergency: Boolean) {
        stopFirewall()
        if (!emergency && requestedPackages.isEmpty()) {
            saveState(false, emptySet(), "Select at least one application to block.")
            stopSelf()
            return
        }

        try {
            startAsForeground()
            val builder = Builder()
                .setSession("Aegiscope local firewall")
                .setMtu(1500)
                .addAddress("10.111.0.1", 32)
                .addRoute("0.0.0.0", 0)
                .addAddress("fd00:111:111::1", 128)
                .addRoute("::", 0)

            val accepted = linkedSetOf<String>()
            if (!emergency) {
                requestedPackages.distinct().forEach { packageName ->
                    try {
                        builder.addAllowedApplication(packageName)
                        accepted.add(packageName)
                    } catch (_: Exception) {
                        // Package may have been removed or may not be eligible for this VPN.
                    }
                }
                if (accepted.isEmpty()) {
                    throw IllegalStateException("Android did not accept any selected applications.")
                }
            }

            vpnInterface = builder.establish()
                ?: throw IllegalStateException("Android did not establish the local VPN interface.")

            running.set(true)
            startPacketDropLoop(vpnInterface!!)
            saveState(true, accepted, "", emergency)
            updateNotification(if (emergency) "EMERGENCY MODE: blocking all application network traffic" else "Blocking network access for ${accepted.size} selected app(s)")
        } catch (error: Exception) {
            stopFirewall()
            saveState(false, emptySet(), error.message ?: "Unable to start the local firewall.")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startAsForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Aegiscope firewall",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows when Aegiscope is enforcing selected application network blocks."
                }
            )
        }

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = buildNotification("Starting local firewall", openApp)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(message: String, pendingIntent: PendingIntent): Notification {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_aegiscope)
                .setContentTitle("Aegiscope firewall")
                .setContentText(message)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("Aegiscope firewall")
                .setContentText(message)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .build()
        }
    }

    private fun updateNotification(message: String) {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(message, pendingIntent))
    }

    private fun startPacketDropLoop(descriptor: ParcelFileDescriptor) {
        packetThread = Thread({
            val buffer = ByteArray(32 * 1024)
            try {
                FileInputStream(descriptor.fileDescriptor).use { input ->
                    while (running.get()) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        // Intentionally discard every packet read from the TUN interface.
                        // No packet is forwarded, proxied, inspected, or uploaded.
                    }
                }
            } catch (_: Exception) {
                // Closing the descriptor during stop normally interrupts this blocking read.
            }
        }, "Aegiscope-PacketDrop").apply {
            isDaemon = true
            start()
        }
    }

    private fun saveState(active: Boolean, packages: Set<String>, error: String, emergency: Boolean = false) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_ACTIVE, active)
            .putStringSet(KEY_ACTIVE_PACKAGES, packages)
            .putBoolean(KEY_EMERGENCY, active && emergency)
            .putString(KEY_ERROR, error)
            .apply()
    }

    private fun stopFirewall() {
        running.set(false)
        try {
            vpnInterface?.close()
        } catch (_: Exception) {
        }
        vpnInterface = null
        packetThread = null
        saveState(false, emptySet(), "", false)
    }

    override fun onRevoke() {
        stopFirewall()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopFirewall()
        super.onDestroy()
    }
}
