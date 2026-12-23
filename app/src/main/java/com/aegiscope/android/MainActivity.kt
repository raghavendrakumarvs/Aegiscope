package com.aegiscope.android

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    private lateinit var scanner: AppScanner
    private lateinit var content: LinearLayout
    private lateinit var apps: List<AppInfo>
    private val blocked = linkedSetOf<String>()
    private var tab = "Home"
    private var query = ""
    private var filter = "All"
    private val prefs by lazy { getSharedPreferences("aegiscope_settings", MODE_PRIVATE) }

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) startFirewall()
        else toast("VPN permission was not granted.")
        render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scanner = AppScanner(this)
        blocked.addAll(prefs.getStringSet("blocked_packages", emptySet()).orEmpty())
        apps = scanner.scanInstalledApps()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(13)); setBackgroundColor(SURFACE)
        }
        header.addView(label("◇  AEGISCOPE", 23, TEAL, true))
        header.addView(label("APPLICATION INTELLIGENCE  ·  PRIVACY  ·  FIREWALL", 10, MUTED, true))
        root.addView(header)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(17), dp(16), dp(17), dp(25))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(dp(6), dp(7), dp(6), dp(7)); setBackgroundColor(SURFACE); tag = "bottom_nav"
        }
        root.addView(nav)
        setContentView(root)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (::scanner.isInitialized) { apps = scanner.scanInstalledApps(); if (::content.isInitialized) render() }
    }

    private fun render() {
        content.removeAllViews()
        when (tab) { "Home" -> home(); "Apps" -> appInventory(); "Protect" -> protect(); else -> settings() }
        val nav = (content.parent?.parent as? ViewGroup)?.findViewWithTag<LinearLayout>("bottom_nav") ?: return
        nav.removeAllViews()
        listOf("Home" to "⌂", "Apps" to "▦", "Protect" to "⬡", "Settings" to "⚙").forEach { pair ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = rounded(if (tab == pair.first) TEAL_DARK else Color.TRANSPARENT, 16)
                setPadding(dp(5), dp(5), dp(5), dp(5))
                setOnClickListener { tab = pair.first; render() }
            }
            item.addView(label(pair.second, 23, if (tab == pair.first) TEAL else MUTED, true))
            item.addView(label(pair.first, 11, if (tab == pair.first) TEAL else MUTED, tab == pair.first))
            nav.addView(item, LinearLayout.LayoutParams(0, dp(57), 1f))
        }
    }

    private fun home() {
        val known = apps.count { it.aiStatus == AiStatus.IDENTIFIED }
        val probable = apps.count { it.aiStatus == AiStatus.PROBABLE }
        val high = apps.count { it.exposureScore >= 40 }
        content.addView(label("YOUR PRIVACY,\nMADE CLEARER.", 27, WHITE, true))
        content.addView(label("Understand installed apps, review sensitive access and manage network restrictions.", 14, MUTED))
        val hero = card()
        hero.addView(label("DEVICE OVERVIEW", 12, TEAL, true))
        hero.addView(label(apps.size.toString(), 48, WHITE, true))
        hero.addView(label("Installed applications assessed", 13, MUTED))
        val metrics = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        metric(metrics, "Known AI", known); metric(metrics, "Probable AI", probable); metric(metrics, "Elevated access", high)
        hero.addView(metrics)
        primary(hero, "Review app inventory") { tab = "Apps"; render() }
        content.addView(hero, params(0, 13))
        content.addView(section("NETWORK PROTECTION"))
        val active = active()
        val status = card()
        status.addView(label(if (active) "●  Firewall active" else "○  Firewall inactive", 19, if (active) TEAL else AMBER, true))
        status.addView(label(if (active) "Local VPN tunnel established. Packets routed for selected applications are discarded." else "Choose applications in Protect to restrict their network connectivity.", 13, MUTED))
        secondary(status, "Open protection controls") { tab = "Protect"; render() }
        content.addView(status)
        content.addView(section("ASSESSMENT NOTES"))
        note("AI labels use package records and heuristics; they do not verify publisher identity.")
        note("A permission grant indicates capability, not proof of access or data transmission.")
        note("Access footprint is an explainable indicator, not a malware verdict.")
    }

    private fun metric(parent: LinearLayout, title: String, value: Int) {
        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(9), dp(9), dp(4), dp(9)); background = rounded(BG, 13) }
        v.addView(label(value.toString(), 22, WHITE, true)); v.addView(label(title, 10, MUTED))
        parent.addView(v, LinearLayout.LayoutParams(0, dp(68), 1f).apply { marginEnd = dp(5) })
    }

    private fun appInventory() {
        content.addView(label("APP INVENTORY", 21, WHITE, true))
        content.addView(row(label(apps.size.toString() + " applications found on this device", 12, MUTED),
            actionText("Rescan") { apps = scanner.scanInstalledApps(); render() }))
        val search = EditText(this).apply {
            hint = "Search installed apps or package names"; setSingleLine(true)
            setTextColor(WHITE); setHintTextColor(MUTED); textSize = 14f
            setPadding(dp(14), dp(11), dp(14), dp(11)); background = rounded(CARD, 14)
            setText(query)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { query = s?.toString().orEmpty(); rows() }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        content.addView(search, params(10, 10))
        content.addView(section("FILTER BY CLASSIFICATION"))
        val filters = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("All", "AI apps", "Likely AI", "Unknown").forEach { f ->
            val b = actionText(f) { filter = f; rows() }
            b.background = rounded(if (filter == f) TEAL_DARK else CARD, 13)
            filters.addView(b, LinearLayout.LayoutParams(0, dp(39), 1f).apply { marginEnd = dp(3) })
        }
        content.addView(filters)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "app_rows" }
        content.addView(list, params(10, 0))
        fillRows(list)
    }

    private fun rows() {
        val list = content.findViewWithTag<LinearLayout>("app_rows") ?: return
        fillRows(list)
    }

    private fun fillRows(list: LinearLayout) {
        list.removeAllViews()
        val found = apps.filter {
            (it.appName.contains(query, true) || it.packageName.contains(query, true)) &&
            when (filter) {
                "AI apps" -> it.aiStatus == AiStatus.IDENTIFIED
                "Likely AI" -> it.aiStatus == AiStatus.PROBABLE
                "Unknown" -> it.aiStatus == AiStatus.UNKNOWN
                else -> true
            }
        }
        list.addView(label(found.size.toString() + " RESULTS", 11, MUTED, true))
        found.forEach { app ->
            val item = card()
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val icon = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(dp(6), dp(6), dp(6), dp(6))
                background = rounded(TEAL_DARK, 13)
                setImageDrawable(try { packageManager.getApplicationIcon(app.packageName) } catch (_: Exception) { getDrawable(android.R.drawable.sym_def_app_icon) })
            }
            top.addView(icon, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(11) })
            val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            names.addView(label(app.appName, 15, WHITE, true))
            names.addView(label(app.packageName, 10, MUTED))
            names.addView(label((if (app.isSystemApp) "SYSTEM APP" else "USER APP") + "  ·  " + aiLabel(app), 10, TEAL, true))
            top.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
            top.addView(label("›", 24, TEAL, true))
            item.addView(top)
            item.addView(label(app.grantedPermissions.size.toString() + " sensitive permissions granted  ·  Exposure " + app.exposureScore + "/100", 11, MUTED))
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            actions.addView(actionText("Assessment") { assess(app) })
            val toggle = Switch(this).apply {
                text = "Block"; textSize = 12f; setTextColor(MUTED); isChecked = app.packageName in blocked
                setOnCheckedChangeListener { _, checked ->
                    if (checked) blocked.add(app.packageName) else blocked.remove(app.packageName)
                    prefs.edit().putStringSet("blocked_packages", blocked.toSet()).apply()
                }
            }
            actions.addView(toggle)
            item.addView(actions)
            list.addView(item, params(0, 8))
        }
        if (found.isEmpty()) list.addView(info("No matching applications", "Try a different search or classification filter.", MUTED))
    }

    private fun assess(app: AppInfo) {
        val perms = app.permissions.joinToString("\n") { (if (it.granted) "GRANTED" else "Not granted") + " · " + it.label }
            .ifBlank { "No permissions in the current review list." }
        val special = app.specialAccess.joinToString("\n") { (if (it.enabled) "ENABLED" else "Not enabled") + " · " + it.label }
        AlertDialog.Builder(this).setTitle(app.appName).setMessage(
            "Package: " + app.packageName + "\nType: " + (if (app.isSystemApp) "System app" else "User app") +
            "\n\nAI classification: " + app.aiStatus.title + "\n" + app.aiEvidence +
            "\n\nExposure indicator: " + app.exposureScore + "/100 (" + app.exposureLevel.title + ")" +
            "\nNot a malware verdict. A grant does not prove use or transmission.\n\nSensitive permissions:\n" + perms +
            "\n\nSpecial access:\n" + special
        ).setPositiveButton("Android app settings") { _, _ ->
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply { data = Uri.fromParts("package", app.packageName, null) })
        }.setNegativeButton("Close", null).show()
    }

    private fun protect() {
        content.addView(label("VPN / LOCAL FIREWALL", 21, WHITE, true))
        val on = active()
        val status = card()
        status.addView(label(if (on) "●  Firewall active" else "○  Firewall inactive", 19, if (on) TEAL else AMBER, true))
        status.addView(label("A local, drop-only VPN tunnel routes selected applications into a packet discard loop. No remote VPN server is used.", 13, MUTED))
        content.addView(status, params(0, 12))
        content.addView(label(blocked.size.toString() + " APPLICATION(S) SELECTED", 12, TEAL, true).apply { tag = "selection_count" })
        content.addView(section("VPN APPLICATION SELECTION"))
        apps.forEach { app ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(5), dp(8), dp(5)); background = rounded(CARD, 13) }
            val sw = Switch(this).apply {
                text = app.appName; textSize = 13f; setTextColor(WHITE); isChecked = app.packageName in blocked
                setOnCheckedChangeListener { _, checked ->
                    if (checked) blocked.add(app.packageName) else blocked.remove(app.packageName)
                    prefs.edit().putStringSet("blocked_packages", blocked.toSet()).apply()
                    (content.findViewWithTag<TextView>("selection_count"))?.text = blocked.size.toString() + " APPLICATION(S) SELECTED"
                }
            }
            line.addView(sw, LinearLayout.LayoutParams(0, dp(47), 1f))
            line.addView(actionText("Details") { assess(app) })
            content.addView(line, params(0, 5))
        }
        val start = primary(content, if (on) "Apply selected app rules" else "Start blocking selected apps") { prepareFirewall() }
        start.isEnabled = blocked.isNotEmpty()
        secondary(content, "Stop network protection") { stopFirewall() }
        val error = getSharedPreferences(OfflineVpnService.PREFS, MODE_PRIVATE).getString(OfflineVpnService.KEY_ERROR, "").orEmpty()
        if (error.isNotBlank()) content.addView(info("Firewall message", error, AMBER))
        content.addView(section("IMPORTANT"))
        note("Selected applications lose network connectivity while blocking is active. This does not block camera, location or other local permissions.")
        note("Android VPN routing, IPv6 and device-vendor background behaviour require physical-device testing.")
    }

    private fun settings() {
        content.addView(label("SETTINGS", 22, WHITE, true))
        val about = card()
        about.addView(label("AEGISCOPE  0.2.0", 19, TEAL, true))
        about.addView(label("Application intelligence · Privacy assessment · Local network firewall", 13, MUTED))
        content.addView(about, params(0, 13))
        content.addView(section("ANDROID PRIVACY CONTROLS"))
        settingLink("Privacy dashboard", Settings.ACTION_PRIVACY_SETTINGS)
        settingLink("App settings", Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)
        settingLink("Accessibility access", Settings.ACTION_ACCESSIBILITY_SETTINGS)
        settingLink("Notification access", Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        settingLink("Usage access", Settings.ACTION_USAGE_ACCESS_SETTINGS)
        settingLink("Display over other apps", Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
        content.addView(section("ABOUT AEGISCOPE"))
        val about = card()
        about.addView(label("Aegiscope", 21, TEAL, true))
        about.addView(label("Version 0.2.0", 14, TEAL, true))
        about.addView(label("Created by Raghavendra Kumar VS", 15, WHITE, true))
        about.addView(label("Review installed applications, understand sensitive Android access, identify known and probable AI-related packages, and control network access for selected apps through a local firewall.", 13, MUTED))
        about.addView(label("AI classification is heuristic and may be incomplete. A listed permission does not prove that an app accessed or transmitted data. Network protection is a local VPN-based packet-blocking feature and requires device testing.", 12, MUTED))
        content.addView(about, params(0, 10))
        content.addView(section("ASSESSMENT METHODOLOGY"))
        note("AI identification uses package records and name/package heuristics. It does not verify publisher identity and may miss embedded AI features.")
        note("System apps can legitimately require broad access. A high access-footprint score is not evidence of malicious behaviour.")
        secondary(content, "Rescan installed applications") { apps = scanner.scanInstalledApps(); render() }
        content.addView(label("Application inventory and assessment are processed locally in this build. No analytics or remote inventory upload.", 11, MUTED))
    }

    private fun settingLink(title: String, action: String) {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(13)); background = rounded(CARD, 14)
            setOnClickListener { try { startActivity(Intent(action)) } catch (_: Exception) { toast("Android settings page unavailable.") } }
        }
        line.addView(label(title, 14, WHITE), LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(label("›", 23, TEAL, true))
        content.addView(line, params(0, 7))
    }

    private fun prepareFirewall() {
        if (blocked.isEmpty()) { toast("Select at least one application."); return }
        val intent = VpnService.prepare(this)
        if (intent != null) vpnPermission.launch(intent) else startFirewall()
    }

    private fun startFirewall() {
        val intent = Intent(this, OfflineVpnService::class.java).apply {
            action = OfflineVpnService.ACTION_START
            putStringArrayListExtra(OfflineVpnService.EXTRA_BLOCKED_PACKAGES, ArrayList(blocked))
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ContextCompat.startForegroundService(this, intent) else startService(intent)
            toast("Firewall start requested. Status updates after Android establishes the tunnel.")
        } catch (e: Exception) { toast("Unable to start firewall: " + e.message) }
        content.postDelayed({ render() }, 1200)
    }

    private fun stopFirewall() {
        startService(Intent(this, OfflineVpnService::class.java).apply { action = OfflineVpnService.ACTION_STOP })
        toast("Firewall stop requested.")
        content.postDelayed({ render() }, 600)
    }

    private fun active() = getSharedPreferences(OfflineVpnService.PREFS, MODE_PRIVATE).getBoolean(OfflineVpnService.KEY_ACTIVE, false)
    private fun aiLabel(app: AppInfo) = when (app.aiStatus) {
        AiStatus.IDENTIFIED -> "KNOWN AI PACKAGE"
        AiStatus.PROBABLE -> "PROBABLE AI"
        AiStatus.UNKNOWN -> "AI NOT IDENTIFIED"
    }
    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(15), dp(14), dp(15), dp(14)); background = rounded(CARD, 18)
    }
    private fun info(title: String, description: String, accent: Int) = card().apply {
        addView(label(title, 15, accent, true)); addView(label(description, 13, MUTED))
    }
    private fun section(s: String) = label(s, 12, TEAL, true).apply { setPadding(0, dp(14), 0, dp(8)) }
    private fun note(s: String) { content.addView(label("•  " + s, 13, MUTED).apply { setPadding(0, dp(5), 0, dp(5)) }) }
    private fun label(s: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size.toFloat(); setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(2), 0, dp(2))
    }
    private fun row(a: View, b: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(a, LinearLayout.LayoutParams(0, -2, 1f)); addView(b)
    }
    private fun primary(parent: LinearLayout, text: String, click: () -> Unit): TextView {
        val v = label(text, 14, BG, true).apply {
            gravity = Gravity.CENTER; setPadding(dp(12), dp(14), dp(12), dp(14))
            background = rounded(TEAL, 15); setOnClickListener { click() }
        }
        parent.addView(v, params(10, 4)); return v
    }
    private fun secondary(parent: LinearLayout, text: String, click: () -> Unit): TextView {
        val v = label(text, 13, TEAL, true).apply {
            gravity = Gravity.CENTER; setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(BG, 13); setOnClickListener { click() }
        }
        parent.addView(v, params(7, 4)); return v
    }
    private fun actionText(text: String, click: () -> Unit) = label(text, 12, TEAL, true).apply {
        gravity = Gravity.CENTER; setPadding(dp(9), dp(8), dp(9), dp(8)); background = rounded(CARD, 11); setOnClickListener { click() }
    }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun params(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top); bottomMargin = dp(bottom) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private val BG = Color.rgb(12, 20, 32)
        private val SURFACE = Color.rgb(17, 31, 46)
        private val CARD = Color.rgb(25, 42, 60)
        private val TEAL = Color.rgb(91, 222, 211)
        private val TEAL_DARK = Color.rgb(19, 74, 76)
        private val AMBER = Color.rgb(242, 181, 87)
        private val MUTED = Color.rgb(166, 184, 199)
        private val WHITE = Color.rgb(239, 245, 250)
    }
}
