package com.storiq.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.StorageScanner
import com.storiq.app.data.StorageSummary

@Composable
fun InsightsScreen(
  summary: StorageSummary,
  files: List<FileItem> = emptyList(),
  allFilesAccess: Boolean = false,
  onRequestAllFilesAccess: () -> Unit = {},
  onMoveToSd: (List<FileItem>) -> Unit = {}
) {
  fun frac(b: Long) = if (summary.totalBytes > 0) b.toDouble() / summary.totalBytes else 0.0
  fun cat(c: FileCategory) = files.filter { it.category == c }
  val recommendations = buildList {
    val dupCopies = cat(FileCategory.DUPLICATE).filter { !it.isOriginal }
    if (dupCopies.isNotEmpty()) add(Triple(Icons.Default.FileCopy, "Remove duplicate copies",
      "${dupCopies.size} exact copies use ${Formatters.size(dupCopies.sumOf { it.fileSizeBytes })}. Originals stay."))
    val similar = cat(FileCategory.SIMILAR).filter { !it.isOriginal }
    if (similar.isNotEmpty()) add(Triple(Icons.Default.BurstMode, "Clean similar photos",
      "${similar.size} near-identical shots (${Formatters.size(similar.sumOf { it.fileSizeBytes })}). The sharpest of each set is kept."))
    val videos = cat(FileCategory.LARGE_VIDEO)
    if (videos.isNotEmpty()) add(Triple(Icons.Default.VideoFile, "Back up large videos",
      "${videos.size} videos over 100 MB take ${Formatters.size(videos.sumOf { it.fileSizeBytes })}. Share them to Drive, then delete."))
    val wa = cat(FileCategory.WHATSAPP_MEDIA)
    if (wa.isNotEmpty()) add(Triple(Icons.Default.Forum, "Review WhatsApp media",
      "${wa.size} WhatsApp files use ${Formatters.size(wa.sumOf { it.fileSizeBytes })}. Forwards and old voice notes add up."))
    val oldShots = cat(FileCategory.SCREENSHOT).filter { StorageScanner.isSafeSuggestion(it) }
    if (oldShots.isNotEmpty()) add(Triple(Icons.Default.CleaningServices, "Clear old screenshots",
      "${oldShots.size} screenshots older than 30 days would free ${Formatters.size(oldShots.sumOf { it.fileSizeBytes })}."))
  }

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
      item { StorageTrendCard(summary) }
      item { MonthlyReportCard(summary) }
      item { AppGrowthCard(summary) }
      item { UnusedAppsCard(summary) }
      item { SpaceMapCard(allFilesAccess, onRequestAllFilesAccess) }
      item { SdCardCard(files, allFilesAccess, onRequestAllFilesAccess, onMoveToSd) }
      item { LaptopCopyCard(files, allFilesAccess, onRequestAllFilesAccess) }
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
            Text(
              text = "${Formatters.gb(summary.usedBytes)} used of ${Formatters.gb(summary.totalBytes)}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))

            InsightBarRow("Photos (${summary.photosCount})", Formatters.size(summary.photosBytes), frac(summary.photosBytes), MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(6.dp))
            InsightBarRow("Videos (${summary.videosCount})", Formatters.size(summary.videosBytes), frac(summary.videosBytes), MaterialTheme.colorScheme.secondary)
            Spacer(modifier = Modifier.height(6.dp))
            InsightBarRow("Audio", Formatters.size(summary.audioBytes), frac(summary.audioBytes), Color(0xFF4CAF50))
            if (summary.documentsBytes > 0) {
              Spacer(modifier = Modifier.height(6.dp))
              InsightBarRow("Documents & files", Formatters.size(summary.documentsBytes), frac(summary.documentsBytes), MaterialTheme.colorScheme.tertiary)
            }
            Spacer(modifier = Modifier.height(6.dp))
            InsightBarRow("Apps, system & other", Formatters.size(summary.otherBytes), frac(summary.otherBytes), Color(0xFF9E9E9E))
            if (summary.whatsappBytes > 0) {
              Spacer(modifier = Modifier.height(10.dp))
              Text(
                text = "WhatsApp media accounts for ${Formatters.size(summary.whatsappBytes)} of your photos, videos & audio.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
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
            if (!summary.hasScanned) {
              Text("Run a scan from Home to get recommendations.", style = MaterialTheme.typography.bodySmall)
            } else if (recommendations.isEmpty()) {
              Text("Your storage looks clean. Nothing to recommend right now.", style = MaterialTheme.typography.bodySmall)
            }
            recommendations.forEachIndexed { i, (icon, title, desc) ->
              if (i > 0) Spacer(modifier = Modifier.height(10.dp))
              RecommendationItem(icon = icon, title = title, desc = desc)
            }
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

/**
 * Space used over the weeks: one line, a reading a day. The headline says how much it grew;
 * touch or drag along the line to read any day.
 */
@Composable
private fun StorageTrendCard(summary: StorageSummary) {
  val context = androidx.compose.ui.platform.LocalContext.current
  val points = androidx.compose.runtime.remember(summary.freeBytes) { com.storiq.app.data.StorageTrend.history(context) }
  var range by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(30) }
  var picked by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Int?>(null) }
  val shown = points.filter { it.day > (points.lastOrNull()?.day ?: 0) - range }
  val line = MaterialTheme.colorScheme.primary
  val grid = MaterialTheme.colorScheme.outlineVariant
  val ink = MaterialTheme.colorScheme.onSurfaceVariant
  val ring = MaterialTheme.colorScheme.surface
  val dateFmt = androidx.compose.runtime.remember { java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()) }
  fun date(day: Long) = dateFmt.format(java.util.Date(com.storiq.app.data.StorageTrend.dayMillis(day)))
  Card(
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(Modifier.padding(14.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.ShowChart, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("Storage over time", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
      }
      if (points.size >= 2) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(30 to "30 days", 90 to "90 days", 190 to "6 months").forEach { (d, label) ->
          FilterChip(
            selected = range == d, onClick = { range = d; picked = null },
            label = { Text(label, fontSize = 11.sp) }, modifier = Modifier.height(32.dp)
          )
        }
      }
      if (shown.size < 2) {
        Text(
          "StorIQ notes how much space is used once a day. Come back in a few days to see the trend.",
          fontSize = 11.sp, color = ink, modifier = Modifier.padding(top = 8.dp)
        )
        return@Column
      }
      val first = shown.first()
      val last = shown.last()
      val p = picked?.let { shown.getOrNull(it) }
      val grew = last.usedBytes - first.usedBytes
      // Headline: the change over the range, or the touched day's reading.
      Text(
        if (p != null) "${Formatters.size(p.usedBytes)} used on ${date(p.day)}"
        else (if (grew >= 0) "+" else "−") + Formatters.size(kotlin.math.abs(grew)) + " since ${date(first.day)}",
        fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)
      )
      Text(
        if (p != null) "${Formatters.size((p.totalBytes - p.usedBytes).coerceAtLeast(0))} free that day"
        else "${Formatters.size(last.usedBytes)} used of ${Formatters.size(last.totalBytes)} now",
        fontSize = 11.sp, color = ink
      )
      val full = androidx.compose.runtime.remember(points) { com.storiq.app.data.StorageTrend.forecast(points) }
      if (p == null && full != null) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
          if (full <= 28) Icons.Default.Warning else Icons.Default.Schedule, null, Modifier.size(14.dp),
          tint = if (full <= 28) MaterialTheme.colorScheme.error else ink
        )
        Spacer(Modifier.width(4.dp))
        Text(
          "At this pace, full in about ${com.storiq.app.data.StorageTrend.describeDays(full)}",
          fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (full <= 28) MaterialTheme.colorScheme.error else ink
        )
      }
      val minY = shown.minOf { it.usedBytes }
      val maxY = shown.maxOf { it.usedBytes }
      val pad = ((maxY - minY) * 0.15).toLong().coerceAtLeast(256L * 1024 * 1024)
      val lo = (minY - pad).coerceAtLeast(0)
      val hi = maxY + pad
      val days = (last.day - first.day).coerceAtLeast(1)
      androidx.compose.foundation.Canvas(
        Modifier.fillMaxWidth().height(120.dp).padding(top = 10.dp)
          .touchAlong { x, w ->
            val day = first.day + ((x / w) * days).toLong()
            picked = shown.indices.minByOrNull { kotlin.math.abs(shown[it].day - day) }
          }
      ) {
        fun px(day: Long) = (day - first.day).toFloat() / days * size.width
        fun py(b: Long) = size.height - (b - lo).toFloat() / (hi - lo) * size.height
        // Recessive guides: top and bottom of the range.
        listOf(0f, size.height).forEach { y ->
          drawLine(grid, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), strokeWidth = 1f)
        }
        val path = androidx.compose.ui.graphics.Path()
        shown.forEachIndexed { i, pt -> if (i == 0) path.moveTo(px(pt.day), py(pt.usedBytes)) else path.lineTo(px(pt.day), py(pt.usedBytes)) }
        drawPath(path, line, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        val mark = p ?: last
        val c = androidx.compose.ui.geometry.Offset(px(mark.day), py(mark.usedBytes))
        if (p != null) drawLine(grid, androidx.compose.ui.geometry.Offset(c.x, 0f), androidx.compose.ui.geometry.Offset(c.x, size.height), strokeWidth = 1.dp.toPx())
        drawCircle(ring, radius = 6.dp.toPx(), center = c)
        drawCircle(line, radius = 4.dp.toPx(), center = c)
      }
      Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text(date(first.day), fontSize = 10.sp, color = ink, modifier = Modifier.weight(1f))
        Text("${Formatters.size(lo)} – ${Formatters.size(hi)}", fontSize = 10.sp, color = ink)
        Spacer(Modifier.weight(1f))
        Text(date(last.day), fontSize = 10.sp, color = ink)
      }
    }
  }
}

/** Touch or drag across the chart: reports x and the width. */
private fun Modifier.touchAlong(onX: (Float, Float) -> Unit): Modifier = this.then(
  Modifier.pointerInput(Unit) {
    awaitEachGesture {
      val down = awaitFirstDown()
      onX(down.position.x, size.width.toFloat())
      do {
        val e = awaitPointerEvent()
        e.changes.firstOrNull()?.let { if (it.pressed) { onX(it.position.x, size.width.toFloat()); it.consume() } }
      } while (e.changes.any { it.pressed })
    }
  }
)

/** Apps that gained a lot of space over the last weeks; tap one to open its page (Storage → Clear data / cache). */
@Composable
private fun AppGrowthCard(summary: StorageSummary) {
  val context = androidx.compose.ui.platform.LocalContext.current
  val access = androidx.compose.runtime.remember(summary.freeBytes) { com.storiq.app.data.AppCaches.hasUsageAccess(context) }
  var apps by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<List<com.storiq.app.data.AppGrowth.Growing>?>(null) }
  var days by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
  androidx.compose.runtime.LaunchedEffect(summary.freeBytes, access) {
    if (!access) return@LaunchedEffect
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
      com.storiq.app.data.AppGrowth.record(context)
      days = com.storiq.app.data.AppGrowth.daysRecorded(context)
      apps = com.storiq.app.data.AppGrowth.growing(context)
    }
  }
  val ink = MaterialTheme.colorScheme.onSurfaceVariant
  Card(
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(Modifier.padding(14.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.TrendingUp, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("Apps growing fast", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
      }
      val list = apps
      when {
        !access -> {
          Text("Allow Usage access so StorIQ can note each app's size once a day and warn you when one grows quickly.",
            fontSize = 11.sp, color = ink, modifier = Modifier.padding(top = 6.dp))
          androidx.compose.material3.TextButton(onClick = { com.storiq.app.data.AppCaches.requestUsageAccess(context) }) {
            Text("Allow Usage access", fontSize = 13.sp, maxLines = 1, softWrap = false)
          }
        }
        list == null -> Text("Measuring apps…", fontSize = 11.sp, color = ink, modifier = Modifier.padding(top = 6.dp))
        list.isEmpty() -> Text(
          if (days < 3) "StorIQ notes each app's size once a day. Come back in a few days."
          else "No app has grown much in the last $days days.",
          fontSize = 11.sp, color = ink, modifier = Modifier.padding(top = 6.dp)
        )
        else -> list.take(5).forEach { a ->
          Row(
            Modifier.fillMaxWidth().clickable { com.storiq.app.data.AppCaches.openAppInfo(context, a.packageName) }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(Modifier.weight(1f)) {
              Text(a.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
              Text("${Formatters.size(a.nowBytes)} now · tap to open its storage page", fontSize = 10.sp, color = ink)
            }
            Text("+${Formatters.size(a.grewBytes)} in ${a.days} ${if (a.days == 1) "day" else "days"}", fontSize = 11.sp, fontWeight = FontWeight.Bold)
          }
        }
      }
    }
  }
}
