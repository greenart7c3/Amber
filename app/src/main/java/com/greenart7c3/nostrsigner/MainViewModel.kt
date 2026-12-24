package com.greenart7c3.nostrsigner

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.service.BunkerRequestUtils
import com.greenart7c3.nostrsigner.service.IntentUtils
import com.greenart7c3.nostrsigner.service.ProxyIntentHandler
import com.greenart7c3.nostrsigner.service.isWebIntent
import com.greenart7c3.nostrsigner.service.safeStringExtra
import com.greenart7c3.nostrsigner.ui.AccountStateViewModel
import com.greenart7c3.nostrsigner.ui.navigation.Route
import com.greenart7c3.nostrsigner.ui.navigation.externalRoute
import com.vitorpamplona.quartz.nip19Bech32.Nip19Parser
import com.vitorpamplona.quartz.nip19Bech32.entities.NPub
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.utils.Hex
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

data class PendingAccountSwitch(
    val npub: String,
    val route: String,
)

@Stable
class MainViewModel(application: Application) : AndroidViewModel(application) {
    val context: Context get() = getApplication()
    val pendingRoute = MutableStateFlow<String?>(null)
    val pendingAccountSwitch = MutableStateFlow<PendingAccountSwitch?>(null)

    val addedIntentIds = mutableSetOf<String>()

    val ownerId: String = UUID.randomUUID().toString()

    fun ownIntents(): List<IntentData> = IntentUtils.intents.value.filter { it.owner == ownerId }

    fun getAccount(userFromIntent: String?): String? {
        val account = try {
            savedAccount(userFromIntent) ?: requestedAccount() ?: fallbackAccount()
        } catch (e: Exception) {
            AmberLog.e(Amber.TAG, "Error getting account", e)
            fallbackAccount()
        }
        AmberLog.d(Amber.TAG, "getAccount: $account")
        return account
    }

    private fun npubOf(npubOrHexKey: String): String = if (npubOrHexKey.startsWith("npub")) npubOrHexKey else Hex.decode(npubOrHexKey).toNpub()

    private fun savedAccount(userFromIntent: String?): String? {
        if (userFromIntent.isNullOrBlank()) return null
        return npubOf(userFromIntent).takeIf { SavedAccounts.contains(context, it) }
    }

    private fun requestedAccount(): String? {
        val intentKeys = ownIntents().mapNotNull { it.event?.pubKey }.filter { it.isNotBlank() }
        val bunkerKeys = BunkerRequestUtils.getBunkerRequests().mapNotNull {
            (Nip19Parser.uriToRoute(it.currentAccount)?.entity as? NPub)?.hex
        }
        return (intentKeys + bunkerKeys).firstOrNull()?.let { Hex.decode(it).toNpub() }
    }

    private fun fallbackAccount(): String? {
        val current = SavedAccounts.current(context)
        if (current != null && SavedAccounts.contains(context, current)) return current
        return SavedAccounts.all(context).firstOrNull()?.npub
    }

    fun showBunkerRequests(accountStateViewModel: AccountStateViewModel? = null) {
        val requests =
            BunkerRequestUtils.getBunkerRequests().map {
                it.copy()
            }

        viewModelScope.launch(Dispatchers.IO) {
            if (requests.isNotEmpty()) {
                switchToRequestedAccount(getAccount(null), accountStateViewModel)
            }
        }
    }

    fun switchToRequestedAccount(
        requested: String?,
        accountStateViewModel: AccountStateViewModel?,
        route: String = Route.IncomingRequest.route,
    ) {
        val currentAccount = SavedAccounts.current(context) ?: return
        if (requested.isNullOrBlank() || requested == currentAccount) return
        val npub = npubOf(requested)
        AmberLog.d(Amber.TAG, "Switching account to $npub")
        if (SavedAccounts.contains(context, npub)) {
            accountStateViewModel?.switchUser(npub, route)
        }
    }

    fun onNewIntent(
        intent: Intent,
        callingPackage: String?,
        referrer: Uri? = null,
        handleRoute: Boolean = true,
        onProxyUnhandled: (() -> Unit)? = null,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val account = AccountStorage.load(context)
            if (account == null) {
                onProxyUnhandled?.invoke()
                return@launch
            }
            val route = externalRoute(intent.safeStringExtra("route"))
            val requestedUser = savedAccount(intent.safeStringExtra("current_user"))
            val intentData = IntentUtils.getIntentData(context, intent, callingPackage, route, account, referrer)
            if (intentData != null) {
                if (
                    !callingPackage.isNullOrBlank() &&
                    !isWebIntent(context, intent, referrer) &&
                    ProxyIntentHandler.handle(context, account, intentData, callingPackage)
                ) {
                    return@launch
                }
                if (onProxyUnhandled != null) {
                    onProxyUnhandled()
                    return@launch
                }
                IntentUtils.addAll(listOf(intentData.copy(owner = ownerId)))
                addedIntentIds.add(intentData.id)
                IntentUtils.persistNativeAppMetadata(context, account, callingPackage)
            } else if (onProxyUnhandled != null) {
                onProxyUnhandled()
                return@launch
            }
            if (handleRoute && requestedUser != null && requestedUser != SavedAccounts.current(context)) {
                pendingAccountSwitch.value = PendingAccountSwitch(requestedUser, route ?: Route.IncomingRequest.route)
            } else if (handleRoute && route != null) {
                pendingRoute.value = route
            }
        }
    }
}

fun routeBackStack(route: String): List<String> = when (route) {
    Route.UpdateSettings.route -> listOf(Route.Settings.route, Route.UpdateSettings.route)
    Route.NewApplication.route -> listOf(Route.Applications.route, Route.NewApplication.route)
    Route.Activities.route -> listOf(Route.Applications.route, Route.Activities.route)
    else -> listOf(route)
}
