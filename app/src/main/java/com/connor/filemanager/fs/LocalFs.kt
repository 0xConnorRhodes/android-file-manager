package com.connor.filemanager.fs

import android.os.Environment
import android.os.StatFs
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/** The device's shared internal storage (/storage/emulated/0).
 *  Requires MANAGE_EXTERNAL_STORAGE to be granted. */
class LocalFs : Fs {
    override val displayName: String = "Internal Memory"

    private fun file(path: String): File = absFile(path)

    override suspend fun list(path: String): List<FsEntry> {
        val dir = file(path)
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles()?.map { f ->
            val ctime = runCatching {
                java.nio.file.Files.readAttributes(
                    f.toPath(),
                    java.nio.file.attribute.BasicFileAttributes::class.java,
                ).creationTime().toMillis()
            }.getOrDefault(0L)
            FsEntry(
                name = f.name,
                path = if (path == "/") "/${f.name}" else "${path.trimEnd('/')}/${f.name}",
                dir = f.isDirectory,
                size = f.length(),
                mtimeMs = f.lastModified(),
                childCount = if (f.isDirectory) f.listFiles()?.size else null,
                ctimeMs = ctime,
            )
        }.orEmpty().sortedForDisplay()
    }

    override suspend fun mkdir(parent: String, name: String) {
        val ok = File(file(parent), name).mkdirs()
        if (!ok) throw java.io.IOException("Could not create folder $name")
    }

    override suspend fun createFile(parent: String, name: String) {
        val f = File(file(parent), name)
        if (!f.createNewFile() && !f.exists()) {
            throw java.io.IOException("Could not create file $name")
        }
    }

    override suspend fun delete(entry: FsEntry) {
        val f = file(entry.path)
        if (!f.deleteRecursively()) throw java.io.IOException("Could not delete ${entry.name}")
    }

    override suspend fun rename(entry: FsEntry, newName: String) {
        val f = file(entry.path)
        val to = File(f.parentFile, newName)
        if (!f.renameTo(to)) throw java.io.IOException("Could not rename ${entry.name}")
    }

    override suspend fun renameTo(entry: FsEntry, destPath: String) {
        val f = file(entry.path)
        val to = file(destPath)
        if (!f.renameTo(to)) throw java.io.IOException("Could not move ${entry.name}")
    }

    override suspend fun openRead(entry: FsEntry): InputStream = FileInputStream(file(entry.path))

    override suspend fun openWrite(dir: String, name: String): OutputStream =
        FileOutputStream(File(file(dir), name))

    override suspend fun exists(path: String, name: String): Boolean =
        File(file(path), name).exists()

    override suspend fun freeSpace(): Long? = try {
        StatFs(Environment.getExternalStorageDirectory().path).availableBytes
    } catch (_: Exception) {
        null
    }

    override suspend fun totalSpace(): Long? = try {
        StatFs(Environment.getExternalStorageDirectory().path).totalBytes
    } catch (_: Exception) {
        null
    }

    companion object {
        /** Absolute on-disk file for a listing path (the storage root itself
         *  for "/"). Single source of truth for entries → java.io.File so
         *  FileProvider consumers (share, apk install) agree with LocalFs. */
        fun absFile(path: String): File {
            val base = Environment.getExternalStorageDirectory()
            return if (path == "/") base else File(base, path.trimStart('/'))
        }

        fun available(): Boolean = Environment.getExternalStorageDirectory().let {
            it != null && it.exists() && it.canRead()
        }
    }
}
