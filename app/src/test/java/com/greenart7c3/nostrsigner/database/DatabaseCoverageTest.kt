package com.greenart7c3.nostrsigner.database

import android.app.Application
import android.content.Context
import android.database.Cursor
import android.util.Log
import androidx.paging.PagingSource
import androidx.room.InvalidationTracker
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteStatement
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.DataRetentionSettings
import com.greenart7c3.nostrsigner.SecureCryptoHelper
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.RetentionPeriod
import com.greenart7c3.nostrsigner.service.ApplicationNameCache
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.utils.TimeUtils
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
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class DatabaseCoverageTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkStatic(Log::class)
            mockkObject(
                AmberLog,
                SecureCryptoHelper,
                DataRetentionSettings,
                AppDatabase.Companion,
                HistoryDatabase.Companion,
                LogDatabase.Companion,
            )
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkStatic(Log::class)
            unmockkObject(
                AmberLog,
                SecureCryptoHelper,
                DataRetentionSettings,
                AppDatabase.Companion,
                HistoryDatabase.Companion,
                LogDatabase.Companion,
            )
        }
    }

    @Before
    fun setUp() {
        clearStaticMockk(Log::class)
        clearMocks(
            AmberLog,
            SecureCryptoHelper,
            DataRetentionSettings,
            AppDatabase.Companion,
            HistoryDatabase.Companion,
            LogDatabase.Companion,
            answers = true,
            recordedCalls = true,
        )
        every { Log.d(any(), any()) } returns 0
        every { AmberLog.d(any(), any<String>()) } just runs
        every { AmberLog.w(any(), any<String>(), any()) } just runs
        every { AmberLog.e(any(), any<String>(), any()) } just runs
        every { SecureCryptoHelper.encryptBlocking(any()) } answers { "enc:${firstArg<String>()}" }
        every { SecureCryptoHelper.decryptBlocking(any()) } answers {
            val raw = firstArg<String>()
            if (raw.startsWith("enc:")) raw.removePrefix("enc:") else throw IllegalArgumentException("bad")
        }
    }

    @Test
    fun `AppDatabase HistoryDatabase and LogDatabase migrations execute expected SQL`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)
        val cursor89 = mockk<Cursor>(relaxed = true)
        var row89 = 0
        every { cursor89.moveToNext() } answers { ++row89 <= 2 }
        every { cursor89.getColumnIndexOrThrow("id") } returns 0
        every { cursor89.getColumnIndexOrThrow("acceptable") } returns 1
        every { cursor89.getInt(0) } answers { row89 }
        every { cursor89.getInt(1) } answers { if (row89 == 1) 1 else 0 }
        every { db.query("SELECT * FROM applicationPermission") } returns cursor89

        val cursor1920 = mockk<Cursor>(relaxed = true)
        var row1920 = 0
        every { cursor1920.moveToNext() } answers { ++row1920 <= 2 }
        every { cursor1920.getString(0) } answers { "app$row1920" }
        every { cursor1920.getString(1) } answers { if (row1920 == 1) "plain-secret" else "" }
        every { cursor1920.getString(2) } answers { if (row1920 == 1) "plain-local" else "" }
        every { db.query("SELECT `key`, `secret`, `localKey` FROM application") } returns cursor1920
        val stmt = mockk<SupportSQLiteStatement>(relaxed = true)
        every { db.compileStatement(any()) } returns stmt

        listOf(
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6,
            MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11,
            MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16,
            MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21,
            migration_1_2, migration_2_3, migration_3_4, LogDatabase.migration_1_2, LogDatabase.migration_2_3,
        ).forEach { it.migrate(db) }

        verify { stmt.bindString(1, "enc:plain-secret") }
        verify { stmt.bindString(2, "enc:plain-local") }
        verify { db.setTransactionSuccessful() }

        val failingDb = mockk<SupportSQLiteDatabase>(relaxed = true)
        every { failingDb.execSQL(any()) } throws RuntimeException("no table")
        MIGRATION_11_12.migrate(failingDb)
        MIGRATION_12_13.migrate(failingDb)
        MIGRATION_14_15.migrate(failingDb)
        MIGRATION_15_16.migrate(failingDb)

        every { failingDb.query(any<String>()) } throws RuntimeException("boom")
        assertTrue(runCatching { MIGRATION_19_20.migrate(failingDb) }.isFailure)
        verify { failingDb.endTransaction() }

        assertEquals("amber_db_npub1x", AppDatabase.fileName("npub1x"))
        assertEquals("history_db_npub1x", HistoryDatabase.fileName("npub1x"))
        assertEquals("log_db_npub1x", LogDatabase.fileName("npub1x"))
    }

    @Test
    fun `AccountDatabases caches databases returns relays clears caches and closes on demand`() {
        val app = mockk<Application>(relaxed = true) { every { applicationContext } returns this }
        val settingsStore = mockk<SettingsStore>(relaxed = true)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val appDb = mockk<AppDatabase>(relaxed = true)
        val logDb = mockk<LogDatabase>(relaxed = true)
        val historyDb = mockk<HistoryDatabase>(relaxed = true)
        val listDao = mockk<ApplicationListDao>(relaxed = true)
        val relay = NormalizedRelayUrl("wss://relay.example.com/")
        every { appDb.applicationListDao() } returns listDao
        every { listDao.getAllRelayLists() } returns listOf(RelayListWrapper(listOf(relay)))
        every { AppDatabase.getDatabase(any(), any()) } returns appDb
        every { LogDatabase.getDatabase(any(), any(), any()) } returns logDb
        every { HistoryDatabase.getDatabase(any(), any(), any(), any()) } returns historyDb

        val account = Account(
            signer = NostrSignerInternal(KeyPair()),
            name = MutableStateFlow("A"),
            picture = MutableStateFlow(""),
            signPolicy = 1,
            didBackup = true,
            scope = scope,
            keyAccessCheck = {},
        )
        val dbs = AccountDatabases(app, settingsStore, scope)

        assertSame(appDb, dbs.getDatabase(account.npub))
        assertSame(appDb, dbs.getDatabase(account.npub))
        val daos = dbs.daos(account.npub)
        assertSame(daos, dbs.daos(account.npub))
        assertSame(logDb, dbs.getLogDatabase(account.npub))
        assertSame(historyDb, dbs.getHistoryDatabase(account.npub))
        assertEquals(setOf(relay), dbs.getSavedRelays(account))

        dbs.clearMemoryCaches()
        ApplicationNameCache["${account.npub}-k"] = "name"
        dbs.closeDatabasesFor(account.npub)
        verify { appDb.close() }
        verify { logDb.close() }
        verify { historyDb.close() }
    }

    private fun pragmaCursor(value: Long): Cursor = mockk<Cursor>(relaxed = true) {
        every { moveToFirst() } returns true
        every { getLong(0) } returns value
        every { moveToNext() } returns false
    }

    @Test
    fun `LogRetentionManager prunes logs and history and reclaims sqlite space`() = runBlocking {
        val ctx = mockk<Context>(relaxed = true)
        every { DataRetentionSettings.getLogRetention(ctx) } returns RetentionPeriod.SEVEN_DAYS
        every { DataRetentionSettings.getHistoryRetention(ctx) } returns RetentionPeriod.THIRTY_DAYS

        val logSqlite = mockk<SupportSQLiteDatabase>(relaxed = true)
        var logPages = 6000L
        every { logSqlite.query("PRAGMA page_count") } answers { pragmaCursor(logPages) }
        every { logSqlite.query("PRAGMA freelist_count") } returns pragmaCursor(0L)
        every { logSqlite.query("PRAGMA page_size") } returns pragmaCursor(4096L)
        every { logSqlite.query("PRAGMA auto_vacuum") } returns pragmaCursor(0L)
        val logOpenHelper = mockk<SupportSQLiteOpenHelper> { every { writableDatabase } returns logSqlite }
        val logCleanupDao = mockk<LogCleanupDao>()
        coEvery { logCleanupDao.deleteOldLog(any()) } returns 5
        coEvery { logCleanupDao.deleteOldestLogs(any()) } answers {
            logPages = 100L
            50
        }
        val logTracker = mockk<InvalidationTracker>(relaxed = true)
        val logDb = mockk<LogDatabase> {
            every { cleanupDao() } returns logCleanupDao
            every { openHelper } returns logOpenHelper
            every { invalidationTracker } returns logTracker
        }

        val histSqlite = mockk<SupportSQLiteDatabase>(relaxed = true)
        every { histSqlite.query("PRAGMA page_count") } returns pragmaCursor(10L)
        every { histSqlite.query("PRAGMA freelist_count") } returns pragmaCursor(2L)
        every { histSqlite.query("PRAGMA page_size") } returns pragmaCursor(4096L)
        every { histSqlite.query("PRAGMA auto_vacuum") } returns pragmaCursor(2L)
        every { histSqlite.query("PRAGMA incremental_vacuum") } returns pragmaCursor(0L)
        val histOpenHelper = mockk<SupportSQLiteOpenHelper> { every { writableDatabase } returns histSqlite }
        val histDao = mockk<HistoryDao>()
        coEvery { histDao.deleteOldHistory(any()) } returns 3
        coEvery { histDao.deleteOldestHistory(any()) } returns 0
        val histTracker = mockk<InvalidationTracker>(relaxed = true)
        val histDb = mockk<HistoryDatabase> {
            every { dao() } returns histDao
            every { openHelper } returns histOpenHelper
            every { invalidationTracker } returns histTracker
        }

        val repo = mockk<AccountRepository> {
            every { getLogDatabase("npub1ret") } returns logDb
            every { getHistoryDatabase("npub1ret") } returns histDb
        }

        LogRetentionManager.prune(ctx, repo, "npub1ret")
        verify { logSqlite.execSQL("PRAGMA auto_vacuum = INCREMENTAL") }
        verify { logSqlite.execSQL("VACUUM") }
        verify { histSqlite.query("PRAGMA incremental_vacuum") }
    }

    @Test
    fun `LogRetentionManager watch and launchThrottled observe and guard errors`() {
        val ctx = mockk<Context>(relaxed = true)
        val logTracker = mockk<InvalidationTracker>(relaxed = true)
        val histTracker = mockk<InvalidationTracker>(relaxed = true)
        val logDb = mockk<LogDatabase> { every { invalidationTracker } returns logTracker }
        val histDb = mockk<HistoryDatabase> { every { invalidationTracker } returns histTracker }

        val logObserverSlot = slot<InvalidationTracker.Observer>()
        val histObserverSlot = slot<InvalidationTracker.Observer>()
        LogRetentionManager.watch(ctx, CoroutineScope(Dispatchers.Unconfined), "npub1watch", logDb)
        LogRetentionManager.watch(ctx, CoroutineScope(Dispatchers.Unconfined), "npub1watch", histDb)
        verify { logTracker.addObserver(capture(logObserverSlot)) }
        verify { histTracker.addObserver(capture(histObserverSlot)) }
        logObserverSlot.captured.onInvalidated(setOf("amber_log"))
        histObserverSlot.captured.onInvalidated(setOf("history"))

        val errJob = LogRetentionManager.launchThrottled(CoroutineScope(Dispatchers.Unconfined), "err_key") {
            throw RuntimeException("prune boom")
        }
        assertNotNull(errJob)
        assertNull(LogRetentionManager.launchThrottled(CoroutineScope(Dispatchers.Unconfined), "err_key") {})
    }

    private fun fakeAppDao(rawApp: ApplicationEntity, rawWithPerms: ApplicationWithPermissions) = object : ApplicationDao {
        override suspend fun getAllRaw(pubKey: String) = listOf(rawApp)
        override suspend fun getAppName(key: String) = "MyApp"
        override suspend fun getByKeyRaw(key: String) = if (key == "app1") rawWithPerms else null
        override fun getByKeySyncRaw(key: String) = if (key == "app1") rawWithPerms else null
        override suspend fun getByNameRaw(name: String) = rawWithPerms
        override suspend fun getAllApplicationsRaw() = listOf(
            ApplicationEntity.empty().copy(key = "emptySec", secret = ""),
            ApplicationEntity.empty().copy(key = "corrupt", secret = "not-enc"),
            rawApp,
        )
    }

    @Test
    fun `DAO default implementations cover decryption lookup and permission writes`() = runBlocking {
        val privHex = KeyPair().privKey!!.toHexKey()
        val rawApp = ApplicationEntity.empty().copy(
            key = "app1",
            name = "MyApp",
            pubKey = "pub1",
            secret = "enc:sec1",
            localKey = "enc:$privHex",
            relays = listOf(NormalizedRelayUrl("wss://r.example.com/")),
        )
        val rawPerm = ApplicationPermissionsEntity(1, "app1", "SIGN_EVENT", 1, true, 4, TimeUtils.now() + 3600, 0, "")
        val baseAppDao = fakeAppDao(rawApp, ApplicationWithPermissions(rawApp, mutableListOf(rawPerm)))
        assertEquals("sec1", baseAppDao.getBySecret("sec1")?.application?.secret)
        assertNull(baseAppDao.getBySecret("missing"))
        assertEquals("MyApp", baseAppDao.getByName("MyApp")?.application?.name)
        assertEquals("sec1", baseAppDao.getByKeySync("app1")?.application?.secret)
        assertEquals(1, baseAppDao.getAll("pub1").size)

        val deletedCalls = mutableListOf<String>()
        val insertedPerms = mutableListOf<ApplicationPermissionsEntity>()
        val basePermWriteDao = object : PermissionWriteDao {
            override suspend fun insertApplicationRaw(event: ApplicationEntity) = 1L
            override suspend fun insertPermissions2Raw(permissions: List<ApplicationPermissionsEntity>): List<Long> {
                insertedPerms += permissions
                return permissions.map { 1L }
            }
            override suspend fun getExistingApplicationKeys(keys: List<String>) = keys.filter { it == "app1" }
            override suspend fun deletePermissions(key: String) {
                deletedCalls += "all:$key"
            }
            override suspend fun deletePermissions(key: String, type: String) {
                deletedCalls += "type:$key:$type"
            }
            override suspend fun deletePermissions(key: String, type: String, kind: Int) {
                deletedCalls += "kind:$key:$type:$kind"
            }
            override suspend fun deletePermissions(key: String, type: String, kind: Int, relay: String) {
                deletedCalls += "relay:$key:$type:$kind:$relay"
            }
            override suspend fun deletePermissionsForKind(key: String, type: String, kind: Int) {
                deletedCalls += "forkind:$key:$type:$kind"
            }
        }
        assertEquals(emptyList<Long>(), basePermWriteDao.insertPermissions2(emptyList()))
        assertEquals(emptyList<Long>(), basePermWriteDao.insertPermissions2(listOf(rawPerm.copy(pkKey = "ghost"))))
        val permsToInsert = mutableListOf(
            rawPerm.copy(kind = 22242, relay = "*"),
            rawPerm.copy(kind = 22242, relay = "relay.example"),
            rawPerm.copy(kind = 1, relay = ""),
            rawPerm.copy(kind = null, relay = ""),
        )
        basePermWriteDao.insertApplicationWithPermissions(ApplicationWithPermissions(rawApp.copy(secret = "sec1", localKey = privHex), permsToInsert))
        assertTrue(deletedCalls.any { it.startsWith("forkind:") })
        assertTrue(deletedCalls.any { it.startsWith("relay:") })
        assertTrue(deletedCalls.any { it.startsWith("kind:") })
        assertTrue(deletedCalls.any { it.startsWith("type:") })
        assertEquals(4, insertedPerms.size)
    }

    @Test
    fun `Caching read and lookup DAOs cache and respect expiry`() = runBlocking {
        val privHex = KeyPair().privKey!!.toHexKey()
        val rawApp = ApplicationEntity.empty().copy(key = "app1", name = "MyApp", pubKey = "pub1", secret = "enc:sec1", localKey = "enc:$privHex")
        val rawPerm = ApplicationPermissionsEntity(1, "app1", "SIGN_EVENT", 1, true, 4, TimeUtils.now() + 3600, 0, "")
        val baseAppDao = fakeAppDao(rawApp, ApplicationWithPermissions(rawApp, mutableListOf(rawPerm)))
        val rawListDao = mockk<ApplicationListDao>(relaxed = true)
        val rawLookupDao = mockk<PermissionLookupDao>(relaxed = true)
        val paging = mockk<PagingSource<Int, ApplicationListItem>>()
        every { rawListDao.getApplicationListItemsPaging("pub1") } returns paging
        every { rawListDao.getApplicationListItemsPagingByName("pub1") } returns paging
        coEvery { rawListDao.getAllWithLocalKey("pub1") } returns listOf(rawApp, rawApp.copy(key = "expired", deleteAfter = 1L))
        every { rawLookupDao.getDeleteAfter("app1") } returns 0L
        every { rawLookupDao.getSignPolicy("app1") } returns 1
        every { rawLookupDao.getPermission("app1", "SIGN_EVENT", 1) } returns rawPerm
        every { rawLookupDao.getPermission("app1", "PING") } returns rawPerm
        every { rawLookupDao.getPermissionAllKinds("app1", "NIP44_V3_ENCRYPT") } returns rawPerm
        every { rawLookupDao.getPermissionForRelay("app1", "SIGN_EVENT", 22242, "r") } returns rawPerm
        every { rawLookupDao.getWildcardRelayPermission("app1", "SIGN_EVENT", 22242) } returns rawPerm
        every { rawLookupDao.getDeleteAfter("expired") } returns 1L

        val cached = ApplicationDaos.cached(
            ApplicationDaos(
                baseAppDao,
                rawListDao,
                mockk(relaxed = true),
                rawLookupDao,
                mockk(relaxed = true),
                mockk(relaxed = true),
            ),
        )
        assertEquals("MyApp", cached.applicationDao.getAppName("app1"))
        assertEquals("sec1", cached.applicationDao.getByKey("app1")?.application?.secret)
        assertEquals("sec1", cached.applicationDao.getByKeySync("app1")?.application?.secret)
        assertEquals(1, cached.applicationDao.getAll("pub1").size)
        assertEquals(1, cached.applicationListDao.getAllWithLocalKey("pub1").size)
        assertSame(paging, cached.applicationListDao.getApplicationListItemsPaging("pub1"))
        assertSame(paging, cached.applicationListDao.getApplicationListItemsPagingByName("pub1"))
        assertEquals(1, cached.permissionLookupDao.getSignPolicy("app1"))
        assertNull(cached.permissionLookupDao.getSignPolicy("expired"))
        assertNotNull(cached.permissionLookupDao.getPermission("app1", "SIGN_EVENT", 1))
        assertNull(cached.permissionLookupDao.getPermission("expired", "SIGN_EVENT", 1))
        assertNotNull(cached.permissionLookupDao.getPermission("app1", "PING"))
        assertNull(cached.permissionLookupDao.getPermission("expired", "PING"))
        assertNotNull(cached.permissionLookupDao.getPermissionAllKinds("app1", "NIP44_V3_ENCRYPT"))
        assertNull(cached.permissionLookupDao.getPermissionAllKinds("expired", "NIP44_V3_ENCRYPT"))
        assertNotNull(cached.permissionLookupDao.getPermissionForRelay("app1", "SIGN_EVENT", 22242, "r"))
        assertNull(cached.permissionLookupDao.getPermissionForRelay("expired", "SIGN_EVENT", 22242, "r"))
        assertNotNull(cached.permissionLookupDao.getWildcardRelayPermission("app1", "SIGN_EVENT", 22242))
        assertNull(cached.permissionLookupDao.getWildcardRelayPermission("expired", "SIGN_EVENT", 22242))
    }

    @Test
    fun `Caching write and maintenance DAOs invalidate caches`() = runBlocking {
        val rawApp = ApplicationEntity.empty().copy(key = "app1", name = "MyApp", pubKey = "pub1")
        val rawPerm = ApplicationPermissionsEntity(1, "app1", "SIGN_EVENT", 1, true, 4, TimeUtils.now() + 3600, 0, "")
        val rawWriteDao = mockk<ApplicationWriteDao>(relaxed = true)
        val rawPermWriteDao = mockk<PermissionWriteDao>(relaxed = true)
        val rawMaintDao = mockk<PermissionMaintenanceDao>(relaxed = true)
        every { rawMaintDao.updateExpiredPermissions(any()) } returns 1
        coEvery { rawMaintDao.deleteOldApplications(any()) } returns 1

        val cached = ApplicationDaos.cached(
            ApplicationDaos(
                mockk(relaxed = true),
                mockk(relaxed = true),
                rawWriteDao,
                mockk(relaxed = true),
                rawPermWriteDao,
                rawMaintDao,
            ),
        )
        cached.applicationWriteDao.insertApplication(rawApp)
        cached.applicationWriteDao.insertAll(listOf(rawApp))
        cached.applicationWriteDao.updateLastUsed("app1", 5L)
        cached.applicationWriteDao.updateNameAndIcon("app1", "N", "I")
        cached.applicationWriteDao.replaceSecretRaw("app1", "a", "b")
        cached.applicationWriteDao.replaceLocalKeyRaw("app1", "a", "b")
        cached.applicationWriteDao.delete(rawApp)
        cached.applicationWriteDao.delete("app1")
        cached.permissionWriteDao.deletePermissions("app1")
        cached.permissionWriteDao.deletePermissions("app1", "SIGN_EVENT")
        cached.permissionWriteDao.deletePermissions("app1", "SIGN_EVENT", 1)
        cached.permissionWriteDao.deletePermissions("app1", "SIGN_EVENT", 22242, "r")
        cached.permissionWriteDao.deletePermissionsForKind("app1", "SIGN_EVENT", 22242)
        cached.permissionMaintenanceDao.updateExpiredPermissions(10L)
        cached.permissionMaintenanceDao.deleteOldApplications(10L)
        cached.permissionMaintenanceDao.deletePermission(rawPerm)
        cached.clearMemoryCaches()

        coVerify { rawWriteDao.delete("app1") }
    }

    @Test
    fun `Converters entities and ApplicationEntityCrypto handle valid and corrupt data`() {
        val converters = Converters()
        assertEquals(emptyList<NormalizedRelayUrl>(), converters.fromString("  "))
        val relays = converters.fromString("wss://relay.one/,invalid://bad,wss://relay.two/")
        assertEquals(2, relays.size)
        assertTrue(converters.toString(relays).contains("wss://relay.one/"))

        val privHex = KeyPair().privKey!!.toHexKey()
        val entity = ApplicationEntity.empty().copy(key = "k", secret = "s", localKey = privHex)
        assertTrue(entity.localPubKey.isNotEmpty())
        assertTrue(entity.shouldShowRelays())
        assertFalse(ApplicationEntity.empty().shouldShowRelays())
        assertFalse(entity.isExpired(100L))
        assertTrue(entity.copy(deleteAfter = 50L).isExpired(100L))

        val encrypted = entity.encryptForStorage()
        assertEquals("enc:s", encrypted.secret)
        assertEquals("enc:$privHex", encrypted.localKey)
        assertEquals("s", encrypted.decryptFromStorage().secret)

        val badWrapped = ApplicationWithPermissions(entity.copy(secret = "corrupt", localKey = ""), mutableListOf())
        val tracked = badWrapped.decryptFromStorageTracked()
        assertFalse(tracked.complete)
        assertEquals("corrupt", tracked.value.application.secret)

        val hist = HistoryEntity(1, "k", "SIGN_EVENT", 1, 10L, true, "t", "c", "p", "s")
        val log = LogEntity(1, "u", "t", "m", 10L, 2)
        val bunkerEv = BunkerEventEntity(1, "ev", 10L)
        val keyName = ApplicationKeyName("k", "n")
        val listItem = ApplicationListItem("k", "n", relays, "i", 10L)
        val autoSign = ApplicationAutoSignInfo("n", true)
        assertEquals(1, hist.id)
        assertEquals(2, log.repeatCount)
        assertEquals("ev", bunkerEv.eventId)
        assertEquals("k", keyName.key)
        assertEquals("n", listItem.name)
        assertTrue(autoSign.notifyOnAutoSign)
    }
}
