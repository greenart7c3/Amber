package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.models.ClearTextEncryptedDataKind
import com.greenart7c3.nostrsigner.models.CompressionType
import com.greenart7c3.nostrsigner.models.EncryptedDataKind
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.ReturnType
import com.vitorpamplona.quartz.nip01Core.core.Event
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentPermissionLookupTest {
    private val key = "com.example.app"

    private fun grant(
        id: Int,
        type: String,
        kind: Int? = null,
        relay: String = "",
        pkKey: String = key,
        acceptable: Boolean = true,
        acceptUntil: Long = if (acceptable) Long.MAX_VALUE else 0,
        rejectUntil: Long = if (acceptable) 0 else Long.MAX_VALUE,
    ) = ApplicationPermissionsEntity(
        id = id,
        pkKey = pkKey,
        type = type,
        kind = kind,
        acceptable = acceptable,
        rememberType = 4,
        acceptUntil = acceptUntil,
        rejectUntil = rejectUntil,
        relay = relay,
    )

    private fun app(vararg grants: ApplicationPermissionsEntity) = ApplicationWithPermissions(mockk(relaxed = true), grants.toMutableList())

    private fun request(
        type: SignerType,
        eventKind: Int? = null,
        nip44v3Kind: Int? = null,
        encryptedData: EncryptedDataKind? = null,
    ) = IntentData(
        data = "",
        name = "",
        type = type,
        pubKey = "",
        id = "1",
        callBackUrl = null,
        compression = CompressionType.NONE,
        returnType = ReturnType.SIGNATURE,
        permissions = null,
        currentAccount = "",
        route = null,
        event = eventKind?.let { kind -> mockk<Event> { every { this@mockk.kind } returns kind } },
        encryptedData = encryptedData,
        nip44v3Kind = nip44v3Kind,
    )

    @Test
    fun `no saved application or another app's grant answers nothing`() {
        assertNull(intentPermission(null, key, request(SignerType.SIGN_PSBT)))
        assertNull(intentPermission(app(grant(1, "SIGN_PSBT", pkKey = "other.app")), key, request(SignerType.SIGN_PSBT)))
        assertEquals(1, intentPermission(app(grant(1, "SIGN_PSBT")), key, request(SignerType.SIGN_PSBT))?.id)
    }

    @Test
    fun `a v3 grant for the request's kind wins over the all-kinds one`() {
        val application = app(grant(1, "NIP44_V3_ENCRYPT", kind = null), grant(2, "NIP44_V3_ENCRYPT", kind = 7))

        assertEquals(2, intentPermission(application, key, request(SignerType.NIP44_V3_ENCRYPT, nip44v3Kind = 7))?.id)
        assertEquals(1, intentPermission(application, key, request(SignerType.NIP44_V3_ENCRYPT, nip44v3Kind = 9))?.id)
    }

    @Test
    fun `a v2 grant never answers a v3 request`() {
        assertNull(intentPermission(app(grant(1, "NIP44_ENCRYPT")), key, request(SignerType.NIP44_V3_ENCRYPT, nip44v3Kind = 7)))
    }

    @Test
    fun `encryption falls back from the request type to a whole-NIP grant`() {
        assertEquals(1, intentPermission(app(grant(2, "NIP", kind = 44), grant(1, "NIP44_ENCRYPT")), key, request(SignerType.NIP44_ENCRYPT))?.id)
        assertEquals(2, intentPermission(app(grant(2, "NIP", kind = 44)), key, request(SignerType.NIP44_ENCRYPT))?.id)
        assertNull(intentPermission(app(grant(2, "NIP", kind = 4)), key, request(SignerType.NIP44_ENCRYPT)))
    }

    @Test
    fun `relay auth prefers the relay's own grant and only then an all-relays one`() {
        val application = app(grant(1, "SIGN_EVENT", 22242, relay = "*"), grant(2, "SIGN_EVENT", 22242, relay = "relay.one"))

        assertEquals(2, intentPermission(application, key, request(SignerType.SIGN_EVENT, eventKind = 22242), "relay.one")?.id)
        assertEquals(1, intentPermission(application, key, request(SignerType.SIGN_EVENT, eventKind = 22242), "relay.two")?.id)
        assertNull(intentPermission(app(grant(2, "SIGN_EVENT", 22242, relay = "relay.one")), key, request(SignerType.SIGN_EVENT, eventKind = 22242), "relay.two"))
    }

    @Test
    fun `an event is answered by its kind or by its NIP`() {
        assertEquals(1, intentPermission(app(grant(1, "SIGN_EVENT", kind = 1)), key, request(SignerType.SIGN_EVENT, eventKind = 1))?.id)
        assertEquals("kind 1 belongs to NIP-01", 2, intentPermission(app(grant(2, "NIP", kind = 1)), key, request(SignerType.SIGN_EVENT, eventKind = 1))?.id)
        assertNull(intentPermission(app(grant(1, "SIGN_EVENT", kind = 7)), key, request(SignerType.SIGN_EVENT, eventKind = 1)))
    }

    @Test
    fun `per-kind rejection wins over an earlier broad NIP allow regardless of list order`() {
        val nipFirst = app(grant(1, "NIP", kind = 1, acceptable = true), grant(2, "SIGN_EVENT", kind = 1, acceptable = false))
        val kindFirst = app(grant(1, "SIGN_EVENT", kind = 1, acceptable = false), grant(2, "NIP", kind = 1, acceptable = true))

        val permNipFirst = intentPermission(nipFirst, key, request(SignerType.SIGN_EVENT, eventKind = 1))
        val permKindFirst = intentPermission(kindFirst, key, request(SignerType.SIGN_EVENT, eventKind = 1))

        assertEquals(2, permNipFirst?.id)
        assertFalse(isRemembered(1, permNipFirst) ?: true)
        assertEquals(1, permKindFirst?.id)
        assertFalse(isRemembered(1, permKindFirst) ?: true)
    }

    @Test
    fun `per-kind allow wins over an earlier broad NIP rejection`() {
        val application = app(grant(1, "NIP", kind = 1, acceptable = false), grant(2, "SIGN_EVENT", kind = 1, acceptable = true))

        val perm = intentPermission(application, key, request(SignerType.SIGN_EVENT, eventKind = 1))

        assertEquals(2, perm?.id)
        assertTrue(isRemembered(1, perm) ?: false)
    }

    @Test
    fun `per-kind ask or expired grant shadows an active broad NIP allow`() {
        val application = app(
            grant(1, "NIP", kind = 1, acceptable = true),
            grant(2, "SIGN_EVENT", kind = 1, acceptable = false, acceptUntil = 0, rejectUntil = 0),
        )

        val perm = intentPermission(application, key, request(SignerType.SIGN_EVENT, eventKind = 1))

        assertEquals(2, perm?.id)
        assertNull(isRemembered(1, perm))
    }

    @Test
    fun `decrypt zap event ignores decrypt clear text when encryptedData is null`() {
        val onlyClearText = app(grant(1, "DECRYPT_CLEAR_TEXT"))
        val clearTextAndZap = app(grant(1, "DECRYPT_CLEAR_TEXT"), grant(2, "DECRYPT_ZAP_EVENT"))

        assertNull(intentPermission(onlyClearText, key, request(SignerType.DECRYPT_ZAP_EVENT)))
        assertEquals(2, intentPermission(clearTextAndZap, key, request(SignerType.DECRYPT_ZAP_EVENT))?.id)
    }

    @Test
    fun `content-scoped decrypt respects tier order and skips content grant when encryptedData is null`() {
        val allTiers = app(
            grant(1, "NIP", kind = 44),
            grant(2, "NIP44_DECRYPT"),
            grant(3, "DECRYPT_CLEAR_TEXT"),
        )
        val clearTextAndNip = app(grant(1, "DECRYPT_CLEAR_TEXT"), grant(2, "NIP", kind = 44))
        val onlyClearText = app(grant(1, "DECRYPT_CLEAR_TEXT"))
        val clearText = ClearTextEncryptedDataKind("hello", "hello")

        assertEquals(3, intentPermission(allTiers, key, request(SignerType.NIP44_DECRYPT, encryptedData = clearText))?.id)
        assertEquals(2, intentPermission(allTiers, key, request(SignerType.NIP44_DECRYPT, encryptedData = null))?.id)
        assertEquals(2, intentPermission(clearTextAndNip, key, request(SignerType.NIP44_DECRYPT, encryptedData = null))?.id)
        assertNull(intentPermission(onlyClearText, key, request(SignerType.NIP44_DECRYPT, encryptedData = null)))
    }

    @Test
    fun `empty relay url skips exact empty relay allow in favor of wildcard reject`() {
        val application = app(
            grant(1, "SIGN_EVENT", kind = 22242, relay = "", acceptable = true),
            grant(2, "SIGN_EVENT", kind = 22242, relay = "*", acceptable = false),
        )

        val emptyPerm = intentPermission(application, key, request(SignerType.SIGN_EVENT, eventKind = 22242), "")
        val nullPerm = intentPermission(application, key, request(SignerType.SIGN_EVENT, eventKind = 22242), null)

        assertEquals(2, emptyPerm?.id)
        assertFalse(isRemembered(1, emptyPerm) ?: true)
        assertEquals(2, nullPerm?.id)
        assertFalse(isRemembered(1, nullPerm) ?: true)
    }

    @Test
    fun `duplicate kindless rows prefer reject over allow and newer id over older id`() {
        val acceptThenReject = app(grant(1, "NIP44_DECRYPT", acceptable = true), grant(2, "NIP44_DECRYPT", acceptable = false))
        val rejectThenAccept = app(grant(1, "NIP44_DECRYPT", acceptable = false), grant(2, "NIP44_DECRYPT", acceptable = true))
        val twoAccepts = app(grant(1, "NIP44_DECRYPT", acceptable = true), grant(2, "NIP44_DECRYPT", acceptable = true))

        assertEquals(2, intentPermission(acceptThenReject, key, request(SignerType.NIP44_DECRYPT))?.id)
        assertEquals(1, intentPermission(rejectThenAccept, key, request(SignerType.NIP44_DECRYPT))?.id)
        assertEquals(2, intentPermission(twoAccepts, key, request(SignerType.NIP44_DECRYPT))?.id)
    }
}
