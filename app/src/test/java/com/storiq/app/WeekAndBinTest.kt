package com.storiq.app

import com.storiq.app.data.AllFiles
import com.storiq.app.data.CleanupReminder
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.WhatsAppBucket
import com.storiq.app.data.audio.SongClip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeekAndBinTest {
  private val now = 1_800_000_000_000L
  private val day = 24L * 3600_000

  private fun item(cat: FileCategory, ageDays: Int, bucket: WhatsAppBucket? = null, original: Boolean = false) = FileItem(
    id = "$cat$ageDays$bucket$original", title = "x", category = cat, fileSize = "", fileSizeBytes = 1_000_000,
    date = "", dateMillis = now - ageDays * day, bucket = bucket, isOriginal = original
  )

  @Test fun weekSummaryCountsOnlyThisWeek() {
    val files = listOf(
      item(FileCategory.WHATSAPP_MEDIA, 1, WhatsAppBucket.WISHES_MEMES),
      item(FileCategory.WHATSAPP_MEDIA, 2, WhatsAppBucket.SENT_COPY), // your own sent copy: not a forward
      item(FileCategory.SCREENSHOT, 3),
      item(FileCategory.DUPLICATE, 1, original = true), // the copy that's kept
      item(FileCategory.DUPLICATE, 1),
      item(FileCategory.SCREENSHOT, 20) // older than a week
    )
    val s = CleanupReminder.weekSummary(files, now)!!
    assertTrue(s, s.startsWith("This week: 1 forward, 1 screenshot, 1 extra copy"))
    assertNull(CleanupReminder.weekSummary(listOf(item(FileCategory.SCREENSHOT, 30)), now))
  }

  @Test fun appFolders() {
    assertEquals("org.telegram.messenger", AllFiles.packageOf("Android/media/org.telegram.messenger/Telegram/Telegram Video"))
    assertNull(AllFiles.packageOf("DCIM/Camera"))
    assertNull(AllFiles.packageOf("Android/media"))
  }

  @Test fun untimedLinesSpreadOverTheClip() {
    val l = SongClip.spread(listOf("a" to null, "b" to "meaning", "c" to null), 10_000, 30_000)
    assertEquals(listOf(10_000L, 20_000L, 30_000L), l.map { it.atMs })
    assertEquals("meaning", l[1].meaning)
  }
}
