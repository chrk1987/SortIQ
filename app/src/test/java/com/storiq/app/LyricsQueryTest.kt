package com.storiq.app

import com.storiq.app.data.audio.LyricsQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsQueryTest {
  @Test fun filmSongTitlesGetPlainForms() {
    val v = LyricsQuery.titleVariants("Tum Hi Ho - Aashiqui 2")
    assertEquals("Tum Hi Ho - Aashiqui 2", v.first())
    assertTrue(v.contains("Tum Hi Ho"))

    val from = LyricsQuery.titleVariants("Kesariya (From \"Brahmastra\")")
    assertTrue(from.contains("Kesariya"))

    val feat = LyricsQuery.titleVariants("Raataan Lambiyan feat. Jubin Nautiyal")
    assertTrue(feat.contains("Raataan Lambiyan"))
  }

  @Test fun latinSpellingComesRightAfterTheTitle() {
    val v = LyricsQuery.titleVariants("तुम ही हो", latin = "tum hi ho")
    assertEquals(listOf("तुम ही हो", "tum hi ho"), v.take(2))
  }

  @Test fun mainArtistFirst() {
    assertEquals(listOf("Arijit Singh", "Arijit Singh, Pritam"), LyricsQuery.artistVariants("Arijit Singh, Pritam"))
    assertEquals(listOf("Shreya Ghoshal", "Shreya Ghoshal & Sonu Nigam"), LyricsQuery.artistVariants("Shreya Ghoshal & Sonu Nigam"))
    assertEquals(listOf("Badshah", "Badshah feat. Payal Dev"), LyricsQuery.artistVariants("Badshah feat. Payal Dev"))
    assertEquals(listOf("Chakri"), LyricsQuery.artistVariants("Chakri"))
    assertEquals(listOf(""), LyricsQuery.artistVariants("<unknown>"))
  }

  @Test fun spellingVariantsSoundAlike() {
    assertTrue(LyricsQuery.soundsAlike("Priya Ragale", "Priya Raagale"))
    assertTrue(LyricsQuery.soundsAlike("Priya Ragale", "Priya Ragaaley"))
    assertTrue(LyricsQuery.soundsAlike("Teri Chunnariya (From \"Hello Brother\")", "Teri Chunariya"))
    assertTrue(LyricsQuery.soundsAlike("Dil Diyan Gallan", "Dil Diya Gallan"))
    assertTrue(LyricsQuery.soundsAlike("Cheliya Cheliya", "Cheliyaa Cheliyaa"))
    org.junit.Assert.assertFalse(LyricsQuery.soundsAlike("Priya Ragale", "Hello Brother"))
    org.junit.Assert.assertFalse(LyricsQuery.soundsAlike("Tum Hi Ho", "Tum Se Hi"))
    assertEquals("Priya", LyricsQuery.keyWord("Priya Ragale"))
    assertEquals("Teri", LyricsQuery.keyWord("Teri Chunnariya"))
  }

  @Test fun albumDropsYearAndPlaceholders() {
    assertEquals("Billa", LyricsQuery.cleanAlbum("Billa(2009)"))
    assertEquals("Aashiqui 2", LyricsQuery.cleanAlbum("Aashiqui 2 (2013)"))
    assertEquals("Aashiqui 2", LyricsQuery.cleanAlbum("Aashiqui 2"))
    assertEquals("", LyricsQuery.cleanAlbum("WhatsApp Audio"))
  }
}
