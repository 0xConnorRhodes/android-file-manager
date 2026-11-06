package com.connor.filemanager.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.connor.filemanager.fs.SortField
import com.connor.filemanager.fs.SortOptions
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Persists the folder-listing sort choice across app restarts. */
class SortPrefsRepo(private val context: Context) {

    private val key = stringPreferencesKey("sort_options_v1")
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Dto(val field: String, val descending: Boolean, val foldersFirst: Boolean)

    suspend fun load(): SortOptions {
        val raw = context.dataStore.data.first()[key] ?: return SortOptions()
        val dto = runCatching { json.decodeFromString<Dto>(raw) }.getOrNull() ?: return SortOptions()
        val field = runCatching { SortField.valueOf(dto.field) }.getOrDefault(SortField.NAME)
        return SortOptions(field, dto.descending, dto.foldersFirst)
    }

    suspend fun save(options: SortOptions) {
        val encoded = json.encodeToString(Dto(options.field.name, options.descending, options.foldersFirst))
        context.dataStore.edit { it[key] = encoded }
    }
}
