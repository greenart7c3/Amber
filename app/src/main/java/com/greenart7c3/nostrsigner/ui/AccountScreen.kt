package com.greenart7c3.nostrsigner.ui

import android.net.Uri
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.rememberNavController
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.keystore_error_message
import com.greenart7c3.nostrsigner.commonsui.keystore_error_title
import com.greenart7c3.nostrsigner.commonsui.no
import com.greenart7c3.nostrsigner.commonsui.ok
import com.greenart7c3.nostrsigner.commonsui.yes
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.IntentResultType
import com.greenart7c3.nostrsigner.service.IntentUtils
import com.greenart7c3.nostrsigner.service.safeStringExtra
import com.greenart7c3.nostrsigner.ui.navigation.Route
import com.greenart7c3.nostrsigner.ui.navigation.externalRoute
import com.greenart7c3.nostrsigner.ui.theme.amoledBorder
import com.greenart7c3.nostrsigner.ui.theme.outlineIfAny
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.jetbrains.compose.resources.stringResource

@Composable
fun AccountScreen(
    accountStateViewModel: AccountStateViewModel,
    intent: IntentWrapper,
    packageName: String?,
    appName: String?,
    bunkerRequests: ImmutableList<AmberBunkerRequest>,
    navController: NavHostControllerWrapper,
    intentOwner: String,
    modifier: Modifier = Modifier,
    isExternalRequest: Boolean = false,
    referrer: Uri? = null,
) {
    val accountState by accountStateViewModel.accountContent.collectAsState()
    val actions = remember(accountStateViewModel) { accountActions(accountStateViewModel) }

    KeystoreFailureWarning()

    Column(modifier) {
        Crossfade(
            targetState = accountState,
            animationSpec = tween(durationMillis = 100),
            label = "AccountScreen",
        ) { state ->
            when (state) {
                is AccountState.Loading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                is AccountState.LoggedOff -> {
                    val newNavController = rememberNavController()
                    MainLoginPage(NavHostControllerWrapper(newNavController), actions.login)
                }
                is AccountState.LoggedIn -> {
                    val restorePrompt by accountStateViewModel.restorePrompt.collectAsState()
                    val pendingRoute by accountStateViewModel.pendingRoute.collectAsState()
                    LoggedInScreen(
                        state = state,
                        pendingRoute = pendingRoute?.takeIf { it.accountNpub == state.account.npub }?.route,
                        intent = intent,
                        requests = ExternalRequestSource(packageName, appName, bunkerRequests, intentOwner, isExternalRequest, referrer),
                        navController = navController,
                        restorePrompt = restorePrompt,
                        actions = actions,
                    )
                }
            }
        }
    }
}

private suspend fun AccountStateViewModel.createAccount(setup: ConnectionSetup, seedWords: Set<String>, name: String) = newKey(setup.torMode, setup.proxyPort, setup.signPolicy, seedWords, name)

private suspend fun AccountStateViewModel.logIn(keyPair: KeyPair, setup: ConnectionSetup) = startUI(keyPair, null, setup.torMode, setup.proxyPort, setup.signPolicy)

private suspend fun AccountStateViewModel.logInProxy(data: ProxyLoginData) = startProxyUI(
    localKeyPair = data.localKeyPair,
    remotePubkeyHex = data.remotePubkeyHex,
    remoteSignerPubkeyHex = data.remoteSignerPubkeyHex,
    relays = data.relays,
    bunkerName = data.bunkerName,
)

private fun accountActions(accountStateViewModel: AccountStateViewModel) = AccountActions(
    login = LoginActions(
        onOpenFirstAccount = accountStateViewModel::openFirstImportedAccount,
        onCreate = accountStateViewModel::createAccount,
        onLogin = accountStateViewModel::logIn,
        onProxyLogin = accountStateViewModel::logInProxy,
    ),
    onSwitchAccount = accountStateViewModel::switchUser,
    onLogOff = accountStateViewModel::logOff,
    onAcceptRestore = accountStateViewModel::acceptRestore,
    onDismissRestore = accountStateViewModel::dismissRestore,
    onConsumeRoute = accountStateViewModel::consumeRoute,
)

private class ExternalRequestSource(
    val packageName: String?,
    val appName: String?,
    val bunkerRequests: ImmutableList<AmberBunkerRequest>,
    val intentOwner: String,
    val isExternalRequest: Boolean,
    val referrer: Uri?,
)

@Composable
private fun LoggedInScreen(
    state: AccountState.LoggedIn,
    pendingRoute: String?,
    intent: IntentWrapper,
    requests: ExternalRequestSource,
    navController: NavHostControllerWrapper,
    restorePrompt: RestorePromptState?,
    actions: AccountActions,
    modifier: Modifier = Modifier,
) {
    val packageName = requests.packageName
    val bunkerRequests = requests.bunkerRequests
    val intents = rememberOwnIntents(intent, requests, state.account)
    val requestsBeingParsed by IntentUtils.requestsBeingParsed.collectAsState()
    val localRoute = remember(intents, bunkerRequests, pendingRoute) {
        mutableStateOf(
            intents.firstNotNullOfOrNull { it.route } ?: if (bunkerRequests.isNotEmpty()) {
                Route.IncomingRequest.route
            } else {
                null
            } ?: pendingRoute,
        )
    }

    DisplayErrorMessages()
    MainScreen(
        account = state.account,
        requests = IncomingRequests(
            intents = intents,
            bunkerRequests = bunkerRequests,
            packageName = packageName,
            appName = requests.appName,
            isExternalRequest = requests.isExternalRequest || (intents.isEmpty() && bunkerRequests.isNotEmpty() && (packageName != null || intent.intent?.safeStringExtra("route") == Route.IncomingRequest.route)),
            isReadingRequest = requestsBeingParsed > 0,
        ),
        route = { localRoute.value },
        onConsumeRoute = {
            localRoute.value = null
            actions.onConsumeRoute(state.account.npub)
        },
        navController = navController,
        onRemoveIntentData = ::updateIntents,
        restorePrompt = restorePrompt,
        actions = actions,
        modifier = modifier,
    )
}

@Composable
private fun rememberOwnIntents(
    intent: IntentWrapper,
    requests: ExternalRequestSource,
    account: Account,
): ImmutableList<IntentData> {
    val context = LocalContext.current
    val intentOwner = requests.intentOwner
    val allIntents by IntentUtils.intents.collectAsState(initial = persistentListOf())
    val intents = remember(allIntents, intentOwner) { allIntents.filter { it.owner == intentOwner }.toImmutableList() }
    LaunchedEffect(intent) {
        intent.intent?.let {
            IntentUtils.getIntentData(
                context,
                it,
                requests.packageName,
                externalRoute(it.safeStringExtra("route")),
                account,
                requests.referrer,
            )?.let { intentData ->
                IntentUtils.addAll(listOf(intentData.copy(owner = intentOwner)))
            }
        }
    }
    return intents
}

private fun updateIntents(results: List<IntentData>, type: IntentResultType) {
    when (type) {
        IntentResultType.ADD -> {
            IntentUtils.addAll(results)
        }

        IntentResultType.REMOVE -> {
            IntentUtils.removeAll(results)
        }
    }
}

@Composable
private fun KeystoreFailureWarning() {
    val failedAccounts by LocalAccountRepository.current.keystoreFailedAccounts.collectAsState()
    var dismissed by remember { mutableStateOf(false) }

    if (failedAccounts.isNotEmpty() && !dismissed) {
        val accountList = failedAccounts.joinToString("\n") { "• ${it.take(12)}…" }
        InformationDialog(
            title = stringResource(Res.string.keystore_error_title),
            textContent = stringResource(Res.string.keystore_error_message, accountList),
            onDismiss = { dismissed = true },
        )
    }
}

@Composable
private fun DisplayErrorMessages() {
    val openDialogMsg = ToastManager.toasts.collectAsState(null)

    openDialogMsg.value?.let { obj ->
        when (obj) {
            is ResourceToastMsg ->
                if (obj.params != null) {
                    val title = stringResource(obj.titleResId)
                    val content = stringResource(obj.resourceId, *obj.params)
                    InformationDialog(
                        title,
                        content,
                        onDismiss = { ToastManager.clearToasts() },
                    )
                } else {
                    val title = stringResource(obj.titleResId)
                    val content = stringResource(obj.resourceId)
                    InformationDialog(
                        title,
                        content,
                        onDismiss = { ToastManager.clearToasts() },
                    )
                }

            is StringToastMsg ->
                InformationDialog(
                    obj.title,
                    obj.msg,
                    onDismiss = {
                        ToastManager.clearToasts()
                        obj.onDismiss()
                    },
                )
            is AcceptRejectToastMsg ->
                InformationDialog(
                    obj.title,
                    obj.msg,
                    onAccept = {
                        obj.onAccept()
                        ToastManager.clearToasts()
                    },
                    onReject = {
                        obj.onReject()
                        ToastManager.clearToasts()
                    },
                )
        }
    }
}

@Composable
fun InformationDialog(
    title: String,
    textContent: String,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    buttonColors: ButtonColors = ButtonDefaults.buttonColors(),
) {
    AlertDialog(
        modifier = Modifier.outlineIfAny(amoledBorder(), AlertDialogDefaults.shape),
        onDismissRequest = onReject,
        title = { Text(title) },
        text = { SelectionContainer { Text(textContent) } },
        dismissButton = {
            Button(
                onClick = onReject,
                colors = buttonColors,
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = null,
                        tint = Color.Black,
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = stringResource(Res.string.no),
                        color = Color.Black,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onAccept,
                colors = buttonColors,
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Done,
                        contentDescription = null,
                        tint = Color.Black,
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = stringResource(Res.string.yes),
                        color = Color.Black,
                    )
                }
            }
        },
    )
}

@Composable
fun InformationDialog(
    title: String,
    textContent: String,
    onDismiss: () -> Unit,
    buttonColors: ButtonColors = ButtonDefaults.buttonColors(),
) {
    AlertDialog(
        modifier = Modifier.outlineIfAny(amoledBorder(), AlertDialogDefaults.shape),
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { SelectionContainer { Text(textContent) } },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = buttonColors,
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Done,
                        contentDescription = null,
                        tint = Color.Black,
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = stringResource(Res.string.ok),
                        color = Color.Black,
                    )
                }
            }
        },
    )
}
