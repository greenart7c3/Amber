package com.greenart7c3.nostrsigner.ui

import android.content.ClipData
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.common.normalizeAsciiRelayUrlOrNull
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.bunker_proxy_connect
import com.greenart7c3.nostrsigner.commonsui.bunker_proxy_connect_failed
import com.greenart7c3.nostrsigner.commonsui.bunker_proxy_connecting
import com.greenart7c3.nostrsigner.commonsui.bunker_proxy_description
import com.greenart7c3.nostrsigner.commonsui.bunker_proxy_generate_explanation
import com.greenart7c3.nostrsigner.commonsui.bunker_proxy_invalid_uri
import com.greenart7c3.nostrsigner.commonsui.bunker_proxy_no_pubkey
import com.greenart7c3.nostrsigner.commonsui.bunker_proxy_offline_unsupported
import com.greenart7c3.nostrsigner.commonsui.bunker_proxy_tab_generate
import com.greenart7c3.nostrsigner.commonsui.bunker_proxy_tab_paste_uri
import com.greenart7c3.nostrsigner.commonsui.bunker_proxy_title
import com.greenart7c3.nostrsigner.commonsui.bunker_proxy_uri_label
import com.greenart7c3.nostrsigner.commonsui.bunker_proxy_wait_for_connect
import com.greenart7c3.nostrsigner.commonsui.copy_to_clipboard
import com.greenart7c3.nostrsigner.commonsui.d_connection_string_copied
import com.greenart7c3.nostrsigner.service.RemoteBunkerPairing
import com.greenart7c3.nostrsigner.ui.components.AmberButton
import com.vitorpamplona.crypto.random.RandomInstance
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

class ProxyLoginData(
    val localKeyPair: KeyPair,
    val remotePubkeyHex: String,
    val remoteSignerPubkeyHex: String,
    val relays: List<NormalizedRelayUrl>,
    val bunkerName: String,
)

@Composable
fun BunkerProxyLoginScreen(
    onProxyLogin: suspend (ProxyLoginData) -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val tabs = listOf(Res.string.bunker_proxy_tab_paste_uri, Res.string.bunker_proxy_tab_generate)
    var tabIndex by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding)
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BunkerProxyHeader()
        if (BuildFlavorChecker.isOfflineFlavor()) {
            Text(
                text = stringResource(Res.string.bunker_proxy_offline_unsupported),
                color = MaterialTheme.colorScheme.error,
            )
            return
        }

        SecondaryTabRow(selectedTabIndex = tabIndex) {
            tabs.forEachIndexed { index, res ->
                Tab(
                    selected = tabIndex == index,
                    onClick = { tabIndex = index },
                    text = { Text(stringResource(res)) },
                )
            }
        }
        Spacer(Modifier.height(16.dp))

        when (tabIndex) {
            0 -> PasteBunkerUriTab(
                isLoading = isLoading,
                onLoadingChange = { isLoading = it },
                onProxyLogin = onProxyLogin,
                onFinish = onFinish,
            )
            else -> GenerateNostrConnectUriTab(
                isLoading = isLoading,
                onLoadingChange = { isLoading = it },
                onProxyLogin = onProxyLogin,
                onFinish = onFinish,
            )
        }

        if (isLoading) {
            Spacer(Modifier.height(16.dp))
            CenterCircularProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                text = stringResource(Res.string.bunker_proxy_connecting),
            )
        }
    }
}

@Composable
private fun BunkerProxyHeader() {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = stringResource(Res.string.bunker_proxy_title),
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(top = 16.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(Res.string.bunker_proxy_description),
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PasteBunkerUriTab(
    isLoading: Boolean,
    onLoadingChange: (Boolean) -> Unit,
    onProxyLogin: suspend (ProxyLoginData) -> Unit,
    onFinish: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var uri by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OutlinedTextField(
            modifier = Modifier.fillMaxWidth(),
            value = uri,
            onValueChange = { uri = it },
            label = { Text(stringResource(Res.string.bunker_proxy_uri_label)) },
            placeholder = { Text("bunker://...") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            singleLine = false,
        )
        errorMessage?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
        }
        Spacer(Modifier.height(16.dp))

        AmberButton(
            text = stringResource(Res.string.bunker_proxy_connect),
            enabled = !isLoading,
            onClick = {
                errorMessage = null
                onLoadingChange(true)
                scope.launch(Dispatchers.IO) {
                    val failure = connectWithBunkerUri(uri, onProxyLogin)
                    if (failure != null) {
                        errorMessage = failure
                    } else {
                        withContext(Dispatchers.Main) { onFinish() }
                    }
                    onLoadingChange(false)
                }
            },
        )
    }
}

private suspend fun connectWithBunkerUri(
    uri: String,
    onProxyLogin: suspend (ProxyLoginData) -> Unit,
): String? {
    val parsed = parseBunkerUri(uri) ?: return getString(Res.string.bunker_proxy_invalid_uri)
    val localKeyPair = KeyPair(privKey = RandomInstance.bytes(32))
    val localPubHex = localKeyPair.pubKey.toHexKey()
    val signer = NostrSignerInternal(localKeyPair)

    RemoteBunkerPairing.registerTransientAuthSigner(signer)
    RemoteBunkerPairing.registerTransientLogin(localKeyPair.privKey!!, parsed.remotePubkey)
    RemoteBunkerPairing.subscribeForLocalKey(localPubHex, parsed.relays)

    return try {
        delay(RELAY_AUTH_SETTLE_DELAY_MS)
        val connectResp = RemoteBunkerPairing.connect(
            localSigner = signer,
            remotePubkey = parsed.remotePubkey,
            relays = parsed.relays,
            secret = parsed.secret,
            permissions = "",
        )
        if (connectResp == null || !connectResp.error.isNullOrBlank()) {
            return connectResp?.error ?: getString(Res.string.bunker_proxy_connect_failed)
        }
        val pubKeyResp = RemoteBunkerPairing.getPublicKey(signer, parsed.remotePubkey, parsed.relays)
        val remoteUserPubkey = pubKeyResp?.takeIf { it.error.isNullOrBlank() }?.result?.trim()?.lowercase()
        if (remoteUserPubkey == null || !HEX_PUBKEY_REGEX.matches(remoteUserPubkey)) {
            return pubKeyResp?.error?.takeIf { it.isNotBlank() } ?: getString(Res.string.bunker_proxy_no_pubkey)
        }
        onProxyLogin(
            ProxyLoginData(
                localKeyPair = localKeyPair,
                remotePubkeyHex = remoteUserPubkey,
                remoteSignerPubkeyHex = parsed.remotePubkey,
                relays = parsed.relays,
                bunkerName = "Bunker proxy",
            ),
        )
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.message ?: getString(Res.string.bunker_proxy_connect_failed)
    } finally {
        RemoteBunkerPairing.unregisterTransientAuthSigner(signer)
        RemoteBunkerPairing.clearTransient(localPubHex)
    }
}

@Composable
private fun GenerateNostrConnectUriTab(
    isLoading: Boolean,
    onLoadingChange: (Boolean) -> Unit,
    onProxyLogin: suspend (ProxyLoginData) -> Unit,
    onFinish: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val settingsStore = LocalSettingsStore.current
    val defaultRelays = remember(settingsStore) { settingsStore.settings.defaultRelays.toList() }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val keyPair = remember { KeyPair(privKey = RandomInstance.bytes(32)) }
    val secret = remember { UUID.randomUUID().toString() }
    val nostrConnectUri = remember(keyPair, secret, defaultRelays) {
        buildNostrConnectUri(keyPair, secret, defaultRelays)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(Res.string.bunker_proxy_generate_explanation))
        Spacer(Modifier.height(16.dp))
        Text(nostrConnectUri, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(16.dp))
        QrCodeDrawer(nostrConnectUri)
        Spacer(Modifier.height(16.dp))
        AmberButton(
            text = stringResource(Res.string.copy_to_clipboard),
            onClick = {
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("", nostrConnectUri)))
                    Toast.makeText(context, getString(Res.string.d_connection_string_copied), Toast.LENGTH_SHORT).show()
                }
            },
        )
        Spacer(Modifier.height(16.dp))
        errorMessage?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp))
        }
        AmberButton(
            text = stringResource(Res.string.bunker_proxy_wait_for_connect),
            enabled = !isLoading,
            onClick = {
                errorMessage = null
                onLoadingChange(true)
                scope.launch(Dispatchers.IO) {
                    val failure = waitForBunkerConnect(keyPair, defaultRelays, secret, onProxyLogin)
                    if (failure != null) {
                        errorMessage = failure
                    } else {
                        withContext(Dispatchers.Main) { onFinish() }
                    }
                    onLoadingChange(false)
                }
            },
        )
    }
}

private suspend fun waitForBunkerConnect(
    keyPair: KeyPair,
    relays: List<NormalizedRelayUrl>,
    secret: String,
    onProxyLogin: suspend (ProxyLoginData) -> Unit,
): String? {
    val localPubHex = keyPair.pubKey.toHexKey()
    val signer = NostrSignerInternal(keyPair)
    if (relays.isEmpty()) return getString(Res.string.bunker_proxy_connect_failed)
    RemoteBunkerPairing.registerTransientAuthSigner(signer)
    return try {
        val remoteSignerPubkey = RemoteBunkerPairing.awaitInitialConnect(
            localKeyPair = keyPair,
            relays = relays,
            secret = secret,
            timeoutMs = INITIAL_CONNECT_TIMEOUT_MS,
        ) ?: return getString(Res.string.bunker_proxy_connect_failed)
        val pubKeyResp = RemoteBunkerPairing.getPublicKey(signer, remoteSignerPubkey, relays)
        val remoteUserPubkey = pubKeyResp?.takeIf { it.error.isNullOrBlank() }?.result?.trim()?.lowercase()
        if (remoteUserPubkey == null || !HEX_PUBKEY_REGEX.matches(remoteUserPubkey)) {
            return pubKeyResp?.error?.takeIf { it.isNotBlank() } ?: getString(Res.string.bunker_proxy_no_pubkey)
        }
        onProxyLogin(
            ProxyLoginData(
                localKeyPair = keyPair,
                remotePubkeyHex = remoteUserPubkey,
                remoteSignerPubkeyHex = remoteSignerPubkey.lowercase(),
                relays = relays,
                bunkerName = "Bunker proxy",
            ),
        )
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.message ?: getString(Res.string.bunker_proxy_connect_failed)
    } finally {
        RemoteBunkerPairing.unregisterTransientAuthSigner(signer)
        RemoteBunkerPairing.clearTransient(localPubHex)
    }
}

internal data class ParsedBunkerUri(
    val remotePubkey: String,
    val relays: List<NormalizedRelayUrl>,
    val secret: String,
)

internal fun parseBunkerUri(raw: String): ParsedBunkerUri? {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("bunker://")) return null
    val withoutScheme = trimmed.removePrefix("bunker://")
    val parts = withoutScheme.split("?", limit = 2)
    val remotePubkey = parts[0].trim().lowercase()
    if (!HEX_PUBKEY_REGEX.matches(remotePubkey)) return null
    val relays = mutableListOf<NormalizedRelayUrl>()
    var secret = ""
    if (parts.size == 2) {
        parts[1].split("&").forEach { kv ->
            val eq = kv.indexOf('=')
            if (eq <= 0) return@forEach
            val key = kv.substring(0, eq)
            val value = runCatching { URLDecoder.decode(kv.substring(eq + 1), "utf-8") }.getOrElse { kv.substring(eq + 1) }
            when (key) {
                "relay" -> normalizeAsciiRelayUrlOrNull(value)?.let { relays.add(it) }
                "secret" -> secret = value
            }
        }
    }
    if (relays.isEmpty()) return null
    return ParsedBunkerUri(remotePubkey, relays, secret)
}

private fun buildNostrConnectUri(
    keyPair: KeyPair,
    secret: String,
    relays: List<NormalizedRelayUrl>,
): String {
    val relayParams = relays.joinToString(separator = "&") {
        "relay=${URLEncoder.encode(it.url, "utf-8")}"
    }
    val query = listOfNotNull(
        relayParams.takeIf { it.isNotEmpty() },
        "secret=$secret",
        "name=AmberProxy",
    ).joinToString(separator = "&")
    return "nostrconnect://${keyPair.pubKey.toHexKey()}?$query"
}

private val HEX_PUBKEY_REGEX = Regex("^[0-9a-f]{64}$")
private const val RELAY_AUTH_SETTLE_DELAY_MS = 750L
private const val INITIAL_CONNECT_TIMEOUT_MS = 5 * 60 * 1000L
