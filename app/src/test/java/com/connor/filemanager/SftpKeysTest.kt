package com.connor.filemanager

import com.connor.filemanager.fs.SftpKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPair

/** The pasted-key loading path: every key type a connection can carry must
 *  still parse after the sshj 0.50 upgrade. The fixtures are generated at
 *  test runtime by [SshKeyGen] (nothing key-shaped is tracked in the repo). */
class SftpKeysTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var dir: File

    @Before
    fun generateFixtures() {
        SshKeyGen.requireSshKeygen()
        dir = tmp.newFolder("keys")
        SshKeyGen.generate(dir, "ed25519_openssh", "ed25519")
        SshKeyGen.generate(dir, "rsa_openssh", "rsa", bits = 2048)
        SshKeyGen.generate(dir, "ecdsa_openssh", "ecdsa", bits = 256)
        SshKeyGen.generate(dir, "rsa_pem_pkcs1", "rsa", bits = 2048, format = "PEM")
        SshKeyGen.generate(dir, "rsa_pkcs8", "rsa", bits = 2048, format = "PKCS8")
    }

    private fun key(name: String): String = SshKeyGen.read(File(dir, name))

    private fun load(name: String): KeyPair {
        val provider = SftpKeys.parse(key(name))
        val pub = provider.public
        val priv = provider.private
        assertNotNull("$name: no public key", pub)
        assertNotNull("$name: no private key", pub)
        return KeyPair(pub, priv)
    }

    @Test
    fun ed25519OpensshContainerParses() {
        val kp = load("ed25519_openssh")
        assertEquals("Ed25519", kp.public.algorithm)
    }

    @Test
    fun rsaOpensshContainerParses() {
        val kp = load("rsa_openssh")
        assertEquals("RSA", kp.public.algorithm)
    }

    @Test
    fun ecdsaOpensshContainerParses() {
        val kp = load("ecdsa_openssh")
        assertEquals("EC", kp.public.algorithm)
    }

    @Test
    fun rsaPemPkcs1Parses() {
        // The "otherwise" branch: PEM container without the openssh-key-v1
        // header goes to OpenSSHKeyFile (PKCS1 here).
        val kp = load("rsa_pem_pkcs1")
        assertEquals("RSA", kp.public.algorithm)
    }

    @Test
    fun rsaPemPkcs8Parses() {
        val kp = load("rsa_pkcs8")
        assertEquals("RSA", kp.public.algorithm)
    }

    @Test
    fun surroundingWhitespaceIsTolerated() {
        // The wizard stores what was pasted; trailing newline / spaces must not
        // break parsing (SftpKeys trims before dispatching on the header).
        val padded = "  \n" + key("ed25519_openssh") + "\n \n"
        val provider = SftpKeys.parse(padded)
        assertEquals("Ed25519", provider.public.algorithm)
    }
}
