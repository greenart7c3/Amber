package com.greenart7c3.nostrsigner.cli

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.relays.LocalRelayServer
import com.greenart7c3.nostrsigner.common.stringValueOrNull
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.utils.TimeUtils
import java.io.InputStream
import java.io.PrintStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Path
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Where the CLI reads its input and writes its output. Tests swap the streams,
 * the state directory and the OS-URL hook; the real run uses the process's.
 */
class CliEnvironment(
    val out: PrintStream = System.out,
    val err: PrintStream = System.err,
    val stdin: InputStream = System.`in`,
    val env: (String) -> String? = { System.getenv(it) },
    val stateDir: Path = ConnectionStore.defaultDirectory(),
    /** Where the connections file's key lives; the OS credential store by default. */
    val secretStore: SecretStore = SecretStore.default(stateDir, env),
    val openUri: (String) -> Unit = ::openInBrowser,
    /** Called with the nostrconnect URI right after it is printed (tests pair from here). */
    val onPairingUri: (String) -> Unit = {},
)

private val AMBER_APPS_DEFAULT_RELAYS = listOf(
    "wss://auth.nostr1.com/",
    "wss://bucket.coracle.social/",
    "wss://nrs.primal.net/",
    "wss://relay.nip46.com/",
)

private val RELEASE_AND_DEBUG_LOCAL_RELAY_PORTS = listOf(LocalRelayServer.DEFAULT_PORT, LocalRelayServer.DEBUG_PORT)

private val HEX_PUB_KEY = Regex("^[0-9a-f]{64}$")

/**
 * Entry point: `amber <command> [arguments] [flags]`, exit code as documented
 * in `amber help`.
 */
object AmberCli {
    fun run(
        arguments: List<String>,
        environment: CliEnvironment = CliEnvironment(),
    ): Int {
        val jsonForParseErrors = arguments.any { it == "--json" || it.startsWith("--json=") }
        val args = try {
            Args.parse(arguments)
        } catch (e: CliError) {
            return fail(environment, jsonForParseErrors, e)
        }
        return Session(environment).run(args)
    }
}

internal class Session(
    private val environment: CliEnvironment,
) {
    private val out = environment.out
    private val err = environment.err
    private val store = ConnectionStore(environment.stateDir, environment.secretStore)

    fun run(args: Args): Int {
        QuartzLogs.install(err, args.has("verbose"))
        boundKeyringCallsByTimeout(args)
        if (args.has("version")) {
            out.println("amber ${BuildInfo.version}")
            return Exit.OK
        }
        val command = args.command
        if (command == null) {
            out.println(Help.overview())
            return Exit.OK
        }
        return try {
            if (command == "help" || args.has("help")) {
                out.println(Help.forCommand(if (command == "help") args.positionals.firstOrNull() else command))
                Exit.OK
            } else {
                runCommand(command, args)
            }
        } catch (e: CliError) {
            fail(environment, args.has("json"), e)
        } catch (e: Exception) {
            fail(environment, args.has("json"), CliError("$command failed: ${e.message ?: e.toString()}"))
        }
    }

    private fun boundKeyringCallsByTimeout(args: Args) {
        args.value("timeout")?.toLongOrNull()?.takeIf { it in 1..86_400 }?.let { keyringTimeoutSeconds = it }
    }

    private fun runCommand(
        command: String,
        args: Args,
    ): Int = when (command) {
        "login" -> login(args)
        "connect" -> connect(args)
        "sign-event" -> signEvent(args)
        "get-public-key" -> getPublicKey(args)
        "nip44-encrypt" -> crypto(args, encrypt = true, nip44 = true)
        "nip44-decrypt" -> crypto(args, encrypt = false, nip44 = true)
        "nip04-encrypt" -> crypto(args, encrypt = true, nip44 = false)
        "nip04-decrypt" -> crypto(args, encrypt = false, nip44 = false)
        "ping" -> ping(args)
        "status" -> status(args)
        "switch-relays" -> switchRelays(args)
        "logout" -> logout(args)
        else -> throw CliError("unknown command \"$command\" (run `amber help`)", Exit.USAGE)
    }

    private fun login(args: Args): Int {
        val missing = CliError(
            "login needs the bunker:// URI Amber shows for a connection: " +
                "amber login 'bunker://<pubkey>?relay=wss://...&secret=...', or - to read it from stdin",
            Exit.USAGE,
        )
        val input = args.positionals.firstOrNull() ?: throw missing
        val uri = if (input == "-") readStdinWithoutTrailingNewline().trim().ifEmpty { throw missing } else input
        val profile = profile(args)
        replaceableConnection(args, profile)
        val seconds = timeout(args)
        val keyPair = KeyPair()
        val relaysTakenFromUri = emptyList<NormalizedRelayUrl>()
        val login = Nip46Client(keyPair, relaysTakenFromUri, seconds, err, environment.openUri).use { client ->
            client.login(uri)
        }
        val connection = SavedConnection(
            clientPrivKey = keyPair.privKey!!.toHexKey(),
            signerPubKey = login.signerPubKey,
            userPubKey = login.userPubKey,
            relays = login.relays,
            name = args.value("name") ?: "amber-cli",
            pairedAt = TimeUtils.now(),
        )
        store.put(profile, connection)
        reportPaired(profile, connection)
        emit(args, JsonPrimitive(connection.userPubKey), connection.userPubKey)
        return Exit.OK
    }

    private fun replaceableConnection(
        args: Args,
        profile: String,
    ): SavedConnection? {
        val existing = store.get(profile)
        if (existing != null && existing.isPaired && !args.has("force")) {
            throw CliError(
                "profile \"$profile\" is already paired. Use `amber logout` to drop it, " +
                    "--force to replace it, or --profile NAME to keep both.",
            )
        }
        return existing
    }

    private fun reportPaired(
        profile: String,
        connection: SavedConnection,
    ) {
        err.println(
            "paired profile \"$profile\": signs as ${shortKey(connection.userPubKey)} " +
                "through ${shortKey(connection.signerPubKey)}",
        )
    }

    private fun connect(args: Args): Int {
        val profile = profile(args)
        val existing = replaceableConnection(args, profile)
        val seconds = timeout(args)
        val pairing = resumeOrStartPairing(args, existing)
        store.put(profile, pairing.resumableConnection())
        val paired = awaitApproval(args, pairing, seconds)
        if (paired.signerPubKey.isEmpty()) throw CliError("Amber approved without naming a connection key", Exit.ERROR)
        store.put(profile, paired)
        reportPaired(profile, paired)
        if (args.has("json")) {
            emit(
                args,
                jsonObjectOf(
                    "uri" to pairing.uri,
                    "state" to "paired",
                    "profile" to profile,
                    "signer" to paired.signerPubKey,
                    "user" to paired.userPubKey,
                ),
                pairing.uri,
            )
        }
        return Exit.OK
    }

    private class NostrConnectPairing(
        val keyPair: KeyPair,
        val relays: List<NormalizedRelayUrl>,
        val secret: String,
        val name: String,
        val uri: String,
    ) {
        val clientPrivKey: String get() = keyPair.privKey!!.toHexKey()

        fun resumableConnection() = SavedConnection(clientPrivKey = clientPrivKey, relays = relays.map { it.url }, name = name, pendingSecret = secret)
    }

    private fun resumeOrStartPairing(
        args: Args,
        existing: SavedConnection?,
    ): NostrConnectPairing {
        val requestedRelays = args.values("relay").takeIf { it.isNotEmpty() }?.let { normalizeRelays(it) }
        val resumable = existing?.takeIf { pending ->
            !pending.isPaired &&
                pending.pendingSecret.isNotEmpty() &&
                (requestedRelays == null || pending.relays == requestedRelays.map { it.url })
        }
        val relays = requestedRelays ?: resumable?.relays?.let { normalizeRelays(it) } ?: runningLocalAmberAndDefaultRelays()
        val keyPair = resumable?.let { clientKeyPair(it.clientPrivKey) } ?: KeyPair()
        val secret = resumable?.pendingSecret?.takeIf { it.isNotEmpty() } ?: randomSecret()
        val name = args.value("name") ?: resumable?.name?.takeIf { it.isNotBlank() } ?: "amber-cli"
        val uri = buildNostrConnectUri(keyPair.pubKey.toHexKey(), relays.map { it.url }, secret, name, args.value("perms").orEmpty())
        return NostrConnectPairing(keyPair, relays, secret, name, uri)
    }

    private fun awaitApproval(
        args: Args,
        pairing: NostrConnectPairing,
        seconds: Long,
    ): SavedConnection {
        val uri = pairing.uri
        val name = pairing.name
        val relays = pairing.relays
        val secret = pairing.secret
        return Nip46Client(pairing.keyPair, relays, seconds, err, environment.openUri).use { client ->
            val signerPubKey = client.awaitNostrConnectApproval(secret, onListening = {
                emit(
                    args,
                    jsonObjectOf("uri" to uri, "state" to "waiting-for-approval"),
                    uri,
                )
                if (args.has("qr")) printQrCode(err, uri)
                err.println("Waiting up to ${seconds}s for Amber to approve the connection \"$name\".")
                err.println("In Amber: paste the URI into \"New connection\" (or scan the QR), then approve it.")
                if (args.has("open")) environment.openUri(uri)
                environment.onPairingUri(uri)
            })
            client.open(signerPubKey, userPubKey = "")
            SavedConnection(
                clientPrivKey = pairing.clientPrivKey,
                signerPubKey = client.signerPubKey().orEmpty(),
                userPubKey = client.requests.getPublicKey(),
                relays = relays.map { it.url },
                name = name,
                pairedAt = TimeUtils.now(),
            )
        }
    }

    private fun signEvent(args: Args): Int {
        val connection = requireConnection(profile(args))
        val input = args.positionals.firstOrNull()
            ?: throw CliError(
                "sign-event needs the unsigned event JSON, or - to read it from stdin: " +
                    "amber sign-event '{\"kind\":1,\"content\":\"hello\",\"tags\":[]}'",
                Exit.USAGE,
            )
        val template = eventTemplate(if (input == "-") readStdinWithoutTrailingNewline() else input)
        val event = session(connection, timeout(args)).use { it.requests.signEvent(template) }
        if (!event.verify()) {
            throw CliError("Amber returned an event whose id or signature does not verify", Exit.ERROR)
        }
        if (event.pubKey != connection.userPubKey) {
            throw CliError(
                "Amber signed as ${event.pubKey}, not as the paired account ${connection.userPubKey}. " +
                    "Signing with another account is not supported; pair a connection to that account.",
                Exit.ERROR,
            )
        }
        val json = event.toJson()
        emit(args, runCatching { AmberJson.parse(json) }.getOrNull() ?: JsonPrimitive(json), json)
        return Exit.OK
    }

    private fun getPublicKey(args: Args): Int {
        val connection = requireConnection(profile(args))
        val pubKey = session(connection, timeout(args)).use { it.requests.getPublicKey() }
        if (pubKey != connection.userPubKey) {
            throw CliError("Amber now signs as $pubKey, not as the paired ${connection.userPubKey}", Exit.ERROR)
        }
        emit(args, JsonPrimitive(pubKey), pubKey)
        return Exit.OK
    }

    private fun crypto(
        args: Args,
        encrypt: Boolean,
        nip44: Boolean,
    ): Int {
        val command = "${if (nip44) "nip44" else "nip04"}-${if (encrypt) "encrypt" else "decrypt"}"
        val pubKey = args.positionals.firstOrNull()?.lowercase()
            ?: throw CliError("$command needs the other party's hex public key", Exit.USAGE)
        if (!HEX_PUB_KEY.matches(pubKey)) {
            throw CliError("\"$pubKey\" is not a 64-character hex public key", Exit.USAGE)
        }
        val connection = requireConnection(profile(args))
        val input = args.positionals.getOrNull(1)
            ?: throw CliError("$command needs the ${if (encrypt) "plaintext" else "ciphertext"}, or - to read it from stdin", Exit.USAGE)
        val text = if (input == "-") readStdinWithoutTrailingNewline() else input
        val result = session(connection, timeout(args)).use { client ->
            when {
                nip44 && encrypt -> client.requests.nip44Encrypt(pubKey, text)
                nip44 -> client.requests.nip44Decrypt(pubKey, text)
                encrypt -> client.requests.nip04Encrypt(pubKey, text)
                else -> client.requests.nip04Decrypt(pubKey, text)
            }
        }
        emit(args, JsonPrimitive(result), result)
        return Exit.OK
    }

    private fun ping(args: Args): Int {
        val connection = requireConnection(profile(args))
        session(connection, timeout(args)).use { it.requests.ping() }
        emit(args, JsonPrimitive("pong"), "pong")
        return Exit.OK
    }

    private fun status(args: Args): Int {
        val profile = profile(args)
        val connection = store.get(profile)
            ?: throw CliError(
                "profile \"$profile\" is not paired yet: run `amber login <bunker://...>` or `amber connect`",
                Exit.NOT_PAIRED,
            )
        if (!connection.isPaired) {
            val waiting = CliError(
                "profile \"$profile\" is waiting for Amber to approve its pairing: run `amber connect` to show the URI again",
                Exit.NOT_PAIRED,
            )
            err.println(waiting.message)
            emit(
                args,
                jsonObjectOf(
                    "profile" to profile,
                    "name" to connection.name,
                    "state" to "waiting-for-approval",
                ),
                "state: waiting-for-approval",
                waiting,
            )
            return waiting.code
        }
        val offlineReason: CliError? = try {
            session(connection, timeout(args, defaultSeconds = 15)).use { it.requests.ping() }
            null
        } catch (e: CliError) {
            e
        }
        val online = offlineReason == null
        val node = jsonObjectOf(
            "profile" to profile,
            "name" to connection.name,
            "signer" to connection.signerPubKey,
            "user" to connection.userPubKey,
            "online" to online,
            "state" to if (online) "online" else "offline",
            "relays" to connection.relays,
        )
        emit(
            args,
            node,
            buildString {
                appendLine("profile: $profile")
                appendLine("name: ${connection.name}")
                appendLine("signer: ${connection.signerPubKey}")
                appendLine("user: ${connection.userPubKey}")
                appendLine("relays: ${connection.relays.joinToString(", ")}")
                append("state: " + if (online) "online" else "offline")
            },
            offlineReason,
        )
        offlineReason?.let { err.println(it.message) }
        return offlineReason?.code ?: Exit.OK
    }

    private fun logout(args: Args): Int {
        val profile = profile(args)
        val connection = store.get(profile)
            ?: throw CliError("profile \"$profile\" is not paired, nothing to log out of", Exit.NOT_PAIRED)
        if (connection.isPaired) {
            try {
                session(connection, timeout(args)).use { it.requests.logout() }
            } catch (e: CliError) {
                err.println("warning: ${e.message}")
                err.println("deleted profile \"$profile\" here anyway; also delete the connection in Amber")
            }
        }
        store.remove(profile)
        emit(args, JsonPrimitive("logged out"), "logged out profile \"$profile\"")
        return Exit.OK
    }

    private fun switchRelays(args: Args): Int = if (args.has("all")) {
        switchAllRelays(args)
    } else {
        switchSingleProfileRelays(args)
    }

    private fun switchSingleProfileRelays(args: Args): Int {
        val profile = profile(args)
        val connection = requireConnection(profile)
        val (changed, relays) = requestRelaySwitch(profile, connection, timeout(args))
        if (changed) {
            err.println("switched profile \"$profile\" to ${relays.size} relay(s)")
        } else {
            err.println("profile \"$profile\" relays unchanged")
        }
        emit(args, switchRelaysNode(profile, changed, relays), relays.joinToString("\n"))
        return Exit.OK
    }

    private fun switchAllRelays(args: Args): Int {
        val paired = store.read().profiles.filterValues { it.isPaired }.toSortedMap()
        if (paired.isEmpty()) {
            throw CliError(
                "no paired profiles found: run `amber login <bunker://...>` or `amber connect`",
                Exit.NOT_PAIRED,
            )
        }
        val seconds = timeout(args)
        val results = mutableListOf<JsonElement>()
        val lines = mutableListOf<String>()
        var firstFailure: CliError? = null
        for ((name, connection) in paired) {
            val outcome = runCatching { requestRelaySwitch(name, connection, seconds) }
            val failure = outcome.exceptionOrNull() as? CliError
            if (failure != null) {
                if (firstFailure == null) firstFailure = failure
                err.println("profile \"$name\": ${failure.message}")
                results.add(switchRelaysNode(name, changed = false, connection.relays, failure))
                lines += "$name: error (${failure.message})"
            } else {
                val (changed, relays) = outcome.getOrThrow()
                val label = if (changed) "switched" else "unchanged"
                results.add(switchRelaysNode(name, changed, relays))
                lines += "$name ($label): ${relays.joinToString(", ")}"
            }
        }
        emit(args, JsonArray(results), lines.joinToString("\n"), firstFailure)
        return firstFailure?.code ?: Exit.OK
    }

    private fun requestRelaySwitch(
        profile: String,
        connection: SavedConnection,
        seconds: Long,
    ): Pair<Boolean, List<String>> {
        val switched = session(connection, seconds).use { it.requests.switchRelays() }
        val changed = !switched.isNullOrEmpty()
        val relays = if (changed) switched else connection.relays
        if (changed) {
            store.put(profile, connection.copy(relays = relays))
        }
        return changed to relays
    }

    private fun switchRelaysNode(
        profile: String,
        changed: Boolean,
        relays: List<String>,
        error: CliError? = null,
    ): JsonElement = if (error == null) {
        jsonObjectOf("profile" to profile, "changed" to changed, "relays" to relays)
    } else {
        jsonObjectOf("profile" to profile, "changed" to changed, "relays" to relays, "error" to error.message, "code" to error.code)
    }

    private fun profile(args: Args): String = args.value("profile")?.takeIf { it.isNotBlank() }
        ?: environment.env("AMBER_PROFILE")?.takeIf { it.isNotBlank() }
        ?: "default"

    private fun timeout(
        args: Args,
        defaultSeconds: Long = 120,
    ): Long {
        val raw = args.value("timeout") ?: return defaultSeconds
        return raw.toLongOrNull()?.takeIf { it in 1..86_400 }
            ?: throw CliError("--timeout must be a number of seconds between 1 and 86400", Exit.USAGE)
    }

    private fun requireConnection(profile: String): SavedConnection {
        val connection = store.get(profile)
            ?: throw CliError(
                "profile \"$profile\" is not paired yet: run `amber login <bunker://...>` or `amber connect`",
                Exit.NOT_PAIRED,
            )
        if (!connection.isPaired) {
            throw CliError(
                "profile \"$profile\" is still waiting for Amber to approve its pairing: run `amber connect` to show the URI again",
                Exit.NOT_PAIRED,
            )
        }
        return connection
    }

    private fun session(
        connection: SavedConnection,
        seconds: Long,
    ): Nip46Client {
        val client = Nip46Client(
            clientKey = clientKeyPair(connection.clientPrivKey),
            relays = normalizeRelays(connection.relays),
            timeoutSeconds = seconds,
            err = err,
            openUri = environment.openUri,
        )
        client.open(connection.signerPubKey, connection.userPubKey)
        return client
    }

    private fun clientKeyPair(privKey: String): KeyPair = try {
        KeyPair(privKey = privKey.hexToByteArray())
    } catch (_: Exception) {
        throw CliError("the saved connection key is unusable: run `amber connect --force` to pair again")
    }

    private fun normalizeRelays(urls: List<String>): List<NormalizedRelayUrl> = urls.map { url ->
        RelayUrlNormalizer.normalizeOrNull(url.trim())
            ?: throw CliError("\"$url\" is not a relay URL (use wss://... or ws://...)", Exit.USAGE)
    }.distinct()

    private fun runningLocalAmberAndDefaultRelays(): List<NormalizedRelayUrl> {
        val local = RELEASE_AND_DEBUG_LOCAL_RELAY_PORTS.filter { isListening(it) }.map { "ws://127.0.0.1:$it/" }
        return normalizeRelays(local + AMBER_APPS_DEFAULT_RELAYS)
    }

    private fun isListening(port: Int): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 250)
            true
        }
    }.getOrDefault(false)

    private fun eventTemplate(text: String): EventTemplate<Event> {
        val node = runCatching { AmberJson.parse(text) }.getOrNull() as? JsonObject
            ?: throw CliError("the event must be a JSON object", Exit.USAGE)
        val kind = node["kind"].wholeNumberOrNull()?.takeIf { it >= Int.MIN_VALUE && it <= Int.MAX_VALUE }
            ?: throw CliError("the event needs a numeric \"kind\"", Exit.USAGE)
        val content = when (val contentNode = node["content"]) {
            null, is JsonNull -> ""
            else -> contentNode.stringValueOrNull() ?: throw CliError("the event's \"content\" must be a string", Exit.USAGE)
        }
        val createdAt = node["created_at"].wholeNumberOrNull()?.takeIf { it > 0 } ?: TimeUtils.now()
        return EventTemplate(createdAt, kind.toInt(), readTags(node["tags"]), content)
    }

    private fun JsonElement?.wholeNumberOrNull(): Long? {
        val number = (this as? JsonPrimitive)?.takeUnless { it.isString || it is JsonNull }?.content ?: return null
        return number.toLongOrNull() ?: number.toDoubleOrNull()?.takeIf { it >= Long.MIN_VALUE && it <= Long.MAX_VALUE }?.toLong()
    }

    private fun readTags(node: JsonElement?): Array<Array<String>> {
        if (node == null || node is JsonNull) return emptyArray()
        if (node !is JsonArray) throw CliError("the event's \"tags\" must be an array of string arrays", Exit.USAGE)
        return node.map(::readTag).toTypedArray()
    }

    private fun readTag(tag: JsonElement): Array<String> {
        if (tag !is JsonArray) throw CliError("every tag must be an array of strings", Exit.USAGE)
        return tag.map { value ->
            value.stringValueOrNull() ?: throw CliError("every tag element must be a string", Exit.USAGE)
        }.toTypedArray()
    }

    private fun readStdinWithoutTrailingNewline(): String = environment.stdin.readBytes()
        .toString(Charsets.UTF_8)
        .removeSuffix("\r\n")
        .removeSuffix("\n")

    private fun emit(
        args: Args,
        result: JsonElement,
        text: String,
        error: CliError? = null,
    ) {
        if (!args.has("json")) {
            out.println(text)
            return
        }
        val node = if (error == null) {
            jsonObjectOf("ok" to true, "result" to result)
        } else {
            jsonObjectOf("ok" to false, "result" to result, "error" to error.message, "code" to error.code)
        }
        out.println(node.toString())
    }

    private fun shortKey(hex: String): String = if (hex.length <= 14) hex else hex.take(8) + "\u2026" + hex.takeLast(4)
}

private fun fail(
    environment: CliEnvironment,
    json: Boolean,
    error: CliError,
): Int {
    environment.err.println("amber: ${error.message}")
    if (json) {
        environment.out.println(jsonObjectOf("ok" to false, "error" to error.message, "code" to error.code).toString())
    }
    return error.code
}

/** Hands a URI to the OS handler (`--open`), best effort. */
fun openInBrowser(uri: String) {
    val os = System.getProperty("os.name").lowercase()
    val command = when {
        os.contains("win") -> listOf("rundll32", "url.dll,FileProtocolHandler", uri)
        os.contains("mac") -> listOf("open", uri)
        else -> listOf("xdg-open", uri)
    }
    runCatching {
        ProcessBuilder(command)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectErrorStream(true)
            .start()
    }
}
