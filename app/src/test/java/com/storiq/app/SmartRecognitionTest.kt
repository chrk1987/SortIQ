package com.storiq.app

import com.storiq.app.data.PhotoTopics.Topic
import com.storiq.app.data.smart.ClipScores
import com.storiq.app.data.smart.ClipTokenizer
import com.storiq.app.data.smart.ClipVectors
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class SmartRecognitionTest {
  private val prompts by lazy { ClipScores.parse(File("src/main/assets/clip_prompts.json").readText()) }

  @Test fun packedFingerprintKeepsItsDirection() {
    val r = Random(1)
    val v = ClipVectors.normalize(FloatArray(ClipVectors.DIM) { (r.nextDouble() * 2 - 1).toFloat() })
    val back = ClipVectors.unpack(ClipVectors.pack(v))
    assertEquals(516, ClipVectors.pack(v).size)
    assertTrue(ClipVectors.dot(v, back) > 0.999f)
  }

  @Test fun promptsLoad() {
    // A fingerprint equal to a person description reads as a person; one equal to a product does not.
    val json = org.json.JSONObject(File("src/main/assets/clip_prompts.json").readText())
    fun vec(name: String, i: Int) = json.getJSONArray(name).getJSONArray(i).let { a -> ClipVectors.normalize(FloatArray(a.length()) { a.getDouble(it).toFloat() }) }
    assertTrue(prompts.personProb(vec("person", 4)) > 0.9f) // "a photo of a baby"
    assertTrue(prompts.personProb(vec("other", 0)) < 0.1f) // "a photo of a product"
    val jewellery = json.getJSONObject("classes").getJSONArray("jewellery").let { a -> ClipVectors.normalize(FloatArray(a.length()) { a.getDouble(it).toFloat() }) }
    assertEquals("jewellery", prompts.kind(jewellery).first)
  }

  @Test fun secondOpinionDropsTripsAndFixesTopics() {
    // A temple trip picked up as a forward from labels: the model says it's scenery.
    assertNull(ClipScores.secondOpinion(Topic.DEVOTIONAL, "scenery", 0.7f, plainPicture = true))
    // A bed sheet labelled "Textile": the model sees home furniture.
    assertEquals(Topic.HOME, ClipScores.secondOpinion(Topic.CLOTHES, "home", 0.6f, plainPicture = true))
    // Not sure enough: keep what the labels said.
    assertEquals(Topic.CLOTHES, ClipScores.secondOpinion(Topic.CLOTHES, "home", 0.3f, plainPicture = true))
    // Jewellery the labeller missed is added; a car is never added (often the user's own).
    assertEquals(Topic.JEWELLERY, ClipScores.secondOpinion(null, "jewellery", 0.8f, plainPicture = true))
    assertNull(ClipScores.secondOpinion(null, "vehicle", 0.9f, plainPicture = true))
    assertNull(ClipScores.secondOpinion(null, "jewellery", 0.9f, plainPicture = false))
    // Never turns a picture into a temple or property forward on its own say-so.
    assertEquals(Topic.CLOTHES, ClipScores.secondOpinion(Topic.CLOTHES, "devotional", 0.9f, plainPicture = true))
  }

  /** Needs CLIP's tokenizer.json (2 MB, downloaded by the app): set CLIP_TOKENIZER to its path. */
  @Test fun tokenizerMatchesReference() {
    val path = System.getenv("CLIP_TOKENIZER")
    assumeTrue(path != null && File(path).exists())
    val tok = ClipTokenizer.parse(File(path!!).readText())
    fun ids(s: String) = tok.encode(s).map { it.toInt() }.toIntArray()
    assertArrayEquals(intArrayOf(49406, 320, 1125, 539, 736, 30860, 49407), ids("a photo of red saree"))
    assertArrayEquals(intArrayOf(49406, 2209, 7385, 748, 49407), ids("Gold Necklace!!"))
    assertArrayEquals(intArrayOf(49406, 10119, 2402, 267, 273, 271, 273, 275, 49407), ids("whatsapp chat, 2024"))
    assertArrayEquals(intArrayOf(49406, 585, 568, 320, 15304, 2005, 1097, 35689, 563, 49407), ids("it's a café — naïve"))
    assertArrayEquals(intArrayOf(49406, 3306, 7334, 1002, 49407), ids("hello😀world"))
    assertArrayEquals(
      intArrayOf(49406, 12100, 353, 23550, 484, 12100, 366, 23550, 479, 12100, 501, 23550, 479, 30860, 49407),
      ids("తెలుగు saree")
    )
    assertArrayEquals(intArrayOf(49406, 320, 1125, 539, 736, 30860, 49407), ids("A  Photo\tof RED\nsaree"))
  }

  @Test fun searchShowsPhotosThatStandOut() {
    // 500 ordinary photos around 0.20, three clear matches far above them.
    val rnd = Random(7)
    val scores = FloatArray(503) { 0.2f + (rnd.nextFloat() - 0.5f) * 0.03f }
    scores[10] = 0.31f; scores[200] = 0.30f; scores[400] = 0.29f
    val picked = ClipScores.pickMatches(scores, 120)
    // The three stand out and come first; the rest only fill up to the minimum.
    assertEquals(listOf(10, 200, 400), picked.take(3))
    assertEquals(ClipScores.SEARCH_MIN_SHOWN, picked.size)
    // Many standouts: all of them, up to the limit.
    val many = FloatArray(500) { if (it < 40) 0.3f else 0.2f + (it % 7) * 0.001f }
    assertEquals(40, ClipScores.pickMatches(many, 120).size)
    assertEquals(25, ClipScores.pickMatches(many, 25).size)
    assertTrue(ClipScores.pickMatches(FloatArray(0), 120).isEmpty())
  }
}
