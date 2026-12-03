package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.isHexPubKey
import com.greenart7c3.nostrsigner.desktop.core.LocalSignerProtocol
import org.junit.jupiter.api.Assertions.assertTrue

class LocalSignerProtocolFuzzTest {
    @FuzzTest
    fun fuzzNip5fJsonRpc(data: FuzzedDataProvider) {
        val line = data.consumeRemainingAsString()
        val extractedId = LocalSignerProtocol.idOf(line)

        try {
            LocalSignerProtocol.parseHello(line)
        } catch (_: LocalSignerProtocol.RpcException) {
        }

        val rpc = try {
            LocalSignerProtocol.parseRequest(line)
        } catch (e: LocalSignerProtocol.RpcException) {
            AmberJson.parse(LocalSignerProtocol.failure(extractedId, e.code, e.message.orEmpty()))
            return
        }

        val call = try {
            LocalSignerProtocol.toCall(rpc)
        } catch (e: LocalSignerProtocol.RpcException) {
            AmberJson.parse(LocalSignerProtocol.failure(rpc.id, e.code, e.message.orEmpty()))
            return
        }

        call.account?.let { assertTrue(isHexPubKey(it)) }

        try {
            LocalSignerProtocol.bunkerRequest(rpc.id, call)
        } catch (_: LocalSignerProtocol.RpcException) {
        }
    }
}
