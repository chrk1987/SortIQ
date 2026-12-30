package com.storiq.app

import com.storiq.app.data.audio.AutoTimer
import com.storiq.app.data.audio.ListenTogether
import com.storiq.app.data.audio.SongShare
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class WifiAndTimingTest {
  @Test fun resumedDownloadStartsAtTheAskedByte() {
    assertEquals(0L, SongShare.rangeStart(null))
    assertEquals(1048576L, SongShare.rangeStart("bytes=1048576-"))
    assertEquals(500L, SongShare.rangeStart("bytes=500-999"))
  }

  @Test fun requestHeadersAreReadWithoutEatingTheUpload() {
    val raw = "PUT /up?k=abc&name=My%20Song.mp3 HTTP/1.1\r\nHost: x\r\nContent-Length: 5\r\nRange: bytes=3-\r\n\r\nHELLO"
    val req = SongShare.readRequest(raw.byteInputStream(Charsets.ISO_8859_1))!!
    assertEquals("PUT", req.method)
    assertEquals("/up", req.path)
    assertEquals("My Song.mp3", req.query["name"])
    assertEquals("5", req.headers["content-length"])
    assertEquals("HELLO", req.body.readBytes().toString(Charsets.ISO_8859_1))
  }

  @Test fun receivedFilesGoToTheirOwnFolders() {
    assertEquals("Music/StorIQ Received", SongShare.folderFor("audio/mpeg"))
    assertEquals("Pictures/StorIQ Received", SongShare.folderFor("image/jpeg"))
    assertEquals("Movies/StorIQ Received", SongShare.folderFor("video/mp4"))
    assertEquals("Download/StorIQ Received", SongShare.folderFor("application/pdf"))
  }

  @Test fun listenerPositionRunsOnWhilePlaying() {
    assertEquals(10_500L, ListenTogether.positionAt(10_000, 1_000, 1_500, playing = true, speed = 1f))
    assertEquals(10_000L, ListenTogether.positionAt(10_000, 1_000, 1_500, playing = false, speed = 1f))
    assertEquals(11_000L, ListenTogether.positionAt(10_000, 1_000, 1_500, playing = true, speed = 2f))
  }

  /** 50 ms frames: [silent] then singing stretches of the given (startSec, endSec). */
  private fun voice(totalSec: Int, vararg sung: Pair<Double, Double>): FloatArray {
    val n = totalSec * 1000 / AutoTimer.FRAME_MS
    return FloatArray(n) { i ->
      val t = i * AutoTimer.FRAME_MS / 1000.0
      if (sung.any { t >= it.first && t < it.second }) 1f else 0.01f
    }
  }

  @Test fun singingStretchesAreFound() {
    val runs = AutoTimer.singing(voice(60, 10.0 to 20.0, 30.0 to 40.0))
    assertEquals(2, runs.size)
    assertTrue(abs(runs[0].first * AutoTimer.FRAME_MS - 10_000) <= 300)
    assertTrue(abs(runs[1].first * AutoTimer.FRAME_MS - 30_000) <= 300)
  }

  @Test fun linesLandOnTheStartsOfSinging() {
    // Intro, then two sung stretches with a music break: four equal lines, two per stretch.
    val v = voice(80, 12.0 to 22.0, 40.0 to 50.0)
    val times = AutoTimer.place(v, List(4) { 10f })
    assertNotNull(times)
    times!!
    assertEquals(4, times.size)
    assertTrue("first line at the first singing, was ${times[0]}", abs(times[0] - 12_000) <= 400)
    assertTrue("third line after the break, was ${times[2]}", abs(times[2] - 40_000) <= 400)
    assertTrue(times.zipWithNext().all { (a, b) -> b > a })
  }

  @Test fun noSingingGivesNothing() {
    assertEquals(null, AutoTimer.place(FloatArray(400) { 0f }, listOf(1f, 1f)))
  }

  @Test fun shortLinesStillGetTime() {
    assertEquals(4f, AutoTimer.weight("Hey!"))
    assertEquals(10f, AutoTimer.weight("Hello world!"))
  }

  @Test fun tickedFilesAreZippedAloneInOrder() {
    val list = listOf("a", "b", "c", "d")
    assertEquals(list, SongShare.pick(list, null))
    assertEquals(list, SongShare.pick(list, ""))
    assertEquals(listOf("b", "d"), SongShare.pick(list, "3,1,1,9,x"))
  }
}
