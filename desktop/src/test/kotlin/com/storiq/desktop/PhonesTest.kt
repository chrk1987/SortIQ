package com.storiq.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test

/** Runs the real phone commands against a folder on this computer, through a stand-in for adb. */
class PhonesTest {
  private val now = System.currentTimeMillis()
  private val internal = Phones.pathOf("TEST1", "/storage/emulated/0")
  private lateinit var disk: Path

  @Before fun setUp() {
    assumeFalse(System.getProperty("os.name").startsWith("Windows"))
    home.resolve("phone").toFile().deleteRecursively()
    disk = Files.createDirectories(home.resolve("phone/storage/emulated/0"))
  }

  private fun file(path: String, seed: Int, ageDays: Long, size: Int = 200_000): Path {
    val p = disk.resolve(path)
    Files.createDirectories(p.parent)
    Files.write(p, ByteArray(size).also { java.util.Random(seed.toLong()).nextBytes(it) })
    Files.setLastModifiedTime(p, FileTime.fromMillis(now - ageDays * 86_400_000L))
    return p
  }
  private fun scan(vararg roots: Path = arrayOf(internal)) = runBlocking { Scanner(now).scan(roots.toList()) {} }

  @Test fun findsPhoneAndFolders() {
    file("DCIM/Camera/a.jpg", 1, 1); file(".hidden/b.jpg", 1, 1)
    assertEquals(Phones.Found(Phones.Status.READY, listOf("TEST1")), Phones.find())
    val drive = Phones.drives("TEST1").single()
    assertEquals(internal, drive.path)
    assertEquals("Test Phone / Internal storage", drive.name)
    assertTrue(drive.free in 1..drive.total)
    assertEquals(listOf(internal.resolve("DCIM")), Drives.subfolders(internal))
    assertNull(Scanner.refusal(internal.resolve("DCIM")))
    assertNotNull(Scanner.refusal(internal.resolve("nowhere")))
  }

  @Test fun scanMoveAndPutBack() {
    val awkward = "WhatsApp Images/it's \$HOME `x` \"q\" & నవ్వు (1).jpg"
    file("DCIM/Camera/a.jpg", 1, 9)
    val copy = file(awkward, 1, 5)
    file("DCIM/Camera/other.jpg", 2, 9)
    file("Android/data/app/a.jpg", 1, 9)
    file(".thumbs/a.jpg", 1, 9)
    file("OnlyHidden/.nomedia", 3, 9)
    Files.createDirectories(disk.resolve("Nothing/here"))
    val r = scan()
    assertEquals(0, r.unreadable)
    val extra = r.items.single { it.suggested }
    assertEquals(internal.resolve(awkward), extra.path)
    val empty = r.items.single { it.category == Category.EMPTY_FOLDER }
    assertEquals(internal.resolve("Nothing"), empty.path)

    val report = StorIQTrash.move(listOf(extra, empty), r.items)
    assertTrue(report.failed.toString(), report.failed.isEmpty())
    assertFalse(Files.exists(copy)); assertFalse(Files.exists(disk.resolve("Nothing")))
    assertTrue(Files.exists(disk.resolve("StorIQ Trash/.nomedia")))
    assertEquals(listOf(internal.resolve(StorIQTrash.FOLDER)), scan().trashFolders)

    val batch = StorIQTrash.batches(listOf(internal.resolve(StorIQTrash.FOLDER))).single()
    assertEquals(1, batch.files)
    assertTrue(StorIQTrash.restore(batch).failed.isEmpty())
    assertEquals(200_000, Files.size(copy))
    assertTrue(Files.isDirectory(disk.resolve("Nothing/here")))
    assertFalse(Files.exists(disk.resolve("StorIQ Trash")))
  }

  @Test fun keepsLastCopyAndChangedFilesAndNeverOverwrites() {
    val a = file("a.jpg", 1, 9); val b = file("b.jpg", 1, 5)
    val r = scan()
    assertEquals(2, StorIQTrash.move(r.items, r.items).failed.size)
    val extra = r.items.single { it.suggested }
    file("b.jpg", 7, 0)
    assertEquals(1, StorIQTrash.move(listOf(extra), r.items).failed.size)
    file("b.jpg", 1, 5); Files.delete(a) // the kept copy vanished
    assertEquals("No other copy left to keep", StorIQTrash.move(listOf(extra), r.items).failed.single().second)
    file("a.jpg", 1, 9)
    assertEquals(1, StorIQTrash.move(listOf(extra), r.items).done.size)

    file("b.jpg", 8, 0, size = 10)
    val batch = StorIQTrash.batches(listOf(internal.resolve(StorIQTrash.FOLDER))).single()
    assertEquals(1, StorIQTrash.restore(batch).failed.size)
    assertEquals(10, Files.size(b))
    assertEquals(1, StorIQTrash.deleteForever(batch).done.size)
    assertFalse(Files.exists(disk.resolve("StorIQ Trash")))
  }

  @Test fun phoneCopyOnTheComputerIsABackup() {
    val onPhone = file("DCIM/a.jpg", 1, 9)
    val computer = Files.createTempDirectory("storiq").toRealPath()
    Files.copy(onPhone, computer.resolve("a.jpg"))
    val found = scan(internal, computer).items
    assertEquals(2, found.size)
    assertTrue(found.none { it.suggested })
    computer.toFile().deleteRecursively()
  }

  companion object {
    private val home: Path = Files.createTempDirectory("storiq-phone")
    init {
      // Set before Phones first looks for adb.
      val adb = home.resolve("adb")
      Files.copy(PhonesTest::class.java.getResourceAsStream("/fake-adb.sh")!!, adb)
      adb.toFile().setExecutable(true)
      System.setProperty("storiq.adb", adb.toString())
      Runtime.getRuntime().addShutdownHook(Thread { home.toFile().deleteRecursively() })
    }
  }
}
