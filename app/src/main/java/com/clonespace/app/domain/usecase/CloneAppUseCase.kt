package com.clonespace.app.domain.usecase

import android.content.Context
import com.clonespace.app.data.repository.AppRepository

class CloneAppUseCase(private val repository: AppRepository) {

    suspend fun cloneSingle(
        targetUserId: Int,
        packageName: String,
        isDualMessenger: Boolean = false,
        context: Context? = null
    ): Result<Unit> {
        return repository.cloneApp(targetUserId, packageName, isDualMessenger, context)
    }

    suspend fun cloneBatch(
        targetUserId: Int,
        packageNames: List<String>,
        isDualMessenger: Boolean = false,
        context: Context? = null,
        onProgress: (current: Int, total: Int, packageName: String) -> Unit
    ): Result<Int> {
        return repository.batchCloneApps(targetUserId, packageNames, isDualMessenger, context, onProgress)
    }

    suspend fun grantPermissions(
        targetUserId: Int,
        packageName: String,
        isDualMessenger: Boolean = false,
        context: Context? = null
    ): Result<Int> {
        return repository.grantAppPermissions(targetUserId, packageName, isDualMessenger, context)
    }

    suspend fun removeClone(targetUserId: Int, packageName: String): Result<Unit> {
        return repository.removeClone(targetUserId, packageName)
    }

    fun pinShortcut(
        context: Context,
        targetUserId: Int,
        packageName: String,
        appLabel: String
    ): Result<Unit> {
        return repository.createHomeScreenShortcut(context, targetUserId, packageName, appLabel)
    }
}
