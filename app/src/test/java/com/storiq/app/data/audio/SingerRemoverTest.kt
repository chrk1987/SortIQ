package com.storiq.app.data.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class SingerRemoverTest {
  private val rate = 48_000

  /** Strength of [hz] in [x] (single-bin correlation). */
  private fun level(x: FloatArray, hz: Double): Double {
    var c = 0.0; var s = 0.0
    for (i in x.indices) { c += x[i] * cos(2 * PI * hz * i / rate); s += x[i] * sin(2 * PI * hz * i / rate) }
    return 2 * sqrt(c * c + s * s) / x.size
  }

  @Test fun takesOutTheMiddleAndKeepsTheSides() {
    val len = rate * 3
    val voice = { i: Int -> (0.4 * sin(2 * PI * 440.0 * i / rate)).toFloat() } // centre
    val guitar = { i: Int -> (0.3 * sin(2 * PI * 1_000.0 * i / rate)).toFloat() } // left only
    val bass = { i: Int -> (0.3 * sin(2 * PI * 80.0 * i / rate)).toFloat() } // centre, low
    val outL = ArrayList<Float>(len); val outR = ArrayList<Float>(len)
    val r = SingerRemover(rate)
    val t0 = System.nanoTime()
    for (i in 0 until len) r.push(voice(i) + guitar(i) + bass(i), voice(i) + bass(i)) { a, b -> outL += a; outR += b }
    r.finish { a, b -> outL += a; outR += b }
    val ms = (System.nanoTime() - t0) / 1e6
    assertEquals(len, outL.size)
    val mid = rate / 2 until len - rate / 2
    val l = FloatArray(mid.count()) { outL[mid.first + it] }
    val rr = FloatArray(mid.count()) { outR[mid.first + it] }
    println("3 s in $ms ms; voice L=${level(l, 440.0)} R=${level(rr, 440.0)} guitar L=${level(l, 1000.0)} bass L=${level(l, 80.0)}")
    assertTrue("voice should drop a lot", level(l, 440.0) < 0.4 * 0.15 && level(rr, 440.0) < 0.4 * 0.15)
    assertTrue("guitar should stay", level(l, 1000.0) > 0.3 * 0.8)
    assertTrue("bass should stay", level(l, 80.0) > 0.3 * 0.8)
  }

  @Test fun leavesAudioUnchangedWithNothingInTheMiddle() {
    val len = rate
    val r = SingerRemover(rate)
    val out = ArrayList<Float>()
    val x = { i: Int -> (0.3 * sin(2 * PI * 700.0 * i / rate)).toFloat() }
    for (i in 0 until len) r.push(x(i), 0f) { a, _ -> out += a }
    r.finish { a, _ -> out += a }
    // Timing kept: output lines up with the input.
    var err = 0.0
    for (i in 5_000 until 40_000) err += (out[i] - x(i)).toDouble().let { it * it }
    assertTrue("rms error ${sqrt(err / 35_000)}", sqrt(err / 35_000) < 0.01)
  }
}
