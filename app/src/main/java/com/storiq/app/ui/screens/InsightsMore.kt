package com.storiq.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.AppCaches
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.MonthlyReport
import com.storiq.app.data.SdCard
import com.storiq.app.data.SpaceMap
import com.storiq.app.data.StorageSummary
import com.storiq.app.data.UnusedApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
private fun InsightCard(icon: ImageVector, title: String, content: @Composable () -> Unit) {
  Card(
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(Modifier.padding(14.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
      }
      content()
    }
  }
}

@Composable
private fun Note(text: String) =
  Text(text, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))

/** This month and last month: space freed, how much fuller the phone got, the app that grew most. */
@Composable
fun MonthlyReportCard(summary: StorageSummary) {
  val context = LocalContext.current
  var reports by remember { mutableStateOf<List<MonthlyReport.Report>?>(null) }
  LaunchedEffect(summary.freeBytes) {
    reports = withContext(Dispatchers.IO) {
      val now = System.currentTimeMillis()
      listOf(
        MonthlyReport.build(context, MonthlyReport.monthStart(now), now + 1),
        MonthlyReport.build(context, MonthlyReport.monthStart(now, 1), MonthlyReport.monthStart(now))
      )
    }
  }
  InsightCard(Icons.Default.CalendarMonth, "Monthly report") {
    val list = reports
    if (list == null) Note("Adding up…")
    else list.forEachIndexed { i, r ->
      Column(Modifier.padding(top = if (i == 0) 6.dp else 10.dp)) {
        Text(if (i == 0) "${r.monthName} so far" else r.monthName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(MonthlyReport.describe(r), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}

/** Apps not opened for three months, biggest first, each with an uninstall button. */
@Composable
fun UnusedAppsCard(summary: StorageSummary) {
  val context = LocalContext.current
  val access = remember(summary.freeBytes) { AppCaches.hasUsageAccess(context) }
  var apps by remember { mutableStateOf<List<UnusedApps.App>?>(null) }
  var showAll by remember { mutableStateOf(false) }
  LaunchedEffect(summary.freeBytes, access) {
    if (access) apps = withContext(Dispatchers.IO) { UnusedApps.find(context) }
  }
  InsightCard(Icons.Default.Snooze, "Apps you don't use") {
    val list = apps
    when {
      !access -> {
        Note("Allow Usage access to see apps you haven't opened for ${UnusedApps.UNUSED_DAYS / 30} months and how much space they take.")
        TextButton(onClick = { AppCaches.requestUsageAccess(context) }) { Text("Allow Usage access", fontSize = 13.sp, maxLines = 1, softWrap = false) }
      }
      list == null -> Note("Checking apps…")
      list.isEmpty() -> Note("Every app you installed was opened in the last ${UnusedApps.UNUSED_DAYS / 30} months.")
      else -> {
        Note("${list.size} apps not opened for ${UnusedApps.UNUSED_DAYS / 30} months · ${Formatters.size(list.sumOf { it.bytes })} in all")
        (if (showAll) list else list.take(5)).forEach { a ->
          Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
              Text(a.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text("${Formatters.size(a.bytes)} · ${UnusedApps.describe(a)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { UnusedApps.uninstall(context, a.packageName) }) { Text("Uninstall", fontSize = 11.sp, maxLines = 1, softWrap = false) }
          }
        }
        if (list.size > 5) TextButton(onClick = { showAll = !showAll }) {
          Text(if (showAll) "Show fewer" else "Show all ${list.size}", fontSize = 11.sp)
        }
      }
    }
  }
}

/** A treemap of folders on the phone: each box's area is its size. Tap a folder to open it. */
@Composable
fun SpaceMapCard(allFilesAccess: Boolean, onRequestAllFilesAccess: () -> Unit) {
  var dir by remember { mutableStateOf<File?>(null) }
  var nodes by remember { mutableStateOf<List<SpaceMap.Node>?>(null) }
  var picked by remember { mutableStateOf<SpaceMap.Node?>(null) }
  var open by remember { mutableStateOf(false) }
  val root = remember { SpaceMap.root() }
  LaunchedEffect(dir, open, allFilesAccess) {
    if (!open || !allFilesAccess) return@LaunchedEffect
    nodes = null; picked = null
    nodes = withContext(Dispatchers.IO) { SpaceMap.children(dir ?: root) }
  }
  InsightCard(Icons.Default.Dashboard, "Space map") {
    when {
      !allFilesAccess -> {
        Note("See which folders take the most space. Needs All files access.")
        TextButton(onClick = onRequestAllFilesAccess) { Text("Allow access", fontSize = 13.sp, maxLines = 1, softWrap = false) }
      }
      !open -> {
        Note("Boxes sized by how much each folder holds. Tap one to look inside.")
        TextButton(onClick = { open = true }) { Text("Show the map", fontSize = 13.sp, maxLines = 1, softWrap = false) }
      }
      else -> {
        val here = dir ?: root
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
          Text(
            if (here == root) "Phone storage" else here.relativeTo(root).path,
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
          )
          if (here != root) TextButton(onClick = { dir = here.parentFile?.takeIf { it.absolutePath.startsWith(root.absolutePath) } }) {
            Text("Up", fontSize = 11.sp, maxLines = 1, softWrap = false)
          }
        }
        val list = nodes
        when {
          list == null -> Note("Measuring folders… the first time can take a minute.")
          list.isEmpty() -> Note("This folder is empty.")
          else -> {
            Treemap(list) { n -> if (n.isDir && n.path.isNotEmpty()) dir = File(n.path) else picked = n }
            Text(
              picked?.let { "${it.name} · ${Formatters.size(it.bytes)}" }
                ?: "${list.size} items · ${Formatters.size(list.sumOf { it.bytes })} · first colour: folders (tap to open), second: single files",
              fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)
            )
          }
        }
      }
    }
  }
}

@Composable
private fun Treemap(nodes: List<SpaceMap.Node>, onTap: (SpaceMap.Node) -> Unit) {
  val folder = MaterialTheme.colorScheme.primary
  val file = MaterialTheme.colorScheme.tertiary
  val ink = MaterialTheme.colorScheme.onPrimary.toArgb()
  val gap = with(LocalDensity.current) { 2.dp.toPx() }
  val labelPx = with(LocalDensity.current) { 11.sp.toPx() }
  var rects by remember { mutableStateOf<List<FloatArray>>(emptyList()) }
  val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
  Canvas(
    Modifier.fillMaxWidth().height(220.dp).padding(top = 6.dp).pointerInput(nodes) {
      detectTapGestures { p ->
        rects.indexOfFirst { r -> p.x >= r[0] && p.x <= r[0] + r[2] && p.y >= r[1] && p.y <= r[1] + r[3] }
          .takeIf { it >= 0 }?.let { onTap(nodes[it]) }
      }
    }
  ) {
    val laid = SpaceMap.layout(nodes.map { it.bytes.toDouble() }, size.width, size.height)
    rects = laid
    // Darker = bigger: one hue per kind, lightness by rank.
    nodes.forEachIndexed { i, n ->
      val r = laid[i]
      if (r[2] <= gap || r[3] <= gap) return@forEachIndexed
      val shade = 1f - 0.45f * i / nodes.size.coerceAtLeast(1)
      drawRoundRect(
        color = (if (n.isDir) folder else file).copy(alpha = shade),
        topLeft = Offset(r[0] + gap / 2, r[1] + gap / 2),
        size = Size(r[2] - gap, r[3] - gap),
        cornerRadius = CornerRadius(4.dp.toPx())
      )
      if (r[2] > labelPx * 4 && r[3] > labelPx * 2.6f) {
        paint.color = ink; paint.textSize = labelPx; paint.isFakeBoldText = true
        val maxW = r[2] - gap - labelPx
        val name = android.text.TextUtils.ellipsize(n.name, android.text.TextPaint(paint), maxW, android.text.TextUtils.TruncateAt.END).toString()
        drawContext.canvas.nativeCanvas.drawText(name, r[0] + labelPx * 0.6f, r[1] + labelPx * 1.3f, paint)
        paint.isFakeBoldText = false
        drawContext.canvas.nativeCanvas.drawText(Formatters.size(n.bytes), r[0] + labelPx * 0.6f, r[1] + labelPx * 2.4f, paint)
      }
    }
  }
}

/**
 * Big videos more than a year old: copy them to a laptop over Wi-Fi (Back up photos on the
 * laptop page copies photos and videos), then free them from the phone.
 */
@Composable
fun LaptopCopyCard(files: List<FileItem>, allFilesAccess: Boolean, onRequestAllFilesAccess: () -> Unit) {
  val yearAgo = remember { System.currentTimeMillis() - 365L * 24 * 3600_000 }
  val old = remember(files) {
    files.filter { it.isVideo && it.fileSizeBytes >= 50L * 1024 * 1024 && it.dateMillis in 1 until yearAgo && it.storage != "SD card" }.distinctBy { it.id }
  }
  if (old.isEmpty()) return
  var open by remember { mutableStateOf(false) }
  InsightCard(Icons.Default.Laptop, "Keep old videos on a laptop") {
    Note("${old.size} videos over a year old · ${Formatters.size(old.sumOf { it.fileSizeBytes })}. Copy them to a laptop on the same Wi-Fi (Back up photos on the laptop page), then delete them from Large videos.")
    if (!allFilesAccess) TextButton(onClick = onRequestAllFilesAccess) { Text("Allow access", fontSize = 13.sp, maxLines = 1, softWrap = false) }
    else TextButton(onClick = { open = true }) { Text("Open on a laptop", fontSize = 13.sp, maxLines = 1, softWrap = false) }
  }
  if (open) LaptopSheet(onClose = { open = false })
}

/** Big videos and year-old photos that could live on the SD card instead. */
@Composable
fun SdCardCard(files: List<FileItem>, allFilesAccess: Boolean, onRequestAllFilesAccess: () -> Unit, onMove: (List<FileItem>) -> Unit) {
  val context = LocalContext.current
  val present = remember { SdCard.present(context) }
  if (!present) return
  val writable = remember(allFilesAccess) { SdCard.root(context) != null }
  val pick = remember(files) { SdCard.candidates(files) }
  var confirm by remember { mutableStateOf(false) }
  InsightCard(Icons.Default.SdCard, "Move to SD card") {
    when {
      android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R ->
        Note("Moving files to the SD card from StorIQ needs Android 11 or newer. Use the Files app instead.")
      !writable -> {
        Note("An SD card is in. StorIQ needs All files access to move files onto it.")
        TextButton(onClick = onRequestAllFilesAccess) { Text("Allow access", fontSize = 13.sp, maxLines = 1, softWrap = false) }
      }
      pick.isEmpty() -> Note("No large videos or year-old photos left on the phone to move.")
      else -> {
        Note("${pick.size} large videos and old photos · ${Formatters.size(pick.sumOf { it.fileSizeBytes })} could move to the SD card. They keep their folders and stay in the gallery.")
        TextButton(onClick = { confirm = true }) { Text("Move ${pick.size} files", fontSize = 13.sp) }
      }
    }
  }
  if (confirm) AlertDialog(
    onDismissRequest = { confirm = false },
    title = { Text("Move to SD card?", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
    text = {
      Text(
        "${pick.size} files (${Formatters.size(pick.sumOf { it.fileSizeBytes })}) are copied to the SD card, checked, then removed from the phone. " +
          "Keep the card in: if it's removed, these files go with it.",
        fontSize = 13.sp
      )
    },
    confirmButton = { TextButton(onClick = { confirm = false; onMove(pick) }) { Text("Move", maxLines = 1, softWrap = false) } },
    dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel", maxLines = 1, softWrap = false) } }
  )
}
