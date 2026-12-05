package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.StorageSummary

@Composable
fun InsightsScreen(summary: StorageSummary) {
  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text("Storage Insights", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }

    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f)
        .padding(horizontal = 10.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      item {
        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Default.Insights, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = "Detailed Breakdown",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
              )
            }
            Spacer(modifier = Modifier.height(10.dp))

            InsightBarRow("Photos", "${summary.photosSizeGb} GB", summary.photosSizeGb / summary.totalGb, MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(6.dp))
            InsightBarRow("Videos", "${summary.videosSizeGb} GB", summary.videosSizeGb / summary.totalGb, MaterialTheme.colorScheme.secondary)
            Spacer(modifier = Modifier.height(6.dp))
            InsightBarRow("Documents", "${summary.documentsSizeGb} GB", summary.documentsSizeGb / summary.totalGb, MaterialTheme.colorScheme.tertiary)
            Spacer(modifier = Modifier.height(6.dp))
            InsightBarRow("Audio", "${summary.audioSizeGb} GB", summary.audioSizeGb / summary.totalGb, Color(0xFF4CAF50))
            Spacer(modifier = Modifier.height(6.dp))
            InsightBarRow("Other / System", "${summary.otherSizeGb} GB", summary.otherSizeGb / summary.totalGb, Color(0xFF9E9E9E))
          }
        }
      }

      item {
        Card(
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(modifier = Modifier.padding(14.dp)) {
            Text(
              text = "Smart Recommendations",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(10.dp))

            RecommendationItem(
              icon = Icons.Default.BurstMode,
              title = "Clean Similar Photos",
              desc = "You have several burst shots from recent events that can be consolidated."
            )
            Spacer(modifier = Modifier.height(10.dp))
            RecommendationItem(
              icon = Icons.Default.VideoFile,
              title = "Review Large WhatsApp Videos",
              desc = "Old forwarded video files take up over 450 MB without being watched."
            )
            Spacer(modifier = Modifier.height(10.dp))
            RecommendationItem(
              icon = Icons.Default.CleaningServices,
              title = "Clear Screenshot Cache",
              desc = "Clearing 12 old temporary screenshots will immediately free 7.4 MB."
            )
          }
        }
      }

      item {
        Spacer(modifier = Modifier.height(8.dp))
      }
    }
  }
}

@Composable
fun InsightBarRow(label: String, sizeStr: String, fraction: Double, color: Color) {
  Column {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      Text(label, style = MaterialTheme.typography.bodyMedium, fontSize = 12.sp, fontWeight = FontWeight.Medium)
      Text(sizeStr, style = MaterialTheme.typography.bodyMedium, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
    Spacer(modifier = Modifier.height(3.dp))
    LinearProgressIndicator(
      progress = { fraction.toFloat().coerceIn(0f, 1f) },
      modifier = Modifier
        .fillMaxWidth()
        .height(6.dp)
        .clip(RoundedCornerShape(3.dp)),
      color = color,
      trackColor = MaterialTheme.colorScheme.surfaceVariant
    )
  }
}

@Composable
fun RecommendationItem(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  title: String,
  desc: String
) {
  Row(verticalAlignment = Alignment.Top) {
    Surface(
      shape = RoundedCornerShape(8.dp),
      color = MaterialTheme.colorScheme.primaryContainer,
      modifier = Modifier.size(32.dp)
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
      }
    }
    Spacer(modifier = Modifier.width(10.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleSmall, fontSize = 12.sp, fontWeight = FontWeight.Bold)
      Spacer(modifier = Modifier.height(1.dp))
      Text(desc, style = MaterialTheme.typography.bodySmall, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}
