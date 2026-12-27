package com.storiq.app.data.audio

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class SmartQueueTest {
  /** A drum-like click every beat over a quiet tone, [seconds] long. */
  private fun clicks(bpm: Double, rate: Int = 11_025, seconds: Double = 8.0): List<Float> {
    val beat = rate * 60.0 / bpm
    return List((rate * seconds).toInt()) { i ->
      val since = i % beat
      val click = if (since < rate * 0.05) exp(-since / (rate * 0.01)) * sin(2 * PI * 120 * i / rate) else 0.0
      (0.8 * click + 0.05 * sin(2 * PI * 440 * i / rate)).toFloat()
    }
  }

  @Test fun findsTheTempo() {
    for (bpm in listOf(80.0, 100.0, 120.0, 140.0, 170.0)) {
      val got = SmartQueue.tempo(clicks(bpm), 11_025)!!
      println("bpm $bpm -> $got")
      // Half or double time is the same feel (the queue treats them as close).
      val near = listOf(bpm, bpm / 2, bpm * 2).minBy { kotlin.math.abs(it - got) }
      assertEquals("tempo $bpm", near, got.toDouble(), near * 0.04)
    }
  }
}
