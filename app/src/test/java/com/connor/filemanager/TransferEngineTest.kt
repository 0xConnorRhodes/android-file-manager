package com.connor.filemanager

import com.connor.filemanager.fs.FsEntry
import com.connor.filemanager.ops.TransferEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferEngineTest {

    private fun engine() = TransferEngine(CoroutineScope(Dispatchers.IO))

    private suspend fun awaitOp(engine: TransferEngine, id: Long): TransferEngine.OpState {
        var last: TransferEngine.OpState? = null
        withTimeout(15_000) {
            while (true) {
                last = engine.ops.value.find { it.id == id }
                if (last != null && !last!!.running) return@withTimeout last
                Thread.sleep(20)
            }
        }
        return last!!
    }

    private fun entry(fs: MemFs, path: String): FsEntry {
        val (dir, content) = fs.nodes.getValue(path)
        return FsEntry(
            name = path.substringAfterLast('/'),
            path = path,
            dir = dir,
            size = content?.length?.toLong() ?: 0,
            mtimeMs = 0,
        )
    }

    @Test
    fun copyFileAcrossFilesystems() = runBlocking {
        val src = MemFs("src").apply { addFile("/a.txt", "hello") }
        val dst = MemFs("dst")
        val engine = engine()
        val id = engine.transfer(src, dst, listOf(entry(src, "/a.txt")), "/docs", move = false)
        val op = awaitOp(engine, id)
        assertNull(op.error)
        assertEquals("/docs/a.txt", dst.nodes.keys.single())
        assertEquals("hello", dst.nodes["/docs/a.txt"]?.second)
    }

    @Test
    fun copyDirectoryTreeAcrossFilesystems() = runBlocking {
        val src = MemFs("src").apply {
            addDir("/top")
            addFile("/top/b.txt", "B")
            addDir("/top/sub")
            addFile("/top/sub/c.txt", "CCC")
        }
        val dst = MemFs("dst")
        val engine = engine()
        val id = engine.transfer(src, dst, listOf(entry(src, "/top")), "/backup", move = false)
        val op = awaitOp(engine, id)
        assertNull(op.error)
        assertEquals("B", dst.nodes["/backup/top/b.txt"]?.second)
        assertEquals("CCC", dst.nodes["/backup/top/sub/c.txt"]?.second)
        // source intact
        assertTrue("/top/sub/c.txt" in src.nodes)
    }

    @Test
    fun moveWithinSameFilesystemRenames() = runBlocking {
        val fs = MemFs("one").apply {
            addDir("/from")
            addFile("/from/x.txt", "X")
            addDir("/to")
        }
        val engine = engine()
        val id = engine.transfer(fs, fs, listOf(entry(fs, "/from/x.txt")), "/to", move = true)
        val op = awaitOp(engine, id)
        assertNull(op.error)
        assertEquals("X", fs.nodes["/to/x.txt"]?.second)
        assertFalse("/from/x.txt" in fs.nodes)
    }

    @Test
    fun crossFilesystemMoveCopiesThenDeletes() = runBlocking {
        val src = MemFs("src").apply { addFile("/y.txt", "YYYY") }
        val dst = MemFs("dst")
        val engine = engine()
        val id = engine.transfer(src, dst, listOf(entry(src, "/y.txt")), "/", move = true)
        val op = awaitOp(engine, id)
        assertNull(op.error)
        assertEquals("YYYY", dst.nodes["/y.txt"]?.second)
        assertFalse("/y.txt" in src.nodes)
    }

    @Test
    fun nameConflictGetsNumberedSuffix() = runBlocking {
        val src = MemFs("src").apply { addFile("/z.txt", "new") }
        val dst = MemFs("dst").apply { addFile("/z.txt", "old") }
        val engine = engine()
        val id = engine.transfer(src, dst, listOf(entry(src, "/z.txt")), "/", move = false)
        val op = awaitOp(engine, id)
        assertNull(op.error)
        assertEquals("old", dst.nodes["/z.txt"]?.second)
        assertEquals("new", dst.nodes["/z (1).txt"]?.second)
    }

    @Test
    fun deleteRemovesRecursively() = runBlocking {
        val fs = MemFs("fs").apply {
            addDir("/d")
            addFile("/d/1.txt", "1")
            addDir("/d/sub")
            addFile("/d/sub/2.txt", "2")
        }
        val engine = engine()
        val id = engine.delete(fs, listOf(entry(fs, "/d")))
        val op = awaitOp(engine, id)
        assertNull(op.error)
        assertTrue(fs.nodes.isEmpty())
    }
}

