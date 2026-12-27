package com.storiq.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppGrowthTest {
  private val mb = 1024L * 1024

  @Test fun bigGainIsFast() = assertTrue(AppGrowth.isFast(2000 * mb, 2400 * mb))

  @Test fun smallAppDoublingIsFast() = assertTrue(AppGrowth.isFast(150 * mb, 320 * mb))

  @Test fun slowGrowthIsNot() = assertFalse(AppGrowth.isFast(3000 * mb, 3200 * mb))

  @Test fun tinyDoublingIsNot() = assertFalse(AppGrowth.isFast(20 * mb, 60 * mb))

  @Test fun shrinkingIsNot() = assertFalse(AppGrowth.isFast(900 * mb, 400 * mb))
}
