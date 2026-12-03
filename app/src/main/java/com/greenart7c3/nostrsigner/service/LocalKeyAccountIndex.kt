package com.greenart7c3.nostrsigner.service

object LocalKeyAccountIndex {
    data class Match(val npub: String, val localPrivKey: String)

    @Volatile
    private var byLocalPubKey: Map<String, Match> = emptyMap()

    fun lookup(localPubKey: String): Match? = byLocalPubKey[localPubKey]

    fun localPubKeys(): Set<String> = byLocalPubKey.keys

    fun replaceAll(entries: Map<String, Match>) {
        byLocalPubKey = entries.toMap()
    }
}
