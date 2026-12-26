package com.aegiscope.android

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class MonitorForwardingInstrumentedTest {
    private val probePackage = "com.aegiscope.probe"
    private val probeResults = Uri.parse("content://com.aegiscope.probe.results")

    @Test
    fun selectedAppKeepsDnsTcpUdpConnectivityAndStopReleasesVpnAcrossCycles() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        approveVpnIfNeeded(context, device)

        // Record emulator baseline before Aegiscope takes ownership of the selected app's traffic.
        // This distinguishes forwarding defects from outbound-network restrictions in the runner.
        val privateDnsMode = device.executeShellCommand("settings get global private_dns_mode").trim()
        val privateDnsSpecifier = device.executeShellCommand("settings get global private_dns_specifier").trim()
        val baselineLaunch = requireNotNull(context.packageManager.getLaunchIntentForPackage(probePackage)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("dns_host", "example.com")
            putExtra("run_id", "baseline")
        }
        context.startActivity(baselineLaunch)
        val baselineResult = waitForProbe(context, "baseline", 60_000)

        val state = context.getSharedPreferences(OfflineVpnService.PREFS, Context.MODE_PRIVATE)
        val diagnostics = File(context.filesDir, MonitorDiagnostics.FILE_NAME)
        repeat(3) { cycle ->
            val diagnosticStartLength = if (diagnostics.exists()) diagnostics.length() else 0L
            val start = Intent(context, OfflineVpnService::class.java).apply {
                action = OfflineVpnService.ACTION_START_MONITOR
                putStringArrayListExtra(
                    OfflineVpnService.EXTRA_MONITORED_PACKAGES,
                    arrayListOf(probePackage)
                )
            }
            context.startForegroundService(start)
            assertTrue("Monitor did not become active in cycle $cycle", waitFor(25_000) {
                state.getBoolean(OfflineVpnService.KEY_ACTIVE, false) &&
                    state.getString(OfflineVpnService.KEY_MODE, "OFF") == "MONITOR"
            })

            val launch = context.packageManager.getLaunchIntentForPackage(probePackage)
            requireNotNull(launch) { "Probe app is not installed in the emulator." }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            launch.putExtra("dns_host", listOf("example.com", "example.org", "example.net")[cycle])
            val runId = "cycle-$cycle-${SystemClock.elapsedRealtime()}"
            launch.putExtra("run_id", runId)
            context.startActivity(launch)

            val result = waitForProbe(context, runId, 60_000)
            context.startService(Intent(context, OfflineVpnService::class.java).apply {
                action = OfflineVpnService.ACTION_STOP
            })
            assertTrue("Stop did not set OFF state in cycle $cycle", waitFor(20_000) {
                !state.getBoolean(OfflineVpnService.KEY_ACTIVE, true) &&
                    state.getString(OfflineVpnService.KEY_MODE, "MONITOR") == "OFF"
            })
            // Assert service cleanup independently from system NetworkAgent teardown.
            // Android can retain the VPN NetworkAgent briefly after the owning service
            // closes its TUN descriptor; allow a longer bounded grace period.
            val vpnReleased = waitFor(45_000) {
                val manager = context.getSystemService(ConnectivityManager::class.java)
                manager.allNetworks.none { network ->
                    manager.getNetworkCapabilities(network)
                        ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                }
            }
            val releaseDiagnostics = if (diagnostics.exists()) {
                diagnostics.readLines().takeLast(100).joinToString(" | ")
            } else {
                "No local VPN diagnostics file was created."
            }
            val vpnNetworks = context.getSystemService(ConnectivityManager::class.java)
                .allNetworks.filter { network ->
                    context.getSystemService(ConnectivityManager::class.java)
                        .getNetworkCapabilities(network)
                        ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                }.joinToString { network ->
                    "$network:${context.getSystemService(ConnectivityManager::class.java).getNetworkCapabilities(network)}"
                }
            val connectivityDump = device.executeShellCommand("dumpsys connectivity")
                .lineSequence().filter { it.contains("vpn", true) || it.contains("aegiscope", true) }
                .toList().takeLast(50).joinToString(" | ")
            val serviceDump = device.executeShellCommand("dumpsys activity services com.aegiscope.android")
                .lineSequence().filter { it.contains("OfflineVpnService", true) || it.contains("aegiscope", true) }
                .toList().takeLast(40).joinToString(" | ")
            val logcat = device.executeShellCommand("logcat -d -t 800")
                .lineSequence().filter {
                    it.contains("Aegiscope", true) || it.contains("AndroidRuntime", true) ||
                        it.contains("Vpn", true) || it.contains("firestack", true)
                }.toList().takeLast(80).joinToString(" | ")
            val appPid = device.executeShellCommand("pidof com.aegiscope.android").trim()
            val appFds = if (appPid.isNotEmpty()) {
                device.executeShellCommand("run-as com.aegiscope.android ls -l /proc/$appPid/fd").lineSequence().toList()
                    .takeLast(100).joinToString(" | ")
            } else {
                "Aegiscope process is not running."
            }
            val vpnDump = device.executeShellCommand("dumpsys vpn").lineSequence()
                .filter { it.contains("aegiscope", true) || it.contains("tun", true) || it.contains("VPN", true) }
                .toList().takeLast(80).joinToString(" | ")
            assertTrue(
                "Android VPN network remained after Stop in cycle $cycle. Baseline=$baselineResult; " +
                    "PrivateDns=$privateDnsMode/$privateDnsSpecifier; Probe=$result; Networks=$vpnNetworks; " +
                    "Diagnostics=$releaseDiagnostics; Connectivity=$connectivityDump; " +
                    "Services=$serviceDump; VPN=$vpnDump; AppFDs=$appFds; Logcat=$logcat",
                vpnReleased
            )
            assertTrue("Monitor diagnostics were not created", diagnostics.exists())
            assertTrue("Stop completion was not recorded", diagnostics.readText().contains("vpn_stop=completed"))
            val quietSize = waitForQuietFile(diagnostics, 2_000)
            SystemClock.sleep(1_000)
            assertEquals("Callbacks continued writing diagnostics after Stop in cycle $cycle",
                quietSize, diagnostics.length())

            val httpsPassed = baselineResult["https"] != "1" || result["https"] == "1"
            val connectivityPassed = result["dns"] == "1" &&
                result["tcp"] == "1" && result["udp"] == "1" && httpsPassed
            val diagnosticText = diagnostics.readText().drop(diagnosticStartLength.toInt())
            val callbacksObserved = Regex("""dns_query=([1-9]\d*)""").containsMatchIn(diagnosticText) &&
                Regex("""tcp_flow=([1-9]\d*)""").containsMatchIn(diagnosticText) &&
                Regex("""udp_flow=([1-9]\d*)""").containsMatchIn(diagnosticText)
            val diagnosticTail = diagnostics.readLines().takeLast(100).joinToString("\n")
            assertTrue(
                "Selected-app forwarding failed in cycle $cycle. Probe=$result; Baseline=$baselineResult; HTTPS must pass whenever baseline HTTPS passes.\nDiagnostics:\n$diagnosticTail",
                connectivityPassed && callbacksObserved
            )
        }
    }

    private fun approveVpnIfNeeded(context: Context, device: UiDevice) {
        val approval = VpnService.prepare(context) ?: return
        context.startActivity(approval.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val button = device.wait(Until.findObject(By.res("android", "button1")), 8_000)
            ?: device.wait(Until.findObject(By.res("com.android.vpndialogs", "button1")), 3_000)
            ?: device.wait(Until.findObject(By.text("OK")), 3_000)
            ?: device.wait(Until.findObject(By.text("Allow")), 3_000)
            ?: device.wait(Until.findObject(By.text("Continue")), 3_000)
            ?: device.wait(Until.findObject(By.text("Start")), 3_000)
            ?: device.wait(Until.findObject(By.textContains("OK")), 3_000)
        requireNotNull(button) {
            "VPN consent dialog did not expose an approval button. Visible buttons: " +
                device.findObjects(By.clazz("android.widget.Button")).map { it.text }.joinToString()
        }.click()
        device.waitForIdle()
    }

    private fun waitForProbe(context: Context, runId: String, timeoutMs: Long): Map<String, String> {
        var last = emptyMap<String, String>()
        val complete = waitFor(timeoutMs) {
            val cursor = context.contentResolver.query(probeResults, null, null, null, null)
                ?: return@waitFor false
            cursor.use {
                if (!it.moveToFirst()) return@use
                // Ignore results left over from an earlier probe launch.
                if (it.getString(it.getColumnIndexOrThrow("run_id")) != runId) return@use
                last = mapOf(
                    "done" to it.getInt(it.getColumnIndexOrThrow("done")).toString(),
                    "dns" to it.getInt(it.getColumnIndexOrThrow("dns")).toString(),
                    "tcp" to it.getInt(it.getColumnIndexOrThrow("tcp")).toString(),
                    "udp" to it.getInt(it.getColumnIndexOrThrow("udp")).toString(),
                    "https" to it.getInt(it.getColumnIndexOrThrow("https")).toString(),
                    "errors" to it.getString(it.getColumnIndexOrThrow("errors")).orEmpty()
                )
            }
            last["done"] == "1"
        }
        assertTrue("Probe did not finish: $last", complete)
        return last
    }

    private fun waitFor(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return true
            SystemClock.sleep(100)
        }
        return condition()
    }

    private fun waitForQuietFile(file: File, quietForMs: Long): Long {
        var lastSize = file.length()
        var stableSince = SystemClock.elapsedRealtime()
        val deadline = stableSince + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(100)
            val current = file.length()
            if (current != lastSize) {
                lastSize = current
                stableSince = SystemClock.elapsedRealtime()
            } else if (SystemClock.elapsedRealtime() - stableSince >= quietForMs) {
                return current
            }
        }
        return file.length()
    }
}
