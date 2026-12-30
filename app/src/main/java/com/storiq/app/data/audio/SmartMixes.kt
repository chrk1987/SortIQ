package com.storiq.app.data.audio

import com.storiq.app.data.FileItem
import com.storiq.app.data.StorageScanner

/**
 * Ready-made mixes from the songs on the phone and what you play, rebuilt each time they're shown:
 * the time of day's favourites, more from the film playing now, favourites you've forgotten and
 * songs you haven't played in a while. Used by the Audio tab and the car screen.
 */
object SmartMixes {
  private const val DAY = 24 * 3600_000L
  private val PART_NAMES = listOf("Morning mix", "Afternoon mix", "Evening mix", "Night mix")

  class Mix(val name: String, val note: String, val songs: List<FileItem>)

  fun build(
    all: List<FileItem>,
    plays: Map<String, MusicLibrary.PlayStat>,
    favourites: Set<String>,
    playingId: String?,
    now: Long = System.currentTimeMillis()
  ): List<Mix> {
    val music = all.filter { it.groupTag == StorageScanner.AUDIO_MUSIC || it.groupTag.isBlank() }
    if (music.isEmpty()) return emptyList()
    val byId = music.associateBy { it.id }
    // Shuffled the same way all day, so a mix doesn't reorder while you look at it.
    val seed = java.util.Random(now / DAY)
    val out = ArrayList<Mix>()

    // What you usually play at this time of day.
    val part = MusicLibrary.dayPart(now)
    val forPart = plays.entries.filter { it.value.parts[part] > 0 && byId.containsKey(it.key) }
      .sortedWith(compareByDescending<Map.Entry<String, MusicLibrary.PlayStat>> { it.value.parts[part] }.thenByDescending { it.value.count })
      .mapNotNull { byId[it.key] }
    val partSongs = if (forPart.size >= 8) forPart.take(50)
    else (forPart + MusicLibrary.mostPlayedIds(plays).mapNotNull { byId[it] }).distinctBy { it.id }.take(50)
    if (partSongs.size >= 5) out += Mix(PART_NAMES[part], "What you play most at this time of day", partSongs)

    // More from the film (album) playing now.
    val playing = playingId?.let { byId[it] }
    val film = playing?.songAlbum.orEmpty()
    if (film.isNotBlank()) {
      val same = music.filter { it.songAlbum.equals(film, ignoreCase = true) }
      if (same.size >= 2) out += Mix("More from $film", "Songs from the film playing now", listOf(playing!!) + same.filter { it.id != playing.id })
    }

    // Favourites not played for two weeks.
    val forgotten = favourites.mapNotNull { byId[it] }.filter { (plays[it.id]?.lastMillis ?: 0L) < now - 14 * DAY }.shuffled(seed)
    if (forgotten.size >= 3) out += Mix("Forgotten favourites", "Favourites you haven't played for two weeks", forgotten.take(50))

    // Songs you played a lot, then stopped: 5+ plays, none for two months (favourites or not).
    val oldLoves = plays.entries.filter { it.value.count >= 5 && it.value.lastMillis < now - 60 * DAY && byId.containsKey(it.key) }
      .sortedByDescending { it.value.count }.mapNotNull { byId[it.key] }.filter { f -> forgotten.none { it.id == f.id } }
    if (oldLoves.size >= 3) out += Mix("Old favourites", "Songs you played a lot but haven't heard for two months", oldLoves.take(50))

    // Moods, from each song's measured tempo, energy and brightness (measured in the background, once).
    SmartQueue.wantIfReady()
    out += moods(music, SmartQueue.allFeels(), seed)

    // Not played for a month, or never.
    val idle = music.filter { (plays[it.id]?.lastMillis ?: 0L) < now - 30 * DAY }.shuffled(seed)
    if (idle.size >= 5) out += Mix("Not played in a while", "Songs you haven't played for a month or more", idle.take(50))
    return out
  }

  /** Fewer measured songs than this: no mood mixes yet. */
  private const val MOOD_MIN_MEASURED = 24
  private const val MOOD_MIN_SONGS = 8

  /** Calm, Upbeat and Workout mixes. Energy is compared within your own library, since recordings differ in loudness. */
  internal fun moods(music: List<FileItem>, feels: Map<String, SmartQueue.Feel>, seed: java.util.Random): List<Mix> {
    val measured = music.mapNotNull { s -> feels[s.id]?.let { s to it } }
    if (measured.size < MOOD_MIN_MEASURED) return emptyList()
    val energies = measured.map { it.second.energy }.sorted()
    fun rank(e: Float) = energies.binarySearch(e).let { if (it < 0) -it - 1 else it }.toFloat() / energies.size
    val calm = measured.filter { (_, f) -> rank(f.energy) < 0.45f && (f.bpm < 100f || f.bright < 0.3f) }
    val workout = measured.filter { (_, f) -> rank(f.energy) >= 0.6f && f.bpm >= 118f }
    val workoutIds = workout.map { it.first.id }.toHashSet()
    val upbeat = measured.filter { (s, f) -> s.id !in workoutIds && rank(f.energy) >= 0.4f && f.bpm in 98f..140f }
    val out = ArrayList<Mix>()
    fun add(name: String, note: String, list: List<Pair<FileItem, SmartQueue.Feel>>, sortFast: Boolean) {
      if (list.size < MOOD_MIN_SONGS) return
      // A gentle shape: shuffled, then sorted so the tempo builds (or settles) along the mix.
      val picked = list.shuffled(seed).take(50).sortedBy { if (sortFast) it.second.bpm else -it.second.bpm }
      out += Mix(name, note, picked.map { it.first })
    }
    add("Calm", "Slow, soft songs from your library", calm, sortFast = false)
    add("Upbeat", "Lively songs at a happy pace", upbeat, sortFast = true)
    add("Workout", "Your fastest, loudest songs", workout, sortFast = true)
    return out
  }
}
