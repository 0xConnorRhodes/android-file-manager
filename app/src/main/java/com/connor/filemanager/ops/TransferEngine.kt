package com.connor.filemanager.ops

import com.connor.filemanager.fs.Fs
import com.connor.filemanager.fs.FsEntry
import com.connor.filemanager.fs.Location
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/** Background file operations (copy/move/delete), run sequentially, reported as
 *  state the UI renders. All mutations of [_ops] happen on the main thread via
 *  [launch]-free synchronized blocks, reads are StateFlow snapshots. */
class TransferEngine(private val scope: CoroutineScope) {

    enum class Kind { COPY, MOVE, DELETE }

    data class OpState(
        val id: Long,
        val kind: Kind,
        val label: String,
        val running: Boolean,
        val phase: String,
        val itemsDone: Int,
        val itemsTotal: Int,
        val error: String? = null,
    ) {
        val success: Boolean get() = !running && error == null
    }

    /** Copy-on-write update so StateFlow emits and readers never see torn state. */
    private fun updateOp(id: Long, transform: (OpState) -> OpState) {
        synchronized(lock) {
            _ops.value = _ops.value.map { if (it.id == id) transform(it) else it }
        }
    }

    private val idGen = AtomicLong(1)
    private val lock = Any()
    private val _ops = MutableStateFlow<List<OpState>>(emptyList())
    val ops: StateFlow<List<OpState>> = _ops

    private val jobs = mutableMapOf<Long, Job>()

    /** Copy (or move) [entries] from [sourceFs] into [destDir] on [destFs].
     *  Same-filesystem moves use a single rename; anything else is a recursive
     *  stream copy followed by delete. Name collisions get a " (N)" suffix. */
    fun transfer(
        sourceFs: Fs,
        destFs: Fs,
        entries: List<FsEntry>,
        destDir: String,
        move: Boolean,
        onDone: (String?) -> Unit = {},
    ): Long = runOp(if (move) Kind.MOVE else Kind.COPY, labelFor(move, entries.size)) { op ->
        val total = run {
            var n = 0
            for (e in entries) n += countItems(sourceFs, e)
            n
        }
        updateOp(op.id) { it.copy(itemsTotal = total) }
        for (entry in entries) {
            val name = uniqueName(destFs, destDir, entry.name)
            val targetPath = Location.joinPath(destDir, name)
            if (move && sourceFs === destFs) {
                updateOp(op.id) { it.copy(phase = "Moving ${entry.name}") }
                sourceFs.renameTo(entry, targetPath)
                val movedCount = countItems(sourceFs, entry.copy(path = targetPath, name = name))
                updateOp(op.id) { it.copy(itemsDone = it.itemsDone + movedCount) }
            } else {
                updateOp(op.id) { it.copy(phase = "Copying ${entry.name}") }
                copyTree(sourceFs, destFs, entry, targetPath, op)
                if (move) {
                    updateOp(op.id) { it.copy(phase = "Removing ${entry.name}") }
                    sourceFs.delete(entry)
                }
            }
        }
    }.also { observeCompletion(it, onDone) }

    fun delete(fs: Fs, entries: List<FsEntry>, onDone: (String?) -> Unit = {}): Long =
        runOp(Kind.DELETE, "Delete ${entries.size} item(s)") { op ->
            updateOp(op.id) { it.copy(itemsTotal = entries.size) }
            for (entry in entries) {
                updateOp(op.id) { it.copy(phase = "Deleting ${entry.name}") }
                fs.delete(entry)
                updateOp(op.id) { it.copy(itemsDone = it.itemsDone + 1) }
            }
        }.also { observeCompletion(it, onDone) }

    fun cancel(id: Long) {
        synchronized(lock) { jobs[id] }?.cancel()
    }

    fun dismiss(id: Long) {
        synchronized(lock) {
            _ops.value = _ops.value.filterNot { it.id == id }
        }
    }

    private fun labelFor(move: Boolean, n: Int) =
        "${if (move) "Move" else "Copy"} $n item(s)"

    private fun runOp(kind: Kind, label: String, body: suspend (OpState) -> Unit): Long {
        val id = idGen.getAndIncrement()
        val op = OpState(
            id = id, kind = kind, label = label, running = true,
            phase = "Starting", itemsDone = 0, itemsTotal = 0,
        )
        synchronized(lock) { _ops.value = _ops.value.filter { it.running } + op }
        val job = scope.launch(Dispatchers.IO) {
            val error: String? = try {
                body(op)
                null
            } catch (e: kotlinx.coroutines.CancellationException) {
                "Cancelled"
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            }
            synchronized(lock) {
                _ops.value = _ops.value.map {
                    if (it.id == id) it.copy(
                        running = false,
                        error = error,
                        phase = if (error == null) "Done" else "Failed",
                    ) else it
                }
            }
        }
        synchronized(lock) { jobs[id] = job }
        return id
    }

    private fun observeCompletion(id: Long, onDone: (String?) -> Unit) {
        scope.launch {
            synchronized(lock) { jobs[id] }?.join()
            val op = _ops.value.find { it.id == id }
            onDone(op?.error)
        }
    }

    private suspend fun countItems(fs: Fs, entry: FsEntry): Int =
        if (!entry.dir) 1
        else 1 + fs.list(entry.path).sumOf { countItems(fs, it) }

    private suspend fun copyTree(srcFs: Fs, dstFs: Fs, entry: FsEntry, destPath: String, op: OpState) {
        if (!entry.dir) {
            copyFile(srcFs, dstFs, entry, destPath)
            updateOp(op.id) { it.copy(itemsDone = it.itemsDone + 1) }
            return
        }
        dstFs.mkdir(Location.parentOf(destPath), Location.nameOf(destPath))
        for (child in srcFs.list(entry.path)) {
            copyTree(srcFs, dstFs, child, Location.joinPath(destPath, child.name), op)
        }
    }

    private suspend fun copyFile(srcFs: Fs, dstFs: Fs, entry: FsEntry, destPath: String) {
        val src = srcFs.openRead(entry)
        val dst = dstFs.openWrite(Location.parentOf(destPath), Location.nameOf(destPath))
        src.use { input ->
            dst.use { output ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                }
            }
        }
    }

    /** Returns entry.name if free, otherwise "name (1).ext" style. */
    private suspend fun uniqueName(fs: Fs, dir: String, name: String): String {
        if (!fs.exists(dir, name)) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = "$stem ($i)$ext"
            if (!fs.exists(dir, candidate)) return candidate
            i++
        }
    }
}
