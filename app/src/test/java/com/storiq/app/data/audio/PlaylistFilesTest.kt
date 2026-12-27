package com.storiq.app.data.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistFilesTest {
  @Test fun readsExtendedM3u() {
    val e = PlaylistFiles.parse("\uFEFF#EXTM3U\n#EXTINF:215,Singer - Song One\n/storage/emulated/0/Music/song1.mp3\n\n# comment\nC:\\Music\\Song Two.m4a\n")
    assertEquals(2, e.size)
    assertEquals("Singer - Song One", e[0].title)
    assertEquals(null, e[1].title)
    assertEquals("song two.m4a", PlaylistFiles.fileName(e[1].path))
  }

  @Test fun decodesEscapedNamesButKeepsPlus() {
    assertEquals("a b+c.mp3", PlaylistFiles.fileName("file:///sdcard/Music/A%20B+C.mp3"))
  }
}
