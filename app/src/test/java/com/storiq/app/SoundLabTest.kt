package com.storiq.app

import com.storiq.app.data.audio.SoundLab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundLabTest {
  // Quietest levels heard by good ears (1 kHz at -60 dB, the rest at their usual offsets).
  private val normal = floatArrayOf(-49f, -56f, -60f, -62f, -65f, -54f)

  @Test fun evenHearingChangesNothing() {
    val e = SoundLab.curveFrom(normal.copyOf(), normal.copyOf())
    assertTrue(e.left.all { it == 0f } && e.right.all { it == 0f })
  }

  @Test fun liftsOnlyTheWeakNoteInTheWeakEar() {
    val left = normal.copyOf().also { it[4] += 12f } // 4 kHz heard 12 dB worse on the left
    val e = SoundLab.curveFrom(left, normal.copyOf())
    assertEquals(6f, e.left[4], 0.01f) // half gain
    assertEquals(0f, e.right[4], 0.01f)
    assertEquals(0f, e.left[2], 0.01f)
  }

  @Test fun capsTheLift() {
    val left = normal.copyOf().also { it[5] += 40f }
    assertEquals(SoundLab.MAX_EAR_GAIN, SoundLab.curveFrom(left, normal.copyOf()).left[5], 0.01f)
  }

  @Test fun keyIsSemitones() {
    assertEquals(1f, SoundLab.pitchOf(0), 0.0001f)
    assertEquals(2f, SoundLab.pitchOf(12), 0.0001f)
    assertEquals(1.0595f, SoundLab.pitchOf(1), 0.0001f)
  }
}
