package com.storiq.app.data.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricSearchTest {
  @Test fun stripsLineAndWordTimes() {
    assertEquals("hello world", LyricSearch.stripTimes("[01:02.33]<01:02.50>hello <01:03.10>world"))
  }

  @Test fun normalisesCaseAccentsAndPunctuation() {
    assertEquals("kya baat hai", LyricSearch.norm("Kyá  Baat, Hai!"))
  }

  @Test fun keepsIndicVowelSigns() {
    // Telugu "కెరటం": the vowel sign must survive, or words would match wrongly.
    assertTrue(LyricSearch.norm("కెరటం").contains("\u0C46"))
  }
}
