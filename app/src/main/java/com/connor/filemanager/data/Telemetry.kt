package com.connor.filemanager.data

import android.content.Context
import com.connor.filemanager.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Local-only diagnostics: connection outcomes appended as JSON lines to a
 *  file in the app's private storage. Nothing is ever sent anywhere by this
 *  code; there is no network path in it at all. The file exists so a failure
 *  reproducible away from adb still leaves evidence on the device for manual
 *  retrieval.
 *
 *  Everything this object writes is gated by the diagnostics toggle
 *  (SharedPreferences "diagnostics", key "enabled", default OFF). While the
 *  toggle is off, [report] is a no-op and nothing is written to disk.
 *  [report] only enqueues on the caller; the append runs on a dedicated
 *  daemon thread (never the UI thread). The file rotates at about 5 MB and
 *  one previous generation is kept. */
object Telemetry {
    private const val MAX_BYTES = 5L * 1024 * 1024

    const val PREFS_NAME = "diagnostics"
    const val KEY_ENABLED = "enabled"

    @kotlinx.serialization.Serializable
    private data class Event(
        val kind: String,
        val detail: String,
        val ts: String,
        val v: String = BuildConfig.VERSION_NAME,
    )

    private val json = Json { encodeDefaults = true }
    private val dispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "diagnostics").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    @Volatile
    private var enabled = false
    private var filesDir: File? = null

    fun init(context: Context) {
        filesDir = context.filesDir
        enabled = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
    }

    /** Flip the gate live and persist it. [init] re-reads the value on the
     *  next start. */
    fun setLoggingEnabled(context: Context, on: Boolean) {
        enabled = on
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, on).apply()
    }

    fun isLoggingEnabled(): Boolean = enabled

    fun report(kind: String, detail: String) {
        if (!enabled) return
        val dir = filesDir ?: return
        val event = Event(kind = kind, detail = detail, ts = Instant.now().toString())
        scope.launch { runCatching { append(dir, json.encodeToString(event)) } }
    }

    private fun append(dir: File, line: String) {
        val f = File(dir, "telemetry/events.jsonl")
        f.parentFile?.mkdirs()
        if (f.exists() && f.length() > MAX_BYTES) {
            val prev = File(dir, "telemetry/events.1.jsonl")
            prev.delete()
            f.renameTo(prev)
        }
        f.appendText(line + "\n")
    }

    /** Block until everything enqueued so far is on disk; unit tests only. */
    internal fun flushForTest() {
        val latch = CountDownLatch(1)
        (dispatcher as? ExecutorCoroutineDispatcher)?.executor?.execute { latch.countDown() }
        latch.await()
    }
}
