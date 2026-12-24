package com.clonespace.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.UUID

@Composable
fun CreateProfileDialog(
    onDismiss: () -> Unit,
    onCreate: (name: String, isManaged: Boolean) -> Unit
) {
    val defaultName = remember { "NewPhone-${UUID.randomUUID().toString().take(4).uppercase()}" }
    var profileName by remember { mutableStateOf(defaultName) }
    var isError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Standard Secondary User",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Un nouveau profil secondaire isolé sera créé avec uniquement Play Store, Mes fichiers, Galerie, Firefox, Rips by Triumph et Reset Profil. Les apps inutiles et installateurs automatiques sont retirés avant le démarrage.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(16.dp))

                OutlinedTextField(
                    value = profileName,
                    onValueChange = {
                        profileName = it
                        if (it.isNotBlank()) isError = false
                    },
                    label = { Text("Nom du profil") },
                    placeholder = { Text(defaultName) },
                    singleLine = true,
                    isError = isError,
                    supportingText = if (isError) {
                        { Text("Le nom ne peut pas être vide") }
                    } else null,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile_name_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = profileName.trim()
                    if (trimmed.isEmpty()) {
                        isError = true
                    } else {
                        onCreate(trimmed, false)
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .padding(start = 4.dp)
                    .testTag("confirm_create_profile_button")
            ) {
                Text("Créer")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cancel_create_profile_button")
            ) {
                Text("Annuler")
            }
        }
    )
}
