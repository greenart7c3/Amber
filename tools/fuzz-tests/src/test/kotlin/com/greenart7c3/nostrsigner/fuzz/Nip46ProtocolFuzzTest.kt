package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.DictionaryEntries
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.common.Nip46Admission
import com.greenart7c3.nostrsigner.common.Nip46AdmissionReply
import com.greenart7c3.nostrsigner.common.Nip46Connection
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.UNVERIFIED_REPLY_ATTEMPTS
import com.greenart7c3.nostrsigner.common.admitNip46Request
import com.greenart7c3.nostrsigner.common.connectSecretRejection
import com.greenart7c3.nostrsigner.common.connectsThroughOtherKey
import com.greenart7c3.nostrsigner.common.encryptionTextParam
import com.greenart7c3.nostrsigner.common.eventParam
import com.greenart7c3.nostrsigner.common.hasRequiredParams
import com.greenart7c3.nostrsigner.common.isRepeatedConnect
import com.greenart7c3.nostrsigner.common.nip44v3Kind
import com.greenart7c3.nostrsigner.common.nip44v3Payload
import com.greenart7c3.nostrsigner.common.nip44v3Scope
import com.greenart7c3.nostrsigner.common.nip46SignerType
import com.greenart7c3.nostrsigner.common.nip46Step
import com.greenart7c3.nostrsigner.common.peerPubKeyParam
import com.greenart7c3.nostrsigner.common.permissionLookupOrder
import com.greenart7c3.nostrsigner.common.psbtParam
import com.greenart7c3.nostrsigner.common.reply
import com.greenart7c3.nostrsigner.common.zapRequestParam
import com.vitorpamplona.quartz.nip01Core.core.OptimizedJsonMapper
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestConnect
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue

class Nip46ProtocolFuzzTest {
    @FuzzTest
    @DictionaryEntries(
        "{\"id\":", "\"method\":", "\"params\":[", "\"connect\"", "\"sign_event\"", "\"get_public_key\"", "\"nip04_encrypt\"",
        "\"nip04_decrypt\"", "\"nip44_encrypt\"", "\"nip44_decrypt\"", "\"nip44v3_encrypt\"", "\"nip44v3_decrypt\"",
        "\"decrypt_zap_event\"", "\"ping\"", "\"switch_relays\"", "\"sign_psbt\"", "\"logout\"", "\"kind\":", "\"tags\":",
        "\"content\":", "\"created_at\":", "\"pubkey\":",
    )
    fun fuzzBunkerRequestJson(data: FuzzedDataProvider) {
        val request = parseOrNull(data.consumeRemainingAsString()) ?: return
        exercise(request)
        verifyRoundTrip(request)
    }

    @FuzzTest
    fun fuzzStructuredBunkerRequest(data: FuzzedDataProvider) {
        val method = if (data.consumeInt(0, 15) == 0) data.consumeString(24) else data.pickValue(METHODS)
        val id = data.consumeString(24)
        val params = List(data.consumeInt(0, 5)) { paramFrom(data) }
        val json = buildJsonObject {
            put("id", id)
            put("method", method)
            putJsonArray("params") { params.forEach { add(JsonPrimitive(it)) } }
        }.toString()
        val request = parseOrNull(json) ?: return
        assertEquals(nip46SignerType(method), nip46SignerType(request.method))
        exercise(request)
        verifyRoundTrip(request)
    }

    @FuzzTest
    fun fuzzAdmission(data: FuzzedDataProvider) {
        val type = data.pickValue(SignerType.entries)
        val stored = connectionOrNull(data)
        val bySecret = connectionOrNull(data)
        val routedPrivKey = data.pickValue(LOCAL_KEYS + "")
        val connectSecret = if (data.consumeBoolean()) data.pickValue(SECRETS + data.consumeString(16)) else null

        val admission = admitNip46Request(type, stored, routedPrivKey, connectSecret, bySecret)

        val live = stored?.takeUnless { it.isExpired }
        val reroutes = live != null && connectsThroughOtherKey(live.localKey, routedPrivKey, type)
        val repeatedConnect = live != null && isRepeatedConnect(type, live.key, live.secret, live.useSecret, live.isConnected)
        val liveBySecret = bySecret?.takeUnless { it.isExpired }
        val secretRefusal = connectSecret?.let {
            connectSecretRejection(it, liveBySecret != null, liveBySecret?.isConnected == true, liveBySecret?.useSecret == true)
        }
        when {
            reroutes -> assertEquals(Nip46Admission.Ignore, admission)
            repeatedConnect -> assertEquals(Nip46Admission.AckRepeatedConnect(live), admission)
            secretRefusal != null -> assertEquals(Nip46Admission.RefuseConnect(secretRefusal), admission)
            live == null && liveBySecret == null -> assertEquals(Nip46Admission.Unknown, admission)
        }
        if (admission is Nip46Admission.Admit) {
            assertEquals(live, admission.stored)
            assertFalse(admission.stored?.isExpired == true, "admitted through an expired stored connection")
            assertFalse(admission.bySecret?.isExpired == true, "admitted through an expired connection found by secret")
            assertTrue(admission.stored != null || admission.bySecret != null)
        }

        val reply = admission.reply(SAMPLE_KEY, "id", emptyList(), emptyList(), emptyList())
        if (admission is Nip46Admission.Admit) {
            assertNull(reply)
        } else {
            assertNotNull(reply)
            if (reply is Nip46AdmissionReply.Refuse) assertEquals(UNVERIFIED_REPLY_ATTEMPTS, reply.attempts)
            if (reply is Nip46AdmissionReply.Refuse) assertNotEquals("", reply.error)
        }
    }

    private fun connectionOrNull(data: FuzzedDataProvider): Nip46Connection? = if (data.consumeBoolean()) {
        null
    } else {
        Nip46Connection(
            key = data.pickValue(CLIENT_KEYS),
            localKey = data.pickValue(LOCAL_KEYS),
            secret = data.pickValue(SECRETS),
            useSecret = data.consumeBoolean(),
            isConnected = data.consumeBoolean(),
            isExpired = data.consumeBoolean(),
        )
    }

    private fun paramFrom(data: FuzzedDataProvider): String = when (data.consumeInt(0, 5)) {
        0 -> SAMPLE_KEY
        1 -> data.consumeInt(-1, 70_000).toString()
        2 -> """{"kind":${data.consumeInt(0, 40_000)},"content":${JsonPrimitive(data.consumeString(32))},"tags":[],"created_at":${data.consumeLong(0, 2_000_000_000)}}"""
        3 -> "sign_event:1,nip44_encrypt,get_public_key"
        4 -> "wss://relay.example.com"
        else -> data.consumeString(256)
    }

    private fun parseOrNull(json: String): BunkerRequest? = try {
        OptimizedJsonMapper.fromJsonTo<BunkerRequest>(json)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun exercise(request: BunkerRequest) {
        val type = nip46SignerType(request.method)
        request.hasRequiredParams()
        request.nip44v3Kind()
        request.nip44v3Scope()
        request.nip44v3Payload()
        request.peerPubKeyParam()
        request.encryptionTextParam()
        request.eventParam()
        request.psbtParam()
        request.zapRequestParam()

        val connectSecret = (request as? BunkerRequestConnect)?.secret
        for (stored in CONNECTION_STATES) {
            for (bySecret in CONNECTION_STATES) {
                admitNip46Request(type, stored, ROUTED_KEY, connectSecret, bySecret)
                    .reply(SAMPLE_KEY, request.id, emptyList(), emptyList(), emptyList())
            }
        }
        nip46Step(
            request = request,
            type = type,
            authWhitelist = listOf("relay.example.com"),
            defaultRelays = listOf("wss://relay.example.com"),
        )
        permissionLookupOrder(type, request.nip44v3Kind())
    }

    private fun verifyRoundTrip(request: BunkerRequest) {
        val again = OptimizedJsonMapper.fromJsonTo<BunkerRequest>(OptimizedJsonMapper.toJson(request))
        assertEquals(request::class, again::class)
        assertEquals(request.id, again.id)
        assertEquals(request.method, again.method)
        assertArrayEquals(request.params, again.params)
    }

    private companion object {
        val SAMPLE_KEY = "b".repeat(64)
        val ROUTED_KEY = "c".repeat(64)
        val OTHER_KEY = "d".repeat(64)
        val CLIENT_KEYS = listOf(SAMPLE_KEY, "e".repeat(64))
        val LOCAL_KEYS = listOf(ROUTED_KEY, OTHER_KEY)
        val SECRETS = listOf("secret", "", " ", SAMPLE_KEY)
        val METHODS = listOf(
            "connect", "sign_event", "get_public_key", "nip04_encrypt", "nip04_decrypt", "nip44_encrypt", "nip44_decrypt",
            "nip44v3_encrypt", "nip44v3_decrypt", "decrypt_zap_event", "ping", "switch_relays", "sign_psbt", "logout",
        )

        val CONNECTION_STATES = listOf(
            null,
            Nip46Connection(SAMPLE_KEY, ROUTED_KEY, "secret", useSecret = true, isConnected = false, isExpired = false),
            Nip46Connection(SAMPLE_KEY, ROUTED_KEY, "secret", useSecret = true, isConnected = true, isExpired = false),
            Nip46Connection(SAMPLE_KEY, OTHER_KEY, "secret", useSecret = false, isConnected = true, isExpired = false),
            Nip46Connection(SAMPLE_KEY, ROUTED_KEY, "secret", useSecret = false, isConnected = true, isExpired = true),
        )
    }
}
