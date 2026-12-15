package com.storiq.app.data.smart

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.security.MessageDigest

/**
 * Optional smarter photo recognition: OpenAI's CLIP (ViT-B/32, MIT licence), run on the phone with
 * ONNX Runtime. Two downloads the user asks for in Settings:
 *  - the picture model (64 MB): spots people the face check missed and double-checks forward topics;
 *  - the text model (64 MB + 2 MB word list): search photos by words ("red saree", "gold necklace").
 * Photos never leave the phone; only the model files are downloaded.
 */
object SmartRecognition {
  private const val TAG = "StorIQSmart"
  // Pinned to one revision, and every file is checked against its SHA-256 before use.
  private const val BASE = "https://huggingface.co/Xenova/clip-vit-base-patch32/resolve/6b7c523703ae26e39be4b03774966f8571c7f523/"

  enum class Part(val file: String, val path: String, val sha256: String, val bytes: Long) {
    VISION("clip_vision_q4.onnx", "onnx/vision_model_q4.onnx", "0769eb1d2f6f68927bbfa6e5330df4c4c3c112f89cd43eae28baafa9e6bd34b4", 63_642_858),
    TEXT("clip_text_int8.onnx", "onnx/text_model_int8.onnx", "18845f2ccc35223bb7fec403383a131154b11ac0918df25cf51986df5efd3a21", 64_070_791),
    TOKENIZER("clip_tokenizer.json", "tokenizer.json", "f7f3b7af117d467b58374797691a6438d3e6b9e9cef800dfd5dced7f697a90cd", 2_224_119)
  }

  enum class Feature(val parts: List<Part>) {
    /** People guard and topic second opinion. */
    RECOGNITION(listOf(Part.VISION)),
    /** Search photos by words (also needs [RECOGNITION]). */
    SEARCH(listOf(Part.TEXT, Part.TOKENIZER));

    val bytes: Long get() = parts.sumOf { it.bytes }
  }

  data class FeatureState(val ready: Boolean = false, val downloading: Boolean = false, val progress: Float = 0f, val error: String? = null)

  private val _state = MutableStateFlow(Feature.entries.associateWith { FeatureState() })
  val state: StateFlow<Map<Feature, FeatureState>> = _state.asStateFlow()

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val jobs = HashMap<Feature, Job>()

  private fun dir(context: Context) = File(context.filesDir, "smart").apply { mkdirs() }
  fun file(context: Context, part: Part) = File(dir(context), part.file)

  fun isReady(context: Context, feature: Feature) = feature.parts.all { file(context, it).length() == it.bytes }

  /** Reads what is already on the phone; call once at start. */
  fun refresh(context: Context) {
    _state.update { m -> m.mapValues { (f, s) -> if (s.downloading) s else FeatureState(ready = isReady(context, f)) } }
  }

  fun download(context: Context, feature: Feature, onDone: () -> Unit = {}) {
    if (jobs[feature]?.isActive == true) return
    val app = context.applicationContext
    jobs[feature] = scope.launch {
      set(feature) { FeatureState(downloading = true) }
      try {
        var done = 0L
        feature.parts.forEach { part ->
          fetch(app, part) { got -> set(feature) { it.copy(progress = ((done + got).toFloat() / feature.bytes).coerceIn(0f, 1f)) } }
          done += part.bytes
        }
        set(feature) { FeatureState(ready = true) }
        onDone()
      } catch (e: Exception) {
        Log.w(TAG, "Download of $feature failed", e)
        set(feature) { FeatureState(ready = false, error = if (isActive) "Download stopped. Check the connection and try again." else null) }
      }
    }
  }

  fun cancel(feature: Feature) {
    jobs[feature]?.cancel()
    set(feature) { FeatureState() }
  }

  /** Deletes a feature's model files. Fingerprints already saved are cleared by the caller. */
  fun remove(context: Context, feature: Feature) {
    jobs[feature]?.cancel()
    feature.parts.forEach { file(context, it).delete(); File(dir(context), it.file + ".part").delete() }
    if (feature == Feature.SEARCH) ClipText.release()
    if (feature == Feature.RECOGNITION) ClipImage.release()
    set(feature) { FeatureState() }
  }

  private fun set(feature: Feature, f: (FeatureState) -> FeatureState) = _state.update { m -> m + (feature to f(m.getValue(feature))) }

  /** Downloads one file, resuming a part already fetched, then checks its SHA-256. */
  private fun fetch(context: Context, part: Part, progress: (Long) -> Unit) {
    val target = file(context, part)
    if (target.length() == part.bytes) return progress(part.bytes)
    val tmp = File(dir(context), part.file + ".part")
    var have = tmp.length().takeIf { it in 1 until part.bytes } ?: 0L.also { tmp.delete() }
    val conn = (URL(BASE + part.path).openConnection() as HttpURLConnection).apply {
      connectTimeout = 20_000
      readTimeout = 30_000
      instanceFollowRedirects = true
      if (have > 0) setRequestProperty("Range", "bytes=$have-")
    }
    try {
      val code = conn.responseCode
      if (code == 200) have = 0L
      else if (code != 206) throw java.io.IOException("HTTP $code")
      conn.inputStream.use { input ->
        FileOutputStream(tmp, have > 0).use { out ->
          val buf = ByteArray(64 * 1024)
          var got = have
          var last = 0L
          while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            got += n
            if (got - last > 512 * 1024) { progress(got); last = got }
          }
        }
      }
    } finally {
      conn.disconnect()
    }
    if (tmp.length() != part.bytes || sha256(tmp) != part.sha256) {
      tmp.delete()
      throw java.io.IOException("${part.file}: incomplete or damaged download")
    }
    if (!tmp.renameTo(target)) throw java.io.IOException("Could not save ${part.file}")
    progress(part.bytes)
  }

  private fun sha256(f: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    f.inputStream().use { s ->
      val buf = ByteArray(256 * 1024)
      while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
  }
}

/** The picture side of CLIP: a photo → its fingerprint. One shared instance; loading takes about a second. */
class ClipImage private constructor(model: File) : Closeable {
  private val env = OrtEnvironment.getEnvironment()
  private val session = env.createSession(model.path, OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) })

  /** Fingerprint (length 1) of a photo; the bitmap is not recycled. */
  fun embed(bitmap: Bitmap): FloatArray {
    val px = preprocess(bitmap)
    OnnxTensor.createTensor(env, FloatBuffer.wrap(px), longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong())).use { t ->
      session.run(mapOf("pixel_values" to t)).use { r ->
        @Suppress("UNCHECKED_CAST")
        val out = (r[0].value as Array<FloatArray>)[0]
        return ClipVectors.normalize(out)
      }
    }
  }

  override fun close() {
    session.close()
  }

  companion object {
    const val SIZE = 224
    private val MEAN = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
    private val STD = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)
    @Volatile private var shared: ClipImage? = null

    fun get(context: Context): ClipImage? {
      if (!SmartRecognition.isReady(context, SmartRecognition.Feature.RECOGNITION)) return null
      return shared ?: synchronized(this) {
        shared ?: runCatching { ClipImage(SmartRecognition.file(context, SmartRecognition.Part.VISION)) }
          .onFailure { Log.w("StorIQSmart", "Picture model failed to load", it) }.getOrNull()?.also { shared = it }
      }
    }

    fun release() = synchronized(this) { shared?.close(); shared = null }

    /** Shortest side to 224, centre crop 224×224, CLIP's colour normalisation, channels first. */
    fun preprocess(src: Bitmap): FloatArray {
      val s = SIZE.toFloat() / minOf(src.width, src.height)
      val w = maxOf(SIZE, Math.round(src.width * s))
      val h = maxOf(SIZE, Math.round(src.height * s))
      val scaled = Bitmap.createScaledBitmap(src, w, h, true)
      val crop = Bitmap.createBitmap(scaled, (w - SIZE) / 2, (h - SIZE) / 2, SIZE, SIZE)
      val pixels = IntArray(SIZE * SIZE)
      crop.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
      if (crop !== scaled) crop.recycle()
      if (scaled !== src) scaled.recycle()
      val plane = SIZE * SIZE
      val out = FloatArray(3 * plane)
      for (i in 0 until plane) {
        val p = pixels[i]
        out[i] = (((p shr 16) and 0xff) / 255f - MEAN[0]) / STD[0]
        out[plane + i] = (((p shr 8) and 0xff) / 255f - MEAN[1]) / STD[1]
        out[2 * plane + i] = ((p and 0xff) / 255f - MEAN[2]) / STD[2]
      }
      return out
    }
  }
}

/** The text side of CLIP, for search: words → a fingerprint comparable with photos'. */
class ClipText private constructor(model: File, tokenizer: File) : Closeable {
  private val env = OrtEnvironment.getEnvironment()
  private val session = env.createSession(model.path, OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) })
  private val tok = ClipTokenizer.parse(tokenizer.readText())

  fun embed(text: String): FloatArray {
    val ids = tok.encode(text)
    OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong())).use { t ->
      session.run(mapOf("input_ids" to t)).use { r ->
        @Suppress("UNCHECKED_CAST")
        return ClipVectors.normalize((r[0].value as Array<FloatArray>)[0])
      }
    }
  }

  override fun close() {
    session.close()
  }

  companion object {
    @Volatile private var shared: ClipText? = null

    fun get(context: Context): ClipText? {
      if (!SmartRecognition.isReady(context, SmartRecognition.Feature.SEARCH)) return null
      return shared ?: synchronized(this) {
        shared ?: runCatching {
          ClipText(SmartRecognition.file(context, SmartRecognition.Part.TEXT), SmartRecognition.file(context, SmartRecognition.Part.TOKENIZER))
        }.onFailure { Log.w("StorIQSmart", "Text model failed to load", it) }.getOrNull()?.also { shared = it }
      }
    }

    fun release() = synchronized(this) { shared?.close(); shared = null }
  }
}
