package com.connor.filemanager.fs

import com.connor.filemanager.data.AuthType
import com.connor.filemanager.data.StoredConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.schmizz.sshj.SSHClient
import com.hierynomus.sshj.userauth.keyprovider.OpenSSHKeyV1KeyFile
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SecurityProfile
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
 *  fingerprint is remembered on the connection record by the caller.
 *
 *  Paths are ABSOLUTE server paths: the connection's home folder is resolved
 *  with REALPATH (sshj: canonicalize) once per connection ([startFolder],
 *  [abs]) so navigation can walk above the home up to the server's real root
 *  "/". Blank paths are the legacy encoding for the home folder and still
 *  translate. */
class SftpFs(
    private val conn: StoredConnection,
    private val onHostKeyLearned: (String) -> Unit = {},
) : Fs {

    override val displayName: String = conn.name

    private val mutex = Mutex()
    private var client: SSHClient? = null
    private var sftp: SFTPClient? = null

    /** Canonical absolute home path; set on every (re)connect. */
    private var homeAbs: String? = null

    /** [SftpPaths.toAbsolute] against this connection's resolved home. Only
     *  meaningful after the first connect, which every Fs op goes through. */
    private fun abs(path: String): String =
        SftpPaths.toAbsolute(path, homeAbs ?: "/")

    private fun md5Fingerprint(key: java.security.PublicKey): String {
        val digest = MessageDigest.getInstance("MD5").digest(key.encoded)
        return digest.joinToString(":") { "%02x".format(it) }
    }

    private fun connect(): SFTPClient {
        // Android ships a stripped-down BC without X25519/Ed25519/ML-KEM; swap in
        // the real one. sshj offers mlkem768x25519-sha256 key exchange only when
        // its BC ML-KEM implementation is reachable at runtime, so this must run
        // before the SSHClient is built or the PQ kex is silently omitted.
        if (Security.getProvider("BC")?.javaClass != BouncyCastleProvider::class.java) {
            Security.removeProvider("BC")
            Security.insertProviderAt(BouncyCastleProvider(), 1)
        }
        // DEFAULT is the modern-algorithm profile: Curve25519/ECDH/DH-SHA2 key
        // exchange (plus mlkem768x25519-sha256 when BC's ML-KEM is reachable),
        // Ed25519/ECDSA/rsa-sha2 keys, authenticated-encryption ciphers. It drops
        // SHA-1 RSA signatures, DSA, CBC and 3DES, so servers that only speak
        // those pre-2013 algorithms no longer connect. Named explicitly rather
        // than relying on new DefaultConfig() happening to pick it.
        val ssh = SSHClient(DefaultConfig(SecurityProfile.DEFAULT))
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
        val s = ssh.newSFTPClient()
        // Canonicalize the home ONCE per connection so navigation can walk
        // above it ("" and saved blank locations translate here; "/" never
        // does, it is the real server root). A server that refuses realpath
        // degrades to "/"-as-home, i.e. the old behavior.
        homeAbs = try {
            val real = s.canonicalize(".")
            if (real != null && real.startsWith("/")) real else "/"
        } catch (_: Exception) {
            "/"
        }
        return s.also { sftp = it }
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
    private fun keyProvider(secret: String): KeyProvider = SftpKeys.parse(secret)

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

    override suspend fun startFolder(): String = withSftp { _ ->
        // withSftp connects first; connect() canonicalized the home.
        homeAbs ?: "/"
    }

    override suspend fun list(path: String): List<FsEntry> = withSftp { s ->
        val p = abs(path)
        s.ls(p)
            .filter { it.name != "." && it.name != ".." }
            .map { child ->
                FsEntry(
                    name = child.name,
                    path = Location.joinPath(p, child.name),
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
        val p = Location.joinPath(abs(parent), name)
        try {
            s.mkdir(p)
        } catch (e: Exception) {
            if (s.statExistence(p)?.type != net.schmizz.sshj.sftp.FileMode.Type.DIRECTORY) {
                throw java.io.IOException("Could not create folder $name: ${e.message}", e)
            }
        }
    }

    override suspend fun createFile(parent: String, name: String) = withSftp { s ->
        val p = Location.joinPath(abs(parent), name)
        s.open(p, setOf(net.schmizz.sshj.sftp.OpenMode.CREAT,
            net.schmizz.sshj.sftp.OpenMode.WRITE)).close()
    }

    override suspend fun delete(entry: FsEntry) = withSftp { s ->
        val p = abs(entry.path)
        if (entry.dir) deleteTree(s, p) else s.rm(p)
    }

    private fun deleteTree(s: SFTPClient, path: String) {
        for (child in s.ls(path)) {
            if (child.name == "." || child.name == "..") continue
            val childPath = Location.joinPath(path, child.name)
            if (child.isDirectory) deleteTree(s, childPath) else s.rm(childPath)
        }
        s.rmdir(path)
    }

    override suspend fun rename(entry: FsEntry, newName: String) = withSftp { s ->
        val from = abs(entry.path)
        // parentOf("/x") is "/" and joinPath("/", n) is "/n", correct at the
        // server root; no bare-name special case (that was home-relative).
        val to = Location.joinPath(Location.parentOf(from), newName)
        s.rename(from, to)
    }

    override suspend fun renameTo(entry: FsEntry, destPath: String) = withSftp { s ->
        s.rename(abs(entry.path), abs(destPath))
    }

    override suspend fun openRead(entry: FsEntry): InputStream = withSftp { s ->
        s.open(abs(entry.path)).RemoteFileInputStream()
    }

    override suspend fun openWrite(dir: String, name: String): OutputStream = withSftp { s ->
        val p = Location.joinPath(abs(dir), name)
        s.open(p, setOf(net.schmizz.sshj.sftp.OpenMode.CREAT,
            net.schmizz.sshj.sftp.OpenMode.WRITE,
            net.schmizz.sshj.sftp.OpenMode.TRUNC)).RemoteFileOutputStream(0, 64 * 1024)
    }

    override suspend fun exists(path: String, name: String): Boolean = withSftp { s ->
        val p = Location.joinPath(abs(path), name)
        s.statExistence(p) != null
    }

    override suspend fun freeSpace(): Long? = null

    override suspend fun totalSpace(): Long? = null

    fun disconnect() = closeQuietly()
}

/** Paste-key parsing for SFTP connections, kept out of [SftpFs] so it is
 *  unit-testable without a server. Same split as before the sshj 0.50
 *  upgrade: the openssh-key-v1 container gets OpenSSHKeyV1KeyFile (Ed25519
 *  and everything modern ssh-keygen emits), PEM containers get
 *  OpenSSHKeyFile (PKCS1/PKCS8 RSA, legacy ECDSA). */
internal object SftpKeys {
    fun parse(secret: String): KeyProvider {
        val trimmed = secret.trim()
        return if (trimmed.contains("BEGIN OPENSSH PRIVATE KEY")) {
            OpenSSHKeyV1KeyFile().apply { init(StringReader(trimmed)) }
        } else {
            OpenSSHKeyFile().apply { init(StringReader(trimmed)) }
        }
    }
}

/** Pure path rules for SFTP locations, kept out of [SftpFs] so they are
 *  unit-testable without an SSH server. App-side paths are absolute server
 *  paths ("/", "/home/u", "/etc/hosts"); "" is the legacy encoding for the
 *  connection's home folder (saved panel locations from before locations
 *  were absolute). */
internal object SftpPaths {
    fun toAbsolute(path: String, home: String): String =
        if (path.isBlank()) home else path

    /** Join [name] under directory [dir], translating blank to [home]. */
    fun join(dir: String, name: String, home: String): String =
        Location.joinPath(toAbsolute(dir, home), name)
}
