package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.backup.BACKUP_D_TAG
import com.greenart7c3.nostrsigner.common.backup.BACKUP_KIND
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupPayload
import com.greenart7c3.nostrsigner.common.backup.encryptBackupPayload
import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.common.relays.LocalRelayServer
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.AppPermissionRecord
import com.greenart7c3.nostrsigner.desktop.core.AppRecord
import com.greenart7c3.nostrsigner.desktop.core.AppWithPermissions
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.DesktopApplicationBackup
import com.greenart7c3.nostrsigner.desktop.core.DesktopRelayBackupFetchResult
import com.greenart7c3.nostrsigner.desktop.core.OkHttpWebSocket
import com.greenart7c3.nostrsigner.desktop.core.TRANSPORT_NIP46
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebSocketListener
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebsocketBuilder
import com.vitorpamplona.quartz.utils.TimeUtils
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

class DesktopApplicationBackupTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun isolateDataDir() {
            val tmp = File.createTempFile("amber-relay-backup-test", "").apply {
                delete()
                mkdirs()
                deleteOnExit()
            }
            System.setProperty("user.home", tmp.absolutePath)
        }
    }

    private fun withLocalRelay(
        approvedSenders: () -> Set<String>,
        block: suspend (NormalizedRelayUrl, () -> NostrClient) -> Unit,
    ) = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val relay = LocalRelayServer(
            logger = object : LocalRelayServer.Logger {
                override fun d(message: String) = Unit

                override fun i(message: String) = Unit

                override fun e(message: String, throwable: Throwable?) = Unit
            },
            approvedSenders = approvedSenders,
        )
        relay.start(port)
        val relayUrl = RelayUrlNormalizer.normalize("ws://127.0.0.1:$port/")
        val http = OkHttpClient.Builder().pingInterval(10, TimeUnit.SECONDS).build()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val clientFactory: () -> NostrClient = {
            NostrClient(
                object : WebsocketBuilder {
                    override fun build(url: NormalizedRelayUrl, out: WebSocketListener) = OkHttpWebSocket(url, { http }, out)
                },
                scope,
            )
        }
        try {
            block(relayUrl, clientFactory)
        } finally {
            scope.cancel()
            relay.stop()
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
        }
    }

    private suspend fun publishAndroidOnlyBackup(
        account: DesktopAccount,
        relayUrl: NormalizedRelayUrl,
        clientFactory: () -> NostrClient,
    ) {
        val payload = BackupPayload(
            timestamp = TimeUtils.now() + 10,
            applications = listOf(
                BackupApplication("com.android.app", "Android App", emptyList(), "", "", "", account.hexKey, true, "", false, 1, false, 0L, 1L, "", true, emptyList()),
            ),
        )
        val encrypted = encryptBackupPayload(payload, account.signer.keyPair.privKey!!)
        val event = account.signSync<Event>(
            createdAt = TimeUtils.now() + 10,
            kind = BACKUP_KIND,
            tags = arrayOf(arrayOf("d", BACKUP_D_TAG), arrayOf("client", "amber")),
            content = encrypted,
        )
        val publisher = clientFactory()
        try {
            publisher.connect()
            assertTrue(publisher.publishAndConfirm(event, setOf(relayUrl), untilFirstAccept = true))
        } finally {
            publisher.close()
        }
    }

    @Test
    fun publishesFetchesPartitionsAndSelectivelyRestoresNip78Backup() {
        val account = runBlocking { AccountManager.addAccount(KeyPair(), name = "RelayUser") }
        withLocalRelay(approvedSenders = { setOf(account.hexKey) }) { relayUrl, clientFactory ->
            val app = AppWithPermissions(
                app = AppRecord("e".repeat(64), "Coracle", listOf("wss://bucket.coracle.social/"), pubKey = account.hexKey, isConnected = true, signPolicy = 1, localKey = generateBunkerPrivKey(), transport = TRANSPORT_NIP46),
                permissions = mutableListOf(AppPermissionRecord("SIGN_EVENT", 1, true, 4, Long.MAX_VALUE / 1000, 0L)),
            )
            AmberDesktop.store(account.npub).upsert(app)

            assertTrue(DesktopApplicationBackup.publishBackup(account, clientFactory, setOf(relayUrl)))
            AmberDesktop.store(account.npub).delete(app.app.key)
            assertNull(AmberDesktop.store(account.npub).lookup.getByKey(app.app.key))

            val fetched = DesktopApplicationBackup.fetchLatestPayload(account, clientFactory, setOf(relayUrl)) as DesktopRelayBackupFetchResult.Found
            assertEquals(listOf(app.app.key), fetched.partition.compatible.map { it.key })

            val restored = DesktopApplicationBackup.restoreApps(account, fetched.partition.compatible, updateFilters = false)
            assertEquals(1, restored.apps)
            assertEquals(1, restored.permissions)
            assertNotNull(AmberDesktop.store(account.npub).lookup.getByKey(app.app.key))

            publishAndroidOnlyBackup(account, relayUrl, clientFactory)
            val fetchedMixed = DesktopApplicationBackup.fetchLatestPayload(account, clientFactory, setOf(relayUrl)) as DesktopRelayBackupFetchResult.Found
            assertTrue(fetchedMixed.partition.compatible.isEmpty())
            assertEquals(1, fetchedMixed.partition.skippedAndroidNip55.size)
        }
    }
}
