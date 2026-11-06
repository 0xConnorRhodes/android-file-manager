package com.connor.filemanager.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal val Context.dataStore by preferencesDataStore(name = "filemanager")

@Serializable
data class StoredConnectionDto(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val user: String,
    val authType: String,
    val secret: String,
    val knownHostKey: String? = null,
)

/** Persists saved connections; the serialized list is encrypted at rest. */
class ConnectionsRepo(
    private val context: Context,
    private val cipher: SecretCipher,
) {

    private val key = stringPreferencesKey("connections_v1")
    private val json = Json { ignoreUnknownKeys = true }

    fun connections(): Flow<List<StoredConnection>> =
        context.dataStore.data.map { prefs ->
            val enc = prefs[key] ?: return@map emptyList()
            runCatching { decode(cipher.decrypt(enc)) }.getOrDefault(emptyList())
        }

    suspend fun current(): List<StoredConnection> = connections().first()

    suspend fun save(conn: StoredConnection) {
        val list = current().filterNot { it.id == conn.id } + conn
        write(list)
    }

    suspend fun delete(id: String) {
        write(current().filterNot { it.id == id })
    }

    /** Pins the host key fingerprint learned during a successful connect. */
    suspend fun pinHostKey(id: String, fingerprint: String) {
        val list = current().map {
            if (it.id == id) it.copy(knownHostKey = fingerprint) else it
        }
        write(list)
    }

    private suspend fun write(list: List<StoredConnection>) {
        val enc = cipher.encrypt(encode(list))
        context.dataStore.edit { it[key] = enc }
    }

    private fun encode(list: List<StoredConnection>): String =
        json.encodeToString(list.map { it.toDto() })

    private fun decode(s: String): List<StoredConnection> =
        json.decodeFromString<List<StoredConnectionDto>>(s).map { it.toModel() }
}

private fun StoredConnection.toDto() = StoredConnectionDto(
    id, name, host, port, user, authType.name, secret, knownHostKey,
)

private fun StoredConnectionDto.toModel() = StoredConnection(
    id, name, host, port, user,
    AuthType.valueOf(authType), secret, knownHostKey,
)
