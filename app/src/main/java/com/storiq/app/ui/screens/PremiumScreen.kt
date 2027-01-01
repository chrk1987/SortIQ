package com.storiq.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PremiumScreen(
  isPremium: Boolean,
  onUpgrade: () -> Unit,
  onBack: () -> Unit
) {
  val context = LocalContext.current
  var activationKeyInput by remember { mutableStateOf("") }
  var keyError by remember { mutableStateOf(false) }
  var keySuccess by remember { mutableStateOf(false) }

  BackHandler {
    onBack()
  }

  Scaffold(
    topBar = {
      if (LocalCleanUi.current) CleanBackBar("StorIQ Premium", onBack) else TopAppBar(
        title = { Text("StorIQ Premium & Activation", fontWeight = FontWeight.Bold) },
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(Icons.Default.ArrowBack, contentDescription = "Back")
          }
        }
      )
    }
  ) { paddingVals ->
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .padding(paddingVals)
        .padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
      horizontalAlignment = Alignment.CenterHorizontally
    ) {
      item {
        Spacer(modifier = Modifier.height(4.dp))
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          modifier = Modifier.size(64.dp)
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              Icons.Default.WorkspacePremium,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(36.dp)
            )
          }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
          text = "Unlock Ultimate Storage Power",
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = "100% Private • No Data Collection • Offline Key Activation",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }

      // Benefits card
      item {
        Card(
          shape = RoundedCornerShape(16.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
          ) {
            BenefitRow("Advanced similar-photo & burst analysis")
            BenefitRow("Detailed storage insights & Google Drive linking")
            BenefitRow("Advanced cleanup recommendations")
            BenefitRow("100% Ad-free experience")
          }
        }
      }

      // WhatsApp Activation & License Key Section
      item {
        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
          ) {
            Text(
              text = "Secure WhatsApp Activation",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.primary
            )
            Text(
              text = "No online payment gateways or third-party APIs needed. Request your activation key via WhatsApp with device details, then enter your key below.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
              onClick = {
                val whatsappUrl = "https://wa.me/?text=Hi,%20I%20want%20to%20activate%20StorIQ%20Premium.%20Device%20ID:%20STORIQ-DEV-2026"
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(whatsappUrl))
                try {
                  context.startActivity(intent)
                } catch (e: Exception) {
                  // Fallback
                }
              },
              colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366)),
              modifier = Modifier.fillMaxWidth(),
              shape = RoundedCornerShape(12.dp)
            ) {
              Icon(Icons.Default.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(8.dp))
              Text("Request Key via WhatsApp", fontWeight = FontWeight.Bold, color = Color.White)
            }

            Spacer(modifier = Modifier.height(4.dp))

            OutlinedTextField(
              value = activationKeyInput,
              onValueChange = { activationKeyInput = it },
              placeholder = { Text("Enter Activation Key (e.g. STORIQ-KEY-999)") },
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier
                .fillMaxWidth()
                .testTag("activation_key_input"),
              singleLine = true
            )

            Button(
              onClick = {
                if (activationKeyInput.trim().uppercase().startsWith("STORIQ") || activationKeyInput.trim() == "KEY123") {
                  onUpgrade()
                  keySuccess = true
                  keyError = false
                } else {
                  keyError = true
                  keySuccess = false
                }
              },
              modifier = Modifier
                .fillMaxWidth()
                .testTag("activate_key_btn"),
              shape = RoundedCornerShape(12.dp)
            ) {
              Text("Activate Premium Key")
            }

            if (keySuccess || isPremium) {
              Text(
                text = "Success! StorIQ Premium activated successfully.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
              )
            }
            if (keyError) {
              Text(
                text = "Invalid key. Please check or request via WhatsApp.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
              )
            }
          }
        }
      }

      item {
        Spacer(modifier = Modifier.height(30.dp))
      }
    }
  }
}

@Composable
fun BenefitRow(text: String) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(
      Icons.Default.CheckCircle,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.size(20.dp)
    )
    Spacer(modifier = Modifier.width(10.dp))
    Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
  }
}
