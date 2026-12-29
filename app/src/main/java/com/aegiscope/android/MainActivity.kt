package com.aegiscope.android

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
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
import android.text.InputType
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : AppCompatActivity() {
    private lateinit var scanner: AppScanner
    private lateinit var content: LinearLayout
    private lateinit var pageScroll: ScrollView
    private var apps: List<AppInfo> = emptyList()
    private var appsLoading = false
    private val blocked = linkedSetOf<String>()
    private val monitored = linkedSetOf<String>()
    private val iconCache = java.util.concurrent.ConcurrentHashMap<String, Drawable>()
    private val iconLoader = java.util.concurrent.Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "Aegiscope-IconLoader").apply { isDaemon = true } }
    private var tab = "Home"
    private var protectionSection = "Protect"
    private var query = ""
    private var filter = "All"
    private var protectQuery = ""
    private var protectFilter = "All apps"
    private var monitorQuery = ""
    private var monitorFilter = "All apps"
    private var emergencyModeRequested = false
    private var monitorModeRequested = false
    private val prefs by lazy { getSharedPreferences("aegiscope_settings", MODE_PRIVATE) }
    private val brandTypeface by lazy { ResourcesCompat.getFont(this, R.font.inter_variable) ?: Typeface.DEFAULT }

    private val iocCsvPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importIocCsv(uri)
    }

    private val monitorDiagnosticsExporter = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            try {
                val source = File(filesDir, MonitorDiagnostics.FILE_NAME)
                val serviceState = getSharedPreferences(OfflineVpnService.PREFS, MODE_PRIVATE)
                val lastErrorPresent = serviceState.getString(OfflineVpnService.KEY_ERROR, "").orEmpty().isNotBlank()
                contentResolver.openOutputStream(uri)?.use { output ->
                    val header = buildString {
                        append("Aegiscope monitor diagnostics\n")
                        append("app_version=${BuildConfig.VERSION_NAME}\n")
                        append("monitor_active=${serviceState.getBoolean(OfflineVpnService.KEY_ACTIVE, false)}\n")
                        append("mode=${serviceState.getString(OfflineVpnService.KEY_MODE, "OFF")}\n")
                        append("last_error_present=$lastErrorPresent (details omitted for privacy)\n")
                        append("--- local lifecycle events ---\n")
                    }
                    output.write(header.toByteArray())
                    if (source.exists()) source.inputStream().use { input -> input.copyTo(output) }
                    else output.write("No monitor lifecycle events were recorded by this installation.\n".toByteArray())
                } ?: throw IllegalStateException("Unable to open the selected export destination.")
                toast("Local monitor diagnostics exported.")
            } catch (error: Exception) {
                toast("Unable to export diagnostics: ${error.message ?: "file error"}")
            }
        }
    }

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) {
            if (monitorModeRequested) startMonitor() else startFirewall(emergencyModeRequested)
        } else {
            monitorModeRequested = false
            toast("VPN permission was not granted.")
        }
        render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = SURFACE
        window.navigationBarColor = SURFACE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        scanner = AppScanner(this)
        blocked.addAll(prefs.getStringSet("blocked_packages", emptySet()).orEmpty())
        monitored.addAll(prefs.getStringSet("monitored_packages", emptySet()).orEmpty())
        apps = emptyList()
        appsLoading = true
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            clipToPadding = false
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(0, bars.top, 0, 0)
            insets
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(13)); setBackgroundColor(SURFACE)
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val logo = ImageView(this).apply { setImageResource(R.drawable.ic_aegiscope); scaleType = ImageView.ScaleType.FIT_CENTER }
        brand.addView(logo, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(11) })
        val brandText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brandText.addView(label("AEGISCOPE", 20, TEAL, true))
        brandText.addView(label("APPLICATION INTELLIGENCE  ·  PRIVACY  ·  PROTECTION", 9, MUTED, true))
        brandText.addView(label("BY 0SN1S.IN", 9, TEAL, true))
        brand.addView(brandText)
        header.addView(brand)
        root.addView(header)
        pageScroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        pageScroll.setOnScrollChangeListener { view: View, _, scrollY, _, _ ->
            val scrollContainer = view as ScrollView
            val child = scrollContainer.getChildAt(0) ?: return@setOnScrollChangeListener
            if (scrollY + scrollContainer.height >= child.height - dp(180)) {
                content.findViewWithTag<View>("load_more_rows")?.performClick()
            }
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Keep the final card and wrapped labels clear of the fixed bottom navigation.
            setPadding(dp(17), dp(16), dp(17), dp(52))
        }
        pageScroll.addView(content)
        root.addView(pageScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(dp(6), dp(4), dp(6), dp(4)); setBackgroundColor(SURFACE); tag = "bottom_nav"
            minimumHeight = dp(76)
        }
        root.addView(nav)
        setContentView(root)
        val bottomNav = root.findViewWithTag<LinearLayout>("bottom_nav")
        ViewCompat.setOnApplyWindowInsetsListener(bottomNav) { view, insets ->
            val bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            view.setPadding(dp(6), dp(4), dp(6), dp(4) + bottom)
            insets
        }
        render()
        // Populate the app inventory before starting optional feed/database syncs.
        // Those syncs may download large datasets and must never delay app selection.
        Thread({
            val scannedApps = scanner.scanInstalledApps()
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    apps = scannedApps
                    appsLoading = false
                    render()
                }
            }
        }, "Aegiscope-AppInventory").apply {
            isDaemon = true
            start()
        }
        Thread({
            runCatching { IocFeedRefreshScheduler.schedule(applicationContext) }
            runCatching { IpIntelScheduler.schedule(applicationContext) }
            val intelPrefs = getSharedPreferences("aegiscope_ipintel_settings", MODE_PRIVATE)
            if (!intelPrefs.getBoolean("initial_sync_queued", false)) {
                runCatching {
                    IpIntelScheduler.refreshInitial(applicationContext)
                    intelPrefs.edit().putBoolean("initial_sync_queued", true).commit()
                }
            }
            val feedPrefs = getSharedPreferences("aegiscope_ioc_settings", MODE_PRIVATE)
            if (!feedPrefs.getBoolean("initial_feed_sync_queued", false)) {
                runCatching {
                    IocFeedRefreshScheduler.refreshNow(applicationContext)
                    feedPrefs.edit().putBoolean("initial_feed_sync_queued", true).commit()
                }
            }
        }, "Aegiscope-InitialDataSync").apply {
            isDaemon = true
            start()
        }
    }

    private var lastShownEvent: Any? = null
    private val monitorRefresh = object : Runnable {
        override fun run() {
            val newest = NetworkEventStore.snapshot(1).lastOrNull()
            // Redraw only for new events, and never while the user is typing.
            if (tab == "Protect" && protectionSection == "Monitor" &&
                newest !== lastShownEvent && currentFocus !is android.widget.EditText
            ) {
                lastShownEvent = newest
                val scroller = pageScroll
                val y = scroller?.scrollY ?: 0
                render()
                scroller?.post { scroller.scrollTo(0, y) }
            }
            content.postDelayed(this, 2_000)
        }
    }

    override fun onPause() {
        content.removeCallbacks(monitorRefresh)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        content.removeCallbacks(monitorRefresh)
        content.post(monitorRefresh)
        // Do not rescan hundreds of packages on every return to the foreground.
        // Inventory refresh is explicit via the Rescan action in App Intelligence.
    }

    private fun render() {
        content.removeAllViews()
        when (tab) {
            "Home" -> home()
            "Apps" -> appInventory()
            "Privacy" -> privacyOverview()
            "Protect" -> if (protectionSection == "Monitor") monitorScreen() else protect()
            "IOC Feeds" -> iocFeeds()
            "About" -> about()
            else -> settings()
        }
        val nav = (content.parent?.parent as? ViewGroup)?.findViewWithTag<LinearLayout>("bottom_nav") ?: return
        nav.removeAllViews()
        listOf("Home" to "⌂", "Apps" to "▦", "Privacy" to "◉", "Protect" to "⬡", "Settings" to "⚙").forEach { pair ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = rounded(if (tab == pair.first || ((tab == "About" || tab == "IOC Feeds") && pair.first == "Settings")) TEAL_DARK else Color.TRANSPARENT, 16)
                setPadding(dp(3), dp(3), dp(3), dp(3))
                minimumHeight = dp(66)
                setOnClickListener { tab = pair.first; render() }
            }
            item.addView(label(pair.second, 21, if (tab == pair.first || ((tab == "About" || tab == "IOC Feeds") && pair.first == "Settings")) TEAL else MUTED, true).apply { gravity = Gravity.CENTER })
            item.addView(label(if (pair.first == "Apps") "Intelligence" else pair.first, 10, if (tab == pair.first || (tab == "About" || tab == "IOC Feeds") && pair.first == "Settings") TEAL else MUTED, tab == pair.first || (tab == "About" || tab == "IOC Feeds") && pair.first == "Settings").apply { gravity = Gravity.CENTER; maxLines = 1 })
            nav.addView(item, LinearLayout.LayoutParams(0, dp(66), 1f))
        }
    }

    private fun home() {
        val known = apps.count { it.aiStatus == AiStatus.IDENTIFIED }
        val probable = apps.count { it.aiStatus == AiStatus.PROBABLE }
        val sensitive = apps.count { it.grantedPermissions.isNotEmpty() || it.specialAccess.any { access -> access.enabled } }
        content.addView(label("APPLICATION INTELLIGENCE.\nPRIVACY. CONTROL.", 25, WHITE, true))
        content.addView(label("Understand what your apps may access, then review their permissions and network connectivity.", 14, MUTED))
        val hero = card()
        hero.addView(label("DEVICE OVERVIEW", 12, TEAL, true))
        hero.addView(label(if (appsLoading) "—" else apps.size.toString(), 43, WHITE, true))
        hero.addView(label(
            if (appsLoading) "Scanning installed applications. Counts will appear when the scan finishes."
            else "Applications discovered on this device",
            13, MUTED
        ))
        if (appsLoading) {
            hero.addView(info("Application inventory loading", "Aegiscope is reviewing installed application records. This is not a zero-app result.", MUTED), params(8, 0))
        } else {
            val metrics = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            metric(metrics, "Known AI", known)
            metric(metrics, "Probable AI", probable)
            metric(metrics, "Apps with access", sensitive)
            hero.addView(metrics)
        }
        primary(hero, "Explore application intelligence") { tab = "Apps"; render() }
        secondary(hero, "Review privacy access") { tab = "Privacy"; render() }
        content.addView(hero, params(14, 16))
        content.addView(section("NETWORK PROTECTION"))
        val on = active()
        val mode = prefs.getString(OfflineVpnService.KEY_MODE, "OFF").orEmpty()
        val status = card()
        status.addView(label(
            when (mode) {
                "MONITOR" -> "●  App network monitoring active"
                "FIREWALL" -> "●  Network blocking active"
                else -> "○  VPN protection inactive"
            }, 18, if (on) TEAL else AMBER, true
        ))
        status.addView(label(
            when (mode) {
                "MONITOR" -> "Aegiscope is forwarding selected-app traffic and recording visible connection and DNS metadata."
                "FIREWALL" -> "Aegiscope is blocking network traffic for selected applications."
                else -> "Select apps to monitor or restrict in Network protection."
            }, 13, MUTED
        ))
        secondary(status, "Open network protection") { tab = "Protect"; protectionSection = if (mode == "MONITOR") "Monitor" else "Protect"; render() }
        content.addView(status)
        content.addView(section("ABOUT THE ASSESSMENT"))
        note("AI classification uses package records and heuristics; it does not verify publisher identity.")
        note("A permission grant indicates capability, not proof of use or data transmission.")
        note("Privacy access indicators are explanatory and are not malware verdicts.")
    }

    private fun metric(parent: LinearLayout, title: String, value: Int) {
        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(5), dp(9), dp(5), dp(9)); background = rounded(BG, 13) }
        v.addView(label(value.toString(), 22, WHITE, true).apply { gravity = Gravity.CENTER })
        v.addView(label(title, 10, MUTED).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            minLines = 2
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        parent.addView(v, LinearLayout.LayoutParams(0, dp(82), 1f).apply { marginEnd = dp(5) })
    }

    private fun appInventory() {
        content.addView(label("YOUR APPS", 22, WHITE, true))
        content.addView(row(label(
            if (appsLoading) "Scanning installed applications…" else apps.size.toString() + " applications discovered",
            12, MUTED
        ), actionText("Rescan") {
            if (!appsLoading) {
                appsLoading = true
                render()
                Thread({
                    val scannedApps = scanner.scanInstalledApps()
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            apps = scannedApps
                            appsLoading = false
                            render()
                        }
                    }
                }, "Aegiscope-AppRescan").apply { isDaemon = true; start() }
            }
        }))
        val intelligence = card()
        intelligence.addView(label("THREAT INTELLIGENCE", 12, TEAL, true))
        intelligence.addView(label("Review locally stored indicators, community feed status and update history.", 12, MUTED))
        secondary(intelligence, "Open threat-feed settings") { tab = "IOC Feeds"; render() }
        content.addView(intelligence, params(10, 8))
        val search = EditText(this).apply {
            hint = "Search apps or package names"; setSingleLine(true)
            setTextColor(WHITE); setHintTextColor(MUTED); textSize = 14f
            setPadding(dp(15), dp(12), dp(15), dp(12)); background = rounded(CARD, 16)
            setText(query)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { query = s?.toString().orEmpty(); rows() }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        content.addView(search, params(12, 12))
        content.addView(section("FILTER APPLICATIONS"))
        val filters = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        listOf("All", "AI apps", "Likely AI", "ML components", "Not identified").forEach { f ->
            val chip = actionText(if (f == "ML components") "ML\nComponents" else f) { filter = f; render() }.apply {
                textSize = 11f
                maxLines = 2
                minLines = if (f == "ML components") 2 else 1
                includeFontPadding = false
                gravity = Gravity.CENTER
                setLineSpacing(0f, 1f)
                background = rounded(if (filter == f) TEAL_DARK else CARD, 14)
            }
            filters.addView(chip, LinearLayout.LayoutParams(dp(88), dp(50)).apply { marginEnd = dp(6) })
        }
        content.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(filters)
        })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "app_rows" }
        content.addView(list, params(12, 0))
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
                "ML components" -> it.aiStatus == AiStatus.ML_COMPONENTS
                "Not identified" -> it.aiStatus == AiStatus.UNKNOWN
                else -> true
            }
        }
        list.addView(label(found.size.toString() + " RESULTS", 11, MUTED, true).apply { setPadding(0, dp(12), 0, dp(7)) })
        addBatchedRows(list, found, 32, 8) { appInventoryCard(it) }
        if (found.isEmpty()) list.addView(info("No matching applications", "Try a different search or classification filter.", MUTED))
    }

    private fun appInventoryCard(app: AppInfo): LinearLayout {
        val item = card()
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(appIcon(app.packageName), LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) })
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        names.addView(label(app.appName, 15, WHITE, true))
        names.addView(label(app.packageName, 10, MUTED))
        val tagLine = (when (app.aiStatus) { AiStatus.IDENTIFIED -> "KNOWN AI APP"; AiStatus.PROBABLE -> "PROBABLE AI"; AiStatus.ML_COMPONENTS -> "AI/ML COMPONENTS"; AiStatus.UNKNOWN -> "NOT IDENTIFIED" }) +
            "  ·  " + (if (app.isSystemApp) "SYSTEM APP" else "USER APP")
        names.addView(label(tagLine, 10, if (app.aiStatus == AiStatus.IDENTIFIED) TEAL else MUTED, true))
        top.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(label("›", 24, TEAL, true))
        item.addView(top)
        item.addView(label(app.grantedPermissions.size.toString() + " sensitive permissions granted  ·  Exposure " + app.exposureScore + "/100", 11, MUTED).apply { setPadding(0, dp(8), 0, dp(3)) })
        item.setOnClickListener { assess(app) }
        return item
    }

    private fun appIcon(packageName: String): ImageView = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(5), dp(5), dp(5), dp(5))
        background = rounded(SURFACE, 13)
        tag = packageName
        setImageDrawable(getDrawable(android.R.drawable.sym_def_app_icon))
        val cached = iconCache[packageName]
        if (cached != null) {
            setImageDrawable(cached.constantState?.newDrawable(resources)?.mutate() ?: cached)
        } else {
            // PackageManager resource lookup can block. Load icons away from the UI thread.
            iconLoader.execute {
                val loaded = runCatching { packageManager.getApplicationIcon(packageName) }.getOrNull()
                if (loaded != null) {
                    iconCache[packageName] = loaded
                    post { if (tag == packageName) setImageDrawable(loaded.constantState?.newDrawable(resources)?.mutate() ?: loaded) }
                }
            }
        }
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
        ).setPositiveButton("Data usage") { _, _ -> showAppDataUsage(app) }
            .setNeutralButton("Android app settings") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply { data = Uri.fromParts("package", app.packageName, null) })
            }.setNegativeButton("Close", null).show()
    }

    private fun showAppDataUsage(app: AppInfo) {
        if (!AppDataUsageReader.hasUsageAccess(this)) {
            AlertDialog.Builder(this)
                .setTitle("Usage Access required")
                .setMessage("Allow Aegiscope to access usage data in Android Settings. This lets it read OS-reported per-app Wi-Fi and mobile data totals for the last 30 days.")
                .setPositiveButton("Open Usage Access settings") { _, _ ->
                    try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                    catch (_: Exception) { toast("Usage Access settings are unavailable on this device.") }
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Data usage · " + app.appName)
            .setMessage("Reading Android network statistics for the last 30 days…")
            .setPositiveButton("Close", null)
            .create()
        dialog.show()
        val end = System.currentTimeMillis()
        val start = end - 30L * 24L * 60L * 60L * 1000L
        Thread {
            val usage = AppDataUsageReader.read(this, app.packageName, start, end)
            runOnUiThread {
                if (!isFinishing && dialog.isShowing) {
                    val wifi = usage?.wifiBytes?.let { AppDataUsageReader.formatBytes(it) } ?: "Unavailable"
                    val mobile = usage?.mobileBytes?.let { AppDataUsageReader.formatBytes(it) } ?: "Unavailable"
                    dialog.setMessage(
                        "Period: Last 30 days\n\nWi-Fi data: $wifi\nMobile data: $mobile\n\n" +
                        "Source: Android NetworkStats. Values may be delayed or rounded by Android and are not real-time. " +
                        "They show traffic volume attributed to this app, not destination, content, or whether sensitive information was transmitted."
                    )
                }
            }
        }.start()
    }

    private fun privacyOverview() {
        val withPermissions = apps.count { it.grantedPermissions.isNotEmpty() }
        val withSpecial = apps.count { app -> app.enabledSpecialAccess.isNotEmpty() }
        val elevated = apps.count { it.exposureScore >= 40 }
        content.addView(label("PRIVACY INTELLIGENCE", 22, WHITE, true))
        content.addView(label("Understand the access requested and currently granted to installed applications.", 13, MUTED))
        val summary = card()
        summary.addView(label("ACCESS OVERVIEW", 12, TEAL, true))
        val metrics = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        metric(metrics, "Apps · permissions", withPermissions)
        metric(metrics, "Apps · special access", withSpecial)
        metric(metrics, "Elevated apps", elevated)
        summary.addView(metrics)
        content.addView(summary, params(12, 12))
        content.addView(section("HOW TO INTERPRET THIS"))
        note("Declared permissions describe requested capabilities. Granted permissions indicate current Android grant state.")
        note("Special access is assessed separately and may vary by Android version and device manufacturer.")
        note("The access-footprint score is an explainable indicator, not a malware verdict or evidence of data collection.")
        content.addView(section("APPLICATION ACCESS REVIEW"))
        val search = EditText(this).apply {
            hint = "Search applications"; setSingleLine(true); textSize = 13f
            setTextColor(WHITE); setHintTextColor(MUTED); setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(CARD, 14)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { 
                    val list = content.findViewWithTag<LinearLayout>("privacy_rows") ?: return
                    fillPrivacyRows(list, s?.toString().orEmpty())
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        content.addView(search, params(8, 8))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "privacy_rows" }
        content.addView(list)
        fillPrivacyRows(list, "")
    }

    private fun fillPrivacyRows(list: LinearLayout, query: String) {
        list.removeAllViews()
        val found = apps.filter { app ->
            (app.appName.contains(query, true) || app.packageName.contains(query, true)) &&
            (app.grantedPermissions.isNotEmpty() || app.enabledSpecialAccess.isNotEmpty())
        }.sortedByDescending { it.exposureScore }
        list.addView(label("${found.size} APPLICATIONS WITH SENSITIVE ACCESS", 10, MUTED, true).apply { setPadding(0, dp(7), 0, dp(7)) })
        addBatchedRows(list, found, 28, 6) { app ->
            val item = card()
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            line.addView(appIcon(app.packageName), LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) })
            val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            details.addView(label(app.appName, 14, WHITE, true).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            details.addView(label("${app.grantedPermissions.size} granted · ${app.enabledSpecialAccess.size} special access", 10, MUTED).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            line.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            line.addView(label("${app.exposureScore}/100  ›", 11, if (app.exposureScore >= 40) AMBER else TEAL, true))
            item.addView(line)
            item.setOnClickListener { assess(app) }
            item
        }
        if (found.isEmpty()) list.addView(info("No matching access findings", "Try another search. Applications without reviewed sensitive access are not listed here.", MUTED))
    }

    private fun addProtectionSubnav() {
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; background = rounded(SURFACE, 14); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        val protectTab = actionText("Protect") { protectionSection = "Protect"; render() }.apply {
            background = rounded(if (protectionSection == "Protect") TEAL_DARK else Color.TRANSPARENT, 11)
            setTextColor(if (protectionSection == "Protect") TEAL else MUTED)
        }
        val monitorTab = actionText("Monitor") { protectionSection = "Monitor"; render() }.apply {
            background = rounded(if (protectionSection == "Monitor") TEAL_DARK else Color.TRANSPARENT, 11)
            setTextColor(if (protectionSection == "Monitor") TEAL else MUTED)
        }
        tabs.addView(protectTab, LinearLayout.LayoutParams(0, dp(42), 1f))
        tabs.addView(monitorTab, LinearLayout.LayoutParams(0, dp(42), 1f))
        content.addView(tabs, params(8, 12))
    }

    private fun protect() {
        content.addView(label("NETWORK PROTECTION", 22, WHITE, true))
        addProtectionSubnav()
        val prefsNow = getSharedPreferences(OfflineVpnService.PREFS, MODE_PRIVATE)
        val on = active()
        val mode = prefsNow.getString(OfflineVpnService.KEY_MODE, "OFF").orEmpty()
        val emergencyOn = prefsNow.getBoolean(OfflineVpnService.KEY_EMERGENCY, false)
        val status = card()
        val statusTitle = when (mode) {
            "MONITOR" -> "◉  APP NETWORK MONITOR ACTIVE"
            "FIREWALL" -> if (emergencyOn) "◈  EMERGENCY BLOCK-ALL" else "◈  SELECTIVE NETWORK BLOCKING"
            else -> "○  NETWORK PROTECTION INACTIVE"
        }
        val statusText = when (mode) {
            "MONITOR" -> "Selected apps are being forwarded through the local monitor. Connection metadata and visible DNS activity are recorded on this device."
            "FIREWALL" -> if (emergencyOn) "Emergency mode is active; routed application packets are discarded."
                else "Selected applications are blocked from network access. Other apps are not selected for blocking."
            else -> "Start monitoring or selectively block network access for chosen applications."
        }
        status.addView(label(statusTitle, 12, if (mode == "MONITOR") TEAL else if (emergencyOn) AMBER else MUTED, true))
        status.addView(label(if (on) "Active · $mode" else "Inactive", 20, if (on) TEAL else AMBER, true))
        status.addView(label(statusText, 13, MUTED))
        content.addView(status, params(8, 10))
        if (mode == "MONITOR" && on) {
            info("Monitoring is active", "Use the Monitor section to manage or stop the monitoring session. Blocking controls are unavailable while monitoring is active.", TEAL).also { card ->
                secondary(card, "Open Monitor controls") { protectionSection = "Monitor"; render() }
                content.addView(card, params(8, 10))
            }
        } else {
            actionPair(
                content,
                if (on && mode == "FIREWALL") "Apply block rules" else "Start protection",
                blocked.isNotEmpty(),
                { prepareFirewall() },
                if (on && emergencyOn) "Stop block-all" else "Stop protection",
                on && mode == "FIREWALL",
                { stopFirewall() }
            )
        }

        val emergency = card()
        emergency.addView(label("EMERGENCY MODE", 13, AMBER, true))
        emergency.addView(label("Block network access for all other applications", 15, WHITE, true))
        emergency.addView(label("This can interrupt internet access across the device, including messaging, browsing and background services. Aegiscope remains available to stop protection and update threat feeds.", 12, MUTED))
        secondary(emergency, "Activate emergency block-all") { confirmEmergencyMode() }
        content.addView(emergency, params(0, 14))

        content.addView(row(label("SELECT APPS TO BLOCK", 12, TEAL, true),
            label(blocked.size.toString() + " selected", 12, MUTED, true)))
        content.addView(label("Block network access for selected applications.", 12, MUTED))
        val search = EditText(this).apply {
            hint = "Find an app to block"; setSingleLine(true); textSize = 13f
            setTextColor(WHITE); setHintTextColor(MUTED); setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(CARD, 14); setText(protectQuery)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { protectQuery = s?.toString().orEmpty(); refreshProtectionRows() }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        content.addView(search, params(10, 8))
        val filters = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("All apps", "AI apps", "Selected").forEach { f ->
            val chip = actionText(f) { protectFilter = f; render() }
            chip.textSize = 11f
            chip.background = rounded(if (protectFilter == f) TEAL_DARK else CARD, 18)
            filters.addView(chip, LinearLayout.LayoutParams(0, dp(37), 1f).apply { marginEnd = dp(5) })
        }
        content.addView(filters)
        val bulk = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bulk.addView(actionText("Select visible") {
            blocked.addAll(visibleProtectionApps().map { it.packageName })
            prefs.edit().putStringSet("blocked_packages", blocked.toSet()).apply()
            render()
        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(5) })
        bulk.addView(actionText("Clear visible") {
            blocked.removeAll(visibleProtectionApps().map { it.packageName }.toSet())
            prefs.edit().putStringSet("blocked_packages", blocked.toSet()).apply()
            render()
        }, LinearLayout.LayoutParams(0, dp(38), 1f))
        content.addView(bulk, params(7, 2))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "protect_rows" }
        content.addView(list, params(10, 0))
        fillProtectionRows(list)
        val modeCard = card()
        modeCard.addView(label("BLOCKING MODE", 12, TEAL, true))
        modeCard.addView(label("Selected applications only", 15, WHITE, true))
        modeCard.addView(label("Only the applications selected above are routed into the local drop-only firewall. Other applications are not added to the tunnel.", 12, MUTED))
        content.addView(modeCard, params(12, 10))

        val error = prefsNow.getString(OfflineVpnService.KEY_ERROR, "").orEmpty()
        if (error.isNotBlank()) content.addView(info("Network protection message", error, AMBER), params(8, 0))
    }


    private var monitorInventoryExpanded = false
    private var monitorEventFilter = "All"

    private fun monitorScreen() {
        content.addView(label("NETWORK MONITORING", 22, WHITE, true))
        addProtectionSubnav()
        val prefsNow = getSharedPreferences(OfflineVpnService.PREFS, MODE_PRIVATE)
        val on = active()
        val mode = prefsNow.getString(OfflineVpnService.KEY_MODE, "OFF").orEmpty()
        val monitorActive = on && mode == "MONITOR"
        val events = NetworkEventStore.snapshot(2500)
        val matches = events.filter { it.type == NetworkEventType.IOC_MATCH }
        val connections = events.count {
            it.type == NetworkEventType.CONNECTION_ATTEMPT_OBSERVED ||
                it.type == NetworkEventType.CONNECTION_ESTABLISHED ||
                it.type == NetworkEventType.DATAGRAM_OBSERVED
        }
        val dns = events.count {
            it.type == NetworkEventType.DNS_QUERY_OBSERVED ||
                it.type == NetworkEventType.DNS_RESPONSE_OBSERVED
        }
        val connectionEvents = events.filter {
            it.type == NetworkEventType.CONNECTION_ATTEMPT_OBSERVED ||
                it.type == NetworkEventType.CONNECTION_ESTABLISHED ||
                it.type == NetworkEventType.DATAGRAM_OBSERVED
        }
        val uidAttributedEvents = connectionEvents.count { it.uid != null }
        val unidentifiedEvents = connectionEvents.count { it.uid == null }
        val sharedUidEvents = connectionEvents.count {
            it.attributionConfidence == AttributionConfidence.SHARED_UID
        }
        val selectedApps = apps.filter { it.packageName in monitored && it.packageName != packageName }
            .sortedBy { it.appName.lowercase() }

        val status = card()
        status.addView(label(
            if (monitorActive) "●  PASSIVE MONITOR ACTIVE" else "○  MONITOR INACTIVE",
            12, if (monitorActive) TEAL else MUTED, true
        ))
        status.addView(label(
            if (monitorActive) "Selected app traffic is forwarded while visible connection and DNS metadata is observed. Blocking is not enabled in this mode."
            else "Select applications and start passive monitoring. If an app loses connectivity, stop monitoring immediately.",
            13, MUTED
        ))
        status.addView(label(
            "Country identification uses an offline IPv4 allocation database. Results are approximate network-location estimates; private, reserved, IPv6 and unlisted addresses show no country. The database is packaged with the app and no observed IP is sent anywhere.",
            11, MUTED
        ))
        status.addView(label(
            "Monitor currently forwards IPv4 only. IPv6 traffic is not forwarded; IPv6-only services and IPv6 IOC matches are unavailable until IPv6 forwarding is validated.",
            12, AMBER
        ))
        content.addView(status, params(8, 8))
        actionPair(
            content,
            if (monitorActive) "Apply selection" else "Start monitoring",
            monitored.isNotEmpty(),
            { prepareMonitor() },
            "Stop monitoring",
            monitorActive,
            { stopFirewall() }
        )

        // Keep app selection immediately below the monitor controls so users never
        // need to scroll past a growing event history to change the monitored set.
        content.addView(row(
            label("MANAGE MONITORED APPS", 12, TEAL, true),
            actionText(if (monitorInventoryExpanded) "Hide list  ▴" else "Show list  ▾") {
                monitorInventoryExpanded = !monitorInventoryExpanded
                render()
            }
        ), params(12, 5))
        if (monitorInventoryExpanded) {
            content.addView(label(
                "Choose apps here. Changes are applied to the VPN when you tap Apply selection or Start monitoring.",
                11, MUTED
            ))
            content.addView(row(
                label("SELECT APPS TO MONITOR", 11, TEAL, true),
                label(monitored.size.toString() + " selected", 11, MUTED, true).apply { tag = "monitor_selected_count" }
            ), params(7, 0))
            val monitorSearch = EditText(this).apply {
                hint = "Find an app to monitor"
                setSingleLine(true)
                textSize = 13f
                setTextColor(WHITE)
                setHintTextColor(MUTED)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = rounded(CARD, 14)
                setText(monitorQuery)
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        monitorQuery = s?.toString().orEmpty()
                        refreshMonitoringRows()
                    }
                    override fun afterTextChanged(s: android.text.Editable?) {}
                })
            }
            content.addView(monitorSearch, params(7, 7))
            val monitorFilters = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            listOf("All apps", "AI apps", "Selected").forEach { filterName ->
                val chip = actionText(filterName) {
                    monitorFilter = filterName
                    render()
                }
                chip.textSize = 11f
                chip.background = rounded(if (monitorFilter == filterName) TEAL_DARK else CARD, 18)
                monitorFilters.addView(chip, LinearLayout.LayoutParams(0, dp(37), 1f).apply {
                    marginEnd = dp(5)
                })
            }
            content.addView(monitorFilters)
            val monitorBulk = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            monitorBulk.addView(actionText("Select visible") {
                monitored.addAll(visibleMonitoringApps().map { it.packageName })
                prefs.edit().putStringSet("monitored_packages", monitored.toSet()).apply()
                render()
            }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(5) })
            monitorBulk.addView(actionText("Clear visible") {
                monitored.removeAll(visibleMonitoringApps().map { it.packageName }.toSet())
                prefs.edit().putStringSet("monitored_packages", monitored.toSet()).apply()
                render()
            }, LinearLayout.LayoutParams(0, dp(38), 1f))
            content.addView(monitorBulk, params(7, 2))
            val monitorList = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                tag = "monitor_rows"
            }
            content.addView(monitorList, params(8, 0))
            fillMonitoringRows(monitorList)
        }

        content.addView(section("SESSION OVERVIEW"))
        val overview = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        metric(overview, "Selected apps", selectedApps.size)
        metric(overview, "Network events", events.size)
        metric(overview, "Threat matches", matches.size)
        content.addView(overview, params(0, 4))
        content.addView(label(
            connections.toString() + " connection events  ·  " + dns.toString() +
                " DNS events  ·  History is held in memory for this session",
            10, MUTED
        ))
        content.addView(label(
            "$uidAttributedEvents UID-attributed  ·  $unidentifiedEvents unidentified  ·  $sharedUidEvents shared-UID events",
            10, if (unidentifiedEvents > 0 || sharedUidEvents > 0) AMBER else MUTED
        ))

        content.addView(section("MONITORED APPLICATIONS"))
        if (selectedApps.isEmpty()) {
            content.addView(info(
                "No applications selected",
                "Open Manage monitored apps below and select one or more applications.",
                MUTED
            ))
        } else {
            selectedApps.forEach { app ->
                val appEvents = events.filter {
                    it.packageName == app.packageName || app.packageName in it.packageNames
                }
                val appMatches = appEvents.count { it.type == NetworkEventType.IOC_MATCH }
                val appConnections = appEvents.count {
                    it.type == NetworkEventType.CONNECTION_ATTEMPT_OBSERVED ||
                        it.type == NetworkEventType.CONNECTION_ESTABLISHED ||
                        it.type == NetworkEventType.DATAGRAM_OBSERVED
                }
                val appDns = appEvents.count {
                    it.type == NetworkEventType.DNS_QUERY_OBSERVED ||
                        it.type == NetworkEventType.DNS_RESPONSE_OBSERVED
                }
                val latest = appEvents.maxByOrNull { it.timestampEpochMillis }
                val item = card()
                val heading = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                heading.addView(appIcon(app.packageName), LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                    marginEnd = dp(10)
                })
                val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                names.addView(label(app.appName, 14, WHITE, true))
                names.addView(label(
                    if (latest == null) "Waiting for network activity"
                    else "Last activity " + android.text.format.DateFormat.format(
                        "HH:mm:ss", java.util.Date(latest.timestampEpochMillis)
                    ),
                    10, MUTED
                ))
                heading.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
                heading.addView(label(
                    if (appMatches > 0) appMatches.toString() + " THREAT" else "MONITORED",
                    10, if (appMatches > 0) AMBER else TEAL, true
                ))
                item.addView(heading)
                val counts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                metric(counts, "Connections", appConnections)
                metric(counts, "DNS", appDns)
                metric(counts, "Threat matches", appMatches)
                item.addView(counts)
                if (latest == null) {
                    item.addView(label("No events attributed to this app in the current session.", 11, MUTED))
                } else {
                    val recent = appEvents.asReversed().take(2).mapNotNull {
                        it.dnsName ?: it.destinationIp
                    }.distinct()
                    if (recent.isNotEmpty()) {
                        item.addView(label("Recent destinations: " + recent.joinToString(" · "), 10, MUTED))
                    }
                }
                item.setOnClickListener {
                    val details = if (appEvents.isEmpty()) {
                        "No events have been attributed to this app in the current session. Attribution may be unavailable for some traffic."
                    } else {
                        appEvents.asReversed().take(30).joinToString("\n\n") { event ->
                            val destination = event.indicatorValue ?: event.dnsName
                                ?: event.destinationIp ?: event.answerIps.joinToString().ifBlank {
                                    "Destination unavailable"
                                }
                            android.text.format.DateFormat.format(
                                "HH:mm:ss", java.util.Date(event.timestampEpochMillis)
                            ).toString() + " · " + event.type.name.replace('_', ' ') +
                                "\n" + destination +
                                (event.destinationCountryName?.let { "\nDestination country: $it (${event.destinationCountryCode})" } ?: "\nDestination country: unavailable") +
                                (event.destinationCity?.let { "\nCity: " + it + (event.destinationRegion?.let { region -> ", $region" } ?: "") } ?: "") +
                                (event.destinationAsn?.let { "\nASN: AS$it" + (event.destinationAsnOrganization?.let { org -> " · $org" } ?: "") } ?: "") +
                                "\n" + event.evidence +
                                "\nAttribution: " + event.attributionConfidence.name.replace('_', ' ')
                        }
                    }
                    AlertDialog.Builder(this)
                        .setTitle(app.appName + " · Network activity")
                        .setMessage(details)
                        .setPositiveButton("Close", null)
                        .show()
                }
                content.addView(item, params(0, 8))
            }
        }

        content.addView(section("RECENT NETWORK ACTIVITY"))
        val eventFilters = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("All", "Connections", "DNS", "Threats").forEach { filterName ->
            val chip = actionText(filterName) {
                monitorEventFilter = filterName
                render()
            }
            chip.background = rounded(if (monitorEventFilter == filterName) TEAL_DARK else CARD, 16)
            eventFilters.addView(chip, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                marginEnd = dp(5)
            })
        }
        content.addView(eventFilters, params(0, 6))
        val filteredEvents = events.asReversed().filter { event ->
            when (monitorEventFilter) {
                "Connections" -> event.type == NetworkEventType.CONNECTION_ATTEMPT_OBSERVED ||
                    event.type == NetworkEventType.CONNECTION_ESTABLISHED ||
                    event.type == NetworkEventType.DATAGRAM_OBSERVED
                "DNS" -> event.type == NetworkEventType.DNS_QUERY_OBSERVED ||
                    event.type == NetworkEventType.DNS_RESPONSE_OBSERVED
                "Threats" -> event.type == NetworkEventType.IOC_MATCH
                else -> true
            }
        }
        val recentEvents = filteredEvents.take(40)
        content.addView(label(
            recentEvents.size.toString() + " events shown · " + filteredEvents.size.toString() +
                " match this filter in the current session (maximum 2,500 retained)",
            10, MUTED
        ))
        if (recentEvents.isEmpty()) {
            content.addView(info(
                "No network activity recorded yet",
                "Start monitoring and use a selected application. Only metadata visible to the VPN engine can appear here.",
                MUTED
            ))
        } else {
            recentEvents.forEach { event ->
                val appText = event.packageName
                    ?: event.packageNames.joinToString().ifBlank {
                        if (event.uid != null) "UID " + event.uid + " · package unavailable"
                        else "Unidentified app"
                    }
                val destination = event.indicatorValue ?: event.dnsName
                    ?: event.destinationIp ?: event.answerIps.joinToString().ifBlank {
                        "Destination unavailable"
                    }
                val item = card()
                item.addView(label(
                    event.type.name.replace('_', ' '), 10,
                    if (event.type == NetworkEventType.IOC_MATCH) AMBER else TEAL, true
                ))
                item.addView(label(appText, 12, WHITE, true))
                item.addView(label(
                    destination + (event.destinationPort?.let { ":$it" } ?: ""),
                    11, MUTED
                ))
                if (event.destinationCountryName != null) {
                    item.addView(label(
                        "Destination country: " + event.destinationCountryName + " (" + event.destinationCountryCode + ")",
                        10, TEAL
                    ))
                } else if (event.destinationIp != null) {
                    item.addView(label("Destination country: unavailable for this address or database entry", 10, MUTED))
                }
                if (!event.destinationCity.isNullOrBlank()) item.addView(label("City: " + event.destinationCity + (event.destinationRegion?.let { ", $it" } ?: ""), 10, MUTED))
                if (event.destinationAsn != null) item.addView(label("ASN: AS" + event.destinationAsn + (event.destinationAsnOrganization?.let { " · $it" } ?: ""), 10, MUTED))
                item.addView(label(
                    android.text.format.DateFormat.format(
                        "HH:mm:ss", java.util.Date(event.timestampEpochMillis)
                    ).toString() + " · " +
                        event.attributionConfidence.name.replace('_', ' '),
                    9, MUTED
                ))
                if (event.type == NetworkEventType.IOC_MATCH) {
                    item.addView(label(
                        "Indicator: " + (event.indicatorType ?: "unknown") +
                            " · Source: " + (event.indicatorSource ?: "unspecified"),
                        10, AMBER
                    ))
                }
                item.addView(label(event.evidence, 10, MUTED))
                content.addView(item, params(5, 0))
            }
            secondary(content, "Clear session activity") {
                AlertDialog.Builder(this)
                    .setTitle("Clear network activity?")
                    .setMessage("This removes only the in-memory event history for this session. Threat data and downloaded feeds are not deleted.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Clear") { _, _ ->
                        NetworkEventStore.clear()
                        render()
                    }
                    .show()
            }
        }

        content.addView(section("THREAT INTELLIGENCE"))
        val iocSummary = runCatching {
            IocDatabase(this).use { database ->
                val count = database.loadActiveIndicators().size
                val feeds = database.feedStatuses()
                count.toString() + " active indicators · " + feeds.size + " local feed(s)"
            }
        }.getOrDefault("Local threat data unavailable")
        content.addView(info("LOCAL THREAT DATA", iocSummary, TEAL))
        secondary(content, "Manage threat intelligence feeds") {
            tab = "IOC Feeds"
            render()
        }
        content.addView(info(
            "Visibility limits",
            "Monitoring records destination IP/port and DNS names visible to the VPN engine. DNS over HTTPS, DNS over TLS and DNS over QUIC can hide query names; encrypted payloads are not decrypted. No TLS interception is performed.",
            AMBER
        ), params(0, 8))

        val error = prefsNow.getString(OfflineVpnService.KEY_ERROR, "").orEmpty()
        if (error.isNotBlank()) content.addView(info("Network monitor message", error, AMBER), params(8, 0))
    }

    private fun visibleMonitoringApps(): List<AppInfo> = apps.filter { app ->
        app.packageName != packageName &&
        (app.appName.contains(monitorQuery, true) || app.packageName.contains(monitorQuery, true)) &&
            when (monitorFilter) {
                "AI apps" -> app.aiStatus == AiStatus.IDENTIFIED || app.aiStatus == AiStatus.PROBABLE
                "Selected" -> app.packageName in monitored
                else -> true
            }
    }

    private fun refreshMonitoringRows() {
        val list = content.findViewWithTag<LinearLayout>("monitor_rows") ?: return
        fillMonitoringRows(list)
    }

    private fun fillMonitoringRows(list: LinearLayout) {
        list.removeAllViews()
        val found = visibleMonitoringApps().sortedWith(
            compareByDescending<AppInfo> { it.packageName in monitored }.thenBy { it.appName.lowercase() }
        )
        list.addView(label("${found.size} APPLICATIONS", 10, MUTED, true).apply { setPadding(0, dp(5), 0, dp(6)) })
        addBatchedRows(list, found, 32, 5) { app ->
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(7), dp(8), dp(7)); background = rounded(CARD, 14)
            }
            line.addView(appIcon(app.packageName), LinearLayout.LayoutParams(dp(39), dp(39)).apply { marginEnd = dp(10) })
            val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            names.addView(label(app.appName, 13, WHITE, true))
            names.addView(label(app.packageName, 9, MUTED))
            line.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
            val sw = Switch(this).apply {
                isChecked = app.packageName in monitored
                setOnCheckedChangeListener { _, checked ->
                    if (checked) monitored.add(app.packageName) else monitored.remove(app.packageName)
                    prefs.edit().putStringSet("monitored_packages", monitored.toSet()).apply()
                    content.findViewWithTag<TextView>("monitor_selected_count")?.text = "${monitored.size} selected"
                    content.findViewWithTag<TextView>("monitor_start_action")?.apply {
                        isEnabled = monitored.isNotEmpty()
                        alpha = if (isEnabled) 1f else 0.42f
                    }
                }
            }
            line.addView(sw)
            line
        }
        if (found.isEmpty()) list.addView(info("No applications found", "Change the search text or filter.", MUTED))
    }

    /**
     * Render large inventories in small chunks so switching tabs does not synchronously
     * inflate hundreds of views and load hundreds of package icons in one UI frame.
     */
    private fun <T> addBatchedRows(
        list: LinearLayout,
        items: List<T>,
        batchSize: Int,
        spacing: Int,
        createRow: (T) -> View
    ) {
        var index = 0
        fun appendNext() {
            val end = minOf(index + batchSize, items.size)
            while (index < end) {
                list.addView(createRow(items[index]), params(0, spacing))
                index++
            }
            if (index < items.size) {
                val remaining = items.size - index
                list.addView(actionText("Load next ${minOf(batchSize, remaining)} applications") {
                    list.removeViewAt(list.childCount - 1)
                    appendNext()
                }.apply { tag = "load_more_rows" }, params(0, spacing))
            }
        }
        appendNext()
    }

    private fun visibleProtectionApps(): List<AppInfo> = apps.filter { app ->
        app.packageName != packageName &&
        (app.appName.contains(protectQuery, true) || app.packageName.contains(protectQuery, true)) &&
        when (protectFilter) {
            "AI apps" -> app.aiStatus == AiStatus.IDENTIFIED || app.aiStatus == AiStatus.PROBABLE
            "Selected" -> app.packageName in blocked
            else -> true
        }
    }

    private fun refreshProtectionRows() {
        val list = content.findViewWithTag<LinearLayout>("protect_rows") ?: return
        fillProtectionRows(list)
    }

    private fun fillProtectionRows(list: LinearLayout) {
        list.removeAllViews()
        val found = visibleProtectionApps()
            .sortedWith(compareByDescending<AppInfo> { it.packageName in blocked }.thenBy { it.appName.lowercase() })
        list.addView(label(found.size.toString() + " APPLICATIONS", 10, MUTED, true).apply { setPadding(0, dp(5), 0, dp(6)) })
        addBatchedRows(list, found, 32, 5) { app ->
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(7), dp(8), dp(7)); background = rounded(CARD, 14)
            }
            line.addView(appIcon(app.packageName), LinearLayout.LayoutParams(dp(39), dp(39)).apply { marginEnd = dp(10) })
            val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            names.addView(label(app.appName, 13, WHITE, true))
            names.addView(label(app.packageName, 9, MUTED))
            line.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
            val sw = Switch(this).apply {
                isChecked = app.packageName in blocked
                setOnCheckedChangeListener { _, checked ->
                    if (checked) blocked.add(app.packageName) else blocked.remove(app.packageName)
                    prefs.edit().putStringSet("blocked_packages", blocked.toSet()).apply()
                    render()
                }
            }
            line.addView(sw)
            line
        }
        if (found.isEmpty()) list.addView(info("No applications found", "Change the search text or filter.", MUTED))
    }

    private fun settings() {
        content.addView(label("SETTINGS", 22, WHITE, true))
        content.addView(section("PREFERENCES & DEVICE"))
        settingCard("⌕", "Scan settings", "Refresh installed-app inventory and privacy findings") {
            apps = scanner.scanInstalledApps(); toast("Application inventory refreshed."); render()
        }
        settingCard("⌁", "Threat protection", "Review downloaded community threat data and update status") { tab = "IOC Feeds"; render() }
        settingCard("◉", "Privacy intelligence", "Review app permissions and special access") { tab = "Privacy"; render() }
        settingCard("◉", "Android privacy shortcuts", "Open Android privacy and permission controls") {
            try { startActivity(Intent(Settings.ACTION_PRIVACY_SETTINGS)) } catch (_: Exception) { toast("Android privacy settings unavailable.") }
        }
        settingCard("⬡", "Network protection", "Review selected applications and VPN behaviour") {
            tab = "Protect"; render()
        }
        settingCard("≋", "Export monitor diagnostics", "Save local VPN forwarding and Stop events. Review before sharing; domain names and destination addresses are omitted.") {
            monitorDiagnosticsExporter.launch("Aegiscope-monitor-diagnostics.txt")
        }
        content.addView(section("INFORMATION"))
        settingCard("ⓘ", "About Aegiscope", "Version, product information and assessment notes") {
            tab = "About"; render()
        }
        content.addView(label("Internet is used to download threat-feed updates. Providers may receive standard connection metadata such as your public IP address, request time and client information exposed by the connection. Aegiscope does not upload your app inventory, observed traffic, DNS queries, destination IPs, Threat matches or device activity. No analytics, advertising trackers or telemetry.", 11, MUTED).apply { setPadding(0, dp(14), 0, 0) })
    }


    private fun iocFeeds() {
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(actionText("‹  Settings") { tab = "Settings"; render() })
        header.addView(label("THREAT INTELLIGENCE", 12, TEAL, true).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL },
            LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(header)
        content.addView(label("COMMUNITY THREAT FEEDS", 22, WHITE, true), params(12, 0))
        content.addView(label("Internet access is used to download and update threat-intelligence feeds. Feed providers may receive standard connection metadata, including your public IP address, request time and client information exposed by the connection. Aegiscope does not upload monitored traffic or device intelligence.", 13, MUTED))
        val (count, statuses, feedCounts) = runCatching {
            IocDatabase(this).use { db ->
                val counts = db.indicatorCountsByFeed()
                Triple(counts.values.sum(), db.feedStatuses(), counts)
            }
        }.getOrElse { Triple(0, emptyList(), emptyMap()) }
        val summary = card()
        summary.addView(label(count.toString(), 32, WHITE, true))
        summary.addView(label("ACTIVE LOCAL INDICATORS", 11, TEAL, true))
        summary.addView(label("Stored on this device · domain/IP matching and network-range checks · expired indicators excluded", 11, MUTED))
        content.addView(summary, params(12, 10))

        val configured = IocCredentialStore.hasKey(this)
        val credential = card()
        credential.addView(label("OPTIONAL ADVANCED SOURCES", 13, TEAL, true))
        credential.addView(label(if (configured) "Optional personal abuse.ch key is saved encrypted with Android Keystore. This adds ThreatFox and URLhaus data." else "No key is needed for the built-in CERT Polska, Feodo Tracker and Spamhaus feeds. Advanced users may add a personal abuse.ch key to include ThreatFox and URLhaus.", 12, MUTED))
        primary(credential, if (configured) "Replace provider key" else "Add optional provider key") { configureAbuseKey() }
        if (configured) secondary(credential, "Remove saved provider key") {
            IocCredentialStore.clear(this)
            toast("Saved feed credential removed.")
            render()
        }
        secondary(credential, "Get optional advanced feed access") { openExternal("https://auth.abuse.ch/") }
        content.addView(credential, params(0, 10))

        val sync = card()
        val intervalHours = IocFeedRefreshScheduler.intervalHours(this)
        sync.addView(label("AUTOMATIC FEED UPDATES", 13, TEAL, true))
        sync.addView(label("Feodo Tracker and optional abuse.ch feeds: every $intervalHours hours. CERT Polska: every 15 minutes when Android permits. Spamhaus DROP: no more than once per day. Android may delay background work.", 12, MUTED))
        secondary(sync, "Change update frequency") { chooseIocRefreshFrequency() }
        primary(sync, "Update threat intelligence") { requestIocRefresh() }
        content.addView(sync, params(0, 10))

        content.addView(section("FEED STATUS"))
        if (statuses.isEmpty()) {
            content.addView(info("Threat feeds have not been downloaded yet", "Connect to the internet and tap Update threat intelligence. The built-in CERT Polska, Feodo Tracker and Spamhaus feeds do not require an account or key.", MUTED))
        } else {
            statuses.forEach { status ->
                val item = card()
                val title = when (status.feedId) {
                    "cert-polska" -> "CERT Polska · phishing domains"
                    "threatfox" -> "ThreatFox · optional abuse.ch"
                    "urlhaus" -> "URLhaus · optional abuse.ch"
                    "feodo-tracker" -> "Feodo Tracker · malware server addresses"
                    "spamhaus-drop" -> "Spamhaus DROP · malicious network ranges"
                    else -> status.feedId
                }
                item.addView(label(title, 14, WHITE, true))
                item.addView(label(
                    "${feedCounts[status.feedId] ?: 0} indicators · " + status.status + " · Last success: " +
                        (status.lastSuccessEpochSeconds?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it * 1000)) } ?: "Never"),
                    11,
                    if (status.status == "SUCCESS") TEAL else AMBER
                ))
                if (!status.error.isNullOrBlank()) item.addView(label(status.error, 11, MUTED))
                content.addView(item, params(5, 0))
            }
        }

        content.addView(section("IP ADDRESS INTELLIGENCE"))
        val intelStatuses = runCatching { IpIntelDatabase(this).use { it.statuses() } }.getOrDefault(emptyList())
        val intelCard = card()
        intelCard.addView(label("OFFLINE COUNTRY · CITY · ASN DATA", 13, TEAL, true))
        intelCard.addView(label("Country and ASN datasets are checked daily; city data monthly. Automatic downloads run on unmetered networks to avoid unexpected mobile-data usage. Manual updates can use any connected network. Initial download is approximately 85 MB. All lookups remain on this device.", 12, MUTED))
        listOf("country" to "Destination country (PDDL)", "city" to "City / region (DB-IP Lite)", "asn" to "ASN / network operator (PDDL)").forEach { (id, title) ->
            val st = intelStatuses.firstOrNull { it.dataset == id }
            intelCard.addView(label(title, 12, WHITE, true))
            intelCard.addView(label(if (st == null) "Not downloaded yet" else st.rowCount.toString() + " ranges · " + st.status + " · Last success: " + (st.lastSuccess?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it * 1000)) } ?: "Never"), 10, if (st?.status == "CURRENT") TEAL else AMBER))
            if (!st?.error.isNullOrBlank()) intelCard.addView(label(st?.error.orEmpty(), 10, MUTED))
        }
        secondary(intelCard, "Check and update IP intelligence") { IpIntelScheduler.refreshNow(this); toast("IP intelligence update queued. Initial database download may be large."); content.postDelayed({ if (!isFinishing && !isDestroyed) render() }, 2500) }
        content.addView(intelCard, params(0, 10))
        content.addView(label("City data attribution: IP geolocation by DB-IP.com, CC BY 4.0.", 10, MUTED))
        secondary(content, "DB-IP data source and licence") { openExternal("https://db-ip.com/") }
        secondary(content, "Country and ASN data source") { openExternal("https://github.com/sapics/ip-location-db") }
        content.addView(section("COMMUNITY SOURCE CREDITS"))
        val credits = card()
        credits.addView(label("CERT Polska Warning List", 15, WHITE, true))
        credits.addView(label("Phishing and fraudulent domains. The source permits use for any purpose, including commercial use. Aegiscope is an independent user and is not endorsed by CERT Polska or NASK.", 12, MUTED))
        secondary(credits, "CERT Polska source, formats and usage policy") { openExternal("https://cert.pl/en/warning-list/") }
        credits.addView(label("Feodo Tracker", 15, WHITE, true))
        credits.addView(label("Recommended botnet command-and-control IP blocklist. Downloaded directly without an API key; Aegiscope rejects source snapshots older than 48 hours.", 12, MUTED))
        secondary(credits, "Feodo Tracker feed and terms") { openExternal("https://feodotracker.abuse.ch/blocklist/") }
        credits.addView(label("Spamhaus DROP", 15, WHITE, true).apply { setPadding(0, dp(10), 0, dp(2)) })
        credits.addView(label("High-confidence malicious IPv4/IPv6 network ranges. Requires attribution to The Spamhaus Project; automated downloads are limited to once per day.", 12, MUTED))
        secondary(credits, "Spamhaus DROP data and terms") { openExternal("https://www.spamhaus.org/blocklists/do-not-route-or-peer/") }
        credits.addView(label("ThreatFox", 15, WHITE, true))
        credits.addView(label("Threat intelligence and malware command-and-control indicators. Operated by abuse.ch.", 12, MUTED))
        secondary(credits, "ThreatFox website and API documentation") { openExternal("https://threatfox.abuse.ch/api/") }
        credits.addView(label("URLhaus", 15, WHITE, true).apply { setPadding(0, dp(10), 0, dp(2)) })
        credits.addView(label("Community malware-URL intelligence. Operated by abuse.ch in partnership with Spamhaus.", 12, MUTED))
        secondary(credits, "URLhaus website and API documentation") { openExternal("https://urlhaus.abuse.ch/api/") }
        content.addView(credits)

        content.addView(section("ADVANCED / MANUAL IMPORT"))
        secondary(content, "Import local CSV indicators") {
            iocCsvPicker.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel"))
        }
        content.addView(label("CSV import remains available for researchers, but it is not required for normal feed operation.", 11, MUTED))

        content.addView(section("INTERNET USE & PRIVACY"))
        note("An internet connection is required only to download or update supported threat feeds. Application intelligence, privacy assessment, network monitoring, matching against already downloaded indicators and network protection run locally.")
        note("Feed providers may receive standard connection metadata such as your public IP address, request time and client information exposed by the connection. The exact metadata depends on the network and HTTP client behaviour.")
        note("Aegiscope does not upload installed-app inventory, monitored network traffic, DNS queries, observed destination IPs, Threat matches or device activity to Aegiscope or feed-provider servers.")
        note("Aegiscope has no remote VPN server and does not use analytics, advertising trackers or telemetry.")
        content.addView(section("DATA AND USAGE NOTES"))
        note("Network matching supports exact domains and IP addresses, plus IPv4/IPv6 network ranges from Spamhaus DROP. URL paths, file hashes and IP:port combinations are not matched by the current network monitor.")
        note("CERT Polska Warning List domains are refreshed every 15 minutes when Android permits. The listed domain and its subdomains are matched; parent domains are not matched. Feodo Tracker updates follow the selected interval; Spamhaus DROP is refreshed no more than once per day.")
        note("Optional ThreatFox and URLhaus sources are added only when a personal abuse.ch key is configured. The default feeds work without credentials.")
        note("Feodo Tracker and Spamhaus DROP are direct community feeds with provider-specific usage and attribution terms. Optional ThreatFox/URLhaus API access may have separate fair-use and commercial terms.")
        note("A match is a threat-intelligence correlation, not proof that an application or device is compromised.")
    }

    private fun configureAbuseKey() {
        val input = EditText(this).apply {
            hint = "Paste your personal provider key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(WHITE)
            setHintTextColor(MUTED)
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Optional advanced provider access")
            .setMessage("Create a free personal Auth-Key at auth.abuse.ch. The key is stored as AES-GCM ciphertext using an Android Keystore key. It is sent only to the provider APIs during feed downloads.")
            .setView(input)
            .setPositiveButton("Save securely") { _, _ ->
                try {
                    IocCredentialStore.saveKey(this, input.text?.toString().orEmpty())
                    toast("Provider key saved securely.")
                    IocFeedRefreshScheduler.refreshNow(this)
                    content.postDelayed({ render() }, 900)
                } catch (error: Exception) {
                    toast("Unable to save provider key: ${error.message}")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseIocRefreshFrequency() {
        val choices = IocFeedRefreshScheduler.SUPPORTED_INTERVALS_HOURS
        val current = IocFeedRefreshScheduler.intervalHours(this)
        val selected = choices.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Automatic threat-data update frequency")
            .setSingleChoiceItems(choices.map { "Every $it hours" }.toTypedArray(), selected) { dialog, which ->
                val hours = choices[which]
                IocFeedRefreshScheduler.setIntervalHours(this, hours)
                dialog.dismiss()
                toast("Automatic threat-data updates set to every $hours hours.")
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun requestIocRefresh() {
        IocFeedRefreshScheduler.refreshNow(this)
        toast("Threat-intelligence update queued. Built-in community feeds do not need an account or API key.")
        content.postDelayed({ if (!isFinishing && !isDestroyed) render() }, 1800)
    }

    private fun openExternal(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (_: Exception) { toast("Unable to open the provider website.") }
    }

    private fun importIocCsv(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { stream ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 4 * 1024 * 1024) { "CSV file exceeds the 4 MB import limit." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: throw IllegalArgumentException("Unable to read the selected file.")
            val csv = Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes))
                .toString()
            val parsed = IocCsvImporter.parse(csv, "user-csv-import")
            val imported = IocDatabase(this).use { database ->
                database.replaceFeed("user-csv-import", parsed.indicators, "CSV import")
            }
            toast("Imported $imported local indicators. They will be matched during the next monitor start.")
            render()
        } catch (error: Exception) {
            toast("Threat-data import failed: ${error.message ?: "Invalid CSV file"}")
        }
    }

    private fun about() {
        val aboutHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        aboutHeader.addView(
            actionText("‹  Settings") { tab = "Settings"; render() },
            LinearLayout.LayoutParams(-2, -2)
        )
        aboutHeader.addView(
            label("ABOUT", 12, TEAL, true).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        content.addView(aboutHeader)
        val about = card()
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_aegiscope)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        about.addView(logo, LinearLayout.LayoutParams(dp(94), dp(94)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(12) })
        about.addView(label("Aegiscope", 24, WHITE, true).apply { gravity = Gravity.CENTER })
        about.addView(label("by 0sn1s.in", 13, TEAL, true).apply { gravity = Gravity.CENTER })
        about.addView(label("Version " + BuildConfig.VERSION_NAME, 14, TEAL, true).apply { gravity = Gravity.CENTER })
        about.addView(label("Created by Raghavendra Kumar VS", 14, WHITE, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(10)) })
        about.addView(label("Application intelligence · Privacy · Network protection", 13, MUTED).apply { gravity = Gravity.CENTER })
        content.addView(about, params(14, 14))
        content.addView(section("WHAT AEGISCOPE DOES"))
        note("Reviews installed applications and their declared sensitive permissions.")
        note("Separates known AI package matches, probable app-name signals, and AI/ML SDK indicators exposed in app manifest components or metadata.")
        note("Shows special-access indicators and an explainable access-footprint score.")
        note("Provides selected-app network blocking and a separate selected-app monitoring mode through Android's local VPN interface.")
        note("Monitor mode forwards selected-app traffic through Firestack and records connection metadata and DNS queries visible to the VPN engine.")
        content.addView(section("IMPORTANT LIMITATIONS"))
        note("AI classification is evidence-based but incomplete. Manifest SDK indicators do not prove active use, and package matches do not verify publisher signatures.")
        note("Per-app Wi-Fi and mobile data totals are available for the last 30 days when Android Usage Access is granted. Android may delay or round these statistics.")
        note("Network totals show traffic volume attributed to an app; they do not reveal destinations or payload contents and cannot establish whether sensitive data was transmitted.")
        note("Permission grants alone do not prove use or transmission. VPN blocking requires device-level validation and does not restrict local data access.")
        note("Encrypted DNS protocols (DoH, DoT and DoQ) hide query names. Aegiscope does not decrypt TLS or capture application payloads.")
        note("Threat intelligence is downloaded directly from CERT Polska, Feodo Tracker and Spamhaus DROP community feeds without requiring an account or API key. Optional ThreatFox and URLhaus sources can be enabled with a personal abuse.ch key. Feed updates are stored locally; background refresh is scheduled every six hours when Android permits.")
        note("Feodo Tracker is provided by abuse.ch under its CC0 terms. Spamhaus DROP is free to use with required attribution and a maximum daily download frequency. See Threat Protection for source links and attribution.")
        note("Firewall and monitor modes use the same Android VPN slot and cannot run simultaneously. The 2.0 monitor still requires physical-device validation.")
        note("Optional ThreatFox and URLhaus access is subject to abuse.ch authentication, fair-use and commercial-use terms. Any personal provider key is encrypted using Android Keystore.")
    }

    private fun settingCard(symbol: String, title: String, description: String, click: () -> Unit) {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(12), dp(13), dp(12)); background = rounded(CARD, 16)
            setOnClickListener { click() }
        }
        val icon = label(symbol, 21, TEAL, true).apply { gravity = Gravity.CENTER }
        item.addView(icon, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) })
        val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        text.addView(label(title, 14, WHITE, true))
        text.addView(label(description, 11, MUTED))
        item.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        item.addView(label("›", 22, TEAL, true))
        content.addView(item, params(0, 8))
    }

    private fun prepareFirewall() {
        if (blocked.isEmpty()) { toast("Select at least one application."); return }
        val currentMode = getSharedPreferences(OfflineVpnService.PREFS, MODE_PRIVATE)
            .getString(OfflineVpnService.KEY_MODE, "OFF").orEmpty()
        if (active() && currentMode == "MONITOR") {
            AlertDialog.Builder(this)
                .setTitle("Switch from Monitor to Protect?")
                .setMessage("Starting network blocking will stop passive monitoring because Android allows only one active VPN per user profile. Continue?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Switch to Protect") { _, _ ->
                    monitorModeRequested = false
                    emergencyModeRequested = false
                    requestVpnPermissionOrStart()
                }.show()
            return
        }
        monitorModeRequested = false
        emergencyModeRequested = false
        requestVpnPermissionOrStart()
    }

    private fun prepareMonitor() {
        if (monitored.isEmpty()) { toast("Select at least one application to monitor."); return }
        val currentMode = getSharedPreferences(OfflineVpnService.PREFS, MODE_PRIVATE)
            .getString(OfflineVpnService.KEY_MODE, "OFF").orEmpty()
        if (active() && currentMode == "FIREWALL") {
            AlertDialog.Builder(this)
                .setTitle("Switch from Protect to Monitor?")
                .setMessage("Starting passive monitoring will stop the active network blocking rules because Android allows only one active VPN per user profile. Continue?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Switch to Monitor") { _, _ ->
                    monitorModeRequested = true
                    emergencyModeRequested = false
                    requestVpnPermissionOrStart()
                }.show()
            return
        }
        monitorModeRequested = true
        emergencyModeRequested = false
        requestVpnPermissionOrStart()
    }

    private fun confirmEmergencyMode() {
        AlertDialog.Builder(this)
            .setTitle("Activate emergency block-all?")
            .setMessage("This mode routes all other applications into the local VPN tunnel and discards their network packets. Aegiscope remains outside the block so you can stop protection and update threat feeds. Internet access for other apps will stop. It also stops any active monitoring session. Continue?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Block all apps") { _, _ ->
                monitorModeRequested = false
                emergencyModeRequested = true
                requestVpnPermissionOrStart()
            }.show()
    }

    private fun requestVpnPermissionOrStart() {
        val intent = VpnService.prepare(this)
        if (intent != null) vpnPermission.launch(intent)
        else if (monitorModeRequested) startMonitor() else startFirewall(emergencyModeRequested)
    }

    private fun startFirewall(emergency: Boolean = false) {
        monitorModeRequested = false
        val intent = Intent(this, OfflineVpnService::class.java).apply {
            action = OfflineVpnService.ACTION_START
            putStringArrayListExtra(OfflineVpnService.EXTRA_BLOCKED_PACKAGES, ArrayList(blocked))
            putExtra(OfflineVpnService.EXTRA_EMERGENCY_MODE, emergency)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ContextCompat.startForegroundService(this, intent) else startService(intent)
            toast("Firewall start requested. Status updates after Android establishes the tunnel.")
        } catch (e: Exception) { toast("Unable to start firewall: " + e.message) }
        content.postDelayed({ render() }, 1200)
    }

    private fun startMonitor() {
        monitorModeRequested = false
        val intent = Intent(this, OfflineVpnService::class.java).apply {
            action = OfflineVpnService.ACTION_START_MONITOR
            putStringArrayListExtra(OfflineVpnService.EXTRA_MONITORED_PACKAGES, ArrayList(monitored))
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ContextCompat.startForegroundService(this, intent) else startService(intent)
            toast("Network monitor start requested. Android is establishing the local VPN.")
        } catch (e: Exception) { toast("Unable to start network monitor: " + e.message) }
        awaitMonitorStart(0)
    }

    private fun awaitMonitorStart(attempt: Int) {
        if (isFinishing || isDestroyed) return
        val state = getSharedPreferences(OfflineVpnService.PREFS, MODE_PRIVATE)
        if (state.getBoolean(OfflineVpnService.KEY_ACTIVE, false) &&
            state.getString(OfflineVpnService.KEY_MODE, "OFF") == "MONITOR") {
            render()
            toast("Network monitoring is active.")
            return
        }
        val error = state.getString(OfflineVpnService.KEY_ERROR, "").orEmpty()
        if (error.isNotBlank() || attempt >= 40) {
            render()
            toast(if (error.isNotBlank()) "Monitor could not start: $error" else "Monitor start is taking longer than expected. Check its status.")
            return
        }
        content.postDelayed({ awaitMonitorStart(attempt + 1) }, 250)
    }

    private fun stopFirewall() {
        monitorModeRequested = false
        val stopIntent = Intent(this, OfflineVpnService::class.java).setAction(OfflineVpnService.ACTION_STOP)
        try {
            // Send an explicit stop command so the service tears down Firestack and the TUN
            // descriptor before it marks the session inactive and stops itself.
            startService(stopIntent)
            toast("Stop requested. Waiting for the VPN service to release its interface…")
        } catch (error: Exception) {
            // If the service cannot accept a command, request Android to stop it as a fallback.
            stopService(Intent(this, OfflineVpnService::class.java))
            toast("Stop command could not be delivered: ${error.message ?: "service unavailable"}")
        }
        verifyStopCompletion(0)
    }

    private fun verifyStopCompletion(attempt: Int) {
        if (isFinishing || isDestroyed) return
        val servicePrefs = getSharedPreferences(OfflineVpnService.PREFS, MODE_PRIVATE)
        if (!servicePrefs.getBoolean(OfflineVpnService.KEY_ACTIVE, false) &&
            servicePrefs.getString(OfflineVpnService.KEY_MODE, "OFF") == "OFF" &&
            servicePrefs.getString(OfflineVpnService.KEY_ERROR, "").isNullOrBlank()) {
            render()
            toast("Network protection stopped. Local VPN resources have been closed.")
            return
        }
        if (attempt >= 40) {
            render()
            toast("Stop is not confirmed yet. Check the network protection status before using monitored apps.")
            return
        }
        content.postDelayed({ verifyStopCompletion(attempt + 1) }, 500)
    }

    private fun active() = getSharedPreferences(OfflineVpnService.PREFS, MODE_PRIVATE).getBoolean(OfflineVpnService.KEY_ACTIVE, false)
    private fun aiLabel(app: AppInfo) = when (app.aiStatus) {
        AiStatus.IDENTIFIED -> "KNOWN AI PACKAGE"
        AiStatus.PROBABLE -> "PROBABLE AI"
        AiStatus.ML_COMPONENTS -> "AI/ML COMPONENTS DETECTED"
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
        text = s; textSize = size.toFloat(); setTextColor(color); typeface = Typeface.create(brandTypeface, if (bold) Typeface.BOLD else Typeface.NORMAL)
        setPadding(0, dp(2), 0, dp(2))
    }
    private fun row(a: View, b: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(a, LinearLayout.LayoutParams(0, -2, 1f)); addView(b)
    }
    private fun actionPair(
        parent: LinearLayout,
        startText: String,
        startEnabled: Boolean,
        startClick: () -> Unit,
        stopText: String,
        stopEnabled: Boolean,
        stopClick: () -> Unit
    ) {
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val start = label(startText, 12, BG, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(13), dp(8), dp(13))
            background = rounded(TEAL, 13)
            isEnabled = startEnabled
            alpha = if (startEnabled) 1f else 0.42f
            if (startText.contains("monitor", ignoreCase = true) || startText == "Apply selection") tag = "monitor_start_action"
            setOnClickListener { if (isEnabled) startClick() }
        }
        val stop = label(stopText, 12, AMBER, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(13), dp(8), dp(13))
            background = rounded(CARD, 13)
            isEnabled = stopEnabled
            alpha = if (stopEnabled) 1f else 0.38f
            setOnClickListener { if (stopEnabled) stopClick() }
        }
        actions.addView(start, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(7) })
        actions.addView(stop, LinearLayout.LayoutParams(0, -2, 1f))
        parent.addView(actions, params(8, 10))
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
        // 0sn1s Master Brand System v1.1 palette.
        private val BG = Color.rgb(11, 18, 32)          // #0B1220
        private val SURFACE = Color.rgb(16, 27, 42)
        private val CARD = Color.rgb(23, 38, 56)
        private val TEAL = Color.rgb(0, 229, 255)       // #00E5FF
        private val TEAL_DARK = Color.rgb(0, 70, 80)
        private val AMBER = Color.rgb(242, 181, 87)     // status/warning only
        private val MUTED = Color.rgb(147, 163, 178)    // #93A3B2
        private val WHITE = Color.rgb(245, 247, 250)    // #F5F7FA
    }
}
