package com.clonespace.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clonespace.app.data.service.CrossProfileResetBridge
import com.clonespace.app.ui.theme.CloneSpaceTheme
import com.clonespace.app.ui.theme.SuccessGreen
import kotlinx.coroutines.launch

/**
 * Dedicated launcher activity ("Reset Profil à Neuf") installed inside the secondary profile
 * so the user can reset the profile (Rips by Triumph, Firefox, Play Store, SSAID/ANDROID_ID,
 * GSF, FontScale, Disk Entropy) directly from inside the secondary profile in 1 tap.
 */
class QuickResetProfileActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            CloneSpaceTheme {
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                val currentUid = remember { CrossProfileResetBridge.currentAndroidUserId() }

                var isResetting by remember { mutableStateOf(true) }
                var isSuccess by remember { mutableStateOf(false) }
                var statusText by remember {
                    mutableStateOf("Destruction du profil actuel (UID $currentUid) et création d'un NOUVEAU TÉLÉPHONE complet en cours...\nNouveau userId, nouveau userkey ANDROID_ID / SSAID, nouveau KeyStore & stockage 100% vierge.")
                }

                fun runReset() {
                    scope.launch {
                        isResetting = true
                        statusText =
                            "Renouvellement complet en Nouveau Téléphone en cours...\nSuppression de l'ancien profil et création d'un nouvel utilisateur Android vierge avec basculement automatique..."
                        val result = CrossProfileResetBridge.triggerResetFromAnyProfile(context)
                        result.onSuccess { msg ->
                            isSuccess = true
                            statusText = msg
                        }.onFailure { err ->
                            isSuccess = false
                            statusText = err.message ?: "Erreur lors du renouvellement du profil."
                        }
                        isResetting = false
                    }
                }

                LaunchedEffect(Unit) {
                    runReset()
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.94f))
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .border(
                                1.5.dp,
                                if (isSuccess) SuccessGreen.copy(alpha = 0.6f) else Color(0xFF06B6D4).copy(alpha = 0.6f),
                                RoundedCornerShape(24.dp)
                            ),
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSuccess) SuccessGreen.copy(alpha = 0.18f)
                                        else Color(0xFF06B6D4).copy(alpha = 0.18f)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isResetting) {
                                    CircularProgressIndicator(
                                        color = Color(0xFF06B6D4),
                                        modifier = Modifier.size(34.dp),
                                        strokeWidth = 3.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (isSuccess) Icons.Rounded.CheckCircle else Icons.Rounded.RestartAlt,
                                        contentDescription = null,
                                        tint = if (isSuccess) SuccessGreen else Color(0xFF06B6D4),
                                        modifier = Modifier.size(36.dp)
                                    )
                                }
                            }

                            Text(
                                text = if (isResetting) {
                                    "Création d'un Nouveau Téléphone..."
                                } else if (isSuccess) {
                                    "Nouveau Téléphone Prêt !"
                                } else {
                                    "Renouvellement Nouveau Téléphone"
                                },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )

                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.bodyMedium,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )

                            if (!isResetting) {
                                Button(
                                    onClick = { runReset() },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF06B6D4)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("quick_reset_retry_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.RestartAlt,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Renouveler comme Nouveau Téléphone (1-Clic)",
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            // Launch Firefox directly in this profile if installed
                                            val pm = packageManager
                                            val firefoxIntent = pm.getLaunchIntentForPackage("org.mozilla.firefox")
                                                ?: pm.getLaunchIntentForPackage("org.mozilla.firefox_beta")
                                                ?: pm.getLaunchIntentForPackage("org.mozilla.fenix")
                                            if (firefoxIntent != null) {
                                                firefoxIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                startActivity(firefoxIntent)
                                            }
                                            finish()
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.RocketLaunch,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Firefox", fontSize = 12.sp)
                                    }

                                    Button(
                                        onClick = { finish() },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = SuccessGreen
                                        ),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Fermer", fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
