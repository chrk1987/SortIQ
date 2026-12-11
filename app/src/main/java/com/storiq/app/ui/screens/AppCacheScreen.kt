package com.storiq.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.storiq.app.data.AppCaches
import com.storiq.app.data.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Apps holding the most cache, each one tap away from its own "Clear cache" button. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppCacheScreen(
  snackbar: SnackbarHostState,
  /** System one-tap "clear all" dialog; null where the phone blocks it. */
  onClearAll: (() -> Unit)?,
  onBack: () -> Unit
) {
  BackHandler { onBack() }
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var hasAccess by remember { mutableStateOf(AppCaches.hasUsageAccess(context)) }
  var report by remember { mutableStateOf<AppCaches.Report?>(null) }
  var loading by remember { mutableStateOf(false) }
  var showAll by remember { mutableStateOf(false) }
  // The app whose page we opened, with its cache size at that moment, to report what was freed.
  var opened by remember { mutableStateOf<AppCaches.AppCache?>(null) }
  var refreshKey by remember { mutableIntStateOf(0) }

  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshKey++ }
  LaunchedEffect(refreshKey) {
    hasAccess = AppCaches.hasUsageAccess(context)
    if (!hasAccess) return@LaunchedEffect
    loading = true
    val fresh = withContext(Dispatchers.IO) { AppCaches.measure(context) }
    report = fresh
    loading = false
    opened?.let { before ->
      opened = null
      val after = fresh.apps.firstOrNull { it.packageName == before.packageName }?.cacheBytes ?: 0L
      val freed = before.cacheBytes - after
      if (freed > 1_048_576) snackbar.showSnackbar("Freed ${Formatters.size(freed)} from ${before.label}.")
    }
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbar) },
    topBar = {
      TopAppBar(
        title = { Text("App cache", fontWeight = FontWeight.Bold) },
        navigationIcon = {
          IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        },
        actions = {
          if (hasAccess) IconButton(onClick = { refreshKey++ }, enabled = !loading) {
            Icon(Icons.Default.Refresh, contentDescription = "Measure again")
          }
        }
      )
    }
  ) { padding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
      contentPadding = PaddingValues(bottom = 16.dp)
    ) {
      if (!hasAccess) {
        item {
          Card(shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Text("Find the apps using the most cache", fontWeight = FontWeight.Bold, fontSize = 15.sp)
              Text(
                "To measure each app's cache, Android asks you to turn on Usage access for StorIQ. " +
                  "StorIQ only reads storage sizes on your phone; nothing is sent anywhere.",
                fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
              )
              Button(onClick = { AppCaches.requestUsageAccess(context) }, modifier = Modifier.fillMaxWidth()) {
                Text("Allow usage access")
              }
              if (onClearAll != null) {
                OutlinedButton(onClick = onClearAll, modifier = Modifier.fillMaxWidth()) { Text("Clear all apps' cache instead") }
              }
            }
          }
        }
        return@LazyColumn
      }

      val r = report
      item {
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        ) {
          Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Default.CleaningServices, contentDescription = null)
              Spacer(Modifier.width(10.dp))
              Column(Modifier.weight(1f)) {
                Text(
                  if (r == null) "Measuring…" else Formatters.size(r.totalBytes),
                  fontWeight = FontWeight.Bold, fontSize = 22.sp
                )
                Text(
                  if (r == null) "Checking every app" else "held as cache by ${r.apps.count { it.cacheBytes > 0 }} apps",
                  fontSize = 12.sp
                )
              }
              if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            Text(
              "Cache is temporary data apps rebuild when needed; clearing it never deletes your chats, photos or logins. " +
                "Tap an app, then Clear cache on its page (under Storage). StorIQ re-measures when you come back.",
              fontSize = 11.sp, lineHeight = 15.sp
            )
            if (onClearAll != null) {
              FilledTonalButton(onClick = onClearAll, modifier = Modifier.fillMaxWidth()) { Text("Clear all apps at once") }
            }
          }
        }
      }

      if (r != null) {
        val withCache = r.apps.filter { it.cacheBytes >= 1_048_576 }
        val shown = if (showAll) withCache else withCache.take(TOP_N)
        val max = withCache.firstOrNull()?.cacheBytes?.coerceAtLeast(1L) ?: 1L
        item {
          Text(
            "Biggest caches · tap an app → Storage → Clear cache",
            fontWeight = FontWeight.Bold, fontSize = 13.sp,
            modifier = Modifier.padding(start = 4.dp, top = 6.dp)
          )
        }
        if (withCache.isEmpty()) {
          item { Text("No app is holding more than 1 MB of cache. Nothing to clear.", fontSize = 12.sp, modifier = Modifier.padding(4.dp)) }
        }
        items(shown, key = { it.packageName }) { app ->
          AppCacheRow(app, fraction = app.cacheBytes.toFloat() / max, isSelf = app.packageName == context.packageName) {
            if (app.packageName == context.packageName) {
              scope.launch {
                val freed = withContext(Dispatchers.IO) { AppCaches.clearOwnCache(context) }
                snackbar.showSnackbar("Cleared StorIQ's cache (${Formatters.size(freed)}).")
                refreshKey++
              }
            } else {
              opened = app
              AppCaches.openAppInfo(context, app.packageName)
            }
          }
        }
        if (!showAll && withCache.size > TOP_N) {
          item {
            TextButton(onClick = { showAll = true }, modifier = Modifier.fillMaxWidth()) {
              Text("Show all ${withCache.size} apps")
            }
          }
        }
      }
    }
  }
}

@Composable
private fun AppCacheRow(app: AppCaches.AppCache, fraction: Float, isSelf: Boolean, onClick: () -> Unit) {
  val context = LocalContext.current
  val icon = remember(app.packageName) {
    runCatching { context.packageManager.getApplicationIcon(app.packageName).toBitmap(96, 96).asImageBitmap() }.getOrNull()
  }
  Card(
    shape = RoundedCornerShape(12.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
  ) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      if (icon != null) {
        Image(icon, contentDescription = null, modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)))
      } else {
        Icon(Icons.Default.Android, contentDescription = null, modifier = Modifier.size(32.dp))
      }
      Spacer(Modifier.width(12.dp))
      Column(Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(app.label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
          Text(Formatters.size(app.cacheBytes), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(5.dp))
        LinearProgressIndicator(
          progress = { fraction.coerceIn(0.02f, 1f) },
          modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
          drawStopIndicator = {}
        )
        if (isSelf) {
          Spacer(Modifier.height(3.dp))
          Text("Tap to clear now", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      Spacer(Modifier.width(4.dp))
      Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

private const val TOP_N = 15
