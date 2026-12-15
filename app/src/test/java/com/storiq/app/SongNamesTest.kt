package com.storiq.app

import com.storiq.app.data.audio.LyricsReader
import com.storiq.app.data.audio.SongNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongNamesTest {
  @Test fun stripsSiteNamesWithoutDomain() {
    assertEquals("Losammaye", SongNames.clean("Losammaye - NaaSongsHD.mp3"))
    assertEquals("Love Songs", SongNames.clean("Love Songs.mp3"))
    assertEquals("Melody - Songs", SongNames.clean("Melody - Songs.mp3"))
  }

  @Test fun cleansAlbumsAndArtists() {
    assertEquals("Street Dancer 3D (2019)", SongNames.cleanAlbum("Street Dancer 3D (2019) | Mp3Wale.org"))
    assertEquals("New Telugu Song 2026", SongNames.cleanAlbum("New Telugu Song 2026 :: Koshalworld.Com"))
    assertEquals("Aaha (1998)", SongNames.cleanAlbum("Aaha (1998)"))
    assertEquals("", SongNames.cleanAlbum("WhatsApp Audio"))
    assertEquals("", SongNames.cleanAlbum("Songs", folder = "Songs"))
    assertEquals("Mr. Romeo (1996)", SongNames.cleanAlbum("Mr. Romeo (1996)"))
    assertEquals("", SongNames.cleanArtist("www.SenSongsMp3.co"))
    assertEquals("Addula Jangireddy, Arjun Chandy", SongNames.cleanArtist(" ,Addula Jangireddy , Arjun Chandy ,"))
    assertEquals("K. S. Chithra, S.P. Balasubrahmanyam", SongNames.cleanArtist("K. S. Chithra, S.P. Balasubrahmanyam"))
  }

  @Test fun stripsWebsiteTags() {
    assertEquals("Bommali", SongNames.clean("Bommali-SenSongsMp3.Co.mp3"))
    assertEquals("Evaree Ammayani Adiga", SongNames.clean("Evaree Ammayani Adiga - SenSongsmp3.Co.mp3"))
    assertEquals("Star Star Megastar", SongNames.clean("05 - Star Star Megastar [www.SenSongsMp3.co].mp3"))
    assertEquals("Chik Chik Let", SongNames.clean("Chik Chik Let - SenSongsMp3.Co.mp3"))
    assertEquals("Song Name", SongNames.clean("Song_Name (320 kbps).mp3"))
    assertEquals("Nanna Nuv Naa Pranam", SongNames.clean("00 - Nanna Nuv Naa Pranam - Naa-Songs.com.mp3"))
    assertEquals("Andamaa Andamaa", SongNames.clean("02 - Andamaa Andamaa [www.SenSongsMp3.co].mp3"))
    assertEquals("The Most Powerful Hare Krishna Chant for Peace", SongNames.clean("The Most Powerful Hare Krishna Chant for Peace - (320 Kbps).mp3"))
  }

  @Test fun keepsNormalNames() {
    assertEquals("Yedi (From Nilavuku En Mel Ennadi Kobam )", SongNames.clean("Yedi (From Nilavuku En Mel Ennadi Kobam ).mp3"))
    assertEquals("Mr.Perfect", SongNames.clean("Mr.Perfect.mp3"))
    assertEquals("A.R.Rahman Songs Collection", SongNames.clean("A.R.Rahman Songs Collection.m4a"))
    assertEquals("Spider-Man Theme", SongNames.clean("Spider-Man Theme.mp3"))
  }

  @Test fun dropsCopyMarkers() {
    assertEquals("Everybody", SongNames.clean("Everybody (1).mp3"))
    assertEquals("Theme Music", SongNames.clean("Theme Music (1) (1).mp3"))
    assertEquals("Hrudayam Ekkadunnadi", SongNames.clean("Hrudayam Ekkadunnadi (1).mp3"))
    assertEquals("Bommali", SongNames.clean("Bommali - Copy.mp3"))
    assertEquals("Bommali", SongNames.clean("Bommali - Copy (2).mp3"))
    assertEquals("Bommali", SongNames.clean("Copy of Bommali.mp3"))
    assertEquals("Bommali", SongNames.clean("Bommali (1) - SenSongsMp3.Co.mp3"))
    assertEquals("Ghajini (2005)", SongNames.cleanAlbum("Ghajini (2005) (1)"))
    assertEquals("Takkari Donga (2001)", SongNames.cleanAlbum("Takkari Donga - (2001)"))
    assertEquals("Chukkalo Chandrudu", SongNames.cleanAlbum("Chukkalo Chandrudu - Copy"))
  }

  @Test fun renameNeverClashes() {
    fun song(name: String, folder: String = "Audio") =
      com.storiq.app.data.FileItem(name, name, com.storiq.app.data.FileCategory.AUDIO, "", 0L, "", folder = folder)
    val files = listOf(
      song("Theme Music.mp3"), song("Theme Music (1).mp3"), song("Theme Music (1) (1).mp3"),
      song("Everybody (1).mp3"), song("Bommali (1).mp3"), song("Bommali - Copy.mp3"), song("Bommali (1).mp3", folder = "Music")
    )
    assertEquals(
      listOf("Everybody (1).mp3", "Bommali (1).mp3", "Bommali (1).mp3"),
      SongNames.renamable(files).map { it.title }
    )
  }

  @Test fun keepsNumbersThatArePartOfTheName() {
    assertEquals("Aashiqui 2", SongNames.clean("Aashiqui 2.mp3"))
    assertEquals("Chukkalo Chandrudu (2005)", SongNames.clean("Chukkalo Chandrudu (2005).mp3"))
    assertEquals("(1)", SongNames.clean("(1).mp3"))
    assertEquals("Copycat", SongNames.clean("Copycat.mp3"))
  }

  @Test fun cleansArtist() {
    assertEquals("", SongNames.cleanArtist("www.SenSongsMp3.co"))
    assertEquals("Haricharan", SongNames.cleanArtist("Haricharan"))
  }

  @Test fun parsesSyncedLrc() {
    val l = LyricsReader.parse("[ar:Someone]\n[00:01.00]First\n[00:05.50]Second\n[00:10]Third\n", "test")
    assertNotNull(l)
    assertTrue(l!!.synced)
    assertEquals(3, l.lines.size)
    assertEquals(5_500L, l.lines[1].timeMs)
    assertEquals(1, l.indexAt(6_000))
    assertEquals(-1, l.indexAt(500))
  }

  @Test fun parsesPlainLyrics() {
    val l = LyricsReader.parse("Line one\nLine two\n", "test")!!
    assertFalse(l.synced)
    assertEquals(listOf("Line one", "Line two"), l.lines.map { it.text })
  }

  @Test fun namesInTheUsualFormat() {
    assertEquals("Aadhi (2002)", SongNames.tidy("Aadhi(2002)", years = true))
    assertEquals("Animal (2023)", SongNames.tidy("animal-2023", years = true))
    assertEquals("Hello Brother (1994)", SongNames.tidy("hello brother 1994", years = true))
    assertEquals("Bommali", SongNames.tidy("bommali"))
    assertEquals("Veera Veera", SongNames.tidy("VEERA VEERA"))
    // Short ALL CAPS words, mixed case and other scripts stay as written.
    assertEquals("DC (2026)", SongNames.tidy("DC (2026)", years = true))
    assertEquals("DRGM", SongNames.tidy("DRGM"))
    assertEquals("Hero DSP Songs", SongNames.tidy("HERO DSP SONGS"))
    assertEquals("WhatsApp Audio", SongNames.tidy("WhatsApp Audio"))
    assertEquals("ఏమైంది", SongNames.tidy("ఏమైంది"))
    // A song title isn't given brackets around a number.
    assertEquals("Song 2005", SongNames.tidy("song 2005"))
  }

  @Test fun singersInTheUsualFormat() {
    assertEquals("KK", SongNames.tidyArtist("Kk"))
    assertEquals("KK", SongNames.tidyArtist("K.K."))
    assertEquals("KK, Clinton, Tippu", SongNames.tidyArtist("K.K, Clinton, Tippu"))
    assertEquals("S. P. Balasubrahmanyam, K. S. Chithra", SongNames.tidyArtist("SPB, Chitra"))
    assertEquals("S. P. Balasubrahmanyam, K. S. Chithra", SongNames.tidyArtist("S.P. Balu, Chitra"))
    // The same singer written twice appears once.
    assertEquals("K. S. Chithra, S. P. Balasubrahmanyam", SongNames.tidyArtist("K. S. Chithra, S.P. Balasubrahmanyam, Chitra"))
    assertEquals("Mahesh Babu, Trisha", SongNames.tidyArtist("mahesh babu, Trisha"))
    // "K.K" and "KK" are one group.
    assertEquals(SongNames.nameKey("K.K"), SongNames.nameKey("KK"))
  }
}
