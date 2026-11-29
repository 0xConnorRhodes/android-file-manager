package com.connor.filemanager

import com.connor.filemanager.fs.Breadcrumb
import com.connor.filemanager.fs.Location
import com.connor.filemanager.fs.breadcrumbsFor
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
    fun breadcrumbCrumbsTargetEveryAncestorLocal() {
        // Deep local path: root crumb -> storage root, each segment crumb
        // -> that ancestor, last crumb -> the current folder itself.
        assertEquals(
            listOf(
                Breadcrumb("Internal Memory", "/"),
                Breadcrumb("E2EJump", "/E2EJump"),
                Breadcrumb("Level1", "/E2EJump/Level1"),
                Breadcrumb("Level2", "/E2EJump/Level1/Level2"),
            ),
            breadcrumbsFor(Location(Location.LOCAL_ID, "/E2EJump/Level1/Level2"), "Internal Memory", "/"),
        )
    }

    @Test
    fun breadcrumbCrumbsTargetEveryAncestorSftp() {
        // Regression case: NAS > MEDIA > PROCESSED_MEDIA.
        // Tapping MEDIA jumps to /media; tapping NAS jumps to the
        // NAS location's root (its canonical home, "/" here).
        assertEquals(
            listOf(
                Breadcrumb("NAS", "/"),
                Breadcrumb("media", "/media"),
                Breadcrumb("processed_media", "/media/processed_media"),
            ),
            breadcrumbsFor(Location("NAS", "/media/processed_media"), "NAS", "/"),
        )
        // SFTP home below the server root: the first crumb targets the
        // home, and segment crumbs still target absolute ancestors,
        // including ancestors above the home.
        assertEquals(
            listOf(
                Breadcrumb("STORE", "/media"),
                Breadcrumb("media", "/media"),
                Breadcrumb("music", "/media/music"),
                Breadcrumb("music_archive", "/media/music/music_archive"),
            ),
            breadcrumbsFor(Location("store", "/media/music/music_archive"), "STORE", "/media"),
        )
    }

    @Test
    fun breadcrumbCrumbsAtRootsAndLegacyPaths() {
        // Local root: only the location crumb, targeting the root itself.
        assertEquals(
            listOf(Breadcrumb("Internal Memory", "/")),
            breadcrumbsFor(Location(Location.LOCAL_ID, "/"), "Internal Memory", "/"),
        )
        // SFTP root at its home: location crumb plus the home segment,
        // both targeting the home.
        assertEquals(
            listOf(Breadcrumb("STORE", "/media"), Breadcrumb("media", "/media")),
            breadcrumbsFor(Location("store", "/media"), "STORE", "/media"),
        )
        // Legacy home-relative path joins from "", and a blank path with
        // an unresolved home is the single location crumb.
        assertEquals(
            listOf(Breadcrumb("S1", ""), Breadcrumb("a", "a"), Breadcrumb("b", "a/b")),
            breadcrumbsFor(Location("s1", "a/b"), "S1", ""),
        )
        assertEquals(
            listOf(Breadcrumb("S1", "")),
            breadcrumbsFor(Location("s1", ""), "S1", ""),
        )
    }

    @Test
    fun childBuildsLocation() {
        assertEquals(Location("local", "/a/b"), Location("local", "/a").child("b"))
        assertEquals(Location("s1", "a/b"), Location("s1", "a").child("b"))
    }
}
