package com.storiq.app

import com.storiq.app.data.DocumentPdf
import com.storiq.app.data.FileText
import com.storiq.app.data.audio.LyricsStore
import com.storiq.app.data.audio.SongShare
import com.storiq.app.ui.screens.estimate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareAndScanTest {
  @Test fun pageIsCutOutAndWhitened() {
    // A 100×100 photo: dark table around a light-grey 60×70 page with one dark line of "ink".
    val w = 100; val h = 100
    val px = IntArray(w * h) { 0xFF202020.toInt() }
    for (y in 15 until 85) for (x in 20 until 80) px[y * w + x] = 0xFFB0B0B0.toInt()
    for (x in 30 until 70) px[50 * w + x] = 0xFF303030.toInt()
    val (out, ow, oh) = DocumentPdf.scanPixels(px, w, h)
    assertEquals(60, ow); assertEquals(70, oh)
    assertEquals(0xFFFFFFFF.toInt(), out[5 * ow + 5]) // the paper turns white
    assertTrue((out[35 * ow + 20] and 0xFF) < 40) // the ink stays dark
  }

  @Test fun wordsSearch() {
    assertTrue(FileText.matches("government of india aadhaar 1234", "Aadhaar india"))
    assertFalse(FileText.matches("electricity bill march", "water bill"))
    assertFalse(FileText.matches("anything", "  "))
  }

  @Test fun lyricsFollowTheSongByName() {
    assertEquals(LyricsStore.nameKey("Priyuraali.mp3"), LyricsStore.nameKey("priyuraali.MP3"))
    assertTrue(LyricsStore.sameLength(245_400, 244_900))
    assertFalse(LyricsStore.sameLength(200_000, 210_000)) // another recording with the same name
  }

  @Test fun sendNamesAndTimes() {
    assertEquals("a_b_c.mp3", SongShare.safeName("a/b:c.mp3"))
    val t = estimate(80L * 1024 * 1024)
    assertTrue(t, t.startsWith("about 10 s over Wi-Fi") && t.contains("Bluetooth: 6 min"))
  }
}
