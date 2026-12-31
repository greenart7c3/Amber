package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.relays.RelayHealthTracker
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.DesktopSettings
import com.greenart7c3.nostrsigner.desktop.core.LinuxSleepMonitor
import com.greenart7c3.nostrsigner.desktop.core.LocalBunkerRelay
import com.greenart7c3.nostrsigner.desktop.core.LockedConnectionIndex
import com.greenart7c3.nostrsigner.desktop.core.NetworkConnectivity
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.PasswordStore
import com.greenart7c3.nostrsigner.desktop.core.RelayConnections
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.core.StoreGenerations
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource

internal fun purgeTestAccount(npub: String) {
    AccountsStore.delete(npub)
    AmberDesktop.store(npub).deleteAllFiles()
    AmberDesktop.evictAccount(npub)
}

private class InMemoryPasswordStore : PasswordStore {
    private var value: String? = null

    override val description: String = "in-memory test store"

    override fun load(): String? = value

    override fun store(secret: String): Boolean {
        value = secret
        return true
    }

    override fun delete() {
        value = null
    }
}

class DesktopSingletonCleanupRule : ExternalResource() {
    private var accountsBefore: Set<String> = emptySet()
    private lateinit var settingsBefore: DesktopSettings
    private lateinit var lockStateBefore: PassphraseLock.Status
    private var storeForBefore: ((String) -> PasswordStore)? = null

    override fun before() {
        accountsBefore = AccountsStore.accounts.value.mapTo(mutableSetOf()) { it.npub }
        settingsBefore = SettingsStore.settings.value
        lockStateBefore = PassphraseLock.state.value
        storeForBefore = StoreGenerations.storeFor
        val generations = ConcurrentHashMap<String, PasswordStore>()
        StoreGenerations.storeFor = { context -> generations.computeIfAbsent(context) { InMemoryPasswordStore() } }
        NetworkConnectivity.clearOffline()
        RelayHealthTracker.reset()
        LinuxSleepMonitor.stop()
        RelayConnections.resetIntentionalDisconnectTime()
        AmberDesktop.client.disconnect()
    }

    override fun after() {
        try {
            PassphraseLock.state.value = lockStateBefore
            AccountsStore.accounts.value
                .map { it.npub }
                .filter { it !in accountsBefore }
                .forEach(::purgeTestAccount)
            AmberDesktop.engine.pending.value = emptyList()
            LockedConnectionIndex.clear()
            LocalBunkerRelay.invalidateApprovedSenders()
            NetworkConnectivity.clearOffline()
            RelayHealthTracker.reset()
            LinuxSleepMonitor.stop()
            RelayConnections.resetIntentionalDisconnectTime()
            runBlocking { AmberDesktop.engine.updateFilter() }
            AmberDesktop.client.disconnect()
            SettingsStore.update { settingsBefore }
        } finally {
            storeForBefore?.let { StoreGenerations.storeFor = it }
        }
    }
}
