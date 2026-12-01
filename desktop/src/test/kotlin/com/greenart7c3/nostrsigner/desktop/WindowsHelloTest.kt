package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.AppDirs
import com.greenart7c3.nostrsigner.desktop.core.AutoStart
import com.greenart7c3.nostrsigner.desktop.core.DesktopKeyStore
import com.greenart7c3.nostrsigner.desktop.core.DesktopMasterKey
import com.greenart7c3.nostrsigner.desktop.core.HelloKeyOpResult
import com.greenart7c3.nostrsigner.desktop.core.HelloKeyPresence
import com.greenart7c3.nostrsigner.desktop.core.NativeWindowsHelloClient
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.WinRt
import com.greenart7c3.nostrsigner.desktop.core.WinRtCompletedHandler
import com.greenart7c3.nostrsigner.desktop.core.WindowsHello
import com.greenart7c3.nostrsigner.desktop.core.WindowsHelloAvailability
import com.greenart7c3.nostrsigner.desktop.core.WindowsHelloClient
import com.greenart7c3.nostrsigner.desktop.core.WindowsHelloKeyWrap
import com.greenart7c3.nostrsigner.desktop.core.WindowsHelloResult
import java.io.File
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import javax.crypto.Cipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeWindowsHelloClient(
    var supported: Boolean = true,
    var availability: WindowsHelloAvailability = WindowsHelloAvailability.AVAILABLE,
    var nextResult: WindowsHelloResult = WindowsHelloResult.VERIFIED,
    var nextKeyResult: HelloKeyOpResult<Unit>? = null,
    var failNextDelete: Boolean = false,
) : WindowsHelloClient {
    data class KeyPairEntry(val pub: PublicKey, val priv: PrivateKey)

    val keys = linkedMapOf<String, KeyPairEntry>()
    var promptCount = 0
    var returnWrongUnwrappedKek = false
    var forcedPresence: HelloKeyPresence? = null

    override fun isSupportedPlatform(): Boolean = supported

    override fun checkAvailability(): WindowsHelloAvailability = if (supported) availability else WindowsHelloAvailability.UNAVAILABLE

    override fun verify(reason: String): WindowsHelloResult {
        if (!supported) return WindowsHelloResult.UNAVAILABLE
        promptCount++
        return nextResult
    }

    override fun createAndWrapKey(keyId: String, secret: ByteArray, reason: String): HelloKeyOpResult<ByteArray> {
        if (!supported) return HelloKeyOpResult.Unavailable
        promptCount++
        nextKeyResult?.let { forced ->
            return when (forced) {
                HelloKeyOpResult.Canceled -> HelloKeyOpResult.Canceled
                HelloKeyOpResult.Unavailable -> HelloKeyOpResult.Unavailable
                HelloKeyOpResult.KeyMissing -> HelloKeyOpResult.KeyMissing
                HelloKeyOpResult.Failed -> HelloKeyOpResult.Failed
                is HelloKeyOpResult.Success -> error("unexpected forced success")
            }
        }
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        keys[keyId] = KeyPairEntry(kp.public, kp.private)
        return encryptWithKey(kp.public, secret)
    }

    override fun wrapWithExistingKey(keyId: String, secret: ByteArray): HelloKeyOpResult<ByteArray> {
        if (!supported) return HelloKeyOpResult.Unavailable
        val entry = keys[keyId] ?: return HelloKeyOpResult.KeyMissing
        return encryptWithKey(entry.pub, secret)
    }

    override fun unwrapKey(keyId: String, wrapped: ByteArray, reason: String): HelloKeyOpResult<ByteArray> {
        if (!supported) return HelloKeyOpResult.Unavailable
        val entry = keys[keyId] ?: return HelloKeyOpResult.KeyMissing
        promptCount++
        nextKeyResult?.let { forced ->
            return when (forced) {
                HelloKeyOpResult.Canceled -> HelloKeyOpResult.Canceled
                HelloKeyOpResult.Unavailable -> HelloKeyOpResult.Unavailable
                HelloKeyOpResult.KeyMissing -> HelloKeyOpResult.KeyMissing
                HelloKeyOpResult.Failed -> HelloKeyOpResult.Failed
                is HelloKeyOpResult.Success -> error("unexpected forced success")
            }
        }
        if (returnWrongUnwrappedKek) return HelloKeyOpResult.Success(ByteArray(32) { 0x5A })
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.DECRYPT_MODE, entry.priv)
        return HelloKeyOpResult.Success(cipher.doFinal(wrapped))
    }

    override fun checkKeyPresence(keyId: String): HelloKeyPresence {
        if (!supported) return HelloKeyPresence.UNKNOWN
        forcedPresence?.let { return it }
        return if (keyId in keys) HelloKeyPresence.PRESENT else HelloKeyPresence.MISSING
    }

    override fun deleteKey(keyId: String): Boolean {
        if (failNextDelete) {
            failNextDelete = false
            return false
        }
        keys.remove(keyId)
        return true
    }

    private fun encryptWithKey(pub: PublicKey, secret: ByteArray): HelloKeyOpResult<ByteArray> {
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, pub)
        return HelloKeyOpResult.Success(cipher.doFinal(secret))
    }
}

class WindowsHelloTest {
    @Test
    fun winrtParameterizedIidsMatchSpec() {
        assertEquals(
            NativeWindowsHelloClient.IID_OP_RESULT,
            NativeWindowsHelloClient.parameterizedIid(
                "pinterface({9fc2b0bb-e446-44e2-aa61-9cab8f636af2};enum(Windows.Security.Credentials.UI.UserConsentVerificationResult;i4))",
            ),
        )
        assertEquals(
            NativeWindowsHelloClient.IID_HANDLER_RESULT,
            NativeWindowsHelloClient.parameterizedIid(
                "pinterface({fcdcf02c-e5d8-4478-915a-4d90b74b83a5};enum(Windows.Security.Credentials.UI.UserConsentVerificationResult;i4))",
            ),
        )
        assertEquals(
            NativeWindowsHelloClient.IID_OP_AVAILABILITY,
            NativeWindowsHelloClient.parameterizedIid(
                "pinterface({9fc2b0bb-e446-44e2-aa61-9cab8f636af2};enum(Windows.Security.Credentials.UI.UserConsentVerifierAvailability;i4))",
            ),
        )
        assertEquals(
            NativeWindowsHelloClient.IID_HANDLER_AVAILABILITY,
            NativeWindowsHelloClient.parameterizedIid(
                "pinterface({fcdcf02c-e5d8-4478-915a-4d90b74b83a5};enum(Windows.Security.Credentials.UI.UserConsentVerifierAvailability;i4))",
            ),
        )
    }

    @Test
    fun availabilityCodesMapCorrectly() {
        assertEquals(WindowsHelloAvailability.AVAILABLE, NativeWindowsHelloClient.mapAvailability(0))
        assertEquals(WindowsHelloAvailability.UNAVAILABLE, NativeWindowsHelloClient.mapAvailability(1))
        assertEquals(WindowsHelloAvailability.NOT_CONFIGURED, NativeWindowsHelloClient.mapAvailability(2))
        assertEquals(WindowsHelloAvailability.UNAVAILABLE, NativeWindowsHelloClient.mapAvailability(3))
        assertEquals(WindowsHelloAvailability.UNAVAILABLE, NativeWindowsHelloClient.mapAvailability(4))
        assertEquals(WindowsHelloAvailability.UNAVAILABLE, NativeWindowsHelloClient.mapAvailability(-1))
        assertEquals(WindowsHelloAvailability.UNAVAILABLE, NativeWindowsHelloClient.mapAvailability(99))
    }

    @Test
    fun verificationResultCodesMapCorrectly() {
        assertEquals(WindowsHelloResult.VERIFIED, NativeWindowsHelloClient.mapVerificationResult(0))
        assertEquals(WindowsHelloResult.UNAVAILABLE, NativeWindowsHelloClient.mapVerificationResult(1))
        assertEquals(WindowsHelloResult.UNAVAILABLE, NativeWindowsHelloClient.mapVerificationResult(2))
        assertEquals(WindowsHelloResult.UNAVAILABLE, NativeWindowsHelloClient.mapVerificationResult(3))
        assertEquals(WindowsHelloResult.FAILED, NativeWindowsHelloClient.mapVerificationResult(4))
        assertEquals(WindowsHelloResult.FAILED, NativeWindowsHelloClient.mapVerificationResult(5))
        assertEquals(WindowsHelloResult.CANCELED, NativeWindowsHelloClient.mapVerificationResult(6))
        assertEquals(WindowsHelloResult.FAILED, NativeWindowsHelloClient.mapVerificationResult(-1))
        assertEquals(WindowsHelloResult.FAILED, NativeWindowsHelloClient.mapVerificationResult(99))
    }

    @Test
    fun nonWindowsPlatformIsGuarded() {
        if (!AutoStart.isWindows) {
            assertFalse(NativeWindowsHelloClient.isSupportedPlatform())
            assertEquals(WindowsHelloAvailability.UNAVAILABLE, NativeWindowsHelloClient.checkAvailability())
            assertEquals(WindowsHelloResult.UNAVAILABLE, NativeWindowsHelloClient.verify("test"))
            assertEquals(HelloKeyOpResult.Unavailable, NativeWindowsHelloClient.createAndWrapKey("k", ByteArray(32), "test"))
            assertEquals(HelloKeyOpResult.Unavailable, NativeWindowsHelloClient.unwrapKey("k", ByteArray(32), "test"))
            assertEquals(HelloKeyPresence.UNKNOWN, NativeWindowsHelloClient.checkKeyPresence("k"))
            assertFalse(NativeWindowsHelloClient.deleteKey("k"))
        }
    }

    @Test
    fun unsupportedPlatformGuardBlocksFacadeOperations() {
        val previous = WindowsHello.client
        val fake = FakeWindowsHelloClient(supported = false)
        WindowsHello.client = fake
        try {
            assertFalse(WindowsHello.isSupportedPlatform())
            assertFalse(WindowsHello.isAvailable())
            assertEquals(WindowsHelloAvailability.UNAVAILABLE, WindowsHello.checkAvailability())
            assertEquals(WindowsHelloResult.UNAVAILABLE, WindowsHello.verify("Unlock"))
            assertEquals(HelloKeyPresence.UNKNOWN, WindowsHello.checkKeyPresence("missing"))
            assertEquals(0, fake.promptCount)
        } finally {
            WindowsHello.client = previous
        }
    }

    @Test
    fun winRtCompletedHandlerStaysPinnedUntilAllRefsRelease() {
        val handler = WinRtCompletedHandler(NativeWindowsHelloClient.IID_HANDLER_RESULT)
        assertTrue(handler in WinRt.liveHandlers)
        assertFalse(handler.isDisposed)

        handler.addRef()
        handler.releaseSelfAndWait(0L)
        assertTrue("handler must stay pinned while COM holds a ref", handler in WinRt.liveHandlers)
        assertFalse(handler.isDisposed)

        assertEquals(0, handler.releaseRef())
        assertFalse(handler in WinRt.liveHandlers)
        assertTrue(handler.isDisposed)
    }

    @Test
    fun facadeDelegatesToClient() {
        val previous = WindowsHello.client
        val fake = FakeWindowsHelloClient()
        WindowsHello.client = fake
        try {
            assertTrue(WindowsHello.isSupportedPlatform())
            assertTrue(WindowsHello.isAvailable())
            assertEquals(WindowsHelloResult.VERIFIED, WindowsHello.verify("Unlock"))
            fake.availability = WindowsHelloAvailability.NOT_CONFIGURED
            assertFalse(WindowsHello.isAvailable())
            fake.nextResult = WindowsHelloResult.CANCELED
            assertEquals(WindowsHelloResult.CANCELED, WindowsHello.verify("Unlock"))
        } finally {
            WindowsHello.client = previous
        }
    }
}

internal suspend fun verifyPreSetupHelloUnlockIsRefused() {
    val previousClient = WindowsHello.client
    WindowsHello.client = FakeWindowsHelloClient()
    try {
        assertFalse(PassphraseLock.isEnabled())
        assertEquals(PassphraseLock.UnlockHelloResult.Failed, PassphraseLock.unlockWithWindowsHello("Unlock"))
        assertEquals(PassphraseLock.Status.DISABLED, PassphraseLock.state.value)
    } finally {
        WindowsHello.client = previousClient
    }
}

internal suspend fun verifyWindowsHelloLifecycle(
    cipher1: String,
    expectedSecret: String,
    pass: String,
    fastKdf: PassphraseLock.KdfParams,
) {
    val previousClient = WindowsHello.client
    val previousWriter = WindowsHelloKeyWrap.writeBlobBytes
    val fakeClient = FakeWindowsHelloClient()
    WindowsHello.client = fakeClient
    try {
        val helloBlob = File(AppDirs.dataDir, "master.key.hello")
        verifyEnableRequiresPassphraseAndRespectsFailures(fakeClient, helloBlob, pass)
        verifyAtomicReenableRollback(fakeClient, helloBlob, pass)
        verifyUnlockPathsQuarantineAndAadBinding(fakeClient, helloBlob, cipher1, expectedSecret, pass)
        verifyKdfUpgradeRequiresOnePassphraseAndRebinds(fakeClient, helloBlob, pass, fastKdf)
        verifyPassphraseChangeAndDisableCleanUp(fakeClient, helloBlob, pass, fastKdf)
    } finally {
        WindowsHelloKeyWrap.writeBlobBytes = previousWriter
        WindowsHelloKeyWrap.clear()
        PassphraseLock.windowsHelloEnabled.value = false
        WindowsHello.client = previousClient
    }
}

private suspend fun verifyEnableRequiresPassphraseAndRespectsFailures(
    fakeClient: FakeWindowsHelloClient,
    helloBlob: File,
    pass: String,
) {
    fakeClient.promptCount = 0
    assertEquals(
        PassphraseLock.EnableHelloResult.WrongPassphrase,
        PassphraseLock.enableWindowsHello("wrong passphrase".toCharArray(), "Enable"),
    )
    assertEquals("wrong passphrase must fail before prompting Hello", 0, fakeClient.promptCount)
    assertFalse(helloBlob.exists())
    assertTrue(fakeClient.keys.isEmpty())

    fakeClient.nextKeyResult = HelloKeyOpResult.Canceled
    assertEquals(
        PassphraseLock.EnableHelloResult.Canceled,
        PassphraseLock.enableWindowsHello(pass.toCharArray(), "Enable"),
    )
    assertFalse(helloBlob.exists())
    assertTrue(fakeClient.keys.isEmpty())

    fakeClient.nextKeyResult = HelloKeyOpResult.Failed
    assertEquals(
        PassphraseLock.EnableHelloResult.Failed,
        PassphraseLock.enableWindowsHello(pass.toCharArray(), "Enable"),
    )
    assertFalse(helloBlob.exists())

    fakeClient.nextKeyResult = HelloKeyOpResult.Unavailable
    assertEquals(
        PassphraseLock.EnableHelloResult.Unavailable,
        PassphraseLock.enableWindowsHello(pass.toCharArray(), "Enable"),
    )
    assertFalse(helloBlob.exists())
    fakeClient.nextKeyResult = null

    WindowsHelloKeyWrap.writeBlobBytes = { _, _ -> throw IOException("disk full") }
    assertEquals(
        PassphraseLock.EnableHelloResult.StoreFailed,
        PassphraseLock.enableWindowsHello(pass.toCharArray(), "Enable"),
    )
    WindowsHelloKeyWrap.writeBlobBytes = AppDirs::writeAtomically
    assertFalse(helloBlob.exists())
    assertTrue("failed initial write must clean up its NGC key", fakeClient.keys.isEmpty())
    assertFalse(PassphraseLock.windowsHelloEnabled.value)

    assertEquals(
        PassphraseLock.EnableHelloResult.Enabled,
        PassphraseLock.enableWindowsHello(pass.toCharArray(), "Enable"),
    )
    assertTrue(helloBlob.exists())
    val blobText = helloBlob.readText()
    assertTrue(blobText.contains("\"version\":1"))
    assertTrue(blobText.contains("\"keyId\""))
    assertTrue(blobText.contains("\"wrappedKey\""))
    assertEquals(1, fakeClient.keys.size)
    assertTrue(PassphraseLock.windowsHelloEnabled.value)
}

private suspend fun verifyAtomicReenableRollback(
    fakeClient: FakeWindowsHelloClient,
    helloBlob: File,
    pass: String,
) {
    val firstKeyId = fakeClient.keys.keys.single()
    val firstBlobContent = helloBlob.readText()

    WindowsHelloKeyWrap.writeBlobBytes = { _, _ -> throw IOException("atomic rename failed") }
    assertEquals(
        PassphraseLock.EnableHelloResult.StoreFailed,
        PassphraseLock.enableWindowsHello(pass.toCharArray(), "Re-enable"),
    )
    WindowsHelloKeyWrap.writeBlobBytes = AppDirs::writeAtomically
    assertEquals("failed re-enable must preserve old blob", firstBlobContent, helloBlob.readText())
    assertEquals("failed re-enable must preserve only old NGC key", setOf(firstKeyId), fakeClient.keys.keys)

    assertEquals(
        PassphraseLock.EnableHelloResult.Enabled,
        PassphraseLock.enableWindowsHello(pass.toCharArray(), "Re-enable"),
    )
    val rotatedKeyId = fakeClient.keys.keys.single()
    assertFalse("successful re-enable must delete the old key", rotatedKeyId == firstKeyId)
}

private suspend fun verifyUnlockPathsQuarantineAndAadBinding(
    fakeClient: FakeWindowsHelloClient,
    helloBlob: File,
    cipher1: String,
    expectedSecret: String,
    pass: String,
) {
    PassphraseLock.lock()
    assertFalse(DesktopMasterKey.isMasterKeyAvailable())

    fakeClient.nextKeyResult = HelloKeyOpResult.Canceled
    assertEquals(PassphraseLock.UnlockHelloResult.Canceled, PassphraseLock.unlockWithWindowsHello("Unlock"))
    assertEquals(PassphraseLock.Status.LOCKED, PassphraseLock.state.value)

    fakeClient.nextKeyResult = HelloKeyOpResult.Failed
    assertEquals(PassphraseLock.UnlockHelloResult.Failed, PassphraseLock.unlockWithWindowsHello("Unlock"))
    assertEquals(PassphraseLock.Status.LOCKED, PassphraseLock.state.value)
    fakeClient.nextKeyResult = null

    fakeClient.forcedPresence = HelloKeyPresence.UNKNOWN
    fakeClient.promptCount = 0
    assertEquals(PassphraseLock.UnlockHelloResult.Unavailable, PassphraseLock.unlockWithWindowsHello("Unlock"))
    assertEquals("unknown provider error must fail before prompting", 0, fakeClient.promptCount)
    assertTrue("transient provider error must keep Windows Hello enabled", PassphraseLock.windowsHelloEnabled.value)
    fakeClient.forcedPresence = null

    val savedKeys = fakeClient.keys.toMap()
    fakeClient.keys.clear()
    fakeClient.promptCount = 0
    assertEquals(PassphraseLock.UnlockHelloResult.KeyMissing, PassphraseLock.unlockWithWindowsHello("Unlock"))
    assertEquals("missing NGC key must fail before prompting", 0, fakeClient.promptCount)
    assertFalse(PassphraseLock.windowsHelloEnabled.value)
    fakeClient.keys.putAll(savedKeys)

    val validBlob = helloBlob.readText()
    helloBlob.writeText("""{"version":2,"keyId":"x","wrappedKey":"AAAA","iv":"AAAA","cipherText":"AAAA"}""")
    fakeClient.promptCount = 0
    assertEquals(PassphraseLock.UnlockHelloResult.BlobCorrupt, PassphraseLock.unlockWithWindowsHello("Unlock"))
    assertEquals("corrupt blob must fail before prompting", 0, fakeClient.promptCount)
    assertFalse("corrupt blob must be quarantined", helloBlob.exists())
    assertFalse(PassphraseLock.windowsHelloEnabled.value)

    helloBlob.writeText(validBlob)
    fakeClient.returnWrongUnwrappedKek = true
    assertEquals(PassphraseLock.UnlockHelloResult.BlobCorrupt, PassphraseLock.unlockWithWindowsHello("Unlock"))
    fakeClient.returnWrongUnwrappedKek = false
    assertFalse("GCM failure must quarantine blob", helloBlob.exists())
    assertTrue("GCM failure must delete its NGC key", fakeClient.keys.isEmpty())

    assertTrue(PassphraseLock.unlock(pass.toCharArray()))
    assertEquals(PassphraseLock.EnableHelloResult.Enabled, PassphraseLock.enableWindowsHello(pass.toCharArray(), "Re-enable"))
    PassphraseLock.lock()
    val masterFile = File(AppDirs.dataDir, "master.key.enc")
    val originalMaster = masterFile.readText()
    masterFile.writeText(originalMaster + " ")
    assertEquals(PassphraseLock.UnlockHelloResult.BlobCorrupt, PassphraseLock.unlockWithWindowsHello("Unlock"))
    assertEquals(PassphraseLock.Status.LOCKED, PassphraseLock.state.value)
    assertFalse("mismatched AAD must quarantine blob", helloBlob.exists())
    masterFile.writeText(originalMaster)

    assertTrue(PassphraseLock.unlock(pass.toCharArray()))
    assertEquals(PassphraseLock.EnableHelloResult.Enabled, PassphraseLock.enableWindowsHello(pass.toCharArray(), "Re-enable"))
    PassphraseLock.lock()
    assertEquals(PassphraseLock.UnlockHelloResult.Unlocked, PassphraseLock.unlockWithWindowsHello("Unlock"))
    assertEquals(PassphraseLock.Status.UNLOCKED, PassphraseLock.state.value)
    assertEquals(expectedSecret, DesktopKeyStore.decrypt(cipher1, "test/secret"))
    val sourceDesc = DesktopMasterKey.passwordSourceDescription.orEmpty()
    assertTrue("source description should disclose underlying passphrase protection", sourceDesc.contains("Argon2id"))
    assertTrue("source description should mention Windows Hello", sourceDesc.contains("Windows Hello"))
}

private suspend fun verifyKdfUpgradeRequiresOnePassphraseAndRebinds(
    fakeClient: FakeWindowsHelloClient,
    helloBlob: File,
    pass: String,
    fastKdf: PassphraseLock.KdfParams,
) {
    val previousBlob = helloBlob.readText()
    try {
        PassphraseLock.targetKdfParams = PassphraseLock.KdfParams(memoryKb = fastKdf.memoryKb * 2, iterations = fastKdf.iterations + 1, parallelism = 1)
        PassphraseLock.lock()
        fakeClient.promptCount = 0
        assertEquals(
            PassphraseLock.UnlockHelloResult.PassphraseUpgradeRequired,
            PassphraseLock.unlockWithWindowsHello("Unlock"),
        )
        assertEquals("upgrade-required check happens before prompting", 0, fakeClient.promptCount)
        assertTrue(PassphraseLock.unlock(pass.toCharArray()))
        assertEquals("upgrade rebind uses public key with no prompt", 0, fakeClient.promptCount)
        assertFalse("rebound blob should have updated iv/cipherText", previousBlob == helloBlob.readText())
        PassphraseLock.lock()
        assertEquals(PassphraseLock.UnlockHelloResult.Unlocked, PassphraseLock.unlockWithWindowsHello("Unlock"))
    } finally {
        PassphraseLock.targetKdfParams = fastKdf
    }
}

private suspend fun verifyPassphraseChangeAndDisableCleanUp(
    fakeClient: FakeWindowsHelloClient,
    helloBlob: File,
    pass: String,
    fastKdf: PassphraseLock.KdfParams,
) {
    val rotatedPass = "rotated passphrase 99"
    assertTrue(PassphraseLock.changePassphrase(pass.toCharArray(), rotatedPass.toCharArray(), fastKdf))
    assertFalse("changing passphrase must delete master.key.hello", helloBlob.exists())
    assertTrue("changing passphrase must delete the NGC key", fakeClient.keys.isEmpty())
    assertFalse(PassphraseLock.windowsHelloEnabled.value)

    PassphraseLock.lock()
    fakeClient.promptCount = 0
    assertEquals(PassphraseLock.UnlockHelloResult.KeyMissing, PassphraseLock.unlockWithWindowsHello("Unlock"))
    assertEquals(0, fakeClient.promptCount)

    assertTrue(PassphraseLock.unlock(rotatedPass.toCharArray()))
    assertTrue(PassphraseLock.changePassphrase(rotatedPass.toCharArray(), pass.toCharArray(), fastKdf))

    assertEquals(PassphraseLock.EnableHelloResult.Enabled, PassphraseLock.enableWindowsHello(pass.toCharArray(), "Re-enable"))
    fakeClient.failNextDelete = true
    assertTrue("disableWindowsHello removes local blob even if NGC delete fails", PassphraseLock.disableWindowsHello())
    assertFalse(helloBlob.exists())
    assertFalse(PassphraseLock.windowsHelloEnabled.value)
    fakeClient.keys.clear()

    assertEquals(PassphraseLock.EnableHelloResult.Enabled, PassphraseLock.enableWindowsHello(pass.toCharArray(), "Re-enable"))
    assertTrue(PassphraseLock.disableWindowsHello())
    assertFalse(helloBlob.exists())
    assertTrue(fakeClient.keys.isEmpty())
    assertFalse(PassphraseLock.windowsHelloEnabled.value)
}
