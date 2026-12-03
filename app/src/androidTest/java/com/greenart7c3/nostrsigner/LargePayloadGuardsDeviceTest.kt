package com.greenart7c3.nostrsigner

import android.content.Intent
import android.database.CursorWindow
import android.database.MatrixCursor
import android.os.Parcel
import android.os.ParcelFileDescriptor
import androidx.core.net.toUri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.response_delivery_failed
import com.greenart7c3.nostrsigner.commonsui.response_too_large_for_clipboard
import com.greenart7c3.nostrsigner.commonsui.response_too_large_for_intent
import com.greenart7c3.nostrsigner.database.LogDao
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.database.LogEntity
import com.greenart7c3.nostrsigner.models.CompressionType
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.ReturnType
import com.greenart7c3.nostrsigner.service.EphemeralPayloadStore
import com.greenart7c3.nostrsigner.service.IntentDeliveryPlan
import com.greenart7c3.nostrsigner.service.IntentRateLimitInspector
import com.greenart7c3.nostrsigner.service.IntentRateLimiter
import com.greenart7c3.nostrsigner.service.planNativeResultExtras
import com.greenart7c3.nostrsigner.service.safeBooleanExtra
import com.greenart7c3.nostrsigner.service.safeBundleString
import com.greenart7c3.nostrsigner.service.safeStringExtra
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LargePayloadGuardsDeviceTest {
    private fun sampleIntentData(type: SignerType, acceptResultUri: Boolean) = IntentData(
        data = "data",
        name = "App",
        type = type,
        pubKey = "",
        id = "req-1",
        callBackUrl = null,
        compression = CompressionType.NONE,
        returnType = ReturnType.SIGNATURE,
        permissions = null,
        currentAccount = "",
        route = null,
        event = null,
        encryptedData = null,
        acceptResultUri = acceptResultUri,
    )

    @Test
    fun oversizedInlineIntentReplyIsRefusedBeforeCrossingBinderAndWithinBudgetFitsRealParcel() {
        val largeCipher = "c".repeat(260 * 1024)
        val tooLargePlan = planNativeResultExtras(
            intentData = sampleIntentData(SignerType.SIGN_EVENT, acceptResultUri = false),
            event = largeCipher,
            value = "a".repeat(128),
        )
        assertTrue(tooLargePlan is IntentDeliveryPlan.TooLarge)

        val moderateEvent = "e".repeat(180 * 1024)
        val readyPlan = planNativeResultExtras(
            intentData = sampleIntentData(SignerType.SIGN_EVENT, acceptResultUri = false),
            event = moderateEvent,
            value = "a".repeat(128),
        )
        assertTrue(readyPlan is IntentDeliveryPlan.Ready)

        val intent = Intent()
        (readyPlan as IntentDeliveryPlan.Ready).extras.forEach { (k, v) -> intent.putExtra(k, v) }
        val parcel = Parcel.obtain()
        try {
            intent.writeToParcel(parcel, 0)
            assertTrue("Expected real parcel < 508 KB oneway limit, got ${parcel.dataSize()}", parcel.dataSize() < 508 * 1024)
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun cursorWindowBudgetMatchesRealAndroidCursorWindow() {
        val fitsPayload = buildSignEventCursorPayload(
            result = "a".repeat(128),
            signedEventJson = "e".repeat(MAX_INLINE_CURSOR_BYTES - 1_024),
            isAnonymousZap = false,
            acceptResultUri = false,
            returnType = null,
            inlineThresholdBytes = EphemeralPayloadStore.INLINE_THRESHOLD_BYTES,
            spillResponse = null,
        )
        assertTrue(fitsPayload.fitsInCursorWindow())
        val cursor = MatrixCursor(fitsPayload.columns).apply { addRow(fitsPayload.values) }
        val window = CursorWindow("test-window")
        try {
            cursor.fillWindow(0, window)
            assertEquals(1, window.numRows)
        } finally {
            window.close()
            cursor.close()
        }

        val oversizedPayload = buildSingleValueCursorPayload(
            result = "x".repeat(1_100 * 1024),
            acceptResultUri = false,
            inlineThresholdBytes = EphemeralPayloadStore.INLINE_THRESHOLD_BYTES,
            spillResponse = null,
        )
        assertFalse(oversizedPayload.fitsInCursorWindow())
    }

    @Test
    fun chunkedPayloadStorePipesFourMegabytesCleanlyOnDevice() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = EphemeralPayloadStore(scope)
        val payload = ByteArray(4 * 1024 * 1024) { (it * 31 % 251).toByte() }
        try {
            val uploadToken = store.allocateUpload(10001, "com.example.device")
            val writePipe = store.openWritePipe(uploadToken, 10001, "com.example.device")
            ParcelFileDescriptor.AutoCloseOutputStream(writePipe).use { out ->
                out.write(payload)
            }
            val uploaded = store.consumeUpload(uploadToken, 10001, "com.example.device")
            assertArrayEquals(payload, uploaded)

            val responseToken = store.putResponse(10001, "com.example.device", uploaded.copyOf())
            val readPipe = store.openReadPipe(responseToken, 10001, "com.example.device")
            val roundTripped = ParcelFileDescriptor.AutoCloseInputStream(readPipe).use { it.readBytes() }
            assertArrayEquals(payload, roundTripped)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun logDaoCapsThreeMegabyteErrorMessageAndReadDaoSafelyReadsLegacyOversizedRows() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Amber>()
        val db = Room.inMemoryDatabaseBuilder(context, LogDatabase::class.java).build()
        try {
            val hugeMessage = "m".repeat(3 * 1024 * 1024)
            db.dao().insertOrCollapse(LogEntity(0, "pkg", "SIGN_EVENT", hugeMessage, System.currentTimeMillis()))
            db.dao().insertAll(listOf(LogEntity(0, "legacy-pkg", "SIGN_EVENT", hugeMessage, System.currentTimeMillis() + 1)))
            val rows = db.readDao().getLogs().first()
            assertEquals(2, rows.size)
            assertEquals(LogDao.MAX_LOG_MESSAGE_LENGTH, rows[0].message.length)
            assertEquals(LogDao.MAX_LOG_MESSAGE_LENGTH, rows[1].message.length)
        } finally {
            db.close()
        }
    }

    @Test
    fun largeUriRateLimitInspectionAndErrorStringsWorkOnDevice() {
        val hugePayload = "a".repeat(500 * 1024)
        val intent = Intent(Intent.ACTION_VIEW, "nostrsigner:$hugePayload?type=sign_event".toUri()).apply {
            putExtra("route", "IncomingRequest")
            putExtra("accept_result_uri", true)
        }
        assertEquals("IncomingRequest", intent.safeStringExtra("route"))
        assertEquals("IncomingRequest", intent.safeBundleString("route"))
        assertTrue(intent.safeBooleanExtra("accept_result_uri", false))
        assertEquals(
            IntentRateLimiter.BucketKey("com.example.browser", SignerType.SIGN_EVENT.name, null),
            IntentRateLimitInspector.inspect(intent, "com.example.browser"),
        )
        assertTrue(getStringBlocking(Res.string.response_too_large_for_intent).isNotBlank())
        assertTrue(getStringBlocking(Res.string.response_too_large_for_clipboard).isNotBlank())
        assertTrue(getStringBlocking(Res.string.response_delivery_failed).isNotBlank())
    }

    @Test
    fun forwardedSignerIntentOverwritesSpoofedCallerAndPreservesBrowsableAndForwardFlag() {
        val context = ApplicationProvider.getApplicationContext<Amber>()
        val incoming = Intent(Intent.ACTION_VIEW, "nostrsigner:payload".toUri()).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            putExtra("type", "sign_event")
            putExtra(EXTRA_FORWARDED_CALLING_PACKAGE, "com.spoofed.app")
            putExtra(EXTRA_FORWARDED_REFERRER, "android-app://com.spoofed.app")
            putExtra(EXTRA_MALFORMED_EXTRAS, true)
        }

        val withCaller = buildForwardedSignerIntent(
            context = context,
            incoming = incoming,
            callerPackage = "com.real.client",
            callerReferrer = "android-app://com.real.client".toUri(),
            expectResult = true,
        )
        assertEquals(SignerActivity::class.java.name, withCaller.component?.className)
        assertTrue(withCaller.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertTrue(withCaller.getBooleanExtra(EXTRA_FROM_TRAMPOLINE, false))
        assertEquals("com.real.client", withCaller.getStringExtra(EXTRA_FORWARDED_CALLING_PACKAGE))
        assertEquals("android-app://com.real.client", withCaller.getStringExtra(EXTRA_FORWARDED_REFERRER))
        assertFalse(withCaller.getBooleanExtra(EXTRA_MALFORMED_EXTRAS, false))
        assertEquals("sign_event", withCaller.getStringExtra("type"))
        assertTrue(withCaller.flags and Intent.FLAG_ACTIVITY_FORWARD_RESULT != 0)

        val withoutCaller = buildForwardedSignerIntent(
            context = context,
            incoming = incoming,
            callerPackage = null,
            callerReferrer = null,
            expectResult = false,
        )
        assertTrue(withoutCaller.getBooleanExtra(EXTRA_FROM_TRAMPOLINE, false))
        assertEquals(null, withoutCaller.getStringExtra(EXTRA_FORWARDED_CALLING_PACKAGE))
        assertEquals(null, withoutCaller.getStringExtra(EXTRA_FORWARDED_REFERRER))
        assertTrue(withoutCaller.flags and Intent.FLAG_ACTIVITY_FORWARD_RESULT == 0)
    }
}
