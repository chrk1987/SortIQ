package com.storiq.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ScannerTest {
  @get:Rule val tmp = TemporaryFolder()
  private val root: Path get() = tmp.root.toPath().toRealPath()
  private val now = System.currentTimeMillis()

  private fun file(path: String, content: ByteArray, ageDays: Long = 0): Path {
    val p = root.resolve(path)
    Files.createDirectories(p.parent)
    Files.write(p, content)
    Files.setLastModifiedTime(p, FileTime.fromMillis(now - ageDays * 86_400_000L))
    return p
  }
  private fun bytes(seed: Int, size: Int = 5000) = ByteArray(size).also { java.util.Random(seed.toLong()).nextBytes(it) }
  private fun scan(vararg roots: Path = arrayOf(root)) = runBlocking { Scanner(now).scan(roots.toList()) {} }
  private fun ScanResult.of(c: Category) = items.filter { it.category == c }

  @Test fun findsCopiesAndSuggestsOnlyTheExtraOnes() {
    val original = file("Pictures/beach.jpg", bytes(1), ageDays = 10)
    val copy = file("Downloads/beach (1).jpg", bytes(1), ageDays = 20)
    file("Pictures/other.jpg", bytes(2))
    val found = scan().of(Category.DUPLICATE)
    assertEquals(setOf(original, copy), found.map { it.path }.toSet())
    assertEquals(listOf(copy), found.filter { it.suggested }.map { it.path })
  }

  @Test fun copyOnAnotherDriveIsNotSuggested() {
    file("pc/a.jpg", bytes(1), ageDays = 9)
    val backup = file("disk/a.jpg", bytes(1), ageDays = 8)
    val extra = file("disk/again/a.jpg", bytes(1), ageDays = 7)
    val scanner = Scanner(now) { if (it.startsWith(root.resolve("disk"))) "disk" else "pc" }
    val found = runBlocking { scanner.scan(listOf(root)) {} }.items
    assertEquals(listOf(extra), found.filter { it.suggested }.map { it.path })
    assertEquals("Copy on another drive (backup?)", found.single { it.path == backup }.reason)
  }

  @Test fun differenceInTheMiddleOfALargeFileIsNotADuplicate() {
    val a = bytes(3, 1_000_000)
    file("a.mp4", a)
    file("b.mp4", a.copyOf().also { it[500_000] = (it[500_000] + 1).toByte() })
    assertTrue(scan().items.isEmpty())
  }

  @Test fun nestedChoicesAndLinksAreNotDuplicates() {
    val f = file("sub/one.jpg", bytes(4))
    Files.createLink(root.resolve("hard.jpg"), f)
    Files.createSymbolicLink(root.resolve("soft.jpg"), f)
    Files.createSymbolicLink(root.resolve("loop"), root)
    assertTrue(scan(root, root.resolve("sub")).items.isEmpty())
  }

  @Test fun skipsHiddenAndProgramFolders() {
    file("a.jpg", bytes(5))
    file(".cache/a.jpg", bytes(5))
    file("node_modules/a.jpg", bytes(5))
    file("StorIQ Trash/x/a.jpg", bytes(5))
    val r = scan()
    assertTrue(r.items.isEmpty())
    assertEquals(listOf(root.resolve("StorIQ Trash")), r.trashFolders)
  }

  @Test fun neverSuggestsProgramFilesOrProjectFiles() {
    file("app1/lib.dll", bytes(6)); file("app2/lib.dll", bytes(6))
    Files.createDirectories(root.resolve("code/.git"))
    file("code/a/logo.png", bytes(7)); file("code/b/logo.png", bytes(7))
    val found = scan().of(Category.DUPLICATE)
    assertEquals(4, found.size)
    assertTrue(found.none { it.suggested })
  }

  @Test fun unwantedFiles() {
    file("Downloads/movie.mkv.crdownload", bytes(8), ageDays = 3)
    file("Downloads/now.crdownload", bytes(9))
    file("Downloads/tool.deb", bytes(10), ageDays = 60)
    file("Downloads/portable.exe", bytes(11), ageDays = 60)
    file("tools/portable2.exe", bytes(12), ageDays = 60)
    file("empty.txt", ByteArray(0))
    Files.createDirectories(root.resolve("nothing/inside/here"))
    Files.createDirectories(root.resolve("Music"))
    val r = scan()
    assertEquals(listOf("movie.mkv.crdownload"), r.of(Category.TEMPORARY).map { it.path.fileName.toString() })
    assertEquals(mapOf("tool.deb" to true, "portable.exe" to false), r.of(Category.INSTALLER).associate { it.path.fileName.toString() to it.suggested })
    assertEquals(1, r.of(Category.EMPTY_FILE).size)
    assertEquals(listOf(root.resolve("nothing")), r.of(Category.EMPTY_FOLDER).map { it.path })
  }

  @Test fun moveAndPutBack() {
    val a = file("x/a.jpg", bytes(13), ageDays = 5)
    val b = file("y/z/a.jpg", bytes(13), ageDays = 1)
    val empty = Files.createDirectories(root.resolve("empty/deep"))
    val r = scan()
    val report = StorIQTrash.move(r.items.filter { it.suggested || it.category == Category.EMPTY_FOLDER }, r.items)
    assertTrue(report.failed.toString(), report.failed.isEmpty())
    assertTrue(Files.exists(a)); assertFalse(Files.exists(b)); assertFalse(Files.exists(empty))

    val batch = StorIQTrash.batches(listOf(root.resolve(StorIQTrash.FOLDER))).single()
    assertEquals(1, batch.files)
    assertTrue(StorIQTrash.restore(batch).failed.isEmpty())
    assertArrayEquals(bytes(13), Files.readAllBytes(b))
    assertTrue(Files.isDirectory(empty))
    assertFalse(Files.exists(root.resolve(StorIQTrash.FOLDER)))
  }

  @Test fun neverRemovesTheLastCopy() {
    val a = file("a.jpg", bytes(14)); val b = file("b.jpg", bytes(14))
    val r = scan()
    assertEquals(2, StorIQTrash.move(r.items, r.items).failed.size) // both chosen
    val extra = r.items.first { it.suggested }
    Files.delete(r.items.first { !it.suggested }.path) // the kept copy vanished after the scan
    assertEquals(1, StorIQTrash.move(listOf(extra), r.items).failed.size)
    assertTrue(Files.exists(a) || Files.exists(b))
  }

  @Test fun changedFilesStayAndRestoreNeverOverwrites() {
    file("a.jpg", bytes(15), ageDays = 3); val b = file("b.jpg", bytes(15), ageDays = 2)
    var r = scan()
    Files.write(b, bytes(16, 6000))
    assertEquals("Changed since the scan", StorIQTrash.move(r.items.filter { it.suggested }, r.items).failed.single().second)

    file("b.jpg", bytes(15), ageDays = 2)
    r = scan()
    assertEquals(setOf(b), StorIQTrash.move(r.items.filter { it.suggested }, r.items).done)
    Files.write(b, bytes(17))
    val batch = StorIQTrash.batches(listOf(root.resolve(StorIQTrash.FOLDER))).single()
    assertEquals(1, StorIQTrash.restore(batch).failed.size)
    assertArrayEquals(bytes(17), Files.readAllBytes(b))
    assertEquals(1, StorIQTrash.deleteForever(batch).done.size)
    assertFalse(Files.exists(root.resolve(StorIQTrash.FOLDER)))
  }

  @Test fun refusesSystemFolders() {
    if (System.getProperty("os.name").startsWith("Windows")) return
    assertNotNull(Scanner.refusal(Path.of("/")))
    assertNotNull(Scanner.refusal(Path.of("/usr")))
    assertNull(Scanner.refusal(root))
  }

  @Test fun readsMountedDisks() = assertEquals(
    listOf("/media/me/My Disk", "/run/media/me/USB"),
    Drives.mountPoints(listOf("/dev/sda1 / ext4 rw 0 0", "/dev/sdb1 /media/me/My\\040Disk ntfs rw 0 0", "/dev/sdc1 /run/media/me/USB vfat rw 0 0")),
  )
}
