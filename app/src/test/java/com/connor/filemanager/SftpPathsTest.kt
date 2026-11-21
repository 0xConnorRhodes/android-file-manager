package com.connor.filemanager

import com.connor.filemanager.fs.Location
import com.connor.filemanager.fs.SftpPaths
import org.junit.Assert.assertEquals
import org.junit.Test

/** Path rules for SFTP locations: absolute server paths, blank = the
 *  connection's home folder (legacy encoding). */
class SftpPathsTest {
    private val home = "/home/demo"

    @Test
    fun blankTranslatesToHome() {
        assertEquals(home, SftpPaths.toAbsolute("", home))
        // Whitespace-only paths are blank per isBlank().
        assertEquals(home, SftpPaths.toAbsolute("   ", home))
    }

    @Test
    fun realRootStaysRealRoot() {
        // "/" must NOT translate to the home folder, it is the server's
        // filesystem root, the point of up-navigation above home.
        assertEquals("/", SftpPaths.toAbsolute("/", home))
    }

    @Test
    fun absolutePathsPassThrough() {
        assertEquals("/etc/hosts", SftpPaths.toAbsolute("/etc/hosts", home))
        assertEquals("/home/demo/builds", SftpPaths.toAbsolute("/home/demo/builds", home))
    }

    @Test
    fun joinTranslatesBlankDirToHome() {
        assertEquals("$home/builds", SftpPaths.join("", "builds", home))
        assertEquals("$home/builds/x", SftpPaths.join("$home/builds", "x", home))
    }

    @Test
    fun joinAtRealRootStaysAbsolute() {
        // mkdir/createFile at the server root previously dropped the slash
        // (home-relative bare name); they must produce absolute paths.
        assertEquals("/newfile", SftpPaths.join("/", "newfile", home))
        assertEquals("/srv/x", SftpPaths.join("/srv", "x", home))
    }

    @Test
    fun upWalkTerminatesAtRoot() {
        // The full Up walk from inside home: home's parents up to "/", then
        // parentOf stops returning new paths.
        assertEquals("/home", Location.parentOf(SftpPaths.toAbsolute("", home)))
        assertEquals("/", Location.parentOf("/home"))
        assertEquals("/", Location.parentOf("/"))
    }
}
