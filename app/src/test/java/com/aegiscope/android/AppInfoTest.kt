package com.aegiscope.android

import org.junit.Assert.assertEquals
import org.junit.Test

class AppInfoTest {
    @Test
    fun overlappingLocationPermissionsAreNotDoubleCounted() {
        val app = sample(
            permissions = listOf(
                PermissionFinding("android.permission.ACCESS_FINE_LOCATION", "Precise location", true, 15),
                PermissionFinding("android.permission.ACCESS_COARSE_LOCATION", "Approximate location", true, 8)
            )
        )
        assertEquals(15, app.exposureScore)
    }

    @Test
    fun deniedPermissionsDoNotIncreaseExposureScore() {
        val app = sample(
            permissions = listOf(
                PermissionFinding("android.permission.CAMERA", "Camera", false, 10)
            )
        )
        assertEquals(0, app.exposureScore)
    }

    @Test
    fun enabledSpecialAccessContributesToExposureScore() {
        val app = sample(
            specialAccess = listOf(
                SpecialAccessFinding("accessibility", "Accessibility service", true, 20)
            )
        )
        assertEquals(20, app.exposureScore)
        assertEquals(ExposureLevel.MODERATE, app.exposureLevel)
    }

    private fun sample(
        permissions: List<PermissionFinding> = emptyList(),
        specialAccess: List<SpecialAccessFinding> = emptyList()
    ) = AppInfo(
        appName = "Example",
        packageName = "com.example.app",
        isSystemApp = false,
        aiStatus = AiStatus.UNKNOWN,
        aiEvidence = "Test record",
        permissions = permissions,
        specialAccess = specialAccess
    )
}
