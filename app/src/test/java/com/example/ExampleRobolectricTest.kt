package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.clonespace.app.data.model.ProfileType
import com.clonespace.app.data.model.UserProfile
import com.clonespace.app.data.privacy.DeviceIdentityShieldManager
import com.clonespace.app.data.repository.ProfileRepositoryImpl
import com.clonespace.app.data.vpn.PersonalVpnBridgeManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read CloneSpace app_name from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("CloneSpace", appName)
    }

    @Test
    fun `user 0 safety guard prevents stopping or deleting primary owner`() = runBlocking {
        val repo = ProfileRepositoryImpl()
        val stopResult = repo.stopProfile(0)
        val deleteResult = repo.deleteProfile(0)
        assertTrue(stopResult.isFailure)
        assertTrue(deleteResult.isFailure)
        assertEquals(ProfileType.OWNER_SYSTEM, UserProfile.resolveType(0, "Owner", 0x13))
    }

    @Test
    fun `personal vpn bridge manager initializes with default relay port`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val state = PersonalVpnBridgeManager.refreshVpnStatus(context)
        assertEquals(PersonalVpnBridgeManager.DEFAULT_RELAY_PORT, state.relayPort)
    }

    @Test
    fun `device identity shield generates distinct alias for secondary profile`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val result = DeviceIdentityShieldManager.rotateSingleProfileIdentity(context, 10)
        assertTrue(result.isSuccess)
        val alias = result.getOrThrow()
        assertEquals(10, alias.profileId)
        assertEquals(16, alias.mockedAndroidId.length)
    }
}
