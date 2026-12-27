package com.storiq.app.data.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSoundTest {
  @Test fun fastLoudSongGetsBass() {
    val (bass, voice, _) = SoundLab.autoFor(SmartQueue.Feel(128f, 0.4f, -12f))
    assertTrue(bass > voice)
  }

  @Test fun slowSongGetsVoice() {
    val (bass, voice, _) = SoundLab.autoFor(SmartQueue.Feel(80f, 0.3f, -18f))
    assertTrue(voice > bass)
  }

  @Test fun unknownSongIsLeftAlone() = assertEquals(Triple(0f, 0f, null), SoundLab.autoFor(null))
}
