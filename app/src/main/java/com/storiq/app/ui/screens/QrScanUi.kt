package com.storiq.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/**
 * Scans a QR code with the back camera (on the phone, ML Kit) and hands back its text once.
 * The code can also be typed. Used to send everything to a new phone.
 */
@Composable
internal fun QrScanDialog(title: String, note: String, onResult: (String) -> Unit, onDismiss: () -> Unit) {
  val context = LocalContext.current
  val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
  var allowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
  val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
  LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
  var typed by remember { mutableStateOf("") }
  var done by remember { mutableStateOf(false) }
  fun finish(text: String) { if (!done) { done = true; onResult(text) } }
  val preview = remember { androidx.camera.view.PreviewView(context).apply { scaleType = androidx.camera.view.PreviewView.ScaleType.FILL_CENTER } }
  val worker = remember { Executors.newSingleThreadExecutor() }
  val scanner = remember {
    com.google.mlkit.vision.barcode.BarcodeScanning.getClient(
      com.google.mlkit.vision.barcode.BarcodeScannerOptions.Builder()
        .setBarcodeFormats(com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE).build()
    )
  }
  DisposableEffect(allowed) {
    var provider: androidx.camera.lifecycle.ProcessCameraProvider? = null
    if (allowed) {
      val future = androidx.camera.lifecycle.ProcessCameraProvider.getInstance(context)
      future.addListener({
        val p = runCatching { future.get() }.getOrNull() ?: return@addListener
        provider = p
        val shown = androidx.camera.core.Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
        val analysis = androidx.camera.core.ImageAnalysis.Builder()
          .setBackpressureStrategy(androidx.camera.core.ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        analysis.setAnalyzer(worker) { frame ->
          val media = frame.image
          if (media == null || done) { frame.close(); return@setAnalyzer }
          val input = com.google.mlkit.vision.common.InputImage.fromMediaImage(media, frame.imageInfo.rotationDegrees)
          scanner.process(input)
            .addOnSuccessListener { codes -> codes.firstNotNullOfOrNull { it.rawValue }?.let { v -> ContextCompat.getMainExecutor(context).execute { finish(v) } } }
            .addOnCompleteListener { frame.close() }
        }
        runCatching {
          p.unbindAll()
          p.bindToLifecycle(owner, androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA, shown, analysis)
        }
      }, ContextCompat.getMainExecutor(context))
    }
    onDispose { runCatching { provider?.unbindAll() } }
  }
  DisposableEffect(Unit) { onDispose { scanner.close(); worker.shutdown() } }
  FullScreenDialog(onDismissRequest = onDismiss) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 18.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close") }
          Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        }
        Text(note, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 10.dp))
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
          if (allowed) {
            AndroidView({ preview }, Modifier.fillMaxSize())
            Box(Modifier.size(220.dp).border(3.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(16.dp)))
          } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Text("StorIQ needs the camera to read the code.", fontSize = 13.sp)
              TextButton(onClick = { ask.launch(Manifest.permission.CAMERA) }) { Text("Allow camera", maxLines = 1, softWrap = false) }
            }
          }
        }
        Text("Or type the address under the code:", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = typed, onValueChange = { typed = it }, singleLine = true,
            placeholder = { Text("http://192.168.1.5:41234/?k=…", fontSize = 12.sp) },
            textStyle = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)
          )
          TextButton(enabled = typed.isNotBlank(), onClick = { finish(typed.trim()) }) { Text("Go", maxLines = 1, softWrap = false) }
        }
      }
    }
  }
}
