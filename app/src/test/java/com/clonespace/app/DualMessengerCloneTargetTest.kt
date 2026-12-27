package com.clonespace.app

import com.clonespace.app.data.model.ProfileType
import com.clonespace.app.data.model.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DualMessengerCloneTargetTest {

    @Test
    fun `samsung dual messenger uid 95 is clone target but not standard secondary user`() {
        val type = UserProfile.resolveType(id = 95, name = "DUAL_APP", flags = 0x20001010)
        val profile = UserProfile(
            id = 95,
            name = "DUAL_APP",
            flags = 0x20001010,
            type = type,
            isRunning = true
        )

        assertEquals(ProfileType.OEM_CLONE, profile.type)
        assertTrue(profile.isDualMessenger)
        assertTrue(profile.isCloneTarget)
        assertFalse(profile.isStandardSecondaryUser)
        assertEquals("Double messagerie", profile.displayLabel)
    }

    @Test
    fun `localized dual messenger keeps its custom name as displayLabel`() {
        val type = UserProfile.resolveType(id = 95, name = "Double messagerie", flags = 0x20001010)
        val profile = UserProfile(
            id = 95,
            name = "Double messagerie",
            flags = 0x20001010,
            type = type,
            isRunning = false
        )

        assertTrue(profile.isDualMessenger)
        assertTrue(profile.isCloneTarget)
        assertEquals("Double messagerie", profile.displayLabel)
    }

    @Test
    fun `oem dual apps uid 999 is clone target`() {
        val type = UserProfile.resolveType(id = 999, name = "DualApp", flags = 0x1010)
        val profile = UserProfile(
            id = 999,
            name = "DualApp",
            flags = 0x1010,
            type = type,
            isRunning = true
        )

        assertEquals(ProfileType.OEM_CLONE, profile.type)
        assertTrue(profile.isDualMessenger)
        assertTrue(profile.isCloneTarget)
        assertFalse(profile.isStandardSecondaryUser)
        assertEquals("DualApp", profile.displayLabel)
    }

    @Test
    fun `standard secondary user remains clone target and resettable`() {
        val type = UserProfile.resolveType(id = 10, name = "NewPhone-A1B2", flags = 0x1010)
        val profile = UserProfile(
            id = 10,
            name = "NewPhone-A1B2",
            flags = 0x1010,
            type = type,
            isRunning = true
        )

        assertEquals(ProfileType.SECONDARY, profile.type)
        assertTrue(profile.isStandardSecondaryUser)
        assertFalse(profile.isDualMessenger)
        assertTrue(profile.isCloneTarget)
        assertEquals("NewPhone-A1B2", profile.displayLabel)
    }

    @Test
    fun `owner work profile secure folder and guest are not clone targets`() {
        val owner = UserProfile(0, "Owner", 0x13, ProfileType.OWNER_SYSTEM, isRunning = true, isCurrent = true)
        val work = UserProfile(11, "Profil Pro", 0x30, ProfileType.MANAGED_WORK, isRunning = true)
        val secureFolder = UserProfile(150, "Dossier sécurisé", 0x80010, ProfileType.SECURE_FOLDER, isRunning = true)
        val guest = UserProfile(12, "Guest", 0x04, ProfileType.GUEST, isRunning = false)

        listOf(owner, work, secureFolder, guest).forEach { profile ->
            assertFalse("${profile.name} should not be dual messenger", profile.isDualMessenger)
            assertFalse("${profile.name} should not be clone target", profile.isCloneTarget)
            assertFalse("${profile.name} should not be standard secondary", profile.isStandardSecondaryUser)
        }
    }
}
