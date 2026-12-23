package com.greenart7c3.nostrsigner

import android.content.Context
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkObject
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStoreAccessCoverageTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var filesDir: File
    private lateinit var context: Context

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(SecureCryptoHelper, AmberLog)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkObject(SecureCryptoHelper, AmberLog)
        }
    }

    @Before
    fun setUp() {
        clearMocks(SecureCryptoHelper, AmberLog, answers = true, recordedCalls = true)
        every { AmberLog.d(any(), any<String>()) } just runs
        coEvery { SecureCryptoHelper.encrypt(any()) } answers { "enc:${firstArg<String>()}" }
        coEvery { SecureCryptoHelper.decrypt(any()) } answers { firstArg<String>().removePrefix("enc:") }

        resetAppDataStore()
        filesDir = tempFolder.newFolder("files")
        context = mockk(relaxed = true) {
            every { applicationContext } returns this
            every { filesDir } returns this@DataStoreAccessCoverageTest.filesDir
        }
    }

    @After
    fun tearDown() {
        resetAppDataStore()
    }

    private fun resetAppDataStore() {
        val field = DataStoreAccess::class.java.getDeclaredField("appDataStore")
        field.isAccessible = true
        field.set(DataStoreAccess, null)
    }

    @Test
    fun `encrypted account key save get replace and clear flow`() = runBlocking {
        val npub = "npub1ds${UUID.randomUUID().toString().replace("-", "")}"

        assertNull(DataStoreAccess.getEncryptedRaw(context, npub, DataStoreAccess.NOSTR_PRIVKEY))
        val emptyErr = runCatching {
            DataStoreAccess.getEncryptedKey(context, npub, DataStoreAccess.NOSTR_PRIVKEY)
        }.exceptionOrNull()
        assertTrue(emptyErr is FailedMigrationException)

        DataStoreAccess.saveEncryptedKey(context, npub, DataStoreAccess.NOSTR_PRIVKEY, "priv-hex")
        assertEquals("enc:priv-hex", DataStoreAccess.getEncryptedRaw(context, npub, DataStoreAccess.NOSTR_PRIVKEY))
        assertEquals("priv-hex", DataStoreAccess.getEncryptedKey(context, npub, DataStoreAccess.NOSTR_PRIVKEY))

        val missingKeyErr = runCatching {
            DataStoreAccess.getEncryptedKey(context, npub, DataStoreAccess.SEED_WORDS)
        }.exceptionOrNull()
        assertTrue(missingKeyErr is FailedMigrationException)

        assertFalse(DataStoreAccess.replaceEncryptedRaw(context, npub, DataStoreAccess.NOSTR_PRIVKEY, "wrong", "enc:new"))
        assertTrue(DataStoreAccess.replaceEncryptedRaw(context, npub, DataStoreAccess.NOSTR_PRIVKEY, "enc:priv-hex", "enc:new-hex"))
        assertEquals("new-hex", DataStoreAccess.getEncryptedKey(context, npub, DataStoreAccess.NOSTR_PRIVKEY))

        DataStoreAccess.clearCacheForNpub(context, npub)
        assertNull(DataStoreAccess.getEncryptedRaw(context, npub, DataStoreAccess.NOSTR_PRIVKEY))
    }

    @Test
    fun `pin save load raw replace and removal flow`() = runBlocking {
        assertNull(DataStoreAccess.loadPin(context))
        assertNull(DataStoreAccess.getPinRaw(context))

        DataStoreAccess.savePin(context, "1234")
        assertEquals("enc:1234", DataStoreAccess.getPinRaw(context))
        assertEquals("1234", DataStoreAccess.loadPin(context))

        assertFalse(DataStoreAccess.replacePinRaw(context, "enc:0000", "enc:5678"))
        assertTrue(DataStoreAccess.replacePinRaw(context, "enc:1234", "enc:5678"))
        assertEquals("5678", DataStoreAccess.loadPin(context))

        DataStoreAccess.savePin(context, null)
        assertNull(DataStoreAccess.getPinRaw(context))
        assertNull(DataStoreAccess.loadPin(context))
    }
}
