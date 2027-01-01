package com.storiq.app

import com.storiq.app.data.FileCategory
import com.storiq.app.data.PhoneBrowser
import com.storiq.app.data.StorageScanner
import com.storiq.app.data.audio.YouTubeLyrics
import com.storiq.app.ui.screens.EverythingSearch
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
class TwentiethListTest {
  @get:Rule val tmp = TemporaryFolder()

  private fun file(root: File, rel: String, bytes: Int = 200 * 1024, time: Long = 1_000_000L): File =
    File(root, rel).apply { parentFile?.mkdirs(); writeBytes(ByteArray(bytes)); setLastModified(time) }

  @Test fun playlistLinks() {
    val list = "PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG"
    assertEquals(list, YouTubeLyrics.listId("https://www.youtube.com/playlist?list=$list"))
    assertEquals(list, YouTubeLyrics.listId("https://youtube.com/watch?v=dQw4w9WgXcQ&list=$list&index=3"))
    assertNull(YouTubeLyrics.listId("https://youtu.be/dQw4w9WgXcQ"))
    assertNull(YouTubeLyrics.listId("https://example.com/?list=$list"))
    assertNull(YouTubeLyrics.listId(null))
  }

  @Test fun searchMatchesEveryWordAnyCase() {
    assertTrue(EverythingSearch.hit("Electricity Bill March.pdf", "bill electricity"))
    assertFalse(EverythingSearch.hit("Electricity Bill March.pdf", "water bill"))
    assertFalse(EverythingSearch.hit("anything", "   "))
    assertEquals("Music", EverythingSearch.places("songs").first().label)
    assertTrue(EverythingSearch.places("forecast").any { it.route == "insights" })
  }

  @Test fun snippetShowsTheWordWithSomeContext() {
    val text = "a".repeat(100) + " invoice number 42 " + "b".repeat(100)
    val s = EverythingSearch.snippet(text, "invoice", around = 10)
    assertTrue(s.contains("invoice"))
    assertTrue(s.startsWith("…") && s.endsWith("…"))
    assertTrue(s.length < 40)
  }

  @Test fun backupListsOnlyPhotosAndVideosNewestFirst() {
    val root = tmp.newFolder("phone")
    file(root, "DCIM/Camera/a.jpg", time = 2_000_000L)
    file(root, "DCIM/Camera/b.mp4", time = 3_000_000L)
    file(root, "DCIM/.thumbnails/t.jpg")
    file(root, "Pictures/Screenshots/s.png", time = 1_500_000L)
    file(root, "Pictures/notes.txt")
    file(root, "Download/c.jpg")
    val all = PhoneBrowser.mediaFiles(root).map { it.name }
    assertEquals(listOf("b.mp4", "a.jpg", "s.png"), all)
    assertEquals(listOf("b.mp4"), PhoneBrowser.mediaFiles(root, since = 2_500_000L).map { it.name })
  }

  @Test fun telegramDocumentsButNotMediaOrTinyFiles() {
    val root = tmp.newFolder("phone2")
    file(root, "Telegram/Telegram Documents/report.pdf")
    file(root, "Telegram/Telegram Documents/photo.jpg")
    file(root, "Telegram/Telegram Documents/app.apk")
    file(root, "Telegram/Telegram Files/tiny.txt", bytes = 10)
    val hidden = file(root, "Android/media/org.telegram.messenger/Telegram/Telegram Files/big.zip")
    file(root, "Android/media/org.telegram.messenger/Telegram/Telegram Files/other.zip", bytes = 300 * 1024)
    val found = StorageScanner.scanChatFiles(setOf("file:${hidden.absolutePath}"), root)
    assertEquals(listOf("other.zip", "report.pdf"), found.map { it.title })
    assertTrue(found.all { it.category == FileCategory.OTHER_APPS_MEDIA && it.groupTag == "Telegram file" })
  }
}
