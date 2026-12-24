package com.storiq.desktop

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppStateTest {
  @get:Rule val tmp = TemporaryFolder()

  @Test fun chooseScanSelectAndMove() = runBlocking {
    val root: Path = tmp.root.toPath().toRealPath()
    repeat(3) { Files.write(root.resolve("photo$it.jpg"), ByteArray(3000) { b -> b.toByte() }) }
    suspend fun settle() { while (coroutineContext.job.children.any()) coroutineContext.job.children.toList().joinAll() }

    val state = AppState(this, listOf(root, root))
    assertEquals(listOf(root), state.folders)
    state.scan(); settle()
    val items = state.result!!.items
    assertEquals(3, items.size)

    items.forEach(state::toggle) // the third tick is refused
    assertEquals(items.take(2).map { it.path }.toSet(), state.selected)
    state.toggle(items[0])
    assertEquals(setOf(items[1].path), state.selected)
    state.selectSuggested()
    assertEquals(items.drop(1).map { it.path }.toSet(), state.selected)

    state.moveSelected(); settle()
    assertTrue(state.failures.isEmpty())
    assertTrue(state.result!!.items.isEmpty())
    assertTrue(Files.exists(items[0].path))
    assertEquals(2, state.batches.single().files)

    state.removeFolder(root); settle()
    assertTrue(state.folders.isEmpty())
  }
}
