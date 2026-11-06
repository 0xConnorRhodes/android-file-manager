package com.connor.filemanager.fs

import com.connor.filemanager.data.ConnectionsRepo
import com.connor.filemanager.data.StoredConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Maps connection ids to Fs instances. LocalFs is a singleton; SftpFs instances
 *  (and their SSH clients) are cached per connection id. */
class FsRegistry(
    private val connections: ConnectionsRepo,
    private val scope: CoroutineScope,
) {
    val local: Fs = LocalFs()

    private val lock = Any()
    private val remotes = mutableMapOf<String, SftpFs>()

    fun get(connId: String): Fs =
        if (connId == Location.LOCAL_ID) local else synchronized(lock) {
            remotes[connId] ?: throw IllegalArgumentException("Unknown connection $connId")
        }

    /** Creates (or replaces) the Fs for a connection record and pins its host key. */
    fun registerRemote(conn: StoredConnection) {
        val fs = SftpFs(conn) { fingerprint ->
            scope.launch { connections.pinHostKey(conn.id, fingerprint) }
        }
        synchronized(lock) {
            remotes[conn.id]?.disconnect()
            remotes[conn.id] = fs
        }
    }

    suspend fun ensureRegistered(connId: String) {
        if (connId == Location.LOCAL_ID) return
        if (synchronized(lock) { remotes.containsKey(connId) }) return
        val conn = connections.current().firstOrNull { it.id == connId }
            ?: throw IllegalArgumentException("Unknown connection $connId")
        registerRemote(conn)
    }

    suspend fun displayName(connId: String): String =
        if (connId == Location.LOCAL_ID) local.displayName
        else connections.current().firstOrNull { it.id == connId }?.name ?: connId

    fun disconnectAll() {
        synchronized(lock) { remotes.values.forEach { it.disconnect() } }
    }
}
