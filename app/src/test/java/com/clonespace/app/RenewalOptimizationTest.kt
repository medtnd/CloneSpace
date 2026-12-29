package com.clonespace.app

import com.clonespace.app.data.privacy.DeviceIdentityShieldManager
import com.clonespace.app.data.repository.ProfileRepositoryImpl
import com.clonespace.app.domain.usecase.ManageProfileStateUseCase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RenewalOptimizationTest {

    @Test
    fun `express reset safety guard blocks primary user 0`() = runBlocking {
        val repo = ProfileRepositoryImpl()
        val useCase = ManageProfileStateUseCase(repo)

        val repoResult = repo.expressResetProfile(0)
        val useCaseResult = useCase.expressReset(0)
        val shieldResult = DeviceIdentityShieldManager.expressResetInPlace(0)

        assertTrue(repoResult.isFailure)
        assertTrue(useCaseResult.isFailure)
        assertTrue(shieldResult.isFailure)
    }

    @Test
    fun `expressResetInPlace generates fresh randomized identity aliases across calls`() = runBlocking {
        val first = DeviceIdentityShieldManager.expressResetInPlace(10).getOrThrow()
        val second = DeviceIdentityShieldManager.expressResetInPlace(10).getOrThrow()

        assertEquals(10, first.profileId)
        assertEquals(16, first.mockedAndroidId.length)
        assertEquals(16, second.mockedAndroidId.length)
        assertNotEquals(first.mockedAndroidId, second.mockedAndroidId)
        assertNotEquals(first.mockedAdvertisingId, second.mockedAdvertisingId)
        assertTrue(first.diskEntropyMegabytes > 0)
    }
}
