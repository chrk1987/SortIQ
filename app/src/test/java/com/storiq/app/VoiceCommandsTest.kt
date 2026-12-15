package com.storiq.app

import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.audio.VoiceCommands
import com.storiq.app.data.audio.VoiceCommands.Command
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceCommandsTest {
  private fun p(s: String) = VoiceCommands.parse(s)

  @Test fun understandsPlayerCommands() {
    assertEquals(Command.Next, p("next"))
    assertEquals(Command.Next, p("Next song"))
    assertEquals(Command.Next, p("skip this one"))
    assertEquals(Command.Previous, p("previous song"))
    assertEquals(Command.Previous, p("go back"))
    assertEquals(Command.Pause, p("pause"))
    assertEquals(Command.Pause, p("stop"))
    assertEquals(Command.Play, p("play"))
    assertEquals(Command.Play, p("resume"))
    assertEquals(Command.Next, p("play next"))
    assertEquals(Command.Previous, p("play the previous song"))
  }

  @Test fun understandsVolume() {
    assertEquals(Command.Volume(40), p("volume 40"))
    assertEquals(Command.Volume(40), p("set the volume to 40%"))
    assertEquals(Command.Volume(50), p("volume half"))
    assertEquals(Command.Volume(100), p("full volume"))
    assertEquals(Command.Louder, p("volume up"))
    assertEquals(Command.Louder, p("louder"))
    assertEquals(Command.Quieter, p("volume down"))
    assertEquals(Command.Quieter, p("softer please"))
    assertEquals(Command.Mute, p("mute"))
  }

  @Test fun understandsModes() {
    assertEquals(Command.Shuffle(true), p("shuffle on"))
    assertEquals(Command.Shuffle(true), p("shuffle"))
    assertEquals(Command.Shuffle(false), p("turn off shuffle"))
    assertEquals(Command.Repeat(1), p("repeat this song"))
    assertEquals(Command.Repeat(2), p("repeat all"))
    assertEquals(Command.Repeat(0), p("stop repeat"))
    assertEquals(Command.Karaoke(true), p("karaoke on"))
    assertEquals(Command.Karaoke(false), p("karaoke off"))
    assertEquals(Command.Sleep(30), p("sleep in 30 minutes"))
    assertEquals(Command.WhatsPlaying, p("what song is this"))
  }

  @Test fun understandsPlaySongs() {
    assertEquals(Command.PlaySongs("priyuraali"), p("play Priyuraali"))
    assertEquals(Command.PlaySongs("aaha"), p("play Aaha songs"))
    assertEquals(Command.PlaySongs("ilayaraja"), p("play some songs ilayaraja"))
    assertNull(p("hello there"))
  }

  private fun song(id: String, file: String, album: String, artist: String = "") = FileItem(
    id = id, title = file, category = FileCategory.AUDIO, fileSize = "", fileSizeBytes = 0, date = "", album = album, artist = artist
  )

  @Test fun findsSongsByNameFilmOrSinger() {
    val songs = listOf(
      song("1", "01 - Priyuraali [www.SenSongsMp3.co].mp3", "Aaha (1998)", "Vandemataram Srinivas"),
      song("2", "Siggu Thochi.mp3", "Stalin (2006)", "Mani Sharma"),
      song("3", "Ayyo Rama.mp3", "Aaha (1998)", "Jr NTR"),
    )
    assertEquals(listOf("1"), VoiceCommands.findSongs("priyurali", songs).map { it.id })
    assertEquals(listOf("1", "3"), VoiceCommands.findSongs("aaha", songs).map { it.id })
    assertEquals(listOf("2"), VoiceCommands.findSongs("mani sharma", songs).map { it.id })
    assertEquals(emptyList<String>(), VoiceCommands.findSongs("something else", songs).map { it.id })
  }
}
