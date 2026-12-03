package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.common.Nip46Connection
import com.greenart7c3.nostrsigner.common.admitNip46Request
import com.greenart7c3.nostrsigner.common.encryptionTextParam
import com.greenart7c3.nostrsigner.common.eventParam
import com.greenart7c3.nostrsigner.common.hasRequiredParams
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

class Nip46ProtocolFuzzTest {
    @FuzzTest
    fun fuzzBunkerRequestJson(data: FuzzedDataProvider) {
        val json = data.consumeRemainingAsString()
        val request = try {
            OptimizedJsonMapper.fromJsonTo<BunkerRequest>(json)
        } catch (_: SerializationException) {
            return
        } catch (_: IllegalArgumentException) {
            return
        }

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
            val admission = admitNip46Request(
                type = type,
                stored = stored,
                routedPrivKey = ROUTED_KEY,
                connectSecret = connectSecret,
                bySecret = stored,
            )
            admission.reply(
                senderKey = SAMPLE_KEY,
                requestId = request.id,
                storedRelays = emptyList(),
                bySecretRelays = emptyList(),
                deliveredOn = emptyList(),
            )
        }
        nip46Step(
            request = request,
            type = type,
            authWhitelist = listOf("relay.example.com"),
            defaultRelays = listOf("wss://relay.example.com"),
        )
        permissionLookupOrder(type, request.nip44v3Kind())
    }

    private companion object {
        val SAMPLE_KEY = "b".repeat(64)
        val ROUTED_KEY = "c".repeat(64)
        val OTHER_KEY = "d".repeat(64)

        val CONNECTION_STATES = listOf(
            null,
            Nip46Connection(SAMPLE_KEY, ROUTED_KEY, "secret", useSecret = true, isConnected = false, isExpired = false),
            Nip46Connection(SAMPLE_KEY, ROUTED_KEY, "secret", useSecret = true, isConnected = true, isExpired = false),
            Nip46Connection(SAMPLE_KEY, OTHER_KEY, "secret", useSecret = false, isConnected = true, isExpired = false),
            Nip46Connection(SAMPLE_KEY, ROUTED_KEY, "secret", useSecret = false, isConnected = true, isExpired = true),
        )
    }
}
