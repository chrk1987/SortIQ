package com.storiq.app

import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.PhotoTuning
import com.storiq.app.data.TextReader
import com.storiq.app.data.Trips
import com.storiq.app.data.audio.PhoneMove
import com.storiq.app.data.audio.VoicePick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class MoveTripsTuningTest {
  @Test fun receiveCodeIsRead() {
    assertEquals("http://192.168.1.5:41234" to "abc123def456", PhoneMove.parse("http://192.168.1.5:41234/?k=abc123def456"))
    assertNull(PhoneMove.parse("https://example.com/page"))
    assertNull(PhoneMove.parse("http://192.168.1.5:41234/song?k=abc"))
  }

  @Test fun checksStayPutUntilThereAreEnoughChoices() {
    assertEquals(150.0, PhotoTuning.learn(PhotoTuning.Check.BLURRY, listOf(100.0, 120.0), emptyList()), 1e-9)
  }

  @Test fun blurLineMovesBelowPhotosYouKept() {
    val t = PhotoTuning.learn(PhotoTuning.Check.BLURRY, listOf(110.0, 120.0, 130.0, 140.0, 145.0), emptyList())
    assertTrue("was $t", t < 150.0 && t <= 120.0 && t >= 60.0)
  }

  @Test fun deletedPhotosStopTheLineGoingTooFar() {
    val t = PhotoTuning.learn(PhotoTuning.Check.BLURRY, listOf(70.0, 80.0, 90.0, 140.0), listOf(95.0, 100.0, 105.0, 110.0))
    assertTrue("was $t", t >= 105.0)
  }

  @Test fun grainLineRisesAboveGrainyPhotosYouKept() {
    val t = PhotoTuning.learn(PhotoTuning.Check.GRAINY, listOf(7.0, 8.0, 9.0, 10.0), emptyList())
    assertTrue("was $t", t >= 9.0 && t <= 14.0)
  }

  @Test fun spokenSongIsFound() {
    assertTrue(VoicePick.score("play samajavaragamana", "Samajavaragamana", "Ala Vaikunthapurramuloo", "Sid Sriram") >= 0.9f)
    assertTrue(VoicePick.score("samaja song from ala vaikunta", "Samajavaragamana", "Ala Vaikunthapurramuloo", "Sid Sriram") >= 0.75f)
    assertTrue(VoicePick.score("kesariya", "Samajavaragamana", "Ala Vaikunthapurramuloo", "Sid Sriram") < 0.5f)
  }

  @Test fun fillerWordsAreIgnored() {
    assertEquals(listOf("kesariya", "brahmastra"), VoicePick.words("Play the song Kesariya from Brahmastra please"))
  }

  @Test fun numbersAndLinksAreFound() {
    val bits = TextReader.findBits("Call 98765 43210 or write to help@shop.in, see https://shop.in/order.")
    assertTrue(bits.toString(), bits.any { it.replace(" ", "") == "9876543210" })
    assertTrue(bits.contains("help@shop.in"))
    assertTrue(bits.contains("https://shop.in/order"))
  }

  private fun photo(day: Int, hour: Int, lat: Double, lon: Double): Trips.Photo {
    val t = Calendar.getInstance().apply { set(2026, Calendar.MARCH, day, hour, 0, 0) }.timeInMillis
    return Trips.Photo(FileItem(id = "p$day-$hour", title = "IMG.jpg", category = FileCategory.ALL_FILES, fileSize = "", fileSizeBytes = 1, date = "", dateMillis = t, mimeType = "image/jpeg"), Trips.Spot(lat, lon))
  }

  @Test fun daysAwayFromHomeMakeATrip() {
    val hyd = 17.385 to 78.486; val vizag = 17.686 to 83.218
    val photos = buildList {
      for (d in 1..9) repeat(3) { add(photo(d, 9 + it, hyd.first, hyd.second)) }
      for (d in 12..14) repeat(4) { add(photo(d, 9 + it, vizag.first, vizag.second)) }
      for (d in 20..22) repeat(2) { add(photo(d, 9 + it, hyd.first, hyd.second)) }
    }
    val home = Trips.home(photos)!!
    assertTrue(Trips.km(home, Trips.Spot(hyd.first, hyd.second)) < 5)
    val trips = Trips.group(photos, home)
    assertEquals(1, trips.size)
    assertEquals(12, trips[0].photos.size)
    assertTrue(Trips.km(trips[0].center, Trips.Spot(vizag.first, vizag.second)) < 5)
  }

  @Test fun distanceIsRight() {
    val km = Trips.km(Trips.Spot(17.385, 78.486), Trips.Spot(17.686, 83.218))
    assertTrue("was $km", km in 490.0..520.0)
  }
}
