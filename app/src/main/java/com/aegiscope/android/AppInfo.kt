package com.aegiscope.android

enum class AiStatus(val title: String) {
    IDENTIFIED("Known AI package"),
    PROBABLE("Probable AI"),
    ML_COMPONENTS("AI/ML components detected"),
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
        get() {
            // Count the strongest granted permission in each capability group to
            // avoid inflating the score for overlapping Android permissions.
            val permissionScore = grantedPermissions
                .groupBy { permissionGroup(it.permission) }
                .values
                .sumOf { group -> group.maxOf { it.weight } }
            return (permissionScore + enabledSpecialAccess.sumOf { it.weight })
                .coerceIn(0, 100)
        }

    private fun permissionGroup(permission: String): String = when {
        permission.contains("LOCATION") -> "location"
        permission.contains("MICROPHONE") || permission.endsWith("RECORD_AUDIO") -> "microphone"
        permission.endsWith("CAMERA") -> "camera"
        permission.contains("CONTACTS") -> "contacts"
        permission.contains("CALENDAR") -> "calendar"
        permission.contains("SMS") -> "messaging"
        permission.contains("CALL_LOG") -> "call_logs"
        permission.contains("PHONE_STATE") -> "phone_state"
        permission.contains("BODY_SENSORS") -> "body_sensors"
        permission.contains("MEDIA_") || permission.contains("EXTERNAL_STORAGE") -> "shared_media"
        else -> permission
    }

    val exposureLevel: ExposureLevel
        get() = when (exposureScore) {
            in 0..19 -> ExposureLevel.LOW
            in 20..39 -> ExposureLevel.MODERATE
            in 40..59 -> ExposureLevel.HIGH
            else -> ExposureLevel.VERY_HIGH
        }
}
