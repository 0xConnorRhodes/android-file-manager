package com.connor.filemanager

import com.connor.filemanager.data.AuthType
import com.connor.filemanager.data.StoredConnection
import com.connor.filemanager.fs.SftpFs
import kotlinx.coroutines.runBlocking
import net.schmizz.sshj.SecurityProfile
import net.schmizz.sshj.transport.kex.MLKEM768X25519SHA256
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.Security

/** Connection-level proof that the app's SFTP stack negotiates the
 *  post-quantum key exchange mlkem768x25519-sha256 and still authenticates
 *  with a pasted Ed25519 key, against a real OpenSSH server.
 *
 *  The test spawns a dedicated sandbox sshd on localhost (generated host key,
 *  the generated fixture user key, VERBOSE logging) and drives [SftpFs]
 *  itself: the same BC provider registration, DEFAULT profile, TOFU host-key
 *  pinning and paste-key parsing the app uses. sshj silently omits the PQ kex
 *  when its ML-KEM implementation is unreachable, so the negotiated algorithm
 *  is read back from the SERVER log, not assumed from the version bump.
 *
 *  Runs on the build host only (skips when sshd/ssh-keygen are missing). The
 *  JVM here is JDK 17: no javax.crypto.KEM, so sshj uses the Bouncy Castle
 *  lightweight ML-KEM fallback, the same path Android takes. */
class PqKexConnectionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun haveCommand(cmd: String): Boolean {
        val builder = ProcessBuilder("sh", "-c", "command -v $cmd")
            .redirectErrorStream(true)
        val process = builder.start()
        process.inputStream.bufferedReader().readText()
        return process.waitFor() == 0
    }

    private fun run(cmd: List<String>): String {
        val process = ProcessBuilder(cmd).redirectErrorStream(true)
        val proc = process.start()
        val out = proc.inputStream.bufferedReader().readText()
        Assume.assumeTrue("command failed: $cmd\n$out", proc.waitFor() == 0)
        return out
    }

    private fun registerBcLikeTheApp() {
        if (Security.getProvider("BC")?.javaClass != BouncyCastleProvider::class.java) {
            Security.removeProvider("BC")
            Security.insertProviderAt(BouncyCastleProvider(), 1)
        }
    }

    /** Start a sandbox sshd: its own host key, port, pidfile and log under
     *  [dir], pubkey-only, sftp via internal-sftp. Returns the port and the
     *  log file; the log is where the negotiated kex gets read back from. */
    private fun startSshd(dir: File, pubKeyLine: String): Pair<Int, File> {
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        val hostKey = File(dir, "host_ed25519")
        val log = File(dir, "sshd.log")
        val authorized = File(dir, "authorized_keys")
        authorized.writeText("$pubKeyLine\n")
        File(dir, "sshd_config").writeText(
            """
            Port $port
            ListenAddress 127.0.0.1
            HostKey $hostKey
            PidFile ${File(dir, "sshd.pid")}
            LogLevel DEBUG1
            Subsystem sftp internal-sftp
            PubkeyAuthentication yes
            PasswordAuthentication no
            KbdInteractiveAuthentication no
            AuthorizedKeysFile $authorized
            StrictModes no
            UsePAM no
            """.trimIndent()
        )
        run(listOf("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-C", "fixture-host-key", "-f", hostKey.absolutePath))
        // -D foreground, -E dedicated log; sshd logs the negotiated kex at VERBOSE.
        // sshd re-execs itself for session children and refuses a bare "sshd"
        // argv[0], so spawn the absolute path.
        val sshdPath = run(listOf("sh", "-c", "command -v sshd")).trim()
        val process = ProcessBuilder(
            sshdPath, "-D", "-e", "-f", File(dir, "sshd_config").absolutePath, "-E", log.absolutePath
        ).start()
        val deadline = System.currentTimeMillis() + 15_000
        var open = false
        while (System.currentTimeMillis() < deadline) {
            if (!process.isAlive) {
                throw AssertionError("sshd exited early:\n${log.readText()}")
            }
            open = try {
                ServerSocket().use { s ->
                    s.bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
                    java.net.Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500); true }
                }
            } catch (_: Exception) {
                false
            }
            if (open) break
            Thread.sleep(200)
        }
        Assume.assumeTrue("sshd never opened its port:\n${log.readText()}", open)
        return port to log
    }

    private fun logLines(log: File, marker: String): List<String> =
        log.readLines().filter { marker in it }

    @Test
    fun mlkemKexNegotiatedAndEd25519AuthAccepted() {
        Assume.assumeTrue(
            "sshd/ssh-keygen needed for this test",
            haveCommand("sshd") && haveCommand("ssh-keygen")
        )
        SshKeyGen.requireSshKeygen()
        registerBcLikeTheApp()

        // The trap this guards against: sshj silently omits mlkem768x25519-sha256
        // when its BC ML-KEM is unreachable. Probe it directly before connecting.
        assertTrue(
            "sshj cannot reach an ML-KEM implementation: the PQ kex would be silently omitted",
            MLKEM768X25519SHA256.isSupported()
        )
        val offered = SecurityProfile.DEFAULT.keyExchangeFactories.map { it.name }
        assertTrue(
            "DEFAULT profile does not offer mlkem768x25519-sha256: $offered",
            "mlkem768x25519-sha256" in offered
        )
        println("PQ test JVM: ${System.getProperty("java.version")}")

        val user = System.getProperty("user.name")
        // The pasted user key is generated at runtime (SshKeyGen; nothing
        // key-shaped is tracked), then loaded through the app's exact
        // paste-key path as the secret text.
        val keyDir = tmp.newFolder("userkey")
        SshKeyGen.generate(keyDir, "user_ed25519", "ed25519")
        val keyText = SshKeyGen.read(File(keyDir, "user_ed25519"))
        val pubKeyLine = SshKeyGen.read(File(keyDir, "user_ed25519.pub")).trim()

        val (port, log) = startSshd(tmp.newFolder("sshd"), pubKeyLine)
        // Sandbox scratch dir under /tmp that the SFTP ops touch: nothing in
        // the user's home is listed, touched or logged into the repo.
        val scratch = tmp.newFolder("scratch")
        File(scratch, "marker.txt").writeText("pq")

        fun connection(knownHostKey: String?, onLearned: (String) -> Unit = {}) = SftpFs(
            StoredConnection(
                id = "pq-test", name = "pq-test", host = "127.0.0.1", port = port,
                user = user, authType = AuthType.KEY, secret = keyText, knownHostKey = knownHostKey,
            ),
            onHostKeyLearned = onLearned,
        )

        // TOFU first connect: the app's exact stack, host key learned on the way in.
        val learned = mutableListOf<String>()
        val tofu = connection(null) { learned.add(it) }
        val home = runBlocking { tofu.startFolder() }
        assertTrue("startFolder should resolve an absolute home", home.startsWith("/"))
        assertTrue(
            "host key fingerprint should be learned on first connect, got $learned",
            learned.singleOrNull()?.matches(Regex("([0-9a-f]{2}:){15}[0-9a-f]{2}")) == true
        )
        val markerSeen = runBlocking { tofu.list(scratch.absolutePath).any { it.name == "marker.txt" } }
        assertTrue("SFTP listing should see the sandbox marker", markerSeen)
        tofu.disconnect()

        // Second connect with the learned pin: a saved connection must reconnect
        // without re-trusting after the upgrade.
        val pinned = connection(learned.first())
        val homePinned = runBlocking { pinned.startFolder() }
        assertEquals("pinned reconnect should resolve the same home", home, homePinned)
        pinned.disconnect()

        // A wrong pin must refuse: pins keep their meaning across the
        // upgrade. The fake fingerprint is a digest so it reads as a real
        // pin without matching any real key.
        val wrong = connection("6e:7f:5d:60:d6:54:a8:1b:f3:bf:b2:0b:4b:c4:31:9e")
        var refused = false
        try {
            runBlocking { wrong.startFolder() }
        } catch (_: Exception) {
            refused = true
        }
        assertTrue("a wrong host-key pin must be refused", refused)
        wrong.disconnect()

        // The actual proof, from the server's own log (OpenSSH 10.x logs the
        // negotiated kex at DEBUG1; no secrets appear at this level).
        val kexLines = logLines(log, "kex: algorithm:")
        println("server kex lines: $kexLines")
        assertTrue(
            "server did not negotiate mlkem768x25519-sha256; got $kexLines",
            kexLines.any { "kex: algorithm: mlkem768x25519-sha256" in it }
        )
        val authLines = logLines(log, "Accepted publickey")
        println("server auth lines: $authLines")
        assertTrue("server accepted no publickey auth", authLines.isNotEmpty())
        assertTrue("publickey auth was not ED25519", authLines.any { "ED25519" in it })
    }
}
