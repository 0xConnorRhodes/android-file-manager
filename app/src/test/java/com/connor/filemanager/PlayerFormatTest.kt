package com.connor.filemanager

import com.connor.filemanager.play.formatTime
import com.connor.filemanager.play.isAudioFileName
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Extension rules and the m:ss clock for the mini player (pure JVM). */
class PlayerFormatTest {

    @Test
    fun `supported audio extensions are recognized`() {
        for (ext in listOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav")) {
            assertTrue(".$ext should be audio", isAudioFileName("song.$ext"))
        }
    }

    @Test
    fun `extension match is case-insensitive`() {
        assertTrue(isAudioFileName("SONG.MP3"))
        assertTrue(isAudioFileName("Song.Flac"))
    }

    @Test
    fun `non-audio and non-file names are rejected`() {
        assertFalse(isAudioFileName("song.mp4"))
        assertFalse(isAudioFileName("notes.txt"))
        assertFalse(isAudioFileName("app.apk"))
        assertFalse(isAudioFileName("archive.zip"))
        assertFalse(isAudioFileName("noextension"))
        assertFalse(isAudioFileName("m4a")) // extension-looking stem, no dot
    }

    @Test
    fun `formatTime renders m-ss with unbounded minutes`() {
        assertTrue(formatTime(0) == "0:00")
        assertTrue(formatTime(59_999) == "0:59")
        assertTrue(formatTime(60_000) == "1:00")
        assertTrue(formatTime(65_400) == "1:05")
        assertTrue(formatTime(600_000) == "10:00")
        assertTrue(formatTime(4_500_000) == "75:00")
    }
}
