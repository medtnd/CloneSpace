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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.clonespace.app.data.vpn.PersonalVpnState
import com.clonespace.app.ui.theme.SuccessGreen
import com.clonespace.app.ui.theme.WarningAmber

@Composable
fun VpnBridgeCard(
    vpnState: PersonalVpnState,
    onToggleBridge: (Boolean) -> Unit,
    onRefreshVpn: () -> Unit,
    onSyncVpnApp: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showAlwaysOnSync by rememberSaveable { mutableStateOf(false) }
    var vpnPkgInput by rememberSaveable(vpnState.activeVpnPackage) {
        mutableStateOf(vpnState.activeVpnPackage.orEmpty())
    }

    val accentColor = when {
        vpnState.isBridgeEnabled && vpnState.isPersonalVpnActive -> SuccessGreen
        vpnState.isBridgeEnabled -> Color(0xFF06B6D4)
        vpnState.isPersonalVpnActive -> MaterialTheme.colorScheme.primary
        else -> WarningAmber
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .testTag("personal_vpn_bridge_card"),
        color = accentColor.copy(alpha = 0.08f)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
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
                            imageVector = if (vpnState.isBridgeEnabled) Icons.Rounded.VpnLock else Icons.Rounded.VpnKey,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Partage VPN Espace Personnel",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = if (vpnState.isPersonalVpnActive) {
                                "VPN User 0 actif (${vpnState.vpnInterfaceName}) • Prêt à couvrir les autres profils"
                            } else {
                                "Relais Tunnel User 0 → Autres profils (127.0.0.1:${vpnState.relayPort})"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                IconButton(
                    onClick = onRefreshVpn,
                    modifier = Modifier.testTag("refresh_vpn_status_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Actualiser l'état VPN",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Switch(
                    checked = vpnState.isBridgeEnabled,
                    onCheckedChange = onToggleBridge,
                    modifier = Modifier.testTag("toggle_vpn_bridge_switch")
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = vpnState.statusDetail,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Status pills row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (vpnState.isBridgeEnabled) {
                                "Profils couverts : ${
                                    if (vpnState.coveredProfileIds.isEmpty()) "Tous"
                                    else vpnState.coveredProfileIds.joinToString { "U$it" }
                                }"
                            } else {
                                "Pont VPN : Désactivé"
                            },
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                if (vpnState.isBridgeEnabled) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = SuccessGreen.copy(alpha = 0.15f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = SuccessGreen,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "127.0.0.1:${vpnState.relayPort} → ${vpnState.vpnInterfaceName}",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = SuccessGreen
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onToggleBridge(!vpnState.isBridgeEnabled) },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (vpnState.isBridgeEnabled) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    ),
                    modifier = Modifier
                        .weight(1.2f)
                        .testTag("action_vpn_bridge_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VpnLock,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (vpnState.isBridgeEnabled) {
                            "Désactiver Pont VPN"
                        } else {
                            "Activer VPN sur les Profils"
                        },
                        fontSize = 12.sp
                    )
                }

                OutlinedButton(
                    onClick = { showAlwaysOnSync = !showAlwaysOnSync },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("toggle_sync_vpn_app_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Sync,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Always-On VPN", fontSize = 11.sp)
                }
            }

            AnimatedVisibility(visible = showAlwaysOnSync) {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    Text(
                        text = "Optionnel : Cloner et forcer l'application VPN en mode Always-On directement dans les autres profils :",
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = vpnPkgInput,
                            onValueChange = { vpnPkgInput = it },
                            placeholder = { Text("ex: com.wireguard.android", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("vpn_package_input"),
                            shape = RoundedCornerShape(10.dp)
                        )
                        Button(
                            onClick = {
                                if (vpnPkgInput.isNotBlank()) {
                                    onSyncVpnApp(vpnPkgInput.trim())
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("confirm_sync_vpn_app_button")
                        ) {
                            Text("Propager", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
