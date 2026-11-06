package com.connor.filemanager.data

/** How a remote connection authenticates. */
enum class AuthType { PASSWORD, KEY }

/** One saved remote connection. [secret] holds the password, or the full
 *  OpenSSH private key text when [authType] is [AuthType.KEY]. */
data class StoredConnection(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val user: String,
    val authType: AuthType,
    val secret: String,
    /** md5 fingerprint (hex, colon separated) of the server host key, learned on
     *  first connect and pinned afterwards. Null until first successful connect. */
    val knownHostKey: String? = null,
)

/** Encrypts/decrypts the serialized connection blob at rest. */
interface SecretCipher {
    fun encrypt(plain: String): String
    fun decrypt(encoded: String): String
}
