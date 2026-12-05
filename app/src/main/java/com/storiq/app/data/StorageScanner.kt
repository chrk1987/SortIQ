package com.storiq.app.data

import android.Manifest
import android.app.usage.StorageStatsManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import com.storiq.app.data.db.AnalysisCacheDao
import com.storiq.app.data.db.AnalysisCacheEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

data class ScanResult(val files: List<FileItem>, val summary: StorageSummary, val optimizable: List<FileItem>)

enum class VolumeKind { INTERNAL, SD_CARD, USB }

data class StorageVolumeInfo(
  val label: String,
  val totalBytes: Long,
  val freeBytes: Long,
  val isRemovable: Boolean,
  val kind: VolumeKind = if (isRemovable) VolumeKind.SD_CARD else VolumeKind.INTERNAL,
  /** MediaStore volume name (e.g. "external_primary", "1234-ABCD"); used to attribute scanned media. */
  val mediaVolume: String? = null
)

class StorageScanner(
  private val context: Context,
  private val cacheDao: AnalysisCacheDao
) {
  private val resolver = context.contentResolver

  private data class RawMedia(
    val id: Long,
    val uri: Uri,
    val name: String,
    val size: Long,
    val dateMillis: Long,
    val dateModified: Long,
    val width: Int,
    val height: Int,
    val mime: String,
    val path: String,
    val durationMs: Long,
    val kind: Kind,
    val volume: String = ""
  ) {
    val key: String get() = uri.toString()
    val isScreenshot: Boolean
      get() = path.contains("screenshot", ignoreCase = true) || name.startsWith("Screenshot", ignoreCase = true)
    val isWhatsApp: Boolean get() = path.contains("whatsapp", ignoreCase = true)
    val isCamera: Boolean get() = path.contains("DCIM", ignoreCase = true)
    val isScreenRecording: Boolean
      get() = SCREEN_REC_HINTS.any { path.contains(it, ignoreCase = true) || name.contains(it, ignoreCase = true) }
    val isStorIQOutput: Boolean get() = path.contains("StorIQ", ignoreCase = true)
    /** Saved by another social / messaging app (matched on a whole folder name). */
    val otherApp: String?
      get() = path.split('/', '\\').firstNotNullOfOrNull { seg -> OTHER_APP_FOLDERS[seg.lowercase()] }
    val isLowRes: Boolean get() = width > 0 && height > 0 && width.toLong() * height < LOW_RES_PIXELS
  }

  private enum class Kind { IMAGE, VIDEO, AUDIO }

  // ---------------------------------------------------------------- permissions

  fun hasMediaAccess(): Boolean = mediaAccessLevel() != MediaAccess.NONE

  fun mediaAccessLevel(): MediaAccess {
    fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    return when {
      Build.VERSION.SDK_INT >= 33 && granted(Manifest.permission.READ_MEDIA_IMAGES) && granted(Manifest.permission.READ_MEDIA_VIDEO) -> MediaAccess.FULL
      Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> MediaAccess.PARTIAL
      Build.VERSION.SDK_INT < 33 && granted(Manifest.permission.READ_EXTERNAL_STORAGE) -> MediaAccess.FULL
      else -> MediaAccess.NONE
    }
  }

  fun hasAllFilesAccess(): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
    else ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

  // ---------------------------------------------------------------- device storage

  fun deviceStorage(): Pair<Long, Long> = runCatching {
    val ssm = context.getSystemService(StorageStatsManager::class.java)
    ssm.getTotalBytes(StorageManager.UUID_DEFAULT) to ssm.getFreeBytes(StorageManager.UUID_DEFAULT)
  }.getOrElse {
    val stat = StatFs(Environment.getDataDirectory().path)
    stat.totalBytes to stat.availableBytes
  }

  /** Phone storage plus any mounted SD card or USB OTG drive. */
  fun storageVolumes(): List<StorageVolumeInfo> {
    val (total, free) = deviceStorage()
    val result = mutableListOf(
      StorageVolumeInfo("Phone storage", total, free, false, VolumeKind.INTERNAL, MediaStore.VOLUME_EXTERNAL_PRIMARY)
    )
    runCatching {
      val sm = context.getSystemService(StorageManager::class.java)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        sm.storageVolumes
          .filter { it.isRemovable && it.state == Environment.MEDIA_MOUNTED }
          .forEach { vol ->
            val dir = vol.directory ?: return@forEach
            val st = StatFs(dir.path)
            val desc = vol.getDescription(context).orEmpty()
            val usb = desc.contains("usb", ignoreCase = true) || desc.contains("otg", ignoreCase = true)
            result += StorageVolumeInfo(
              label = desc.ifBlank { if (usb) "USB drive" else "SD card" },
              totalBytes = st.totalBytes,
              freeBytes = st.availableBytes,
              isRemovable = true,
              kind = if (usb) VolumeKind.USB else VolumeKind.SD_CARD,
              mediaVolume = vol.mediaStoreVolumeName
            )
          }
      } else {
        // externalMediaDirs[0] is primary; others live on removable volumes.
        context.externalMediaDirs.drop(1).filterNotNull().mapNotNull { dir ->
          generateSequence(dir) { it.parentFile }.firstOrNull { it.parentFile?.path == "/storage" }
        }.forEach { dir ->
          val st = StatFs(dir.path)
          result += StorageVolumeInfo("SD card", st.totalBytes, st.availableBytes, true, VolumeKind.SD_CARD, dir.name.lowercase())
        }
      }
    }.onFailure { Log.w(TAG, "Volume enumeration failed", it) }
    return result
  }

  // ---------------------------------------------------------------- scan

  suspend fun scan(onProgress: (ScanProgress) -> Unit): ScanResult = withContext(Dispatchers.IO) {
    onProgress(ScanProgress("Reading your media library…", 0.02f))
    val images = queryMedia(Kind.IMAGE)
    val videos = queryMedia(Kind.VIDEO)
    val audio = queryMedia(Kind.AUDIO)
    val documentsBytes = queryDocumentsBytes()
    coroutineContext.ensureActive()

    onProgress(ScanProgress("Checking Downloads for installers & archives…", 0.08f))
    val downloads = if (hasAllFilesAccess()) scanDownloads() else emptyList()

    val cache = cacheDao.all().associateBy { it.uri }.toMutableMap()
    fun cached(m: RawMedia): AnalysisCacheEntity? =
      cache[m.key]?.takeIf { it.sizeBytes == m.size && it.dateModified == m.dateModified }
    val updates = java.util.concurrent.ConcurrentHashMap<String, AnalysisCacheEntity>()
    fun entryFor(m: RawMedia) = updates[m.key] ?: cached(m) ?: AnalysisCacheEntity(m.key, m.size, m.dateModified)

    // ---- 1. exact duplicates (same size, then same content hash)
    onProgress(ScanProgress("Finding exact duplicates with SHA-256…", 0.12f))
    val visual = images + videos
    val sizeCollisions = visual.filter { it.size > 0 }.groupBy { it.kind to it.size }.values.filter { it.size > 1 }.flatten()
    val hashed = AtomicInteger()
    parallelForEach(sizeCollisions) { m ->
      val e = entryFor(m)
      if (e.contentHash == null) {
        val h = ImageAnalyzer.contentHash(resolver, m.uri, m.size)
        updates[m.key] = e.copy(contentHash = h)
      }
      val done = hashed.incrementAndGet()
      if (done % 10 == 0) onProgress(ScanProgress("Finding exact duplicates with SHA-256… ($done/${sizeCollisions.size})", 0.12f + 0.18f * done / sizeCollisions.size))
    }
    val duplicateGroups: List<List<RawMedia>> = sizeCollisions
      .mapNotNull { m -> entryFor(m).contentHash?.let { it to m } }
      .groupBy({ it.first }, { it.second })
      .values.filter { it.size > 1 }
    val duplicateIds = duplicateGroups.flatten().map { it.key }.toSet()

    // ---- 2. visual features for photos (perceptual hash + sharpness)
    val analysable = images.filter { !it.isScreenshot && it.key !in duplicateIds }
    val analysed = AtomicInteger()
    parallelForEach(analysable) { m ->
      val e = entryFor(m)
      if (e.dHash == null || e.sharpness == null || e.brightness == null) {
        val f = ImageAnalyzer.visualFeatures(resolver, m.uri)
        if (f != null) updates[m.key] = e.copy(dHash = f.dHash, sharpness = f.sharpness, brightness = f.brightness)
      }
      val done = analysed.incrementAndGet()
      if (done % 20 == 0 || done == analysable.size) {
        onProgress(ScanProgress("Analysing photo similarity & sharpness… ($done/${analysable.size})", 0.30f + 0.6f * done / analysable.size.coerceAtLeast(1)))
      }
    }

    onProgress(ScanProgress("Grouping similar shots…", 0.92f))
    // ---- 3. similar clusters: photos taken close together with near-identical dHash
    val sorted = analysable.filter { entryFor(it).dHash != null }.sortedBy { it.dateMillis }
    val similarGroups = mutableListOf<List<RawMedia>>()
    var current = mutableListOf<RawMedia>()
    for (m in sorted) {
      val anchor = current.firstOrNull()
      if (anchor != null &&
        m.dateMillis - current.last().dateMillis <= SIMILAR_WINDOW_MS &&
        ImageAnalyzer.hamming(entryFor(anchor).dHash!!, entryFor(m).dHash!!) <= SIMILAR_HAMMING
      ) {
        current.add(m)
      } else {
        if (current.size > 1) similarGroups += current
        current = mutableListOf(m)
      }
    }
    if (current.size > 1) similarGroups += current
    val similarIds = similarGroups.flatten().map { it.key }.toSet()

    // ---- 4. build categorised items (one category per file, by priority)
    val items = mutableListOf<FileItem>()
    duplicateGroups.forEachIndexed { gi, group ->
      val keep = group.sortedWith(compareByDescending<RawMedia> { it.isCamera }.thenBy { it.isWhatsApp }.thenBy { it.dateMillis }).first()
      group.forEach { m ->
        items += m.toItem(FileCategory.DUPLICATE, isOriginal = m === keep, groupTag = "Duplicate set ${gi + 1} · ${group.size} copies")
      }
    }
    similarGroups.forEachIndexed { gi, group ->
      val best = group.maxBy { entryFor(it).sharpness ?: 0.0 }
      group.forEach { m ->
        items += m.toItem(FileCategory.SIMILAR, isOriginal = m === best, groupTag = "Similar set ${gi + 1} · ${group.size} photos")
      }
    }
    val claimed = duplicateIds + similarIds
    images.filter { it.key !in claimed }.forEach { m ->
      val sharp = entryFor(m).sharpness
      val bright = entryFor(m).brightness
      when {
        m.isScreenshot -> items += m.toItem(FileCategory.SCREENSHOT, groupTag = if (isOld(m)) "Older than 30 days" else "Recent")
        // Messaging apps recompress media, so quality checks would flag them unfairly.
        m.isWhatsApp -> items += m.toItem(FileCategory.WHATSAPP_MEDIA, groupTag = "WhatsApp image")
        m.otherApp != null -> items += m.toItem(FileCategory.OTHER_APPS_MEDIA, groupTag = "${m.otherApp} image")
        bright != null && bright < DARK_THRESHOLD ->
          items += m.toItem(FileCategory.DARK_PHOTO, groupTag = "Very dark · likely accidental")
        bright != null && bright > BRIGHT_THRESHOLD ->
          items += m.toItem(FileCategory.OVEREXPOSED, groupTag = "Almost all white · overexposed")
        sharp != null && sharp < BLUR_THRESHOLD -> {
          val confidence = (0.5 + 0.5 * (1.0 - sharp / BLUR_THRESHOLD)).toFloat().coerceIn(0.5f, 0.99f)
          items += m.toItem(FileCategory.BLURRY, confidence = confidence, groupTag = "Low sharpness")
        }
        m.isLowRes && !m.isStorIQOutput ->
          items += m.toItem(FileCategory.LOW_RES, groupTag = "Under 0.3 MP · ${m.width}×${m.height}")
      }
    }
    videos.filter { it.key !in claimed }.forEach { m ->
      when {
        m.size >= LARGE_VIDEO_BYTES -> items += m.toItem(FileCategory.LARGE_VIDEO)
        m.isScreenRecording -> items += m.toItem(FileCategory.SCREEN_RECORDING, groupTag = "Screen recording")
        m.durationMs in 1..SHORT_VIDEO_MS && !m.isWhatsApp ->
          items += m.toItem(FileCategory.SHORT_VIDEO, groupTag = "Under 3 seconds · likely accidental")
        m.isWhatsApp -> items += m.toItem(FileCategory.WHATSAPP_MEDIA, groupTag = "WhatsApp video")
        m.otherApp != null -> items += m.toItem(FileCategory.OTHER_APPS_MEDIA, groupTag = "${m.otherApp} video")
      }
    }
    audio.filter { it.isWhatsApp }.forEach { m ->
      items += m.toItem(FileCategory.WHATSAPP_MEDIA, groupTag = if (m.path.contains("voice", true)) "WhatsApp voice note" else "WhatsApp audio")
    }
    items += downloads

    // ---- compression candidates (Optimize tab): sizeable photos/videos that are not already junk
    val junkIds = items.filter { isSafeSuggestion(it) }.map { it.id }.toSet()
    val optimizable = buildList {
      images.filter { !it.isStorIQOutput && it.key !in junkIds && it.mime != "image/gif" &&
        (it.size >= PHOTO_COMPRESS_MIN || (it.mime == "image/png" && it.size >= PNG_COMPRESS_MIN)) }
        .forEach { add(it.toItem(FileCategory.LARGE_PHOTO, groupTag = if (it.mime == "image/png") "PNG · convert" else "Large photo")) }
      videos.filter { !it.isStorIQOutput && it.key !in junkIds && it.size >= VIDEO_COMPRESS_MIN }
        .forEach { add(it.toItem(FileCategory.LARGE_VIDEO)) }
    }.sortedByDescending { it.fileSizeBytes }

    // ---- 5. persist analysis cache, pruning files that no longer exist
    val present = (images + videos).map { it.key }.toSet()
    cacheDao.upsertAll(updates.values.toList())
    val stale = cache.keys.filter { it !in present }
    stale.chunked(500).forEach { cacheDao.deleteByUris(it) }

    // ---- 6. summary
    val (total, free) = deviceStorage()
    val reclaimable = items.filter { isSafeSuggestion(it) }.sumOf { it.fileSizeBytes }
    val flaggedVisual = items.count { it.source == FileSource.MEDIA_STORE && isSafeSuggestion(it) && !it.mimeType.startsWith("audio/") }
    val summary = StorageSummary(
      totalBytes = total,
      freeBytes = free,
      photosCount = images.size,
      photosBytes = images.sumOf { it.size },
      videosCount = videos.size,
      videosBytes = videos.sumOf { it.size },
      audioBytes = audio.sumOf { it.size },
      documentsBytes = documentsBytes,
      whatsappBytes = (images + videos + audio).filter { it.isWhatsApp }.sumOf { it.size },
      downloadsBytes = downloads.sumOf { it.fileSizeBytes },
      potentialCleanupBytes = reclaimable,
      protectedCount = (images.size + videos.size - flaggedVisual).coerceAtLeast(0),
      mediaBytesByVolume = (images + videos + audio).groupBy { it.volume }.mapValues { (_, v) -> v.sumOf { it.size } },
      hasScanned = true,
      lastScanMillis = System.currentTimeMillis()
    )
    onProgress(ScanProgress("Scan complete!", 1f))
    // Keep duplicate/similar groups together (biggest groups first, the kept file on top); others by size.
    val grouped = setOf(FileCategory.DUPLICATE, FileCategory.SIMILAR)
    val groupBytes = items.filter { it.category in grouped }.groupBy { it.category to it.groupTag }
      .mapValues { (_, v) -> v.sumOf { it.fileSizeBytes } }
    val ordered = items.sortedWith(
      compareByDescending<FileItem> { if (it.category in grouped) groupBytes[it.category to it.groupTag] ?: 0L else it.fileSizeBytes }
        .thenBy { if (it.category in grouped) it.groupTag else "" }
        .thenByDescending { it.isOriginal }
    )
    ScanResult(ordered, summary, optimizable)
  }

  // ---------------------------------------------------------------- queries

  private fun collectionFor(kind: Kind): Uri {
    val vol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.VOLUME_EXTERNAL else "external"
    return when (kind) {
      Kind.IMAGE -> MediaStore.Images.Media.getContentUri(vol)
      Kind.VIDEO -> MediaStore.Video.Media.getContentUri(vol)
      Kind.AUDIO -> MediaStore.Audio.Media.getContentUri(vol)
    }
  }

  @Suppress("DEPRECATION")
  private fun queryMedia(kind: Kind): List<RawMedia> {
    val collection = collectionFor(kind)
    val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
    val projection = buildList {
      add(MediaStore.MediaColumns._ID)
      add(MediaStore.MediaColumns.DISPLAY_NAME)
      add(MediaStore.MediaColumns.SIZE)
      add(MediaStore.MediaColumns.DATE_MODIFIED)
      add(MediaStore.MediaColumns.DATE_ADDED)
      add(MediaStore.MediaColumns.MIME_TYPE)
      add(pathCol)
      if (kind != Kind.AUDIO) {
        add(MediaStore.MediaColumns.WIDTH)
        add(MediaStore.MediaColumns.HEIGHT)
        add(MediaStore.Images.ImageColumns.DATE_TAKEN)
      }
      if (kind != Kind.IMAGE) add(MediaStore.Video.VideoColumns.DURATION)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaStore.MediaColumns.VOLUME_NAME)
    }.toTypedArray()

    val out = ArrayList<RawMedia>()
    runCatching {
      resolver.query(collection, projection, null, null, null)?.use { c ->
        val idI = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
        val nameI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
        val sizeI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
        val modI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
        val addI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
        val mimeI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
        val pathI = c.getColumnIndexOrThrow(pathCol)
        val wI = c.getColumnIndex(MediaStore.MediaColumns.WIDTH)
        val hI = c.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
        val takenI = c.getColumnIndex(MediaStore.Images.ImageColumns.DATE_TAKEN)
        val durI = c.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)
        val volI = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) c.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME) else -1
        while (c.moveToNext()) {
          val id = c.getLong(idI)
          val modified = c.getLong(modI)
          val taken = if (takenI >= 0) c.getLong(takenI) else 0L
          val date = when {
            taken > 0 -> taken
            modified > 0 -> modified * 1000
            else -> c.getLong(addI) * 1000
          }
          out += RawMedia(
            id = id,
            uri = ContentUris.withAppendedId(collection, id),
            name = c.getString(nameI) ?: "Unnamed",
            size = c.getLong(sizeI),
            dateMillis = date,
            dateModified = modified,
            width = if (wI >= 0) c.getInt(wI) else 0,
            height = if (hI >= 0) c.getInt(hI) else 0,
            mime = c.getString(mimeI) ?: "",
            path = c.getString(pathI) ?: "",
            durationMs = if (durI >= 0) c.getLong(durI) else 0L,
            kind = kind,
            volume = if (volI >= 0) c.getString(volI).orEmpty() else MediaStore.VOLUME_EXTERNAL_PRIMARY
          )
        }
      }
    }.onFailure { Log.w(TAG, "Media query failed for $kind", it) }
    return out
  }

  private fun queryDocumentsBytes(): Long = runCatching {
    val uri = MediaStore.Files.getContentUri("external")
    resolver.query(
      uri, arrayOf(MediaStore.Files.FileColumns.SIZE),
      "${MediaStore.Files.FileColumns.MEDIA_TYPE}=? AND ${MediaStore.Files.FileColumns.MIME_TYPE} IS NOT NULL",
      arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_NONE.toString()), null
    )?.use { c ->
      var sum = 0L
      while (c.moveToNext()) sum += c.getLong(0)
      sum
    } ?: 0L
  }.getOrDefault(0L)

  @Suppress("DEPRECATION")
  private fun scanDownloads(): List<FileItem> {
    val root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    if (!root.exists()) return emptyList()
    val out = mutableListOf<FileItem>()
    root.walkTopDown().maxDepth(4).filter { it.isFile }.forEach { f ->
      val ext = f.extension.lowercase()
      val tag = when {
        ext in INSTALLER_EXT -> "Installer package"
        ext in ARCHIVE_EXT -> "Archive"
        ext in PARTIAL_EXT -> "Incomplete download"
        f.length() >= LARGE_VIDEO_BYTES && ext !in MEDIA_EXT -> "Large download"
        else -> null
      } ?: return@forEach
      out += FileItem(
        id = "file:${f.absolutePath}",
        title = f.name,
        category = FileCategory.DOWNLOADS_CACHE,
        fileSize = Formatters.size(f.length()),
        fileSizeBytes = f.length(),
        date = Formatters.date(f.lastModified()),
        dateMillis = f.lastModified(),
        groupTag = tag,
        filePath = f.absolutePath,
        uri = Uri.fromFile(f),
        mimeType = if (ext in INSTALLER_EXT) "application/vnd.android.package-archive" else "application/octet-stream",
        source = FileSource.FILE_SYSTEM
      )
    }
    return out
  }

  private fun RawMedia.toItem(
    category: FileCategory,
    isOriginal: Boolean = false,
    groupTag: String = "",
    confidence: Float = 1f
  ) = FileItem(
    id = key,
    title = name,
    category = category,
    fileSize = Formatters.size(size),
    fileSizeBytes = size,
    date = Formatters.date(dateMillis),
    resolution = if (width > 0 && height > 0) "$width x $height" else mime.substringAfter('/').uppercase(),
    duration = Formatters.duration(durationMs),
    confidenceScore = confidence,
    isOriginal = isOriginal,
    groupTag = groupTag,
    uri = uri,
    mimeType = mime,
    dateMillis = dateMillis,
    source = FileSource.MEDIA_STORE,
    width = width,
    height = height,
    durationMs = durationMs
  )

  private fun isOld(m: RawMedia) = System.currentTimeMillis() - m.dateMillis > OLD_MS

  private suspend fun <T> parallelForEach(items: List<T>, block: suspend (T) -> Unit) = coroutineScope {
    if (items.isEmpty()) return@coroutineScope
    val chunkSize = (items.size + PARALLELISM - 1) / PARALLELISM
    items.chunked(chunkSize).map { chunk ->
      async(Dispatchers.IO) {
        chunk.forEach {
          ensureActive()
          runCatching { block(it) }.onFailure { e -> Log.w(TAG, "Analysis failed", e) }
        }
      }
    }.awaitAll()
  }

  companion object {
    private const val TAG = "StorageScanner"
    private const val PARALLELISM = 4
    const val LARGE_VIDEO_BYTES = 100L * 1024 * 1024
    private const val SIMILAR_WINDOW_MS = 3 * 60 * 1000L
    private const val SIMILAR_HAMMING = 10
    // Laplacian variance on a ~256px thumbnail; median real photo ≈ 3000, so <150 is the blurriest ~0.5%.
    private const val BLUR_THRESHOLD = 150.0
    const val OLD_MS = 30L * 24 * 60 * 60 * 1000
    private const val DARK_THRESHOLD = 14.0 // mean luma 0..255
    private const val BRIGHT_THRESHOLD = 245.0 // near-white frame
    private const val LOW_RES_PIXELS = 300_000L // ≈ 640×480
    /** Folder name (lowercase) → app name shown to the user. */
    private val OTHER_APP_FOLDERS = mapOf(
      "telegram" to "Telegram", "telegram images" to "Telegram", "telegram video" to "Telegram",
      "instagram" to "Instagram", "facebook" to "Facebook", "messenger" to "Messenger",
      "snapchat" to "Snapchat", "twitter" to "X / Twitter", "sharechat" to "ShareChat",
      "moj" to "Moj", "josh" to "Josh", "signal" to "Signal", "viber" to "Viber",
      "discord" to "Discord", "threads" to "Threads", "pinterest" to "Pinterest",
      "reddit" to "Reddit", "tiktok" to "TikTok", "likee" to "Likee", "snaptube" to "Snaptube"
    )
    private const val SHORT_VIDEO_MS = 3_000L
    private const val PHOTO_COMPRESS_MIN = 1_500_000L
    private const val PNG_COMPRESS_MIN = 300_000L
    private const val VIDEO_COMPRESS_MIN = 30L * 1024 * 1024
    private val SCREEN_REC_HINTS = listOf("screenrecord", "screen record", "screen_record", "screen-record", "screencast")
    private val INSTALLER_EXT = setOf("apk", "apks", "xapk", "apkm")
    private val ARCHIVE_EXT = setOf("zip", "rar", "7z", "tar", "gz", "tgz")
    private val PARTIAL_EXT = setOf("tmp", "part", "crdownload", "download")
    private val MEDIA_EXT = setOf("mp4", "mkv", "mov", "avi", "jpg", "jpeg", "png", "heic", "webp", "mp3", "m4a")

    /** Items the app considers safe to recommend for deletion without risking memories. */
    fun isSafeSuggestion(item: FileItem): Boolean = when (item.category) {
      FileCategory.DUPLICATE, FileCategory.SIMILAR -> !item.isOriginal
      FileCategory.BLURRY -> item.confidenceScore >= 0.75f
      FileCategory.SCREENSHOT -> System.currentTimeMillis() - item.dateMillis > OLD_MS
      FileCategory.DOWNLOADS_CACHE -> item.groupTag == "Installer package" || item.groupTag == "Incomplete download"
      FileCategory.LARGE_VIDEO, FileCategory.WHATSAPP_MEDIA, FileCategory.DARK_PHOTO,
      FileCategory.SHORT_VIDEO, FileCategory.SCREEN_RECORDING, FileCategory.LARGE_PHOTO,
      FileCategory.OVEREXPOSED, FileCategory.LOW_RES, FileCategory.OTHER_APPS_MEDIA -> false
    }
  }
}

enum class MediaAccess { NONE, PARTIAL, FULL }
