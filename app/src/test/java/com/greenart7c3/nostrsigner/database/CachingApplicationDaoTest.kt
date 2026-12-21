package com.greenart7c3.nostrsigner.database

import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.SecureCryptoHelper
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CachingApplicationDaoTest {
    private lateinit var raw: ApplicationDaos
    private lateinit var daos: ApplicationDaos
    private lateinit var delegate: ApplicationDao
    private lateinit var dao: ApplicationDao

    private val accountKey = "accounthexpubkey"

    private fun entity(key: String = "app1") = ApplicationEntity.empty().copy(
        key = key,
        pubKey = accountKey,
        localKey = "ab".repeat(32),
    )

    @Before
    fun setUp() {
        raw = relaxedApplicationDaos()
        daos = ApplicationDaos.cached(raw)
        delegate = raw.applicationDao
        dao = daos.applicationDao
    }

    private fun stubGetAll(vararg entities: ApplicationEntity) {
        coEvery { delegate.getAll(accountKey) } returns entities.toList()
    }

    @Test
    fun `getAll hits the delegate once per cache lifetime`() = runBlocking {
        stubGetAll(entity())

        dao.getAll(accountKey)
        dao.getAll(accountKey)
        dao.getAll(accountKey)

        coVerify(exactly = 1) { delegate.getAll(accountKey) }
    }

    @Test
    fun `getAll returns equal lists on cache hits`() = runBlocking {
        val first = entity()
        stubGetAll(first)

        assertEquals(listOf(first), dao.getAll(accountKey))
        assertEquals(listOf(first), dao.getAll(accountKey))
    }

    @Test
    fun `returned list is a defensive copy of the cached list`() = runBlocking {
        stubGetAll(entity())

        val first = dao.getAll(accountKey)
        val second = dao.getAll(accountKey)

        assertNotSame("a cache hit must not hand out a list instance callers could alias", first, second)
        assertEquals(first, second)
    }

    @Test
    fun `insertApplication evicts the owning account's cached list`() = runBlocking {
        stubGetAll(entity())
        dao.getAll(accountKey)

        daos.applicationWriteDao.insertApplication(entity())

        dao.getAll(accountKey)
        coVerify(exactly = 2) { delegate.getAll(accountKey) }
    }

    @Test
    fun `insertAll evicts the owning account's cached list`() = runBlocking {
        stubGetAll(entity())
        dao.getAll(accountKey)

        daos.applicationWriteDao.insertAll(listOf(entity()))

        dao.getAll(accountKey)
        coVerify(exactly = 2) { delegate.getAll(accountKey) }
    }

    @Test
    fun `insertApplicationWithPermissions evicts the owning account's cached list`() = runBlocking {
        stubGetAll(entity())
        dao.getAll(accountKey)

        val withPermissions = ApplicationWithPermissions(entity(), mutableListOf())
        daos.permissionWriteDao.insertApplicationWithPermissions(withPermissions)

        dao.getAll(accountKey)
        coVerify(exactly = 2) { delegate.getAll(accountKey) }
    }

    @Test
    fun `delete by entity evicts the owning account's cached list`() = runBlocking {
        stubGetAll(entity())
        dao.getAll(accountKey)

        daos.applicationWriteDao.delete(entity())

        dao.getAll(accountKey)
        coVerify(exactly = 2) { delegate.getAll(accountKey) }
    }

    @Test
    fun `delete by key evicts all cached lists`() = runBlocking {
        stubGetAll(entity())
        dao.getAll(accountKey)

        daos.applicationWriteDao.delete("app1")

        dao.getAll(accountKey)
        coVerify(exactly = 2) { delegate.getAll(accountKey) }
    }

    @Test
    fun `updateLastUsed evicts all cached lists`() = runBlocking {
        stubGetAll(entity())
        dao.getAll(accountKey)

        daos.applicationWriteDao.updateLastUsed("app1", 123L)

        dao.getAll(accountKey)
        coVerify(exactly = 2) { delegate.getAll(accountKey) }
    }

    @Test
    fun `updateNameAndIcon evicts all cached lists`() = runBlocking {
        stubGetAll(entity())
        dao.getAll(accountKey)

        daos.applicationWriteDao.updateNameAndIcon("app1", "name", "icon")

        dao.getAll(accountKey)
        coVerify(exactly = 2) { delegate.getAll(accountKey) }
    }

    @Test
    fun `replaceSecretRaw evicts all cached lists`() = runBlocking {
        stubGetAll(entity())
        dao.getAll(accountKey)

        coEvery { raw.applicationWriteDao.replaceSecretRaw(any(), any(), any()) } returns 1
        daos.applicationWriteDao.replaceSecretRaw("app1", "old", "new")

        dao.getAll(accountKey)
        coVerify(exactly = 2) { delegate.getAll(accountKey) }
    }

    @Test
    fun `replaceLocalKeyRaw evicts all cached lists`() = runBlocking {
        stubGetAll(entity())
        dao.getAll(accountKey)

        coEvery { raw.applicationWriteDao.replaceLocalKeyRaw(any(), any(), any()) } returns 1
        daos.applicationWriteDao.replaceLocalKeyRaw("app1", "old", "new")

        dao.getAll(accountKey)
        coVerify(exactly = 2) { delegate.getAll(accountKey) }
    }

    @Test
    fun `deleteOldApplications evicts cached lists when rows are removed`() = runBlocking {
        stubGetAll(entity())
        dao.getAll(accountKey)

        coEvery { raw.permissionMaintenanceDao.deleteOldApplications(any()) } returns 1
        daos.permissionMaintenanceDao.deleteOldApplications(0L)

        dao.getAll(accountKey)
        coVerify(exactly = 2) { delegate.getAll(accountKey) }
    }

    @Test
    fun `permission-only writes do not evict the cached list`() = runBlocking {
        stubGetAll(entity())
        dao.getAll(accountKey)

        daos.permissionWriteDao.deletePermissions("app1")

        dao.getAll(accountKey)
        coVerify(exactly = 1) { delegate.getAll(accountKey) }
    }

    @Test
    fun `accounts are cached independently`() = runBlocking {
        val otherAccount = "otheraccounthexkey"
        coEvery { delegate.getAll(accountKey) } returns listOf(entity())
        coEvery { delegate.getAll(otherAccount) } returns emptyList()

        dao.getAll(accountKey)
        dao.getAll(otherAccount)
        dao.getAll(accountKey)
        dao.getAll(otherAccount)

        coVerify(exactly = 1) { delegate.getAll(accountKey) }
        coVerify(exactly = 1) { delegate.getAll(otherAccount) }
    }

    private fun <T> raceReadAgainstRevocation(
        stubFirstRead: (blockUntilRevoked: () -> Unit) -> Unit,
        read: () -> T,
        revoke: suspend () -> Unit,
    ) = runBlocking {
        val readStarted = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        stubFirstRead {
            readStarted.countDown()
            check(releaseRead.await(5, TimeUnit.SECONDS))
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val pending = executor.submit<T> { read() }
            assertTrue(readStarted.await(5, TimeUnit.SECONDS))
            revoke()
            releaseRead.countDown()
            pending.get(5, TimeUnit.SECONDS)
        } finally {
            releaseRead.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `read overlapping a permission revocation does not cache the stale grant`() {
        val grant = ApplicationPermissionsEntity(null, "app1", "SIGN_EVENT", 1, true, 4, Long.MAX_VALUE, 0)
        var firstRead = true
        raceReadAgainstRevocation(
            stubFirstRead = { block ->
                every { raw.permissionLookupDao.getPermission("app1", "SIGN_EVENT", 1) } answers {
                    if (firstRead) {
                        firstRead = false
                        block()
                        grant
                    } else {
                        null
                    }
                }
            },
            read = { daos.permissionLookupDao.getPermission("app1", "SIGN_EVENT", 1) },
            revoke = { daos.permissionWriteDao.deletePermissions("app1") },
        )

        assertNull(daos.permissionLookupDao.getPermission("app1", "SIGN_EVENT", 1))
    }

    @Test
    fun `read overlapping an app deletion does not cache the stale sign policy`() {
        var firstRead = true
        raceReadAgainstRevocation(
            stubFirstRead = { block ->
                every { raw.permissionLookupDao.getSignPolicy("app1") } answers {
                    if (firstRead) {
                        firstRead = false
                        block()
                        2
                    } else {
                        null
                    }
                }
            },
            read = { daos.permissionLookupDao.getSignPolicy("app1") },
            revoke = { daos.applicationWriteDao.delete("app1") },
        )

        assertNull(daos.permissionLookupDao.getSignPolicy("app1"))
    }

    @Test
    fun `getAll overlapping an app deletion does not cache the stale list`() {
        var firstRead = true
        raceReadAgainstRevocation(
            stubFirstRead = { block ->
                coEvery { delegate.getAll(accountKey) } answers {
                    if (firstRead) {
                        firstRead = false
                        block()
                        listOf(entity())
                    } else {
                        emptyList()
                    }
                }
            },
            read = { runBlocking { dao.getAll(accountKey) } },
            revoke = { daos.applicationWriteDao.delete(entity()) },
        )

        assertEquals(emptyList<ApplicationEntity>(), runBlocking { dao.getAll(accountKey) })
    }

    @Test
    fun `older suspended read cannot refill a cache invalidated by connection insertion`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val existing = entity("existing")
        val added = entity("added")
        var reads = 0
        coEvery { delegate.getAll(accountKey) } coAnswers {
            reads++
            if (reads == 1) {
                started.complete(Unit)
                release.await()
                listOf(existing)
            } else {
                listOf(existing, added)
            }
        }
        val oldRead = async(start = CoroutineStart.UNDISPATCHED) { dao.getAll(accountKey) }
        started.await()
        daos.applicationWriteDao.insertApplication(added)
        release.complete(Unit)
        assertEquals(listOf(existing), oldRead.await())
        assertEquals(listOf(existing, added), dao.getAll(accountKey))
        assertEquals(listOf(existing, added), dao.getAll(accountKey))
        coVerify(exactly = 2) { delegate.getAll(accountKey) }
    }

    @Test
    fun `older suspended read cannot restore a deleted connection`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val removed = entity("removed")
        var reads = 0
        coEvery { delegate.getAll(accountKey) } coAnswers {
            reads++
            if (reads == 1) {
                started.complete(Unit)
                release.await()
                listOf(removed)
            } else {
                emptyList()
            }
        }
        val oldRead = async(start = CoroutineStart.UNDISPATCHED) { dao.getAll(accountKey) }
        started.await()
        daos.applicationWriteDao.delete(removed)
        release.complete(Unit)
        oldRead.await()
        assertEquals(emptyList<ApplicationEntity>(), dao.getAll(accountKey))
        coVerify(exactly = 2) { delegate.getAll(accountKey) }
    }

    private fun plainAppWithPermissions(
        key: String = "app1",
        deleteAfter: Long = 0L,
    ) = ApplicationWithPermissions(
        application = ApplicationEntity.empty().copy(
            key = key,
            pubKey = accountKey,
            name = "App $key",
            isConnected = true,
            signPolicy = 1,
            deleteAfter = deleteAfter,
        ),
        permissions = mutableListOf(
            ApplicationPermissionsEntity(1, key, "SIGN_EVENT", 1, true, 4, Long.MAX_VALUE, 0),
        ),
    )

    @Test
    fun `getByKey hits delegate once per cache lifetime and returns defensive copies`() = runBlocking {
        val stored = plainAppWithPermissions()
        coEvery { delegate.getByKeyRaw("app1") } returns stored

        val first = dao.getByKey("app1")!!
        first.application.isConnected = false
        first.application.signPolicy = 99
        first.permissions.first().acceptable = false
        first.permissions.clear()

        val second = dao.getByKey("app1")!!
        coVerify(exactly = 1) { delegate.getByKeyRaw("app1") }
        assertNotSame(first, second)
        assertTrue(second.application.isConnected)
        assertEquals(1, second.application.signPolicy)
        assertEquals(1, second.permissions.size)
        assertTrue(second.permissions.first().acceptable)
    }

    @Test
    fun `getByKeySync caches results and shares cache with getByKey`() = runBlocking {
        val stored = plainAppWithPermissions()
        every { delegate.getByKeySyncRaw("app1") } returns stored

        val syncFirst = dao.getByKeySync("app1")
        val syncSecond = dao.getByKeySync("app1")
        val suspendHit = dao.getByKey("app1")

        verify(exactly = 1) { delegate.getByKeySyncRaw("app1") }
        coVerify(exactly = 0) { delegate.getByKeyRaw("app1") }
        assertEquals(stored, syncFirst)
        assertEquals(stored, syncSecond)
        assertEquals(stored, suspendHit)
    }

    @Test
    fun `getByKey caches null misses until invalidated`() = runBlocking {
        coEvery { delegate.getByKeyRaw("missing") } returns null

        assertNull(dao.getByKey("missing"))
        assertNull(dao.getByKey("missing"))
        coVerify(exactly = 1) { delegate.getByKeyRaw("missing") }

        val created = plainAppWithPermissions("missing")
        coEvery { delegate.getByKeyRaw("missing") } returns created
        daos.applicationWriteDao.insertApplication(created.application)

        assertEquals(created, dao.getByKey("missing"))
        coVerify(exactly = 2) { delegate.getByKeyRaw("missing") }
    }

    @Test
    fun `getByKey coalesces concurrent cold-cache misses into one delegate load`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val stored = plainAppWithPermissions("burst")
        coEvery { delegate.getByKeyRaw("burst") } coAnswers {
            started.complete(Unit)
            release.await()
            stored
        }

        val callers = List(12) {
            async(Dispatchers.Default) { dao.getByKey("burst") }
        }
        started.await()
        release.complete(Unit)
        val results = callers.awaitAll()

        coVerify(exactly = 1) { delegate.getByKeyRaw("burst") }
        results.forEach { assertEquals(stored, it) }
        assertNotSame(results[0], results[1])
    }

    @Test
    fun `cancelling the single-flight leader lets a waiting follower complete its own load`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val stored = plainAppWithPermissions("cancel-test")
        var calls = 0
        coEvery { delegate.getByKeyRaw("cancel-test") } coAnswers {
            calls++
            if (calls == 1) {
                started.complete(Unit)
                releaseFirst.await()
            }
            stored
        }

        val leader = async(start = CoroutineStart.UNDISPATCHED) { dao.getByKey("cancel-test") }
        started.await()
        val followers = List(8) {
            async(Dispatchers.Default) { dao.getByKey("cancel-test") }
        }
        leader.cancel()

        val results = followers.awaitAll()
        results.forEach { assertEquals(stored, it) }
        coVerify(atLeast = 2, atMost = 3) { delegate.getByKeyRaw("cancel-test") }
    }

    @Test
    fun `getByKey does not cache fallback ciphertext when decryption fails`() = runBlocking {
        mockkObject(SecureCryptoHelper, AmberLog)
        try {
            every { AmberLog.w(any(), any(), any()) } returns Unit
            val rawEncrypted = ApplicationWithPermissions(
                application = ApplicationEntity.empty().copy(
                    key = "locked-app",
                    pubKey = accountKey,
                    secret = "ciphertext-secret",
                    localKey = "ciphertext-local",
                ),
                permissions = mutableListOf(),
            )
            coEvery { delegate.getByKeyRaw("locked-app") } returns rawEncrypted
            every { SecureCryptoHelper.decryptBlocking(any()) } throws SecurityException("locked")

            val whileLocked = dao.getByKey("locked-app")
            assertEquals("ciphertext-secret", whileLocked?.application?.secret)

            every { SecureCryptoHelper.decryptBlocking("ciphertext-secret") } returns "plain-secret"
            every { SecureCryptoHelper.decryptBlocking("ciphertext-local") } returns "plain-local"

            val afterUnlock = dao.getByKey("locked-app")
            val cachedAfterUnlock = dao.getByKey("locked-app")
            assertEquals("plain-secret", afterUnlock?.application?.secret)
            assertEquals("plain-local", afterUnlock?.application?.localKey)
            assertEquals(afterUnlock, cachedAfterUnlock)
            coVerify(exactly = 2) { delegate.getByKeyRaw("locked-app") }
        } finally {
            unmockkObject(SecureCryptoHelper, AmberLog)
        }
    }

    @Test
    fun `byKey cache is invalidated by lastUsed secret localKey permission writes and memory trim`() = runBlocking {
        val stored = plainAppWithPermissions("app1")
        coEvery { delegate.getByKeyRaw("app1") } returns stored
        coEvery { raw.applicationWriteDao.replaceSecretRaw(any(), any(), any()) } returns 1
        coEvery { raw.applicationWriteDao.replaceLocalKeyRaw(any(), any(), any()) } returns 1

        dao.getByKey("app1")
        daos.applicationWriteDao.updateLastUsed("app1", 42L)
        dao.getByKey("app1")
        daos.applicationWriteDao.replaceSecretRaw("app1", "a", "b")
        dao.getByKey("app1")
        daos.applicationWriteDao.replaceLocalKeyRaw("app1", "a", "b")
        dao.getByKey("app1")
        daos.permissionWriteDao.deletePermissions("app1")
        dao.getByKey("app1")
        daos.clearMemoryCaches()
        dao.getByKey("app1")

        coVerify(exactly = 6) { delegate.getByKeyRaw("app1") }
    }

    @Test
    fun `getByKey overlapping a deletion does not cache the deleted row`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val stored = plainAppWithPermissions("gone")
        var reads = 0
        coEvery { delegate.getByKeyRaw("gone") } coAnswers {
            reads++
            if (reads == 1) {
                started.complete(Unit)
                release.await()
                stored
            } else {
                null
            }
        }

        val oldRead = async(start = CoroutineStart.UNDISPATCHED) { dao.getByKey("gone") }
        started.await()
        daos.applicationWriteDao.delete("gone")
        release.complete(Unit)

        assertEquals(stored, oldRead.await())
        assertNull(dao.getByKey("gone"))
        coVerify(exactly = 2) { delegate.getByKeyRaw("gone") }
    }

    @Test
    fun `getByKey still returns expired connections for distinct admission handling`() = runBlocking {
        val expired = plainAppWithPermissions("expired", deleteAfter = TimeUtils.now() - 60)
        coEvery { delegate.getByKeyRaw("expired") } returns expired

        val loaded = dao.getByKey("expired")
        assertNotNull(loaded)
        assertTrue(loaded!!.application.isExpired())
        assertFalse(plainAppWithPermissions("live", deleteAfter = 0L).application.isExpired())
    }
}
