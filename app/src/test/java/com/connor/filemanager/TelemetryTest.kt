package com.connor.filemanager

import android.content.Context
import com.connor.filemanager.data.Telemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The diagnostics gate: off by default, on-device file only, no network
 *  path anywhere in the writer. Robolectric supplies a real filesDir and
 *  SharedPreferences; nothing here touches android.net. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TelemetryTest {
    private val context: Context = org.robolectric.RuntimeEnvironment.getApplication()
    private val events get() = File(context.filesDir, "telemetry/events.jsonl")

    @Before
    fun reset() {
        File(context.filesDir, "telemetry").deleteRecursively()
        context.getSharedPreferences(Telemetry.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        Telemetry.init(context)
    }

    @Test
    fun offByDefaultAndReportIsANoOp() {
        assertFalse(Telemetry.isLoggingEnabled())
        Telemetry.report("sftp_connected", "auth=password host=10.0.2.2:2222")
        Telemetry.flushForTest()
        assertFalse(events.exists())
        assertEquals(0, File(context.filesDir, "telemetry").list()?.size ?: 0)
    }

    @Test
    fun enabledReportsAppendJsonLines() {
        Telemetry.setLoggingEnabled(context, true)
        Telemetry.report("sftp_connected", "auth=password host=10.0.2.2:2222")
        Telemetry.report("sftp_connect_failed", "AuthFail (auth=password host=10.0.2.2:2222)")
        Telemetry.flushForTest()
        val lines = events.readLines()
        assertEquals(2, lines.size)
        assertTrue(lines[0].contains("\"kind\":\"sftp_connected\""))
        assertTrue(lines[0].contains("10.0.2.2:2222"))
        assertTrue(lines[0].contains("\"v\":"))
        assertTrue(lines[1].contains("\"kind\":\"sftp_connect_failed\""))
    }

    @Test
    fun togglePersistsAndInitReReadsIt() {
        Telemetry.setLoggingEnabled(context, true)
        Telemetry.init(context)
        assertTrue(Telemetry.isLoggingEnabled())
        Telemetry.setLoggingEnabled(context, false)
        Telemetry.init(context)
        assertFalse(Telemetry.isLoggingEnabled())
    }
}
