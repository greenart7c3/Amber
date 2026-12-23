package com.greenart7c3.nostrsigner.ui.actions

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.paging.compose.collectAsLazyPagingItems
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.checkNotInMainThread
import com.greenart7c3.nostrsigner.common.PrivateHosts
import com.greenart7c3.nostrsigner.commonsui.AmberIcons
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.active_relay_bunker_proxy
import com.greenart7c3.nostrsigner.commonsui.active_relays_connections_description
import com.greenart7c3.nostrsigner.commonsui.active_relays_default_description
import com.greenart7c3.nostrsigner.commonsui.add
import com.greenart7c3.nostrsigner.commonsui.could_not_connect_to_relay
import com.greenart7c3.nostrsigner.commonsui.default_relay_text
import com.greenart7c3.nostrsigner.commonsui.default_relays
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.insecure_relay_warning
import com.greenart7c3.nostrsigner.commonsui.log_repeated
import com.greenart7c3.nostrsigner.commonsui.manage_the_relays_used_for_communicating_with_external_applications
import com.greenart7c3.nostrsigner.commonsui.paste_from_clipboard
import com.greenart7c3.nostrsigner.commonsui.relay
import com.greenart7c3.nostrsigner.commonsui.relay_filter_failed
import com.greenart7c3.nostrsigner.commonsui.relay_ping
import com.greenart7c3.nostrsigner.commonsui.relay_stat_errors
import com.greenart7c3.nostrsigner.commonsui.relay_stat_failed
import com.greenart7c3.nostrsigner.commonsui.relay_stat_sent
import com.greenart7c3.nostrsigner.commonsui.relay_unavailable
import com.greenart7c3.nostrsigner.commonsui.relays_used_by_connections
import com.greenart7c3.nostrsigner.commonsui.testing_relay
import com.greenart7c3.nostrsigner.commonsui.wss
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.TimeUtils as AmberTimeUtils
import com.greenart7c3.nostrsigner.models.defaultAppRelays
import com.greenart7c3.nostrsigner.okhttp.OkHttpWebSocket
import com.greenart7c3.nostrsigner.relays.AmberListenerSingleton
import com.greenart7c3.nostrsigner.service.LocalNetworkAccess
import com.greenart7c3.nostrsigner.service.PrivateAddress
import com.greenart7c3.nostrsigner.service.TrustScoreService
import com.greenart7c3.nostrsigner.service.hasLocalNetworkPermission
import com.greenart7c3.nostrsigner.service.isRelayOnLocalNetwork
import com.greenart7c3.nostrsigner.ui.ActiveRelayItem
import com.greenart7c3.nostrsigner.ui.ActiveRelayOwner
import com.greenart7c3.nostrsigner.ui.ActiveRelaysViewModel
import com.greenart7c3.nostrsigner.ui.CenterCircularProgressIndicator
import com.greenart7c3.nostrsigner.ui.LocalAccountRepository
import com.greenart7c3.nostrsigner.ui.LocalRelayClient
import com.greenart7c3.nostrsigner.ui.LocalSettingsStore
import com.greenart7c3.nostrsigner.ui.LogsViewModel
import com.greenart7c3.nostrsigner.ui.RelayCard
import com.greenart7c3.nostrsigner.ui.ToastManager
import com.greenart7c3.nostrsigner.ui.components.AmberButton
import com.greenart7c3.nostrsigner.ui.components.SectionLabel
import com.greenart7c3.nostrsigner.ui.components.TrustScoreBadge
import com.greenart7c3.nostrsigner.ui.hasMeaningfulTrustBadge
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.client.listeners.RelayConnectionListener
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EventMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.Message
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.OkMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toRelay.Command
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebsocketBuilder
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import java.util.Base64
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun DefaultRelaysScreen(
    account: Account,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val settingsStore = LocalSettingsStore.current
    val relayClient = LocalRelayClient.current
    val accountRepository = LocalAccountRepository.current
    val scope = rememberCoroutineScope()
    val clipboardManager = LocalClipboard.current
    val state = remember { DefaultRelaysState(settingsStore.settings.defaultRelays) }

    LaunchedEffect(state.relays.toList()) {
        state.fetchMissingTrustScores(scope, settingsStore)
    }
    val actions = DefaultRelaysActions(state, context, settingsStore, relayClient, scope, savedRelays = { accountRepository.getSavedRelays(account) })

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = modifier
            .fillMaxSize(),
    ) {
        if (state.isLoading.value) {
            CenterCircularProgressIndicator(
                Modifier,
                text = stringResource(Res.string.testing_relay),
            )
        } else {
            Column(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.background)
                    .fillMaxSize(),
            ) {
                DefaultRelaysHeader(onReset = actions::reset)

                RelayAddressField(
                    text = state.relayText.value.text,
                    onTextChange = { state.relayText.value = TextFieldValue(it) },
                    onAdd = actions::add,
                    onPaste = { actions.paste(clipboardManager) },
                    modifier = Modifier
                        .fillMaxWidth(),
                )

                InsecureRelayWarning(text = state.relayText.value.text)

                DefaultRelayList(
                    relays = state.relays,
                    trustScores = state.trustScores,
                    loadingScores = state.loadingScores,
                    onRemove = actions::remove,
                    modifier = Modifier
                        .weight(1f),
                )
            }
        }
    }
}

@Stable
internal class DefaultRelaysState(initialRelays: List<NormalizedRelayUrl>) {
    val relayText = mutableStateOf(TextFieldValue(""))
    val isLoading = mutableStateOf(false)
    val relays = mutableStateListOf(*initialRelays.toTypedArray())
    val trustScores = mutableStateMapOf<String, Int?>()
    val loadingScores = mutableStateMapOf<String, Boolean>()

    fun fetchMissingTrustScores(
        scope: CoroutineScope,
        settingsStore: SettingsStore,
    ) {
        if (TrustScoreService.isEnabled(settingsStore.settings)) {
            relays.forEach { relay ->
                val url = relay.url
                if (!trustScores.containsKey(url)) {
                    loadingScores[url] = true
                    scope.launch(Dispatchers.IO) {
                        val score = TrustScoreService.getScore(url, settingsStore.settings)
                        trustScores[url] = score
                        loadingScores[url] = false
                    }
                }
            }
        }
    }
}

internal class DefaultRelaysActions(
    private val state: DefaultRelaysState,
    private val context: Context,
    private val settingsStore: SettingsStore,
    private val relayClient: RelayClient,
    private val scope: CoroutineScope,
    private val savedRelays: suspend () -> Set<NormalizedRelayUrl>,
) {
    fun reset() {
        state.relays.clear()
        state.relays.addAll(defaultAppRelays)
        save(reconnect = true)
    }

    fun add() {
        scope.launch(Dispatchers.IO) {
            onAddRelay(
                state.relayText,
                state.isLoading,
                state.relays,
                scope,
                savedRelays = savedRelays,
                factory = relayClient.factory,
                context = context,
                onDone = { save(reconnect = false) },
            )
        }
    }

    fun paste(clipboard: Clipboard) {
        scope.launch {
            val text = clipboard.getClipEntry()?.clipData?.getItemAt(0)?.text?.toString()
            if (!text.isNullOrBlank()) {
                state.relayText.value = TextFieldValue(text)
            }
        }
    }

    fun remove(
        index: Int,
        relayUrl: String,
    ) {
        state.isLoading.value = true
        state.trustScores.remove(relayUrl)
        state.loadingScores.remove(relayUrl)
        state.relays.removeAt(index)
        save(reconnect = false)
    }

    private fun save(reconnect: Boolean) {
        settingsStore.settings = settingsStore.settings.copy(
            defaultRelays = state.relays,
        )
        LocalPreferences.saveSettingsToEncryptedStorage(context, settingsStore.settings)
        scope.launch(Dispatchers.IO) {
            if (!BuildFlavorChecker.isOfflineFlavor()) {
                relayClient.checkForNewRelaysAndUpdateAllFilters()
                if (reconnect) {
                    delay(2.seconds)
                    relayClient.client.reconnect()
                }
            }
            state.isLoading.value = false
        }
    }
}

@Composable
private fun ColumnScope.DefaultRelaysHeader(onReset: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.End,
    ) {
        AmberButton(
            onClick = onReset,
            text = stringResource(Res.string.default_relay_text),
        )
    }

    Text(
        text = stringResource(Res.string.manage_the_relays_used_for_communicating_with_external_applications),
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

@Composable
private fun RelayAddressField(
    text: String,
    onTextChange: (String) -> Unit,
    onAdd: () -> Unit,
    onPaste: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        modifier = modifier,
        value = text,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Done,
        ),
        onValueChange = onTextChange,
        keyboardActions = KeyboardActions(
            onDone = { onAdd() },
        ),
        label = {
            Text(stringResource(Res.string.wss))
        },
        leadingIcon = {
            IconButton(
                onClick = onPaste,
            ) {
                Icon(
                    AmberIcons.Filled.ContentPaste,
                    contentDescription = stringResource(Res.string.paste_from_clipboard),
                )
            }
        },
        trailingIcon = {
            IconButton(
                colors = IconButtonDefaults.iconButtonColors().copy(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                onClick = onAdd,
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = stringResource(Res.string.add),
                )
            }
        },
    )
}

@Composable
private fun InsecureRelayWarning(
    text: String,
    modifier: Modifier = Modifier,
) {
    if (PrivateAddress.isInsecure(text)) {
        Text(
            text = stringResource(Res.string.insecure_relay_warning),
            color = MaterialTheme.colorScheme.error,
            modifier = modifier.padding(vertical = 8.dp),
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun DefaultRelayList(
    relays: List<NormalizedRelayUrl>,
    trustScores: Map<String, Int?>,
    loadingScores: Map<String, Boolean>,
    onRemove: (index: Int, relayUrl: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier,
    ) {
        items(relays.size) {
            val relayUrl = relays[it].url
            RelayCard(
                relay = relayUrl,
                trustScore = trustScores[relayUrl],
                isLoadingScore = loadingScores[relayUrl] == true,
                showTrustScore = hasMeaningfulTrustBadge(relayUrl),
                onClick = { onRemove(it, relayUrl) },
            )
        }
    }
}

fun onAddRelay(
    textFieldRelay: MutableState<TextFieldValue>,
    isLoading: MutableState<Boolean>,
    relays2: SnapshotStateList<NormalizedRelayUrl>,
    scope: CoroutineScope,
    savedRelays: suspend () -> Set<NormalizedRelayUrl>,
    factory: WebsocketBuilder,
    context: Context,
    shouldCheckForBunker: Boolean = true,
    onDone: () -> Unit,
) {
    checkNotInMainThread()
    if (isLoading.value) return
    val addedWSS = textFieldRelay.value.text.takeIf { it.isNotBlank() && it != "/" }?.let(::relayUrlToAdd) ?: return
    if (relays2.any { it == addedWSS }) {
        textFieldRelay.value = TextFieldValue("")
        return
    }
    isLoading.value = true
    val add = {
        if (addedWSS !in relays2) {
            relays2.add(addedWSS)
            onDone()
        }
    }

    scope.launch(Dispatchers.IO) {
        if (!shouldCheckForBunker) {
            add()
            textFieldRelay.value = TextFieldValue("")
        } else {
            var preserveInput = false
            try {
                if (addedWSS in savedRelays()) {
                    add()
                } else {
                    val outcome = probeBunkerRelay(
                        addedWSS,
                        factory,
                        context,
                        add,
                        localNetwork = defaultLocalNetworkProbePolicy(context, factory, addedWSS),
                    )
                    preserveInput = outcome == RelayProbeOutcome.PERMISSION_DENIED
                }
            } finally {
                if (!preserveInput) {
                    textFieldRelay.value = TextFieldValue("")
                }
                isLoading.value = false
            }
        }
    }
}

internal enum class RelayProbeOutcome {
    COMPLETED,
    PERMISSION_DENIED,
}

internal data class LocalNetworkProbePolicy(
    val isProxied: Boolean = false,
    val isPermissionMissing: () -> Boolean = { false },
    val isRelayOnLocalNetwork: suspend (NormalizedRelayUrl, Boolean) -> Boolean = { _, _ -> false },
    val requestPermission: suspend (String) -> Boolean = { false },
)

internal fun defaultLocalNetworkProbePolicy(
    context: Context,
    factory: WebsocketBuilder,
    relay: NormalizedRelayUrl,
): LocalNetworkProbePolicy {
    val proxied = (factory as? OkHttpWebSocket.Builder)?.isProxied?.invoke(relay) == true
    return LocalNetworkProbePolicy(
        isProxied = proxied,
        isPermissionMissing = { !hasLocalNetworkPermission(context) },
        isRelayOnLocalNetwork = { target, isProxied -> isRelayOnLocalNetwork(target, isProxied) },
        requestPermission = LocalNetworkAccess::requestInteractive,
    )
}

private data class SingleProbeResult(
    val connected: Boolean,
    val published: Boolean,
    val noFilterProblem: Boolean,
)

private suspend fun runSingleRelayProbe(
    relay: NormalizedRelayUrl,
    factory: WebsocketBuilder,
    context: Context,
    connectionTimeout: Duration,
): SingleProbeResult {
    val probe = BunkerRelayProbe(NostrClient(factory), relay, connectionTimeout)
    return try {
        val connected = probe.awaitConnection()
        val published = connected && probe.publish()
        val noFilterProblem = when {
            !connected -> true
            published -> {
                AmberListenerSingleton.clearErrorMessages()
                probe.awaitEcho()
            }
            else -> {
                AmberListenerSingleton.showErrorMessage(context)
                true
            }
        }
        SingleProbeResult(connected, published, noFilterProblem)
    } finally {
        probe.close()
    }
}

internal suspend fun probeBunkerRelay(
    relay: NormalizedRelayUrl,
    factory: WebsocketBuilder,
    context: Context,
    add: () -> Unit,
    connectionTimeout: Duration = 30.seconds,
    onOfferToAdd: (StringResource, () -> Unit) -> Unit = ::offerToAdd,
    localNetwork: LocalNetworkProbePolicy = defaultLocalNetworkProbePolicy(context, factory, relay),
): RelayProbeOutcome {
    val host = PrivateAddress.hostOf(relay.url) ?: relay.url
    var permissionRequested = false
    if (needsUpFrontLocalNetworkPermission(relay, localNetwork)) {
        permissionRequested = true
        if (!localNetwork.requestPermission(host)) return RelayProbeOutcome.PERMISSION_DENIED
    }

    var result = runSingleRelayProbe(relay, factory, context, connectionTimeout)
    if (!result.connected && !permissionRequested && needsPostFailureLocalNetworkPermission(relay, localNetwork)) {
        if (!localNetwork.requestPermission(host)) return RelayProbeOutcome.PERMISSION_DENIED
        result = runSingleRelayProbe(relay, factory, context, connectionTimeout)
    }

    when {
        !result.connected -> onOfferToAdd(Res.string.could_not_connect_to_relay, add)
        result.published && result.noFilterProblem -> add()
        !result.noFilterProblem -> onOfferToAdd(Res.string.relay_filter_failed, add)
    }
    return RelayProbeOutcome.COMPLETED
}

private fun needsUpFrontLocalNetworkPermission(
    relay: NormalizedRelayUrl,
    localNetwork: LocalNetworkProbePolicy,
): Boolean = !localNetwork.isProxied &&
    PrivateAddress.isLan(relay.url) &&
    localNetwork.isPermissionMissing()

private suspend fun needsPostFailureLocalNetworkPermission(
    relay: NormalizedRelayUrl,
    localNetwork: LocalNetworkProbePolicy,
): Boolean = !localNetwork.isProxied &&
    localNetwork.isPermissionMissing() &&
    localNetwork.isRelayOnLocalNetwork(relay, localNetwork.isProxied)

private fun offerToAdd(
    message: StringResource,
    add: () -> Unit,
) {
    ToastManager.toast(getStringBlocking(Res.string.relay), getStringBlocking(message), onAccept = add, onReject = {})
}

private class BunkerRelayProbe(
    private val client: NostrClient,
    private val relay: NormalizedRelayUrl,
    private val connectionTimeout: Duration = 30.seconds,
) {
    private val signer = NostrSignerInternal(KeyPair())
    private val encryptedContent = signer.signerSync.nip04Encrypt("Test bunker event", signer.keyPair.pubKey.toHexKey())
    private val subId = UUID.randomUUID().toString().substring(0, 4)

    @Volatile private var latestSignedRequest: Event = sign()

    private val connectionResult = CompletableDeferred<Boolean>()

    @Volatile private var echoed = false

    private val listener = object : RelayConnectionListener {
        override fun onSent(relay: IRelayClient, cmdStr: String, cmd: Command, success: Boolean) {
            if (!success) {
                AmberListenerSingleton.addErrorMessage("Failed to send event. Try again.")
            }
            super.onSent(relay, cmdStr, cmd, success)
        }

        override fun onDisconnected(relay: IRelayClient) {
            AmberLog.d(Amber.TAG, "Disconnected from ${relay.url.url}")
            super.onDisconnected(relay)
        }

        override fun onConnected(relay: IRelayClient, pingMillis: Int, compressed: Boolean) {
            connectionResult.complete(true)
            super.onConnected(relay, pingMillis, compressed)
        }

        override fun onCannotConnect(relay: IRelayClient, errorMessage: String) {
            connectionResult.complete(false)
            super.onCannotConnect(relay, errorMessage)
        }

        override suspend fun onIncomingMessage(relay: IRelayClient, msgStr: String, msg: Message) {
            if (msg is EventMessage && msg.isEcho()) echoed = true
            if (msg is OkMessage && !msg.success) {
                AmberListenerSingleton.addErrorMessage(msg.message)
            }
            super.onIncomingMessage(relay, msgStr, msg)
        }
    }

    init {
        client.addConnectionListener(listener)
        if (!client.isActive()) client.connect()
        val filter = Filter(kinds = listOf(NostrConnectEvent.KIND), tags = mapOf("p" to listOf(latestSignedRequest.pubKey)))
        client.subscribe(subId, mapOf(relay to listOf(filter)))
    }

    private fun EventMessage.isEcho(): Boolean = subId == this@BunkerRelayProbe.subId && event.kind == NostrConnectEvent.KIND && event.id == latestSignedRequest.id

    private fun sign(): Event = signer.signerSync.sign(
        TimeUtils.now(),
        NostrConnectEvent.KIND,
        arrayOf(arrayOf("p", signer.keyPair.pubKey.toHexKey())),
        encryptedContent,
    )

    suspend fun awaitConnection(): Boolean = withTimeoutOrNull(connectionTimeout) {
        connectionResult.await()
    } ?: false

    suspend fun publish(): Boolean {
        repeat(3) {
            if (client.publishAndConfirm(latestSignedRequest, setOf(relay))) return true
            delay(1.seconds)
            latestSignedRequest = sign()
        }
        return false
    }

    suspend fun awaitEcho(): Boolean {
        repeat(10) {
            if (echoed) return true
            delay(1.seconds)
        }
        return echoed
    }

    fun close() {
        client.unsubscribe(subId)
        client.removeConnectionListener(listener)
        client.close()
    }
}

fun relayUrlToAdd(url: String): NormalizedRelayUrl? = PrivateHosts.normalizeUserRelayUrl(url, PrivateAddress::hostOf)

@Composable
fun RelayLogScreen(
    paddingValues: PaddingValues,
    account: Account,
    url: String,
    modifier: Modifier = Modifier,
    viewModel: LogsViewModel = viewModel(factory = LogsViewModel.factory(LocalAccountRepository.current)),
) {
    val context = LocalContext.current
    val logs = remember(account.npub, url) { viewModel.logs(account.npub, url) }
    val lazyPagingItems = logs.collectAsLazyPagingItems()

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = paddingValues,
    ) {
        items(lazyPagingItems.itemCount) { index ->
            val log = lazyPagingItems[index]
            log?.let {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            modifier = Modifier.padding(top = 16.dp),
                            text = AmberTimeUtils.formatDateTime(context, log.time, withSeconds = true),
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            modifier = Modifier.padding(top = 4.dp),
                            text = log.type,
                            fontSize = 20.sp,
                        )
                        Text(
                            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
                            text = if (log.repeatCount > 1) stringResource(Res.string.log_repeated, log.message, log.repeatCount) else log.message,
                            fontSize = 20.sp,
                        )

                        Spacer(Modifier.weight(1f))
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ActiveRelaysScreen(
    navController: NavController,
    account: Account,
    onOpenOwner: (ActiveRelayOwner) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ActiveRelaysViewModel = viewModel(
        factory = ActiveRelaysViewModel.factory(LocalContext.current.applicationContext, LocalAccountRepository.current),
    ),
) {
    val settingsStore = LocalSettingsStore.current
    val connectedRelays by LocalRelayClient.current.client.connectedRelaysFlow().collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val trustScores = remember { mutableStateMapOf<String, Int?>() }
    val loadingScores = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(account.npub, settingsStore.settings.defaultRelays) {
        viewModel.load(settingsStore)
    }

    LaunchedEffect(uiState.defaultRelays, uiState.connectionRelays) {
        if (!BuildFlavorChecker.isOfflineFlavor() && TrustScoreService.isEnabled(settingsStore.settings)) {
            (uiState.defaultRelays + uiState.connectionRelays).forEach { item ->
                val url = item.relay.url
                if (!trustScores.containsKey(url)) {
                    loadingScores[url] = true
                    scope.launch(Dispatchers.IO) {
                        val score = TrustScoreService.getScore(url, settingsStore.settings)
                        trustScores[url] = score
                        loadingScores[url] = false
                    }
                }
            }
        }
    }

    val scoreState = RelayTrustScoreState(trustScores, loadingScores)

    Column(
        modifier = modifier
            .fillMaxSize(),
    ) {
        ActiveRelaySection(
            title = stringResource(Res.string.default_relays),
            description = stringResource(Res.string.active_relays_default_description),
            items = uiState.defaultRelays,
            connectedRelays = connectedRelays,
            hasMultipleAccounts = uiState.hasMultipleAccounts,
            scoreState = scoreState,
            navController = navController,
            onOpenOwner = onOpenOwner,
        )

        if (uiState.connectionRelays.isNotEmpty()) {
            ActiveRelaySection(
                title = stringResource(Res.string.relays_used_by_connections),
                description = stringResource(Res.string.active_relays_connections_description),
                items = uiState.connectionRelays,
                connectedRelays = connectedRelays,
                hasMultipleAccounts = uiState.hasMultipleAccounts,
                scoreState = scoreState,
                navController = navController,
                onOpenOwner = onOpenOwner,
            )
        }
    }
}

@Stable
internal class RelayTrustScoreState(
    val scores: Map<String, Int?>,
    val loading: Map<String, Boolean>,
)

@Composable
private fun ActiveRelaySection(
    title: String,
    description: String,
    items: List<ActiveRelayItem>,
    connectedRelays: Set<NormalizedRelayUrl>,
    hasMultipleAccounts: Boolean,
    scoreState: RelayTrustScoreState,
    navController: NavController,
    onOpenOwner: (ActiveRelayOwner) -> Unit,
) {
    SectionLabel(title)
    Text(
        text = description,
        fontSize = 14.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    items.forEach { item ->
        ActiveRelayRow(
            item = item,
            isConnected = item.relay in connectedRelays,
            hasMultipleAccounts = hasMultipleAccounts,
            scoreState = scoreState,
            navController = navController,
            onOpenOwner = onOpenOwner,
        )
    }
}

@Composable
private fun ActiveRelayRow(
    item: ActiveRelayItem,
    isConnected: Boolean,
    hasMultipleAccounts: Boolean,
    scoreState: RelayTrustScoreState,
    navController: NavController,
    onOpenOwner: (ActiveRelayOwner) -> Unit,
) {
    val relay = item.relay

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clickable {
                val encoded = Base64.getEncoder().encodeToString(relay.url.toByteArray())
                navController.navigate("RelayLogScreen/$encoded")
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.Center) {
            ActiveRelayNameRow(
                url = relay.url,
                isConnected = isConnected,
                trustScore = scoreState.scores[relay.url],
                isLoadingScore = scoreState.loading[relay.url] == true,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
            ActiveRelayStatusRow(
                status = activeRelayStatusText(relay, isConnected),
                isConnected = isConnected,
                bottomPadding = if (item.owners.isEmpty()) 16.dp else 4.dp,
                modifier = Modifier.fillMaxWidth(),
            )
            if (item.owners.isNotEmpty()) {
                ActiveRelayOwnersRow(
                    owners = item.owners,
                    hasMultipleAccounts = hasMultipleAccounts,
                    onOpenOwner = onOpenOwner,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun activeRelayStatusText(
    relay: NormalizedRelayUrl,
    isConnected: Boolean,
): String {
    val relayClient = LocalRelayClient.current
    val session = relayClient.stats.get(relay)
    val errors = relayClient.relayStats.get(relay).errorCounter
    val counters = buildList {
        if (session.sent > 0) add(stringResource(Res.string.relay_stat_sent, session.sent))
        if (session.failed > 0) add(stringResource(Res.string.relay_stat_failed, session.failed))
        if (errors > 0) add(stringResource(Res.string.relay_stat_errors, errors))
    }
    val connection = if (isConnected) {
        stringResource(Res.string.relay_ping, relayClient.relayStats.get(relay).pingInMs)
    } else {
        stringResource(Res.string.relay_unavailable)
    }
    return (listOf(connection) + counters).joinToString(" · ")
}

@Composable
private fun ActiveRelayOwnersRow(
    owners: List<ActiveRelayOwner>,
    hasMultipleAccounts: Boolean,
    onOpenOwner: (ActiveRelayOwner) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        owners.forEach { owner ->
            val label = if (owner.isProxy) {
                stringResource(Res.string.active_relay_bunker_proxy, owner.accountLabel)
            } else if (hasMultipleAccounts) {
                "${owner.appName} (${owner.accountLabel})"
            } else {
                owner.appName
            }
            AssistChip(
                onClick = { onOpenOwner(owner) },
                label = {
                    Text(
                        text = label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Composable
private fun ActiveRelayNameRow(
    url: String,
    isConnected: Boolean,
    trustScore: Int?,
    isLoadingScore: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            modifier = Modifier.weight(1f),
            text = url,
            fontSize = 24.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (isConnected) Color.Unspecified else Color.Gray,
        )
        if (!TrustScoreService.isExcludedFromScoring(url)) {
            TrustScoreBadge(
                score = trustScore,
                isLoading = isLoadingScore,
            )
        }
    }
}

@Composable
private fun ActiveRelayStatusRow(
    status: String,
    isConnected: Boolean,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            modifier = Modifier.padding(top = 4.dp, bottom = bottomPadding),
            text = status,
            fontSize = 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = if (isConnected) Color.Unspecified else Color.Gray,
        )
    }
}
