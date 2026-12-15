package com.storiq.app.data.smart

import android.content.Context
import com.storiq.app.data.PhotoTopics
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/** Picture fingerprints (512 numbers, length 1) packed as one scale + 512 signed bytes. */
object ClipVectors {
  const val DIM = 512

  fun pack(v: FloatArray): ByteArray {
    val scale = v.maxOf { abs(it) }.coerceAtLeast(1e-6f)
    val b = ByteBuffer.allocate(4 + v.size).order(ByteOrder.LITTLE_ENDIAN)
    b.putFloat(scale)
    v.forEach { b.put(Math.round(it / scale * 127f).coerceIn(-127, 127).toByte()) }
    return b.array()
  }

  fun unpack(bytes: ByteArray): FloatArray {
    val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val scale = b.float / 127f
    val v = FloatArray(bytes.size - 4) { b.get() * scale }
    return normalize(v)
  }

  fun normalize(v: FloatArray): FloatArray {
    var n = 0.0
    v.forEach { n += it * it }
    val inv = (1.0 / sqrt(n.coerceAtLeast(1e-12))).toFloat()
    return FloatArray(v.size) { v[it] * inv }
  }

  fun dot(a: FloatArray, b: FloatArray): Float {
    var s = 0f
    for (i in a.indices) s += a[i] * b[i]
    return s
  }
}

/**
 * What a picture fingerprint says, compared with fixed descriptions worked out once on a computer
 * (assets/clip_prompts.json): is there a person in it, and which kind of picture is it.
 */
class ClipScores(
  private val person: List<FloatArray>,
  private val other: List<FloatArray>,
  private val classes: Map<String, FloatArray>
) {
  /** Chance (0–1) that a person is in the picture, even when the face check found no face. */
  fun personProb(v: FloatArray): Float {
    val a = logSumExp(person.map { 100f * ClipVectors.dot(it, v) })
    val b = logSumExp(other.map { 100f * ClipVectors.dot(it, v) })
    return (1.0 / (1.0 + exp(-(a - b)))).toFloat()
  }

  /** Best matching kind of picture ("saree", "jewellery", "document"…) and how sure (0–1). */
  fun kind(v: FloatArray): Pair<String, Float> {
    val logits = classes.mapValues { (_, c) -> 100f * ClipVectors.dot(c, v) }
    val m = logits.values.max()
    val total = logits.values.sumOf { exp((it - m).toDouble()) }
    val best = logits.maxBy { it.value }
    return best.key to (exp((best.value - m).toDouble()) / total).toFloat()
  }

  private fun logSumExp(xs: List<Float>): Double {
    val m = xs.max().toDouble()
    return m + ln(xs.sumOf { exp(it - m) })
  }

  companion object {
    /** At or above this, the picture is treated like a photo with a face: personal, never junk. */
    const val PERSON_MIN = 0.5f

    /** Kinds that are never a forward topic: someone's trip, a document, a screenshot, a pet. */
    val NOT_FORWARD = setOf("document", "screenshot", "scenery", "animal")

    /** Topic for a kind of picture (null: not a product topic). */
    fun topicOf(kind: String): PhotoTopics.Topic? = when (kind) {
      "saree", "clothes" -> PhotoTopics.Topic.CLOTHES
      "jewellery" -> PhotoTopics.Topic.JEWELLERY
      "vehicle" -> PhotoTopics.Topic.VEHICLES
      "property" -> PhotoTopics.Topic.PROPERTY
      "food" -> PhotoTopics.Topic.FOOD
      "home" -> PhotoTopics.Topic.HOME
      "devotional" -> PhotoTopics.Topic.DEVOTIONAL
      "job" -> PhotoTopics.Topic.JOBS
      "ad" -> PhotoTopics.Topic.SALE
      else -> null
    }

    /**
     * Second opinion on a topic that came from picture labels alone (no deciding words in the text).
     * The model can drop it (a trip, a document) or correct it (a bed is "home", not "sarees").
     * With no topic from labels, it can add jewellery or clothes it is sure about; never cars,
     * houses or temples, which are as often the user's own.
     */
    fun secondOpinion(labelTopic: PhotoTopics.Topic?, kind: String, sure: Float, plainPicture: Boolean): PhotoTopics.Topic? {
      val clip = topicOf(kind)
      return when {
        kind in NOT_FORWARD && sure >= 0.5f -> null
        labelTopic != null && clip != null && clip != labelTopic && clip in CORRECTABLE && sure >= 0.5f -> clip
        labelTopic == null && plainPicture && clip in ADDABLE && sure >= 0.6f -> clip
        else -> labelTopic
      }
    }

    private val CORRECTABLE = setOf(
      PhotoTopics.Topic.JEWELLERY, PhotoTopics.Topic.CLOTHES, PhotoTopics.Topic.FOOD, PhotoTopics.Topic.HOME, PhotoTopics.Topic.VEHICLES
    )
    private val ADDABLE = setOf(PhotoTopics.Topic.JEWELLERY, PhotoTopics.Topic.CLOTHES)

    @Volatile private var loaded: ClipScores? = null

    fun get(context: Context): ClipScores = loaded ?: synchronized(this) {
      loaded ?: parse(context.assets.open("clip_prompts.json").bufferedReader().use { it.readText() }).also { loaded = it }
    }

    fun parse(json: String): ClipScores {
      val o = JSONObject(json)
      fun vec(a: org.json.JSONArray) = ClipVectors.normalize(FloatArray(a.length()) { a.getDouble(it).toFloat() })
      fun list(name: String) = o.getJSONArray(name).let { a -> List(a.length()) { vec(a.getJSONArray(it)) } }
      val c = o.getJSONObject("classes")
      return ClipScores(list("person"), list("other"), c.keys().asSequence().associateWith { vec(c.getJSONArray(it)) })
    }

    /** Search: how well a photo matches a typed description (cosine, about 0.15–0.35). */
    fun match(query: FloatArray, photo: FloatArray): Float = ClipVectors.dot(query, photo)

    /** A photo this many spreads above the query's average score counts as a match. */
    const val SEARCH_STANDOUT = 2.5f
    /** Always show at least this many of the best, so a common word (documents) still finds something. */
    const val SEARCH_MIN_SHOWN = 12

    /**
     * Which photos to show for a search, best first, as indexes into [scores]. CLIP scores sit in a
     * narrow band (about 0.15–0.33) whose level depends on the words, so a photo counts as a match by
     * how far it stands out from the rest of the library for these words, not by its raw score.
     */
    fun pickMatches(scores: FloatArray, limit: Int): List<Int> {
      if (scores.isEmpty()) return emptyList()
      val mean = scores.average()
      val sd = sqrt(scores.sumOf { (it - mean) * (it - mean) } / scores.size).coerceAtLeast(1e-6)
      val order = scores.indices.sortedByDescending { scores[it] }
      val standout = order.takeWhile { (scores[it] - mean) / sd >= SEARCH_STANDOUT }
      return (if (standout.size >= SEARCH_MIN_SHOWN) standout else order.take(SEARCH_MIN_SHOWN)).take(limit)
    }
  }
}
