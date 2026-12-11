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
