package com.greenart7c3.nostrsigner.models

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.icu.text.DateFormat as IcuDateFormat
import android.icu.util.TimeZone as IcuTimeZone
import android.os.LocaleList
import android.text.format.DateFormat
import androidx.compose.ui.platform.Clipboard
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.DataStoreAccess
import com.greenart7c3.nostrsigner.service.RemoteBunkerClient
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip06KeyDerivation.Nip06
import com.vitorpamplona.quartz.nip17Dm.messages.ChatMessageEvent
import com.vitorpamplona.quartz.nip49PrivKeyEnc.Nip49
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class ModelsCoverageTest {
    private val keyPair = KeyPair()
    private val peerKeyPair = KeyPair()
    private val peerHex = peerKeyPair.pubKey.toHexKey()
    private val remoteHex = KeyPair().pubKey.toHexKey()
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val context = mockk<Context>(relaxed = true)

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, DataStoreAccess, RemoteBunkerClient)
            mockkStatic(DateFormat::class, IcuDateFormat::class, IcuTimeZone::class)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkObject(AmberLog, DataStoreAccess, RemoteBunkerClient)
            unmockkStatic(DateFormat::class, IcuDateFormat::class, IcuTimeZone::class)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, DataStoreAccess, RemoteBunkerClient, answers = true, recordedCalls = true)
        clearStaticMockk(DateFormat::class, IcuDateFormat::class, IcuTimeZone::class)
        every { AmberLog.e(any(), any<String>(), any()) } just runs
    }

    private fun localAccount(keyAccessCheck: () -> Unit = {}) = Account(
        signer = NostrSignerInternal(keyPair),
        name = MutableStateFlow("Alice"),
        picture = MutableStateFlow(""),
        signPolicy = 1,
        didBackup = false,
        scope = scope,
        appContext = context,
        keyAccessCheck = keyAccessCheck,
    )

    private fun proxyAccount() = Account(
        signer = NostrSignerInternal(KeyPair()),
        name = MutableStateFlow("Bunker"),
        picture = MutableStateFlow(""),
        signPolicy = 0,
        didBackup = true,
        scope = scope,
        appContext = context,
        keyAccessCheck = {},
        proxy = ProxyAccountMetadata(
            remotePubkey = remoteHex,
            relays = listOf(NormalizedRelayUrl("wss://relay.example.com/")),
            bunkerName = "Bunker",
        ),
    )

    @Test
    fun `Account local and proxy signing state updates and key export work`() = runBlocking {
        val local = localAccount()
        assertFalse(local.isProxy)
        assertEquals(1, local.signPolicy)
        local.signPolicy = 2
        assertEquals(2, local.signPolicy)
        local.didBackup = true
        assertTrue(local.didBackup)
        local.name.value = "Alice2"
        assertEquals(local, local.saveable.value.account)

        val template = EventTemplate<Event>(1000L, 1, emptyArray(), "hello world")
        val signed = local.sign(template)
        assertEquals(local.hexKey, signed.pubKey)
        val signedSync = local.signSync<Event>(1000L, 1, emptyArray(), "sync")
        assertEquals("sync", signedSync.content)

        val nip17 = local.createMessageNIP17(
            ChatMessageEvent.build("secret dm", listOf(com.vitorpamplona.quartz.nip01Core.tags.people.PTag(peerHex))),
        )
        assertNotNull(nip17.msg)

        val nsec = local.keyExport.getNsec()
        assertTrue(nsec.startsWith("nsec1"))
        val ncryptsec = local.keyExport.nip49Encrypt("pw123")
        assertEquals(keyPair.privKey!!.toHexKey(), Nip49().decrypt(ncryptsec, "pw123"))

        val proxy = proxyAccount()
        assertTrue(proxy.isProxy)
        assertEquals(2, proxy.signPolicy)
        proxy.signPolicy = 0
        assertEquals(2, proxy.signPolicy)

        coEvery { RemoteBunkerClient.remoteSignEvent(proxy, template) } returns signed
        assertEquals(signed, proxy.sign(template))
        coEvery { RemoteBunkerClient.remoteSignEventSync(proxy, 1L, 1, any(), "x") } returns signedSync
        assertEquals(signedSync, proxy.signSync(1L, 1, emptyArray(), "x"))
        coEvery { RemoteBunkerClient.remoteSignPsbt(proxy, "psbt") } returns "signed-psbt"
        assertEquals("signed-psbt", proxy.signPsbt("psbt"))
        coEvery { RemoteBunkerClient.remoteDecryptZapEvent(proxy, "zap") } returns "decrypted-zap"
        assertEquals("decrypted-zap", proxy.decryptZapEvent("zap"))

        assertTrue(runCatching { proxy.createMessageNIP17(mockk()) }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { proxy.keyExport.getNsec() }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { proxy.keyExport.nip49Encrypt("pw") }.exceptionOrNull() is IllegalStateException)
        assertEquals("", proxy.keyExport.seedWords())
        proxy.keyExport.copyToClipboard(mockk<Clipboard>(relaxed = true))
    }

    @Test
    fun `AccountKeyExport seedWords repairs nip44-encrypted mnemonic and copyToClipboard handles lock error`() = runBlocking {
        val local = localAccount()
        val validMnemonic = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        assertTrue(Nip06().isValidMnemonic(validMnemonic))

        coEvery { DataStoreAccess.getEncryptedKey(context, local.npub, DataStoreAccess.SEED_WORDS) } returns validMnemonic
        assertEquals(validMnemonic, local.keyExport.seedWords())

        val encryptedMnemonic = local.crypto.nip44Encrypt(validMnemonic, local.hexKey)
        coEvery { DataStoreAccess.getEncryptedKey(context, local.npub, DataStoreAccess.SEED_WORDS) } returns encryptedMnemonic
        coEvery { DataStoreAccess.saveEncryptedKey(context, local.npub, DataStoreAccess.SEED_WORDS, validMnemonic) } just runs
        assertEquals(validMnemonic, local.keyExport.seedWords())
        coVerify { DataStoreAccess.saveEncryptedKey(context, local.npub, DataStoreAccess.SEED_WORDS, validMnemonic) }

        coEvery { DataStoreAccess.getEncryptedKey(context, local.npub, DataStoreAccess.SEED_WORDS) } returns "corrupt-not-mnemonic"
        coEvery { DataStoreAccess.saveEncryptedKey(context, local.npub, DataStoreAccess.SEED_WORDS, "") } just runs
        assertEquals("", local.keyExport.seedWords())

        val locked = localAccount(keyAccessCheck = { throw SecurityException("locked") })
        locked.keyExport.copyToClipboard(mockk<Clipboard>(relaxed = true))
        assertFalse(locked.didBackup)

        val badZap = """{"id":"${"a".repeat(64)}","pubkey":"${local.hexKey}","created_at":1,"kind":9734,"tags":[],"content":"x","sig":"${"b".repeat(128)}"}"""
        assertNull(local.decryptZapEvent(badZap))
    }

    @Test
    fun `AccountCrypto covers local and proxy nip04 nip44 nip44v3 and auto decrypt`() = runBlocking {
        val local = localAccount()
        val peer = Account(
            signer = NostrSignerInternal(peerKeyPair),
            name = MutableStateFlow("Bob"),
            picture = MutableStateFlow(""),
            signPolicy = 1,
            didBackup = true,
            scope = scope,
            keyAccessCheck = {},
        )

        val nip44Cipher = local.crypto.nip44Encrypt("hello44", peerHex)
        assertEquals("hello44", peer.crypto.nip44Decrypt(nip44Cipher, local.hexKey))
        assertEquals("hello44", peer.crypto.decrypt(nip44Cipher, local.hexKey))

        val nip04Cipher = local.crypto.nip04Encrypt("hello04", peerHex)
        assertEquals("hello04", peer.crypto.nip04Decrypt(nip04Cipher, local.hexKey))
        assertEquals("hello04", peer.crypto.decrypt(nip04Cipher, local.hexKey))

        val v3Cipher = local.crypto.nip44v3Encrypt("secret-v3".toByteArray(), peerHex, 30000, "wallet")
        assertArrayEquals("secret-v3".toByteArray(), peer.crypto.nip44v3Decrypt(v3Cipher, local.hexKey, 30000, "wallet"))

        val proxy = proxyAccount()
        coEvery { RemoteBunkerClient.remoteEncrypt(proxy, "p", peerHex, true) } returns "r44"
        coEvery { RemoteBunkerClient.remoteEncrypt(proxy, "p", peerHex, false) } returns "r04"
        coEvery { RemoteBunkerClient.remoteDecrypt(proxy, "c", peerHex, true) } returns "d44"
        coEvery { RemoteBunkerClient.remoteDecrypt(proxy, "c", peerHex, false) } returns "d04"
        coEvery { RemoteBunkerClient.remoteDecryptAuto(proxy, "c", peerHex) } returns "dauto"

        assertEquals("r44", proxy.crypto.nip44Encrypt("p", peerHex))
        assertEquals("r04", proxy.crypto.nip04Encrypt("p", peerHex))
        assertEquals("d44", proxy.crypto.nip44Decrypt("c", peerHex))
        assertEquals("d04", proxy.crypto.nip04Decrypt("c", peerHex))
        assertEquals("dauto", proxy.crypto.decrypt("c", peerHex))
        assertTrue(runCatching { proxy.crypto.nip44v3Encrypt("x".toByteArray(), peerHex, 1, "s") }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { proxy.crypto.nip44v3Decrypt("x", peerHex, 1, "s") }.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun `AppIconSelection covers all 36 style and color variants`() {
        assertEquals(36, AppIconSelection.ALL.size)
        assertEquals("MainActivity", AppIconSelection.DEFAULT.aliasSimpleName)
        assertEquals("com.greenart7c3.nostrsigner.MainActivity", AppIconSelection.DEFAULT.aliasClassName)
        assertEquals("ic_launcher", AppIconSelection.DEFAULT.mipmapName)

        val names = mutableSetOf<String>()
        val mipmaps = mutableSetOf<String>()
        for (selection in AppIconSelection.ALL) {
            names += selection.aliasSimpleName
            mipmaps += selection.mipmapName
            assertNotNull(selection.previewBackgroundBrush)
            assertNotEquals(0, selection.foregroundDrawableRes)
        }
        assertEquals(36, names.size)
        assertEquals(36, mipmaps.size)
    }

    @Test
    fun `TimeUtils formats 12h 24h withSeconds and warmUp using cached formatters`() {
        val icuFormatter = mockk<IcuDateFormat>(relaxed = true)
        val icuTz = mockk<IcuTimeZone>(relaxed = true)
        every { IcuTimeZone.getTimeZone(any<String>()) } returns icuTz
        every { IcuDateFormat.getInstanceForSkeleton(any<String>(), any<Locale>()) } returns icuFormatter
        every { icuFormatter.format(any<Date>()) } returns "12 Dec 14:30"

        val localeList = mockk<LocaleList> { every { get(0) } returns Locale.US }
        val config = mockk<Configuration>(relaxed = true) { every { locales } returns localeList }
        val resources = mockk<Resources> { every { configuration } returns config }
        val ctx = mockk<Context> { every { this@mockk.resources } returns resources }

        every { DateFormat.is24HourFormat(ctx) } returns true
        assertEquals("12 Dec 14:30", TimeUtils.formatDateTime(ctx, 1_700_000_000_000L, withSeconds = false))
        assertEquals("12 Dec 14:30", TimeUtils.formatDateTime(ctx, 1_700_000_000_000L, withSeconds = true))

        every { DateFormat.is24HourFormat(ctx) } returns false
        every { localeList.get(0) } returns null
        TimeUtils.warmUp(ctx)
    }
}
