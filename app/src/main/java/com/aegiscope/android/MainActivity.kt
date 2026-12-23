package com.aegiscope.android

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.VpnService
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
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
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var apps: List<AppInfo>
    private val blockedPackages = linkedSetOf<String>()
    private var currentTab = "Home"
    private var searchQuery = ""

    private val preferences by lazy {
        getSharedPreferences("aegiscope_settings", MODE_PRIVATE)
    }

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            launchFirewall()
        } else {
            toast("VPN permission was not granted. No applications were blocked.")
            render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scanner = AppScanner(this)
        blockedPackages.addAll(preferences.getStringSet("blocked_packages", emptySet()).orEmpty())
        apps = scanner.scanInstalledApps()
        buildShell()
        render()
    }

    override fun onResume() {
        super.onResume()
        if (::scanner.isInitialized) {
            apps = scanner.scanInstalledApps()
            if (::content.isInitialized) render()
        }
    }

    private fun buildShell() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(15, 24, 34))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(12))
            setBackgroundColor(Color.rgb(18, 32, 44))
        }
        header.addView(label("◈  AEGISCOPE", 22, Color.rgb(91, 222, 211), true))
        header.addView(label("Application intelligence · Privacy · Firewall", 12, MUTED))
        root.addView(header)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(20))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(6), dp(5), dp(6))
            setBackgroundColor(Color.rgb(18, 32, 44))
        }
        listOf("Home", "Apps", "Protect", "Settings").forEach { tab ->
            val button = Button(this).apply {
                text = tab
                textSize = 11f
                isAllCaps = false
                setTextColor(if (tab == currentTab) TEAL else Color.LTGRAY)
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener {
                    currentTab = tab
                    render()
                }
            }
            nav.addView(button, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        root.addView(nav)
        setContentView(root)
    }

    private fun render() {
        content.removeAllViews()
        when (currentTab) {
            "Home" -> renderHome()
            "Apps" -> renderApps()
            "Protect" -> renderProtect()
            else -> renderSettings()
        }
    }

    private fun renderHome() {
        val identified = apps.count { it.aiStatus == AiStatus.IDENTIFIED }
        val probable = apps.count { it.aiStatus == AiStatus.PROBABLE }
        val exposed = apps.count { it.exposureScore >= 40 }
        val active = firewallActive()
        val rulesMatch = firewallRulesMatch()

        content.addView(sectionTitle("Privacy overview"))
        content.addView(label("Review installed applications, understand sensitive access and choose which apps can use the network.", 14, MUTED))
        val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        stats.addView(statCard("INSTALLED", apps.size.toString()), LinearLayout.LayoutParams(0, dp(104), 1f))
        stats.addView(statCard("KNOWN AI", identified.toString()), LinearLayout.LayoutParams(0, dp(104), 1f))
        stats.addView(statCard("PROBABLE AI", probable.toString()), LinearLayout.LayoutParams(0, dp(104), 1f))
        content.addView(stats)
        val stats2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        stats2.addView(statCard("HIGH EXPOSURE", exposed.toString()), LinearLayout.LayoutParams(0, dp(104), 1f))
        stats2.addView(statCard("SELECTED TO BLOCK", blockedPackages.size.toString()), LinearLayout.LayoutParams(0, dp(104), 1f))
        content.addView(stats2)

        content.addView(sectionTitle("Firewall status"))
        content.addView(infoCard(
            when {
                !active -> "Firewall inactive"
                !rulesMatch -> "Firewall active · selection changed"
                else -> "Firewall active"
            },
            when {
                !active -> "Select applications in Apps, then open Protect to enable local network blocking."
                !rulesMatch -> "The saved application selection differs from the active firewall rules. Apply the rules again to update the blocked application set."
                else -> "Aegiscope has established its local VPN interface for the selected applications. Packets routed into this tunnel are discarded."
            },
            if (active) TEAL else AMBER
        ))
        actionButton("Review applications") { currentTab = "Apps"; render() }
        actionButton("Open protection controls") { currentTab = "Protect"; render() }

        content.addView(sectionTitle("Assessment notes"))
        content.addView(label("• A known AI package match is based on a maintained package identifier, not certificate or publisher verification.", 13, MUTED))
        content.addView(label("• A granted permission indicates capability, not proof of access or data transmission.", 13, MUTED))
        content.addView(label("• Privacy exposure is an explainable indicator, not a malware verdict.", 13, MUTED))
    }

    private fun renderApps() {
        content.addView(sectionTitle("Installed applications"))
        content.addView(label("${apps.size} applications assessed on this device", 13, MUTED))
        val search = EditText(this).apply {
            hint = "Search apps or package names"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(MUTED)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(Color.rgb(29, 43, 56))
            setText(searchQuery)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString().orEmpty()
                    renderAppRows()
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        content.addView(search, marginParams(bottom = 10))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "app_rows" }
        content.addView(list)
        populateAppRows(list)
    }

    private fun renderAppRows() {
        val list = content.findViewWithTag<LinearLayout>("app_rows") ?: return
        populateAppRows(list)
    }

    private fun populateAppRows(list: LinearLayout) {
        list.removeAllViews()
        val filtered = apps.filter {
            it.appName.contains(searchQuery, true) ||
                it.packageName.contains(searchQuery, true)
        }
        if (filtered.isEmpty()) {
            list.addView(infoCard("No matching applications", "Try another application name or package identifier.", MUTED))
            return
        }
        filtered.forEach { app ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setBackgroundColor(CARD)
            }
            val title = label(app.appName, 16, Color.WHITE, true)
            card.addView(title)
            card.addView(label(app.packageName, 11, MUTED))
            val aiText = when (app.aiStatus) {
                AiStatus.IDENTIFIED -> "KNOWN AI PACKAGE"
                AiStatus.PROBABLE -> "PROBABLE AI"
                AiStatus.UNKNOWN -> "AI UNKNOWN"
            }
            card.addView(label(
                "$aiText  ·  ${app.exposureLevel.title.uppercase()} EXPOSURE (${app.exposureScore}/100)",
                11,
                if (app.exposureScore >= 40) AMBER else TEAL,
                true
            ))
            val controls = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val details = Button(this).apply {
                text = "Assessment"
                isAllCaps = false
                setOnClickListener { showAssessment(app) }
            }
            controls.addView(details, LinearLayout.LayoutParams(0, dp(46), 1f))
            val block = Switch(this).apply {
                text = "Block"
                textSize = 12f
                setTextColor(Color.WHITE)
                isChecked = app.packageName in blockedPackages
                setOnCheckedChangeListener { _, checked ->
                    if (checked) blockedPackages.add(app.packageName)
                    else blockedPackages.remove(app.packageName)
                    preferences.edit().putStringSet("blocked_packages", blockedPackages.toSet()).apply()
                }
            }
            controls.addView(block, LinearLayout.LayoutParams(0, dp(46), 1f))
            card.addView(controls)
            list.addView(card, marginParams(bottom = 8))
        }
    }

    private fun showAssessment(app: AppInfo) {
        val permissionText = if (app.permissions.isEmpty()) {
            "No permissions in the current Aegiscope sensitive-permission review list."
        } else {
            app.permissions.joinToString("\n") {
                "${if (it.granted) "GRANTED" else "Not granted"} · ${it.label}"
            }
        }
        val specialText = if (app.specialAccess.isEmpty()) {
            "No special access indicators."
        } else {
            app.specialAccess.joinToString("\n") {
                "${if (it.enabled) "ENABLED" else "Not enabled"} · ${it.label}"
            }
        }
        val message = buildString {
            append("Package: ${app.packageName}\n")
            append("App type: ${if (app.isSystemApp) "System application" else "User application"}\n\n")
            append("AI classification: ${app.aiStatus.title}\n${app.aiEvidence}\n\n")
            append("Privacy exposure: ${app.exposureScore}/100 (${app.exposureLevel.title})\n")
            append("This indicator reflects listed granted permissions and enabled special access. It is not a malware verdict.\n\n")
            append("Sensitive permissions:\n$permissionText\n\n")
            append("Special access:\n$specialText\n\n")
            append("A permission or special-access grant does not prove that the application used it or transmitted data.")
        }
        AlertDialog.Builder(this)
            .setTitle(app.appName)
            .setMessage(message)
            .setPositiveButton("App settings") { _, _ -> openAppSettings(app.packageName) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun renderProtect() {
        content.addView(sectionTitle("Network protection"))
        content.addView(infoCard(
            when {
                !firewallActive() -> "Local firewall inactive"
                !firewallRulesMatch() -> "Firewall active · rules need updating"
                else -> "Local firewall active"
            },
            "Aegiscope uses Android VpnService as a local, drop-only tunnel. Only selected applications are routed into it. Their packets are discarded; other applications are not intentionally routed through this tunnel.",
            if (firewallActive()) TEAL else AMBER
        ))
        content.addView(label("Selected applications: ${blockedPackages.size}", 15, Color.WHITE, true))
        if (blockedPackages.isEmpty()) {
            content.addView(label("No applications selected. Go to Apps and enable Block for the applications you want to restrict.", 13, MUTED))
        } else {
            blockedPackages.forEach { packageName ->
                val name = apps.firstOrNull { it.packageName == packageName }?.appName ?: packageName
                content.addView(label("• $name", 13, MUTED))
            }
        }
        actionButton("Enable firewall for selected apps") { prepareFirewall() }
        actionButton("Stop firewall") { stopFirewall() }
        val error = getSharedPreferences(OfflineVpnService.PREFS, MODE_PRIVATE)
            .getString(OfflineVpnService.KEY_ERROR, "").orEmpty()
        if (error.isNotBlank()) {
            content.addView(infoCard("Last firewall message", error, AMBER))
        }
        content.addView(sectionTitle("Important"))
        content.addView(label("When active, packets from selected applications are intentionally discarded. Those applications will lose network connectivity. Aegiscope does not forward their traffic to a remote VPN server.", 13, MUTED))
        content.addView(label("Test this feature carefully on your device. Android VPN behaviour, IPv6 routing, app exclusions and OEM background restrictions can vary.", 13, MUTED))
    }

    private fun renderSettings() {
        content.addView(sectionTitle("Settings"))
        content.addView(infoCard("Aegiscope 0.1.0", "Android application intelligence, privacy assessment and local network firewall.", TEAL))
        content.addView(sectionTitle("Privacy"))
        content.addView(label("Application inventory and assessment are processed locally on this device. This build contains no analytics, account system or remote inventory upload.", 14, MUTED))
        content.addView(sectionTitle("Methodology"))
        content.addView(label("AI identification uses exact package records and conservative name/package heuristics. A known package match does not verify the publisher. AI features embedded in otherwise unrelated apps may not be detectable.", 13, MUTED))
        content.addView(label("Privacy exposure is based on selected sensitive permissions currently granted and special-access indicators exposed by Android. It does not establish misuse or data exfiltration.", 13, MUTED))
        actionButton("Rescan installed applications") {
            apps = scanner.scanInstalledApps()
            toast("Assessment refreshed for ${apps.size} applications.")
            render()
        }
    }

    private fun prepareFirewall() {
        if (blockedPackages.isEmpty()) {
            toast("Select at least one application to block.")
            return
        }
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            launchFirewall()
        }
    }

    private fun launchFirewall() {
        val intent = Intent(this, OfflineVpnService::class.java).apply {
            action = OfflineVpnService.ACTION_START
            putStringArrayListExtra(
                OfflineVpnService.EXTRA_BLOCKED_PACKAGES,
                ArrayList(blockedPackages)
            )
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(this, intent)
            } else {
                startService(intent)
            }
            toast("Firewall start requested. Check the persistent notification and status.")
        } catch (error: Exception) {
            toast("Unable to start firewall: ${error.message}")
        }
        content.postDelayed({ if (currentTab == "Protect") render() }, 800)
    }

    private fun stopFirewall() {
        startService(Intent(this, OfflineVpnService::class.java).apply {
            action = OfflineVpnService.ACTION_STOP
        })
        toast("Firewall stop requested.")
        content.postDelayed({ if (currentTab == "Protect") render() }, 500)
    }

    private fun firewallActive(): Boolean =
        getSharedPreferences(OfflineVpnService.PREFS, MODE_PRIVATE)
            .getBoolean(OfflineVpnService.KEY_ACTIVE, false)

    private fun firewallRulesMatch(): Boolean {
        val active = getSharedPreferences(OfflineVpnService.PREFS, MODE_PRIVATE)
            .getStringSet(OfflineVpnService.KEY_ACTIVE_PACKAGES, emptySet()).orEmpty()
        return active == blockedPackages
    }

    private fun openAppSettings(packageName: String) {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        })
    }

    private fun statCard(title: String, value: String): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(8), dp(8))
            setBackgroundColor(CARD)
        }
        box.addView(label(title, 10, MUTED, true))
        box.addView(label(value, 27, Color.WHITE, true))
        return box
    }

    private fun infoCard(title: String, description: String, accent: Int): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundColor(CARD)
        }
        box.addView(label(title, 16, accent, true))
        box.addView(label(description, 13, Color.LTGRAY))
        return box
    }

    private fun sectionTitle(text: String): TextView =
        label(text, 19, Color.WHITE, true).apply {
            setPadding(0, dp(15), 0, dp(8))
        }

    private fun label(text: String, size: Int, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(3))
        }

    private fun actionButton(text: String, action: () -> Unit) {
        val button = Button(this).apply {
            this.text = text
            isAllCaps = false
            setOnClickListener { action() }
        }
        content.addView(button, marginParams(bottom = 6))
    }

    private fun marginParams(bottom: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(bottom)
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        private val TEAL = Color.rgb(91, 222, 211)
        private val AMBER = Color.rgb(242, 181, 87)
        private val MUTED = Color.rgb(164, 181, 194)
        private val CARD = Color.rgb(28, 43, 57)
    }
}
