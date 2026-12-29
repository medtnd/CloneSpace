package com.clonespace.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CopyAll
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.clonespace.app.data.model.AppCloneItem
import com.clonespace.app.data.service.CrossProfileResetBridge
import com.clonespace.app.ui.components.BatchCloneDialog
import com.clonespace.app.ui.components.CreateProfileDialog
import com.clonespace.app.ui.components.MultiCloneDialog
import com.clonespace.app.ui.viewmodel.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScaffold(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isInSecondaryProfile = remember { CrossProfileResetBridge.isRunningInSecondaryProfile() }
    var selectedTab by remember { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }
    var showCreateProfileDialog by remember { mutableStateOf(false) }
    var showBatchCloneDialog by remember { mutableStateOf(false) }
    var multiCloneTargetApp by remember { mutableStateOf<AppCloneItem?>(null) }

    val shizukuState by viewModel.shizukuState.collectAsState()
    val profiles by viewModel.profiles.collectAsState()
    val apps by viewModel.filteredApps.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val includeSystemApps by viewModel.includeSystemApps.collectAsState()
    val selectedProfileFilter by viewModel.selectedProfileFilter.collectAsState()
    val isSelectionMode by viewModel.isSelectionMode.collectAsState()
    val selectedPackages by viewModel.selectedPackages.collectAsState()
    val isBatchCloning by viewModel.isBatchCloning.collectAsState()
    val batchCurrent by viewModel.batchCurrent.collectAsState()
    val batchTotal by viewModel.batchTotal.collectAsState()
    val currentBatchPackage by viewModel.currentBatchPackage.collectAsState()
    val isMultiCloning by viewModel.isMultiCloning.collectAsState()
    val multiCloneCurrent by viewModel.multiCloneCurrent.collectAsState()
    val multiCloneTotal by viewModel.multiCloneTotal.collectAsState()
    val multiCloneStatus by viewModel.multiCloneStatus.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val snackbarMessage by viewModel.snackbarMessage.collectAsState()

    // Allow cloning to Standard Secondary User(s) and any existing Double Messagerie / OEM Clone space
    val allowedProfiles = remember(profiles) {
        profiles.filter { it.isOwner || it.isCloneTarget }
    }
    val cloneTargetProfiles = remember(profiles) {
        profiles.filter { it.isCloneTarget }
    }

    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.dismissSnackbar()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshProfilesAndApps(context)
    }

    // Load User 0 apps when opening the Cloner tab
    LaunchedEffect(selectedTab) {
        if (selectedTab == 1 && !isInSecondaryProfile) {
            viewModel.refreshAppsIfNeeded(context)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (selectedTab == 1) "Cloner une app" else "CloneSpace",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (selectedTab == 1) {
                                viewModel.refreshApps(context)
                            } else {
                                viewModel.refreshShizuku(context)
                            }
                        },
                        modifier = Modifier.testTag("topbar_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Actualiser",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            if (!isInSecondaryProfile) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                ) {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.AccountCircle,
                                contentDescription = "Profil"
                            )
                        },
                        label = { Text("Profil") },
                        modifier = Modifier.testTag("nav_tab_profile")
                    )

                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.CopyAll,
                                contentDescription = "Cloner"
                            )
                        },
                        label = { Text("Cloner") },
                        modifier = Modifier.testTag("nav_tab_cloner")
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> DashboardScreen(
                    shizukuState = shizukuState,
                    profiles = profiles,
                    isLoading = isLoading,
                    onRequestPermission = { viewModel.requestShizukuPermission() },
                    onRefresh = { viewModel.refreshShizuku(context) },
                    onCreateProfileClick = { showCreateProfileDialog = true },
                    onResetProfileAsNew = { uid -> viewModel.resetProfileAsNew(context, uid) },
                    onExpressResetProfile = { uid -> viewModel.expressResetProfile(context, uid) },
                    onStartProfile = { uid -> viewModel.startProfile(uid) },
                    onStopProfile = { uid -> viewModel.stopProfile(uid) },
                    onDeleteProfile = { uid -> viewModel.deleteProfile(context, uid) },
                    onOpenClonerClick = {
                        viewModel.setSelectedProfileFilter(null)
                        selectedTab = 1
                    }
                )

                1 -> {
                    BackHandler { selectedTab = 0 }
                    AppListScreen(
                        apps = apps,
                        profiles = allowedProfiles,
                        searchQuery = searchQuery,
                        includeSystemApps = includeSystemApps,
                        selectedProfileFilter = selectedProfileFilter,
                        isSelectionMode = isSelectionMode,
                        selectedPackages = selectedPackages,
                        isLoading = isLoading,
                        onSearchQueryChange = { viewModel.setSearchQuery(it) },
                        onToggleSystemApps = { viewModel.setIncludeSystemApps(context, it) },
                        onSelectProfileFilter = { viewModel.setSelectedProfileFilter(it) },
                        onToggleSelectionMode = { viewModel.toggleSelectionMode() },
                        onTogglePackageSelection = { viewModel.togglePackageSelection(it) },
                        onSelectAllFiltered = { viewModel.selectAllFilteredApps() },
                        onClearSelection = { viewModel.clearSelection() },
                        onStartBatchCloneDialog = { showBatchCloneDialog = true },
                        onCloneToProfile = { targetUid, pkg -> viewModel.cloneApp(targetUid, pkg, context) },
                        onLaunchApp = { targetUid, pkg -> viewModel.launchApp(targetUid, pkg, context) },
                        onRemoveClone = { targetUid, pkg -> viewModel.removeClone(targetUid, pkg) },
                        onPinShortcut = { targetUid, pkg, label ->
                            viewModel.pinShortcut(context, targetUid, pkg, label)
                        },
                        onGrantPermissions = { targetUid, pkg ->
                            viewModel.grantAppPermissions(context, targetUid, pkg)
                        },
                        onMultiCloneClick = { app ->
                            multiCloneTargetApp = app
                        },
                        onRefreshApps = { viewModel.refreshApps(context) },
                        onCreateProfileClick = { showCreateProfileDialog = true }
                    )
                }
            }
        }
    }

    if (showCreateProfileDialog) {
        CreateProfileDialog(
            onDismiss = { showCreateProfileDialog = false },
            onCreate = { name, _ ->
                showCreateProfileDialog = false
                viewModel.createWorkspace(context, name, isManaged = false)
            }
        )
    }

    if (showBatchCloneDialog) {
        BatchCloneDialog(
            selectedPackages = selectedPackages.toList(),
            profiles = cloneTargetProfiles,
            isProcessing = isBatchCloning,
            progressCurrent = batchCurrent,
            progressTotal = batchTotal,
            currentCloningPackage = currentBatchPackage,
            onDismiss = { showBatchCloneDialog = false },
            onStartBatchClone = { targetUid ->
                viewModel.startBatchClone(targetUid, context) {
                    showBatchCloneDialog = false
                }
            }
        )
    }

    val pendingMultiClone = multiCloneTargetApp
    if (pendingMultiClone != null) {
        MultiCloneDialog(
            app = pendingMultiClone,
            profiles = cloneTargetProfiles,
            isProcessing = isMultiCloning,
            progressCurrent = multiCloneCurrent,
            progressTotal = multiCloneTotal,
            statusText = multiCloneStatus,
            onDismiss = { multiCloneTargetApp = null },
            onStartMultiClone = { targetUid, count ->
                viewModel.startMultiClone(
                    context = context,
                    targetUserId = targetUid,
                    sourcePackageName = pendingMultiClone.packageName,
                    sourceAppLabel = pendingMultiClone.appLabel,
                    count = count
                ) {
                    multiCloneTargetApp = null
                }
            }
        )
    }
}
