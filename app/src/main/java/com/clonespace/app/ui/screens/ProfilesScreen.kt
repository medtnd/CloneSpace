package com.clonespace.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clonespace.app.data.model.UserProfile
import com.clonespace.app.data.privacy.IdentityShieldState
import com.clonespace.app.data.vpn.PersonalVpnState
import com.clonespace.app.ui.components.IdentityShieldCard
import com.clonespace.app.ui.components.ProfileCard
import com.clonespace.app.ui.components.VpnBridgeCard

@Composable
fun ProfilesScreen(
    profiles: List<UserProfile>,
    vpnState: PersonalVpnState,
    identityShieldState: IdentityShieldState,
    onToggleVpnBridge: (Boolean) -> Unit,
    onRefreshVpnStatus: () -> Unit,
    onSyncVpnApp: (String) -> Unit,
    onToggleVpnDirectMode: (Boolean) -> Unit = {},
    onPurgeGhostIcons: () -> Unit = {},
    onToggleIdentityShield: (Boolean) -> Unit,
    onActivateMaxIsolation: () -> Unit,
    onRotateAllIdentities: () -> Unit,
    onRotateSingleProfileIdentity: (Int) -> Unit,
    onVerifyCrossProfile: () -> Unit,
    onRefreshIdentityProbe: () -> Unit,
    onToggleMaskWidevine: (Boolean) -> Unit,
    onToggleIsolateKeyStore: (Boolean) -> Unit,
    onToggleConcealAdb: (Boolean) -> Unit,
    onToggleHardRotateSsaid: (Boolean) -> Unit,
    onToggleDisplayAndDiskEntropy: (Boolean) -> Unit,
    onToggleStrictAppOps: (Boolean) -> Unit,
    onStartProfile: (Int) -> Unit,
    onStopProfile: (Int) -> Unit,
    onDeleteProfile: (Int) -> Unit,
    onResetProfileAsNew: (Int) -> Unit = {},
    onViewProfileApps: (Int) -> Unit,
    onCreateProfileClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Column {
                    Text(
                        text = "Android Workspaces",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Profiles run in isolated Android UID spaces. User 0 represents your primary OS container.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Cross-Profile VPN Bridge Card
            item {
                VpnBridgeCard(
                    vpnState = vpnState,
                    onToggleBridge = onToggleVpnBridge,
                    onRefreshVpn = onRefreshVpnStatus,
                    onSyncVpnApp = onSyncVpnApp,
                    onToggleDirectMode = onToggleVpnDirectMode,
                    onPurgeGhostIcons = onPurgeGhostIcons
                )
            }

            // Anti-Fingerprinting / Widevine / KeyStore Shield Card
            item {
                IdentityShieldCard(
                    shieldState = identityShieldState,
                    onToggleShield = onToggleIdentityShield,
                    onActivateMaxIsolation = onActivateMaxIsolation,
                    onRotateAllProfiles = onRotateAllIdentities,
                    onVerifyCrossProfile = onVerifyCrossProfile,
                    onRefreshProbe = onRefreshIdentityProbe,
                    onToggleMaskWidevine = onToggleMaskWidevine,
                    onToggleIsolateKeyStore = onToggleIsolateKeyStore,
                    onToggleConcealAdb = onToggleConcealAdb,
                    onToggleHardRotateSsaid = onToggleHardRotateSsaid,
                    onToggleDisplayAndDiskEntropy = onToggleDisplayAndDiskEntropy,
                    onToggleStrictAppOps = onToggleStrictAppOps
                )
            }

            // Safety guard notice
            item {
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(
                            text = "Safety guard: Primary User (UID 0) is protected against stop or removal commands.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            items(profiles, key = { it.id }) { profile ->
                val isVpnCovered = (profile.id == 0 && vpnState.isPersonalVpnActive) ||
                    vpnState.nativeKernelCoveredProfileIds.contains(profile.id) ||
                    (vpnState.isBridgeEnabled && vpnState.coveredProfileIds.contains(profile.id))
                val identityAlias = identityShieldState.shieldedProfiles[profile.id]
                ProfileCard(
                    profile = profile,
                    isVpnCovered = isVpnCovered,
                    identityAlias = identityAlias,
                    onRotateIdentity = if (profile.isStandardSecondaryUser) onRotateSingleProfileIdentity else null,
                    onResetAsNew = if (profile.isStandardSecondaryUser) onResetProfileAsNew else null,
                    onStart = onStartProfile,
                    onStop = onStopProfile,
                    onDelete = onDeleteProfile,
                    onViewApps = onViewProfileApps
                )
            }
        }

        FloatingActionButton(
            onClick = onCreateProfileClick,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            containerColor = MaterialTheme.colorScheme.primary
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "Create Workspace",
                tint = MaterialTheme.colorScheme.onPrimary
            )
        }
    }
}
