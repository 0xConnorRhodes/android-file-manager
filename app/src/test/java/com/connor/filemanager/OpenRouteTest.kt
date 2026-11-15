package com.connor.filemanager

import com.connor.filemanager.fs.FsEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM checks for tap routing, Open-as types, and text decoding.
 *  No android.* classes touched, the open-routing decisions stay testable
 *  without Robolectric, like ShareMimeTest. */
class OpenRouteTest {
    private fun entry(name: String, dir: Boolean = false, connId: String = "local") =
        FsEntry(name = name, path = "/Download/$name", dir = dir, size = 1, mtimeMs = 0)

    // ---- tap routing ----

    @Test
    fun audioStaysInAppOnLocalAndRemote() {
        assertEquals(OpenRoute.PLAYER, openRoute(entry("song.mp3"), "local"))
        assertEquals(OpenRoute.PLAYER, openRoute(entry("song.flac"), "some-sftp"))
        assertEquals(OpenRoute.PLAYER, openRoute(entry("voice.OGG"), "local"))
    }

    @Test
    fun textStaysInAppOnLocalAndRemote() {
        assertEquals(OpenRoute.TEXT_VIEWER, openRoute(entry("notes.txt"), "local"))
        assertEquals(OpenRoute.TEXT_VIEWER, openRoute(entry("README"), "some-sftp"))
        assertEquals(OpenRoute.TEXT_VIEWER, openRoute(entry("deploy.yaml"), "some-sftp"))
        assertEquals(OpenRoute.TEXT_VIEWER, openRoute(entry("Makefile"), "local"))
        assertEquals(OpenRoute.TEXT_VIEWER, openRoute(entry(".gitignore"), "local"))
    }

    @Test
    fun localApkRoutesToInstaller() {
        assertEquals(OpenRoute.APK_INSTALL, openRoute(entry("app.apk"), "local"))
        assertEquals(OpenRoute.APK_INSTALL, openRoute(entry("App.APK"), "local"))
    }

    @Test
    fun everythingElseOpensExternally() {
        assertEquals(OpenRoute.EXTERNAL, openRoute(entry("doc.pdf"), "local"))
        assertEquals(OpenRoute.EXTERNAL, openRoute(entry("photo.png"), "local"))
        assertEquals(OpenRoute.EXTERNAL, openRoute(entry("archive.7z"), "some-sftp"))
        assertEquals(OpenRoute.EXTERNAL, openRoute(entry("clip.mp4"), "some-sftp"))
    }

    @Test
    fun remoteApkOpensExternallyNotInstaller() {
        // The installer intent needs a local FileProvider path; remote apks
        // stage through the EXTERNAL route (cache copy → installer handler).
        assertEquals(OpenRoute.EXTERNAL, openRoute(entry("app.apk"), "some-sftp"))
    }

    @Test
    fun dotfileExtensionClassification() {
        assertFalse(isTextFileName("song.mp3"))
        assertTrue(isTextFileName("build.gradle.kts"))
        assertFalse(isTextFileName("data.bin"))
        assertFalse(isTextFileName("noextension"))
        assertTrue(isTextFileName("NoTeS.TxT"))
    }

    // ---- Open as… the pinned Open-as type list ----

    @Test
    fun openAsTypesMatchReference() {
        val expected = listOf(
            "Image" to "image/*",
            "Music" to "audio/*",
            "Video" to "video/*",
            "Document" to "text/*",
            "Archive" to "application/zip",
            "Any" to "*/*",
        )
        assertEquals(
            expected,
            OPEN_AS_TYPES.map { it.label to it.mime },
        )
    }

    // ---- text decoding ----

    @Test
    fun decodeTextUtf8Passthrough() {
        val bytes = "héllo wörld\nline two".toByteArray(Charsets.UTF_8)
        assertEquals("héllo wörld\nline two", decodeText(bytes))
    }

    @Test
    fun decodeTextLatin1FallbackForLegacyEncodings() {
        // "café" in ISO-8859-1: 0xE9 is invalid UTF-8 for the whole run, so
        // the UTF-8 decode is mostly replacement characters.
        val latin1 = byteArrayOf('c'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(), 0xE9.toByte())
        assertEquals("café", decodeText(latin1))
    }

    @Test
    fun decodeTextMostlyValidUtf8KeepsUtf8() {
        // One stray invalid byte inside a big valid run: replacement chars
        // stay under the 1% threshold, so UTF-8 wins (no false Latin-1 flip).
        val bytes = ByteArray(4096) { 'a'.code.toByte() }
        bytes[2048] = 0xE9.toByte()
        val decoded = decodeText(bytes)
        assertFalse("must not flip to Latin-1", decoded.contains('é'))
    }

    // ---- readTextHead ----

    @Test
    fun readTextHeadReturnsWholeSmallStream() {
        val data = "short".toByteArray()
        val (bytes, truncated) = readTextHead(data.inputStream())
        assertEquals("short", String(bytes))
        assertFalse(truncated)
    }

    @Test
    fun readTextHeadCapsAndFlagsLongStreams() {
        val data = "x".repeat(10_000).toByteArray()
        val (bytes, truncated) = readTextHead(data.inputStream(), maxBytes = 1_000)
        assertEquals(1_000, bytes.size)
        assertTrue(truncated)
    }

    @Test
    fun readTextHeadExactBoundaryIsNotTruncated() {
        val data = "y".repeat(1_000).toByteArray()
        val (_, truncated) = readTextHead(data.inputStream(), maxBytes = 1_000)
        assertFalse(truncated)
    }
}
