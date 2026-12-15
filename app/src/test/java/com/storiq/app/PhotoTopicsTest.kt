package com.storiq.app

import com.storiq.app.data.PhotoTopics
import com.storiq.app.data.PhotoTopics.Clue
import com.storiq.app.data.PhotoTopics.Topic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoTopicsTest {
  @Test fun readsSaleClues() {
    val c = PhotoTopics.clues("Kanchi pattu sarees ₹2,499 only. Order on WhatsApp 98765 43210")
    assertTrue(Clue.PRICE in c); assertTrue(Clue.PHONE in c); assertTrue(Clue.CLOTH in c)
    assertEquals("9876543210", PhotoTopics.seller("Order on WhatsApp +91 98765-43210"))
    assertEquals("98xxxxx210", PhotoTopics.maskPhone("9876543210"))
  }

  @Test fun propertyFromTextEvenWithoutABuilding() {
    val c = PhotoTopics.clues("DTCP approved open plots, 167 sq yds, near ORR. Call 9000012345")
    assertEquals(Topic.PROPERTY, PhotoTopics.topicFor("Paper:0.80,Sky:0.70", c))
  }

  @Test fun sareeIsTextileOrPatternWithClothWords() {
    assertEquals(Topic.CLOTHES, PhotoTopics.topicFor("Textile:0.81,Pattern:0.70", emptySet()))
    assertEquals(Topic.CLOTHES, PhotoTopics.topicFor("Pattern:0.75", PhotoTopics.clues("Pure silk saree")))
    // A pattern alone (a wallpaper) is nothing.
    assertNull(PhotoTopics.topicFor("Pattern:0.75", emptySet()))
  }

  @Test fun jewelleryFromLabelsOrGoldWords() {
    assertEquals(Topic.JEWELLERY, PhotoTopics.topicFor("Necklace:0.9,Metal:0.7", emptySet()))
    assertEquals(Topic.JEWELLERY, PhotoTopics.topicFor("Metal:0.8", PhotoTopics.clues("916 KDM gold bangles 24 grams")))
  }

  @Test fun vehiclesAndLinks() {
    assertEquals(Topic.VEHICLES, PhotoTopics.topicFor("Wheel:0.8,Tire:0.7", emptySet()))
    assertEquals(Topic.LINKS, PhotoTopics.topicFor("Poster:0.7", PhotoTopics.clues("Join now: https://bit.ly/abc")))
    assertEquals(Topic.LINKS, PhotoTopics.topicFor("", PhotoTopics.clues("", listOf("https://example.com"))))
  }

  @Test fun upiQrIsItsOwnClue() {
    val c = PhotoTopics.clues("Scan to pay", listOf("upi://pay?pa=shop@okaxis"))
    assertTrue(Clue.QR_UPI in c); assertFalse(Clue.QR in c)
  }

  @Test fun handsWithBanglesOnlyWhenForSale() {
    val sale = PhotoTopics.clues("Bangles ₹450 per pair, DM 9876543210")
    assertTrue(PhotoTopics.isWornForSale(Topic.JEWELLERY, sale, fromSeller = false))
    assertFalse(PhotoTopics.isWornForSale(Topic.JEWELLERY, emptySet(), fromSeller = false))
    assertTrue(PhotoTopics.isWornForSale(Topic.JEWELLERY, emptySet(), fromSeller = true))
  }

  @Test fun ordinaryTextIsNotAnAd() {
    val c = PhotoTopics.clues("Happy birthday! Have a great year ahead")
    assertFalse(PhotoTopics.isAd(c))
    assertNull(PhotoTopics.topicFor("Paper:0.7", c))
  }
}

class PhotoTopicsPaymentTest {
  @Test fun paymentReceiptsAreNeverForwards() {
    // A UPI receipt for a gold instalment (made-up names and numbers).
    val c = PhotoTopics.clues("Anil Rao paid K Suresh 9876501234@ybl ₹5,000 gold instalment TXN ID: 1234")
    assertTrue(Clue.PAYMENT in c)
    assertFalse(Clue.PHONE in c) // a UPI ID, not a seller's number
    assertNull(PhotoTopics.topicFor("", c))
  }

  @Test fun bankMessagesAreNeverForwards() {
    val c = PhotoTopics.clues("INR 1,250.00 credited to ABC BANK Ac X1234 on 01JAN25 NEFT Bal INR 5,000.00")
    assertTrue(Clue.PAYMENT in c); assertFalse(Clue.PRICE in c)
    assertNull(PhotoTopics.topicFor("Mobile phone:0.8", c))
  }

  @Test fun namesAreNotDevotional() {
    assertFalse(Clue.DEVOTIONAL in PhotoTopics.clues("Sri Rama Krishna, Amma 5000"))
    assertTrue(Clue.DEVOTIONAL in PhotoTopics.clues("Om Sai Baba blessings"))
  }
}

/** Calibrated on a real phone: people and trips where faces were too small to detect. */
class PhotoTopicsPersonalTest {
  @Test fun peopleInJeansAreNotClothesForSale() {
    assertNull(PhotoTopics.topicFor("Leisure:0.82,Community:0.80,Sitting:0.76,Jeans:0.64", emptySet()))
    assertNull(PhotoTopics.topicFor("Asphalt:0.88,Road:0.77,Jeans:0.63", emptySet()))
    assertNull(PhotoTopics.topicFor("Poster:0.66,Shorts:0.63", emptySet()))
  }

  @Test fun wornClothesWithSaleWordsAreClothes() {
    val clues = PhotoTopics.clues("New kurti collection ₹799 order now 9876501234")
    assertEquals(Topic.CLOTHES, PhotoTopics.topicFor("Dress:0.80,Sleeve:0.70", clues))
  }

  @Test fun templeTripIsNotDevotionalForward() {
    assertNull(PhotoTopics.topicFor("Sky:0.75,Building:0.72,Ruins:0.72,Temple:0.61", emptySet()))
    assertEquals(Topic.DEVOTIONAL, PhotoTopics.topicFor("Poster:0.80,Temple:0.61", PhotoTopics.clues("Om Sai Baba blessings")))
  }

  @Test fun cameraOriginalsNeedText() {
    assertTrue(PhotoTopics.looksLikeCameraPhoto("AR217488.JPG", 4480, 6720))
    assertTrue(PhotoTopics.looksLikeCameraPhoto("20220101_140009.jpg", 1600, 1200))
    assertFalse(PhotoTopics.looksLikeCameraPhoto("IMG-20240101-WA0012.jpg", 1280, 960))
    assertNull(PhotoTopics.topicFor("Car:0.90,Wheel:0.80", emptySet(), pictureCounts = false))
    assertEquals(Topic.VEHICLES, PhotoTopics.topicFor("Car:0.90,Wheel:0.80", emptySet()))
  }
}

class PhotoTopicsJobsTest {
  @Test fun hiringPosterIsJobAd() {
    val clues = PhotoTopics.clues("WANTED Receptionist cum Accountant with good communication skills. Contact 9876501234")
    assertTrue(Clue.JOB in clues)
    assertFalse(Clue.JOB in PhotoTopics.clues("Wanted: good homes for kittens"))
    val vacancy = PhotoTopics.clues("JOB VACANCY Sales executive, freshers can apply, salary 15000. Call 9876501234")
    assertEquals(Topic.JOBS, PhotoTopics.topicFor("Car:0.80,Poster:0.70", vacancy))
    assertEquals(Topic.JOBS, PhotoTopics.topicFor("Food:0.80", PhotoTopics.clues("We are hiring! 2 years experience")))
  }

  @Test fun saleTermsAreNotJobs() {
    val clues = PhotoTopics.clues("Mega sale 50% off, T&C apply. Order now 9876501234")
    assertFalse(Clue.JOB in clues)
    assertEquals(Topic.SALE, PhotoTopics.topicFor("", clues))
  }

  @Test fun wantedWithSkillsIsAJob() {
    assertTrue(Clue.JOB in PhotoTopics.clues("Wanted: accountant. Qualification B.Com"))
  }
}

class PhotoTopicsTextHashTest {
  @Test fun sameLayoutDifferentAmountsDiffer() {
    val a = PhotoTopics.textHash("Transaction Details Amount ₹ 5,00,000 Date 05 May 2024 Deposit Transfer")
    val b = PhotoTopics.textHash("Transaction Details Amount ₹ 3,80,000 Date 03 May 2024 Deposit Transfer")
    assertTrue(a != 0L && b != 0L && a != b)
  }

  @Test fun sameTextAfterRecompressionMatches() {
    assertEquals(PhotoTopics.textHash("Good Morning! Have a blessed day"), PhotoTopics.textHash("good morning  have a blessed day!"))
    assertEquals(0L, PhotoTopics.textHash("Hi"))
  }
}
