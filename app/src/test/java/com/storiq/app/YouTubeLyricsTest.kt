package com.storiq.app

import com.storiq.app.data.audio.LyricsStore
import com.storiq.app.data.audio.YouTubeLyrics
import com.storiq.app.data.audio.YouTubeLyrics.Query
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeLyricsTest {
  @Test fun videoIdFromEveryKindOfLink() {
    val id = "dQw4w9WgXcQ"
    assertEquals(id, YouTubeLyrics.videoId("https://youtu.be/$id?si=AbCdEf123"))
    assertEquals(id, YouTubeLyrics.videoId("https://www.youtube.com/watch?v=$id&t=42s"))
    assertEquals(id, YouTubeLyrics.videoId("https://m.youtube.com/watch?feature=share&v=$id"))
    assertEquals(id, YouTubeLyrics.videoId("https://music.youtube.com/watch?v=$id&list=RDAMVM"))
    assertEquals(id, YouTubeLyrics.videoId("https://youtube.com/shorts/$id?feature=share"))
    assertEquals(id, YouTubeLyrics.videoId("Watch \"Some song\" on YouTube https://youtu.be/$id"))
    assertEquals(id, YouTubeLyrics.videoId(id))
    assertNull(YouTubeLyrics.videoId("https://example.com/watch?v=$id"))
    assertNull(YouTubeLyrics.videoId("hello"))
    assertNull(YouTubeLyrics.videoId(null))
  }

  @Test fun junkIsStrippedButRealWordsStay() {
    assertEquals("Samajavaragamana", YouTubeLyrics.strip("Samajavaragamana Full Video Song"))
    assertEquals("Naatu Naatu", YouTubeLyrics.strip("Naatu Naatu (Telugu Lyrical)"))
    assertEquals("Shape of You", YouTubeLyrics.strip("Shape of You (Official Music Video)"))
    assertEquals("Love Song", YouTubeLyrics.strip("Love Song"))
    assertEquals("Something New", YouTubeLyrics.strip("Something New"))
    assertEquals("Kesariya", YouTubeLyrics.strip("Kesariya 4K"))
  }

  @Test fun artistDashSong() {
    val q = YouTubeLyrics.queries("Ed Sheeran - Shape of You (Official Music Video)", "Ed Sheeran")
    assertEquals(Query("Shape of You", "Ed Sheeran", ""), q.first())
  }

  @Test fun songPipeFilmPipeSinger() {
    val q = YouTubeLyrics.queries("Samajavaragamana Full Video Song | Ala Vaikunthapurramuloo | Sid Sriram | Thaman S", "Aditya Music")
    assertEquals("Samajavaragamana", q.first().title)
    assertEquals("Ala Vaikunthapurramuloo", q.first().film)
    assertEquals("Sid Sriram", q.first().artist)
  }

  @Test fun songDashJunkPipeFilm() {
    val q = YouTubeLyrics.queries("Kesariya - Full Video | Brahmastra | Arijit Singh | Pritam", "Sony Music India")
    assertEquals(Query("Kesariya", "Arijit Singh", "Brahmastra"), q.first())
  }

  @Test fun topicChannelGivesTheArtist() {
    val q = YouTubeLyrics.queries("Tum Hi Ho", "Arijit Singh - Topic")
    assertEquals(Query("Tum Hi Ho", "Arijit Singh", ""), q.first())
  }

  @Test fun bestPrefersSyncedThenSameLength() {
    val plain = LyricsStore.Found("A", "x", "", 200, null, "words")
    val syncedFar = LyricsStore.Found("A", "x", "", 320, "[00:01.00]a", null)
    val syncedNear = LyricsStore.Found("A", "x", "", 204, "[00:01.00]a", null)
    assertEquals(syncedNear, YouTubeLyrics.best(listOf(plain, syncedFar, syncedNear), 203))
    assertEquals(syncedFar, YouTubeLyrics.best(listOf(plain, syncedFar), 203))
    assertNull(YouTubeLyrics.best(emptyList(), 100))
  }

  @Test fun playerPageCarriesOnlyTheId() {
    val page = YouTubeLyrics.playerPage("dQw4w9WgXcQ", "https://com.storiq.app")
    assertTrue(page.contains("videoId:'dQw4w9WgXcQ'"))
    assertTrue(page.contains("origin:'https://com.storiq.app'"))
  }
}

class YouTubeLanguageTest {
  private val telugu = "[00:02.61]ఓ హో హో లా లా లా\n[00:06.00]చికిరి చికిరి నీ నవ్వే"
  private val hindi = "[00:02.74]ओ, हो, हो, ला-ला-ला-ला-ला\n[00:25.31]चंदा ई देखा अँखा"
  private val tamil = "ஓ ஹோ ஹோ லா லா லா\nசிக்கிரி சிக்கிரி"

  @Test fun scriptIsReadFromTheLyrics() {
    assertEquals("te", YouTubeLyrics.scriptOf(telugu))
    assertEquals("hi", YouTubeLyrics.scriptOf(hindi))
    assertEquals("ta", YouTubeLyrics.scriptOf(tamil))
    assertEquals("latin", YouTubeLyrics.scriptOf("[00:01.00]O oh ohh la la la"))
  }

  @Test fun videoLanguageFromTitleOrChannel() {
    val title = "Chikiri Chikiri Video Song | Peddi | Ram Charan | Janhvi | Buchi Babu Sana | AR Rahman|Mohit Chauhan"
    assertEquals("te", YouTubeLyrics.videoLanguage(title, "T-Series Telugu"))
    assertEquals("hi", YouTubeLyrics.videoLanguage("Song (Hindi) | Film", "T-Series"))
    assertEquals("te", YouTubeLyrics.videoLanguage("Some Song | Film", "Aditya Music"))
    assertEquals(null, YouTubeLyrics.videoLanguage("Shape of You", "Ed Sheeran"))
  }

  @Test fun dubbedVersionsPickTheVideosLanguageEvenWhenMislabelled() {
    val found = listOf(
      LyricsStore.Found("chikiri chikiri hindi", "Mohit Chauhan", "Chikiri Chikiri - Hindi", 273, hindi, null),
      // Named Telugu, but the words are Hindi: the script decides.
      LyricsStore.Found("Chikiri Chikiri (From \"Peddi\")[Telugu]", "Mohit Chauhan", "", 273, hindi, null),
      LyricsStore.Found("Chikiri Chikiri- Telugu", "A.R. Rahman", "", 273, telugu, null),
      LyricsStore.Found("Chikiri Chikiri - Tamil", "A.R. Rahman", "", 273, tamil, null)
    )
    assertEquals(telugu, YouTubeLyrics.best(found, 273, "te")!!.synced)
    assertEquals(hindi, YouTubeLyrics.best(found, 273, "hi")!!.synced)
    assertEquals(setOf("te", "hi", "ta"), YouTubeLyrics.languagesIn(found).toSet())
  }
}

class YouTubeSaveTest {
  @Test fun nudgeIsBuiltIntoSavedTimes() {
    val lrc = "[00:10.00]One\n[00:12.50]Two\n[00:15.00]Three"
    assertEquals("[00:09.00]One\n[00:11.50]Two\n[00:14.00]Three", YouTubeLyrics.withOffset(lrc, 1_000))
    assertEquals(lrc, YouTubeLyrics.withOffset(lrc, 0))
    assertEquals("Plain words", YouTubeLyrics.withOffset("Plain words", 500))
  }

  @Test fun songAndFilmFromAYouTubeTitle() {
    val (song, film) = YouTubeLyrics.songAndFilm("Chikiri Chikiri Video Song | Peddi | Ram Charan | Janhvi | AR Rahman", "T-Series Telugu")
    assertEquals("Chikiri Chikiri", song)
    assertEquals("Peddi", film)
  }
}
