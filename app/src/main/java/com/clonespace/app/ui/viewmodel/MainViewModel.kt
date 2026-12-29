package com.clonespace.app.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.clonespace.app.data.model.AppCloneItem
import com.clonespace.app.data.model.CommandLog
import com.clonespace.app.data.model.ShizukuState
import com.clonespace.app.data.model.UserProfile
import com.clonespace.app.data.privacy.DeviceIdentityShieldManager
import com.clonespace.app.data.privacy.IdentityShieldState
import com.clonespace.app.data.repository.AppRepositoryImpl
import com.clonespace.app.data.repository.ProfileRepositoryImpl
import com.clonespace.app.data.shizuku.ShellCommander
import com.clonespace.app.data.shizuku.ShizukuManager
import com.clonespace.app.data.vpn.PersonalVpnBridgeManager
import com.clonespace.app.data.vpn.PersonalVpnState
import com.clonespace.app.domain.usecase.CloneAppUseCase
import com.clonespace.app.domain.usecase.CreateProfileUseCase
import com.clonespace.app.domain.usecase.GetInstalledAppsUseCase
import com.clonespace.app.domain.usecase.GetProfilesUseCase
import com.clonespace.app.domain.usecase.LaunchClonedAppUseCase
import com.clonespace.app.domain.usecase.ManageProfileStateUseCase
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel : ViewModel() {

    // Repositories
    private val profileRepository = ProfileRepositoryImpl()
    private val appRepository = AppRepositoryImpl()

    // Use cases
    private val getProfilesUseCase = GetProfilesUseCase(profileRepository)
    private val createProfileUseCase = CreateProfileUseCase(profileRepository)
    private val manageProfileStateUseCase = ManageProfileStateUseCase(profileRepository)
    private val getInstalledAppsUseCase = GetInstalledAppsUseCase(appRepository)
    private val cloneAppUseCase = CloneAppUseCase(appRepository)
    private val launchClonedAppUseCase = LaunchClonedAppUseCase(appRepository)

    // Shizuku state
    val shizukuState: StateFlow<ShizukuState> = ShizukuManager.state

    // Personal Space VPN Bridge state
    val vpnState: StateFlow<PersonalVpnState> = PersonalVpnBridgeManager.state

    // Per-Profile Anti-Fingerprinting / Widevine / KeyStore Shield state
    val identityShieldState: StateFlow<IdentityShieldState> = DeviceIdentityShieldManager.state

    // Live terminal command logs
    val terminalLogs: StateFlow<List<CommandLog>> = ShellCommander.logs

    // Profiles
    val profiles: StateFlow<List<UserProfile>> = getProfilesUseCase.profilesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // All Apps
    private val allApps: StateFlow<List<AppCloneItem>> = getInstalledAppsUseCase.appsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Filters and UI states
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _includeSystemApps = MutableStateFlow(false)
    val includeSystemApps: StateFlow<Boolean> = _includeSystemApps.asStateFlow()

    private val _selectedProfileFilter = MutableStateFlow<Int?>(null)
    val selectedProfileFilter: StateFlow<Int?> = _selectedProfileFilter.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    // Multi-selection state for batch cloning
    private val _isSelectionMode = MutableStateFlow(false)
    val isSelectionMode: StateFlow<Boolean> = _isSelectionMode.asStateFlow()

    private val _selectedPackages = MutableStateFlow<Set<String>>(emptySet())
    val selectedPackages: StateFlow<Set<String>> = _selectedPackages.asStateFlow()

    // Batch progress
    private val _isBatchCloning = MutableStateFlow(false)
    val isBatchCloning: StateFlow<Boolean> = _isBatchCloning.asStateFlow()

    private val _batchCurrent = MutableStateFlow(0)
    val batchCurrent: StateFlow<Int> = _batchCurrent.asStateFlow()

    private val _batchTotal = MutableStateFlow(0)
    val batchTotal: StateFlow<Int> = _batchTotal.asStateFlow()

    private val _currentBatchPackage = MutableStateFlow<String?>(null)
    val currentBatchPackage: StateFlow<String?> = _currentBatchPackage.asStateFlow()

    // Multi-clone (repackaging same app multiple times into one space) progress
    private val _isMultiCloning = MutableStateFlow(false)
    val isMultiCloning: StateFlow<Boolean> = _isMultiCloning.asStateFlow()

    private val _multiCloneCurrent = MutableStateFlow(0)
    val multiCloneCurrent: StateFlow<Int> = _multiCloneCurrent.asStateFlow()

    private val _multiCloneTotal = MutableStateFlow(0)
    val multiCloneTotal: StateFlow<Int> = _multiCloneTotal.asStateFlow()

    private val _multiCloneStatus = MutableStateFlow<String?>(null)
    val multiCloneStatus: StateFlow<String?> = _multiCloneStatus.asStateFlow()

    // Filtered apps combining query, system app filter, and profile filter
    val filteredApps: StateFlow<List<AppCloneItem>> = combine(
        allApps,
        _searchQuery,
        _selectedProfileFilter
    ) { apps, query, profileId ->
        apps.filter { item ->
            val matchesQuery = query.isBlank() ||
                    item.appLabel.contains(query, ignoreCase = true) ||
                    item.packageName.contains(query, ignoreCase = true)

            val matchesProfile = profileId == null || item.isInstalledIn(profileId)

            matchesQuery && matchesProfile
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setIncludeSystemApps(context: Context, include: Boolean) {
        _includeSystemApps.value = include
        refreshApps(context)
    }

    fun setSelectedProfileFilter(profileId: Int?) {
        _selectedProfileFilter.value = profileId
    }

    fun toggleSelectionMode() {
        val newMode = !_isSelectionMode.value
        _isSelectionMode.value = newMode
        if (!newMode) {
            _selectedPackages.value = emptySet()
        }
    }

    fun togglePackageSelection(packageName: String) {
        val set = _selectedPackages.value.toMutableSet()
        if (set.contains(packageName)) {
            set.remove(packageName)
        } else {
            set.add(packageName)
        }
        _selectedPackages.value = set
    }

    fun selectAllFilteredApps() {
        val allPkgs = filteredApps.value.map { it.packageName }.toSet()
        _selectedPackages.value = allPkgs
    }

    fun clearSelection() {
        _selectedPackages.value = emptySet()
        _isSelectionMode.value = false
    }

    fun dismissSnackbar() {
        _snackbarMessage.value = null
    }

    fun requestShizukuPermission() {
        ShizukuManager.requestPermission()
    }

    fun refreshShizuku(context: Context) {
        ShizukuManager.refresh(context)
        refreshProfilesAndApps(context)
    }

    fun refreshProfilesAndApps(context: Context) {
        viewModelScope.launch {
            _isLoading.value = true
            com.clonespace.app.data.service.CrossProfileResetBridge.startBridgeServerIfOwner(context.applicationContext)
            coroutineScope {
                val vpnDeferred = async { PersonalVpnBridgeManager.refreshVpnStatus(context) }
                val profilesResult = getProfilesUseCase()
                vpnDeferred.await()

                profilesResult.onSuccess { profs ->
                    if (vpnState.value.isBridgeEnabled) {
                        val standardOnly = profs.filter { it.isStandardSecondaryUser }
                        if (standardOnly.isNotEmpty()) {
                            PersonalVpnBridgeManager.enableVpnBridgeForProfiles(context, standardOnly)
                        }
                    }
                }.onFailure { err ->
                    if (!com.clonespace.app.data.service.CrossProfileResetBridge.isRunningInSecondaryProfile()) {
                        _snackbarMessage.value = "Impossible de lister les profils : ${err.message}"
                    }
                }
            }
            _isLoading.value = false
        }
    }

    fun verifyCrossProfileIdentity(context: Context) {
        viewModelScope.launch {
            DeviceIdentityShieldManager.verifyCrossProfileFingerprint(context, profiles.value)
                .onSuccess {
                    _snackbarMessage.value = "Comparaison User 0 vs Profil secondaire mise à jour."
                }
                .onFailure { err ->
                    _snackbarMessage.value = "Erreur vérification : ${err.message}"
                }
        }
    }

    fun refreshIdentityProbe(context: Context) {
        viewModelScope.launch {
            val state = DeviceIdentityShieldManager.inspectLocalIdentity(context)
            DeviceIdentityShieldManager.verifyCrossProfileFingerprint(context, profiles.value)
            _snackbarMessage.value =
                "Empreinte analysée • Widevine ${state.widevineSecurityLevel} (${state.user0WidevineIdPreview})"
        }
    }

    fun toggleIdentityShield(context: Context, enable: Boolean) {
        viewModelScope.launch {
            if (enable) {
                DeviceIdentityShieldManager.applyShieldToAllSecondaryProfiles(
                    context = context,
                    profiles = profiles.value,
                    hardResetApps = false
                )
                    .onSuccess { state ->
                        _snackbarMessage.value = state.statusMessage
                    }
                    .onFailure { err ->
                        _snackbarMessage.value = "Erreur Bouclier Identité : ${err.message}"
                    }
            } else {
                DeviceIdentityShieldManager.disableShield(profiles.value)
                    .onSuccess { state ->
                        _snackbarMessage.value = state.statusMessage
                    }
                    .onFailure { err ->
                        _snackbarMessage.value = "Erreur désactivation Bouclier : ${err.message}"
                    }
            }
        }
    }

    fun rotateAllProfileIdentities(context: Context) {
        viewModelScope.launch {
            DeviceIdentityShieldManager.applyShieldToAllSecondaryProfiles(
                context = context,
                profiles = profiles.value,
                hardResetApps = true
            )
                .onSuccess { state ->
                    _snackbarMessage.value = state.statusMessage
                }
                .onFailure { err ->
                    _snackbarMessage.value = "Erreur régénération : ${err.message}"
                }
        }
    }

    fun rotateSingleProfileIdentity(context: Context, profileId: Int) {
        viewModelScope.launch {
            DeviceIdentityShieldManager.rotateSingleProfileIdentity(context, profileId)
                .onSuccess { alias ->
                    DeviceIdentityShieldManager.verifyCrossProfileFingerprint(context, profiles.value, profileId)
                    _snackbarMessage.value =
                        "Identité UID $profileId régénérée (ANDROID_ID: ${alias.mockedAndroidId})"
                }
                .onFailure { err ->
                    _snackbarMessage.value = "Erreur régénération UID $profileId : ${err.message}"
                }
        }
    }

    fun activateMaxIsolation(context: Context) {
        viewModelScope.launch {
            DeviceIdentityShieldManager.activateMaxIsolationFortress(
                context = context,
                profiles = profiles.value,
                hardResetApps = false
            )
                .onSuccess { state ->
                    _snackbarMessage.value = state.statusMessage
                }
                .onFailure { err ->
                    _snackbarMessage.value = "Erreur Isolation Maximum : ${err.message}"
                }
        }
    }

    fun setMaskWidevineDrm(enabled: Boolean) {
        DeviceIdentityShieldManager.setMaskWidevineDrm(enabled)
    }

    fun setIsolateKeyStoreAttestation(enabled: Boolean) {
        DeviceIdentityShieldManager.setIsolateKeyStoreAttestation(enabled)
    }

    fun setConcealAdbAndDevMode(enabled: Boolean) {
        DeviceIdentityShieldManager.setConcealAdbAndDevMode(enabled)
    }

    fun setHardRotateAppSsaidOnApply(enabled: Boolean) {
        DeviceIdentityShieldManager.setHardRotateAppSsaidOnApply(enabled)
    }

    fun setSpoofDisplayAndDiskEntropy(enabled: Boolean) {
        DeviceIdentityShieldManager.setSpoofDisplayAndDiskEntropy(enabled)
    }

    fun setStrictAppOpsSensorClipboardLock(enabled: Boolean) {
        DeviceIdentityShieldManager.setStrictAppOpsSensorClipboardLock(enabled)
    }

    fun refreshVpnStatus(context: Context) {
        viewModelScope.launch {
            val state = PersonalVpnBridgeManager.refreshVpnStatus(context)
            _snackbarMessage.value = if (state.isPersonalVpnActive) {
                if (state.useDirectModeWithoutTunnel) {
                    "VPN Personnel détecté (${state.vpnInterfaceName}) • Mode Direct Sans Tunnel"
                } else {
                    "VPN Espace Personnel détecté sur ${state.vpnInterfaceName}"
                }
            } else {
                "Aucun VPN actif détecté sur User 0"
            }
        }
    }

    fun setVpnDirectMode(context: Context, directMode: Boolean) {
        viewModelScope.launch {
            PersonalVpnBridgeManager.setUseDirectModeWithoutTunnel(directMode)
            if (vpnState.value.isBridgeEnabled) {
                PersonalVpnBridgeManager.enableVpnBridgeForProfiles(context, profiles.value)
            }
            val state = PersonalVpnBridgeManager.refreshVpnStatus(context)
            _snackbarMessage.value = if (directMode) {
                "Mode Direct Sans Tunnel activé (${state.vpnInterfaceName} natif, proxy 127.0.0.1 arrêté)"
            } else {
                "Mode Tunnel Proxy activé (127.0.0.1:${state.relayPort})"
            }
        }
    }

    fun toggleVpnBridge(context: Context, enable: Boolean) {
        viewModelScope.launch {
            if (enable) {
                PersonalVpnBridgeManager.enableVpnBridgeForProfiles(context, profiles.value)
                    .onSuccess { state ->
                        _snackbarMessage.value = state.statusDetail
                    }
                    .onFailure { err ->
                        _snackbarMessage.value = "Erreur Pont VPN : ${err.message}"
                    }
            } else {
                PersonalVpnBridgeManager.disableVpnBridge(context, profiles.value)
                    .onSuccess {
                        _snackbarMessage.value = "Couverture VPN inter-profils désactivée."
                    }
                    .onFailure { err ->
                        _snackbarMessage.value = "Erreur désactivation VPN : ${err.message}"
                    }
            }
        }
    }

    fun purgeGhostLauncherIcons(context: Context) {
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val activeIds = profiles.value.map { it.id }.toSet()
                val count = ProfileRepositoryImpl.purgeGhostLauncherIcons(context, activeIds)
                _snackbarMessage.value =
                    "Nettoyage terminé : icônes fantômes purgées et écran d'accueil rafraîchi ($count élément(s) nettoyé(s))."
            } catch (err: Throwable) {
                _snackbarMessage.value = "Erreur nettoyage icônes : ${err.message}"
            }
            _isLoading.value = false
        }
    }

    fun syncVpnAppToProfiles(vpnPackage: String) {
        viewModelScope.launch {
            PersonalVpnBridgeManager.syncVpnAppToProfiles(vpnPackage, profiles.value)
                .onSuccess { count ->
                    _snackbarMessage.value = "App VPN ($vpnPackage) propagée en Always-On sur $count profil(s)."
                }
                .onFailure { err ->
                    _snackbarMessage.value = "Erreur synchronisation VPN : ${err.message}"
                }
        }
    }

    fun refreshApps(context: Context) {
        viewModelScope.launch {
            _isLoading.value = true
            getInstalledAppsUseCase(context, profiles.value, _includeSystemApps.value)
            _isLoading.value = false
        }
    }

    fun refreshAppsIfNeeded(context: Context) {
        if (allApps.value.isEmpty()) {
            refreshApps(context)
        }
    }

    fun createWorkspace(context: Context, name: String, isManaged: Boolean = false) {
        viewModelScope.launch {
            _isLoading.value = true
            val startMs = System.currentTimeMillis()
            _snackbarMessage.value = "Création du Standard Secondary User et blocage des apps inutiles..."
            createProfileUseCase(name, false)
                .onSuccess { newProfile ->
                    val standardOnly = listOf(newProfile)
                    val knownThirdParty = ProfileRepositoryImpl.lastInstalledStarterThirdPartyPackages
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
                    val secs = String.format(java.util.Locale.US, "%.1f", (System.currentTimeMillis() - startMs) / 1000.0)
                    _snackbarMessage.value =
                        "Standard Secondary User « ${newProfile.name} » créé en ${secs}s (UID ${newProfile.id}) • Apps inutiles retirées."
                }
                .onFailure {
                    _snackbarMessage.value = "Erreur création : ${it.message}"
                }
            _isLoading.value = false
        }
    }

    fun startProfile(userId: Int) {
        viewModelScope.launch {
            manageProfileStateUseCase.start(userId)
                .onSuccess {
                    _snackbarMessage.value = "Workspace (UID $userId) started."
                }
                .onFailure {
                    _snackbarMessage.value = "Error starting profile: ${it.message}"
                }
        }
    }

    fun stopProfile(userId: Int) {
        viewModelScope.launch {
            manageProfileStateUseCase.stop(userId)
                .onSuccess {
                    _snackbarMessage.value = "Workspace (UID $userId) stopped."
                }
                .onFailure {
                    _snackbarMessage.value = "Error stopping profile: ${it.message}"
                }
        }
    }

    fun deleteProfile(context: Context, userId: Int) {
        viewModelScope.launch {
            _isLoading.value = true
            manageProfileStateUseCase.delete(userId)
                .onSuccess {
                    val activeIds = profiles.value.map { it.id }.filter { it != userId }.toSet()
                    ProfileRepositoryImpl.purgeGhostLauncherIcons(context, activeIds)
                    _snackbarMessage.value =
                        "Profil (UID $userId) supprimé et icônes nettoyées."
                    if (_selectedProfileFilter.value == userId) {
                        _selectedProfileFilter.value = null
                    }
                }
                .onFailure {
                    _snackbarMessage.value = "Erreur suppression : ${it.message}"
                }
            _isLoading.value = false
        }
    }

    fun expressResetProfile(context: Context, userId: Int? = null) {
        viewModelScope.launch {
            _isLoading.value = true
            _snackbarMessage.value = "Reset Express en cours (SSAID, données apps, GSF/GMS & identité)..."

            if (com.clonespace.app.data.service.CrossProfileResetBridge.isRunningInSecondaryProfile()) {
                com.clonespace.app.data.service.CrossProfileResetBridge.triggerExpressResetFromAnyProfile(context, userId)
                    .onSuccess { msg ->
                        _snackbarMessage.value = msg
                    }
                    .onFailure { err ->
                        _snackbarMessage.value = "Erreur Reset Express : ${err.message}"
                    }
                _isLoading.value = false
                return@launch
            }

            val standardSecondaries = profiles.value.filter { it.isStandardSecondaryUser }
            val targetUid = if (userId != null && userId != 0) {
                val target = profiles.value.find { it.id == userId }
                if (target == null || !target.isStandardSecondaryUser) {
                    val label = target?.type?.displayName ?: "profil non autorisé"
                    _snackbarMessage.value =
                        "Sécurité : Le Reset Express est réservé uniquement au Standard Secondary User (bloqué sur $label)."
                    _isLoading.value = false
                    return@launch
                }
                target.id
            } else {
                standardSecondaries.firstOrNull()?.id
            }

            if (targetUid == null) {
                _snackbarMessage.value = "Aucun Standard Secondary User existant. Créez-en un d'abord."
                _isLoading.value = false
                return@launch
            }

            manageProfileStateUseCase.expressReset(targetUid, context)
                .onSuccess { res ->
                    val secs = String.format(java.util.Locale.US, "%.1f", res.durationMs / 1000.0)
                    _snackbarMessage.value =
                        "Reset Express terminé en ${secs}s • UID ${res.profile.id} (${res.alias.rotatedPackagesCount} app(s) régénérée(s), ANDROID_ID ${res.alias.mockedAndroidId.take(8)}…)"
                }
                .onFailure { err ->
                    _snackbarMessage.value = "Erreur Reset Express : ${err.message}"
                }

            _isLoading.value = false
        }
    }

    fun resetProfileAsNew(context: Context, userId: Int? = null) {
        viewModelScope.launch {
            _isLoading.value = true
            val startMs = System.currentTimeMillis()
            _snackbarMessage.value = "Renouvellement rapide en Nouveau Téléphone en cours..."

            if (com.clonespace.app.data.service.CrossProfileResetBridge.isRunningInSecondaryProfile()) {
                com.clonespace.app.data.service.CrossProfileResetBridge.triggerResetFromAnyProfile(context, userId)
                    .onSuccess { msg ->
                        _snackbarMessage.value = msg
                    }
                    .onFailure { err ->
                        _snackbarMessage.value = "Erreur renouvellement : ${err.message}"
                    }
                _isLoading.value = false
                return@launch
            }

            val standardSecondaries = profiles.value.filter { it.isStandardSecondaryUser }
            val targetUid = if (userId != null && userId != 0) {
                val target = profiles.value.find { it.id == userId }
                if (target == null || !target.isStandardSecondaryUser) {
                    val label = target?.type?.displayName ?: "profil non autorisé"
                    _snackbarMessage.value =
                        "Sécurité : Le reset profil est réservé uniquement au Standard Secondary User (bloqué sur $label)."
                    _isLoading.value = false
                    return@launch
                }
                target.id
            } else {
                standardSecondaries.firstOrNull()?.id
            }

            val result = if (targetUid != null) {
                manageProfileStateUseCase.resetAsNew(targetUid, context)
            } else {
                // No Standard Secondary User exists yet — create a fresh Standard Secondary User directly
                val randomSuffix = java.util.UUID.randomUUID().toString().take(4).uppercase()
                createProfileUseCase("NewPhone-$randomSuffix", false)
            }

            result.onSuccess { newProfile ->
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
                if (_selectedProfileFilter.value != null && _selectedProfileFilter.value != 0) {
                    _selectedProfileFilter.value = newProfile.id
                }
                val secs = String.format(java.util.Locale.US, "%.1f", (System.currentTimeMillis() - startMs) / 1000.0)
                val alias = DeviceIdentityShieldManager.state.value.shieldedProfiles[newProfile.id]
                _snackbarMessage.value =
                    "Nouveau Téléphone '${newProfile.name}' prêt en ${secs}s (UID ${newProfile.id}, SSAID ${alias?.mockedAndroidId?.take(8) ?: "neuf"}…, Stockage & KeyStore vierges) !"
                // Refresh app list in background only if user already loaded the Cloner tab
                if (allApps.value.isNotEmpty()) {
                    viewModelScope.launch {
                        getInstalledAppsUseCase(context, profiles.value, _includeSystemApps.value)
                    }
                }
            }.onFailure { err ->
                _snackbarMessage.value = "Erreur renouvellement du profil : ${err.message}"
            }

            _isLoading.value = false
        }
    }

    private fun formatTargetProfileLabel(targetUserId: Int): String {
        val profile = profiles.value.find { it.id == targetUserId }
        return if (profile != null) {
            "${profile.displayLabel} (UID ${profile.id})"
        } else {
            "UID $targetUserId"
        }
    }

    fun cloneApp(targetUserId: Int, packageName: String, context: Context? = null) {
        viewModelScope.launch {
            val targetProfile = profiles.value.find { it.id == targetUserId }
            val isDual = targetProfile?.isDualMessenger == true
            val targetLabel = formatTargetProfileLabel(targetUserId)
            cloneAppUseCase.cloneSingle(
                targetUserId = targetUserId,
                packageName = packageName,
                isDualMessenger = isDual,
                context = context
            )
                .onSuccess {
                    _snackbarMessage.value = if (isDual) {
                        "Clonée vers $targetLabel avec autorisations (localisation & notifications) activées : $packageName"
                    } else {
                        "Application clonée vers $targetLabel : $packageName"
                    }
                }
                .onFailure {
                    _snackbarMessage.value = "Échec du clonage vers $targetLabel : ${it.message}"
                }
        }
    }

    fun startBatchClone(targetUserId: Int, context: Context? = null, onComplete: () -> Unit) {
        val packagesToClone = _selectedPackages.value.toList()
        if (packagesToClone.isEmpty()) return
        val targetProfile = profiles.value.find { it.id == targetUserId }
        val isDual = targetProfile?.isDualMessenger == true
        val targetLabel = formatTargetProfileLabel(targetUserId)

        viewModelScope.launch {
            _isBatchCloning.value = true
            _batchTotal.value = packagesToClone.size
            _batchCurrent.value = 0

            cloneAppUseCase.cloneBatch(
                targetUserId = targetUserId,
                packageNames = packagesToClone,
                isDualMessenger = isDual,
                context = context
            ) { current, total, pkg ->
                _batchCurrent.value = current
                _batchTotal.value = total
                _currentBatchPackage.value = pkg
            }.onSuccess { successCount ->
                _snackbarMessage.value = if (isDual) {
                    "$successCount / ${packagesToClone.size} app(s) clonée(s) vers $targetLabel (autorisations activées)"
                } else {
                    "$successCount / ${packagesToClone.size} app(s) clonée(s) vers $targetLabel"
                }
                clearSelection()
            }.onFailure {
                _snackbarMessage.value = "Échec du clonage par lot : ${it.message}"
            }

            _isBatchCloning.value = false
            onComplete()
        }
    }

    fun grantAppPermissions(context: Context, targetUserId: Int, packageName: String) {
        viewModelScope.launch {
            val targetProfile = profiles.value.find { it.id == targetUserId }
            val isDual = targetProfile?.isDualMessenger == true
            val targetLabel = formatTargetProfileLabel(targetUserId)
            val appLabel = allApps.value.find { it.packageName == packageName }?.appLabel ?: packageName

            cloneAppUseCase.grantPermissions(
                targetUserId = targetUserId,
                packageName = packageName,
                isDualMessenger = isDual,
                context = context
            )
                .onSuccess { grantedCount ->
                    _snackbarMessage.value = if (isDual) {
                        "Autorisations réparées pour $appLabel dans $targetLabel (localisation, notifications & services Google activés • $grantedCount permission(s))."
                    } else {
                        "Autorisations accordées pour $appLabel dans $targetLabel ($grantedCount permission(s))."
                    }
                }
                .onFailure { err ->
                    _snackbarMessage.value = "Erreur autorisations ($targetLabel) : ${err.message}"
                }
        }
    }

    fun startMultiClone(
        context: Context,
        targetUserId: Int,
        sourcePackageName: String,
        sourceAppLabel: String,
        count: Int,
        onComplete: () -> Unit
    ) {
        val targetProfile = profiles.value.find { it.id == targetUserId }
        val isDual = targetProfile?.isDualMessenger == true
        val targetLabel = formatTargetProfileLabel(targetUserId)

        viewModelScope.launch {
            _isMultiCloning.value = true
            _multiCloneTotal.value = count
            _multiCloneCurrent.value = 0
            _multiCloneStatus.value = "Préparation du multi-clonage de $sourceAppLabel..."

            cloneAppUseCase.multiClone(
                context = context,
                targetUserId = targetUserId,
                sourcePackageName = sourcePackageName,
                sourceAppLabel = sourceAppLabel,
                count = count,
                isDualMessenger = isDual
            ) { current, total, status ->
                _multiCloneCurrent.value = current
                _multiCloneTotal.value = total
                _multiCloneStatus.value = status
            }.onSuccess { createdPkgs ->
                _snackbarMessage.value =
                    "${createdPkgs.size} copie(s) de $sourceAppLabel créée(s) dans $targetLabel (${createdPkgs.joinToString(", ")}) !"
                getInstalledAppsUseCase(context, profiles.value, _includeSystemApps.value)
            }.onFailure { err ->
                _snackbarMessage.value = "Échec Multi-Clone : ${err.message}"
            }

            _isMultiCloning.value = false
            _multiCloneStatus.value = null
            onComplete()
        }
    }

    fun removeClone(targetUserId: Int, packageName: String) {
        viewModelScope.launch {
            val targetLabel = formatTargetProfileLabel(targetUserId)
            cloneAppUseCase.removeClone(targetUserId, packageName)
                .onSuccess {
                    _snackbarMessage.value = "Retirée de $targetLabel : $packageName"
                }
                .onFailure {
                    _snackbarMessage.value = "Échec de la suppression : ${it.message}"
                }
        }
    }

    fun launchApp(targetUserId: Int, packageName: String, context: Context? = null) {
        viewModelScope.launch {
            val targetLabel = formatTargetProfileLabel(targetUserId)
            val appLabel = allApps.value.find { it.packageName == packageName }?.appLabel
            if (context != null && targetUserId != 0) {
                try {
                    com.clonespace.app.CloneLaunchActivity.launchWithRecentsTaskCard(
                        context = context,
                        targetUserId = targetUserId,
                        packageName = packageName,
                        appLabel = appLabel
                    )
                    _snackbarMessage.value = "Lancement dans $targetLabel : ${appLabel ?: packageName}"
                    return@launch
                } catch (_: Throwable) {
                    // Fallback to direct shell launch
                }
            }
            launchClonedAppUseCase(targetUserId, packageName)
                .onSuccess {
                    _snackbarMessage.value = "Lancement dans $targetLabel : ${appLabel ?: packageName}"
                }
                .onFailure {
                    _snackbarMessage.value = "Erreur de lancement : ${it.message}"
                }
        }
    }

    fun pinShortcut(context: Context, targetUserId: Int, packageName: String, appLabel: String) {
        cloneAppUseCase.pinShortcut(context, targetUserId, packageName, appLabel)
            .onSuccess {
                _snackbarMessage.value = "Shortcut added to home screen."
            }
            .onFailure {
                _snackbarMessage.value = "Shortcut error: ${it.message}"
            }
    }

    fun clearTerminalLogs() {
        ShellCommander.clearLogs()
    }
}
