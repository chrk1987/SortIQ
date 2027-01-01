package com.storiq.app.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The app's layout: clean (default: one-line title bars, slim tabs, flat rows) or classic (cards,
 * banners and chip rows). Chosen in Settings or from the Audio tab's ⋮ menu.
 */
object UiLayout {
  private const val PREFS = "storiq_audio_ui" // first used by the Audio tab only; kept so the choice carries over
  private val _classic = MutableStateFlow(false)
  val classic: StateFlow<Boolean> = _classic.asStateFlow()

  fun init(context: Context) {
    _classic.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("classic", false)
  }

  fun setClassic(context: Context, on: Boolean) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("classic", on).apply()
    _classic.value = on
  }
}

/** True while the clean layout is on. */
val LocalCleanUi = compositionLocalOf { true }

/** Text tabs with a short underline; [counts] show in grey after each name (0 = none). */
@Composable
fun SlimTabs(titles: List<String>, selected: Int, onSelect: (Int) -> Unit, counts: List<Int>? = null, modifier: Modifier = Modifier) {
  Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
    titles.forEachIndexed { i, title ->
      val on = i == selected
      Column(
        Modifier.clip(RoundedCornerShape(8.dp)).clickable { onSelect(i) }.padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        Row(verticalAlignment = Alignment.Bottom) {
          Text(
            title, fontSize = 13.sp,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
            color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
          )
          val n = counts?.getOrNull(i) ?: 0
          if (n > 0) {
            Spacer(Modifier.width(4.dp))
            Text(
              "%,d".format(n), fontSize = 11.sp,
              color = if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            )
          }
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.width(20.dp).height(2.dp).clip(RoundedCornerShape(1.dp)).background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent))
      }
    }
  }
}

/** Small coloured heading above a group of flat rows. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
  Text(
    text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
    modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)
  )
}

/** Hairline between flat rows, starting after the row's picture or icon. */
@Composable
fun RowDivider(start: Dp = 70.dp) {
  HorizontalDivider(Modifier.padding(start = start), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}

/** A flat list row (no card): tinted while selected. */
@Composable
fun FlatRow(selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
  Row(
    modifier.fillMaxWidth()
      .background(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else Color.Transparent)
      .clickable(onClick = onClick)
      .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    content = content
  )
}

/** A 36 dp checkbox, so rows stay as short as the ⋮ button rows. */
@Composable
fun SmallCheckbox(checked: Boolean, onChange: () -> Unit, color: Color = MaterialTheme.colorScheme.primary, modifier: Modifier = Modifier) {
  CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
    Box(modifier.size(36.dp), contentAlignment = Alignment.Center) {
      Checkbox(checked = checked, onCheckedChange = { onChange() }, colors = CheckboxDefaults.colors(checkedColor = color))
    }
  }
}

/** Padding for things that aren't flat rows (banners, chips) in the clean layout's edge-to-edge lists. */
@Composable
fun Padded(content: @Composable () -> Unit) {
  if (LocalCleanUi.current) Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) { content() }
  else content()
}

/**
 * "1,257 photos · 700 MB" with an optional hint below, extra controls (e.g. sources) and
 * Select all / Clear: replaces the info banner and the "Select all" row.
 */
@Composable
fun ListCountRow(
  text: String,
  allSelected: Boolean,
  onSelectAll: ((Boolean) -> Unit)?,
  hint: String? = null,
  extra: @Composable RowScope.() -> Unit = {}
) {
  Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
      if (!hint.isNullOrBlank()) Text(hint, fontSize = 10.sp, lineHeight = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f), maxLines = 2)
    }
    extra()
    if (onSelectAll != null) TextButton(
      onClick = { onSelectAll(!allSelected) },
      contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
      modifier = Modifier.height(32.dp)
    ) { Text(if (allSelected) "Clear" else "Select all", fontSize = 12.sp) }
  }
}

/** A small "Label ▾" button that opens a menu; tinted while a filter is on ([active]). */
@Composable
fun MenuDropdown(label: String, active: Boolean, description: String, items: @Composable (close: () -> Unit) -> Unit) {
  var open by remember { mutableStateOf(false) }
  Box {
    Surface(
      shape = RoundedCornerShape(8.dp),
      color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
      modifier = Modifier.height(32.dp).clip(RoundedCornerShape(8.dp)).clickable { open = true }
    ) {
      Row(Modifier.padding(start = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
        Icon(Icons.Default.ArrowDropDown, description, Modifier.size(18.dp))
      }
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) { items { open = false } }
  }
}

/** One choice in a [MenuDropdown]: ticked when [on]. */
@Composable
fun ChoiceItem(label: String, on: Boolean, onClick: () -> Unit) = DropdownMenuItem(
  text = { Text(label, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal) },
  leadingIcon = { if (on) Icon(Icons.Default.Check, null, Modifier.size(18.dp)) else Spacer(Modifier.size(18.dp)) },
  onClick = onClick,
  modifier = Modifier.heightIn(min = 40.dp)
)

/** "All sources ▾": the "Came from" filter as one small dropdown instead of a row of chips. */
@Composable
fun SourceDropdown(files: List<FileItem>, selected: String?, onSelect: (String?) -> Unit) {
  val byOrigin = files.filter { it.origin.isNotBlank() }.groupBy { it.origin }
  if (byOrigin.size < 2) return
  MenuDropdown(selected ?: "All sources", selected != null, "Choose where files came from") { close ->
    ChoiceItem("All sources (${files.size})", selected == null) { close(); onSelect(null) }
    byOrigin.entries.sortedByDescending { it.value.size }.forEach { (origin, list) ->
      ChoiceItem("$origin · ${list.size} · ${Formatters.size(list.sumOf { it.fileSizeBytes })}", selected == origin) { close(); onSelect(origin) }
    }
  }
}

/** A row of [MenuDropdown]s above a list (WhatsApp groups, topics, storage). */
@Composable
fun FilterRow(content: @Composable RowScope.() -> Unit) {
  Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = content
  )
}

/** One-line title bar: title on the left, actions on the right. */
@Composable
fun CleanTitleBar(title: String, actions: @Composable RowScope.() -> Unit = {}) {
  Row(
    Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 2.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
    actions()
  }
}

/**
 * A file as a flat row: thumbnail (with [overlay]), name, [subtitle] and an optional coloured
 * [detail] line, and a small checkbox. Tapping the row opens it ([onOpen]).
 */
@Composable
fun CleanFileRow(
  file: FileItem,
  onOpen: () -> Unit,
  onToggle: () -> Unit,
  subtitle: String,
  detail: String? = null,
  detailColor: Color = MaterialTheme.colorScheme.primary,
  checkColor: Color = MaterialTheme.colorScheme.primary,
  testTag: String = "file_card_${file.id}",
  overlay: @Composable BoxScope.() -> Unit = {}
) {
  Column {
    FlatRow(file.isSelected, onOpen, Modifier.testTag(testTag)) {
      Box(
        Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
      ) {
        FileThumbnail(file = file, modifier = Modifier.fillMaxSize())
        overlay()
      }
      Spacer(Modifier.width(12.dp))
      Column(Modifier.weight(1f)) {
        Text(file.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!detail.isNullOrBlank()) Text(detail, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = detailColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      SmallCheckbox(file.isSelected, onToggle, checkColor, Modifier.testTag("checkbox_${file.id}"))
    }
    RowDivider(start = 80.dp)
  }
}

/** Clean layout's bar for screens opened from a tab: ← and the title on one slim line, then [actions]. */
@Composable
fun CleanBackBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
  Row(
    Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 52.dp).padding(start = 4.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
    Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    actions()
  }
}
