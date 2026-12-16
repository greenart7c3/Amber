package com.greenart7c3.nostrsigner.service

import android.content.Context
import android.content.Intent
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ThemeMode
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KillSwitchControllerTest {
    private class FakeSettingsStore(
        initialKillSwitch: Boolean = false,
    ) : SettingsStore {
        override var settings: AmberSettings = AmberSettings(
            killSwitch = MutableStateFlow(initialKillSwitch),
        )
        override val themeMode: MutableStateFlow<ThemeMode> = MutableStateFlow(ThemeMode.SYSTEM)
    }

    @Test
    fun `toggling on updates state, saves settings, disconnects relays, and refreshes tile`() = runTest {
        val store = FakeSettingsStore(initialKillSwitch = false)
        val relayClient = mockk<RelayClient>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        val savedStates = mutableListOf<Boolean>()
        var tileRefreshes = 0
        val controller = KillSwitchController(
            settingsStore = store,
            relayClientProvider = { relayClient },
            scope = CoroutineScope(StandardTestDispatcher(testScheduler)),
            saveSettings = { _, settings -> savedStates += settings.killSwitch.value },
            requestTileRefresh = { tileRefreshes++ },
        )

        val result = controller.toggle(context)
        advanceUntilIdle()

        assertTrue(result)
        assertTrue(controller.isEnabled())
        assertTrue(store.settings.killSwitch.value)
        assertTrue(controller.updates.first())
        assertEquals(listOf(true), savedStates)
        assertEquals(1, tileRefreshes)
        verify(exactly = 1) { relayClient.disconnectIntentionally() }
        coVerify(exactly = 0) { relayClient.checkForNewRelaysAndUpdateAllFilters(any()) }
    }

    @Test
    fun `toggling off updates state, saves settings, reconnects relays, and refreshes tile`() = runTest {
        val store = FakeSettingsStore(initialKillSwitch = true)
        val relayClient = mockk<RelayClient>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        val savedStates = mutableListOf<Boolean>()
        var tileRefreshes = 0
        val controller = KillSwitchController(
            settingsStore = store,
            relayClientProvider = { relayClient },
            scope = CoroutineScope(StandardTestDispatcher(testScheduler)),
            saveSettings = { _, settings -> savedStates += settings.killSwitch.value },
            requestTileRefresh = { tileRefreshes++ },
        )

        val result = controller.toggle(context)
        advanceUntilIdle()

        assertFalse(result)
        assertFalse(controller.isEnabled())
        assertFalse(store.settings.killSwitch.value)
        assertFalse(controller.updates.first())
        assertEquals(listOf(false), savedStates)
        assertEquals(1, tileRefreshes)
        coVerify(exactly = 1) { relayClient.checkForNewRelaysAndUpdateAllFilters(shouldReconnect = true) }
        verify(exactly = 0) { relayClient.disconnectIntentionally() }
    }

    @Test
    fun `re-enabling kill switch cancels an in-flight reconnect and disconnects relays`() = runTest {
        val store = FakeSettingsStore(initialKillSwitch = true)
        val reconnectStarted = CompletableDeferred<Unit>()
        val reconnectResumed = CompletableDeferred<Unit>()
        var reconnectCompleted = false
        val relayClient = mockk<RelayClient>(relaxed = true) {
            coEvery { checkForNewRelaysAndUpdateAllFilters(shouldReconnect = true) } coAnswers {
                reconnectStarted.complete(Unit)
                reconnectResumed.await()
                reconnectCompleted = true
            }
        }
        val context = mockk<Context>(relaxed = true)
        val controller = KillSwitchController(
            settingsStore = store,
            relayClientProvider = { relayClient },
            scope = CoroutineScope(StandardTestDispatcher(testScheduler)),
            saveSettings = { _, _ -> },
            requestTileRefresh = {},
        )

        assertFalse(controller.toggle(context))
        testScheduler.runCurrent()
        assertTrue(reconnectStarted.isCompleted)

        assertTrue(controller.toggle(context))
        reconnectResumed.complete(Unit)
        advanceUntilIdle()

        assertTrue(controller.isEnabled())
        assertFalse(reconnectCompleted)
        verify(exactly = 1) { relayClient.disconnectIntentionally() }
    }

    @Test
    fun `sync follows a reloaded settings object and refreshes the tile`() = runTest {
        val store = FakeSettingsStore(initialKillSwitch = false)
        val relayClient = mockk<RelayClient>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        var tileRefreshes = 0
        val controller = KillSwitchController(
            settingsStore = store,
            relayClientProvider = { relayClient },
            scope = CoroutineScope(StandardTestDispatcher(testScheduler)),
            saveSettings = { _, _ -> },
            requestTileRefresh = { tileRefreshes++ },
        )

        store.settings = AmberSettings(killSwitch = MutableStateFlow(true))
        controller.sync(context)

        assertTrue(controller.isEnabled())
        assertTrue(controller.updates.first())
        assertEquals(1, tileRefreshes)
    }

    @Test
    fun `KillSwitchReceiver delegates through KillSwitchActions`() = runTest {
        val store = FakeSettingsStore(initialKillSwitch = false)
        val relayClient = mockk<RelayClient>(relaxed = true)
        val appContext = mockk<Context>(relaxed = true)
        val context = mockk<Context> {
            every { applicationContext } returns appContext
        }
        var refreshedContext: Context? = null
        KillSwitchActions.install(
            settingsStore = store,
            relayClientProvider = { relayClient },
            appScope = CoroutineScope(StandardTestDispatcher(testScheduler)),
            saveSettings = { _, _ -> },
            requestTileRefresh = { refreshedContext = it },
        )

        val receiver = KillSwitchReceiver::class.java.getDeclaredConstructor().newInstance()
        receiver.onReceive(context, mockk<Intent>(relaxed = true))
        advanceUntilIdle()

        assertTrue(KillSwitchActions.isEnabled())
        assertEquals(appContext, refreshedContext)
        verify(exactly = 1) { relayClient.disconnectIntentionally() }
    }

    @Test
    fun `constructing controller does not read settings before sync`() = runTest {
        val store = mockk<SettingsStore>()
        val relayClient = mockk<RelayClient>(relaxed = true)
        val controller = KillSwitchController(
            settingsStore = store,
            relayClientProvider = { relayClient },
            scope = CoroutineScope(StandardTestDispatcher(testScheduler)),
            saveSettings = { _, _ -> },
            requestTileRefresh = {},
        )

        val loadedSettings = AmberSettings(killSwitch = MutableStateFlow(true))
        every { store.settings } returns loadedSettings
        controller.syncState()

        assertTrue(controller.isEnabled())
        assertTrue(controller.updates.first())
    }
}
