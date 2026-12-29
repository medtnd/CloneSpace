package com.clonespace.app.data.service

import android.content.Context
import android.os.Process
import com.clonespace.app.data.privacy.DeviceIdentityShieldManager
import com.clonespace.app.data.repository.ProfileRepositoryImpl
import com.clonespace.app.data.shizuku.ShizukuManager
import com.clonespace.app.data.vpn.PersonalVpnBridgeManager
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Local loopback bridge (127.0.0.1:10819) that allows the Secondary Profile (User 10+)
 * to trigger a full 1-Click Profile Reset + Identity Rotation directly from INSIDE the
 * secondary profile without switching to User 0's main app.
 */
object CrossProfileResetBridge {

    const val BRIDGE_PORT = 10819

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverJob: Job? = null
    private var serverSocket: ServerSocket? = null

    fun currentAndroidUserId(): Int {
        return Process.myUid() / 100000
    }

    fun isRunningInSecondaryProfile(): Boolean {
        return currentAndroidUserId() != 0
    }

    /**
     * Starts the local loopback reset server in User 0 so secondary profiles can trigger
     * a full reset via 127.0.0.1:10819 using User 0's authorized Shizuku session.
     */
    fun startBridgeServerIfOwner(appContext: Context) {
        if (isRunningInSecondaryProfile()) return
        if (serverSocket != null && serverSocket?.isClosed == false) return

        serverJob = scope.launch {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), BRIDGE_PORT), 32)
                serverSocket = ss

                while (isActive && !ss.isClosed) {
                    val client = try {
                        ss.accept()
                    } catch (_: Throwable) {
                        break
                    }
                    launch {
                        handleClient(appContext, client)
                    }
                }
            } catch (_: Throwable) {
                // Port already bound or unavailable
            }
        }
    }

    private suspend fun handleClient(appContext: Context, socket: Socket) {
        try {
            socket.soTimeout = 90000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val writer = PrintWriter(socket.getOutputStream(), true)

            val line = reader.readLine()?.trim().orEmpty()
            if (line.startsWith("EXPRESS_RESET_FROM_SECONDARY:") || line.startsWith("EXPRESS_RESET:")) {
                val requestedUid = line.substringAfter(":").trim().toIntOrNull()
                val res = executeExpressReset(
                    context = appContext,
                    requestedUserId = requestedUid
                )
                res.onSuccess { msg ->
                    writer.println("OK:$msg")
                }.onFailure { err ->
                    writer.println("ERR:${err.message ?: "Erreur lors du Reset Express"}")
                }
                writer.flush()
            } else if (line.startsWith("RESET_FROM_SECONDARY:")) {
                val requestedUid = line.substringAfter("RESET_FROM_SECONDARY:").trim().toIntOrNull()
                val repo = ProfileRepositoryImpl()
                val currentProfiles = repo.refreshProfilesInternal(syncComponents = false).getOrDefault(emptyList())
                val requestedProfile = requestedUid?.let { uid -> currentProfiles.find { it.id == uid } }
                if (requestedProfile == null || !requestedProfile.isStandardSecondaryUser) {
                    val label = requestedProfile?.type?.displayName ?: "profil non autorisé"
                    writer.println(
                        "ERR:Sécurité : Le reset profil est autorisé uniquement dans un Standard Secondary User (bloqué sur $label)."
                    )
                    writer.flush()
                    return
                }

                writer.println(
                    "OK:Renouvellement rapide du Standard Secondary User (UID ${requestedProfile.id}) en Nouveau Téléphone en cours..."
                )
                writer.flush()
                // Launch full destruction + brand-new user creation + auto-switch immediately in User 0's persistent scope
                scope.launch {
                    executeFullPhoneRenewal(
                        context = appContext,
                        requestedUserId = requestedProfile.id,
                        autoSwitchToNewUser = true,
                        existingRepo = repo
                    )
                }
            } else if (line.startsWith("RESET:")) {
                val requestedUid = line.substringAfter("RESET:").trim().toIntOrNull()
                val res = executeFullPhoneRenewal(
                    context = appContext,
                    requestedUserId = requestedUid,
                    autoSwitchToNewUser = false
                )
                res.onSuccess { msg ->
                    writer.println("OK:$msg")
                }.onFailure { err ->
                    writer.println("ERR:${err.message ?: "Erreur lors du renouvellement du profil"}")
                }
            } else {
                writer.println("ERR:Commande inconnue")
            }
        } catch (_: Throwable) {
        } finally {
            try {
                socket.close()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Triggers near-instant (~0.5-1s) Express Reset from either User 0 or inside a secondary profile.
     * Strictly restricted to Standard Secondary Users.
     */
    suspend fun triggerExpressResetFromAnyProfile(
        context: Context,
        explicitTargetUserId: Int? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val myUserId = currentAndroidUserId()
        val fromSecondary = myUserId != 0
        val targetUid = explicitTargetUserId?.takeIf { it != 0 }
            ?: if (fromSecondary) myUserId else null

        if (!fromSecondary && ShizukuManager.isAuthorized()) {
            return@withContext executeExpressReset(
                context = context,
                requestedUserId = targetUid
            )
        }

        return@withContext try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), BRIDGE_PORT), 5000)
                socket.soTimeout = 45000
                val writer = PrintWriter(socket.getOutputStream(), true)
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))

                if (fromSecondary) {
                    writer.println("EXPRESS_RESET_FROM_SECONDARY:${targetUid ?: myUserId}")
                } else {
                    writer.println("EXPRESS_RESET:${targetUid ?: ""}")
                }
                val response = reader.readLine().orEmpty()
                if (response.startsWith("OK:")) {
                    Result.success(response.removePrefix("OK:"))
                } else {
                    Result.failure(
                        IllegalStateException(
                            response.removePrefix("ERR:").ifBlank {
                                "Impossible de joindre le service Shizuku du profil principal."
                            }
                        )
                    )
                }
            }
        } catch (e: Throwable) {
            if (ShizukuManager.isAuthorized()) {
                return@withContext executeExpressReset(
                    context = context,
                    requestedUserId = targetUid
                )
            }
            Result.failure(
                IllegalStateException(
                    "Ouvrez une fois CloneSpace dans le profil principal (avec Shizuku actif) pour activer le pont de Reset Express (${e.message})."
                )
            )
        }
    }

    suspend fun executeExpressReset(
        context: Context,
        requestedUserId: Int?,
        existingRepo: ProfileRepositoryImpl? = null
    ): Result<String> {
        return runCatching {
            val repo = existingRepo ?: ProfileRepositoryImpl()
            val profiles = repo.refreshProfilesInternal(syncComponents = false).getOrDefault(emptyList())
            val standardSecondaryProfiles = profiles.filter { it.isStandardSecondaryUser }
            val targetUid = if (requestedUserId != null && requestedUserId != 0) {
                val matched = profiles.find { it.id == requestedUserId }
                if (matched == null || !matched.isStandardSecondaryUser) {
                    val label = matched?.type?.displayName ?: "profil non autorisé"
                    throw IllegalStateException(
                        "Sécurité : Le Reset Express est réservé uniquement au Standard Secondary User (bloqué sur $label — UID $requestedUserId)."
                    )
                }
                matched.id
            } else {
                standardSecondaryProfiles.firstOrNull()?.id
                    ?: throw IllegalStateException("Aucun Standard Secondary User existant pour le Reset Express.")
            }

            val res = repo.expressResetProfile(targetUid, context).getOrThrow()
            val secs = String.format(java.util.Locale.US, "%.1f", res.durationMs / 1000.0)
            "Reset Express terminé en ${secs}s (UID ${res.profile.id}, ${res.alias.rotatedPackagesCount} app(s) régénérée(s), ANDROID_ID ${res.alias.mockedAndroidId.take(8)}…) !"
        }
    }

    /**
     * Executes full "New Phone" profile renewal (destroys old OS user via `pm remove-user` and creates
     * a brand-new OS user via `pm create-user` with a new `userId` and new `userkey` SSAID).
     * Strictly restricted to Standard Secondary Users (never Work Profile, Secure Folder, or Dual Messenger).
     */
    suspend fun triggerResetFromAnyProfile(
        context: Context,
        explicitTargetUserId: Int? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val myUserId = currentAndroidUserId()
        val fromSecondary = myUserId != 0
        val targetUid = explicitTargetUserId?.takeIf { it != 0 }
            ?: if (fromSecondary) myUserId else null

        // 1. If we are in User 0 and Shizuku is authorized, run directly
        if (!fromSecondary && ShizukuManager.isAuthorized()) {
            return@withContext executeFullPhoneRenewal(
                context = context,
                requestedUserId = targetUid,
                autoSwitchToNewUser = false
            )
        }

        // 2. If we are inside a secondary profile, send RESET_FROM_SECONDARY over 127.0.0.1:10819 to User 0
        //    so User 0 verifies it is a Standard Secondary User, destroys it (pm remove-user), creates a
        //    brand-new Standard Secondary User (pm create-user), and switches the screen directly into the new user!
        return@withContext try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), BRIDGE_PORT), 5000)
                socket.soTimeout = 90000
                val writer = PrintWriter(socket.getOutputStream(), true)
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))

                if (fromSecondary) {
                    writer.println("RESET_FROM_SECONDARY:${targetUid ?: myUserId}")
                } else {
                    writer.println("RESET:${targetUid ?: ""}")
                }
                val response = reader.readLine().orEmpty()
                if (response.startsWith("OK:")) {
                    Result.success(response.removePrefix("OK:"))
                } else {
                    Result.failure(
                        IllegalStateException(
                            response.removePrefix("ERR:").ifBlank {
                                "Impossible de joindre le service Shizuku du profil principal."
                            }
                        )
                    )
                }
            }
        } catch (e: Throwable) {
            // Fallback if Shizuku happens to be authorized directly in this process
            if (ShizukuManager.isAuthorized()) {
                return@withContext executeFullPhoneRenewal(
                    context = context,
                    requestedUserId = targetUid,
                    autoSwitchToNewUser = fromSecondary
                )
            }
            Result.failure(
                IllegalStateException(
                    "Ouvrez une fois CloneSpace dans le profil principal (avec Shizuku actif) pour activer le pont de renouvellement en arrière-plan (${e.message})."
                )
            )
        }
    }

    suspend fun executeFullPhoneRenewal(
        context: Context,
        requestedUserId: Int?,
        autoSwitchToNewUser: Boolean = false,
        existingRepo: ProfileRepositoryImpl? = null
    ): Result<String> {
        return runCatching {
            val startMs = System.currentTimeMillis()
            val repo = existingRepo ?: ProfileRepositoryImpl()
            val targetUid = if (existingRepo != null && requestedUserId != null && requestedUserId != 0) {
                requestedUserId
            } else {
                val profiles = repo.refreshProfilesInternal(syncComponents = false).getOrDefault(emptyList())
                val standardSecondaryProfiles = profiles.filter { it.isStandardSecondaryUser }
                if (requestedUserId != null && requestedUserId != 0) {
                    val matched = profiles.find { it.id == requestedUserId }
                    if (matched == null || !matched.isStandardSecondaryUser) {
                        val label = matched?.type?.displayName ?: "profil non autorisé"
                        throw IllegalStateException(
                            "Sécurité : Le reset profil est réservé uniquement au Standard Secondary User (bloqué sur $label — UID $requestedUserId)."
                        )
                    }
                    matched.id
                } else {
                    standardSecondaryProfiles.firstOrNull()?.id
                }
            }

            val newProfile = if (targetUid != null) {
                repo.resetProfileAsNew(targetUid, context).getOrThrow()
            } else {
                val randomSuffix = java.util.UUID.randomUUID().toString().take(4).uppercase()
                repo.createWorkspace("NewPhone-$randomSuffix", isManaged = false).getOrThrow()
            }

            val standardOnly = listOf(newProfile)
            val knownThirdParty = ProfileRepositoryImpl.lastInstalledStarterThirdPartyPackages
            // Apply fast Identity Shield + fast Direct VPN routing concurrently (zero redundant dumpsys/probes)
            coroutineScope {
                val shieldJob = async {
                    DeviceIdentityShieldManager.activateMaxIsolationFortress(
                        context = context,
                        profiles = standardOnly,
                        hardResetApps = false,
                        runLiveVerification = false,
                        knownThirdPartyPackages = knownThirdParty,
                        isFreshProfile = true
                    )
                }
                val vpnJob = async {
                    PersonalVpnBridgeManager.ensureVpnForNewProfileFast(context, newProfile.id)
                }
                shieldJob.await()
                vpnJob.await()
            }

            if (autoSwitchToNewUser && newProfile.id != 0 && !newProfile.isProfileOfOwner) {
                com.clonespace.app.data.shizuku.ShellCommander.execute(
                    "am switch-user ${newProfile.id} >/dev/null 2>&1 || true"
                )
            }

            val secs = String.format(java.util.Locale.US, "%.1f", (System.currentTimeMillis() - startMs) / 1000.0)
            val alias = DeviceIdentityShieldManager.state.value.shieldedProfiles[newProfile.id]
            "Nouveau Téléphone '${newProfile.name}' prêt en ${secs}s (UID ${newProfile.id}, SSAID ${alias?.mockedAndroidId?.take(8) ?: "neuf"}…, Stockage & KeyStore vierges) !"
        }
    }
}
