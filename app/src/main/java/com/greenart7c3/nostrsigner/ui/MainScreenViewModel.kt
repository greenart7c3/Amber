package com.greenart7c3.nostrsigner.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.okhttp.HttpClientManager
import com.greenart7c3.nostrsigner.routeBackStack
import com.greenart7c3.nostrsigner.service.TorManager
import com.greenart7c3.nostrsigner.ui.navigation.Route
import com.greenart7c3.nostrsigner.ui.navigation.routes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun isStaticRoute(route: String): Boolean = !route.contains('{') && routes.any { it.route == route }

internal fun needsExplicitNavigation(route: String): Boolean = !isStaticRoute(route) || routeBackStack(route).size > 1

internal fun pendingNavigationStack(route: String): List<String> = if (isStaticRoute(route)) {
    routeBackStack(route)
} else {
    listOf(Route.Applications.route, route)
}

internal fun startRoute(isExternalRequest: Boolean, pendingRoute: String?, hasRequests: Boolean): String = when {
    isExternalRequest -> Route.IncomingRequest.route
    pendingRoute != null && !needsExplicitNavigation(pendingRoute) -> pendingRoute
    pendingRoute != null -> Route.Applications.route
    hasRequests -> Route.IncomingRequest.route
    else -> Route.Applications.route
}

internal fun nextStartRoute(
    currentStart: String,
    isExternalRequest: Boolean,
    pendingRoute: String?,
    hasRequests: Boolean,
    hasConsumedStaticRoute: Boolean,
): String = when {
    isExternalRequest -> Route.IncomingRequest.route
    pendingRoute != null && !needsExplicitNavigation(pendingRoute) -> pendingRoute
    pendingRoute != null -> Route.Applications.route
    hasRequests -> Route.IncomingRequest.route
    hasConsumedStaticRoute -> currentStart
    else -> Route.Applications.route
}

class MainScreenViewModel(
    private val appContext: Context,
    private val settingsStore: SettingsStore,
    private val relayClient: RelayClient,
    private val appScope: CoroutineScope,
) : ViewModel() {
    fun useOrbot(port: Int, onDone: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            if (settingsStore.settings.torMode == TorMode.BUILTIN) {
                TorManager.stop()
            }
            LocalPreferences.updateProxy(appContext, true, port)
            relayClient.checkForNewRelaysAndUpdateAllFilters()
            withContext(Dispatchers.Main) { onDone() }
        }
    }

    fun useBuiltinTor(onDone: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            if (settingsStore.settings.torMode == TorMode.ORBOT) {
                HttpClientManager.clearProxy()
            }
            LocalPreferences.updateTorMode(appContext, TorMode.BUILTIN)
            TorManager.start(appContext, appScope)
            relayClient.checkForNewRelaysAndUpdateAllFilters()
            withContext(Dispatchers.Main) { onDone() }
        }
    }

    companion object {
        fun factory(appContext: Context, settingsStore: SettingsStore, relayClient: RelayClient, appScope: CoroutineScope): ViewModelProvider.Factory = viewModelFactory {
            initializer { MainScreenViewModel(appContext, settingsStore, relayClient, appScope) }
        }
    }
}
