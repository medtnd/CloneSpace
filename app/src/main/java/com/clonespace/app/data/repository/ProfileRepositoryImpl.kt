package com.clonespace.app.data.repository

import android.content.Context
import androidx.core.content.pm.ShortcutManagerCompat
import com.clonespace.app.CloneLaunchActivity
import com.clonespace.app.data.model.UserProfile
import com.clonespace.app.data.shizuku.ShellCommander
import java.util.regex.Pattern
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class ProfileRepositoryImpl : ProfileRepository {

    private val _profilesFlow = MutableStateFlow<List<UserProfile>>(emptyList())
    override val profilesFlow: Flow<List<UserProfile>> = _profilesFlow.asStateFlow()

    // Example line: UserInfo{0:Owner:13} running  OR  UserInfo{10:Work Profile:30}
    private val userInfoPattern = Pattern.compile(
        """UserInfo\{(\d+):([^:]+):([0-9a-fA-F]+)\}(?:\s*(running))?"""
    )

    companion object {
        // Core non-launcher system services required for Android, WebView, Games & Google Play Store to operate without crashes
        private val ESSENTIAL_CORE_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.google.android.webview",
            "com.android.webview",
            "com.google.android.trichromelibrary",
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.google.android.ext.services",
            "com.google.android.ext.shared",
            "com.android.providers.downloads",
            "com.android.providers.downloads.ui",
            "com.android.providers.media",
            "com.google.android.providers.media.module",
            "com.android.externalstorage",
            "com.android.mtp",
            "com.aistudio.clonespace.vqxkpl",
            "com.clonespace.app"
        )

        private const val CLONESPACE_PACKAGE = "com.aistudio.clonespace.vqxkpl"
        private const val QUICK_RESET_COMPONENT =
            "com.aistudio.clonespace.vqxkpl/com.clonespace.app.QuickResetProfileActivity"

        // The ONLY user-facing apps desired after profile creation:
        // Play Store, Mes fichiers, Galerie, Firefox, and Rips by Triumph.
        // Note: CloneSpace + QuickResetProfileActivity are added ONLY for Standard Secondary Users (never Work Profile, Secure Folder, or Dual Messenger).
        private val DESIRED_STARTER_APPS = listOf(
            // 1. Google Play Store
            "com.android.vending",
            // 2. Mes fichiers (Samsung My Files + AOSP/OEM File Managers)
            "com.sec.android.app.myfiles",
            "com.google.android.documentsui",
            "com.android.documentsui",
            "com.mi.android.globalFileexplorer",
            "com.coloros.filemanager",
            "com.oneplus.filemanager",
            // 3. Galerie (Samsung Gallery + OEM/AOSP Galleries)
            "com.sec.android.gallery3d",
            "com.miui.gallery",
            "com.coloros.gallery3d",
            "com.oneplus.gallery",
            "com.android.gallery3d",
            // 4. Firefox (Standard, Beta, Nightly/Fenix, Focus/Klar)
            "org.mozilla.firefox",
            "org.mozilla.firefox_beta",
            "org.mozilla.fenix",
            "org.mozilla.focus",
            "org.mozilla.klar",
            // 5. Rips by Triumph (known package identifiers)
            "com.triumph.rips",
            "io.triumph.rips",
            "app.triumph.rips",
            "com.triumphlabs.rips",
            "com.triumph.app",
            "com.rips.triumph",
            "com.rips.app",
            "co.triumph.rips",
            "gg.triumph.rips"
        )

        /**
         * Dynamically discovers the exact package names of "Rips by Triumph" and "Firefox"
         * installed on the main profile (User 0) by checking both package names and app labels.
         */
        suspend fun discoverFirefoxAndRipsPackagesFromUser0(): Set<String> {
            val discovered = mutableSetOf<String>()

            // 1. Check via User 0 third-party package list from shell
            val user0ThirdPartyOut = ShellCommander.execute("pm list packages -3 --user 0 2>/dev/null")
                .getOrNull().orEmpty()
            for (line in user0ThirdPartyOut.lineSequence()) {
                val pkg = line.trim().removePrefix("package:").trim()
                if (pkg.isEmpty()) continue
                val lowerPkg = pkg.lowercase()
                if (lowerPkg.contains("firefox") ||
                    lowerPkg.contains("mozilla") ||
                    lowerPkg.contains("fenix") ||
                    lowerPkg.contains("triumph") ||
                    lowerPkg.contains("rips")
                ) {
                    discovered.add(pkg)
                }
            }

            // 2. Check via Android PackageManager app labels in User 0 (catches apps even if package name differs from label)
            try {
                val appContext = Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication")
                    .invoke(null) as? Context
                val pm = appContext?.packageManager
                if (pm != null) {
                    val installedApps = pm.getInstalledApplications(0)
                    for (appInfo in installedApps) {
                        val pkg = appInfo.packageName ?: continue
                        val lowerPkg = pkg.lowercase()
                        val label = try {
                            pm.getApplicationLabel(appInfo).toString().lowercase()
                        } catch (_: Throwable) {
                            ""
                        }
                        val isFirefox = lowerPkg.contains("firefox") ||
                            lowerPkg.contains("mozilla") ||
                            label.contains("firefox")
                        val isRipsByTriumph = lowerPkg.contains("triumph") ||
                            lowerPkg.contains("rips") ||
                            label.contains("rips by triumph") ||
                            label.contains("triumph") ||
                            label == "rips" ||
                            label.startsWith("rips ")
                        if (isFirefox || isRipsByTriumph) {
                            discovered.add(pkg)
                        }
                    }
                }
            } catch (_: Throwable) {
                // Fallback to shell package matching already performed above
            }

            return discovered
        }

        // Google bloatware & auto-provisioning packages that try to install/enable Google apps automatically
        private val GOOGLE_AUTO_INSTALL_AND_BLOAT_PACKAGES = listOf(
            "com.google.android.partnersetup",
            "com.google.android.onetimeinitializer",
            "com.google.android.apps.restore",
            "com.google.android.setupwizard",
            "com.android.managedprovisioning",
            "com.google.android.gm",
            "com.google.android.youtube",
            "com.google.android.apps.youtube.music",
            "com.android.chrome",
            "com.google.android.apps.maps",
            "com.google.android.apps.docs",
            "com.google.android.apps.docs.editors.docs",
            "com.google.android.apps.docs.editors.sheets",
            "com.google.android.apps.docs.editors.slides",
            "com.google.android.apps.photos",
            "com.google.android.apps.tachyon",
            "com.google.android.apps.meetings",
            "com.google.android.googlequicksearchbox",
            "com.google.android.apps.bard",
            "com.google.android.calendar",
            "com.google.android.keep",
            "com.google.android.videos",
            "com.google.android.music",
            "com.google.android.apps.books",
            "com.google.android.play.games",
            "com.google.android.apps.magazines",
            "com.google.android.apps.podcasts",
            "com.google.android.apps.walletnfcrel",
            "com.google.android.apps.nbu.paisa.user",
            "com.google.android.apps.messaging",
            "com.google.android.contacts",
            "com.google.android.dialer",
            "com.google.android.calculator",
            "com.google.android.deskclock",
            "com.google.android.apps.fitness",
            "com.google.android.apps.translate",
            "com.google.android.apps.chromecast.app",
            "com.google.android.apps.subscriptions.red",
            "com.google.android.apps.nbu.files"
        )

        private val KNOWN_LAUNCHERS = listOf(
            "com.sec.android.app.launcher",
            "com.google.android.apps.nexuslauncher",
            "com.miui.home",
            "com.android.launcher3",
            "com.oppo.launcher",
            "com.oneplus.launcher",
            "com.huawei.android.launcher",
            "com.nothing.launcher"
        )

        /**
         * Queries all packages with a MAIN/LAUNCHER icon in the given user profile.
         */
        suspend fun getLauncherVisiblePackagesInProfile(userId: Int): Set<String> {
            val packages = mutableSetOf<String>()
            val queryCmd =
                "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER --user $userId 2>/dev/null"
            val queryOut = ShellCommander.execute(queryCmd).getOrNull().orEmpty()
            for (line in queryOut.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.contains("/") && !trimmed.startsWith(" ")) {
                    val pkg = trimmed.substringBefore("/").trim()
                    if (pkg.isNotEmpty() && !pkg.contains(" ")) {
                        packages.add(pkg)
                    }
                } else if (trimmed.contains("/")) {
                    val pkg = trimmed.substringBefore("/").substringAfterLast(" ").trim()
                    if (pkg.isNotEmpty()) {
                        packages.add(pkg)
                    }
                }
            }

            val thirdPartyOut = ShellCommander.execute("pm list packages -3 --user $userId 2>/dev/null")
                .getOrNull().orEmpty()
            for (line in thirdPartyOut.lineSequence()) {
                val pkg = line.trim().removePrefix("package:").trim()
                if (pkg.isNotEmpty()) {
                    packages.add(pkg)
                }
            }
            return packages
        }

        /**
         * Configures a newly created profile so that:
         * 1. Automatic Google suite installation (Gmail, YouTube, Chrome, Maps, Drive, Photos, Meet, Google Search, etc.)
         *    and other pre-installed bloatware launcher apps are disabled and uninstalled.
         * 2. ONLY Google Play Store, Mes fichiers (My Files), Galerie (Gallery), Firefox, Rips by Triumph,
         *    and CloneSpace (for in-profile 1-click Reset) are kept and explicitly installed/enabled from User 0.
         * 3. WebView/Trichrome and anti-kill protections are applied so Rips by Triumph never closes by itself.
         */
        suspend fun configureMinimalStarterAppsForProfile(
            userId: Int,
            isStandardSecondaryUser: Boolean = true
        ) {
            if (userId == 0) return

            val dynamicUser0Targets = discoverFirefoxAndRipsPackagesFromUser0()
            val allowedSet = (ESSENTIAL_CORE_PACKAGES + DESIRED_STARTER_APPS + dynamicUser0Targets + KNOWN_LAUNCHERS).toSet()

            // Gather all launcher-visible apps in the new profile + any pre-installed com.google.* bloatware
            val launcherPkgs = getLauncherVisiblePackagesInProfile(userId)
            val googlePkgsOut = ShellCommander.execute("pm list packages --user $userId com.google 2>/dev/null")
                .getOrNull().orEmpty()
            val installedGooglePkgs = googlePkgsOut.lineSequence()
                .map { it.trim().removePrefix("package:").trim() }
                .filter { it.isNotEmpty() }
                .toSet()

            val packagesToRemove = (launcherPkgs + installedGooglePkgs + GOOGLE_AUTO_INSTALL_AND_BLOAT_PACKAGES)
                .filter { pkg ->
                    !allowedSet.contains(pkg) &&
                        !pkg.startsWith("com.aistudio.clonespace") &&
                        pkg != "com.clonespace.app" &&
                        !pkg.startsWith("com.google.android.overlay") &&
                        !pkg.startsWith("com.google.android.modulemetadata") &&
                        !pkg.startsWith("com.google.android.networkstack") &&
                        !pkg.startsWith("com.google.android.captiveportallogin") &&
                        !pkg.startsWith("com.google.android.trichrome") &&
                        !pkg.startsWith("com.google.android.webview") &&
                        !pkg.startsWith("com.google.android.ext.")
                }
                .toSet()

            val cmds = mutableListOf<String>()

            // Disable Android 12+ Phantom Process Killer and set provisioning flags
            cmds.add("device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null || true")
            cmds.add("settings put global settings_enable_monitor_phantom_procs false 2>/dev/null || true")
            cmds.add("settings put --user $userId secure user_setup_complete 1")
            cmds.add("settings put --user $userId secure tv_user_setup_complete 1")
            cmds.add("settings put --user $userId global device_provisioned 1")

            for (pkg in packagesToRemove) {
                cmds.add("pm disable-user --user $userId $pkg 2>/dev/null ; pm uninstall --user $userId $pkg 2>/dev/null || true")
            }

            // Explicitly ensure Play Store, Mes fichiers, Galerie, Firefox, Rips by Triumph, and WebView/GMS
            // are installed from User 0 and enabled in this profile.
            // Install CloneSpace + QuickResetProfileActivity ONLY inside Standard Secondary Users!
            val baseCore = mutableListOf(
                "com.google.android.gms",
                "com.google.android.gsf",
                "com.google.android.webview",
                "com.android.webview",
                "com.google.android.trichromelibrary"
            )
            if (isStandardSecondaryUser) {
                baseCore.add(CLONESPACE_PACKAGE)
            }
            val packagesToEnsurePresent = (baseCore + DESIRED_STARTER_APPS + dynamicUser0Targets).distinct()

            for (pkg in packagesToEnsurePresent) {
                cmds.add(
                    "(pm install-existing --user $userId $pkg 2>/dev/null || cmd package install-existing --user $userId $pkg 2>/dev/null) ; " +
                        "pm enable --user $userId $pkg 2>/dev/null || true"
                )
            }

            if (isStandardSecondaryUser) {
                cmds.add("pm enable --user $userId $QUICK_RESET_COMPONENT 2>/dev/null || true")
            } else {
                cmds.add(
                    "pm disable-user --user $userId $QUICK_RESET_COMPONENT 2>/dev/null ; " +
                        "pm uninstall --user $userId $CLONESPACE_PACKAGE 2>/dev/null || true"
                )
            }

            // Stabilize Rips by Triumph, Firefox, and (for Standard Secondary Users) CloneSpace against background kills
            val priorityList = mutableListOf(
                "org.mozilla.firefox",
                "com.triumph.rips",
                "io.triumph.rips",
                "app.triumph.rips"
            )
            if (isStandardSecondaryUser) {
                priorityList.add(CLONESPACE_PACKAGE)
            }
            val priorityPkgs = (dynamicUser0Targets + priorityList).distinct()

            for (pkg in priorityPkgs) {
                cmds.add(
                    "cmd deviceidle whitelist +$pkg 2>/dev/null || true ; " +
                    "am set-standby-bucket --user $userId $pkg active 2>/dev/null || true ; " +
                    "cmd activity set-inactive --user $userId $pkg false 2>/dev/null || true ; " +
                    "cmd appops set --user $userId $pkg RUN_IN_BACKGROUND allow 2>/dev/null ; " +
                    "cmd appops set --user $userId $pkg RUN_ANY_IN_BACKGROUND allow 2>/dev/null ; " +
                    "cmd appops set --user $userId $pkg WAKE_LOCK allow 2>/dev/null ; " +
                    "cmd appops set --user $userId $pkg HIGH_SAMPLING_RATE_SENSORS allow 2>/dev/null || true"
                )
            }

            // Execute in batches to avoid command length limits
            cmds.chunked(20).forEach { chunk ->
                ShellCommander.execute(chunk.joinToString(" ; "))
            }
        }

        /**
         * Refreshes the system Home Launcher and purges any orphaned shortcuts or ghost clone icons
         * left behind when a Standard Secondary User / Clone profile was deleted.
         */
        suspend fun purgeGhostLauncherIcons(context: Context?, activeUserIds: Set<Int>): Int {
            var cleanedItems = 0

            // 1. Clean up orphaned CloneSpace pinned & dynamic shortcuts via ShortcutManagerCompat
            if (context != null) {
                try {
                    val allShortcuts = ShortcutManagerCompat.getShortcuts(
                        context,
                        ShortcutManagerCompat.FLAG_MATCH_PINNED or
                            ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or
                            ShortcutManagerCompat.FLAG_MATCH_CACHED or
                            ShortcutManagerCompat.FLAG_MATCH_MANIFEST
                    )
                    val orphanedShortcutIds = allShortcuts.mapNotNull { shortcut ->
                        val id = shortcut.id
                        if (id.startsWith("clonespace_")) {
                            val parts = id.split("_")
                            val uid = parts.getOrNull(1)?.toIntOrNull()
                            if (uid != null && !activeUserIds.contains(uid)) {
                                id
                            } else {
                                null
                            }
                        } else {
                            null
                        }
                    }
                    if (orphanedShortcutIds.isNotEmpty()) {
                        cleanedItems += orphanedShortcutIds.size
                        ShortcutManagerCompat.disableShortcuts(
                            context,
                            orphanedShortcutIds,
                            "Ce profil a été supprimé."
                        )
                        ShortcutManagerCompat.removeLongLivedShortcuts(context, orphanedShortcutIds)
                        ShortcutManagerCompat.removeDynamicShortcuts(context, orphanedShortcutIds)
                    }
                } catch (_: Throwable) {
                }
            }

            // 2. Finalize removal of any half-deleted / guest / orphaned profiles in UserManager
            val rawUsers = ShellCommander.execute("pm list users").getOrNull().orEmpty()
            val orphanRegex = Regex("""UserInfo\{(\d+):[^}]*\}.*(?:removed|partial|guest)""", RegexOption.IGNORE_CASE)
            for (line in rawUsers.lines()) {
                val m = orphanRegex.find(line)
                val orphanId = m?.groupValues?.getOrNull(1)?.toIntOrNull()
                if (orphanId != null && orphanId != 0) {
                    ShellCommander.execute("am stop-user -f $orphanId 2>/dev/null ; pm remove-user $orphanId 2>/dev/null || true")
                    cleanedItems++
                }
            }

            // 3. Detect the current default Home Launcher and force-refresh its icon cache
            val resolvedHome = ShellCommander.execute(
                "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null"
            ).getOrNull().orEmpty()

            val detectedLauncher = resolvedHome.lines()
                .lastOrNull { it.contains("/") }
                ?.substringBefore("/")
                ?.trim()

            val launchersToRefresh = LinkedHashSet<String>()
            if (!detectedLauncher.isNullOrBlank() && detectedLauncher != "android") {
                launchersToRefresh.add(detectedLauncher)
            }
            launchersToRefresh.addAll(KNOWN_LAUNCHERS)

            val stopLauncherCmds = launchersToRefresh.joinToString(" ; ") { pkg ->
                "am force-stop $pkg 2>/dev/null || true"
            }
            ShellCommander.execute(
                "cmd shortcut reset-throttling 2>/dev/null || true ; $stopLauncherCmds"
            )
            return cleanedItems
        }
    }

    override suspend fun refreshProfiles(): Result<List<UserProfile>> {
        val result = ShellCommander.execute("pm list users")
        return result.mapCatching { output ->
            val userTypesMap = fetchUserTypesFromDumpsys()
            val parsedList = parseProfiles(output, userTypesMap)
            // Keep QuickResetProfileActivity disabled in User 0 (only Standard Secondary Users get the in-profile icon)
            ShellCommander.execute("pm disable-user --user 0 $QUICK_RESET_COMPONENT 2>/dev/null || true")

            for (profile in parsedList) {
                if (profile.isOwner) continue

                if (profile.isStandardSecondaryUser && profile.isRunning) {
                    // ONLY Standard Secondary Users get CloneSpace + QuickResetProfileActivity enabled
                    ShellCommander.execute(
                        "cmd user set-quiet-mode --user ${profile.id} false 2>/dev/null ; " +
                            "settings put --user ${profile.id} secure user_setup_complete 1 ; " +
                            "settings put --user ${profile.id} global device_provisioned 1 ; " +
                            "(pm install-existing --user ${profile.id} $CLONESPACE_PACKAGE 2>/dev/null || " +
                            "cmd package install-existing --user ${profile.id} $CLONESPACE_PACKAGE 2>/dev/null) ; " +
                            "pm enable --user ${profile.id} $CLONESPACE_PACKAGE 2>/dev/null ; " +
                            "pm enable --user ${profile.id} $QUICK_RESET_COMPONENT 2>/dev/null ; " +
                            "pm install-existing --user ${profile.id} com.google.android.webview 2>/dev/null ; " +
                            "pm enable --user ${profile.id} com.google.android.webview 2>/dev/null || true"
                    )
                } else if (!profile.isStandardSecondaryUser) {
                    // Work Profile, Dossier sécurisé (Secure Folder), Double messagerie (Dual Messenger), OEM Clone, Guest:
                    // NEVER install Reset Profil here — and automatically clean up any leftover icon from earlier versions.
                    ShellCommander.execute(
                        "pm disable-user --user ${profile.id} $QUICK_RESET_COMPONENT 2>/dev/null ; " +
                            "pm uninstall --user ${profile.id} $CLONESPACE_PACKAGE 2>/dev/null || true"
                    )
                }
            }
            _profilesFlow.value = parsedList
            parsedList
        }
    }

    private suspend fun fetchUserTypesFromDumpsys(): Map<Int, String> {
        val map = mutableMapOf<Int, String>()
        val dumpOut = ShellCommander.execute("dumpsys user 2>/dev/null | grep -E 'UserInfo\\{|Type:'")
            .getOrNull().orEmpty()
        var currentId: Int? = null
        for (line in dumpOut.lineSequence()) {
            val userMatcher = userInfoPattern.matcher(line)
            if (userMatcher.find()) {
                currentId = userMatcher.group(1)?.toIntOrNull()
            } else if (currentId != null && line.contains("Type:")) {
                val typeStr = line.substringAfter("Type:").trim()
                if (typeStr.isNotEmpty()) {
                    map[currentId] = typeStr
                }
            }
        }
        return map
    }

    private fun extractCreatedUserId(output: String?): Int? {
        if (output.isNullOrBlank()) return null
        val idMatch = Regex("""(?:created user id|user id)\s*(\d+)""", RegexOption.IGNORE_CASE)
            .find(output)
        return idMatch?.groupValues?.get(1)?.toIntOrNull()
    }

    override suspend fun createWorkspace(name: String, isManaged: Boolean): Result<UserProfile> {
        val sanitizedName = name.replace("\"", "\\\"").trim()

        val creationResult: Result<Pair<Int, String>> = if (isManaged) {
            ShellCommander.execute("pm create-user --profileOf 0 --managed \"$sanitizedName\"")
                .mapCatching { out ->
                    val id = extractCreatedUserId(out)
                        ?: throw IllegalStateException("Could not parse user ID from output: $out")
                    id to out
                }
        } else {
            // 1. Try full.SECONDARY first (works on Pixel/AOSP/Xiaomi/OnePlus with multi-user enabled)
            val fullRes = ShellCommander.execute("pm create-user \"$sanitizedName\"")
            val fullId = extractCreatedUserId(fullRes.getOrNull())
            if (fullId != null) {
                Result.success(fullId to fullRes.getOrNull().orEmpty())
            } else {
                // 2. Fallback to android.os.usertype.profile.CLONE (Samsung One UI Galaxy phones,
                //    where full.SECONDARY is locked to 0 by Samsung).
                val cloneRes = ShellCommander.execute(
                    "pm create-user --profileOf 0 --user-type android.os.usertype.profile.CLONE \"$sanitizedName\""
                )
                val cloneId = extractCreatedUserId(cloneRes.getOrNull())
                if (cloneId != null) {
                    Result.success(cloneId to cloneRes.getOrNull().orEmpty())
                } else {
                    // 3. Fallback to android.os.usertype.profile.PRIVATE (Android 15 / Samsung One UI 7:
                    //    separate maxAllowed=1 slot when profile.CLONE is already taken by Samsung Double messagerie
                    //    or another clone profile!). NEVER fall back to --managed (Work Profile).
                    val privateRes = ShellCommander.execute(
                        "pm create-user --profileOf 0 --user-type android.os.usertype.profile.PRIVATE \"$sanitizedName\""
                    )
                    val privateId = extractCreatedUserId(privateRes.getOrNull())
                    if (privateId != null) {
                        Result.success(privateId to privateRes.getOrNull().orEmpty())
                    } else {
                        val existing = _profilesFlow.value.filter { !it.isOwner }
                        val existingSummary = existing.joinToString(", ") { "${it.name} (UID ${it.id}, ${it.type.badge})" }
                        val rawErr = cloneRes.exceptionOrNull()?.message
                            ?: cloneRes.getOrNull()
                            ?: privateRes.exceptionOrNull()?.message
                            ?: privateRes.getOrNull()
                            ?: "Limite de profils atteinte."
                        val friendlyMsg = if (rawErr.contains("Maximum number", ignoreCase = true) || rawErr.contains("code 6", ignoreCase = true)) {
                            "Limite Samsung atteinte (max 1 profil Clone autorisé). Profils existants : [$existingSummary]. " +
                                "Si un profil Clone existe déjà, utilisez 'Renouveler Standard Secondary User' ou supprimez l'ancien profil ; " +
                                "si Double messagerie (UID 95) occupe le slot Clone, désactivez Double messagerie dans Paramètres Samsung."
                        } else {
                            rawErr.trim()
                        }
                        Result.failure(IllegalStateException(friendlyMsg))
                    }
                }
            }
        }

        return creationResult.mapCatching { (newUserId, _) ->
            // 1. Start user, unlock in background, disable quiet mode, disable Google Block Store backup, and set user_setup_complete=1
            ShellCommander.execute(
                "am start-user -w $newUserId ; " +
                    "cmd user set-quiet-mode --user $newUserId false 2>/dev/null ; " +
                    "bmgr --user $newUserId enable false 2>/dev/null || true ; " +
                    "settings put --user $newUserId secure user_setup_complete 1 ; " +
                    "settings put --user $newUserId secure tv_user_setup_complete 1 ; " +
                    "settings put --user $newUserId global device_provisioned 1"
            )

            // 2. Remove all auto-installed Google bloatware & pre-populated system apps, keeping ONLY:
            //    Play Store, Mes fichiers, Galerie, Firefox, Rips by Triumph, and (ONLY for Standard Secondary User) CloneSpace Reset icon.
            configureMinimalStarterAppsForProfile(newUserId, isStandardSecondaryUser = !isManaged)

            // 3. Ensure GMS, GSF, and Play Store start 100% virgin in this new OS user
            ShellCommander.execute(
                "pm clear --user $newUserId com.google.android.gsf 2>/dev/null || true ; " +
                    "pm clear --user $newUserId com.google.android.gms 2>/dev/null || true ; " +
                    "pm clear --user $newUserId com.android.vending 2>/dev/null || true"
            )

            // Refresh profiles
            refreshProfiles()

            _profilesFlow.value.find { it.id == newUserId }
                ?: UserProfile(
                    id = newUserId,
                    name = sanitizedName,
                    flags = if (isManaged) 0x30 else 0x1010,
                    type = if (isManaged) com.clonespace.app.data.model.ProfileType.MANAGED_WORK else com.clonespace.app.data.model.ProfileType.SECONDARY,
                    isRunning = true
                )
        }
    }

    override suspend fun startProfile(userId: Int): Result<Unit> {
        val result = ShellCommander.execute(
            "am start-user -w $userId ; " +
                "cmd user set-quiet-mode --user $userId false ; " +
                "settings put --user $userId secure user_setup_complete 1 ; " +
                "settings put --user $userId global device_provisioned 1"
        )
        return result.mapCatching {
            refreshProfiles()
            Unit
        }
    }

    override suspend fun stopProfile(userId: Int): Result<Unit> {
        if (userId == 0) {
            return Result.failure(IllegalArgumentException("Security Guard: User 0 (Primary system owner) cannot be stopped."))
        }
        val result = ShellCommander.execute("am stop-user -f $userId")
        return result.mapCatching {
            refreshProfiles()
            Unit
        }
    }

    override suspend fun deleteProfile(userId: Int): Result<Unit> {
        if (userId == 0) {
            return Result.failure(IllegalArgumentException("Security Guard: User 0 (Primary system owner) cannot be deleted."))
        }

        val targetProfile = _profilesFlow.value.find { it.id == userId }

        // 1. Remove Recents task cards for this profile
        CloneLaunchActivity.removeAllCardsForUser(userId)

        // 2. Ensure the profile is briefly started so PackageManager can broadcast ACTION_PACKAGE_REMOVED
        // for every app icon in this profile before the user is removed (fixes Samsung One UI & Android
        // Clone profile ghost icons staying on the Home Screen after pm remove-user).
        ShellCommander.execute("am start-user -w $userId 2>/dev/null || true")
        val packagesToRemove = getLauncherVisiblePackagesInProfile(userId)
            .filter { it != "android" && it != "com.android.systemui" }

        if (packagesToRemove.isNotEmpty()) {
            val uninstallAllCmd = packagesToRemove.joinToString(" ; ") { pkg ->
                "pm disable-user --user $userId $pkg 2>/dev/null ; pm uninstall --user $userId $pkg 2>/dev/null || true"
            }
            ShellCommander.execute(uninstallAllCmd)
        }

        // 3. Only switch foreground to User 0 if this was a full secondary user (not a profile of User 0)
        val switchPrefix = if (targetProfile?.isProfileOfOwner == true) {
            ""
        } else {
            "am switch-user 0 2>/dev/null || true ; "
        }
        val result = ShellCommander.execute(
            "${switchPrefix}am stop-user -f $userId 2>/dev/null ; pm remove-user $userId"
        )

        return result.mapCatching {
            val refreshed = refreshProfiles().getOrDefault(emptyList())
            val activeIds = refreshed.map { it.id }.toSet()
            // 4. Refresh the Home Launcher and purge any remaining shortcuts/ghost icons
            purgeGhostLauncherIcons(null, activeIds)
            Unit
        }
    }

    /**
     * COMPLETELY RENEWS the Standard Secondary User like a BRAND-NEW PHONE:
     * 1. Completely destroys the old OS user (`pm remove-user $userId`), wiping `/data/system/users/<id>/settings_ssaid.xml`
     *    (its 256-bit `userkey` master key), hardware `keystore2` partition, `/data/user/<id>`, and `/data/user_de/<id>`.
     * 2. Purges external storage tracking directories for Rips by Triumph & Firefox and `/data/local/tmp`.
     * 3. Polls `pm list users` until `UserManagerService` finishes asynchronously releasing the `maxAllowed=1` slot
     *    (prevents Samsung One UI `code 6: Maximum number of that type already exists`).
     * 4. Creates a brand-new Standard Secondary User (`full.SECONDARY` or Samsung `profile.CLONE`) with a brand-new
     *    `userId`, brand-new 256-bit `userkey` -> 100% brand-new `ANDROID_ID` (SSAID) for Rips by Triumph, Firefox & Play Store.
     */
    override suspend fun resetProfileAsNew(userId: Int, context: Context?): Result<UserProfile> {
        if (userId == 0) {
            return Result.failure(IllegalArgumentException("Security Guard: User 0 (Primary system owner) cannot be reset."))
        }

        val currentProfiles = refreshProfiles().getOrDefault(_profilesFlow.value)
        val targetProfile = currentProfiles.find { it.id == userId }
        if (targetProfile == null || !targetProfile.isStandardSecondaryUser) {
            val typeLabel = targetProfile?.type?.displayName ?: "profil non autorisé"
            return Result.failure(
                IllegalArgumentException(
                    "Sécurité : Le reset profil est réservé uniquement au Standard Secondary User (bloqué sur $typeLabel — UID $userId)."
                )
            )
        }

        val randomSuffix = java.util.UUID.randomUUID().toString().take(4).uppercase()
        val newPhoneProfileName = "NewPhone-$randomSuffix"

        // 1. Purge external storage tracking leftovers for Rips by Triumph & Firefox before destroying the user
        val dynamicTargets = discoverFirefoxAndRipsPackagesFromUser0()
        val extCleanCmds = dynamicTargets.map { pkg ->
            "rm -rf /storage/emulated/$userId/Android/data/$pkg /storage/emulated/$userId/Android/media/$pkg 2>/dev/null || true"
        } + listOf("rm -rf /data/local/tmp/* /data/local/tmp/.* 2>/dev/null || true")
        ShellCommander.execute(extCleanCmds.joinToString(" ; "))

        // 2. Completely destroy the old OS user
        deleteProfile(userId)

        // 3. Wait/poll until UserManagerService completely releases the user slot (Samsung profile.CLONE has maxAllowed=1
        //    and removes user directories asynchronously over ~0.5-3 seconds after pm remove-user returns!)
        for (attempt in 1..15) {
            val rawUsers = ShellCommander.execute("pm list users").getOrNull().orEmpty()
            val stillPresent = rawUsers.lines().any { line ->
                line.contains("UserInfo{$userId:")
            }
            if (!stillPresent) break
            if (attempt == 4 || attempt == 9) {
                ShellCommander.execute("am stop-user -f $userId 2>/dev/null ; pm remove-user $userId 2>/dev/null || true")
            }
            kotlinx.coroutines.delay(400)
        }

        // 4. Create a brand-new Standard Secondary User (retry once after 1.8s if Samsung slot release is still finalizing)
        var createdResult = createWorkspace(newPhoneProfileName, isManaged = false)
        if (createdResult.isFailure) {
            val err = createdResult.exceptionOrNull()?.message.orEmpty()
            if (err.contains("Maximum number", ignoreCase = true) || err.contains("code 6", ignoreCase = true)) {
                kotlinx.coroutines.delay(1800)
                createdResult = createWorkspace(newPhoneProfileName, isManaged = false)
            }
        }

        return createdResult.mapCatching { newProfile ->
            val refreshed = refreshProfiles().getOrDefault(emptyList())
            val activeIds = refreshed.map { it.id }.toSet()
            purgeGhostLauncherIcons(context, activeIds)
            newProfile
        }
    }

    private fun parseProfiles(
        output: String,
        userTypesMap: Map<Int, String> = emptyMap()
    ): List<UserProfile> {
        val profiles = mutableListOf<UserProfile>()
        val lines = output.lines()

        for (line in lines) {
            if (line.contains("(removed)", ignoreCase = true)) continue
            val matcher = userInfoPattern.matcher(line)
            if (matcher.find()) {
                val idStr = matcher.group(1) ?: continue
                val name = matcher.group(2) ?: "Profile $idStr"
                val flagsStr = matcher.group(3) ?: "0"
                val runningStr = matcher.group(4)

                val id = idStr.toIntOrNull() ?: continue
                // Use toLongOrNull(16) so 8-digit unsigned Samsung OEM flags (e.g. 80001030, 20001010) never overflow Int.MAX_VALUE
                val flags = flagsStr.toLongOrNull(16)?.toInt() ?: flagsStr.toIntOrNull() ?: 0
                val isRunning = runningStr?.equals("running", ignoreCase = true) == true || id == 0
                val profileType = UserProfile.resolveType(id, name, flags, userTypesMap[id])

                profiles.add(
                    UserProfile(
                        id = id,
                        name = name,
                        flags = flags,
                        type = profileType,
                        isRunning = isRunning,
                        isCurrent = (id == 0)
                    )
                )
            }
        }

        // Always ensure User 0 is present if for any reason parsing missed it
        if (profiles.none { it.id == 0 }) {
            profiles.add(
                0,
                UserProfile(
                    id = 0,
                    name = "Owner",
                    flags = 0x13,
                    type = com.clonespace.app.data.model.ProfileType.OWNER_SYSTEM,
                    isRunning = true,
                    isCurrent = true
                )
            )
        }

        return profiles.sortedBy { it.id }
    }
}
