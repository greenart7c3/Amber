package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.common.normalizeAsciiRelayUrlOrNull
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.ask
import com.greenart7c3.nostrsigner.commonsui.batch_approve_all
import com.greenart7c3.nostrsigner.commonsui.batch_deny_all
import com.greenart7c3.nostrsigner.commonsui.cancel
import com.greenart7c3.nostrsigner.commonsui.copy_to_clipboard
import com.greenart7c3.nostrsigner.commonsui.d_activity
import com.greenart7c3.nostrsigner.commonsui.d_add_an_account
import com.greenart7c3.nostrsigner.commonsui.d_connect_nostrconnect
import com.greenart7c3.nostrsigner.commonsui.d_create
import com.greenart7c3.nostrsigner.commonsui.d_create_a_new_key
import com.greenart7c3.nostrsigner.commonsui.d_create_bunker
import com.greenart7c3.nostrsigner.commonsui.d_hide_details
import com.greenart7c3.nostrsigner.commonsui.d_no_apps
import com.greenart7c3.nostrsigner.commonsui.d_no_requests_title
import com.greenart7c3.nostrsigner.commonsui.d_passphrases_no_match
import com.greenart7c3.nostrsigner.commonsui.d_set_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_show_details_inspector
import com.greenart7c3.nostrsigner.commonsui.d_sort_alphabetically
import com.greenart7c3.nostrsigner.commonsui.d_use_12_chars
import com.greenart7c3.nostrsigner.commonsui.deny
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.relays
import com.greenart7c3.nostrsigner.commonsui.remove_all_permissions
import com.greenart7c3.nostrsigner.commonsui.reset_bunker
import com.greenart7c3.nostrsigner.commonsui.restore_from_backup
import com.greenart7c3.nostrsigner.commonsui.see_details
import com.greenart7c3.nostrsigner.commonsui.show_seed_words
import com.greenart7c3.nostrsigner.desktop.Session
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.AppPermissionRecord
import com.greenart7c3.nostrsigner.desktop.core.AppRecord
import com.greenart7c3.nostrsigner.desktop.core.AppWithPermissions
import com.greenart7c3.nostrsigner.desktop.core.CrashReporter
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.EncryptedContent
import com.greenart7c3.nostrsigner.desktop.core.HistoryRecord
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.core.TRANSPORT_SOCKET
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.BitcoinTransaction
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.OutPoint
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.Psbt
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.TxIn
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.TxOut
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.setInputWitnessUtxo
import com.vitorpamplona.quartz.nipBCOnchainZaps.taproot.TaprootAddress
import com.vitorpamplona.quartz.utils.Hex
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

class DesktopScreensRenderTest {
    companion object {
        private lateinit var harness: DesktopComposeHarness

        @JvmStatic
        @BeforeClass
        fun setUpHarness() {
            harness = DesktopComposeHarness()
        }

        @JvmStatic
        @AfterClass
        fun tearDownHarness() {
            harness.close()
        }
    }

    @get:Rule
    val cleanup: RuleChain = desktopUiCleanupRule()

    private fun addTestAccounts(): Pair<DesktopAccount, DesktopAccount> = runBlocking {
        val primary = AccountManager.addAccount(KeyPair(), name = "Alice")
        val secondary = AccountManager.addAccount(KeyPair(), name = "Bob")
        primary to secondary
    }

    private fun seedSampleApp(account: DesktopAccount): AppWithPermissions {
        val appKey = "a".repeat(64)
        val app = AppWithPermissions(
            app = AppRecord(
                key = appKey,
                name = "Damus",
                relays = listOf("wss://relay.damus.io/", "wss://nos.lol/"),
                url = "https://damus.io",
                isConnected = true,
                secret = "secret-123",
                useSecret = true,
                lastUsed = 1_700_000_000L,
                localKey = generateBunkerPrivKey(),
                notifyOnAutoSign = true,
            ),
            permissions = mutableListOf(
                AppPermissionRecord("sign_event", 1, true, RememberType.ALWAYS.screenCode, Long.MAX_VALUE / 1000, 0L),
                AppPermissionRecord("sign_event", 22242, true, RememberType.ONE_HOUR.screenCode, Long.MAX_VALUE / 1000, 0L, "nos.lol"),
                AppPermissionRecord("sign_event", 22242, true, RememberType.FIVE_MINUTES.screenCode, Long.MAX_VALUE / 1000, 0L, "*"),
                AppPermissionRecord("nip44_v3_encrypt", 14, true, RememberType.ONE_DAY.screenCode, Long.MAX_VALUE / 1000, 0L),
                AppPermissionRecord("nip44_v3_decrypt", null, false, RememberType.ONE_WEEK.screenCode, 0L, Long.MAX_VALUE / 1000),
                AppPermissionRecord("get_public_key", null, true, RememberType.NEVER.screenCode, 0L, 0L),
            ),
        )
        val store = AmberDesktop.store(account.npub)
        store.upsert(app)
        store.addHistory(HistoryRecord(appKey, "sign_event", 1, 1_700_000_000L, true))
        store.addHistory(HistoryRecord(appKey, "nip44_decrypt", null, 1_700_000_100L, false))
        return app
    }

    private fun samplePsbtHex(account: DesktopAccount): String {
        val ownScript = TaprootAddress.outputKeyToScriptPubKey(TaprootAddress.tweakOutputKey(Hex.decode(account.hexKey)))
        val outScript = TaprootAddress.outputKeyToScriptPubKey(TaprootAddress.tweakOutputKey(KeyPair().pubKey))
        val tx = BitcoinTransaction(
            version = 2,
            inputs = listOf(TxIn(OutPoint("11".repeat(32), 0))),
            outputs = listOf(TxOut(60_000, outScript), TxOut(39_000, ownScript)),
            lockTime = 0,
        )
        return Psbt.fromUnsignedTx(tx).apply { setInputWitnessUtxo(0, TxOut(100_000, ownScript)) }.toHex()
    }

    private fun sampleRequest(
        account: DesktopAccount,
        id: String,
        type: SignerType,
        localKey: String = "b".repeat(64),
        kind: Int? = null,
        preview: String = "",
        result: String = "",
    ): PendingBunkerRequest = PendingBunkerRequest(
        request = BunkerRequest(id, type.name.lowercase(), arrayOf()),
        type = type,
        account = account,
        localKey = localKey,
        appName = "Nostrudel",
        appUrl = "https://nostrudel.ninja",
        relays = listOfNotNull(normalizeAsciiRelayUrlOrNull("wss://nos.lol/")),
        kind = kind,
        preview = preview,
        result = result,
        encryptedContent = EncryptedContent.classify(preview),
    )

    @Test
    fun appRendersLifecycleStatesLayoutsRoutesAndAccountMenu() {
        val (alice, _) = addTestAccounts()
        val app = seedSampleApp(alice)

        Session.loading.value = true
        harness.render { App() }

        Session.loading.value = false
        PassphraseLock.state.value = PassphraseLock.Status.LOCKED
        harness.render { App() }

        PassphraseLock.state.value = PassphraseLock.Status.DISABLED
        harness.render { App() }

        PassphraseLock.state.value = PassphraseLock.Status.UNLOCKED
        Session.ready.value = false
        harness.render { App() }

        Session.ready.value = true
        Session.account.value = null
        harness.render { App() }

        Session.account.value = alice
        Session.addingAccount.value = true
        harness.render { App() }

        Session.addingAccount.value = false
        SettingsStore.update { it.copy(darkTheme = true) }
        sidebarRoutes.forEach { route ->
            UiState.navigate(route)
            harness.render(1100, 800) { App() }
        }
        UiState.selectedApplication.value = app.app.key
        harness.render(1100, 800) { App() }
        UiState.selectedApplication.value = null

        SettingsStore.update { it.copy(darkTheme = false) }
        CrashReporter.pending.value = "RuntimeException: simulated crash"
        harness.render(740, 640) { App() }
        CrashReporter.pending.value = null

        AmberDesktop.engine.pending.value = listOf(sampleRequest(alice, "r1", SignerType.SIGN_EVENT, kind = 1, preview = """{"kind":1,"content":"hi","tags":[],"created_at":1700000000}"""))
        UiState.navigate(Route.IncomingRequest)
        harness.render(420, 600) { App() }
        harness.render(1100, 800) { App() }
        assertTrue(harness.clickText("Alice"))
        assertTrue(harness.allTexts().any { it == getStringBlocking(Res.string.d_add_an_account) })
    }

    @Test
    fun incomingRequestsScreenRendersEmptyAndSingleRequestVariants() {
        val (alice, _) = addTestAccounts()
        val existing = seedSampleApp(alice)
        val note = """{"kind":1,"content":"hello nostr","tags":[["t","amber"]],"created_at":1700000000}"""
        val auth = """{"kind":22242,"content":"","tags":[["relay","wss://nos.lol/"],["challenge","abc"]],"created_at":1700000000}"""

        harness.render { IncomingRequestsScreen() }
        assertTrue(harness.allTexts().any { it == getStringBlocking(Res.string.d_no_requests_title) })

        val signReq = sampleRequest(alice, "s1", SignerType.SIGN_EVENT, kind = 1, preview = note)
        AmberDesktop.engine.pending.value = listOf(signReq)
        harness.render(1100, 800) { IncomingRequestsScreen() }
        assertTrue(harness.clickText(getStringBlocking(Res.string.see_details), substring = true))
        UiState.detailsRequestId.value = null
        harness.render(420, 600) { IncomingRequestsScreen() }

        val authReq = sampleRequest(alice, "a1", SignerType.SIGN_EVENT, kind = 22242, preview = auth).copy(relayHost = "nos.lol")
        AmberDesktop.engine.pending.value = listOf(authReq)
        harness.render(1100, 800) { IncomingRequestsScreen() }

        val connectReq = PendingBunkerRequest(
            request = BunkerRequest("c1", "connect", arrayOf()),
            type = SignerType.CONNECT,
            account = alice,
            localKey = existing.app.key,
            appName = "Damus",
            appUrl = "https://damus.io",
            relays = listOfNotNull(normalizeAsciiRelayUrlOrNull("ws://insecure.example/")),
            requestedPermissions = listOf(Permission("sign_event", 1), Permission("nip44_decrypt", null)),
            isNostrConnectUri = true,
            allowAccountSwitch = true,
        )
        AmberDesktop.engine.pending.value = listOf(connectReq)
        harness.render(1100, 800) { IncomingRequestsScreen() }

        val socketConnect = connectReq.copy(request = BunkerRequest("c2", "connect", arrayOf()), responder = {}, socketSecretHash = "h")
        AmberDesktop.engine.pending.value = listOf(socketConnect)
        harness.render(1100, 800) { IncomingRequestsScreen() }
    }

    @Test
    fun incomingRequestsScreenRendersCryptoPsbtZapAndPlainPreviewRequests() {
        val (alice, _) = addTestAccounts()
        val v3Enc = sampleRequest(alice, "v3e", SignerType.NIP44_V3_ENCRYPT, kind = 1, preview = "secret").copy(nip44v3Scope = "dm")
        val v3Dec = sampleRequest(alice, "v3d", SignerType.NIP44_V3_DECRYPT, kind = null, preview = "secret")
        val nip04 = sampleRequest(alice, "n04", SignerType.NIP04_ENCRYPT, preview = """[["p","abc"]]""")
        val nip44 = sampleRequest(alice, "n44", SignerType.NIP44_DECRYPT, preview = """{"kind":1,"content":"dm","tags":[],"created_at":1700000000}""")
        val zap = sampleRequest(alice, "zap", SignerType.DECRYPT_ZAP_EVENT, preview = """{"kind":9734,"content":"zap","tags":[],"created_at":1700000000}""")
        val psbt = sampleRequest(alice, "psbt", SignerType.SIGN_PSBT, preview = samplePsbtHex(alice))
        val badPsbt = sampleRequest(alice, "bad", SignerType.SIGN_PSBT, preview = "not-a-psbt")
        val getPub = sampleRequest(alice, "pk", SignerType.GET_PUBLIC_KEY, preview = alice.npub)

        listOf(v3Enc, v3Dec, nip04, nip44, zap, psbt, badPsbt, getPub).forEach { req ->
            AmberDesktop.engine.pending.value = listOf(req)
            harness.render(1100, 800) { IncomingRequestsScreen() }
        }
        UiState.detailsRequestId.value = psbt.queueKey
        AmberDesktop.engine.pending.value = listOf(psbt)
        harness.render(1100, 800) { IncomingRequestsScreen() }
        UiState.detailsRequestId.value = null
    }

    @Test
    fun incomingRequestsScreenRendersBatchWorkspacesAndInspectorToggle() {
        val (alice, bob) = addTestAccounts()
        val note = """{"kind":1,"content":"batch note","tags":[["t","amber"]],"created_at":1700000000}"""
        val r1 = sampleRequest(alice, "b1", SignerType.SIGN_EVENT, localKey = "k1", kind = 1, preview = note)
        val r2 = sampleRequest(alice, "b2", SignerType.NIP44_V3_ENCRYPT, localKey = "k1", kind = 14, preview = "v3").copy(nip44v3Scope = "dm")
        val r3 = sampleRequest(bob, "b3", SignerType.GET_PUBLIC_KEY, localKey = "k2", preview = bob.npub).copy(appName = "nak", responder = {})

        AmberDesktop.engine.pending.value = listOf(r1, r2)
        BatchDecisions.seedBatch(listOf(r1, r2))
        harness.render(1100, 800) { IncomingRequestsScreen() }

        AmberDesktop.engine.pending.value = listOf(r1, r2, r3)
        BatchDecisions.seedBatch(listOf(r1, r2, r3))
        UiState.selectedRequestId.value = r3.queueKey
        harness.render(1100, 800) { IncomingRequestsScreen() }
        assertTrue(harness.clickText(getStringBlocking(Res.string.batch_deny_all)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.batch_approve_all)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_hide_details)))
        assertTrue(harness.allTexts().any { it == getStringBlocking(Res.string.d_show_details_inspector) })

        UiState.detailsRequestId.value = r1.queueKey
        harness.render(740, 380) { IncomingRequestsScreen() }
        UiState.detailsRequestId.value = null
        SettingsStore.update { it.copy(darkTheme = true) }
        harness.render(420, 600) { IncomingRequestsScreen() }
    }

    @Test
    fun applicationsScreenRendersEmptyPopulatedSortAndConnectionDialogs() {
        val (alice, _) = addTestAccounts()
        harness.render { ApplicationsScreen(account = alice, onOpenApplication = {}) }
        assertTrue(harness.allTexts().any { it == getStringBlocking(Res.string.d_no_apps) })

        seedSampleApp(alice)
        val store = AmberDesktop.store(alice.npub)
        store.upsert(AppWithPermissions(AppRecord(key = "c".repeat(64), name = "Alby", isConnected = false, transport = TRANSPORT_SOCKET)))
        harness.render { ApplicationsScreen(account = alice, onOpenApplication = {}) }
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_sort_alphabetically)))

        assertTrue(harness.clickText(getStringBlocking(Res.string.d_connect_nostrconnect)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.cancel)))

        assertTrue(harness.clickText(getStringBlocking(Res.string.d_create_bunker)))
        assertTrue(harness.setTextAt(0, "My Bunker"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_create)))
        harness.pump(4)
    }

    @Test
    fun applicationDetailScreenRendersAllTabsDialogsAndSocketVariant() {
        val (alice, _) = addTestAccounts()
        var backCalled = false
        harness.render { ApplicationDetailScreen(account = alice, appKey = "missing", onBack = { backCalled = true }) }
        assertTrue(backCalled)

        val app = seedSampleApp(alice)
        harness.render(1100, 800) { ApplicationDetailScreen(account = alice, appKey = app.app.key, onBack = {}) }
        assertTrue(harness.clickText(getStringBlocking(Res.string.reset_bunker)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.cancel)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.deny)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.ask)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.relays)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_activity)))

        val singlePermKey = "e".repeat(64)
        AmberDesktop.store(alice.npub).upsert(
            AppWithPermissions(
                app = AppRecord(key = singlePermKey, name = "SinglePerm", transport = TRANSPORT_SOCKET),
                permissions = mutableListOf(
                    AppPermissionRecord("sign_event", 1, true, RememberType.ALWAYS.screenCode, Long.MAX_VALUE / 1000, 0L),
                ),
            ),
        )
        harness.render(1100, 800) { ApplicationDetailScreen(account = alice, appKey = singlePermKey, onBack = {}) }
        assertTrue(harness.clickText(getStringBlocking(Res.string.remove_all_permissions)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.cancel)))

        val socketKey = "d".repeat(64)
        AmberDesktop.store(alice.npub).upsert(AppWithPermissions(AppRecord(key = socketKey, name = "nak", transport = TRANSPORT_SOCKET)))
        harness.render(1100, 800) { ApplicationDetailScreen(account = alice, appKey = socketKey, onBack = {}) }
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_activity)))
    }

    @Test
    fun relaysScreenRendersDefaultsLocalConnectionRelaysAndInsecureWarning() {
        val (alice, _) = addTestAccounts()
        seedSampleApp(alice)
        SettingsStore.update { it.copy(defaultRelays = listOf("wss://relay.nsec.app/", "ws://127.0.0.1:4869/")) }
        harness.render { RelaysScreen(onOpenOwner = {}) }
        assertTrue(harness.setTextAt(0, "ws://plain.example"))
        SettingsStore.update { it.copy(darkTheme = true) }
        harness.render { RelaysScreen(onOpenOwner = {}) }
    }

    @Test
    fun loginAndUnlockScreensRenderTabsSeedWordsAndPassphraseValidation() {
        harness.render { LoginScreen(hasAccounts = true, snackbarHostState = remember { SnackbarHostState() }) }
        assertTrue(harness.setTextAt(0, "ncryptsec1example"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_create_a_new_key)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.show_seed_words)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.copy_to_clipboard)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.cancel)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.restore_from_backup)))

        harness.render(420, 600) { LoginScreen(hasAccounts = false, snackbarHostState = remember { SnackbarHostState() }) }
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_create_a_new_key)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.show_seed_words)))

        harness.render(1100, 800) { UnlockScreen() }
        SettingsStore.update { it.copy(darkTheme = true) }
        harness.render(1100, 800) { UnlockScreen() }

        harness.render(1100, 800) { PassphraseSetupScreen() }
        assertTrue(harness.setTextAt(0, "short"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_set_passphrase)))
        assertTrue(harness.allTexts().any { it == getStringBlocking(Res.string.d_use_12_chars) })

        assertTrue(harness.setTextAt(0, "long-enough-passphrase"))
        assertTrue(harness.setTextAt(1, "different-passphrase"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_set_passphrase)))
        assertTrue(harness.allTexts().any { it == getStringBlocking(Res.string.d_passphrases_no_match) })
    }
}
