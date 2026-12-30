package com.storiq.app.ui.screens

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Scan pages with the camera: Google's scanner (on the phone, through Play services) finds the
 * page edges, straightens and cleans each page, and StorIQ saves them as one PDF in
 * Documents/StorIQ Scans. Returns a function that starts a scan.
 */
@Composable
internal fun rememberDocScan(onSaved: (Uri, Int) -> Unit = { _, _ -> }): () -> Unit {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
    if (r.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
    val result = GmsDocumentScanningResult.fromActivityResultIntent(r.data) ?: return@rememberLauncherForActivityResult
    val pdf = result.pdf ?: return@rememberLauncherForActivityResult
    scope.launch {
      val saved = withContext(Dispatchers.IO) { runCatching { savePdf(context, pdf.uri) }.getOrNull() }
      if (saved == null) Toast.makeText(context, "Couldn't save the scan", Toast.LENGTH_SHORT).show()
      else {
        Toast.makeText(context, "Saved ${pdf.pageCount} ${if (pdf.pageCount == 1) "page" else "pages"} to Documents/StorIQ Scans", Toast.LENGTH_LONG).show()
        onSaved(saved, pdf.pageCount)
      }
    }
  }
  return start@{
    val activity = context.findActivity() ?: return@start
    val options = GmsDocumentScannerOptions.Builder()
      .setGalleryImportAllowed(true)
      .setPageLimit(30)
      .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
      .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
      .build()
    GmsDocumentScanning.getClient(options).getStartScanIntent(activity)
      .addOnSuccessListener { sender -> launcher.launch(IntentSenderRequest.Builder(sender).build()) }
      .addOnFailureListener {
        Toast.makeText(context, "The scanner isn't ready: Google Play services needs an update or is still downloading it.", Toast.LENGTH_LONG).show()
      }
  }
}

/** Copies the scanner's PDF into Documents/StorIQ Scans, named by date and time. */
private fun savePdf(context: Context, from: Uri): Uri? {
  val name = "Scan " + java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.US).format(java.util.Date()) + ".pdf"
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
    val values = ContentValues().apply {
      put(MediaStore.MediaColumns.DISPLAY_NAME, name)
      put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
      put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS + "/StorIQ Scans")
      put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = context.contentResolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: return null
    context.contentResolver.openOutputStream(uri)?.use { out -> context.contentResolver.openInputStream(from)?.use { it.copyTo(out) } }
    context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    return uri
  }
  @Suppress("DEPRECATION")
  val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "StorIQ Scans").apply { mkdirs() }
  val dest = File(dir, name)
  context.contentResolver.openInputStream(from)?.use { input -> dest.outputStream().use { input.copyTo(it) } } ?: return null
  android.media.MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("application/pdf"), null)
  return Uri.fromFile(dest)
}
