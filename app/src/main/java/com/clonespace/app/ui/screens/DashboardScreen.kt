package com.clonespace.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CopyAll
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clonespace.app.data.model.AppCloneItem
import com.clonespace.app.data.model.ShizukuState
import com.clonespace.app.data.model.UserProfile
import com.clonespace.app.data.privacy.IdentityShieldState
import com.clonespace.app.data.vpn.PersonalVpnState
import com.clonespace.app.ui.components.IdentityShieldCard
import com.clonespace.app.ui.components.ProfileCarousel
import com.clonespace.app.ui.components.ShizukuStatusBanner
import com.clonespace.app.ui.components.VpnBridgeCard
import com.clonespace.app.ui.components.WhatsAppStartupBanner

@Composable
fun DashboardScreen(
    shizukuState: ShizukuState,
    vpnState: PersonalVpnState,
    identityShieldState: IdentityShieldState,
    profiles: List<UserProfile>,
    apps: List<AppCloneItem>,
    selectedProfileFilter: Int?,
    onRequestPermission: () -> Unit,
    onRefresh: () -> Unit,
    onToggleVpnBridge: (Boolean) -> Unit,
    onRefreshVpnStatus: () -> Unit,
    onSyncVpnApp: (String) -> Unit,
    onToggleVpnDirectMode: (Boolean) -> Unit = {},
    onPurgeGhostIcons: () -> Unit = {},
    onResetSecondaryProfileAsNew: () -> Unit = {},
    onToggleIdentityShield: (Boolean) -> Unit,
    onActivateMaxIsolation: () -> Unit,
    onRotateAllIdentities: () -> Unit,
    onVerifyCrossProfile: () -> Unit,
    onRefreshIdentityProbe: () -> Unit,
    onToggleMaskWidevine: (Boolean) -> Unit,
    onToggleIsolateKeyStore: (Boolean) -> Unit,
    onToggleConcealAdb: (Boolean) -> Unit,
    onToggleHardRotateSsaid: (Boolean) -> Unit,
    onToggleDisplayAndDiskEntropy: (Boolean) -> Unit,
    onToggleStrictAppOps: (Boolean) -> Unit,
    onOpenOemGuide: () -> Unit,
    onOpenAboutDev: () -> Unit,
    onSelectProfileFilter: (Int?) -> Unit,
    onCreateProfileClick: () -> Unit,
    onNavigateToProfiles: () -> Unit,
    onNavigateToApps: () -> Unit,
    onNavigateToTerminal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val totalClonedAppsCount = apps.sumOf { item ->
        item.installedProfileIds.count { it != 0 }
    }
    val activeProfilesCount = profiles.count { it.isRunning }

    val currentUserId = com.clonespace.app.data.service.CrossProfileResetBridge.currentAndroidUserId()

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        val currentProfileObj = profiles.find { it.id == currentUserId }
        val showResetBanner = currentUserId == 0 ||
            (currentProfileObj?.isStandardSecondaryUser ?: (currentUserId !in 95..199 && currentUserId != 999))

        // Direct 1-Click Full Phone Renewal Banner (ONLY for Standard Secondary User — never Work Profile, Secure Folder, or Dual Messenger)
        if (showResetBanner) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.5.dp, Color(0xFF06B6D4).copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
                    color = Color(0xFF06B6D4).copy(alpha = 0.12f)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = if (currentUserId != 0) {
                                "Standard Secondary User (UID $currentUserId) • Nouveau Téléphone 1-Clic"
                            } else {
                                "Renouveler Standard Secondary User (1-Clic)"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Réservé uniquement au Standard Secondary User (ne s'installe ni n'agit jamais dans le Work Profile, le Dossier sécurisé ou la Double messagerie). Détruit l'ancien utilisateur secondaire et recrée un nouvel utilisateur vierge avec nouveau userkey ANDROID_ID / SSAID.",
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = onResetSecondaryProfileAsNew,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF06B6D4)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("top_reset_secondary_profile_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RestartAlt,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (currentUserId != 0) {
                                    "Renouveler CE Standard Secondary User (1-Clic)"
                                } else {
                                    "Renouveler Standard Secondary User (1-Clic)"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }

        // Startup WhatsApp Community Banner
        item {
            WhatsAppStartupBanner(
                onDismiss = {},
                onOpenAboutDev = onOpenAboutDev
            )
        }

        // Shizuku Connection Status Banner
        item {
            ShizukuStatusBanner(
                state = shizukuState,
                onRequestPermission = onRequestPermission,
                onRefresh = onRefresh,
                onOpenOemGuide = onOpenOemGuide
            )
        }

        // Personal Space (User 0) Cross-Profile VPN Bridge Card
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

        // Per-Profile Anti-Fingerprinting, KeyStore & MediaDrm/Widevine Shield Card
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

        // Stats Quick Cards
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MetricCard(
                    title = "Workspaces",
                    value = "${profiles.size}",
                    subtext = "$activeProfilesCount Active",
                    icon = Icons.Rounded.AccountTree,
                    iconTint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                    onClick = onNavigateToProfiles
                )

                MetricCard(
                    title = "Clones Active",
                    value = "$totalClonedAppsCount",
                    subtext = "${apps.size} Packages",
                    icon = Icons.Rounded.CopyAll,
                    iconTint = Color(0xFF06B6D4),
                    modifier = Modifier.weight(1f),
                    onClick = onNavigateToApps
                )
            }
        }

        // Horizontal Workspace Selector
        item {
            ProfileCarousel(
                profiles = profiles,
                selectedProfileId = selectedProfileFilter,
                onSelectProfile = onSelectProfileFilter,
                onCreateProfileClick = onCreateProfileClick
            )
        }

        // Quick Management Section with 1-Click Reset Standard Secondary User
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f), RoundedCornerShape(16.dp)),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Quick Management",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = onResetSecondaryProfileAsNew,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF06B6D4)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dashboard_reset_secondary_profile_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Réinitialiser Standard Secondary User à Neuf (1-Clic)",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onCreateProfileClick,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("New Profile", fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = onNavigateToTerminal,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Terminal,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Shell Stream", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // OEM Tips notice card
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onOpenOemGuide() }
                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(16.dp)),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.07f)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Security,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "OEM Troubleshooting & Compatibility",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "MIUI/HyperOS 'Install via USB' guidelines and ColorOS multi-user limits.",
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Developer Info Card
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onOpenAboutDev() }
                    .border(1.dp, Color(0xFF00F2FF).copy(alpha = 0.3f), RoundedCornerShape(16.dp)),
                color = Color(0xFF00F2FF).copy(alpha = 0.06f)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF00F2FF).copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("UD", fontWeight = FontWeight.Bold, color = Color(0xFF00F2FF), fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "UDMODZ Ecosystem",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Developed by UDhanika Dissanayaka • Tap for contacts & social channels",
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricCard(
    title: String,
    value: String,
    subtext: String,
    icon: ImageVector,
    iconTint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f), RoundedCornerShape(16.dp)),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = subtext,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 11.sp,
                color = iconTint
            )
        }
    }
}
