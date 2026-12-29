package com.clonespace.app.data.repository

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.clonespace.app.CloneLaunchActivity
import com.clonespace.app.data.model.AppCloneItem
import com.clonespace.app.data.model.UserProfile
import com.clonespace.app.data.shizuku.ShellCommander
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

class AppRepositoryImpl : AppRepository {

    companion object {
        private val provisionedDualMessengerUsers = ConcurrentHashMap.newKeySet<Int>()

        // System packages needed inside Samsung Dual Messenger (UID 95) so runtime permission dialogs,
        // Fused Location Provider (GPS), WebView, and FCM push notifications work for arbitrary cloned apps.
        internal val DUAL_MESSENGER_SUPPORT_PACKAGES = listOf(
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.google.android.webview",
            "com.android.webview",
            "com.google.android.trichromelibrary"
        )

        // Core permissions tried as fallback if manifest inspection is unavailable
        private val FALLBACK_CORE_PERMISSIONS = listOf(
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_BACKGROUND_LOCATION",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.CAMERA",
            "android.permission.RECORD_AUDIO",
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO",
            "android.permission.READ_EXTERNAL_STORAGE"
        )

        // Grantable Android runtime permissions (dangerous / runtime) intersected with each app's manifest
        internal val GRANTABLE_RUNTIME_PERMISSIONS = listOf(
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_BACKGROUND_LOCATION",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.CAMERA",
            "android.permission.RECORD_AUDIO",
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO",
            "android.permission.READ_MEDIA_AUDIO",
            "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.BLUETOOTH_CONNECT",
            "android.permission.BLUETOOTH_SCAN",
            "android.permission.NEARBY_WIFI_DEVICES",
            "android.permission.READ_CONTACTS",
            "android.permission.WRITE_CONTACTS",
            "android.permission.READ_PHONE_STATE",
            "android.permission.ACTIVITY_RECOGNITION"
        )

        /**
         * Builds the shell snippet that provisions an existing Dual Messenger container (e.g. Samsung UID 95)
         * with PermissionController, GMS/GSF (for Fused Location & FCM push), WebView, enabled location_mode,
         * and GMS location runtime permissions.
         */
        internal fun buildDualMessengerProvisioningScript(targetUserId: Int): String {
            val sb = StringBuilder()
            for (pkg in DUAL_MESSENGER_SUPPORT_PACKAGES) {
                sb.append(
                    "(cmd package install-existing --user $targetUserId $pkg >/dev/null 2>&1 ; " +
                        "cmd package enable --user $targetUserId $pkg >/dev/null 2>&1) & "
                )
            }
            sb.append(
                "(settings put --user $targetUserId secure location_mode 3 >/dev/null 2>&1 || true ; " +
                    "settings put --user $targetUserId secure user_setup_complete 1 >/dev/null 2>&1 || true ; " +
                    "settings put --user $targetUserId global device_provisioned 1 >/dev/null 2>&1 || true) & "
            )
            sb.append("wait ; ")
            // Ensure Google Play Services itself has location grants in Dual Messenger so Fused Location works
            sb.append(
                "(pm grant --user $targetUserId com.google.android.gms android.permission.ACCESS_COARSE_LOCATION >/dev/null 2>&1 || true ; " +
                    "pm grant --user $targetUserId com.google.android.gms android.permission.ACCESS_FINE_LOCATION >/dev/null 2>&1 || true ; " +
                    "pm grant --user $targetUserId com.google.android.gms android.permission.ACCESS_BACKGROUND_LOCATION >/dev/null 2>&1 || true ; " +
                    "cmd appops set --user $targetUserId com.google.android.gms COARSE_LOCATION allow >/dev/null 2>&1 || true ; " +
                    "cmd appops set --user $targetUserId com.google.android.gms FINE_LOCATION allow >/dev/null 2>&1 || true)"
            )
            return sb.toString()
        }

        /**
         * Builds a shell script that grants runtime permissions (`pm grant --user`) and enables matching
         * AppOps (`POST_NOTIFICATION`, `FINE_LOCATION`, `COARSE_LOCATION`, `MONITOR_LOCATION`, etc.)
         * plus background execution allow-listing for [packageName] in [targetUserId].
         */
        internal fun buildPermissionGrantScript(
            targetUserId: Int,
            packageName: String,
            permissionsToGrant: List<String>
        ): String {
            val sb = StringBuilder()
            sb.append("GCNT=0 ; ")
            for (perm in permissionsToGrant.distinct()) {
                sb.append("if pm grant --user $targetUserId $packageName $perm >/dev/null 2>&1; then GCNT=\$((GCNT + 1)); fi ; ")
            }

            // Always allow notifications & background delivery AppOps
            val appOps = mutableListOf(
                "POST_NOTIFICATION",
                "TOAST_WINDOW",
                "RUN_IN_BACKGROUND",
                "RUN_ANY_IN_BACKGROUND",
                "WAKE_LOCK"
            )
            val permSet = permissionsToGrant.toSet()
            if (permSet.contains("android.permission.ACCESS_COARSE_LOCATION") ||
                permSet.contains("android.permission.ACCESS_FINE_LOCATION") ||
                permSet.contains("android.permission.ACCESS_BACKGROUND_LOCATION")
            ) {
                appOps.addAll(
                    listOf(
                        "COARSE_LOCATION",
                        "FINE_LOCATION",
                        "MONITOR_LOCATION",
                        "MONITOR_HIGH_POWER_LOCATION"
                    )
                )
            }
            if (permSet.contains("android.permission.CAMERA")) appOps.add("CAMERA")
            if (permSet.contains("android.permission.RECORD_AUDIO")) appOps.add("RECORD_AUDIO")
            if (permSet.contains("android.permission.READ_EXTERNAL_STORAGE")) appOps.add("READ_EXTERNAL_STORAGE")
            if (permSet.contains("android.permission.WRITE_EXTERNAL_STORAGE")) appOps.add("WRITE_EXTERNAL_STORAGE")
            if (permSet.contains("android.permission.READ_MEDIA_IMAGES")) appOps.add("READ_MEDIA_IMAGES")
            if (permSet.contains("android.permission.READ_MEDIA_VIDEO")) appOps.add("READ_MEDIA_VIDEO")
            if (permSet.contains("android.permission.READ_MEDIA_AUDIO")) appOps.add("READ_MEDIA_AUDIO")

            sb.append("(")
            for (op in appOps.distinct()) {
                sb.append("cmd appops set --user $targetUserId $packageName $op allow >/dev/null 2>&1 ; ")
            }
            sb.append("am set-standby-bucket --user $targetUserId $packageName active >/dev/null 2>&1 ; ")
            sb.append("cmd activity set-inactive --user $targetUserId $packageName false >/dev/null 2>&1 ; ")
            sb.append("true) ; ")
            sb.append("echo \"GRANTED_COUNT=\$GCNT\"")
            return sb.toString()
        }

        private fun resolveRequestedRuntimePermissions(
            context: Context?,
            packageName: String
        ): List<String> {
            val resolvedContext = context ?: runCatching {
                Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication")
                    .invoke(null) as? Context
            }.getOrNull()

            // For repackaged `.csN` clones installed only in UID 95/secondary users, inspect base package on User 0
            val lookupPkg = com.clonespace.app.data.cloner.ApkMultiCloner
                .parseCloneBaseAndIndex(packageName)?.first ?: packageName

            val requested = runCatching {
                @Suppress("DEPRECATION")
                resolvedContext?.packageManager
                    ?.getPackageInfo(lookupPkg, PackageManager.GET_PERMISSIONS)
                    ?.requestedPermissions
                    ?.toSet()
            }.getOrNull()

            if (requested.isNullOrEmpty()) {
                return FALLBACK_CORE_PERMISSIONS
            }
            val matched = GRANTABLE_RUNTIME_PERMISSIONS.filter { it in requested }
            return if (matched.isNotEmpty()) matched else listOf("android.permission.POST_NOTIFICATIONS")
        }
    }

    private val _appsFlow = MutableStateFlow<List<AppCloneItem>>(emptyList())
    override val appsFlow: Flow<List<AppCloneItem>> = _appsFlow.asStateFlow()

    override suspend fun refreshApps(
        context: Context,
        profiles: List<UserProfile>,
        includeSystemApps: Boolean
    ): Result<List<AppCloneItem>> = withContext(Dispatchers.IO) {
        try {
            // 1. Fetch package list on User 0
            val cmd = if (includeSystemApps) "pm list packages" else "pm list packages -3"
            val user0PackagesResult = ShellCommander.execute(cmd)
            val user0PackageNames = user0PackagesResult.getOrThrow()
                .lines()
                .map { it.trim().removePrefix("package:").trim() }
                .filter { it.isNotEmpty() }
                .toSet()

            // 2. Fetch packages installed in other user profiles to cross-reference
            val profileAppMap = mutableMapOf<Int, Set<String>>()
            val extraRepackagedPackages = mutableSetOf<String>()
            for (profile in profiles) {
                if (profile.id == 0) {
                    profileAppMap[0] = user0PackageNames
                } else if (profile.isRunning || profile.isCloneTarget) {
                    val profileCmd = "pm list packages --user ${profile.id}"
                    val result = ShellCommander.execute(profileCmd)
                    if (result.isSuccess) {
                        val pkgs = result.getOrNull()
                            ?.lines()
                            ?.map { it.trim().removePrefix("package:").trim() }
                            ?.filter { it.isNotEmpty() }
                            ?.toSet() ?: emptySet()
                        profileAppMap[profile.id] = pkgs
                        // Include repackaged multi-clones (`.cs2`, `.cs3`, ...) installed exclusively in target space
                        for (pkg in pkgs) {
                            if (pkg !in user0PackageNames &&
                                com.clonespace.app.data.cloner.ApkMultiCloner.isRepackagedClonePackage(pkg)
                            ) {
                                extraRepackagedPackages.add(pkg)
                            }
                        }
                    }
                }
            }

            // 3. Batch query PackageManager in a SINGLE IPC call to avoid freezing system_server
            val pm = context.packageManager
            val installedPackagesList = try {
                pm.getInstalledPackages(0)
            } catch (e: Exception) {
                emptyList()
            }
            val packageInfoMap = installedPackagesList.associateBy { it.packageName }

            val allPackageNames = user0PackageNames + extraRepackagedPackages
            val items = ArrayList<AppCloneItem>(allPackageNames.size)

            for (pkg in allPackageNames) {
                val cloneMeta = com.clonespace.app.data.cloner.ApkMultiCloner.parseCloneBaseAndIndex(pkg)
                val pkgInfo = packageInfoMap[pkg] ?: cloneMeta?.let { packageInfoMap[it.first] }
                val appInfo = pkgInfo?.applicationInfo

                val baseLabel = if (appInfo != null) {
                    try {
                        pm.getApplicationLabel(appInfo).toString()
                    } catch (e: Exception) {
                        cloneMeta?.first ?: pkg
                    }
                } else {
                    cloneMeta?.first ?: pkg
                }
                val label = if (cloneMeta != null && pkg !in packageInfoMap) {
                    "$baseLabel #${cloneMeta.second}"
                } else {
                    baseLabel
                }

                val isSystem = if (cloneMeta != null) {
                    false
                } else if (appInfo != null) {
                    (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                } else {
                    false
                }

                val versionName = pkgInfo?.versionName ?: "1.0"

                val icon = if (appInfo != null) {
                    try {
                        val drawable = appInfo.loadIcon(pm)
                        createIconThumbnail(drawable)
                    } catch (e: Throwable) {
                        null
                    }
                } else {
                    null
                }

                val installedProfiles = profileAppMap.filter { (_, pkgs) ->
                    pkgs.contains(pkg)
                }.keys.toSet()

                items.add(
                    AppCloneItem(
                        packageName = pkg,
                        appLabel = label,
                        versionName = versionName,
                        isSystemApp = isSystem,
                        installedProfileIds = installedProfiles,
                        iconBitmap = icon
                    )
                )
            }

            val sortedItems = items.sortedWith(compareBy({ it.appLabel.lowercase() }, { it.packageName }))
            _appsFlow.value = sortedItems
            Result.success(sortedItems)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    override suspend fun cloneApp(
        targetUserId: Int,
        packageName: String,
        isDualMessenger: Boolean,
        context: Context?
    ): Result<Unit> {
        val cmd = "(am start-user -w $targetUserId >/dev/null 2>&1 || true) ; " +
            "(cmd package install-existing --user $targetUserId $packageName || pm install-existing --user $targetUserId $packageName) && " +
            "(cmd package enable --user $targetUserId $packageName >/dev/null 2>&1 || true)"
        val result = ShellCommander.execute(cmd)
        return result.mapCatching {
            // Update local state flow immediately
            updateAppMembership(packageName, targetUserId, isAdded = true)
            // Automatically repair Dual Messenger services & grant runtime permissions (Location, Notifications, etc.)
            if (isDualMessenger) {
                val perms = resolveRequestedRuntimePermissions(context, packageName)
                val postScript = StringBuilder()
                if (provisionedDualMessengerUsers.add(targetUserId)) {
                    postScript.append(buildDualMessengerProvisioningScript(targetUserId)).append(" ; ")
                }
                postScript.append(buildPermissionGrantScript(targetUserId, packageName, perms))
                ShellCommander.execute(postScript.toString())
            }
            Unit
        }
    }

    override suspend fun batchCloneApps(
        targetUserId: Int,
        packageNames: List<String>,
        isDualMessenger: Boolean,
        context: Context?,
        onProgress: (current: Int, total: Int, packageName: String) -> Unit
    ): Result<Int> {
        var successCount = 0
        val total = packageNames.size

        // Ensure target profile (and Dual Messenger support services if applicable) is ready once before batch cloning
        val prepCmd = StringBuilder("am start-user -w $targetUserId >/dev/null 2>&1 || true")
        if (isDualMessenger && provisionedDualMessengerUsers.add(targetUserId)) {
            prepCmd.append(" ; ").append(buildDualMessengerProvisioningScript(targetUserId))
        }
        ShellCommander.execute(prepCmd.toString())

        for ((index, pkg) in packageNames.withIndex()) {
            onProgress(index + 1, total, pkg)
            val result = ShellCommander.execute(
                "(cmd package install-existing --user $targetUserId $pkg || pm install-existing --user $targetUserId $pkg) && " +
                    "(cmd package enable --user $targetUserId $pkg >/dev/null 2>&1 || true)"
            )
            if (result.isSuccess) {
                successCount++
                updateAppMembership(pkg, targetUserId, isAdded = true)
                if (isDualMessenger) {
                    val perms = resolveRequestedRuntimePermissions(context, pkg)
                    ShellCommander.execute(buildPermissionGrantScript(targetUserId, pkg, perms))
                }
            }
        }
        return Result.success(successCount)
    }

    override suspend fun grantAppPermissions(
        targetUserId: Int,
        packageName: String,
        isDualMessenger: Boolean,
        context: Context?
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (targetUserId == 0) {
            return@withContext Result.failure(
                IllegalArgumentException("Sécurité : Le profil principal (UID 0) n'est pas concerné par cette réparation.")
            )
        }

        val perms = resolveRequestedRuntimePermissions(context, packageName)
        val script = StringBuilder("am start-user -w $targetUserId >/dev/null 2>&1 || true ; ")
        if (isDualMessenger) {
            provisionedDualMessengerUsers.add(targetUserId)
            script.append(buildDualMessengerProvisioningScript(targetUserId)).append(" ; ")
        } else {
            script.append("settings put --user $targetUserId secure location_mode 3 >/dev/null 2>&1 || true ; ")
        }
        script.append(buildPermissionGrantScript(targetUserId, packageName, perms))

        ShellCommander.execute(script.toString()).map { out ->
            Regex("""GRANTED_COUNT=(\d+)""").find(out)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        }
    }

    override suspend fun multiCloneApp(
        context: Context,
        targetUserId: Int,
        sourcePackageName: String,
        sourceAppLabel: String,
        count: Int,
        isDualMessenger: Boolean,
        onProgress: (current: Int, total: Int, status: String) -> Unit
    ): Result<List<String>> {
        if (isDualMessenger) {
            provisionedDualMessengerUsers.add(targetUserId)
        }
        return com.clonespace.app.data.cloner.ApkMultiCloner.createMultipleClones(
            context = context,
            targetUserId = targetUserId,
            sourcePackageName = sourcePackageName,
            sourceAppLabel = sourceAppLabel,
            count = count,
            isDualMessenger = isDualMessenger,
            onProgress = onProgress
        )
    }

    override suspend fun removeClone(
        targetUserId: Int,
        packageName: String
    ): Result<Unit> {
        val cmd = "pm disable-user --user $targetUserId $packageName 2>/dev/null ; pm uninstall --user $targetUserId $packageName"
        val result = ShellCommander.execute(cmd)
        return result.mapCatching {
            CloneLaunchActivity.removeRecentsCard(targetUserId, packageName)
            updateAppMembership(packageName, targetUserId, isAdded = false)
            Unit
        }
    }

    override suspend fun launchApp(
        targetUserId: Int,
        packageName: String
    ): Result<Unit> {
        return CloneLaunchActivity.executeCrossUserLaunch(targetUserId, packageName)
    }

    override fun createHomeScreenShortcut(
        context: Context,
        targetUserId: Int,
        packageName: String,
        appLabel: String
    ): Result<Unit> {
        return try {
            if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
                return Result.failure(IllegalStateException("Home screen shortcut pinning is not supported on this launcher."))
            }

            val launchIntent = Intent(context, CloneLaunchActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse("clonespace://recents/$targetUserId/$packageName")
                putExtra(CloneLaunchActivity.EXTRA_USER_ID, targetUserId)
                putExtra(CloneLaunchActivity.EXTRA_PACKAGE_NAME, packageName)
                putExtra(CloneLaunchActivity.EXTRA_APP_LABEL, appLabel)
                flags = Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            }

            val pm = context.packageManager
            val appIcon: Drawable = try {
                pm.getApplicationIcon(packageName)
            } catch (e: Exception) {
                context.packageManager.defaultActivityIcon
            }

            val bitmap = createIconThumbnail(appIcon)
            val iconCompat = IconCompat.createWithBitmap(bitmap)

            val shortcutId = "clonespace_${targetUserId}_$packageName"
            val shortcutTitle = "$appLabel (U$targetUserId)"

            val pinShortcutInfo = ShortcutInfoCompat.Builder(context, shortcutId)
                .setIcon(iconCompat)
                .setShortLabel(shortcutTitle)
                .setLongLabel("$shortcutTitle Workspace")
                .setIntent(launchIntent)
                .build()

            val success = ShortcutManagerCompat.requestPinShortcut(context, pinShortcutInfo, null)
            if (success) Result.success(Unit) else Result.failure(IllegalStateException("Shortcut request rejected"))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun updateAppMembership(packageName: String, userId: Int, isAdded: Boolean) {
        val currentList = _appsFlow.value.toMutableList()
        val index = currentList.indexOfFirst { it.packageName == packageName }
        if (index != -1) {
            val item = currentList[index]
            val updatedProfiles = if (isAdded) {
                item.installedProfileIds + userId
            } else {
                item.installedProfileIds - userId
            }
            currentList[index] = item.copy(installedProfileIds = updatedProfiles)
            _appsFlow.value = currentList
        }
    }

    private fun createIconThumbnail(drawable: Drawable): Bitmap {
        val size = 72 // 72x72 px = only ~20 KB per icon
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bitmap
    }
}
