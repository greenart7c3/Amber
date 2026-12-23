package com.greenart7c3.nostrsigner

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.greenart7c3.nostrsigner.models.Account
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
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@Suppress("DEPRECATION")
class LegacyStorageMigrationCoverageTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var rootDir: File
    private lateinit var filesDir: File
    private lateinit var sharedPrefsDir: File
    private lateinit var appPrefs: FakePreferences
    private val accountPrefsMap = mutableMapOf<String, FakePreferences>()
    private val legacyPrefsMap = mutableMapOf<String, SharedPreferences>()
    private lateinit var context: Context

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkConstructor(MasterKey.Builder::class)
            mockkStatic(EncryptedSharedPreferences::class)
            mockkObject(AmberLog, AccountStorage, DataStoreAccess)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(MasterKey.Builder::class)
            unmockkStatic(EncryptedSharedPreferences::class)
            unmockkObject(AmberLog, AccountStorage, DataStoreAccess)
        }
    }

    @Before
    fun setUp() {
        clearStaticMockk(EncryptedSharedPreferences::class)
        clearMocks(AmberLog, AccountStorage, DataStoreAccess, answers = true, recordedCalls = true)
        SavedAccounts.invalidate()
        accountPrefsMap.clear()
        legacyPrefsMap.clear()

        every { AmberLog.d(any(), any<String>()) } just runs
        every { AmberLog.w(any(), any<String>()) } just runs
        every { AmberLog.e(any(), any<String>(), any()) } just runs
        every { AccountStorage.invalidateCaches() } answers { SavedAccounts.invalidate() }

        rootDir = tempFolder.newFolder("app_root")
        filesDir = File(rootDir, "files").apply { mkdirs() }
        sharedPrefsDir = File(rootDir, "shared_prefs").apply { mkdirs() }
        appPrefs = FakePreferences()

        context = mockk(relaxed = true) {
            every { applicationContext } returns this
            every { filesDir } returns this@LegacyStorageMigrationCoverageTest.filesDir
            every { getSharedPreferences("prefs", Context.MODE_PRIVATE) } returns appPrefs
            every { getSharedPreferences(match { it.startsWith("prefs_") }, Context.MODE_PRIVATE) } answers {
                accountPrefsMap.getOrPut(firstArg()) { FakePreferences() }
            }
        }

        val fakeMasterKey = mockk<MasterKey>(relaxed = true)
        every { anyConstructed<MasterKey.Builder>().setKeyScheme(any()) } answers { self as MasterKey.Builder }
        every { anyConstructed<MasterKey.Builder>().build() } returns fakeMasterKey
        @Suppress("DEPRECATION")
        every {
            EncryptedSharedPreferences.create(any<Context>(), any<String>(), any<MasterKey>(), any(), any())
        } answers {
            val fileName = secondArg<String>()
            legacyPrefsMap[fileName] ?: FakePreferences()
        }

        every { DataStoreAccess.NOSTR_PRIVKEY } returns stringPreferencesKey("nostr_privkey")
        every { DataStoreAccess.SEED_WORDS } returns stringPreferencesKey("seed_words")
        every { DataStoreAccess.PIN } returns stringPreferencesKey("pin")
        coEvery { DataStoreAccess.getEncryptedRaw(any(), any(), any()) } returns null
        coEvery { DataStoreAccess.saveEncryptedKey(any(), any(), any(), any()) } just runs
        coEvery { DataStoreAccess.getPinRaw(any()) } returns null
        coEvery { DataStoreAccess.savePin(any(), any()) } just runs
    }

    @Test
    fun `needed returns true only when legacy secret keeper xml exists`() {
        assertFalse(LegacyStorageMigration.needed(context))

        File(sharedPrefsDir, "other.xml").writeText("<map/>")
        assertFalse(LegacyStorageMigration.needed(context))

        File(sharedPrefsDir, "secret_keeper.xml").writeText("<map/>")
        assertTrue(LegacyStorageMigration.needed(context))
    }

    @Test
    fun `run migrates accounts pin tor settings and deletes legacy files when all reopen`() = runBlocking {
        val settingsFile = File(sharedPrefsDir, "secret_keeper.xml").apply { writeText("<map/>") }
        val aliceFile = File(sharedPrefsDir, "secret_keeper_npub1alice.xml").apply { writeText("<map/>") }
        val bobFile = File(sharedPrefsDir, "secret_keeper_npub1bob.xml").apply { writeText("<map/>") }

        legacyPrefsMap["secret_keeper"] = FakePreferences(
            mapOf(
                "all_saved_accounts" to "npub1alice,npub1missing",
                "currently_logged_in_account" to "npub1alice",
                "pin" to "4321",
                "privacy_mode" to true,
                "last_biometrics_time" to 12345L,
                "float_pref" to 1.5f,
                "bad_set" to setOf(1, 2),
            ),
        )
        legacyPrefsMap["secret_keeper_npub1alice"] = FakePreferences(
            mapOf(
                "nostr_privkey" to "alice-priv",
                "seed_words" to "twelve seed words",
                "nostr_pubkey" to "alice-pub",
                "use_proxy" to true,
                "proxy_port" to 9150,
            ),
        )
        legacyPrefsMap["secret_keeper_npub1bob"] = FakePreferences(
            mapOf(
                "nostr_privkey" to "bob-priv",
                "nostr_pubkey" to "bob-pub",
            ),
        )
        coEvery { AccountStorage.load(context, any()) } returns mockk<Account>(relaxed = true)

        LegacyStorageMigration.run(context)

        val privKeyPref = stringPreferencesKey("nostr_privkey")
        val seedWordsPref = stringPreferencesKey("seed_words")
        coVerify { DataStoreAccess.saveEncryptedKey(context, "npub1alice", privKeyPref, "alice-priv") }
        coVerify { DataStoreAccess.saveEncryptedKey(context, "npub1alice", seedWordsPref, "twelve seed words") }
        coVerify { DataStoreAccess.saveEncryptedKey(context, "npub1bob", privKeyPref, "bob-priv") }
        coVerify { DataStoreAccess.savePin(context, "4321") }

        assertEquals("npub1alice", SavedAccounts.current(context))
        assertEquals(listOf("npub1alice", "npub1bob"), SavedAccounts.list(context))
        assertEquals(true, appPrefs.values["use_proxy"])
        assertEquals(9150, appPrefs.values["proxy_port"])
        assertEquals(true, appPrefs.values["privacy_mode"])
        assertEquals(12345L, appPrefs.values["last_biometrics_time"])
        assertEquals(1.5f, appPrefs.values["float_pref"])
        assertFalse(appPrefs.values.containsKey("bad_set"))
        assertFalse(settingsFile.exists())
        assertFalse(aliceFile.exists())
        assertFalse(bobFile.exists())
    }

    @Test
    fun `run handles empty candidates partial failure already stored secrets and exceptions`() = runBlocking {
        val settingsFile = File(sharedPrefsDir, "secret_keeper.xml").apply { writeText("<map/>") }
        legacyPrefsMap["secret_keeper"] = FakePreferences()
        LegacyStorageMigration.run(context)
        assertFalse(settingsFile.exists())

        val settingsFile2 = File(sharedPrefsDir, "secret_keeper.xml").apply { writeText("<map/>") }
        val failFile = File(sharedPrefsDir, "secret_keeper_npub1fail.xml").apply { writeText("<map/>") }
        val blankFile = File(sharedPrefsDir, "secret_keeper_npub1blank.xml").apply { writeText("<map/>") }
        val okFile = File(sharedPrefsDir, "secret_keeper_npub1ok.xml").apply { writeText("<map/>") }

        legacyPrefsMap["secret_keeper"] = FakePreferences(mapOf("pin" to "1111"))
        legacyPrefsMap["secret_keeper_npub1blank"] = FakePreferences(mapOf("nostr_privkey" to "   "))
        legacyPrefsMap["secret_keeper_npub1ok"] = FakePreferences(mapOf("nostr_privkey" to "ok-priv"))
        @Suppress("DEPRECATION")
        every {
            EncryptedSharedPreferences.create(any<Context>(), eq("secret_keeper_npub1fail"), any<MasterKey>(), any(), any())
        } throws IOException("corrupt legacy file")
        coEvery { DataStoreAccess.getEncryptedRaw(context, "npub1ok", DataStoreAccess.NOSTR_PRIVKEY) } returns "already-there"
        coEvery { DataStoreAccess.getPinRaw(context) } returns "existing-pin"
        coEvery { AccountStorage.load(context, "npub1ok") } throws RuntimeException("cannot open")

        LegacyStorageMigration.run(context)

        assertTrue(settingsFile2.exists())
        assertTrue(failFile.exists())
        assertTrue(blankFile.exists())
        assertTrue(okFile.exists())
        coVerify(exactly = 0) { DataStoreAccess.savePin(any(), any()) }
    }

    @Test
    fun `run catches top-level keystore error without throwing`() = runBlocking {
        @Suppress("DEPRECATION")
        every {
            EncryptedSharedPreferences.create(any<Context>(), any<String>(), any<MasterKey>(), any(), any())
        } throws RuntimeException("keystore unavailable")

        LegacyStorageMigration.run(context)
    }
}
