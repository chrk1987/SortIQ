package com.storiq.app

import com.storiq.app.data.audio.ArtistPhotos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArtistPhotosTest {
  @Test fun groupsShowTheirFirstSinger() {
    assertEquals("Karthik", ArtistPhotos.mainArtist("Karthik, Chitra"))
    assertEquals("S. P. Balasubrahmanyam", ArtistPhotos.mainArtist("SPB, Chitra"))
    assertEquals("S. P. Balasubrahmanyam", ArtistPhotos.mainArtist("S.P.Balu"))
    assertEquals("S. P. Balasubrahmanyam", ArtistPhotos.mainArtist("Balu, Harini"))
    assertEquals("S. P. Balasubrahmanyam", ArtistPhotos.mainArtist("SP.Balu, Chitra"))
    assertEquals("K. S. Chithra", ArtistPhotos.mainArtist("K. S. Chithra, S.P. Balasubrahmanyam"))
    assertEquals("KK", ArtistPhotos.mainArtist("K.K."))
    assertEquals("Yash Narvekar", ArtistPhotos.mainArtist("Yash Narvekar, Parampara Thakur & Tanishk Bagchi"))
    assertEquals("", ArtistPhotos.mainArtist("Unknown artist"))
  }

  @Test fun onlyTheSameNameWithARealPhoto() {
    fun artist(name: String, fans: Int, pic: String) = """{"name":"$name","nb_fan":$fans,"picture_big":"$pic"}"""
    val body = """{"data":[
      ${artist("S.P. Balasubrahmanyam", 2399, "https://img/a.jpg")},
      ${artist("S. P. Balasubrahmanyam", 8741, "https://img/b.jpg")},
      ${artist("A.R. Rahman", 285128, "https://img/c.jpg")}
    ]}"""
    // Spelling with dots and spaces doesn't matter; the most listened one wins.
    assertEquals("https://img/b.jpg", ArtistPhotos.pick(body, "S. P. Balasubrahmanyam"))
    // A famous composer in the results is not the singer asked for.
    assertNull(ArtistPhotos.pick("""{"data":[${artist("A.R. Rahman", 285128, "https://img/c.jpg")}]}""", "Karthik"))
    // Too few listeners (a label or a stranger), or no real picture: nothing.
    assertNull(ArtistPhotos.pick("""{"data":[${artist("DRGM", 18, "https://img/d.jpg")}]}""", "DRGM"))
    assertNull(ArtistPhotos.pick("""{"data":[${artist("Chakri", 500, "https://cdn/images/artist//500x500.jpg")}]}""", "Chakri"))
  }
}
