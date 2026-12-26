package com.aegiscope.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.celzero.firestack.intra.Intra
import com.celzero.firestack.intra.Tunnel
import com.celzero.firestack.settings.Settings
import java.io.FileInputStream
import java.util.concurrent.atomic.AtomicBoolean

class OfflineVpnService : VpnService() {
    companion object {
        const val ACTION_START = "com.aegiscope.android.action.START_FIREWALL"
        const val ACTION_START_MONITOR = "com.aegiscope.android.action.START_MONITOR"
        const val ACTION_STOP = "com.aegiscope.android.action.STOP_FIREWALL"
        const val EXTRA_BLOCKED_PACKAGES = "blocked_packages"
        const val EXTRA_MONITORED_PACKAGES = "monitored_packages"
        const val EXTRA_EMERGENCY_MODE = "emergency_mode"
        const val PREFS = "aegiscope_firewall"
        const val KEY_ACTIVE = "active"
        const val KEY_ACTIVE_PACKAGES = "active_packages"
        const val KEY_EMERGENCY = "emergency_mode"
        const val KEY_MODE = "mode"
        const val KEY_ERROR = "last_error"
        private const val CHANNEL_ID = "aegiscope_firewall"
        private const val NOTIFICATION_ID = 4101
        private const val FIRESTACK_STOP_TIMEOUT_MS = 10_000L
        private const val IPV4_TUN_ADDRESS = "10.111.222.1"
        private const val IPV4_TUN_DNS = "10.111.222.3"
        private const val IPV6_TUN_ADDRESS = "fd66:f83a:c650::1"
        private const val IPV6_TUN_DNS = "fd66:f83a:c650::3"
    }

    private var vpnInterface: ParcelFileDescriptor? = null
    private var packetThread: Thread? = null
    private var firestackTunnel: Tunnel? = null
    private var firestackBridge: AegiscopeFirestackBridge? = null
    private val running = AtomicBoolean(false)
    private val monitorStopping = AtomicBoolean(true)
    private val networkRefreshHandler = Handler(Looper.getMainLooper())
    private val networkCallbackLock = Any()
    @Volatile private var monitorNetworkCallback: ConnectivityManager.NetworkCallback? = null
    private var networkRefreshRunnable: Runnable? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val packages = intent.getStringArrayListExtra(EXTRA_BLOCKED_PACKAGES).orEmpty()
                val emergency = intent.getBooleanExtra(EXTRA_EMERGENCY_MODE, false)
                startFirewall(packages, emergency)
            }
            ACTION_START_MONITOR -> {
                MonitorDiagnostics.record(this, "service_action=monitor_start_received")
                val packages = intent.getStringArrayListExtra(EXTRA_MONITORED_PACKAGES).orEmpty()
                startMonitor(packages)
            }
            ACTION_STOP -> {
                MonitorDiagnostics.record(this, "service_action=stop_received")
                // Firestack may need several seconds to cancel its context and tear
                // down the lower-level netstack. Never block the service main thread.
                Thread({
                    val stopped = stopFirewall()
                    Handler(Looper.getMainLooper()).post {
                        if (stopped) {
                            MonitorDiagnostics.record(this, "service_stop_finalize=begin startId=$startId")
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            val stopAccepted = stopSelfResult(startId)
                            MonitorDiagnostics.record(
                                this,
                                "service_stop_finalize=stopSelfResult_$stopAccepted startId=$startId"
                            )
                            if (!stopAccepted) {
                                updateNotification("A newer VPN command arrived during Stop. Open Aegiscope and retry.")
                            }
                        } else {
                            updateNotification("STOP INCOMPLETE — VPN resources are still being released. Open Aegiscope and retry.")
                        }
                    }
                }, "Aegiscope-VpnStop").apply {
                    isDaemon = true
                    start()
                }
            }
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun startFirewall(requestedPackages: List<String>, emergency: Boolean) {
        if (!stopFirewall()) {
            updateNotification("Cannot start: the previous VPN session has not been released. Stop it and retry.")
            return
        }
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
            if (emergency) {
                // The confirmation dialog promises Aegiscope remains available. Use
                // Android's disallowed-app list so the app can stop protection and
                // perform user-requested IOC updates while every other app is blocked.
                builder.addDisallowedApplication(this.packageName)
            } else {
                requestedPackages.distinct().filter { it != this.packageName }.forEach { packageName ->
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
            saveState(true, accepted, "", emergency, "FIREWALL")
            updateNotification(if (emergency) "EMERGENCY MODE: blocking all application network traffic" else "Blocking network access for ${accepted.size} selected app(s)")
        } catch (error: Exception) {
            if (stopFirewall()) {
                saveState(false, emptySet(), error.message ?: "Unable to start the local firewall.")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            } else {
                updateNotification("Firewall start failed and VPN cleanup is incomplete. Open Aegiscope and retry Stop.")
            }
        }
    }

    /**
     * Starts a separate passive-monitor mode using Firestack's userspace TCP/UDP stack.
     * Only selected packages are routed into this VPN. Unlike firewall mode, packets are
     * forwarded to the underlying network after the bridge records metadata.
     */
    private fun startMonitor(requestedPackages: List<String>) {
        if (!stopFirewall()) {
            updateNotification("Cannot start: the previous VPN session has not been released. Stop it and retry.")
            return
        }
        if (requestedPackages.isEmpty()) {
            saveState(false, emptySet(), "Select at least one application to monitor.")
            stopSelf()
            return
        }

        var duplicatedTun: ParcelFileDescriptor? = null
        try {
            startAsForeground()
            MonitorDiagnostics.record(this, "monitor_start=requested")
            val builder = Builder()
                .setSession("Aegiscope network monitor")
                .setMtu(1500)
                .addAddress(IPV4_TUN_ADDRESS, 24)
                .addRoute("0.0.0.0", 0)
                // Monitor is IPv4-only until upstream IPv6 forwarding works. With no IPv6
                // address, route or DNS server, Android blocks IPv6 for the selected apps
                // (it does not bypass the VPN), so they fall back to IPv4.
                .addDnsServer(IPV4_TUN_DNS)

            val accepted = linkedSetOf<String>()
            requestedPackages.distinct().filter { it != this.packageName }.forEach { packageName ->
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

            val iocDatabase = IocDatabase(this)
            val activeIndicators = try {
                iocDatabase.loadActiveIndicators()
            } finally {
                iocDatabase.close()
            }
            var bridgeForErrorCheck: AegiscopeFirestackBridge? = null
            val bridge = AegiscopeFirestackBridge(
                this, accepted, LocalIocMatcher(activeIndicators)
            ) { message ->
                Handler(Looper.getMainLooper()).postDelayed({
                    val current = getSharedPreferences(PREFS, MODE_PRIVATE)
                    if (firestackBridge !== bridgeForErrorCheck) return@postDelayed
                    if (current.getString(KEY_MODE, "OFF") != "MONITOR" ||
                        !current.getBoolean(KEY_ACTIVE, false)) return@postDelayed
                    MonitorDiagnostics.record(this, "monitor_forwarding_failed")
                    val stopped = stopFirewall()
                    if (stopped) {
                        saveState(false, emptySet(), "Monitoring was stopped to restore normal connectivity: $message")
                        updateNotification("Monitor stopped because forwarding failed. Open Aegiscope for diagnostics.")
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        saveState(true, accepted, "Forwarding failed and VPN cleanup is incomplete: $message", false, "MONITOR")
                        updateNotification("Monitor forwarding failed and VPN cleanup is incomplete. Retry Stop in Aegiscope.")
                    }
                }, 500)
            }
            bridgeForErrorCheck = bridge
            firestackBridge = bridge
            val upstream = bridge.underlyingNetwork()
                ?: throw IllegalStateException("No active Wi-Fi or mobile-data internet network is available.")
            MonitorDiagnostics.record(this, "monitor_underlying_network=selected")
            vpnInterface = builder.establish()
                ?: throw IllegalStateException("Android did not establish the monitoring VPN interface.")
            // Set the service's underlying networks after establishment. This updates
            // Android's live VPN NetworkAgent rather than relying only on builder state.
            if (!setUnderlyingNetworks(arrayOf(upstream))) {
                throw IllegalStateException("Android rejected the selected underlying network.")
            }
            MonitorDiagnostics.record(this, "monitor_underlying_network=applied")

            MonitorDiagnostics.record(this, "monitor_tun=established")
            duplicatedTun = ParcelFileDescriptor.dup(vpnInterface!!.fileDescriptor)
            // Route DNS requests sent to the VPN's fake resolver addresses into Firestack.
            // Without DNSModeIP, those packets can bypass the DNS callback path.
            Settings.setTunMode(Settings.DNSModeIP, Settings.BlockModeNone, Settings.PtModeNone)

            // Decide DNS policy before Firestack can receive the first query. When
            // Android Private DNS is active, the bridge must select the OS resolver.
            val privateDnsActive = bridge.isUnderlyingPrivateDnsActive()
            bridge.setPrivateDnsActive(privateDnsActive)

            // Use Connect with explicit, valid tunnel parameters. A positive link MTU avoids
            // Connect's implicit/default link-MTU path; include ports on both fake DNS endpoints.
            val tunnel = Intra.connect(
                duplicatedTun!!.fd.toLong(),
                1500L,  // link MTU
                1500L,  // TUN MTU
                "$IPV4_TUN_ADDRESS/24,$IPV6_TUN_ADDRESS/120",
                "$IPV4_TUN_DNS:53,[$IPV6_TUN_DNS]:53",
                null,   // use Firestack's built-in default DNS resolver configuration
                bridge
            )
            firestackTunnel = tunnel
            if (!tunnel.isConnected) {
                throw IllegalStateException("Firestack did not establish the forwarding tunnel.")
            }
            if (privateDnsActive) {
                // Remove any plaintext DNS53 System transport and let Firestack's
                // Goos resolver use Android's OS resolver, which honors Private DNS.
                Intra.setSystemDNS(tunnel, "")
                MonitorDiagnostics.record(this, "monitor_private_dns=active resolver=android_os")
            } else {
                val systemDnsServers = bridge.underlyingDnsServers()
                if (systemDnsServers.isEmpty()) {
                    throw IllegalStateException("The active network did not expose a usable system DNS server.")
                }
                Intra.setSystemDNS(tunnel, systemDnsServers.joinToString(","))
                MonitorDiagnostics.record(this, "monitor_system_dns=configured server_count=${systemDnsServers.size}")
            }
            // Firestack duplicates the descriptor during Connect3; close our duplicate.
            duplicatedTun.close()
            duplicatedTun = null

            saveState(true, accepted, "", false, "MONITOR")
            MonitorDiagnostics.record(this, "monitor_tunnel=connected selected_count=${accepted.size}")
            monitorStopping.set(false)
            registerMonitorNetworkCallback()
            updateNotification("Monitoring network metadata for ${accepted.size} selected app(s)")
        } catch (error: Exception) {
            MonitorDiagnostics.record(this, "monitor_start_failed type=${error.javaClass.simpleName}")
            try { duplicatedTun?.close() } catch (_: Exception) {}
            if (stopFirewall()) {
                saveState(false, emptySet(), error.message ?: "Unable to start network monitoring.")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            } else {
                updateNotification("Monitor start failed and VPN cleanup is incomplete. Open Aegiscope and retry Stop.")
            }
        }
    }

    /**
     * Keep the VPN's advertised underlay and Firestack's System DNS transport in
     * sync with Android's default network. Aegiscope itself is outside the
     * selected-app VPN, so this callback observes the device's real default route.
     */
    private fun registerMonitorNetworkCallback() {
        unregisterMonitorNetworkCallback()
        val manager = getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scheduleMonitorNetworkRefresh()
            }

            override fun onLost(network: Network) {
                // Keep the VPN alive while the underlay is unavailable. Android
                // continues routing selected apps into the VPN until connectivity returns.
                MonitorDiagnostics.record(this@OfflineVpnService, "monitor_underlying_network=lost_waiting_for_restore")
                scheduleMonitorNetworkRefresh()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                // Link properties include DNS server changes even when the Network is unchanged.
                scheduleMonitorNetworkRefresh()
            }
        }
        try {
            manager.registerDefaultNetworkCallback(callback, networkRefreshHandler)
            synchronized(networkCallbackLock) { monitorNetworkCallback = callback }
            MonitorDiagnostics.record(this, "monitor_network_callback=registered")
            scheduleMonitorNetworkRefresh()
        } catch (error: Exception) {
            MonitorDiagnostics.record(this, "monitor_network_callback_register_failed type=${error.javaClass.simpleName}")
        }
    }

    private fun scheduleMonitorNetworkRefresh() {
        synchronized(networkCallbackLock) {
            if (monitorNetworkCallback == null) return
            networkRefreshRunnable?.let(networkRefreshHandler::removeCallbacks)
            val refresh = object : Runnable {
                override fun run() {
                    synchronized(networkCallbackLock) {
                        if (networkRefreshRunnable === this) networkRefreshRunnable = null
                    }
                    refreshMonitorUnderlyingNetwork()
                }
            }
            networkRefreshRunnable = refresh
            networkRefreshHandler.postDelayed(refresh, 350)
        }
    }

    private fun refreshMonitorUnderlyingNetwork() {
        val state = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (monitorStopping.get() || !state.getBoolean(KEY_ACTIVE, false) || state.getString(KEY_MODE, "OFF") != "MONITOR") return
        val bridge = firestackBridge ?: return
        val tunnel = firestackTunnel ?: return
        val upstream = bridge.underlyingNetwork()
        if (upstream == null) {
            MonitorDiagnostics.record(this, "monitor_underlying_network=unavailable_waiting_for_restore")
            return
        }
        try {
            if (!setUnderlyingNetworks(arrayOf(upstream))) {
                // Keep attempting DNS refresh: protected sockets are also bound to
                // the current underlay by the bridge for each new connection.
                MonitorDiagnostics.record(this, "monitor_underlying_network=update_rejected")
            }
            val privateDnsActive = bridge.isUnderlyingPrivateDnsActive()
            bridge.setPrivateDnsActive(privateDnsActive)
            if (privateDnsActive) {
                Intra.setSystemDNS(tunnel, "")
                MonitorDiagnostics.record(this, "monitor_network_refresh=applied private_dns=active resolver=android_os")
                return
            }
            val dnsServers = bridge.underlyingDnsServers()
            if (dnsServers.isEmpty()) {
                MonitorDiagnostics.record(this, "monitor_system_dns=refresh_skipped_no_servers")
                return
            }
            // Firestack registers the System transport by a stable ID; setting it
            // again replaces the previous transport when DNS changes.
            Intra.setSystemDNS(tunnel, dnsServers.joinToString(","))
            MonitorDiagnostics.record(this, "monitor_network_refresh=applied dns_server_count=${dnsServers.size}")
        } catch (error: Exception) {
            MonitorDiagnostics.record(this, "monitor_network_refresh=failed type=${error.javaClass.simpleName}")
        }
    }

    private fun unregisterMonitorNetworkCallback() {
        val callback = synchronized(networkCallbackLock) {
            networkRefreshRunnable?.let(networkRefreshHandler::removeCallbacks)
            networkRefreshRunnable = null
            monitorNetworkCallback.also { monitorNetworkCallback = null }
        } ?: return
        try {
            getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(callback)
            MonitorDiagnostics.record(this, "monitor_network_callback=unregistered")
        } catch (_: Exception) {
            // The callback may already have been removed by Android during service teardown.
        }
    }
    private fun firestackTunState(tunnel: Tunnel): String {
        return try {
            val statMethod = tunnel.javaClass.methods.firstOrNull {
                it.name.equals("stat", ignoreCase = true) && it.parameterCount == 0
            } ?: return "firestack_stat_method=unavailable"
            val stat = statMethod.invoke(tunnel) ?: return "firestack_stat=null"
            fun read(target: Any?, names: Set<String>): Any? {
                if (target == null) return null
                val getter = target.javaClass.methods.firstOrNull { method ->
                    method.parameterCount == 0 &&
                        names.any { name -> method.name.equals(name, ignoreCase = true) }
                } ?: return null
                return getter.invoke(target)
            }
            val tunStat = read(stat, setOf("tun", "getTun"))
            val open = read(tunStat, setOf("open", "getOpen", "isOpen"))
            val up = read(tunStat, setOf("up", "getUp", "isUp"))
            // Keep diagnostics privacy-safe: never serialize endpoint statistics.
            "firestack_tun_open=$open firestack_tun_up=$up"
        } catch (error: Exception) {
            "firestack_stat_error=${error.javaClass.simpleName}"
        }
    }

    private fun startAsForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Aegiscope network protection",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows when Aegiscope is blocking or monitoring selected application network traffic."
                }
            )
        }

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = buildNotification("Starting network protection", openApp)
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
                .setContentTitle("Aegiscope network protection")
                .setContentText(message)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("Aegiscope network protection")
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
                        // Firewall mode intentionally discards every packet.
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

    private fun saveState(
        active: Boolean,
        packages: Set<String>,
        error: String,
        emergency: Boolean = false,
        mode: String = "OFF"
    ) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_ACTIVE, active)
            .putStringSet(KEY_ACTIVE_PACKAGES, packages)
            .putBoolean(KEY_EMERGENCY, active && emergency)
            .putString(KEY_MODE, if (active) mode else "OFF")
            .putString(KEY_ERROR, error)
            .commit()
    }

    @Synchronized
    private fun stopFirewall(): Boolean {
        monitorStopping.set(true)
        unregisterMonitorNetworkCallback()
        running.set(false)
        val state = getSharedPreferences(PREFS, MODE_PRIVATE)
        val previousMode = state.getString(KEY_MODE, "OFF").orEmpty()
        val previousPackages = state.getStringSet(KEY_ACTIVE_PACKAGES, emptySet()).orEmpty().toSet()
        var failure: String? = null

        MonitorDiagnostics.record(this, "vpn_stop=requested mode=$previousMode")
        val tunnel = firestackTunnel
        if (tunnel != null) {
            MonitorDiagnostics.record(
                this,
                "vpn_stop=firestack_callbacks ${firestackBridge?.callbackSummary().orEmpty()}"
            )
            try {
                // In the pinned Firestack revision, the public rtunnel.Disconnect()
                // cancels its context; a waiter subsequently disconnects the lower-level
                // netstack. IsConnected() reflects the wrapper and can become false before
                // that netstack is gone. Enabled() checks the actual underlying NIC.
                tunnel.disconnect()
                MonitorDiagnostics.record(this, "vpn_stop=firestack_disconnect_requested")
                val stackStopped = FirestackShutdownWaiter.awaitDisabled(
                    isEnabled = { tunnel.enabled() },
                    timeoutMs = FIRESTACK_STOP_TIMEOUT_MS
                )
                if (stackStopped) {
                    // Firestack duplicates the TUN fd. Disconnect destroys its netstack,
                    // but the pinned Firestack implementation leaves endpoint disposal to
                    // Unlink(). Close that owned duplicate before releasing Android's fd.
                    firestackBridge?.deactivate()
                    MonitorDiagnostics.record(
                        this,
                        "vpn_stop=firestack_stack_disabled ${firestackTunState(tunnel)}"
                    )
                    try {
                        val unlinkResult: Any? = tunnel.unlink()
                        val unlinkError = (unlinkResult as? String)?.takeIf { it.isNotBlank() }
                        if (unlinkError != null) {
                            failure = "Firestack TUN unlink reported: $unlinkError"
                            MonitorDiagnostics.record(this, "vpn_stop=firestack_tun_unlink_failed error_reported=true")
                        } else {
                            firestackTunnel = null
                            MonitorDiagnostics.record(
                                this,
                                "vpn_stop=firestack_tun_unlinked resultType=${unlinkResult?.javaClass?.name ?: "null"} result_is_null=${unlinkResult == null} ${firestackTunState(tunnel)}"
                            )
                        }
                    } catch (error: Exception) {
                        failure = "Firestack TUN unlink failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                        MonitorDiagnostics.record(this, "vpn_stop=firestack_tun_unlink_failed type=${error.javaClass.simpleName}")
                    }
                } else {
                    failure = "Firestack network stack did not stop within ${FIRESTACK_STOP_TIMEOUT_MS} ms."
                    MonitorDiagnostics.record(this, "vpn_stop=firestack_stack_shutdown_timeout")
                }
            } catch (error: Exception) {
                failure = "Firestack tunnel shutdown failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                MonitorDiagnostics.record(this, "vpn_stop=firestack_disconnect_failed type=${error.javaClass.simpleName}")
            }
        }

        // disconnect() cancels Firestack's duplicate descriptor; close the service's
        // original descriptor immediately so Android can revoke this VPN interface.
        if (firestackTunnel == null) {
            val descriptor = vpnInterface
            if (descriptor != null) {
                try {
                    val descriptorValidBeforeClose = descriptor.fileDescriptor.valid()
                    descriptor.close()
                    val descriptorValidAfterClose = descriptor.fileDescriptor.valid()
                    vpnInterface = null
                    MonitorDiagnostics.record(
                        this,
                        "vpn_stop=tun_descriptor_closed valid_before=$descriptorValidBeforeClose valid_after=$descriptorValidAfterClose"
                    )
                } catch (error: Exception) {
                    failure = listOfNotNull(
                        failure,
                        "Android VPN interface close failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                    ).joinToString("; ")
                }
            }
        }

        if (firestackTunnel == null && vpnInterface == null) firestackBridge = null

        packetThread?.interrupt()
        packetThread?.let { thread ->
            if (thread !== Thread.currentThread()) {
                try {
                    thread.join(1_000)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
        if (packetThread?.isAlive == false) packetThread = null

        val resourcesReleased = firestackTunnel == null && vpnInterface == null &&
            (packetThread == null || !packetThread!!.isAlive)
        if (resourcesReleased && failure == null) {
            saveState(false, emptySet(), "", false, "OFF")
            MonitorDiagnostics.record(this, "vpn_stop=completed")
            return true
        }

        val message = failure ?: "VPN resources have not yet been confirmed as released."
        MonitorDiagnostics.record(this, "vpn_stop=incomplete")
        saveState(true, previousPackages, message, false, previousMode.ifBlank { "MONITOR" })
        return false
    }
    override fun onUnbind(intent: Intent?): Boolean {
        MonitorDiagnostics.record(this, "service_lifecycle=onUnbind")
        return super.onUnbind(intent)
    }

    override fun onRevoke() {
        MonitorDiagnostics.record(this, "service_lifecycle=onRevoke")
        stopFirewall()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        MonitorDiagnostics.record(this, "service_lifecycle=onDestroy")
        val released = stopFirewall()
        MonitorDiagnostics.record(this, "service_lifecycle=onDestroy_cleanup_$released")
        super.onDestroy()
    }
}
