package com.storiq.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoreInsightsTest {
  @Test fun treemapFillsTheBox() {
    val values = listOf(50.0, 25.0, 12.0, 8.0, 5.0)
    val rects = SpaceMap.layout(values, 300f, 200f)
    val area = rects.sumOf { (it[2] * it[3]).toDouble() }
    assertEquals(300.0 * 200.0, area, 1.0)
    // Each box's area follows its value.
    rects.forEachIndexed { i, r -> assertEquals(values[i] / 100 * 60_000, (r[2] * r[3]).toDouble(), 1.0) }
    // Nothing spills outside.
    rects.forEach { r -> assertTrue(r[0] >= -0.01f && r[1] >= -0.01f && r[0] + r[2] <= 300.01f && r[1] + r[3] <= 200.01f) }
  }

  @Test fun treemapBoxesDontOverlap() {
    val rects = SpaceMap.layout(listOf(9.0, 7.0, 6.0, 3.0, 2.0, 2.0, 1.0), 120f, 120f)
    for (a in rects.indices) for (b in a + 1 until rects.size) {
      val x = rects[a]; val y = rects[b]
      val ox = minOf(x[0] + x[2], y[0] + y[2]) - maxOf(x[0], y[0])
      val oy = minOf(x[1] + x[3], y[1] + y[3]) - maxOf(x[1], y[1])
      assertFalse("boxes $a and $b overlap", ox > 0.01f && oy > 0.01f)
    }
  }

  @Test fun treemapEmptyIsSafe() = assertEquals(0, SpaceMap.layout(emptyList(), 100f, 100f).size)

  @Test fun unusedNeedsOldInstallAndNoRecentUse() {
    val cutoff = 1_000L
    assertTrue(UnusedApps.isUnused(lastUsed = 500, installed = 100, cutoff = cutoff))
    assertTrue(UnusedApps.isUnused(lastUsed = 0, installed = 100, cutoff = cutoff))
    assertFalse(UnusedApps.isUnused(lastUsed = 1_500, installed = 100, cutoff = cutoff))
    // Installed recently and not opened yet: not "unused".
    assertFalse(UnusedApps.isUnused(lastUsed = 0, installed = 1_200, cutoff = cutoff))
  }
}
