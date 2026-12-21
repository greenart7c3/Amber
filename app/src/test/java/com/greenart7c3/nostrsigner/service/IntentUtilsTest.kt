package com.greenart7c3.nostrsigner.service

import android.content.Context
import android.content.pm.PackageManager
import com.greenart7c3.nostrsigner.common.nip55.decodeNip55Data
import com.greenart7c3.nostrsigner.common.nip55.isNip55UrlEncoded
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.BoundedBackgroundWriter
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentUtilsTest {

    @Test
    fun `decodeNip55Data removes nostrsigner prefix`() {
        val result = decodeNip55Data("nostrsigner:hello")
        assertEquals("hello", result)
    }

    @Test
    fun `decodeNip55Data URL-decodes percent-encoded characters`() {
        val result = decodeNip55Data("nostrsigner:hello%20world")
        assertEquals("hello world", result)
    }

    @Test
    fun `decodeNip55Data with replacePlus=true escapes plus before URL-decoding so it stays literal`() {
        val result = decodeNip55Data("nostrsigner:hello+world", replacePlus = true)
        assertEquals("hello+world", result)
    }

    @Test
    fun `decodeNip55Data with replacePlus=false treats plus as a form-encoded space`() {
        val result = decodeNip55Data("nostrsigner:hello+world", replacePlus = false)
        assertEquals("hello world", result)
    }

    @Test
    fun `decodeNip55Data with decode=false and replacePlus=false only strips prefix`() {
        val result = decodeNip55Data("nostrsigner:hello%20world", replacePlus = false, decode = false)
        assertEquals("hello%20world", result)
    }

    @Test
    fun `decodeNip55Data with decode=false and replacePlus=true strips prefix and swaps plus`() {
        val result = decodeNip55Data("nostrsigner:hello+world", replacePlus = true, decode = false)
        assertEquals("hello%2bworld", result)
    }

    @Test
    fun `decodeNip55Data handles input without nostrsigner prefix`() {
        val result = decodeNip55Data("hello%20world")
        assertEquals("hello world", result)
    }

    @Test
    fun `decodeNip55Data returns empty string for bare nostrsigner prefix`() {
        val result = decodeNip55Data("nostrsigner:")
        assertEquals("", result)
    }

    @Test
    fun `decodeNip55Data decodes multiple percent-encoded sequences`() {
        val result = decodeNip55Data("nostrsigner:foo%3Dbar%26baz%3D1")
        assertEquals("foo=bar&baz=1", result)
    }

    @Test
    fun `isNip55UrlEncoded returns true for lowercase hex percent-encoding`() {
        assertTrue(isNip55UrlEncoded("hello%20world"))
    }

    @Test
    fun `isNip55UrlEncoded returns true for uppercase hex percent-encoding`() {
        assertTrue(isNip55UrlEncoded("hello%2Bworld"))
    }

    @Test
    fun `isNip55UrlEncoded returns true for mixed-case hex percent-encoding`() {
        assertTrue(isNip55UrlEncoded("hello%3aworld"))
    }

    @Test
    fun `isNip55UrlEncoded returns false for plain text`() {
        assertFalse(isNip55UrlEncoded("hello world"))
    }

    @Test
    fun `isNip55UrlEncoded returns false for lone percent sign`() {
        assertFalse(isNip55UrlEncoded("100%"))
    }

    @Test
    fun `isNip55UrlEncoded returns false for percent followed by non-hex characters`() {
        assertFalse(isNip55UrlEncoded("hello%gg"))
    }

    @Test
    fun `isNip55UrlEncoded returns false for percent followed by only one hex digit`() {
        assertFalse(isNip55UrlEncoded("hello%2"))
    }

    @Test
    fun `isNip55UrlEncoded returns true when encoded sequence appears in middle of string`() {
        assertTrue(isNip55UrlEncoded("nostrsigner%3Ahello"))
    }

    @Test
    fun `isNip55UrlEncoded returns false for empty string`() {
        assertFalse(isNip55UrlEncoded(""))
    }

    @Test
    fun `parsePubKey returns npub unchanged when already npub-prefixed`() {
        val npub = "npub1testvalue"
        assertEquals(npub, parsePubKey(npub))
    }

    @Test
    fun `parsePubKey converts valid 32-byte hex key to npub format`() {
        val secp256k1GeneratorX = "79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798"
        val result = parsePubKey(secp256k1GeneratorX)
        assertNotNull(result)
        assertTrue(result!!.startsWith("npub1"))
    }

    @Test
    fun `parsePubKey returns null for odd-length hex string, which has no whole bytes`() {
        assertNull(parsePubKey("deadbeef1"))
    }

    @Test
    fun `isRemembered returns true when signPolicy is 2 regardless of permission`() {
        assertTrue(isRemembered(signPolicy = 2, permission = null) == true)
    }

    @Test
    fun `isRemembered returns true when signPolicy is 2 and the rejection has expired`() {
        val permission = permissionWith(acceptable = false, rejectUntil = TimeUtils.now() - 3600)
        assertTrue(isRemembered(signPolicy = 2, permission = permission) == true)
    }

    @Test
    fun `isRemembered returns false when signPolicy is 2 but an active rejection exists`() {
        val permission = permissionWith(acceptable = false, rejectUntil = TimeUtils.now() + 3600)
        assertEquals(false, isRemembered(signPolicy = 2, permission = permission))
    }

    @Test
    fun `isRemembered returns null when permission is null and signPolicy is not 2`() {
        assertNull(isRemembered(signPolicy = 0, permission = null))
    }

    @Test
    fun `isRemembered returns null when both time fields are zero`() {
        val permission = permissionWith(acceptUntil = 0L, rejectUntil = 0L)
        assertNull(isRemembered(signPolicy = null, permission = permission))
    }

    @Test
    fun `isRemembered returns false when rejectUntil is in the future and acceptable is false`() {
        val permission = permissionWith(acceptable = false, rejectUntil = TimeUtils.now() + 3600)
        assertEquals(false, isRemembered(signPolicy = null, permission = permission))
    }

    @Test
    fun `isRemembered returns true when acceptUntil is in the future and acceptable is true`() {
        val permission = permissionWith(acceptable = true, acceptUntil = TimeUtils.now() + 3600)
        assertEquals(true, isRemembered(signPolicy = null, permission = permission))
    }

    @Test
    fun `isRemembered returns null when acceptUntil has expired`() {
        val permission = permissionWith(acceptable = true, acceptUntil = TimeUtils.now() - 3600)
        assertNull(isRemembered(signPolicy = null, permission = permission))
    }

    @Test
    fun `isRemembered returns null when rejectUntil has expired`() {
        val permission = permissionWith(acceptable = false, rejectUntil = TimeUtils.now() - 3600)
        assertNull(isRemembered(signPolicy = null, permission = permission))
    }

    @Test
    fun `isRemembered returns null when signPolicy is 1`() {
        assertNull(isRemembered(signPolicy = 1, permission = null))
    }

    private fun isWebRequest(
        hasApplicationIdExtra: Boolean = false,
        hasBrowsableCategory: Boolean = false,
        referrerIsBrowser: Boolean = false,
        typeExtra: String? = null,
        dataString: String? = "nostrsigner:",
    ) = com.greenart7c3.nostrsigner.service.isWebRequest(hasApplicationIdExtra, hasBrowsableCategory, referrerIsBrowser, typeExtra, dataString)

    @Test
    fun `isWebRequest is true for Chrome application id extra`() {
        assertTrue(isWebRequest(hasApplicationIdExtra = true, typeExtra = "sign_event"))
    }

    @Test
    fun `isWebRequest is true for browsable category`() {
        assertTrue(isWebRequest(hasBrowsableCategory = true))
    }

    @Test
    fun `isWebRequest is true when referrer is a browser`() {
        assertTrue(isWebRequest(referrerIsBrowser = true))
    }

    @Test
    fun `isWebRequest is true for type query parameter without browser markers`() {
        assertTrue(isWebRequest(dataString = "nostrsigner:?type=get_public_key&callbackUrl=https://example.com/?event="))
        assertTrue(isWebRequest(dataString = "nostrsigner:%7B%22kind%22%3A1%7D?compressionType=none&type=sign_event"))
    }

    @Test
    fun `isWebRequest is true for url encoded type query parameter`() {
        assertTrue(isWebRequest(dataString = "nostrsigner:abc%3Ftype%3Dnip04_encrypt%26pubkey%3D123"))
    }

    @Test
    fun `isWebRequest is false for native app with type extra`() {
        assertFalse(isWebRequest(typeExtra = "sign_event", dataString = "nostrsigner:{\"content\":\"what?type=x\"}"))
        assertFalse(isWebRequest(hasBrowsableCategory = true, referrerIsBrowser = true, typeExtra = "sign_event"))
    }

    @Test
    fun `isWebRequest is false without markers or query`() {
        assertFalse(isWebRequest())
        assertFalse(isWebRequest(dataString = null))
        assertFalse(isWebRequest(dataString = "nostrsigner:?pubkey=123"))
    }

    @Test
    fun `persistNativeAppMetadata skips repeated lookups once name and icon are populated`() = runBlocking {
        IntentUtils.clearNativeAppMetadataCache()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val daos = relaxedApplicationDaos()
            val repo = mockk<AccountRepository>(relaxed = true)
            every { repo.daos(any()) } returns daos
            val account = newTestAccount(scope)
            val saved = ApplicationWithPermissions(
                application = ApplicationEntity.empty().copy(
                    key = "com.example.app",
                    name = "Example",
                    icon = "/tmp/icon.png",
                ),
                permissions = mutableListOf(),
            )
            coEvery { daos.applicationDao.getByKeyRaw("com.example.app") } returns saved
            IntentUtils.install(repo, scope, EphemeralPayloadStore(scope)) { null }
            val context = mockk<Context>(relaxed = true)

            IntentUtils.persistNativeAppMetadata(context, account, "com.example.app")
            IntentUtils.persistNativeAppMetadata(context, account, "com.example.app")

            coVerify(exactly = 1) { daos.applicationDao.getByKeyRaw("com.example.app") }
            assertTrue(NativeAppMetadataCapture.isCapturedOrInFlight(account.npub, "com.example.app"))
        } finally {
            IntentUtils.clearNativeAppMetadataCache()
            scope.cancel()
        }
    }

    @Test
    fun `persistNativeAppMetadata deduplicates concurrent in-flight captures`() = runBlocking {
        IntentUtils.clearNativeAppMetadataCache()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val daos = relaxedApplicationDaos()
            val repo = mockk<AccountRepository>(relaxed = true)
            every { repo.daos(any()) } returns daos
            val account = newTestAccount(scope)
            val saved = ApplicationWithPermissions(
                application = ApplicationEntity.empty().copy(
                    key = "com.example.concurrent",
                    name = "Example",
                    icon = "/tmp/icon.png",
                ),
                permissions = mutableListOf(),
            )
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            coEvery { daos.applicationDao.getByKeyRaw("com.example.concurrent") } coAnswers {
                started.complete(Unit)
                release.await()
                saved
            }
            IntentUtils.install(repo, scope, EphemeralPayloadStore(scope)) { null }
            val context = mockk<Context>(relaxed = true)

            val first = async(start = CoroutineStart.UNDISPATCHED) {
                IntentUtils.persistNativeAppMetadata(context, account, "com.example.concurrent")
            }
            started.await()
            assertTrue(NativeAppMetadataCapture.isCapturedOrInFlight(account.npub, "com.example.concurrent"))
            IntentUtils.persistNativeAppMetadata(context, account, "com.example.concurrent")
            release.complete(Unit)
            first.await()

            coVerify(exactly = 1) { daos.applicationDao.getByKeyRaw("com.example.concurrent") }
        } finally {
            IntentUtils.clearNativeAppMetadataCache()
            scope.cancel()
        }
    }

    @Test
    fun `persistNativeAppMetadata caches attempted lookup even when PackageManager hides the caller`() = runBlocking {
        IntentUtils.clearNativeAppMetadataCache()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        mockkObject(AppIconStore)
        try {
            every { AppIconStore.resolveIconPath(any(), any()) } returns null
            val daos = relaxedApplicationDaos()
            val repo = mockk<AccountRepository>(relaxed = true)
            every { repo.daos(any()) } returns daos
            val account = newTestAccount(scope)
            val saved = ApplicationWithPermissions(
                application = ApplicationEntity.empty().copy(
                    key = "com.hidden.app",
                    name = "",
                    icon = "",
                ),
                permissions = mutableListOf(),
            )
            coEvery { daos.applicationDao.getByKeyRaw("com.hidden.app") } returns saved
            val pm = mockk<PackageManager>()
            every { pm.getApplicationInfo("com.hidden.app", 0) } throws PackageManager.NameNotFoundException()
            val context = mockk<Context>(relaxed = true)
            every { context.packageManager } returns pm
            IntentUtils.install(repo, scope, EphemeralPayloadStore(scope)) { null }

            IntentUtils.persistNativeAppMetadata(context, account, "com.hidden.app")
            IntentUtils.persistNativeAppMetadata(context, account, "com.hidden.app")

            coVerify(exactly = 1) { daos.applicationDao.getByKeyRaw("com.hidden.app") }
            coVerify(exactly = 0) { daos.applicationWriteDao.updateNameAndIcon(any(), any(), any()) }
            assertTrue(NativeAppMetadataCapture.isCapturedOrInFlight(account.npub, "com.hidden.app"))
        } finally {
            unmockkObject(AppIconStore)
            IntentUtils.clearNativeAppMetadataCache()
            scope.cancel()
        }
    }

    @Test
    fun `launchIfNotCaptured claims synchronously before coroutine starts and releases when saturated`() {
        NativeAppMetadataCapture.clear()
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
        try {
            val daos = relaxedApplicationDaos()
            val repo = mockk<AccountRepository>(relaxed = true)
            every { repo.daos(any()) } returns daos
            val account = newTestAccount(scope)
            coEvery { daos.applicationDao.getByKeyRaw("com.burst.app") } returns null
            val context = mockk<Context>(relaxed = true)
            val limiter = BoundedBackgroundWriter(maxPending = 8)

            val firstLaunched = NativeAppMetadataCapture.launchIfNotCaptured(scope, limiter, repo, context, account, "com.burst.app")
            val duplicateLaunches = List(9) {
                NativeAppMetadataCapture.launchIfNotCaptured(scope, limiter, repo, context, account, "com.burst.app")
            }

            assertTrue(firstLaunched)
            assertTrue(duplicateLaunches.none { it })
            assertTrue(NativeAppMetadataCapture.isCapturedOrInFlight(account.npub, "com.burst.app"))

            scheduler.advanceUntilIdle()
            coVerify(exactly = 1) { daos.applicationDao.getByKeyRaw("com.burst.app") }
            assertFalse(NativeAppMetadataCapture.isCapturedOrInFlight(account.npub, "com.burst.app"))

            val fullLimiter = BoundedBackgroundWriter(maxPending = 0)
            assertFalse(NativeAppMetadataCapture.launchIfNotCaptured(scope, fullLimiter, repo, context, account, "com.burst.app"))
            assertFalse(NativeAppMetadataCapture.isCapturedOrInFlight(account.npub, "com.burst.app"))
        } finally {
            NativeAppMetadataCapture.clear()
            scope.cancel()
        }
    }

    private fun permissionWith(
        acceptable: Boolean = true,
        acceptUntil: Long = 0L,
        rejectUntil: Long = 0L,
    ) = ApplicationPermissionsEntity(
        id = 1,
        pkKey = "testKey",
        type = "sign_event",
        kind = 1,
        acceptable = acceptable,
        rememberType = 1,
        acceptUntil = acceptUntil,
        rejectUntil = rejectUntil,
    )
}
