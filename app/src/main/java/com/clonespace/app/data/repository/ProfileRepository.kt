package com.clonespace.app.data.repository

import com.clonespace.app.data.model.UserProfile
import com.clonespace.app.data.privacy.ProfileIdentityAlias
import kotlinx.coroutines.flow.Flow

data class ExpressResetResult(
    val profile: UserProfile,
    val alias: ProfileIdentityAlias,
    val durationMs: Long
)

interface ProfileRepository {
    val profilesFlow: Flow<List<UserProfile>>
    suspend fun refreshProfiles(): Result<List<UserProfile>>
    suspend fun createWorkspace(name: String, isManaged: Boolean): Result<UserProfile>
    suspend fun startProfile(userId: Int): Result<Unit>
    suspend fun stopProfile(userId: Int): Result<Unit>
    suspend fun deleteProfile(userId: Int): Result<Unit>
    suspend fun resetProfileAsNew(userId: Int, context: android.content.Context? = null): Result<UserProfile>
    suspend fun expressResetProfile(userId: Int, context: android.content.Context? = null): Result<ExpressResetResult>
}
