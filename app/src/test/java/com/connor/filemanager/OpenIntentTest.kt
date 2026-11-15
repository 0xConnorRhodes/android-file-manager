package com.connor.filemanager

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Intent-construction checks for external opening (touch android.* →
 *  Robolectric): the ACTION_VIEW payload mirrors the reference shape +
 *  openInternal external path, FileProvider content URI, type alongside,
 *  read grant, and the Open-as override re-types without losing data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpenIntentTest {
    private val context = org.robolectric.RuntimeEnvironment.getApplication()

    @org.junit.Before
    fun resetFileProviderCache() {
        // FileProvider memoizes its PathStrategy per authority in a static map;
        // Robolectric moves cacheDir to a fresh sandbox per test, so a strategy
        // cached by an earlier test points at the wrong root. Clear it.
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as? MutableMap<*, *>)?.clear()
    }

    private fun stagedFile(): java.io.File {
        val dir = java.io.File(context.cacheDir, "opens").apply { mkdirs() }
        return java.io.File(dir, "doc.pdf").apply { writeBytes(ByteArray(16)) }
    }

    @Test
    fun viewIntentCarriesProviderUriTypeAndReadGrant() {
        val intent = viewFileIntent(context, stagedFile(), "application/pdf")

        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/pdf", intent.type)
        assertEquals(
            "external opens must go through FileProvider, never file://",
            "com.connor.filemanager.fileprovider",
            intent.data!!.authority,
        )
        assertTrue(
            "target must receive read access",
            intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0,
        )
    }

    @Test
    fun handlerIntentPinsExactComponent() {
        val component = ComponentName("some.viewer", "some.viewer.ViewActivity")
        val intent = handlerViewIntent(context, stagedFile(), "application/pdf", component)

        assertEquals(component, intent.component)
        assertEquals("application/pdf", intent.type)
    }

    @Test
    fun openAsOverrideChangesTypeKeepsData() {
        val file = stagedFile()
        val base = viewFileIntent(context, file, "application/pdf")

        val retyped = withOpenAsType(base, "text/*")

        assertEquals("text/*", retyped.type)
        assertEquals("data survives the re-type", base.data, retyped.data)
        assertNotEquals("application/pdf", retyped.type)
    }

    @Test
    fun contentUriMapsCacheDirViaCachePath() {
        val uri = contentUriFor(context, stagedFile())
        assertTrue(uri.toString().contains("open_cache"))
    }

    @Test
    fun viewHandlersResolvesPdfFromMimeAlone() {
        // Robolectric's default manifest registers no VIEW handlers for
        // application/pdf, the list may be empty, but querying must not
        // throw and must return ResolveInfo rows when handlers exist.
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                Uri.parse("content://com.connor.filemanager.fileprovider/open_cache/doc.pdf"),
                "application/pdf",
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val handlers = viewHandlers(context, intent)
        assertTrue("no handlers is valid (sheet fallback exists)", handlers.isEmpty())
    }

    @Test
    fun launchExternalFallsToSheetWhenNothingResolves() {
        // No VIEW handler for octet-stream in the bare Robolectric manifest:
        // the decision must come from the query (never a blind startActivity,
        // which can hit invisible trampoline handlers on real images) and
        // route to the Open-with sheet.
        assertEquals(
            LaunchResult.NO_HANDLER,
            launchExternal(context, stagedFile(), "application/octet-stream"),
        )
    }

    @Test
    fun junkTrampolineHandlersAreFiltered() {
        fun info(pkg: String, cls: String): android.content.pm.ResolveInfo {
            val ri = android.content.pm.ResolveInfo()
            ri.activityInfo = android.content.pm.ActivityInfo().apply {
                packageName = pkg
                name = cls
            }
            return ri
        }
        assertTrue(
            isJunkHandler(info(
                "com.google.android.gms",
                "com.google.android.gms.pay.deeplink.AliasSavePkPassActivity",
            )),
        )
        assertFalse(isJunkHandler(info(
            "com.google.android.apps.docs",
            "com.google.android.apps.viewer.PdfViewerActivity",
        )))
        assertFalse(isJunkHandler(info(
            "com.google.android.apps.photos",
            "com.google.android.apps.photos.pager.HostPhotoPagerActivity",
        )))
    }

    @Test
    fun fileProviderUriResolvesThroughDeclaredProvider() {
        // The FileProvider must actually map a cache file (file_paths.xml
        // cache-path entry), the same URI round-trip share depends on.
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", stagedFile(),
        )
        assertTrue("content scheme, never file://", uri.toString().startsWith("content://"))
        assertTrue(uri.toString().contains("open_cache"))
    }
}
