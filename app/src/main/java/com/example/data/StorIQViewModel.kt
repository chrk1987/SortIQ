package com.example.data

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class StorIQViewModel : ViewModel() {

  private val _storageSummary = MutableStateFlow(StorageSummary())
  val storageSummary: StateFlow<StorageSummary> = _storageSummary.asStateFlow()

  private val _files = MutableStateFlow(getInitialMockFiles())
  val files: StateFlow<List<FileItem>> = _files.asStateFlow()

  private val _cleanupHistory = MutableStateFlow(
    listOf(
      CleanupHistoryEntry(
        id = "h1",
        timestamp = "Yesterday, 4:15 PM",
        itemsCount = 14,
        spaceFreed = "1.2 GB",
        description = "Cleaned duplicate selfies & old screenshots"
      )
    )
  )
  val cleanupHistory: StateFlow<List<CleanupHistoryEntry>> = _cleanupHistory.asStateFlow()

  private val _isScanning = MutableStateFlow(false)
  val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

  private val _scanCompleted = MutableStateFlow(false)
  val scanCompleted: StateFlow<Boolean> = _scanCompleted.asStateFlow()

  private val _themeMode = MutableStateFlow(AppThemeMode.SYSTEM)
  val themeMode: StateFlow<AppThemeMode> = _themeMode.asStateFlow()

  private val _colorTheme = MutableStateFlow(AppColorTheme.SUNSET)
  val colorTheme: StateFlow<AppColorTheme> = _colorTheme.asStateFlow()

  private val _language = MutableStateFlow(AppLanguage.ENGLISH)
  val language: StateFlow<AppLanguage> = _language.asStateFlow()

  private val _isPremium = MutableStateFlow(false)
  val isPremium: StateFlow<Boolean> = _isPremium.asStateFlow()

  fun setThemeMode(mode: AppThemeMode) {
    _themeMode.value = mode
  }

  fun setColorTheme(theme: AppColorTheme) {
    _colorTheme.value = theme
  }

  fun setLanguage(lang: AppLanguage) {
    _language.value = lang
  }

  fun upgradeToPremium() {
    _isPremium.value = true
  }

  fun startScan() {
    _isScanning.value = true
    _scanCompleted.value = false
  }

  fun finishScan() {
    _isScanning.value = false
    _scanCompleted.value = true
  }

  fun toggleFileSelection(fileId: String) {
    _files.update { list ->
      list.map { if (it.id == fileId) it.copy(isSelected = !it.isSelected) else it }
    }
  }

  fun selectAllInCategory(category: FileCategory, select: Boolean) {
    _files.update { list ->
      list.map { if (it.category == category) it.copy(isSelected = select) else it }
    }
  }

  fun applyAi10GbPlan() {
    _files.update { list ->
      list.map { item ->
        val shouldSelect = (!item.isOriginal && (item.category == FileCategory.DUPLICATE || item.category == FileCategory.SIMILAR)) ||
            item.category == FileCategory.WHATSAPP_MEDIA ||
            item.category == FileCategory.DOWNLOADS_CACHE ||
            item.id == "vid_1" // Heavy 4K vacation video
        item.copy(isSelected = shouldSelect)
      }
    }
  }

  fun executeCleanup(selectedIds: List<String>) {
    if (selectedIds.isEmpty()) return
    
    val cleanedFiles = _files.value.filter { selectedIds.contains(it.id) }
    val freedBytes = cleanedFiles.sumOf { it.fileSizeBytes }
    val freedGb = freedBytes.toDouble() / (1024 * 1024 * 1024)
    val freedMbStr = if (freedGb >= 1.0) String.format("%.1f GB", freedGb) else "${freedBytes / (1024 * 1024)} MB"

    // Remove cleaned files from active list
    _files.update { list -> list.filter { !selectedIds.contains(it.id) } }

    // Update storage summary
    _storageSummary.update { current ->
      val newUsed = maxOf(0.0, current.usedGb - freedGb)
      val newAvailable = current.totalGb - newUsed
      val newPotential = maxOf(0.0, current.potentialCleanupGb - freedGb)
      current.copy(
        usedGb = newUsed,
        availableGb = newAvailable,
        potentialCleanupGb = newPotential
      )
    }

    // Add cleanup history entry
    val newEntry = CleanupHistoryEntry(
      id = "h_${System.currentTimeMillis()}",
      timestamp = "Just now",
      itemsCount = cleanedFiles.size,
      spaceFreed = freedMbStr,
      description = "Cleaned ${cleanedFiles.size} selected redundant files"
    )
    _cleanupHistory.update { listOf(newEntry) + it }
  }

  companion object {
    private fun getInitialMockFiles(): List<FileItem> {
      return listOf(
        // Duplicates
        FileItem(
          id = "dup_1",
          title = "IMG_20261112_092104.jpg",
          category = FileCategory.DUPLICATE,
          fileSize = "14.2 MB",
          fileSizeBytes = 14200000,
          date = "12 Nov 2026",
          resolution = "4000 x 3000",
          isOriginal = true,
          groupTag = "Group A (Sunset Selfie)"
        ),
        FileItem(
          id = "dup_2",
          title = "IMG_20261112_092108.jpg",
          category = FileCategory.DUPLICATE,
          fileSize = "14.1 MB",
          fileSizeBytes = 14100000,
          date = "12 Nov 2026",
          resolution = "4000 x 3000",
          isOriginal = false,
          groupTag = "Group A (Sunset Selfie)"
        ),
        FileItem(
          id = "dup_3",
          title = "Receipt_Cafe_Copy.jpg",
          category = FileCategory.DUPLICATE,
          fileSize = "8.5 MB",
          fileSizeBytes = 8500000,
          date = "28 Oct 2026",
          resolution = "3024 x 4032",
          isOriginal = true,
          groupTag = "Group B (Cafe Receipt)"
        ),
        FileItem(
          id = "dup_4",
          title = "Receipt_Cafe_Copy(1).jpg",
          category = FileCategory.DUPLICATE,
          fileSize = "8.5 MB",
          fileSizeBytes = 8500000,
          date = "28 Oct 2026",
          resolution = "3024 x 4032",
          isOriginal = false,
          groupTag = "Group B (Cafe Receipt)"
        ),

        // Similar
        FileItem(
          id = "sim_1",
          title = "Birthday_Cake_Burst_01.jpg",
          category = FileCategory.SIMILAR,
          fileSize = "12.0 MB",
          fileSizeBytes = 12000000,
          date = "15 Nov 2026",
          resolution = "4000 x 3000",
          isOriginal = true,
          groupTag = "Burst Shot (Birthday)"
        ),
        FileItem(
          id = "sim_2",
          title = "Birthday_Cake_Burst_02.jpg",
          category = FileCategory.SIMILAR,
          fileSize = "11.8 MB",
          fileSizeBytes = 11800000,
          date = "15 Nov 2026",
          resolution = "4000 x 3000",
          isOriginal = false,
          groupTag = "Burst Shot (Birthday)"
        ),
        FileItem(
          id = "sim_3",
          title = "Birthday_Cake_Burst_03.jpg",
          category = FileCategory.SIMILAR,
          fileSize = "12.1 MB",
          fileSizeBytes = 12100000,
          date = "15 Nov 2026",
          resolution = "4000 x 3000",
          isOriginal = false,
          groupTag = "Burst Shot (Birthday)"
        ),

        // Blurry
        FileItem(
          id = "blur_1",
          title = "Night_Street_Blur.jpg",
          category = FileCategory.BLURRY,
          fileSize = "9.4 MB",
          fileSizeBytes = 9400000,
          date = "02 Dec 2026",
          confidenceScore = 0.94f,
          groupTag = "Motion Blur"
        ),
        FileItem(
          id = "blur_2",
          title = "Dog_Running_Out_Of_Focus.jpg",
          category = FileCategory.BLURRY,
          fileSize = "11.2 MB",
          fileSizeBytes = 11200000,
          date = "20 Nov 2026",
          confidenceScore = 0.88f,
          groupTag = "Out of Focus"
        ),

        // Screenshots
        FileItem(
          id = "scr_1",
          title = "Screenshot_20261201_1030.png",
          category = FileCategory.SCREENSHOT,
          fileSize = "2.4 MB",
          fileSizeBytes = 2400000,
          date = "01 Dec 2026",
          groupTag = "Old Screenshots"
        ),
        FileItem(
          id = "scr_2",
          title = "Screenshot_20261125_1845.png",
          category = FileCategory.SCREENSHOT,
          fileSize = "3.1 MB",
          fileSizeBytes = 3100000,
          date = "25 Nov 2026",
          groupTag = "Old Screenshots"
        ),
        FileItem(
          id = "scr_3",
          title = "Screenshot_20261118_1412.png",
          category = FileCategory.SCREENSHOT,
          fileSize = "1.9 MB",
          fileSizeBytes = 1900000,
          date = "18 Nov 2026",
          groupTag = "Old Screenshots"
        ),

        // Large Videos
        FileItem(
          id = "vid_1",
          title = "VID_20261014_Vacation_Beach.mp4",
          category = FileCategory.LARGE_VIDEO,
          fileSize = "1.4 GB",
          fileSizeBytes = 1400000000L,
          date = "14 Oct 2026",
          resolution = "3840 x 2160 (4K)",
          duration = "4:25"
        ),
        FileItem(
          id = "vid_2",
          title = "WhatsApp_Video_2026-11-05.mp4",
          category = FileCategory.LARGE_VIDEO,
          fileSize = "450 MB",
          fileSizeBytes = 450000000L,
          date = "05 Nov 2026",
          resolution = "1280 x 720 (HD)",
          duration = "2:10"
        ),
        FileItem(
          id = "vid_3",
          title = "ScreenRecord_GamePlay_01.mp4",
          category = FileCategory.LARGE_VIDEO,
          fileSize = "890 MB",
          fileSizeBytes = 890000000L,
          date = "22 Nov 2026",
          resolution = "1920 x 1080 (FHD)",
          duration = "6:40"
        ),

        // WhatsApp Media (Forwarded Memes & Greetings)
        FileItem(
          id = "wa_1",
          title = "WA_IMG_GoodMorning_Sun.jpg",
          category = FileCategory.WHATSAPP_MEDIA,
          fileSize = "4.2 MB",
          fileSizeBytes = 4200000L,
          date = "Yesterday",
          resolution = "1080 x 1920",
          groupTag = "WhatsApp Forward (Greetings)"
        ),
        FileItem(
          id = "wa_2",
          title = "WA_IMG_Festival_Greeting_2026.jpg",
          category = FileCategory.WHATSAPP_MEDIA,
          fileSize = "5.8 MB",
          fileSizeBytes = 5800000L,
          date = "01 Dec 2026",
          resolution = "1080 x 1350",
          groupTag = "WhatsApp Forward (Festival)"
        ),
        FileItem(
          id = "wa_3",
          title = "WA_MEME_Cricket_Funny_Clip.mp4",
          category = FileCategory.WHATSAPP_MEDIA,
          fileSize = "28.5 MB",
          fileSizeBytes = 28500000L,
          date = "28 Nov 2026",
          resolution = "720 x 1280",
          duration = "0:45",
          groupTag = "WhatsApp Video Meme"
        ),
        FileItem(
          id = "wa_4",
          title = "WA_Voice_Note_0842.opus",
          category = FileCategory.WHATSAPP_MEDIA,
          fileSize = "1.8 MB",
          fileSizeBytes = 1800000L,
          date = "15 Nov 2026",
          groupTag = "Old WhatsApp Voice Note"
        ),

        // Downloads & APK Cache
        FileItem(
          id = "apk_1",
          title = "OldAppInstaller_v2.1.apk",
          category = FileCategory.DOWNLOADS_CACHE,
          fileSize = "85.2 MB",
          fileSizeBytes = 85200000L,
          date = "10 Oct 2026",
          groupTag = "Unused APK Installer"
        ),
        FileItem(
          id = "apk_2",
          title = "OfflineMapPackage_Hyd.zip",
          category = FileCategory.DOWNLOADS_CACHE,
          fileSize = "120.0 MB",
          fileSizeBytes = 120000000L,
          date = "04 Sep 2026",
          groupTag = "Old Download Archive"
        )
      )
    }
  }
}
