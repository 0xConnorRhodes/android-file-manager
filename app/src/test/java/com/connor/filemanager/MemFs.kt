package com.connor.filemanager

import com.connor.filemanager.fs.Fs
import com.connor.filemanager.fs.FsEntry
import com.connor.filemanager.fs.Location
import com.connor.filemanager.fs.sortedForDisplay
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/** In-memory Fs for JVM tests. Paths are plain ("/a/b" or "a/b"). */
class MemFs(override val displayName: String) : Fs {

    // path -> (dir, content)
    val nodes = LinkedHashMap<String, Pair<Boolean, String?>>()

    fun addDir(path: String) { nodes[path] = true to null }
    fun addFile(path: String, content: String) { nodes[path] = false to content }

    private fun joined(parent: String, name: String): String = when {
        parent.isEmpty() -> name
        parent == "/" -> "/$name"
        else -> "${parent.trimEnd('/')}/$name"
    }

    override suspend fun list(path: String): List<FsEntry> {
        val prefix = if (path.isEmpty()) "" else "$path/"
        return nodes.keys.filter { it.startsWith(prefix) && it != path }
            .mapNotNull { key ->
                val rest = key.removePrefix(prefix)
                if (rest.isEmpty() || rest.contains('/')) return@mapNotNull null
                val (dir, content) = nodes[key]!!
                FsEntry(rest, key, dir, content?.length?.toLong() ?: 0L, 0L)
            }
            .sortedForDisplay()
    }

    override suspend fun mkdir(parent: String, name: String) {
        nodes[joined(parent, name)] = true to null
    }

    override suspend fun createFile(parent: String, name: String) {
        nodes[joined(parent, name)] = false to ""
    }

    override suspend fun delete(entry: FsEntry) {
        val root = entry.path.trimEnd('/')
        val prefix = "$root/"
        nodes.keys.filter { it == root || it.startsWith(prefix) }.forEach { nodes.remove(it) }
    }

    override suspend fun rename(entry: FsEntry, newName: String) {
        val parent = Location.parentOf(entry.path)
        renameTo(entry, joined(parent, newName))
    }

    override suspend fun renameTo(entry: FsEntry, destPath: String) {
        val prefix = "$entry.path/"
        val moved = mutableMapOf<String, Pair<Boolean, String?>>()
        nodes.entries.removeIf { (k, v) ->
            when {
                k == entry.path -> { moved[destPath] = v; true }
                k.startsWith(prefix) -> { moved[destPath + "/" + k.removePrefix(prefix)] = v; true }
                else -> false
            }
        }
        nodes.putAll(moved)
    }

    override suspend fun openRead(entry: FsEntry): InputStream =
        ByteArrayInputStream(nodes.getValue(entry.path).second?.toByteArray() ?: ByteArray(0))

    override suspend fun openWrite(dir: String, name: String): OutputStream =
        object : ByteArrayOutputStream() {
            override fun close() {
                nodes[joined(dir, name)] = false to toString("UTF-8")
            }
        }

    override suspend fun exists(path: String, name: String): Boolean = nodes.containsKey(joined(path, name))

    override suspend fun freeSpace(): Long? = null
    override suspend fun totalSpace(): Long? = null
}
