package com.storiq.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StorageForecastTest {
  private val gb = 1024L * 1024 * 1024
  private fun days(perDayMb: Long, free: Long, n: Int = 20) = (0 until n).map { d ->
    StorageTrend.Point(1000L + d, 100 * gb - free - (n - 1 - d) * perDayMb * 1024 * 1024, 100 * gb)
  }

  @Test fun steadyFillGivesDays() = assertEquals(10, StorageTrend.forecast(days(perDayMb = 1024, free = 10 * gb)))

  @Test fun flatUseGivesNothing() = assertNull(StorageTrend.forecast(days(perDayMb = 0, free = 10 * gb)))

  @Test fun tooFewDaysGivesNothing() = assertNull(StorageTrend.forecast(days(perDayMb = 1024, free = 10 * gb, n = 4)))

  @Test fun describes() {
    assertEquals("5 days", StorageTrend.describeDays(5))
    assertEquals("3 weeks", StorageTrend.describeDays(20))
    assertEquals("3 months", StorageTrend.describeDays(90))
  }
}
