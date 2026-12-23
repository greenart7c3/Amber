package com.greenart7c3.nostrsigner.service

import android.content.Context
import android.net.TrafficStats
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildConfig
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.relays.LocalRelayServer
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip19Bech32.bech32.bechToBytes

class LocalBunkerRelayServer(
    private val appContext: Context,
    private val settingsStore: SettingsStore,
    private val accountRepository: AccountRepository,
    private val relayClient: RelayClient,
) : LocalRelayServer(
    logger = object : LocalRelayServer.Logger {
        override fun d(message: String) = AmberLog.d(LocalRelayServer.TAG, message)

        override fun i(message: String) = AmberLog.i(LocalRelayServer.TAG, message)

        override fun e(message: String, throwable: Throwable?) = AmberLog.e(LocalRelayServer.TAG, message, throwable)
    },
    approvedSenders = { approvedRelaySenders(appContext, accountRepository) },
    tagThread = { if (TrafficStats.getThreadStatsTag() == -1) TrafficStats.setThreadStatsTag(APP_SOCKET_STATS_TAG) },
    isAllowed = { !BuildFlavorChecker.isOfflineFlavor() },
) {
    private val isAvailable: Boolean get() = !BuildFlavorChecker.isOfflineFlavor()

    fun port(): Int = settingsStore.settings.localBunkerPort ?: defaultPort

    fun newBunkerRelays(): List<NormalizedRelayUrl> = buildList {
        val local = if (isAvailable && settingsStore.settings.localBunkerServer) relayUrl() else null
        if (local != null) add(local)
        addAll(settingsStore.settings.defaultRelays)
    }.distinct()

    fun startIfEnabled(): NormalizedRelayUrl? {
        if (!isAvailable || !settingsStore.settings.localBunkerServer) return null
        start(port())
        return relayUrl()
    }

    suspend fun applySetting() {
        if (!isAvailable) return
        if (settingsStore.settings.localBunkerServer) start(port()) else stop()
        relayClient.resetRelayConnections("local bunker relay setting changed")
    }

    suspend fun changePort(newPort: Int): Boolean {
        if (!isAvailable) return false
        val current = RelayUrlNormalizer.normalizeOrNull("ws://127.0.0.1:${port()}/")
        val inUse = current != null &&
            SavedAccounts.all(appContext).any { account ->
                accountRepository.getDatabase(account.npub).applicationListDao().getAllRelayLists().any { current in it.relays }
            }
        if (inUse) return false
        settingsStore.settings = settingsStore.settings.copy(localBunkerPort = newPort)
        LocalPreferences.saveSettingsToEncryptedStorage(appContext, settingsStore.settings)
        restartOnNewPort()
        return true
    }

    private suspend fun restartOnNewPort() {
        stop()
        applySetting()
    }

    companion object {
        private const val BENCHMARK_PORT = 7779
        private const val APP_SOCKET_STATS_TAG = 0x0001

        val defaultPort: Int
            get() = when {
                BuildFlavorChecker.isBenchmarkFlavor() -> BENCHMARK_PORT
                BuildConfig.DEBUG -> DEBUG_PORT
                else -> DEFAULT_PORT
            }
    }
}

private fun approvedRelaySenders(context: Context, accountRepository: AccountRepository): Set<String> = buildSet {
    SavedAccounts.all(context).forEach { account ->
        runCatching { add(account.npub.bechToBytes().toHexKey()) }
        addAll(accountRepository.getDatabase(account.npub).applicationListDao().getAllKeys())
    }
    addAll(LocalKeyAccountIndex.localPubKeys())
}
