package com.greenart7c3.nostrsigner.service

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import com.greenart7c3.nostrsigner.AccountInfo
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.backup.BACKUP_D_TAG
import com.greenart7c3.nostrsigner.common.backup.BACKUP_KIND
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupInspectionResult
import com.greenart7c3.nostrsigner.common.backup.BackupPayload
import com.greenart7c3.nostrsigner.common.backup.BackupPermission
import com.greenart7c3.nostrsigner.common.backup.DecryptedBackupAccount
import com.greenart7c3.nostrsigner.common.backup.MAX_BACKUP_FILE_BYTES
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AccountKeyExport
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.ui.RememberType
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.client.listeners.RelayConnectionListener
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EventMessage
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip49PrivKeyEnc.Nip49
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.clearConstructorMockk
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BackupAndExportServicesCoverageTest {
    private val relayA = NormalizedRelayUrl("wss://relay-a.example.com/")
    private lateinit var context: Context
    private lateinit var contentResolver: ContentResolver
    private lateinit var settingsStore: SettingsStore
    private lateinit var accountRepository: AccountRepository
    private lateinit var relayClient: RelayClient
    private lateinit var nostrClient: NostrClient

    companion object {
        private const val PUBLISH_EXT = "com.vitorpamplona.quartz.nip01Core.relay.client.accessories.NostrClientPublishExtKt"
        private const val STRINGS_KT = "com.greenart7c3.nostrsigner.commonsui.StringsKt"
        private const val VALID_MNEMONIC = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, BuildFlavorChecker, SavedAccounts, AccountStorage)
            mockkStatic(PUBLISH_EXT, STRINGS_KT)
            mockkConstructor(Nip49::class)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(Nip49::class)
            unmockkStatic(PUBLISH_EXT, STRINGS_KT)
            unmockkObject(AmberLog, BuildFlavorChecker, SavedAccounts, AccountStorage)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, BuildFlavorChecker, SavedAccounts, AccountStorage, answers = true, recordedCalls = true)
        clearStaticMockk(
            Class.forName(PUBLISH_EXT).kotlin,
            Class.forName(STRINGS_KT).kotlin,
        )
        clearConstructorMockk(Nip49::class)

        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.w(any(), any<String>(), any()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { AmberLog.e(any(), any<String>()) } returns Unit
        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        every { getStringBlocking(any(), *anyVararg()) } returns "Importing"
        every { SavedAccounts.switchTo(any(), any()) } returns Unit
        coEvery { AccountStorage.login(any(), any(), any(), any(), any()) } returns Unit

        contentResolver = mockk(relaxed = true)
        context = mockk(relaxed = true)
        every { context.contentResolver } returns contentResolver
        settingsStore = object : SettingsStore {
            override var settings = AmberSettings(defaultProfileRelays = listOf(relayA))
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }
        accountRepository = mockk(relaxed = true)
        nostrClient = mockk(relaxed = true)
        relayClient = mockk(relaxed = true) {
            every { client } returns nostrClient
        }
        coEvery { nostrClient.publishAndConfirm(any(), any(), any(), any()) } returns true
    }

    private fun backupApp(
        key: String,
        name: String,
        pubKey: String,
        relays: List<String> = emptyList(),
        deleteAfter: Long = 0L,
        permissions: List<BackupPermission> = emptyList(),
    ) = BackupApplication(
        key = key,
        name = name,
        relays = relays,
        url = "",
        icon = "",
        description = "",
        pubKey = pubKey,
        isConnected = true,
        secret = "",
        useSecret = false,
        signPolicy = 0,
        closeApplication = true,
        deleteAfter = deleteAfter,
        lastUsed = 0L,
        permissions = permissions,
    )

    @Test
    fun `ApplicationBackupPayloads build encrypt decrypt roundtrip and malformed json`() = runTest {
        val acc = newTestAccount(backgroundScope)
        assertNotNull(backupSigner(acc))

        val daos = relaxedApplicationDaos()
        val appEntity = ApplicationEntity("client1", "Client 1", listOf(relayA), "https://c.test", "", "", acc.hexKey, true, "", false, 1, true, 0L, 0L)
        val permEntity = ApplicationPermissionsEntity(1, "client1", "SIGN_EVENT", 1, true, RememberType.ALWAYS.screenCode, Long.MAX_VALUE / 1000, 0)
        coEvery { daos.applicationDao.getAll(acc.hexKey) } returns listOf(appEntity)
        coEvery { daos.permissionLookupDao.getAllByKey("client1") } returns listOf(permEntity)

        val payload = ApplicationBackupPayloads.buildPayload(acc, daos)
        assertEquals(1, payload.applications.size)
        assertEquals(1, payload.applications.first().permissions.size)
        assertEquals(payload, ApplicationBackupPayloads.fromJson(ApplicationBackupPayloads.toJson(payload)))

        val encrypted = ApplicationBackupPayloads.encryptPayload(payload, acc)
        val decryptedJson = ApplicationBackupPayloads.decryptContent(encrypted, acc)
        assertNotNull(decryptedJson)

        val signedEvent = acc.signSync<Event>(TimeUtils.now(), BACKUP_KIND, arrayOf(arrayOf("d", BACKUP_D_TAG)), encrypted)
        assertEquals(payload, ApplicationBackupPayloads.decryptPayload(signedEvent, acc))

        val badJsonEvent = acc.signSync<Event>(TimeUtils.now(), BACKUP_KIND, arrayOf(arrayOf("d", BACKUP_D_TAG)), "not-encrypted")
        assertNull(ApplicationBackupPayloads.decryptPayload(badJsonEvent, acc))
    }

    @Test
    fun `ApplicationBackup resolves relays publishes and fetches backup events`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        every { accountRepository.daos(acc.npub) } returns daos

        val listeners = mutableListOf<RelayConnectionListener>()
        every { nostrClient.addConnectionListener(any()) } answers {
            listeners += firstArg<RelayConnectionListener>()
        }
        every { nostrClient.removeConnectionListener(any()) } answers {
            listeners -= firstArg<RelayConnectionListener>()
        }

        val inboxEvent = acc.signSync<Event>(
            TimeUtils.now(),
            10002,
            arrayOf(
                arrayOf("r", "wss://inbox.example.com/"),
                arrayOf("r", "wss://write-only.example.com/", "write"),
                arrayOf("r", "wss://read-only.example.com/", "read"),
            ),
            "",
        )
        every { nostrClient.subscribe(any(), any()) } answers {
            val subId = firstArg<String>()
            val relayMock = mockk<com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient>(relaxed = true)
            launch {
                listeners.toList().forEach { it.onIncomingMessage(relayMock, "", EventMessage(subId, inboxEvent)) }
            }
        }

        val writeRelays = ApplicationBackup.resolveWriteRelays(acc, nostrClient, settingsStore)
        assertTrue(writeRelays.any { it.url == "wss://inbox.example.com/" })
        assertTrue(writeRelays.any { it.url == "wss://read-only.example.com/" })
        assertFalse(writeRelays.any { it.url == "wss://write-only.example.com/" })

        coEvery { daos.applicationDao.getAll(acc.hexKey) } returns emptyList()
        assertTrue(ApplicationBackup.publishBackup(acc.npub, acc, accountRepository, relayClient, settingsStore))

        val appEntity = ApplicationEntity("k1", "App1", listOf(relayA), "", "", "", acc.hexKey, true, "", false, 0, true, 0L, 0L)
        coEvery { daos.applicationDao.getAll(acc.hexKey) } returns listOf(appEntity)
        coEvery { daos.permissionLookupDao.getAllByKey("k1") } returns emptyList()
        assertTrue(ApplicationBackup.publishBackup(acc.npub, acc, accountRepository, relayClient, settingsStore))
        coVerify(exactly = 1) { nostrClient.publishAndConfirm(any(), any(), any(), any()) }

        val encrypted = ApplicationBackupPayloads.encryptPayload(ApplicationBackupPayloads.buildPayload(acc, daos), acc)
        val backupEvent = acc.signSync<Event>(TimeUtils.now(), BACKUP_KIND, arrayOf(arrayOf("d", BACKUP_D_TAG)), encrypted)
        every { nostrClient.subscribe(any(), any()) } answers {
            val subId = firstArg<String>()
            val relayMock = mockk<com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient>(relaxed = true)
            launch {
                listeners.toList().forEach {
                    it.onIncomingMessage(relayMock, "", EventMessage(subId, backupEvent))
                }
            }
        }
        val fetched = ApplicationBackup.fetchLatestPayload(acc, nostrClient, settingsStore)
        assertTrue(fetched is BackupFetchResult.Found)

        every { nostrClient.subscribe(any(), any()) } returns Unit
        assertEquals(BackupFetchResult.NoBackupFound, ApplicationBackup.fetchLatestPayload(acc, nostrClient, settingsStore))

        every { BuildFlavorChecker.isOfflineFlavor() } returns true
        assertFalse(ApplicationBackup.publishBackup(acc.npub, acc, accountRepository, relayClient, settingsStore))
        assertNull(ApplicationBackup.fetchLatestBackupEvent(acc, setOf(relayA), nostrClient))
    }

    @Test
    fun `ApplicationBackupRestore restores valid apps skips blank or expired and handles failure`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        every { accountRepository.daos(acc.npub) } returns daos

        val payload = BackupPayload(
            applications = listOf(
                backupApp(key = "", name = "Blank", pubKey = acc.hexKey),
                backupApp(key = "expired", name = "Exp", pubKey = acc.hexKey, deleteAfter = 1L),
                backupApp(
                    key = "valid",
                    name = "Valid",
                    relays = listOf("wss://relay-a.example.com/"),
                    pubKey = acc.hexKey,
                    permissions = listOf(BackupPermission("SIGN_EVENT", 1, true, 1, Long.MAX_VALUE / 1000, 0)),
                ),
            ),
        )
        val res = ApplicationBackupRestore.restoreFromPayload(acc.npub, payload, accountRepository, relayClient)
        assertEquals(RestoreResult.Success(1, 1), res)
        coVerify(exactly = 1) { relayClient.resubscribeAll() }

        coEvery { daos.permissionWriteDao.insertApplicationWithPermissions(any()) } throws IllegalStateException("db err")
        val failed = ApplicationBackupRestore.restoreFromPayload(acc.npub, payload, accountRepository, relayClient)
        assertTrue(failed is RestoreResult.Failed)
    }

    @Test
    fun `AccountExportService inspectBackupUri handles null stream too large cursor name fallback and error`() {
        val uri = mockk<Uri>(relaxed = true) {
            every { lastPathSegment } returns "fallback.json"
        }
        every { contentResolver.query(uri, any(), any(), any(), any()) } returns null
        every { contentResolver.openInputStream(uri) } returns null
        assertTrue(AccountExportService.inspectBackupUri(context, uri) is AndroidFileInspectResult.ReadFailed)

        val cursor = mockk<Cursor>(relaxed = true) {
            every { moveToFirst() } returns true
            every { getString(0) } returns "my-backup.txt"
        }
        every { contentResolver.query(uri, any(), any(), any(), any()) } returns cursor
        every { contentResolver.openInputStream(uri) } returns ByteArrayInputStream("invalid content".toByteArray())
        val inspected = AccountExportService.inspectBackupUri(context, uri) as AndroidFileInspectResult.Inspected
        assertEquals("my-backup.txt", inspected.displayName)
        assertEquals(BackupInspectionResult.UnsupportedFormat, inspected.result)

        val oversizedStream = object : InputStream() {
            var remaining = MAX_BACKUP_FILE_BYTES + 1024
            override fun read(): Int = if (remaining-- > 0) 65 else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (remaining <= 0) return -1
                val chunk = minOf(len.toLong(), remaining).toInt()
                remaining -= chunk
                return chunk
            }
        }
        every { contentResolver.openInputStream(uri) } returns oversizedStream
        val tooLarge = AccountExportService.inspectBackupUri(context, uri) as AndroidFileInspectResult.Inspected
        assertTrue(tooLarge.result is BackupInspectionResult.TooLarge)

        every { contentResolver.openInputStream(uri) } throws IllegalStateException("io fail")
        assertTrue(AccountExportService.inspectBackupUri(context, uri) is AndroidFileInspectResult.ReadFailed)
    }

    @Test
    fun `AccountExportService restores selected accounts and decrypts seed words`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        every { accountRepository.daos(any()) } returns daos

        val kp = KeyPair()
        val decrypted = DecryptedBackupAccount(
            npub = acc.npub,
            hexKey = kp.pubKey.toHexKey(),
            privKey = kp.privKey!!,
            name = "Restored",
            npubMismatchedMetadata = true,
        )
        val summary = AccountExportService.restoreSelectedAccounts(
            context = context,
            scope = backgroundScope,
            selections = listOf(
                AndroidRestoreSelection(
                    decrypted,
                    listOf(backupApp(key = "app1", name = "App1", pubKey = kp.pubKey.toHexKey())),
                ),
            ),
            accountRepository = accountRepository,
            relayClient = relayClient,
        )
        assertEquals(1, summary.accountsRestored)
        assertEquals(1, summary.applicationsRestored)

        assertNull(AccountExportService.decryptExportedSeedWords(acc, null))
        assertNull(AccountExportService.decryptExportedSeedWords(acc, "not-valid-nip44"))
        val badMnemonicEnc = acc.crypto.nip44Encrypt("not a real mnemonic phrase", acc.hexKey)
        assertNull(AccountExportService.decryptExportedSeedWords(acc, badMnemonicEnc))
        val validMnemonicEnc = acc.crypto.nip44Encrypt(VALID_MNEMONIC, acc.hexKey)
        assertNull(AccountExportService.decryptExportedSeedWords(acc, validMnemonicEnc, expectedPrivKeyHex = "00".repeat(32)))
        assertEquals(VALID_MNEMONIC, AccountExportService.decryptExportedSeedWords(acc, validMnemonicEnc, expectedPrivKeyHex = null))
    }

    @Test
    fun `AccountExportService exports encrypted backups and imports ncryptsec`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        every { accountRepository.daos(any()) } returns daos
        val kp = KeyPair()

        every { SavedAccounts.all(context) } returns emptyList()
        assertTrue(AccountExportService.exportPerAccountNcryptsec(context, "pw").isFailure)
        assertTrue(AccountExportService.exportAllAccountsEncrypted(context, "pw").isFailure)

        val mockKeyExport = mockk<AccountKeyExport>(relaxed = true) {
            coEvery { seedWords() } returns VALID_MNEMONIC
            coEvery { nip49Encrypt("pw") } returns "ncryptsec1mock"
        }
        val exportAcc = mockk<Account>(relaxed = true) {
            every { npub } returns acc.npub
            every { hexKey } returns acc.hexKey
            every { isProxy } returns false
            every { name } returns MutableStateFlow("Alice")
            every { picture } returns MutableStateFlow("")
            every { signPolicy } returns 1
            every { didBackup } returns true
            every { signer } returns acc.signer
            every { crypto } returns acc.crypto
            every { keyExport } returns mockKeyExport
            every { requirePrivateKeyAccess() } returns Unit
        }
        every { SavedAccounts.all(context) } returns listOf(AccountInfo(acc.npub, false))
        coEvery { AccountStorage.load(context, acc.npub) } returns exportAcc
        coEvery { daos.applicationDao.getAll(acc.hexKey) } returns listOf(
            ApplicationEntity("a1", "App", emptyList(), "", "", "", acc.hexKey, true, "", false, 0, true, 0L, 0L),
        )
        coEvery { daos.permissionLookupDao.getAllByKey("a1") } returns emptyList()

        val perAccount = AccountExportService.exportPerAccountNcryptsec(context, "pw").getOrThrow()
        assertEquals(listOf(acc.npub to "ncryptsec1mock"), perAccount)

        val allEncrypted = AccountExportService.exportAllAccountsEncrypted(context, "pw", accountRepository, includeApplications = true).getOrThrow()
        assertTrue(allEncrypted.contains("ncryptsec1mock"))

        every { anyConstructed<Nip49>().decrypt("ncryptsec1good", "pw") } returns kp.privKey!!.toHexKey()
        every { anyConstructed<Nip49>().decrypt("ncryptsec1bad", "pw") } throws IllegalArgumentException("bad")
        var finished = false
        val texts = mutableListOf<String>()
        AccountExportService.importFromNcryptsec(
            context = context,
            scope = backgroundScope,
            content = "ncryptsec1good\n\nncryptsec1bad",
            password = "pw",
            onLoading = {},
            onText = { texts.add(it) },
            onFinish = { finished = true },
        )
        assertTrue(finished)
        assertEquals("", texts.last())
        verify(atLeast = 1) { SavedAccounts.switchTo(context, any()) }
    }
}
