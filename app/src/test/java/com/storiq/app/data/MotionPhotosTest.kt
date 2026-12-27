package com.storiq.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MotionPhotosTest {
  private val container = """<rdf:Description GCamera:MotionPhoto="1" GCamera:MotionPhotoVersion="1">
    <Container:Directory><rdf:Seq>
      <rdf:li><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0"/></rdf:li>
      <rdf:li><Container:Item Item:Length="2345678" Item:Mime="video/mp4" Item:Semantic="MotionPhoto"/></rdf:li>
    </rdf:Seq></Container:Directory></rdf:Description>"""

  @Test fun readsContainerLength() = assertEquals(2_345_678L, MotionPhotos.lengthFromXmp(container))

  @Test fun readsOldMicroVideoOffset() =
    assertEquals(99_000L, MotionPhotos.lengthFromXmp("""GCamera:MicroVideo="1" GCamera:MicroVideoOffset="99000""""))

  @Test fun ignoresStillPhotos() = assertNull(MotionPhotos.lengthFromXmp("""GCamera:MotionPhoto="0" Item:Semantic="MotionPhoto" Item:Length="5""""))

  @Test fun unflagKeepsLength() {
    val out = MotionPhotos.unflag(container)
    assertEquals(container.length, out.length)
    assertNull(MotionPhotos.lengthFromXmp(out))
  }
}
