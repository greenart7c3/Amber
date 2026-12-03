package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer

data class RequestedPermission(val type: String, val kind: Int?)

data class NostrConnectUri(
    val clientPubKey: String,
    val relays: List<NormalizedRelayUrl>,
    val name: String,
    val url: String,
    val image: String,
    val secret: String,
    val permissions: List<RequestedPermission>,
) {
    companion object {
        fun parse(uri: String, isKnownNip: (Int) -> Boolean): NostrConnectUri {
            val data = uri.trim().removePrefix("nostrconnect://")
            val clientPubKey = data.substringBefore("?")
            require(isHexPubKey(clientPubKey)) { "Invalid public key in URI" }

            val query = readQuery(data.substringAfter("?", ""))
            query.metadata?.let { overrideWithWellFormedMetadata(it, query) }
            return NostrConnectUri(
                clientPubKey = clientPubKey,
                relays = query.relays,
                name = sanitizeAppName(query.fields["name"].orEmpty()),
                url = query.fields["url"].orEmpty(),
                image = query.fields["image"].orEmpty(),
                secret = query.fields["secret"].orEmpty(),
                permissions = grantingPermissions(query.permissions, isKnownNip),
            )
        }

        private class Query {
            val relays = mutableListOf<NormalizedRelayUrl>()
            val fields = mutableMapOf<String, String>()
            val permissions = mutableListOf<RequestedPermission>()
            var metadata: String? = null
        }

        private fun readQuery(rawQuery: String): Query = Query().apply {
            rawQuery.split("&").forEach { param ->
                val value = decodeQueryParamValue(param.substringAfter("=", ""))
                when (val name = param.substringBefore("=")) {
                    "relay" -> RelayUrlNormalizer.normalizeOrNull(value)?.let { relays.add(it) }
                    "name", "url", "image", "secret" -> fields[name] = value
                    "perms" -> permissions.addAll(parsePermissionEntries(value))
                    "metadata" -> metadata = value
                }
            }
        }

        private fun overrideWithWellFormedMetadata(json: String, query: Query) {
            val node = runCatching { AmberJson.parse(json) }.getOrNull().asJsonObjectOrNull() ?: return
            listOf("name", "url", "image").forEach { key ->
                node[key].textOf()?.trim()?.takeIf { it.isNotEmpty() }?.let { query.fields[key] = it }
            }
            node["perms"].textOf()?.let { query.permissions.addAll(parsePermissionEntries(it)) }
        }
    }
}

fun parseRequestedPermissions(value: String, isKnownNip: (Int) -> Boolean): List<RequestedPermission> = grantingPermissions(parsePermissionEntries(value), isKnownNip)

fun grantingPermissions(permissions: List<RequestedPermission>, isKnownNip: (Int) -> Boolean): List<RequestedPermission> = permissions.filter { it.grantsSomething(isKnownNip) }

private fun parsePermissionEntries(value: String): List<RequestedPermission> = value.split(",").mapNotNull { entry ->
    val type = entry.substringBefore(":").trim()
    val kindText = entry.substringAfter(":", "").trim()
    val kind = kindText.toIntOrNull()
    if (type.isEmpty() || (kindText.isNotEmpty() && kind == null)) null else RequestedPermission(type, kind)
}

private fun RequestedPermission.grantsSomething(isKnownNip: (Int) -> Boolean): Boolean = when (type.lowercase()) {
    "sign_event" -> kind != null
    "nip" -> kind?.let(isKnownNip) == true
    else -> true
}
