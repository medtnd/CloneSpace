package com.clonespace.app.data.repository

import android.content.Context
import android.os.Build
import androidx.core.content.pm.ShortcutManagerCompat
import com.clonespace.app.CloneLaunchActivity
import com.clonespace.app.data.model.ProfileType
import com.clonespace.app.data.model.UserProfile
import com.clonespace.app.data.shizuku.ShellCommander
import java.util.regex.Pattern
import kotlinx.coroutines.delay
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
        // Cache the winning secondary-user creation strategy ("CLONE", "FULL", "PRIVATE") across resets
        // so Samsung One UI never wastes ~700ms retrying a locked full.SECONDARY command on every reset.
        @Volatile
        private var preferredSecondaryStrategy: String? = null

        // Core non-launcher system services required for Android, Keyboard, WebView, Games & Play Store to operate without crashes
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
            "com.samsung.android.honeyboard",
            "com.google.android.inputmethod.latin",
            "com.google.android.configupdater",
            "com.aistudio.clonespace.vqxkpl",
            "com.clonespace.app"
        )

        private const val CLONESPACE_PACKAGE = "com.aistudio.clonespace.vqxkpl"
        private const val QUICK_RESET_COMPONENT =
            "com.aistudio.clonespace.vqxkpl/com.clonespace.app.QuickResetProfileActivity"

        // The ONLY user-facing apps desired after profile creation:
        // Play Store, Mes fichiers, Galerie, Firefox, and Rips by Triumph.
        // Note: CloneSpace + QuickResetProfileActivity are added ONLY for Standard Secondary Users.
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
         * installed on the main profile (User 0) using an optional pre-fetched User 0 package set
         * plus Android PackageManager app labels.
         */
        suspend fun discoverFirefoxAndRipsPackagesFromUser0(
            preFetchedUser0Packages: Set<String>? = null
        ): Set<String> {
            val discovered = mutableSetOf<String>()

            val user0Packages: Sequence<String> = if (preFetchedUser0Packages != null) {
                preFetchedUser0Packages.asSequence()
            } else {
                ShellCommander.execute("cmd package list packages -3 --user 0 2>/dev/null")
                    .getOrNull().orEmpty()
                    .lineSequence()
                    .map { it.trim().removePrefix("package:").trim() }
                    .filter { it.isNotEmpty() }
            }

            for (pkg in user0Packages) {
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

        // Google, Samsung, and OEM bloatware / auto-installers stripped BEFORE the new user boots
        // so they never launch, never download extra apps, and never appear on the Home Screen.
        private val AUTO_INSTALL_AND_BLOAT_PACKAGES = listOf(
            // Auto-provisioning & silent installers (Google)
            "com.google.android.partnersetup",
            "com.google.android.onetimeinitializer",
            "com.google.android.apps.restore",
            "com.google.android.setupwizard",
            "com.android.managedprovisioning",
            // Google suite bloat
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
            "com.google.android.apps.nbu.files",
            // Samsung auto-installers & preloaded bloat (only removed inside the secondary user)
            "com.sec.android.app.samsungapps",
            "com.samsung.android.app.omcagent",
            "com.samsung.android.app.spage",
            "com.samsung.android.game.gamehome",
            "com.samsung.android.aremoji",
            "com.samsung.android.bixby.agent",
            "com.samsung.android.app.tips",
            "com.samsung.android.app.watchmanager",
            "com.samsung.android.oneconnect",
            "com.samsung.android.scloud",
            "com.samsung.android.mobileservice",
            "com.dti.samsung",
            "com.aura.oobe.samsung",
            // Partner / Meta / Microsoft preloads
            "com.facebook.appmanager",
            "com.facebook.services",
            "com.facebook.system",
            "com.microsoft.appmanager",
            "com.microsoft.office.officehubrow",
            "com.netflix.partner.activation"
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

        private fun parseLauncherActivityPackages(rawOutput: String): Set<String> {
            val packages = mutableSetOf<String>()
            for (line in rawOutput.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.contains("/")) {
                    val pkg = if (!trimmed.startsWith(" ")) {
                        trimmed.substringBefore("/").trim()
                    } else {
                        trimmed.substringBefore("/").substringAfterLast(" ").trim()
                    }
                    if (pkg.isNotEmpty() && !pkg.contains(" ")) {
                        packages.add(pkg)
                    }
                }
            }
            return packages
        }

        private fun parsePackageList(rawOutput: String): Set<String> {
            val packages = mutableSetOf<String>()
            for (line in rawOutput.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.startsWith("package:")) {
                    val pkg = trimmed.removePrefix("package:").trim()
                    if (pkg.isNotEmpty()) {
                        packages.add(pkg)
                    }
                }
            }
            return packages
        }

        private fun isProtectedSystemPackage(pkg: String, allowedSet: Set<String>): Boolean {
            return allowedSet.contains(pkg) ||
                pkg.startsWith("com.aistudio.clonespace") ||
                pkg == "com.clonespace.app" ||
                pkg.startsWith("com.google.android.overlay") ||
                pkg.startsWith("com.google.android.modulemetadata") ||
                pkg.startsWith("com.google.android.networkstack") ||
                pkg.startsWith("com.google.android.captiveportallogin") ||
                pkg.startsWith("com.google.android.trichrome") ||
                pkg.startsWith("com.google.android.webview") ||
                pkg.startsWith("com.google.android.ext.") ||
                pkg.startsWith("com.google.android.inputmethod") ||
                pkg.contains("honeyboard")
        }

        /**
         * Strips all unwanted pre-populated apps & auto-installers from the newly created
         * Standard Secondary User BEFORE `am start-user` ever executes.
         *
         * Note: Without root, Android's read-only system XML (`/system/etc/sysconfig`) cannot be edited,
         * so PackageManager marks default system apps when `pm create-user` runs. By uninstalling them
         * and disabling setup/auto-installer packages BEFORE the user starts for the first time,
         * those apps never boot, never sync/download anything, and never appear on the Home Screen.
         */
        suspend fun stripBloatAndConfigureBeforeStart(
            userId: Int,
            clearGoogleServices: Boolean = true
        ) {
            if (userId == 0) return

            // Query User 0 packages, User 0 launcher activities (always reliable even before new user boots!),
            // and the exact package list pre-marked for the newly created user — all in ONE shell spawn.
            val probeOut = ShellCommander.execute(
                "echo '===U0===' ; cmd package list packages --user 0 2>/dev/null ; " +
                    "echo '===U0LAUNCH===' ; cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER --user 0 2>/dev/null ; " +
                    "echo '===UN===' ; cmd package list packages --user $userId 2>/dev/null"
            ).getOrNull().orEmpty()

            val u0Section = probeOut.substringAfter("===U0===", "").substringBefore("===U0LAUNCH===")
            val u0LaunchSection = probeOut.substringAfter("===U0LAUNCH===", "").substringBefore("===UN===")
            val unSection = probeOut.substringAfter("===UN===", "")

            val installedInUser0 = parsePackageList(u0Section)
            val user0LauncherPkgs = parseLauncherActivityPackages(u0LaunchSection)
            val installedInNewUser = parsePackageList(unSection)

            val dynamicUser0Targets = discoverFirefoxAndRipsPackagesFromUser0(
                preFetchedUser0Packages = installedInUser0.ifEmpty { null }
            )
            val allowedSet = (ESSENTIAL_CORE_PACKAGES + DESIRED_STARTER_APPS + dynamicUser0Targets + KNOWN_LAUNCHERS).toSet()

            // Build exact removal list from packages actually marked installed in the new user (BEFORE boot!)
            val installedGooglePkgs = installedInNewUser.filter { it.startsWith("com.google.") }
            val candidatesToRemove = buildSet {
                addAll(user0LauncherPkgs)
                addAll(installedGooglePkgs)
                addAll(AUTO_INSTALL_AND_BLOAT_PACKAGES)
            }

            val packagesToRemove = candidatesToRemove
                .filter { pkg ->
                    (installedInNewUser.isEmpty() || pkg in installedInNewUser) &&
                        !isProtectedSystemPackage(pkg, allowedSet)
                }
                .distinct()

            // Desired starter apps that actually exist on User 0
            val baseCore = listOf(
                "com.google.android.gms",
                "com.google.android.gsf",
                "com.google.android.webview",
                "com.android.webview",
                "com.google.android.trichromelibrary",
                CLONESPACE_PACKAGE
            )
            val desiredCandidates = (baseCore + DESIRED_STARTER_APPS + dynamicUser0Targets).distinct()
            val validDesired = if (installedInUser0.isNotEmpty()) {
                desiredCandidates.filter { it in installedInUser0 }
            } else {
                desiredCandidates
            }

            val missingInNewUser = validDesired.filter { it !in installedInNewUser }
            val alreadyPresentInNewUser = validDesired.filter { it in installedInNewUser }

            // Priority anti-kill apps (only real installed packages: Firefox, Rips by Triumph, CloneSpace)
            val priorityCandidates = buildList {
                addAll(dynamicUser0Targets)
                add("org.mozilla.firefox")
                add("com.triumph.rips")
                add("io.triumph.rips")
                add("app.triumph.rips")
                add(CLONESPACE_PACKAGE)
            }.distinct()
            val priorityPkgs = if (installedInUser0.isNotEmpty()) {
                priorityCandidates.filter { it in installedInUser0 }
            } else {
                priorityCandidates
            }

            // STEP A (BEFORE `am start-user`):
            // Mark setup complete, disable backup/restore, disable Phantom Process Killer,
            // uninstall/disable all unwanted packages & auto-installers, and pre-install starter apps.
            val preBootScript = StringBuilder()
            preBootScript.append(
                "(device_config put activity_manager max_phantom_processes 2147483647 >/dev/null 2>&1 || true) & " +
                    "(settings put global settings_enable_monitor_phantom_procs false >/dev/null 2>&1 || true) & " +
                    "(settings put --user $userId secure user_setup_complete 1 >/dev/null 2>&1 || true) & " +
                    "(settings put --user $userId secure tv_user_setup_complete 1 >/dev/null 2>&1 || true) & " +
                    "(settings put --user $userId global device_provisioned 1 >/dev/null 2>&1 || true) & " +
                    "(bmgr --user $userId enable false >/dev/null 2>&1 || true) & " +
                    "(cmd user set-quiet-mode --user $userId false >/dev/null 2>&1 || true) & "
            )

            // Permanently remove unwanted packages from this user BEFORE it boots
            packagesToRemove.chunked(8).forEach { batch ->
                for (pkg in batch) {
                    preBootScript.append("(cmd package uninstall --user $userId $pkg >/dev/null 2>&1 || cmd package disable-user --user $userId $pkg >/dev/null 2>&1) & ")
                }
                preBootScript.append("wait ; ")
            }

            // Pre-install missing starter apps (Play Store, Mes fichiers, Galerie, Firefox, Rips by Triumph, CloneSpace)
            missingInNewUser.chunked(6).forEach { batch ->
                for (pkg in batch) {
                    preBootScript.append("(cmd package install-existing --user $userId $pkg >/dev/null 2>&1 && cmd package enable --user $userId $pkg >/dev/null 2>&1) & ")
                }
                preBootScript.append("wait ; ")
            }

            // Ensure core & starter apps are enabled and QuickResetProfileActivity is enabled for Standard Secondary User
            val toEnsureEnabled = alreadyPresentInNewUser.filter {
                it == CLONESPACE_PACKAGE || it == "com.android.vending" || it in dynamicUser0Targets ||
                    it.contains("webview") || it.contains("trichrome")
            }
            for (pkg in toEnsureEnabled) {
                preBootScript.append("cmd package enable --user $userId $pkg >/dev/null 2>&1 & ")
            }
            preBootScript.append("cmd package enable --user $userId $QUICK_RESET_COMPONENT >/dev/null 2>&1 & ")
            preBootScript.append("wait")

            ShellCommander.execute(preBootScript.toString())

            // STEP B: Start the now-clean Standard Secondary User, apply anti-kill protections, and clear GMS/GSF/Vending
            val bootAndStabilizeScript = StringBuilder()
            bootAndStabilizeScript.append("am start-user -w $userId >/dev/null 2>&1 ; ")
            bootAndStabilizeScript.append("cmd user set-quiet-mode --user $userId false >/dev/null 2>&1 & ")

            // Guarantee QuickReset + CloneSpace stay enabled after user starts
            bootAndStabilizeScript.append(
                "(cmd package install-existing --user $userId $CLONESPACE_PACKAGE >/dev/null 2>&1 ; " +
                    "cmd package enable --user $userId $CLONESPACE_PACKAGE >/dev/null 2>&1 ; " +
                    "cmd package enable --user $userId $QUICK_RESET_COMPONENT >/dev/null 2>&1) & "
            )

            // Apply anti-kill protections for Rips by Triumph, Firefox, and CloneSpace in parallel
            for (pkg in priorityPkgs) {
                bootAndStabilizeScript.append(
                    "(cmd deviceidle whitelist +$pkg >/dev/null 2>&1 ; " +
                        "am set-standby-bucket --user $userId $pkg active >/dev/null 2>&1 ; " +
                        "cmd activity set-inactive --user $userId $pkg false >/dev/null 2>&1 ; " +
                        "cmd appops set --user $userId $pkg RUN_IN_BACKGROUND allow >/dev/null 2>&1 ; " +
                        "cmd appops set --user $userId $pkg RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 ; " +
                        "cmd appops set --user $userId $pkg WAKE_LOCK allow >/dev/null 2>&1 ; " +
                        "cmd appops set --user $userId $pkg HIGH_SAMPLING_RATE_SENSORS allow >/dev/null 2>&1) & "
                )
            }

            if (clearGoogleServices) {
                bootAndStabilizeScript.append(
                    "cmd package clear --user $userId com.google.android.gsf >/dev/null 2>&1 & " +
                        "cmd package clear --user $userId com.google.android.gms >/dev/null 2>&1 & " +
                        "cmd package clear --user $userId com.android.vending >/dev/null 2>&1 & "
                )
            }

            bootAndStabilizeScript.append("wait")
            ShellCommander.execute(bootAndStabilizeScript.toString())
        }

        /**
         * Refreshes ONLY the active system Home Launcher and purges any orphaned shortcuts or ghost clone icons
         * left behind when a Standard Secondary User / Clone profile was deleted.
         */
        suspend fun purgeGhostLauncherIcons(
            context: Context?,
            activeUserIds: Set<Int>,
            skipOrphanScan: Boolean = false
        ): Int {
            var cleanedItems = 0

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
                            if (uid != null && !activeUserIds.contains(uid)) id else null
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

            if (!skipOrphanScan) {
                val rawUsers = ShellCommander.execute("pm list users").getOrNull().orEmpty()
                val orphanRegex = Regex("""UserInfo\{(\d+):[^}]*\}.*(?:removed|partial|guest)""", RegexOption.IGNORE_CASE)
                val orphanIds = rawUsers.lines().mapNotNull { line ->
                    orphanRegex.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it != 0 }
                }
                if (orphanIds.isNotEmpty()) {
                    cleanedItems += orphanIds.size
                    val rmCmd = orphanIds.joinToString(" ; ") { oid ->
                        "(am stop-user -f $oid >/dev/null 2>&1 ; pm remove-user $oid >/dev/null 2>&1) &"
                    } + " wait"
                    ShellCommander.execute(rmCmd)
                }
            }

            ShellCommander.execute(
                "cmd shortcut reset-throttling >/dev/null 2>&1 & " +
                    "LAUNCHER=\$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tail -n 1 | cut -d'/' -f1) ; " +
                    "if [ -n \"\$LAUNCHER\" ] && [ \"\$LAUNCHER\" != \"android\" ]; then " +
                    "am force-stop \"\$LAUNCHER\" >/dev/null 2>&1 || true ; " +
                    "else " +
                    "am force-stop com.sec.android.app.launcher >/dev/null 2>&1 || am force-stop com.android.launcher3 >/dev/null 2>&1 || true ; " +
                    "fi ; wait"
            )
            return cleanedItems
        }
    }

    override suspend fun refreshProfiles(): Result<List<UserProfile>> {
        return refreshProfilesInternal(syncComponents = true)
    }

    internal suspend fun refreshProfilesInternal(syncComponents: Boolean): Result<List<UserProfile>> {
        val combinedResult = ShellCommander.execute(
            "pm list users ; echo '===USER_DUMP===' ; dumpsys user 2>/dev/null | grep -E 'UserInfo\\{|Type:'"
        )
        return combinedResult.mapCatching { combinedOut ->
            val parts = combinedOut.split("===USER_DUMP===")
            val listOutput = parts.getOrElse(0) { "" }
            val dumpOutput = parts.getOrElse(1) { "" }

            val userTypesMap = parseUserTypesFromDumpsys(dumpOutput)
            val parsedList = parseProfiles(listOutput, userTypesMap)

            if (syncComponents) {
                val maintScript = StringBuilder()
                maintScript.append("cmd package disable-user --user 0 $QUICK_RESET_COMPONENT >/dev/null 2>&1 & ")

                for (profile in parsedList) {
                    if (profile.isOwner) continue

                    if (profile.isStandardSecondaryUser && profile.isRunning) {
                        // ONLY Standard Secondary Users get CloneSpace + QuickResetProfileActivity enabled
                        maintScript.append(
                            "(cmd user set-quiet-mode --user ${profile.id} false >/dev/null 2>&1 ; " +
                                "settings put --user ${profile.id} secure user_setup_complete 1 >/dev/null 2>&1 ; " +
                                "settings put --user ${profile.id} global device_provisioned 1 >/dev/null 2>&1 ; " +
                                "cmd package install-existing --user ${profile.id} $CLONESPACE_PACKAGE >/dev/null 2>&1 ; " +
                                "cmd package enable --user ${profile.id} $CLONESPACE_PACKAGE >/dev/null 2>&1 ; " +
                                "cmd package enable --user ${profile.id} $QUICK_RESET_COMPONENT >/dev/null 2>&1 ; " +
                                "cmd package install-existing --user ${profile.id} com.google.android.webview >/dev/null 2>&1 ; " +
                                "cmd package enable --user ${profile.id} com.google.android.webview >/dev/null 2>&1) & "
                        )
                    } else if (!profile.isStandardSecondaryUser) {
                        // Work Profile, Dossier sécurisé, Double messagerie, OEM Clone, Guest:
                        // NEVER install Reset Profil here — clean up any leftover icon.
                        maintScript.append(
                            "(cmd package disable-user --user ${profile.id} $QUICK_RESET_COMPONENT >/dev/null 2>&1 ; " +
                                "cmd package uninstall --user ${profile.id} $CLONESPACE_PACKAGE >/dev/null 2>&1) & "
                        )
                    }
                }
                maintScript.append("wait")
                ShellCommander.execute(maintScript.toString())
            }

            _profilesFlow.value = parsedList
            parsedList
        }
    }

    private fun parseUserTypesFromDumpsys(dumpOut: String): Map<Int, String> {
        val map = mutableMapOf<Int, String>()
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
        // Strictly create Standard Secondary Users only (Managed / Work Profile creation removed).
        return createStandardSecondaryUserInternal(name = name, skipPostRefresh = false)
    }

    private suspend fun createStandardSecondaryUserInternal(
        name: String,
        skipPostRefresh: Boolean
    ): Result<UserProfile> {
        val sanitizedName = name.replace("\"", "\\\"").trim()

        // Order creation strategies smartly:
        // - On Samsung One UI, full.SECONDARY is locked to 0 (code 6), so try profile.CLONE first!
        // - Once a strategy succeeds, remember it in preferredSecondaryStrategy to avoid wasted calls.
        val isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
        val baseOrder = if (isSamsung) {
            listOf("CLONE", "FULL", "PRIVATE")
        } else {
            listOf("FULL", "CLONE", "PRIVATE")
        }
        val strategies = preferredSecondaryStrategy?.let { pref ->
            (listOf(pref) + baseOrder).distinct()
        } ?: baseOrder

        var createdPair: Pair<Int, String>? = null
        var cloneErr: String? = null
        var lastErr: String? = null

        for (strategy in strategies) {
            val cmd = when (strategy) {
                "CLONE" -> "pm create-user --profileOf 0 --user-type android.os.usertype.profile.CLONE \"$sanitizedName\""
                "PRIVATE" -> "pm create-user --profileOf 0 --user-type android.os.usertype.profile.PRIVATE \"$sanitizedName\""
                else -> "pm create-user \"$sanitizedName\""
            }
            val res = ShellCommander.execute(cmd)
            val parsedId = extractCreatedUserId(res.getOrNull())
            if (parsedId != null) {
                preferredSecondaryStrategy = strategy
                createdPair = parsedId to res.getOrNull().orEmpty()
                break
            } else {
                val errText = res.exceptionOrNull()?.message ?: res.getOrNull()
                if (strategy == "CLONE") cloneErr = errText
                lastErr = errText
            }
        }

        val creationResult: Result<Pair<Int, String>> = if (createdPair != null) {
            Result.success(createdPair)
        } else {
            val existing = _profilesFlow.value.filter { !it.isOwner }
            val existingSummary = existing.joinToString(", ") { "${it.name} (UID ${it.id}, ${it.type.badge})" }
            val rawErr = cloneErr ?: lastErr ?: "Limite de profils atteinte."
            val friendlyMsg = if (rawErr.contains("Maximum number", ignoreCase = true) || rawErr.contains("code 6", ignoreCase = true)) {
                "Limite Samsung atteinte (max 1 Standard Secondary User autorisé). Profils existants : [$existingSummary]. " +
                    "Si un profil existe déjà, utilisez « Renouveler à Neuf » ou supprimez l'ancien profil ; " +
                    "si Double messagerie (UID 95) occupe le slot Clone, vous pouvez soit cloner vos apps directement vers Double messagerie dans l'onglet Cloner, soit désactiver Double messagerie dans Paramètres Samsung."
            } else {
                rawErr.trim()
            }
            Result.failure(IllegalStateException(friendlyMsg))
        }

        return creationResult.mapCatching { (newUserId, _) ->
            // Strip bloatware & auto-installers BEFORE `am start-user`, pre-install only desired starter apps,
            // then boot the already-clean Standard Secondary User and stabilize Rips by Triumph & Firefox.
            stripBloatAndConfigureBeforeStart(
                userId = newUserId,
                clearGoogleServices = true
            )

            if (!skipPostRefresh) {
                refreshProfilesInternal(syncComponents = false)
            }

            _profilesFlow.value.find { it.id == newUserId }
                ?: UserProfile(
                    id = newUserId,
                    name = sanitizedName,
                    flags = 0x1010,
                    type = ProfileType.SECONDARY,
                    isRunning = true
                )
        }
    }

    override suspend fun startProfile(userId: Int): Result<Unit> {
        val result = ShellCommander.execute(
            "am start-user -w $userId ; " +
                "(cmd user set-quiet-mode --user $userId false >/dev/null 2>&1) & " +
                "(settings put --user $userId secure user_setup_complete 1 >/dev/null 2>&1) & " +
                "(settings put --user $userId global device_provisioned 1 >/dev/null 2>&1) & wait"
        )
        return result.mapCatching {
            refreshProfilesInternal(syncComponents = false)
            Unit
        }
    }

    override suspend fun stopProfile(userId: Int): Result<Unit> {
        if (userId == 0) {
            return Result.failure(IllegalArgumentException("Sécurité : Le profil principal (UID 0) ne peut pas être arrêté."))
        }
        val result = ShellCommander.execute("am stop-user -f $userId")
        return result.mapCatching {
            refreshProfilesInternal(syncComponents = false)
            Unit
        }
    }

    override suspend fun deleteProfile(userId: Int): Result<Unit> {
        return deleteProfileInternal(
            userId = userId,
            targetProfileHint = _profilesFlow.value.find { it.id == userId },
            preCleanupCmd = null,
            skipPostRefreshAndLauncherRestart = false
        )
    }

    private suspend fun deleteProfileInternal(
        userId: Int,
        targetProfileHint: UserProfile?,
        preCleanupCmd: String?,
        skipPostRefreshAndLauncherRestart: Boolean
    ): Result<Unit> {
        if (userId == 0) {
            return Result.failure(IllegalArgumentException("Sécurité : Le profil principal (UID 0) ne peut pas être supprimé."))
        }

        CloneLaunchActivity.removeAllCardsForUser(userId)

        val startPrefix = if (targetProfileHint?.isRunning == true) {
            ""
        } else {
            "am start-user -w $userId >/dev/null 2>&1 ; "
        }
        val probeOut = ShellCommander.execute(
            "${startPrefix}cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER --user $userId 2>/dev/null ; " +
                "echo '===TP===' ; " +
                "cmd package list packages -3 --user $userId 2>/dev/null"
        ).getOrNull().orEmpty()

        val parts = probeOut.split("===TP===")
        val packagesToRemove = (parseLauncherActivityPackages(parts.getOrElse(0) { "" }) +
            parsePackageList(parts.getOrElse(1) { "" }))
            .filter { it != "android" && it != "com.android.systemui" }

        val destroyScript = StringBuilder()
        if (!preCleanupCmd.isNullOrBlank()) {
            destroyScript.append("($preCleanupCmd) & ")
        }
        packagesToRemove.chunked(6).forEach { batch ->
            for (pkg in batch) {
                destroyScript.append("cmd package uninstall --user $userId $pkg >/dev/null 2>&1 & ")
            }
            destroyScript.append("wait ; ")
        }
        if (!preCleanupCmd.isNullOrBlank()) {
            destroyScript.append("wait ; ")
        }

        if (targetProfileHint?.isProfileOfOwner != true) {
            destroyScript.append("am switch-user 0 >/dev/null 2>&1 || true ; ")
        }
        destroyScript.append("am stop-user -f $userId >/dev/null 2>&1 ; pm remove-user $userId")

        val result = ShellCommander.execute(destroyScript.toString())

        return result.mapCatching {
            if (!skipPostRefreshAndLauncherRestart) {
                val refreshed = refreshProfilesInternal(syncComponents = false).getOrDefault(emptyList())
                val activeIds = refreshed.map { it.id }.toSet()
                purgeGhostLauncherIcons(null, activeIds, skipOrphanScan = true)
            }
            Unit
        }
    }

    /**
     * COMPLETELY RENEWS the Standard Secondary User like a BRAND-NEW PHONE (High-Speed Optimized):
     * 1. Purges external storage tracking leftovers + completely destroys the old OS user (`pm remove-user $userId`).
     * 2. Fast-polls `pm list users` every 150ms until `UserManagerService` finishes releasing the `maxAllowed=1` slot.
     * 3. Creates a brand-new Standard Secondary User, strips all bloatware BEFORE first boot, and refreshes launcher ONCE.
     */
    override suspend fun resetProfileAsNew(userId: Int, context: Context?): Result<UserProfile> {
        if (userId == 0) {
            return Result.failure(IllegalArgumentException("Sécurité : Le profil principal (UID 0) ne peut pas être réinitialisé."))
        }

        val currentProfiles = _profilesFlow.value.takeIf { list -> list.any { it.id == userId } }
            ?: refreshProfilesInternal(syncComponents = false).getOrDefault(_profilesFlow.value)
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

        val extCleanCmd =
            "rm -rf /storage/emulated/$userId/Android/data /storage/emulated/$userId/Android/media /data/local/tmp/* /data/local/tmp/.* >/dev/null 2>&1 || true"

        deleteProfileInternal(
            userId = userId,
            targetProfileHint = targetProfile,
            preCleanupCmd = extCleanCmd,
            skipPostRefreshAndLauncherRestart = true
        )

        for (attempt in 1..35) {
            val rawUsers = ShellCommander.execute("pm list users").getOrNull().orEmpty()
            val stillPresent = rawUsers.lines().any { line ->
                line.contains("UserInfo{$userId:")
            }
            if (!stillPresent) break
            if (attempt == 8 || attempt == 18) {
                ShellCommander.execute("am stop-user -f $userId >/dev/null 2>&1 ; pm remove-user $userId >/dev/null 2>&1 || true")
            }
            delay(150)
        }

        var createdResult = createStandardSecondaryUserInternal(newPhoneProfileName, skipPostRefresh = true)
        if (createdResult.isFailure) {
            val err = createdResult.exceptionOrNull()?.message.orEmpty()
            if (err.contains("Maximum number", ignoreCase = true) || err.contains("code 6", ignoreCase = true)) {
                delay(900)
                createdResult = createStandardSecondaryUserInternal(newPhoneProfileName, skipPostRefresh = true)
            }
        }

        return createdResult.mapCatching { newProfile ->
            val refreshed = refreshProfilesInternal(syncComponents = false).getOrDefault(emptyList())
            val activeIds = refreshed.map { it.id }.toSet()
            purgeGhostLauncherIcons(context, activeIds, skipOrphanScan = true)
            refreshed.find { it.id == newProfile.id } ?: newProfile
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

        if (profiles.none { it.id == 0 }) {
            profiles.add(
                0,
                UserProfile(
                    id = 0,
                    name = "Owner",
                    flags = 0x13,
                    type = ProfileType.OWNER_SYSTEM,
                    isRunning = true,
                    isCurrent = true
                )
            )
        }

        return profiles.sortedBy { it.id }
    }
}
