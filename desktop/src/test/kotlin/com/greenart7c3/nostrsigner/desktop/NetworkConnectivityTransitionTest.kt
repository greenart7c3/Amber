package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.LinuxSleepMonitor
import com.greenart7c3.nostrsigner.desktop.core.LockedConnectionIndex
import com.greenart7c3.nostrsigner.desktop.core.NetworkConnectivity
import com.greenart7c3.nostrsigner.desktop.core.NetworkConnectivity.RecoveryAction
import com.greenart7c3.nostrsigner.desktop.core.NetworkConnectivity.Transition
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.core.TorMode
import com.greenart7c3.nostrsigner.desktop.core.isWallClockWakeJump
import com.greenart7c3.nostrsigner.desktop.core.recoveryAction
import com.greenart7c3.nostrsigner.desktop.core.shouldSkipDuplicateWakeRecovery
import java.io.File
import java.net.ConnectException
import java.net.Socket
import java.net.SocketAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class NetworkConnectivityTransitionTest {
    @get:Rule
    val cleanup = DesktopSingletonCleanupRule()

    private val defaultProbeSocket = NetworkConnectivity.newProbeSocket

    @After
    fun tearDown() {
        NetworkConnectivity.stop()
        NetworkConnectivity.newProbeSocket = defaultProbeSocket
        LinuxSleepMonitor.systemBusAddress = null
    }

    @Test
    fun transitions() {
        val startupOnlyRecordsStateLikeAndroidsFirstOnAvailable = "the startup probe only records state, no reconnect before the boot connect path runs"
        assertEquals(startupOnlyRecordsStateLikeAndroidsFirstOnAvailable, Transition.OPENED, NetworkConnectivity.transition(wasOnline = null, nowOnline = true))
        assertEquals(startupOnlyRecordsStateLikeAndroidsFirstOnAvailable, Transition.OPENED, NetworkConnectivity.transition(wasOnline = null, nowOnline = false))
        assertEquals(Transition.ONLINE, NetworkConnectivity.transition(wasOnline = false, nowOnline = true))
        assertEquals(Transition.OFFLINE, NetworkConnectivity.transition(wasOnline = true, nowOnline = false))
        assertEquals(Transition.UNCHANGED, NetworkConnectivity.transition(wasOnline = true, nowOnline = true))
        assertEquals(Transition.UNCHANGED, NetworkConnectivity.transition(wasOnline = false, nowOnline = false))
    }

    @Test
    fun wallClockWakeJumpDetectsForwardSleepJumpsAndIgnoresNormalOrBackwardSteps() {
        assertFalse(isWallClockWakeJump(beforeMs = 1_000L, afterMs = 11_000L))
        assertFalse(isWallClockWakeJump(beforeMs = 1_000L, afterMs = 25_999L))
        assertTrue(isWallClockWakeJump(beforeMs = 1_000L, afterMs = 26_000L))
        assertTrue(isWallClockWakeJump(beforeMs = 1_000L, afterMs = 71_000L))
        assertFalse(isWallClockWakeJump(beforeMs = 50_000L, afterMs = 10_000L))
    }

    @Test
    fun recoveryActionHandlesOnlineOfflineStartupAndSleepResume() {
        assertEquals(RecoveryAction.NONE, recoveryAction(Transition.OPENED, nowOnline = true, wokeFromSleep = false))
        assertEquals(RecoveryAction.NONE, recoveryAction(Transition.OPENED, nowOnline = false, wokeFromSleep = false))
        assertEquals(RecoveryAction.RECOVER, recoveryAction(Transition.ONLINE, nowOnline = true, wokeFromSleep = false))
        assertEquals(RecoveryAction.OFFLINE, recoveryAction(Transition.OFFLINE, nowOnline = false, wokeFromSleep = false))
        assertEquals(RecoveryAction.NONE, recoveryAction(Transition.UNCHANGED, nowOnline = true, wokeFromSleep = false))
        assertEquals(RecoveryAction.NONE, recoveryAction(Transition.UNCHANGED, nowOnline = false, wokeFromSleep = false))
        assertEquals(RecoveryAction.RECOVER, recoveryAction(Transition.UNCHANGED, nowOnline = true, wokeFromSleep = true))
        assertEquals(RecoveryAction.OFFLINE, recoveryAction(Transition.UNCHANGED, nowOnline = false, wokeFromSleep = true))
    }

    @Test
    fun duplicateWakeCooldownOnlySuppressesRepeatedWakeAndNeverOnlineTransition() {
        assertFalse(shouldSkipDuplicateWakeRecovery(Transition.UNCHANGED, lastRecoveryMs = 0L, nowMs = 1_000L))
        assertTrue(shouldSkipDuplicateWakeRecovery(Transition.UNCHANGED, lastRecoveryMs = 1_000L, nowMs = 3_000L))
        assertFalse(shouldSkipDuplicateWakeRecovery(Transition.UNCHANGED, lastRecoveryMs = 1_000L, nowMs = 6_000L))
        assertFalse(shouldSkipDuplicateWakeRecovery(Transition.ONLINE, lastRecoveryMs = 1_000L, nowMs = 2_000L))
    }

    @Test
    fun offlineFlagClearsOnRecoverEvenDuringLockedColdStartAndStopDrainsWakeSignals() = runBlocking {
        assertFalse(NetworkConnectivity.isOffline)
        NetworkConnectivity.markOffline()
        assertTrue(NetworkConnectivity.isOffline)

        PassphraseLock.state.value = PassphraseLock.Status.LOCKED
        LockedConnectionIndex.clear()
        NetworkConnectivity.recoverRelays(Transition.ONLINE, lastRecoveryMs = 0L)
        assertFalse(NetworkConnectivity.isOffline)

        NetworkConnectivity.notifyWake()
        NetworkConnectivity.stop()
        assertFalse(NetworkConnectivity.drainPendingWakeSignals())
    }

    @Test
    fun isOnlineSucceedsWhenPort53IsRefusedButPort443IsReachable() {
        SettingsStore.update { it.copy(torMode = TorMode.DISABLED) }
        NetworkConnectivity.newProbeSocket = { target ->
            object : Socket() {
                override fun connect(endpoint: SocketAddress?, timeout: Int) {
                    if (target.port != 443) throw ConnectException("port 53 refused")
                }
            }
        }

        assertTrue(NetworkConnectivity.isOnline())
    }

    @Test
    fun linuxSleepMonitorAuthenticatesOwnerAndResolvesSystemBusAddress() {
        var wakes = 0
        LinuxSleepMonitor.handlePrepareForSleep(signalSource = ":1.5", active = true, expectedOwner = ":1.5") { wakes++ }
        LinuxSleepMonitor.handlePrepareForSleep(signalSource = ":1.99", active = false, expectedOwner = ":1.5") { wakes++ }
        LinuxSleepMonitor.handlePrepareForSleep(signalSource = ":1.5", active = false, expectedOwner = null) { wakes++ }
        assertEquals(0, wakes)

        LinuxSleepMonitor.handlePrepareForSleep(signalSource = ":1.5", active = false, expectedOwner = ":1.5") { wakes++ }
        assertEquals(1, wakes)

        assertEquals(
            "unix:path=/run/dbus/system_bus_socket",
            LinuxSleepMonitor.effectiveSystemBusAddress(overrideAddress = null, envAddress = "  "),
        )
        assertEquals(
            "unix:path=/custom/bus",
            LinuxSleepMonitor.effectiveSystemBusAddress(overrideAddress = null, envAddress = "unix:path=/custom/bus"),
        )
        assertEquals(
            "unix:path=/override/bus",
            LinuxSleepMonitor.effectiveSystemBusAddress(overrideAddress = "unix:path=/override/bus", envAddress = "unix:path=/custom/bus"),
        )
    }

    @Test
    fun linuxSleepMonitorHandlesMissingSystemSocketGracefullyAcrossRestarts() {
        val missingSocket = File(System.getProperty("java.io.tmpdir"), "amber-missing-login1-bus-${System.nanoTime()}.sock")
        LinuxSleepMonitor.systemBusAddress = "unix:path=${missingSocket.absolutePath}"
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            LinuxSleepMonitor.start(scope) {}
            LinuxSleepMonitor.stop()
            LinuxSleepMonitor.start(scope) {}
            LinuxSleepMonitor.stop()
        } finally {
            scope.cancel()
        }
    }
}
