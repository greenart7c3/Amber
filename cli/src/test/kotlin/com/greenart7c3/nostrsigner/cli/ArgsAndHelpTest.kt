package com.greenart7c3.nostrsigner.cli

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ArgsAndHelpTest {
    private lateinit var stateDir: java.nio.file.Path

    private val commands = listOf(
        "login",
        "connect",
        "sign-event",
        "get-public-key",
        "nip44-encrypt",
        "nip44-decrypt",
        "nip04-encrypt",
        "nip04-decrypt",
        "ping",
        "status",
        "switch-relays",
        "logout",
    )

    @Before
    fun setUp() {
        stateDir = Files.createTempDirectory("amber-cli-args")
    }

    @After
    fun tearDown() {
        runCatching { stateDir.toFile().deleteRecursively() }
    }

    private fun run(vararg arguments: String): Triple<Int, String, String> {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val exit = AmberCli.run(
            arguments.toList(),
            CliEnvironment(
                out = PrintStream(out, true, "utf-8"),
                err = PrintStream(err, true, "utf-8"),
                stdin = ByteArrayInputStream(ByteArray(0)),
                env = { null },
                stateDir = stateDir,
                secretStore = FileSecretStore(stateDir.resolve("connection.key")),
                openUri = {},
            ),
        )
        return Triple(exit, out.toString("utf-8"), err.toString("utf-8"))
    }

    @Test
    fun helpCoversEveryCommand() {
        assertTrue(Help.overview().contains("sign-event"))
        for (command in commands) {
            val text = Help.forCommand(command)
            assertTrue("$command has no usage line", text.contains("amber $command"))
            assertTrue("$command does not document exit codes", text.contains("EXIT CODES"))
        }
        assertEquals(Help.overview(), Help.forCommand(null))
    }

    @Test
    fun everyUnpairedCommandIsDispatchedAndStopsAsNotPairedUsageOrUnreachable() {
        val portNothingListensOn = java.net.ServerSocket(0).use { it.localPort }
        for (command in commands) {
            val ownProfileSoNoPendingPairingLeaks = command
            val arguments = if (command == "connect") {
                arrayOf(command, "--relay", "ws://127.0.0.1:$portNothingListensOn/", "--timeout", "1", "--profile", ownProfileSoNoPendingPairingLeaks)
            } else {
                arrayOf(command, "--profile", ownProfileSoNoPendingPairingLeaks)
            }
            val (exit, _, err) = run(*arguments)
            assertTrue("$command exited $exit: $err", exit in setOf(Exit.USAGE, Exit.NOT_PAIRED, Exit.UNREACHABLE))
            assertTrue("$command was not dispatched: $err", !err.contains("unknown command"))
        }
    }

    @Test
    fun withoutArgumentsPrintsTheHelp() {
        val (exit, out, _) = run()
        assertEquals(Exit.OK, exit)
        assertTrue(out.startsWith("amber "))
        assertTrue(out.contains("COMMANDS"))
    }

    @Test
    fun helpCommandPrintsTheCommandsHelp() {
        val (exit, out, _) = run("help", "sign-event")
        assertEquals(Exit.OK, exit)
        assertTrue(out.contains("amber sign-event"))
    }

    @Test
    fun unknownCommandAndOptionAreUsageErrors() {
        assertEquals(Exit.USAGE, run("frobnicate").first)
        assertEquals(Exit.USAGE, run("status", "--nonsense").first)
        assertEquals(Exit.USAGE, run("help", "frobnicate").first)
        assertEquals(Exit.USAGE, run("--profile").first)
    }

    @Test
    fun versionIsPrinted() {
        val (exit, out, _) = run("--version")
        assertEquals(Exit.OK, exit)
        assertTrue(out.startsWith("amber "))
    }

    @Test
    fun jsonModeWrapsErrors() {
        val (exit, out, err) = run("--json", "status")
        assertEquals(Exit.NOT_PAIRED, exit)
        assertTrue("keys keep their order: ok, error, code", Regex("""^\{"ok":false,"error":".+","code":${Exit.NOT_PAIRED}}$""").matches(out.trim()))
        val node = com.greenart7c3.nostrsigner.common.AmberJson.parse(out.trim())
        assertEquals(false, node.get("ok").asBoolean())
        assertEquals(Exit.NOT_PAIRED, node.get("code").asInt())
        assertTrue(node.get("error").asText().isNotEmpty())
        assertTrue(err.isNotEmpty())
    }

    @Test
    fun flagsMayComeBeforeOrAfterTheCommand() {
        assertEquals(Exit.NOT_PAIRED, run("--profile", "work", "status").first)
        assertEquals(Exit.NOT_PAIRED, run("status", "--profile=work").first)
    }

    @Test
    fun doubleDashStopsFlagParsingAndHelpTopicHelpReturnsOverview() {
        val parsed = Args.parse(listOf("sign-event", "--", "--not-a-flag", "-V"))
        assertEquals("sign-event", parsed.command)
        assertEquals(listOf("--not-a-flag", "-V"), parsed.positionals)
        assertEquals(Help.overview(), Help.forCommand("help"))

        val (shortVersionExit, shortVersionOut, _) = run("-V")
        assertEquals(Exit.OK, shortVersionExit)
        assertTrue(shortVersionOut.startsWith("amber "))

        val (shortHelpExit, shortHelpOut, _) = run("ping", "-h")
        assertEquals(Exit.OK, shortHelpExit)
        assertTrue(shortHelpOut.contains("amber ping"))

        val (boolValueExit, boolValueOut, _) = run("--json", "--verbose=1")
        assertEquals(Exit.USAGE, boolValueExit)
        assertTrue(boolValueOut.contains("\"ok\":false"))
    }
}
