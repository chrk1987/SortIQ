package com.storiq.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.storiq.app.ui.screens.LinkButton
import com.storiq.app.ui.screens.SmallChip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layout checks on the computer (no phone): a small phone (320 dp wide) with large text (1.3×).
 * Short button and chip labels must stay on one line and nothing may spill past the screen edge.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
class LayoutChecksTest {
  @get:Rule val rule = createComposeRule()

  private fun SemanticsNodeInteraction.lines(): Int {
    val out = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
    return out.first().lineCount
  }

  private fun assertOneLine(label: String) {
    val node = rule.onNodeWithText(label, useUnmergedTree = true)
    assertEquals("\"$label\" wraps onto more than one line", 1, node.lines())
  }

  @Test
  fun `lyrics links stay on one line side by side`() {
    val labels = listOf("Remove", "Fix timing", "Tap to sync", "Search")
    rule.setContent {
      MaterialTheme {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
          labels.forEach { LinkButton(it) {} }
        }
      }
    }
    labels.forEach { assertOneLine(it) }
  }

  @Test
  fun `chips keep their labels on one line`() {
    val labels = listOf("Lines sooner", "Lines later", "Save lyrics", "Other lyrics", "Edit words", "Search Google")
    rule.setContent {
      MaterialTheme {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          labels.forEach { SmallChip(it, Icons.Default.Search) {} }
        }
      }
    }
    labels.forEach { assertOneLine(it) }
  }

  @Test
  fun `a column of links fits the narrow screen`() {
    rule.setContent {
      MaterialTheme {
        Column(Modifier.fillMaxWidth()) {
          LinkButton("Save to my songs") {}
          LinkButton("Floating lyrics") {}
        }
      }
    }
    val screen = rule.onRoot().fetchSemanticsNode().boundsInRoot.width
    listOf("Save to my songs", "Floating lyrics").forEach { label ->
      val node = rule.onNodeWithText(label, useUnmergedTree = true)
      assertEquals(1, node.lines())
      assertTrue("\"$label\" goes past the screen edge", node.fetchSemanticsNode().boundsInRoot.right <= screen + 0.5f)
    }
  }
}
