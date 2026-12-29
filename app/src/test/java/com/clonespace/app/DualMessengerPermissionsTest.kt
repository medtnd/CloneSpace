package com.clonespace.app

import com.clonespace.app.data.repository.AppRepositoryImpl
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

class DualMessengerPermissionsTest {

    @Test
    fun `dual messenger provisioning script installs permissioncontroller gms gsf and enables location mode`() {
        val script = AppRepositoryImpl.buildDualMessengerProvisioningScript(95)

        assertTrue(script.contains("install-existing --user 95 com.google.android.permissioncontroller"))
        assertTrue(script.contains("install-existing --user 95 com.google.android.gms"))
        assertTrue(script.contains("install-existing --user 95 com.google.android.gsf"))
        assertTrue(script.contains("settings put --user 95 secure location_mode 3"))
        assertTrue(script.contains("pm grant --user 95 com.google.android.gms android.permission.ACCESS_FINE_LOCATION"))
        assertTrue(script.contains("cmd appops set --user 95 com.google.android.gms FINE_LOCATION allow"))
    }

    @Test
    fun `permission grant script grants location notifications and matching appops for dual messenger`() {
        val script = AppRepositoryImpl.buildPermissionGrantScript(
            targetUserId = 95,
            packageName = "com.triumph.rips",
            permissionsToGrant = listOf(
                "android.permission.ACCESS_FINE_LOCATION",
                "android.permission.ACCESS_COARSE_LOCATION",
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.CAMERA"
            )
        )

        assertTrue(script.contains("pm grant --user 95 com.triumph.rips android.permission.ACCESS_FINE_LOCATION"))
        assertTrue(script.contains("pm grant --user 95 com.triumph.rips android.permission.ACCESS_COARSE_LOCATION"))
        assertTrue(script.contains("pm grant --user 95 com.triumph.rips android.permission.POST_NOTIFICATIONS"))
        assertTrue(script.contains("pm grant --user 95 com.triumph.rips android.permission.CAMERA"))
        assertTrue(script.contains("cmd appops set --user 95 com.triumph.rips POST_NOTIFICATION allow"))
        assertTrue(script.contains("cmd appops set --user 95 com.triumph.rips FINE_LOCATION allow"))
        assertTrue(script.contains("cmd appops set --user 95 com.triumph.rips COARSE_LOCATION allow"))
        assertTrue(script.contains("cmd appops set --user 95 com.triumph.rips MONITOR_LOCATION allow"))
        assertTrue(script.contains("cmd appops set --user 95 com.triumph.rips CAMERA allow"))
        assertTrue(script.contains("cmd appops set --user 95 com.triumph.rips RUN_IN_BACKGROUND allow"))
    }

    @Test
    fun `grantAppPermissions safety guard blocks primary user 0`() = runBlocking {
        val repo = AppRepositoryImpl()
        val result = repo.grantAppPermissions(
            targetUserId = 0,
            packageName = "com.triumph.rips",
            isDualMessenger = false
        )
        assertTrue(result.isFailure)
    }
}
