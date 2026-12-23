package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.relays.LocalRelayServer
import com.greenart7c3.nostrsigner.desktop.core.AccountRecord
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.ProfileFetcher
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.ui.ProfileImages
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.metadata.MetadataEvent
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.utils.TimeUtils
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test

class ProfileFetcherTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun isolateDataDir() {
            val tmp = File.createTempFile("amber-test", "").apply {
                delete()
                mkdirs()
                deleteOnExit()
            }
            System.setProperty("user.home", tmp.absolutePath)
        }
    }

    @Test
    fun throttleMatchesTheAndroidRules() {
        val now = 10_000_000L
        val never = AccountRecord(npub = "npub1x")
        assertTrue(ProfileFetcher.shouldFetch(never, now))
        assertFalse("checked a minute ago waits for the 15-minute interval", ProfileFetcher.shouldFetch(never.copy(lastProfileCheck = now - 60), now))
        assertTrue(ProfileFetcher.shouldFetch(never.copy(lastProfileCheck = now - 16 * 60), now))
        assertFalse("metadata updated within the last day is not refetched", ProfileFetcher.shouldFetch(never.copy(lastMetadataUpdate = now - 3600, lastProfileCheck = now - 16 * 60), now))
        assertTrue(ProfileFetcher.shouldFetch(never.copy(lastMetadataUpdate = now - 25 * 3600, lastProfileCheck = now - 16 * 60), now))
    }

    @Test
    fun anOlderProfileFromALaterFetchDoesNotOverwriteANewerOne() {
        val signer = NostrSignerInternal(KeyPair())
        val npub = signer.keyPair.pubKey.toNpub()
        fun profile(createdAt: Long, name: String): MetadataEvent = signer.signerSync.sign(createdAt, MetadataEvent.KIND, emptyArray(), """{"name":"$name","picture":"https://example.com/$name.png"}""")
        AccountsStore.upsert(AccountRecord(npub = npub))

        ProfileFetcher.applyMetadata(npub, profile(2_000, "current"))
        val olderProfileFromALaterFetch = profile(1_000, "stale")
        ProfileFetcher.applyMetadata(npub, olderProfileFromALaterFetch)
        val afterStale = AccountsStore.get(npub)!!
        ProfileFetcher.applyMetadata(npub, profile(2_000, "same-time"))
        val afterSameTime = AccountsStore.get(npub)!!
        ProfileFetcher.applyMetadata(npub, profile(3_000, "newer"))
        val afterNewer = AccountsStore.get(npub)!!
        AccountsStore.delete(npub)

        assertEquals("current", afterStale.name)
        assertEquals("https://example.com/current.png", afterStale.picture)
        assertEquals("current", afterSameTime.name)
        assertEquals("newer", afterNewer.name)
        assertEquals(3_000L, afterNewer.metadataCreatedAt)
    }

    private fun newSilentLocalRelay(): LocalRelayServer = LocalRelayServer(
        logger = object : LocalRelayServer.Logger {
            override fun d(message: String) = Unit

            override fun i(message: String) = Unit

            override fun e(message: String, throwable: Throwable?) = Unit
        },
        approvedSenders = { emptySet() },
    )

    @Test
    fun refreshAllFetchesEveryAccountFromOneRelayWhateverTheThrottleSays() = runBlocking {
        val relay = newSilentLocalRelay()
        assertEquals(LocalRelayServer.Status.RUNNING, relay.start(0))
        val relayUrl = "ws://127.0.0.1:${relay.boundPort}/"
        val previous = SettingsStore.settings.value
        val http = OkHttpClient()
        try {
            SettingsStore.update { it.copy(defaultProfileRelays = listOf(relayUrl)) }
            val signers = (1..3).map { NostrSignerInternal(KeyPair()) }
            val opened = LinkedBlockingQueue<String>()
            val published = LinkedBlockingQueue<String>()
            val socket = http.newWebSocket(
                Request.Builder().url(relayUrl).build(),
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        opened.add("open")
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        published.add(text)
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        val detail = "failure: ${t.javaClass.simpleName}: ${t.message} (${response?.code})"
                        opened.add(detail)
                        published.add(detail)
                    }
                },
            )
            val openStatus = opened.poll(15, TimeUnit.SECONDS)
            assertEquals("relay websocket did not open: $openStatus", "open", openStatus)
            signers.forEachIndexed { index, signer ->
                val profile: MetadataEvent = signer.signerSync.sign(1_000, MetadataEvent.KIND, emptyArray(), """{"name":"user$index"}""")
                socket.send("[\"EVENT\",${profile.toJson()}]")
                val reply = published.poll(15, TimeUnit.SECONDS)
                assertTrue("relay did not accept the profile: $reply", reply?.contains("true") == true)
            }
            socket.close(1000, null)

            val now = TimeUtils.now()
            val npubs = signers.map { it.keyPair.pubKey.toNpub() }
            npubs.forEach { AccountsStore.upsert(AccountRecord(npub = it, lastProfileCheck = now)) }
            npubs.forEach { ProfileFetcher.refresh(it) }

            ProfileFetcher.refreshAll()

            val names = withTimeoutOrNull(20.seconds) {
                while (npubs.any { AccountsStore.get(it)?.name.isNullOrBlank() } || ProfileFetcher.isRefreshing.value) delay(100.milliseconds)
                npubs.map { AccountsStore.get(it)?.name }
            }
            npubs.forEach { AccountsStore.delete(it) }
            assertEquals(listOf("user0", "user1", "user2"), names)
        } finally {
            SettingsStore.update { previous }
            relay.stop()
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
        }
    }

    @Test
    fun fetchesNameAndPictureFromIndexers() = runBlocking {
        assumeTrue("Set AMBER_E2E=1 to run the relay round-trip test", System.getenv("AMBER_E2E") != null)

        val jackNpub = "npub1sg6plzptd64u62a878hep2kev88swjh3tw00gjsfl8f237lmu63q0uf63m"
        val npub = jackNpub
        AccountsStore.upsert(AccountRecord(npub = npub))
        ProfileFetcher.refresh(npub)

        val record = withTimeoutOrNull(90.seconds) {
            while (AccountsStore.get(npub)?.lastProfileCheck == 0L) delay(250.milliseconds)
            AccountsStore.get(npub)
        }
        AccountsStore.delete(npub)
        assertTrue("fetch did not finish", record != null)
        assertTrue("no name: $record", record!!.name.isNotBlank())
        assertTrue("no picture: $record", record.picture.startsWith("http"))
        assertTrue("no relay list: $record", record.userRelays.isNotEmpty())
        assertTrue("picture did not decode", ProfileImages.load(record.picture) != null)
    }
}
