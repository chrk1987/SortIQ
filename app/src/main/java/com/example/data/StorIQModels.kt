package com.example.data

data class StorageSummary(
  val totalGb: Double = 128.0,
  val usedGb: Double = 96.0,
  val availableGb: Double = 32.0,
  val photosCount: Int = 4250,
  val photosSizeGb: Double = 48.5,
  val videosCount: Int = 320,
  val videosSizeGb: Double = 32.0,
  val whatsappMediaSizeGb: Double = 3.4,
  val downloadsCacheSizeGb: Double = 1.8,
  val audioSizeGb: Double = 2.0,
  val documentsSizeGb: Double = 4.0,
  val otherSizeGb: Double = 9.5,
  val potentialCleanupGb: Double = 5.2
)

data class FileItem(
  val id: String,
  val title: String,
  val category: FileCategory,
  val fileSize: String,
  val fileSizeBytes: Long,
  val date: String,
  val resolution: String = "1080 x 2400",
  val duration: String = "",
  val confidenceScore: Float = 1.0f,
  val isOriginal: Boolean = false,
  val groupTag: String = "",
  var isSelected: Boolean = false
)

enum class FileCategory {
  DUPLICATE,
  SIMILAR,
  BLURRY,
  SCREENSHOT,
  LARGE_VIDEO,
  WHATSAPP_MEDIA,
  DOWNLOADS_CACHE
}

data class CleanupHistoryEntry(
  val id: String,
  val timestamp: String,
  val itemsCount: Int,
  val spaceFreed: String,
  val description: String
)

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
