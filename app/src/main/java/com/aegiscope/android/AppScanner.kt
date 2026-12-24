package com.aegiscope.android

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.content.ComponentName

class AppScanner(private val context: Context) {
    private val packageManager = context.packageManager

    // Exact package records are stronger evidence than display-name heuristics.
    // These records identify known package IDs; they do not verify publisher signatures.
    private val knownAiPackages = mapOf(
        "com.openai.chatgpt" to "Package identifier is in the Aegiscope known-AI catalogue.",
        "ai.sarvam.indus" to "Indus by Sarvam package identifier, confirmed against its Google Play listing.",
        "com.anthropic.claude" to "Package identifier is in the Aegiscope known-AI catalogue.",
        "com.google.android.apps.bard" to "Package identifier is in the Aegiscope known-AI catalogue.",
        "com.microsoft.copilot" to "Package identifier is in the Aegiscope known-AI catalogue.",
        "com.perplexity.ai" to "Package identifier is in the Aegiscope known-AI catalogue.",
        "com.poe.android" to "Package identifier is in the Aegiscope known-AI catalogue.",
        "com.deepseek.chat" to "Package identifier is in the Aegiscope known-AI catalogue.",
        "ai.x.grok" to "Package identifier is in the Aegiscope known-AI catalogue."
    )

    private val aiTokens = setOf(
        "openai", "chatgpt", "anthropic", "claude", "gemini", "bard",
        "copilot", "perplexity", "deepseek", "grok", "mistral",
        "midjourney", "characterai", "poe", "sarvam", "indus",
        "krutrim", "llama", "qwen", "kimi", "zhipu", "minimax",
        "you.com", "youai", "phind", "janitorai", "replika",
        "huggingchat", "huggingface", "blackbox", "writesonic",
        "jasper", "rytr", "notion ai", "meta ai", "le chat"
    )

    private data class PermissionRule(
        val label: String,
        val weight: Int
    )

    private val permissionRules = mapOf(
        "android.permission.ACCESS_FINE_LOCATION" to PermissionRule("Precise location", 15),
        "android.permission.ACCESS_COARSE_LOCATION" to PermissionRule("Approximate location", 8),
        "android.permission.RECORD_AUDIO" to PermissionRule("Microphone", 15),
        "android.permission.CAMERA" to PermissionRule("Camera", 10),
        "android.permission.READ_CONTACTS" to PermissionRule("Read contacts", 10),
        "android.permission.WRITE_CONTACTS" to PermissionRule("Modify contacts", 8),
        "android.permission.READ_CALENDAR" to PermissionRule("Read calendar", 5),
        "android.permission.WRITE_CALENDAR" to PermissionRule("Modify calendar", 5),
        "android.permission.READ_SMS" to PermissionRule("Read SMS", 20),
        "android.permission.RECEIVE_SMS" to PermissionRule("Receive SMS", 18),
        "android.permission.SEND_SMS" to PermissionRule("Send SMS", 20),
        "android.permission.READ_CALL_LOG" to PermissionRule("Read call history", 15),
        "android.permission.WRITE_CALL_LOG" to PermissionRule("Modify call history", 15),
        "android.permission.READ_PHONE_STATE" to PermissionRule("Phone state", 8),
        "android.permission.BODY_SENSORS" to PermissionRule("Body sensors", 10),
        "android.permission.BODY_SENSORS_BACKGROUND" to PermissionRule("Background body sensors", 12),
        "android.permission.READ_MEDIA_IMAGES" to PermissionRule("Read photos and images", 8),
        "android.permission.READ_MEDIA_VIDEO" to PermissionRule("Read videos", 8),
        "android.permission.READ_MEDIA_AUDIO" to PermissionRule("Read audio files", 6),
        "android.permission.READ_EXTERNAL_STORAGE" to PermissionRule("Read shared storage", 8),
        "android.permission.WRITE_EXTERNAL_STORAGE" to PermissionRule("Write shared storage", 8)
    )

    fun scanInstalledApps(): List<AppInfo> {
        val installed = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
        val accessibilityPackages = enabledServicePackages(
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )
        val notificationPackages = enabledServicePackages(
            "enabled_notification_listeners"
        )

        return installed.mapNotNull { application ->
            val packageName = application.packageName
            if (packageName == context.packageName) return@mapNotNull null

            val label = try {
                packageManager.getApplicationLabel(application).toString()
            } catch (_: Exception) {
                packageName
            }

            val packageInfo = getPackageInfo(packageName)
            val requested = packageInfo?.requestedPermissions ?: emptyArray()
            val flags = packageInfo?.requestedPermissionsFlags

            val findings = requested.mapNotNull { permission ->
                val rule = permissionRules[permission] ?: return@mapNotNull null
                val index = requested.indexOf(permission)
                val granted = index >= 0 &&
                    flags != null &&
                    (flags.getOrNull(index) ?: 0).and(PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                PermissionFinding(permission, rule.label, granted, rule.weight)
            }

            val special = listOf(
                SpecialAccessFinding(
                    "accessibility", "Accessibility service",
                    packageName in accessibilityPackages, 20
                ),
                SpecialAccessFinding(
                    "notifications", "Notification access",
                    packageName in notificationPackages, 15
                ),
                SpecialAccessFinding(
                    "usage", "Usage access",
                    hasAppOp(packageName, AppOpsManager.OPSTR_GET_USAGE_STATS), 10
                ),
                SpecialAccessFinding(
                    "overlay", "Display over other apps",
                    hasAppOp(packageName, AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW), 10
                ),
                SpecialAccessFinding(
                    "all_files", "All-files access",
                    hasAppOp(packageName, "android:manage_external_storage"), 15
                )
            )

            val (aiStatus, evidence) = classifyAi(packageName, label)
            AppInfo(
                appName = label,
                packageName = packageName,
                isSystemApp = (application.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                aiStatus = aiStatus,
                aiEvidence = evidence,
                permissions = findings,
                specialAccess = special
            )
        }.sortedWith(
            compareBy<AppInfo> { it.aiStatus.ordinal }
                .thenByDescending { it.exposureScore }
                .thenBy { it.appName.lowercase() }
        )
    }

    private fun getPackageInfo(packageName: String): PackageInfo? = try {
        if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getPackageInfo(
                packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        }
    } catch (_: Exception) {
        null
    }

    private fun classifyAi(packageName: String, label: String): Pair<AiStatus, String> {
        knownAiPackages[packageName]?.let {
            return AiStatus.IDENTIFIED to it
        }

        val packageParts = packageName.lowercase()
            .split(Regex("[._-]+"))
            .filter { it.isNotBlank() }
        val nameParts = label.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotBlank() }

        val match = aiTokens.firstOrNull { it in packageParts || it in nameParts }
        return if (match != null) {
            AiStatus.PROBABLE to "Name or package token matched the heuristic '$match'. This is not publisher verification."
        } else {
            AiStatus.UNKNOWN to "No known AI package or matching AI-related name token was found. Embedded AI functionality may still exist."
        }
    }

    private fun enabledServicePackages(setting: String): Set<String> {
        val raw = Settings.Secure.getString(context.contentResolver, setting).orEmpty()
        if (raw.isBlank()) return emptySet()
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(raw)
        return buildSet {
            while (splitter.hasNext()) {
                val component = ComponentName.unflattenFromString(splitter.next())
                component?.packageName?.let { add(it) }
            }
        }
    }

    private fun hasAppOp(packageName: String, operation: String): Boolean {
        val appInfo = try {
            if (Build.VERSION.SDK_INT >= 33) {
                packageManager.getApplicationInfo(
                    packageName,
                    PackageManager.ApplicationInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getApplicationInfo(packageName, 0)
            }
        } catch (_: Exception) {
            return false
        }

        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return try {
            appOps.checkOpNoThrow(operation, appInfo.uid, packageName) == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }
}
