package com.greenart7c3.nostrsigner.ui

import android.content.Context
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ProxyAccountMetadata
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveRelaysViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val appContext = mockk<Context>(relaxed = true)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun testAccount(name: String, proxy: ProxyAccountMetadata? = null): Account = Account(
        signer = NostrSignerInternal(KeyPair()),
        name = MutableStateFlow(name),
        picture = MutableStateFlow(""),
        signPolicy = 1,
        didBackup = true,
        scope = scope,
        keyAccessCheck = {},
        proxy = proxy,
    )

    private fun sampleApplications(
        dittoRelay: NormalizedRelayUrl,
        defaultRelay: NormalizedRelayUrl,
        expiredRelay: NormalizedRelayUrl,
    ): List<ApplicationEntity> = listOf(
        ApplicationEntity.empty().copy(key = "ditto-key", name = "Ditto", relays = listOf(dittoRelay, defaultRelay), isConnected = true),
        ApplicationEntity.empty().copy(key = "expired-key", name = "Old App", relays = listOf(expiredRelay), deleteAfter = 1L),
        ApplicationEntity.empty().copy(key = "legacy-key", name = "Legacy", relays = emptyList(), localKey = "cd".repeat(32)),
        ApplicationEntity.empty().copy(key = "nip55-key", name = "Amethyst", relays = emptyList(), localKey = ""),
    )

    @Test
    fun `load aggregates connection and proxy relays across accounts and excludes expired apps`() = runBlocking {
        val defaultRelay = NormalizedRelayUrl("wss://default.example.com")
        val dittoRelay = NormalizedRelayUrl("wss://relay.ditto.pub")
        val proxyRelay = NormalizedRelayUrl("wss://proxy.example.com")
        val expiredRelay = NormalizedRelayUrl("wss://expired.example.com")
        val fallbackRelay = NormalizedRelayUrl("wss://fallback.example.com")

        val accountA = testAccount("Alice")
        val accountB = testAccount(
            "Bob",
            proxy = ProxyAccountMetadata(
                remotePubkey = "ab".repeat(32),
                relays = listOf(proxyRelay, defaultRelay),
                bunkerName = "Home Bunker",
            ),
        )

        val daoA = mockk<ApplicationDao> {
            coEvery { getAll(accountA.hexKey) } returns sampleApplications(dittoRelay, defaultRelay, expiredRelay)
        }
        val daoB = mockk<ApplicationDao> { coEvery { getAll(accountB.hexKey) } returns emptyList() }
        val repository = mockk<AccountRepository> {
            every { daos(accountA.npub) } returns ApplicationDaos(daoA, mockk(), mockk(), mockk(), mockk(), mockk())
            every { daos(accountB.npub) } returns ApplicationDaos(daoB, mockk(), mockk(), mockk(), mockk(), mockk())
            every { getSavedRelays(accountA) } returns setOf(fallbackRelay)
            every { getSavedRelays(accountB) } returns emptySet()
        }
        val settingsStore = object : SettingsStore {
            override var settings = AmberSettings(defaultRelays = listOf(defaultRelay))
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }

        val viewModel = ActiveRelaysViewModel(appContext, repository) { listOf(accountA, accountB) }
        viewModel.load(settingsStore)

        val state = viewModel.uiState.value
        assertTrue(state.hasMultipleAccounts)
        assertEquals(listOf(defaultRelay), state.defaultRelays.map { it.relay })
        assertEquals(2, state.defaultRelays.single().owners.size)
        assertEquals(listOf(fallbackRelay, proxyRelay, dittoRelay), state.connectionRelays.map { it.relay })

        val dittoOwner = state.connectionRelays.first { it.relay == dittoRelay }.owners.single()
        assertEquals(ActiveRelayOwner(accountA.npub, "Alice", "ditto-key", "Ditto", isProxy = false), dittoOwner)

        val proxyOwner = state.connectionRelays.first { it.relay == proxyRelay }.owners.single()
        assertEquals(ActiveRelayOwner(accountB.npub, "Bob", null, "Home Bunker", isProxy = true), proxyOwner)
    }
}
