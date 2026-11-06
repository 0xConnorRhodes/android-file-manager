package com.connor.filemanager

import com.connor.filemanager.fs.FsEntry
import com.connor.filemanager.fs.SortField
import com.connor.filemanager.fs.SortOptions
import com.connor.filemanager.fs.sortedForDisplay
import org.junit.Assert.assertEquals
import org.junit.Test

class SortTest {

    private fun dir(name: String) = FsEntry(name, "/$name", dir = true, size = 0, mtimeMs = 0)
    private fun file(name: String, size: Long = 0, mtime: Long = 0, ctime: Long = 0) =
        FsEntry(name, "/$name", dir = false, size = size, mtimeMs = mtime, ctimeMs = ctime)

    @Test
    fun `default is folders first then name ascending`() {
        val sorted = listOf(file("zeta.txt"), dir("beta"), file("alpha.txt"), dir("Alpha2"))
            .sortedForDisplay()
        assertEquals(listOf("Alpha2", "beta", "alpha.txt", "zeta.txt"), sorted.map { it.name })
    }

    @Test
    fun `created descending is newest first with fallback to mtime`() {
        val sorted = listOf(
            file("old.txt", mtime = 100, ctime = 100),
            file("new.txt", mtime = 999, ctime = 999),
            file("mid.txt", mtime = 500, ctime = 0), // ctime unknown -> falls back to mtime
        ).sortedForDisplay(SortOptions(SortField.CREATED, descending = true))
        assertEquals(listOf("new.txt", "mid.txt", "old.txt"), sorted.map { it.name })
    }

    @Test
    fun `folders first also applies to non-name sorts`() {
        val sorted = listOf(
            file("fresh.txt", ctime = 10_000),
            dir("ancient").copy(ctimeMs = 1),
        ).sortedForDisplay(SortOptions(SortField.CREATED, descending = true))
        assertEquals(listOf("ancient", "fresh.txt"), sorted.map { it.name })
    }

    @Test
    fun `folders first off mixes dirs into field order`() {
        val sorted = listOf(
            file("fresh.txt", ctime = 10_000),
            dir("ancient").copy(ctimeMs = 1),
        ).sortedForDisplay(SortOptions(SortField.CREATED, descending = true, foldersFirst = false))
        assertEquals(listOf("fresh.txt", "ancient"), sorted.map { it.name })
    }

    @Test
    fun `size descending is largest first`() {
        val sorted = listOf(file("a", size = 1), file("b", size = 999), file("c", size = 50))
            .sortedForDisplay(SortOptions(SortField.SIZE, descending = true))
        assertEquals(listOf("b", "c", "a"), sorted.map { it.name })
    }

    @Test
    fun `name descending reverses names but keeps folders first`() {
        val sorted = listOf(file("alpha.txt"), file("zeta.txt"), dir("mid"))
            .sortedForDisplay(SortOptions(SortField.NAME, descending = true))
        assertEquals(listOf("mid", "zeta.txt", "alpha.txt"), sorted.map { it.name })
    }
}
