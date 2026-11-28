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
    fun parentOfWalksAboveHomeAndStopsAtRealRoot() {
        // Above-home navigation: each step up from a deep absolute path,
        // terminating at "/" (parent of "/" is "/", Up stops there).
        assertEquals("/home", Location.parentOf("/home/demo"))
        assertEquals("/", Location.parentOf("/home"))
        assertEquals("/", Location.parentOf("/etc"))
        assertEquals("/etc", Location.parentOf("/etc/hosts"))
        var p = "/home/demo/projects"
        val chain = mutableListOf(p)
        while (true) {
            val parent = Location.parentOf(p)
            if (parent == p) break
            p = parent
            chain.add(p)
        }
        assertEquals(listOf("/home/demo/projects", "/home/demo", "/home", "/"), chain)
    }

    @Test
    fun joinPathUnderAbsoluteRoots() {
        assertEquals("/home/demo/builds", Location.joinPath("/home/demo", "builds"))
        assertEquals("/etc", Location.joinPath("/", "etc"))
        assertEquals("/srv/x", Location.joinPath("/srv", "x"))
    }

    @Test
    fun nameOfExtractsLastSegment() {
        assertEquals("b", Location.nameOf("/a/b"))
        assertEquals("b", Location.nameOf("a/b"))
        assertEquals("", Location.nameOf(""))
    }

    @Test
    fun copyTextForBreadcrumbLongPressIsTheInternalPath() {
        // Local pane deep in a folder: exactly the internal path, no decoration.
        assertEquals("/Music/music_archive", Location.copyTextFor(Location(Location.LOCAL_ID, "/Music/music_archive")))
        // SFTP pane (the STORE > MEDIA > MUSIC > MUSIC_ARCHIVE case): the
        // absolute server path for that location.
        assertEquals("/media/music/music_archive", Location.copyTextFor(Location("store", "/media/music/music_archive")))
        // Roots copy their own internal path too.
        assertEquals("/", Location.copyTextFor(Location(Location.LOCAL_ID, "/")))
        assertEquals("/media", Location.copyTextFor(Location("store", "/media")))
    }

    @Test
    fun childBuildsLocation() {
        assertEquals(Location("local", "/a/b"), Location("local", "/a").child("b"))
        assertEquals(Location("s1", "a/b"), Location("s1", "a").child("b"))
    }
}
