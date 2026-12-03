package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.cli.CliError
import com.greenart7c3.nostrsigner.cli.ConnectionFile
import com.greenart7c3.nostrsigner.cli.ConnectionStore
import com.greenart7c3.nostrsigner.cli.Exit
import com.greenart7c3.nostrsigner.cli.FileSecretStore
import com.greenart7c3.nostrsigner.cli.SavedConnection
import com.greenart7c3.nostrsigner.cli.parseEventTemplate
import com.vitorpamplona.quartz.nip01Core.core.OptimizedJsonMapper
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerMessage
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

class CliInputFuzzTest {
    @FuzzTest
    fun fuzzEventTemplate(data: FuzzedDataProvider) {
        val template = try {
            parseEventTemplate(data.consumeRemainingAsString())
        } catch (e: CliError) {
            assertEquals(Exit.USAGE, e.code)
            return
        }
        assertTrue(template.createdAt > 0)
        val again = parseEventTemplate(
            buildJsonObject {
                put("kind", template.kind)
                put("created_at", template.createdAt)
                put("content", template.content)
                putJsonArray("tags") { template.tags.forEach { tag -> addJsonArray { tag.forEach { add(JsonPrimitive(it)) } } } }
            }.toString(),
        )
        assertEquals(template.kind, again.kind)
        assertEquals(template.createdAt, again.createdAt)
        assertEquals(template.content, again.content)
        assertTrue(template.tags.contentDeepEquals(again.tags))
    }

    @FuzzTest
    fun fuzzSignerMessage(data: FuzzedDataProvider) {
        val message = try {
            OptimizedJsonMapper.fromJsonTo<BunkerMessage>(data.consumeRemainingAsString())
        } catch (_: SerializationException) {
            return
        } catch (_: IllegalArgumentException) {
            return
        }
        if (message is BunkerResponse) {
            val again = OptimizedJsonMapper.fromJsonTo<BunkerMessage>(OptimizedJsonMapper.toJson(message)) as BunkerResponse
            assertEquals(message.id, again.id)
            assertEquals(message.result, again.result)
            assertEquals(message.error, again.error)
        }
    }

    @FuzzTest
    fun fuzzConnectionStore(data: FuzzedDataProvider) {
        val contents = when (data.consumeInt(0, 2)) {
            0 -> data.consumeRemainingAsBytes()
            1 -> (FORMAT_MARKER + data.consumeRemainingAsString()).toByteArray()
            else -> tamperedOriginal(data)
        }
        Files.write(STORE_FILE, contents)
        val read = try {
            STORE.read()
        } catch (_: CliError) {
            return
        }
        if (contents.decodeToString().trim().startsWith(FORMAT_MARKER)) {
            assertEquals(ORIGINAL_CONTENTS, read, "a modified store decrypted to different connections")
        }
    }

    private fun tamperedOriginal(data: FuzzedDataProvider): ByteArray {
        val position = data.consumeInt(0, ORIGINAL_BYTES.size - 1)
        return when (data.consumeInt(0, 2)) {
            0 -> ORIGINAL_BYTES.copyOf().also { it[position] = (it[position].toInt() xor (1 shl data.consumeInt(0, 7))).toByte() }
            1 -> ORIGINAL_BYTES.copyOf(position)
            else -> ORIGINAL_BYTES + data.consumeRemainingAsBytes()
        }
    }

    private companion object {
        const val FORMAT_MARKER = "amber-cli-1:"
        val STORE_DIR: Path = Files.createTempDirectory("amber-cli-fuzz").also { it.toFile().deleteOnExit() }
        val STORE = ConnectionStore(STORE_DIR, FileSecretStore(STORE_DIR.resolve("store.key")))
        val STORE_FILE: Path = STORE.path()
        val ORIGINAL_CONTENTS: ConnectionFile
        val ORIGINAL_BYTES: ByteArray

        init {
            STORE.put(
                "default",
                SavedConnection(
                    clientPrivKey = "1".repeat(64),
                    signerPubKey = "2".repeat(64),
                    userPubKey = "3".repeat(64),
                    relays = listOf("wss://relay.example.com"),
                    pairedAt = 1_700_000_000,
                ),
            )
            ORIGINAL_CONTENTS = STORE.read()
            ORIGINAL_BYTES = Files.readAllBytes(STORE_FILE)
        }
    }
}
