package com.connor.filemanager

import com.connor.filemanager.fs.Location
import org.junit.Assert.assertEquals
import org.junit.Test

class LocationTest {
    @Test
    fun joinPathHandlesEmptyBase() {
        assertEquals("docs", Location.joinPath("", "docs"))
        assertEquals("/docs", Location.joinPath("/", "docs"))
        assertEquals("/a/b", Location.joinPath("/a", "b"))
        assertEquals("a/b", Location.joinPath("a", "b"))
    }

    @Test
    fun parentOfWalksUp() {
        assertEquals("/", Location.parentOf("/a"))
        assertEquals("/a", Location.parentOf("/a/b"))
        assertEquals("", Location.parentOf("a"))
        assertEquals("a", Location.parentOf("a/b"))
        assertEquals("", Location.parentOf(""))
        assertEquals("/", Location.parentOf("/"))
    }

    @Test
    fun nameOfExtractsLastSegment() {
        assertEquals("b", Location.nameOf("/a/b"))
        assertEquals("b", Location.nameOf("a/b"))
        assertEquals("", Location.nameOf(""))
    }

    @Test
    fun childBuildsLocation() {
        assertEquals(Location("local", "/a/b"), Location("local", "/a").child("b"))
        assertEquals(Location("s1", "a/b"), Location("s1", "a").child("b"))
    }
}
