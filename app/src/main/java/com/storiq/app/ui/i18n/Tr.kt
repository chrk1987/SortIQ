package com.storiq.app.ui.i18n

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.material3.LocalTextStyle

/**
 * StorIQ's screens in Telugu and Hindi. Screens import this [Text] in place of Material's: it shows
 * the translation of the English words when there is one, and the words as they are otherwise
 * (song and file names, and text not translated yet). Numbers inside a label are kept: "12
 * selected" matches the translation of "{} selected".
 */
object Tr {
  private val NUM = Regex("""\d[\d,.]*(?:\s?(?:KB|MB|GB|TB|B|%))?""")

  /** The table for a language code ("te", "hi"); empty for English. */
  fun table(code: String): Map<String, String> = when (code) {
    "te" -> TELUGU
    "hi" -> HINDI
    else -> emptyMap()
  }

  fun translate(text: String, table: Map<String, String>): String {
    if (table.isEmpty() || text.isBlank()) return text
    table[text]?.let { return it }
    val nums = NUM.findAll(text).map { it.value }.toList()
    if (nums.isEmpty()) return text
    val t = table[NUM.replace(text, "{}")] ?: return text
    var i = 0
    return Regex("""\{\}""").replace(t) { nums.getOrElse(i++) { "" } }
  }
}

/** The current language's table (empty = English). Set once at the top of the app. */
val LocalTr = compositionLocalOf<Map<String, String>> { emptyMap() }

/** Translates [text] for the current language. */
@Composable
fun tr(text: String): String = Tr.translate(text, LocalTr.current)

@Composable
fun Text(
  text: String,
  modifier: Modifier = Modifier,
  color: Color = Color.Unspecified,
  fontSize: TextUnit = TextUnit.Unspecified,
  fontStyle: FontStyle? = null,
  fontWeight: FontWeight? = null,
  fontFamily: FontFamily? = null,
  letterSpacing: TextUnit = TextUnit.Unspecified,
  textDecoration: TextDecoration? = null,
  textAlign: TextAlign? = null,
  lineHeight: TextUnit = TextUnit.Unspecified,
  overflow: TextOverflow = TextOverflow.Clip,
  softWrap: Boolean = true,
  maxLines: Int = Int.MAX_VALUE,
  minLines: Int = 1,
  onTextLayout: ((TextLayoutResult) -> Unit)? = null,
  style: TextStyle = LocalTextStyle.current
) = androidx.compose.material3.Text(
  tr(text), modifier, color, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing, textDecoration, textAlign,
  lineHeight, overflow, softWrap, maxLines, minLines, onTextLayout, style
)

@Composable
fun Text(
  text: AnnotatedString,
  modifier: Modifier = Modifier,
  color: Color = Color.Unspecified,
  fontSize: TextUnit = TextUnit.Unspecified,
  fontStyle: FontStyle? = null,
  fontWeight: FontWeight? = null,
  fontFamily: FontFamily? = null,
  letterSpacing: TextUnit = TextUnit.Unspecified,
  textDecoration: TextDecoration? = null,
  textAlign: TextAlign? = null,
  lineHeight: TextUnit = TextUnit.Unspecified,
  overflow: TextOverflow = TextOverflow.Clip,
  softWrap: Boolean = true,
  maxLines: Int = Int.MAX_VALUE,
  minLines: Int = 1,
  inlineContent: Map<String, InlineTextContent> = mapOf(),
  onTextLayout: (TextLayoutResult) -> Unit = {},
  style: TextStyle = LocalTextStyle.current
) = androidx.compose.material3.Text(
  text, modifier, color, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing, textDecoration, textAlign,
  lineHeight, overflow, softWrap, maxLines, minLines, inlineContent, onTextLayout, style
)
