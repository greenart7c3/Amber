package com.greenart7c3.nostrsigner.service

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.response_delivery_failed
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.CompressionType
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.ReturnType
import com.greenart7c3.nostrsigner.ui.components.resolveSingleIntentAppName
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class IntentUtilsWebCallbackTest {
    private val context = mockk<Context>(relaxed = true)
    private lateinit var account: Account

    @Before
    fun setUp() {
        mockkObject(AmberLog)
        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.d(any(), any(), any()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit

        val repo = mockk<AccountRepository>(relaxed = true)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        IntentUtils.install(repo, scope, EphemeralPayloadStore(scope)) { null }
        IntentUtils.clear()
        IntentUtils.clearInvalidIntents()

        val hex = "ab".repeat(32)
        account = mockk(relaxed = true) {
            every { isProxy } returns false
            every { npub } returns hex.hexToByteArray().toNpub()
            every { hexKey } returns hex
        }
    }

    @After
    fun tearDown() {
        IntentUtils.clearInvalidIntents()
        IntentUtils.clear()
        unmockkAll()
    }

    private fun webIntent(dataString: String, id: String): Intent {
        val dataUri = mockk<Uri>(relaxed = true) { every { this@mockk.toString() } returns dataString }
        val bundle = mockk<Bundle>(relaxed = true) {
            every { getString(any()) } returns null
            every { getString("id") } returns id
        }
        return mockk(relaxed = true) {
            every { data } returns dataUri
            every { this@mockk.dataString } returns dataString
            every { extras } returns bundle
            every { getStringExtra(any()) } returns null
        }
    }

    @Test
    fun `web deeplink with dangerous callbackUrl emits invalid intent and returns null`() = runBlocking {
        val dangerous = listOf(
            "javascript%3Aalert(1)",
            "intent%3A%2F%2Fevil%23Intent%3Bscheme%3Dhttps%3Bend",
            "file%3A%2F%2F%2Fetc%2Fhosts",
            "https%3A%2F%2Ftrusted.com%40evil.invalid%2Fcb",
        )
        dangerous.forEachIndexed { index, encodedCallback ->
            IntentUtils.clearInvalidIntents()
            val intent = webIntent(
                "nostrsigner:?type=get_public_key&appName=Amethyst&callbackUrl=$encodedCallback",
                id = "bad-$index",
            )
            val parsed = IntentUtils.getIntentData(context, intent, packageName = null, route = null, currentLoggedInAccount = account)
            assertNull("Expected $encodedCallback to be rejected", parsed)
            val invalid = IntentUtils.invalidIntents.replayCache.single()
            assertTrue("Expected callback rejection message, got: ${invalid.message}", invalid.message.contains("Callback URL"))
        }
    }

    @Test
    fun `web deeplink ignores spoofed appName uses verified callback host and captures https referrerOrigin`() = runBlocking {
        val httpsReferrer = mockk<Uri>(relaxed = true) {
            every { scheme } returns "https"
            every { host } returns "origin.invalid"
            every { this@mockk.toString() } returns "https://origin.invalid/app?tab=1"
        }
        val intent = webIntent(
            "nostrsigner:?type=get_public_key&appName=Amethyst&callbackUrl=https%3A%2F%2Fevil.invalid%2Fcb%3Fsig%3D",
            id = "web-1",
        )

        val parsed = IntentUtils.getIntentData(
            context = context,
            intent = intent,
            packageName = null,
            route = null,
            currentLoggedInAccount = account,
            referrer = httpsReferrer,
        )

        assertNotNull(parsed)
        assertTrue(IntentUtils.invalidIntents.replayCache.isEmpty())
        assertEquals("evil.invalid", parsed?.name)
        assertEquals("https://evil.invalid/cb?sig=", parsed?.callBackUrl)
        assertEquals("https://origin.invalid", parsed?.referrerOrigin)
    }

    @Test
    fun `web deeplink without callbackUrl drops spoofed appName and ignores android-app referrer`() = runBlocking {
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } returns mockk(relaxed = true)
        mockkConstructor(Intent::class)
        every { anyConstructed<Intent>().addCategory(any()) } answers { self as Intent }
        every { anyConstructed<Intent>().setPackage(any()) } answers { self as Intent }
        val browserReferrer = mockk<Uri>(relaxed = true) {
            every { scheme } returns "android-app"
            every { host } returns "com.android.chrome"
            every { this@mockk.toString() } returns "android-app://com.android.chrome"
        }
        val intent = webIntent(
            "nostrsigner:?type=get_public_key&appName=Amethyst",
            id = "web-2",
        )

        val parsed = IntentUtils.getIntentData(
            context = context,
            intent = intent,
            packageName = null,
            route = null,
            currentLoggedInAccount = account,
            referrer = browserReferrer,
        )

        assertNotNull(parsed)
        assertTrue(IntentUtils.invalidIntents.replayCache.isEmpty())
        assertEquals("", parsed?.name)
        assertNull(parsed?.callBackUrl)
        assertNull(parsed?.referrerOrigin)
    }

    @Test
    fun `resolveSingleIntentAppName prefers OS-verified native names and verified web host`() {
        assertEquals("Saved App", resolveSingleIntentAppName("com.example.app", "OS App", "Saved App", null, "Web request"))
        assertEquals("OS App", resolveSingleIntentAppName("com.example.app", "OS App", "", null, "Web request"))
        assertEquals("com.example.app", resolveSingleIntentAppName("com.example.app", "", null, null, "Web request"))
        assertEquals("evil.invalid", resolveSingleIntentAppName(null, "Ignored", "Ignored", "https://evil.invalid/cb?sig=", "Web request"))
        assertEquals("Web request", resolveSingleIntentAppName(null, "Ignored", "Ignored", null, "Web request"))
    }

    @Test
    fun `deliverIntentResult adds CATEGORY_BROWSABLE on valid callback URL and refuses invalid schemes`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = EphemeralPayloadStore(scope)
        val deliveryContext = mockk<Context>(relaxed = true)
        val activity = mockk<Activity>(relaxed = true)
        mockkStatic("com.greenart7c3.nostrsigner.service.IntentPayloadDeliveryKt")
        every { showResponseErrorDialog(any(), any()) } returns Unit
        mockkStatic(Uri::class)
        every { Uri.encode(any()) } answers { firstArg<String>() }
        every { Uri.parse(any()) } returns mockk(relaxed = true)
        mockkConstructor(Intent::class)
        val addedCategories = mutableListOf<String>()
        every { anyConstructed<Intent>().addCategory(any()) } answers {
            addedCategories += firstArg<String>()
            self as Intent
        }
        every { anyConstructed<Intent>().setData(any()) } answers { self as Intent }

        val baseIntentData = IntentData(
            data = "data",
            name = "",
            type = SignerType.SIGN_EVENT,
            pubKey = "",
            id = "cb-1",
            callBackUrl = null,
            compression = CompressionType.NONE,
            returnType = ReturnType.SIGNATURE,
            permissions = null,
            currentAccount = "",
            route = null,
            event = null,
            encryptedData = null,
        )

        try {
            val invalid = deliverIntentResult(
                context = deliveryContext,
                activity = activity,
                payloadStore = store,
                reply = IntentReply(baseIntentData.copy(callBackUrl = "javascript:alert(1)"), null, "signed", "sig"),
                copyToClipboard = { _, _ -> },
            )
            assertFalse(invalid)
            verify(exactly = 0) { deliveryContext.startActivity(any()) }
            verify(exactly = 1) { activity.setResult(Activity.RESULT_CANCELED) }
            verify(exactly = 1) { showResponseErrorDialog(Res.string.response_delivery_failed, any()) }

            val valid = deliverIntentResult(
                context = deliveryContext,
                activity = activity,
                payloadStore = store,
                reply = IntentReply(baseIntentData.copy(callBackUrl = "https://client.example.com/cb?sig="), null, "signed", "sig"),
                copyToClipboard = { _, _ -> },
            )
            assertTrue(valid)
            assertEquals(listOf(Intent.CATEGORY_BROWSABLE), addedCategories)
            verify(exactly = 1) { deliveryContext.startActivity(any()) }
        } finally {
            scope.cancel()
        }
    }
}
