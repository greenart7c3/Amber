package com.greenart7c3.nostrsigner.models

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.platform.Clipboard
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.DataStoreAccess
import com.greenart7c3.nostrsigner.KeystorePolicy
import com.greenart7c3.nostrsigner.common.psbt.PsbtSighashPolicy
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.secret_key_copied_to_clipboard
import com.greenart7c3.nostrsigner.service.RemoteBunkerClient
import com.greenart7c3.nostrsigner.ui.setSensitiveClip
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.HexKey
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip06KeyDerivation.Nip06
import com.vitorpamplona.quartz.nip17Dm.NIP17Factory
import com.vitorpamplona.quartz.nip17Dm.messages.ChatMessageEvent
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.nip19Bech32.toNsec
import com.vitorpamplona.quartz.nip49PrivKeyEnc.Nip49
import com.vitorpamplona.quartz.nip57Zaps.PrivateZapRequestBuilder
import com.vitorpamplona.quartz.nip57Zaps.ZapRequestEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

@Stable
class Account(
    val signer: NostrSignerInternal,
    val name: MutableStateFlow<String>,
    val picture: MutableStateFlow<String>,
    signPolicy: Int,
    didBackup: Boolean,
    private val scope: CoroutineScope,
    appContext: Context? = null,
    private val keyAccessCheck: () -> Unit = {
        KeystorePolicy.requireAccess(checkNotNull(appContext) { "No context to check the device lock with" })
    },
    val proxy: ProxyAccountMetadata? = null,
) {
    val isProxy: Boolean get() = proxy != null

    val hexKey: HexKey = proxy?.remotePubkey ?: signer.keyPair.pubKey.toHexKey()

    val npub: String = hexKey.hexToByteArray().toNpub()

    val crypto: AccountCrypto = AccountCrypto(this)

    val keyExport: AccountKeyExport = AccountKeyExport(this, scope, appContext)

    var signPolicy: Int = if (proxy != null) PROXY_SIGN_POLICY else signPolicy
        set(value) {
            val effective = if (isProxy) PROXY_SIGN_POLICY else value
            if (field != effective) {
                field = effective
                _saveable.value = AccountState(this)
            }
        }

    var didBackup: Boolean = didBackup
        set(value) {
            if (field != value) {
                field = value
                _saveable.value = AccountState(this)
            }
        }

    private val _saveable = MutableStateFlow(AccountState(this))
    val saveable = _saveable.asStateFlow()

    init {
        scope.launch {
            combine(name, picture) { _, _ -> }.drop(1).collect {
                _saveable.value = AccountState(this@Account)
            }
        }
    }

    internal fun requirePrivateKeyAccess() = keyAccessCheck()

    suspend fun <T : Event> sign(eventTemplate: EventTemplate<T>): T {
        requirePrivateKeyAccess()
        if (isProxy) {
            @Suppress("UNCHECKED_CAST")
            return RemoteBunkerClient.remoteSignEvent(this, eventTemplate) as T
        }
        return signer.sign(eventTemplate)
    }

    @Suppress("RunBlocking")
    fun <T : Event> signSync(
        createdAt: Long,
        kind: Int,
        tags: Array<Array<String>>,
        content: String,
    ): T {
        requirePrivateKeyAccess()
        if (isProxy) {
            @Suppress("UNCHECKED_CAST")
            return runBlocking {
                RemoteBunkerClient.remoteSignEventSync(this@Account, createdAt, kind, tags, content)
            } as T
        }
        return signer.signerSync.sign(createdAt, kind, tags, content)
    }

    suspend fun signPsbt(psbtHex: String): String {
        requirePrivateKeyAccess()
        if (isProxy) return RemoteBunkerClient.remoteSignPsbt(this, psbtHex)
        PsbtSighashPolicy.requireCommitsToAllOutputs(psbtHex, signer.keyPair.pubKey)
        return signer.signPsbt(psbtHex)
    }

    @Suppress("RunBlocking")
    fun decryptZapEvent(
        data: String,
    ): String? {
        requirePrivateKeyAccess()
        if (isProxy) {
            return runBlocking { RemoteBunkerClient.remoteDecryptZapEvent(this@Account, data) }
        }
        val event = Event.fromJson(data) as ZapRequestEvent
        return try {
            PrivateZapRequestBuilder().decryptZapEvent(
                event = event,
                signer = signer.signerSync,
            ).toJson()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        }
    }

    suspend fun createMessageNIP17(template: EventTemplate<ChatMessageEvent>): NIP17Factory.Result {
        requirePrivateKeyAccess()
        check(!isProxy) { "Bunker proxy accounts cannot build NIP-17 messages locally" }
        return NIP17Factory().createMessageNIP17(template, signer)
    }

    private companion object {
        const val PROXY_SIGN_POLICY = 2
    }
}

class AccountKeyExport internal constructor(
    private val account: Account,
    private val scope: CoroutineScope,
    private val appContext: Context?,
) {
    private fun requireContext(): Context = checkNotNull(appContext) { "Account has no application context" }

    fun nip49Encrypt(password: String): String {
        account.requirePrivateKeyAccess()
        check(!account.isProxy) { "Bunker proxy accounts have no local nsec" }
        return Nip49().encrypt(account.signer.keyPair.privKey!!.toHexKey(), password)
    }

    suspend fun seedWords(): String {
        if (account.isProxy) return ""
        account.requirePrivateKeyAccess()
        val stored = runCatching { DataStoreAccess.getEncryptedKey(requireContext(), account.npub, DataStoreAccess.SEED_WORDS) }.getOrNull() ?: ""

        if (stored.isNotEmpty() && !Nip06().isValidMnemonic(stored)) {
            val repaired = runCatching { account.crypto.nip44Decrypt(stored, account.hexKey) }.getOrNull()
                ?.takeIf { Nip06().isValidMnemonic(it) }
                .orEmpty()
            runCatching {
                DataStoreAccess.saveEncryptedKey(requireContext(), account.npub, DataStoreAccess.SEED_WORDS, repaired)
            }
            return repaired
        }
        return stored
    }

    fun getNsec(): String {
        account.requirePrivateKeyAccess()
        check(!account.isProxy) { "Bunker proxy accounts have no local nsec" }
        return account.signer.keyPair.privKey!!.toNsec()
    }

    fun copyToClipboard(clipboardManager: Clipboard) {
        if (account.isProxy) return
        scope.launch {
            val nsec = try {
                getNsec()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                AmberLog.e(Amber.TAG, "Failed to export secret key for clipboard", e)
                return@launch
            }
            account.didBackup = true
            scope.launch(Dispatchers.Main) {
                clipboardManager.setSensitiveClip(requireContext(), nsec)

                Toast.makeText(
                    requireContext(),
                    getStringBlocking(Res.string.secret_key_copied_to_clipboard),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
}

@Immutable
data class ProxyAccountMetadata(
    val remotePubkey: String,
    val relays: List<NormalizedRelayUrl>,
    val bunkerName: String,
    val remoteSignerPubkey: String = remotePubkey,
)

@Immutable
class AccountState(val account: Account)
