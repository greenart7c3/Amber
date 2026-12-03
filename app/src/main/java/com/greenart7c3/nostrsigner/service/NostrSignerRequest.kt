package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.nip55.Nip55ParsedRequest
import com.greenart7c3.nostrsigner.common.nip55.nip55RequestRejection
import com.greenart7c3.nostrsigner.common.nip55.parseNip55Extras
import com.greenart7c3.nostrsigner.common.nip55.parseNip55SignerType
import com.greenart7c3.nostrsigner.common.nip55.parseNip55Uri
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
    fun rejection(): String? = nip55RequestRejection(type, rawType, fromUri)
}

object NostrSignerRequestParser {
    fun parseSignerType(type: String?): SignerType = parseNip55SignerType(type)

    fun fromUri(uri: String): NostrSignerRequest? = parseNip55Uri(uri)?.toRequest(
        permissions = emptyList(),
        acceptResultUri = false,
    )

    fun fromExtras(
        uri: String,
        packageName: String?,
        payloadOverride: String? = null,
        acceptResultUri: Boolean = false,
        extra: (String) -> String?,
    ): NostrSignerRequest = parseNip55Extras(
        uri = uri,
        replacePlus = packageName == null,
        payloadOverride = payloadOverride,
        extra = extra,
    ).toRequest(
        permissions = extra("permissions")?.let(::parsePermissions),
        acceptResultUri = acceptResultUri,
    )

    private fun Nip55ParsedRequest.toRequest(
        permissions: List<Permission>?,
        acceptResultUri: Boolean,
    ): NostrSignerRequest = NostrSignerRequest(
        type = type,
        rawType = rawType,
        data = data,
        pubKey = pubKey,
        callbackUrl = callbackUrl,
        appName = appName,
        compression = if (gzipCompression) CompressionType.GZIP else CompressionType.NONE,
        returnType = if (returnEvent) ReturnType.EVENT else ReturnType.SIGNATURE,
        permissions = permissions,
        currentUser = currentUser,
        nip44v3Kind = nip44v3Kind,
        nip44v3Scope = nip44v3Scope,
        fromUri = fromUri,
        acceptResultUri = acceptResultUri,
        explicitSignatureOnly = explicitSignatureOnly,
    )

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
