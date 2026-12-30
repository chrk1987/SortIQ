package com.storiq.app.data

import android.graphics.Bitmap
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

/**
 * On-device signals for WhatsApp junk buckets (ML Kit, models delivered by Google Play services).
 * Nothing leaves the phone. Runs on a worker thread (blocking Tasks.await).
 */
class WhatsAppClassifier {

  /**
   * [clues]: comma-separated [PhotoTopics.Clue] tags from the text and any QR code; [seller]: the
   * first mobile number in the text. Both "" / null for photos with people (not read).
   */
  data class Features(
    val faceCount: Int, val textChars: Int, val labels: String, val clues: String = "", val seller: String? = null, val textHash: Long = 0L
  )

  /** Text-side signals only, for photos analysed before clues were kept. */
  data class TextFeatures(val textChars: Int, val clues: String, val seller: String?, val textHash: Long, val faceCount: Int = 0)

  private val faces = FaceDetection.getClient(
    FaceDetectorOptions.Builder()
      .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
      .setMinFaceSize(0.08f)
      .build()
  )
  /**
   * Second, careful look for faces before a picture is called a forward: the fast pass misses small
   * or partly hidden faces (a baby under a mosquito net, people far away).
   */
  private val carefulFaces = FaceDetection.getClient(
    FaceDetectorOptions.Builder()
      .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
      .setMinFaceSize(0.04f)
      .build()
  )
  private val labeler = ImageLabeling.getClient(
    ImageLabelerOptions.Builder().setConfidenceThreshold(0.6f).build()
  )
  private val ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
  private val qr = com.google.mlkit.vision.barcode.BarcodeScanning.getClient(
    com.google.mlkit.vision.barcode.BarcodeScannerOptions.Builder()
      .setBarcodeFormats(com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE)
      .build()
  )

  /** The text and QR side: character count, clue tags, seller number. */
  fun readText(bitmap: Bitmap): TextFeatures? = runCatching {
    val image = InputImage.fromBitmap(bitmap, 0)
    val found = Tasks.await(carefulFaces.process(image), TIMEOUT_S, TimeUnit.SECONDS)
    if (found.isEmpty()) readText(image)
    else TextFeatures(0, idCardClues(image, bitmap.width, found), null, 0L, faceCount = found.size)
  }.onFailure { Log.w(TAG, "ML Kit text failed: ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()

  private fun readText(image: InputImage): TextFeatures {
    val text = Tasks.await(ocr.process(image), TIMEOUT_S, TimeUnit.SECONDS).text
    // A missing QR model shouldn't lose the rest.
    val codes = runCatching { Tasks.await(qr.process(image), TIMEOUT_S, TimeUnit.SECONDS).mapNotNull { it.rawValue } }.getOrDefault(emptyList())
    return TextFeatures(
      text.count { it.isLetterOrDigit() }, PhotoTopics.clues(text, codes).joinToString(","), PhotoTopics.seller(text), PhotoTopics.textHash(text)
    )
  }

  /**
   * Faces first: a photo with people is personal, so text and labels are skipped for it.
   * Returns null when a model isn't available yet (first run while Play services downloads it),
   * so the result isn't cached and the file is retried on the next scan.
   */
  fun analyse(bitmap: Bitmap): Features? = runCatching {
    val image = InputImage.fromBitmap(bitmap, 0)
    val quick = Tasks.await(faces.process(image), TIMEOUT_S, TimeUnit.SECONDS)
    if (quick.isNotEmpty()) return@runCatching Features(quick.size, 0, "", idCardClues(image, bitmap.width, quick))
    Tasks.await(carefulFaces.process(image), TIMEOUT_S, TimeUnit.SECONDS).let {
      if (it.isNotEmpty()) return@runCatching Features(it.size, 0, "", idCardClues(image, bitmap.width, it))
    }
    val labels = Tasks.await(labeler.process(image), TIMEOUT_S, TimeUnit.SECONDS)
      .sortedByDescending { it.confidence }
      .take(6)
      .joinToString(",") { "${it.text}:${"%.2f".format(java.util.Locale.US, it.confidence)}" }
    val t = readText(image)
    Features(0, t.textChars, labels, t.clues, t.seller, t.textHash)
  }.onFailure { Log.w(TAG, "ML Kit unavailable or failed: ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()

  /**
   * A photo with one or two small faces may be an ID card or a ticket with a photo: read its text, but
   * keep only those private signals. The photo stays personal (it has faces), never junk.
   */
  private fun idCardClues(image: InputImage, width: Int, faces: List<com.google.mlkit.vision.face.Face>): String {
    if (faces.size > 2 || faces.maxOf { it.boundingBox.width() } > width * 0.3f) return ""
    return runCatching {
      val text = Tasks.await(ocr.process(image), TIMEOUT_S, TimeUnit.SECONDS).text
      PhotoTopics.privateOnly(PhotoTopics.clues(text)).joinToString(",")
    }.getOrDefault("")
  }

  fun close() {
    runCatching { carefulFaces.close(); faces.close(); labeler.close(); ocr.close(); qr.close() }
  }

  companion object {
    private const val TAG = "WhatsAppClassifier"
    private const val TIMEOUT_S = 10L
    /** Bitmap edge for ML: large enough for text, small enough to stay fast. */
    const val ML_EDGE = 640

    /** Whole words in ML Kit labels that indicate products / vehicles (catalogue forwards). */
    private val PRODUCT_WORDS = setOf(
      "jewellery", "jewelry", "necklace", "bangle", "bracelet", "earring", "earrings", "ring", "pendant", "gold",
      "watch", "shoe", "shoes", "sneakers", "footwear", "sandal", "handbag", "bag", "purse", "sunglasses",
      "dress", "saree", "sari", "clothing", "textile", "fashion", "fabric",
      "car", "vehicle", "motorcycle", "bicycle", "scooter", "truck", "wheel", "tire", "bumper",
      "laptop", "furniture", "couch", "lipstick", "cosmetics", "perfume", "toy"
    )
    // Calibrated on a real phone: ML Kit tags screenshots as "Mobile phone", so phones aren't product words.

    private fun names(labels: String): List<String> =
      labels.split(',').mapNotNull { e -> e.substringBefore(':').trim().takeIf { it.isNotEmpty() } }

    private fun has(labels: String, vararg wanted: String) = names(labels).any { n -> wanted.any { it.equals(n, ignoreCase = true) } }

    /** Photos of paper: bills, receipts, certificates, ID cards. Never treated as junk. */
    fun isDocument(labels: String): Boolean = has(labels, "Paper", "Receipt", "Document", "Menu", "Whiteboard", "Notebook", "Handwriting")

    /** Close-ups of hands, nails or skin (mehndi, nail art, injuries): personal even with no face. */
    fun isPersonal(labels: String): Boolean = has(labels, "Hand", "Nail", "Skin", "Flesh", "Selfie", "Baby")

    /** Screenshots / web pages that were sent to you. */
    fun isScreenshot(labels: String): Boolean = has(labels, "Screenshot", "Web page", "Mobile phone")

    /** Label set string → whether it looks like a product / vehicle photo. */
    fun isProduct(labels: String): Boolean = names(labels).any { name ->
      name.lowercase().split(' ', '-').any { it in PRODUCT_WORDS }
    }

    /** Enough recognised characters to be a wish card, quote, meme or forwarded note. */
    fun isTextHeavy(textChars: Int): Boolean = textChars >= 40
  }
}
