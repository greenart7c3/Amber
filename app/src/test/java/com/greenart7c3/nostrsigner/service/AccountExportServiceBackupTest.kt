package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.AccountInfo
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.backup.BackupDecryptResult
import com.greenart7c3.nostrsigner.common.backup.BackupInspectionResult
import com.greenart7c3.nostrsigner.common.backup.decryptBackupFile
import com.greenart7c3.nostrsigner.common.backup.inspectBackupFile
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.PermissionLookupDao
import com.greenart7c3.nostrsigner.database.PermissionWriteDao
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.Account
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AccountExportServiceBackupTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val amber = mockk<Amber>(relaxed = true)
    private val appDao = mockk<ApplicationDao>(relaxed = true)
    private val lookupDao = mockk<PermissionLookupDao>(relaxed = true)
    private val writeDao = mockk<PermissionWriteDao>(relaxed = true)

    @Before
    fun setUp() {
        mockkObject(AmberLog, SavedAccounts, AccountStorage)
        every { AmberLog.e(any(), any()) } returns Unit
        every { AmberLog.e(any(), any(), any()) } returns Unit
        every { SavedAccounts.switchTo(any(), any()) } returns Unit
        coEvery { AccountStorage.login(any(), any(), any(), any(), any()) } returns Unit
        every { amber.accountDatabases.daos(any()) } returns relaxedApplicationDaos(
            applicationDao = appDao,
            permissionLookupDao = lookupDao,
            permissionWriteDao = writeDao,
        )
    }

    @After
    fun tearDown() {
        unmockkObject(AmberLog, SavedAccounts, AccountStorage)
    }

    private fun sampleAppEntity(ownerHex: String, localKey: String) = ApplicationEntity(
        key = "f".repeat(64),
        name = "Amethyst",
        relays = listOf(RelayUrlNormalizer.normalize("wss://relay.damus.io/")),
        url = "https://amethyst.social",
        icon = "",
        description = "",
        pubKey = ownerHex,
        isConnected = true,
        secret = "sec",
        useSecret = true,
        signPolicy = 1,
        closeApplication = false,
        deleteAfter = 0L,
        lastUsed = 100L,
        localKey = localKey,
        notifyOnAutoSign = true,
    )

    @Test
    fun exportWithApplicationsRoundTripsThroughCommonCodecAndSelectiveRestore() = runBlocking {
        val account = Account(
            name = MutableStateFlow("AndroidUser"),
            picture = MutableStateFlow("https://example.com/a.png"),
            signPolicy = 1,
            didBackup = true,
            signer = NostrSignerInternal(KeyPair()),
            scope = scope,
            keyAccessCheck = {},
        )
        val localKey = KeyPair().privKey!!.toHexKey()
        val appEntity = sampleAppEntity(account.hexKey, localKey)
        val permEntity = ApplicationPermissionsEntity(1, appEntity.key, "SIGN_EVENT", 1, true, 4, Long.MAX_VALUE / 1000, 0L, "")

        every { SavedAccounts.all(any()) } returns listOf(AccountInfo(account.npub, false))
        coEvery { AccountStorage.load(any(), account.npub) } returns account
        coEvery { appDao.getAll(account.hexKey) } returns listOf(appEntity)
        coEvery { lookupDao.getAllByKey(appEntity.key) } returns listOf(permEntity)

        val exported = AccountExportService.exportAllAccountsEncrypted(amber, "strong-password-123", amber.accountDatabases, true).getOrThrow()
        val inspected = inspectBackupFile(exported) as BackupInspectionResult.Ready
        val decrypted = decryptBackupFile(inspected.parsed, "strong-password-123") as BackupDecryptResult.Success
        val restoredAcc = decrypted.accounts.single()
        assertEquals(account.npub, restoredAcc.npub)
        assertEquals("AndroidUser", restoredAcc.name)
        assertNotNull(restoredAcc.applications)
        assertEquals(localKey, restoredAcc.applications!!.applications.single().localKey)

        val written = mutableListOf<ApplicationWithPermissions>()
        coEvery { writeDao.insertApplicationWithPermissions(capture(written)) } returns Unit

        val summary = AccountExportService.restoreSelectedAccounts(
            context = amber,
            scope = scope,
            selections = listOf(AndroidRestoreSelection(restoredAcc, restoredAcc.applications!!.applications)),
            accountRepository = amber.accountDatabases,
            relayClient = amber.relayClient,
        )
        assertEquals(1, summary.accountsRestored)
        assertEquals(1, summary.applicationsRestored)
        assertEquals(1, summary.permissionsRestored)
        assertTrue(account.npub in summary.restoredAppsNpubs)
        assertEquals(listOf(appEntity.key), written.map { it.application.key })
        assertTrue(restoredAcc.privKeyCopy().all { it == 0.toByte() })
    }
}
