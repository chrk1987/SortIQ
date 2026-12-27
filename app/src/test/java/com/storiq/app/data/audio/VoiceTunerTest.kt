package com.storiq.app.data.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.sin

class VoiceTunerTest {
  private fun cents(hz: Double) = 1200 * ln(hz / 55.0) / ln(2.0)
  private fun sine(hz: Double, rate: Int, seconds: Double, amp: Double = 0.5) =
    FloatArray((rate * seconds).toInt()) { (amp * sin(2 * PI * hz * it / rate)).toFloat() }

  private fun medianPitch(x: FloatArray, rate: Int): Double {
    val t = SingScore.track(x, rate, gateByLevel = true).filter { !it.isNaN() }.sorted()
    assertTrue("no pitch found", t.isNotEmpty())
    return t[t.size / 2].toDouble()
  }

  @Test fun findsThePitchOfATone() {
    for (hz in listOf(110.0, 220.0, 330.0, 452.0, 700.0)) {
      assertEquals("tone $hz", cents(hz), medianPitch(sine(hz, 11_025, 1.5), 11_025), 15.0)
    }
  }

  @Test fun nudgesASharpNoteTowardsTheSemitone() {
    val rate = 48_000
    val hz = 452.0 // 46 cents sharp of A 440
    val x = sine(hz, rate, 2.0)
    val voice = ShortArray(x.size) { (x[it] * 32767).toInt().toShort() }
    val hop = rate * 40 / 1000.0
    val track = SingScore.VoiceTrack(FloatArray((x.size / hop).toInt()) { cents(hz).toFloat() }, hop, 0.0)
    val out = VoiceTuner.tune(voice, rate, track)
    // Middle part, away from the start-up.
    val mid = FloatArray(rate) { out[rate / 2 + it] / 32768f }
    val before = medianPitch(sine(hz, rate, 1.0), rate)
    val after = medianPitch(mid, rate)
    val target = cents(440.0)
    println("before=${before - target} after=${after - target} cents from A")
    assertTrue("should move towards A: before ${before - target}, after ${after - target}", after - target in 5.0..30.0)
  }
}
