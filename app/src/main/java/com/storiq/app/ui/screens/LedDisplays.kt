package com.storiq.app.ui.screens

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.storiq.app.data.audio.Spectrum
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** What the LED panel in the player shows. Tap cycles through the ticked ones; hold opens settings. */
internal enum class VisualMode(val label: String) {
  SPECTRUM("Spectrum"),
  MIRROR("Mirror bars"),
  PEAKS("Peak dots"),
  METER("L / R meter"),
  ANALOG("Analog VU"),
  SCOPE("Oscilloscope"),
  EYE("Magic eye"),
  RADIAL("Radial"),
  WATERFALL("Waterfall"),
  DOTWAVE("LED wave"),
  CENTER("Centre out"),
  FLAMES("Flames"),
  BUBBLES("Pulse dots"),
  CURVE("Spectrum line"),
  ARCS("LED arcs"),
  SCANNER("Scanner"),
  RAIN("Code rain"),
  RIPPLES("Ripples"),
  SKYLINE("Skyline"),
  HEARTBEAT("Heartbeat"),
  FIREWORKS("Fireworks"),
  WARP("Warp speed"),
  LAVA("Lava lamp"),
  PIANO("Piano keys"),
  DISCO("Disco floor"),
  HELIX("DNA helix"),
  BLOB("Sound blob"),
  GALAXY("Galaxy"),
  KALEIDO("Kaleidoscope"),
  BARS3D("3D bars"),
  NAME("Name"),
  OFF("Off")
}

/** How the name display reacts to the music. */
internal enum class NameStyle(val label: String) {
  FILL("Fill"),
  PULSE("Pulse"),
  SCROLL("Scroll")
}

/** Saved choices for the LED panel: the name, its style, the default display and the tap cycle. */
internal object LedPrefs {
  private var prefs: SharedPreferences? = null
  private val _name = MutableStateFlow("StorIQ")
  val name: StateFlow<String> = _name.asStateFlow()
  private val _style = MutableStateFlow(NameStyle.FILL)
  val style: StateFlow<NameStyle> = _style.asStateFlow()
  private val _default = MutableStateFlow(VisualMode.SPECTRUM)
  val defaultMode: StateFlow<VisualMode> = _default.asStateFlow()
  private val _cycle = MutableStateFlow(VisualMode.entries.toSet())
  val cycle: StateFlow<Set<VisualMode>> = _cycle.asStateFlow()
  const val MAX_NAME = 16
  /** The displays the first version had, for phones that saved a cycle before "known" existed. */
  private val FIRST_MODES = setOf("SPECTRUM", "MIRROR", "PEAKS", "METER", "ANALOG", "SCOPE", "EYE", "NAME", "OFF")

  fun init(context: Context) {
    if (prefs != null) return
    val p = context.applicationContext.getSharedPreferences("storiq_led_display", Context.MODE_PRIVATE)
    prefs = p
    _name.value = p.getString("name", null) ?: "StorIQ"
    _style.value = runCatching { NameStyle.valueOf(p.getString("style", null)!!) }.getOrDefault(NameStyle.FILL)
    _default.value = runCatching { VisualMode.valueOf(p.getString("default", null)!!) }.getOrDefault(VisualMode.SPECTRUM)
    _cycle.value = p.getStringSet("cycle", null)
      ?.mapNotNull { n -> VisualMode.entries.firstOrNull { it.name == n } }?.toSet()
      ?.takeIf { it.isNotEmpty() } ?: VisualMode.entries.toSet()
    // Displays added in an update join the tap cycle once, even when it was customised before.
    val known = p.getStringSet("known", null) ?: FIRST_MODES
    val added = VisualMode.entries.filter { it.name !in known }
    if (added.isNotEmpty() && p.contains("cycle")) {
      _cycle.value = _cycle.value + added
      p.edit().putStringSet("cycle", _cycle.value.map { it.name }.toSet()).apply()
    }
    p.edit().putStringSet("known", VisualMode.entries.map { it.name }.toSet()).apply()
  }

  fun setName(v: String) {
    _name.value = v.take(MAX_NAME)
    prefs?.edit()?.putString("name", _name.value)?.apply()
  }

  fun setStyle(v: NameStyle) {
    _style.value = v
    prefs?.edit()?.putString("style", v.name)?.apply()
  }

  fun setDefault(v: VisualMode) {
    _default.value = v
    prefs?.edit()?.putString("default", v.name)?.apply()
  }

  /** Ticks a mode in or out of the tap cycle (at least one stays ticked). */
  fun toggleCycle(v: VisualMode) {
    val now = _cycle.value.toMutableSet().apply { if (!add(v)) remove(v) }
    if (now.isEmpty()) return
    _cycle.value = now
    prefs?.edit()?.putStringSet("cycle", now.map { it.name }.toSet())?.apply()
  }

  /** The mode after [current] among the ticked ones. */
  fun next(current: VisualMode): VisualMode {
    val list = VisualMode.entries.filter { it in _cycle.value || it == current }
    return list[(list.indexOf(current) + 1) % list.size]
  }
}

// ============================================================== settings sheet

/** Bottom sheet opened by holding the LED panel. [preview] draws a live panel for the given mode. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DisplaySettings(current: VisualMode, onShow: (VisualMode) -> Unit, preview: @Composable (VisualMode) -> Unit) {
  val context = LocalContext.current
  val name by LedPrefs.name.collectAsStateWithLifecycle()
  val style by LedPrefs.style.collectAsStateWithLifecycle()
  val default by LedPrefs.defaultMode.collectAsStateWithLifecycle()
  val cycle by LedPrefs.cycle.collectAsStateWithLifecycle()
  val vintage by com.storiq.app.ui.theme.PlayerLook.vintage.collectAsStateWithLifecycle()
  val dim = MaterialTheme.colorScheme.onSurfaceVariant
  Column(
    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 20.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    Text("Display settings", fontWeight = FontWeight.Bold, fontSize = 15.sp)

    // ---- name
    SectionLabel("NAME")
    preview(VisualMode.NAME)
    NameField(name)
    // \uFE0E keeps ♥ ♪ ★ as plain text symbols, not big colour emoji.
    Text("Letters, numbers and \u2665\uFE0E \u266A\uFE0E \u2605\uFE0E - . ! &", fontSize = 10.sp, color = dim)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
      NameStyle.entries.forEach { s -> SettingChip(s.label, style == s) { LedPrefs.setStyle(s) } }
      Spacer(Modifier.weight(1f))
      if (current != VisualMode.NAME) SettingChip("Show now", false, outlinedOnly = true) { onShow(VisualMode.NAME) }
    }
    Text(
      when (style) {
        NameStyle.FILL -> "Each letter fills up with the music under it: bass on the left, treble on the right."
        NameStyle.PULSE -> "The whole name glows brighter with the beat."
        NameStyle.SCROLL -> "The name slides across and lights up with the music."
      },
      fontSize = 10.sp, color = dim
    )

    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)

    // ---- default display: one row with a dropdown
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text("When the player opens", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text("The display shown first", fontSize = 10.sp, color = dim)
      }
      var open by remember { mutableStateOf(false) }
      Box {
        SettingChip(default.label, selected = true, trailing = Icons.Default.ArrowDropDown) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
          VisualMode.entries.forEach { m ->
            DropdownMenuItem(
              text = { Text(m.label, fontSize = 13.sp, fontWeight = if (m == default) FontWeight.Bold else FontWeight.Normal) },
              trailingIcon = { if (m == default) Icon(Icons.Default.Check, null, Modifier.size(16.dp)) },
              onClick = { LedPrefs.setDefault(m); onShow(m); open = false }
            )
          }
        }
      }
    }

    // ---- golden look
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text("Golden vintage player", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text("Walnut and brass, like an old hi-fi. Off: the earlier look.", fontSize = 10.sp, color = dim)
      }
      com.storiq.app.ui.components.AppSwitch(checked = vintage, onCheckedChange = { com.storiq.app.ui.theme.PlayerLook.setVintage(context, it) })
    }

    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)

    // ---- tap cycle
    SectionLabel("TAP CYCLES THROUGH")
    // Even 3-column grid, so every chip lines up.
    VisualMode.entries.chunked(3).forEach { rowModes ->
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        rowModes.forEach { m ->
          SettingChip(m.label, m in cycle, showCheck = true, modifier = Modifier.weight(1f)) { LedPrefs.toggleCycle(m) }
        }
        repeat(3 - rowModes.size) { Spacer(Modifier.weight(1f)) }
      }
    }
    Text("Untick the ones you don't use, so a tap goes straight to your favourites.", fontSize = 10.sp, color = dim)
  }
}

@Composable
private fun SectionLabel(text: String) {
  Text(text, fontSize = 10.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
}

/** 32 dp chip with an 11 sp label, like the player's other chips. */
@Composable
private fun SettingChip(
  label: String,
  selected: Boolean,
  showCheck: Boolean = false,
  outlinedOnly: Boolean = false,
  trailing: androidx.compose.ui.graphics.vector.ImageVector? = null,
  modifier: Modifier = Modifier,
  onClick: () -> Unit
) {
  FilterChip(
    selected = selected && !outlinedOnly,
    onClick = onClick,
    label = { Text(label, fontSize = 11.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
    leadingIcon = if (showCheck && selected) ({ Icon(Icons.Default.Check, null, Modifier.size(14.dp)) }) else null,
    trailingIcon = trailing?.let { t -> { Icon(t, null, Modifier.size(16.dp)) } },
    modifier = modifier.height(32.dp)
  )
}

/** Compact one-line text box (40 dp, like the Audio search) with the character count inside. */
@Composable
private fun NameField(name: String) {
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
    modifier = Modifier.fillMaxWidth().height(40.dp)
  ) {
    Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Default.Edit, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
      Spacer(Modifier.width(8.dp))
      Box(Modifier.weight(1f)) {
        if (name.isEmpty()) Text("Type a name to show", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        BasicTextField(
          value = name,
          onValueChange = { LedPrefs.setName(it) },
          singleLine = true,
          textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
          cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
          keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
          modifier = Modifier.fillMaxWidth()
        )
      }
      Text("${name.length}/${LedPrefs.MAX_NAME}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

// ============================================================== mirror bars & peak dots

/** Bars growing up and down from a centre line. */
internal fun DrawScope.drawMirror(values: FloatArray, peaks: FloatArray, voice: Boolean, half: Int = 5) {
  val columns = Spectrum.BANDS
  val gap = 2.dp.toPx()
  val colW = (size.width - gap * (columns - 1)) / columns
  val mid = size.height / 2
  val segH = (mid - gap / 2 - gap * (half - 1)) / half
  for (c in 0 until columns) {
    val lit = (values[c] * half).roundToInt()
    val peakSeg = (peaks[c] * half).roundToInt()
    for (sgm in 0 until half) {
      val on = sgm < lit
      val isPeak = sgm == peakSeg - 1 && peakSeg > lit
      val color = if (on || isPeak) ledColor((sgm + 1f) / half, voice) else LED_OFF
      val x = c * (colW + gap)
      val dy = gap / 2 + sgm * (segH + gap)
      drawRoundRect(color, Offset(x, mid - dy - segH), Size(colW, segH), CornerRadius(1.5.dp.toPx()))
      drawRoundRect(color.copy(alpha = if (color == LED_OFF) 1f else 0.75f), Offset(x, mid + dy), Size(colW, segH), CornerRadius(1.5.dp.toPx()))
    }
  }
}

/** Only the falling peak LEDs, each with a faint trail: "LED rain". */
internal fun DrawScope.drawPeakDots(values: FloatArray, peaks: FloatArray, voice: Boolean, segments: Int = 10) {
  val columns = Spectrum.BANDS
  val gap = 2.dp.toPx()
  val colW = (size.width - gap * (columns - 1)) / columns
  val segH = (size.height - gap * (segments - 1)) / segments
  for (c in 0 until columns) {
    val peakSeg = (peaks[c] * segments).roundToInt().coerceIn(0, segments)
    val lit = (values[c] * segments).roundToInt()
    for (sgm in 0 until segments) {
      val top = Offset(c * (colW + gap), size.height - (sgm + 1) * segH - sgm * gap)
      val color = when {
        sgm == peakSeg - 1 -> ledColor((sgm + 1f) / segments, voice)
        sgm == peakSeg - 2 -> ledColor((sgm + 1f) / segments, voice).copy(alpha = 0.35f)
        sgm < lit && sgm == 0 -> ledColor(0.1f, voice).copy(alpha = 0.5f) // a glow on the floor
        else -> LED_OFF
      }
      drawRoundRect(color, top, Size(colW, segH), CornerRadius(1.5.dp.toPx()))
    }
  }
}

// ============================================================== radial, waterfall, LED wave, centre out

/**
 * "Radial": LED spokes around a glowing hub, like a sunburst. Bass at the top, treble at the bottom,
 * mirrored left and right; the hub brightens with the overall level.
 */
internal fun DrawScope.drawRadial(values: FloatArray, peaks: FloatArray, level: Float, voice: Boolean, segments: Int) {
  // An oval that fills the panel: a wide burst on the slim panel, a round one full screen.
  val c = Offset(size.width / 2, size.height / 2)
  val rx = size.width / 2 * 0.98f
  val ry = size.height / 2 * 0.98f
  val innerFrac = 0.28f
  val spokes = Spectrum.BANDS * 2
  val thick = (minOf(rx, ry) * 0.09f).coerceIn(2.dp.toPx(), 5.dp.toPx())
  for (i in 0 until spokes) {
    val band = if (i < Spectrum.BANDS) i else spokes - 1 - i
    val angle = -Math.PI / 2 + 2 * Math.PI * (i + 0.5) / spokes
    val dx = kotlin.math.cos(angle).toFloat() * rx
    val dy = kotlin.math.sin(angle).toFloat() * ry
    val lit = (values[band] * segments).roundToInt()
    val peakSeg = (peaks[band] * segments).roundToInt()
    val step = (1f - innerFrac) / segments
    for (sgm in 0 until segments) {
      val on = sgm < lit || (sgm == peakSeg - 1 && peakSeg > lit)
      val f0 = innerFrac + sgm * step + step * 0.2f
      val f1 = innerFrac + (sgm + 1) * step - step * 0.2f
      drawLine(
        if (on) ledColor((sgm + 1f) / segments, voice) else LED_OFF,
        Offset(c.x + dx * f0, c.y + dy * f0), Offset(c.x + dx * f1, c.y + dy * f1),
        strokeWidth = thick, cap = StrokeCap.Round
      )
    }
  }
  // Glowing hub, an oval like the burst, brighter and bigger with the level.
  val hub = ledColor(0.2f, voice)
  val hw = rx * innerFrac * 0.8f
  val hh = ry * innerFrac * 0.8f
  drawOval(LED_OFF, Offset(c.x - hw, c.y - hh), Size(hw * 2, hh * 2))
  val g = 0.7f + 0.3f * level.coerceIn(0f, 1f)
  drawOval(hub.copy(alpha = 0.15f + 0.7f * level.coerceIn(0f, 1f)), Offset(c.x - hw * g, c.y - hh * g), Size(hw * 2 * g, hh * 2 * g))
}

/**
 * "Waterfall": the spectrum's recent history scrolling down, newest at the top. Each LED's
 * brightness is how loud that band was, so the music leaves a moving picture.
 */
internal fun DrawScope.drawWaterfall(history: List<FloatArray>, voice: Boolean, rows: Int) {
  val columns = Spectrum.BANDS
  val gap = 2.dp.toPx()
  val colW = (size.width - gap * (columns - 1)) / columns
  val rowH = (size.height - gap * (rows - 1)) / rows
  for (r in 0 until rows) {
    val line = history.getOrNull(history.size - 1 - r)
    for (col in 0 until columns) {
      val v = line?.get(col) ?: 0f
      val color = if (v < 0.06f) LED_OFF else ledColor(v, voice).copy(alpha = (0.25f + v * 0.75f).coerceAtMost(1f))
      drawRoundRect(color, Offset(col * (colW + gap), r * (rowH + gap)), Size(colW, rowH), CornerRadius(1.5.dp.toPx()))
    }
  }
}

/** "LED wave": the sound wave drawn on a grid of LED dots, like a dot-matrix scope. */
internal fun DrawScope.drawDotWave(wave: FloatArray, gain: Float, voice: Boolean, columns: Int) {
  // Square cells: as many rows as fit (odd, so there is a middle line), at least 7.
  val cellW = size.width / columns
  val rows = ((size.height / cellW).toInt().let { if (it % 2 == 0) it - 1 else it }).coerceAtLeast(7)
  val cellH = size.height / rows
  val r = minOf(cellW, cellH) * 0.36f
  for (col in 0 until columns) {
    val v = (wave[col * wave.size / columns] * gain).coerceIn(-1f, 1f)
    val row = ((1f - v) / 2f * (rows - 1)).roundToInt()
    val color = ledColor(kotlin.math.abs(v), voice)
    for (rr in 0 until rows) {
      val center = Offset(col * cellW + cellW / 2, rr * cellH + cellH / 2)
      val d = kotlin.math.abs(rr - row)
      when (d) {
        0 -> { drawCircle(color.copy(alpha = 0.3f), r * 1.7f, center); drawCircle(color, r, center) }
        1 -> drawCircle(color.copy(alpha = 0.35f), r, center)
        else -> drawCircle(LED_OFF, r * 0.8f, center)
      }
    }
  }
}

/** "Centre out": bass in the middle, treble towards both edges, bars rising from the floor. */
internal fun DrawScope.drawCenterOut(values: FloatArray, peaks: FloatArray, voice: Boolean, segments: Int) {
  val columns = Spectrum.BANDS * 2
  val gap = 2.dp.toPx()
  val colW = (size.width - gap * (columns - 1)) / columns
  val segH = (size.height - gap * (segments - 1)) / segments
  for (col in 0 until columns) {
    val band = if (col < Spectrum.BANDS) Spectrum.BANDS - 1 - col else col - Spectrum.BANDS
    val lit = (values[band] * segments).roundToInt()
    val peakSeg = (peaks[band] * segments).roundToInt().coerceIn(0, segments)
    for (sgm in 0 until segments) {
      val on = sgm < lit || (sgm == peakSeg - 1 && peakSeg > lit)
      drawRoundRect(
        if (on) ledColor((sgm + 1f) / segments, voice) else LED_OFF,
        Offset(col * (colW + gap), size.height - (sgm + 1) * segH - sgm * gap), Size(colW, segH), CornerRadius(1.5.dp.toPx())
      )
    }
  }
}

private val FLAME_HOT = Color(0xFFFFE27A)
private val FLAME_MID = Color(0xFFFF8A1F)
private val FLAME_TOP = Color(0xFFE5321E)

/** "Flames": bars that burn yellow at the base, orange in the middle and red at the tips. */
internal fun DrawScope.drawFlames(values: FloatArray, peaks: FloatArray, segments: Int) {
  val columns = Spectrum.BANDS
  val gap = 2.dp.toPx()
  val colW = (size.width - gap * (columns - 1)) / columns
  val segH = (size.height - gap * (segments - 1)) / segments
  for (col in 0 until columns) {
    val lit = (values[col] * segments).roundToInt()
    val peakSeg = (peaks[col] * segments).roundToInt().coerceIn(0, segments)
    for (sgm in 0 until segments) {
      val f = (sgm + 1f) / segments
      val flame = when { f > 0.7f -> FLAME_TOP; f > 0.4f -> FLAME_MID; else -> FLAME_HOT }
      val color = when {
        sgm < lit -> flame.copy(alpha = if (sgm == lit - 1) 0.75f else 1f) // the tip flickers softer
        sgm == peakSeg - 1 && peakSeg > lit -> FLAME_MID.copy(alpha = 0.45f) // a spark above
        else -> LED_OFF
      }
      drawRoundRect(color, Offset(col * (colW + gap), size.height - (sgm + 1) * segH - sgm * gap), Size(colW, segH), CornerRadius(1.5.dp.toPx()))
    }
  }
}

/** "Pulse dots": one LED circle per band that swells with it; a thin ring marks the recent peak. */
internal fun DrawScope.drawBubbles(values: FloatArray, peaks: FloatArray, voice: Boolean) {
  // One row on a wide panel; a 4 × 4 grid (bass top-left) when the panel is tall.
  val grid = size.height > size.width
  val perRow = if (grid) 4 else Spectrum.BANDS
  val rows = Spectrum.BANDS / perRow
  val cellW = size.width / perRow
  val cellH = size.height / rows
  val maxR = minOf(cellW, cellH) / 2 * 0.9f
  for (col in 0 until Spectrum.BANDS) {
    val center = Offset((col % perRow) * cellW + cellW / 2, (col / perRow) * cellH + cellH / 2)
    val v = values[col].coerceIn(0f, 1f)
    drawCircle(LED_OFF, maxR * 0.3f, center)
    if (v > 0.03f) {
      val color = ledColor(v, voice)
      drawCircle(color.copy(alpha = 0.25f), maxR * (0.3f + 0.7f * v) * 1.25f, center)
      drawCircle(color, maxR * (0.3f + 0.7f * v), center)
    }
    val p = peaks[col].coerceIn(0f, 1f)
    if (p > v + 0.05f) drawCircle(ledColor(p, voice).copy(alpha = 0.6f), maxR * (0.3f + 0.7f * p), center, style = Stroke(1.2.dp.toPx()))
  }
}

/** "Spectrum line": a smooth glowing curve over the bands with a soft fill, like a studio analyser. */
internal fun DrawScope.drawCurve(values: FloatArray, peaks: FloatArray, voice: Boolean) {
  val n = Spectrum.BANDS
  val pts = (0 until n).map { i -> Offset(size.width * i / (n - 1), size.height * (1f - values[i].coerceIn(0f, 1f) * 0.94f)) }
  val line = Path().apply {
    moveTo(pts[0].x, pts[0].y)
    for (i in 1 until n) {
      val mid = Offset((pts[i - 1].x + pts[i].x) / 2, (pts[i - 1].y + pts[i].y) / 2)
      quadraticTo(pts[i - 1].x, pts[i - 1].y, mid.x, mid.y)
    }
    lineTo(pts[n - 1].x, pts[n - 1].y)
  }
  val fill = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
  val colors = if (voice) listOf(LED_VOICE_TOP_C, LED_VOICE_C) else listOf(LED_RED_C, LED_AMBER_C, LED_GREEN_C)
  // Faint grid, the fill, a glow, then the line itself.
  for (k in 1 until 4) drawLine(LED_OFF, Offset(0f, size.height * k / 4), Offset(size.width, size.height * k / 4), strokeWidth = 1f)
  drawPath(fill, Brush.verticalGradient(colors.map { it.copy(alpha = 0.28f) }))
  drawPath(line, Brush.verticalGradient(colors), style = Stroke(5.dp.toPx(), cap = StrokeCap.Round), alpha = 0.25f)
  drawPath(line, Brush.verticalGradient(colors), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
  for (i in 0 until n) {
    val y = size.height * (1f - peaks[i].coerceIn(0f, 1f) * 0.94f)
    if (peaks[i] > values[i] + 0.04f) drawCircle(ledColor(peaks[i], voice), 2.dp.toPx(), Offset(pts[i].x, y))
  }
}

/** "LED arcs": a half-circle of LEDs per channel, like the level ring on an amplifier. [level] is 0..1. */
internal fun DrawScope.drawArc(level: Float, voice: Boolean) {
  val segments = 18
  val c = Offset(size.width / 2, size.height * 0.92f)
  val r = minOf(size.width / 2, size.height * 0.92f) * 0.9f
  val thick = r * 0.22f
  val lit = (level.coerceIn(0f, 1f) * segments).roundToInt()
  val sweep = 180f / segments
  for (sgm in 0 until segments) {
    val start = 180f + sgm * sweep + sweep * 0.12f
    drawArc(
      if (sgm < lit) ledColor((sgm + 1f) / segments, voice) else LED_OFF,
      start, sweep * 0.76f, useCenter = false,
      topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2, r * 2), style = Stroke(thick)
    )
  }
  drawCircle(if (lit > 0) ledColor(lit.toFloat() / segments, voice) else LED_OFF, thick * 0.35f, c)
}

// ============================================================== oscilloscope

private val SCOPE_TRACE = Color(0xFF6CFFA0)
private val SCOPE_GRID: Color get() = com.storiq.app.ui.theme.Vintage.pick(Color(0xFF3A2C1E), Color(0xFF2E2E36))

/** Green phosphor trace of the sound wave on a dark screen with a graticule. */
internal fun DrawScope.drawScope(wave: FloatArray, gain: Float) {
  // Graticule.
  for (i in 1 until 8) {
    val x = size.width * i / 8
    drawLine(SCOPE_GRID, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
  }
  for (i in 1 until 4) {
    val y = size.height * i / 4
    drawLine(SCOPE_GRID, Offset(0f, y), Offset(size.width, y), strokeWidth = if (i == 2) 1.5f else 1f)
  }
  val mid = size.height / 2
  val path = Path()
  wave.forEachIndexed { i, v ->
    val x = size.width * i / (wave.size - 1)
    val y = mid - (v * gain).coerceIn(-1f, 1f) * mid * 0.92f
    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
  }
  // Glow, then the sharp line.
  drawPath(path, SCOPE_TRACE.copy(alpha = 0.22f), style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
  drawPath(path, SCOPE_TRACE, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
}

// ============================================================== magic eye

private val EYE_GLOW = Color(0xFF66FF8F)
private val EYE_DEEP = Color(0xFF0F5A2A)

/**
 * A "magic eye" tuning tube (1950s radios): a glowing green disc with a dark shadow wedge at the
 * top that closes as the sound gets louder. [level] is 0..1.
 */
internal fun DrawScope.drawMagicEye(level: Float, label: String) {
  val r = minOf(size.width, size.height) / 2 * 0.92f
  val c = Offset(size.width / 2, size.height / 2)
  // Glass and bezel.
  drawCircle(Color(0xFF0B0805), radius = r * 1.06f, center = c)
  drawCircle(Brush.radialGradient(listOf(Color(0xFF6B5330), Color(0xFF2A1E12)), center = c, radius = r * 1.06f), radius = r * 1.06f, center = c, style = Stroke(2.dp.toPx()))
  // Phosphor disc.
  drawCircle(Brush.radialGradient(listOf(EYE_GLOW, Color(0xFF2FCB62), EYE_DEEP), center = c, radius = r), radius = r, center = c)
  // Shadow wedge at the top: wide when quiet, a thin line when loud.
  val open = (1f - level.coerceIn(0f, 1f)) * 100f + 4f
  drawArc(Color(0xFF071A0D), startAngle = -90f - open / 2, sweepAngle = open, useCenter = true, topLeft = c - Offset(r, r), size = Size(r * 2, r * 2))
  // Bright edges of the wedge, like real phosphor.
  for (side in listOf(-1f, 1f)) {
    val a = Math.toRadians((-90f + side * open / 2).toDouble())
    drawLine(EYE_GLOW, c, c + Offset((cos(a) * r).toFloat(), (sin(a) * r).toFloat()), strokeWidth = 1.5.dp.toPx())
  }
  // Black cap in the middle.
  drawCircle(Color(0xFF050403), radius = r * 0.34f, center = c)
  drawCircle(Color(0xFF3A2C1E), radius = r * 0.34f, center = c, style = Stroke(1.dp.toPx()))
}

// ============================================================== name in LED dots

/**
 * The name in a 5×7 dot-matrix font. Columns map to the spectrum (bass on the left), so the
 * letters react to the music; long names scroll. [timeSec] drives scrolling, [level] the pulse.
 */
internal fun DrawScope.drawName(
  text: String, style: NameStyle, values: FloatArray, level: Float, timeSec: Float, playing: Boolean
) {
  val glyphs = text.uppercase().ifBlank { " " }.map { DOT_FONT[it] ?: DOT_FONT['?']!! }
  val textCols = glyphs.size * 6 - 1
  val rows = 7
  // Dots sized by the height, but at least 24 columns across; centred up and down.
  val pitch = minOf(size.height / rows, size.width / 24f)
  val top = (size.height - pitch * rows) / 2
  val visibleCols = (size.width / pitch).toInt().coerceAtLeast(1)
  val scrolls = style == NameStyle.SCROLL || textCols > visibleCols
  val loop = textCols + 8 // gap before the name comes round again
  val offset = if (scrolls && playing) (timeSec * 9f).toInt() % loop else 0
  // Centre a name that fits; otherwise scroll it through.
  val startCol = if (scrolls) visibleCols - offset - if (playing) 0 else visibleCols else (visibleCols - textCols) / 2
  val dot = pitch * 0.78f
  val pulse = (0.35f + 0.65f * level).coerceIn(0f, 1f)
  for (vc in 0 until visibleCols) {
    var tc = vc - startCol
    if (scrolls && playing) tc = ((tc % loop) + loop) % loop
    val band = (vc * Spectrum.BANDS / visibleCols).coerceIn(0, Spectrum.BANDS - 1)
    val litRows = (values[band] * rows).roundToInt()
    for (row in 0 until rows) {
      val on = tc in 0 until textCols && (tc % 6) < 5 && glyphs[tc / 6][row] shr (4 - tc % 6) and 1 == 1
      val fromBottom = rows - 1 - row
      val color = when {
        !on -> LED_OFF
        !playing -> NAME_IDLE
        style == NameStyle.PULSE -> lerpColor(NAME_IDLE, ledColor(level, false), pulse)
        fromBottom < litRows -> ledColor((fromBottom + 1f) / rows, false)
        else -> NAME_IDLE
      }
      val x = vc * pitch + (pitch - dot) / 2
      val y = top + row * pitch + (pitch - dot) / 2
      drawRoundRect(color, Offset(x, y), Size(dot, dot), CornerRadius(dot * 0.3f))
    }
  }
}

/** Dim warm gold: the name's resting colour. */
private val NAME_IDLE = Color(0xFF8C6A2E)

private fun lerpColor(a: Color, b: Color, t: Float) = Color(
  a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t, 1f
)

/** 5×7 dot-matrix glyphs: 7 rows, 5 bits each (bit 4 = leftmost). */
private val DOT_FONT: Map<Char, IntArray> = mapOf(
  'A' to rows("01110", "10001", "10001", "11111", "10001", "10001", "10001"),
  'B' to rows("11110", "10001", "10001", "11110", "10001", "10001", "11110"),
  'C' to rows("01110", "10001", "10000", "10000", "10000", "10001", "01110"),
  'D' to rows("11100", "10010", "10001", "10001", "10001", "10010", "11100"),
  'E' to rows("11111", "10000", "10000", "11110", "10000", "10000", "11111"),
  'F' to rows("11111", "10000", "10000", "11110", "10000", "10000", "10000"),
  'G' to rows("01110", "10001", "10000", "10111", "10001", "10001", "01111"),
  'H' to rows("10001", "10001", "10001", "11111", "10001", "10001", "10001"),
  'I' to rows("01110", "00100", "00100", "00100", "00100", "00100", "01110"),
  'J' to rows("00111", "00010", "00010", "00010", "00010", "10010", "01100"),
  'K' to rows("10001", "10010", "10100", "11000", "10100", "10010", "10001"),
  'L' to rows("10000", "10000", "10000", "10000", "10000", "10000", "11111"),
  'M' to rows("10001", "11011", "10101", "10101", "10001", "10001", "10001"),
  'N' to rows("10001", "10001", "11001", "10101", "10011", "10001", "10001"),
  'O' to rows("01110", "10001", "10001", "10001", "10001", "10001", "01110"),
  'P' to rows("11110", "10001", "10001", "11110", "10000", "10000", "10000"),
  'Q' to rows("01110", "10001", "10001", "10001", "10101", "10010", "01101"),
  'R' to rows("11110", "10001", "10001", "11110", "10100", "10010", "10001"),
  'S' to rows("01111", "10000", "10000", "01110", "00001", "00001", "11110"),
  'T' to rows("11111", "00100", "00100", "00100", "00100", "00100", "00100"),
  'U' to rows("10001", "10001", "10001", "10001", "10001", "10001", "01110"),
  'V' to rows("10001", "10001", "10001", "10001", "10001", "01010", "00100"),
  'W' to rows("10001", "10001", "10001", "10101", "10101", "10101", "01010"),
  'X' to rows("10001", "10001", "01010", "00100", "01010", "10001", "10001"),
  'Y' to rows("10001", "10001", "10001", "01010", "00100", "00100", "00100"),
  'Z' to rows("11111", "00001", "00010", "00100", "01000", "10000", "11111"),
  '0' to rows("01110", "10001", "10011", "10101", "11001", "10001", "01110"),
  '1' to rows("00100", "01100", "00100", "00100", "00100", "00100", "01110"),
  '2' to rows("01110", "10001", "00001", "00010", "00100", "01000", "11111"),
  '3' to rows("11111", "00010", "00100", "00010", "00001", "10001", "01110"),
  '4' to rows("00010", "00110", "01010", "10010", "11111", "00010", "00010"),
  '5' to rows("11111", "10000", "11110", "00001", "00001", "10001", "01110"),
  '6' to rows("00110", "01000", "10000", "11110", "10001", "10001", "01110"),
  '7' to rows("11111", "00001", "00010", "00100", "01000", "01000", "01000"),
  '8' to rows("01110", "10001", "10001", "01110", "10001", "10001", "01110"),
  '9' to rows("01110", "10001", "10001", "01111", "00001", "00010", "01100"),
  ' ' to rows("00000", "00000", "00000", "00000", "00000", "00000", "00000"),
  '-' to rows("00000", "00000", "00000", "11111", "00000", "00000", "00000"),
  '.' to rows("00000", "00000", "00000", "00000", "00000", "01100", "01100"),
  '!' to rows("00100", "00100", "00100", "00100", "00100", "00000", "00100"),
  '?' to rows("01110", "10001", "00001", "00010", "00100", "00000", "00100"),
  '&' to rows("01100", "10010", "10100", "01000", "10101", "10010", "01101"),
  '\'' to rows("00100", "00100", "01000", "00000", "00000", "00000", "00000"),
  '♥' to rows("00000", "01010", "11111", "11111", "01110", "00100", "00000"),
  '♪' to rows("00100", "00110", "00101", "00100", "01100", "11100", "11000"),
  '★' to rows("00100", "00100", "11111", "01110", "01010", "10001", "00000")
)

private fun rows(vararg r: String) = IntArray(7) { r[it].toInt(2) }
