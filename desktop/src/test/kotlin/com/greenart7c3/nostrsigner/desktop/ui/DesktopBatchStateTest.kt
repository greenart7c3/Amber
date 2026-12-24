package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.normalizeAsciiRelayUrlOrNull
import com.greenart7c3.nostrsigner.desktop.Session
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.EncryptedContent
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import java.io.File
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class DesktopBatchStateTest {
    companion object {
        private lateinit var personalAccount: DesktopAccount
        private lateinit var workAccount: DesktopAccount

        @JvmStatic
        @BeforeClass
        fun setUpAccounts() {
            val tmp = File.createTempFile("amber-desktop-batch", "").apply {
                delete()
                mkdirs()
                deleteOnExit()
            }
            System.setProperty("user.home", tmp.absolutePath)
            personalAccount = runBlocking { AccountManager.addAccount(KeyPair(), name = "Personal") }
            workAccount = runBlocking { AccountManager.addAccount(KeyPair(), name = "Work") }
        }
    }

    private var savedLockStatus: PassphraseLock.Status = PassphraseLock.Status.DISABLED
    private var savedDarkTheme: Boolean? = null

    @Before
    fun setUp() {
        savedLockStatus = PassphraseLock.state.value
        savedDarkTheme = SettingsStore.settings.value.darkTheme
        PassphraseLock.state.value = PassphraseLock.Status.UNLOCKED
        Session.loading.value = false
        Session.ready.value = true
        Session.addingAccount.value = false
        Session.account.value = personalAccount
        UiState.selectedApplication.value = null
        UiState.navigate(Route.IncomingRequest)
        UiState.detailsRequestId.value = null
        AmberDesktop.engine.pending.value = emptyList()
        BatchDecisions.batchApproved.value = emptyMap()
        BatchDecisions.autoDeniedKeys.value = emptySet()
        RequestChoices.rememberChoices.value = emptyMap()
        RequestChoices.scopeChoices.value = emptyMap()
    }

    @After
    fun tearDown() {
        AmberDesktop.engine.pending.value = emptyList()
        BatchDecisions.batchApproved.value = emptyMap()
        BatchDecisions.autoDeniedKeys.value = emptySet()
        UiState.selectedRequestId.value = null
        UiState.detailsRequestId.value = null
        SettingsStore.update { it.copy(darkTheme = savedDarkTheme) }
        PassphraseLock.state.value = savedLockStatus
    }

    private fun sampleBatch(): List<PendingBunkerRequest> {
        val note1 = """{"kind":1,"content":"Shipping the redesigned multi-request batch screen on Amber Desktop!","tags":[["t","amber"],["t","nostr"]],"created_at":1796650000}"""
        val note2 = """{"kind":1,"content":"Second note in the same group (denied to verify partial 1/2 state)","tags":[["t","test"]],"created_at":1796650060}"""
        val auth = """{"kind":22242,"content":"","tags":[["relay","wss://nos.lol/"],["challenge","challenge-abc-987"]],"created_at":1796650120}"""
        val signed1 = """{"id":"a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90","pubkey":"${personalAccount.hexKey}","created_at":1796650000,"kind":1,"tags":[["t","amber"],["t","nostr"]],"content":"Shipping the redesigned multi-request batch screen on Amber Desktop!","sig":"00"}"""
        val nosLol = listOfNotNull(normalizeAsciiRelayUrlOrNull("wss://nos.lol/"))
        val r1 = PendingBunkerRequest(
            request = BunkerRequest("req-1", "sign_event", arrayOf(note1)),
            type = SignerType.SIGN_EVENT,
            account = personalAccount,
            localKey = "17102a0bfe7c0ef517102a0bfe7c0ef517102a0bfe7c0ef517102a0bfe7c0ef5",
            appName = "Nostrudel",
            appUrl = "https://nostrudel.ninja",
            relays = nosLol,
            kind = 1,
            preview = note1,
            result = signed1,
            encryptedContent = EncryptedContent.classify(note1),
        )
        val r2 = PendingBunkerRequest(
            request = BunkerRequest("req-2", "sign_event", arrayOf(note2)),
            type = SignerType.SIGN_EVENT,
            account = personalAccount,
            localKey = "17102a0bfe7c0ef517102a0bfe7c0ef517102a0bfe7c0ef517102a0bfe7c0ef5",
            appName = "Nostrudel",
            appUrl = "https://nostrudel.ninja",
            relays = nosLol,
            kind = 1,
            preview = note2,
            encryptedContent = EncryptedContent.classify(note2),
        )
        val r3 = PendingBunkerRequest(
            request = BunkerRequest("req-3", "sign_event", arrayOf(auth)),
            type = SignerType.SIGN_EVENT,
            account = personalAccount,
            localKey = "17102a0bfe7c0ef517102a0bfe7c0ef517102a0bfe7c0ef517102a0bfe7c0ef5",
            appName = "Nostrudel",
            appUrl = "https://nostrudel.ninja",
            relays = nosLol,
            kind = 22242,
            preview = auth,
            encryptedContent = EncryptedContent.classify(auth),
            relayHost = "nos.lol",
        )
        val r4 = PendingBunkerRequest(
            request = BunkerRequest("req-4", "nip44_decrypt", arrayOf(workAccount.hexKey, "ciphertext")),
            type = SignerType.NIP44_DECRYPT,
            account = workAccount,
            localKey = "cb499c9e9d4efa7bcb499c9e9d4efa7bcb499c9e9d4efa7bcb499c9e9d4efa7b",
            appName = "nak",
            relays = emptyList(),
            preview = "Private DM payload decrypted via local socket",
            encryptedContent = EncryptedContent.classify("Private DM payload decrypted via local socket"),
            responder = {},
            socketSecretHash = "local-socket-test-hash",
        )
        return listOf(r1, r2, r3, r4)
    }

    private fun renderAppSnapshot(
        width: Int,
        height: Int,
        darkTheme: Boolean,
        outputName: String,
    ) {
        assertTrue(AccountsStore.accounts.value.isNotEmpty())
        SettingsStore.update { it.copy(darkTheme = darkTheme) }
        val scene = ImageComposeScene(width = width, height = height, density = Density(1f)) {
            NostrSignerTheme {
                App()
            }
        }
        try {
            scene.render(0L)
            val image = scene.render(16_000_000L)
            assertEquals(width, image.width)
            assertEquals(height, image.height)
            val dumpDir = System.getenv("AMBER_DUMP_BATCH_SHOTS")?.takeIf { it.isNotBlank() }
            if (dumpDir != null) {
                val data = image.encodeToData(EncodedImageFormat.PNG)
                assertNotNull(data)
                File(dumpDir).apply { mkdirs() }.resolve(outputName).writeBytes(data!!.bytes)
            }
        } finally {
            scene.close()
        }
    }

    @Test
    fun groupStateReflectsApprovalFraction() {
        assertEquals(DesktopGroupState.ALL_DENIED, desktopGroupState(0, 0))
        assertEquals(DesktopGroupState.ALL_DENIED, desktopGroupState(0, 2))
        assertEquals(DesktopGroupState.PARTIAL, desktopGroupState(1, 2))
        assertEquals(DesktopGroupState.ALL_APPROVED, desktopGroupState(2, 2))
    }

    @Test
    fun batchScreenRendersAcrossWideMediumAndSmallDesktopWindows() {
        val batch = sampleBatch()
        AmberDesktop.engine.pending.value = batch
        BatchDecisions.seedBatch(batch)
        BatchDecisions.setBatchApproved(listOf(batch[1]), false)
        UiState.selectedRequestId.value = batch[0].queueKey

        val dumpAll = !System.getenv("AMBER_DUMP_BATCH_SHOTS").isNullOrBlank()
        if (dumpAll) {
            renderAppSnapshot(1280, 800, darkTheme = false, outputName = "desktop_wide_light.png")
        }
        renderAppSnapshot(1280, 800, darkTheme = true, outputName = "desktop_wide_dark.png")
        renderAppSnapshot(740, 640, darkTheme = false, outputName = "desktop_medium_light.png")
        if (dumpAll) {
            renderAppSnapshot(420, 600, darkTheme = false, outputName = "desktop_small_420x600.png")
        }
        renderAppSnapshot(360, 420, darkTheme = false, outputName = "desktop_min_360x420.png")
    }

    @Test
    fun midReviewArrivalsRenderAsDeniedWhileInitialRequestsStayApproved() {
        val batch = sampleBatch()
        AmberDesktop.engine.pending.value = batch
        BatchDecisions.seedBatch(batch.take(2))
        BatchDecisions.seedBatch(batch)
        UiState.selectedRequestId.value = batch[2].queueKey

        assertEquals(true, BatchDecisions.batchApproved.value[batch[0].queueKey])
        assertEquals(true, BatchDecisions.batchApproved.value[batch[1].queueKey])
        assertEquals(false, BatchDecisions.batchApproved.value[batch[2].queueKey])
        assertEquals(false, BatchDecisions.batchApproved.value[batch[3].queueKey])
        assertEquals(setOf(batch[2].queueKey, batch[3].queueKey), BatchDecisions.autoDeniedKeys.value)

        renderAppSnapshot(900, 640, darkTheme = false, outputName = "desktop_midreview_denied.png")
    }
}
