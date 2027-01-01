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
  val remoteThumbnail: String? = null,
  /** For WhatsApp media: which junk bucket it falls in (null = ordinary / personal media). */
  val bucket: WhatsAppBucket? = null,
  /** Forwards: the topic StorIQ recognised ("Jewellery", "Property"…), "" when none. */
  val topic: String = "",
  /** Forwards from a seller's catalogue: the seller's mobile number, "" when none. */
  val seller: String = "",
  /** An extra copy of a forward: how many times the same picture is on the phone (0 = not a repeat). */
  val repeats: Int = 0,
  /** Where the file lives: "Phone", "SD card" or "USB drive" (empty for Drive / unknown). */
  val storage: String = "",
  /** Name of the folder the file is in (e.g. "Music", "WhatsApp Audio"); "" when unknown. */
  val folder: String = "",
  /** Photos & videos: where the file came from ("Camera", "WhatsApp", "Screenshot", "Telegram"…); "" when unknown. */
  val origin: String = "",
  /** Audio only: artist and album from the media library ("" when unknown). */
  val artist: String = "",
  val album: String = "",
  /** What a photo check measured (sharpness, brightness, grain, tilt…), for learning; NaN if none. */
  val measure: Double = Double.NaN
) {
  val isVideo: Boolean get() = mimeType.startsWith("video/")
  val isImage: Boolean get() = mimeType.startsWith("image/")
}

/**
 * Likely-junk groups inside WhatsApp media. All are review-only; a photo with a person's face is
 * never put in a bucket except [SENT_COPY] (you still have the original).
 */
enum class WhatsAppBucket(val title: String, val hint: String) {
  SENT_COPY("Sent copies", "Photos & videos you sent. Copies of camera photos are marked; the original stays in your gallery."),
  SCREENSHOTS("Shared screenshots", "Screenshots and web pages people sent you: chats, posts, payment screens, news."),
  WISHES_MEMES("Wishes & memes", "Good morning wishes, quotes, memes and other text-heavy forwards."),
  PRODUCTS("Forwards by topic", "Jewellery, sarees, cars and bikes, property, food, devotional pictures, sale ads and links, without people."),
  BATCH("Batch forwards", "Many images received within a minute or two, typical of forwarded catalogues."),
  STICKERS_GIFS("Stickers & GIFs", "WhatsApp stickers and animated GIFs."),
  SHORT_VIDEOS("Forwarded clips", "Short received videos (under a minute) without people in them."),
  REPEATS("Came more than once", "The same picture received again, in another chat or later. The clearest copy is kept out of this list."),
  OLD("Older than a year", "Received more than a year ago and not in another group."),
  OLD_VOICE("Old voice notes", "Voice messages more than 6 months old. Play one before deleting if it might matter.")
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
  OTHER_APPS_MEDIA,
  /** Photos of paper: bills, receipts, IDs, certificates, notes (found by on-device ML, any storage). */
  DOCUMENT_PHOTO,
  /** Saved memes, quotes, wishes and other text-heavy images outside the camera folder. */
  MEME_TEXT,
  /** Saved product / catalogue images (jewellery, clothes, vehicles, gadgets) without people. */
  PRODUCT_PHOTO,
  /** Songs, voice and call recordings, ringtones: browse & play (never suggested for cleanup). */
  AUDIO,
  /** Folders with nothing inside (left behind by removed apps or old downloads). */
  EMPTY_FOLDER,
  /** Non-media files of 50 MB+ untouched for 6+ months anywhere on the phone (backups, archives, PDFs…). */
  LARGE_OLD_FILE,
  /** A finger over part of the lens: a smooth skin-coloured patch from an edge or corner. */
  FINGER_PHOTO,
  /** Hazy, washed-out photos with almost no contrast (a smudged or fogged lens). */
  HAZY_PHOTO,
  /** Single camera photos where someone blinked. */
  EYES_CLOSED,
  /** Camera photos of a monitor, TV or laptop screen. */
  SCREEN_PHOTO,
  /** Accidental shots of only a floor, ceiling or wall. */
  FLOOR_SHOT,
  /** A smaller copy of a photo that is also kept at a bigger size elsewhere. */
  RESIZED_COPY,
  /** Camera videos that are almost black all through (recorded in a pocket or bag). */
  DARK_VIDEO,
  /** Screenshots of OTPs, payment confirmations and delivery updates, older than a week. */
  ONE_TIME_SHOT,
  /** A cropped or filtered version saved by an editing app, next to an original from the same moment. */
  EDITED_COPY,
  /** The same video saved twice in different quality (e.g. a camera video and WhatsApp's copy). */
  VIDEO_COPY,
  /** Long camera videos with blank (dark or covered) seconds at the start or end. */
  TRIM_VIDEO,
  /** Camera videos out of focus or shaken all the way through. */
  BLURRY_VIDEO,
  /** Files apps keep in hidden folders under Android/media (not shown in the gallery). */
  HIDDEN_APP_MEDIA,
  /** The gallery's thumbnail cache folders (DCIM/.thumbnails): rebuilt when needed, safe to empty. */
  THUMB_CACHE,
  /** Any file on the phone, listed in All files (never a cleanup suggestion by itself). */
  ALL_FILES,
  /** Photos of Aadhaar, PAN, passports, licences or bank cards: better kept in the private vault. */
  ID_PHOTO,
  /** Train, bus, flight or event tickets whose date has passed. */
  EXPIRED_TICKET,
  /** Camera photos whose horizon or walls lean: a straightened copy can be saved. */
  TILTED_PHOTO,
  /** Dark camera photos full of grain (noise). */
  GRAINY_PHOTO,
  /** WhatsApp's older daily chat backups (the newest one is kept). */
  OLD_CHAT_BACKUP,
  /** Folders under Android/media or Android/obb left by apps that were uninstalled. */
  APP_LEFTOVER,
  /** Files that can't be used: 0 bytes, saves that never finished, photos and videos that won't open. */
  BROKEN_FILE,
  /** RAW photos (.dng…) saved next to a JPG of the same shot: the JPG stays. */
  RAW_PAIR,
  /** Lyric cards, song clips, trip videos and year cards StorIQ made more than a month ago. */
  STORIQ_OUTPUT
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
  WEBP("WebP (smaller)", "image/webp", "webp"),
  /** Android 9+ with a hardware HEVC encoder; about 40% smaller than JPEG. */
  HEIC("HEIC (smallest)", "image/heic", "heic")
}

data class CleanupHistoryEntry(
  val id: String,
  val timestamp: String,
  val itemsCount: Int,
  val spaceFreed: String,
  val description: String,
  val bytesFreed: Long = 0L,
  val timestampMillis: Long = 0L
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
  AMETHYST("Midnight Amethyst"),
  MONOCHROME("Black & White")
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
