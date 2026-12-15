package com.storiq.app.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import kotlinx.coroutines.isActive

/**
 * The picture for a song with no cover: a vinyl record. While [playing] it turns (about 33 rpm).
 * With [tonearm], an arm swings onto the record as the song plays and lifts off when it pauses.
 * Drawn, so it stays sharp at any size; the record keeps its angle when paused.
 */
@Composable
fun RecordArt(modifier: Modifier, playing: Boolean = false, tonearm: Boolean = false) {
  // Fixed orange and amber, so the label reads the same in dark mode (where the theme's colours go grey).
  val label = Color(0xFFE65100)
  val labelDark = Color(0xFFFFB300)
  val turn = remember { Animatable(0f) }
  LaunchedEffect(playing) {
    // One turn every 1.8 s, carrying on from wherever the record stopped.
    while (playing && isActive) {
      turn.animateTo(turn.value + 360f, tween(1800, easing = LinearEasing))
      turn.snapTo(turn.value % 360f)
    }
  }
  // The arm rests off the record (0) and sits on the outer grooves while playing (1).
  val arm by animateFloatAsState(if (playing) 1f else 0f, tween(700), label = "tonearm")

  Canvas(modifier) {
    val side = size.minDimension
    // Leave room on the right for the arm in the big picture.
    val r = side * (if (tonearm) 0.38f else 0.44f)
    val c = if (tonearm) Offset(size.width * 0.44f, size.height * 0.52f) else center

    // A soft shadow under the record.
    drawCircle(Color.Black.copy(alpha = 0.25f), r * 1.02f, c + Offset(0f, side * 0.012f))
    // The record itself and its grooves.
    drawCircle(Brush.radialGradient(listOf(Color(0xFF2B2B2B), Color(0xFF111111)), c, r), r, c)
    val grooves = if (side > 200f) 14 else 4
    for (i in 0 until grooves) {
      val gr = r * (0.42f + 0.56f * i / grooves)
      drawCircle(Color.White.copy(alpha = if (i % 3 == 0) 0.09f else 0.045f), gr, c, style = Stroke(width = side * 0.0025f + 0.5f))
    }

    // The parts that turn: the label (two-tone, so the turning shows) and a bright groove streak.
    rotate(turn.value, c) {
      drawCircle(label, r * 0.36f, c)
      drawArc(labelDark, startAngle = 0f, sweepAngle = 180f, useCenter = true,
        topLeft = Offset(c.x - r * 0.36f, c.y - r * 0.36f), size = Size(r * 0.72f, r * 0.72f))
      drawCircle(Color.White.copy(alpha = 0.85f), r * 0.05f, Offset(c.x, c.y - r * 0.24f))
      drawArc(Color.White.copy(alpha = 0.10f), startAngle = 200f, sweepAngle = 35f, useCenter = false,
        topLeft = Offset(c.x - r * 0.8f, c.y - r * 0.8f), size = Size(r * 1.6f, r * 1.6f),
        style = Stroke(width = r * 0.05f, cap = StrokeCap.Round))
    }
    // Light falling on the record stays put while it turns.
    drawArc(Color.White.copy(alpha = 0.13f), startAngle = 300f, sweepAngle = 40f, useCenter = false,
      topLeft = Offset(c.x - r * 0.9f, c.y - r * 0.9f), size = Size(r * 1.8f, r * 1.8f),
      style = Stroke(width = r * 0.08f, cap = StrokeCap.Round))
    drawArc(Color.White.copy(alpha = 0.08f), startAngle = 120f, sweepAngle = 30f, useCenter = false,
      topLeft = Offset(c.x - r * 0.7f, c.y - r * 0.7f), size = Size(r * 1.4f, r * 1.4f),
      style = Stroke(width = r * 0.06f, cap = StrokeCap.Round))
    // Spindle.
    drawCircle(Color(0xFFDADADA), r * 0.035f, c)

    if (tonearm) {
      val pivot = Offset(size.width * 0.88f, size.height * 0.14f)
      val length = side * 0.62f
      // Resting: the arm hangs straight down beside the record. Playing: it swings in over it.
      rotate(arm * 24f, pivot) {
        val end = Offset(pivot.x, pivot.y + length)
        val elbow = Offset(pivot.x, pivot.y + length * 0.78f)
        val steel = Color(0xFFCFCFCF)
        drawLine(steel, pivot, elbow, strokeWidth = side * 0.018f, cap = StrokeCap.Round)
        drawLine(steel, elbow, end + Offset(-side * 0.04f, 0f), strokeWidth = side * 0.018f, cap = StrokeCap.Round)
        // Head shell with the needle.
        drawRoundRect(Color(0xFF3A3A3A), topLeft = end + Offset(-side * 0.075f, -side * 0.02f),
          size = Size(side * 0.07f, side * 0.06f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(side * 0.01f))
        // Counterweight behind the pivot.
        drawRoundRect(Color(0xFF444444), topLeft = pivot + Offset(-side * 0.03f, -side * 0.09f),
          size = Size(side * 0.06f, side * 0.07f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(side * 0.012f))
      }
      // Pivot base.
      drawCircle(Color(0xFF555555), side * 0.05f, pivot)
      drawCircle(Color(0xFFBDBDBD), side * 0.025f, pivot)
    }
  }
}
