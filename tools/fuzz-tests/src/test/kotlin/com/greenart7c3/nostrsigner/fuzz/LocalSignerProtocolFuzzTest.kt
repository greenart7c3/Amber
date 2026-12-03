package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.isHexPubKey
import com.greenart7c3.nostrsigner.common.stringValueOrNull
import com.greenart7c3.nostrsigner.desktop.core.LocalSignerProtocol
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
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
            assertFailureEchoes(extractedId, e)
            return
        }
        assertEquals(rpc.id, extractedId)
        val success = AmberJson.parse(LocalSignerProtocol.success(rpc.id, JsonPrimitive("ok"))).jsonObject
        assertEquals(rpc.id, success["id"].stringValueOrNull())
        assertEquals(JsonNull, success["error"])

        val call = try {
            LocalSignerProtocol.toCall(rpc)
        } catch (e: LocalSignerProtocol.RpcException) {
            assertFailureEchoes(rpc.id, e)
            return
        }

        call.account?.let { assertTrue(isHexPubKey(it)) }

        try {
            LocalSignerProtocol.bunkerRequest(rpc.id, call)
        } catch (_: LocalSignerProtocol.RpcException) {
        }
    }

    private fun assertFailureEchoes(id: String?, error: LocalSignerProtocol.RpcException) {
        val reply = AmberJson.parse(LocalSignerProtocol.failure(id, error.code, error.message.orEmpty())).jsonObject
        assertEquals(id, reply["id"].stringValueOrNull())
        assertEquals(JsonNull, reply["result"])
        assertEquals(error.code, reply["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
    }
}
