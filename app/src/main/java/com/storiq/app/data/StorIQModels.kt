package com.storiq.app.data

import android.net.Uri

/** Device storage snapshot plus the result of the last media analysis. All sizes in bytes. */
data class StorageSummary(
  val totalBytes: Long = 0L,
  val freeBytes: Long = 0L,
  val photosCount: Int = 0,
  val photosBytes: Long = 0L,
  val videosCount: Int = 0,
  val videosBytes: Long = 0L,
  val audioBytes: Long = 0L,
  val documentsBytes: Long = 0L,
  val whatsappBytes: Long = 0L,
  val downloadsBytes: Long = 0L,
  val potentialCleanupBytes: Long = 0L,
  val protectedCount: Int = 0,
  /** Scanned photo/video/audio bytes per MediaStore volume (phone, SD card, USB drive). */
  val mediaBytesByVolume: Map<String, Long> = emptyMap(),
  val hasScanned: Boolean = false,
  val lastScanMillis: Long = 0L
) {
  val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0L)
  val otherBytes: Long
    get() = (usedBytes - photosBytes - videosBytes - audioBytes - documentsBytes).coerceAtLeast(0L)
  val usedFraction: Float get() = if (totalBytes > 0) usedBytes.toFloat() / totalBytes else 0f

  // GB helpers used by the UI (rounded to 1 decimal).
  val totalGb: Double get() = gb(totalBytes)
  val usedGb: Double get() = gb(usedBytes)
  val availableGb: Double get() = gb(freeBytes)
  val potentialCleanupGb: Double get() = gb(potentialCleanupBytes)

  /** 0..100. Rewards free space and penalises reclaimable clutter. */
  val healthScore: Int
    get() {
      if (totalBytes <= 0) return 0
      val freeRatio = freeBytes.toDouble() / totalBytes
      val freePoints = (freeRatio / 0.25).coerceAtMost(1.0) * 60.0
      val clutterRatio = potentialCleanupBytes.toDouble() / (totalBytes * 0.05)
      val clutterPoints = (1.0 - clutterRatio.coerceAtMost(1.0)) * 40.0
      return (freePoints + clutterPoints).toInt().coerceIn(0, 100)
    }

  val healthLabel: String
    get() = when {
      healthScore >= 80 -> "Excellent"
      healthScore >= 60 -> "Good"
      healthScore >= 40 -> "Fair"
      else -> "Needs care"
    }

  private fun gb(bytes: Long): Double = Math.round(bytes / 1_073_741_824.0 * 10.0) / 10.0
}

enum class FileSource { MEDIA_STORE, FILE_SYSTEM, GOOGLE_DRIVE }

data class FileItem(
  val id: String,
  val title: String,
  val category: FileCategory,
  val fileSize: String,
  val fileSizeBytes: Long,
  val date: String,
  val resolution: String = "",
  val duration: String = "",
  val confidenceScore: Float = 1.0f,
  val isOriginal: Boolean = false,
  val groupTag: String = "",
  val isSelected: Boolean = false,
  val uri: Uri? = null,
  val filePath: String? = null,
  val mimeType: String = "",
  val dateMillis: Long = 0L,
  val source: FileSource = FileSource.MEDIA_STORE,
  val width: Int = 0,
  val height: Int = 0,
  val durationMs: Long = 0L,
  /** Google Drive file id (source == GOOGLE_DRIVE). */
  val remoteId: String? = null,
  /** Authenticated thumbnail URL for remote files. */
  val remoteThumbnail: String? = null
) {
  val isVideo: Boolean get() = mimeType.startsWith("video/")
  val isImage: Boolean get() = mimeType.startsWith("image/")
}

enum class FileCategory {
  DUPLICATE,
  SIMILAR,
  BLURRY,
  SCREENSHOT,
  LARGE_VIDEO,
  WHATSAPP_MEDIA,
  DOWNLOADS_CACHE,
  /** Very dark images: pocket shots, lens covered, accidental captures. */
  DARK_PHOTO,
  /** Videos of 3 seconds or less: accidental recordings. */
  SHORT_VIDEO,
  /** Screen recordings. */
  SCREEN_RECORDING,
  /** Large photos on Google Drive (Drive-only bucket). */
  LARGE_PHOTO,
  /** Almost entirely white / blown-out photos: flash glare, accidental shots at bright light. */
  OVEREXPOSED,
  /** Tiny images (under ~0.3 MP): thumbnails, saved web images, old low-quality pictures. */
  LOW_RES,
  /** Photos & videos saved by Telegram, Instagram, Facebook, Snapchat and similar apps. */
  OTHER_APPS_MEDIA
}

/** Quality presets for photo/video compression. */
enum class CompressionLevel(
  val displayName: String,
  val description: String,
  val imageQuality: Int,
  val maxImageEdge: Int,
  val videoHeight: Int,
  val videoBitrate: Int,
  /** Rough fraction of a photo's size saved; used only for estimates. */
  val estPhotoSaving: Double
) {
  LOW("Low", "Smallest files · 1600 px photos · 480p video", 60, 1600, 480, 1_200_000, 0.80),
  MEDIUM("Medium", "Balanced · 2560 px photos · 720p video", 75, 2560, 720, 2_500_000, 0.60),
  HIGH("High", "Near-original · 4096 px photos · 1080p video", 88, 4096, 1080, 5_000_000, 0.35)
}

enum class OutputImageFormat(val displayName: String, val mime: String, val ext: String) {
  JPEG("JPEG (most compatible)", "image/jpeg", "jpg"),
  WEBP("WebP (smaller)", "image/webp", "webp")
}

data class CleanupHistoryEntry(
  val id: String,
  val timestamp: String,
  val itemsCount: Int,
  val spaceFreed: String,
  val description: String
)

data class ScanProgress(val stage: String, val fraction: Float)

data class OptimizeProgress(val label: String, val done: Int, val total: Int, val fraction: Float)

enum class AppThemeMode {
  SYSTEM, LIGHT, DARK
}

enum class AppColorTheme(val displayName: String) {
  INDIGO("StorIQ Indigo"),
  OCEAN("Ocean Blue"),
  EMERALD("Emerald Forest"),
  SUNSET("Sunset Amber"),
  AMETHYST("Midnight Amethyst")
}

enum class AppLanguage(val code: String, val displayName: String) {
  ENGLISH("en", "English"),
  TELUGU("te", "తెలుగు"),
  HINDI("hi", "हिन्दी")
}

object Formatters {
  fun size(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> String.format(java.util.Locale.US, "%.2f GB", bytes / 1_073_741_824.0)
    bytes >= 1_048_576L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1_048_576.0)
    bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
  }

  fun gb(bytes: Long): String = String.format(java.util.Locale.US, "%.1f GB", bytes / 1_073_741_824.0)

  private val dateFmt = java.text.SimpleDateFormat("dd MMM yyyy", java.util.Locale.getDefault())
  private val dateTimeFmt = java.text.SimpleDateFormat("dd MMM yyyy, h:mm a", java.util.Locale.getDefault())

  fun date(millis: Long): String = if (millis <= 0) "" else synchronized(dateFmt) { dateFmt.format(java.util.Date(millis)) }
  fun dateTime(millis: Long): String = synchronized(dateTimeFmt) { dateTimeFmt.format(java.util.Date(millis)) }

  fun duration(ms: Long): String {
    if (ms <= 0) return ""
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(java.util.Locale.US, "%d:%02d", m, s)
  }
}
