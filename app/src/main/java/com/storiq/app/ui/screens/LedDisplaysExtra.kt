package com.storiq.app.ui.screens

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.storiq.app.data.audio.Spectrum
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// ============================================================== LED displays: disco floor, helix, blob, galaxy, kaleidoscope, 3D bars

/** Mean of bands [from] until [to]. */
private fun band(values: FloatArray, from: Int, to: Int): Float {
  var s = 0f
  for (i in from until to) s += values[i]
  return (s / (to - from).coerceAtLeast(1)).coerceIn(0f, 1f)
}

private val DISCO = listOf(Color(0xFFFF2D95), Color(0xFF7C4DFF), Color(0xFF00E5FF), Color(0xFF76FF03), Color(0xFFFFEA00), Color(0xFFFF6D00))
private val HELIX_A = Color(0xFF00E5FF)
private val HELIX_B = Color(0xFFFF4081)
private val GALAXY_CORE = Color(0xFFFFF1C9)
private val GALAXY_ARM = Color(0xFF9FA8FF)

private fun mix(a: Color, b: Color, t: Float) = Color(
  a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t, 1f
)

/**
 * "Disco floor": a grid of coloured tiles. Each column is a part of the spectrum (bass on the
 * left); its tiles light from the floor up as that part gets louder, and the colours drift.
 */
internal fun DrawScope.drawDisco(values: FloatArray, clock: Float, voice: Boolean, big: Boolean) {
  val cols = Spectrum.BANDS
  val rows = if (big) 14 else 6
  val gap = 2.dp.toPx()
  val tw = (size.width - gap * (cols - 1)) / cols
  val th = (size.height - gap * (rows - 1)) / rows
  val radius = CornerRadius(2.dp.toPx())
  val shift = (clock * 0.5f).toInt()
  for (c in 0 until cols) {
    val lit = (values[c].coerceIn(0f, 1f) * rows).toInt()
    for (r in 0 until rows) {
      val fromFloor = rows - 1 - r
      val on = fromFloor < lit
      val color = if (voice) LED_VOICE_C else DISCO[(c + r + shift) % DISCO.size]
      drawRoundRect(
        if (on) color.copy(alpha = 0.55f + 0.45f * (fromFloor + 1f) / rows) else LED_OFF,
        topLeft = Offset(c * (tw + gap), r * (th + gap)), size = Size(tw, th), cornerRadius = radius
      )
    }
  }
}

/**
 * "DNA helix": two strands twisting around each other with rungs between them. The bass sets how
 * wide the twist opens, the treble how bright the rungs glow; louder music turns it faster.
 */
internal fun DrawScope.drawHelix(values: FloatArray, clock: Float, voice: Boolean, big: Boolean) {
  val bass = band(values, 0, 4)
  val treble = band(values, Spectrum.BANDS - 5, Spectrum.BANDS)
  val points = if (big) 48 else 32
  val midY = size.height / 2
  val amp = size.height * (0.18f + 0.3f * bass)
  val dot = (if (big) 4f else 2.6f).dp.toPx()
  val a = if (voice) LED_VOICE_C else HELIX_A
  val b = if (voice) LED_VOICE_TOP_C else HELIX_B
  for (i in 0 until points) {
    val x = size.width * (i + 0.5f) / points
    val phase = i * 0.35f + clock * 2.2f
    val s = sin(phase)
    val depth = cos(phase) // > 0: in front
    val y1 = midY + amp * s
    val y2 = midY - amp * s
    val v = values[(i * Spectrum.BANDS / points).coerceAtMost(Spectrum.BANDS - 1)]
    if (i % 2 == 0) drawLine(Color.White.copy(alpha = 0.12f + 0.5f * treble * v), Offset(x, y1), Offset(x, y2), strokeWidth = 1.dp.toPx())
    val front = 0.55f + 0.45f * depth
    val back = 0.55f - 0.45f * depth
    drawCircle(a.copy(alpha = front.coerceIn(0.15f, 1f)), dot * (0.7f + 0.5f * front), Offset(x, y1))
    drawCircle(b.copy(alpha = back.coerceIn(0.15f, 1f)), dot * (0.7f + 0.5f * back), Offset(x, y2))
  }
}

/**
 * "Sound blob": a glowing ring that bulges outwards where each part of the spectrum is loud,
 * like a drop of liquid shaken by the music. Slowly turns.
 */
internal fun DrawScope.drawBlob(values: FloatArray, level: Float, clock: Float, voice: Boolean) {
  val c = Offset(size.width / 2, size.height / 2)
  val base = minOf(size.width, size.height) * 0.26f
  val points = 96
  val path = Path()
  for (k in 0..points) {
    val t = k.toFloat() / points
    // Mirrored around the circle so the shape joins up smoothly.
    val pos = (if (t < 0.5f) t * 2 else (1 - t) * 2) * (Spectrum.BANDS - 1)
    val i = pos.toInt().coerceAtMost(Spectrum.BANDS - 2)
    val f = pos - i
    val v = values[i] * (1 - f) + values[i + 1] * f
    val r = base * (1f + 0.75f * v + 0.06f * sin(t * 2 * PI.toFloat() * 5 + clock * 3))
    val ang = t * 2 * PI.toFloat() + clock * 0.3f
    val p = Offset(c.x + cos(ang) * r, c.y + sin(ang) * r * (size.height / size.width).coerceIn(0.6f, 1.2f))
    if (k == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
  }
  path.close()
  val color = if (voice) LED_VOICE_C else mix(Color(0xFF00E5FF), Color(0xFFFF2D95), level.coerceIn(0f, 1f))
  drawPath(path, color.copy(alpha = 0.18f))
  drawPath(path, color.copy(alpha = 0.35f), style = Stroke(width = 7.dp.toPx()))
  drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
  drawCircle(color.copy(alpha = 0.25f + 0.5f * level), base * 0.18f * (1 + level), c)
}

/**
 * "Galaxy": stars on two spiral arms around a bright core. The core swells with the bass; stars
 * further out twinkle with the higher bands. It turns faster when the music is louder.
 */
internal fun DrawScope.drawGalaxy(values: FloatArray, clock: Float, voice: Boolean, big: Boolean) {
  val c = Offset(size.width / 2, size.height / 2)
  val rMax = minOf(size.width, size.height) * 0.48f
  val squash = (size.height / size.width).coerceIn(0.45f, 1f)
  val stars = if (big) 220 else 140
  val bass = band(values, 0, 4)
  for (s in 0 until stars) {
    val arm = s % 2
    val d = ((s * 0.61803f) % 1f) // spread along the arm
    val r = rMax * (0.08f + 0.92f * d)
    val ang = arm * PI.toFloat() + d * 5.5f + clock * 0.4f + ((s * 7919) % 100) / 100f * 0.5f
    val v = values[(d * (Spectrum.BANDS - 1)).toInt()]
    val p = Offset(c.x + cos(ang) * r, c.y + sin(ang) * r * squash)
    val color = if (voice) LED_VOICE_C else mix(GALAXY_CORE, GALAXY_ARM, d)
    drawCircle(color.copy(alpha = (0.25f + 0.75f * v).coerceAtMost(1f)), (0.8f + 2.2f * v).dp.toPx(), p)
  }
  val core = rMax * (0.07f + 0.12f * bass)
  drawCircle((if (voice) LED_VOICE_TOP_C else GALAXY_CORE).copy(alpha = 0.25f), core * 2.2f, c)
  drawCircle(if (voice) LED_VOICE_TOP_C else GALAXY_CORE, core, c)
}

/**
 * "Kaleidoscope": the spectrum drawn as coloured petals and mirrored into eight slices, turning
 * slowly, so every beat makes a new symmetric pattern.
 */
internal fun DrawScope.drawKaleidoscope(values: FloatArray, clock: Float, voice: Boolean) {
  val c = Offset(size.width / 2, size.height / 2)
  val rMax = minOf(size.width, size.height) * 0.5f
  val slices = 8
  val petals = 6
  for (sl in 0 until slices) {
    rotate(degrees = sl * 360f / slices + clock * 12f, pivot = c) {
      val mirror = if (sl % 2 == 0) 1f else -1f
      for (p in 0 until petals) {
        val v = band(values, p * Spectrum.BANDS / petals, (p + 1) * Spectrum.BANDS / petals)
        val dist = rMax * (0.15f + 0.13f * p)
        val ang = (0.22f + 0.05f * sin(clock + p)) * mirror
        val pos = Offset(c.x + cos(ang) * dist, c.y + sin(ang) * dist)
        val color = if (voice) LED_VOICE_C else DISCO[(p + sl / 2) % DISCO.size]
        drawCircle(color.copy(alpha = 0.2f + 0.8f * v), rMax * (0.03f + 0.07f * v), pos)
      }
    }
  }
  drawCircle(Color.White.copy(alpha = 0.6f), rMax * 0.04f, c)
}

/**
 * "3D bars": the spectrum as solid blocks in perspective, each with a lit top and a shaded side,
 * standing on a grid floor.
 */
internal fun DrawScope.draw3dBars(values: FloatArray, peaks: FloatArray, voice: Boolean) {
  val n = Spectrum.BANDS
  val depth = minOf(size.width / n * 0.45f, size.height * 0.12f)
  val floor = size.height - 2.dp.toPx()
  val usable = size.width - depth
  val bw = usable / n * 0.72f
  val step = usable / n
  // Floor lines.
  for (k in 0..4) {
    val y = floor - depth * k / 4f
    drawLine(LED_OFF, Offset(depth * k / 4f, y), Offset(usable + depth * k / 4f, y), strokeWidth = 1.dp.toPx())
  }
  for (i in 0 until n) {
    val v = values[i].coerceIn(0f, 1f)
    val h = (floor - depth) * (0.03f + 0.97f * v)
    val x = i * step + (step - bw) / 2
    val top = floor - h
    val front = ledColor(v, voice)
    val side = front.copy(alpha = 1f).let { Color(it.red * 0.55f, it.green * 0.55f, it.blue * 0.55f, 1f) }
    val lid = Color((front.red + 1f) / 2, (front.green + 1f) / 2, (front.blue + 1f) / 2, 1f)
    // Side face.
    val sidePath = Path().apply {
      moveTo(x + bw, top); lineTo(x + bw + depth, top - depth); lineTo(x + bw + depth, floor - depth); lineTo(x + bw, floor); close()
    }
    drawPath(sidePath, side)
    // Top face.
    val topPath = Path().apply {
      moveTo(x, top); lineTo(x + depth, top - depth); lineTo(x + bw + depth, top - depth); lineTo(x + bw, top); close()
    }
    drawPath(topPath, lid)
    drawRect(front, Offset(x, top), Size(bw, h))
    // Peak marker floating above.
    val pk = (floor - depth) * (0.03f + 0.97f * peaks[i].coerceIn(0f, 1f))
    drawLine(lid.copy(alpha = 0.8f), Offset(x + depth * 0.5f, floor - pk - depth * 0.5f), Offset(x + bw + depth * 0.5f, floor - pk - depth * 0.5f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
  }
}
