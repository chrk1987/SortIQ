package com.storiq.app

import com.storiq.app.data.audio.AutoTimer
import com.storiq.app.data.audio.LyricsReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsPasteTimingTest {
  @Test fun wrappedLineStaysOneTimedLine() {
    val l = LyricsReader.parse("[00:10.00]First line that is long\nand wrapped here\n[00:15.00]Second\n[00:20.00]Third", "t")!!
    assertTrue(l.synced)
    assertEquals(listOf("First line that is long and wrapped here", "Second", "Third"), l.lines.map { it.text })
  }

  @Test fun timeOnItsOwnLineTakesTheWordsBelow() {
    val l = LyricsReader.parse("[00:10.00]\nOne\n[00:12.00]\nTwo\n[00:14.00]\nThree", "t")!!
    assertTrue(l.synced)
    assertEquals(listOf("One", "Two", "Three"), l.lines.map { it.text })
    assertEquals(listOf(10_000L, 12_000L, 14_000L), l.lines.map { it.timeMs })
  }

  @Test fun headerBeforeTheTimesIsIgnored() {
    val l = LyricsReader.parse("Song name\n\n[00:01.00]A\n[00:02.00]B\n[00:03.00]C", "t")!!
    assertEquals(listOf("A", "B", "C"), l.lines.map { it.text })
  }

  @Test fun autoTimingSkipsTheMusicIntro() {
    // 20 s of loud "intro" (frames 0..399), quiet gap, then singing in bursts.
    val voice = FloatArray(1600) { i ->
      when {
        i < 400 -> 1f
        i < 500 -> 0f
        (i - 500) % 200 < 150 -> 1f
        else -> 0f
      }
    }
    val lines = listOf("one two three", "four five six", "seven eight nine", "ten eleven twelve")
    val got = AutoTimer.timeFrom(voice, lines, startMs = 25_000)
    assertNotNull(got)
    assertEquals(25_000L, got!!.first())
    assertTrue(got.zipWithNext().all { (a, b) -> b > a })
    assertTrue(got.all { it >= 25_000L })
  }
}
