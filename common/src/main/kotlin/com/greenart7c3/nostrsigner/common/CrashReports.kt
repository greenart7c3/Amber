package com.greenart7c3.nostrsigner.common

import java.util.concurrent.TimeoutException

object CrashReports {
    fun isJunkReport(e: Throwable): Boolean = isPlatformFinalizerTimeout(e)

    private fun isPlatformFinalizerTimeout(e: Throwable): Boolean = e is TimeoutException &&
        (
            e.message?.contains("finalize() timed out") == true ||
                e.stackTrace.any { it.className.startsWith($$"java.lang.Daemons$FinalizerDaemon") }
            )

    fun redactKeys(input: String): String = input
        .replace(NOSTR_BECH32_ENTITY, "<bech32>")
        .replace(HEX_KEY_OR_EVENT_ID, "<hexkey>")
        .replace(BASE64_CIPHERTEXT_OR_PAYLOAD, "<base64>")

    private const val BECH32_ALPHABET = "023456789acdefghjklmnpqrstuvwxyz"
    private val NOSTR_BECH32_PREFIXES = listOf("npub", "nsec", "note", "nprofile", "nevent", "naddr", "nrelay", "ncryptsec")
    private val NOSTR_BECH32_ENTITY =
        Regex("\\b(${NOSTR_BECH32_PREFIXES.joinToString("|")})1[$BECH32_ALPHABET]{6,}\\b")

    private val HEX_KEY_OR_EVENT_ID = Regex("\\b[0-9a-f]{64}\\b")

    private val BASE64_CIPHERTEXT_OR_PAYLOAD = Regex("\\b[A-Za-z0-9+/]{32,}={0,2}\\b")
}
