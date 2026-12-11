package com.storiq.app

import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.ImageAnalyzer
import com.storiq.app.data.StorageScanner
import com.storiq.app.data.StorageSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupRulesTest {

  private fun item(cat: FileCategory, original: Boolean = false, confidence: Float = 1f, ageDays: Long = 0, tag: String = "") =
    FileItem(
      id = "$cat-$original-$ageDays-$tag",
      title = "x",
      category = cat,
      fileSize = "1 MB",
      fileSizeBytes = 1_000_000,
      date = "",
      confidenceScore = confidence,
      isOriginal = original,
      groupTag = tag,
      dateMillis = System.currentTimeMillis() - ageDays * 86_400_000L
    )

  @Test fun originalsAndBestShotsAreNeverSuggested() {
    assertFalse(StorageScanner.isSafeSuggestion(item(FileCategory.DUPLICATE, original = true)))
    assertFalse(StorageScanner.isSafeSuggestion(item(FileCategory.SIMILAR, original = true)))
    assertTrue(StorageScanner.isSafeSuggestion(item(FileCategory.DUPLICATE)))
    assertTrue(StorageScanner.isSafeSuggestion(item(FileCategory.SIMILAR)))
  }

  @Test fun personalMediaIsLeftToTheUser() {
    assertFalse(StorageScanner.isSafeSuggestion(item(FileCategory.WHATSAPP_MEDIA)))
    assertFalse(StorageScanner.isSafeSuggestion(item(FileCategory.LARGE_VIDEO)))
  }

  @Test fun onlyOldScreenshotsAndClearBlurAreSuggested() {
    assertFalse(StorageScanner.isSafeSuggestion(item(FileCategory.SCREENSHOT, ageDays = 3)))
    assertTrue(StorageScanner.isSafeSuggestion(item(FileCategory.SCREENSHOT, ageDays = 45)))
    // Found by ML outside the Screenshots folder: review only, however old.
    assertFalse(StorageScanner.isSafeSuggestion(item(FileCategory.SCREENSHOT, ageDays = 45, tag = StorageScanner.DETECTED_SCREENSHOT_TAG)))
    assertFalse(StorageScanner.isSafeSuggestion(item(FileCategory.BLURRY, confidence = 0.6f)))
    assertTrue(StorageScanner.isSafeSuggestion(item(FileCategory.BLURRY, confidence = 0.9f)))
  }

  @Test fun downloadsOnlySuggestInstallersAndPartials() {
    assertTrue(StorageScanner.isSafeSuggestion(item(FileCategory.DOWNLOADS_CACHE, tag = "Installer package")))
    assertTrue(StorageScanner.isSafeSuggestion(item(FileCategory.DOWNLOADS_CACHE, tag = "Incomplete download")))
    assertFalse(StorageScanner.isSafeSuggestion(item(FileCategory.DOWNLOADS_CACHE, tag = "Archive")))
  }

  @Test fun reviewOnlyCategoriesAreNeverAutoSelected() {
    listOf(FileCategory.DARK_PHOTO, FileCategory.SHORT_VIDEO, FileCategory.SCREEN_RECORDING, FileCategory.LARGE_PHOTO,
      FileCategory.OVEREXPOSED, FileCategory.LOW_RES, FileCategory.OTHER_APPS_MEDIA,
      FileCategory.DOCUMENT_PHOTO, FileCategory.MEME_TEXT, FileCategory.PRODUCT_PHOTO, FileCategory.AUDIO)
      .forEach { assertFalse(it.name, StorageScanner.isSafeSuggestion(item(it))) }
  }

  @Test fun compressionPresetsAreOrdered() {
    val l = com.storiq.app.data.CompressionLevel.LOW
    val h = com.storiq.app.data.CompressionLevel.HIGH
    assertTrue(l.imageQuality < h.imageQuality)
    assertTrue(l.videoBitrate < h.videoBitrate)
    assertTrue(l.estPhotoSaving > h.estPhotoSaving)
  }

  @Test fun healthScoreRewardsFreeSpaceAndPenalisesClutter() {
    val gb = 1_073_741_824L
    val healthy = StorageSummary(totalBytes = 128 * gb, freeBytes = 64 * gb, potentialCleanupBytes = 0)
    val cluttered = StorageSummary(totalBytes = 128 * gb, freeBytes = 4 * gb, potentialCleanupBytes = 20 * gb)
    assertEquals(100, healthy.healthScore)
    assertTrue(cluttered.healthScore < 20)
    assertEquals(64.0, healthy.usedGb, 0.01)
  }

  @Test fun formatsSizesAndDurations() {
    assertEquals("1.5 MB", Formatters.size(1_572_864))
    assertEquals("2.00 GB", Formatters.size(2_147_483_648))
    assertEquals("4:25", Formatters.duration(265_000))
    assertEquals("1:02:03", Formatters.duration(3_723_000))
  }

  @Test fun hammingDistanceCountsDifferingBits() {
    assertEquals(0, ImageAnalyzer.hamming(0x0F0FL, 0x0F0FL))
    assertEquals(4, ImageAnalyzer.hamming(0x0FL, 0x00L))
    assertEquals(64, ImageAnalyzer.hamming(0L, -1L))
  }
}
