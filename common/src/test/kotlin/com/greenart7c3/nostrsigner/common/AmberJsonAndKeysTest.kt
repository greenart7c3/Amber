package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip65RelayList.AdvertisedRelayListEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AmberJsonAndKeysTest {
    @Serializable
    private data class SamplePayload(
        val name: String,
        val optional: String? = null,
        val count: Int = 1,
    )

    @Test
    fun `AmberJson encodes pretty, compact, and decodes tolerantly`() {
        val sample = SamplePayload(name = "amber", optional = null, count = 3)
        val compact = AmberJson.encode(sample)
        val pretty = AmberJson.encodePretty(sample)
        assertTrue(pretty.contains("\n"))
        assertEquals(sample, AmberJson.decode<SamplePayload>(compact))
        assertEquals(sample, AmberJson.decode<SamplePayload>(pretty))
        assertEquals(SamplePayload(name = "minimal"), AmberJson.decode<SamplePayload>("""{"name":"minimal","unknown":true}"""))
    }

    @Test
    fun `AmberJson element helpers handle primitives, nulls, objects, and arrays`() {
        val parsed = AmberJson.parse("""{"s":"hi","n":42,"b":true,"z":null,"o":{},"a":[]}""")
        val obj = parsed.asJsonObjectOrNull()!!
        assertEquals("hi", obj["s"].stringValueOrNull())
        assertNull(obj["n"].stringValueOrNull())
        assertEquals("hi", obj["s"].textOf())
        assertEquals("42", obj["n"].textOf())
        assertNull(obj["b"].textOf())
        assertNull(obj["z"].textOf())
        assertNull(JsonNull.textOf())
        assertNull(JsonPrimitive("not-a-number").asJsonObjectOrNull())
        assertTrue(obj["o"].asJsonObjectOrNull() is JsonObject)
        assertTrue(obj["a"].asJsonArrayOrNull() is JsonArray)
        assertNull(obj["o"].asJsonArrayOrNull())
    }

    @Test
    fun `generateBunkerPrivKey produces valid distinct hex keys with derivable pubkeys`() {
        val first = generateBunkerPrivKey()
        val second = generateBunkerPrivKey()
        assertEquals(64, first.length)
        assertEquals(64, second.length)
        assertNotEquals(first, second)
        assertEquals(64, localPubKeyFromPrivKey(first).length)
        assertEquals("", localPubKeyFromPrivKey("not-hex"))
        assertEquals("", localPubKeyFromPrivKey(""))
    }

    @Test
    fun `writeRelaysReachableFromThisDevice filters localhost and returns null when none remain`() {
        val signer = NostrSignerInternal(KeyPair())
        val mixedEvent = signer.signerSync.sign<AdvertisedRelayListEvent>(
            createdAt = TimeUtils.now(),
            kind = AdvertisedRelayListEvent.KIND,
            tags = arrayOf(
                arrayOf("r", "ws://127.0.0.1:7777", "write"),
                arrayOf("r", "wss://relay.example.com", "write"),
                arrayOf("r", "wss://read-only.example.com", "read"),
            ),
            content = "",
        )
        assertEquals(
            listOf(RelayUrlNormalizer.normalize("wss://relay.example.com")),
            mixedEvent.writeRelaysReachableFromThisDevice(),
        )

        val localOnlyEvent = signer.signerSync.sign<AdvertisedRelayListEvent>(
            createdAt = TimeUtils.now(),
            kind = AdvertisedRelayListEvent.KIND,
            tags = arrayOf(
                arrayOf("r", "ws://127.0.0.1:7777", "write"),
                arrayOf("r", "ws://localhost:7778"),
            ),
            content = "",
        )
        assertNull(localOnlyEvent.writeRelaysReachableFromThisDevice())
    }
}
