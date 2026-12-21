package com.greenart7c3.nostrsigner.desktop.core

import com.vitorpamplona.crypto.random.RandomInstance
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip06KeyDerivation.Bip39Mnemonics
import com.vitorpamplona.quartz.nip06KeyDerivation.Nip06
import com.vitorpamplona.quartz.nip19Bech32.bech32.bechToBytes
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.nip19Bech32.toNsec
import com.vitorpamplona.quartz.nip49PrivKeyEnc.Nip49
import com.vitorpamplona.quartz.utils.Hex
import kotlinx.coroutines.flow.MutableStateFlow

class DesktopAccount(
    val signer: NostrSignerInternal,
    val hexKey: String,
    val npub: String,
    val name: MutableStateFlow<String>,
    var signPolicy: Int,
    var didBackup: Boolean,
) {
    fun <T : Event> signSync(
        createdAt: Long,
        kind: Int,
        tags: Array<Array<String>>,
        content: String,
    ): T = signer.signerSync.sign(createdAt, kind, tags, content)

    suspend fun nip44Encrypt(plainText: String, toPublicKey: String): String = signer.nip44Encrypt(plainText, toPublicKey)

    suspend fun nip04Encrypt(plainText: String, toPublicKey: String): String = signer.nip04Encrypt(plainText, toPublicKey)

    suspend fun nip44Decrypt(cipherText: String, fromPublicKey: String): String = signer.nip44Decrypt(cipherText, fromPublicKey)

    suspend fun nip04Decrypt(cipherText: String, fromPublicKey: String): String = signer.nip04Decrypt(cipherText, fromPublicKey)

    suspend fun decrypt(encryptedContent: String, fromPublicKey: String): String = signer.decrypt(encryptedContent, fromPublicKey)

    fun getNsec(): String = signer.keyPair.privKey!!.toNsec()

    fun nip49Encrypt(password: String): String = Nip49().encrypt(signer.keyPair.privKey!!.toHexKey(), password)

    internal fun wipe() {
        signer.keyPair.privKey?.fill(0)
    }
}

object AccountManager {
    fun parseKey(key: String, password: String = ""): Result<KeyPair> = runCatching {
        val trimmed = key.trim()
        if (trimmed.startsWith("ncryptsec")) {
            val newKey = Nip49().decrypt(trimmed, password)
            KeyPair(Hex.decode(newKey))
        } else if (trimmed.startsWith("nsec")) {
            KeyPair(privKey = trimmed.bechToBytes())
        } else if (trimmed.contains(" ") && Nip06().isValidMnemonic(trimmed)) {
            KeyPair(privKey = Nip06().privateKeyFromMnemonic(trimmed))
        } else {
            KeyPair(Hex.decode(trimmed))
        }
    }

    fun generateSeedWords(): List<String> {
        while (true) {
            val entropy = RandomInstance.bytes(16)
            val words = Bip39Mnemonics.toMnemonics(entropy)
            if (words.toSet().size == 12) return words
        }
    }

    suspend fun addAccount(
        keyPair: KeyPair,
        name: String = "",
        seedWords: String = "",
        signPolicy: Int = 1,
        didBackup: Boolean = true,
    ): DesktopAccount = restoreAccount(
        keyPair = keyPair,
        name = name,
        seedWords = seedWords.takeIf { it.isNotBlank() },
        signPolicy = signPolicy,
        didBackup = didBackup,
        setAsCurrent = true,
    )

    suspend fun restoreAccount(
        keyPair: KeyPair,
        name: String = "",
        picture: String = "",
        seedWords: String? = null,
        signPolicy: Int = 1,
        didBackup: Boolean = true,
        setAsCurrent: Boolean = false,
    ): DesktopAccount {
        try {
            val npub = keyPair.pubKey.toNpub()
            val existing = AccountsStore.get(npub)
            val resolvedName = name.ifBlank { existing?.name.orEmpty() }
            val resolvedPicture = picture.ifBlank { existing?.picture.orEmpty() }
            val resolvedSeed = when {
                !seedWords.isNullOrBlank() -> DesktopKeyStore.encrypt(seedWords, seedContext(npub))
                else -> existing?.encryptedSeedWords.orEmpty()
            }
            val merged = (existing ?: AccountRecord(npub = npub)).copy(
                name = resolvedName,
                picture = resolvedPicture,
                encryptedPrivKey = encryptPrivKey(keyPair.privKey!!, npub),
                encryptedSeedWords = resolvedSeed,
                signPolicy = signPolicy,
                didBackup = didBackup,
            )
            AccountsStore.upsert(merged)
            AmberDesktop.loadedAccount(npub)?.let { cached ->
                cached.name.value = resolvedName
                cached.signPolicy = signPolicy
                cached.didBackup = didBackup
            }
            if (setAsCurrent) {
                SettingsStore.update { it.copy(currentAccount = npub) }
            }
            return AmberDesktop.account(npub)!!
        } finally {
            keyPair.privKey?.fill(0)
        }
    }

    suspend fun loadAccount(npub: String): DesktopAccount? {
        val record = AccountsStore.get(npub) ?: return null
        val privKey = try {
            decryptPrivKey(record.encryptedPrivKey, npub)
        } catch (e: Exception) {
            AmberLogger.e("AccountManager", "Failed to decrypt key for $npub", e)
            return null
        }
        val keyPair = KeyPair(privKey = privKey)
        if (keyPair.pubKey.toNpub() != npub) {
            privKey.fill(0)
            AmberLogger.e("AccountManager", "The stored key for $npub belongs to a different account; refusing to load it")
            return null
        }
        return DesktopAccount(
            signer = NostrSignerInternal(keyPair),
            hexKey = keyPair.pubKey.toHexKey(),
            npub = npub,
            name = MutableStateFlow(record.name),
            signPolicy = record.signPolicy,
            didBackup = record.didBackup,
        )
    }

    suspend fun seedWords(npub: String): String {
        val record = AccountsStore.get(npub) ?: return ""
        if (record.encryptedSeedWords.isBlank()) return ""
        return runCatching { DesktopKeyStore.decrypt(record.encryptedSeedWords, seedContext(npub)) }.getOrDefault("")
    }

    private suspend fun encryptPrivKey(raw: ByteArray, npub: String): String {
        val hex = bytesToHex(raw)
        return try {
            DesktopKeyStore.encrypt(hex, privKeyContext(npub))
        } finally {
            hex.fill(0)
        }
    }

    private suspend fun decryptPrivKey(encrypted: String, npub: String): ByteArray = hexToBytesWipingHex(DesktopKeyStore.decryptToBytes(encrypted, privKeyContext(npub)))

    private const val HEX_DIGITS = "0123456789abcdef"

    private fun bytesToHex(raw: ByteArray): ByteArray {
        val out = ByteArray(raw.size * 2)
        raw.forEachIndexed { i, b ->
            out[i * 2] = HEX_DIGITS[(b.toInt() shr 4) and 0xF].code.toByte()
            out[i * 2 + 1] = HEX_DIGITS[b.toInt() and 0xF].code.toByte()
        }
        return out
    }

    private fun hexToBytesWipingHex(hex: ByteArray): ByteArray {
        try {
            require(hex.size % 2 == 0) { "Odd-length hex key" }
            val out = ByteArray(hex.size / 2)
            for (i in out.indices) {
                val hi = Character.digit(hex[i * 2].toInt(), 16)
                val lo = Character.digit(hex[i * 2 + 1].toInt(), 16)
                if (hi < 0 || lo < 0) {
                    out.fill(0)
                    throw IllegalArgumentException("Invalid hex key")
                }
                out[i] = ((hi shl 4) or lo).toByte()
            }
            return out
        } finally {
            hex.fill(0)
        }
    }

    private fun privKeyContext(npub: String) = "$npub/privkey"

    private fun seedContext(npub: String) = "$npub/seed"

    fun saveAccountMeta(account: DesktopAccount) {
        AccountsStore.update(account.npub) {
            it.copy(
                name = account.name.value,
                signPolicy = account.signPolicy,
                didBackup = account.didBackup,
            )
        }
    }
}
