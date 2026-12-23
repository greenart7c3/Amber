package com.greenart7c3.nostrsigner

import android.content.Context
import android.content.pm.PackageManager
import android.security.keystore.KeyGenParameterSpec
import android.util.Base64
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationWriteDao
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import java.io.IOException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.util.Base64 as JvmBase64
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class SecureCryptoCoverageTest {
    private val keyA: SecretKey = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
    private val keyB: SecretKey = SecretKeySpec(ByteArray(32) { (it + 41).toByte() }, "AES")
    private val keyEntries = mutableMapOf<String, SecretKey>()
    private val fakeKeyStore = mockk<KeyStore>(relaxed = true)
    private val fakeKeyGen = mockk<KeyGenerator>(relaxed = true)
    private val appPrefs = FakePreferences()
    private val packageManager = mockk<PackageManager>(relaxed = true)
    private val context = mockk<Context>(relaxed = true) {
        every { applicationContext } returns this
        every { getSharedPreferences("prefs", Context.MODE_PRIVATE) } returns appPrefs
        every { packageManager } returns this@SecureCryptoCoverageTest.packageManager
    }
    private val applicationDao = mockk<ApplicationDao>(relaxed = true)
    private val applicationWriteDao = mockk<ApplicationWriteDao>(relaxed = true)
    private val accountRepository = mockk<AccountRepository>(relaxed = true) {
        every { daos(any()) } returns relaxedApplicationDaos(
            applicationDao = applicationDao,
            applicationWriteDao = applicationWriteDao,
        )
    }

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkStatic(KeyStore::class, KeyGenerator::class, Base64::class)
            mockkConstructor(KeyGenParameterSpec.Builder::class)
            mockkObject(AmberLog, DataStoreAccess, WebDavSettings, SavedAccounts, KeystorePolicy)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkStatic(KeyStore::class, KeyGenerator::class, Base64::class)
            unmockkConstructor(KeyGenParameterSpec.Builder::class)
            unmockkObject(AmberLog, DataStoreAccess, WebDavSettings, SavedAccounts, KeystorePolicy)
        }
    }

    @Before
    fun setUp() {
        clearStaticMockk(KeyStore::class, KeyGenerator::class, Base64::class)
        clearMocks(AmberLog, DataStoreAccess, WebDavSettings, SavedAccounts, KeystorePolicy, answers = true, recordedCalls = true)
        clearCachedHandle()
        keyEntries.clear()

        every { AmberLog.d(any(), any<String>()) } just runs
        every { AmberLog.w(any(), any<String>()) } just runs
        every { AmberLog.w(any(), any<String>(), any()) } just runs
        every { AmberLog.e(any(), any<String>(), any()) } just runs

        every { Base64.encodeToString(any(), any()) } answers {
            JvmBase64.getEncoder().encodeToString(firstArg())
        }
        every { Base64.decode(any<String>(), any()) } answers {
            JvmBase64.getDecoder().decode(firstArg<String>())
        }

        every { KeyStore.getInstance("AndroidKeyStore") } returns fakeKeyStore
        every { fakeKeyStore.load(null) } just runs
        every { fakeKeyStore.containsAlias(any()) } answers { keyEntries.containsKey(firstArg()) }
        every { fakeKeyStore.getEntry(any(), null) } answers {
            keyEntries[firstArg()]?.let { KeyStore.SecretKeyEntry(it) }
        }
        every { fakeKeyStore.deleteEntry(any()) } answers {
            keyEntries.remove(firstArg())
        }

        every { anyConstructed<KeyGenParameterSpec.Builder>().setBlockModes(*anyVararg()) } answers { self as KeyGenParameterSpec.Builder }
        every { anyConstructed<KeyGenParameterSpec.Builder>().setEncryptionPaddings(*anyVararg()) } answers { self as KeyGenParameterSpec.Builder }
        every { anyConstructed<KeyGenParameterSpec.Builder>().setKeySize(any()) } answers { self as KeyGenParameterSpec.Builder }
        every { anyConstructed<KeyGenParameterSpec.Builder>().setUnlockedDeviceRequired(any()) } answers { self as KeyGenParameterSpec.Builder }
        every { anyConstructed<KeyGenParameterSpec.Builder>().setIsStrongBoxBacked(any()) } answers { self as KeyGenParameterSpec.Builder }
        every { anyConstructed<KeyGenParameterSpec.Builder>().build() } returns mockk(relaxed = true)

        every { KeyGenerator.getInstance(any(), eq("AndroidKeyStore")) } returns fakeKeyGen
        every { fakeKeyGen.init(any<java.security.spec.AlgorithmParameterSpec>()) } just runs
        every { fakeKeyGen.generateKey() } returns keyA

        every { KeystorePolicy.activeAlias(any()) } returns "AMBER_AES_KEY"
        every { KeystorePolicy.requireUnlockedDevice(any()) } returns false
        every { KeystorePolicy.commitActiveAlias(any(), any()) } returns true
        every { KeystorePolicy.commitActiveAlias(any(), any(), any()) } returns true
        every { SavedAccounts.all(any()) } returns emptyList()
        coEvery { DataStoreAccess.getPinRaw(any()) } returns null
        every { WebDavSettings.encryptedPassword(any()) } returns ""

        SecureCryptoHelper.install(context, accountRepository)
    }

    @After
    fun tearDown() {
        clearCachedHandle()
    }

    private fun clearCachedHandle() {
        val field = SecureCryptoHelper::class.java.getDeclaredField("cachedHandle")
        field.isAccessible = true
        field.set(SecureCryptoHelper, null)
    }

    @Test
    fun `encrypt and decrypt round trip in suspend and blocking modes`() = runBlocking {
        keyEntries["AMBER_AES_KEY"] = keyA

        val encrypted = SecureCryptoHelper.encrypt("hello-amber")
        assertNotEquals("hello-amber", encrypted)
        assertEquals("hello-amber", SecureCryptoHelper.decrypt(encrypted))

        val blockingEncrypted = SecureCryptoHelper.encryptBlocking("blocking-secret")
        assertEquals("blocking-secret", SecureCryptoHelper.decryptBlocking(blockingEncrypted))
    }

    @Test
    fun `decrypt falls back to previous key while rotating and throws when neither matches`() = runBlocking {
        keyEntries["AMBER_AES_KEY"] = keyA
        val encryptedWithA = SecureCryptoHelper.encrypt("rotated-value")

        clearCachedHandle()
        keyEntries["AMBER_AES_KEY"] = keyA
        keyEntries["AMBER_AES_KEY_B"] = keyB
        every { KeystorePolicy.activeAlias(any()) } returns "AMBER_AES_KEY_B"

        assertEquals("rotated-value", SecureCryptoHelper.decrypt(encryptedWithA))

        clearCachedHandle()
        keyEntries.remove("AMBER_AES_KEY")
        val failed = runCatching { SecureCryptoHelper.decrypt(encryptedWithA) }.exceptionOrNull()
        assertTrue(failed is AEADBadTagException)
    }

    @Test
    fun `loadHandle generates key when keystore is empty and adopts other alias when recorded is missing`() = runBlocking {
        val cipherText = SecureCryptoHelper.encrypt("generated")
        assertEquals("generated", SecureCryptoHelper.decrypt(cipherText))
        verify(exactly = 1) { fakeKeyGen.generateKey() }

        clearCachedHandle()
        keyEntries.clear()
        keyEntries["AMBER_AES_KEY_B"] = keyB
        every { KeystorePolicy.activeAlias(any()) } returns "AMBER_AES_KEY"
        every { KeystorePolicy.commitActiveAlias(any(), eq("AMBER_AES_KEY_B")) } returns false

        val cipherTextB = SecureCryptoHelper.encrypt("adopted")
        assertEquals("adopted", SecureCryptoHelper.decrypt(cipherTextB))
        verify { KeystorePolicy.commitActiveAlias(context, "AMBER_AES_KEY_B") }
    }

    @Test
    fun `withFreshKeyRetry reloads handle once on keystore exceptions`() = runBlocking {
        val badKey = mockk<SecretKey>(relaxed = true)
        val exceptions = listOf(
            InvalidKeyException("invalid"),
            KeyStoreException("keystore"),
            UnrecoverableKeyException("unrecoverable"),
            ProviderException("provider"),
        )
        for (ex in exceptions) {
            clearCachedHandle()
            keyEntries["AMBER_AES_KEY"] = keyA
            var calls = 0
            every { fakeKeyStore.getEntry("AMBER_AES_KEY", null) } answers {
                calls++
                if (calls == 1) KeyStore.SecretKeyEntry(badKey) else KeyStore.SecretKeyEntry(keyA)
            }
            every { badKey.format } returns "RAW"
            every { badKey.encoded } throws ex

            val encrypted = SecureCryptoHelper.encrypt("retry-${ex.javaClass.simpleName}")
            assertEquals("retry-${ex.javaClass.simpleName}", SecureCryptoHelper.decrypt(encrypted))
        }
    }

    @Test
    fun `rotateKey initializes first key when none exists and throws if policy commit fails`() = runBlocking {
        every { fakeKeyGen.generateKey() } returns keyA
        SecureCryptoHelper.rotateKey(context, requireUnlockedDevice = false)
        verify { KeystorePolicy.commitActiveAlias(context, "AMBER_AES_KEY", false) }

        keyEntries.clear()
        every { KeystorePolicy.commitActiveAlias(context, "AMBER_AES_KEY", true) } returns false
        val failure = runCatching { SecureCryptoHelper.rotateKey(context, requireUnlockedDevice = true) }.exceptionOrNull()
        assertTrue(failure is IOException)
    }

    @Test
    fun `rotateKey re-encrypts accounts pin webdav and app secrets and removes previous key`() = runBlocking {
        keyEntries["AMBER_AES_KEY"] = keyA
        val privA = SecureCryptoHelper.encryptBlocking("priv-key-1")
        val seedA = SecureCryptoHelper.encryptBlocking("seed-words-1")
        val pinA = SecureCryptoHelper.encryptBlocking("1234")
        val webdavA = SecureCryptoHelper.encryptBlocking("dav-pass")
        val secretA = SecureCryptoHelper.encryptBlocking("app-secret")
        val localKeyA = SecureCryptoHelper.encryptBlocking("local-key")

        var privRaw: String? = privA
        var seedRaw: String? = seedA
        var pinRaw: String? = pinA
        var webdavRaw = webdavA
        var appSecretRaw = secretA
        var appLocalRaw = localKeyA

        every { SavedAccounts.all(context) } returns listOf(AccountInfo("npub1alice", false))
        coEvery { DataStoreAccess.getEncryptedRaw(context, "npub1alice", DataStoreAccess.NOSTR_PRIVKEY) } answers { privRaw }
        coEvery { DataStoreAccess.getEncryptedRaw(context, "npub1alice", DataStoreAccess.SEED_WORDS) } answers { seedRaw }
        coEvery { DataStoreAccess.replaceEncryptedRaw(context, "npub1alice", DataStoreAccess.NOSTR_PRIVKEY, any(), any()) } answers {
            privRaw = arg(4)
            true
        }
        coEvery { DataStoreAccess.replaceEncryptedRaw(context, "npub1alice", DataStoreAccess.SEED_WORDS, any(), any()) } answers {
            seedRaw = arg(4)
            true
        }
        coEvery { DataStoreAccess.getPinRaw(context) } answers { pinRaw }
        coEvery { DataStoreAccess.replacePinRaw(context, any(), any()) } answers {
            pinRaw = arg(2)
            true
        }
        every { WebDavSettings.encryptedPassword(context) } answers { webdavRaw }
        every { WebDavSettings.replaceEncryptedPassword(context, any(), any()) } answers {
            webdavRaw = arg(2)
            true
        }
        coEvery { applicationDao.getAllApplicationsRaw() } answers {
            listOf(ApplicationEntity.empty().copy(key = "app1", secret = appSecretRaw, localKey = appLocalRaw))
        }
        coEvery { applicationWriteDao.replaceSecretRaw("app1", any(), any()) } answers {
            appSecretRaw = arg(2)
            1
        }
        coEvery { applicationWriteDao.replaceLocalKeyRaw("app1", any(), any()) } answers {
            appLocalRaw = arg(2)
            1
        }
        every { fakeKeyGen.generateKey() } answers {
            keyEntries["AMBER_AES_KEY_B"] = keyB
            keyB
        }

        SecureCryptoHelper.rotateKey(context, requireUnlockedDevice = false)

        assertFalse(keyEntries.containsKey("AMBER_AES_KEY"))
        assertEquals("priv-key-1", SecureCryptoHelper.decryptBlocking(privRaw!!))
        assertEquals("seed-words-1", SecureCryptoHelper.decryptBlocking(seedRaw!!))
        assertEquals("1234", SecureCryptoHelper.decryptBlocking(pinRaw!!))
        assertEquals("dav-pass", SecureCryptoHelper.decryptBlocking(webdavRaw))
        assertEquals("app-secret", SecureCryptoHelper.decryptBlocking(appSecretRaw))
        assertEquals("local-key", SecureCryptoHelper.decryptBlocking(appLocalRaw))
    }

    @Test
    fun `rotateKey handles keygen failure commit failure and incomplete previous rotation`() = runBlocking {
        keyEntries["AMBER_AES_KEY"] = keyA
        every { fakeKeyGen.generateKey() } throws ProviderException("broken")
        val genFailure = runCatching { SecureCryptoHelper.rotateKey(context, false) }.exceptionOrNull()
        assertTrue(genFailure is ProviderException)
        verify { fakeKeyStore.deleteEntry("AMBER_AES_KEY_B") }

        every { fakeKeyGen.generateKey() } returns keyB
        every { KeystorePolicy.commitActiveAlias(context, "AMBER_AES_KEY_B", true) } returns false
        val commitFailure = runCatching { SecureCryptoHelper.rotateKey(context, true) }.exceptionOrNull()
        assertTrue(commitFailure is IOException)
        verify { KeystorePolicy.commitActiveAlias(context, "AMBER_AES_KEY", false) }

        keyEntries["AMBER_AES_KEY"] = keyA
        keyEntries["AMBER_AES_KEY_B"] = keyB
        every { KeystorePolicy.commitActiveAlias(context, any(), any()) } returns true
        every { SavedAccounts.all(context) } throws RuntimeException("db error")
        val incomplete = runCatching { SecureCryptoHelper.rotateKey(context, false) }.exceptionOrNull()
        assertTrue(incomplete is IllegalStateException)
    }

    @Test
    fun `rotateKey keeps previous key when replace fails and completePendingRotation finishes later`() = runBlocking {
        keyEntries["AMBER_AES_KEY"] = keyA
        val pinA = SecureCryptoHelper.encryptBlocking("9999")
        var pinRaw: String? = pinA
        var failReplace = true
        coEvery { DataStoreAccess.getPinRaw(context) } answers { pinRaw }
        coEvery { DataStoreAccess.replacePinRaw(context, any(), any()) } answers {
            if (failReplace) throw IOException("write failed")
            pinRaw = arg(2)
            true
        }
        every { fakeKeyGen.generateKey() } answers {
            keyEntries["AMBER_AES_KEY_B"] = keyB
            keyB
        }

        SecureCryptoHelper.rotateKey(context, false)
        assertTrue(keyEntries.containsKey("AMBER_AES_KEY"))

        every { KeystorePolicy.activeAlias(context) } returns "AMBER_AES_KEY_B"
        SecureCryptoHelper.completePendingRotation(context)
        assertTrue(keyEntries.containsKey("AMBER_AES_KEY"))

        failReplace = false
        SecureCryptoHelper.completePendingRotation(context)
        assertFalse(keyEntries.containsKey("AMBER_AES_KEY"))
        assertEquals("9999", SecureCryptoHelper.decryptBlocking(pinRaw!!))
        coVerify(atLeast = 2) { DataStoreAccess.replacePinRaw(context, any(), any()) }
    }

    @Test
    fun `completePendingRotation returns early when no pending alias or missing active key`() = runBlocking {
        keyEntries["AMBER_AES_KEY"] = keyA
        SecureCryptoHelper.completePendingRotation(context)
        verify(exactly = 0) { fakeKeyStore.deleteEntry(any()) }

        keyEntries.clear()
        every { fakeKeyStore.containsAlias("AMBER_AES_KEY") } returns true
        every { fakeKeyStore.containsAlias("AMBER_AES_KEY_B") } returns true
        every { fakeKeyStore.getEntry("AMBER_AES_KEY", null) } returns null
        SecureCryptoHelper.completePendingRotation(context)
        verify(exactly = 0) { fakeKeyStore.deleteEntry(any()) }
    }

    @Test
    fun `sweep skips unreadable values and stops after max passes when values keep changing`() = runBlocking {
        keyEntries["AMBER_AES_KEY"] = keyA
        val pinA = SecureCryptoHelper.encryptBlocking("5555")
        coEvery { DataStoreAccess.getPinRaw(context) } returns pinA
        coEvery { DataStoreAccess.replacePinRaw(context, any(), any()) } returns true
        every { WebDavSettings.encryptedPassword(context) } returns "not-valid-base64!!!"
        every { fakeKeyGen.generateKey() } answers {
            keyEntries["AMBER_AES_KEY_B"] = keyB
            keyB
        }

        SecureCryptoHelper.rotateKey(context, false)
        assertTrue(keyEntries.containsKey("AMBER_AES_KEY"))
        coVerify(exactly = 3) { DataStoreAccess.replacePinRaw(context, any(), any()) }
    }

    @Test
    fun `hasStrongBox and isPrunedKeystoreOperation evaluate edge cases`() {
        every { packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE) } returns true
        runCatching { context.hasStrongBox() }

        val selfCycle = ProviderException("cycle")
        assertFalse(selfCycle.isPrunedKeystoreOperation { false })
        assertTrue(selfCycle.isPrunedKeystoreOperation { it === selfCycle })
        assertFalse(RuntimeException("other").isPrunedKeystoreOperation { true })
    }
}
