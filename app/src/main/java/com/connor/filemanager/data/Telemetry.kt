package com.connor.filemanager.data

import android.util.Base64
import com.connor.filemanager.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Fire-and-forget telemetry into the self-hosted CouchDB
 *  (`telemetry-db` db). Reports connection outcomes only, never key
 *  material, passwords, or usernames. Failures are swallowed: telemetry must
 *  never break the app or the operation it reports. */
object Telemetry {
    @kotlinx.serialization.Serializable
    data class Event(
        val kind: String,
        val detail: String,
        val ts: Long = System.currentTimeMillis(),
        val v: String = BuildConfig.VERSION_NAME,
    )

    private val json = Json
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun report(kind: String, detail: String) {
        if (BuildConfig.COUCH_PASSWORD.isBlank()) return
        scope.launch {
            runCatching {
                val body = json.encodeToString(Event(kind = kind, detail = detail))
                val conn = URL("${BuildConfig.COUCH_URL}/telemetry-db/${UUID.randomUUID()}")
                    .openConnection() as HttpURLConnection
                conn.requestMethod = "PUT"
                conn.setRequestProperty(
                    "Authorization",
                    "Basic " + Base64.encodeToString(
                        "${BuildConfig.COUCH_USER}:${BuildConfig.COUCH_PASSWORD}".toByteArray(),
                        Base64.NO_WRAP,
                    )
                )
                conn.setRequestProperty("Content-Type", "application/json")
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray()) }
                conn.responseCode // trigger the request; result ignored
                conn.disconnect()
            }.onFailure { e ->
                android.util.Log.w("Telemetry", "report failed", e)
            }
        }
    }
}
