package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.asJsonArrayOrNull
import com.greenart7c3.nostrsigner.common.asJsonObjectOrNull
import com.greenart7c3.nostrsigner.common.backup.BACKUP_D_TAG
import com.greenart7c3.nostrsigner.common.backup.BACKUP_KIND
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupPermission
import com.greenart7c3.nostrsigner.common.backup.encryptBackupPayload
import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.common.stringValueOrNull
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AccountRecord
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.AppDirs
import com.greenart7c3.nostrsigner.desktop.core.CrashReporter
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccountBackup
import com.greenart7c3.nostrsigner.desktop.core.DesktopApplicationBackup
import com.greenart7c3.nostrsigner.desktop.core.DesktopKeyStore
import com.greenart7c3.nostrsigner.desktop.core.DesktopRelayBackupFetchResult
import com.greenart7c3.nostrsigner.desktop.core.FilePasswordStore
import com.greenart7c3.nostrsigner.desktop.core.KeystorePassword
import com.greenart7c3.nostrsigner.desktop.core.OsCredentialStore
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.PasswordStore
import com.greenart7c3.nostrsigner.desktop.core.ReportAssembler
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.core.StoreGenerations
import com.greenart7c3.nostrsigner.desktop.core.TorMode
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip19Bech32.toNsec
import com.vitorpamplona.quartz.utils.TimeUtils
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class DesktopBackupAndCryptoCoverageTest {
    @get:Rule
    val cleanup = DesktopSingletonCleanupRule()

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("amber-backup-crypto-test").toFile()
        CrashReporter.resetForTest()
        CrashReporter.dismiss()
        DesktopApplicationBackup.resetForTest()
    }

    @After
    fun tearDown() {
        CrashReporter.resetForTest()
        CrashReporter.dismiss()
        DesktopApplicationBackup.resetForTest()
        tempDir.deleteRecursively()
    }

    private fun backupAppFixture(accountHex: String): BackupApplication = BackupApplication(
        key = "a".repeat(64),
        name = "TestClient",
        relays = listOf("wss://relay.example.com/"),
        url = "https://example.com",
        icon = "",
        description = "desc",
        pubKey = accountHex,
        isConnected = true,
        secret = "",
        useSecret = false,
        signPolicy = 1,
        deleteAfter = 0L,
        lastUsed = TimeUtils.now(),
        localKey = generateBunkerPrivKey(),
        permissions = listOf(
            BackupPermission(
                type = "SIGN_EVENT",
                kind = 1,
                acceptable = true,
                rememberType = 4,
                acceptUntil = Long.MAX_VALUE / 1000,
                rejectUntil = 0L,
                relay = "",
            ),
        ),
    )

    @Test
    fun desktopApplicationBackupHandlesLockedEmptyAndExplicitRelays(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val acc = AccountManager.addAccount(KeyPair(), name = "BackupUser")
            DesktopApplicationBackup.inboxFetchTimeout = 150.milliseconds
            DesktopApplicationBackup.backupFetchTimeout = 150.milliseconds
            DesktopApplicationBackup.publishTimeoutSeconds = 1L

            assertTrue(DesktopApplicationBackup.publishBackup(acc))

            PassphraseLock.state.value = PassphraseLock.Status.LOCKED
            assertFalse(DesktopApplicationBackup.publishBackup(acc))
            assertTrue(DesktopApplicationBackup.fetchLatestPayload(acc) is DesktopRelayBackupFetchResult.Failed)
            var lockedThrown = false
            try {
                DesktopApplicationBackup.restoreApps(acc, listOf(backupAppFixture(acc.hexKey)), updateFilters = false)
            } catch (_: DesktopKeyStore.LockedException) {
                lockedThrown = true
            }
            assertTrue(lockedThrown)
            PassphraseLock.state.value = PassphraseLock.Status.DISABLED

            val restored = DesktopApplicationBackup.restoreApps(acc, listOf(backupAppFixture(acc.hexKey)), updateFilters = false)
            assertEquals(1, restored.apps)
            assertEquals(1, restored.permissions)

            val relay = RelayUrlNormalizer.normalize("wss://backup-test.example/")
            val publishedEvents = CopyOnWriteArrayList<String>()
            val okClient = {
                fakeNostrClient(scope) { sock, raw ->
                    val arr = AmberJson.parse(raw).asJsonArrayOrNull() ?: return@fakeNostrClient
                    if (arr.firstOrNull()?.stringValueOrNull() == "EVENT") {
                        publishedEvents += arr[1].toString()
                        val id = arr[1].asJsonObjectOrNull()?.get("id")?.stringValueOrNull().orEmpty()
                        sock.emitMessage("""["OK","$id",true,""]""")
                    }
                }
            }
            assertTrue(DesktopApplicationBackup.publishBackup(acc, clientFactory = okClient, explicitRelays = setOf(relay)))
            assertEquals(1, publishedEvents.size)
            assertFalse(DesktopApplicationBackup.publishBackup(acc, clientFactory = okClient, explicitRelays = emptySet()))
            assertFalse(DesktopApplicationBackup.publishBackup(acc, clientFactory = { fakeNostrClient(scope, failConnect = true) }, explicitRelays = setOf(relay)))
        } finally {
            scope.cancel()
        }
    }

    private fun backupReqClient(scope: CoroutineScope, vararg events: Event) = fakeNostrClient(scope) { sock, raw ->
        val arr = AmberJson.parse(raw).asJsonArrayOrNull() ?: return@fakeNostrClient
        if (arr.firstOrNull()?.stringValueOrNull() == "REQ") {
            val sub = arr[1].stringValueOrNull().orEmpty()
            val kind = arr[2].asJsonObjectOrNull()?.get("kinds")?.asJsonArrayOrNull()?.firstOrNull()?.toString()?.toIntOrNull()
            events.filter { it.kind == kind }.forEach { sock.emitMessage("""["EVENT","$sub",${it.toJson()}]""") }
            sock.emitMessage("""["EOSE","$sub"]""")
        } else if (arr.firstOrNull()?.stringValueOrNull() == "EVENT") {
            val id = arr[1].asJsonObjectOrNull()?.get("id")?.stringValueOrNull().orEmpty()
            sock.emitMessage("""["OK","$id",true,""]""")
        }
    }

    @Test
    fun desktopApplicationBackupResolvesInboxAndHandlesFetchOutcomes(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val acc = AccountManager.addAccount(KeyPair(), name = "FetchUser")
            DesktopApplicationBackup.inboxFetchTimeout = 150.milliseconds
            DesktopApplicationBackup.backupFetchTimeout = 150.milliseconds
            DesktopApplicationBackup.publishTimeoutSeconds = 1L
            DesktopApplicationBackup.restoreApps(acc, listOf(backupAppFixture(acc.hexKey)), updateFilters = false)

            val relay = RelayUrlNormalizer.normalize("wss://backup-inbox.example/")
            val inboxEvent = acc.signSync<Event>(
                createdAt = TimeUtils.now(),
                kind = 10002,
                tags = arrayOf(arrayOf("r", relay.url, "read"), arrayOf("r", "wss://write-only.example/", "write")),
                content = "",
            )
            val validEncrypted = encryptBackupPayload(DesktopAccountBackup.buildDesktopBackupPayload(acc.npub), acc.signer.keyPair.privKey!!)
            val backupEvent = acc.signSync<Event>(TimeUtils.now(), BACKUP_KIND, arrayOf(arrayOf("d", BACKUP_D_TAG)), validEncrypted)
            SettingsStore.update { it.copy(defaultProfileRelays = listOf(relay.url)) }
            AccountsStore.update(acc.npub) { it.copy(userRelays = listOf(relay.url)) }

            val resolvingClient = { backupReqClient(scope, inboxEvent, backupEvent) }
            assertTrue(DesktopApplicationBackup.publishBackup(acc, clientFactory = resolvingClient))
            assertTrue(DesktopApplicationBackup.fetchLatestPayload(acc, clientFactory = resolvingClient) is DesktopRelayBackupFetchResult.Found)

            assertEquals(
                DesktopRelayBackupFetchResult.NoBackupFound,
                DesktopApplicationBackup.fetchLatestPayload(acc, clientFactory = { backupReqClient(scope) }, explicitRelays = setOf(relay)),
            )

            val badEvent = acc.signSync<Event>(TimeUtils.now(), BACKUP_KIND, arrayOf(arrayOf("d", BACKUP_D_TAG)), "not-valid-cipher")
            assertTrue(
                DesktopApplicationBackup.fetchLatestPayload(acc, clientFactory = { backupReqClient(scope, badEvent) }, explicitRelays = setOf(relay))
                    is DesktopRelayBackupFetchResult.Failed,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun crashReporterCoversReportAssemblySaveInstallDismissAndFilters() {
        val rootCause = IllegalArgumentException("secret nsec1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq555555")
        val outer = RuntimeException("wrapper in ${System.getProperty("user.home")}/file", rootCause)

        val report = ReportAssembler.buildReport(outer, includeMessages = true)
        assertTrue(report.contains("Cause:"))
        assertTrue(report.contains("~"))
        assertFalse(ReportAssembler.buildReport(outer, includeMessages = false).contains("wrapper in"))

        CrashReporter.save(IllegalStateException("real desktop failure"))
        assertNotNull(CrashReporter.pending.value)
        CrashReporter.install()
        assertNotNull(CrashReporter.pending.value)
        CrashReporter.dismiss()
        assertNull(CrashReporter.pending.value)

        assertFalse(CrashReporter.isAllowedDeveloperRelay(RelayUrlNormalizer.normalize("ws://127.0.0.1:8080/"), allowOnion = true))
        assertFalse(CrashReporter.isAllowedDeveloperRelay(RelayUrlNormalizer.normalize("ws://abc.onion/"), allowOnion = false))
        assertTrue(CrashReporter.isAllowedDeveloperRelay(RelayUrlNormalizer.normalize("ws://abc.onion/"), allowOnion = true))
        assertTrue(CrashReporter.isAllowedDeveloperRelay(RelayUrlNormalizer.normalize("wss://relay.example.com/"), allowOnion = false))

        val onionOnly = listOf(RelayUrlNormalizer.normalize("ws://abc.onion/"))
        assertTrue(CrashReporter.discoveryRelaysFor(onionOnly, allowOnion = false).isNotEmpty())
        assertEquals(onionOnly.toSet(), CrashReporter.discoveryRelaysFor(onionOnly, allowOnion = true))
    }

    @Test
    fun crashReporterCoversSendWithEmptyAndResolvedDeveloperRelays(): Unit = runBlocking {
        val acc = AccountManager.addAccount(KeyPair(), name = "CrashUser")
        assertFalse(CrashReporter.send(acc, "   "))

        val devRelay = RelayUrlNormalizer.normalize("wss://dev-inbox.example/")
        SettingsStore.update { it.copy(defaultProfileRelays = listOf(devRelay.url), torMode = TorMode.DISABLED) }
        CrashReporter.fetchTimeoutMsOverride = 120L
        CrashReporter.publishTimeoutSecondsOverride = 1L

        CrashReporter.clientFactory = { s ->
            fakeNostrClient(s) { sock, raw ->
                val arr = AmberJson.parse(raw).asJsonArrayOrNull() ?: return@fakeNostrClient
                if (arr.firstOrNull()?.stringValueOrNull() == "REQ") {
                    sock.emitMessage("""["EOSE","${arr[1].stringValueOrNull().orEmpty()}"]""")
                }
            }
        }
        assertFalse(CrashReporter.send(acc, "crash report", anonymous = true))

        val dmListEvent = Event(
            id = "b".repeat(64),
            pubKey = CrashReporter.DEVELOPER_HEX_KEY,
            createdAt = TimeUtils.now(),
            kind = 10050,
            tags = arrayOf(arrayOf("relay", devRelay.url)),
            content = "",
            sig = "c".repeat(128),
        )
        CrashReporter.clientFactory = { s ->
            fakeNostrClient(s) { sock, raw ->
                val arr = AmberJson.parse(raw).asJsonArrayOrNull() ?: return@fakeNostrClient
                when (arr.firstOrNull()?.stringValueOrNull()) {
                    "REQ" -> {
                        val sub = arr[1].stringValueOrNull().orEmpty()
                        sock.emitMessage("""["EVENT","$sub",${dmListEvent.toJson()}]""")
                        sock.emitMessage("""["EOSE","$sub"]""")
                    }
                    "EVENT" -> {
                        val id = arr[1].asJsonObjectOrNull()?.get("id")?.stringValueOrNull().orEmpty()
                        sock.emitMessage("""["OK","$id",true,""]""")
                    }
                }
            }
        }
        CrashReporter.save(IllegalStateException("sendable crash"))
        CrashReporter.send(acc, CrashReporter.pending.value.orEmpty(), anonymous = false)
    }

    @Test
    fun accountManagerCoversKeyParsingCryptoMetaAndLoadErrors(): Unit = runBlocking {
        val words = AccountManager.generateSeedWords()
        assertEquals(12, words.size)
        val mnemonic = words.joinToString(" ")
        val fromMnemonic = AccountManager.parseKey(mnemonic).getOrThrow()
        assertEquals(fromMnemonic.pubKey.toHexKey(), AccountManager.parseKey(fromMnemonic.privKey!!.toHexKey()).getOrThrow().pubKey.toHexKey())
        assertEquals(fromMnemonic.pubKey.toHexKey(), AccountManager.parseKey(fromMnemonic.privKey!!.toNsec()).getOrThrow().pubKey.toHexKey())
        assertTrue(AccountManager.parseKey("not-a-valid-key").isFailure)

        val acc = AccountManager.addAccount(KeyPair(fromMnemonic.privKey!!.copyOf()), name = "Alice", seedWords = mnemonic)
        assertEquals(mnemonic, AccountManager.seedWords(acc.npub))
        val ncryptsec = acc.nip49Encrypt("pw123")
        assertEquals(acc.hexKey, AccountManager.parseKey(ncryptsec, "pw123").getOrThrow().pubKey.toHexKey())
        assertTrue(acc.getNsec().startsWith("nsec1"))
        assertEquals(acc.hexKey, acc.signSync<Event>(TimeUtils.now(), 1, emptyArray(), "hello").pubKey)
        val enc44 = acc.nip44Encrypt("hi44", acc.hexKey)
        assertEquals("hi44", acc.nip44Decrypt(enc44, acc.hexKey))
        val enc04 = acc.nip04Encrypt("hi04", acc.hexKey)
        assertEquals("hi04", acc.nip04Decrypt(enc04, acc.hexKey))
        assertEquals("hi44", acc.decrypt(enc44, acc.hexKey))

        acc.name.value = "AliceUpdated"
        AccountManager.saveAccountMeta(acc)
        assertEquals("AliceUpdated", AccountsStore.get(acc.npub)?.name)

        AccountManager.restoreAccount(KeyPair(fromMnemonic.privKey!!.copyOf()), name = "Restored", setAsCurrent = false)
        assertEquals("Restored", acc.name.value)

        assertNull(AccountManager.loadAccount("npub1missing"))
        assertEquals("", AccountManager.seedWords("npub1missing"))
        val badRecord = AccountRecord(npub = "npub1badkeyrecord", encryptedPrivKey = "not-bound")
        AccountsStore.upsert(badRecord)
        assertNull(AccountManager.loadAccount(badRecord.npub))
        AccountsStore.delete(badRecord.npub)
    }

    @Test
    fun keystorePasswordStorageGenerationsAndAppDirsCoverEdgePaths(): Unit = runBlocking {
        val acc = AccountManager.addAccount(KeyPair(), name = "StoreUser")
        val pwFile = File(tempDir, "pw.txt")
        val fileStore = FilePasswordStore(pwFile)
        assertTrue(fileStore.description.contains("pw.txt"))
        assertNull(fileStore.load())
        assertTrue(fileStore.store("secret1"))
        assertEquals("secret1", fileStore.load())
        fileStore.delete()
        assertNull(fileStore.load())

        val failingOs = object : PasswordStore {
            override val description = "failing"
            override fun load(): String? = null
            override fun store(secret: String): Boolean = false
            override fun delete() = Unit
        }
        val freshFallback = KeystorePassword.resolve(failingOs, fileStore, keystoreExists = false) { true }
        assertEquals(fileStore, freshFallback.source)
        val reopenedFile = KeystorePassword.resolve(failingOs, fileStore, keystoreExists = true) { it == freshFallback.password }
        assertEquals(fileStore, reopenedFile.source)
        assertThrows(IllegalStateException::class.java) {
            KeystorePassword.resolve(failingOs, fileStore, keystoreExists = true) { false }
        }
        assertTrue(OsCredentialStore().description.isNotBlank())

        val store = AmberDesktop.store(acc.npub)
        store.addLog("wss://r.example/", "test", "hello")
        store.flushVolatile()
        assertTrue(store.logs.value.isNotEmpty())
        store.clearLogs()
        assertTrue(store.logs.value.isEmpty())
        store.rewriteAll()

        val prevStoreFor = StoreGenerations.storeFor
        try {
            StoreGenerations.storeFor = { failingOs }
            StoreGenerations.record("test-ctx", 5L)
            StoreGenerations.forget("test-ctx")
        } finally {
            StoreGenerations.storeFor = prevStoreFor
        }

        val sampleFile = File(tempDir, "atomic.txt")
        AppDirs.writeAtomically(sampleFile, "data".toByteArray())
        val quarantined = AppDirs.quarantine(sampleFile)
        assertNotNull(quarantined)
        assertTrue(quarantined!!.isFile)
        assertNotNull(NostrSignerInternal(KeyPair()))
    }
}
