package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.common.backup.BackupPayload
import com.greenart7c3.nostrsigner.database.PermissionWriteDao
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.vitorpamplona.quartz.nip01Core.core.Event
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class ApplicationBackupFetchTest {
    private val amber = mockk<Amber>(relaxed = true)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val dao = mockk<PermissionWriteDao>(relaxed = true)

    @Before
    fun setUp() {
        every { amber.accountDatabases.daos(any()) } returns relaxedApplicationDaos(permissionWriteDao = dao)

        mockkObject(ApplicationBackup, ApplicationBackupPayloads, ApplicationBackupRestore)
        coEvery { ApplicationBackup.resolveReadRelays(any(), any(), any()) } returns setOf(mockk())
    }

    @After
    fun tearDown() {
        unmockkObject(ApplicationBackup, ApplicationBackupPayloads, ApplicationBackupRestore)
    }

    @Test
    fun `no backup event is reported as not found`() = runBlocking {
        coEvery { ApplicationBackup.fetchLatestBackupEvent(any(), any(), any()) } returns null

        val result = ApplicationBackup.fetchLatestPayload(newTestAccount(scope), mockk(relaxed = true), amber)

        assertEquals(BackupFetchResult.NoBackupFound, result)
    }

    @Test
    fun `an undecryptable backup is reported as failed`() = runBlocking {
        coEvery { ApplicationBackup.fetchLatestBackupEvent(any(), any(), any()) } returns mockk<Event>()
        coEvery { ApplicationBackupPayloads.decryptPayload(any(), any()) } returns null

        val result = ApplicationBackup.fetchLatestPayload(newTestAccount(scope), mockk(relaxed = true), amber)

        assertEquals(BackupFetchResult.Failed("Failed to decrypt backup"), result)
    }

    @Test
    fun `a backup is returned for review without being restored`() = runBlocking {
        val payload = BackupPayload(applications = emptyList())
        coEvery { ApplicationBackup.fetchLatestBackupEvent(any(), any(), any()) } returns mockk<Event>()
        coEvery { ApplicationBackupPayloads.decryptPayload(any(), any()) } returns payload

        val result = ApplicationBackup.fetchLatestPayload(newTestAccount(scope), mockk(relaxed = true), amber)

        assertEquals(BackupFetchResult.Found(payload), result)
        coVerify(exactly = 0) { ApplicationBackupRestore.restoreFromPayload(any(), any(), any(), any()) }
        coVerify(exactly = 0) { dao.insertApplicationWithPermissions(any()) }
    }
}
