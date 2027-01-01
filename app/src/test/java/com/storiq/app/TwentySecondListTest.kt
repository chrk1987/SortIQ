package com.storiq.app

import com.storiq.app.data.BigFileWatch
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.LinkPin
import com.storiq.app.data.PdfShrink
import com.storiq.app.data.PhotoKeepsakes
import com.storiq.app.data.PhotoPrivacy
import com.storiq.app.data.RoomLeft
import com.storiq.app.data.TidyDownloads
import com.storiq.app.data.YearPhotos
import com.storiq.app.data.audio.GuessSong
import com.storiq.app.data.audio.Lyrics
import com.storiq.app.data.audio.PhoneMove
import com.storiq.app.ui.i18n.Tr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TwentySecondListTest {
  @get:Rule val tmp = TemporaryFolder()
  private val mb = 1024L * 1024

  private fun item(title: String, mime: String = "image/jpeg", date: Long = 0L, id: String = title) =
    FileItem(id = id, title = title, category = FileCategory.ALL_FILES, fileSize = "", fileSizeBytes = 1, date = "", dateMillis = date, mimeType = mime)

  @Test fun roomLeftInPlainWords() {
    assertEquals("Room for about 2,400 photos or 26 min of 4K video", RoomLeft.describe(10_300 * mb, 40_000 * mb, 10_000))
    assertNull("nearly full", RoomLeft.describe(300 * mb, 0, 0))
    assertEquals(5 * mb / 2, RoomLeft.photoSize(1_000 * mb, 1_000)) // forwards pull the average down: kept at 2.5 MB
    assertEquals("1 hour", RoomLeft.time(60)); assertEquals("1 hour 5 min", RoomLeft.time(65)); assertEquals("3 hours", RoomLeft.time(190))
    assertEquals("12,000", RoomLeft.round(12_345))
  }

  @Test fun pdfWriterMakesAValidLookingFile() {
    val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())
    val out = ByteArrayOutputStream()
    PdfShrink.writePdf(listOf(PdfShrink.Page(595, 842, 100, 141, jpeg), PdfShrink.Page(595, 842, 100, 141, jpeg)), out)
    val text = String(out.toByteArray(), Charsets.ISO_8859_1)
    assertTrue(text.startsWith("%PDF-1.4"))
    assertTrue(text.contains("/Count 2"))
    assertTrue(text.contains("/Filter /DCTDecode"))
    assertTrue(text.trimEnd().endsWith("%%EOF"))
    // The xref position points at the "xref" keyword.
    val start = Regex("startxref\\n(\\d+)").find(text)!!.groupValues[1].toInt()
    assertTrue(text.startsWith("xref", start))
    // Every object offset points at its "n 0 obj".
    val offsets = Regex("(\\d{10}) 00000 n").findAll(text).map { it.groupValues[1].toInt() }.toList()
    offsets.forEachIndexed { i, o -> assertTrue("object ${i + 1}", text.startsWith("${i + 1} 0 obj", o)) }
  }

  @Test fun screenshotNoteAndCollageGrid() {
    val note = PhotoKeepsakes.noteText(listOf(item("b.png", date = 2000) to "second", item("a.png", date = 1000) to " first "))
    assertTrue(note.indexOf("a.png") < note.indexOf("b.png"))
    assertTrue(note.contains("first\n"))
    assertEquals(2 to 1, PhotoKeepsakes.grid(2)); assertEquals(2 to 2, PhotoKeepsakes.grid(4)); assertEquals(3 to 2, PhotoKeepsakes.grid(5)); assertEquals(3 to 3, PhotoKeepsakes.grid(9))
  }

  @Test fun tidyDownloadsPlansOnlySettledLooseFiles() {
    val dir = tmp.newFolder("Download")
    val old = System.currentTimeMillis() - 3_600_000
    fun f(name: String, time: Long = old) = File(dir, name).apply { writeText("x"); setLastModified(time) }
    f("bill.pdf"); f("photo.JPG"); f("song.mp3"); f("movie.mkv.crdownload"); f("notes.xyz"); f("new.pdf", System.currentTimeMillis())
    File(dir, "PDFs").mkdirs(); File(dir, "PDFs/bill.pdf").writeText("already there")
    val plan = TidyDownloads.plan(dir).associate { it.from.name to it.to.relativeTo(dir).path.replace('\\', '/') }
    assertEquals(mapOf("bill.pdf" to "PDFs/bill (1).pdf", "photo.JPG" to "Photos/photo.JPG", "song.mp3" to "Music/song.mp3"), plan)
    assertEquals("Apps", TidyDownloads.folderFor("game.apk")); assertNull(TidyDownloads.folderFor("readme"))
  }

  @Test fun bigFileMessage() {
    assertEquals("Movie.mkv · 1.50 GB", BigFileWatch.message(listOf("Movie.mkv" to 1536 * mb)))
    assertTrue(BigFileWatch.message(listOf("a.mp4" to 600 * mb, "b.mp4" to 700 * mb)).startsWith("2 big files"))
  }

  @Test fun pinGateLetsTheQrInAndAsksTheLink() {
    val key = "abc123"
    assertNull("no PIN set", LinkPin.gate("/", emptyMap(), emptyMap(), key, ""))
    assertNull("PIN remembered in the browser", LinkPin.gate("/dl", emptyMap(), mapOf("cookie" to "x=1; sq_pin=4821"), key, "4821"))
    val fromQr = LinkPin.gate("/", mapOf("pin" to "4821"), emptyMap(), key, "4821")!!
    assertTrue(fromQr.third.contains("sq_pin=4821"))
    assertNull("StorIQ's own requests carry the PIN", LinkPin.gate("/up", mapOf("pin" to "4821"), emptyMap(), key, "4821"))
    assertTrue(LinkPin.gate("/", emptyMap(), emptyMap(), key, "4821")!!.third.contains("Enter the PIN"))
    assertEquals("401 Unauthorized", LinkPin.gate("/dl", mapOf("pin" to "0000"), emptyMap(), key, "4821")!!.first)
    assertEquals("http://x:1/?k=a&pin=4821", LinkPin.qrUrl("http://x:1/?k=a", "4821"))
    assertEquals("http://1.2.3.4:5000" to "abc&pin=1234", PhoneMove.parse("http://1.2.3.4:5000/?k=abc&pin=1234"))
    assertEquals("http://1.2.3.4:5000" to "abc", PhoneMove.parse("http://1.2.3.4:5000/?k=abc"))
  }

  @Test fun heicPhotosAreConvertedOnlyWhenAsked() {
    val heic = item("IMG.HEIC", "image/heic"); val jpg = item("a.jpg")
    assertTrue(PhotoPrivacy.isHeic(heic)); assertFalse(PhotoPrivacy.isHeic(jpg))
    assertTrue(PhotoPrivacy.needsCopies(listOf(heic), removeLocation = false, heicAsJpg = true))
    assertFalse(PhotoPrivacy.needsCopies(listOf(jpg), removeLocation = false, heicAsJpg = true))
    assertFalse(PhotoPrivacy.needsCopies(listOf(heic), removeLocation = false, heicAsJpg = false))
  }

  @Test fun guessLinesAreFair() {
    assertFalse(GuessSong.fairLine("la la la", "Song"))
    assertFalse("the title gives it away", GuessSong.fairLine("oh my naatu naatu dance tonight", "Naatu Naatu"))
    assertTrue(GuessSong.fairLine("the rain falls on the quiet town", "Naatu Naatu"))
    val lyrics = Lyrics(listOf(Lyrics.Line(0, "one two three four"), Lyrics.Line(1, "One Two Three Four"), Lyrics.Line(2, "short")), true, "x")
    assertEquals(1, GuessSong.candidates(lyrics, "x").size)
  }

  @Test fun yearPhotosTwoPerMonth() {
    fun at(month: Int, day: Int) = Calendar.getInstance().apply { set(2026, month, day, 12, 0) }.timeInMillis
    val photos = (1..10).map { item("j$it", date = at(0, it)) } + item("f1", date = at(1, 3))
    val picked = YearPhotos.pick(photos)
    assertEquals(3, picked.size)
    assertEquals("f1", picked.last().title)
    assertTrue(picked.take(2).map { it.title }.distinct().size == 2)
  }

  @Test fun translationKeepsNumbers() {
    val te = Tr.table("te")
    assertEquals("ఫోటోలు", Tr.translate("Photos", te))
    assertEquals("12 ఎంచుకున్నారు · 3.2 MB", Tr.translate("12 selected · 3.2 MB", te))
    assertEquals("My song.mp3", Tr.translate("My song.mp3", te))
    assertEquals("Photos", Tr.translate("Photos", Tr.table("en")))
    assertNotNull(Tr.table("hi")["Delete"])
  }

  @Test fun everyTranslatedLabelKeepsItsNumbers() {
    listOf("te", "hi").forEach { code ->
      Tr.table(code).forEach { (en, t) ->
        assertEquals("$code: $en", en.split("{}").size, t.split("{}").size)
        assertFalse("$code: $en is untranslated", t == en && en.any { it.isLetter() } && en !in setOf("Google Drive", "OK"))
      }
    }
  }
}
