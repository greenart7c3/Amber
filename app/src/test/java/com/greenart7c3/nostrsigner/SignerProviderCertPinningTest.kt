package com.greenart7c3.nostrsigner

import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.PermissionLookupDao
import com.greenart7c3.nostrsigner.database.PermissionMaintenanceDao
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.service.CallerCertResolver
import com.greenart7c3.nostrsigner.service.InstalledSigners
import com.greenart7c3.nostrsigner.service.NativeAppMetadataCapture
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.clearConstructorMockk
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.verify
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class SignerProviderCertPinningTest {
    private val context = mockk<Context>(relaxed = true)
    private lateinit var amber: Amber
    private lateinit var dao: PermissionLookupDao
    private lateinit var maintenanceDao: PermissionMaintenanceDao
    private lateinit var appDao: ApplicationDao
    private lateinit var historyDao: HistoryDao
    private lateinit var account: Account

    companion object {
        private const val REQUESTER = "com.example.client"
        private const val NPUB = "npub1test000000000000000000000000000000000000000000000000000000"
        private val HEX = "ab".repeat(32)
        private val CERT_A = "aa".repeat(32)
        private val CERT_B = "bb".repeat(32)

        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, AccountStorage, SavedAccounts, NativeAppMetadataCapture)
            mockkConstructor(MatrixCursor::class)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(MatrixCursor::class)
            unmockkObject(AmberLog, AccountStorage, SavedAccounts, NativeAppMetadataCapture)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, AccountStorage, SavedAccounts, NativeAppMetadataCapture, answers = true, recordedCalls = true)
        clearConstructorMockk(MatrixCursor::class)
        every { context.filesDir } returns File(System.getProperty("java.io.tmpdir") ?: "/tmp")
        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.d(any(), any(), any()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit
        every { anyConstructed<MatrixCursor>().addRow(any<Array<Any>>()) } returns Unit

        historyDao = mockk(relaxed = true)
        val historyDatabase = mockk<HistoryDatabase> { every { dao() } returns historyDao }
        dao = mockk()
        every { dao.getSigningCertHash(any()) } returns null
        maintenanceDao = mockk(relaxed = true)
        appDao = mockk(relaxed = true)
        amber = mockk {
            every { settings } returns AmberSettings()
            every { applicationIOScope } returns CoroutineScope(Dispatchers.Unconfined)
            every { accountDatabases.getHistoryDatabase(any()) } returns historyDatabase
            every { accountDatabases.daos(any()) } returns ApplicationDaos(appDao, mockk(), mockk(), dao, mockk(), maintenanceDao)
        }
        account = mockk {
            every { npub } returns NPUB
            every { hexKey } returns HEX
            every { isProxy } returns false
        }
        every { AccountStorage.loadSync(any(), any()) } returns account
        every { SavedAccounts.all(any()) } returns emptyList()
    }

    @After
    fun tearDown() {
        NativeAppMetadataCapture.clear()
    }

    private fun providerUri(operation: String): Uri = mockk {
        every { this@mockk.toString() } returns "content://${BuildConfig.APPLICATION_ID}.$operation"
    }

    private fun stubKind1Signing() {
        val signed = Event("cd".repeat(32), HEX, TimeUtils.now(), 1, emptyArray(), "hi", "ef".repeat(64))
        every { account.signSync<Event>(any(), 1, any(), any()) } returns signed
    }

    @Test
    fun `mismatched signing certificate blocks background signing even under full trust`() {
        every { dao.getSigningCertHash(REQUESTER) } returns CERT_A
        every { dao.getSignPolicy(REQUESTER) } returns 2
        every { dao.getPermission(REQUESTER, any(), any()) } returns null
        val resolver = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String) = InstalledSigners(setOf(CERT_B))
        }

        val cursor = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope, callerCertResolver = resolver).query(
            context = context,
            requesterId = REQUESTER,
            callerPackageName = REQUESTER,
            operationUri = providerUri("SIGN_EVENT"),
            arguments = arrayOf("""{"kind":1,"tags":[],"content":"hi"}""", "", NPUB),
        )

        assertNull(cursor)
        verify(exactly = 0) { account.signSync<Event>(any(), any(), any(), any()) }
        verify(exactly = 0) { maintenanceDao.updateSigningCertHash(any(), any()) }
    }

    @Test
    fun `mismatched signing certificate blocks background signing for already-pinned proxy app`() {
        every { account.isProxy } returns true
        every { dao.getSigningCertHash(REQUESTER) } returns CERT_A
        val resolver = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String) = InstalledSigners(setOf(CERT_B))
        }

        val cursor = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope, callerCertResolver = resolver).query(
            context = context,
            requesterId = REQUESTER,
            callerPackageName = REQUESTER,
            operationUri = providerUri("SIGN_EVENT"),
            arguments = arrayOf("""{"kind":1,"tags":[],"content":"hi"}""", "", NPUB),
        )

        assertNull(cursor)
        verify(exactly = 0) { account.signSync<Event>(any(), any(), any(), any()) }
    }

    @Test
    fun `empty stored pin performs silent TOFU and rotated certificate updates pin`() {
        every { dao.getSignPolicy(REQUESTER) } returns 2
        every { dao.getPermission(REQUESTER, any(), any()) } returns null
        stubKind1Signing()

        every { dao.getSigningCertHash(REQUESTER) } returns ""
        val tofuResolver = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String) = InstalledSigners(setOf(CERT_A))
        }
        val tofuCursor = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope, callerCertResolver = tofuResolver).query(
            context = context,
            requesterId = REQUESTER,
            callerPackageName = REQUESTER,
            operationUri = providerUri("SIGN_EVENT"),
            arguments = arrayOf("""{"kind":1,"tags":[],"content":"hi"}""", "", NPUB),
        )
        assertNotNull(tofuCursor)
        verify(exactly = 1) { maintenanceDao.updateSigningCertHash(REQUESTER, CERT_A) }

        every { dao.getSigningCertHash(REQUESTER) } returns CERT_A
        val rotatedResolver = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String) = InstalledSigners(
                currentSigners = setOf(CERT_B),
                historySigners = setOf(CERT_A, CERT_B),
            )
        }
        val rotatedCursor = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope, callerCertResolver = rotatedResolver).query(
            context = context,
            requesterId = REQUESTER,
            callerPackageName = REQUESTER,
            operationUri = providerUri("SIGN_EVENT"),
            arguments = arrayOf("""{"kind":1,"tags":[],"content":"hi"}""", "", NPUB),
        )
        assertNotNull(rotatedCursor)
        verify(exactly = 1) { maintenanceDao.updateSigningCertHash(REQUESTER, CERT_B) }
    }

    @Test
    fun `unverifiable certificate blocks background ping when app is pinned`() {
        every { dao.getSigningCertHash(REQUESTER) } returns CERT_A
        every { dao.getSignPolicy(REQUESTER) } returns 2
        val unverifiable = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String): InstalledSigners? = null
        }

        val cursor = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope, callerCertResolver = unverifiable).query(
            context = context,
            requesterId = REQUESTER,
            callerPackageName = REQUESTER,
            operationUri = providerUri("PING"),
            arguments = arrayOf(NPUB),
        )

        assertNull(cursor)
    }

    @Test
    fun `null callerPackageName skips certificate verification`() {
        every { dao.getSignPolicy(REQUESTER) } returns 2
        every { dao.getPermission(REQUESTER, any(), any()) } returns null
        stubKind1Signing()
        val failingResolver = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String): InstalledSigners? = null
        }

        val cursor = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope, callerCertResolver = failingResolver).query(
            context = context,
            requesterId = REQUESTER,
            callerPackageName = null,
            operationUri = providerUri("SIGN_EVENT"),
            arguments = arrayOf("""{"kind":1,"tags":[],"content":"hi"}""", "", NPUB),
        )

        assertNotNull(cursor)
        verify(exactly = 0) { dao.getSigningCertHash(any()) }
    }
}
