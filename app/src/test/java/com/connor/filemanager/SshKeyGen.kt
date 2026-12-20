package com.connor.filemanager

import org.junit.Assume
import java.io.File

/** Generates throwaway SSH keys for tests with the host's ssh-keygen, the
 *  same way the e2e fixture does: nothing key-shaped is ever tracked in the
 *  repo (the push gate's PrivateKey detector blocks that), so the fixtures
 *  are created at runtime instead. Skips the test when ssh-keygen is
 *  missing. */
object SshKeyGen {

    fun requireSshKeygen() {
        val p = ProcessBuilder("sh", "-c", "command -v ssh-keygen")
        val process = p.start()
        process.inputStream.bufferedReader().readText()
        Assume.assumeTrue("ssh-keygen needed to generate key fixtures", process.waitFor() == 0)
    }

    /** Generate an unencrypted key pair into [dir]/[name](.pub). [format]
     *  maps to ssh-keygen -m for non-default containers (PEM, PKCS8). */
    fun generate(dir: File, name: String, type: String, bits: Int? = null, format: String? = null) {
        val cmd = mutableListOf(
            "ssh-keygen", "-q", "-t", type, "-N", "", "-C", "test-fixture",
            "-f", File(dir, name).absolutePath,
        )
        if (bits != null) cmd += listOf("-b", bits.toString())
        if (format != null) cmd += listOf("-m", format)
        val process = ProcessBuilder(cmd).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "ssh-keygen failed: $cmd\n$out" }
    }

    fun read(file: File): String = file.readText()
}
