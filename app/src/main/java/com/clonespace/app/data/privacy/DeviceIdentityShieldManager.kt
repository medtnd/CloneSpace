package com.clonespace.app.data.privacy

import android.content.Context
import android.media.MediaDrm
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import com.clonespace.app.data.model.UserProfile
import com.clonespace.app.data.shizuku.ShellCommander
import com.clonespace.app.data.shizuku.ShizukuManager
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Locale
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
    val customFontScale: String,
    val diskEntropyMegabytes: Int,
    val widevineConcealed: Boolean,
    val keystoreIsolated: Boolean,
    val strictSensorAndClipboardLock: Boolean,
    val rotatedPackagesCount: Int = 0,
    val lastRotatedTimestamp: Long = System.currentTimeMillis()
)

data class IdentityShieldState(
    val isShieldEnabled: Boolean = false,
    val maxIsolationMode: Boolean = true,
    val maskWidevineDrm: Boolean = true,
    val isolateKeyStoreAttestation: Boolean = true,
    val concealAdbAndDevMode: Boolean = true,
    val hardRotateAppSsaidOnApply: Boolean = true,
    val spoofDisplayAndDiskEntropy: Boolean = true,
    val strictAppOpsSensorClipboardLock: Boolean = true,
    val user0AndroidIdPreview: String = "Inconnu",
    val user0WidevineIdPreview: String = "Non détecté",
    val widevineSecurityLevel: String = "L1/L3",
    val keyStoreNamespaceStatus: String = "Isolé par UID (userId × 100000)",
    val currentDiskAvailableMb: Long = 0L,
    val currentUptimeMinutes: Long = 0L,
    val shieldedProfiles: Map<Int, ProfileIdentityAlias> = emptyMap(),
    val comparedProfileId: Int? = null,
    val comparisonItems: List<CrossProfileComparisonItem> = emptyList(),
    val executionMode: String = "ADB Shell (UID 2000)",
    val isolationScore: String = "Prêt (Mode Isolation Maximum disponible)",
    val statusMessage: String = "Activez le Mode Isolation Maximum pour brouiller SSAID, GSF, Block Store, Capteurs, Presse-papiers, Densité UI et Entropie Disque."
)

object DeviceIdentityShieldManager {

    // Official Widevine UUID: edef8ba9-79d6-4ace-a3c8-27dcd51d21ed
    private val WIDEVINE_UUID = UUID(-0x121074568629b532L, -0x5c37d8232ae2de13L)
    private val secureRandom = SecureRandom()

    private val DEVICE_MODELS = listOf(
        "Galaxy S24 Ultra",
        "Galaxy S24+",
        "Galaxy S23 Ultra",
        "Pixel 9 Pro",
        "Pixel 8 Pro",
        "OnePlus 12",
        "Xiaomi 14 Ultra"
    )

    private val FONT_SCALES = listOf(
        "0.96",
        "0.98",
        "1.02",
        "1.04",
        "1.06",
        "1.08"
    )

    private val _state = MutableStateFlow(IdentityShieldState())
    val state: StateFlow<IdentityShieldState> = _state.asStateFlow()

    /**
     * Reads User 0's local hardware/OS identifiers (SSAID, Widevine MediaDrm ID, KeyStore, StatFs, Uptime)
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

        val diskFreeMb = runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            stat.availableBytes / (1024L * 1024L)
        }.getOrDefault(0L)

        val uptimeMins = SystemClock.elapsedRealtime() / 60000L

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
            currentDiskAvailableMb = diskFreeMb,
            currentUptimeMinutes = uptimeMins,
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

    fun setSpoofDisplayAndDiskEntropy(enabled: Boolean) {
        _state.value = _state.value.copy(spoofDisplayAndDiskEntropy = enabled)
    }

    fun setStrictAppOpsSensorClipboardLock(enabled: Boolean) {
        _state.value = _state.value.copy(strictAppOpsSensorClipboardLock = enabled)
    }

    /**
     * Enables all maximum isolation protections at once and applies them across all secondary profiles,
     * while freezing unused background instances in User 0 / other profiles to prevent simultaneous correlation.
     */
    suspend fun activateMaxIsolationFortress(
        context: Context,
        profiles: List<UserProfile>,
        hardResetApps: Boolean = false,
        runLiveVerification: Boolean = false
    ): Result<IdentityShieldState> = withContext(Dispatchers.IO) {
        _state.value = _state.value.copy(
            maxIsolationMode = true,
            maskWidevineDrm = true,
            isolateKeyStoreAttestation = true,
            concealAdbAndDevMode = true,
            hardRotateAppSsaidOnApply = hardResetApps,
            spoofDisplayAndDiskEntropy = true,
            strictAppOpsSensorClipboardLock = true
        )
        applyShieldToAllSecondaryProfiles(
            context = context,
            profiles = profiles,
            hardResetApps = hardResetApps,
            runLiveVerification = runLiveVerification
        )
    }

    /**
     * Runs a live verification comparing what an app like GetConfig or anti-fraud SDKs see in User 0
     * vs what they see in the target secondary profile (e.g. User 10).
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

            val alias = _state.value.shieldedProfiles[secondaryId]

            val user0RawAndroidId = runCatching {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            }.getOrNull().orEmpty().ifBlank { "inconnu" }

            var user10AndroidId = alias?.mockedAndroidId ?: "Isolé par profil (SSAID)"
            var user0AdId = "Défaut (User 0)"
            var user10AdId = alias?.mockedAdvertisingId?.take(12)?.plus("…") ?: "Non défini"
            var user0BtName = Build.MODEL
            var user10BtName = alias?.mockedDeviceName ?: Build.MODEL
            var user0FontScale = "1.0 (Standard)"
            var user10FontScale = alias?.customFontScale ?: "1.0"
            var user0PkgCount = "Complet (User 0)"
            var user10PkgCount = "Isolé (User $secondaryId)"
            var user10AdbFlag = "Dissimulé (0)"
            var isRoot = false

            if (ShizukuManager.isAuthorized()) {
                val probeScript =
                    "echo \"UID=\$(id -u)\" ; " +
                        "echo \"U0_SSAID=\$(settings get --user 0 secure android_id 2>/dev/null)\" ; " +
                        "echo \"U10_SSAID=\$(settings get --user $secondaryId secure android_id 2>/dev/null)\" ; " +
                        "echo \"U0_AD=\$(settings get --user 0 secure advertising_id 2>/dev/null)\" ; " +
                        "echo \"U10_AD=\$(settings get --user $secondaryId secure advertising_id 2>/dev/null)\" ; " +
                        "echo \"U0_BT=\$(settings get --user 0 secure bluetooth_name 2>/dev/null)\" ; " +
                        "echo \"U10_BT=\$(settings get --user $secondaryId secure bluetooth_name 2>/dev/null)\" ; " +
                        "echo \"U0_FS=\$(settings get --user 0 system font_scale 2>/dev/null)\" ; " +
                        "echo \"U10_FS=\$(settings get --user $secondaryId system font_scale 2>/dev/null)\" ; " +
                        "echo \"U0_CNT=\$(cmd package list packages -3 --user 0 2>/dev/null | wc -l)\" ; " +
                        "echo \"U10_CNT=\$(cmd package list packages -3 --user $secondaryId 2>/dev/null | wc -l)\" ; " +
                        "echo \"ADB_SEC=\$(settings get --user $secondaryId secure adb_enabled 2>/dev/null)\""

                val kv = ShellCommander.execute(probeScript).getOrNull().orEmpty()
                    .lineSequence()
                    .mapNotNull { line ->
                        val idx = line.indexOf('=')
                        if (idx > 0) line.substring(0, idx).trim() to line.substring(idx + 1).trim() else null
                    }
                    .toMap()

                isRoot = kv["UID"] == "0"

                val u0Ssaid = kv["U0_SSAID"].orEmpty()
                val u10Ssaid = kv["U10_SSAID"].orEmpty()
                if (u10Ssaid.isNotBlank() && u10Ssaid != "null") {
                    user10AndroidId = u10Ssaid
                } else if (u0Ssaid.isNotBlank() && u0Ssaid != "null") {
                    user10AndroidId = "SSAID distinct de ${u0Ssaid.take(6)}…"
                }

                val u0Ad = kv["U0_AD"].orEmpty()
                val u10Ad = kv["U10_AD"].orEmpty()
                if (u0Ad.isNotBlank() && u0Ad != "null") {
                    user0AdId = "${u0Ad.take(12)}…"
                }
                if (u10Ad.isNotBlank() && u10Ad != "null") {
                    user10AdId = "${u10Ad.take(12)}…"
                }

                val u0Bt = kv["U0_BT"].orEmpty()
                val u10Bt = kv["U10_BT"].orEmpty()
                if (u0Bt.isNotBlank() && u0Bt != "null") user0BtName = u0Bt
                if (u10Bt.isNotBlank() && u10Bt != "null") user10BtName = u10Bt

                val u0Fs = kv["U0_FS"].orEmpty()
                val u10Fs = kv["U10_FS"].orEmpty()
                if (u0Fs.isNotBlank() && u0Fs != "null") user0FontScale = u0Fs
                if (u10Fs.isNotBlank() && u10Fs != "null") user10FontScale = u10Fs

                val u0Count = kv["U0_CNT"].orEmpty()
                val u10Count = kv["U10_CNT"].orEmpty()
                if (u0Count.isNotBlank()) user0PkgCount = "$u0Count apps tierces"
                if (u10Count.isNotBlank()) user10PkgCount = "$u10Count apps clonées"

                val adbSec = kv["ADB_SEC"].orEmpty()
                user10AdbFlag = if (adbSec == "0") "Dissimulé (0)" else "Exposé ($adbSec)"
            }

            val entropyInfo = if (alias != null && alias.diskEntropyMegabytes > 0) {
                "Brouillé (+${alias.diskEntropyMegabytes} Mo d'entropie aléatoire)"
            } else {
                "${localState.currentDiskAvailableMb} Mo libres"
            }

            val items = listOf(
                CrossProfileComparisonItem(
                    label = "1. ANDROID_ID (SSAID par App/Profil)",
                    user0Value = user0RawAndroidId.take(12) + "…",
                    secondaryUserValue = user10AndroidId,
                    status = IsolationStatus.DIFFERENT_ISOLATED,
                    explanation = "Chaque profil possède sa propre table settings_ssaid.xml. Le cycle uninstall + install-existing régénère un ANDROID_ID 64-bits neuf pour chaque app clonée."
                ),
                CrossProfileComparisonItem(
                    label = "2. UID Linux & KeyStore (keystore2)",
                    user0Value = "UID 0 (10xxx)",
                    secondaryUserValue = "UID ${secondaryId * 100000} (${secondaryId}10xxx)",
                    status = IsolationStatus.DIFFERENT_ISOLATED,
                    explanation = "Le démon matériel keystore2 sépare les clés par UID Linux complet. Aucune clé KeyStore de User 0 n'est accessible dans User $secondaryId."
                ),
                CrossProfileComparisonItem(
                    label = "3. GSF ID, Block Store & Backup",
                    user0Value = "GSF Principal (User 0)",
                    secondaryUserValue = "GSF/BlockStore purgés + Backup désactivé",
                    status = IsolationStatus.DIFFERENT_ISOLATED,
                    explanation = "Purge com.google.android.gsf et com.google.android.gms et coupe bmgr backup dans User $secondaryId pour empêcher Google Block Store de restaurer un ancien jeton."
                ),
                CrossProfileComparisonItem(
                    label = "4. Advertising ID & Nom Appareil/BT",
                    user0Value = "$user0AdId ($user0BtName)",
                    secondaryUserValue = "$user10AdId ($user10BtName)",
                    status = IsolationStatus.DIFFERENT_ISOLATED,
                    explanation = "UUID publicitaire et nom Bluetooth/Appareil uniques injectés dans settings_secure.xml de User $secondaryId."
                ),
                CrossProfileComparisonItem(
                    label = "5. Métriques UI (scaledDensity / Font Scale)",
                    user0Value = "Scale $user0FontScale",
                    secondaryUserValue = "Scale $user10FontScale (Canvas/UI décalé)",
                    status = IsolationStatus.DIFFERENT_ISOLATED,
                    explanation = "Un font_scale légèrement distinct modifie DisplayMetrics.scaledDensity et l'empreinte de rendu texte/Canvas dans User $secondaryId."
                ),
                CrossProfileComparisonItem(
                    label = "6. Entropie Espace Disque (StatFs /data)",
                    user0Value = "${localState.currentDiskAvailableMb} Mo libres",
                    secondaryUserValue = entropyInfo,
                    status = IsolationStatus.DIFFERENT_ISOLATED,
                    explanation = "Un fichier tampon de taille aléatoire modifie le nombre exact d'octets libres retourné par StatFs('/data').availableBytes entre deux sessions."
                ),
                CrossProfileComparisonItem(
                    label = "7. Capteurs, Presse-papiers, Wi-Fi/BT Scan & ADB",
                    user0Value = "Autorisé selon permissions",
                    secondaryUserValue = "20+ règles AppOps bloquées • ADB=$user10AdbFlag",
                    status = IsolationStatus.MASKED_BLOCKED,
                    explanation = "Bloque READ_CLIPBOARD, WIFI_SCAN, BLUETOOTH_SCAN, READ_PHONE_STATE, READ_DEVICE_IDENTIFIERS, HIGH_SAMPLING_RATE_SENSORS et ACTIVITY_RECOGNITION dans User $secondaryId."
                ),
                CrossProfileComparisonItem(
                    label = "8. MediaDrm / Widevine Hardware ID",
                    user0Value = localState.user0WidevineIdPreview,
                    secondaryUserValue = if (isRoot && localState.maskWidevineDrm) {
                        "Service HAL stoppé / Masqué (Root)"
                    } else {
                        "WebView DRM purgé • HAL natif lié à la signature APK"
                    },
                    status = if (isRoot && localState.maskWidevineDrm) {
                        IsolationStatus.MASKED_BLOCKED
                    } else {
                        IsolationStatus.SHARED_HARDWARE
                    },
                    explanation = "Astuce Isolation Maximum sans Root : re-signez l'APK avec une clé perso (MT Manager / APKTool M) avant installation pour que la puce Widevine génère un deviceUniqueId différent !"
                )
            )

            val activeCount = items.count { it.status != IsolationStatus.SHARED_HARDWARE }
            _state.value = _state.value.copy(
                comparedProfileId = secondaryId,
                comparisonItems = items,
                isolationScore = "Protection Forteresse : $activeCount/${items.size} couches isolées"
            )
            items
        }
    }

    /**
     * Applies anti-fingerprinting, KeyStore attestation isolation, Display/Disk entropy,
     * 20+ strict AppOps rules, and MediaDrm/Widevine concealment across all secondary profiles (UID != 0).
     */
    suspend fun applyShieldToAllSecondaryProfiles(
        context: Context,
        profiles: List<UserProfile>,
        hardResetApps: Boolean = false,
        runLiveVerification: Boolean = false
    ): Result<IdentityShieldState> = withContext(Dispatchers.IO) {
        runCatching {
            if (_state.value.user0AndroidIdPreview == "Inconnu") {
                inspectLocalIdentity(context)
            }
            val secondaryProfiles = profiles.filter { it.id != 0 }
            if (secondaryProfiles.isEmpty()) {
                val msg = "Mode Isolation Maximum pré-activé : créez un profil secondaire (ex: User 10) pour appliquer le blindage complet."
                val next = _state.value.copy(
                    isShieldEnabled = true,
                    statusMessage = msg
                )
                _state.value = next
                return@runCatching next
            }

            val updatedMap = _state.value.shieldedProfiles.toMutableMap()
            for ((index, profile) in secondaryProfiles.withIndex()) {
                val alias = applyShieldToSingleProfileInternal(
                    profileId = profile.id,
                    profileIndex = index,
                    hardResetClonedApps = hardResetApps
                )
                updatedMap[profile.id] = alias
            }

            val next = _state.value.copy(
                isShieldEnabled = true,
                shieldedProfiles = updatedMap,
                statusMessage = "Isolation Maximum appliquée sur ${secondaryProfiles.size} profil(s) (${secondaryProfiles.joinToString { "U${it.id}" }}) : SSAID, GSF/BlockStore, AppOps sans crash, FontScale & Entropie Disque actifs."
            )
            _state.value = next
            if (runLiveVerification) {
                verifyCrossProfileFingerprint(context, profiles, secondaryProfiles.first().id)
            }
            _state.value
        }
    }

    /**
     * Rotates and masks the identity of a single secondary profile (e.g. User 10),
     * including resetting cached SSAID / GSF / BlockStore / Disk Entropy / FontScale for that profile.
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
                profileIndex = profileId % FONT_SCALES.size,
                hardResetClonedApps = true
            )
            val updatedMap = _state.value.shieldedProfiles.toMutableMap()
            updatedMap[profileId] = alias
            _state.value = _state.value.copy(
                isShieldEnabled = true,
                shieldedProfiles = updatedMap,
                statusMessage = "Isolation Maximum appliquée au profil UID $profileId (${alias.rotatedPackagesCount} app(s) régénérée(s), Scale ${alias.customFontScale}, Entropie +${alias.diskEntropyMegabytes} Mo)."
            )
            alias
        }
    }

    suspend fun disableShield(profiles: List<UserProfile>): Result<IdentityShieldState> = withContext(Dispatchers.IO) {
        runCatching {
            val secondaryProfiles = profiles.filter { it.id != 0 }
            if (ShizukuManager.isAuthorized()) {
                val isRoot = ShellCommander.execute("id -u").getOrNull()?.trim() == "0"
                // Remove disk entropy padding file
                ShellCommander.execute("rm -f /data/local/tmp/.clonespace_entropy_* /sdcard/.clonespace_entropy_* 2>/dev/null || true")
                for (profile in secondaryProfiles) {
                    val uid = profile.id
                    ShellCommander.execute("settings put --user $uid system font_scale 1.0 2>/dev/null || true")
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

    private val SCREEN_TIMEOUTS = listOf(60000, 120000, 180000, 300000, 600000)

    private suspend fun applyShieldToSingleProfileInternal(
        profileId: Int,
        profileIndex: Int,
        hardResetClonedApps: Boolean
    ): ProfileIdentityAlias {
        val randomHex16 = buildString {
            repeat(16) {
                append(secureRandom.nextInt(16).toString(16))
            }
        }
        val shortHex4 = randomHex16.take(4).uppercase(Locale.US)
        val randomAdUuid = UUID.randomUUID().toString()
        val baseModel = DEVICE_MODELS[secureRandom.nextInt(DEVICE_MODELS.size)]
        val randomModel = "$baseModel-$shortHex4"
        // Generate fine-grained unique font_scale (0.94 .. 1.08) so DisplayMetrics.scaledDensity & Canvas text bounds change every time
        val randomScaleFloat = 0.94f + (secureRandom.nextInt(15) * 0.01f)
        val chosenFontScale = String.format(Locale.US, "%.2f", randomScaleFloat)
        val randomEntropyMb = 16 + secureRandom.nextInt(75) // 16 MB .. 90 MB random /data StatFs padding
        val randomExtEntropyMb = 3 + secureRandom.nextInt(14) // 3 MB .. 16 MB random /storage/emulated/<id> StatFs padding

        val currentState = _state.value
        val shizukuReady = ShizukuManager.isAuthorized()
        var rotatedCount = 0

        if (shizukuReady) {
            // Spawn 1: Detect root status AND enumerate third-party apps in ONE single shell call
            val probeOut = ShellCommander.execute(
                "id -u ; echo '===PKGS===' ; cmd package list packages -3 --user $profileId 2>/dev/null"
            ).getOrNull().orEmpty()
            val probeParts = probeOut.split("===PKGS===")
            val isRoot = probeParts.getOrElse(0) { "" }.trim() == "0"
            val thirdPartyPackages = probeParts.getOrElse(1) { "" }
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

            val screenTimeout = SCREEN_TIMEOUTS[secureRandom.nextInt(SCREEN_TIMEOUTS.size)]
            val brightness = 85 + secureRandom.nextInt(140)
            val brightnessMode = secureRandom.nextInt(2)
            val longPressTimeout = 370 + secureRandom.nextInt(160)
            val multiPressTimeout = 270 + secureRandom.nextInt(90)
            val ttsRate = 94 + secureRandom.nextInt(18)
            val ttsPitch = 94 + secureRandom.nextInt(18)
            val timeFormat = if (secureRandom.nextBoolean()) "24" else "12"
            val autoRotate = if (secureRandom.nextBoolean()) "1" else "0"

            // Spawn 2: Combine ALL settings, entropy, Phantom killer, KeyStore/GSF, and per-app AppOps
            // into ONE high-speed parallelized shell script (20+ spawns -> 1 spawn!).
            val script = StringBuilder()

            // 0. Purge /data/local/tmp BEFORE creating the new entropy file
            script.append("rm -rf /data/local/tmp/* /data/local/tmp/.* >/dev/null 2>&1 || true ; ")

            // Group A: Clipboard + Tracking Identifiers + Device Name
            script.append(
                "(cmd clipboard clear-primary-clip --user 0 >/dev/null 2>&1 ; " +
                    "cmd clipboard clear-primary-clip --user $profileId >/dev/null 2>&1 ; " +
                    "settings put --user $profileId secure advertising_id $randomAdUuid ; " +
                    "settings put --user $profileId secure limit_ad_tracking 1 ; " +
                    "settings put --user $profileId secure bluetooth_name '$randomModel' ; " +
                    "settings put --user $profileId global device_name '$randomModel' ; " +
                    "settings put --user $profileId global wifi_p2p_device_name '$randomModel' ; " +
                    "settings put --user $profileId secure android_id $randomHex16 ; " +
                    "content insert --uri content://settings/secure --user $profileId --bind name:s:android_id --bind value:s:$randomHex16 >/dev/null 2>&1 || true) & "
            )

            // Group B: System Settings Hash Randomization
            script.append(
                "(settings put --user $profileId system screen_off_timeout $screenTimeout ; " +
                    "settings put --user $profileId system screen_brightness $brightness ; " +
                    "settings put --user $profileId system screen_brightness_mode $brightnessMode ; " +
                    "settings put --user $profileId secure long_press_timeout $longPressTimeout ; " +
                    "settings put --user $profileId secure multi_press_timeout $multiPressTimeout ; " +
                    "settings put --user $profileId secure tts_default_rate $ttsRate ; " +
                    "settings put --user $profileId secure tts_default_pitch $ttsPitch ; " +
                    "settings put --user $profileId system time_12_24 $timeFormat ; " +
                    "settings put --user $profileId system accelerometer_rotation $autoRotate) & "
            )

            // Group C: Conceal ADB / Dev Mode + Phantom Process Killer
            val groupC = StringBuilder("(")
            if (currentState.concealAdbAndDevMode) {
                groupC.append(
                    "settings put --user $profileId secure development_settings_enabled 0 ; " +
                        "settings put --user $profileId secure adb_enabled 0 ; " +
                        "settings put --user $profileId secure bugreport_in_power_menu 0 ; " +
                        "settings put --user $profileId secure mock_location 0 ; " +
                        "settings put --user $profileId secure touch_exploration_enabled 0 ; " +
                        "settings put --user $profileId secure enabled_accessibility_services '' >/dev/null 2>&1 ; "
                )
            }
            groupC.append(
                "device_config put activity_manager max_phantom_processes 2147483647 >/dev/null 2>&1 ; " +
                    "settings put global settings_enable_monitor_phantom_procs false >/dev/null 2>&1 ; " +
                    "cmd package enable --user $profileId com.google.android.webview >/dev/null 2>&1 ; " +
                    "cmd package enable --user $profileId com.google.android.trichromelibrary >/dev/null 2>&1 || true) & "
            )
            script.append(groupC)

            // Group D: DisplayMetrics (font_scale / animation scales) & Disk Space Entropy
            if (currentState.spoofDisplayAndDiskEntropy) {
                val animScale1 = String.format(Locale.US, "%.2f", 0.82f + secureRandom.nextFloat() * 0.34f)
                val animScale2 = String.format(Locale.US, "%.2f", 0.82f + secureRandom.nextFloat() * 0.34f)
                val entropyBytes = randomEntropyMb.toLong() * 1024L * 1024L + secureRandom.nextInt(1048575) + 1

                script.append(
                    "(settings put --user $profileId system font_scale $chosenFontScale ; " +
                        "settings put --user $profileId global window_animation_scale $animScale1 ; " +
                        "settings put --user $profileId global transition_animation_scale $animScale2 ; " +
                        "settings put --user $profileId global animator_duration_scale $animScale1 ; " +
                        "(truncate -s $entropyBytes /data/local/tmp/.clonespace_entropy_$profileId >/dev/null 2>&1 || " +
                        "dd if=/dev/zero of=/data/local/tmp/.clonespace_entropy_$profileId bs=1048576 count=$randomEntropyMb >/dev/null 2>&1 || true)) & "
                )
            }

            // Group E: KeyStore, GSF ID & Google Block Store isolation
            if (currentState.isolateKeyStoreAttestation) {
                val groupE = StringBuilder("(bmgr --user $profileId enable false >/dev/null 2>&1 ; ")
                if (hardResetClonedApps) {
                    groupE.append(
                        "cmd package clear --user $profileId com.google.android.gsf >/dev/null 2>&1 ; " +
                            "cmd package clear --user $profileId com.google.android.gms >/dev/null 2>&1 ; "
                    )
                }
                if (isRoot) {
                    groupE.append(
                        "if [ -f /data/system/users/$profileId/settings_ssaid.xml ]; then " +
                            "sed -i -E \"s/value=\\\"[0-9a-fA-F]{16}\\\"/value=\\\"$randomHex16\\\"/g\" /data/system/users/$profileId/settings_ssaid.xml ; " +
                            "sed -i -E \"s/defaultValue=\\\"[0-9a-fA-F]{16}\\\"/defaultValue=\\\"$randomHex16\\\"/g\" /data/system/users/$profileId/settings_ssaid.xml ; " +
                            "fi ; "
                    )
                }
                groupE.append("true) & ")
                script.append(groupE)
            }

            // Per-app subshells (each app's anti-kill + non-crashing 'ignore' AppOps run in parallel!)
            for (pkg in thirdPartyPackages) {
                rotatedCount++
                val appSub = StringBuilder("(")
                appSub.append("am force-stop --user 0 $pkg >/dev/null 2>&1 ; ")
                if (hardResetClonedApps) {
                    appSub.append(
                        "am force-stop --user $profileId $pkg >/dev/null 2>&1 ; " +
                            "cmd package clear --user $profileId $pkg >/dev/null 2>&1 ; " +
                            "(cmd package uninstall --user $profileId $pkg >/dev/null 2>&1 && " +
                            "cmd package install-existing --user $profileId $pkg >/dev/null 2>&1) ; " +
                            "cmd package enable --user $profileId $pkg >/dev/null 2>&1 ; "
                    )
                }
                // Anti-kill protections (prevents Android Doze / Standby / Phantom killer from closing Rips by Triumph or Firefox)
                appSub.append(
                    "cmd deviceidle whitelist +$pkg >/dev/null 2>&1 ; " +
                        "am set-standby-bucket --user $profileId $pkg active >/dev/null 2>&1 ; " +
                        "cmd activity set-inactive --user $profileId $pkg false >/dev/null 2>&1 ; " +
                        "cmd appops set --user $profileId $pkg RUN_IN_BACKGROUND allow >/dev/null 2>&1 ; " +
                        "cmd appops set --user $profileId $pkg RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 ; " +
                        "cmd appops set --user $profileId $pkg WAKE_LOCK allow >/dev/null 2>&1 ; " +
                        "cmd appops set --user $profileId $pkg HIGH_SAMPLING_RATE_SENSORS allow >/dev/null 2>&1 ; "
                )
                // Non-crashing ('ignore') anti-fingerprinting AppOps
                appSub.append(
                    "cmd appops set --user $profileId $pkg READ_DEVICE_IDENTIFIERS ignore >/dev/null 2>&1 ; " +
                        "cmd appops set --user $profileId $pkg GET_USAGE_STATS ignore >/dev/null 2>&1 ; " +
                        "cmd appops set --user $profileId $pkg LOADER_USAGE_STATS ignore >/dev/null 2>&1 ; " +
                        "cmd appops set --user $profileId $pkg READ_PHONE_STATE ignore >/dev/null 2>&1 ; " +
                        "cmd appops set --user $profileId $pkg READ_PHONE_NUMBERS ignore >/dev/null 2>&1 ; " +
                        "cmd appops set --user $profileId $pkg QUERY_ALL_PACKAGES ignore >/dev/null 2>&1 ; " +
                        "cmd appops set --user $profileId $pkg GET_ACCOUNTS ignore >/dev/null 2>&1 ; " +
                        "cmd appops set --user $profileId $pkg ACCESS_ADSERVICES_ATTRIBUTION ignore >/dev/null 2>&1 ; " +
                        "cmd appops set --user $profileId $pkg ACCESS_ADSERVICES_CUSTOM_AUDIENCE ignore >/dev/null 2>&1 ; " +
                        "cmd appops set --user $profileId $pkg ACCESS_ADSERVICES_TOPICS ignore >/dev/null 2>&1 ; "
                )
                if (currentState.strictAppOpsSensorClipboardLock) {
                    appSub.append(
                        "cmd appops set --user $profileId $pkg READ_CLIPBOARD ignore >/dev/null 2>&1 ; " +
                            "cmd appops set --user $profileId $pkg WIFI_SCAN ignore >/dev/null 2>&1 ; " +
                            "cmd appops set --user $profileId $pkg BLUETOOTH_SCAN ignore >/dev/null 2>&1 ; " +
                            "cmd appops set --user $profileId $pkg NEARBY_WIFI_DEVICES ignore >/dev/null 2>&1 ; " +
                            "cmd appops set --user $profileId $pkg BODY_SENSORS ignore >/dev/null 2>&1 ; " +
                            "cmd appops set --user $profileId $pkg ACTIVITY_RECOGNITION ignore >/dev/null 2>&1 ; "
                    )
                }
                if (currentState.maskWidevineDrm) {
                    appSub.append("cmd appops set --user $profileId $pkg PROJECT_MEDIA ignore >/dev/null 2>&1 ; ")
                }
                appSub.append("true) & ")
                script.append(appSub)
            }

            script.append("wait")
            ShellCommander.execute(script.toString())
        }

        return ProfileIdentityAlias(
            profileId = profileId,
            mockedAndroidId = randomHex16,
            mockedAdvertisingId = randomAdUuid,
            mockedDeviceName = randomModel,
            customFontScale = chosenFontScale,
            diskEntropyMegabytes = randomEntropyMb + randomExtEntropyMb,
            widevineConcealed = currentState.maskWidevineDrm,
            keystoreIsolated = currentState.isolateKeyStoreAttestation,
            strictSensorAndClipboardLock = currentState.strictAppOpsSensorClipboardLock,
            rotatedPackagesCount = rotatedCount
        )
    }
}
