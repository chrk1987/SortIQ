package com.storiq.app.data

import android.graphics.Bitmap
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.TimeUnit

/**
 * Eyes open or closed, for picking the best of a set of similar shots: of several near-identical
 * photos, keep the one where everyone's eyes are open. On-device ML Kit face classification.
 */
class PhotoFaces : AutoCloseable {
  private val detector = FaceDetection.getClient(
    FaceDetectorOptions.Builder()
      .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
      .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
      .setMinFaceSize(0.1f)
      .build()
  )

  /**
   * How open the eyes are (0..1) of the person whose eyes are most closed; -1 when there are no
   * faces; null when it couldn't tell (the model isn't ready yet).
   */
  fun eyesOpen(bitmap: Bitmap): Double? = runCatching {
    val faces = Tasks.await(detector.process(InputImage.fromBitmap(bitmap, 0)), 10, TimeUnit.SECONDS)
    if (faces.isEmpty()) return@runCatching -1.0
    val scores = faces.mapNotNull { f ->
      val l = f.leftEyeOpenProbability; val r = f.rightEyeOpenProbability
      if (l == null || r == null) null else ((l + r) / 2.0)
    }
    scores.minOrNull() ?: -1.0
  }.onFailure { Log.w("PhotoFaces", "Face check failed: ${it.message}") }.getOrNull()

  override fun close() { runCatching { detector.close() } }
}
