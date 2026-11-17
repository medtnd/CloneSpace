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
            if (line.startsWith("RESET_FROM_SECONDARY:")) {
                val requestedUid = line.substringAfter("RESET_FROM_SECONDARY:").trim().toIntOrNull()
                writer.println(
                    "OK:Destruction complète du profil actuel (UID ${requestedUid ?: "Secondaire"}) et création d'un NOUVEAU TÉLÉPHONE (nouvel UID, nouveau userkey ANDROID_ID/SSAID, nouveau KeyStore & stockage vierge)... Basculement automatique vers le nouveau profil dans quelques secondes !"
                )
                writer.flush()
                // Launch full destruction + brand-new user creation + auto-switch in User 0's persistent scope
                scope.launch {
                    kotlinx.coroutines.delay(600)
                    executeFullPhoneRenewal(
                        context = appContext,
                        requestedUserId = requestedUid,
                        autoSwitchToNewUser = true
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
     * Executes full "New Phone" profile renewal (destroys old OS user via `pm remove-user` and creates
     * a brand-new OS user via `pm create-user` with a new `userId` and new `userkey` SSAID).
     * When called from inside the secondary profile, routes via 127.0.0.1:10819 to User 0 and
     * automatically switches the screen into the newly created profile once ready.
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

        // 2. If we are inside the secondary profile, send RESET_FROM_SECONDARY over 127.0.0.1:10819 to User 0
        //    so User 0 can destroy this secondary user (pm remove-user), create a brand-new OS user (pm create-user),
        //    and switch the screen directly into the new user!
        return@withContext try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), BRIDGE_PORT), 5000)
                socket.soTimeout = 90000
                val writer = PrintWriter(socket.getOutputStream(), true)
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))

                if (fromSecondary) {
                    writer.println("RESET_FROM_SECONDARY:${targetUid ?: myUserId}")
                } else {
                    writer.println("RESET:${targetUid ?: 10}")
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
        autoSwitchToNewUser: Boolean = false
    ): Result<String> {
        return runCatching {
            val repo = ProfileRepositoryImpl()
            val profiles = repo.refreshProfiles().getOrDefault(emptyList())
            val secondaryProfiles = profiles.filter { !it.isOwner }

            val targetUid = requestedUserId?.takeIf { it != 0 }
                ?: secondaryProfiles.firstOrNull {
                    it.type != com.clonespace.app.data.model.ProfileType.MANAGED_WORK
                }?.id
                ?: secondaryProfiles.firstOrNull()?.id

            val newProfile = if (targetUid != null) {
                repo.resetProfileAsNew(targetUid, context).getOrThrow()
            } else {
                val randomSuffix = java.util.UUID.randomUUID().toString().take(4).uppercase()
                repo.createWorkspace("NewPhone-$randomSuffix", false).getOrThrow()
            }

            val refreshedProfiles = repo.refreshProfiles().getOrDefault(emptyList())
            // Apply full 15-vector New Phone Identity Shield (brand-new ANDROID_ID, GAID, Device/BT Name,
            // Settings Hash, FontScale, Dual StatFs Disk Entropy, purged /data/local/tmp & Clipboard)
            DeviceIdentityShieldManager.activateMaxIsolationFortress(
                context = context,
                profiles = refreshedProfiles,
                hardResetApps = false
            )
            PersonalVpnBridgeManager.refreshVpnStatus(context)
            if (PersonalVpnBridgeManager.state.value.isBridgeEnabled) {
                PersonalVpnBridgeManager.enableVpnBridgeForProfiles(context, refreshedProfiles)
            }

            if (autoSwitchToNewUser && newProfile.id != 0) {
                com.clonespace.app.data.shizuku.ShellCommander.execute(
                    "am start-user -w ${newProfile.id} 2>/dev/null ; am switch-user ${newProfile.id} 2>/dev/null || true"
                )
            }

            val alias = DeviceIdentityShieldManager.state.value.shieldedProfiles[newProfile.id]
            "Nouveau Téléphone '${newProfile.name}' créé (Nouvel UID ${newProfile.id}, Nouveau userkey SSAID ${alias?.mockedAndroidId?.take(8) ?: "neuf"}…, Stockage & KeyStore 100% vierges) !"
        }
    }
}
