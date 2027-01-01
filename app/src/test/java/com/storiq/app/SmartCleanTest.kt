package com.storiq.app

import com.storiq.app.data.CleanLearning
import com.storiq.app.data.CleanupReminder
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.StorageScanner
import com.storiq.app.data.WhatsAppBucket
import com.storiq.app.ui.screens.SwipeDecisions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SmartCleanTest {
  @get:Rule val tmp = TemporaryFolder()
  private val now = 1_800_000_000_000L
  private val day = 24L * 3600_000

  private fun item(cat: FileCategory, ageDays: Int = 40, bucket: WhatsAppBucket? = null, original: Boolean = false, id: String = "$cat$ageDays$bucket$original") =
    FileItem(id = id, title = "x", category = cat, fileSize = "", fileSizeBytes = 1_000_000, date = "",
      dateMillis = now - ageDays * day, bucket = bucket, isOriginal = original, mimeType = "image/jpeg")

  private fun bytesFile(name: String, vararg b: Int): File = tmp.newFile(name).apply { writeBytes(ByteArray(b.size) { b[it].toByte() } + ByteArray(20)) }

  @Test fun headersTellBrokenFromRealPictures() {
    assertFalse(StorageScanner.wontOpen(bytesFile("ok.jpg", 0xFF, 0xD8, 0xFF, 0xE0)))
    assertFalse("PNG saved as .jpg still opens", StorageScanner.wontOpen(bytesFile("png.jpg", 0x89, 'P'.code, 'N'.code, 'G'.code)))
    assertFalse(StorageScanner.wontOpen(bytesFile("clip.mp4", 0, 0, 0, 0x18, 'f'.code, 't'.code, 'y'.code, 'p'.code)))
    assertTrue("all zeros", StorageScanner.wontOpen(bytesFile("zero.jpg", 0, 0, 0, 0)))
    assertTrue("a web page saved as a photo", StorageScanner.wontOpen(tmp.newFile("page.jpg").apply { writeText("<!DOCTYPE html><html>") }))
    assertTrue("too short", StorageScanner.wontOpen(tmp.newFile("cut.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }))
    assertFalse("not a photo or video: not judged", StorageScanner.wontOpen(tmp.newFile("notes.txt").apply { writeText("hello there") }))
  }

  @Test fun rawPhotosWithAJpgOfTheSameShot() {
    val root = tmp.newFolder("phone")
    val cam = File(root, "DCIM/Camera").apply { mkdirs() }
    listOf("20260101_101010.dng", "20260101_101010.jpg", "alone.dng",
      "PXL_20260102_111111111.RAW-02.ORIGINAL.dng", "PXL_20260102_111111111.RAW-01.MP.COVER.jpg").forEach { File(cam, it).writeText("x") }
    assertEquals(setOf("20260101_101010.dng", "PXL_20260102_111111111.RAW-02.ORIGINAL.dng"), StorageScanner.rawPairs(root).map { it.name }.toSet())
  }

  @Test fun onlyStorIQsOwnMadeFilesAndOnlyOldOnes() {
    val root = tmp.newFolder("phone2")
    val pics = File(root, "Pictures/StorIQ").apply { mkdirs() }
    val movies = File(root, "Movies/StorIQ").apply { mkdirs() }
    val old = System.currentTimeMillis() - 60 * day
    fun f(dir: File, name: String, time: Long = old) = File(dir, name).apply { writeText("x"); setLastModified(time) }
    f(pics, "Lyrics - Song - 1767225600.png")
    f(pics, "IMG_20250101.jpg") // a smaller copy of your photo: never listed
    f(movies, "Trip - Goa - 1767225600.mp4")
    f(movies, "Song (my video) - 1767225600.mp4") // your sing video: kept out
    f(movies, "Clip - New - 1767225600.mp4", time = System.currentTimeMillis()) // too new
    val found = StorageScanner.storiqOutputs(root, System.currentTimeMillis()).associate { it.first.name to it.second }
    assertEquals(setOf("Lyrics - Song - 1767225600.png", "Trip - Goa - 1767225600.mp4"), found.keys)
    assertEquals("Made by StorIQ · Trip videos", found["Trip - Goa - 1767225600.mp4"])
  }

  @Test fun unfinishedSavesOlderThanTwoDays() {
    val root = tmp.newFolder("phone3")
    val dir = File(root, "DCIM/Camera").apply { mkdirs() }
    val t = System.currentTimeMillis()
    File(dir, ".pending-1700000000-IMG.jpg").apply { writeText("x"); setLastModified(t - 5 * day) }
    File(dir, ".pending-1800000000-NEW.jpg").apply { writeText("x"); setLastModified(t) }
    assertEquals(listOf(".pending-1700000000-IMG.jpg"), StorageScanner.findPendingLeftovers(root, t).map { it.name })
  }

  @Test fun learnsOnlySafeKindsInBulk() {
    assertEquals("wa_wishes", CleanLearning.kindOf(item(FileCategory.WHATSAPP_MEDIA, bucket = WhatsAppBucket.WISHES_MEMES)))
    assertNull("your sent copies are never learned", CleanLearning.kindOf(item(FileCategory.WHATSAPP_MEDIA, bucket = WhatsAppBucket.SENT_COPY)))
    assertNull("the original of duplicates is never learned", CleanLearning.kindOf(item(FileCategory.DUPLICATE, original = true)))
    assertNull(CleanLearning.kindOf(item(FileCategory.LARGE_VIDEO)))
    val four = (1..4).map { item(FileCategory.SCREENSHOT, id = "s$it") }
    assertTrue("fewer than five is not a habit", CleanLearning.kindsCleared(four).isEmpty())
    assertEquals(setOf("screenshots"), CleanLearning.kindsCleared(four + item(FileCategory.SCREENSHOT, id = "s5")))
  }

  @Test fun learnedCleanTouchesOnlyMonthOldFilesOfChosenKinds() {
    val rules = setOf("screenshots")
    assertTrue(CleanLearning.cleanable(item(FileCategory.SCREENSHOT, 40), rules, now))
    assertFalse(CleanLearning.cleanable(item(FileCategory.SCREENSHOT, 10), rules, now))
    assertFalse(CleanLearning.cleanable(item(FileCategory.MEME_TEXT, 40), rules, now))
    assertFalse(CleanLearning.cleanable(item(FileCategory.SCREENSHOT, 40), emptySet(), now))
  }

  @Test fun weeksJunkForSwiping() {
    val files = listOf(
      item(FileCategory.SCREENSHOT, 1), item(FileCategory.SCREENSHOT, 20),
      item(FileCategory.WHATSAPP_MEDIA, 2, WhatsAppBucket.SENT_COPY),
      item(FileCategory.DUPLICATE, 3, original = true), item(FileCategory.DUPLICATE, 3)
    )
    val week = CleanupReminder.weekItems(files, now)
    assertEquals(listOf(FileCategory.SCREENSHOT, FileCategory.DUPLICATE), week.map { it.category })
    assertFalse(week.any { it.isOriginal })
  }

  @Test fun swipeDecisionsKeepOrderAndSize() {
    val a = item(FileCategory.SCREENSHOT, id = "a"); val b = item(FileCategory.SCREENSHOT, id = "b"); val c = item(FileCategory.SCREENSHOT, id = "c")
    assertEquals(listOf("a", "c"), SwipeDecisions.toDelete(listOf(a, b, c), setOf("c", "a")).map { it.id })
    assertEquals(2_000_000L, SwipeDecisions.bytes(listOf(a, b, c), setOf("a", "c")))
  }
}
