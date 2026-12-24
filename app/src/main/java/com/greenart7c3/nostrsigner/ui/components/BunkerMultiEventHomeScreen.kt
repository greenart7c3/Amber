package com.greenart7c3.nostrsigner.ui.components

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.eventPreview
import com.greenart7c3.nostrsigner.common.nip46SignerType
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.connect
import com.greenart7c3.nostrsigner.commonsui.decrypt_zap_event
import com.greenart7c3.nostrsigner.commonsui.encrypt_this_list_of_tags_with
import com.greenart7c3.nostrsigner.commonsui.encrypt_this_text_with
import com.greenart7c3.nostrsigner.commonsui.encrypt_with
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.localizedBlocking
import com.greenart7c3.nostrsigner.commonsui.read_from_encrypted_content
import com.greenart7c3.nostrsigner.commonsui.read_this_list_of_tags_from_encrypted_content
import com.greenart7c3.nostrsigner.commonsui.read_this_text_from_encrypted_content
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.BunkerClientMetadata
import com.greenart7c3.nostrsigner.models.ClearTextEncryptedDataKind
import com.greenart7c3.nostrsigner.models.EventEncryptedDataKind
import com.greenart7c3.nostrsigner.models.PrivateZapEncryptedDataKind
import com.greenart7c3.nostrsigner.models.TagArrayEncryptedDataKind
import com.greenart7c3.nostrsigner.service.BunkerRequestUtils
import com.greenart7c3.nostrsigner.service.MultiEventScreenIntents
import com.greenart7c3.nostrsigner.service.isBlockedByAuthWhitelist
import com.greenart7c3.nostrsigner.service.toShortenHex
import com.greenart7c3.nostrsigner.ui.LocalAccountRepository
import com.greenart7c3.nostrsigner.ui.LocalAppScope
import com.greenart7c3.nostrsigner.ui.LocalBunkerResponder
import com.greenart7c3.nostrsigner.ui.LocalRelayClient
import com.greenart7c3.nostrsigner.ui.LocalSettingsStore
import com.greenart7c3.nostrsigner.ui.theme.AmberPreview
import com.greenart7c3.nostrsigner.ui.theme.PreviewsLightDark
import com.greenart7c3.nostrsigner.ui.theme.previewAccount
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestConnect
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestNip44Decrypt
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestSign
import kotlinx.collections.immutable.ImmutableList

private data class RequestAppInfo(val name: String, val icon: String)

private class BunkerBatchCallbacks(
    val onGroupApprove: (List<AmberBunkerRequest>, Boolean) -> Unit,
    val onItemApprove: (AmberBunkerRequest, Boolean) -> Unit,
)

private fun AmberBunkerRequest.defaultAppInfo() = RequestAppInfo(
    name = clientMetadata?.name?.ifBlank { null } ?: name.ifBlank { localKey.toShortenHex() },
    icon = clientMetadata?.image ?: "",
)

internal fun batchableBunkerRequests(requests: List<AmberBunkerRequest>): List<AmberBunkerRequest> = requests.filterNot { it.request is BunkerRequestConnect }

@Composable
fun BunkerMultiEventHomeScreen(
    bunkerRequests: ImmutableList<AmberBunkerRequest>,
    accountParam: Account,
    onLoading: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: BunkerMultiEventViewModel = viewModel(
        key = "bunker-multi-${accountParam.npub}",
        factory = BunkerMultiEventViewModel.factory(
            appContext = LocalContext.current.applicationContext,
            settingsStore = LocalSettingsStore.current,
            accountRepository = LocalAccountRepository.current,
            relayClient = LocalRelayClient.current,
            bunkerResponder = LocalBunkerResponder.current,
            appScope = LocalAppScope.current,
            account = accountParam,
        ),
    ),
) {
    val activity = LocalActivity.current
    val batchRequests = remember(bunkerRequests) { batchableBunkerRequests(bunkerRequests) }
    LaunchedEffect(batchRequests) { viewModel.syncBatch(batchRequests) }

    BunkerMultiEventContent(
        batchRequests = batchRequests,
        accountParam = accountParam,
        choices = viewModel.choices,
        callbacks = BunkerBatchCallbacks(
            onGroupApprove = viewModel::setGroupApproved,
            onItemApprove = viewModel::setItemApproved,
        ),
        onConfirm = { viewModel.confirm(batchRequests, activity, onLoading) },
        loadSavedApp = viewModel::savedApp,
        modifier = modifier,
    )
}

@Composable
private fun BunkerMultiEventContent(
    batchRequests: List<AmberBunkerRequest>,
    accountParam: Account,
    choices: BunkerGroupChoices,
    callbacks: BunkerBatchCallbacks,
    onConfirm: () -> Unit,
    loadSavedApp: suspend (RequestAppKey) -> SavedAppInfo?,
    modifier: Modifier = Modifier,
) {
    val apps = remember(batchRequests) {
        batchRequests.groupBy { it.appKey }.map { (appKey, requests) ->
            appKey to groupRequests(requests) { it.requestGroupKey() }
        }
    }
    val appInfos = rememberAppInfos(batchRequests, loadSavedApp)
    val batchAccounts = rememberBatchAccounts(batchRequests.map { it.currentAccount }, accountParam)
    val authWhitelist = LocalSettingsStore.current.settings.authWhitelist
    val counts = bunkerDecisionCounts(batchRequests, authWhitelist)

    Column(modifier) {
        BunkerBatchHeader(
            apps = apps,
            batchRequests = batchRequests,
            appInfos = appInfos,
            signingAccount = batchAccounts.singleAccount,
            onApproveAll = { callbacks.onGroupApprove(batchRequests, true) },
            onDenyAll = { callbacks.onGroupApprove(batchRequests, false) },
        )

        BunkerRequestGroups(
            apps = apps,
            batchRequests = batchRequests,
            appInfos = appInfos,
            batchAccounts = batchAccounts,
            choices = choices,
            authWhitelist = authWhitelist,
            callbacks = callbacks,
            modifier = Modifier.weight(1f),
        )

        BatchConfirmFooter(
            counts = counts,
            onConfirm = onConfirm,
        )
    }
}

@Composable
private fun BunkerBatchHeader(
    apps: List<Pair<RequestAppKey, List<Pair<RequestGroupKey, List<AmberBunkerRequest>>>>>,
    batchRequests: List<AmberBunkerRequest>,
    appInfos: SnapshotStateMap<RequestAppKey, RequestAppInfo>,
    signingAccount: Account?,
    onApproveAll: () -> Unit,
    onDenyAll: () -> Unit,
) {
    if (apps.size == 1) {
        val info = appInfoOf(appInfos, batchRequests, apps.first().first)
        BatchContextHeader(
            appName = info.name,
            iconUrl = info.icon,
            requestCount = batchRequests.size,
            signingAccount = signingAccount,
            onApproveAll = onApproveAll,
            onDenyAll = onDenyAll,
            modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
        )
    } else {
        BatchMultiAppHeader(
            appCount = apps.size,
            requestCount = batchRequests.size,
            signingAccount = signingAccount,
            onApproveAll = onApproveAll,
            onDenyAll = onDenyAll,
            modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
        )
    }
}

private fun bunkerDecisionCounts(
    batchRequests: List<AmberBunkerRequest>,
    authWhitelist: List<String>,
): BatchDecisionCounts {
    var approved = 0
    var denied = 0
    var blocked = 0
    batchRequests.forEach { request ->
        when {
            isBlockedByAuthWhitelist(request.signedEvent, authWhitelist) -> blocked++
            MultiEventScreenIntents.checkedStates[request.queueKey] == true -> approved++
            else -> denied++
        }
    }
    return BatchDecisionCounts(approved = approved, denied = denied, blocked = blocked)
}

@Composable
private fun rememberAppInfos(
    batchRequests: List<AmberBunkerRequest>,
    loadSavedApp: suspend (RequestAppKey) -> SavedAppInfo?,
): SnapshotStateMap<RequestAppKey, RequestAppInfo> {
    val appInfos = remember { mutableStateMapOf<RequestAppKey, RequestAppInfo>() }
    val load by rememberUpdatedState(loadSavedApp)

    if (!LocalInspectionMode.current) {
        LaunchedEffect(batchRequests) {
            batchRequests.map { it.appKey }.distinct().forEach { appKey ->
                val saved = load(appKey) ?: return@forEach
                val default = appInfoOf(appInfos, batchRequests, appKey)
                appInfos[appKey] = RequestAppInfo(
                    name = saved.name ?: default.name,
                    icon = saved.icon ?: default.icon,
                )
            }
        }
    }
    return appInfos
}

private fun appInfoOf(
    appInfos: SnapshotStateMap<RequestAppKey, RequestAppInfo>,
    batchRequests: List<AmberBunkerRequest>,
    appKey: RequestAppKey,
): RequestAppInfo = appInfos[appKey]
    ?: batchRequests.first { it.appKey == appKey }.defaultAppInfo()

@Composable
private fun BunkerRequestGroups(
    apps: List<Pair<RequestAppKey, List<Pair<RequestGroupKey, List<AmberBunkerRequest>>>>>,
    batchRequests: List<AmberBunkerRequest>,
    appInfos: SnapshotStateMap<RequestAppKey, RequestAppInfo>,
    batchAccounts: BatchAccounts,
    choices: BunkerGroupChoices,
    authWhitelist: List<String>,
    callbacks: BunkerBatchCallbacks,
    modifier: Modifier = Modifier,
) {
    val expandedGroups = remember { mutableStateMapOf<AppRequestGroupKey, Boolean>() }
    val totalGroups = apps.sumOf { it.second.size }
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        apps.forEach { (appKey, groups) ->
            if (apps.size > 1) {
                item(key = "app-header:${appKey.itemKey()}") {
                    val info = appInfoOf(appInfos, batchRequests, appKey)
                    BatchAppSectionHeader(
                        name = info.name,
                        iconUrl = info.icon,
                        count = groups.sumOf { it.second.size },
                    )
                }
            }
            bunkerGroupItems(
                appKey = appKey,
                groups = groups,
                collapsible = totalGroups > 1,
                batchAccounts = batchAccounts,
                choices = choices,
                authWhitelist = authWhitelist,
                callbacks = callbacks,
                expandedGroups = expandedGroups,
            )
        }
    }
}

private fun LazyListScope.bunkerGroupItems(
    appKey: RequestAppKey,
    groups: List<Pair<RequestGroupKey, List<AmberBunkerRequest>>>,
    collapsible: Boolean,
    batchAccounts: BatchAccounts,
    choices: BunkerGroupChoices,
    authWhitelist: List<String>,
    callbacks: BunkerBatchCallbacks,
    expandedGroups: SnapshotStateMap<AppRequestGroupKey, Boolean>,
) {
    groups.forEach { (requestGroupKey, groupItems) ->
        val groupKey = AppRequestGroupKey(appKey, requestGroupKey)
        item(key = "group-card:${groupKey.itemKey()}") {
            val expanded = !collapsible || (expandedGroups[groupKey] ?: false)
            val approvedCount = groupItems.count {
                !isBlockedByAuthWhitelist(it.signedEvent, authWhitelist) &&
                    MultiEventScreenIntents.checkedStates[it.queueKey] == true
            }
            BatchGroupCard(
                header = BatchGroupHeaderInfo(
                    label = requestGroupKey.toLabel(),
                    approvedCount = approvedCount,
                    totalCount = groupItems.size,
                    collapsible = collapsible,
                    expanded = expanded,
                ),
                options = BatchGroupOptions(
                    groupKey = requestGroupKey,
                    rememberType = choices.rememberType(groupKey),
                    onRememberTypeChange = { choices.setRememberType(groupKey, it) },
                    relayAuthScope = choices.relayAuthScope(groupKey),
                    onRelayAuthScopeChange = { choices.setRelayAuthScope(groupKey, it) },
                    decryptTypeScope = choices.decryptScope(groupKey),
                    onDecryptTypeScopeChange = { choices.setDecryptScope(groupKey, it) },
                ),
                onApproveChange = { approve -> callbacks.onGroupApprove(groupItems, approve) },
                onExpandToggle = { expandedGroups[groupKey] = !(expandedGroups[groupKey] ?: false) },
            ) {
                groupItems.forEachIndexed { index, bunkerRequest ->
                    if (index > 0 || requestGroupKey.hasGroupOptions()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                    BunkerRequestCard(
                        bunkerRequest = bunkerRequest,
                        signingAs = batchAccounts.forCard(bunkerRequest.currentAccount),
                        approved = MultiEventScreenIntents.checkedStates[bunkerRequest.queueKey] == true,
                        onApproveChange = { callbacks.onItemApprove(bunkerRequest, it) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BunkerRequestCard(
    bunkerRequest: AmberBunkerRequest,
    signingAs: Account?,
    approved: Boolean,
    onApproveChange: (Boolean) -> Unit,
) {
    val type = nip46SignerType(bunkerRequest.request.method)
    BatchRequestCard(
        type = type,
        label = bunkerRequestLabel(bunkerRequest, type),
        preview = bunkerRequestPreview(bunkerRequest, type),
        event = bunkerRequest.signedEvent,
        encryptedData = bunkerRequest.encryptedData,
        signingAs = signingAs,
        approved = approved,
        onApproveChange = onApproveChange,
    )
}

private fun bunkerRequestLabel(bunkerRequest: AmberBunkerRequest, type: SignerType): String {
    if (type == SignerType.CONNECT) {
        return getStringBlocking(Res.string.connect)
    }
    val encryptedData = bunkerRequest.encryptedData
    return if (type.toString().contains("ENCRYPT")) {
        when (encryptedData) {
            is EventEncryptedDataKind -> {
                val p = Permission("sign_event", encryptedData.event.kind)
                getStringBlocking(Res.string.encrypt_with, p.localizedBlocking(), type.toString().split("_").first())
            }
            is TagArrayEncryptedDataKind -> {
                getStringBlocking(Res.string.encrypt_this_list_of_tags_with, type.toString().split("_").first())
            }
            else -> getStringBlocking(Res.string.encrypt_this_text_with, type.toString().split("_").first())
        }
    } else if (type.toString().contains("DECRYPT")) {
        when (encryptedData) {
            is EventEncryptedDataKind -> {
                val p = Permission("sign_event", encryptedData.event.kind)
                getStringBlocking(Res.string.read_from_encrypted_content, p.localizedBlocking(), type.toString().split("_").first())
            }
            is TagArrayEncryptedDataKind -> {
                getStringBlocking(Res.string.read_this_list_of_tags_from_encrypted_content, type.toString().split("_").first())
            }
            is PrivateZapEncryptedDataKind -> {
                getStringBlocking(Res.string.decrypt_zap_event).replaceFirstChar { it.uppercase() }
            }
            else -> getStringBlocking(Res.string.read_this_text_from_encrypted_content, type.toString().split("_").first())
        }
    } else if (type == SignerType.SIGN_EVENT) {
        val event = (bunkerRequest.request as? BunkerRequestSign)?.event
        eventKindLabel(event?.kind ?: 0, event?.tags ?: emptyArray())
    } else {
        Permission(type.toString().lowercase(), null).localizedBlocking()
    }
}

private fun bunkerRequestPreview(bunkerRequest: AmberBunkerRequest, type: SignerType): String {
    if (bunkerRequest.request is BunkerRequestSign) {
        val event = bunkerRequest.signedEvent!!
        return eventPreview(event.kind, event.content, event.tags, max = BATCH_EVENT_PREVIEW_MAX).orEmpty()
    }
    val encryptedData = bunkerRequest.encryptedData
    return if (type.name.contains("ENCRYPT") && encryptedData is ClearTextEncryptedDataKind) {
        encryptedData.text
    } else if (encryptedData is EventEncryptedDataKind) {
        if (encryptedData.sealEncryptedDataKind != null) {
            if (encryptedData.sealEncryptedDataKind is EventEncryptedDataKind) {
                encryptedData.sealEncryptedDataKind.event.content
            } else {
                encryptedData.sealEncryptedDataKind.result
            }
        } else {
            encryptedData.event.content
        }
    } else if (encryptedData is TagArrayEncryptedDataKind) {
        encryptedData.tagArray.joinToString(separator = ", ") {
            "[${it.joinToString(separator = ", ") { tag -> "\"$tag\"" }}]"
        }
    } else {
        encryptedData?.result ?: BunkerRequestUtils.getDataFromBunker(bunkerRequest.request)
    }
}

private const val PREVIEW_LOCAL_KEY = "460c25e682fda7832b52d1f22d3d22b3176d972f60dcdc3212ed8c92ef85065c"

private const val PREVIEW_OTHER_LOCAL_KEY = "7e7e9c42a91bfef19fa929e5fda1b72e0ebc1a4c1141673e2794234d86addf4e"

private fun previewBunkerRequest(
    request: BunkerRequest,
    signedEvent: Event? = null,
    encryptedData: ClearTextEncryptedDataKind? = null,
    localKey: String = PREVIEW_LOCAL_KEY,
    clientMetadata: BunkerClientMetadata = BunkerClientMetadata(name = "Amethyst", url = "https://amethyst.social"),
) = AmberBunkerRequest(
    request = request,
    localKey = localKey,
    relays = listOf(),
    currentAccount = "",
    nostrConnectSecret = "",
    closeApplication = false,
    name = "",
    signedEvent = signedEvent,
    encryptedData = encryptedData,
    encryptionType = EncryptionType.NIP44,
    isNostrConnectUri = false,
    clientMetadata = clientMetadata,
)

private fun previewSignRequest(id: String, content: String) = previewBunkerRequest(
    request = BunkerRequestSign(
        id = id,
        event = EventTemplate(
            createdAt = 1735689600,
            kind = 1,
            tags = arrayOf(arrayOf("t", "amber")),
            content = content,
        ),
    ),
    signedEvent = Event(
        id = "0".repeat(64),
        pubKey = PREVIEW_LOCAL_KEY,
        createdAt = 1735689600,
        kind = 1,
        tags = arrayOf(arrayOf("t", "amber")),
        content = content,
        sig = "",
    ),
)

@PreviewsLightDark
@Composable
private fun BunkerMultiEventHomeScreenPreview() {
    AmberPreview {
        BunkerMultiEventContent(
            batchRequests = listOf(
                previewBunkerRequest(
                    request = BunkerRequestConnect(
                        id = "preview-connect",
                        remoteKey = PREVIEW_LOCAL_KEY,
                    ),
                ),
                previewSignRequest("preview-sign-1", "Hello Nostr!"),
                previewSignRequest("preview-sign-2", "GM from Amber"),
                previewBunkerRequest(
                    request = BunkerRequestNip44Decrypt(
                        id = "preview-nip44-decrypt",
                        pubKey = PREVIEW_LOCAL_KEY,
                        ciphertext = "encrypted-payload",
                    ),
                    encryptedData = ClearTextEncryptedDataKind("encrypted-payload", "Hello Nostr!"),
                ),
            ),
            accountParam = previewAccount(),
            choices = BunkerGroupChoices(),
            callbacks = BunkerBatchCallbacks(onGroupApprove = { _, _ -> }, onItemApprove = { _, _ -> }),
            onConfirm = {},
            loadSavedApp = { null },
            modifier = Modifier
                .fillMaxWidth()
                .height(700.dp)
                .padding(16.dp),
        )
    }
}

@PreviewsLightDark
@Composable
private fun BunkerMultiEventHomeScreenMultipleAppsPreview() {
    AmberPreview {
        BunkerMultiEventContent(
            batchRequests = listOf(
                previewSignRequest("preview-sign-1", "Hello Nostr!"),
                previewSignRequest("preview-sign-2", "GM from Amber"),
                previewBunkerRequest(
                    request = BunkerRequestNip44Decrypt(
                        id = "preview-nip44-decrypt",
                        pubKey = PREVIEW_LOCAL_KEY,
                        ciphertext = "encrypted-payload",
                    ),
                    encryptedData = ClearTextEncryptedDataKind("encrypted-payload", "Hello Nostr!"),
                    localKey = PREVIEW_OTHER_LOCAL_KEY,
                    clientMetadata = BunkerClientMetadata(name = "Coracle", url = "https://coracle.social"),
                ),
            ),
            accountParam = previewAccount(),
            choices = BunkerGroupChoices(),
            callbacks = BunkerBatchCallbacks(onGroupApprove = { _, _ -> }, onItemApprove = { _, _ -> }),
            onConfirm = {},
            loadSavedApp = { null },
            modifier = Modifier
                .fillMaxWidth()
                .height(700.dp)
                .padding(16.dp),
        )
    }
}
