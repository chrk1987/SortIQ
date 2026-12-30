package com.storiq.app

import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.PhoneBrowser
import com.storiq.app.data.ScreenshotApps
import com.storiq.app.data.SpaceGoal
import com.storiq.app.data.TripVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NineteenthListTest {
  @get:Rule val tmp = TemporaryFolder()

  private fun file(id: String, category: FileCategory, mb: Long, original: Boolean = false, confidence: Float = 1f) =
    FileItem(id = id, title = "$id.jpg", category = category, fileSize = "", fileSizeBytes = mb * 1_000_000, date = "",
      isOriginal = original, confidenceScore = confidence)

  @Test fun goalTakesSafeFilesFirstBiggestFirst() {
    val files = listOf(
      file("thumbs", FileCategory.THUMB_CACHE, 300),
      file("copySmall", FileCategory.DUPLICATE, 100),
      file("copyBig", FileCategory.DUPLICATE, 400),
      file("dark", FileCategory.DARK_PHOTO, 900)
    )
    val p = SpaceGoal.pick(files, 500_000_000)
    assertEquals(listOf("thumbs", "copyBig"), p.items.map { it.id })
    assertTrue(p.reached)
    assertEquals(0, p.extra)
  }

  @Test fun goalOnlyReachesForLikelyFilesWhenShort() {
    val files = listOf(
      file("thumbs", FileCategory.THUMB_CACHE, 100),
      file("dark", FileCategory.DARK_PHOTO, 300),
      file("darkKept", FileCategory.DARK_PHOTO, 800, original = true)
    )
    val p = SpaceGoal.pick(files, 1_000_000_000)
    assertEquals(listOf("thumbs", "dark"), p.items.map { it.id })
    assertFalse(p.reached)
    assertEquals(1, p.extra)
  }

  @Test fun goalNeverPicksOriginalsOrUnsureBlur() {
    val files = listOf(
      file("orig", FileCategory.DUPLICATE, 500, original = true),
      file("unsure", FileCategory.BLURRY, 500, confidence = 0.4f)
    )
    assertEquals(0L, SpaceGoal.most(files))
  }

  @Test fun screenshotAppIsReadFromTheName() {
    assertEquals("com.whatsapp", ScreenshotApps.rawApp("Screenshot_20240101-101010_com.whatsapp.jpg"))
    assertEquals("WhatsApp", ScreenshotApps.rawApp("Screenshot_20240101-101010_WhatsApp.jpg"))
    val hash = ScreenshotApps.md5("com.whatsapp")
    assertEquals(hash, ScreenshotApps.rawApp("Screenshot_2024-01-01-10-10-10-12_$hash.jpg"))
    assertNull(ScreenshotApps.rawApp("Screenshot_20240101-101010.png"))
    assertNull(ScreenshotApps.rawApp("IMG_20240101_101010.jpg"))
  }

  @Test fun md5MatchesKnownValue() {
    assertEquals("5d41402abc4b2a76b9719d911017c592", ScreenshotApps.md5("hello"))
  }

  @Test fun appNameIsGuessedFromItsId() {
    assertEquals("Chrome", ScreenshotApps.guessName("com.android.chrome"))
    assertEquals("Whatsapp", ScreenshotApps.guessName("com.whatsapp"))
    assertEquals("Instagram", ScreenshotApps.guessName("com.instagram.android"))
  }

  @Test fun laptopBrowsingStaysInsideSharedStorage() {
    val base = tmp.newFolder("storage").canonicalFile
    assertEquals(base, PhoneBrowser.resolve(base, ""))
    assertNotNull(PhoneBrowser.resolve(base, "DCIM/Camera"))
    assertNull(PhoneBrowser.resolve(base, "../secret"))
    assertNull(PhoneBrowser.resolve(base, "DCIM/../../secret"))
    assertNull(PhoneBrowser.resolve(base, "Android/data/com.bank"))
    assertNull(PhoneBrowser.resolve(base, "android/OBB/game"))
    assertNotNull(PhoneBrowser.resolve(base, "Android/media"))
  }

  @Test fun tripSlidesAreSpreadEvenly() {
    val all = (1..100).toList()
    val s = TripVideo.spread(all, 5)
    assertEquals(5, s.size)
    assertEquals(1, s.first()); assertEquals(100, s.last())
    assertEquals(s.sorted(), s)
    assertEquals(listOf(1, 2, 3), TripVideo.spread(listOf(1, 2, 3), 24))
    assertEquals(listOf(1), TripVideo.spread(all, 1))
  }
}
