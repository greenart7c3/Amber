package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.common.Grant
import com.greenart7c3.nostrsigner.common.RequestedPermission
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.canRememberRelayAuth
import com.greenart7c3.nostrsigner.common.rememberedGrant
import com.greenart7c3.nostrsigner.common.signPolicyGrants
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.basicPermissions
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.PermissionWriteDao
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.EncryptedDataKind
import com.greenart7c3.nostrsigner.models.toPermissionTypeString
import com.greenart7c3.nostrsigner.service.model.AmberEvent
import com.greenart7c3.nostrsigner.ui.RememberType
import com.greenart7c3.nostrsigner.ui.components.DecryptTypeScope
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.HexKey
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import com.vitorpamplona.quartz.nip57Zaps.ZapRequestEvent
import com.vitorpamplona.quartz.utils.Hex
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlin.io.encoding.Base64

object AmberUtils {
    suspend fun encryptOrDecryptData(
        data: String,
        type: SignerType,
        account: Account,
        pubKey: HexKey,
        nip44v3Kind: Int? = null,
        nip44v3Scope: String = "",
    ): String? = when (type) {
        SignerType.DECRYPT_ZAP_EVENT -> {
            account.decryptZapEvent(data)
        }
        SignerType.NIP04_DECRYPT -> {
            account.crypto.nip04Decrypt(data, pubKey)
        }
        SignerType.NIP04_ENCRYPT -> {
            account.crypto.nip04Encrypt(data, pubKey)
        }
        SignerType.NIP44_ENCRYPT -> {
            account.crypto.nip44Encrypt(data, pubKey)
        }
        SignerType.NIP44_V3_ENCRYPT -> {
            requireNotNull(nip44v3Kind) { "kind is required for NIP44_V3_ENCRYPT" }
            account.crypto.nip44v3Encrypt(Base64.decode(data), pubKey, nip44v3Kind, nip44v3Scope)
        }
        SignerType.NIP44_V3_DECRYPT -> {
            requireNotNull(nip44v3Kind) { "kind is required for NIP44_V3_DECRYPT" }
            Base64.encode(account.crypto.nip44v3Decrypt(data, pubKey, nip44v3Kind, nip44v3Scope))
        }
        else -> {
            account.crypto.nip44Decrypt(data, pubKey)
        }
    }

    suspend fun sendBunkerError(
        bunkerResponder: BunkerResponder,
        account: Account,
        bunkerRequest: AmberBunkerRequest,
        relays: List<NormalizedRelayUrl>,
        closeApplication: Boolean,
        onLoading: (Boolean) -> Unit,
        closeActivity: Boolean = true,
    ) {
        bunkerResponder.sendBunkerResponse(
            account,
            bunkerRequest,
            BunkerResponse(bunkerRequest.request.id, "", "user rejected"),
            relays,
            onLoading = onLoading,
            onDone = { result ->
                if (!result) {
                    onLoading(false)
                } else {
                    bunkerResponder.finishRequest(bunkerRequest, closeApplication, closeActivity)
                }
            },
        )
    }

    fun updatePermission(
        application: ApplicationWithPermissions,
        key: String,
        signerType: SignerType,
        kind: Int?,
        value: Boolean,
        rememberType: RememberType,
        relay: String = "",
        encryptedData: EncryptedDataKind?,
        decryptTypeScope: DecryptTypeScope = DecryptTypeScope.ALL,
    ) {
        val remembered = rememberedGrant(
            signerType,
            signerType.toPermissionTypeString(encryptedData),
            wholeNip = decryptTypeScope == DecryptTypeScope.ALL,
            kind = kind,
            accepted = value,
            rememberType = rememberType.screenCode,
            relay = relay,
            now = TimeUtils.now(),
        )
        application.permissions.removeIf { remembered.replaces(it.type, it.kind, it.relay) }
        application.permissions.add(remembered.grant.toEntity(key))
    }

    suspend fun acceptOrRejectPermission(
        application: ApplicationWithPermissions,
        key: String,
        signerType: SignerType,
        kind: Int?,
        value: Boolean,
        rememberType: RememberType,
        relay: String = "",
        encryptedData: EncryptedDataKind?,
        decryptTypeScope: DecryptTypeScope = DecryptTypeScope.ALL,
        dao: PermissionWriteDao,
    ) {
        updatePermission(
            application,
            key,
            signerType,
            kind,
            value,
            rememberType,
            relay,
            encryptedData,
            decryptTypeScope,
        )

        dao
            .insertApplicationWithPermissions(application)
    }

    fun configureSignPolicy(
        application: ApplicationWithPermissions,
        signPolicy: Int,
        key: String,
        permissions: List<Permission>?,
    ) {
        val checked = permissions?.filter { it.checked }.orEmpty().map { RequestedPermission(it.type, it.kind) }
        val grants = signPolicyGrants(signPolicy, basicPermissions.map { RequestedPermission(it.type, it.kind) }, checked) { type, kind ->
            application.permissions.any { it.type == type && it.kind == kind }
        } ?: return
        application.application.signPolicy = signPolicy
        grants.forEach { application.permissions.add(it.toEntity(key)) }
    }

    fun acceptPermission(
        application: ApplicationWithPermissions,
        key: String,
        type: SignerType,
        kind: Int?,
        rememberType: RememberType,
        relay: String = "",
        encryptedData: EncryptedDataKind? = null,
        decryptTypeScope: DecryptTypeScope = DecryptTypeScope.ALL,
    ) = updatePermission(application, key, type, kind, true, rememberType, relay, encryptedData, decryptTypeScope)
}

internal fun Grant.toEntity(key: String) = ApplicationPermissionsEntity(null, key, type, kind, acceptable, rememberType, acceptUntil, rejectUntil, relay)

internal fun ApplicationPermissionsEntity.toGrant() = Grant(type, kind, acceptable, rememberType, acceptUntil, rejectUntil, relay)

fun String.toShortenHex(): String {
    if (length <= 16) return this
    return replaceRange(8, length - 8, ":")
}

fun isPrivateEvent(
    kind: Int,
    tags: Array<Array<String>>,
): Boolean = kind == ZapRequestEvent.KIND && tags.any { t -> t.size > 1 && t[0] == "anon" }

fun isCrossAccountSignEvent(
    unsignedEventKey: String,
    accountHexKey: String,
    kind: Int,
    tags: Array<Array<String>>,
    savedNpubs: Collection<String>,
): Boolean {
    if (unsignedEventKey.isBlank() || unsignedEventKey == accountHexKey) return false
    if (!isPrivateEvent(kind, tags)) return true
    return savedNpubs.any { it == Hex.decode(unsignedEventKey).toNpub() }
}

fun relayAuthRememberType(
    allRelays: Boolean,
    relayUrl: String,
    rememberType: RememberType,
): RememberType = if (canRememberRelayAuth(allRelays, relayUrl)) rememberType else RememberType.NEVER

fun signRememberType(kind: Int, allRelays: Boolean, relayUrl: String, rememberType: RememberType): RememberType = if (kind == 22242) relayAuthRememberType(allRelays, relayUrl, rememberType) else rememberType

fun isBlockedByAuthWhitelist(kind: Int, relayHost: String, whitelist: List<String>): Boolean = com.greenart7c3.nostrsigner.common.isBlockedByAuthWhitelist(kind, relayHost, whitelist)

fun isBlockedByAuthWhitelist(event: Event?, whitelist: List<String>): Boolean = event != null && event.kind == 22242 && isBlockedByAuthWhitelist(event.kind, RelayUrlUtils.extractHostAndPort(AmberEvent.relay(event)), whitelist)
