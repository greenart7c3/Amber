package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.decodeQueryParamValue
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.containsNip
import com.greenart7c3.nostrsigner.models.CompressionType
import com.greenart7c3.nostrsigner.models.ReturnType

data class NostrSignerRequest(
    val type: SignerType,
    val rawType: String?,
    val data: String,
    val pubKey: String,
    val callbackUrl: String?,
    val appName: String,
    val compression: CompressionType,
    val returnType: ReturnType,
    val permissions: List<Permission>?,
    val currentUser: String?,
    val nip44v3Kind: Int?,
    val nip44v3Scope: String,
    val fromUri: Boolean,
    val acceptResultUri: Boolean = false,
    val explicitSignatureOnly: Boolean = false,
) {
    fun rejection(): String? = when {
        type == SignerType.INVALID -> "Unknown signer type: $rawType"
        fromUri && type == SignerType.DECRYPT_ZAP_EVENT -> "decrypt_zap_event is not supported in a URL request"
        else -> null
    }
}

object NostrSignerRequestParser {
    fun parseSignerType(type: String?): SignerType = when (type) {
        "sign_event" -> SignerType.SIGN_EVENT
        "get_public_key" -> SignerType.GET_PUBLIC_KEY
        "nip04_encrypt" -> SignerType.NIP04_ENCRYPT
        "nip04_decrypt" -> SignerType.NIP04_DECRYPT
        "nip44_encrypt" -> SignerType.NIP44_ENCRYPT
        "nip44_decrypt" -> SignerType.NIP44_DECRYPT
        "nip44v3_encrypt" -> SignerType.NIP44_V3_ENCRYPT
        "nip44v3_decrypt" -> SignerType.NIP44_V3_DECRYPT
        "decrypt_zap_event" -> SignerType.DECRYPT_ZAP_EVENT
        "sign_psbt" -> SignerType.SIGN_PSBT
        else -> SignerType.INVALID
    }

    fun fromUri(uri: String): NostrSignerRequest? {
        val stripped = uri.replace("nostrsigner:", "")
        val content = nip04CiphertextWithIv(uri, stripped)
        val data = content.ifEmpty { decodeData(uri).split("?").first() }
        val parameters = if (content.isEmpty()) {
            stripped.split("?").drop(1)
        } else {
            decodeData(content, false).split("?").drop(1)
        }.filter { it.isNotBlank() }
        if (parameters.isEmpty()) return null

        val values = mutableMapOf<String, String>()
        parameters.flatMap { it.split("&") }.forEach {
            val name = it.substringBefore("=")
            val key = if (name.lowercase() == "pubkey") "pubkey" else name
            values[key] = decodeQueryParamValue(it.substringAfter("=", ""))
        }
        return NostrSignerRequest(
            type = parseSignerType(values["type"]),
            rawType = values["type"],
            data = data,
            pubKey = values["pubkey"] ?: "",
            callbackUrl = values["callbackUrl"],
            appName = sanitizeAppName(values["appName"] ?: ""),
            compression = if (values["compressionType"] == "gzip") CompressionType.GZIP else CompressionType.NONE,
            returnType = if (values["returnType"] == "event") ReturnType.EVENT else ReturnType.SIGNATURE,
            permissions = emptyList(),
            currentUser = null,
            nip44v3Kind = values["kind"]?.toIntOrNull(),
            nip44v3Scope = values["scope"] ?: "",
            fromUri = true,
        )
    }

    private fun nip04CiphertextWithIv(uri: String, stripped: String): String = if (uri.contains("?iv")) stripped.split("?").let { it[0] + "?" + it[1] } else ""

    fun fromExtras(
        uri: String,
        packageName: String?,
        payloadOverride: String? = null,
        acceptResultUri: Boolean = false,
        extra: (String) -> String?,
    ): NostrSignerRequest {
        val data = payloadOverride ?: try {
            decodeData(uri, packageName == null, isUrlEncoded(uri))
        } catch (_: Exception) {
            uri.replace("nostrsigner:", "")
        }
        val type = extra("type")
        val rawReturnType = extra("returnType")
        return NostrSignerRequest(
            type = parseSignerType(type),
            rawType = type,
            data = data,
            pubKey = extra("pubKey") ?: extra("pubkey") ?: "",
            callbackUrl = extra("callbackUrl"),
            appName = sanitizeAppName(extra("appName") ?: ""),
            compression = if (extra("compression") == "gzip") CompressionType.GZIP else CompressionType.NONE,
            returnType = if (rawReturnType == "event") ReturnType.EVENT else ReturnType.SIGNATURE,
            permissions = extra("permissions")?.let(::parsePermissions),
            currentUser = extra("current_user")?.let(::parsePubKey),
            nip44v3Kind = extra("kind")?.toIntOrNull(),
            nip44v3Scope = extra("scope") ?: "",
            fromUri = false,
            acceptResultUri = acceptResultUri,
            explicitSignatureOnly = rawReturnType?.equals("signature", ignoreCase = true) == true,
        )
    }

    fun parsePermissions(json: String): List<Permission>? {
        val permissions = try {
            Permission.listFromJson(json)
        } catch (e: Exception) {
            AmberLog.e("IntentUtils", "Error parsing permissions: $json", e)
            return null
        }
        return permissions
            .filterNot { it.kind == null && (it.type == "sign_event" || it.type == "nip") }
            .filterNot { it.type == "nip" && it.kind?.containsNip() != true }
            .map { Permission(it.type.trim(), it.kind, true) }
    }
}
