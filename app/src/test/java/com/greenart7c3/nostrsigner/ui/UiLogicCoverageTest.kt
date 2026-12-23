package com.greenart7c3.nostrsigner.ui

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.os.PersistableBundle
import android.os.SystemClock
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.text.input.TextFieldValue
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupPermission
import com.greenart7c3.nostrsigner.common.backup.DecryptedBackupAccount
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.localizedBlocking
import com.greenart7c3.nostrsigner.commonsui.settings
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.service.LocalNetworkAccess
import com.greenart7c3.nostrsigner.service.LocalNetworkPermissionRequest
import com.greenart7c3.nostrsigner.service.TrustScoreService
import com.greenart7c3.nostrsigner.ui.components.BatchAccounts
import com.greenart7c3.nostrsigner.ui.components.BatchDecisionCounts
import com.greenart7c3.nostrsigner.ui.components.BatchGroupHeaderInfo
import com.greenart7c3.nostrsigner.ui.components.BatchGroupOptions
import com.greenart7c3.nostrsigner.ui.components.ConnectRequestState
import com.greenart7c3.nostrsigner.ui.components.DecryptTypeScope
import com.greenart7c3.nostrsigner.ui.components.GroupApprovalState
import com.greenart7c3.nostrsigner.ui.components.RelayAuthScope
import com.greenart7c3.nostrsigner.ui.components.RequestGroupKey
import com.greenart7c3.nostrsigner.ui.components.accountMatchesSearch
import com.greenart7c3.nostrsigner.ui.components.batchAccountNpub
import com.greenart7c3.nostrsigner.ui.components.batchAccountNpubs
import com.greenart7c3.nostrsigner.ui.components.batchableBunkerRequests
import com.greenart7c3.nostrsigner.ui.components.eventKindLabel
import com.greenart7c3.nostrsigner.ui.components.favoritesFirst
import com.greenart7c3.nostrsigner.ui.components.groupApprovalState
import com.greenart7c3.nostrsigner.ui.components.truncateForPreview
import com.greenart7c3.nostrsigner.ui.components.typedWord
import com.greenart7c3.nostrsigner.ui.components.usesAltAsEventKindLabel
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestConnect
import io.mockk.clearConstructorMockk
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import java.io.IOException
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

@OptIn(ExperimentalCoroutinesApi::class)
class UiLogicCoverageTest {
    private val keyPair = KeyPair()
    private val relay = NormalizedRelayUrl("wss://relay.example.com/")
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
            mockkStatic("com.greenart7c3.nostrsigner.commonsui.PermissionKt")
            mockkStatic(ClipData::class, PendingIntent::class, SystemClock::class)
            mockkConstructor(PersistableBundle::class, Intent::class)
            mockkObject(AccountStorage, BuildFlavorChecker, LocalNetworkAccess, TrustScoreService)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
            unmockkStatic("com.greenart7c3.nostrsigner.commonsui.PermissionKt")
            unmockkStatic(ClipData::class, PendingIntent::class, SystemClock::class)
            unmockkConstructor(PersistableBundle::class, Intent::class)
            unmockkObject(AccountStorage, BuildFlavorChecker, LocalNetworkAccess, TrustScoreService)
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        clearStaticMockk(
            Class.forName("com.greenart7c3.nostrsigner.commonsui.StringsKt").kotlin,
            Class.forName("com.greenart7c3.nostrsigner.commonsui.PermissionKt").kotlin,
            ClipData::class,
            PendingIntent::class,
            SystemClock::class,
        )
        clearConstructorMockk(PersistableBundle::class, Intent::class)
        clearMocks(AccountStorage, BuildFlavorChecker, LocalNetworkAccess, TrustScoreService, answers = true, recordedCalls = true)

        every { getStringBlocking(any(), *anyVararg()) } returns "text"
        every { any<Permission>().localizedBlocking(any()) } returns "perm"
        every { any<Permission>().localizedBlocking() } returns "perm"
        every { anyConstructed<PersistableBundle>().putBoolean(any(), any()) } just runs
        every { anyConstructed<Intent>().putExtra(any<String>(), any<ByteArray>()) } answers { self as Intent }
        every { SystemClock.elapsedRealtime() } returns 1000L
        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        every { AccountStorage.cached() } returns emptyList()
    }

    private fun waitUntil(timeoutMs: Long = 3000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun testAccount() = Account(
        signer = NostrSignerInternal(keyPair),
        name = MutableStateFlow("Alice"),
        picture = MutableStateFlow(""),
        signPolicy = 1,
        didBackup = true,
        scope = scope,
        keyAccessCheck = {},
    )

    @Test
    fun `RememberType DeleteAfterType BiometricsTimeType and EditPermission helpers work`() {
        RememberType.entries.forEach { assertEquals(it, parseRememberType(it.screenCode)) }
        assertEquals(RememberType.NEVER, parseRememberType(999))
        assertEquals(7, rememberTypeDisplayOrder.size)

        DeleteAfterType.entries.forEach { assertEquals(it, parseDeleteAfterType(it.screenCode)) }
        assertEquals(DeleteAfterType.NEVER, parseDeleteAfterType(999))
        assertEquals(0L, deleteAfterToSeconds(DeleteAfterType.NEVER))
        assertTrue(deleteAfterToSeconds(DeleteAfterType.FIVE_MINUTES) > 0L)
        assertTrue(deleteAfterToSeconds(DeleteAfterType.TEN_MINUTES) > 0L)
        assertTrue(deleteAfterToSeconds(DeleteAfterType.ONE_HOUR) > 0L)
        assertTrue(deleteAfterToSeconds(DeleteAfterType.ONE_DAY) > 0L)
        assertTrue(deleteAfterToSeconds(DeleteAfterType.ONE_WEEK) > 0L)

        BiometricsTimeType.entries.forEach { assertEquals(it, parseBiometricsTimeType(it.screenCode)) }
        assertEquals(BiometricsTimeType.EVERY_TIME, parseBiometricsTimeType(999))

        val app = PermissionsApp(key = "k", relays = listOf(relay), useSecret = true, secret = "s", localPubKey = "lp")
        assertTrue(bunkerUriOf(app, "acct").contains("bunker://lp?"))
        assertTrue(bunkerUriOf(app.copy(localPubKey = "", useSecret = false), "acct").startsWith("bunker://acct?"))

        val grants = alwaysAllowed(listOf(Permission("sign_event", 1)))
        assertEquals(1, grants.size)
        assertEquals(0, actionOption(grants[0]))
        assertEquals(1, actionOption(grants[0].copy(acceptable = false, acceptUntil = 0, rejectUntil = 100)))
        assertEquals(2, actionOption(grants[0].copy(acceptable = true, acceptUntil = 0, rejectUntil = 0)))

        var updated = grants[0]
        onSetPermission(0, RememberType.ALWAYS, grants[0]) { updated = it }
        assertTrue(updated.acceptable && updated.acceptUntil > 0L)
        onSetPermission(1, RememberType.ONE_HOUR, grants[0]) { updated = it }
        assertTrue(!updated.acceptable && updated.rejectUntil > 0L)
        onSetPermission(2, RememberType.NEVER, grants[0]) { updated = it }
        assertEquals(0L, updated.acceptUntil)

        assertTrue(permissionLabel(grants[0]).isNotEmpty())
        assertTrue(permissionLabel(grants[0].copy(type = "CONNECT", kind = null)).isNotEmpty())
        every { TrustScoreService.isExcludedFromScoring(any()) } returns false
        assertTrue(hasMeaningfulTrustBadge("wss://relay.example.com"))
    }

    @Test
    fun `SensitiveClipboard hashes clears conditionally and schedules alarm`() = runBlocking {
        val salt = ByteArray(16) { 7 }
        val hash = sensitiveClipHash(salt, "nsec1secret")
        assertTrue(shouldClearSensitiveClip(clipReadable = false, currentText = null, salt = salt, copiedHash = hash))
        assertFalse(shouldClearSensitiveClip(clipReadable = true, currentText = null, salt = salt, copiedHash = hash))
        assertTrue(shouldClearSensitiveClip(clipReadable = true, currentText = "nsec1secret", salt = salt, copiedHash = hash))
        assertFalse(shouldClearSensitiveClip(clipReadable = true, currentText = "other", salt = salt, copiedHash = hash))

        val desc = mockk<ClipDescription>(relaxed = true)
        val clip = mockk<ClipData>(relaxed = true) { every { description } returns desc }
        every { ClipData.newPlainText(any(), any()) } returns clip
        every { PendingIntent.getBroadcast(any(), any(), any(), any()) } returns mockk(relaxed = true)
        val alarm = mockk<AlarmManager>(relaxed = true)
        val clipboardMgr = mockk<ClipboardManager>(relaxed = true)
        val ctx = mockk<Context>(relaxed = true) {
            every { applicationContext } returns this
            every { getSystemService(AlarmManager::class.java) } returns alarm
            every { getSystemService(ClipboardManager::class.java) } returns clipboardMgr
        }
        val composeClip = mockk<Clipboard>(relaxed = true)
        composeClip.setSensitiveClip(ctx, "nsec1secret")
        verify { alarm.setAndAllowWhileIdle(any(), any(), any()) }

        val receiver = SensitiveClipboardClearReceiver()
        val missingIntent = mockk<Intent>(relaxed = true) { every { getByteArrayExtra(any()) } returns null }
        receiver.onReceive(ctx, missingIntent)
        val item = mockk<ClipData.Item> { every { text } returns "nsec1secret" }
        every { clip.itemCount } returns 1
        every { clip.getItemAt(0) } returns item
        every { clipboardMgr.primaryClip } returns clip
        val validIntent = mockk<Intent>(relaxed = true) {
            every { getByteArrayExtra(SensitiveClipboardClearReceiver.EXTRA_SALT) } returns salt
            every { getByteArrayExtra(SensitiveClipboardClearReceiver.EXTRA_HASH) } returns hash
        }
        receiver.onReceive(ctx, validIntent)
        verify { clipboardMgr.setPrimaryClip(any()) }
    }

    @Test
    fun `LanguageScreen ToastManager BatchAccounts PreviewText and wrappers work`() {
        val parser = mockk<XmlResourceParser>()
        var step = 0
        every { parser.eventType } answers {
            when (step) {
                0 -> XmlPullParser.START_TAG
                else -> XmlPullParser.END_DOCUMENT
            }
        }
        every { parser.name } returns "locale"
        every { parser.getAttributeValue(0) } returns "en"
        every { parser.next() } answers {
            step++
            XmlPullParser.END_DOCUMENT
        }
        val res = mockk<Resources> { every { getXml(any()) } returns parser }
        val ctx = mockk<Context> { every { resources } returns res }
        val entries = ctx.getLangPreferenceDropdownEntries()
        assertTrue(entries.containsValue("en"))

        every { res.getXml(any()) } throws object : XmlPullParserException("bad xml") {
            override fun printStackTrace() = Unit
        }
        assertEquals(0, ctx.getLocaleListFromXml().size())
        every { res.getXml(any()) } throws object : IOException("io") {
            override fun printStackTrace() = Unit
        }
        assertEquals(0, ctx.getLocaleListFromXml().size())

        val map = persistentMapOf("English" to "en", "Deutsch" to "de")
        assertEquals(1, getLanguageIndex(map, "de"))
        assertEquals(0, getLanguageIndex(map, "unknown-tag"))
        assertTrue(getLanguageIndex(map, null) >= 0)

        ToastManager.toast("T", "M")
        ToastManager.toast("T", "M", {}, {})
        ToastManager.clearToasts()
        assertEquals(Res.string.settings, ResourceToastMsg(Res.string.settings, Res.string.settings, arrayOf("a")).titleResId)

        val acc1 = testAccount()
        val acc2 = Account(NostrSignerInternal(KeyPair()), MutableStateFlow("B"), MutableStateFlow(""), 1, true, scope, keyAccessCheck = {})
        assertEquals("active", batchAccountNpub("", "active"))
        assertEquals(listOf("active", "other"), batchAccountNpubs(listOf("", "other", "active"), "active"))
        val single = BatchAccounts(acc1.npub, listOf(acc1.npub), mapOf(acc1.npub to acc1))
        assertFalse(single.isMixed)
        assertEquals(acc1, single.singleAccount)
        assertNull(single.forCard(""))
        val mixed = BatchAccounts(acc1.npub, listOf(acc1.npub, acc2.npub), mapOf(acc1.npub to acc1, acc2.npub to acc2))
        assertTrue(mixed.isMixed)
        assertNull(mixed.singleAccount)
        assertEquals(acc2, mixed.forCard(acc2.npub))

        assertEquals("short", truncateForPreview("short", 10))
        assertTrue(truncateForPreview("a".repeat(20), 10).length < 20)
        assertEquals(9050, proxyPortFor(TorMode.DISABLED, "bad"))
        assertEquals(9150, proxyPortFor(TorMode.ORBOT, "9150"))
        assertNull(proxyPortFor(TorMode.ORBOT, "abc"))

        assertNotNull(IntentWrapper(null))
        assertNotNull(NavHostControllerWrapper(mockk<NavHostController>()))
        assertNotNull(NavBackStackEntryWrapper(mockk<NavBackStackEntry>()))
        assertNotNull(AccountState.Loading)
        assertNotNull(AccountState.LoggedOff)
        assertEquals(acc1, AccountState.LoggedIn(acc1).account)
    }

    @Test
    fun `EditConfigurationState AddKeyInput and previousOfflineInstall work`() {
        val cfgState = EditConfigurationState()
        val settingsStore = object : SettingsStore {
            override var settings = AmberSettings()
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }
        coEvery { TrustScoreService.getScore(any(), any()) } returns 85
        cfgState.show(AppConfiguration("abcdef1234567890", "", false, listOf(relay), true, true, false))
        assertFalse(cfgState.closeApp)
        assertFalse(cfgState.notifyOnAutoSign)
        assertEquals(1, cfgState.relays.size)
        cfgState.loadTrustScores(scope, settingsStore)
        waitUntil { cfgState.trustScores[relay.url] == 85 }
        assertEquals(85, cfgState.trustScores[relay.url])
        cfgState.show(null)
        assertTrue(cfgState.relays.isEmpty())

        val keyInput = AddKeyInput()
        assertFalse(keyInput.canSubmit)
        keyInput.key = TextFieldValue("ncryptsec1abc")
        assertTrue(keyInput.needsPassword)
        assertFalse(keyInput.canSubmit)
        keyInput.password = TextFieldValue("pw")
        assertTrue(keyInput.canSubmit)
        keyInput.isMnemonicMode = true
        assertFalse(keyInput.canSubmit)
        keyInput.words = List(12) { "abandon" }
        assertTrue(keyInput.canSubmit)

        val pm = mockk<PackageManager>()
        val ctx = mockk<Context> {
            every { packageName } returns "com.greenart7c3.nostrsigner.offline"
            every { packageManager } returns pm
        }
        assertNull(previousOfflineInstall(ctx))
        every { BuildFlavorChecker.isOfflineFlavor() } returns true
        val offlineInfo = PackageInfo().apply { requestedPermissions = arrayOf(Manifest.permission.POST_NOTIFICATIONS) }
        @Suppress("DEPRECATION")
        every { pm.getPackageInfo("com.greenart7c3.nostrsigner", PackageManager.GET_PERMISSIONS) } returns offlineInfo
        assertEquals("com.greenart7c3.nostrsigner", previousOfflineInstall(ctx))
        @Suppress("DEPRECATION")
        every { pm.getPackageInfo("com.greenart7c3.nostrsigner", PackageManager.GET_PERMISSIONS) } throws PackageManager.NameNotFoundException()
        assertNull(previousOfflineInstall(ctx))
    }

    @Test
    fun `RecoverSelectionState and BackupSelection work`() {
        val acc = testAccount()
        val sensitiveApp = BackupApplication(
            key = "app1",
            name = "App",
            relays = emptyList(),
            url = "",
            icon = "",
            description = "",
            pubKey = acc.hexKey,
            isConnected = true,
            secret = "",
            useSecret = false,
            signPolicy = 2,
            deleteAfter = 0L,
            lastUsed = 0L,
            permissions = listOf(BackupPermission("SIGN_EVENT", 1, true, 4, Long.MAX_VALUE / 1000, 0L)),
        )
        val dec = DecryptedBackupAccount(acc.npub, acc.hexKey, keyPair.privKey!!.copyOf(), name = "A", signPolicy = 1, seedWords = null, applications = null)
        val recoverState = RecoverSelectionState(listOf(AndroidAccountRestoreItem(dec, false, listOf(sensitiveApp))), 100L)
        assertTrue(recoverState.hasSensitiveSelected())
        assertEquals(1, recoverState.buildSelections().size)
        recoverState.selectAll(false)
        assertTrue(recoverState.selectedAccounts().isEmpty())

        val backupSel = BackupSelection(listOf(sensitiveApp))
        assertTrue(backupSel.hasSelection)
        assertEquals(1, backupSel.selected().size)
        backupSel.checked[0] = false
        assertFalse(backupSel.hasSelection)
    }

    @Test
    fun `AutoSignKindPickerState LocalNetworkPromptState ConnectRequestState and NewBunkerForm work`() {
        val picker = AutoSignKindPickerState(existingKinds = setOf(1), listState = LazyListState())
        assertFalse(picker.hasSelection)
        picker.setSelected(0, true)
        assertTrue(picker.isSelected(0))
        assertTrue(picker.hasSelection)
        assertTrue(0 in picker.selectedSet())
        picker.customKindText = "1"
        assertTrue(picker.customKindInput.alreadyAdded)
        assertFalse(picker.customKindInput.canAdd)
        picker.customKindText = "31990"
        assertTrue(picker.customKindInput.canAdd)
        picker.search = "zzz-no-match"
        picker.addCustomKind()
        assertEquals(31990, picker.pendingScrollKind)
        assertEquals("", picker.search)
        assertEquals("", picker.customKindText)
        assertTrue(picker.filteredKinds.isNotEmpty())

        val promptState = LocalNetworkPromptState()
        val launcher = mockk<ManagedActivityResultLauncher<String, Boolean>>()
        val req = mockk<LocalNetworkPermissionRequest>(relaxed = true) { every { host } returns "192.168.1.5" }
        every { launcher.launch(any()) } throws IllegalStateException("no activity")
        every { LocalNetworkAccess.completeInteractive(any(), any()) } just runs
        every { LocalNetworkAccess.dismissPassivePrompt() } just runs
        promptState.launchInteractive(req, launcher)
        assertEquals("192.168.1.5", promptState.deniedHost)
        promptState.onOpenSettings()
        assertTrue(promptState.openedSettings)
        promptState.onGrant()
        assertFalse(promptState.openedSettings)
        promptState.launchPassive("10.0.0.1", launcher)
        assertEquals("10.0.0.1", promptState.deniedHost)
        promptState.clearPending()
        assertNull(promptState.pendingHost)

        val acc = testAccount()
        every { AccountStorage.cached() } returns listOf(acc)
        val connectReq = AmberBunkerRequest(
            request = BunkerRequestConnect("c1", acc.hexKey),
            localKey = "lk",
            relays = listOf(relay),
            currentAccount = acc.npub,
            nostrConnectSecret = "sec",
            closeApplication = true,
            name = "Client",
            signedEvent = null,
            encryptedData = null,
            encryptionType = EncryptionType.NIP44,
            isNostrConnectUri = true,
        )
        val connectState = ConnectRequestState(connectReq, acc, persistentListOf(Permission("sign_event", 1)), true)
        assertEquals(acc, connectState.selectedAccount)
        assertEquals("Client", connectState.appName)

        val bunkerForm = NewBunkerForm(listOf(relay))
        assertEquals(1, bunkerForm.relays.size)
        assertTrue(bunkerForm.secret.isNotBlank())
    }

    @Test
    fun `BunkerProxyUri Zapstore AccountSearch Mnemonic Favorites and Batch helpers work`() {
        val hex = keyPair.pubKey.toHexKey()
        val parsed = parseBunkerUri("bunker://$hex?relay=wss://relay.example.com&secret=sec1")
        assertNotNull(parsed)
        assertEquals(hex, parsed!!.remotePubkey)
        assertEquals("sec1", parsed.secret)
        assertNull(parseBunkerUri("https://not-a-bunker"))
        assertNull(parseBunkerUri("bunker://short?relay=wss://relay.example.com"))

        val pm = mockk<PackageManager>()
        val ctx = mockk<Context> { every { packageManager } returns pm }
        @Suppress("DEPRECATION")
        every { pm.getPackageInfo("dev.zapstore.app", 0) } returns PackageInfo()
        assertTrue(ctx.isZapstoreInstalled())
        @Suppress("DEPRECATION")
        every { pm.getPackageInfo("dev.zapstore.app", 0) } throws PackageManager.NameNotFoundException()
        assertFalse(ctx.isZapstoreInstalled())

        assertTrue(accountMatchesSearch("", "npub1abc", "Alice"))
        assertTrue(accountMatchesSearch("ali", "npub1abc", "Alice"))
        assertTrue(accountMatchesSearch("npub1", "npub1abc", "Alice"))
        assertFalse(accountMatchesSearch("zzz", "npub1abc", "Alice"))

        val acc = testAccount()
        val connectReq = AmberBunkerRequest(
            request = BunkerRequestConnect("c1", acc.hexKey),
            localKey = "lk",
            relays = listOf(relay),
            currentAccount = acc.npub,
            nostrConnectSecret = "",
            closeApplication = false,
            name = "Client",
            signedEvent = null,
            encryptedData = null,
            encryptionType = EncryptionType.NIP44,
            isNostrConnectUri = false,
        )
        assertTrue(batchableBunkerRequests(listOf(connectReq)).isEmpty())

        assertTrue(typedWord("abandon ").movesOn)
        assertEquals("abandon", typedWord("abandon ").word)
        assertFalse(typedWord("ab").movesOn)
        assertEquals(listOf("b", "a"), listOf("a", "b").favoritesFirst(setOf("b")) { it })

        assertEquals(GroupApprovalState.ALL_DENIED, groupApprovalState(0, 3))
        assertEquals(GroupApprovalState.ALL_APPROVED, groupApprovalState(3, 3))
        assertEquals(GroupApprovalState.PARTIAL, groupApprovalState(1, 3))
        assertNotNull(BatchDecisionCounts(1, 2, 3))
        assertNotNull(BatchGroupHeaderInfo("t", 1, 2, true, false))
        assertNotNull(
            BatchGroupOptions(
                RequestGroupKey(SignerType.SIGN_EVENT, 1, null),
                RememberType.NEVER,
                {},
                RelayAuthScope.SPECIFIC,
                {},
                DecryptTypeScope.ALL,
                {},
            ),
        )
        every { any<Permission>().localizedBlocking() } returns "text"
        assertTrue(usesAltAsEventKindLabel(99999, arrayOf(arrayOf("alt", "custom alt"))))
        assertEquals("custom alt", eventKindLabel(99999, arrayOf(arrayOf("alt", "custom alt"))))
    }
}
