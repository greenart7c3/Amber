package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.NIP44V3_KIND_REQUIRED
import com.greenart7c3.nostrsigner.common.RequestedPermission
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.asJsonObjectOrNull
import com.greenart7c3.nostrsigner.common.grantingPermissions
import com.greenart7c3.nostrsigner.common.isHexPubKey as isLowercaseHexPubKey
import com.greenart7c3.nostrsigner.common.nip44v3SignerTypes
import com.greenart7c3.nostrsigner.common.relays.LocalRelayServer
import com.greenart7c3.nostrsigner.common.stringValueOrNull
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.containsNip
import com.vitorpamplona.quartz.nip01Core.core.OptimizedJsonMapper
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object LocalSignerProtocol {
    const val INVALID_REQUEST = 1
    const val METHOD_NOT_SUPPORTED = 2
    const val INVALID_PARAMS = 3
    const val NOT_LOGGED_IN = 4
    const val USER_DECLINED = 5
    const val INTERNAL_ERROR = 10

    const val MAX_LINE_BYTES = LocalRelayServer.LOCAL_CLIENT_MAX_MESSAGE_BYTES

    const val USER_REJECTED = "user rejected"

    const val NOT_LOGGED_IN_MESSAGE = "not logged in to that account"

    private enum class AccountParam { NONE, OPTIONAL, REQUIRED }

    private data class MethodShape(val type: SignerType, val paramsBeforeAccount: Int, val accountParam: AccountParam = AccountParam.REQUIRED)

    private val methods: Map<String, MethodShape> = linkedMapOf(
        "get_public_key" to MethodShape(SignerType.GET_PUBLIC_KEY, 0, AccountParam.NONE),
        "sign_event" to MethodShape(SignerType.SIGN_EVENT, 1),
        "nip04_encrypt" to MethodShape(SignerType.NIP04_ENCRYPT, 2),
        "nip04_decrypt" to MethodShape(SignerType.NIP04_DECRYPT, 2),
        "nip44_encrypt" to MethodShape(SignerType.NIP44_ENCRYPT, 2),
        "nip44_decrypt" to MethodShape(SignerType.NIP44_DECRYPT, 2),
        "nip44v3_encrypt" to MethodShape(SignerType.NIP44_V3_ENCRYPT, 4),
        "nip44v3_decrypt" to MethodShape(SignerType.NIP44_V3_DECRYPT, 4),
        "decrypt_zap_event" to MethodShape(SignerType.DECRYPT_ZAP_EVENT, 1),
        "ping" to MethodShape(SignerType.PING, 0, AccountParam.OPTIONAL),
        "disconnect" to MethodShape(SignerType.LOGOUT, 0),
    )

    val supportedMethods: List<String> = methods.keys.toList()

    private const val NIP44V3_CONTEXT_KIND_PARAM = 1

    private val SIGN_EVENT_TEMPLATE_FIELDS = setOf("kind", "content", "tags", "created_at")

    private val peerPubKeyTypes = setOf(
        SignerType.NIP04_ENCRYPT,
        SignerType.NIP04_DECRYPT,
        SignerType.NIP44_ENCRYPT,
        SignerType.NIP44_DECRYPT,
        SignerType.NIP44_V3_ENCRYPT,
        SignerType.NIP44_V3_DECRYPT,
    )

    private val eventObjectTypes = setOf(SignerType.SIGN_EVENT, SignerType.DECRYPT_ZAP_EVENT)

    class RpcException(val code: Int, message: String) : Exception(message)

    data class Rpc(val id: String, val method: String, val params: List<JsonElement>)

    data class ClientHello(val name: String, val secret: String?, val url: String = "", val image: String = "")

    data class Call(
        val type: SignerType,
        val method: String,
        val params: List<String>,
        val account: String?,
        val permissions: List<Permission> = emptyList(),
    )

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

    fun parseHello(line: String): ClientHello? {
        val node = readObject(line)
        if ("method" in node || "id" in node) return null
        return ClientHello(
            name = node["client"].stringValueOrNull()?.trim().orEmpty(),
            secret = node["secret"].stringValueOrNull()?.takeIf { it.isNotBlank() },
            url = node["url"].stringValueOrNull()?.trim().orEmpty(),
            image = node["image"].stringValueOrNull()?.trim().orEmpty(),
        )
    }

    fun parseRequest(line: String): Rpc {
        val node = readObject(line)
        val idNode = node["id"]
        val id = when {
            idNode == null || idNode is JsonNull -> throw RpcException(INVALID_REQUEST, "missing id")
            else -> idNode.validRequestId() ?: throw RpcException(INVALID_REQUEST, "invalid id")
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

    fun idOf(line: String): String? = runCatching {
        AmberJson.parse(line).asJsonObjectOrNull()?.get("id").validRequestId()
    }.getOrNull()

    private fun JsonElement?.validRequestId(): String? = this
        ?.takeIf { it.stringValueOrNull() != null || it.isNumber() }
        ?.let { (it as JsonPrimitive).content }

    private fun JsonElement.isNumber(): Boolean = this is JsonPrimitive && !isString && this !is JsonNull && content.toBigDecimalOrNull() != null

    private fun JsonElement.isIntegralNumber(): Boolean = isNumber() && (this as JsonPrimitive).content.toBigIntegerOrNull() != null

    fun isHexPubKey(value: String): Boolean = isLowercaseHexPubKey(value)

    fun toCall(rpc: Rpc): Call {
        val shape = methods[rpc.method] ?: throw RpcException(METHOD_NOT_SUPPORTED, "method not supported: ${rpc.method}")
        if (shape.type == SignerType.GET_PUBLIC_KEY) return loginCall(rpc)
        val arity = shape.paramsBeforeAccount
        val accountSlots = if (shape.accountParam == AccountParam.OPTIONAL) 0..1 else 1..1
        invalidParamsUnless(rpc.params.size - arity in accountSlots) { "${rpc.method} takes $arity param(s) plus the account's pubkey" }
        val params = rpc.params.take(arity).mapIndexed { index, param -> paramText(shape.type, rpc.method, index, param) }
        invalidParamsUnless(shape.type !in peerPubKeyTypes || isHexPubKey(params.first())) { "the peer's pubkey must be 64 lowercase hex characters" }
        val account = rpc.params.getOrNull(arity)?.let(::accountParam)
        return Call(shape.type, rpc.method, params, account)
    }

    private inline fun invalidParamsUnless(valid: Boolean, message: () -> String) {
        if (!valid) throw RpcException(INVALID_PARAMS, message())
    }

    private fun accountParam(node: JsonElement): String = node.stringValueOrNull()?.takeIf(::isHexPubKey)
        ?: throw RpcException(INVALID_PARAMS, "the account must be a pubkey of 64 lowercase hex characters")

    private fun paramText(type: SignerType, method: String, index: Int, param: JsonElement): String = when {
        type == SignerType.SIGN_EVENT -> eventTemplate(param).toString()
        type in nip44v3SignerTypes && index == NIP44V3_CONTEXT_KIND_PARAM -> nip44v3KindParam(param)
        param.stringValueOrNull() != null -> param.stringValueOrNull()!!
        param is JsonObject && type == SignerType.DECRYPT_ZAP_EVENT -> param.toString()
        else -> throw RpcException(INVALID_PARAMS, "invalid params for $method")
    }

    private fun nip44v3KindParam(param: JsonElement): String {
        val text = when {
            param.isIntegralNumber() -> (param as JsonPrimitive).content
            param.stringValueOrNull() != null -> param.stringValueOrNull()!!
            else -> throw RpcException(INVALID_PARAMS, NIP44V3_KIND_REQUIRED)
        }
        return text.toIntOrNull()?.toString() ?: throw RpcException(INVALID_PARAMS, NIP44V3_KIND_REQUIRED)
    }

    private fun eventTemplate(param: JsonElement): JsonObject {
        val template = param as? JsonObject ?: throw RpcException(INVALID_PARAMS, "sign_event takes the event template as an object")
        if (template.keys != SIGN_EVENT_TEMPLATE_FIELDS) {
            throw RpcException(INVALID_PARAMS, "the event template has exactly kind, content, tags and created_at")
        }
        val kind = template["kind"]?.takeIf { it.isIntegralNumber() }?.let { (it as JsonPrimitive).content.toIntOrNull() }
        val createdAt = template["created_at"]?.takeIf { it.isIntegralNumber() }?.let { (it as JsonPrimitive).content.toLongOrNull() }
        invalidParamsUnless(kind != null && kind >= 0) { "the event template kind must be a non-negative integer" }
        invalidParamsUnless(template["content"]?.stringValueOrNull() != null) { "the event template content must be a string" }
        invalidParamsUnless(createdAt != null) { "the event template created_at must be an integer" }
        invalidParamsUnless(isValidTags(template["tags"])) { "the event template tags must be an array of string arrays" }
        return template
    }

    private fun isValidTags(node: JsonElement?): Boolean = (node as? JsonArray)?.all { tag ->
        tag is JsonArray && tag.all { it.stringValueOrNull() != null }
    } == true

    private fun loginCall(rpc: Rpc): Call {
        if (rpc.params.size > 1) throw RpcException(INVALID_PARAMS, "get_public_key takes only the permissions it asks for")
        val permissions = rpc.params.firstOrNull()?.let(::requestedPermissions).orEmpty()
        return Call(SignerType.GET_PUBLIC_KEY, rpc.method, emptyList(), account = null, permissions = permissions)
    }

    private fun requestedPermissions(node: JsonElement): List<Permission> {
        val array = node as? JsonArray ?: throw RpcException(INVALID_PARAMS, "permissions must be an array")
        val entries = array.map { entry ->
            val obj = entry as? JsonObject
            val type = obj?.get("type")?.stringValueOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            val kindNode = obj?.get("kind")?.takeUnless { it is JsonNull }
            val kind = kindNode?.takeIf { it.isIntegralNumber() }?.let { (it as JsonPrimitive).content.toIntOrNull() }
            if (type == null || (kindNode != null && kind == null)) {
                throw RpcException(INVALID_PARAMS, "permissions are objects with a type and an optional numeric kind")
            }
            RequestedPermission(type, kind)
        }
        return grantingPermissions(entries) { it.containsNip() }.map { Permission(it.type, it.kind, checked = false) }
    }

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

    fun resultNode(type: SignerType, result: String): JsonElement = if (type in eventObjectTypes) {
        runCatching { AmberJson.parse(result) }.getOrNull() as? JsonObject ?: JsonPrimitive(result)
    } else {
        JsonPrimitive(result)
    }

    fun success(id: String, result: JsonElement, secret: String? = null): String = JsonObject(
        buildMap {
            put("id", JsonPrimitive(id))
            put("result", result)
            if (secret != null) put("secret", JsonPrimitive(secret))
            put("error", JsonNull)
        },
    ).toString()

    fun failure(id: String?, code: Int, message: String): String = JsonObject(
        linkedMapOf(
            "id" to (id?.let(::JsonPrimitive) ?: JsonNull),
            "result" to JsonNull,
            "error" to JsonObject(linkedMapOf("code" to JsonPrimitive(code), "message" to JsonPrimitive(message))),
        ),
    ).toString()

    fun codeFor(engineError: String, isLogin: Boolean = false): Int = when (engineError) {
        USER_REJECTED, PendingErrors.REQUEST_EXPIRED -> USER_DECLINED
        PendingErrors.ACCOUNT_REMOVED -> if (isLogin) USER_DECLINED else NOT_LOGGED_IN
        NOT_LOGGED_IN_MESSAGE, PendingErrors.APPLICATION_REMOVED, PendingErrors.CONNECTION_REVOKED -> NOT_LOGGED_IN
        else -> INTERNAL_ERROR
    }
}
