package com.greenart7c3.nostrsigner.common.tor

import java.net.Authenticator
import java.net.PasswordAuthentication
import java.security.SecureRandom

object TorSocksAuthenticator : Authenticator() {
    private class Credentials(val port: Int, val username: String, val password: CharArray)

    @Volatile private var current: Credentials? = null

    private val random = SecureRandom()

    fun install() {
        setDefault(this)
    }

    fun newCredentials(): Pair<String, String> = randomToken() to randomToken()

    fun set(port: Int, username: String, password: String) {
        current = Credentials(port, username, password.toCharArray())
    }

    fun clear() {
        current = null
    }

    override fun getPasswordAuthentication(): PasswordAuthentication? {
        val credentials = current ?: return null
        val isOurListener = requestingProtocol?.startsWith("SOCKS", ignoreCase = true) == true &&
            requestingPort == credentials.port &&
            requestingSite?.isLoopbackAddress == true
        if (!isOurListener) return null
        return PasswordAuthentication(credentials.username, credentials.password.copyOf())
    }

    private fun randomToken(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
