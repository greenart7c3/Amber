package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupPayload
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.PermissionLookupDao
import com.greenart7c3.nostrsigner.database.PermissionWriteDao
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ApplicationBackupRestoreTest {
    private val amber = mockk<Amber>(relaxed = true)

    private val dao = mockk<PermissionWriteDao>(relaxed = true)
    private val lookupDao = mockk<PermissionLookupDao>(relaxed = true)

    @Before
    fun setUp() {
        every { lookupDao.getSigningCertHash(any()) } returns null
        every { amber.accountDatabases.daos(any()) } returns relaxedApplicationDaos(
            permissionLookupDao = lookupDao,
            permissionWriteDao = dao,
        )
    }

    private fun app(key: String, deleteAfter: Long = 0) = BackupApplication(
        key = key,
        name = key,
        relays = emptyList(),
        url = "",
        icon = "",
        description = "",
        pubKey = "",
        isConnected = true,
        secret = "",
        useSecret = false,
        signPolicy = 1,
        closeApplication = true,
        deleteAfter = deleteAfter,
        lastUsed = 0,
        permissions = emptyList(),
    )

    @Test
    fun `an app is expired only once a set deleteAfter has passed`() {
        assertTrue(ApplicationBackupRestore.isExpired(app("a", deleteAfter = 1_500), now = 2_000))
        assertFalse(ApplicationBackupRestore.isExpired(app("a", deleteAfter = 3_000), now = 2_000))
        assertFalse(ApplicationBackupRestore.isExpired(app("a", deleteAfter = 0), now = 2_000))
    }

    @Test
    fun `restoreFromPayload skips expired and blank-key apps`() = runBlocking {
        val now = TimeUtils.now()
        val payload = BackupPayload(
            applications = listOf(app("expired", deleteAfter = now - 60), app("   "), app("pending", deleteAfter = now + 3_600), app("forever")),
        )
        val written = mutableListOf<ApplicationWithPermissions>()
        coEvery { dao.insertApplicationWithPermissions(capture(written)) } returns Unit

        val result = ApplicationBackupRestore.restoreFromPayload("npub1test", payload, amber.accountDatabases, amber.relayClient)

        assertEquals(RestoreResult.Success(2, 0), result)
        assertEquals(listOf("pending", "forever"), written.map { it.application.key })
    }

    @Test
    fun `restoreFromPayload preserves existing local signingCertHash and leaves new apps empty for TOFU`() = runBlocking {
        val existingPin = "aa".repeat(32)
        every { lookupDao.getSigningCertHash("com.existing.app") } returns existingPin
        val payload = BackupPayload(
            applications = listOf(app("com.existing.app"), app("com.new.app")),
        )
        val written = mutableListOf<ApplicationWithPermissions>()
        coEvery { dao.insertApplicationWithPermissions(capture(written)) } returns Unit

        val result = ApplicationBackupRestore.restoreFromPayload("npub1test", payload, amber.accountDatabases, amber.relayClient)

        assertEquals(RestoreResult.Success(2, 0), result)
        assertEquals(existingPin, written[0].application.signingCertHash)
        assertEquals("", written[1].application.signingCertHash)
    }
}
