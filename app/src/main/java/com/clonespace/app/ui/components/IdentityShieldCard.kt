package com.clonespace.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clonespace.app.data.privacy.IdentityShieldState
import com.clonespace.app.data.privacy.IsolationStatus
import com.clonespace.app.ui.theme.SuccessGreen
import com.clonespace.app.ui.theme.WarningAmber

@Composable
fun IdentityShieldCard(
    shieldState: IdentityShieldState,
    onToggleShield: (Boolean) -> Unit,
    onActivateMaxIsolation: () -> Unit,
    onRotateAllProfiles: () -> Unit,
    onVerifyCrossProfile: () -> Unit,
    onRefreshProbe: () -> Unit,
    onToggleMaskWidevine: (Boolean) -> Unit,
    onToggleIsolateKeyStore: (Boolean) -> Unit,
    onToggleConcealAdb: (Boolean) -> Unit,
    onToggleHardRotateSsaid: (Boolean) -> Unit,
    onToggleDisplayAndDiskEntropy: (Boolean) -> Unit,
    onToggleStrictAppOps: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var showComparator by rememberSaveable { mutableStateOf(true) }

    val accentColor = if (shieldState.isShieldEnabled) {
        SuccessGreen
    } else {
        Color(0xFF8B5CF6)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .testTag("identity_shield_card"),
        color = accentColor.copy(alpha = 0.08f)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(accentColor.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (shieldState.isShieldEnabled) {
                                Icons.Rounded.VerifiedUser
                            } else {
                                Icons.Rounded.Fingerprint
                            },
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Isolation Maximum (Mode Forteresse)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${shieldState.executionMode} • ${shieldState.isolationScore}",
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                IconButton(
                    onClick = onRefreshProbe,
                    modifier = Modifier.testTag("refresh_identity_probe_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Analyser l'empreinte",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Switch(
                    checked = shieldState.isShieldEnabled,
                    onCheckedChange = onToggleShield,
                    modifier = Modifier.testTag("toggle_identity_shield_switch")
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = shieldState.statusMessage,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Primary 1-Click Maximum Isolation Fortress Button
            Button(
                onClick = onActivateMaxIsolation,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF10B981)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("activate_max_isolation_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Activer Isolation Maximum (8 Couches Anti-pistage)",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Diagnostic Summary Box
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Fingerprint,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "SSAID, GSF, BlockStore & Entropie Disque",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = if (shieldState.shieldedProfiles.isNotEmpty()) {
                            "${shieldState.shieldedProfiles.size} profil(s) blindé(s)"
                        } else {
                            "Disque: ${shieldState.currentDiskAvailableMb} Mo"
                        },
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (shieldState.shieldedProfiles.isNotEmpty()) {
                            SuccessGreen
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Capteurs, Presse-papiers, Wi-Fi/BT Scan",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = if (shieldState.strictAppOpsSensorClipboardLock) {
                            "20+ AppOps Verrouillés"
                        } else {
                            "Standard"
                        },
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = SuccessGreen
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Uptime Noyau & Widevine (${shieldState.widevineSecurityLevel})",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = "Uptime ${shieldState.currentUptimeMinutes}m • DRM Purgé",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Module Toggle Chips (3 rows of 2)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = shieldState.hardRotateAppSsaidOnApply,
                    onClick = { onToggleHardRotateSsaid(!shieldState.hardRotateAppSsaidOnApply) },
                    label = { Text("Reset SSAID Apps", fontSize = 10.sp) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = shieldState.isolateKeyStoreAttestation,
                    onClick = { onToggleIsolateKeyStore(!shieldState.isolateKeyStoreAttestation) },
                    label = { Text("Purger GSF/BlockStore", fontSize = 10.sp) },
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = shieldState.spoofDisplayAndDiskEntropy,
                    onClick = { onToggleDisplayAndDiskEntropy(!shieldState.spoofDisplayAndDiskEntropy) },
                    label = { Text("FontScale + Entropie Disque", fontSize = 10.sp) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = shieldState.strictAppOpsSensorClipboardLock,
                    onClick = { onToggleStrictAppOps(!shieldState.strictAppOpsSensorClipboardLock) },
                    label = { Text("Bloquer Capteurs/Clipboard", fontSize = 10.sp) },
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = shieldState.maskWidevineDrm,
                    onClick = { onToggleMaskWidevine(!shieldState.maskWidevineDrm) },
                    label = { Text("Purger DRM/Widevine", fontSize = 10.sp) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = shieldState.concealAdbAndDevMode,
                    onClick = { onToggleConcealAdb(!shieldState.concealAdbAndDevMode) },
                    label = { Text("Masquer ADB/Dev", fontSize = 10.sp) },
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Secondary Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onRotateAllProfiles,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accentColor
                    ),
                    modifier = Modifier
                        .weight(1.25f)
                        .testTag("rotate_all_identities_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Casino,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Régénérer Identités", fontSize = 11.sp)
                }

                OutlinedButton(
                    onClick = {
                        showComparator = true
                        onVerifyCrossProfile()
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1.1f)
                        .testTag("verify_cross_profile_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CompareArrows,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Audit U0 vs U10", fontSize = 11.sp)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            OutlinedButton(
                onClick = { showComparator = !showComparator },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("toggle_identity_details_button")
            ) {
                Icon(
                    imageVector = if (showComparator) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (showComparator) {
                        "Masquer l'audit des 8 couches d'isolation"
                    } else {
                        "Afficher l'audit des 8 couches d'isolation & Check-list"
                    },
                    fontSize = 11.sp
                )
            }

            AnimatedVisibility(visible = showComparator) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (shieldState.comparisonItems.isNotEmpty()) {
                        Text(
                            text = "Audit en direct : Espace Personnel (U0) vs Profil UID ${shieldState.comparedProfileId ?: 10}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )

                        shieldState.comparisonItems.forEach { item ->
                            val statusColor = when (item.status) {
                                IsolationStatus.DIFFERENT_ISOLATED -> SuccessGreen
                                IsolationStatus.MASKED_BLOCKED -> Color(0xFF06B6D4)
                                IsolationStatus.SHARED_HARDWARE -> WarningAmber
                            }
                            val statusLabel = when (item.status) {
                                IsolationStatus.DIFFERENT_ISOLATED -> "DIFFÉRENT (ISOLÉ)"
                                IsolationStatus.MASKED_BLOCKED -> "VERROUILLÉ (APPOPS)"
                                IsolationStatus.SHARED_HARDWARE -> "SIGNATURE APK / MATÉRIEL"
                            }

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(
                                        1.dp,
                                        statusColor.copy(alpha = 0.35f),
                                        RoundedCornerShape(10.dp)
                                    )
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = item.label,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = statusColor.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = statusLabel,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = statusColor,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(4.dp))

                                    Text(
                                        text = "• Espace Personnel (U0) : ${item.user0Value}",
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "• Profil Secondaire (U${shieldState.comparedProfileId ?: 10}) : ${item.secondaryUserValue}",
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        color = statusColor
                                    )

                                    Spacer(modifier = Modifier.height(4.dp))

                                    Text(
                                        text = item.explanation,
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    if (shieldState.shieldedProfiles.isNotEmpty()) {
                        Text(
                            text = "Profils secondaires blindés :",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        shieldState.shieldedProfiles.values.forEach { alias ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = "Profil UID ${alias.profileId} • ${alias.rotatedPackagesCount} app(s) • Scale ${alias.customFontScale} • Entropie +${alias.diskEntropyMegabytes} Mo",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SuccessGreen
                                    )
                                    Text(
                                        text = "ANDROID_ID: ${alias.mockedAndroidId} • Modèle BT: ${alias.mockedDeviceName}",
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PrivacyTip,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Check-list Isolation Maximum à 100 % :\n" +
                                    "1) Cliquez sur 'Activer Isolation Maximum' avant d'ouvrir l'application cible (arrête aussi l'instance de User 0, change l'espace disque libre, le FontScale, le SSAID et le GSF/BlockStore).\n" +
                                    "2) Changez de serveur VPN (nouvelle IP) + activez le Pont VPN.\n" +
                                    "3) Activez la tuile développeur Samsung 'Sensors Off' (Capteurs désactivés) et redémarrez le téléphone si vous changez de compte sur une app bancaire/stricte.\n" +
                                    "4) Pour changer aussi le Widevine ID sans Root : re-signez l'APK avec une clé personnalisée (APKTool M / MT Manager) avant de l'installer dans le profil secondaire.",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
