package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.asJsonObjectOrNull
import com.greenart7c3.nostrsigner.common.nip44v3SignerTypes
import com.greenart7c3.nostrsigner.common.relays.LocalRelayServer
import com.greenart7c3.nostrsigner.common.stringValueOrNull
import com.vitorpamplona.quartz.nip01Core.core.OptimizedJsonMapper
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip19Bech32.bech32.bechToBytes
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Wire format of the NIP-5F local signer (nostr-protocol/nips#1862): one
 * JSON object per line. The signer greets with
 * `{"name", "supported_methods"}`, the client answers `{"client": name}`
 * (plus the `secret` it was given when approved), then sends `{id, method, params}` and
 * gets `{id, result, error}` back.
 *
 * Amber follows NIP-55 rather than the draft's `list_public_keys`: a tool
 * learns its key from `get_public_key`, answered with the account the user
 * picks when approving it, and may name an account (hex or npub) as an
 * optional trailing param on any method. It also adds the NIP-04/NIP-44 and
 * zap methods and NIP-44 v3. Like NIP-55, `get_public_key` is the only call that gets a
 * new tool approved; anything else from an unknown tool is refused.
 */
object LocalSignerProtocol {
    const val INVALID_REQUEST = 1
    const val METHOD_NOT_SUPPORTED = 2
    const val INVALID_PARAMS = 3
    const val KEY_NOT_FOUND = 4
    const val USER_DECLINED = 5
    const val INTERNAL_ERROR = 10

    /** Longest line accepted from a client. */
    const val MAX_LINE_BYTES = LocalRelayServer.LOCAL_CLIENT_MAX_MESSAGE_BYTES

    /** Error text the engine answers a rejection with (see doReject in BunkerApproval.kt). */
    const val USER_REJECTED = "user rejected"

    private data class MethodShape(val type: SignerType, val paramsBeforeAccount: Int)

    private val methods: Map<String, MethodShape> = linkedMapOf(
        "get_public_key" to MethodShape(SignerType.GET_PUBLIC_KEY, 0),
        "sign_event" to MethodShape(SignerType.SIGN_EVENT, 1),
        "nip04_encrypt" to MethodShape(SignerType.NIP04_ENCRYPT, 2),
        "nip04_decrypt" to MethodShape(SignerType.NIP04_DECRYPT, 2),
        "nip44_encrypt" to MethodShape(SignerType.NIP44_ENCRYPT, 2),
        "nip44_decrypt" to MethodShape(SignerType.NIP44_DECRYPT, 2),
        "nip44v3_encrypt" to MethodShape(SignerType.NIP44_V3_ENCRYPT, 4),
        "nip44v3_decrypt" to MethodShape(SignerType.NIP44_V3_DECRYPT, 4),
        "decrypt_zap_event" to MethodShape(SignerType.DECRYPT_ZAP_EVENT, 1),
        "ping" to MethodShape(SignerType.PING, 0),
    )

    val supportedMethods: List<String> = methods.keys.toList()

    class RpcException(val code: Int, message: String) : Exception(message)

    data class Rpc(val id: String, val method: String, val params: List<JsonElement>)

    data class ClientHello(val name: String, val secret: String?)

    /** A request mapped onto the NIP-46 shape the engine already understands. */
    data class Call(val type: SignerType, val method: String, val params: List<String>, val account: String?)

    fun handshake(): String = JsonObject(
        linkedMapOf(
            "name" to JsonPrimitive(BuildVariant.appName),
            "supported_methods" to JsonArray(supportedMethods.map(::JsonPrimitive)),
        ),
    ).toString()

    private fun readObject(line: String): JsonObject {
        val node = try {
            AmberJson.parse(line)
        } catch (_: Exception) {
            throw RpcException(INVALID_REQUEST, "invalid JSON")
        }
        return node as? JsonObject ?: throw RpcException(INVALID_REQUEST, "expected a JSON object")
    }

    /** The client's reply to [handshake], or null when it skipped straight to a request. */
    fun parseHello(line: String): ClientHello? {
        val node = readObject(line)
        if ("method" in node) return null
        val name = node["client"].stringValueOrNull()?.trim().orEmpty()
        val secret = node["secret"].stringValueOrNull()?.takeIf { it.isNotBlank() }
        return ClientHello(name, secret)
    }

    fun parseRequest(line: String): Rpc {
        val node = readObject(line)
        val idNode = node["id"]
        val id = when {
            idNode == null || idNode is JsonNull -> throw RpcException(INVALID_REQUEST, "missing id")
            idNode.stringValueOrNull() != null || idNode.isNumber() -> (idNode as JsonPrimitive).content
            else -> throw RpcException(INVALID_REQUEST, "invalid id")
        }
        val method = node["method"].stringValueOrNull()
            ?: throw RpcException(INVALID_REQUEST, "missing method")
        val params = when (val paramsNode = node["params"]) {
            null, is JsonNull -> emptyList()
            is JsonArray -> paramsNode.toList()
            else -> throw RpcException(INVALID_PARAMS, "params must be an array")
        }
        return Rpc(id, method, params)
    }

    /** Best-effort id for error replies to a line [parseRequest] rejected. */
    fun idOf(line: String): String = runCatching {
        when (val id = AmberJson.parse(line).asJsonObjectOrNull()?.get("id")) {
            null -> null
            is JsonNull -> "null"
            is JsonPrimitive -> id.content
            else -> ""
        }
    }.getOrNull().orEmpty()

    private fun JsonElement.isNumber(): Boolean = this is JsonPrimitive && !isString && this !is JsonNull && content.toBigDecimalOrNull() != null

    private fun JsonElement.isIntegralNumber(): Boolean = isNumber() && (this as JsonPrimitive).content.toBigIntegerOrNull() != null

    fun toCall(rpc: Rpc): Call {
        val (type, arity) = methods[rpc.method] ?: throw RpcException(METHOD_NOT_SUPPORTED, "method not supported: ${rpc.method}")
        if (rpc.params.size < arity || rpc.params.size > arity + 1) {
            throw RpcException(INVALID_PARAMS, "${rpc.method} takes $arity param(s) plus an optional account")
        }
        val params = rpc.params.take(arity).map { param ->
            when {
                param.stringValueOrNull() != null -> param.stringValueOrNull()!!
                param.isIntegralNumber() && type in nip44v3SignerTypes -> (param as JsonPrimitive).content
                param is JsonObject && type in eventObjectTypes -> param.toString()
                else -> throw RpcException(INVALID_PARAMS, "invalid params for ${rpc.method}")
            }
        }
        val account = rpc.params.getOrNull(arity)?.let { node ->
            val text = node.stringValueOrNull()
            if (text.isNullOrBlank()) throw RpcException(INVALID_PARAMS, "account must be a hex pubkey or npub")
            text.trim()
        }
        return Call(type, rpc.method, params, account)
    }

    private val eventObjectTypes = setOf(SignerType.SIGN_EVENT, SignerType.DECRYPT_ZAP_EVENT)

    /** The account [value] (hex pubkey or npub) refers to, as an npub; null when it is neither. */
    fun npubOf(value: String): String? = runCatching {
        when {
            value.startsWith("npub1") -> value.bechToBytes().toNpub()
            value.length == 64 -> value.hexToByteArray().toNpub()
            else -> null
        }
    }.getOrNull()

    /**
     * The call as a NIP-46 request (`sign_event` gets its typed subclass), under [internalId].
     * A socket `decrypt_zap_event` takes just the zap request; over NIP-46 it comes second,
     * after a pubkey slot (`zapRequestParam`), so it moves there.
     */
    fun bunkerRequest(internalId: String, call: Call): BunkerRequest {
        val params = if (call.type == SignerType.DECRYPT_ZAP_EVENT) listOf("") + call.params else call.params
        val json = JsonObject(
            linkedMapOf(
                "id" to JsonPrimitive(internalId),
                "method" to JsonPrimitive(call.method),
                "params" to JsonArray(params.map(::JsonPrimitive)),
            ),
        )
        return try {
            OptimizedJsonMapper.fromJsonTo<BunkerRequest>(json.toString())
        } catch (_: Exception) {
            throw RpcException(INVALID_PARAMS, "invalid params for ${call.method}")
        }
    }

    /** Signed events (and decrypted zaps) go back as objects, everything else as a string. */
    fun resultNode(type: SignerType, result: String): JsonElement = if (type in eventObjectTypes) {
        runCatching { AmberJson.parse(result) }.getOrNull() as? JsonObject ?: JsonPrimitive(result)
    } else {
        JsonPrimitive(result)
    }

    /**
     * [secret] is set only on the `get_public_key` answer that approved the
     * tool: the tool keeps it and sends it in later hellos to prove it is the
     * approved app. It sits beside `result`, which stays the plain pubkey.
     */
    fun success(id: String, result: JsonElement, secret: String? = null): String = JsonObject(
        buildMap {
            put("id", JsonPrimitive(id))
            put("result", result)
            if (secret != null) put("secret", JsonPrimitive(secret))
            put("error", JsonNull)
        },
    ).toString()

    fun failure(id: String, code: Int, message: String): String = JsonObject(
        linkedMapOf(
            "id" to JsonPrimitive(id),
            "result" to JsonNull,
            "error" to JsonObject(linkedMapOf("code" to JsonPrimitive(code), "message" to JsonPrimitive(message))),
        ),
    ).toString()

    /** Code for an engine-side error answer (rejection, lock, expiry, ...). */
    fun codeFor(engineError: String): Int = if (engineError == USER_REJECTED) USER_DECLINED else INTERNAL_ERROR
}
