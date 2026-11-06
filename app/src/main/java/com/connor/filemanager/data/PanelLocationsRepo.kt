package com.connor.filemanager.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.connor.filemanager.fs.Location
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.first

@Serializable
data class PanelLocationDto(val connId: String, val path: String)

/** Persists each pane's current folder so the app reopens where it was left. */
class PanelLocationsRepo(private val context: Context) {

    private val key = stringPreferencesKey("panel_locations_v1")
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun load(): List<Location> {
        val raw = context.dataStore.data.first()[key] ?: return emptyList()
        return runCatching { json.decodeFromString<List<PanelLocationDto>>(raw) }
            .getOrDefault(emptyList())
            .map { Location(it.connId, it.path) }
    }

    suspend fun save(panels: List<Location>) {
        val encoded = json.encodeToString(panels.map { PanelLocationDto(it.connId, it.path) })
        context.dataStore.edit { it[key] = encoded }
    }
}

/** Saved locations survive only if their connection still exists; a deleted
 *  connection falls back to local root, matching live deleteConnection(). */
fun restoredLocations(saved: List<Location>, connIds: Set<String>): List<Location> =
    (0 until 2).map { i ->
        saved.getOrNull(i)
            ?.takeIf { it.connId == Location.LOCAL_ID || it.connId in connIds }
            ?: Location(Location.LOCAL_ID, "/")
    }
