package com.greenart7c3.nostrsigner.cli

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.relays.LocalRelayServer
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebSocketListener
import com.vitorpamplona.quartz.nip01Core.signers.SignerExceptions
import com.vitorpamplona.quartz.utils.Log
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonNull
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AmberCliCommandDispatchTest {
    private companion object {
        const val SECRET = "dispatch-secret"
        const val TIMEOUT = "20"
    }

    private lateinit var relay: LocalRelayServer
    private lateinit var relayUrl: String
    private lateinit var stateDir: Path
    private lateinit var signer: FakeSigner

    private class Run(
        val exit: Int,
        val out: String,
        val err: String,
    )

    @Before
    fun setUp() {
        relay = LocalRelayServer(
            logger = object : LocalRelayServer.Logger {
                override fun d(message: String) = Unit

                override fun i(message: String) = Unit

                override fun e(message: String, throwable: Throwable?) = Unit
            },
            approvedSenders = { emptySet() },
            storesEphemeral = false,
        )
        assertEquals(LocalRelayServer.Status.RUNNING, relay.start(0))
        relayUrl = relay.relayUrl()!!.url
        stateDir = Files.createTempDirectory("amber-cli-dispatch")
        signer = FakeSigner(relayUrl, secret = SECRET)
    }

    @After
    fun tearDown() {
        signer.close()
        relay.stop()
        runCatching { stateDir.toFile().deleteRecursively() }
    }

    private fun amber(
        vararg arguments: String,
        stdin: String = "",
        env: (String) -> String? = { null },
        openUri: (String) -> Unit = {},
        onPairingUri: (String) -> Unit = {},
    ): Run {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val environment = CliEnvironment(
            out = PrintStream(out, true, "utf-8"),
            err = PrintStream(err, true, "utf-8"),
            stdin = ByteArrayInputStream(stdin.toByteArray(Charsets.UTF_8)),
            env = env,
            stateDir = stateDir,
            secretStore = FileSecretStore(stateDir.resolve("connection.key")),
            openUri = openUri,
            onPairingUri = onPairingUri,
        )
        val exit = AmberCli.run(arguments.toList(), environment)
        return Run(exit, out.toString("utf-8"), err.toString("utf-8"))
    }

    private fun bunkerUri(): String = "bunker://${signer.connectionPubKey}?relay=$relayUrl&secret=$SECRET"

    @Test
    fun connectJsonQrAndOpenEmitsWaitingAndPairedObjects() {
        val opened = mutableListOf<String>()
        val result = amber(
            "connect",
            "--relay",
            relayUrl,
            "--json",
            "--qr",
            "--open",
            "--timeout",
            TIMEOUT,
            openUri = { opened += it },
            onPairingUri = { signer.approve(it) },
        )
        assertEquals(result.err + result.out, Exit.OK, result.exit)
        val lines = result.out.trim().lines()
        assertEquals(2, lines.size)
        val waiting = AmberJson.parse(lines[0])
        assertEquals(true, waiting.get("ok").asBoolean())
        assertEquals("waiting-for-approval", waiting.get("result").get("state").asText())
        val paired = AmberJson.parse(lines[1])
        assertEquals(true, paired.get("ok").asBoolean())
        assertEquals("paired", paired.get("result").get("state").asText())
        assertEquals(signer.accountPubKey, paired.get("result").get("user").asText())
        assertEquals(1, opened.size)
        assertTrue(opened[0].startsWith("nostrconnect://"))
    }

    @Test
    fun cryptoCommandsValidateArgumentsAndRoundTripNip44AndNip04() {
        assertEquals(Exit.OK, amber("login", bunkerUri(), "--timeout", TIMEOUT).exit)

        val peerPubKey = KeyPair().pubKey.toHexKey()

        assertEquals(Exit.USAGE, amber("nip44-encrypt").exit)
        assertEquals(Exit.USAGE, amber("nip44-encrypt", "not-hex", "hi").exit)
        assertEquals(Exit.USAGE, amber("nip44-encrypt", peerPubKey).exit)
        assertEquals(Exit.USAGE, amber("nip04-decrypt", peerPubKey).exit)

        val nip44Enc = amber("nip44-encrypt", peerPubKey, "secret message", "--timeout", TIMEOUT)
        assertEquals(nip44Enc.err, Exit.OK, nip44Enc.exit)
        val nip44Dec = amber("nip44-decrypt", peerPubKey, "-", "--timeout", TIMEOUT, stdin = nip44Enc.out.trim() + "\n")
        assertEquals(nip44Dec.err, Exit.OK, nip44Dec.exit)
        assertEquals("secret message", nip44Dec.out.trim())

        val nip04Enc = amber("nip04-encrypt", peerPubKey, "-", "--timeout", TIMEOUT, stdin = "legacy secret\r\n")
        assertEquals(nip04Enc.err, Exit.OK, nip04Enc.exit)
        val nip04Dec = amber("nip04-decrypt", peerPubKey, nip04Enc.out.trim(), "--timeout", TIMEOUT)
        assertEquals(nip04Dec.err, Exit.OK, nip04Dec.exit)
        assertEquals("legacy secret", nip04Dec.out.trim())
    }

    @Test
    fun signEventAndGetPublicKeyRejectMissingInputInvalidSignatureAndAccountMismatch() {
        assertEquals(Exit.OK, amber("login", bunkerUri(), "--timeout", TIMEOUT).exit)

        val missing = amber("sign-event")
        assertEquals(Exit.USAGE, missing.exit)
        assertTrue(missing.err.contains("sign-event needs"))

        signer.tamperSignature = true
        val badSig = amber("sign-event", """{"kind":1,"content":"bad","tags":[]}""", "--timeout", TIMEOUT)
        assertEquals(badSig.err, Exit.ERROR, badSig.exit)
        assertTrue(badSig.err, badSig.err.contains("does not verify") || badSig.err.contains("sign_event failed"))
        signer.tamperSignature = false

        val otherAccount = KeyPair()
        signer.overrideAccountKey = otherAccount
        val wrongAccountSign = amber("sign-event", """{"kind":1,"content":"other","tags":[]}""", "--timeout", TIMEOUT)
        assertEquals(wrongAccountSign.err, Exit.ERROR, wrongAccountSign.exit)
        assertTrue(wrongAccountSign.err, wrongAccountSign.err.contains("not as the paired account") || wrongAccountSign.err.contains("sign_event failed"))

        val wrongAccountKey = amber("get-public-key", "--timeout", TIMEOUT)
        assertEquals(wrongAccountKey.err, Exit.ERROR, wrongAccountKey.exit)
        assertTrue(wrongAccountKey.err, wrongAccountKey.err.contains("not as the paired"))
        signer.overrideAccountKey = null
    }

    @Test
    fun authUrlChallengeInvokesOpenUriBeforeCompletingRequest() {
        assertEquals(Exit.OK, amber("login", bunkerUri(), "--timeout", TIMEOUT).exit)
        val opened = java.util.concurrent.CopyOnWriteArrayList<String>()
        val authHandled = java.util.concurrent.CountDownLatch(1)
        signer.sendAuthUrl = "https://amber.example/authorize"
        signer.authUrlReleaseGate = authHandled
        val ping = amber(
            "ping",
            "--timeout",
            TIMEOUT,
            openUri = {
                opened += it
                authHandled.countDown()
            },
        )
        assertEquals(ping.err, Exit.OK, ping.exit)
        assertEquals("pong", ping.out.trim())
        assertEquals(listOf("https://amber.example/authorize"), opened.toList())
        assertTrue(ping.err.contains("https://amber.example/authorize"))
    }

    @Test
    fun logoutWarnsAndDeletesLocalProfileWhenSignerFailsAndRejectsPendingInRequireConnection() {
        assertEquals(Exit.OK, amber("login", bunkerUri(), "--timeout", TIMEOUT).exit)
        signer.mode = FakeSigner.Mode.REFUSE
        val logout = amber("logout", "--timeout", TIMEOUT)
        assertEquals(Exit.OK, logout.exit)
        assertTrue(logout.err.contains("warning:"))
        assertEquals(Exit.NOT_PAIRED, amber("status").exit)

        signer.mode = FakeSigner.Mode.ANSWER
        assertEquals(Exit.TIMEOUT, amber("connect", "--relay", relayUrl, "--timeout", "1").exit)
        val pingPending = amber("ping")
        assertEquals(Exit.NOT_PAIRED, pingPending.exit)
        assertTrue(pingPending.err.contains("still waiting"))

        val logoutPending = amber("logout")
        assertEquals(Exit.OK, logoutPending.exit)
    }

    @Test
    fun switchRelaysAllHandlesEmptyAndPartialFailuresAndTimeoutValidation() {
        val emptyAll = amber("switch-relays", "--all")
        assertEquals(Exit.NOT_PAIRED, emptyAll.exit)
        assertTrue(emptyAll.err.contains("no paired profiles found"))

        assertEquals(Exit.OK, amber("login", bunkerUri(), "--profile", "ok-prof", "--timeout", TIMEOUT).exit)
        assertEquals(Exit.USAGE, amber("ping", "--profile", "ok-prof", "--timeout", "0").exit)
        assertEquals(Exit.USAGE, amber("ping", "--profile", "ok-prof", "--timeout", "999999").exit)
        assertEquals(Exit.USAGE, amber("ping", "--profile", "ok-prof", "--timeout", "abc").exit)
        val closedPort = ServerSocket(0).use { it.localPort }
        ConnectionStore(stateDir, FileSecretStore(stateDir.resolve("connection.key"))).put(
            "bad-prof",
            SavedConnection(
                clientPrivKey = KeyPair().privKey!!.toHexKey(),
                signerPubKey = signer.connectionPubKey,
                userPubKey = signer.accountPubKey,
                relays = listOf("ws://127.0.0.1:$closedPort/"),
                name = "offline",
                pairedAt = 1L,
            ),
        )

        val partial = amber("switch-relays", "--all", "--json", "--timeout", "2")
        assertEquals(Exit.UNREACHABLE, partial.exit)
        val root = AmberJson.parse(partial.out.trim())
        assertEquals(false, root.get("ok").asBoolean())
        assertEquals(Exit.UNREACHABLE, root.get("code").asInt())
        val items = root.get("result")
        assertEquals(2, items.size())
        assertEquals("bad-prof", items[0].get("profile").asText())
        assertEquals(Exit.UNREACHABLE, items[0].get("code").asInt())
        assertEquals("ok-prof", items[1].get("profile").asText())
        assertEquals(false, items[1].get("changed").asBoolean())
    }

    @Test
    fun statusPlainTextCoversOnlineOfflineAndEnvProfile() {
        assertEquals(
            Exit.OK,
            amber("login", bunkerUri(), "--timeout", TIMEOUT, env = { if (it == "AMBER_PROFILE") "envp" else null }).exit,
        )
        val online = amber("status", "--timeout", TIMEOUT, env = { if (it == "AMBER_PROFILE") "envp" else null })
        assertEquals(Exit.OK, online.exit)
        assertTrue(online.out.contains("profile: envp"))
        assertTrue(online.out.contains("state: online"))

        signer.mode = FakeSigner.Mode.REFUSE
        val offline = amber("status", "--timeout", TIMEOUT, env = { if (it == "AMBER_PROFILE") "envp" else null })
        assertEquals(Exit.REJECTED, offline.exit)
        assertTrue(offline.out.contains("state: offline"))
    }

    @Test
    fun browserCommandsLocalRelayProbingAndLoggingWork() {
        assertEquals(
            listOf("rundll32", "url.dll,FileProtocolHandler", "https://x"),
            browserCommand("Windows 11", "https://x"),
        )
        assertEquals(listOf("open", "https://x"), browserCommand("Mac OS X", "https://x"))
        assertEquals(listOf("xdg-open", "https://x"), browserCommand("Linux", "https://x"))

        val session = Session(
            CliEnvironment(
                out = PrintStream(ByteArrayOutputStream()),
                err = PrintStream(ByteArrayOutputStream()),
                stdin = ByteArrayInputStream(ByteArray(0)),
                env = { null },
                stateDir = stateDir,
                secretStore = FileSecretStore(stateDir.resolve("connection.key")),
                openUri = {},
            ),
        )
        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { listening ->
            val closedPort = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            assertTrue(session.isListening(listening.localPort))
            assertFalse(session.isListening(closedPort))
            val relays = session.runningLocalAmberAndDefaultRelays(listOf(listening.localPort, closedPort))
            assertTrue(relays.any { it.url == "ws://127.0.0.1:${listening.localPort}/" })
        }

        val logBuf = ByteArrayOutputStream()
        QuartzLogs.install(PrintStream(logBuf, true, "utf-8"), verbose = true)
        Log.d("CliTag", "hello")
        Log.e("CliTag", "", RuntimeException("boom-err"))
        val logText = logBuf.toString("utf-8")
        assertTrue(logText.contains("CliTag: hello"))
        assertTrue(logText.contains("CliTag: boom-err"))
    }

    @Test
    fun jsonHelpersEventTemplatesAndNip46ClientErrorsWork() {
        val withNull = jsonObjectOf("a" to null, "b" to 1, "c" to true, "d" to listOf("x"))
        assertEquals(JsonNull, withNull["a"])
        assertThrows(IllegalArgumentException::class.java) {
            jsonObjectOf("bad" to Any())
        }

        assertEquals(Exit.USAGE, assertThrows(CliError::class.java) { parseEventTemplate("[]") }.code)
        assertEquals(Exit.USAGE, assertThrows(CliError::class.java) { parseEventTemplate("""{"kind":"not-int"}""") }.code)
        assertEquals(Exit.USAGE, assertThrows(CliError::class.java) { parseEventTemplate("""{"kind":1,"content":123}""") }.code)
        assertEquals(1, parseEventTemplate("""{"kind":1,"content":null}""").kind)

        val nonAsciiLogin = amber("login", "bunker://${signer.connectionPubKey}?relay=wss://rñ.test/")
        assertEquals(Exit.USAGE, nonAsciiLogin.exit)
        assertTrue(nonAsciiLogin.err.contains("ASCII"))

        val badUriLogin = amber("login", "not-a-bunker-uri")
        assertEquals(Exit.USAGE, badUriLogin.exit)
        assertTrue(badUriLogin.err.contains("not a usable bunker:// URI"))

        val client = Nip46Client(
            clientKey = KeyPair(),
            relays = listOf(RelayUrlNormalizer.normalize(relayUrl)),
            timeoutSeconds = 1,
            err = PrintStream(ByteArrayOutputStream()),
            openUri = {},
        )
        client.use { c ->
            assertEquals(Exit.REJECTED, c.mapFailure("op", SignerExceptions.ManuallyUnauthorizedException("m")).code)
            assertEquals(Exit.REJECTED, c.mapFailure("op", SignerExceptions.AutomaticallyUnauthorizedException("a")).code)
            assertEquals(Exit.REJECTED, c.mapFailure("op", SignerExceptions.CouldNotPerformException("c")).code)
            assertEquals(Exit.ERROR, c.mapFailure("op", SignerExceptions.UnsupportedMethodException("u")).code)
            assertEquals(Exit.UNREACHABLE, c.mapFailure("op", SignerExceptions.TimedOutException("t")).code)
            assertEquals(Exit.ERROR, c.mapFailure("op", RuntimeException("boom")).code)
        }
    }

    @Test
    fun okHttpRelaySocketNotifiesOnServerCloseAndHandlesPreConnectState() {
        val http = OkHttpClient.Builder().build()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val opened = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val closedCode = AtomicReference<Int?>(null)
        val socket = OkHttpRelaySocket(
            url = RelayUrlNormalizer.normalize(relayUrl),
            http = http,
            out = object : WebSocketListener {
                override fun onOpen(pingMillis: Int, compression: Boolean) = opened.countDown()

                override suspend fun onMessage(text: String) = Unit

                override fun onClosed(code: Int, reason: String) {
                    closedCode.set(code)
                    closed.countDown()
                }

                override fun onFailure(t: Throwable, code: Int?, response: String?) {
                    closed.countDown()
                }
            },
            scope = scope,
        )
        try {
            assertTrue(socket.needsReconnect())
            assertFalse(socket.send("[]"))
            socket.connect()
            assertTrue(opened.await(5, TimeUnit.SECONDS))
            assertFalse(socket.needsReconnect())

            relay.stop()
            assertTrue(closed.await(5, TimeUnit.SECONDS))
            assertTrue(socket.needsReconnect())
        } finally {
            socket.disconnect()
            scope.cancel()
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
        }
    }

    @Test
    fun amberCliRunWorksWithDefaultEnvironmentForVersion() {
        assertEquals(Exit.OK, AmberCli.run(listOf("--version")))
    }
}
