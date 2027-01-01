package com.storiq.app.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.CrashLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Recent crashes and freezes, newest first; tap one for details, share it, or clear the list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CrashHistoryScreen(onBack: () -> Unit) {
  BackHandler { onBack() }
  val context = LocalContext.current
  var entries by remember { mutableStateOf<List<CrashLog.Entry>?>(null) }
  var reload by remember { mutableIntStateOf(0) }
  var confirmClear by remember { mutableStateOf(false) }
  var open by remember { mutableStateOf<Long?>(null) }
  LaunchedEffect(reload) { entries = withContext(Dispatchers.IO) { CrashLog.entries(context) } }
  val fmt = remember { SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()) }

  fun share(e: CrashLog.Entry) {
    val send = Intent(Intent.ACTION_SEND)
      .setType("text/plain")
      .putExtra(Intent.EXTRA_SUBJECT, "StorIQ ${e.kind.label.lowercase()} · ${fmt.format(Date(e.timeMillis))}")
      .putExtra(Intent.EXTRA_TEXT, e.details)
    context.startActivity(Intent.createChooser(send, "Share details"))
  }

  Scaffold(
    topBar = {
      if (LocalCleanUi.current) CleanBackBar("Crash history", onBack) {
        if (!entries.isNullOrEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Clear", maxLines = 1, softWrap = false) }
      } else TopAppBar(
        title = { Text("Crash history", fontWeight = FontWeight.Bold) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
        actions = { if (!entries.isNullOrEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Clear", maxLines = 1, softWrap = false) } }
      )
    }
  ) { pad ->
    val list = entries
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp),
      contentPadding = PaddingValues(vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      when {
        list == null -> item {
          Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
        }
        list.isEmpty() -> item {
          Box(Modifier.fillMaxWidth().height(300.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
              Spacer(Modifier.height(10.dp))
              Text("No crashes recorded", style = MaterialTheme.typography.titleMedium)
              Text("If StorIQ ever stops or freezes, the details show up here.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
        else -> {
          item {
            Text(
              "${list.size} recorded · kept on this phone only. Tap one for details; Share sends it to whoever you choose.",
              fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
          items(list, key = { "${it.kind}-${it.timeMillis}" }) { e ->
            val expanded = open == e.timeMillis
            Card(
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier.fillMaxWidth().clickable { open = if (expanded) null else e.timeMillis }
            ) {
              Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Icon(
                    if (e.kind == CrashLog.Kind.FREEZE) Icons.Default.HourglassBottom else Icons.Default.BugReport,
                    contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error
                  )
                  Spacer(Modifier.width(8.dp))
                  Column(Modifier.weight(1f)) {
                    Text("${e.kind.label} · ${fmt.format(Date(e.timeMillis))}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(e.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = if (expanded) 4 else 2, overflow = TextOverflow.Ellipsis)
                  }
                  IconButton(onClick = { share(e) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Share, contentDescription = "Share details", modifier = Modifier.size(18.dp))
                  }
                }
                if (expanded) {
                  Spacer(Modifier.height(8.dp))
                  Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
                    Text(
                      e.details, fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 13.sp,
                      modifier = Modifier.horizontalScroll(rememberScrollState()).padding(8.dp)
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  if (confirmClear) {
    AlertDialog(
      onDismissRequest = { confirmClear = false },
      title = { Text("Clear crash history?") },
      text = { Text("The list is emptied. New crashes will still be recorded.", fontSize = 13.sp) },
      confirmButton = {
        TextButton(onClick = {
          confirmClear = false
          CrashLog.clear(context)
          reload++
        }) { Text("Clear", maxLines = 1, softWrap = false) }
      },
      dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel", maxLines = 1, softWrap = false) } }
    )
  }
}
