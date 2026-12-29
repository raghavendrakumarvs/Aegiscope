package com.aegiscope.android

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MonitorUiResponsivenessInstrumentedTest {
    @Test
    fun tabsAppListSelectionAndMonitorLifecycleRemainResponsive() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        val launch = requireNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        context.startActivity(launch)
        assertTrue("Aegiscope did not open", device.wait(Until.hasObject(By.text("AEGISCOPE")), 10_000))

        listOf("Intelligence", "Privacy", "Protect").forEach { tab ->
            tapResponsive(device, By.text(tab), "Open $tab tab")
        }
        tapResponsive(device, By.text("Monitor"), "Open Monitor section")
        assertTrue("Monitor controls did not appear", device.wait(Until.hasObject(By.text("Start monitoring")), 5_000))

        tapResponsive(device, By.textContains("Show list"), "Expand monitored-app list")
        assertTrue("Application inventory did not finish loading", device.wait(Until.hasObject(By.textContains("APPLICATIONS")), 20_000))
        assertTrue("Application switches did not load", device.wait(Until.hasObject(By.clazz("android.widget.Switch")), 10_000))
        val appSwitch = device.findObject(By.clazz("android.widget.Switch"))
        appSwitch.click()
        device.waitForIdle()
        assertTrue("Selecting an app did not update the selection count",
            device.wait(Until.hasObject(By.text("1 selected")), 3_000))

        tapResponsive(device, By.textContains("Hide list"), "Collapse monitored-app list")
        tapResponsive(device, By.textContains("Show list"), "Reopen monitored-app list")
        tapResponsive(device, By.textContains("Hide list"), "Collapse monitored-app list again")

        val state = context.getSharedPreferences(OfflineVpnService.PREFS, Context.MODE_PRIVATE)
        val approval = VpnService.prepare(context)
        if (approval != null) {
            context.startActivity(approval.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val allow = device.wait(Until.findObject(By.res("android", "button1")), 8_000)
                ?: device.wait(Until.findObject(By.text("Allow")), 3_000)
                ?: device.wait(Until.findObject(By.text("OK")), 3_000)
            requireNotNull(allow) { "VPN consent dialog did not expose an approval control." }.click()
            device.waitForIdle()
        }
        tapResponsive(device, By.text("Start monitoring"), "Start monitoring")
        assertTrue("Monitor did not become active after the UI start action", waitFor(25_000) {
            state.getBoolean(OfflineVpnService.KEY_ACTIVE, false) &&
                state.getString(OfflineVpnService.KEY_MODE, "OFF") == "MONITOR"
        })
        tapResponsive(device, By.text("Stop monitoring"), "Stop monitoring")
        assertTrue("Monitor did not stop after the UI stop action", waitFor(25_000) {
            !state.getBoolean(OfflineVpnService.KEY_ACTIVE, true) &&
                state.getString(OfflineVpnService.KEY_MODE, "MONITOR") == "OFF"
        })
    }

    private fun tapResponsive(device: UiDevice, selector: androidx.test.uiautomator.BySelector, action: String) {
        val target = device.wait(Until.findObject(selector), 5_000)
        requireNotNull(target) { "$action control was not found." }
        val start = SystemClock.elapsedRealtime()
        target.click()
        device.waitForIdle(2_500)
        val elapsed = SystemClock.elapsedRealtime() - start
        assertTrue("$action took ${elapsed}ms; expected UI response within 2500ms.", elapsed <= 2_500)
    }

    private fun waitFor(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return true
            SystemClock.sleep(100)
        }
        return condition()
    }
}
