package com.aegiscope.android

enum class AiStatus(val title: String) {
    IDENTIFIED("Known AI package"),
    PROBABLE("Probable AI"),
    UNKNOWN("AI functionality unknown")
}

enum class ExposureLevel(val title: String) {
    LOW("Low"),
    MODERATE("Moderate"),
    HIGH("High"),
    VERY_HIGH("Very high")
}

data class PermissionFinding(
    val permission: String,
    val label: String,
    val granted: Boolean,
    val weight: Int
)

data class SpecialAccessFinding(
    val key: String,
    val label: String,
    val enabled: Boolean,
    val weight: Int
)

data class AppInfo(
    val appName: String,
    val packageName: String,
    val isSystemApp: Boolean,
    val aiStatus: AiStatus,
    val aiEvidence: String,
    val permissions: List<PermissionFinding>,
    val specialAccess: List<SpecialAccessFinding>
) {
    val grantedPermissions: List<PermissionFinding>
        get() = permissions.filter { it.granted }

    val enabledSpecialAccess: List<SpecialAccessFinding>
        get() = specialAccess.filter { it.enabled }

    val exposureScore: Int
        get() = (grantedPermissions.sumOf { it.weight } +
            enabledSpecialAccess.sumOf { it.weight }).coerceIn(0, 100)

    val exposureLevel: ExposureLevel
        get() = when (exposureScore) {
            in 0..19 -> ExposureLevel.LOW
            in 20..39 -> ExposureLevel.MODERATE
            in 40..59 -> ExposureLevel.HIGH
            else -> ExposureLevel.VERY_HIGH
        }
}
