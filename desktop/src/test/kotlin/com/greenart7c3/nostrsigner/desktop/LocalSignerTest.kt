package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.APP_URL_MAX
import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.LocalSigner
import com.greenart7c3.nostrsigner.desktop.core.LocalSignerProtocol
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.PendingErrors
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.core.TRANSPORT_SOCKET
import com.greenart7c3.nostrsigner.desktop.core.approve
import com.greenart7c3.nostrsigner.desktop.core.dropPending
import com.greenart7c3.nostrsigner.desktop.core.reject
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

/** The NIP-5F socket end to end: real socket, real engine queue, no relays. */
class LocalSignerTest {
    companion object {
        /**
         * A short home of our own. Other test classes point `user.home` at a
         * temp dir, and macOS's (/var/folders/…/T/…) pushes the socket path
         * past the 104-byte AF_UNIX limit, so binding fails there.
         */
        @JvmStatic
        @BeforeClass
        fun shortHome() {
            val base = if (System.getProperty("os.name").startsWith("Windows")) {
                Path.of(System.getProperty("java.io.tmpdir"))
            } else {
                Path.of("/tmp")
            }
            val home = Files.createTempDirectory(base, "amb").toFile().apply { deleteOnExit() }
            System.setProperty("user.home", home.absolutePath)
        }
    }

    private val clients = mutableListOf<TestClient>()

    private class TestClient(name: String?, secret: String? = null) : AutoCloseable {
        val channel: SocketChannel = SocketChannel.open(StandardProtocolFamily.UNIX).apply {
            connect(UnixDomainSocketAddress.of(LocalSigner.socketPath()))
        }
        private val lines = LinkedBlockingQueue<String>()
        val handshake: JsonElement

        init {
            Thread {
                runCatching {
                    Channels.newInputStream(channel).bufferedReader().forEachLine { lines.add(it) }
                }
            }.apply { isDaemon = true }.start()
            handshake = AmberJson.parse(next())
            if (name != null) {
                val hello = buildMap {
                    put("client", JsonPrimitive(name))
                    if (secret != null) put("secret", JsonPrimitive(secret))
                }
                write(JsonObject(hello).toString())
            }
        }

        fun write(line: String) {
            val bytes = ByteBuffer.wrap((line + "\n").toByteArray())
            while (bytes.hasRemaining()) channel.write(bytes)
        }

        fun next(timeoutSeconds: Long = 10): String = lines.poll(timeoutSeconds, TimeUnit.SECONDS) ?: error("no reply from the signer")

        fun call(id: String, method: String, vararg params: Any) {
            val array = JsonArray(params.map { if (it is JsonElement) it else JsonPrimitive(it.toString()) })
            write(JsonObject(linkedMapOf("id" to JsonPrimitive(id), "method" to JsonPrimitive(method), "params" to array)).toString())
        }

        fun reply(timeoutSeconds: Long = 10): JsonElement = AmberJson.parse(next(timeoutSeconds))

        override fun close() {
            runCatching { channel.close() }
        }
    }

    private fun client(name: String?, secret: String? = null) = TestClient(name, secret).also { clients += it }

    private fun uniqueName() = "cli-${UUID.randomUUID().toString().take(6)}"

    private suspend fun awaitPending(type: SignerType, appName: String): PendingBunkerRequest = withTimeout(10.seconds) {
        AmberDesktop.engine.pending.first { list -> list.any { it.type == type && it.appName == appName } }
            .first { it.type == type && it.appName == appName }
    }

    private suspend fun newAccount(): DesktopAccount = AccountManager.addAccount(KeyPair(), name = "socket-${UUID.randomUUID().toString().take(4)}")

    private suspend fun logIn(c: TestClient, name: String, account: DesktopAccount, id: String = "pk"): JsonElement {
        c.call(id, "get_public_key")
        AmberDesktop.engine.approve(awaitPending(SignerType.CONNECT, name), RememberType.NEVER, accountNpub = account.npub).join()
        val reply = c.reply()
        assertEquals(account.hexKey, reply.get("result").asText())
        return reply
    }

    private suspend fun connected(name: String, account: DesktopAccount): TestClient = client(name).also { logIn(it, name, account) }

    private fun errorCode(reply: JsonElement): Int = reply.get("error").get("code").asInt()

    private val note = AmberJson.parse("""{"kind":1,"content":"x","tags":[],"created_at":1700000000}""")

    @Before
    fun startServer() {
        LocalSigner.stop()
        assertEquals(LocalSigner.Status.RUNNING, LocalSigner.start())
    }

    @After
    fun stopServer() {
        clients.forEach { it.close() }
        LocalSigner.stop()
    }

    @Suppress("NoComments")
    @Test
    fun socketIsOwnerOnlyAndGreetsWithTheMethods() {
        // Windows has no POSIX permissions; the user-profile ACLs guard the socket there.
        if ("posix" in FileSystems.getDefault().supportedFileAttributeViews()) {
            val perms = Files.getPosixFilePermissions(LocalSigner.socketPath())
            assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(perms))
        }
        val c = client(uniqueName())
        val methods = c.handshake.get("supported_methods").map { it.asText() }
        assertTrue("sign_event" in methods && "get_public_key" in methods && "disconnect" in methods)
        assertTrue("list_public_keys" !in methods)
    }

    @Test
    fun unknownClientIsApprovedThenSignsWithRememberedPermission() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val c = connected(name, account)

        val app = AmberDesktop.store(account.npub).apps.value.first { it.app.name == name }.app
        assertEquals("saved as a local socket app", TRANSPORT_SOCKET, app.transport)
        assertTrue("a socket app has no relays", app.relays.isEmpty() && app.localKey.isEmpty())

        val template = AmberJson.parse("""{"kind":1,"content":"hello","tags":[],"created_at":1700000000}""")
        c.call("s1", "sign_event", template, account.hexKey)
        AmberDesktop.engine.approve(awaitPending(SignerType.SIGN_EVENT, name), RememberType.ALWAYS).join()
        val first = c.reply().get("result")
        val event = Event.fromJson(first.toString())
        assertTrue(event.verify())
        assertEquals(account.hexKey, event.pubKey)

        c.call("s2", "sign_event", template, account.hexKey)
        val second = c.reply()
        assertTrue(Event.fromJson(second.get("result").toString()).verify())
        assertTrue("the remembered permission signs the second one without a prompt", AmberDesktop.engine.pending.value.none { it.appName == name })
    }

    @Test
    fun rejectionAnswersUserDeclined() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val c = connected(name, account)
        c.call("e1", "nip44_encrypt", KeyPair().pubKey.toHexKey(), "secret", account.hexKey)
        AmberDesktop.engine.reject(awaitPending(SignerType.NIP44_ENCRYPT, name), RememberType.NEVER).join()
        assertEquals(LocalSignerProtocol.USER_DECLINED, c.reply().get("error").get("code").asInt())
    }

    @Test
    fun requestsForAnAccountTheClientIsNotLoggedInToAreRefusedWithoutAPrompt() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val c = client(name)
        c.call("s", "sign_event", note, account.hexKey)
        val loaded = c.reply()
        assertEquals(LocalSignerProtocol.NOT_LOGGED_IN, errorCode(loaded))
        c.call("s2", "sign_event", note, KeyPair().pubKey.toHexKey())
        val unknown = c.reply()
        assertEquals("an account Amber does not have reads the same as one the client does not hold", loaded.get("error"), unknown.get("error"))
        assertTrue("no prompt for a client that is not logged in", AmberDesktop.engine.pending.value.none { it.appName == name })

        c.call("n", "nip44_encrypt", account.hexKey, "hello")
        assertEquals("there is no default account", LocalSignerProtocol.INVALID_PARAMS, errorCode(c.reply()))
        c.call("np", "ping", account.npub)
        assertEquals("an npub is not a pubkey", LocalSignerProtocol.INVALID_PARAMS, errorCode(c.reply()))
        c.call("c", "connect")
        assertEquals(LocalSignerProtocol.METHOD_NOT_SUPPORTED, errorCode(c.reply()))
    }

    @Test
    fun linesThatCannotBeMatchedToARequestAreAnsweredWithANullId() {
        val c = client(uniqueName())
        c.write("not json")
        val garbage = c.reply()
        assertTrue(garbage.get("id") is JsonNull)
        assertEquals(LocalSignerProtocol.INVALID_REQUEST, errorCode(garbage))
        c.write("""{"client":"a hello after the first line"}""")
        assertTrue("a late hello is not taken as one", c.reply().get("id") is JsonNull)
        c.call("p", "ping")
        assertEquals("the connection carries on", "pong", c.reply().get("result").asText())
    }

    @Test
    fun pingChecksALoginWithoutAsking() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val stranger = client(uniqueName())
        stranger.call("up", "ping")
        assertEquals("without a pubkey it only checks the signer is up", "pong", stranger.reply().get("result").asText())
        stranger.call("p", "ping", account.hexKey)
        assertEquals(LocalSignerProtocol.NOT_LOGGED_IN, errorCode(stranger.reply()))

        val c = connected(name, account)
        c.call("p", "ping", account.hexKey)
        assertEquals("pong", c.reply().get("result").asText())
        c.call("x", "ping", KeyPair().pubKey.toHexKey())
        assertEquals(LocalSignerProtocol.NOT_LOGGED_IN, errorCode(c.reply()))
        assertTrue(AmberDesktop.engine.pending.value.none { it.appName == name })
    }

    @Test
    fun theFirstLoginHandsOutASecretThatAloneIdentifiesTheTool() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val first = client(name)
        val approved = logIn(first, name, account)
        val secret = approved.get("secret").asText()
        assertEquals(64, secret.length)
        val app = AmberDesktop.store(account.npub).apps.value.first { it.app.name == name }.app
        assertTrue("only the hash is stored", app.socketSecretHash.length == 64 && app.socketSecretHash != secret)

        val again = client("renamed", secret)
        again.call("p", "ping", account.hexKey)
        assertEquals("a new connection with the secret is logged in under any name", "pong", again.reply().get("result").asText())

        val impostor = client(name)
        impostor.call("s", "sign_event", note, account.hexKey)
        assertEquals("the same name without the secret is a stranger", LocalSignerProtocol.NOT_LOGGED_IN, errorCode(impostor.reply()))
        impostor.call("pk", "get_public_key")
        AmberDesktop.engine.reject(awaitPending(SignerType.CONNECT, name), RememberType.NEVER).join()
        assertEquals("only a new login admits the stranger", LocalSignerProtocol.USER_DECLINED, errorCode(impostor.reply()))

        val guesser = client(name, "0".repeat(64))
        guesser.call("s", "sign_event", note, account.hexKey)
        assertEquals("a made-up secret is refused", LocalSignerProtocol.NOT_LOGGED_IN, errorCode(guesser.reply()))
        val issued = logIn(guesser, name, account).get("secret").asText()
        assertTrue("a made-up secret counts as none: logging in issues a real one", issued.length == 64 && issued != "0".repeat(64))
    }

    @Test
    fun getPublicKeyAlwaysAsksAndAnotherAccountJoinsUnderTheSameSecret() = runBlocking {
        val a = newAccount()
        val b = newAccount()
        val name = uniqueName()
        val c = client(name)
        val secret = logIn(c, name, a).get("secret").asText()

        c.call("pk-again", "get_public_key")
        val again = awaitPending(SignerType.CONNECT, name)
        assertTrue("a logged-in client is asked again, with the account picker", again.canSwitchAccount)
        AmberDesktop.engine.approve(again, RememberType.NEVER, accountNpub = b.npub).join()
        val added = c.reply()
        assertEquals(b.hexKey, added.get("result").asText())
        assertTrue("the secret it has covers the new login too", added.get("secret") == null)

        logIn(c, name, a, id = "pk-same")
        assertEquals("logging in to an account it holds again adds no second app", 1, AmberDesktop.store(a.npub).apps.value.count { it.app.name == name })

        val later = client(name, secret)
        listOf(a, b).forEach { account ->
            later.call("p", "ping", account.hexKey)
            assertEquals("pong", later.reply().get("result").asText())
        }
    }

    @Test
    fun loginPermissionsAreOfferedWithThePromptAndHelloHintsAreShown() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val c = TestClient(null).also { clients += it }
        c.write("""{"client":"$name","url":"https://tool.example","image":"https://tool.example/icon.png"}""")
        val asked = JsonArray(listOf(JsonObject(mapOf("type" to JsonPrimitive("sign_event"), "kind" to JsonPrimitive(1)))))
        c.call("pk", "get_public_key", asked)
        val connect = awaitPending(SignerType.CONNECT, name)
        assertEquals("https://tool.example", connect.appUrl)
        assertEquals("https://tool.example/icon.png", connect.appIcon)
        assertEquals(listOf("sign_event" to 1), connect.requestedPermissions.map { it.type to it.kind })
        AmberDesktop.engine.approve(connect, RememberType.NEVER, grantedPermissions = connect.requestedPermissions, signPolicy = 1, accountNpub = account.npub).join()
        assertEquals(account.hexKey, c.reply().get("result").asText())
        val app = AmberDesktop.store(account.npub).apps.value.first { it.app.name == name }.app
        assertEquals("https://tool.example", app.url)
        assertEquals("https://tool.example/icon.png", app.icon)

        c.call("s", "sign_event", note, account.hexKey)
        assertTrue("the granted kind signs without a prompt", Event.fromJson(c.reply().get("result").toString()).verify())
    }

    @Test
    fun disconnectLogsOutOfOneAccountAndForgetsItsPermissions() = runBlocking {
        val a = newAccount()
        val b = newAccount()
        val name = uniqueName()
        val c = connected(name, a)
        logIn(c, name, b, id = "pk-b")
        c.call("s", "sign_event", note, a.hexKey)
        awaitPending(SignerType.SIGN_EVENT, name)

        c.call("bye", "disconnect", a.hexKey)
        val replies = listOf(c.reply(), c.reply()).associateBy { it.get("id").asText() }
        assertEquals("true", replies.getValue("bye").get("result").asText())
        assertEquals("a request waiting as that account ends with the login", LocalSignerProtocol.NOT_LOGGED_IN, errorCode(replies.getValue("s")))
        assertTrue("its app and permissions are gone", AmberDesktop.store(a.npub).apps.value.none { it.app.name == name })

        c.call("pa", "ping", a.hexKey)
        assertEquals(LocalSignerProtocol.NOT_LOGGED_IN, errorCode(c.reply()))
        c.call("pb", "ping", b.hexKey)
        assertEquals("the other login stays", "pong", c.reply().get("result").asText())

        c.call("again", "disconnect", a.hexKey)
        assertEquals("true", c.reply().get("result").asText())
        c.call("unknown", "disconnect", KeyPair().pubKey.toHexKey())
        assertEquals("true", c.reply().get("result").asText())
        assertTrue(AmberDesktop.engine.pending.value.none { it.appName == name })
    }

    @Test
    fun nip44v3RoundTripsWithPerKindPrompts() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val c = connected(name, account)
        val plain = "hello v3"
        val plainB64 = java.util.Base64.getEncoder().encodeToString(plain.toByteArray())

        c.call("e", "nip44v3_encrypt", account.hexKey, JsonPrimitive(1059), "dm", plainB64, account.hexKey)
        val encrypt = awaitPending(SignerType.NIP44_V3_ENCRYPT, name)
        assertEquals("the kind may be a JSON number", 1059, encrypt.kind)
        assertEquals("the scope travels as text", "dm", encrypt.nip44v3Scope)
        assertEquals(plain, encrypt.preview)
        AmberDesktop.engine.approve(encrypt, RememberType.NEVER).join()
        val cipher = c.reply().get("result").asText()

        c.call("d", "nip44v3_decrypt", account.hexKey, "1059", "dm", cipher, account.hexKey)
        AmberDesktop.engine.approve(awaitPending(SignerType.NIP44_V3_DECRYPT, name), RememberType.NEVER).join()
        assertEquals(plainB64, c.reply().get("result").asText())

        c.call("bad", "nip44v3_encrypt", account.hexKey, "dm", "dm", plainB64, account.hexKey)
        assertEquals("without a usable kind the request is refused as invalid, with no prompt", LocalSignerProtocol.INVALID_PARAMS, c.reply().get("error").get("code").asInt())
    }

    @Test
    fun droppedRequestsAreAnsweredInsteadOfHanging() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val c = connected(name, account)
        c.call("s", "sign_event", AmberJson.parse("""{"kind":1,"content":"x","tags":[],"created_at":1700000000}"""), account.hexKey)
        awaitPending(SignerType.SIGN_EVENT, name)
        dropPendingLikeThePassphraseLock(name)
        assertEquals(LocalSignerProtocol.INTERNAL_ERROR, c.reply().get("error").get("code").asInt())
    }

    private fun dropPendingLikeThePassphraseLock(appName: String) {
        AmberDesktop.engine.dropPending("signer locked") { it.appName == appName }
    }

    @Test
    fun overlappingRequestsAreAnsweredById() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val c = connected(name, account)
        c.call("slow", "sign_event", AmberJson.parse("""{"kind":1,"content":"x","tags":[],"created_at":1700000000}"""), account.hexKey)
        awaitPending(SignerType.SIGN_EVENT, name)
        c.call("fast", "ping", account.hexKey)
        assertEquals("a request behind one waiting for approval does not wait", "fast", c.reply().get("id").asText())
        AmberDesktop.engine.approve(awaitPending(SignerType.SIGN_EVENT, name), RememberType.NEVER).join()
        assertEquals("slow", c.reply().get("id").asText())
    }

    @Test
    fun aClientThatHalfClosesStillGetsItsAnswers() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val c = connected(name, account)
        c.call("p", "ping", account.hexKey)
        c.call("bad", "no_such_method")
        c.channel.shutdownOutput()
        val replies = listOf(c.reply(), c.reply()).associateBy { it.get("id").asText() }
        assertEquals("pong", replies.getValue("p").get("result").asText())
        assertEquals(LocalSignerProtocol.METHOD_NOT_SUPPORTED, replies.getValue("bad").get("error").get("code").asInt())
    }

    @Test
    fun aToolThatExitsTakesItsPromptsWithIt() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val c = connected(name, account)
        val otherName = uniqueName()
        val other = connected(otherName, account)
        c.call("s", "sign_event", AmberJson.parse("""{"kind":1,"content":"x","tags":[],"created_at":1700000000}"""), account.hexKey)
        other.call("o", "sign_event", AmberJson.parse("""{"kind":1,"content":"y","tags":[],"created_at":1700000000}"""), account.hexKey)
        awaitPending(SignerType.SIGN_EVENT, name)
        val kept = awaitPending(SignerType.SIGN_EVENT, otherName)
        c.close()
        withTimeout(10.seconds) { AmberDesktop.engine.pending.first { list -> list.none { it.appName == name } } }
        assertTrue("other clients' prompts stay", kept in AmberDesktop.engine.pending.value)
        AmberDesktop.engine.approve(kept, RememberType.NEVER).join()
        assertEquals("o", other.reply().get("id").asText())
    }

    @Test
    fun simultaneousClientsAllGetTheirOwnPromptAndAnswer() = runBlocking {
        val account = newAccount()
        val names = List(8) { uniqueName() }
        val tools = names.map { connected(it, account) }
        val start = java.util.concurrent.CountDownLatch(1)
        val senders = tools.mapIndexed { i, c ->
            Thread {
                start.await()
                c.call("s$i", "sign_event", AmberJson.parse("""{"kind":1,"content":"$i","tags":[],"created_at":1700000000}"""), account.hexKey)
            }.apply { start() }
        }
        start.countDown()
        senders.forEach { it.join() }
        names.indices.reversed().forEach { i ->
            AmberDesktop.engine.approve(awaitPending(SignerType.SIGN_EVENT, names[i]), RememberType.NEVER).join()
            val reply = tools[i].reply()
            assertEquals("approved in reverse order, the answer still reaches its own connection", "s$i", reply.get("id").asText())
            assertEquals("$i", reply.get("result").get("content").asText())
        }
    }

    @Test
    fun aHalfClosedClientIsToldItsPromptWasDropped() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val c = connected(name, account)
        c.call("s", "sign_event", AmberJson.parse("""{"kind":1,"content":"x","tags":[],"created_at":1700000000}"""), account.hexKey)
        awaitPending(SignerType.SIGN_EVENT, name)
        c.channel.shutdownOutput()
        val reply = c.reply()
        assertEquals("s", reply.get("id").asText())
        assertEquals(LocalSignerProtocol.INTERNAL_ERROR, reply.get("error").get("code").asInt())
        assertTrue(AmberDesktop.engine.pending.value.none { it.appName == name })
    }

    @Test
    fun theSocketDirectoryIsRestrictedToItsOwner() {
        assumeTrue("posix" in FileSystems.getDefault().supportedFileAttributeViews())
        val dir = LocalSigner.socketPath().parent
        LocalSigner.stop()
        Files.setPosixFilePermissions(dir, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"))
        assertEquals(LocalSigner.Status.RUNNING, LocalSigner.start())
        assertEquals("a group or world-readable directory is tightened back to 0700 on start", "rwx------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(dir)))
    }

    @Test
    fun aSymlinkedSocketDirectoryIsRefused() {
        assumeTrue("posix" in FileSystems.getDefault().supportedFileAttributeViews())
        val dir = LocalSigner.socketPath().parent
        LocalSigner.stop()
        val moved = dir.resolveSibling("nostr-real")
        Files.move(dir, moved)
        try {
            val someoneElsesDirectory = Files.createTempDirectory("amber-elsewhere")
            Files.createSymbolicLink(dir, someoneElsesDirectory)
            assertEquals("the socket is not bound in a directory behind a link", LocalSigner.Status.FAILED, LocalSigner.start())
            assertEquals("is a symbolic link", LocalSigner.privateDirProblem(dir))
        } finally {
            Files.deleteIfExists(dir)
            Files.move(moved, dir)
        }
        assertEquals(LocalSigner.Status.RUNNING, LocalSigner.start())
    }

    @Test
    fun aFileInPlaceOfTheSocketDirectoryIsRefused() {
        assumeTrue("posix" in FileSystems.getDefault().supportedFileAttributeViews())
        val file = Files.createTempFile("amber-not-a-dir", "")
        assertEquals("is not a directory", LocalSigner.privateDirProblem(file))
    }

    @Test
    fun aStaleSocketIsReplacedButALiveOneIsLeftAlone() {
        LocalSigner.stop()
        val path = LocalSigner.socketPath()
        Files.createDirectories(path.parent)
        Files.deleteIfExists(path)
        Files.createFile(path)
        assertEquals(LocalSigner.Status.RUNNING, LocalSigner.start())
        LocalSigner.stop()

        ServerSocketChannel.open(StandardProtocolFamily.UNIX).use { other ->
            other.bind(UnixDomainSocketAddress.of(path))
            assertEquals(LocalSigner.Status.IN_USE, LocalSigner.start())
        }
        Files.deleteIfExists(path)
    }

    @Test
    fun getPublicKeyLogsInWithTheAccountPickedInTheApproval() = runBlocking {
        val current = newAccount()
        val picked = newAccount()
        SettingsStore.update { it.copy(currentAccount = current.npub) }
        val name = uniqueName()
        val c = client(name)
        c.call("pk", "get_public_key")
        val connect = awaitPending(SignerType.CONNECT, name)
        assertEquals("the picker starts on the current account", current.npub, connect.account.npub)
        assertTrue(connect.canSwitchAccount)
        AmberDesktop.engine.approve(connect, RememberType.NEVER, accountNpub = picked.npub).join()
        assertEquals("get_public_key answers with the account the user picked", picked.hexKey, c.reply().get("result").asText())

        c.call("p", "ping", picked.hexKey)
        assertEquals("pong", c.reply().get("result").asText())
        c.call("c", "ping", current.hexKey)
        assertEquals("only the picked account is logged in", LocalSignerProtocol.NOT_LOGGED_IN, errorCode(c.reply()))
    }

    @Test
    fun malformedFirstLineWithIdIsNotSwallowedAsHello() {
        val c = client(null)
        c.write("""{"id":"first"}""")
        val reply = c.reply()
        assertEquals("first", reply.get("id").asText())
        assertEquals(LocalSignerProtocol.INVALID_REQUEST, errorCode(reply))
    }

    @Test
    fun reLoginAfterDisconnectingLastAccountIssuesAFreshSecret() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val c = client(name)
        val firstSecret = logIn(c, name, account, id = "pk1").get("secret").asText()

        c.call("bye", "disconnect", account.hexKey)
        assertEquals("true", c.reply().get("result").asText())

        val secondReply = logIn(c, name, account, id = "pk2")
        val secondSecret = secondReply.get("secret")?.asText()
        assertTrue("re-login after revoking the only login issues a fresh secret", secondSecret != null && secondSecret.length == 64 && secondSecret != firstSecret)

        val stale = client(name, firstSecret)
        stale.call("p", "ping", account.hexKey)
        assertEquals("the revoked secret is never resurrected", LocalSignerProtocol.NOT_LOGGED_IN, errorCode(stale.reply()))

        val fresh = client(name, secondSecret)
        fresh.call("p", "ping", account.hexKey)
        assertEquals("pong", fresh.reply().get("result").asText())
    }

    @Test
    fun concurrentLoginsAroundDisconnectDoNotSplitSecrets() = runBlocking {
        val a = newAccount()
        val b = newAccount()
        val cAcc = newAccount()
        val name = uniqueName()
        val c = client(name)
        val secret = logIn(c, name, a, id = "pk-a").get("secret").asText()

        c.call("pk-1", "get_public_key")
        val firstPrompt = awaitPending(SignerType.CONNECT, name)
        c.call("bye", "disconnect", a.hexKey)
        assertEquals("true", c.reply().get("result").asText())

        c.call("pk-2", "get_public_key")
        val secondPrompt = withTimeout(10.seconds) {
            AmberDesktop.engine.pending.first { list -> list.count { it.type == SignerType.CONNECT && it.appName == name } == 2 }
                .first { it.type == SignerType.CONNECT && it.appName == name && it.queueKey != firstPrompt.queueKey }
        }

        AmberDesktop.engine.approve(secondPrompt, RememberType.NEVER, accountNpub = b.npub).join()
        val reply2 = c.reply()
        assertEquals(b.hexKey, reply2.get("result").asText())
        AmberDesktop.engine.approve(firstPrompt, RememberType.NEVER, accountNpub = cAcc.npub).join()
        val reply1 = c.reply()
        assertEquals(cAcc.hexKey, reply1.get("result").asText())

        val later = client(name, secret)
        listOf(b, cAcc).forEach { acc ->
            later.call("p-${acc.hexKey.take(4)}", "ping", acc.hexKey)
            assertEquals("both accounts stay under the same secret", "pong", later.reply().get("result").asText())
        }
    }

    @Test
    fun helloUrlAndImageAreSanitized() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val c = client(null)
        val evilUrl = "https://tool.example\nSpoofed\u202Eline/" + "a".repeat(400)
        val evilImage = "https://tool.example/icon.png\nInjected"
        c.write(
            JsonObject(
                linkedMapOf(
                    "client" to JsonPrimitive(name),
                    "url" to JsonPrimitive(evilUrl),
                    "image" to JsonPrimitive(evilImage),
                ),
            ).toString(),
        )
        c.call("pk", "get_public_key")
        val connect = awaitPending(SignerType.CONNECT, name)
        assertTrue("url has no newlines or bidi overrides", '\n' !in connect.appUrl && '\u202E' !in connect.appUrl)
        assertTrue("url length is bounded", connect.appUrl.length <= APP_URL_MAX)
        assertTrue("image has no newlines", '\n' !in connect.appIcon)
        AmberDesktop.engine.approve(connect, RememberType.NEVER, accountNpub = account.npub).join()
        assertEquals(account.hexKey, c.reply().get("result").asText())
    }

    @Test
    fun reLoginOverridesAPreviouslyDeniedPermission() = runBlocking {
        val account = newAccount()
        val name = uniqueName()
        val c = connected(name, account)

        c.call("deny", "sign_event", note, account.hexKey)
        AmberDesktop.engine.reject(awaitPending(SignerType.SIGN_EVENT, name), RememberType.ALWAYS).join()
        assertEquals(LocalSignerProtocol.USER_DECLINED, errorCode(c.reply()))

        val asked = JsonArray(listOf(JsonObject(mapOf("type" to JsonPrimitive("sign_event"), "kind" to JsonPrimitive(1)))))
        c.call("relogin", "get_public_key", asked)
        val connect = awaitPending(SignerType.CONNECT, name)
        AmberDesktop.engine.approve(connect, RememberType.NEVER, grantedPermissions = connect.requestedPermissions, signPolicy = 1, accountNpub = account.npub).join()
        assertEquals(account.hexKey, c.reply().get("result").asText())

        c.call("after", "sign_event", note, account.hexKey)
        assertTrue("the newly granted permission replaces the old denial", Event.fromJson(c.reply().get("result").toString()).verify())
    }

    @Test
    fun removingStartAccountWhileLoginWaitsAnswersDeclined() = runBlocking {
        val account = newAccount()
        SettingsStore.update { it.copy(currentAccount = account.npub) }
        val name = uniqueName()
        val c = client(name)
        c.call("pk", "get_public_key")
        val connect = awaitPending(SignerType.CONNECT, name)
        assertEquals(account.npub, connect.account.npub)
        AmberDesktop.engine.dropPending(PendingErrors.ACCOUNT_REMOVED) { it.account.npub == account.npub }
        assertEquals(LocalSignerProtocol.USER_DECLINED, errorCode(c.reply()))
    }

    @Test
    fun invalidTemplateAndNip44v3KindFailBeforeLoginCheck() {
        val stranger = client(uniqueName())
        val pub = KeyPair().pubKey.toHexKey()
        val badTemplate = AmberJson.parse("""{"kind":"1","content":"x","tags":[],"created_at":1700000000}""")
        stranger.call("s", "sign_event", badTemplate, pub)
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, errorCode(stranger.reply()))
        stranger.call("v3", "nip44v3_encrypt", pub, "not-a-number", "dm", "aGk=", pub)
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, errorCode(stranger.reply()))
    }
}
