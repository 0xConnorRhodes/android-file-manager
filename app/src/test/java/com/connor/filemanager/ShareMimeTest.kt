package com.connor.filemanager

import com.connor.filemanager.fs.FsEntry
import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure-JVM checks for the share selection/mime logic (no android classes). */
class ShareMimeTest {
    private fun entry(name: String, dir: Boolean) =
        FsEntry(name = name, path = "/Download/$name", dir = dir, size = 1, mtimeMs = 0)

    @Test
    fun commonMimeAllSame() {
        assertEquals("text/plain", commonMime(listOf("text/plain", "text/plain")))
    }

    @Test
    fun commonMimeSameCategoryWildcard() {
        assertEquals("image/*", commonMime(listOf("image/jpeg", "image/png", "image/webp")))
    }

    @Test
    fun commonMimeMixedCategoriesIsAny() {
        assertEquals("*/*", commonMime(listOf("image/jpeg", "text/plain")))
    }

    @Test
    fun commonMimeEmptyFallsBackToBinary() {
        assertEquals("application/octet-stream", commonMime(emptyList()))
    }

    @Test
    fun shareableDropsDirectoriesOnLocal() {
        val selected = listOf(entry("a.txt", dir = false), entry("sub", dir = true))
        assertEquals(listOf("/Download/a.txt"), shareableEntries("local", selected).map { it.path })
    }

    @Test
    fun shareableEmptyForRemoteConnection() {
        val selected = listOf(entry("a.txt", dir = false))
        assertEquals(emptyList<FsEntry>(), shareableEntries("some-sftp", selected))
    }

    @Test
    fun shareableAllDirsMeansNothingShareable() {
        assertEquals(emptyList<FsEntry>(), shareableEntries("local", listOf(entry("sub", dir = true))))
    }
}
