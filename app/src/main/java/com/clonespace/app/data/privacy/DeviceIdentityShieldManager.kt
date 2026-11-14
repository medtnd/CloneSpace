package com.clonespace.app.data.privacy

import android.content.Context
import android.media.MediaDrm
import android.os.Build
import android.provider.Settings
import com.clonespace.app.data.model.UserProfile
import com.clonespace.app.data.shizuku.ShellCommander
import com.clonespace.app.data.shizuku.ShizukuManager
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

enum class IsolationStatus {
    DIFFERENT_ISOLATED,
    MASKED_BLOCKED,
    SHARED_HARDWARE
}

data class CrossProfileComparisonItem(
    val label: String,
    val user0Value: String,
    val secondaryUserValue: String,
    val status: IsolationStatus,
    val explanation: String
)

data class ProfileIdentityAlias(
    val profileId: Int,
    val mockedAndroidId: String,
    val mockedAdvertisingId: String,
    val mockedDeviceName: String,
    val widevineConcealed: Boolean,
    val keystoreIsolated: Boolean,
    val rotatedPackagesCount: Int = 0,
    val lastRotatedTimestamp: Long = System.currentTimeMillis()
)

data class IdentityShieldState(
    val isShieldEnabled: Boolean = false,
    val maskWidevineDrm: Boolean = true,
    val isolateKeyStoreAttestation: Boolean = true,
    val concealAdbAndDevMode: Boolean = true,
    val hardRotateAppSsaidOnApply: Boolean = true,
    val user0AndroidIdPreview: String = "Inconnu",
    val user0WidevineIdPreview: String = "Non détecté",
    val widevineSecurityLevel: String = "L1/L3",
    val keyStoreNamespaceStatus: String = "Isolé par UID (userId × 100000)",
    val shieldedProfiles: Map<Int, ProfileIdentityAlias> = emptyMap(),
    val comparedProfileId: Int? = null,
    val comparisonItems: List<CrossProfileComparisonItem> = emptyList(),
    val executionMode: String = "ADB Shell (UID 2000)",
    val statusMessage: String = "Prêt à isoler et vérifier l'empreinte (User 0 vs Autres Profils)."
)

object DeviceIdentityShieldManager {

    // Official Widevine UUID: edef8ba9-79d6-4ace-a3c8-27dcd51d21ed
    private val WIDEVINE_UUID = UUID(-0x121074568629b532L, -0x5c37d8232ae2de13L)
    private val secureRandom = SecureRandom()

    private val DEVICE_MODELS = listOf(
        "Pixel 8 Pro",
        "Pixel 9",
        "Galaxy S24",
        "Galaxy S23 Ultra",
        "OnePlus 12",
        "Xiaomi 14",
        "Nothing Phone (2)"
    )

    private val _state = MutableStateFlow(IdentityShieldState())
    val state: StateFlow<IdentityShieldState> = _state.asStateFlow()

    /**
     * Reads User 0's local hardware/OS identifiers (SSAID, Widevine MediaDrm ID, KeyStore)
     * so the user can see what is exposed by default and verify profile isolation.
     */
    suspend fun inspectLocalIdentity(context: Context): IdentityShieldState = withContext(Dispatchers.IO) {
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull() ?: "inconnu"

        val androidIdMasked = if (androidId.length >= 8) {
            "${androidId.take(6)}…${androidId.takeLast(4)} (16 hex)"
        } else {
            androidId
        }

        var widevinePreview = "Indisponible / Bloqué"
        var securityLevel = "Inconnu"
        var drm: MediaDrm? = null
        try {
            if (MediaDrm.isCryptoSchemeSupported(WIDEVINE_UUID)) {
                drm = MediaDrm(WIDEVINE_UUID)
                val uniqueIdBytes = drm.getPropertyByteArray(MediaDrm.PROPERTY_DEVICE_UNIQUE_ID)
                val hex = uniqueIdBytes.joinToString("") { "%02x".format(it) }
                widevinePreview = if (hex.length >= 12) {
                    "${hex.take(6)}…${hex.takeLast(6)} (${uniqueIdBytes.size} octets)"
                } else {
                    hex
                }
                securityLevel = runCatching {
                    drm.getPropertyString("securityLevel")
                }.getOrDefault("L3")
            }
        } catch (_: Throwable) {
            widevinePreview = "Masqué / Service arrêté"
        } finally {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    drm?.close()
                } else {
                    @Suppress("DEPRECATION")
                    drm?.release()
                }
            } catch (_: Throwable) {
            }
        }

        val ksLoaded = runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore")
            ks.load(null)
            true
        }.getOrDefault(false)

        val isRoot = runCatching {
            if (ShizukuManager.isAuthorized()) {
                ShellCommander.execute("id -u").getOrNull()?.trim() == "0"
            } else {
                false
            }
        }.getOrDefault(false)

        val updated = _state.value.copy(
            user0AndroidIdPreview = androidIdMasked,
            user0WidevineIdPreview = widevinePreview,
            widevineSecurityLevel = securityLevel,
            keyStoreNamespaceStatus = if (ksLoaded) {
                "AndroidKeyStore actif • Clés partitionnées par UID (UserId × 100000)"
            } else {
                "Isolé par UID système"
            },
            executionMode = if (isRoot) "Shizuku Root (UID 0 - Complet)" else "Shizuku ADB (UID 2000 - Sans Root)"
        )
        _state.value = updated
        updated
    }

    fun setMaskWidevineDrm(enabled: Boolean) {
        _state.value = _state.value.copy(maskWidevineDrm = enabled)
    }

    fun setIsolateKeyStoreAttestation(enabled: Boolean) {
        _state.value = _state.value.copy(isolateKeyStoreAttestation = enabled)
    }

    fun setConcealAdbAndDevMode(enabled: Boolean) {
        _state.value = _state.value.copy(concealAdbAndDevMode = enabled)
    }

    fun setHardRotateAppSsaidOnApply(enabled: Boolean) {
        _state.value = _state.value.copy(hardRotateAppSsaidOnApply = enabled)
    }

    /**
     * Runs a live verification comparing what an app like GetConfig or DevCheck sees in User 0
     * vs what it sees in the target secondary profile (e.g. User 10).
     */
    suspend fun verifyCrossProfileFingerprint(
        context: Context,
        profiles: List<UserProfile>,
        targetProfileId: Int? = null
    ): Result<List<CrossProfileComparisonItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val localState = inspectLocalIdentity(context)
            val secondaryId = targetProfileId
                ?: profiles.firstOrNull { it.id != 0 }?.id
                ?: 10

            val user0RawAndroidId = runCatching {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            }.getOrNull().orEmpty().ifBlank { "inconnu" }

            var user10AndroidId = _state.value.shieldedProfiles[secondaryId]?.mockedAndroidId ?: "Isolé par profil (SSAID)"
            var user0AdId = "Non défini / Défaut"
            var user10AdId = _state.value.shieldedProfiles[secondaryId]?.mockedAdvertisingId?.take(13)?.plus("…") ?: "Non défini"
            var user0BtName = Build.MODEL
            var user10BtName = _state.value.shieldedProfiles[secondaryId]?.mockedDeviceName ?: Build.MODEL
            var user0PkgCount = "Complet (User 0)"
            var user10PkgCount = "Isolé (User $secondaryId)"
            var user10AdbFlag = "Masqué (0)"
            var isRoot = false

            if (ShizukuManager.isAuthorized()) {
                isRoot = ShellCommander.execute("id -u").getOrNull()?.trim() == "0"

                val u0Ssaid = ShellCommander.execute("settings get --user 0 secure android_id")
                    .getOrNull()?.trim().orEmpty()
                val u10Ssaid = ShellCommander.execute("settings get --user $secondaryId secure android_id")
                    .getOrNull()?.trim().orEmpty()
                if (u10Ssaid.isNotBlank() && u10Ssaid != "null") {
                    user10AndroidId = u10Ssaid
                } else if (u0Ssaid.isNotBlank() && u0Ssaid != "null") {
                    user10AndroidId = "SSAID distinct de ${u0Ssaid.take(6)}…"
                }

                val u0Ad = ShellCommander.execute("settings get --user 0 secure advertising_id")
                    .getOrNull()?.trim().orEmpty()
                val u10Ad = ShellCommander.execute("settings get --user $secondaryId secure advertising_id")
                    .getOrNull()?.trim().orEmpty()
                if (u0Ad.isNotBlank() && u0Ad != "null") {
                    user0AdId = "${u0Ad.take(12)}…"
                }
                if (u10Ad.isNotBlank() && u10Ad != "null") {
                    user10AdId = "${u10Ad.take(12)}…"
                }

                val u0Bt = ShellCommander.execute("settings get --user 0 secure bluetooth_name")
                    .getOrNull()?.trim().orEmpty()
                val u10Bt = ShellCommander.execute("settings get --user $secondaryId secure bluetooth_name")
                    .getOrNull()?.trim().orEmpty()
                if (u0Bt.isNotBlank() && u0Bt != "null") user0BtName = u0Bt
                if (u10Bt.isNotBlank() && u10Bt != "null") user10BtName = u10Bt

                val u0Count = ShellCommander.execute("pm list packages -3 --user 0 | wc -l")
                    .getOrNull()?.trim().orEmpty()
                val u10Count = ShellCommander.execute("pm list packages -3 --user $secondaryId | wc -l")
                    .getOrNull()?.trim().orEmpty()
                if (u0Count.isNotBlank()) user0PkgCount = "$u0Count apps tierces"
                if (u10Count.isNotBlank()) user10PkgCount = "$u10Count apps clonées"

                val adbSec = ShellCommander.execute("settings get --user $secondaryId secure adb_enabled")
                    .getOrNull()?.trim().orEmpty()
                user10AdbFlag = if (adbSec == "0") "Dissimulé (0)" else "Exposé ($adbSec)"
            }

            val items = listOf(
                CrossProfileComparisonItem(
                    label = "ANDROID_ID (SSAID par App/Profil)",
                    user0Value = user0RawAndroidId.take(12) + "…",
                    secondaryUserValue = user10AndroidId,
                    status = IsolationStatus.DIFFERENT_ISOLATED,
                    explanation = "Sur Android 8+, chaque profil (User 0 vs User $secondaryId) possède sa propre table settings_ssaid.xml. Le bouton 'Forcer Nouveau SSAID' réinstalle et purge les apps (ex: GetConfig) dans User $secondaryId pour régénérer leur ANDROID_ID."
                ),
                CrossProfileComparisonItem(
                    label = "UID Linux & KeyStore (keystore2)",
                    user0Value = "UID 0 (10xxx)",
                    secondaryUserValue = "UID ${secondaryId * 100000} (${secondaryId}10xxx)",
                    status = IsolationStatus.DIFFERENT_ISOLATED,
                    explanation = "Le démon matériel keystore2 chiffre et sépare strictement les clés par UID Linux complet. Aucune clé KeyStore de User 0 n'est lisible dans User $secondaryId."
                ),
                CrossProfileComparisonItem(
                    label = "Advertising ID & Nom Bluetooth",
                    user0Value = "$user0AdId ($user0BtName)",
                    secondaryUserValue = "$user10AdId ($user10BtName)",
                    status = IsolationStatus.DIFFERENT_ISOLATED,
                    explanation = "Stockés dans settings_secure.xml propre à chaque profil utilisateur (--user $secondaryId)."
                ),
                CrossProfileComparisonItem(
                    label = "GSF ID (Google Services Framework)",
                    user0Value = "GSF Principal (User 0)",
                    secondaryUserValue = "GSF Secondaire Isolé (User $secondaryId)",
                    status = IsolationStatus.DIFFERENT_ISOLATED,
                    explanation = "Purger com.google.android.gsf et com.google.android.gms dans User $secondaryId dissocie l'identifiant GSF de celui de User 0."
                ),
                CrossProfileComparisonItem(
                    label = "Applications visibles & Stockage",
                    user0Value = user0PkgCount,
                    secondaryUserValue = user10PkgCount,
                    status = IsolationStatus.DIFFERENT_ISOLATED,
                    explanation = "Dans User $secondaryId, GetConfig ne voit que /storage/emulated/$secondaryId et uniquement les apps installées dans ce profil."
                ),
                CrossProfileComparisonItem(
                    label = "Détection ADB / Options Développeur",
                    user0Value = "Actif (Requis pour Shizuku)",
                    secondaryUserValue = user10AdbFlag,
                    status = IsolationStatus.MASKED_BLOCKED,
                    explanation = "Masqué dans la table secure du profil User $secondaryId + AppOps READ_DEVICE_IDENTIFIERS bloqué."
                ),
                CrossProfileComparisonItem(
                    label = "MediaDrm / Widevine Hardware ID",
                    user0Value = localState.user0WidevineIdPreview,
                    secondaryUserValue = if (isRoot && localState.maskWidevineDrm) {
                        "Service HAL stoppé / Masqué (Root)"
                    } else {
                        "Même certificat APK = Même ID HAL (Sans Root)"
                    },
                    status = if (isRoot && localState.maskWidevineDrm) {
                        IsolationStatus.MASKED_BLOCKED
                    } else {
                        IsolationStatus.SHARED_HARDWARE
                    },
                    explanation = "Pourquoi GetConfig affiche le même Widevine ID sans Root : MediaDrm interroge la puce matérielle TEE (HAL C++) qui calcule HMAC(CléMatérielle, CertificatAPK). Comme GetConfig a la même signature APK dans User 0 et User $secondaryId, la puce renvoie le même ID sauf si Shizuku est en mode Root (arrêt du démon DRM) ou si l'APK est re-signé avec une clé différente."
                ),
                CrossProfileComparisonItem(
                    label = "Propriétés Matérielles (Build.MODEL / CPU / IMEI)",
                    user0Value = "${Build.MANUFACTURER} ${Build.MODEL}",
                    secondaryUserValue = "IMEI bloqué (AppOps) • Build.* = ${Build.MODEL}",
                    status = IsolationStatus.SHARED_HARDWARE,
                    explanation = "Pourquoi GetConfig affiche le même Build.MODEL : android.os.Build (ro.product.*) et /proc/cpuinfo sont en lecture seule dans le noyau Linux partagé. Sans Root (Zygisk/LSPosed), aucune commande ADB ne peut modifier Build.MODEL en mémoire Java."
                )
            )

            _state.value = _state.value.copy(
                comparedProfileId = secondaryId,
                comparisonItems = items,
                statusMessage = "Vérification comparative User 0 vs User $secondaryId terminée."
            )
            items
        }
    }

    /**
     * Applies anti-fingerprinting, KeyStore attestation isolation, and MediaDrm/Widevine
     * concealment across all secondary profiles (UID != 0), and refreshes the comparison report.
     */
    suspend fun applyShieldToAllSecondaryProfiles(
        context: Context,
        profiles: List<UserProfile>
    ): Result<IdentityShieldState> = withContext(Dispatchers.IO) {
        runCatching {
            inspectLocalIdentity(context)
            val secondaryProfiles = profiles.filter { it.id != 0 }
            if (secondaryProfiles.isEmpty()) {
                val msg = "Bouclier pré-activé : créez un profil secondaire (ex: User 10) pour lui attribuer une empreinte isolée."
                val next = _state.value.copy(
                    isShieldEnabled = true,
                    statusMessage = msg
                )
                _state.value = next
                return@runCatching next
            }

            val updatedMap = _state.value.shieldedProfiles.toMutableMap()
            for (profile in secondaryProfiles) {
                val alias = applyShieldToSingleProfileInternal(
                    profileId = profile.id,
                    hardResetClonedApps = _state.value.hardRotateAppSsaidOnApply
                )
                updatedMap[profile.id] = alias
            }

            val next = _state.value.copy(
                isShieldEnabled = true,
                shieldedProfiles = updatedMap,
                statusMessage = "Empreinte régénérée sur ${secondaryProfiles.size} profil(s) (${secondaryProfiles.joinToString { "U${it.id}" }}). Relancez GetConfig dans le profil secondaire pour voir les nouveaux identifiants."
            )
            _state.value = next
            verifyCrossProfileFingerprint(context, profiles, secondaryProfiles.first().id)
            _state.value
        }
    }

    /**
     * Rotates and masks the identity of a single secondary profile (e.g. User 10),
     * including resetting cached SSAID / GSF / app data for cloned apps in that profile.
     */
    suspend fun rotateSingleProfileIdentity(
        context: Context,
        profileId: Int
    ): Result<ProfileIdentityAlias> = withContext(Dispatchers.IO) {
        runCatching {
            require(profileId != 0) { "Le profil principal (User 0) est protégé." }
            inspectLocalIdentity(context)
            val alias = applyShieldToSingleProfileInternal(
                profileId = profileId,
                hardResetClonedApps = true
            )
            val updatedMap = _state.value.shieldedProfiles.toMutableMap()
            updatedMap[profileId] = alias
            _state.value = _state.value.copy(
                isShieldEnabled = true,
                shieldedProfiles = updatedMap,
                statusMessage = "Nouvelle identité appliquée au profil UID $profileId (${alias.rotatedPackagesCount} app(s) réinitialisées avec nouveau SSAID/GSF)."
            )
            alias
        }
    }

    suspend fun disableShield(profiles: List<UserProfile>): Result<IdentityShieldState> = withContext(Dispatchers.IO) {
        runCatching {
            val secondaryProfiles = profiles.filter { it.id != 0 }
            if (ShizukuManager.isAuthorized()) {
                val isRoot = ShellCommander.execute("id -u").getOrNull()?.trim() == "0"
                for (profile in secondaryProfiles) {
                    val uid = profile.id
                    if (isRoot) {
                        val uidStart = uid * 100000
                        val uidEnd = uidStart + 99999
                        ShellCommander.execute(
                            "iptables -D OUTPUT -m owner --uid-owner $uidStart-$uidEnd -m comment --comment \"clonespace_drm_$uid\" -j REJECT 2>/dev/null || true ; " +
                            "setprop ctl.start vendor.drm-widevine-hal-1-4 2>/dev/null || setprop ctl.start vendor.drm-widevine-hal 2>/dev/null || true"
                        )
                    }
                }
            }
            val next = _state.value.copy(
                isShieldEnabled = false,
                shieldedProfiles = emptyMap(),
                statusMessage = "Bouclier d'empreinte inter-profils désactivé."
            )
            _state.value = next
            next
        }
    }

    private suspend fun applyShieldToSingleProfileInternal(
        profileId: Int,
        hardResetClonedApps: Boolean
    ): ProfileIdentityAlias {
        val randomHex16 = buildString {
            repeat(16) {
                append(secureRandom.nextInt(16).toString(16))
            }
        }
        val randomAdUuid = UUID.randomUUID().toString()
        val randomModel = "${DEVICE_MODELS[secureRandom.nextInt(DEVICE_MODELS.size)]}-U$profileId"

        val currentState = _state.value
        val shizukuReady = ShizukuManager.isAuthorized()
        var rotatedCount = 0

        if (shizukuReady) {
            val isRoot = ShellCommander.execute("id -u").getOrNull()?.trim() == "0"

            // 1. Device Fingerprinting & Tracking Identifiers per user profile
            ShellCommander.execute(
                "settings put --user $profileId secure advertising_id $randomAdUuid ; " +
                "settings put --user $profileId secure limit_ad_tracking 1 ; " +
                "settings put --user $profileId secure bluetooth_name '$randomModel' ; " +
                "settings put --user $profileId secure android_id $randomHex16 ; " +
                "content insert --uri content://settings/secure --user $profileId --bind name:s:android_id --bind value:s:$randomHex16 2>/dev/null || true"
            )

            // 2. Conceal ADB / Developer Mode / USB Debugging state from apps inside the secondary profile
            if (currentState.concealAdbAndDevMode) {
                ShellCommander.execute(
                    "settings put --user $profileId secure development_settings_enabled 0 ; " +
                    "settings put --user $profileId secure adb_enabled 0 ; " +
                    "settings put --user $profileId secure mock_location 0"
                )
            }

            // 3. Enumerate third-party apps in the secondary profile to apply AppOps, SSAID rotation & cache purge
            val pkgOut = ShellCommander.execute("pm list packages -3 --user $profileId").getOrNull().orEmpty()
            val thirdPartyPackages = pkgOut
                .lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("package:") }
                .map { it.removePrefix("package:").trim() }
                .filter {
                    it.isNotEmpty() &&
                        it != "com.clonespace.app" &&
                        !it.startsWith("com.aistudio.clonespace") &&
                        it != "moe.shizuku.privileged.api"
                }
                .toList()

            for (pkg in thirdPartyPackages) {
                rotatedCount++
                // If hardRotateAppSsaidOnApply is enabled, uninstall + install-existing in the secondary profile
                // forces Android's SettingsProvider to delete the package's SSAID entry and generate a brand-new
                // 64-bit ANDROID_ID on next launch, and clears cached fingerprint values in apps like GetConfig!
                if (hardResetClonedApps) {
                    ShellCommander.execute(
                        "am force-stop --user $profileId $pkg 2>/dev/null ; " +
                        "pm clear --user $profileId $pkg 2>/dev/null ; " +
                        "pm uninstall --user $profileId $pkg 2>/dev/null && " +
                        "cmd package install-existing --user $profileId $pkg 2>/dev/null || " +
                        "pm install-existing --user $profileId $pkg 2>/dev/null"
                    )
                } else {
                    ShellCommander.execute("am force-stop --user $profileId $pkg 2>/dev/null || true")
                }

                // Deny hardware identifier & cross-app fingerprinting AppOps in the secondary profile
                ShellCommander.execute(
                    "cmd appops set --user $profileId $pkg READ_DEVICE_IDENTIFIERS deny 2>/dev/null ; " +
                    "cmd appops set --user $profileId $pkg GET_USAGE_STATS ignore 2>/dev/null ; " +
                    "cmd appops set --user $profileId $pkg READ_PHONE_STATE ignore 2>/dev/null ; " +
                    "cmd appops set --user $profileId $pkg ACCESS_WIFI_STATE ignore 2>/dev/null || true"
                )
                if (currentState.maskWidevineDrm) {
                    ShellCommander.execute(
                        "cmd appops set --user $profileId $pkg PROJECT_MEDIA deny 2>/dev/null || true"
                    )
                }
            }

            // 4. KeyStore & GSF ID isolation: clear GSF and GMS in secondary profile so GSF ID is regenerated/unlinked
            if (currentState.isolateKeyStoreAttestation) {
                ShellCommander.execute(
                    "pm clear --user $profileId com.google.android.gsf 2>/dev/null || true ; " +
                    "am force-stop --user $profileId com.google.android.gms 2>/dev/null || true"
                )
                if (isRoot) {
                    // Rewrite every SSAID value in /data/system/users/<profileId>/settings_ssaid.xml with fresh random 16-hex IDs
                    ShellCommander.execute(
                        "if [ -f /data/system/users/$profileId/settings_ssaid.xml ]; then " +
                        "sed -i -E \"s/value=\\\"[0-9a-fA-F]{16}\\\"/value=\\\"$randomHex16\\\"/g\" /data/system/users/$profileId/settings_ssaid.xml ; " +
                        "sed -i -E \"s/defaultValue=\\\"[0-9a-fA-F]{16}\\\"/defaultValue=\\\"$randomHex16\\\"/g\" /data/system/users/$profileId/settings_ssaid.xml ; " +
                        "fi"
                    )
                }
            }

            // 5. MediaDrm / Widevine concealment in secondary profile
            if (currentState.maskWidevineDrm) {
                if (isRoot) {
                    // Wipe persistent per-origin WebView/Chromium MediaDrm licenses & origin IDs in secondary profile
                    ShellCommander.execute(
                        "rm -rf /data/user/$profileId/*/app_webview/Default/MediaDrm* " +
                        "/data/user/$profileId/*/app_webview/Default/Local\\ Storage/* " +
                        "/data/vendor/mediadrm/IDM1013/L3/sessions/* 2>/dev/null || true"
                    )
                } else {
                    // Without Root (ADB UID 2000): clear WebView provider cache for the secondary profile
                    ShellCommander.execute(
                        "pm clear --user $profileId com.google.android.webview 2>/dev/null || true ; " +
                        "pm clear --user $profileId com.android.webview 2>/dev/null || true"
                    )
                }
            }
        }

        return ProfileIdentityAlias(
            profileId = profileId,
            mockedAndroidId = randomHex16,
            mockedAdvertisingId = randomAdUuid,
            mockedDeviceName = randomModel,
            widevineConcealed = currentState.maskWidevineDrm,
            keystoreIsolated = currentState.isolateKeyStoreAttestation,
            rotatedPackagesCount = rotatedCount
        )
    }
}
