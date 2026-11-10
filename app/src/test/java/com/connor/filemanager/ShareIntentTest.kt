package com.connor.filemanager

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Intent-construction checks (touch android.* → Robolectric): action choice
 *  single vs multiple, MIME type resolution, stream extras, URI read grant. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShareIntentTest {
    private val uri1 = Uri.parse("content://com.connor.filemanager.fileprovider/external_storage/Download/a.txt")
    private val uri2 = Uri.parse("content://com.connor.filemanager.fileprovider/external_storage/Download/b.png")

    @Test
    fun singleFileUsesActionSendWithStreamAndReadGrant() {
        val intent = shareIntent(listOf(uri1), "text/plain")

        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("text/plain", intent.type)
        assertEquals(uri1, intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertTrue(
            "target must receive read access",
            intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0,
        )
    }

    @Test
    fun multipleFilesUseActionSendMultipleWithAllStreamsAndReadGrant() {
        val intent = shareIntent(listOf(uri1, uri2), "image/*")

        assertEquals(Intent.ACTION_SEND_MULTIPLE, intent.action)
        assertEquals("image/*", intent.type)
        val streams = intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals(listOf(uri1, uri2), streams)
        assertTrue(
            "targets must receive read access",
            intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0,
        )
    }

    @Test
    fun mimeForFileResolvesKnownExtensions() {
        assertEquals("image/jpeg", mimeForFile("photo.JPG"))
        assertEquals("text/plain", mimeForFile("notes.txt"))
    }

    @Test
    fun mimeForFileUnknownExtensionFallsBackToBinary() {
        assertEquals("application/octet-stream", mimeForFile("data.qqqxyz"))
        assertEquals("application/octet-stream", mimeForFile("noextension"))
    }
}
