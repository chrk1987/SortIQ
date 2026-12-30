package com.storiq.app

import com.storiq.app.data.AllFiles
import com.storiq.app.data.PhotoTopics
import com.storiq.app.data.PhotoTopics.Clue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ID cards, tickets and the All files lists. Every number here is made up. */
class PrivatePhotosTest {
  private val jan2026 = java.util.Calendar.getInstance().apply { set(2026, 0, 15) }.timeInMillis

  @Test fun idCards() {
    assertEquals("aadhaar", PhotoTopics.idTag("Government of India\nName\n1234 5678 9012"))
    assertEquals("pan", PhotoTopics.idTag("INCOME TAX DEPARTMENT\nABCDE1234F"))
    assertEquals("licence", PhotoTopics.idTag("Driving Licence  Transport Department"))
    assertEquals("card", PhotoTopics.idTag("4111 1111 1111 1111  VALID THRU 08/29"))
    // A 12-digit number alone (an order id) or a PAN-shaped word alone is not an ID.
    assertNull(PhotoTopics.idTag("Order 1234 5678 9012 delivered"))
    assertNull(PhotoTopics.idTag("Use code ABCDE1234F for 10% off"))
    assertEquals("Aadhaar card", PhotoTopics.idKind(setOf(Clue.ID_CARD + ":aadhaar")))
    assertNull(PhotoTopics.idKind(setOf(Clue.PRICE)))
  }

  @Test fun ticketDates() {
    assertEquals("20250312", PhotoTopics.latestDate("pnr 123 journey date 12/03/2025 booked 01/02/2025", jan2026))
    assertEquals("20251105", PhotoTopics.latestDate("show time 5 nov 2025 7:30 pm", jan2026))
    assertEquals("20240702", PhotoTopics.latestDate("departure jul 2, 2024", jan2026))
    // Impossible or far-future dates are ignored.
    assertNull(PhotoTopics.latestDate("31/13/2025 and 01/01/2099", jan2026))
    val day = PhotoTopics.ticketDate(setOf(Clue.TICKET, Clue.DATE + ":20250312"))
    assertNotNull(day)
    assertNull(PhotoTopics.ticketDate(setOf(Clue.DATE + ":20250312")))
    assertEquals(setOf(Clue.TICKET, Clue.DATE + ":20250312"), PhotoTopics.privateOnly(setOf(Clue.PRICE, Clue.TICKET, Clue.DATE + ":20250312")))
  }

  @Test fun fileTypesAndFormats() {
    assertEquals(AllFiles.Type.PHOTO, AllFiles.typeOf("image/heic", "heic"))
    assertEquals(AllFiles.Type.DOCUMENT, AllFiles.typeOf("application/pdf", "pdf"))
    assertEquals(AllFiles.Type.DOCUMENT, AllFiles.typeOf("application/octet-stream", "docx"))
    assertEquals(AllFiles.Type.ARCHIVE, AllFiles.typeOf("application/vnd.android.package-archive", "apk"))
    assertEquals(AllFiles.Type.OTHER, AllFiles.typeOf("application/octet-stream", "bin"))
    assertEquals("JPG", AllFiles.formatOf("IMG_1.jpeg"))
    assertEquals("PDF", AllFiles.formatOf("bill.Pdf"))
    assertEquals("?", AllFiles.formatOf("README"))
  }

  @Test fun fileSources() {
    assertEquals("WhatsApp", AllFiles.sourceOf("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents"))
    assertEquals("Camera", AllFiles.sourceOf("DCIM/Camera"))
    assertEquals("Screenshots", AllFiles.sourceOf("Pictures/Screenshots"))
    assertEquals("Downloads", AllFiles.sourceOf("Download"))
    assertEquals("Apps", AllFiles.sourceOf("Android/media/com.example.app"))
  }

  @Test fun photoSubjects() {
    assertEquals("People", AllFiles.subjectOf("Dog:0.9", 1))
    assertEquals("Pets", AllFiles.subjectOf("Dog:0.92,Grass:0.8", 0))
    assertEquals("Food", AllFiles.subjectOf("Food:0.85,Tableware:0.7", 0))
    assertEquals("Nature", AllFiles.subjectOf("Sky:0.9,Mountain:0.75", 0))
    // Unsure labels don't count.
    assertNull(AllFiles.subjectOf("Dog:0.4", 0))
    assertTrue(AllFiles.SUBJECTS.first() == "People")
  }
}
