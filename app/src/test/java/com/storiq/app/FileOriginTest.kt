package com.storiq.app

import com.storiq.app.data.StorageScanner
import org.junit.Assert.assertEquals
import org.junit.Test

class FileOriginTest {
  private fun photo(path: String, name: String = "IMG_0001.jpg", storage: String = "Phone") =
    StorageScanner.originOf(path, name, isVideo = false, storage = storage)
  private fun video(path: String, name: String = "VID_0001.mp4", storage: String = "Phone") =
    StorageScanner.originOf(path, name, isVideo = true, storage = storage)

  @Test fun cameraAndScreens() {
    assertEquals("Camera", photo("DCIM/Camera/"))
    assertEquals("Camera", video("DCIM/Camera/"))
    assertEquals("Camera", photo("DCIM/Camera/", storage = "SD card"))
    assertEquals("Screenshot", photo("DCIM/Screenshots/", "Screenshot_2026-01-01.png"))
    assertEquals("Screenshot", photo("Pictures/Screenshots/"))
    assertEquals("Screen recording", video("DCIM/Screenrecorder/"))
    assertEquals("Screen recording", video("Movies/", "screen_record_01.mp4"))
  }

  @Test fun messagingApps() {
    assertEquals("WhatsApp", photo("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/"))
    assertEquals("WhatsApp (sent)", photo("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/"))
    assertEquals("WhatsApp Business", video("Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Video/"))
    assertEquals("Telegram", photo("Pictures/Telegram/"))
    assertEquals("Instagram", video("Movies/Instagram/"))
    // An app's own folder inside DCIM is that app, not the camera.
    assertEquals("Facebook", photo("DCIM/Facebook/"))
    // Older Android: the full file path.
    assertEquals("WhatsApp", photo("/storage/emulated/0/WhatsApp/Media/WhatsApp Images/IMG-20230101-WA0001.jpg"))
    assertEquals("Camera", photo("/storage/emulated/0/DCIM/Camera/IMG_0001.jpg"))
  }

  @Test fun otherPlaces() {
    assertEquals("Downloads", photo("Download/"))
    assertEquals("Bluetooth", photo("Download/Bluetooth/"))
    assertEquals("Saved by StorIQ", photo("Pictures/StorIQ/"))
    assertEquals("Phone storage", photo("Pictures/Family/"))
    assertEquals("SD card", video("Movies/Trip/", storage = "SD card"))
    // Folder names are matched whole: "Telegramm" or "MySent" are not apps or sent copies.
    assertEquals("Phone storage", photo("Pictures/Telegramm/"))
    assertEquals("WhatsApp", photo("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/MySent/"))
  }

  @Test fun duplicatesKeepTheCameraCopy() {
    fun keep(vararg paths: String) = paths.minBy { StorageScanner.keepRank(photo(it)) }
    assertEquals("DCIM/Camera/", keep("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/", "DCIM/Camera/"))
    assertEquals("DCIM/Camera/", keep("Pictures/Family/", "DCIM/Camera/", "Download/"))
    assertEquals("Pictures/Family/", keep("Pictures/Telegram/", "Pictures/Family/"))
    // A sent copy someone backed up into DCIM is still a sent copy: the received one is kept.
    assertEquals(
      "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/",
      keep("DCIM/WhatsApp/media/whatsapp images/Sent/", "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/")
    )
  }

  @Test fun theAppThatSavedIt() {
    val names = mapOf("com.openai.chatgpt" to "ChatGPT", "com.android.chrome" to "Chrome")
    fun owner(pkg: String) = StorageScanner.ownerOrigin(pkg) { names[it] }
    assertEquals("Camera", owner("com.oplus.camera"))
    assertEquals("Camera", owner("com.android.camera2"))
    assertEquals("Camera", owner("com.google.android.GoogleCamera"))
    assertEquals(StorageScanner.GALLERY_EDIT, owner("com.coloros.gallery3d"))
    assertEquals(StorageScanner.GALLERY_EDIT, owner("com.miui.gallery"))
    assertEquals("Downloads", owner("com.android.providers.downloads"))
    assertEquals("ChatGPT", owner("com.openai.chatgpt"))
    // A video editor whose name starts with "camera" is not the camera; unknown apps say nothing.
    assertEquals(null, owner("com.camerasideas.instashot"))
    // File managers, backups and the system only copy or move files.
    assertEquals(null, owner("com.google.android.apps.nbu.files"))
    assertEquals(null, owner("com.coloros.filemanager"))
    assertEquals(null, owner("com.coloros.backuprestore"))
    assertEquals(null, owner("com.android.shell"))
    assertEquals(null, owner(""))
    // The folder still wins when it names the source; the app fills in when it doesn't.
    val chatGpt = owner("com.openai.chatgpt")
    assertEquals("ChatGPT", StorageScanner.originOf("Pictures/", "a.png", false, "Phone", chatGpt))
    assertEquals("WhatsApp", StorageScanner.originOf("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/", "a.jpg", false, "Phone", chatGpt))
    assertEquals("Chrome", StorageScanner.originOf("Download/", "a.jpg", false, "Phone", owner("com.android.chrome")))
    assertEquals("Camera", StorageScanner.originOf("DCIM/Pics/", "a.jpg", false, "Phone", null))
    // Duplicates: an app's copy ranks below your own folders, the gallery's edit with them.
    assertEquals(5, StorageScanner.keepRank("ChatGPT"))
    assertEquals(1, StorageScanner.keepRank(StorageScanner.GALLERY_EDIT))
    assertEquals(1, StorageScanner.keepRank("SanDisk", storage = "SanDisk"))
  }
}
