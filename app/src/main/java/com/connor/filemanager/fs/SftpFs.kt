package com.connor.filemanager.fs

import com.connor.filemanager.data.AuthType
import com.connor.filemanager.data.StoredConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.schmizz.sshj.SSHClient
import com.hierynomus.sshj.userauth.keyprovider.OpenSSHKeyV1KeyFile
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.keyprovider.KeyProvider
import net.schmizz.sshj.userauth.keyprovider.OpenSSHKeyFile
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.security.MessageDigest

/** A remote filesystem over SFTP (sshj). One SSH connection per [StoredConnection],
 *  reconnected lazily when it drops. Host keys are trust-on-first-use: the first
 *  fingerprint is remembered on the connection record by the caller. */
class SftpFs(
    private val conn: StoredConnection,
    private val onHostKeyLearned: (String) -> Unit = {},
) : Fs {

    override val displayName: String = conn.name

    private val mutex = Mutex()
    private var client: SSHClient? = null
    private var sftp: SFTPClient? = null

    private fun md5Fingerprint(key: java.security.PublicKey): String {
        val digest = MessageDigest.getInstance("MD5").digest(key.encoded)
        return digest.joinToString(":") { "%02x".format(it) }
    }

    private fun connect(): SFTPClient {
        // Android ships a stripped-down BC without X25519/Ed25519; swap in the real one.
        if (Security.getProvider("BC")?.javaClass != BouncyCastleProvider::class.java) {
            Security.removeProvider("BC")
            Security.insertProviderAt(BouncyCastleProvider(), 1)
        }
        val ssh = SSHClient()
        ssh.timeout = 20_000
        ssh.connectTimeout = 20_000
        // TOFU: accept any key the first time, then pin the stored fingerprint.
        ssh.addHostKeyVerifier(object : net.schmizz.sshj.transport.verification.HostKeyVerifier {
            override fun verify(hostname: String?, port: Int, key: java.security.PublicKey?): Boolean {
                if (key == null) return false
                val fp = md5Fingerprint(key)
                val known = conn.knownHostKey
                if (known.isNullOrBlank()) {
                    onHostKeyLearned(fp)
                    return true
                }
                return fp == known
            }
            override fun findExistingAlgorithms(hostname: String?, port: Int): List<String> = emptyList()
        })
        ssh.connect(conn.host, conn.port)
        when (conn.authType) {
            AuthType.PASSWORD -> ssh.authPassword(conn.user, conn.secret)
            AuthType.KEY -> ssh.authPublickey(conn.user, keyProvider(conn.secret))
        }
        client = ssh
        return ssh.newSFTPClient().also { sftp = it }
    }

    private suspend fun sftp(): SFTPClient = mutex.withLock {
        withContext(Dispatchers.IO) {
            val existing = sftp
            if (existing != null && client?.isConnected == true) existing else connect()
        }
    }

    /** Pick the right parser for the pasted key text. OpenSSHKeyFile only handles
     *  PEM (PKCS1/PKCS8) containers; every modern `ssh-keygen` emits the
     *  "openssh-key-v1" container (BEGIN OPENSSH PRIVATE KEY), which needs
     *  OpenSSHKeyV1KeyFile. Using the wrong one fails auth with the cryptic
     *  "Exhausted available authentication methods". */
    private fun keyProvider(secret: String): KeyProvider {
        val trimmed = secret.trim()
        return if (trimmed.contains("BEGIN OPENSSH PRIVATE KEY")) {
            OpenSSHKeyV1KeyFile().apply { init(StringReader(trimmed)) }
        } else {
            OpenSSHKeyFile().apply { init(StringReader(trimmed)) }
        }
    }

    private suspend fun <T> withSftp(block: (SFTPClient) -> T): T = withContext(Dispatchers.IO) {
        try {
            block(sftp())
        } catch (e: Exception) {
            // Connection dropped mid-op: tear down and retry once with a fresh connection.
            closeQuietly()
            block(sftp())
        }
    }

    private fun closeQuietly() {
        try { sftp?.close() } catch (_: Exception) {}
        try { client?.disconnect() } catch (_: Exception) {}
        sftp = null
        client = null
    }

    override suspend fun list(path: String): List<FsEntry> = withSftp { s ->
        val rootish = path.isBlank() || path == "/"
        val p = if (rootish) "." else path
        val base = if (rootish) "" else path
        s.ls(p)
            .filter { it.name != "." && it.name != ".." }
            .map { child ->
                FsEntry(
                    name = child.name,
                    path = Location.joinPath(base, child.name),
                    dir = child.isDirectory,
                    size = child.attributes.size,
                    mtimeMs = child.attributes.mtime * 1000L,
                    // SFTP has no reliable creation time (v3 has atime/mtime only);
                    // created-sort falls back to mtime via FsEntry.createdMs.
                    ctimeMs = child.attributes.mtime * 1000L,
                )
            }
            .sortedForDisplay()
    }

    override suspend fun mkdir(parent: String, name: String) = withSftp { s ->
        val p = if (parent.isBlank() || parent == "/") name else Location.joinPath(parent, name)
        try {
            s.mkdir(p)
        } catch (e: Exception) {
            if (s.statExistence(p)?.type != net.schmizz.sshj.sftp.FileMode.Type.DIRECTORY) {
                throw java.io.IOException("Could not create folder $name: ${e.message}", e)
            }
        }
    }

    override suspend fun createFile(parent: String, name: String) = withSftp { s ->
        val p = if (parent.isBlank() || parent == "/") name else Location.joinPath(parent, name)
        s.open(p, setOf(net.schmizz.sshj.sftp.OpenMode.CREAT,
            net.schmizz.sshj.sftp.OpenMode.WRITE)).close()
    }

    override suspend fun delete(entry: FsEntry) = withSftp { s ->
        if (entry.dir) deleteTree(s, entry.path) else s.rm(entry.path)
    }

    private fun deleteTree(s: SFTPClient, path: String) {
        val p = if (path.isBlank() || path == "/") "." else path
        for (child in s.ls(p)) {
            if (child.name == "." || child.name == "..") continue
            val childPath = Location.joinPath(path, child.name)
            if (child.isDirectory) deleteTree(s, childPath) else s.rm(childPath)
        }
        s.rmdir(p)
    }

    override suspend fun rename(entry: FsEntry, newName: String) = withSftp { s ->
        val parent = Location.parentOf(entry.path)
        val to = if (parent.isBlank() || parent == "/") newName else Location.joinPath(parent, newName)
        s.rename(entry.path, to)
    }

    override suspend fun renameTo(entry: FsEntry, destPath: String) = withSftp { s ->
        s.rename(entry.path, destPath)
    }

    override suspend fun openRead(entry: FsEntry): InputStream = withSftp { s ->
        s.open(entry.path).RemoteFileInputStream()
    }

    override suspend fun openWrite(dir: String, name: String): OutputStream = withSftp { s ->
        val p = if (dir.isBlank() || dir == "/") name else Location.joinPath(dir, name)
        s.open(p, setOf(net.schmizz.sshj.sftp.OpenMode.CREAT,
            net.schmizz.sshj.sftp.OpenMode.WRITE,
            net.schmizz.sshj.sftp.OpenMode.TRUNC)).RemoteFileOutputStream(0, 64 * 1024)
    }

    override suspend fun exists(path: String, name: String): Boolean = withSftp { s ->
        val p = if (path.isBlank() || path == "/") name else Location.joinPath(path, name)
        s.statExistence(p) != null
    }

    override suspend fun freeSpace(): Long? = null

    override suspend fun totalSpace(): Long? = null

    fun disconnect() = closeQuietly()
}
