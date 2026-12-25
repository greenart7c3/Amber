package com.greenart7c3.nostrsigner.ui.components

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.text.capitalize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.eventPreview
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.connect
import com.greenart7c3.nostrsigner.commonsui.decrypt_zap_event
import com.greenart7c3.nostrsigner.commonsui.encrypt_this_list_of_tags_with
import com.greenart7c3.nostrsigner.commonsui.encrypt_this_text_with
import com.greenart7c3.nostrsigner.commonsui.encrypt_with
import com.greenart7c3.nostrsigner.commonsui.localizedBlocking
import com.greenart7c3.nostrsigner.commonsui.read_from_encrypted_content
import com.greenart7c3.nostrsigner.commonsui.read_this_list_of_tags_from_encrypted_content
import com.greenart7c3.nostrsigner.commonsui.read_this_text_from_encrypted_content
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.ClearTextEncryptedDataKind
import com.greenart7c3.nostrsigner.models.CompressionType
import com.greenart7c3.nostrsigner.models.EncryptedDataKind
import com.greenart7c3.nostrsigner.models.EventEncryptedDataKind
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.IntentResultType
import com.greenart7c3.nostrsigner.models.PrivateZapEncryptedDataKind
import com.greenart7c3.nostrsigner.models.ReturnType
import com.greenart7c3.nostrsigner.models.TagArrayEncryptedDataKind
import com.greenart7c3.nostrsigner.service.MultiEventScreenIntents
import com.greenart7c3.nostrsigner.service.isBlockedByAuthWhitelist
import com.greenart7c3.nostrsigner.ui.LocalAccountRepository
import com.greenart7c3.nostrsigner.ui.LocalAppScope
import com.greenart7c3.nostrsigner.ui.LocalPayloadStore
import com.greenart7c3.nostrsigner.ui.LocalSettingsStore
import com.greenart7c3.nostrsigner.ui.theme.AmberPreview
import com.greenart7c3.nostrsigner.ui.theme.PreviewsLightDark
import com.greenart7c3.nostrsigner.ui.theme.previewAccount
import com.vitorpamplona.quartz.nip01Core.core.Event
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import org.jetbrains.compose.resources.stringResource

@Composable
fun IntentMultiEventHomeScreen(
    intents: ImmutableList<IntentData>,
    packageName: String?,
    accountParam: Account,
    onRemoveIntentData: (List<IntentData>, IntentResultType) -> Unit,
    onLoading: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: IntentMultiEventViewModel = viewModel(
        key = "intent-multi-${accountParam.npub}-$packageName",
        factory = IntentMultiEventViewModel.factory(
            appContext = LocalContext.current.applicationContext,
            settingsStore = LocalSettingsStore.current,
            accountRepository = LocalAccountRepository.current,
            appScope = LocalAppScope.current,
            packageName = packageName,
            account = accountParam,
            payloadStore = LocalPayloadStore.current,
        ),
    ),
) {
    val activity = LocalActivity.current
    LaunchedEffect(intents) {
        viewModel.syncBatch(intents)
        viewModel.checkCertificateStatus(intents)
    }
    val certificateMismatch by viewModel.certificateMismatch.collectAsStateWithLifecycle()
    val appInfo = packageName?.let { rememberAppDisplayInfo(it) }
    val batchAccounts = rememberBatchAccounts(intents.map { it.currentAccount }, accountParam)
    val authWhitelist = LocalSettingsStore.current.settings.authWhitelist
    val counts = intentDecisionCounts(intents, authWhitelist)

    Column(modifier) {
        BatchContextHeader(
            appName = appInfo?.name ?: packageName.orEmpty(),
            packageName = packageName,
            requestCount = intents.size,
            signingAccount = batchAccounts.singleAccount,
            onApproveAll = { viewModel.setGroupApproved(intents, true) },
            onDenyAll = { viewModel.setGroupApproved(intents, false) },
            modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
        )
        if (certificateMismatch) {
            CertificateMismatchWarningCard(
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }

        IntentRequestGroups(
            intents = intents,
            batchAccounts = batchAccounts,
            choices = viewModel.choices,
            authWhitelist = authWhitelist,
            onGroupApprove = viewModel::setGroupApproved,
            onItemApprove = viewModel::setItemApproved,
            modifier = Modifier.weight(1f),
        )

        BatchConfirmFooter(
            counts = counts,
            onConfirm = { viewModel.confirm(intents, activity, onRemoveIntentData, onLoading) },
        )
    }
}

private fun intentDecisionCounts(
    intents: List<IntentData>,
    authWhitelist: List<String>,
): BatchDecisionCounts {
    var approved = 0
    var denied = 0
    var blocked = 0
    intents.forEach { intent ->
        when {
            isBlockedByAuthWhitelist(intent.event, authWhitelist) -> blocked++
            MultiEventScreenIntents.checkedStates[intent.queueKey] == true -> approved++
            else -> denied++
        }
    }
    return BatchDecisionCounts(approved = approved, denied = denied, blocked = blocked)
}

@Composable
private fun IntentRequestGroups(
    intents: ImmutableList<IntentData>,
    batchAccounts: BatchAccounts,
    choices: RequestGroupChoices,
    authWhitelist: List<String>,
    onGroupApprove: (List<IntentData>, Boolean) -> Unit,
    onItemApprove: (IntentData, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val groups = remember(intents) {
        groupRequests(intents) {
            requestGroupKey(it.type, it.event?.kind, it.encryptedData, it.nip44v3Kind)
        }
    }
    val expandedGroups = remember { mutableStateMapOf<RequestGroupKey, Boolean>() }
    val collapsible = groups.size > 1
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        groups.forEach { (groupKey, groupIntents) ->
            item(key = "group-card:${groupKey.type.name}:${groupKey.payload?.name ?: ""}:${groupKey.kind ?: ""}") {
                val expanded = !collapsible || (expandedGroups[groupKey] ?: false)
                val approvedCount = groupIntents.count {
                    !isBlockedByAuthWhitelist(it.event, authWhitelist) &&
                        MultiEventScreenIntents.checkedStates[it.queueKey] == true
                }
                BatchGroupCard(
                    header = BatchGroupHeaderInfo(
                        label = groupKey.toLabel(),
                        approvedCount = approvedCount,
                        totalCount = groupIntents.size,
                        collapsible = collapsible,
                        expanded = expanded,
                    ),
                    options = BatchGroupOptions(
                        groupKey = groupKey,
                        rememberType = choices.rememberType(groupKey),
                        onRememberTypeChange = { choices.setRememberType(groupKey, it) },
                        relayAuthScope = choices.relayAuthScope(groupKey),
                        onRelayAuthScopeChange = { choices.setRelayAuthScope(groupKey, it) },
                        decryptTypeScope = choices.decryptScope(groupKey),
                        onDecryptTypeScopeChange = { choices.setDecryptScope(groupKey, it) },
                    ),
                    onApproveChange = { approve -> onGroupApprove(groupIntents, approve) },
                    onExpandToggle = { expandedGroups[groupKey] = !(expandedGroups[groupKey] ?: false) },
                ) {
                    groupIntents.forEachIndexed { index, intent ->
                        if (index > 0 || groupKey.hasGroupOptions()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        }
                        IntentRequestCard(
                            intent = intent,
                            signingAs = batchAccounts.forCard(intent.currentAccount),
                            approved = MultiEventScreenIntents.checkedStates[intent.queueKey] == true,
                            onApproveChange = { onItemApprove(intent, it) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IntentRequestCard(
    intent: IntentData,
    signingAs: Account?,
    approved: Boolean,
    onApproveChange: (Boolean) -> Unit,
) {
    BatchRequestCard(
        type = intent.type,
        label = intentRequestLabel(intent),
        preview = intentRequestPreview(intent),
        event = intent.event,
        encryptedData = intent.encryptedData,
        signingAs = signingAs,
        approved = approved,
        onApproveChange = onApproveChange,
    )
}

@Composable
private fun intentRequestLabel(intent: IntentData): String {
    val type = intent.type
    val nip = type.toString().split("_").first()
    return when {
        type == SignerType.CONNECT -> stringResource(Res.string.connect)
        type.toString().contains("ENCRYPT") -> encryptLabel(intent.encryptedData, nip)
        type.toString().contains("DECRYPT") -> decryptLabel(intent.encryptedData, nip)
        type == SignerType.SIGN_EVENT -> intent.event!!.let { eventKindLabel(it.kind, it.tags) }
        else -> Permission(type.toString().lowercase(), null).localizedBlocking()
    }
}

@Composable
private fun encryptLabel(
    encryptedData: EncryptedDataKind?,
    nip: String,
): String = when (encryptedData) {
    is EventEncryptedDataKind -> {
        val p = Permission("sign_event", encryptedData.event.kind)
        stringResource(Res.string.encrypt_with, p.localizedBlocking(), nip)
    }
    is TagArrayEncryptedDataKind -> stringResource(Res.string.encrypt_this_list_of_tags_with, nip)
    else -> stringResource(Res.string.encrypt_this_text_with, nip)
}

@Composable
private fun decryptLabel(
    encryptedData: EncryptedDataKind?,
    nip: String,
): String = when (encryptedData) {
    is EventEncryptedDataKind -> {
        val p = Permission("sign_event", encryptedData.event.kind)
        stringResource(Res.string.read_from_encrypted_content, p.localizedBlocking(), nip)
    }
    is TagArrayEncryptedDataKind -> stringResource(Res.string.read_this_list_of_tags_from_encrypted_content, nip)
    is PrivateZapEncryptedDataKind -> stringResource(Res.string.decrypt_zap_event).capitalize(LocalLocale.current)
    else -> stringResource(Res.string.read_this_text_from_encrypted_content, nip)
}

private fun intentRequestPreview(intent: IntentData): String {
    if (intent.type == SignerType.SIGN_EVENT) {
        val event = intent.event!!
        return eventPreview(event.kind, event.content, event.tags, max = BATCH_EVENT_PREVIEW_MAX).orEmpty()
    }
    val encryptedData = intent.encryptedData
    val raw = if (intent.type.name.contains("ENCRYPT") && encryptedData is ClearTextEncryptedDataKind) {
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
        tagsCopyText(encryptedData.tagArray)
    } else {
        encryptedData?.result ?: ""
    }
    return truncateForPreview(raw)
}

private const val PREVIEW_PUBKEY = "460c25e682fda7832b52d1f22d3d22b3176d972f60dcdc3212ed8c92ef85065c"

private fun previewIntent(
    id: String,
    type: SignerType,
    data: String = "",
    event: Event? = null,
    encryptedData: ClearTextEncryptedDataKind? = null,
) = IntentData(
    data = data,
    name = "",
    type = type,
    pubKey = PREVIEW_PUBKEY,
    id = id,
    callBackUrl = null,
    compression = CompressionType.NONE,
    returnType = ReturnType.SIGNATURE,
    permissions = null,
    currentAccount = "",
    route = null,
    event = event,
    encryptedData = encryptedData,
)

private fun previewSignIntent(id: String, content: String) = previewIntent(
    id = id,
    type = SignerType.SIGN_EVENT,
    event = Event(
        id = "0".repeat(64),
        pubKey = PREVIEW_PUBKEY,
        createdAt = 1735689600,
        kind = 1,
        tags = arrayOf(arrayOf("t", "amber")),
        content = content,
        sig = "",
    ),
)

@PreviewsLightDark
@Composable
private fun IntentMultiEventHomeScreenPreview() {
    AmberPreview {
        IntentRequestGroups(
            modifier = Modifier
                .fillMaxWidth()
                .height(700.dp)
                .padding(16.dp),
            intents = persistentListOf(
                previewSignIntent("preview-sign-1", "Hello Nostr!"),
                previewSignIntent("preview-sign-2", "GM from Amber"),
                previewIntent(
                    id = "preview-nip44-decrypt",
                    type = SignerType.NIP44_DECRYPT,
                    data = "encrypted-payload",
                    encryptedData = ClearTextEncryptedDataKind("encrypted-payload", "Hello Nostr!"),
                ),
            ),
            batchAccounts = rememberBatchAccounts(listOf(""), previewAccount()),
            choices = RequestGroupChoices(),
            authWhitelist = emptyList(),
            onGroupApprove = { _, _ -> },
            onItemApprove = { _, _ -> },
        )
    }
}
