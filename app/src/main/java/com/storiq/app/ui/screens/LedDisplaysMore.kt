package com.storiq.app.ui.screens

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.storiq.app.data.audio.Spectrum
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

// ============================================================== more LED displays: scanner, code rain, ripples, skyline, heartbeat

/** A steady 0..1 "random" number for a pair of ints, so patterns don't flicker between frames. */
private fun hash01(a: Int, b: Int): Float {
  var h = a * 374761393 + b * 668265263
  h = (h xor (h ushr 13)) * 1274126177
  return ((h xor (h ushr 16)) and 0x7fffffff) % 10_000 / 10_000f
}

/** Mean of bands [from] until [to] (bass = 0..4). */
private fun avg(values: FloatArray, from: Int, to: Int): Float {
  var s = 0f
  for (i in from until to) s += values[i]
  return (s / (to - from)).coerceIn(0f, 1f)
}

private val SCAN_RED = Color(0xFFFF2A1F)
private val SCAN_HOT = Color(0xFFFFB36B)
private val RAIN_HEAD = Color(0xFFD8FFE2)
private val RAIN_GREEN = Color(0xFF2EE66B)
private val WINDOW_WARM = Color(0xFFFFD36B)
private val WINDOW_COOL = Color(0xFF7FE3FF)
private val BEACON = Color(0xFFFF3B30)
private val MOON = Color(0xFFFFF1C9)
private val HEART = Color(0xFFFF2D55)

/**
 * "Scanner": a red light that sweeps from side to side with a fading tail. It sweeps faster and
 * leaves a longer tail as the music gets louder. [sweep] counts sweeps (0..1 = there and back).
 */
internal fun DrawScope.drawScanner(sweep: Float, level: Float, voice: Boolean, leds: Int) {
  val gap = 2.dp.toPx()
  // On the slim panel: one bar, three LEDs high (the middle row brightest). Full screen (tall):
  // a stack of thin bars, each a little behind the one above, so the light snakes down the screen.
  val tall = size.height > size.width
  val bars = if (tall) 14 else 1
  val rowsPerBar = if (tall) 1 else 3
  val rows = bars * rowsPerBar
  val w = (size.width - gap * (leds - 1)) / leds
  val h = (size.height - gap * (rows - 1)) / rows
  val tail = 2.5f + level.coerceIn(0f, 1f) * 9f
  val glow = level.coerceIn(0f, 1f) * 0.18f // the whole bar glows a little on loud parts
  val base = if (voice) LED_VOICE_C else SCAN_RED
  val hot = if (voice) Color.White else SCAN_HOT
  for (bar in 0 until bars) {
    val t = (sweep - bar * 0.035f).let { it - kotlin.math.floor(it) }
    val forward = t < 0.5f
    val head = (if (forward) t * 2f else 2f - t * 2f) * (leds - 1)
    for (i in 0 until leds) {
      // How far this LED is behind the head, in the direction the light came from.
      val behind = if (forward) head - i else i - head
      val b = when {
        abs(head - i) < 0.5f -> 1f
        behind in 0f..tail -> (1f - behind / tail).pow(1.6f)
        else -> 0f
      }.coerceAtLeast(glow)
      for (r in 0 until rowsPerBar) {
        val middle = rowsPerBar == 1 || r == 1
        val rowB = if (middle) b else b * 0.45f
        val color = when {
          rowB < 0.04f -> LED_OFF
          abs(head - i) < 0.5f && middle -> hot
          else -> base.copy(alpha = rowB)
        }
        val y = (bar * rowsPerBar + r) * (h + gap)
        drawRoundRect(color, Offset(i * (w + gap), y), Size(w, h), CornerRadius(1.5.dp.toPx()))
      }
    }
  }
}

/**
 * "Code rain": streams of green LEDs falling down each band's column, like a terminal screen.
 * A band's stream falls faster and grows a longer tail as that band gets louder.
 */
internal fun DrawScope.drawCodeRain(values: FloatArray, rain: FloatArray, voice: Boolean, rows: Int) {
  val columns = Spectrum.BANDS
  val gap = 2.dp.toPx()
  val w = (size.width - gap * (columns - 1)) / columns
  val h = (size.height - gap * (rows - 1)) / rows
  val headColor = if (voice) Color.White else RAIN_HEAD
  val tailColor = if (voice) LED_VOICE_C else RAIN_GREEN
  for (c in 0 until columns) {
    val tail = 2 + (values[c].coerceIn(0f, 1f) * rows * 0.8f).roundToInt()
    val period = rows + tail + 2 + (hash01(c, 7) * 6).toInt()
    val head = (rain[c] % period).toInt()
    for (r in 0 until rows) {
      val d = head - r
      val color = when {
        d == 0 -> headColor
        d in 1..tail -> tailColor.copy(alpha = (1f - d.toFloat() / (tail + 1)).coerceIn(0.12f, 1f))
        else -> LED_OFF
      }
      drawRoundRect(color, Offset(c * (w + gap), r * (h + gap)), Size(w, h), CornerRadius(1.5.dp.toPx()))
    }
  }
}

/**
 * "Ripples": rings of LED dots spreading out from the centre. Each ring is a moment of the song
 * (newest in the middle), lit by how strong the bass was then, so every beat sends a wave out.
 */
internal fun DrawScope.drawRipples(history: List<FloatArray>, voice: Boolean, rings: Int) {
  val c = Offset(size.width / 2, size.height / 2)
  val rx = size.width / 2 * 0.97f
  val ry = size.height / 2 * 0.97f
  val dot = (minOf(rx, ry) / rings * 0.28f).coerceIn(1.2.dp.toPx(), 3.dp.toPx())
  val spacing = dot * 3.2f
  for (k in 0 until rings) {
    val line = history.getOrNull(history.size - 1 - k)
    val bass = line?.let { avg(it, 0, 4) } ?: 0f
    val f = (k + 0.6f) / rings
    val ax = rx * f
    val ay = ry * f
    // Roughly even dot spacing around the oval.
    val around = (2 * PI * kotlin.math.sqrt((ax * ax + ay * ay) / 2.0)).toFloat()
    val n = (around / spacing).toInt().coerceIn(6, 160)
    val color = if (bass < 0.06f) LED_OFF else ledColor(bass, voice).copy(alpha = (0.3f + bass * 0.7f).coerceAtMost(1f) * (1f - f * 0.35f))
    for (i in 0 until n) {
      val a = 2 * PI * i / n
      drawCircle(color, dot, Offset(c.x + (cos(a) * ax).toFloat(), c.y + (sin(a) * ay).toFloat()))
    }
  }
  // The source: a dot that swells with the newest beat.
  val now = history.lastOrNull()?.let { avg(it, 0, 4) } ?: 0f
  drawCircle(if (now < 0.06f) LED_OFF else ledColor(now, voice), dot * (1.2f + now * 1.6f), c)
}

/**
 * "Skyline": a city at night. Each band is a building whose windows light up from the ground
 * floor as the band gets louder; roof beacons blink on loud peaks, stars twinkle with the treble
 * and the moon glows with the overall level.
 */
internal fun DrawScope.drawSkyline(values: FloatArray, peaks: FloatArray, level: Float, voice: Boolean, big: Boolean) {
  val n = Spectrum.BANDS
  val gap = (if (big) 4 else 2).dp.toPx()
  // Fixed building widths and heights, so the city keeps its shape.
  val weights = FloatArray(n) { 0.7f + hash01(it, 1) * 0.8f }
  val unit = (size.width - gap * (n - 1)) / weights.sum()
  val treble = avg(values, 11, 16)
  val window = if (voice) WINDOW_COOL else WINDOW_WARM

  // Sky: the moon (top left) and a few stars.
  // The moon sits in the top-right corner of the sky; small enough to stay clear of the buildings.
  val moonR = minOf(size.width * 0.05f, size.height * 0.1f)
  val moonC = Offset(size.width - moonR * 2.4f, moonR * 1.6f + (if (big) 22.dp.toPx() else 0f))
  drawCircle(MOON.copy(alpha = 0.08f + 0.25f * level.coerceIn(0f, 1f)), moonR * 1.8f, moonC)
  drawCircle(MOON.copy(alpha = 0.35f + 0.55f * level.coerceIn(0f, 1f)), moonR, moonC)
  for (s in 0 until 14) {
    val p = Offset(size.width * 0.82f * hash01(s, 3), size.height * 0.28f * hash01(s, 4))
    val twinkle = (treble * 1.4f - hash01(s, 5) * 0.6f).coerceIn(0f, 1f)
    drawCircle(Color.White.copy(alpha = 0.12f + 0.8f * twinkle), 0.8.dp.toPx() + twinkle * 0.8.dp.toPx(), p)
  }

  var x = 0f
  for (b in 0 until n) {
    val bw = weights[b] * unit
    val bh = size.height * (0.45f + hash01(b, 2) * 0.4f)
    val top = size.height - bh
    drawRect(LED_OFF, Offset(x, top), Size(bw, bh))
    // Windows: a grid that fits the building.
    val cols = if (bw > 14.dp.toPx()) 3 else 2
    val ww = bw / (cols * 1.8f + 0.8f)
    val wh = ww * (if (big) 1.1f else 0.9f)
    val rowsN = ((bh - ww) / (wh * 1.8f)).toInt().coerceAtLeast(1)
    val lit = (values[b].coerceIn(0f, 1f) * rowsN).roundToInt()
    for (r in 0 until rowsN) {
      val wy = size.height - ww - (r + 1) * wh * 1.8f + wh * 0.8f
      for (col in 0 until cols) {
        val wx = x + ww * 0.8f + col * ww * 1.8f
        val on = r < lit && hash01(b * 31 + col, r) < 0.85f // some flats stay dark
        val color = if (on) window.copy(alpha = if (r == lit - 1) 0.7f else 1f) else Color.Black.copy(alpha = 0.35f)
        drawRect(color, Offset(wx, wy), Size(ww, wh))
      }
    }
    // A roof beacon on the tall ones, lit by a loud peak.
    if (hash01(b, 6) > 0.55f) {
      val on = peaks[b] > 0.7f
      drawLine(LED_OFF, Offset(x + bw / 2, top), Offset(x + bw / 2, top - bh * 0.08f), strokeWidth = 1.dp.toPx())
      drawCircle(if (on) BEACON else BEACON.copy(alpha = 0.18f), (if (big) 2.5f else 1.6f).dp.toPx(), Offset(x + bw / 2, top - bh * 0.08f))
    }
    x += bw + gap
  }
}

/** The LED heart's dots, 9 × 8. */
private val HEART_ROWS = listOf(
  ".XX...XX.",
  "XXXX.XXXX",
  "XXXXXXXXX",
  "XXXXXXXXX",
  ".XXXXXXX.",
  "..XXXXX..",
  "...XXX...",
  "....X...."
)

/**
 * "Heartbeat": a heart-monitor trace of the bass scrolling from right to left, into an LED heart
 * that beats with it. On a tall screen the heart sits above the trace.
 */
internal fun DrawScope.drawHeartbeat(history: List<FloatArray>, values: FloatArray, voice: Boolean) {
  val tall = size.height > size.width
  val bass = avg(values, 0, 4)
  val line = if (voice) LED_VOICE_C else HEART
  // Where the heart and the trace go.
  val heartSide = if (tall) minOf(size.width * 0.7f, size.height * 0.55f) else size.height
  val heartBox = if (tall) Offset((size.width - heartSide) / 2, 0f) else Offset(size.width - heartSide, 0f)
  val traceLeft = 0f
  val traceRight = if (tall) size.width else size.width - heartSide - 6.dp.toPx()
  val traceTop = if (tall) heartSide + 8.dp.toPx() else 0f
  val traceH = size.height - traceTop
  val mid = traceTop + traceH * 0.62f

  // Trace: a flat line with a sharp spike (up, then a small dip) for each strong beat.
  val points = 32 // the history keeps 32 lines, one every ~0.12 s
  val dx = (traceRight - traceLeft) / (points - 1)
  for (i in 0 until points) drawCircle(LED_OFF, 1.dp.toPx(), Offset(traceLeft + i * dx, mid))
  fun bassAt(idx: Int) = history.getOrNull(idx)?.let { avg(it, 0, 4) } ?: 0f
  val path = Path()
  for (i in 0 until points) {
    // Older samples to the left. A beat (the bass jumping up) draws a spike, then a small dip;
    // worked out from the samples themselves, so the shape scrolls along without flickering.
    val idx = history.size - points + i
    val v = bassAt(idx)
    val prev = bassAt(idx - 1)
    val beat = v - prev > 0.1f
    val afterBeat = prev - bassAt(idx - 2) > 0.1f
    val spike = when {
      beat -> v
      afterBeat -> -prev * 0.4f
      else -> v * 0.08f
    }
    val p = Offset(traceLeft + i * dx, mid - spike * traceH * 0.58f)
    if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
  }
  drawPath(path, line.copy(alpha = 0.25f), style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
  drawPath(path, line, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))

  // The heart: grows and brightens on each beat.
  val scale = 0.78f + 0.22f * bass
  val cell = heartSide / 9.5f * scale
  val ox = heartBox.x + (heartSide - cell * 9) / 2
  val oy = heartBox.y + (heartSide - cell * 8) / 2
  val r = cell * 0.38f
  val bright = 0.3f + 0.7f * bass
  HEART_ROWS.forEachIndexed { ry, row ->
    row.forEachIndexed { cx, ch ->
      val center = Offset(ox + cx * cell + cell / 2, oy + ry * cell + cell / 2)
      if (ch == 'X') {
        if (bass > 0.4f) drawCircle(HEART.copy(alpha = 0.18f * bass), r * 1.8f, center)
        drawCircle(HEART.copy(alpha = bright), r, center)
      } else drawCircle(LED_OFF, r * 0.7f, center)
    }
  }
}

// ============================================================== fireworks, warp speed, lava lamp, piano keys

private val FIREWORK_COLORS = listOf(
  Color(0xFFFF4D4D), Color(0xFFFFC93C), Color(0xFF5CE1E6), Color(0xFFB980FF), Color(0xFF7CFF6B), Color(0xFFFF7AD9)
)

/**
 * "Fireworks": every beat (the bass jumping up) launches a burst of LED sparks somewhere in the
 * sky; the sparks fly out, fall a little and fade over about a second. [firstRow] numbers the
 * oldest line of [history], so each burst keeps its own place and colour as the history scrolls.
 */
internal fun DrawScope.drawFireworks(history: List<FloatArray>, firstRow: Long, voice: Boolean, big: Boolean) {
  val life = 9 // rows (~0.12 s each)
  val sparks = if (big) 22 else 14
  val maxR = minOf(size.width, size.height) * (if (big) 0.32f else 0.42f)
  val dot = (if (big) 2.6f else 1.6f).dp.toPx()
  for (i in 1 until history.size) {
    val age = history.size - 1 - i
    if (age >= life) continue
    val v = avg(history[i], 0, 4)
    if (v < 0.3f || v - avg(history[i - 1], 0, 4) < 0.1f) continue
    val id = (firstRow + i).toInt()
    val c = Offset(size.width * (0.1f + 0.8f * hash01(id, 11)), size.height * (0.25f + 0.4f * hash01(id, 12)))
    val color = if (voice) LED_VOICE_C else FIREWORK_COLORS[(hash01(id, 13) * FIREWORK_COLORS.size).toInt() % FIREWORK_COLORS.size]
    val t = (age + 1f) / life
    val r = maxR * (0.35f + 0.65f * v) * (1f - (1f - t).pow(2)) // fast out, then slowing
    val fall = size.height * 0.12f * t * t
    val alpha = (1f - t).coerceIn(0f, 1f)
    for (k in 0 until sparks) {
      val a = 2 * PI * (k + hash01(id, k) * 0.4f) / sparks
      val p = Offset(c.x + (cos(a) * r).toFloat(), c.y + (sin(a) * r * 0.85f).toFloat() + fall)
      drawCircle(color.copy(alpha = alpha * 0.3f), dot * 2f, p)
      drawCircle(color.copy(alpha = alpha), dot, p)
    }
    if (age == 0) drawCircle(Color.White.copy(alpha = 0.8f), dot * 2.5f, c) // the flash
  }
}

/**
 * "Warp speed": stars streaking out from the centre, as if flying through space. [clock] runs
 * faster when the music is louder, and the streaks stretch with the level.
 */
internal fun DrawScope.drawWarp(clock: Float, level: Float, voice: Boolean, big: Boolean) {
  val c = Offset(size.width / 2, size.height / 2)
  val rx = size.width / 2
  val ry = size.height / 2
  val stars = if (big) 110 else 70
  val streak = 0.04f + level.coerceIn(0f, 1f) * 0.22f
  for (s in 0 until stars) {
    val a = 2 * PI * hash01(s, 21)
    val speed = 0.35f + hash01(s, 22) * 0.9f
    val p = (clock * speed * 0.6f + hash01(s, 23)).let { it - kotlin.math.floor(it) }
    val d1 = p * p // speeds up as it gets closer
    val d0 = (d1 - streak * p).coerceAtLeast(0f)
    val dx = cos(a).toFloat()
    val dy = sin(a).toFloat()
    val color = (if (voice) LED_VOICE_C else if (hash01(s, 24) > 0.8f) SCAN_HOT else Color.White).copy(alpha = (0.2f + 0.8f * p).coerceAtMost(1f))
    drawLine(
      color, Offset(c.x + dx * rx * d0, c.y + dy * ry * d0), Offset(c.x + dx * rx * d1, c.y + dy * ry * d1),
      strokeWidth = (0.6f + 1.8f * p).dp.toPx(), cap = StrokeCap.Round
    )
  }
}

private val LAVA_LOW = Color(0xFFFF5A1F)
private val LAVA_HIGH = Color(0xFFFF2D95)

/**
 * "Lava lamp": warm blobs rising and merging, drawn on a grid of LEDs. Each blob swells with its
 * part of the spectrum (bass on the left, treble on the right); [clock] moves them faster when
 * the music is louder.
 */
internal fun DrawScope.drawLava(values: FloatArray, clock: Float, voice: Boolean, big: Boolean) {
  val blobs = if (big) 8 else 6
  val cell = (if (big) 9f else 6f).dp.toPx()
  val cols = (size.width / cell).toInt().coerceAtLeast(8)
  val rows = (size.height / cell).toInt().coerceAtLeast(4)
  val cw = size.width / cols
  val chh = size.height / rows
  // Blob centres and sizes, in pixels.
  val bx = FloatArray(blobs)
  val by = FloatArray(blobs)
  val br = FloatArray(blobs)
  for (b in 0 until blobs) {
    val band = avg(values, b * Spectrum.BANDS / blobs, (b + 1) * Spectrum.BANDS / blobs)
    val rise = (clock * (0.08f + hash01(b, 31) * 0.1f) + hash01(b, 32)).let { it - kotlin.math.floor(it) }
    bx[b] = size.width * (b + 0.5f) / blobs + sin(clock * 0.9f + b * 1.7f) * size.width * 0.04f
    by[b] = size.height * (1.15f - rise * 1.3f)
    // Slim panel: sized to its height. Tall full screen: sized to its width, so the blobs stay apart.
    br[b] = if (size.height > size.width) size.width * (0.08f + 0.1f * band)
    else minOf(size.width / blobs, size.height) * (0.22f + 0.4f * band)
  }
  val hot = if (voice) LED_VOICE_C else LAVA_HIGH
  val warm = if (voice) LED_VOICE_TOP_C else LAVA_LOW
  for (r in 0 until rows) for (col in 0 until cols) {
    val p = Offset(col * cw + cw / 2, r * chh + chh / 2)
    var field = 0f
    for (b in 0 until blobs) {
      val dx = p.x - bx[b]
      val dy = p.y - by[b]
      field += br[b] * br[b] / (dx * dx + dy * dy + 1f)
    }
    val dotR = minOf(cw, chh) * 0.38f
    if (field > 1f) {
      val t = ((field - 1f) / 2f).coerceIn(0f, 1f)
      val color = Color(
        warm.red + (hot.red - warm.red) * t, warm.green + (hot.green - warm.green) * t, warm.blue + (hot.blue - warm.blue) * t, 1f
      )
      drawCircle(color, dotR, p)
    } else if (field > 0.6f) drawCircle(warm.copy(alpha = (field - 0.6f) * 1.2f), dotR, p) // soft edge
    else drawCircle(LED_OFF, dotR * 0.7f, p)
  }
}

/**
 * "Piano keys": a keyboard whose keys light up and press down with the music: white keys follow
 * the bands (bass on the left); black keys follow the two bands either side of them.
 */
internal fun DrawScope.drawPiano(values: FloatArray, voice: Boolean) {
  val whites = Spectrum.BANDS
  val gap = 2.dp.toPx()
  val kw = (size.width - gap * (whites - 1)) / whites
  val press = 3.dp.toPx()
  val radius = CornerRadius(3.dp.toPx())
  for (k in 0 until whites) {
    val v = values[k].coerceIn(0f, 1f)
    val down = if (v > 0.5f) press * (v - 0.5f) * 2f else 0f
    val x = k * (kw + gap)
    drawRoundRect(Color(0xFFE9E4D8).copy(alpha = 0.16f), Offset(x, down), Size(kw, size.height - press), radius)
    if (v > 0.04f) {
      val lit = ledColor(v, voice)
      // The light fills the key from the bottom, brightest at the front edge.
      val h = (size.height - press) * (0.15f + 0.85f * v)
      drawRoundRect(lit.copy(alpha = 0.35f + 0.5f * v), Offset(x, down + size.height - press - h), Size(kw, h), radius)
    }
  }
  // Black keys, after white keys 1, 2, 4, 5 and 6 of every 7 (C#, D#, F#, G#, A#).
  val blackW = kw * 0.62f
  val blackH = (size.height - press) * 0.6f
  for (k in 0 until whites - 1) {
    if (k % 7 == 2 || k % 7 == 6) continue
    val v = ((values[k] + values[k + 1]) / 2f).coerceIn(0f, 1f)
    val down = if (v > 0.5f) press * (v - 0.5f) * 2f else 0f
    val x = (k + 1) * (kw + gap) - gap / 2 - blackW / 2
    drawRoundRect(Color(0xFF0B0B0D), Offset(x, down), Size(blackW, blackH), radius)
    if (v > 0.25f) drawRoundRect(ledColor(v, voice).copy(alpha = 0.7f * v), Offset(x + blackW * 0.15f, down + blackH * 0.55f), Size(blackW * 0.7f, blackH * 0.38f), radius)
  }
}
