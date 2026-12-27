package com.storiq.app.data.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChorusFinderTest {
  private fun lyrics(vararg lines: Pair<Long, String>, synced: Boolean = true) =
    Lyrics(lines.map { Lyrics.Line(it.first, it.second) }, synced, "test")

  @Test fun mostRepeatedLineAfterTheIntro() {
    val l = lyrics(
      5_000L to "Walking down the empty road",
      40_000L to "Sing it loud tonight with me",
      45_000L to "Under all the shining lights",
      90_000L to "Sing it loud tonight with me",
      130_000L to "Sing it loud tonight with me"
    )
    assertEquals(39_000L, ChorusFinder.fromLyrics(l, 200_000))
  }

  @Test fun repeatedOpeningHookIsSkipped() {
    val l = lyrics(
      2_000L to "Oh oh oh here we go again",
      60_000L to "Oh oh oh here we go again",
      120_000L to "Oh oh oh here we go again"
    )
    // 15% of 200 s = 30 s: the first time after that is 60 s.
    assertEquals(59_000L, ChorusFinder.fromLyrics(l, 200_000))
  }

  @Test fun noRepeatsOrUnsyncedGivesNothing() {
    assertNull(ChorusFinder.fromLyrics(lyrics(1_000L to "One line only here", 9_000L to "Another different line"), 100_000))
    assertNull(ChorusFinder.fromLyrics(lyrics(1_000L to "Same line repeated", 9_000L to "Same line repeated", synced = false), 100_000))
    assertNull(ChorusFinder.fromLyrics(null, 100_000))
  }

  @Test fun loudRepeatedSectionWins() {
    // 200 hops (100 s): quiet verses, a loud patterned chorus at hops 60-90 and again at 140-170.
    val rms = FloatArray(200) { i -> 0.2f + 0.02f * ((i * 7) % 5) }
    for (start in listOf(60, 140)) for (i in 0 until 30) rms[start + i] = 0.8f + 0.15f * ((i % 6) / 5f)
    val at = ChorusFinder.bestWindow(rms, 30)
    assertNotNull(at)
    assertTrue("found $at", at!! in 54..66 || at in 134..146)
  }

  @Test fun tooShortGivesNothing() = assertNull(ChorusFinder.bestWindow(FloatArray(40) { 1f }, 30))
}
