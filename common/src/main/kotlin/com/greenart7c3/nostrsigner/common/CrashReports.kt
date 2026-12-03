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
        Regex("(?<![A-Za-z0-9])(${NOSTR_BECH32_PREFIXES.joinToString("|")})1[$BECH32_ALPHABET]{6,}(?![$BECH32_ALPHABET])")

    private val HEX_KEY_OR_EVENT_ID = Regex("(?<![0-9a-fA-F])[0-9a-f]{64}(?![0-9a-fA-F])")

    private val BASE64_CIPHERTEXT_OR_PAYLOAD = Regex("(?<![A-Za-z0-9+/])[A-Za-z0-9+/]{32,}={0,2}(?![A-Za-z0-9+/=])")
}
