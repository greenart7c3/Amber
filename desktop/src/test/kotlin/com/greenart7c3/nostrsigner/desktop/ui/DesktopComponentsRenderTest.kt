package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.common.psbt.DecodedPsbt
import com.greenart7c3.nostrsigner.common.psbt.DecodedPsbtOutput
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.add
import com.greenart7c3.nostrsigner.commonsui.could_not_connect_to_relay
import com.greenart7c3.nostrsigner.commonsui.d_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_remember_5m
import com.greenart7c3.nostrsigner.commonsui.d_remember_never
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.relay_filter_failed
import com.greenart7c3.nostrsigner.desktop.Session
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.AppDirs
import com.greenart7c3.nostrsigner.desktop.core.AppRecord
import com.greenart7c3.nostrsigner.desktop.core.AppWithPermissions
import com.greenart7c3.nostrsigner.desktop.core.DeleteAfterType
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.EncryptedContent
import com.greenart7c3.nostrsigner.desktop.core.EncryptionScope
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.freedesktop.dbus.types.Variant
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

class DesktopComponentsRenderTest {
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

    private fun addAccount(name: String = "Tester"): DesktopAccount = runBlocking {
        AccountManager.addAccount(KeyPair(), name = name)
    }

    private fun makeRequest(
        account: DesktopAccount,
        id: String,
        type: SignerType,
        localKey: String = "key-$id",
        kind: Int? = null,
        preview: String = "",
    ): PendingBunkerRequest = PendingBunkerRequest(
        request = BunkerRequest(id, type.name.lowercase(), arrayOf()),
        type = type,
        account = account,
        localKey = localKey,
        relays = emptyList(),
        kind = kind,
        preview = preview,
        encryptedContent = EncryptedContent.classify(preview),
        responder = {},
    )

    @Test
    fun coreComponentsThemeQrAndPassphraseRenderInLightAndDark() {
        var selectedRemember = RememberType.NEVER
        var selectedPolicy = 0
        var selectedDelete = DeleteAfterType.NEVER
        var passphrase = ""

        listOf(null, false, true).forEach { theme ->
            SettingsStore.update { it.copy(darkTheme = theme) }
            harness.render {
                val scroll = rememberScrollState()
                val copyText = rememberCopyText()
                ScrollbarBox(rememberScrollbarAdapter(scroll)) {
                    Column {
                        Image(amberIconPainter(), contentDescription = "Amber")
                        AmberTabRow(selectedTabIndex = 0, titles = listOf("One", "Two"), onSelect = {})
                        AmberTabRow(selectedTabIndex = 5, titles = listOf("One"), onSelect = {})
                        AmberButton(text = "Primary", onClick = { copyText("copied") }, fillWidth = true)
                        AmberButton(text = "Disabled", onClick = {}, enabled = false, fillWidth = false)
                        AmberTextButton(text = "Text Action", onClick = { Toaster.toast("hi") })
                        AmberOutlinedButton(text = "Outlined", onClick = {}, fillWidth = true)
                        RememberTypeSelector(value = selectedRemember, onValueChange = { selectedRemember = it })
                        QrCodeImage(content = "bunker://abcdef?relay=wss://nos.lol/", size = 160.dp)
                        SignPolicySelector(selected = selectedPolicy, onSelect = { selectedPolicy = it })
                        DeleteAfterSelector(selected = selectedDelete, onSelect = { selectedDelete = it })
                        PassphraseField(label = Res.string.d_passphrase, value = passphrase, onValueChange = { passphrase = it }, autoFocus = true)
                    }
                }
            }
        }
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_remember_never), substring = true))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_remember_5m)))
        assertEquals(RememberType.FIVE_MINUTES, selectedRemember)
    }

    @Test
    fun relayListEditorAndAddAnywayDialogRenderEditableReadOnlyAndErrors() {
        var relays = listOf("wss://nos.lol/", "ws://127.0.0.1:4869/")
        harness.render { RelayListEditor(relays = emptyList(), onChange = {}, editable = true) }
        harness.render { RelayListEditor(relays = relays, onChange = { relays = it }, editable = false) }
        harness.render { RelayListEditor(relays = relays, onChange = { relays = it }, editable = true) }
        assertTrue(harness.setTextAt(0, "ws://insecure.local.example"))
        assertTrue(harness.setTextAt(0, "not a valid relay"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.add)))
        assertTrue(harness.setTextAt(0, "wss://nos.lol/"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.add)))

        harness.render { AddRelayAnywayDialog(Res.string.could_not_connect_to_relay, onConfirm = {}, onDismiss = {}) }
        harness.render { AddRelayAnywayDialog(Res.string.relay_filter_failed, onConfirm = {}, onDismiss = {}) }
    }

    @Test
    fun requestDetailsDialogRendersEventTagsTextAndPsbtVariants() {
        val account = addAccount("Alice")
        val req = makeRequest(account, "d1", SignerType.SIGN_EVENT, kind = 1, preview = "hi")

        val fullEvent = RequestDetails.OfEvent(
            DetailEvent(kind = 1, pubKey = account.hexKey, createdAt = 1_700_000_000L, content = "Hello", tags = listOf(listOf("t", "amber"))),
        )
        val minimalEvent = RequestDetails.OfEvent(
            DetailEvent(kind = 22242, pubKey = "", createdAt = 1_700_000_000L, content = "", tags = emptyList()),
        )
        val tagsDetails = RequestDetails.OfTags(listOf(listOf("p", account.hexKey), listOf("e", "11".repeat(32))))
        val textDetails = RequestDetails.OfText("Plain decrypted text payload")
        val validPsbt = RequestDetails.OfPsbt(
            decoded = DecodedPsbt(
                outputs = listOf(
                    DecodedPsbtOutput(valueSats = 50_000, address = "bc1qexample", scriptPubKeyHex = "0014abcd", isChange = false),
                    DecodedPsbtOutput(valueSats = 10_000, address = null, scriptPubKeyHex = "6a04deadbeef", isChange = false),
                    DecodedPsbtOutput(valueSats = 39_000, address = "bc1qchange", scriptPubKeyHex = "0014ef01", isChange = true),
                ),
                feeSats = 1_000,
                totalSent = 60_000,
                totalChange = 39_000,
                parseError = null,
            ),
            psbt = "70736274ff01",
        )
        val failedPsbt = RequestDetails.OfPsbt(
            decoded = DecodedPsbt(outputs = emptyList(), feeSats = null, totalSent = 0, totalChange = 0, parseError = "bad magic"),
            psbt = "deadbeef",
        )

        listOf(fullEvent, minimalEvent, tagsDetails, textDetails, validPsbt, failedPsbt).forEach { details ->
            harness.render(1100, 800) { RequestDetailsDialog(req = req, details = details, onDismiss = {}) }
        }
        harness.render(420, 600) { RequestDetailsDialog(req = req, details = fullEvent, onDismiss = {}) }
    }

    @Test
    fun accountAvatarProfileImagesAndRelayStatusWidgetRenderStates() = runBlocking {
        val named = addAccount("Charlie")
        val unnamed = addAccount("")
        harness.render {
            Column {
                AccountAvatar(named.npub, size = 32.dp)
                AccountAvatar(unnamed.npub, size = 24.dp)
                RelayStatusWidget()
            }
        }
        assertNull(ProfileImages.cached("https://example.invalid/missing.png"))
        assertNull(ProfileImages.load("ftp://example.invalid/pic.png"))

        val picUrl = "https://example.invalid/avatar-test.png"
        val badUrl = "https://example.invalid/avatar-corrupt.png"
        val avatarDir = File(AppDirs.dataDir, "avatars").apply { mkdirs() }
        val iconBytes = checkNotNull(Toaster::class.java.getResourceAsStream("/icon.png")).use { it.readAllBytes() }
        File(avatarDir, sha256Hex(picUrl)).writeBytes(iconBytes)
        File(avatarDir, sha256Hex(badUrl)).writeBytes("not-a-png".toByteArray())
        assertTrue(ProfileImages.load(picUrl) != null)
        assertNull(ProfileImages.load(badUrl))
        AccountsStore.get(named.npub)?.let { AccountsStore.upsert(it.copy(picture = picUrl)) }
        harness.render { AccountAvatar(named.npub, size = 32.dp) }

        val appKey = "f".repeat(64)
        AmberDesktop.store(named.npub).upsert(
            AppWithPermissions(
                AppRecord(
                    key = appKey,
                    name = "RelayWidgetApp",
                    relays = listOf("ws://127.0.0.1:4869/"),
                    localKey = generateBunkerPrivKey(),
                ),
            ),
        )
        AmberDesktop.engine.updateFilter()
        AmberDesktop.client.disconnect()
        harness.render { RelayStatusWidget() }
        assertTrue(harness.allTexts().any { it.contains("/1") })
    }

    private fun sha256Hex(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray())
        .joinToString("") { "%02x".format(it) }

    @OptIn(InternalComposeUiApi::class)
    private fun keyEvent(
        key: Key,
        type: KeyEventType = KeyEventType.KeyDown,
        ctrl: Boolean = false,
        shift: Boolean = false,
    ): KeyEvent = KeyEvent(
        key = key,
        type = type,
        isCtrlPressed = ctrl && !isMacOs,
        isMetaPressed = ctrl && isMacOs,
        isShiftPressed = shift,
    )

    @Test
    fun ctrlShortcutsNavigateRoutesAndControlWindow() {
        val alice = addAccount("Alice")
        Session.account.value = alice
        var hidden = false
        var quit = false

        assertTrue(shortcutLabel("1").contains("1"))
        assertTrue(shortcutLabel("↵", shift = true).contains("↵"))
        assertFalse(handleShortcut(keyEvent(Key.One, type = KeyEventType.KeyUp), { hidden = true }, { quit = true }))

        UiState.selectedApplication.value = "app-1"
        assertTrue(handleShortcut(keyEvent(Key.Escape), {}, {}))
        assertNull(UiState.selectedApplication.value)

        assertTrue(handleShortcut(keyEvent(Key.One, ctrl = true), {}, {}))
        assertEquals(Route.IncomingRequest, UiState.currentRoute.value)
        assertTrue(handleShortcut(keyEvent(Key.Two, ctrl = true), {}, {}))
        assertEquals(Route.Applications, UiState.currentRoute.value)
        assertTrue(handleShortcut(keyEvent(Key.Three, ctrl = true), {}, {}))
        assertEquals(Route.Relays, UiState.currentRoute.value)
        assertTrue(handleShortcut(keyEvent(Key.Four, ctrl = true), {}, {}))
        assertEquals(Route.Settings, UiState.currentRoute.value)
        assertTrue(handleShortcut(keyEvent(Key.M, ctrl = true), { hidden = true }, { quit = true }))
        assertTrue(hidden)
        assertTrue(handleShortcut(keyEvent(Key.Q, ctrl = true), { hidden = true }, { quit = true }))
        assertTrue(quit)
        assertFalse(handleShortcut(keyEvent(Key.Z, ctrl = true), {}, {}))
    }

    @Test
    fun requestShortcutsControlConnectBatchAndPruneState() {
        val alice = addAccount("Alice")
        val bob = addAccount("Bob")
        Session.account.value = alice

        val connect = makeRequest(alice, "c1", SignerType.CONNECT).copy(
            requestedPermissions = listOf(Permission("sign_event", 1)),
            allowAccountSwitch = true,
        )
        AmberDesktop.engine.pending.value = listOf(connect)
        UiState.navigate(Route.IncomingRequest)
        UiState.selectedRequestId.value = connect.queueKey

        assertTrue(handleShortcut(keyEvent(Key.One), {}, {}))
        assertEquals(0, RequestChoices.connectChoiceFor(connect).signPolicy)
        assertTrue(handleShortcut(keyEvent(Key.Two), {}, {}))
        assertEquals(1, RequestChoices.connectChoiceFor(connect).signPolicy)
        assertTrue(handleShortcut(keyEvent(Key.Three), {}, {}))
        assertEquals(2, RequestChoices.connectChoiceFor(connect).signPolicy)
        assertTrue(handleShortcut(keyEvent(Key.A), {}, {}))
        assertEquals(bob.npub, RequestChoices.connectChoiceFor(connect).accountNpub)
        assertTrue(handleShortcut(keyEvent(Key.DirectionRight), {}, {}))
        assertEquals(DeleteAfterType.FIVE_MINUTES, RequestChoices.connectChoiceFor(connect).deleteAfter)
        assertTrue(handleShortcut(keyEvent(Key.DirectionLeft), {}, {}))
        assertEquals(DeleteAfterType.NEVER, RequestChoices.connectChoiceFor(connect).deleteAfter)
        assertTrue(handleShortcut(keyEvent(Key.Enter, ctrl = true), {}, {}))

        val r1 = makeRequest(alice, "r1", SignerType.NIP44_DECRYPT, preview = "hello")
        val r2 = makeRequest(alice, "r2", SignerType.SIGN_EVENT, kind = 1, preview = """{"kind":1,"content":"hi","tags":[],"created_at":1700000000}""")
        AmberDesktop.engine.pending.value = listOf(r1, r2)
        BatchDecisions.seedBatch(listOf(r1, r2))
        UiState.selectedRequestId.value = r1.queueKey
        assertTrue(handleShortcut(keyEvent(Key.S), {}, {}))
        assertEquals(EncryptionScope.SPECIFIC, RequestChoices.scopeChoiceFor(r1))
        assertTrue(handleShortcut(keyEvent(Key.D), {}, {}))
        assertEquals(r1.queueKey, UiState.detailsRequestId.value)
        UiState.detailsRequestId.value = null
        assertTrue(handleShortcut(keyEvent(Key.Spacebar), {}, {}))
        assertTrue(handleShortcut(keyEvent(Key.Spacebar, shift = true), {}, {}))
        assertTrue(handleShortcut(keyEvent(Key.DirectionDown), {}, {}))
        assertTrue(handleShortcut(keyEvent(Key.DirectionUp), {}, {}))
        assertFalse(handleShortcut(keyEvent(Key.Z), {}, {}))
        assertTrue(handleShortcut(keyEvent(Key.Enter, ctrl = true), {}, {}))

        val rejectReq = makeRequest(alice, "rej", SignerType.SIGN_EVENT, kind = 1)
        AmberDesktop.engine.pending.value = listOf(rejectReq)
        UiState.selectedRequestId.value = rejectReq.queueKey
        assertTrue(handleShortcut(keyEvent(Key.Enter, ctrl = true, shift = true), {}, {}))

        UiState.pruneRequestState(emptyList())
        assertTrue(RequestChoices.connectChoices.value.isEmpty())
        assertTrue(RequestChoices.scopeChoices.value.isEmpty())
    }

    @Test
    fun fileChooserHelpersHandlePortalPathsUrisAndExtensions() {
        assertEquals(
            "/org/freedesktop/portal/desktop/request/1_42/tok",
            FileChooser.expectedPortalRequestPath(":1.42", "tok"),
        )
        assertTrue(FileChooser.isBackupFilename("amber.jsonl"))
        assertTrue(FileChooser.isBackupFilename("KEY.NCRYPTSEC"))
        assertFalse(FileChooser.isBackupFilename("notes.txt"))

        val tmpFile = File(System.getProperty("java.io.tmpdir"), "amber-backup-test.jsonl").absoluteFile
        val uri = tmpFile.toURI().toString()
        assertEquals(tmpFile, FileChooser.decodeFileUri(uri))
        assertNull(FileChooser.decodeFileUri("https://example.com/file.jsonl"))
        assertNull(FileChooser.decodeFileUri("not a uri :::"))

        assertEquals(
            tmpFile,
            FileChooser.extractFileFromPortalResponse(0, mapOf("uris" to Variant(listOf(uri), "as"))),
        )
        assertNull(FileChooser.extractFileFromPortalResponse(1, mapOf("uris" to Variant(listOf(uri), "as"))))
        assertNull(FileChooser.extractFileFromPortalResponse(0, emptyMap()))
    }
}
